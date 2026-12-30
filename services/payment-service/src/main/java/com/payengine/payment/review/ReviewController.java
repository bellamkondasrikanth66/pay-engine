package com.payengine.payment.review;

import java.util.UUID;

import com.payengine.operator.Operator;
import com.payengine.operator.OperatorOnly;
import com.payengine.payment.idempotency.IdempotencyKey;
import com.payengine.payment.review.ReviewService.RecordedAction;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springdoc.core.annotations.ParameterObject;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Internal: operator reviews", description = "Available only in local operator mode.")
@SecurityRequirement(name = "operator")
@OperatorOnly
@RestController
@RequestMapping("/internal/v1/reviews")
class ReviewController {

    private final ReviewService reviews;

    ReviewController(ReviewService reviews) {
        this.reviews = reviews;
    }

    @Operation(summary = "List what waits for an operator",
            description = "Held payments, and payments and refunds with an open outcome. The longest waiting first.")
    @ApiResponse(responseCode = "200", description = "One page")
    @ApiResponse(responseCode = "400", ref = "BadRequest")
    @ApiResponse(responseCode = "401", ref = "Unauthorized")
    @ApiResponse(responseCode = "403", ref = "Forbidden")
    @ApiResponse(responseCode = "500", ref = "InternalError")
    @GetMapping
    ReviewPageResponse search(@Valid @ParameterObject @ModelAttribute ReviewSearchRequest request) {
        return reviews.search(request);
    }

    @Operation(summary = "Get a payment with every operator action",
            description = "Also available after the review has ended.")
    @ApiResponse(responseCode = "200", description = "The payment and its actions")
    @ApiResponse(responseCode = "400", ref = "BadRequest")
    @ApiResponse(responseCode = "401", ref = "Unauthorized")
    @ApiResponse(responseCode = "403", ref = "Forbidden")
    @ApiResponse(responseCode = "404", ref = "NotFound")
    @ApiResponse(responseCode = "500", ref = "InternalError")
    @GetMapping("/{paymentId}")
    ReviewDetailsResponse get(@PathVariable UUID paymentId) {
        return reviews.getDetails(paymentId);
    }

    @Operation(summary = "Let a held payment continue",
            description = "Only for a payment that the fraud service assessed as REVIEW. The accounts and the balance "
                    + "are checked again, so the payment can still be refused. Money has moved only if the returned "
                    + "status is COMPLETED.")
    @ReviewActionResponses
    @PostMapping("/{paymentId}/approve")
    ResponseEntity<ReviewActionResponse> approve(@PathVariable UUID paymentId,
            @Valid @RequestBody ReviewActionRequest request, @Parameter(hidden = true) Operator operator) {
        return respond(paymentId, reviews.approve(
                ReviewCommand.of(ActionType.APPROVE, paymentId, null, request, operator)));
    }

    @Operation(summary = "Decline a held payment", description = "Nothing was sent to the ledger for it.")
    @ReviewActionResponses
    @PostMapping("/{paymentId}/reject")
    ResponseEntity<ReviewActionResponse> reject(@PathVariable UUID paymentId,
            @Valid @RequestBody ReviewActionRequest request, @Parameter(hidden = true) Operator operator) {
        return respond(paymentId, reviews.reject(
                ReviewCommand.of(ActionType.REJECT, paymentId, null, request, operator)));
    }

    @Operation(summary = "Have a held payment assessed that could not be assessed before",
            description = "The payment then follows the fraud service's decision. If the service is still not "
                    + "available, the assessment is repeated automatically for a while.")
    @ReviewActionResponses
    @PostMapping("/{paymentId}/retry-assessment")
    ResponseEntity<ReviewActionResponse> retryAssessment(@PathVariable UUID paymentId,
            @Valid @RequestBody ReviewActionRequest request, @Parameter(hidden = true) Operator operator) {
        return respond(paymentId, reviews.retryAssessment(
                ReviewCommand.of(ActionType.RETRY_ASSESSMENT, paymentId, null, request, operator)));
    }

    @Operation(summary = "Ask the ledger what became of a payment",
            description = "Completes the payment only if the ledger has exactly the expected transfer. Every other "
                    + "answer leaves the outcome open, because a missing transfer may still be committed.")
    @ReviewActionResponses
    @PostMapping("/{paymentId}/recheck-ledger")
    ResponseEntity<ReviewActionResponse> recheckPayment(@PathVariable UUID paymentId,
            @Valid @RequestBody ReviewActionRequest request, @Parameter(hidden = true) Operator operator) {
        return respond(paymentId, reviews.recheckPayment(
                ReviewCommand.of(ActionType.RECHECK_LEDGER, paymentId, null, request, operator)));
    }

    @Operation(summary = "Ask the ledger what became of a refund",
            description = "Completes the refund only if the ledger has exactly the expected reversal of the original "
                    + "transfer.")
    @ReviewActionResponses
    @PostMapping("/refunds/{refundId}/recheck-ledger")
    ResponseEntity<ReviewActionResponse> recheckRefund(@PathVariable UUID refundId,
            @Valid @RequestBody ReviewActionRequest request, @Parameter(hidden = true) Operator operator) {
        UUID paymentId = reviews.findPaymentOfRefund(refundId);
        return respond(paymentId, reviews.recheckRefund(
                ReviewCommand.of(ActionType.RECHECK_LEDGER, paymentId, refundId, request, operator)));
    }

    private ResponseEntity<ReviewActionResponse> respond(UUID paymentId, RecordedAction recorded) {
        return ResponseEntity.ok()
                .header(IdempotencyKey.REPLAYED_HEADER, Boolean.toString(recorded.replayed()))
                .body(new ReviewActionResponse(OperatorActionResponse.from(recorded.action()),
                        reviews.get(paymentId)));
    }
}
