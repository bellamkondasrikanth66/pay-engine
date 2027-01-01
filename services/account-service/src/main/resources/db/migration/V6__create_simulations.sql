-- The second workspace that holds the payments of a visitor's simulations. It is removed with the
-- visitor's own one. See docs/adr/033-simulation-lab.md.
CREATE TABLE simulation_labs (
    workspace_id  UUID        NOT NULL DEFAULT current_workspace(),
    lab_id        UUID        NOT NULL,
    created_at    TIMESTAMPTZ NOT NULL,
    -- When every service knew it.
    registered_at TIMESTAMPTZ,

    CONSTRAINT pk_simulation_labs PRIMARY KEY (workspace_id),
    CONSTRAINT uq_simulation_labs_lab UNIQUE (lab_id),
    CONSTRAINT fk_simulation_labs_workspace FOREIGN KEY (workspace_id) REFERENCES workspaces (id),
    CONSTRAINT ck_simulation_labs_separate CHECK (lab_id <> workspace_id)
);

CREATE TABLE simulation_runs (
    id              UUID         NOT NULL,
    workspace_id    UUID         NOT NULL DEFAULT current_workspace(),
    scenario        VARCHAR(40)  NOT NULL,
    execution_type  VARCHAR(20)  NOT NULL,
    idempotency_key VARCHAR(255) NOT NULL,
    status          VARCHAR(16)  NOT NULL,
    -- What an unfinished run waits for, in words for the visitor.
    waiting_for     VARCHAR(200),
    created_at      TIMESTAMPTZ  NOT NULL,
    started_at      TIMESTAMPTZ,
    completed_at    TIMESTAMPTZ,
    -- Work for the worker. The number of the attempt also tells an outdated worker from the current one.
    next_attempt_at TIMESTAMPTZ,
    attempt_count   INTEGER      NOT NULL DEFAULT 0,
    -- A code of this service, never a text from elsewhere.
    error_code      VARCHAR(60),
    evidence        JSONB,

    CONSTRAINT pk_simulation_runs PRIMARY KEY (id),
    CONSTRAINT uq_simulation_runs_workspace UNIQUE (workspace_id, id),
    CONSTRAINT uq_simulation_runs_key UNIQUE (workspace_id, idempotency_key),
    CONSTRAINT fk_simulation_runs_workspace FOREIGN KEY (workspace_id) REFERENCES workspaces (id),
    CONSTRAINT ck_simulation_runs_not_in_development
        CHECK (workspace_id <> '00000000-0000-0000-0000-00000000de00'),
    CONSTRAINT ck_simulation_runs_execution_type CHECK (execution_type IN ('LIVE', 'CONTROLLED_FAILURE')),
    CONSTRAINT ck_simulation_runs_status CHECK (CASE
        WHEN status IN ('CREATED', 'PREPARING', 'RUNNING', 'VERIFYING', 'PENDING_RECOVERY')
            THEN completed_at IS NULL AND next_attempt_at IS NOT NULL
        WHEN status IN ('PASSED', 'FAILED', 'INCONCLUSIVE')
            THEN completed_at IS NOT NULL AND next_attempt_at IS NULL
        ELSE FALSE
    END)
);

-- However many requests arrive at once, a workspace has one unfinished simulation at most.
CREATE UNIQUE INDEX ux_simulation_runs_unfinished ON simulation_runs (workspace_id) WHERE completed_at IS NULL;
CREATE INDEX ix_simulation_runs_due ON simulation_runs (next_attempt_at) WHERE next_attempt_at IS NOT NULL;
CREATE INDEX ix_simulation_runs_history ON simulation_runs (workspace_id, created_at DESC, id);

CREATE FUNCTION keep_finished_simulation() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Simulation % is finished', OLD.id USING ERRCODE = 'restrict_violation';
END;
$$;
CREATE TRIGGER tr_simulation_runs_stay_finished BEFORE UPDATE ON simulation_runs
    FOR EACH ROW WHEN (OLD.completed_at IS NOT NULL) EXECUTE FUNCTION keep_finished_simulation();

-- What a run has done and observed. The name makes sure that nothing is recorded twice, and the
-- outcome lets another worker continue without repeating an action.
CREATE TABLE simulation_steps (
    workspace_id UUID         NOT NULL DEFAULT current_workspace(),
    run_id       UUID         NOT NULL,
    sequence     INTEGER      NOT NULL,
    name         VARCHAR(80)  NOT NULL,
    -- Null for a step that only the worker needs.
    title        VARCHAR(100),
    detail       VARCHAR(500),
    source       VARCHAR(40),
    occurred_at  TIMESTAMPTZ  NOT NULL,
    recorded_at  TIMESTAMPTZ  NOT NULL,
    outcome      JSONB,

    CONSTRAINT pk_simulation_steps PRIMARY KEY (run_id, sequence),
    CONSTRAINT uq_simulation_steps_name UNIQUE (run_id, name),
    CONSTRAINT fk_simulation_steps_run FOREIGN KEY (workspace_id, run_id) REFERENCES simulation_runs (workspace_id, id),
    -- Far more than any scenario needs.
    CONSTRAINT ck_simulation_steps_bounded CHECK (sequence BETWEEN 1 AND 200)
);

DO $$
DECLARE
    name TEXT;
BEGIN
    FOREACH name IN ARRAY ARRAY['simulation_labs', 'simulation_runs', 'simulation_steps'] LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY, FORCE ROW LEVEL SECURITY', name);
        EXECUTE format('CREATE POLICY own_workspace ON %I USING (workspace_id = (SELECT current_workspace())) '
            'WITH CHECK (workspace_id = (SELECT current_workspace()))', name);
        EXECUTE format('CREATE POLICY read_across_workspaces ON %I FOR SELECT '
            'USING ((SELECT is_across_workspaces()))', name);
        EXECUTE format('CREATE POLICY update_across_workspaces ON %I FOR UPDATE '
            'USING ((SELECT is_across_workspaces())) WITH CHECK ((SELECT is_across_workspaces()))', name);
        EXECUTE format('CREATE TRIGGER %I BEFORE UPDATE OF workspace_id ON %I FOR EACH ROW '
            'EXECUTE FUNCTION reject_workspace_change()', 'tr_' || name || '_stay_in_workspace', name);
    END LOOP;
END;
$$;

-- For the limit that all visitors share. It returns a number, and nothing about any workspace.
CREATE FUNCTION count_running_simulations() RETURNS INTEGER
    LANGUAGE plpgsql AS $$
DECLARE
    caller_workspace TEXT := COALESCE(current_setting('payengine.workspace', TRUE), '');
    running INTEGER;
BEGIN
    PERFORM set_config('payengine.workspace', 'ALL', TRUE);
    SELECT count(*) INTO running FROM simulation_runs
    WHERE status IN ('CREATED', 'PREPARING', 'RUNNING', 'VERIFYING');
    PERFORM set_config('payengine.workspace', caller_workspace, TRUE);
    RETURN running;
END;
$$;

-- Only the lines about simulations were added.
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
    IF EXISTS (SELECT FROM wallet_requests WHERE completed_at IS NULL)
        OR EXISTS (SELECT FROM simulation_runs WHERE completed_at IS NULL) THEN
        PERFORM set_config('payengine.workspace', caller_workspace, TRUE);
        RETURN FALSE;
    END IF;
    UPDATE workspaces SET purging = TRUE WHERE id = target;
    DELETE FROM simulation_steps WHERE workspace_id = target;
    DELETE FROM simulation_runs WHERE workspace_id = target;
    DELETE FROM simulation_labs WHERE workspace_id = target;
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
