package com.payengine.payment.verification;

import java.util.List;
import java.util.UUID;

import com.payengine.payment.exception.ErrorCode;
import com.payengine.payment.exception.PaymentException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springdoc.core.annotations.ParameterObject;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Internal: verification")
@RestController
@RequestMapping("/internal/v1/payments/verification")
class VerificationController {

    private final PaymentVerification verification;

    VerificationController(PaymentVerification verification) {
        this.verification = verification;
    }

    @Operation(summary = "Read all payments of a period in pages", description = "Oldest first, with their refunds.")
    @ApiResponse(responseCode = "200", description = "One page")
    @ApiResponse(responseCode = "400", ref = "BadRequest")
    @ApiResponse(responseCode = "500", ref = "InternalError")
    @GetMapping
    PaymentScanPage scan(@Valid @ParameterObject @ModelAttribute PaymentScanRequest request) {
        return verification.scan(request);
    }

    @Operation(summary = "Find the payments that know a ledger transaction",
            description = "Looks at the transfers and reversals of all payments and refunds. An empty list means "
                    + "that no payment knows any of them.")
    @ApiResponse(responseCode = "200", description = "The payments, oldest first")
    @ApiResponse(responseCode = "400", ref = "BadRequest")
    @ApiResponse(responseCode = "500", ref = "InternalError")
    @GetMapping("/claims")
    List<VerificationPayment> findClaiming(@Valid @ParameterObject @ModelAttribute ClaimedPostingsRequest request) {
        return verification.findClaiming(request);
    }

    @Operation(summary = "Get a payment with everything that identifies it in the ledger")
    @ApiResponse(responseCode = "200", description = "The payment")
    @ApiResponse(responseCode = "400", ref = "BadRequest")
    @ApiResponse(responseCode = "404", ref = "NotFound")
    @ApiResponse(responseCode = "500", ref = "InternalError")
    @GetMapping("/{paymentId}")
    VerificationPayment get(@PathVariable UUID paymentId) {
        return verification.find(paymentId).orElseThrow(() -> new PaymentException(ErrorCode.PAYMENT_NOT_FOUND,
                "Payment " + paymentId + " was not found."));
    }

    @Operation(summary = "See when the events of a payment were stored and published", description = "Oldest first.")
    @ApiResponse(responseCode = "200", description = "The events. An unknown payment has none")
    @ApiResponse(responseCode = "400", ref = "BadRequest")
    @ApiResponse(responseCode = "500", ref = "InternalError")
    @GetMapping("/{paymentId}/events")
    List<VerificationEvent> findEvents(@PathVariable UUID paymentId) {
        return verification.findEvents(paymentId);
    }
}
