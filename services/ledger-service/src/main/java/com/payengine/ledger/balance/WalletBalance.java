package com.payengine.ledger.balance;

import java.util.UUID;

/** A balance together with the account ID that other services know. */
record WalletBalance(UUID accountId, AccountBalance balance) {
}
