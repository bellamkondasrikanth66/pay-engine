package com.payengine.payment.payment;

import java.net.URI;
import java.util.List;
import java.util.UUID;

import com.payengine.payment.exception.UnsuccessfulOutcomeException;
import com.payengine.payment.idempotency.IdempotencyKey;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springdoc.core.annotations.ParameterObject;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

@Tag(name = "Payments")
@RestController
@RequestMapping("/api/v1/payments")
class PaymentController {

    private final PaymentService paymentService;

    private final PaymentSummaryService summaryService;

    PaymentController(PaymentService paymentService, PaymentSummaryService summaryService) {
        this.paymentService = paymentService;
        this.summaryService = summaryService;
    }

    @Operation(summary = "Pay from one account to another",
            description = "Repeating the request with the same key returns the same payment in its current state.")
    @ApiResponse(responseCode = "201", description = "The payment is complete")
    @ApiResponse(responseCode = "200", description = "An earlier request with this key completed the payment")
    @ApiResponse(responseCode = "202", description = "The payment is stored and not finished yet, or it is held "
            + "for review. Follow the Location header, and do not send the payment again with another key")
    @ApiResponse(responseCode = "400", ref = "BadRequest")
    @ApiResponse(responseCode = "404", ref = "AccountNotFound")
    @ApiResponse(responseCode = "409", ref = "Conflict")
    @ApiResponse(responseCode = "422", ref = "Rejected")
    @ApiResponse(responseCode = "500", ref = "InternalError")
    @ApiResponse(responseCode = "502", ref = "Failed")
    @ApiResponse(responseCode = "503", ref = "Failed")
    @PostMapping
    ResponseEntity<PaymentResponse> create(
            @Parameter(schema = @Schema(type = "string", maxLength = 255))
            @RequestHeader(IdempotencyKey.HEADER) IdempotencyKey key,
            // Only the account service may use it. The gateway never forwards it.
            @Parameter(hidden = true)
            @RequestHeader(name = ControlledFailure.HEADER, required = false) ControlledFailure failure,
            @Valid @RequestBody CreatePaymentRequest request) {
        SubmittedPayment submitted = paymentService.create(key, request, failure);
        PaymentResponse payment = submitted.payment();
        URI location = ServletUriComponentsBuilder.fromCurrentContextPath()
                .path("/api/v1/payments/{id}").build(payment.id());
        if (payment.status() == PaymentStatus.REJECTED || payment.status() == PaymentStatus.FAILED) {
            throw new UnsuccessfulOutcomeException(payment.failureCode(), payment.failureReason(), "payment", payment,
                    location, submitted.replayed());
        }
        HttpStatus status = HttpStatus.ACCEPTED;
        if (payment.completedAt() != null) {
            status = submitted.replayed() ? HttpStatus.OK : HttpStatus.CREATED;
        }
        return ResponseEntity.status(status)
                .location(location)
                .header(IdempotencyKey.REPLAYED_HEADER, Boolean.toString(submitted.replayed()))
                .body(payment);
    }

    @Operation(summary = "List payments", description = "Filters are combined. Payments with equal sort values are "
            + "ordered by ID.")
    @ApiResponse(responseCode = "200", description = "One page of matching payments")
    @ApiResponse(responseCode = "400", ref = "BadRequest")
    @ApiResponse(responseCode = "500", ref = "InternalError")
    @GetMapping
    PaymentPageResponse search(@Valid @ParameterObject @ModelAttribute PaymentSearchRequest request) {
        return paymentService.search(request);
    }

    @Operation(summary = "Calculate payment statistics",
            description = "Covers the payments created in the given period, or all payments.")
    @ApiResponse(responseCode = "200", description = "The statistics")
    @ApiResponse(responseCode = "400", ref = "BadRequest")
    @ApiResponse(responseCode = "500", ref = "InternalError")
    @GetMapping("/summary")
    PaymentSummaryResponse summarize(@Valid @ParameterObject @ModelAttribute PaymentSummaryRequest request) {
        return summaryService.summarize(request);
    }

    @Operation(summary = "Divide payment statistics into days or hours",
            description = "Covers the payments created in the given period, which can have at most 750 intervals. "
                    + "Intervals without payments are included.")
    @ApiResponse(responseCode = "200", description = "The intervals, oldest first")
    @ApiResponse(responseCode = "400", ref = "BadRequest")
    @ApiResponse(responseCode = "500", ref = "InternalError")
    @GetMapping("/timeline")
    List<PaymentTimelineEntry> divide(@Valid @ParameterObject @ModelAttribute PaymentTimelineRequest request) {
        return summaryService.divide(request);
    }

    @Operation(summary = "Get a payment")
    @ApiResponse(responseCode = "200", description = "The payment")
    @ApiResponse(responseCode = "400", ref = "BadRequest")
    @ApiResponse(responseCode = "404", ref = "NotFound")
    @ApiResponse(responseCode = "500", ref = "InternalError")
    @GetMapping("/{id}")
    PaymentResponse get(@PathVariable UUID id) {
        return paymentService.get(id);
    }

    @Operation(summary = "List every status change of a payment", description = "Oldest first.")
    @ApiResponse(responseCode = "200", description = "The history")
    @ApiResponse(responseCode = "400", ref = "BadRequest")
    @ApiResponse(responseCode = "404", ref = "NotFound")
    @ApiResponse(responseCode = "500", ref = "InternalError")
    @GetMapping("/{id}/history")
    List<PaymentHistoryEntry> getHistory(@PathVariable UUID id) {
        return paymentService.getHistory(id);
    }
}
