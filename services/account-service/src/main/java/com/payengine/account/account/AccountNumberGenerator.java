package com.payengine.account.account;

import java.security.SecureRandom;

import org.springframework.stereotype.Component;

/**
 * Generates numbers such as {@code PE048213977105}. They are random so that they reveal
 * neither how many accounts exist nor the order in which they were opened.
 */
@Component
public class AccountNumberGenerator {

    private static final long BOUND = 1_000_000_000_000L;

    private final SecureRandom random = new SecureRandom();

    public String generate() {
        return "PE%012d".formatted(random.nextLong(BOUND));
    }
}
