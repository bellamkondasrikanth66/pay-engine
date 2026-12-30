package com.payengine.payment.workflow;

/** Another worker took over, so this one must not change anything any more. */
class LeaseLostException extends RuntimeException {

    LeaseLostException(String message) {
        super(message);
    }
}
