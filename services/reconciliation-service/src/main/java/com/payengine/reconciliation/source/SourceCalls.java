package com.payengine.reconciliation.source;

import java.util.List;
import java.util.function.Predicate;
import java.util.function.Supplier;

import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/** Tells an unusable answer apart from an answer. */
final class SourceCalls {

    private SourceCalls() {
    }

    /** @param usable whether the answer contains everything that a comparison needs */
    static <T> T call(SourceService service, Supplier<T> request, Predicate<T> usable) {
        T answer;
        try {
            answer = request.get();
        }
        catch (RestClientResponseException ex) {
            throw new SourceUnavailableException(service, "answered with status " + ex.getStatusCode().value(), ex);
        }
        catch (RestClientException ex) {
            throw new SourceUnavailableException(service, "did not answer", ex);
        }
        if (answer == null || !usable.test(answer)) {
            throw new SourceUnavailableException(service, "sent an incomplete answer", null);
        }
        return answer;
    }

    static <T> boolean all(List<T> items, Predicate<T> usable) {
        return items != null && items.stream().allMatch(item -> item != null && usable.test(item));
    }
}
