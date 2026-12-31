package com.payengine.account.demo;

import java.time.Instant;
import java.util.UUID;

/**
 * One attempt to prepare or remove a workspace.
 *
 * @param attempt counts from 1 and identifies the attempt, because no two have the same number
 */
record DemoTask(UUID workspaceId, DemoStage stage, boolean announced, Instant createdAt, Instant retiredAt,
        int attempt) {
}
