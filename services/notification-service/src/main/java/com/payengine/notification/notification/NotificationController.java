package com.payengine.notification.notification;

import java.util.UUID;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springdoc.core.annotations.ParameterObject;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Notifications")
@RestController
@RequestMapping("/api/v1/notifications")
class NotificationController {

    private final NotificationService notificationService;

    private final NotificationSummaryService summaryService;

    NotificationController(NotificationService notificationService, NotificationSummaryService summaryService) {
        this.notificationService = notificationService;
        this.summaryService = summaryService;
    }

    @Operation(summary = "List notifications", description = "Filters are combined. Notifications with equal sort "
            + "values are ordered by ID.")
    @ApiResponse(responseCode = "200", description = "One page of matching notifications")
    @ApiResponse(responseCode = "400", ref = "BadRequest")
    @ApiResponse(responseCode = "500", ref = "InternalError")
    @GetMapping
    NotificationPageResponse search(
            @Parameter(description = "Only notifications for this account")
            @RequestParam(required = false) UUID accountId,
            @Valid @ParameterObject @ModelAttribute NotificationSearchRequest request) {
        return notificationService.search(accountId, request);
    }

    @Operation(summary = "List the notifications of an account", description = "Supports the same filters as the "
            + "general list. The page is empty for an account without notifications, whether or not it exists.")
    @ApiResponse(responseCode = "200", description = "One page of matching notifications")
    @ApiResponse(responseCode = "400", ref = "BadRequest")
    @ApiResponse(responseCode = "500", ref = "InternalError")
    @GetMapping("/accounts/{accountId}")
    NotificationPageResponse searchByAccount(@PathVariable UUID accountId,
            @Valid @ParameterObject @ModelAttribute NotificationSearchRequest request) {
        return notificationService.search(accountId, request);
    }

    @Operation(summary = "Calculate notification statistics")
    @ApiResponse(responseCode = "200", description = "The statistics")
    @ApiResponse(responseCode = "400", ref = "BadRequest")
    @ApiResponse(responseCode = "500", ref = "InternalError")
    @GetMapping("/summary")
    NotificationSummaryResponse summarize(@Valid @ParameterObject @ModelAttribute NotificationSummaryRequest request) {
        return summaryService.summarize(request);
    }

    @Operation(summary = "Get a notification")
    @ApiResponse(responseCode = "200", description = "The notification")
    @ApiResponse(responseCode = "400", ref = "BadRequest")
    @ApiResponse(responseCode = "404", ref = "NotFound")
    @ApiResponse(responseCode = "500", ref = "InternalError")
    @GetMapping("/{id}")
    NotificationResponse get(@PathVariable UUID id) {
        return notificationService.get(id);
    }

    @Operation(summary = "Mark a notification as read",
            description = "Repeating the request changes nothing and returns the time of the first one.")
    @ApiResponse(responseCode = "200", description = "The notification, which is now read")
    @ApiResponse(responseCode = "400", ref = "BadRequest")
    @ApiResponse(responseCode = "404", ref = "NotFound")
    @ApiResponse(responseCode = "500", ref = "InternalError")
    @PatchMapping("/{id}/read")
    NotificationResponse markAsRead(@PathVariable UUID id) {
        return notificationService.markAsRead(id);
    }
}
