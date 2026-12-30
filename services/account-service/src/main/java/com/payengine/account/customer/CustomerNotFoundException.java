package com.payengine.account.customer;

import java.util.UUID;

public class CustomerNotFoundException extends RuntimeException {

    public CustomerNotFoundException(UUID customerId) {
        super("Customer " + customerId + " was not found.");
    }
}
