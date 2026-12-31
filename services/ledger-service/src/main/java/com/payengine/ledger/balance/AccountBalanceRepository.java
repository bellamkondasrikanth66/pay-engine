package com.payengine.ledger.balance;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface AccountBalanceRepository extends JpaRepository<AccountBalance, UUID> {

    @Query("""
            SELECT new com.payengine.ledger.balance.WalletBalance(account.externalAccountId, balance)
            FROM AccountBalance balance JOIN LedgerAccount account ON account.id = balance.ledgerAccountId
            WHERE account.externalAccountId IN :accountIds ORDER BY account.externalAccountId""")
    List<WalletBalance> findByAccountIds(Collection<UUID> accountIds);
}
