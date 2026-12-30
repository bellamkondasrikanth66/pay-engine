package com.payengine.ledger.account;

import com.payengine.ledger.journal.EntryType;

public enum LedgerAccountType {

    /** Money owed to a customer: a liability, which credits increase. */
    CUSTOMER_WALLET(EntryType.CREDIT),

    /** The outside source of simulated money: an asset, which debits increase. */
    SYSTEM_FUNDING(EntryType.DEBIT);

    private final EntryType normalBalance;

    LedgerAccountType(EntryType normalBalance) {
        this.normalBalance = normalBalance;
    }

    public EntryType normalBalance() {
        return normalBalance;
    }
}
