package com.payengine.reconciliation.source;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** What the ledger says about its own consistency at one moment. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record LedgerIntegrity(
        Long accountsChecked,
        Long transactionsChecked,
        BigDecimal systemFunding,
        BigDecimal customerLiabilities,
        String currency,
        List<BalanceDiscrepancy> balanceDiscrepancies,
        List<UnbalancedTransaction> unbalancedTransactions,
        List<NegativeBalance> negativeBalances,
        boolean truncated) {

    boolean isComplete() {
        return accountsChecked != null && transactionsChecked != null && systemFunding != null
                && customerLiabilities != null && currency != null
                && SourceCalls.all(balanceDiscrepancies, item -> item.ledgerAccountId() != null
                        && item.journalBalance() != null)
                && SourceCalls.all(unbalancedTransactions, item -> item.transactionId() != null
                        && item.debits() != null && item.credits() != null)
                && SourceCalls.all(negativeBalances, item -> item.ledgerAccountId() != null && item.balance() != null);
    }

    /** @param recordedBalance null if the account has no stored balance */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record BalanceDiscrepancy(UUID ledgerAccountId, UUID accountId, BigDecimal recordedBalance,
            BigDecimal journalBalance) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record UnbalancedTransaction(UUID transactionId, BigDecimal debits, BigDecimal credits) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record NegativeBalance(UUID ledgerAccountId, UUID accountId, BigDecimal balance) {
    }
}
