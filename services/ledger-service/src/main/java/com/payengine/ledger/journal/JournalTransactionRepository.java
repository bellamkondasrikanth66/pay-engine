package com.payengine.ledger.journal;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface JournalTransactionRepository extends JpaRepository<JournalTransaction, UUID> {

    Optional<JournalTransaction> findByExternalReferenceId(UUID externalReferenceId);

    boolean existsByExternalReferenceId(UUID externalReferenceId);
}
