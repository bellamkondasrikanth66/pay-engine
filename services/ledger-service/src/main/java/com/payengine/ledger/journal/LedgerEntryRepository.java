package com.payengine.ledger.journal;

import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

public interface LedgerEntryRepository extends JpaRepository<LedgerEntry, UUID> {

    @EntityGraph(attributePaths = "account")
    List<LedgerEntry> findByTransactionIdOrderByEntryNumber(UUID transactionId);

    @EntityGraph(attributePaths = "transaction")
    Page<LedgerEntry> findByAccountIdOrderByEntryNumberDesc(UUID ledgerAccountId, Pageable pageable);
}
