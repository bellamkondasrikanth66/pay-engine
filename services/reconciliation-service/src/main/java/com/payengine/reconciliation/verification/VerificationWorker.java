package com.payengine.reconciliation.verification;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;

import com.payengine.observability.Spans;
import com.payengine.reconciliation.correlation.CorrelationId;
import com.payengine.reconciliation.projection.VerificationQueue;
import com.payengine.reconciliation.projection.VerificationQueue.Claim;
import com.payengine.reconciliation.source.SourceUnavailableException;
import com.payengine.workspace.WorkspaceContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.stereotype.Component;

/** Verifies what events have changed, once the grace period is over. */
@Component
public class VerificationWorker {

    private static final Logger log = LoggerFactory.getLogger(VerificationWorker.class);

    private final VerificationQueue queue;

    private final Verifier verifier;

    private final VerificationProperties properties;

    private final Clock clock;

    private final Spans spans;

    VerificationWorker(VerificationQueue queue, Verifier verifier, VerificationProperties properties, Clock clock,
            Spans spans) {
        this.queue = queue;
        this.verifier = verifier;
        this.properties = properties;
        this.clock = clock;
        this.spans = spans;
    }

    /** Verifies what is due, at most one batch. */
    public void verifyDueSubjects() {
        for (int i = 0; i < properties.batchSize(); i++) {
            Optional<Claim> claim = queue.claimNext(properties.claimDuration());
            if (claim.isEmpty()) {
                return;
            }
            try (CorrelationId.Scope scope = CorrelationId.use(CorrelationId.current());
                    WorkspaceContext.Scope workspace = WorkspaceContext.use(claim.get().workspaceId());
                    Spans.Scope span = spans.root("reconciliation.verify")) {
                span.tag("subject", claim.get().subject().type());
                if (!verify(claim.get())) {
                    return;
                }
            }
        }
    }

    /** @return false if a service is unavailable, so that trying more subjects makes no sense */
    private boolean verify(Claim claim) {
        try {
            Instant recheckAt = verifier.check(claim.subject()).recheckAt();
            if (recheckAt == null) {
                queue.remove(claim);
            }
            else {
                queue.postpone(claim, recheckAt);
            }
            return true;
        }
        catch (SourceUnavailableException ex) {
            queue.postpone(claim, clock.instant().plus(properties.retryDelay()));
            log.atWarn().addKeyValue("downstreamService", ex.service()).addKeyValue("subjectId", claim.subject().id())
                    .addKeyValue("attempts", claim.attempts())
                    .log("Verification is postponed because a service is unavailable");
            return false;
        }
    }
}
