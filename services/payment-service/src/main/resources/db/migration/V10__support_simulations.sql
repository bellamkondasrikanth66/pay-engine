-- The failure that a payment of the Simulation Lab meets on its first attempt. It is set when the
-- payment is created and never changes. Every other payment has none, and development cannot.
ALTER TABLE payments
    ADD COLUMN controlled_failure VARCHAR(20),
    ADD CONSTRAINT ck_payments_controlled_failure CHECK (controlled_failure IS NULL
        OR (controlled_failure IN ('LEDGER_RESPONSE_LOST', 'LEDGER_UNAVAILABLE', 'NOTIFICATION_DELAYED')
            AND workspace_id <> '00000000-0000-0000-0000-00000000de00'));

-- Payments that a simulation has taken from the visitor's allowance. The row makes sure that a
-- repeated request of the same simulation takes nothing twice.
CREATE TABLE simulation_reservations (
    workspace_id UUID        NOT NULL DEFAULT current_workspace(),
    run_id       UUID        NOT NULL,
    payments     INTEGER     NOT NULL,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),

    CONSTRAINT pk_simulation_reservations PRIMARY KEY (workspace_id, run_id),
    CONSTRAINT fk_simulation_reservations_workspace FOREIGN KEY (workspace_id) REFERENCES workspaces (id),
    CONSTRAINT ck_simulation_reservations_payments CHECK (payments BETWEEN 1 AND 5)
);

ALTER TABLE simulation_reservations ENABLE ROW LEVEL SECURITY, FORCE ROW LEVEL SECURITY;
CREATE POLICY own_workspace ON simulation_reservations
    USING (workspace_id = (SELECT current_workspace()))
    WITH CHECK (workspace_id = (SELECT current_workspace()));
CREATE POLICY read_across_workspaces ON simulation_reservations FOR SELECT USING ((SELECT is_across_workspaces()));
CREATE POLICY update_across_workspaces ON simulation_reservations FOR UPDATE
    USING ((SELECT is_across_workspaces())) WITH CHECK ((SELECT is_across_workspaces()));
CREATE TRIGGER tr_simulation_reservations_stay_in_workspace BEFORE UPDATE OF workspace_id ON simulation_reservations
    FOR EACH ROW EXECUTE FUNCTION reject_workspace_change();
GRANT SELECT, INSERT ON simulation_reservations TO "${runtimeRole}";

-- Only the line about the new table was added.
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
    DELETE FROM simulation_reservations WHERE workspace_id = target;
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
