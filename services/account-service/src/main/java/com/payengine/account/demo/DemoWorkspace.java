package com.payengine.account.demo;

import java.time.Instant;
import java.util.UUID;

/**
 * A visitor's workspace as the gateway sees it.
 *
 * @param generation counts from 1 and grows with every reset
 * @param expiresAt  when it ends unless the visitor continues
 * @param endsAt     when it ends in any case
 */
record DemoWorkspace(UUID id, int generation, DemoStatus status, DemoStage stage, Instant createdAt,
        Instant expiresAt, Instant endsAt) {
}
