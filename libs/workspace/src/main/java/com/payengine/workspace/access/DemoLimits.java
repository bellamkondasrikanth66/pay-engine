package com.payengine.workspace.access;

import com.payengine.workspace.WorkspaceContext;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Keeps one visitor from filling the databases. Only what a visitor does counts, and neither the
 * records that a demo starts with nor local development.
 */
public class DemoLimits {

    private final JdbcClient jdbc;

    DemoLimits(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Whether the current request comes from a demo visitor. */
    public static boolean apply() {
        return Callers.isClient() && !WorkspaceContext.current().equals(WorkspaceContext.DEVELOPMENT);
    }

    /**
     * Counts one use. It has to be a part of the transaction that stores the record. The workspace
     * cannot be retired until that transaction ends, and nothing new begins in a retired one.
     *
     * @param activity what is counted, a short constant
     * @throws DemoLimitException if the visitor has used up the limit or the workspace has ended
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void count(String activity, int limit, String whatIsLimited) {
        if (!apply()) {
            return;
        }
        boolean active = jdbc.sql("SELECT TRUE FROM workspaces WHERE id = :id AND retired_at IS NULL FOR SHARE")
                .param("id", WorkspaceContext.current()).query(Boolean.class).optional().orElse(false);
        if (!active) {
            throw new DemoLimitException(DemoLimitException.ENDED, "This demo workspace has ended.");
        }
        int counted = jdbc.sql("""
                INSERT INTO workspace_usage (activity, used) SELECT :activity, 1 WHERE :limit > 0
                ON CONFLICT (workspace_id, activity) DO UPDATE SET used = workspace_usage.used + 1
                WHERE workspace_usage.used < :limit
                """).param("activity", activity).param("limit", limit).update();
        if (counted == 0) {
            throw new DemoLimitException(DemoLimitException.REACHED, "A demo workspace can have at most " + limit + " "
                    + whatIsLimited + ". Reset the demo to start again.");
        }
    }
}
