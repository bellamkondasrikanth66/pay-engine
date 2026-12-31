package com.payengine.account.wallet;

import java.util.UUID;

/**
 * One attempt to get a wallet for an account.
 *
 * @param attempt counts from 1 and identifies the attempt, because no two have the same number
 */
record WalletRequest(UUID accountId, UUID workspaceId, int attempt, String correlationId) {
}
