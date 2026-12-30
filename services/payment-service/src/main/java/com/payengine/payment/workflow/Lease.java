package com.payengine.payment.workflow;

import java.time.Instant;
import java.util.UUID;

/**
 * The exclusive right to change one unfinished payment or refund. Every claim has its own
 * owner ID, so a worker that lost its lease can never be mistaken for the current one.
 */
public record Lease(UUID owner, Instant expiresAt) {
}
