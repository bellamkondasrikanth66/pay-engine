package com.payengine.account.account;

import java.util.List;

import org.springframework.data.domain.Page;

public record AccountPageResponse(
        List<AccountResponse> content,
        int page,
        int size,
        long totalElements,
        int totalPages) {

    static AccountPageResponse from(Page<Account> page) {
        return new AccountPageResponse(
                page.map(AccountResponse::from).getContent(),
                page.getNumber(),
                page.getSize(),
                page.getTotalElements(),
                page.getTotalPages());
    }
}
