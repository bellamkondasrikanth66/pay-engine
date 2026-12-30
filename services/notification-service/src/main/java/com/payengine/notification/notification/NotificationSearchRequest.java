package com.payengine.notification.notification;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;

/** Query parameters for listing notifications. */
public record NotificationSearchRequest(
        @Schema(description = "true for read and false for unread notifications") Boolean read,
        NotificationType type,
        @Schema(description = "Created at or after this time") Instant from,
        @Schema(description = "Created before this time") Instant to,
        @Min(0) @Max(1_000_000) @Schema(defaultValue = "0") Integer page,
        @Min(1) @Max(100) @Schema(defaultValue = "20") Integer size,
        @Pattern(regexp = "(createdAt|occurredAt)(,(asc|desc))?",
                message = "must be createdAt or occurredAt, optionally followed by ,asc or ,desc")
        @Schema(defaultValue = "createdAt,desc", description = "Field to sort by and an optional direction")
        String sort) {

    public NotificationSearchRequest {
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

    Specification<Notification> toSpecification(UUID accountId) {
        List<Specification<Notification>> filters = new ArrayList<>();
        if (accountId != null) {
            filters.add((notification, query, builder) -> builder.equal(notification.get("accountId"), accountId));
        }
        if (read != null) {
            filters.add((notification, query, builder) -> builder.equal(notification.get("status"),
                    read ? NotificationStatus.READ : NotificationStatus.DELIVERED));
        }
        if (type != null) {
            filters.add((notification, query, builder) -> builder.equal(notification.get("type"), type));
        }
        if (from != null) {
            filters.add((notification, query, builder) ->
                    builder.greaterThanOrEqualTo(notification.get("createdAt"), from));
        }
        if (to != null) {
            filters.add((notification, query, builder) -> builder.lessThan(notification.get("createdAt"), to));
        }
        return Specification.allOf(filters);
    }
}
