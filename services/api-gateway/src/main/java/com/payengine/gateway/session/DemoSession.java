package com.payengine.gateway.session;

import java.time.Instant;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * What the visitor's browser needs to know. It never learns the ID of the workspace.
 *
 * @param stage             what is being prepared, as long as the workspace is not ready
 * @param generation        has to be repeated in every request to the workspace
 * @param expiresAt         when the session ends unless the visitor continues
 * @param endsAt            when it ends in any case
 * @param serverTime        for calculating the time left, whatever the clock of the visitor says
 * @param developmentAccess whether this computer may also use the development workspace
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
record DemoSession(Status status, String stage, Integer generation, String csrfToken, Instant expiresAt,
        Instant endsAt, Instant serverTime, boolean developmentAccess) {

    static DemoSession none(boolean developmentAccess) {
        return new DemoSession(Status.NONE, null, null, null, null, null, Instant.now(), developmentAccess);
    }

    static DemoSession of(VisitorSession session, Status status, String stage, boolean developmentAccess) {
        return new DemoSession(status, stage, session.generation(), session.csrfToken(), session.expiresAt(),
                session.endsAt(), Instant.now(), developmentAccess);
    }

    enum Status {
        /** There is no session, or it has ended. */
        NONE,
        PREPARING,
        READY,
        /** The preparation was given up. A reset tries again. */
        FAILED
    }
}
