package com.payengine.account.config;

import com.payengine.workspace.access.EndpointAccess;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import static com.payengine.workspace.access.CallingService.API_GATEWAY;
import static com.payengine.workspace.access.CallingService.LEDGER_SERVICE;
import static com.payengine.workspace.access.CallingService.PAYMENT_SERVICE;
import static org.springframework.http.HttpMethod.GET;
import static org.springframework.http.HttpMethod.POST;
import static org.springframework.http.HttpMethod.PUT;

/** Who may call this service. Everything else is for local development only. */
@Configuration(proxyBeanMethods = false)
class EndpointAccessConfiguration {

    @Bean
    EndpointAccess endpointAccess() {
        return new EndpointAccess()
                .allow(GET, "/internal/v1/demo-workspaces/**", API_GATEWAY)
                .allow(PUT, "/internal/v1/demo-workspaces/launches/{key}", API_GATEWAY)
                .allow(POST, "/internal/v1/demo-workspaces/{id}/*", API_GATEWAY)
                .allow(POST, "/api/v1/customers", API_GATEWAY)
                .allow(GET, "/api/v1/customers/{id}", API_GATEWAY)
                .allow(POST, "/api/v1/accounts", API_GATEWAY)
                .allow(GET, "/api/v1/simulations/**", API_GATEWAY)
                .allow(POST, "/api/v1/simulations/{scenario}/runs", API_GATEWAY)
                .allow(GET, "/api/v1/simulation-runs/**", API_GATEWAY)
                .allow(GET, "/api/v1/accounts", API_GATEWAY)
                .allow(GET, "/api/v1/accounts/{id}", API_GATEWAY, LEDGER_SERVICE, PAYMENT_SERVICE);
    }
}
