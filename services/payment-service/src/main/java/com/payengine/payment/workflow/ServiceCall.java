package com.payengine.payment.workflow;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.function.Supplier;

import com.payengine.payment.client.ServiceResult;

/** A finished call to another service, with what is needed to record it. */
public record ServiceCall<T>(OperationType operation, ServiceResult<T> result, Instant startedAt,
        Instant finishedAt, long durationMs) {

    static <T> ServiceCall<T> make(OperationType operation, Clock clock, Supplier<ServiceResult<T>> call) {
        Instant startedAt = clock.instant().truncatedTo(ChronoUnit.MICROS);
        long start = System.nanoTime();
        ServiceResult<T> result = call.get();
        long durationMs = (System.nanoTime() - start) / 1_000_000;
        return new ServiceCall<>(operation, result, startedAt, clock.instant().truncatedTo(ChronoUnit.MICROS),
                durationMs);
    }

    public enum OperationType {
        ACCOUNT_VALIDATION("account.validate"),
        FRAUD_ASSESSMENT("fraud.assess"),
        LEDGER_TRANSFER("ledger.post"),
        LEDGER_REVERSAL("ledger.post"),
        LEDGER_LOOKUP("ledger.look-up");

        private final String spanName;

        OperationType(String spanName) {
            this.spanName = spanName;
        }

        String spanName() {
            return spanName;
        }
    }
}
