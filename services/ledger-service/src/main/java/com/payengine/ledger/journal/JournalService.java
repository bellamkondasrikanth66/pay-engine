package com.payengine.ledger.journal;

import java.util.UUID;

import com.payengine.ledger.account.LedgerAccountService;
import com.payengine.ledger.exception.ErrorCode;
import com.payengine.ledger.exception.LedgerException;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Reads posted history. */
@Service
@Transactional(readOnly = true)
public class JournalService {

    private final JournalTransactionRepository transactions;

    private final LedgerEntryRepository entries;

    private final LedgerAccountService accountService;

    public JournalService(JournalTransactionRepository transactions, LedgerEntryRepository entries,
            LedgerAccountService accountService) {
        this.transactions = transactions;
        this.entries = entries;
        this.accountService = accountService;
    }

    public TransactionResponse get(UUID transactionId) {
        return transactions.findById(transactionId)
                .map(this::toResponse)
                .orElseThrow(() -> new LedgerException(ErrorCode.TRANSACTION_NOT_FOUND,
                        "Transaction " + transactionId + " was not found."));
    }

    public TransactionResponse getByReference(UUID referenceId) {
        return transactions.findByExternalReferenceId(referenceId)
                .map(this::toResponse)
                .orElseThrow(() -> new LedgerException(ErrorCode.TRANSACTION_NOT_FOUND,
                        "No transaction has been posted with reference " + referenceId + "."));
    }

    public AccountEntryPageResponse getEntries(UUID externalAccountId, PageRequestParameters page) {
        UUID ledgerAccountId = accountService.getWallet(externalAccountId).getId();
        return AccountEntryPageResponse.from(
                entries.findByAccountIdOrderByEntryNumberDesc(ledgerAccountId, page.toPageable()));
    }

    private TransactionResponse toResponse(JournalTransaction transaction) {
        return TransactionResponse.fromEntries(transaction,
                entries.findByTransactionIdOrderByEntryNumber(transaction.getId()));
    }
}
