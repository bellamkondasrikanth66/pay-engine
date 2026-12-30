package com.payengine.reconciliation.investigation;

import java.time.Instant;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;

record CaseHistoryEntry(
        EntryType type,
        @Schema(description = "Null for the first entry") CaseStatus previousStatus,
        CaseStatus newStatus,
        @Schema(description = "Null if evidence caused the entry") String operator,
        UUID actionId,
        @Schema(description = "The operator's reason or note, or the evidence") String detail,
        Instant occurredAt) {
}
