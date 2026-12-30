package com.payengine.reconciliation.investigation;

import java.util.List;

import org.springframework.data.domain.Page;

record CasePageResponse(List<CaseResponse> content, int page, int size, long totalElements, int totalPages) {

    static CasePageResponse from(Page<InvestigationCase> page) {
        return new CasePageResponse(page.map(CaseResponse::from).getContent(), page.getNumber(), page.getSize(),
                page.getTotalElements(), page.getTotalPages());
    }
}
