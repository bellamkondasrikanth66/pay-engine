package com.payengine.notification.config;

import java.time.Clock;

import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@ConfigurationPropertiesScan("com.payengine.notification")
class ApplicationConfiguration {

    /** Injected wherever a time is stored, so that tests can control it. */
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
