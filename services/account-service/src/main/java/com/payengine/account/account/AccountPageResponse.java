package com.payengine.account.account;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.data.domain.Page;

public record AccountPageResponse(
        List<AccountResponse> content,
        int page,
        int size,
        long totalElements,
        int totalPages) {

    static AccountPageResponse from(Page<Account> page, Map<UUID, String> customerNames) {
        return new AccountPageResponse(
                page.map(account -> AccountResponse.from(account, customerNames.get(account.getCustomerId())))
                        .getContent(),
                page.getNumber(),
                page.getSize(),
                page.getTotalElements(),
                page.getTotalPages());
    }
}
