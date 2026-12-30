package com.payengine.ledger.verification;

import java.util.List;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springdoc.core.annotations.ParameterObject;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Internal: verification")
@RestController
@RequestMapping("/internal/v1/ledger/verification")
class VerificationController {

    private final LedgerVerification verification;

    VerificationController(LedgerVerification verification) {
        this.verification = verification;
    }

    @Operation(summary = "Read all transactions of a period in pages",
            description = "Oldest first. A posting that was still being committed can appear with a time slightly "
                    + "before the end of the period, so the next scan should overlap with this one.")
    @ApiResponse(responseCode = "200", description = "One page")
    @ApiResponse(responseCode = "400", ref = "BadRequest")
    @ApiResponse(responseCode = "500", ref = "InternalError")
    @GetMapping("/transactions")
    TransactionScanPage scan(@Valid @ParameterObject @ModelAttribute TransactionScanRequest request) {
        return verification.scan(request);
    }

    @Operation(summary = "Find transactions by reference or ID, with their reversals",
            description = "An empty list means that nothing is committed so far. A request that is still running "
                    + "may commit later.")
    @ApiResponse(responseCode = "200", description = "The transactions, oldest first")
    @ApiResponse(responseCode = "400", ref = "BadRequest")
    @ApiResponse(responseCode = "500", ref = "InternalError")
    @GetMapping("/transactions/related")
    List<VerificationTransaction> findRelated(
            @Valid @ParameterObject @ModelAttribute RelatedTransactionsRequest request) {
        return verification.findRelated(request);
    }

    @Operation(summary = "Check the ledger's own consistency",
            description = "Recalculates every balance and transaction from the journal. Changes nothing.")
    @ApiResponse(responseCode = "200", description = "The result, whether or not the ledger is consistent")
    @ApiResponse(responseCode = "500", ref = "InternalError")
    @GetMapping("/integrity")
    IntegrityReport checkIntegrity() {
        return verification.checkIntegrity();
    }
}
