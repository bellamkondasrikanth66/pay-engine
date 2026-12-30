package com.payengine.reconciliation.investigation;

import java.time.Instant;
import java.util.UUID;

import com.payengine.reconciliation.finding.FindingResponse;
import com.payengine.reconciliation.verification.Severity;
import io.swagger.v3.oas.annotations.media.Schema;

record CaseResponse(
        UUID id,
        @Schema(example = "CASE-12") String reference,
        CaseStatus status,
        Severity severity,
        @Schema(description = "Why the case is closed; null while it is open") Resolution resolution,
        int timesReopened,
        Instant openedAt,
        Instant updatedAt,
        Instant closedAt,
        @Schema(description = "Needed for decisions about the case") long version,
        FindingResponse finding) {

    static CaseResponse from(InvestigationCase found) {
        return new CaseResponse(found.getId(), found.getCaseReference(), found.getStatus(), found.getSeverity(),
                found.getResolution(), found.getTimesReopened(), found.getOpenedAt(), found.getUpdatedAt(),
                found.getClosedAt(), found.getVersion(), FindingResponse.from(found.getFinding()));
    }
}
