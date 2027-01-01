package com.payengine.account.simulation;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import tools.jackson.databind.JsonNode;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Compares all payments of the current workspace with all of its ledger transactions. A demo
 * workspace is small by its limits, so one page of each is enough. A larger one is refused instead
 * of being examined in part.
 */
@Component
class LedgerComparison {

    private static final int MAX_RECORDS = 500;

    /** These can still change while the records are read. */
    private static final Set<String> UNFINISHED = Set.of("INITIATED", "VALIDATING", "PROCESSING", "RETRY_SCHEDULED",
            "PENDING_CONFIRMATION", "REFUND_PENDING", "MANUAL_REVIEW");

    private static final Set<String> NEVER_POSTED = Set.of("REJECTED", "FAILED", "FRAUD_REVIEW");

    private final LabServices services;

    private final JdbcClient jdbc;

    LedgerComparison(LabServices services, JdbcClient jdbc) {
        this.services = services;
        this.jdbc = jdbc;
    }

    Scope compare(Instant to) {
        // The ledger first: every posting that it knows then belongs to a payment that exists already.
        JsonNode ledgerPage = services.scanLedger(to, MAX_RECORDS);
        JsonNode paymentPage = services.scanPayments(to, MAX_RECORDS);
        if (ledgerPage.path("nextCursor").isString() || paymentPage.path("nextCursor").isString()) {
            return Scope.incomplete();
        }
        Map<String, JsonNode> postings = new HashMap<>();
        ledgerPage.path("transactions").values()
                .forEach(transaction -> postings.put(LabServices.text(transaction, "referenceId"), transaction));
        List<JsonNode> payments = paymentPage.path("payments").values().stream().toList();
        addLatePostings(postings, payments);

        long missingTransfers = 0;
        long missingReversals = 0;
        long unauthorized = 0;
        long unfinished = 0;
        Set<String> explained = new HashSet<>();
        for (JsonNode payment : payments) {
            String status = LabServices.text(payment, "status");
            String reference = LabServices.optionalText(payment, "ledgerReferenceId");
            JsonNode transfer = reference == null ? null : postings.get(reference);
            explained.add(reference);
            if (UNFINISHED.contains(status)) {
                unfinished++;
            }
            else if (NEVER_POSTED.contains(status)) {
                unauthorized += transfer == null ? 0 : 1;
            }
            else if (!isTransferOf(payment, transfer)) {
                missingTransfers++;
            }
            for (JsonNode refund : payment.path("refunds").values()) {
                String refundReference = LabServices.optionalText(refund, "ledgerReferenceId");
                explained.add(refundReference);
                boolean completed = LabServices.text(refund, "status").equals("COMPLETED");
                if (completed && !isReversalOf(refund, postings.get(refundReference))) {
                    missingReversals++;
                }
            }
        }
        long unexplained = postings.entrySet().stream()
                .filter(posting -> !LabServices.text(posting.getValue(), "type").equals("DEPOSIT"))
                .filter(posting -> !explained.contains(posting.getKey())).count();
        return new Scope(payments.size(), postings.size(), missingTransfers, missingReversals, unauthorized,
                unexplained, countForeign(postings, payments), unfinished);
    }

    /** A payment can have completed between the two readings. Its posting is looked up, and not called missing. */
    private void addLatePostings(Map<String, JsonNode> postings, List<JsonNode> payments) {
        List<String> missing = payments.stream()
                .filter(payment -> !NEVER_POSTED.contains(LabServices.text(payment, "status")))
                .flatMap(payment -> Stream.concat(
                        Stream.ofNullable(LabServices.optionalText(payment, "ledgerReferenceId")),
                        payment.path("refunds").values().stream()
                                .map(refund -> LabServices.optionalText(refund, "ledgerReferenceId"))
                                .filter(Objects::nonNull)))
                .filter(reference -> !postings.containsKey(reference)).limit(100).toList();
        if (!missing.isEmpty()) {
            services.relatedLedgerTransactions(missing).values()
                    .forEach(found -> postings.put(LabServices.text(found, "referenceId"), found));
        }
    }

    private static boolean isTransferOf(JsonNode payment, JsonNode posting) {
        return posting != null && LabServices.text(posting, "type").equals("TRANSFER")
                && amount(payment).compareTo(amount(posting)) == 0
                && LabServices.id(payment, "sourceAccountId")
                        .equals(LabServices.optionalId(posting, "debitedAccountId"))
                && LabServices.id(payment, "destinationAccountId")
                        .equals(LabServices.optionalId(posting, "creditedAccountId"));
    }

    private static boolean isReversalOf(JsonNode refund, JsonNode posting) {
        return posting != null && LabServices.text(posting, "type").equals("REVERSAL")
                && amount(refund).compareTo(amount(posting)) == 0
                && LabServices.id(refund, "originalLedgerTransactionId")
                        .equals(LabServices.optionalId(posting, "reversalOf"));
    }

    private static BigDecimal amount(JsonNode node) {
        return LabServices.money(node, "amount");
    }

    /** Records about accounts that this service does not have in the same workspace. */
    private long countForeign(Map<String, JsonNode> postings, List<JsonNode> payments) {
        Set<UUID> known = new HashSet<>(jdbc.sql("SELECT id FROM accounts").query(UUID.class).list());
        long foreign = postings.values().stream().filter(posting ->
                isForeign(posting, "debitedAccountId", known) || isForeign(posting, "creditedAccountId", known)).count();
        return foreign + payments.stream().filter(payment ->
                isForeign(payment, "sourceAccountId", known) || isForeign(payment, "destinationAccountId", known))
                .count();
    }

    private static boolean isForeign(JsonNode record, String property, Set<UUID> known) {
        UUID account = LabServices.optionalId(record, property);
        return account != null && !known.contains(account);
    }

    /** Numbers of records. A result is null if the workspace is too large to be examined completely. */
    record Scope(long payments, long transactions, Long missingTransfers, Long missingReversals,
            Long unauthorizedPostings, Long unexplainedPostings, Long foreignRecords, long unfinished) {

        static Scope incomplete() {
            return new Scope(0, 0, null, null, null, null, null, 0);
        }
    }
}
