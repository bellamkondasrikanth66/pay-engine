package com.payengine.reconciliation.run;

import java.time.Instant;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;

/** Query parameters for listing runs. */
record RunSearchRequest(
        RunType type,
        RunStatus status,
        RunResult result,
        @Schema(description = "Requested at or after this time") Instant from,
        @Schema(description = "Requested before this time") Instant to,
        @Min(0) @Max(1_000_000) @Schema(defaultValue = "0") Integer page,
        @Min(1) @Max(100) @Schema(defaultValue = "20") Integer size,
        @Pattern(regexp = "createdAt(,(asc|desc))?",
                message = "must be createdAt, optionally followed by ,asc or ,desc")
        @Schema(defaultValue = "createdAt,desc", description = "Field to sort by and an optional direction")
        String sort) {

    RunSearchRequest {
        page = page == null ? 0 : page;
        size = size == null ? 20 : size;
        sort = sort == null ? "createdAt,desc" : sort;
    }

    @AssertTrue(message = "must be after from")
    @Schema(hidden = true)
    public boolean isTo() {
        return from == null || to == null || to.isAfter(from);
    }
}
