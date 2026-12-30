package com.payengine.ledger.verification;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

record TransactionScanPage(
        List<VerificationTransaction> transactions,
        @Schema(description = "Null on the last page") String nextCursor) {
}
