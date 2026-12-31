package com.payengine.account.wallet;

/** The ledger service did not confirm a wallet. It may exist nevertheless, if only the answer was lost. */
class WalletNotConfirmedException extends RuntimeException {

    private final String code;

    WalletNotConfirmedException(String code, Throwable cause) {
        super(code, cause);
        this.code = code;
    }

    /** Short and without any content of the response, so that it can be stored. */
    String code() {
        return code;
    }
}
