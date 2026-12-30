package com.payengine.reconciliation.verification;

import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/** Can be switched off, for example in tests that decide themselves when something is verified. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnBooleanProperty("payengine.verification.enabled")
@EnableScheduling
class VerificationScheduler {

    private final VerificationWorker worker;

    VerificationScheduler(VerificationWorker worker) {
        this.worker = worker;
    }

    @Scheduled(fixedDelayString = "${payengine.verification.poll-interval}")
    void verifyDueSubjects() {
        worker.verifyDueSubjects();
    }
}
