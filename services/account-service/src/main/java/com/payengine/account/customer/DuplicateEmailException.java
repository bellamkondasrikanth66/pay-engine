package com.payengine.account.customer;

public class DuplicateEmailException extends RuntimeException {

    public DuplicateEmailException(Throwable cause) {
        super("A customer with this email address already exists.", cause);
    }
}
