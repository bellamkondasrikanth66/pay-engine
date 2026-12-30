package com.payengine.ledger.posting;

import com.payengine.ledger.journal.TransactionResponse;

import org.springframework.http.ResponseEntity;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

/** A committed transaction, and whether an earlier request had already committed it. */
record PostingResult(TransactionResponse transaction, boolean replayed) {

    static final String REPLAYED_HEADER = "Idempotent-Replayed";

    /** A replay has the same status and body as the original, and differs only in this header. */
    ResponseEntity<TransactionResponse> toResponseEntity() {
        return ResponseEntity
                .created(ServletUriComponentsBuilder.fromCurrentContextPath()
                        .path("/api/v1/ledger/transactions/{id}")
                        .build(transaction.id()))
                .header(REPLAYED_HEADER, Boolean.toString(replayed))
                .body(transaction);
    }
}
