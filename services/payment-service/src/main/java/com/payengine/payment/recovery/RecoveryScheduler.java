package com.payengine.payment.recovery;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@EnableScheduling
@ConditionalOnProperty("payengine.recovery.enabled")
class RecoveryScheduler {

    private final RecoveryWorker worker;

    RecoveryScheduler(RecoveryWorker worker) {
        this.worker = worker;
    }

    @Scheduled(fixedDelayString = "${payengine.recovery.poll-interval}")
    void poll() {
        worker.recoverDueWork();
    }
}
