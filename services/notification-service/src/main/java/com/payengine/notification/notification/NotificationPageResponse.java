package com.payengine.notification.notification;

import java.util.List;

import org.springframework.data.domain.Page;

public record NotificationPageResponse(
        List<NotificationResponse> content,
        int page,
        int size,
        long totalElements,
        int totalPages) {

    static NotificationPageResponse from(Page<Notification> page) {
        return new NotificationPageResponse(
                page.map(NotificationResponse::from).getContent(),
                page.getNumber(),
                page.getSize(),
                page.getTotalElements(),
                page.getTotalPages());
    }
}
