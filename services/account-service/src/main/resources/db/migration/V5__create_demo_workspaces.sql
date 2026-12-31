-- The temporary workspaces of demo visitors. This table is the only truth about how many exist, and
-- a worker finishes from it whatever was interrupted. It describes workspaces and belongs to none.
CREATE TABLE demo_workspaces (
    id              UUID        NOT NULL,
    -- Both make a repeated request find the workspace that the first one has created.
    launch_key      CHAR(64),
    replaces        UUID,
    generation      INTEGER     NOT NULL,
    status          VARCHAR(12) NOT NULL,
    stage           VARCHAR(13) NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL,
    ready_at        TIMESTAMPTZ,
    -- When it ends unless the visitor continues, and when it ends in any case.
    expires_at      TIMESTAMPTZ NOT NULL,
    ends_at         TIMESTAMPTZ NOT NULL,
    retired_at      TIMESTAMPTZ,
    -- Work for the worker. The number of the attempt also tells an outdated worker from the current one.
    next_attempt_at TIMESTAMPTZ,
    attempt_count   INTEGER     NOT NULL DEFAULT 0,
    last_error      VARCHAR(100),

    CONSTRAINT pk_demo_workspaces PRIMARY KEY (id),
    CONSTRAINT uq_demo_workspaces_launch_key UNIQUE (launch_key),
    CONSTRAINT uq_demo_workspaces_replaces UNIQUE (replaces),
    CONSTRAINT ck_demo_workspaces_origin CHECK ((launch_key IS NULL) <> (replaces IS NULL)),
    CONSTRAINT ck_demo_workspaces_launch_key CHECK (launch_key ~ '^[0-9a-f]{64}$'),
    CONSTRAINT ck_demo_workspaces_generation CHECK (generation >= 1),
    CONSTRAINT ck_demo_workspaces_stage
        CHECK (stage IN ('REGISTRATION', 'ACCOUNTS', 'BALANCES', 'ACTIVITY', 'NOTIFICATIONS')),
    CONSTRAINT ck_demo_workspaces_end CHECK (expires_at <= ends_at),
    CONSTRAINT ck_demo_workspaces_status CHECK (CASE status
        WHEN 'PROVISIONING' THEN next_attempt_at IS NOT NULL AND ready_at IS NULL AND retired_at IS NULL
        WHEN 'READY' THEN next_attempt_at IS NULL AND ready_at IS NOT NULL AND retired_at IS NULL
        WHEN 'FAILED' THEN next_attempt_at IS NULL AND ready_at IS NULL AND retired_at IS NULL
        -- First the other services are told, then the records are removed.
        WHEN 'RETIRED' THEN next_attempt_at IS NOT NULL AND retired_at IS NOT NULL
        WHEN 'ANNOUNCED' THEN next_attempt_at IS NOT NULL AND retired_at IS NOT NULL
        ELSE FALSE
    END)
);

CREATE INDEX ix_demo_workspaces_due ON demo_workspaces (next_attempt_at) WHERE next_attempt_at IS NOT NULL;
CREATE INDEX ix_demo_workspaces_expiry ON demo_workspaces (expires_at) WHERE retired_at IS NULL;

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

CREATE OR REPLACE FUNCTION purge_workspace(target UUID) RETURNS BOOLEAN
    LANGUAGE plpgsql AS $$
DECLARE
    caller_workspace TEXT := COALESCE(current_setting('payengine.workspace', TRUE), '');
BEGIN
    PERFORM FROM workspaces WHERE id = target AND kind = 'DEMO' AND retired_at IS NOT NULL FOR UPDATE;
    IF NOT FOUND THEN
        RETURN NOT EXISTS (SELECT FROM workspaces WHERE id = target);
    END IF;
    PERFORM set_config('payengine.workspace', target::text, TRUE);
    IF EXISTS (SELECT FROM wallet_requests WHERE completed_at IS NULL) THEN
        PERFORM set_config('payengine.workspace', caller_workspace, TRUE);
        RETURN FALSE;
    END IF;
    UPDATE workspaces SET purging = TRUE WHERE id = target;
    DELETE FROM workspace_usage WHERE workspace_id = target;
    DELETE FROM wallet_requests WHERE workspace_id = target;
    DELETE FROM accounts WHERE workspace_id = target;
    DELETE FROM customers WHERE workspace_id = target;
    INSERT INTO purged_workspaces (id, purged_at) VALUES (target, now());
    -- From here on, a foreign key rejects everything that still wants to belong to it.
    DELETE FROM workspaces WHERE id = target;
    PERFORM set_config('payengine.workspace', caller_workspace, TRUE);
    RETURN TRUE;
END;
$$;
