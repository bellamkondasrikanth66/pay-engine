package com.payengine.ledger.verification;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.payengine.ledger.money.Currency;
import io.swagger.v3.oas.annotations.media.Schema;

/** The ledger's own consistency at one moment. The lists are empty if it is consistent. */
record IntegrityReport(
        Instant checkedAt,
        long accountsChecked,
        long transactionsChecked,
        @Schema(description = "Money that entered the system", example = "41400.00") BigDecimal systemFunding,
        @Schema(description = "Money owed to all customers. Equal to the funding", example = "41400.00")
        BigDecimal customerLiabilities,
        Currency currency,
        @Schema(description = "Balances that differ from the sum of their journal entries")
        List<BalanceDiscrepancy> balanceDiscrepancies,
        List<UnbalancedTransaction> unbalancedTransactions,
        List<NegativeBalance> negativeBalances,
        @Schema(description = "Whether a list was cut off because it has too many items") boolean truncated) {

    record BalanceDiscrepancy(
            UUID ledgerAccountId,
            @Schema(description = "Null for a system account") UUID accountId,
            @Schema(description = "Null if the account has no stored balance") BigDecimal recordedBalance,
            BigDecimal journalBalance) {
    }

    record UnbalancedTransaction(UUID transactionId, BigDecimal amount, BigDecimal debits, BigDecimal credits) {
    }

    record NegativeBalance(UUID ledgerAccountId, UUID accountId, BigDecimal balance) {
    }
}
