package com.payengine.reconciliation.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.function.Function;
import java.util.function.Predicate;

import com.payengine.reconciliation.projection.LedgerSnapshot;
import com.payengine.reconciliation.projection.PaymentSnapshot;
import com.payengine.workspace.WorkspaceContext;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import tools.jackson.databind.json.JsonMapper;

/**
 * Follows the contract of the payment and the ledger service's verification APIs with records
 * that tests choose freely. The real services would not even store most of the differences.
 */
public class SourceStub {

    private static final String CONSISTENT = """
            {"checkedAt": "2026-01-01T00:00:00Z", "accountsChecked": 2, "transactionsChecked": 1,
             "systemFunding": 1000.00, "customerLiabilities": 1000.00, "currency": "USD",
             "balanceDiscrepancies": [], "unbalancedTransactions": [], "negativeBalances": [], "truncated": false}
            """;

    private final JsonMapper json = JsonMapper.builder().build();

    private final HttpServer server;

    private final Map<UUID, PaymentSnapshot> payments = new ConcurrentHashMap<>();

    private final Map<UUID, LedgerSnapshot> transactions = new ConcurrentHashMap<>();

    private final Set<String> unavailable = ConcurrentHashMap.newKeySet();

    private final List<String> requests = new CopyOnWriteArrayList<>();

    private final Map<String, Runnable> beforeAnswer = new ConcurrentHashMap<>();

    private final Map<String, String> answers = new ConcurrentHashMap<>();

    private volatile String integrity = CONSISTENT;

