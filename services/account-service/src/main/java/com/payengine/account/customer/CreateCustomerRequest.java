package com.payengine.account.customer;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record CreateCustomerRequest(
        @NotBlank
        @Size(max = 100)
        @Pattern(regexp = NO_CONTROL_CHARACTERS, message = "must not contain control characters")
        @Schema(example = "John")
        String firstName,

        @NotBlank
        @Size(max = 100)
        @Pattern(regexp = NO_CONTROL_CHARACTERS, message = "must not contain control characters")
        @Schema(example = "Smith")
        String lastName,

        // ASCII only, so that Java and PostgreSQL always agree on the lowercase form.
        @NotBlank
        @Size(max = 254)
        @Email
        @Pattern(regexp = "\\p{ASCII}*", message = "must contain only ASCII characters")
        @Schema(example = "john.smith@example.com", description = "Unique regardless of case")
        String email) {

    private static final String NO_CONTROL_CHARACTERS = "\\P{Cntrl}*";

    /** Surrounding whitespace is not significant, so remove it before validation. */
    public CreateCustomerRequest {
        firstName = strip(firstName);
        lastName = strip(lastName);
        email = strip(email);
    }

    private static String strip(String value) {
        return value == null ? null : value.strip();
    }
}
