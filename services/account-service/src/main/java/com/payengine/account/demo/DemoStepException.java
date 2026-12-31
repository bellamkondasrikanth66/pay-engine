package com.payengine.account.demo;

/** A step did not succeed, or not yet. All steps can be repeated. */
class DemoStepException extends RuntimeException {

    static final String WAITING = "WAITING_FOR_NOTIFICATIONS";

    private final String code;

    DemoStepException(String code) {
        this(code, null);
    }

    DemoStepException(String code, Throwable cause) {
        super(code, cause);
        this.code = code;
    }

    /** Short and without any content of a response, so that it can be stored. */
    String code() {
        return code;
    }
}
