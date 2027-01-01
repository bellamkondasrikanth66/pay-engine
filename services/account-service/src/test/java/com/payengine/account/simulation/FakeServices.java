package com.payengine.account.simulation;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The other five services in one small server. It keeps balances, payments and postings for each
 * workspace, and follows the rules that the scenarios depend on. Tests can make requests fail and
 * can falsify its records. The real services are covered by the end-to-end tests.
 */
class FakeServices {

    private static final BigDecimal REVIEW = new BigDecimal("5000");

    private static final BigDecimal BLOCK = new BigDecimal("10000");

    record Request(String method, String path, UUID workspace, String key, String failure, String correlationId) {
    }

    private record Answer(int status, Object body, boolean replayed) {
    }

    private static final class Payment {

        private final UUID id = UUID.randomUUID();

        private final UUID reference = UUID.randomUUID();

        private final Instant createdAt = now();

        private final List<Map<String, Object>> history = new ArrayList<>();

        private final List<Map<String, Object>> refunds = new ArrayList<>();

        private UUID source;

        private UUID destination;

        private BigDecimal amount;

        private String status;

        private String failureCode;

        private UUID transaction;

        private String failure;

        private Instant publishedAt;

        private void change(String next, String code, String description) {
            history.add(map("previousStatus", status, "newStatus", next, "reasonCode", code, "description",
                    description, "correlationId", "x", "occurredAt", now()));
            status = next;
            failureCode = code;
        }

        private Map<String, Object> view() {
            return map("id", id, "paymentReference", "PAY-" + id.toString().substring(0, 8), "amount", amount,
                    "sourceAccountId", source, "destinationAccountId", destination, "status", status, "failureCode",
                    failureCode, "ledgerReferenceId", reference, "ledgerTransactionId", transaction, "createdAt",
                    createdAt, "refunds", refunds);
        }
    }

    private static final class Space {

        private final Map<UUID, BigDecimal> balances = new LinkedHashMap<>();

        private final Map<String, Payment> payments = new LinkedHashMap<>();

        private final Map<String, Map<String, Object>> refunds = new LinkedHashMap<>();

        private final List<Map<String, Object>> transactions = new ArrayList<>();

        private final Map<UUID, Integer> reservations = new LinkedHashMap<>();

        private final List<String> keys = new ArrayList<>();
    }

    private final HttpServer server;

    private final JsonMapper json = JsonMapper.builder().build();

    private final Map<UUID, Space> spaces = new LinkedHashMap<>();

    private final List<Request> requests = new CopyOnWriteArrayList<>();

    private volatile Predicate<Request> unavailable = request -> false;

    private volatile Predicate<Request> lostAnswer = request -> false;

    private volatile int usedPayments;

    private volatile boolean recovering = true;

    private volatile boolean faulty;

    FakeServices() {
        try {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        }
        catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", this::handle);
        server.start();
    }

    void close() {
        server.stop(0);
    }

    String url() {
        return "http://localhost:" + server.getAddress().getPort();
    }

    synchronized void reset() {
        spaces.clear();
        requests.clear();
        unavailable = request -> false;
        lostAnswer = request -> false;
        usedPayments = 0;
        recovering = true;
        faulty = false;
    }

    /** These requests have no effect and get the status 503. */
    void failWhen(Predicate<Request> condition) {
        unavailable = condition;
    }

    /** These requests have their effect, and the connection ends without an answer. */
    void loseAnswerWhen(Predicate<Request> condition) {
        lostAnswer = condition;
    }

    void usedPayments(int count) {
        usedPayments = count;
    }

    /** Whether interrupted payments are continued when somebody looks at them. */
    void recover(boolean recover) {
        recovering = recover;
    }

    /** From now on, the ledger ignores the balance and posts every transfer twice. */
    void breakTheLedger() {
        faulty = true;
    }

    List<Request> requests(String method, String path) {
        return requests.stream().filter(request -> request.method().equals(method) && request.path().matches(path))
                .toList();
    }

    synchronized int payments(UUID workspace) {
        return spaces.getOrDefault(workspace, new Space()).payments.size();
    }

    synchronized long transfers(UUID workspace) {
        return spaces.getOrDefault(workspace, new Space()).transactions.stream()
                .filter(transaction -> transaction.get("type").equals("TRANSFER")).count();
    }

    synchronized int reserved(UUID workspace) {
        return spaces.getOrDefault(workspace, new Space()).reservations.values().stream().mapToInt(i -> i).sum();
    }

