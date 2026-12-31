package com.payengine.account.demo;

import java.util.List;
import java.util.Locale;
import java.util.Set;

import com.payengine.account.account.AccountType;

import static com.payengine.account.account.AccountType.CHECKING;
import static com.payengine.account.account.AccountType.SAVINGS;

/**
 * What a new workspace starts with: 25,000 virtual dollars, and one payment for every outcome that
 * a visitor should see. All of it goes through the same business logic as the visitor's own
 * requests. No customer sends more than two payments, so the fraud rules still leave room for more.
 */
final class DemoContent {

    static final List<Person> PEOPLE = List.of(
            new Person("Alex", "Morgan", List.of(new Balance(CHECKING, "8000.00"), new Balance(SAVINGS, null))),
            new Person("Sarah", "Mitchell", List.of(new Balance(CHECKING, "6000.00"))),
            new Person("Daniel", "Carter", List.of(new Balance(CHECKING, "5000.00"))),
            new Person("Olivia", "Bennett", List.of(new Balance(CHECKING, "3000.00"), new Balance(SAVINGS, "1000.00"))),
            new Person("Ethan", "Brooks", List.of(new Balance(CHECKING, "2000.00"))));

    static final List<Payment> PAYMENTS = List.of(
            new Payment("Alex", "Sarah", CHECKING, "250.00", "Shared apartment costs", "COMPLETED", null),
            new Payment("Sarah", "Daniel", CHECKING, "120.50", "Concert tickets", "COMPLETED", null),
            new Payment("Daniel", "Olivia", CHECKING, "75.25", "Team lunch", "COMPLETED", null),
            new Payment("Olivia", "Alex", CHECKING, "340.00", "Camera equipment", "COMPLETED", "Item was returned"),
            // More than the balance.
            new Payment("Ethan", "Olivia", CHECKING, "2500.00", "Used car deposit", "REJECTED", null),
            // Large enough for a review.
            new Payment("Sarah", "Ethan", CHECKING, "5000.00", "Home renovation", "FRAUD_REVIEW", null),
            new Payment("Alex", "Alex", SAVINGS, "1000.00", "Monthly savings", "COMPLETED", null),
            // Large enough to be refused by the fraud rules.
            new Payment("Daniel", "Ethan", CHECKING, "10000.00", "Equipment purchase", "REJECTED", null));

    /** Two for each transfer and for the refund, one for each payment that did not succeed. */
    static final int NOTIFICATIONS = 15;

    /** The newest one of each type stays unread. */
    static final Set<String> UNREAD = Set.of("PAYMENT_RECEIVED", "PAYMENT_REJECTED", "PAYMENT_HELD_FOR_REVIEW",
            "REFUND_RECEIVED");

    private DemoContent() {
    }

    /** @param deposit null for an account that starts empty */
    record Balance(AccountType type, String deposit) {
    }

    record Person(String firstName, String lastName, List<Balance> balances) {

        String email() {
            return (firstName + "." + lastName + "@example.com").toLowerCase(Locale.ROOT);
        }
    }

    /** @param refundReason null if the payment is not refunded */
    record Payment(String from, String to, AccountType destination, String amount, String description,
            String outcome, String refundReason) {
    }
}
