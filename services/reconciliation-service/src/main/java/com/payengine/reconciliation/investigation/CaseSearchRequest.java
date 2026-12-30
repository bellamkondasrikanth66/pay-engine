package com.payengine.reconciliation.investigation;

import java.time.Instant;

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

/** Query parameters for listing cases. */
record CaseSearchRequest(
        CaseStatus status,
        Severity severity,
        @Schema(description = "The type of the case's finding") DiscrepancyType type,
        @Size(max = 100) String paymentReference,
        @Schema(description = "Opened at or after this time") Instant from,
        @Schema(description = "Opened before this time") Instant to,
        @Min(0) @Max(1_000_000) @Schema(defaultValue = "0") Integer page,
        @Min(1) @Max(100) @Schema(defaultValue = "20") Integer size,
        @Pattern(regexp = "(openedAt|updatedAt)(,(asc|desc))?",
                message = "must be openedAt or updatedAt, optionally followed by ,asc or ,desc")
        @Schema(defaultValue = "openedAt,desc", description = "Field to sort by and an optional direction")
        String sort) {

    CaseSearchRequest {
        page = page == null ? 0 : page;
        size = size == null ? 20 : size;
        sort = sort == null ? "openedAt,desc" : sort;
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

    Specification<InvestigationCase> toSpecification() {
        return Specification.allOf(
                (root, query, builder) -> status == null ? null : builder.equal(root.get("status"), status),
                (root, query, builder) -> severity == null ? null : builder.equal(root.get("severity"), severity),
                (root, query, builder) -> type == null ? null
                        : builder.equal(root.get("finding").get("findingType"), type),
                (root, query, builder) -> paymentReference == null ? null
                        : builder.equal(root.get("finding").get("paymentReference"), paymentReference),
                (root, query, builder) -> from == null ? null
                        : builder.greaterThanOrEqualTo(root.get("openedAt"), from),
                (root, query, builder) -> to == null ? null : builder.lessThan(root.get("openedAt"), to));
    }
}
