package com.payengine.ledger.config;

import com.payengine.workspace.access.EndpointAccess;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import static com.payengine.workspace.access.CallingService.ACCOUNT_SERVICE;
import static com.payengine.workspace.access.CallingService.API_GATEWAY;
import static com.payengine.workspace.access.CallingService.PAYMENT_SERVICE;
import static com.payengine.workspace.access.CallingService.RECONCILIATION_SERVICE;
import static org.springframework.http.HttpMethod.GET;
import static org.springframework.http.HttpMethod.POST;

/** Who may call this service. Everything else is for local development only. */
@Configuration(proxyBeanMethods = false)
class EndpointAccessConfiguration {

    @Bean
    EndpointAccess endpointAccess() {
        return new EndpointAccess()
                .allow(POST, "/internal/v1/ledger/accounts", ACCOUNT_SERVICE)
                .allow(POST, "/internal/v1/ledger/deposits", ACCOUNT_SERVICE)
                .allow(POST, "/internal/v1/ledger/transfers", PAYMENT_SERVICE)
                .allow(POST, "/internal/v1/ledger/transactions/{id}/reverse", PAYMENT_SERVICE)
                .allow(GET, "/internal/v1/ledger/postings/{referenceId}", PAYMENT_SERVICE)
                .allow(GET, "/internal/v1/ledger/verification/**", RECONCILIATION_SERVICE, ACCOUNT_SERVICE)
                .allow(GET, "/api/v1/ledger/**", API_GATEWAY, ACCOUNT_SERVICE);
    }
}
