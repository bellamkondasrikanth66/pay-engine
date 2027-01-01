package com.payengine.payment.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.jayway.jsonpath.JsonPath;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * Follows the ledger service's contract: it posts once per idempotency key and reference,
 * replays identical requests and finds postings by reference. Tests can make individual
 * requests fail in ways that the real service and network can.
 */
public class LedgerStub {

    /** What happens to the next posting request instead of the normal answer. */
    public sealed interface Fault {

        /** The ledger commits, but the answer never arrives. */
        record LostResponse() implements Fault {
        }

        /** The connection breaks before the ledger does anything. */
        record LostRequest() implements Fault {
        }

        /** The ledger refuses with this error and posts nothing. */
        record Problem(int status, String code) implements Fault {
        }

        /** The ledger posts a different amount from the one requested. */
        record WrongAmount(String amount) implements Fault {
        }

        /** The request waits until the test lets it continue, and is then handled normally. */
        record Delay(CountDownLatch arrived, CountDownLatch proceed) implements Fault {

            public Delay() {
                this(new CountDownLatch(1), new CountDownLatch(1));
            }

            public void awaitArrival() throws InterruptedException {
                if (!arrived.await(10, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("The request did not arrive");
                }
            }
        }
    }

    public record Request(String path, String key, String body, String correlationId, String traceparent) {

        public String referenceId() {
            return JsonPath.read(body, "$.referenceId");
        }
    }

    private record Posting(String key, String body, String response) {
    }

    private final HttpServer server;

    private final Map<String, Posting> postingsByReference = new ConcurrentHashMap<>();

    private final Map<String, Posting> postingsByTransaction = new ConcurrentHashMap<>();

    private final List<Request> requests = new CopyOnWriteArrayList<>();

    private final ConcurrentLinkedQueue<Fault> faults = new ConcurrentLinkedQueue<>();

    private volatile Fault permanentFault;

    private volatile boolean lookupUnavailable;

    public LedgerStub() {
        try {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        }
        catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/internal/v1/ledger/", this::handle);
        server.start();
    }

    public void close() {
        server.stop(0);
    }

    public String url() {
        return "http://localhost:" + server.getAddress().getPort();
    }

    public void behaveNormally() {
        faults.clear();
        permanentFault = null;
        lookupUnavailable = false;
    }

    public void failNext(Fault fault) {
        faults.add(fault);
    }

    public void failAlways(Fault fault) {
        permanentFault = fault;
    }

    public void lookupUnavailable(boolean unavailable) {
        lookupUnavailable = unavailable;
    }

    /** Every posting request about this account or transaction, in the order of arrival. */
    public List<Request> postingRequestsFor(UUID accountOrTransaction) {
        return requests.stream()
                .filter(request -> (request.path() + request.body()).contains(accountOrTransaction.toString()))
                .toList();
    }

    /** How many transfers from this account were committed. */
    public long transfersFrom(UUID account) {
        return postingsByReference.values().stream()
                .filter(posting -> posting.body().contains("\"sourceAccountId\":\"" + account + "\""))
                .count();
    }

    public long reversalsOf(UUID transactionId) {
        return postingsByReference.values().stream()
                .filter(posting -> posting.response().contains("\"reversalOf\":\"" + transactionId + "\""))
                .count();
    }

    /** Commits a request long after its sender gave up, as a request stuck in a queue might. */
    public void commitLate(Request request) {
        commit(request, null);
    }

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            String path = exchange.getRequestURI().getPath();
            if (exchange.getRequestMethod().equals("GET")) {
                lookUp(exchange, path.substring(path.lastIndexOf('/') + 1));
                return;
            }
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            Request request = new Request(path, exchange.getRequestHeaders().getFirst("Idempotency-Key"), body,
                    exchange.getRequestHeaders().getFirst("X-Correlation-Id"),
                    exchange.getRequestHeaders().getFirst("traceparent"));
            requests.add(request);
            Fault next = faults.poll();
            post(exchange, request, next == null ? permanentFault : next);
        }
        catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    private void lookUp(HttpExchange exchange, String reference) throws IOException {
        Posting posting = postingsByReference.get(reference);
        if (lookupUnavailable) {
            respondWithProblem(exchange, 503, "UNAVAILABLE");
        }
        else if (posting == null) {
            respondWithProblem(exchange, 404, "TRANSACTION_NOT_FOUND");
        }
        else {
            respond(exchange, 200, posting.response());
        }
    }

