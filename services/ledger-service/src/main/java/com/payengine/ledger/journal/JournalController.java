package com.payengine.ledger.journal;

import java.util.UUID;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springdoc.core.annotations.ParameterObject;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class JournalController {

    private final JournalService journalService;

    public JournalController(JournalService journalService) {
        this.journalService = journalService;
    }

    @Tag(name = "Ledger")
    @Operation(summary = "List an account's entries", description = "Newest first, in the order they were posted.")
    @ApiResponse(responseCode = "200", description = "One page of entries")
    @ApiResponse(responseCode = "400", ref = "BadRequest")
    @ApiResponse(responseCode = "404", ref = "NotFound")
    @ApiResponse(responseCode = "500", ref = "InternalError")
    @GetMapping("/api/v1/ledger/accounts/{id}/entries")
    public AccountEntryPageResponse getEntries(@PathVariable UUID id,
            @Valid @ParameterObject @ModelAttribute PageRequestParameters page) {
        return journalService.getEntries(id, page);
    }

    @Tag(name = "Ledger")
    @Operation(summary = "Get a transaction with its entries")
    @ApiResponse(responseCode = "200", description = "The transaction")
    @ApiResponse(responseCode = "400", ref = "BadRequest")
    @ApiResponse(responseCode = "404", ref = "NotFound")
    @ApiResponse(responseCode = "500", ref = "InternalError")
    @GetMapping("/api/v1/ledger/transactions/{id}")
    public TransactionResponse get(@PathVariable UUID id) {
        return journalService.get(id);
    }

    @Tag(name = "Internal: postings")
    @Operation(summary = "Find a transaction by its external reference",
            description = "Use this after a lost response. A 404 means nothing has been committed so far; a request "
                    + "that is still running may commit later, so retry with the same key instead of giving up.")
    @ApiResponse(responseCode = "200", description = "The transaction was posted")
    @ApiResponse(responseCode = "400", ref = "BadRequest")
    @ApiResponse(responseCode = "404", ref = "NotFound")
    @ApiResponse(responseCode = "500", ref = "InternalError")
    @GetMapping("/internal/v1/ledger/postings/{referenceId}")
    public TransactionResponse getByReference(@PathVariable UUID referenceId) {
        return journalService.getByReference(referenceId);
    }
}
