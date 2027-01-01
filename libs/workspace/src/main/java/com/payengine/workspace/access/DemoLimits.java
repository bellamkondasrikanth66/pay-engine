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
        if (apply()) {
            take(activity, 1, limit, whatIsLimited);
        }
    }

    /**
     * Counts several uses at once, for what a service does on behalf of the visitor. Either all of
     * them fit or none is counted. The same rules apply as for {@link #count}.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void take(String activity, int uses, int limit, String whatIsLimited) {
        boolean active = jdbc.sql("SELECT TRUE FROM workspaces WHERE id = :id AND retired_at IS NULL FOR SHARE")
                .param("id", WorkspaceContext.current()).query(Boolean.class).optional().orElse(false);
        if (!active) {
            throw new DemoLimitException(DemoLimitException.ENDED, "This demo workspace has ended.");
        }
        int counted = jdbc.sql("""
                INSERT INTO workspace_usage (activity, used) SELECT :activity, :uses WHERE :limit >= :uses
                ON CONFLICT (workspace_id, activity) DO UPDATE SET used = workspace_usage.used + :uses
                WHERE workspace_usage.used + :uses <= :limit
                """).param("activity", activity).param("uses", uses).param("limit", limit).update();
        if (counted == 0) {
            throw new DemoLimitException(DemoLimitException.REACHED, "A demo workspace can have at most " + limit + " "
                    + whatIsLimited + ". Reset the demo to start again.");
        }
    }

    /** How much of a limit the visitor of the current workspace has used. */
    public int used(String activity) {
        return jdbc.sql("SELECT used FROM workspace_usage WHERE activity = :activity").param("activity", activity)
                .query(Integer.class).optional().orElse(0);
    }
}
