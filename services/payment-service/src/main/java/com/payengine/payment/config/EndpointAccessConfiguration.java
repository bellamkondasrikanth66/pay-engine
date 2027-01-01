package com.payengine.payment.config;

import com.payengine.workspace.access.EndpointAccess;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import static com.payengine.workspace.access.CallingService.ACCOUNT_SERVICE;
import static com.payengine.workspace.access.CallingService.API_GATEWAY;
import static com.payengine.workspace.access.CallingService.RECONCILIATION_SERVICE;
import static org.springframework.http.HttpMethod.GET;
import static org.springframework.http.HttpMethod.POST;
import static org.springframework.http.HttpMethod.PUT;

/** Who may call this service. Everything else is for local development only. */
@Configuration(proxyBeanMethods = false)
class EndpointAccessConfiguration {

    @Bean
    EndpointAccess endpointAccess() {
        return new EndpointAccess()
                .allow(POST, "/api/v1/payments", API_GATEWAY, ACCOUNT_SERVICE)
                .allow(POST, "/api/v1/payments/{id}/refund", API_GATEWAY, ACCOUNT_SERVICE)
                .allow(GET, "/api/v1/payments/**", API_GATEWAY, ACCOUNT_SERVICE)
                .allow(GET, "/api/v1/refunds/{id}", API_GATEWAY)
                .allow(GET, "/internal/v1/payments/verification/**", RECONCILIATION_SERVICE, ACCOUNT_SERVICE)
                .allow(GET, "/internal/v1/demo-allowance", ACCOUNT_SERVICE)
                .allow(PUT, "/internal/v1/demo-allowance/simulations/{runId}", ACCOUNT_SERVICE);
    }
}
