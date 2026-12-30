package com.payengine.reconciliation.source;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.payengine.reconciliation.projection.PaymentSnapshot;

import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

/** Reads payments from the service that owns them. Must not run while a transaction is open. */
@Component
@Transactional(propagation = Propagation.NEVER)
public class PaymentServiceClient {

    private static final String PATH = "/internal/v1/payments/verification";

    private static final ParameterizedTypeReference<List<PaymentSnapshot>> PAYMENTS =
            new ParameterizedTypeReference<>() { };

    private final RestClient http;

    public PaymentServiceClient(RestClient paymentServiceHttp) {
        this.http = paymentServiceHttp;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Page(List<PaymentSnapshot> payments, String nextCursor) {
    }

    /** Which time of a payment a scan refers to. */
    public enum Order {
        CREATED,
        UPDATED
    }

    /**
     * @param from null for no lower limit
     * @param after the cursor of the previous page, or null for the first one
     */
    public Page scan(Order order, Instant from, Instant to, String after, int size) {
        return SourceCalls.call(SourceService.PAYMENT_SERVICE, () -> http.get().uri(uri -> uri.path(PATH)
                .queryParam("by", order)
                .queryParam("to", to)
                .queryParam("size", size)
                .queryParamIfPresent("from", Optional.ofNullable(from))
                .queryParamIfPresent("after", Optional.ofNullable(after)).build())
                .retrieve().body(Page.class),
                page -> SourceCalls.all(page.payments(), PaymentServiceClient::isComplete));
    }

    public Optional<PaymentSnapshot> find(UUID id) {
        return SourceCalls.call(SourceService.PAYMENT_SERVICE, () -> {
            try {
                return Optional.of(http.get().uri(PATH + "/{id}", id).retrieve().body(PaymentSnapshot.class));
            }
            catch (HttpClientErrorException.NotFound ex) {
                // Anything else that listens on this address would not use this code.
                if (ex.getResponseBodyAsString().contains("\"PAYMENT_NOT_FOUND\"")) {
                    return Optional.<PaymentSnapshot>empty();
                }
                throw ex;
            }
        }, found -> found.isEmpty() || isComplete(found.get()));
    }

    public List<PaymentSnapshot> findClaiming(Collection<UUID> references, Collection<UUID> transactions) {
        return SourceCalls.call(SourceService.PAYMENT_SERVICE, () -> http.get().uri(uri -> uri.path(PATH + "/claims")
                .queryParam("referenceId", references).queryParam("transactionId", transactions).build())
                .retrieve().body(PAYMENTS), payments -> SourceCalls.all(payments, PaymentServiceClient::isComplete));
    }

    private static boolean isComplete(PaymentSnapshot payment) {
        return payment.id() != null && payment.paymentReference() != null && payment.sourceAccountId() != null
                && payment.destinationAccountId() != null && payment.amount() != null && payment.currency() != null
                && payment.status() != null && payment.createdAt() != null && payment.updatedAt() != null
                && payment.isIdentifiable()
                && SourceCalls.all(payment.refunds(), refund -> refund.id() != null && refund.status() != null
                        && refund.refundReference() != null && refund.amount() != null && refund.currency() != null);
    }
}
