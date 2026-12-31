-- How much of its allowance the visitor of a demo workspace has used. It is counted in the
-- transaction that stores the record, so that simultaneous requests cannot exceed a limit.
CREATE TABLE workspace_usage (
    workspace_id UUID        NOT NULL DEFAULT current_workspace(),
    activity     VARCHAR(20) NOT NULL,
    used         INTEGER     NOT NULL,

    CONSTRAINT pk_workspace_usage PRIMARY KEY (workspace_id, activity),
    CONSTRAINT fk_workspace_usage_workspace FOREIGN KEY (workspace_id) REFERENCES workspaces (id),
    CONSTRAINT ck_workspace_usage_used CHECK (used > 0)
);

ALTER TABLE workspace_usage ENABLE ROW LEVEL SECURITY, FORCE ROW LEVEL SECURITY;
CREATE POLICY own_workspace ON workspace_usage
    USING (workspace_id = (SELECT current_workspace()))
    WITH CHECK (workspace_id = (SELECT current_workspace()));
CREATE POLICY read_across_workspaces ON workspace_usage FOR SELECT USING ((SELECT is_across_workspaces()));
CREATE POLICY update_across_workspaces ON workspace_usage FOR UPDATE
    USING ((SELECT is_across_workspaces())) WITH CHECK ((SELECT is_across_workspaces()));
CREATE TRIGGER tr_workspace_usage_stay_in_workspace BEFORE UPDATE OF workspace_id ON workspace_usage
    FOR EACH ROW EXECUTE FUNCTION reject_workspace_change();
GRANT SELECT, INSERT, UPDATE (used) ON workspace_usage TO "${runtimeRole}";

CREATE OR REPLACE FUNCTION purge_workspace(target UUID) RETURNS BOOLEAN
    LANGUAGE plpgsql SECURITY DEFINER SET search_path = public, pg_temp AS $$
DECLARE
    caller_workspace TEXT := COALESCE(current_setting('payengine.workspace', TRUE), '');
BEGIN
    PERFORM FROM workspaces WHERE id = target AND kind = 'DEMO' AND retired_at IS NOT NULL FOR UPDATE;
    IF NOT FOUND THEN
        RETURN NOT EXISTS (SELECT FROM workspaces WHERE id = target);
    END IF;
    PERFORM set_config('payengine.workspace', target::text, TRUE);
    IF EXISTS (SELECT FROM payments WHERE COALESCE(lease_expires_at, next_retry_at) IS NOT NULL)
        OR EXISTS (SELECT FROM refunds WHERE COALESCE(lease_expires_at, next_retry_at) IS NOT NULL)
        OR EXISTS (SELECT FROM outbox_events WHERE status <> 'PUBLISHED') THEN
        PERFORM set_config('payengine.workspace', caller_workspace, TRUE);
        RETURN FALSE;
    END IF;
    UPDATE workspaces SET purging = TRUE WHERE id = target;
    DELETE FROM workspace_usage WHERE workspace_id = target;
    DELETE FROM payment_status_history WHERE workspace_id = target;
    DELETE FROM payment_attempts WHERE workspace_id = target;
    DELETE FROM payment_idempotency WHERE workspace_id = target;
    DELETE FROM outbox_events WHERE workspace_id = target;
    -- Payments and approvals refer to each other, so they have to go in one statement.
    WITH approvals AS (DELETE FROM payment_approvals WHERE workspace_id = target),
        actions AS (DELETE FROM operator_actions WHERE workspace_id = target),
        returned AS (DELETE FROM refunds WHERE workspace_id = target)
    DELETE FROM payments WHERE workspace_id = target;
    INSERT INTO purged_workspaces (id, purged_at) VALUES (target, now());
    -- From here on, a foreign key rejects everything that still wants to belong to it.
    DELETE FROM workspaces WHERE id = target;
    PERFORM set_config('payengine.workspace', caller_workspace, TRUE);
    RETURN TRUE;
END;
$$;
