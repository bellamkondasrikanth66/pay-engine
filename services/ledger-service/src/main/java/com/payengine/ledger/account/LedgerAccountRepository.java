package com.payengine.ledger.account;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface LedgerAccountRepository extends JpaRepository<LedgerAccount, UUID> {

    Optional<LedgerAccount> findByExternalAccountId(UUID externalAccountId);

    Optional<LedgerAccount> findByAccountCode(String accountCode);
}
