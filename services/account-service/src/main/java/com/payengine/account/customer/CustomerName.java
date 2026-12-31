package com.payengine.account.customer;

import java.util.UUID;

/** Only what is needed to show whom an account belongs to. */
public record CustomerName(UUID customerId, String firstName, String lastName) {

    public String fullName() {
        return firstName + " " + lastName;
    }
}
