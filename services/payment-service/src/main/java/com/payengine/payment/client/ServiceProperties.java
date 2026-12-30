package com.payengine.payment.client;

import java.net.URI;
import java.time.Duration;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** Where the other services are and how long to wait for them. */
@Validated
@ConfigurationProperties("payengine")
record ServiceProperties(@Valid @NotNull Endpoint accountService, @Valid @NotNull Endpoint fraudService,
        @Valid @NotNull Endpoint ledgerService) {

    record Endpoint(@NotNull URI url, @NotNull Duration connectTimeout, @NotNull Duration responseTimeout) {
    }
}
