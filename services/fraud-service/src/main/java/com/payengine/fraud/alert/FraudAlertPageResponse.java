package com.payengine.fraud.alert;

import java.util.List;

public record FraudAlertPageResponse(
        List<FraudAlertResponse> content,
        int page,
        int size,
        long totalElements,
        int totalPages) {

    static FraudAlertPageResponse of(List<FraudAlertResponse> content, FraudAlertSearchRequest request, long total) {
        return new FraudAlertPageResponse(content, request.page(), request.size(), total,
                Math.toIntExact(Math.ceilDiv(total, request.size())));
    }
}
