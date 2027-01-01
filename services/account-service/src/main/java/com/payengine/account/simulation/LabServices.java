package com.payengine.account.simulation;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

import com.payengine.account.demo.DemoStepException;
import com.payengine.account.demo.ServiceCalls;
import com.payengine.account.demo.ServiceCalls.Answer;
import com.payengine.account.demo.ServiceCalls.Service;
import com.payengine.account.simulation.SimulationEvidence.LedgerRecord;
import com.payengine.account.simulation.SimulationEvidence.PaymentRecord;
import com.payengine.account.simulation.SimulationEvidence.SentRequest;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** What a simulation asks of the other services, in the workspace of the current thread. */
@Component
class LabServices {

    private static final String ALLOWANCE = "/internal/v1/demo-allowance";

    private static final String VERIFICATION = "/internal/v1/payments/verification";

    private final ServiceCalls calls;

    LabServices(ServiceCalls calls) {
        this.calls = calls;
    }

    /** How many payments the visitor can still make. */
    int paymentsLeft() {
        JsonNode allowance = calls.get(Service.PAYMENT, ALLOWANCE).expectSuccess();
        return required(allowance, "maxPayments").asInt() - required(allowance, "usedPayments").asInt();
    }

    /** Takes the payments of a run from the visitor's allowance. Repeating it takes nothing more. */
    void reserve(UUID run, int payments) {
        Answer answer = calls.send(Service.PAYMENT, HttpMethod.PUT, ALLOWANCE + "/simulations/{run}", Map.of(),
                Map.of("payments", payments), run);
        if (answer.status().isSameCodeAs(HttpStatus.CONFLICT)) {
            throw new SimulationEndedException(answer.body().path("code").asString("").equals("WORKSPACE_ENDED")
                    ? SimulationProblem.WORKSPACE_ENDED : SimulationProblem.PAYMENT_LIMIT_REACHED);
        }
        answer.expectSuccess();
    }

    /** @param failure null for a payment that is like every other one */
    Sent pay(int number, String key, PaymentOrder order, ControlledFailure failure) {
        Map<String, String> headers = new HashMap<>(Map.of("Idempotency-Key", key));
        if (failure != null) {
            headers.put(ControlledFailure.HEADER, failure.name());
        }
        return send(number, "Payment", "payment", "/api/v1/payments", headers, Map.of(
                "sourceAccountId", order.source(), "destinationAccountId", order.destination(),
                "amount", order.amount(), "currency", "USD", "description", order.description()));
    }

    Sent refund(int number, String key, UUID payment) {
        return send(number, "Refund", "refund", "/api/v1/payments/{id}/refund", Map.of("Idempotency-Key", key),
                Map.of("reason", "Simulation: the customer returned the item"), payment);
    }

    private Sent send(int number, String action, String resource, String path, Map<String, String> headers,
            Object body, Object... variables) {
        Instant sentAt = Instant.now();
        Answer answer = calls.send(Service.PAYMENT, HttpMethod.POST, path, headers, body, variables);
        long duration = Duration.between(sentAt, Instant.now()).toMillis();
        JsonNode problem = answer.body();
        boolean refused = !answer.status().is2xxSuccessful();
        // A refusal describes the payment that it is about. Everything else is not an answer to this request.
        JsonNode created = refused ? problem.path(resource) : problem;
        String code = refused ? problem.path("code").asString(null) : null;
        if ("WORKSPACE_ENDED".equals(code)) {
            throw new SimulationEndedException(SimulationProblem.WORKSPACE_ENDED);
        }
        if (!created.isObject() && !answer.status().isSameCodeAs(HttpStatus.CONFLICT)) {
            answer.expectSuccess();
        }
        boolean duplicate = Boolean.parseBoolean(answer.headers().getFirst("Idempotent-Replayed"));
        return new Sent(new SentRequest(number, action, answer.status().value(), duplicate, code, duration, sentAt),
                created.isObject() ? id(created, "id") : null);
    }

    PaymentRecord payment(UUID id) {
        JsonNode payment = calls.get(Service.PAYMENT, "/api/v1/payments/{id}", id).expectSuccess();
        JsonNode links = verification(id);
        return new PaymentRecord(id, text(payment, "paymentReference"), money(payment, "amount"),
                text(payment, "status"), optionalText(payment, "failureCode"),
                optionalId(links, "ledgerTransactionId"), instant(payment, "createdAt"));
    }

    /** The same payment with everything that identifies it in the ledger, including its refunds. */
    JsonNode verification(UUID payment) {
        return calls.get(Service.PAYMENT, VERIFICATION + "/{id}", payment).expectSuccess();
    }

    /** Every payment that this account has sent, found by the account and not by the answers to the requests. */
    List<UUID> paymentsFrom(UUID account) {
        return list(calls.get(Service.PAYMENT, "/api/v1/payments?accountId={id}&size=50&sort=createdAt,asc", account)
                .expectSuccess(), "content", payment -> id(payment, "id"));
    }

    /** Oldest first. */
    List<StatusChange> history(UUID payment) {
        JsonNode changes = calls.get(Service.PAYMENT, "/api/v1/payments/{id}/history", payment).expectSuccess();
        return changes.values().stream().map(change -> new StatusChange(optionalText(change, "previousStatus"),
                text(change, "newStatus"), optionalText(change, "reasonCode"), optionalText(change, "description"),
                instant(change, "occurredAt"))).toList();
    }

