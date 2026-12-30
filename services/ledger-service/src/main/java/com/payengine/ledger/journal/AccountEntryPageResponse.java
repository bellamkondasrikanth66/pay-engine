package com.payengine.ledger.journal;

import java.util.List;

import org.springframework.data.domain.Page;

public record AccountEntryPageResponse(
        List<AccountEntryResponse> content,
        int page,
        int size,
        long totalElements,
        int totalPages) {

    static AccountEntryPageResponse from(Page<LedgerEntry> page) {
        return new AccountEntryPageResponse(
                page.map(AccountEntryResponse::from).getContent(),
                page.getNumber(),
                page.getSize(),
                page.getTotalElements(),
                page.getTotalPages());
    }
}
