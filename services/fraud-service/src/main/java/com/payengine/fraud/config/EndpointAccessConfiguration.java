package com.payengine.fraud.config;

import com.payengine.workspace.access.EndpointAccess;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import static com.payengine.workspace.access.CallingService.ACCOUNT_SERVICE;
import static com.payengine.workspace.access.CallingService.API_GATEWAY;
import static com.payengine.workspace.access.CallingService.PAYMENT_SERVICE;
import static org.springframework.http.HttpMethod.GET;
import static org.springframework.http.HttpMethod.POST;

/** Who may call this service. Everything else is for local development only. */
@Configuration(proxyBeanMethods = false)
class EndpointAccessConfiguration {

    @Bean
    EndpointAccess endpointAccess() {
        return new EndpointAccess()
                .allow(POST, "/internal/v1/fraud/assessments", PAYMENT_SERVICE)
                .allow(GET, "/api/v1/fraud/summary", API_GATEWAY)
                .allow(GET, "/api/v1/fraud/alerts/**", API_GATEWAY, ACCOUNT_SERVICE);
    }
}
