package com.payengine.account.demo;

/** A step did not succeed, or not yet. All steps can be repeated. */
public class DemoStepException extends RuntimeException {

    static final String WAITING = "WAITING_FOR_NOTIFICATIONS";

    private final String code;

    public DemoStepException(String code) {
        this(code, null);
    }

    public DemoStepException(String code, Throwable cause) {
        super(code, cause);
        this.code = code;
    }

    /** Short and without any content of a response, so that it can be stored. */
    public String code() {
        return code;
    }
}
