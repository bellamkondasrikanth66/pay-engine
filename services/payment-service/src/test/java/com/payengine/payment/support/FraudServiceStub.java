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
import java.util.concurrent.Executors;

import com.jayway.jsonpath.JsonPath;
import com.payengine.payment.client.FraudDecision;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * Follows the fraud service's contract: it assesses a payment once and repeats that answer
 * afterwards. It allows every payment unless a test says otherwise.
 */
public class FraudServiceStub {

    /** What happens to a request instead of the normal answer. */
    public sealed interface Fault {

        /** The payment is assessed, but the answer never arrives. */
        record LostResponse() implements Fault {
        }

        /** The connection breaks before the payment is assessed. */
        record LostRequest() implements Fault {
        }

        /** The service refuses with this error and assesses nothing. */
        record Problem(int status, String code) implements Fault {
        }

        /** A successful answer that does not contain an assessment of this payment. */
        record Unusable(String body) implements Fault {
        }
    }

    private final HttpServer server;

    /** The answers by payment. */
    private final Map<String, String> assessments = new ConcurrentHashMap<>();

    private final List<String> requests = new CopyOnWriteArrayList<>();

    private final ConcurrentLinkedQueue<Fault> faults = new ConcurrentLinkedQueue<>();

    private volatile Fault permanentFault;

    private volatile FraudDecision decision = FraudDecision.ALLOW;

    public FraudServiceStub() {
        try {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        }
        catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/internal/v1/fraud/assessments", this::handle);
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
        decision = FraudDecision.ALLOW;
    }

    /** Applies to payments that have not been assessed yet. */
    public void decide(FraudDecision newDecision) {
        decision = newDecision;
    }

    public void failNext(Fault fault) {
        faults.add(fault);
    }

    public void failAlways(Fault fault) {
        permanentFault = fault;
    }

    /** Every request about payments from this account, in the order of arrival. */
    public List<String> requestsFor(UUID sourceAccount) {
        return requests.stream()
                .filter(body -> body.contains("\"sourceAccountId\":\"" + sourceAccount + "\"")).toList();
    }

    public boolean hasAssessed(String paymentId) {
        return assessments.containsKey(paymentId);
    }

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            requests.add(body);
            Fault next = faults.poll();
            switch (next == null ? permanentFault : next) {
                case null -> send(exchange, 200, "application/json", assess(body));
                case Fault.LostResponse ignored -> assess(body);
                case Fault.LostRequest ignored -> { }
                case Fault.Unusable unusable -> send(exchange, 200, "application/json", unusable.body());
                case Fault.Problem problem -> send(exchange, problem.status(), "application/problem+json", """
                        {"title": "Problem", "status": %d, "detail": "Refused.", "code": "%s"}
                        """.formatted(problem.status(), problem.code()));
            }
        }
    }

    private String assess(String body) {
        return assessments.computeIfAbsent(JsonPath.read(body, "$.paymentId"), paymentId -> switch (decision) {
            case ALLOW -> answer(paymentId, 0, "LOW", "");
            case REVIEW -> answer(paymentId, 50, "MEDIUM", """
                    {"ruleCode": "HIGH_TRANSACTION_AMOUNT", "riskPoints": 50, "ruleVersion": 1}""");
            case BLOCK -> answer(paymentId, 100, "HIGH", """
                    {"ruleCode": "HIGH_TRANSACTION_AMOUNT", "riskPoints": 50, "ruleVersion": 1},
                    {"ruleCode": "TRANSACTION_AMOUNT_LIMIT", "riskPoints": 100, "ruleVersion": 1}""");
        });
    }

    private String answer(String paymentId, int score, String level, String rules) {
        return """
                {"assessmentId": "%s", "paymentId": "%s", "riskScore": %d, "riskLevel": "%s", "decision": "%s",
                 "triggeredRules": [%s], "assessedAt": "2026-01-01T00:00:00Z"}
                """.formatted(UUID.randomUUID(), paymentId, score, level, decision, rules);
    }

    private static void send(HttpExchange exchange, int status, String type, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", type);
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }
}
