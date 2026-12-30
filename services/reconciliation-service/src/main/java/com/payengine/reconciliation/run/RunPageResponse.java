package com.payengine.reconciliation.run;

import java.util.List;

record RunPageResponse(List<RunResponse> content, int page, int size, long totalElements, int totalPages) {

    static RunPageResponse of(List<ReconciliationRun> runs, RunSearchRequest request, long total) {
        return new RunPageResponse(runs.stream().map(RunResponse::from).toList(), request.page(), request.size(),
                total, Math.ceilDiv(Math.toIntExact(total), request.size()));
    }
}