    private void post(HttpExchange exchange, Request request, Fault fault) throws IOException, InterruptedException {
        switch (fault) {
            case null -> commitAndRespond(exchange, request, null);
            case Fault.LostResponse ignored -> commit(request, null);
            case Fault.LostRequest ignored -> { }
            case Fault.Problem problem -> respondWithProblem(exchange, problem.status(), problem.code());
            case Fault.WrongAmount wrong -> commitAndRespond(exchange, request, wrong.amount());
            case Fault.Delay delay -> {
                delay.arrived().countDown();
                delay.proceed().await(20, TimeUnit.SECONDS);
                commitAndRespond(exchange, request, null);
            }
        }
    }

    private void commitAndRespond(HttpExchange exchange, Request request, String amount) throws IOException {
        Posting posting = commit(request, amount);
        if (posting == null) {
            respondWithProblem(exchange, 409, "ALREADY_REVERSED");
        }
        else if (!posting.key().equals(request.key()) || !posting.body().equals(request.body())) {
            respondWithProblem(exchange, 409, "IDEMPOTENCY_CONFLICT");
        }
        else {
            respond(exchange, 201, posting.response());
        }
    }

    /** Returns null if the transaction to reverse was already reversed under another reference. */
    private synchronized Posting commit(Request request, String wrongAmount) {
        Posting existing = postingsByReference.get(request.referenceId());
        if (existing != null) {
            return existing;
        }
        UUID id = UUID.randomUUID();
        String response;
        if (request.path().endsWith("/transfers")) {
            String amount = wrongAmount == null ? amountIn(request.body()) : wrongAmount;
            response = transaction(id, request.referenceId(), "TRANSFER", null, amount,
                    JsonPath.read(request.body(), "$.sourceAccountId"),
                    JsonPath.read(request.body(), "$.destinationAccountId"));
        }
        else {
            String original = request.path().split("/")[5];
            if (reversalsOf(UUID.fromString(original)) > 0) {
                return null;
            }
            String transfer = postingsByTransaction.get(original).body();
            response = transaction(id, request.referenceId(), "REVERSAL", original,
                    wrongAmount == null ? amountIn(transfer) : wrongAmount,
                    JsonPath.read(transfer, "$.destinationAccountId"), JsonPath.read(transfer, "$.sourceAccountId"));
        }
        Posting posting = new Posting(request.key(), request.body(), response);
        postingsByReference.put(request.referenceId(), posting);
        postingsByTransaction.put(id.toString(), posting);
        return posting;
    }

    private static String amountIn(String body) {
        return body.replaceAll(".*\"amount\":([0-9.]+).*", "$1");
    }

    private static String transaction(UUID id, String reference, String type, String reversalOf, String amount,
            String debited, String credited) {
        return """
                {"id":"%s","referenceId":"%s","type":"%s","amount":%s,"currency":"USD","description":null,\
                "reversalOf":%s,"createdAt":"2026-01-01T00:00:00Z","entries":[\
                {"accountId":"%s","accountCode":null,"entryType":"DEBIT","amount":%s},\
                {"accountId":"%s","accountCode":null,"entryType":"CREDIT","amount":%s}]}"""
                .formatted(id, reference, type, amount, reversalOf == null ? "null" : "\"" + reversalOf + "\"",
                        debited, amount, credited, amount);
    }

    private static void respondWithProblem(HttpExchange exchange, int status, String code) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", "application/problem+json");
        send(exchange, status, """
                {"title": "Problem", "status": %d, "detail": "Refused with %s.", "code": "%s"}
                """.formatted(status, code, code));
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        send(exchange, status, body);
    }

    private static void send(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }
}
