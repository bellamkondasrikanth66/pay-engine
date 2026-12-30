package com.payengine.payment.review;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.payengine.payment.payment.Payment;
import com.payengine.payment.payment.PaymentStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;

/** Query parameters for listing what waits for an operator. */
record ReviewSearchRequest(
        ReviewCategory category,
        @Schema(description = "Exact payment reference") String reference,
        @Schema(description = "Waiting since this time or later") Instant from,
        @Schema(description = "Waiting since before this time") Instant to,
        @Min(0) @Max(1_000_000) @Schema(defaultValue = "0") Integer page,
        @Min(1) @Max(100) @Schema(defaultValue = "20") Integer size,
        @Pattern(regexp = "(updatedAt|createdAt|amount)(,(asc|desc))?",
                message = "must be updatedAt, createdAt or amount, optionally followed by ,asc or ,desc")
        @Schema(defaultValue = "updatedAt,asc", description = "Field to sort by and an optional direction")
        String sort) {

    private static final Map<ReviewCategory, PaymentStatus> STATUS = Map.of(
            ReviewCategory.FRAUD_DECISION, PaymentStatus.FRAUD_REVIEW,
            ReviewCategory.FRAUD_SCREENING_UNAVAILABLE, PaymentStatus.FRAUD_REVIEW,
            ReviewCategory.PAYMENT_OUTCOME, PaymentStatus.MANUAL_REVIEW,
            ReviewCategory.REFUND_OUTCOME, PaymentStatus.MANUAL_REVIEW);

    ReviewSearchRequest {
        page = page == null ? 0 : page;
        size = size == null ? 20 : size;
        sort = sort == null ? "updatedAt,asc" : sort;
    }

    @AssertTrue(message = "must be after from")
    @Schema(hidden = true)
    public boolean isTo() {
        return from == null || to == null || to.isAfter(from);
    }

    Pageable toPageable() {
        String[] parts = sort.split(",");
        Sort.Direction direction = parts.length == 2 ? Sort.Direction.fromString(parts[1]) : Sort.Direction.ASC;
        // The ID breaks ties, so that rows never move between pages.
        return PageRequest.of(page, size, Sort.by(direction, parts[0]).and(Sort.by("id")));
    }

    Specification<Payment> toSpecification() {
        List<Specification<Payment>> filters = new ArrayList<>();
        filters.add((payment, query, builder) ->
                payment.get("status").in(PaymentStatus.FRAUD_REVIEW, PaymentStatus.MANUAL_REVIEW));
        if (category != null) {
            // Matches ReviewCategory.of.
            filters.add((payment, query, builder) -> builder.equal(payment.get("status"), STATUS.get(category)));
            filters.add((payment, query, builder) -> switch (category) {
                case FRAUD_DECISION -> payment.get("fraudAssessment").get("assessmentId").isNotNull();
                case FRAUD_SCREENING_UNAVAILABLE -> payment.get("fraudAssessment").get("assessmentId").isNull();
                case PAYMENT_OUTCOME -> payment.get("ledgerTransactionId").isNull();
                case REFUND_OUTCOME -> payment.get("ledgerTransactionId").isNotNull();
            });
        }
        if (reference != null) {
            filters.add((payment, query, builder) -> builder.equal(payment.get("paymentReference"), reference));
        }
        if (from != null) {
            filters.add((payment, query, builder) -> builder.greaterThanOrEqualTo(payment.get("updatedAt"), from));
        }
        if (to != null) {
            filters.add((payment, query, builder) -> builder.lessThan(payment.get("updatedAt"), to));
        }
        return Specification.allOf(filters);
    }
}
