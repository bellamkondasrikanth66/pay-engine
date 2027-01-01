package com.payengine.ledger.metrics;

import java.time.Duration;

import com.payengine.ledger.exception.ErrorCode;
import com.payengine.ledger.journal.TransactionType;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

import org.springframework.stereotype.Component;

/**
 * Counts since the start of this instance. They show how the ledger works, and not what it contains:
 * only the journal says how much money was moved.
 */
@Component
public class LedgerMetrics {

    private final MeterRegistry registry;

    public LedgerMetrics(MeterRegistry registry) {
        this.registry = registry;
        // Registered at once, so that all of them are visible before the first posting.
        for (TransactionType type : TransactionType.values()) {
            postings(type);
        }
        replays();
        contention();
        refusals(ErrorCode.INSUFFICIENT_FUNDS);
        checks(true);
        checks(false);
    }

    /** Call it after the commit. */
    public void posted(TransactionType type, Duration duration) {
        postings(type).record(duration);
    }

    public void replayed() {
        replays().increment();
    }

    public void contended() {
        contention().increment();
    }

    public void refused(ErrorCode code) {
        refusals(code).increment();
    }

    /** A check covers one workspace. A result without errors says nothing about the other ones. */
    public void checked(boolean consistent) {
        checks(consistent).increment();
    }

    private Timer postings(TransactionType type) {
        return Timer.builder("payengine.ledger.postings")
                .description("Committed postings and how long they took, including repetitions after contention")
                .tag("type", type.name()).register(registry);
    }

    private Counter replays() {
        return Counter.builder("payengine.ledger.postings.replayed")
                .description("Requests that were answered with an earlier posting").register(registry);
    }

    private Counter contention() {
        return Counter.builder("payengine.ledger.postings.contention")
                .description("Transactions that were repeated because of database contention").register(registry);
    }

    private Counter refusals(ErrorCode code) {
        return Counter.builder("payengine.ledger.requests.refused").description("Requests that were not accepted")
                .tag("code", code.name()).register(registry);
    }

    private Counter checks(boolean consistent) {
        return Counter.builder("payengine.ledger.integrity.checks")
                .description("Checks of the whole journal of a workspace against its balances")
                .tag("result", consistent ? "CONSISTENT" : "VIOLATED").register(registry);
    }
}
