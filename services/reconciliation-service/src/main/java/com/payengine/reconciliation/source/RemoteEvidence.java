package com.payengine.reconciliation.source;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;

import com.payengine.reconciliation.projection.EvidenceSource;
import com.payengine.reconciliation.projection.LedgerSnapshot;
import com.payengine.reconciliation.projection.PaymentSnapshot;

/** Asks the services themselves, and keeps the answers so that the projections can be updated. */
public class RemoteEvidence implements EvidenceSource {

    private final PaymentServiceClient paymentService;

    private final LedgerServiceClient ledgerService;

    private final Map<UUID, PaymentSnapshot> payments = new TreeMap<>();

    private final Map<UUID, LedgerSnapshot> transactions = new TreeMap<>();

    public RemoteEvidence(PaymentServiceClient paymentService, LedgerServiceClient ledgerService) {
        this.paymentService = paymentService;
        this.ledgerService = ledgerService;
    }

    @Override
    public Optional<PaymentSnapshot> findPayment(UUID id) {
        Optional<PaymentSnapshot> payment = paymentService.find(id);
        payment.ifPresent(found -> payments.put(found.id(), found));
        return payment;
    }

    @Override
    public List<PaymentSnapshot> findClaiming(Collection<UUID> references, Collection<UUID> transactionIds) {
        List<PaymentSnapshot> found = paymentService.findClaiming(references, transactionIds);
        found.forEach(payment -> payments.put(payment.id(), payment));
        return found;
    }

    @Override
    public List<LedgerSnapshot> findRelated(Collection<UUID> references, Collection<UUID> transactionIds) {
        List<LedgerSnapshot> found = ledgerService.findRelated(references, transactionIds);
        found.forEach(transaction -> transactions.put(transaction.id(), transaction));
        return found;
    }

    /** Always in the same order, so that two transactions that store them take turns. */
    public List<PaymentSnapshot> payments() {
        return List.copyOf(payments.values());
    }

    public List<LedgerSnapshot> transactions() {
        return List.copyOf(transactions.values());
    }
}
