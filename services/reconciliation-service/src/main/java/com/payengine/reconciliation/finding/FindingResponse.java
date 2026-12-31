package com.payengine.reconciliation.finding;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import com.payengine.reconciliation.projection.Subject;
import com.payengine.reconciliation.verification.DiscrepancyType;
import com.payengine.reconciliation.verification.Severity;
import io.swagger.v3.oas.annotations.media.Schema;

public record FindingResponse(
        UUID id,
        DiscrepancyType type,
        Severity severity,
        FindingStatus status,
        @Schema(description = "What it means for the money. The summary counts findings by this field")
        FindingCategory category,
        @Schema(description = "What was verified") Subject subject,
        UUID paymentId,
        String paymentReference,
        UUID refundId,
        UUID ledgerTransactionId,
        @Schema(example = "200.00") String expected,
        @Schema(example = "150.00") String observed,
        @Schema(description = "The records that the latest verification was based on") String evidence,
        @Schema(description = "The money in question. Several findings can be about the same money")
        BigDecimal amount,
        String currency,
        @Schema(description = "Whether an operator may acknowledge it, because the ledger itself has undone the "
                + "transaction completely") boolean acknowledgeable,
        @Schema(description = "The registered test run that posted the transaction; only for the category "
                + "VERIFIED_TEST_ARTIFACT") UUID testRunId,
        @Schema(description = "More than 1 if it was resolved and came back") int occurrences,
        Instant firstDetectedAt,
        Instant lastDetectedAt,
        Instant lastVerifiedAt,
        Instant resolvedAt) {

    public static FindingResponse from(Finding finding) {
        return new FindingResponse(finding.getId(), finding.getFindingType(), finding.getSeverity(),
                finding.getStatus(), finding.getCategory(), finding.getSubject(), finding.getPaymentId(),
                finding.getPaymentReference(), finding.getRefundId(), finding.getLedgerTransactionId(),
                finding.getExpectedValue(), finding.getObservedValue(), finding.getEvidence(), finding.getAmount(),
                finding.getCurrency(), finding.isAcknowledgeable(), finding.getTestRunId(), finding.getOccurrences(),
                finding.getFirstDetectedAt(), finding.getLastDetectedAt(), finding.getLastVerifiedAt(),
                finding.getResolvedAt());
    }
}
