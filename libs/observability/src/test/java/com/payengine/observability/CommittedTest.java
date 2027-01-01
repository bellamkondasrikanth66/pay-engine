package com.payengine.observability;

import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

class CommittedTest {

    private final AtomicInteger counted = new AtomicInteger();

    private final TransactionTemplate transaction = new TransactionTemplate(new NoDatabase());

    @Test
    void aTransactionCountsWhenItIsCommitted() {
        transaction.executeWithoutResult(status -> {
            Committed.count(counted::incrementAndGet);
            assertThat(counted).as("it could still fail").hasValue(0);
        });
        assertThat(counted).hasValue(1);
    }

    @Test
    void whatIsRolledBackDoesNotCount() {
        transaction.executeWithoutResult(status -> {
            Committed.count(counted::incrementAndGet);
            status.setRollbackOnly();
        });
        assertThat(counted).hasValue(0);
    }

    @Test
    void withoutATransactionItCountsAtOnce() {
        Committed.count(counted::incrementAndGet);
        assertThat(counted).hasValue(1);
    }

    @Test
    void aFailedMeasurementDoesNotAffectTheCaller() {
        assertThatCode(() -> transaction.executeWithoutResult(status -> Committed.count(() -> {
            throw new IllegalStateException("Too many time series");
        }))).doesNotThrowAnyException();
    }

    private static class NoDatabase extends AbstractPlatformTransactionManager {

        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
        }
    }
}