    List<PublishedEvent> events(UUID payment) {
        JsonNode events = calls.get(Service.PAYMENT, VERIFICATION + "/{id}/events", payment).expectSuccess();
        return events.values().stream().map(event -> new PublishedEvent(text(event, "type"),
                instant(event, "storedAt"), optionalInstant(event, "publishedAt"))).toList();
    }

    BigDecimal balance(UUID account) {
        return money(calls.get(Service.LEDGER, "/api/v1/ledger/accounts/{id}/balance", account).expectSuccess(),
                "balance");
    }

    /** Transfers and reversals of an account. The ledger is asked, and not the service that requested them. */
    List<LedgerRecord> ledgerTransactions(UUID account) {
        return list(calls.get(Service.LEDGER, "/api/v1/ledger/accounts/{id}/entries?size=50", account).expectSuccess(),
                "content", Function.<JsonNode>identity()).stream()
                .filter(entry -> !text(entry, "transactionType").equals("DEPOSIT"))
                .map(entry -> new LedgerRecord(id(entry, "transactionId"), text(entry, "transactionType"),
                        money(entry, "amount"), null, instant(entry, "createdAt")))
                .toList();
    }

    /** The transaction that this one reverses, or null. */
    UUID reversedBy(UUID transaction) {
        return optionalId(calls.get(Service.LEDGER, "/api/v1/ledger/transactions/{id}", transaction).expectSuccess(),
                "reversalOf");
    }

    List<Alert> alerts(UUID payment) {
        return list(calls.get(Service.FRAUD, "/api/v1/fraud/alerts?paymentId={id}", payment).expectSuccess(),
                "content", alert -> new Alert(text(alert, "severity"), instant(alert, "createdAt")));
    }

    List<Notice> notifications(UUID account, UUID payment) {
        return list(calls.get(Service.NOTIFICATION, "/api/v1/notifications/accounts/{id}?size=50", account)
                .expectSuccess(), "content", Function.<JsonNode>identity()).stream()
                .filter(notice -> payment.equals(optionalId(notice, "paymentId")))
                .map(notice -> new Notice(text(notice, "type"), instant(notice, "createdAt"))).toList();
    }

    JsonNode ledgerIntegrity() {
        return calls.get(Service.LEDGER, "/internal/v1/ledger/verification/integrity").expectSuccess();
    }

    JsonNode scanLedger(Instant to, int size) {
        return calls.get(Service.LEDGER, "/internal/v1/ledger/verification/transactions?to={to}&size={size}", to, size)
                .expectSuccess();
    }

    JsonNode relatedLedgerTransactions(List<String> references) {
        return calls.get(Service.LEDGER, "/internal/v1/ledger/verification/transactions/related?referenceId={ids}",
                String.join(",", references)).expectSuccess();
    }

    JsonNode scanPayments(Instant to, int size) {
        return calls.get(Service.PAYMENT, VERIFICATION + "?to={to}&size={size}", to, size).expectSuccess();
    }

    JsonNode reconciliationSummary() {
        return calls.get(Service.RECONCILIATION, "/api/v1/reconciliation/summary").expectSuccess();
    }

    static <T> List<T> list(JsonNode answer, String property, Function<JsonNode, T> read) {
        return required(answer, property).values().stream().map(read).toList();
    }

    static String text(JsonNode node, String property) {
        return required(node, property).asString();
    }

    static String optionalText(JsonNode node, String property) {
        return node.path(property).isString() ? node.path(property).asString() : null;
    }

    static UUID id(JsonNode node, String property) {
        return UUID.fromString(text(node, property));
    }

    static UUID optionalId(JsonNode node, String property) {
        String text = optionalText(node, property);
        return text == null ? null : UUID.fromString(text);
    }

    static Instant instant(JsonNode node, String property) {
        return Instant.parse(text(node, property));
    }

    private static Instant optionalInstant(JsonNode node, String property) {
        String text = optionalText(node, property);
        return text == null ? null : Instant.parse(text);
    }

    static BigDecimal money(JsonNode node, String property) {
        return required(node, property).asDecimal().setScale(2, RoundingMode.UNNECESSARY);
    }

    /** An answer without an expected value proves nothing, so it must not look like a normal one. */
    private static JsonNode required(JsonNode node, String property) {
        JsonNode value = node.path(property);
        if (value.isMissingNode() || value.isNull()) {
            throw new DemoStepException("INCOMPLETE_ANSWER");
        }
        return value;
    }

    record PaymentOrder(UUID source, UUID destination, BigDecimal amount, String description) {
    }

    /** @param resourceId the payment or refund, or null if the answer does not name one */
    record Sent(SentRequest request, UUID resourceId) {
    }

    record StatusChange(String from, String to, String code, String description, Instant at) {
    }

    /** @param publishedAt null as long as it waits */
    record PublishedEvent(String type, Instant storedAt, Instant publishedAt) {
    }

    record Alert(String severity, Instant at) {
    }

    record Notice(String type, Instant at) {
    }
}
