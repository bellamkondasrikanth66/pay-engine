package com.payengine.payment.verification;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

record PaymentScanPage(
        List<VerificationPayment> payments,
        @Schema(description = "Null on the last page") String nextCursor) {
}
