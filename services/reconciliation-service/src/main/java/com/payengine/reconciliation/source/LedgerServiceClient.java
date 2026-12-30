package com.payengine.reconciliation.source;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.payengine.reconciliation.projection.LedgerSnapshot;

import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClient;

/** Reads from the ledger, which decides what really moved. Must not run while a transaction is open. */
@Component
@Transactional(propagation = Propagation.NEVER)
public class LedgerServiceClient {

    private static final String PATH = "/internal/v1/ledger/verification";

    private static final ParameterizedTypeReference<List<LedgerSnapshot>> TRANSACTIONS =
            new ParameterizedTypeReference<>() { };

    private final RestClient http;

    public LedgerServiceClient(RestClient ledgerServiceHttp) {
        this.http = ledgerServiceHttp;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Page(List<LedgerSnapshot> transactions, String nextCursor) {
    }

    /**
     * @param from null for no lower limit
     * @param after the cursor of the previous page, or null for the first one
     */
    public Page scan(Instant from, Instant to, String after, int size) {
        return SourceCalls.call(SourceService.LEDGER_SERVICE, () -> http.get().uri(uri -> uri
                .path(PATH + "/transactions")
                .queryParam("to", to)
                .queryParam("size", size)
                .queryParamIfPresent("from", Optional.ofNullable(from))
                .queryParamIfPresent("after", Optional.ofNullable(after)).build())
                .retrieve().body(Page.class),
                page -> SourceCalls.all(page.transactions(), LedgerServiceClient::isComplete));
    }

    /** Whatever is not in the answer had not been committed when the ledger looked. */
    public List<LedgerSnapshot> findRelated(Collection<UUID> references, Collection<UUID> transactions) {
        return SourceCalls.call(SourceService.LEDGER_SERVICE, () -> http.get().uri(uri -> uri
                .path(PATH + "/transactions/related")
                .queryParam("referenceId", references).queryParam("transactionId", transactions).build())
                .retrieve().body(TRANSACTIONS),
                transactionsFound -> SourceCalls.all(transactionsFound, LedgerServiceClient::isComplete));
    }

    public LedgerIntegrity checkIntegrity() {
        return SourceCalls.call(SourceService.LEDGER_SERVICE, () -> http.get().uri(PATH + "/integrity")
                .retrieve().body(LedgerIntegrity.class), LedgerIntegrity::isComplete);
    }

    private static boolean isComplete(LedgerSnapshot transaction) {
        return transaction.id() != null && transaction.referenceId() != null && transaction.type() != null
                && transaction.amount() != null && transaction.currency() != null && transaction.createdAt() != null;
    }
}
