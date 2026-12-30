package com.payengine.ledger.posting;

import java.util.UUID;

import com.payengine.ledger.idempotency.IdempotencyKey;
import com.payengine.ledger.journal.TransactionResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Internal: postings")
@RestController
class ReversalController {

    private final ReversalService reversalService;

    ReversalController(ReversalService reversalService) {
        this.reversalService = reversalService;
    }

    @Operation(summary = "Reverse a deposit or transfer in full",
            description = "Posts a new transaction with opposite entries. The original is never changed.")
    @ApiResponse(responseCode = "201", description = "Reversed now, or by an identical earlier request")
    @ApiResponse(responseCode = "400", ref = "BadRequest")
    @ApiResponse(responseCode = "404", ref = "NotFound")
    @ApiResponse(responseCode = "409", ref = "Conflict")
    @ApiResponse(responseCode = "422", ref = "Rejected")
    @ApiResponse(responseCode = "500", ref = "InternalError")
    @ApiResponse(responseCode = "503", ref = "Unavailable")
    @PostMapping("/internal/v1/ledger/transactions/{id}/reverse")
    ResponseEntity<TransactionResponse> reverse(
            @PathVariable UUID id,
            @Parameter(schema = @Schema(type = "string", maxLength = 255))
            @RequestHeader(IdempotencyKey.HEADER) IdempotencyKey key,
            @Valid @RequestBody ReversalRequest request) {
        return reversalService.reverse(key, id, request).toResponseEntity();
    }
}
