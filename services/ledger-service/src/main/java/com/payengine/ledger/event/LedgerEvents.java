package com.payengine.ledger.event;

import java.util.List;
import java.util.UUID;

import com.payengine.ledger.correlation.CorrelationId;
import com.payengine.ledger.journal.EntryType;
import com.payengine.ledger.journal.TransactionResponse;
import com.payengine.outbox.NewEvent;
import com.payengine.outbox.Outbox;

import org.springframework.stereotype.Component;

/** Announces each posted transaction, in the database transaction that posts it. */
@Component
public class LedgerEvents {

    public static final String TOPIC = "payengine.ledger.events.v1";

    private static final int SCHEMA_VERSION = 1;

    private final Outbox outbox;

    LedgerEvents(Outbox outbox) {
        this.outbox = outbox;
    }

    /**
     * A reversal belongs to the transaction that it reverses. Both events then have the same
     * Kafka key, so consumers never see a reversal before its original.
     */
    public void posted(TransactionResponse transaction) {
        UUID aggregate = transaction.reversalOf() == null ? transaction.id() : transaction.reversalOf();
        outbox.append(new NewEvent(TOPIC, "LEDGER_TRANSACTION", aggregate, transaction.type() + "_POSTED",
                SCHEMA_VERSION, CorrelationId.current(), transaction.createdAt(), Payload.of(transaction)));
    }

    /**
     * The caller's description is left out, because it might contain personal data.
     *
     * @param amount a decimal string, so that no JSON reader can round it
     */
    record Payload(
            UUID transactionId,
            UUID referenceId,
            String amount,
            String currency,
            UUID reversalOf,
            List<Entry> entries) {

        /** Either the customer account's ID or the system account's code is present. */
        record Entry(UUID accountId, String accountCode, EntryType entryType, String amount) {
        }

        private static Payload of(TransactionResponse transaction) {
            return new Payload(transaction.id(), transaction.referenceId(), transaction.amount().toPlainString(),
                    transaction.currency().name(), transaction.reversalOf(), transaction.entries().stream()
                            .map(entry -> new Entry(entry.accountId(), entry.accountCode(), entry.entryType(),
                                    entry.amount().toPlainString()))
                            .toList());
        }
    }
}
