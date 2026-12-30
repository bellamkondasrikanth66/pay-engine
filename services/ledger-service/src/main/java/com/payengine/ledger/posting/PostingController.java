package com.payengine.ledger.posting;

import com.payengine.ledger.idempotency.IdempotencyKey;
import com.payengine.ledger.journal.TransactionResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Internal: postings")
@RestController
@RequestMapping("/internal/v1/ledger")
class PostingController {

    private final PostingService postingService;

    PostingController(PostingService postingService) {
        this.postingService = postingService;
    }

    @Operation(summary = "Deposit simulated money",
            description = "Debits the system funding account and credits the customer account.")
    @ApiResponse(responseCode = "201", description = "Posted now, or by an identical earlier request")
    @ApiResponse(responseCode = "400", ref = "BadRequest")
    @ApiResponse(responseCode = "404", ref = "NotFound")
    @ApiResponse(responseCode = "409", ref = "Conflict")
    @ApiResponse(responseCode = "422", ref = "Rejected")
    @ApiResponse(responseCode = "500", ref = "InternalError")
    @ApiResponse(responseCode = "503", ref = "Unavailable")
    @PostMapping("/deposits")
    ResponseEntity<TransactionResponse> deposit(
            @Parameter(schema = @Schema(type = "string", maxLength = 255))
            @RequestHeader(IdempotencyKey.HEADER) IdempotencyKey key,
            @Valid @RequestBody DepositRequest request) {
        return postingService.deposit(key, request).toResponseEntity();
    }

    @Operation(summary = "Transfer money between two customer accounts",
            description = "Debits the source account and credits the destination account.")
    @ApiResponse(responseCode = "201", description = "Posted now, or by an identical earlier request")
    @ApiResponse(responseCode = "400", ref = "BadRequest")
    @ApiResponse(responseCode = "404", ref = "NotFound")
    @ApiResponse(responseCode = "409", ref = "Conflict")
    @ApiResponse(responseCode = "422", ref = "Rejected")
    @ApiResponse(responseCode = "500", ref = "InternalError")
    @ApiResponse(responseCode = "503", ref = "Unavailable")
    @PostMapping("/transfers")
    ResponseEntity<TransactionResponse> transfer(
            @Parameter(schema = @Schema(type = "string", maxLength = 255))
            @RequestHeader(IdempotencyKey.HEADER) IdempotencyKey key,
            @Valid @RequestBody TransferRequest request) {
        return postingService.transfer(key, request).toResponseEntity();
    }
}
