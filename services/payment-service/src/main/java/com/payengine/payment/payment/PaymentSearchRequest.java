package com.payengine.payment.payment;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;

/** Query parameters for listing payments. */
public record PaymentSearchRequest(
        PaymentStatus status,
        @Schema(description = "Payments from or to this account") UUID accountId,
        @Schema(description = "Exact payment reference") String reference,
        @Schema(description = "Created at or after this time") Instant from,
        @Schema(description = "Created before this time") Instant to,
        @PositiveOrZero @Digits(integer = 17, fraction = 2) BigDecimal minAmount,
        @PositiveOrZero @Digits(integer = 17, fraction = 2) BigDecimal maxAmount,
        @Min(0) @Max(1_000_000) @Schema(defaultValue = "0") Integer page,
        @Min(1) @Max(100) @Schema(defaultValue = "20") Integer size,
        @Pattern(regexp = "(createdAt|amount)(,(asc|desc))?",
                message = "must be createdAt or amount, optionally followed by ,asc or ,desc")
        @Schema(defaultValue = "createdAt,desc", description = "Field to sort by and an optional direction")
        String sort) {

    public PaymentSearchRequest {
        page = page == null ? 0 : page;
        size = size == null ? 20 : size;
        sort = sort == null ? "createdAt,desc" : sort;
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
        if (status != null) {
            filters.add((payment, query, builder) -> builder.equal(payment.get("status"), status));
        }
        if (accountId != null) {
            filters.add((payment, query, builder) -> builder.or(
                    builder.equal(payment.get("sourceAccountId"), accountId),
                    builder.equal(payment.get("destinationAccountId"), accountId)));
        }
        if (reference != null) {
            filters.add((payment, query, builder) -> builder.equal(payment.get("paymentReference"), reference));
        }
        if (from != null) {
            filters.add((payment, query, builder) -> builder.greaterThanOrEqualTo(payment.get("createdAt"), from));
        }
        if (to != null) {
            filters.add((payment, query, builder) -> builder.lessThan(payment.get("createdAt"), to));
        }
        if (minAmount != null) {
            filters.add((payment, query, builder) ->
                    builder.ge(payment.get("amount").as(BigDecimal.class), minAmount));
        }
        if (maxAmount != null) {
            filters.add((payment, query, builder) ->
                    builder.le(payment.get("amount").as(BigDecimal.class), maxAmount));
        }
        return Specification.allOf(filters);
    }
}