    public SourceStub() {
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

    public void close() {
        server.stop(0);
    }

    public String url() {
        return "http://localhost:" + server.getAddress().getPort();
    }

    /** Forgets everything. Call this before each test. */
    public void reset() {
        payments.clear();
        transactions.clear();
        unavailable.clear();
        requests.clear();
        beforeAnswer.clear();
        answers.clear();
        integrity = CONSISTENT;
    }

    public void put(PaymentSnapshot payment) {
        payments.put(payment.id(), payment);
    }

    public void put(LedgerSnapshot... posted) {
        for (LedgerSnapshot transaction : posted) {
            transactions.put(transaction.id(), transaction);
        }
    }

    public void remove(UUID id) {
        payments.remove(id);
        transactions.remove(id);
    }

    /** Answers requests whose path contains the text with an error until {@link #restore()}. */
    public void fail(String path) {
        unavailable.add(path);
    }

    public void restore() {
        unavailable.clear();
        answers.clear();
    }

    /** Replaces the whole answer to requests whose path contains the text. */
    public void answer(String path, String body) {
        answers.put(path, body);
    }

    /** Runs once, just before the next request whose path contains the text is answered, in the test's workspace. */
    public void beforeAnswer(String path, Runnable action) {
        UUID workspace = WorkspaceContext.current();
        beforeAnswer.put(path, () -> {
            try (WorkspaceContext.Scope scope = WorkspaceContext.use(workspace)) {
                action.run();
            }
        });
    }

    /** Replaces fields of the ledger's answer about its own consistency. */
    public void integrity(String... replacements) {
        String report = CONSISTENT;
        for (int i = 0; i < replacements.length; i += 2) {
            report = report.replaceAll("\"" + replacements[i] + "\": (\\[]|[^,}]+)",
                    "\"" + replacements[i] + "\": " + replacements[i + 1]);
        }
        integrity = report;
    }

    public List<String> requests(String path) {
        return requests.stream().filter(request -> request.contains(path)).toList();
    }

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            String path = exchange.getRequestURI().getPath();
            requests.add(exchange.getRequestURI().toString());
            beforeAnswer.keySet().stream().filter(path::contains).findFirst()
                    .map(beforeAnswer::remove).ifPresent(Runnable::run);
            if (unavailable.stream().anyMatch(path::contains)) {
                send(exchange, 503, Map.of("status", 503, "code", "UNAVAILABLE"));
                return;
            }
            String prepared = answers.entrySet().stream().filter(answer -> path.contains(answer.getKey()))
                    .map(Map.Entry::getValue).findFirst().orElse(null);
            if (prepared != null) {
                send(exchange, 200, json.readTree(prepared));
                return;
            }
            Map<String, String> query = query(exchange.getRequestURI().getRawQuery());
            switch (path) {
                case "/internal/v1/payments/verification" -> {
                    boolean created = "CREATED".equals(query.get("by"));
                    send(exchange, 200, page("payments", payments.values().stream().toList(), query,
                            created ? PaymentSnapshot::createdAt : PaymentSnapshot::updatedAt, PaymentSnapshot::id));
                }
                case "/internal/v1/payments/verification/claims" -> send(exchange, 200, payments.values().stream()
                        .filter(claims(ids(query, "referenceId"), ids(query, "transactionId")))
                        .sorted(Comparator.comparing(PaymentSnapshot::createdAt)).toList());
                case "/internal/v1/ledger/verification/transactions" -> send(exchange, 200, page("transactions",
                        transactions.values().stream().toList(), query, LedgerSnapshot::createdAt,
                        LedgerSnapshot::id));
                case "/internal/v1/ledger/verification/transactions/related" -> send(exchange, 200,
                        related(ids(query, "referenceId"), ids(query, "transactionId")));
                case "/internal/v1/ledger/verification/integrity" -> send(exchange, 200, json.readTree(integrity));
                default -> sendPayment(exchange, payments.get(UUID.fromString(
                        path.substring(path.lastIndexOf('/') + 1))));
            }
        }
    }

    private void sendPayment(HttpExchange exchange, PaymentSnapshot payment) throws IOException {
        if (payment == null) {
            send(exchange, 404, Map.of("status", 404, "code", "PAYMENT_NOT_FOUND"));
        }
        else {
            send(exchange, 200, payment);
        }
    }

    private static Predicate<PaymentSnapshot> claims(List<UUID> references, List<UUID> ids) {
        return payment -> payment.ledgerReferences().stream().anyMatch(references::contains)
                || payment.ledgerTransactions().stream().anyMatch(ids::contains);
    }

    private List<LedgerSnapshot> related(List<UUID> references, List<UUID> ids) {
        List<UUID> direct = new ArrayList<>(ids);
        transactions.values().stream().filter(item -> references.contains(item.referenceId()))
                .forEach(item -> direct.add(item.id()));
        return transactions.values().stream()
                .filter(item -> direct.contains(item.id()) || direct.contains(item.reversalOf()))
                .sorted(Comparator.comparing(LedgerSnapshot::createdAt).thenComparing(item -> item.id().toString()))
                .toList();
    }

    /** The cursor is the position of the last item, so a page always continues after it. */
    private static <T> Map<String, Object> page(String name, List<T> items, Map<String, String> query,
            Function<T, Instant> time, Function<T, UUID> id) {
        Function<T, String> position = item -> time.apply(item) + "_" + id.apply(item);
        Comparator<T> order = Comparator.comparing(time).thenComparing(item -> id.apply(item).toString());
        String after = query.get("after");
        int size = Integer.parseInt(query.get("size"));
        List<T> sorted = items.stream()
                .filter(item -> time.apply(item).isBefore(Instant.parse(query.get("to"))))
                .filter(item -> !query.containsKey("from")
                        || !time.apply(item).isBefore(Instant.parse(query.get("from"))))
                .sorted(order).toList();
        List<T> page = sorted.stream()
                .filter(item -> after == null || isAfter(time.apply(item), id.apply(item), after))
                .limit(size).toList();
        Map<String, Object> answer = new HashMap<>();
        answer.put(name, page);
        answer.put("nextCursor", page.size() < size ? null : position.apply(page.getLast()));
        return answer;
    }

    private static boolean isAfter(Instant time, UUID id, String cursor) {
        String[] parts = cursor.split("_");
        int order = time.compareTo(Instant.parse(parts[0]));
        return order > 0 || order == 0 && id.toString().compareTo(parts[1]) > 0;
    }

    private static Map<String, String> query(String raw) {
        Map<String, String> query = new HashMap<>();
        if (raw != null) {
            for (String parameter : raw.split("&")) {
                String[] parts = parameter.split("=", 2);
                if (parts.length == 2 && !parts[1].isEmpty()) {
                    query.merge(parts[0], URLDecoder.decode(parts[1], StandardCharsets.UTF_8), (a, b) -> a + "," + b);
                }
            }
        }
        return query;
    }

    private static List<UUID> ids(Map<String, String> query, String name) {
        return query.containsKey(name) ? Arrays.stream(query.get(name).split(",")).map(UUID::fromString).toList()
                : List.of();
    }

    private void send(HttpExchange exchange, int status, Object body) throws IOException {
        byte[] bytes = json.writeValueAsBytes(body);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }
}
