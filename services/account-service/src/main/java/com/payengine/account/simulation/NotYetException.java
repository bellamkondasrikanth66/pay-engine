package com.payengine.account.simulation;

/** The run has to wait for something that happens without it, and should not keep its worker. */
class NotYetException extends RuntimeException {

    private final String waitingFor;

    /** @param waitingFor in words for the visitor */
    NotYetException(String waitingFor) {
        super(waitingFor);
        this.waitingFor = waitingFor;
    }

    String waitingFor() {
        return waitingFor;
    }
}
