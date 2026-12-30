package com.payengine.payment.exception;

import org.hibernate.exception.ConstraintViolationException;

import org.springframework.dao.DataIntegrityViolationException;

public final class ConstraintViolations {

    private ConstraintViolations() {
    }

    /** Whether the named database constraint caused the exception. */
    public static boolean isViolationOf(DataIntegrityViolationException exception, String constraintName) {
        return exception.getCause() instanceof ConstraintViolationException violation
                && constraintName.equals(violation.getConstraintName());
    }
}
