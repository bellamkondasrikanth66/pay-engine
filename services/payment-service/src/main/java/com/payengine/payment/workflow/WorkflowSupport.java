package com.payengine.payment.workflow;

import java.time.Clock;

import com.payengine.observability.Spans;

import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;

/** What every workflow needs. */
@Component
public record WorkflowSupport(PaymentAttemptRepository attempts, PlatformTransactionManager transactionManager,
        Clock clock, RecoveryProperties recovery, Spans spans) {
}
