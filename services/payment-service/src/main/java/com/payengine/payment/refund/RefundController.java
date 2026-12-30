package com.payengine.payment.refund;

import java.net.URI;
import java.util.List;
import java.util.UUID;

import com.payengine.payment.exception.UnsuccessfulOutcomeException;
import com.payengine.payment.idempotency.IdempotencyKey;
import com.payengine.payment.refund.RefundService.SubmittedRefund;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

@Tag(name = "Refunds")
@RestController
class RefundController {

    private final RefundService refundService;

    RefundController(RefundService refundService) {
        this.refundService = refundService;
    }

    @Operation(summary = "Refund a completed payment in full",
            description = "Repeating the request with the same key returns the same refund in its current state.")
    @ApiResponse(responseCode = "201", description = "The refund is complete")
    @ApiResponse(responseCode = "200", description = "An earlier request with this key completed the refund")
    @ApiResponse(responseCode = "202", description = "The refund is stored and not finished yet. Follow the "
            + "Location header")
    @ApiResponse(responseCode = "400", ref = "BadRequest")
    @ApiResponse(responseCode = "404", ref = "NotFound")
    @ApiResponse(responseCode = "409", ref = "Conflict")
    @ApiResponse(responseCode = "422", ref = "Rejected")
    @ApiResponse(responseCode = "500", ref = "InternalError")
    @ApiResponse(responseCode = "502", ref = "Failed")
    @ApiResponse(responseCode = "503", ref = "Failed")
    @PostMapping("/api/v1/payments/{id}/refund")
    ResponseEntity<RefundResponse> create(
            @PathVariable UUID id,
            @Parameter(schema = @Schema(type = "string", maxLength = 255))
            @RequestHeader(IdempotencyKey.HEADER) IdempotencyKey key,
            @Valid @RequestBody CreateRefundRequest request) {
        SubmittedRefund submitted = refundService.create(id, key, request);
        RefundResponse refund = submitted.refund();
        URI location = ServletUriComponentsBuilder.fromCurrentContextPath()
                .path("/api/v1/refunds/{id}").build(refund.id());
        if (refund.status() == RefundStatus.REJECTED || refund.status() == RefundStatus.FAILED) {
            throw new UnsuccessfulOutcomeException(refund.failureCode(), refund.failureReason(), "refund", refund,
                    location, submitted.replayed());
        }
        HttpStatus status = HttpStatus.ACCEPTED;
        if (refund.status() == RefundStatus.COMPLETED) {
            status = submitted.replayed() ? HttpStatus.OK : HttpStatus.CREATED;
        }
        return ResponseEntity.status(status)
                .location(location)
                .header(IdempotencyKey.REPLAYED_HEADER, Boolean.toString(submitted.replayed()))
                .body(refund);
    }

    @Operation(summary = "List a payment's refunds",
            description = "Newest first, including refunds that were rejected.")
    @ApiResponse(responseCode = "200", description = "The refunds")
    @ApiResponse(responseCode = "400", ref = "BadRequest")
    @ApiResponse(responseCode = "404", ref = "NotFound")
    @ApiResponse(responseCode = "500", ref = "InternalError")
    @GetMapping("/api/v1/payments/{id}/refunds")
    List<RefundResponse> getByPayment(@PathVariable UUID id) {
        return refundService.getByPayment(id);
    }

    @Operation(summary = "Get a refund")
    @ApiResponse(responseCode = "200", description = "The refund")
    @ApiResponse(responseCode = "400", ref = "BadRequest")
    @ApiResponse(responseCode = "404", ref = "NotFound")
    @ApiResponse(responseCode = "500", ref = "InternalError")
    @GetMapping("/api/v1/refunds/{id}")
    RefundResponse get(@PathVariable UUID id) {
        return refundService.get(id);
    }
}
