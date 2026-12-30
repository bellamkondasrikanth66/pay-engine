package com.payengine.ledger.posting;

import java.util.List;
import java.util.UUID;

import com.payengine.ledger.balance.AccountBalance;
import com.payengine.ledger.idempotency.IdempotencyRecord;
import com.payengine.ledger.journal.JournalTransaction;
import com.payengine.ledger.journal.LedgerEntry;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;

import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The writes that make up a posting. All of them must share the engine's transaction. */
@Repository
@Transactional(propagation = Propagation.MANDATORY)
class PostingRepository {

    private final EntityManager entityManager;

    PostingRepository(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    /**
     * Claims the reference, the reversal and the key. If another transaction has claimed one
     * of them but not finished, this waits for it: a commit causes a constraint violation
     * here, and a rollback lets this transaction continue.
     */
    void claim(JournalTransaction transaction, IdempotencyRecord record) {
        entityManager.persist(transaction);
        entityManager.flush();
        entityManager.persist(record);
        entityManager.flush();
    }

    /** Locks in ID order, so two transactions can never wait for each other's balances. */
    List<AccountBalance> lockBalances(UUID first, UUID second) {
        return entityManager.createQuery("""
                SELECT balance FROM AccountBalance balance
                WHERE balance.ledgerAccountId IN (:first, :second)
                ORDER BY balance.ledgerAccountId
                """, AccountBalance.class)
                .setParameter("first", first)
                .setParameter("second", second)
                .setLockMode(LockModeType.PESSIMISTIC_WRITE)
                .getResultList();
    }

    /** Writes the entries and the changed balances. */
    void record(LedgerEntry debit, LedgerEntry credit) {
        entityManager.persist(debit);
        entityManager.persist(credit);
        entityManager.flush();
    }
}
