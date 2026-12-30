package com.payengine.payment.client;

import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * The parts of an account service response that payments need. The status and currency
 * are plain text so that a value added there later is refused here instead of failing to parse.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ExternalAccount(UUID id, String currency, String status) {

    public boolean isActive() {
        return "ACTIVE".equals(status);
    }
}
