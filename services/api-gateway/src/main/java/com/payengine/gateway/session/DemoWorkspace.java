package com.payengine.gateway.session;

import java.time.Instant;
import java.util.UUID;

/** A visitor's workspace as the account service describes it. */
record DemoWorkspace(UUID id, int generation, Status status, String stage, Instant createdAt, Instant expiresAt,
        Instant endsAt) {

    enum Status {
        PROVISIONING,
        READY,
        FAILED,
        ENDED
    }
}
