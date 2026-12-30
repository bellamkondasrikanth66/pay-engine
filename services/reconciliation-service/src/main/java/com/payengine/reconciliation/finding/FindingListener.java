package com.payengine.reconciliation.finding;

/** Learns about every change of a finding, in the transaction that changes it. */
public interface FindingListener {

    void onChange(Finding finding, FindingChange change);
}
