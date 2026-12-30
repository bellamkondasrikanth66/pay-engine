package com.payengine.reconciliation.projection;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Answers questions about payments and ledger transactions, from the services or from local copies. */
public interface EvidenceSource {

    Optional<PaymentSnapshot> findPayment(UUID id);

    /** The payments that know one of the transactions, as their transfer or through a refund. */
    List<PaymentSnapshot> findClaiming(Collection<UUID> references, Collection<UUID> transactions);

    /** The transactions with one of the references or IDs, and whatever reverses one of those. */
    List<LedgerSnapshot> findRelated(Collection<UUID> references, Collection<UUID> transactions);
}
