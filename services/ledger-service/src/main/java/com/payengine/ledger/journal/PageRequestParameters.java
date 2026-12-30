package com.payengine.ledger.journal;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

public record PageRequestParameters(
        @Min(0) @Max(1_000_000) @Schema(defaultValue = "0") Integer page,
        @Min(1) @Max(100) @Schema(defaultValue = "20") Integer size) {

    public PageRequestParameters {
        page = page == null ? 0 : page;
        size = size == null ? 20 : size;
    }

    Pageable toPageable() {
        return PageRequest.of(page, size);
    }
}
