package com.payengine.payment.payment;

import java.util.List;

import org.springframework.data.domain.Page;

public record PaymentPageResponse(
        List<PaymentResponse> content,
        int page,
        int size,
        long totalElements,
        int totalPages) {

    static PaymentPageResponse from(Page<Payment> page) {
        return new PaymentPageResponse(
                page.map(PaymentResponse::from).getContent(),
                page.getNumber(),
                page.getSize(),
                page.getTotalElements(),
                page.getTotalPages());
    }
}