    /** Lets money appear in the ledger that no payment explains. */
    synchronized void postWithoutPayment(UUID workspace, UUID from, UUID to) {
        post(spaces.computeIfAbsent(workspace, id -> new Space()), "TRANSFER", UUID.randomUUID(), from, to,
                new BigDecimal("1.00"), null);
    }

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            String workspace = exchange.getRequestHeaders().getFirst("X-Workspace-Id");
            Request request = new Request(exchange.getRequestMethod(), exchange.getRequestURI().getPath(),
                    workspace == null ? null : UUID.fromString(workspace),
                    exchange.getRequestHeaders().getFirst("Idempotency-Key"),
                    exchange.getRequestHeaders().getFirst("X-Controlled-Failure"),
                    exchange.getRequestHeaders().getFirst("X-Correlation-Id"));
            requests.add(request);
            byte[] body = exchange.getRequestBody().readAllBytes();
            if (unavailable.test(request)) {
                exchange.sendResponseHeaders(503, -1);
                return;
            }
            String query = exchange.getRequestURI().getQuery();
            Answer answer = answer(request, body.length == 0 ? null : json.readTree(body), query == null ? "" : query);
            if (lostAnswer.test(request)) {
                return;
            }
            byte[] content = answer.body() == null ? new byte[0]
                    : json.writeValueAsString(answer.body()).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.getResponseHeaders().add("Idempotent-Replayed", Boolean.toString(answer.replayed()));
            exchange.sendResponseHeaders(answer.status(), content.length == 0 ? -1 : content.length);
            exchange.getResponseBody().write(content);
        }
    }

    private synchronized Answer answer(Request request, JsonNode body, String query) {
        Space space = spaces.computeIfAbsent(request.workspace(), id -> new Space());
        String path = request.path();
        Matcher id = Pattern.compile("([0-9a-f]{8}-[0-9a-f-]{27})").matcher(path);
        UUID named = id.find() ? UUID.fromString(id.group(1)) : null;
        return switch (request.method() + " " + path.replaceAll("[0-9a-f]{8}-[0-9a-f-]{27}", "{id}")) {
            case "PUT /internal/v1/workspaces/{id}", "POST /internal/v1/workspaces/{id}/retirement",
                    "DELETE /internal/v1/workspaces/{id}" -> new Answer(204, null, false);
            case "GET /internal/v1/demo-allowance" -> ok(map("maxPayments", 100, "usedPayments", usedPayments));
            case "PUT /internal/v1/demo-allowance/simulations/{id}" -> reserve(space, named,
                    body.path("payments").asInt());
            case "POST /internal/v1/ledger/accounts" -> {
                space.balances.putIfAbsent(UUID.fromString(body.path("accountId").asString()), BigDecimal.ZERO);
                yield new Answer(201, Map.of(), false);
            }
            case "POST /internal/v1/ledger/deposits" -> deposit(space, request.key(), body);
            case "GET /api/v1/ledger/accounts/{id}/balance" -> ok(map("balance", space.balances.get(named)));
            case "GET /api/v1/ledger/accounts/{id}/entries" -> ok(map("content", entries(space, named)));
            case "GET /api/v1/ledger/transactions/{id}" -> ok(space.transactions.stream()
                    .filter(transaction -> transaction.get("id").equals(named)).findFirst().orElseThrow());
            case "GET /internal/v1/ledger/verification/integrity" -> ok(integrity(space));
            case "GET /internal/v1/ledger/verification/transactions" ->
                ok(map("transactions", space.transactions, "nextCursor", null));
            case "GET /internal/v1/ledger/verification/transactions/related" -> ok(space.transactions.stream()
                    .filter(transaction -> query.contains(transaction.get("referenceId").toString())).toList());
            case "POST /api/v1/payments" -> pay(space, request, body);
            case "POST /api/v1/payments/{id}/refund" -> refund(space, request.key(), find(space, named));
            case "GET /api/v1/payments" -> ok(map("content", space.payments.values().stream()
                    .filter(payment -> query.contains(payment.source.toString())).map(Payment::view).toList()));
            case "GET /api/v1/payments/{id}" -> ok(continued(space, find(space, named)).view());
            case "GET /api/v1/payments/{id}/history" -> ok(find(space, named).history);
            case "GET /internal/v1/payments/verification" -> ok(map("payments",
                    space.payments.values().stream().map(Payment::view).toList(), "nextCursor", null));
            case "GET /internal/v1/payments/verification/{id}" -> ok(find(space, named).view());
            case "GET /internal/v1/payments/verification/{id}/events" -> ok(events(find(space, named)));
            case "GET /api/v1/fraud/alerts" -> ok(map("content", space.payments.values().stream()
                    .filter(payment -> query.contains(payment.id.toString())
                            && payment.amount.compareTo(REVIEW) >= 0)
                    .map(payment -> map("severity", payment.amount.compareTo(BLOCK) >= 0 ? "HIGH" : "MEDIUM",
                            "createdAt", now())).toList()));
            case "GET /api/v1/notifications/accounts/{id}" -> ok(map("content", notices(space, named)));
            case "GET /api/v1/reconciliation/summary" -> ok(map("lastSuccessfulRunAt", null));
            default -> new Answer(404, map("code", "NOT_FOUND"), false);
        };
    }

    private Answer reserve(Space space, UUID run, int payments) {
        if (!space.reservations.containsKey(run) && usedPayments + payments > 100) {
            return new Answer(409, map("code", "DEMO_LIMIT_REACHED"), false);
        }
        if (space.reservations.putIfAbsent(run, payments) == null) {
            usedPayments += payments;
        }
        return new Answer(204, null, false);
    }

    private Answer deposit(Space space, String key, JsonNode body) {
        if (!space.keys.contains(key)) {
            space.keys.add(key);
            post(space, "DEPOSIT", UUID.fromString(body.path("referenceId").asString()), null,
                    UUID.fromString(body.path("accountId").asString()), new BigDecimal(body.path("amount").asString()),
                    null);
        }
        return new Answer(201, Map.of(), false);
    }

    private Answer pay(Space space, Request request, JsonNode body) {
        Payment known = space.payments.get(request.key());
        if (known != null) {
            return describe(known, true);
        }
        Payment payment = new Payment();
        space.payments.put(request.key(), payment);
        payment.source = UUID.fromString(body.path("sourceAccountId").asString());
        payment.destination = UUID.fromString(body.path("destinationAccountId").asString());
        payment.amount = new BigDecimal(body.path("amount").asString());
        payment.failure = request.failure();
        payment.change("INITIATED", null, "The payment was requested.");
        payment.change("VALIDATING", null, "The accounts are being checked.");
        if (payment.amount.compareTo(BLOCK) >= 0) {
            payment.change("REJECTED", "PAYMENT_DECLINED", "The payment was declined.");
        }
        else if (payment.amount.compareTo(REVIEW) >= 0) {
            payment.change("FRAUD_REVIEW", "FRAUD_REVIEW_REQUIRED", "The payment is held for review.");
        }
        else {
            payment.change("PROCESSING", null, "The request is being sent to the ledger.");
            submit(space, payment);
        }
        return describe(payment, false);
    }

    private void submit(Space space, Payment payment) {
        if ("LEDGER_UNAVAILABLE".equals(payment.failure)) {
            payment.change("RETRY_SCHEDULED", "LEDGER_SERVICE_UNAVAILABLE", "Simulated outage.");
            return;
        }
        if (!faulty && space.balances.get(payment.source).compareTo(payment.amount) < 0) {
            payment.change("REJECTED", "INSUFFICIENT_FUNDS", "The balance is not sufficient.");
            return;
        }
        payment.transaction = post(space, "TRANSFER", payment.reference, payment.source, payment.destination,
                payment.amount, null);
        if (faulty) {
            post(space, "TRANSFER", UUID.randomUUID(), payment.source, payment.destination, payment.amount, null);
        }
        if ("LEDGER_RESPONSE_LOST".equals(payment.failure)) {
            payment.change("PENDING_CONFIRMATION", "LEDGER_RESPONSE_LOST", "Simulated loss.");
            return;
        }
        payment.change("COMPLETED", null, "The ledger confirmed the transaction.");
        if (payment.failure == null) {
            payment.publishedAt = now();
        }
    }

    /** What the real recovery does in the background. */
    private Payment continued(Space space, Payment payment) {
        if (recovering && payment.status.equals("PENDING_CONFIRMATION")) {
            payment.change("COMPLETED", null, "The ledger confirmed the transaction.");
        }
        else if (recovering && payment.status.equals("RETRY_SCHEDULED")) {
            payment.failure = null;
            payment.change("VALIDATING", null, "The accounts are being checked.");
            payment.change("PROCESSING", null, "The request is being sent to the ledger.");
            submit(space, payment);
        }
        return payment;
    }

    private Answer refund(Space space, String key, Payment payment) {
        Map<String, Object> known = space.refunds.get(key);
        if (known != null) {
            return new Answer(200, known, true);
        }
        if (payment.status.equals("REFUNDED")) {
            return new Answer(409, map("code", "ALREADY_REFUNDED"), false);
        }
        UUID reference = UUID.randomUUID();
        UUID reversal = post(space, "REVERSAL", reference, payment.destination, payment.source, payment.amount,
                payment.transaction);
        Map<String, Object> refund = map("id", UUID.randomUUID(), "status", "COMPLETED", "amount", payment.amount,
                "ledgerReferenceId", reference, "originalLedgerTransactionId", payment.transaction,
                "ledgerReversalId", reversal);
        space.refunds.put(key, refund);
        payment.refunds.add(refund);
        payment.change("REFUND_PENDING", null, "A refund was requested.");
        payment.change("REFUNDED", null, "The ledger confirmed the reversal.");
        return new Answer(201, refund, false);
    }

    private static UUID post(Space space, String type, UUID reference, UUID from, UUID to, BigDecimal amount,
            UUID reversalOf) {
        UUID id = UUID.randomUUID();
        space.transactions.add(map("id", id, "referenceId", reference, "type", type, "amount", amount,
                "reversalOf", reversalOf, "debitedAccountId", from, "creditedAccountId", to, "createdAt", now()));
        if (from != null) {
            space.balances.merge(from, amount.negate(), BigDecimal::add);
        }
        space.balances.merge(to, amount, BigDecimal::add);
        return id;
    }

    private static List<Map<String, Object>> entries(Space space, UUID account) {
        return space.transactions.stream().filter(transaction -> account.equals(transaction.get("debitedAccountId"))
                || account.equals(transaction.get("creditedAccountId")))
                .map(transaction -> map("transactionId", transaction.get("id"), "transactionType",
                        transaction.get("type"), "amount", transaction.get("amount"), "createdAt",
                        transaction.get("createdAt"))).toList();
    }

    private static Map<String, Object> integrity(Space space) {
        BigDecimal funding = space.transactions.stream().filter(each -> each.get("type").equals("DEPOSIT"))
                .map(each -> (BigDecimal) each.get("amount")).reduce(new BigDecimal("0.00"), BigDecimal::add);
        Collection<BigDecimal> balances = space.balances.values();
        return map("checkedAt", now(), "accountsChecked", balances.size(), "transactionsChecked",
                space.transactions.size(), "systemFunding", funding, "customerLiabilities",
                balances.stream().reduce(new BigDecimal("0.00"), BigDecimal::add), "balanceDiscrepancies", List.of(),
                "unbalancedTransactions", List.of(), "negativeBalances",
                balances.stream().filter(balance -> balance.signum() < 0).toList(), "truncated", false);
    }

    private static List<Map<String, Object>> events(Payment payment) {
        // A delayed event is published as soon as somebody has asked for it once.
        List<Map<String, Object>> events = payment.transaction == null ? List.of()
                : List.of(map("type", "PAYMENT_COMPLETED", "storedAt", payment.createdAt, "publishedAt",
                        payment.publishedAt, "attempts", 1));
        if (payment.publishedAt == null) {
            payment.publishedAt = payment.createdAt.plus(Duration.ofSeconds(5));
        }
        return events;
    }

    private static List<Map<String, Object>> notices(Space space, UUID account) {
        List<Map<String, Object>> notices = new ArrayList<>();
        for (Payment payment : space.payments.values()) {
            if (payment.status.equals("COMPLETED") && payment.publishedAt != null) {
                boolean payer = payment.source.equals(account);
                if (payer || payment.destination.equals(account)) {
                    notices.add(map("type", payer ? "PAYMENT_COMPLETED" : "PAYMENT_RECEIVED", "paymentId", payment.id,
                            "createdAt", payment.publishedAt));
                }
            }
        }
        return notices;
    }

    private static Answer describe(Payment payment, boolean replayed) {
        return switch (payment.status) {
            case "REJECTED" -> new Answer(422, map("code", payment.failureCode, "payment", payment.view()), replayed);
            case "COMPLETED" -> new Answer(replayed ? 200 : 201, payment.view(), replayed);
            default -> new Answer(202, payment.view(), replayed);
        };
    }

    private static Payment find(Space space, UUID id) {
        return space.payments.values().stream().filter(payment -> payment.id.equals(id)).findFirst().orElseThrow();
    }

    private static Answer ok(Object body) {
        return new Answer(200, body, false);
    }

    private static Instant now() {
        return Instant.now();
    }

    /** Unlike Map.of, it accepts null and keeps the order. */
    private static Map<String, Object> map(Object... keysAndValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            map.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return map;
    }
}
