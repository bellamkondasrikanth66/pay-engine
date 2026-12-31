package com.payengine.payment.config;

import java.time.Clock;

import com.payengine.payment.payment.DemoPaymentLimits;
import com.payengine.payment.review.ReviewProperties;
import com.payengine.payment.workflow.RecoveryProperties;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({RecoveryProperties.class, ReviewProperties.class, DemoPaymentLimits.class})
class ApplicationConfiguration {

    /** Injected wherever a time is compared or stored, so that tests can control it. */
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
