package com.payengine.account.wallet;

import com.payengine.observability.SampledGauges;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;

import org.springframework.stereotype.Component;

/** Whether new accounts get their wallets. */
@Component
class WalletMetrics {

    private final Counter opened;

    private final Counter postponed;

    WalletMetrics(MeterRegistry registry, SampledGauges gauges, WalletRequests requests) {
        this.opened = attempts(registry, "OPENED");
        this.postponed = attempts(registry, "POSTPONED");
        gauges.from(requests::backlog)
                .gauge("payengine.wallets.pending", "Accounts that do not have a wallet yet",
                        WalletRequests.Backlog::pending)
                .gauge("payengine.wallets.pending.age", "How long the oldest of them has been waiting", "seconds",
                        Tags.empty(), backlog -> backlog.oldestAge().toMillis() / 1000.0);
    }

    void opened() {
        opened.increment();
    }

    /** The attempt failed and will be repeated. */
    void postponed() {
        postponed.increment();
    }

    private static Counter attempts(MeterRegistry registry, String outcome) {
        return Counter.builder("payengine.wallets.attempts").tag("outcome", outcome)
                .description("Attempts to open the wallet of an account").register(registry);
    }
}
