package com.payengine.reconciliation.finding;

import java.util.List;

import org.springframework.data.domain.Page;

record FindingPageResponse(List<FindingResponse> content, int page, int size, long totalElements, int totalPages) {

    static FindingPageResponse from(Page<Finding> page) {
        return new FindingPageResponse(page.map(FindingResponse::from).getContent(), page.getNumber(), page.getSize(),
                page.getTotalElements(), page.getTotalPages());
    }
}
