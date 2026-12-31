package com.payengine.reconciliation.finding;

import java.time.Instant;
import java.util.UUID;

import com.payengine.reconciliation.verification.DiscrepancyType;
import com.payengine.reconciliation.verification.Severity;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;

/** Query parameters for listing findings. */
record FindingSearchRequest(
        FindingStatus status,
        FindingCategory category,
        Severity severity,
        DiscrepancyType type,
        UUID paymentId,
        @Size(max = 100) String paymentReference,
        UUID ledgerTransactionId,
        @Schema(description = "First detected at or after this time") Instant from,
        @Schema(description = "First detected before this time") Instant to,
        @Min(0) @Max(1_000_000) @Schema(defaultValue = "0") Integer page,
        @Min(1) @Max(100) @Schema(defaultValue = "20") Integer size,
        @Pattern(regexp = "(firstDetectedAt|lastVerifiedAt|amount)(,(asc|desc))?",
                message = "must be firstDetectedAt, lastVerifiedAt or amount, optionally followed by ,asc or ,desc")
        @Schema(defaultValue = "firstDetectedAt,desc", description = "Field to sort by and an optional direction")
        String sort) {

    FindingSearchRequest {
        page = page == null ? 0 : page;
        size = size == null ? 20 : size;
        sort = sort == null ? "firstDetectedAt,desc" : sort;
    }

    @AssertTrue(message = "must be after from")
    @Schema(hidden = true)
    public boolean isTo() {
        return from == null || to == null || to.isAfter(from);
    }

    /** The ID breaks ties, so that rows never move between pages. */
    Pageable toPageable() {
        return PageRequest.of(page, size, Sort.by(
                sort.endsWith(",desc") ? Sort.Direction.DESC : Sort.Direction.ASC, sort.split(",")[0])
                .and(Sort.by("id")));
    }

    Specification<Finding> toSpecification() {
        return Specification.allOf(
                equal("status", status), equal("category", category), equal("severity", severity),
                equal("findingType", type),
                equal("paymentId", paymentId), equal("paymentReference", paymentReference),
                equal("ledgerTransactionId", ledgerTransactionId),
                (root, query, builder) -> from == null ? null
                        : builder.greaterThanOrEqualTo(root.get("firstDetectedAt"), from),
                (root, query, builder) -> to == null ? null : builder.lessThan(root.get("firstDetectedAt"), to));
    }

    private static Specification<Finding> equal(String field, Object value) {
        return (root, query, builder) -> value == null ? null : builder.equal(root.get(field), value);
    }
}
