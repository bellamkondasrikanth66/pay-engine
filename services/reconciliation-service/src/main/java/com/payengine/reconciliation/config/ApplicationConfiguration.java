package com.payengine.reconciliation.config;

import java.time.Clock;

import javax.sql.DataSource;

import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.support.SQLErrorCodeSQLExceptionTranslator;
import org.springframework.jdbc.support.SQLExceptionTranslator;

@Configuration(proxyBeanMethods = false)
@ConfigurationPropertiesScan("com.payengine.reconciliation")
class ApplicationConfiguration {

    /** Injected wherever a time is stored, so that tests can control it. */
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    /** Unlike the default, it recognises PostgreSQL's code for a lock that took too long. */
    @Bean
    SQLExceptionTranslator exceptionTranslator(DataSource dataSource) {
        return new SQLErrorCodeSQLExceptionTranslator(dataSource);
    }
}
