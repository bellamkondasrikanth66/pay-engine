package com.payengine.notification.config;

import com.payengine.workspace.access.EndpointAccess;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import static com.payengine.workspace.access.CallingService.ACCOUNT_SERVICE;
import static com.payengine.workspace.access.CallingService.API_GATEWAY;
import static org.springframework.http.HttpMethod.GET;
import static org.springframework.http.HttpMethod.PATCH;

/** Who may call this service. Everything else is for local development only. */
@Configuration(proxyBeanMethods = false)
class EndpointAccessConfiguration {

    @Bean
    EndpointAccess endpointAccess() {
        return new EndpointAccess()
                .allow(GET, "/api/v1/notifications/**", API_GATEWAY, ACCOUNT_SERVICE)
                .allow(PATCH, "/api/v1/notifications/{id}/read", API_GATEWAY, ACCOUNT_SERVICE);
    }
}
