package com.payengine.account.customer;

import java.time.Instant;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;

public record CustomerResponse(
        UUID id,
        @Schema(example = "John") String firstName,
        @Schema(example = "Smith") String lastName,
        @Schema(example = "john.smith@example.com") String email,
        Instant createdAt,
        Instant updatedAt) {

    static CustomerResponse from(Customer customer) {
        return new CustomerResponse(
                customer.getId(),
                customer.getFirstName(),
                customer.getLastName(),
                customer.getEmail(),
                customer.getCreatedAt(),
                customer.getUpdatedAt());
    }
}
