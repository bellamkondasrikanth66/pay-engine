package com.payengine.reconciliation.run;

/** Another worker has taken over the run, so this one must not record anything more. */
class LeaseLostException extends RuntimeException {

    LeaseLostException() {
        super("The run belongs to another worker now");
    }
}
