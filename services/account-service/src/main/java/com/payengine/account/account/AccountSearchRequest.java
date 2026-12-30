package com.payengine.account.account;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;

/** Query parameters for listing accounts. */
public record AccountSearchRequest(
        UUID customerId,
        AccountStatus status,
        AccountType accountType,
        @Min(0) @Max(1_000_000) @Schema(defaultValue = "0") Integer page,
        @Min(1) @Max(100) @Schema(defaultValue = "20") Integer size,
        @Pattern(regexp = SORT_PATTERN, message = "must be one of createdAt, updatedAt, accountNumber, accountType "
                + "or status, optionally followed by ,asc or ,desc")
        @Schema(defaultValue = "createdAt,desc", description = "Field to sort by and an optional direction")
        String sort) {

    private static final String SORT_PATTERN = "(createdAt|updatedAt|accountNumber|accountType|status)(,(asc|desc))?";

    public AccountSearchRequest {
        page = page == null ? 0 : page;
        size = size == null ? 20 : size;
        sort = sort == null ? "createdAt,desc" : sort;
    }

    Pageable toPageable() {
        String[] parts = sort.split(",");
        Sort.Direction direction = parts.length == 2 ? Sort.Direction.fromString(parts[1]) : Sort.Direction.ASC;
        // The ID breaks ties, so that rows never move between pages.
        return PageRequest.of(page, size, Sort.by(direction, parts[0]).and(Sort.by("id")));
    }

    Specification<Account> toSpecification() {
        List<Specification<Account>> filters = new ArrayList<>();
        if (customerId != null) {
            filters.add(hasValue("customerId", customerId));
        }
        if (status != null) {
            filters.add(hasValue("status", status));
        }
        if (accountType != null) {
            filters.add(hasValue("accountType", accountType));
        }
        return Specification.allOf(filters);
    }

    private static Specification<Account> hasValue(String attribute, Object value) {
        return (account, query, builder) -> builder.equal(account.get(attribute), value);
    }
}
