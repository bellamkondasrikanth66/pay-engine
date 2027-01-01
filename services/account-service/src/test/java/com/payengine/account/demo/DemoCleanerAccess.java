package com.payengine.account.demo;

import java.util.UUID;

import org.springframework.boot.test.context.TestComponent;
import org.springframework.jdbc.core.JdbcTemplate;

/** Lets tests of other packages end and remove a demo workspace without waiting for its retention. */
@TestComponent
public class DemoCleanerAccess {

    private final DemoWorkspaces registry;

    private final DemoCleaner cleaner;

    private final JdbcTemplate jdbc;

    DemoCleanerAccess(DemoWorkspaces registry, DemoCleaner cleaner, JdbcTemplate jdbc) {
        this.registry = registry;
        this.cleaner = cleaner;
        this.jdbc = jdbc;
    }

    /** As if the visitor had launched it. */
    public void register(UUID workspace) {
        jdbc.update("DELETE FROM demo_workspaces");
        jdbc.update("""
                INSERT INTO demo_workspaces (id, replaces, generation, status, stage, created_at, ready_at, expires_at,
                    ends_at)
                VALUES (?, gen_random_uuid(), 1, 'READY', 'NOTIFICATIONS', now(), now(), now() + INTERVAL '1 hour',
                    now() + INTERVAL '1 hour')
                """, workspace);
    }

    public void end(UUID workspace) {
        registry.retire(workspace);
        cleaner.cleanUp();
    }

    /** One attempt, which can be refused. */
    public void remove(UUID workspace) {
        jdbc.update("UPDATE demo_workspaces SET next_attempt_at = now() - INTERVAL '1 second' WHERE id = ?", workspace);
        cleaner.cleanUp();
    }
}
