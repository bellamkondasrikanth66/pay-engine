package com.payengine.reconciliation.event;

import java.io.IOException;
import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.ExponentialBackOffWithMaxRetries;
import org.springframework.kafka.support.LoggingProducerListener;
import org.springframework.kafka.support.ProducerListener;
import org.springframework.util.backoff.BackOff;
import org.springframework.util.backoff.ExponentialBackOff;

/** Decides what happens to an event that could not be handled. */
@Configuration(proxyBeanMethods = false)
class ErrorHandlingConfiguration {

    /**
     * There are three cases. An invalid event is dead-lettered at once. An unavailable database
     * affects every event, so the consumer waits for it instead of dead-lettering valid ones.
     * Anything else gets a limited number of attempts and is then dead-lettered.
     */
    @Bean
    DefaultErrorHandler errorHandler(DeadLetters deadLetters, ConsumerProperties properties) {
        ExponentialBackOffWithMaxRetries limited = new ExponentialBackOffWithMaxRetries(properties.maxAttempts() - 1);
        DefaultErrorHandler handler = new DefaultErrorHandler(deadLetters, configure(limited, properties));
        handler.addNotRetryableExceptions(InvalidEventException.class);
        handler.setBackOffFunction((record, failure) -> isDatabaseUnavailable(failure)
                ? configure(new ExponentialBackOff(), properties)
                : null);
        return handler;
    }

    /** Replaces Spring's default, which would write the content of failed events to the log. */
    @Bean
    ProducerListener<Object, Object> producerListener() {
        LoggingProducerListener<Object, Object> listener = new LoggingProducerListener<>();
        listener.setIncludeContents(false);
        return listener;
    }

    private static BackOff configure(ExponentialBackOff backOff, ConsumerProperties properties) {
        backOff.setInitialInterval(properties.initialDelay().toMillis());
        backOff.setMultiplier(2);
        backOff.setMaxInterval(properties.maxDelay().toMillis());
        return backOff;
    }

    static boolean isDatabaseUnavailable(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            // The database is the only thing the listener does input and output with.
            if (cause instanceof SQLTransientConnectionException || cause instanceof IOException
                    || cause instanceof SQLException sql && isConnectionProblem(sql.getSQLState())) {
                return true;
            }
        }
        return false;
    }

    /** Connection exceptions, exhausted resources, and a server that is shutting down or starting. */
    private static boolean isConnectionProblem(String sqlState) {
        return sqlState != null
                && (sqlState.startsWith("08") || sqlState.startsWith("53") || sqlState.startsWith("57P"));
    }
}
