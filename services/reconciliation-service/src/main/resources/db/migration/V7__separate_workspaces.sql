-- Separates the records of different workspaces. All existing records belong to the development
-- workspace from now on. They are not rewritten: adding a column with a constant default only
-- changes the catalog.
CREATE TABLE workspaces (
    id         UUID        NOT NULL,
    kind       VARCHAR(11) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    -- Since when no visitor can use it any more. Its records stay until the workspace is purged.
    retired_at TIMESTAMPTZ,
    -- True only within purge_workspace, so no other transaction ever sees it.
    purging    BOOLEAN     NOT NULL DEFAULT FALSE,

    CONSTRAINT pk_workspaces PRIMARY KEY (id),
    -- The development workspace can never be retired, and therefore never be purged.
    CONSTRAINT ck_workspaces_kind CHECK (CASE kind
        WHEN 'DEVELOPMENT' THEN id = '00000000-0000-0000-0000-00000000de00' AND retired_at IS NULL AND NOT purging
        WHEN 'DEMO' THEN id <> '00000000-0000-0000-0000-00000000de00' AND (retired_at IS NOT NULL OR NOT purging)
        ELSE FALSE
    END)
);

-- What remains of a removed workspace. Late events are recognised by it, and the ID stays taken.
CREATE TABLE purged_workspaces (
    id        UUID        NOT NULL,
    purged_at TIMESTAMPTZ NOT NULL,

    CONSTRAINT pk_purged_workspaces PRIMARY KEY (id)
);

INSERT INTO workspaces (id, kind, created_at) VALUES ('00000000-0000-0000-0000-00000000de00', 'DEVELOPMENT', now());

CREATE FUNCTION keep_workspace_retired() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Workspace % is retired for good', OLD.id USING ERRCODE = 'restrict_violation';
END;
$$;

CREATE TRIGGER tr_workspaces_stay_retired
    BEFORE UPDATE OF retired_at ON workspaces
    FOR EACH ROW WHEN (OLD.retired_at IS NOT NULL) EXECUTE FUNCTION keep_workspace_retired();

-- The workspace that this connection is used for. The service sets it whenever it takes a
-- connection from its pool. Without it, nothing is visible and nothing can be stored.
CREATE FUNCTION current_workspace() RETURNS UUID
    LANGUAGE sql STABLE PARALLEL SAFE AS $$
    SELECT CASE WHEN current_setting('payengine.workspace', TRUE) IN ('', 'ALL') THEN NULL
                ELSE current_setting('payengine.workspace', TRUE)::uuid END
$$;

-- Workers look for due work in all workspaces. Every record still says where it belongs.
CREATE FUNCTION is_across_workspaces() RETURNS BOOLEAN
    LANGUAGE sql STABLE PARALLEL SAFE AS $$
    SELECT COALESCE(current_setting('payengine.workspace', TRUE) = 'ALL', FALSE)
$$;

CREATE FUNCTION reject_workspace_change() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'A record of % cannot move to another workspace', TG_TABLE_NAME
        USING ERRCODE = 'restrict_violation';
END;
$$;

CREATE PROCEDURE separate_workspaces(name TEXT)
    LANGUAGE plpgsql AS $$
BEGIN
    EXECUTE format('ALTER TABLE %I ADD COLUMN workspace_id UUID NOT NULL DEFAULT %L', name,
        '00000000-0000-0000-0000-00000000de00');
    EXECUTE format('ALTER TABLE %I ALTER COLUMN workspace_id SET DEFAULT current_workspace()', name);
    EXECUTE format('ALTER TABLE %I ADD CONSTRAINT %I FOREIGN KEY (workspace_id) REFERENCES workspaces (id)', name,
        'fk_' || name || '_workspace');
    EXECUTE format('CREATE INDEX %I ON %I (workspace_id)', 'ix_' || name || '_workspace', name);
    EXECUTE format('CREATE TRIGGER %I BEFORE UPDATE OF workspace_id ON %I FOR EACH ROW '
        'EXECUTE FUNCTION reject_workspace_change()', 'tr_' || name || '_stay_in_workspace', name);
    -- FORCE applies the policies to the owner of the table as well.
    EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY, FORCE ROW LEVEL SECURITY', name);
    EXECUTE format('CREATE POLICY own_workspace ON %I USING (workspace_id = (SELECT current_workspace())) '
        'WITH CHECK (workspace_id = (SELECT current_workspace()))', name);
    EXECUTE format('CREATE POLICY read_across_workspaces ON %I FOR SELECT '
        'USING ((SELECT is_across_workspaces()))', name);
    EXECUTE format('CREATE POLICY update_across_workspaces ON %I FOR UPDATE '
        'USING ((SELECT is_across_workspaces())) WITH CHECK ((SELECT is_across_workspaces()))', name);
END;
$$;

-- Reports of tests describe what tests did to the development ledger, so they are not separated.
CALL separate_workspaces('payment_snapshots');
CALL separate_workspaces('refund_snapshots');
CALL separate_workspaces('ledger_snapshots');
CALL separate_workspaces('processed_events');
CALL separate_workspaces('verification_queue');
CALL separate_workspaces('ledger_integrity');
CALL separate_workspaces('reconciliation_findings');
CALL separate_workspaces('reconciliation_runs');
CALL separate_workspaces('operator_actions');
CALL separate_workspaces('investigation_cases');
CALL separate_workspaces('case_history');

DROP PROCEDURE separate_workspaces;

-- The ledger as a whole is one subject in every workspace.
ALTER TABLE ledger_integrity
    DROP CONSTRAINT pk_ledger_integrity,
    ADD CONSTRAINT pk_ledger_integrity PRIMARY KEY (id, workspace_id);

ALTER TABLE reconciliation_findings
    DROP CONSTRAINT uq_reconciliation_findings_identity,
    ADD CONSTRAINT uq_reconciliation_findings_identity UNIQUE (subject_type, subject_id, finding_type, item_id,
        workspace_id);

-- At most one active run in each workspace.
DROP INDEX ux_reconciliation_runs_one_active;
CREATE UNIQUE INDEX ux_reconciliation_runs_one_active ON reconciliation_runs (workspace_id)
    WHERE status IN ('REQUESTED', 'RUNNING', 'INTERRUPTED');

-- A record can only refer to records of its own workspace.
ALTER TABLE payment_snapshots ADD CONSTRAINT uq_payment_snapshots_workspace UNIQUE (payment_id, workspace_id);
ALTER TABLE reconciliation_findings ADD CONSTRAINT uq_reconciliation_findings_workspace UNIQUE (id, workspace_id);
ALTER TABLE investigation_cases ADD CONSTRAINT uq_investigation_cases_workspace UNIQUE (id, workspace_id);
ALTER TABLE operator_actions ADD CONSTRAINT uq_operator_actions_workspace UNIQUE (action_id, workspace_id);

ALTER TABLE refund_snapshots
    DROP CONSTRAINT fk_refund_snapshots_payment,
    ADD CONSTRAINT fk_refund_snapshots_payment FOREIGN KEY (payment_id, workspace_id)
        REFERENCES payment_snapshots (payment_id, workspace_id);
ALTER TABLE investigation_cases
    DROP CONSTRAINT fk_investigation_cases_finding,
    ADD CONSTRAINT fk_investigation_cases_finding FOREIGN KEY (finding_id, workspace_id)
        REFERENCES reconciliation_findings (id, workspace_id);
ALTER TABLE case_history
    DROP CONSTRAINT fk_case_history_case,
    ADD CONSTRAINT fk_case_history_case FOREIGN KEY (case_id, workspace_id)
        REFERENCES investigation_cases (id, workspace_id);
ALTER TABLE case_history
    DROP CONSTRAINT fk_case_history_action,
    ADD CONSTRAINT fk_case_history_action FOREIGN KEY (action_id, workspace_id)
        REFERENCES operator_actions (action_id, workspace_id)
        DEFERRABLE INITIALLY DEFERRED;

-- Whether this statement is the removal of a whole retired demo workspace. Row-level security has
-- to be active, because it is what limits the statement to that workspace.
CREATE FUNCTION is_purging_workspace(changed_table OID) RETURNS BOOLEAN
    LANGUAGE sql STABLE AS $$
    SELECT row_security_active(changed_table)
        AND EXISTS (SELECT FROM workspaces WHERE id = current_workspace() AND purging)
$$;

-- Records stay immutable. The only exception is the removal of a retired demo workspace as a whole,
-- which only purge_workspace does.
CREATE OR REPLACE FUNCTION refuse_history_change() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' AND is_purging_workspace(TG_RELID) THEN
        RETURN NULL;
    END IF;
    RAISE EXCEPTION '% on % is not allowed, because it is a permanent record', TG_OP, TG_TABLE_NAME
        USING ERRCODE = 'integrity_constraint_violation';
END;
$$;

-- Removes a demo workspace that was retired and has no unfinished work, and remembers its ID.
-- Returns false if it cannot be removed now, and true if it is gone. The development workspace is
-- never retired, so it can never be removed.
CREATE FUNCTION purge_workspace(target UUID) RETURNS BOOLEAN
    LANGUAGE plpgsql SECURITY DEFINER SET search_path = public, pg_temp AS $$
DECLARE
    caller_workspace TEXT := COALESCE(current_setting('payengine.workspace', TRUE), '');
BEGIN
    PERFORM FROM workspaces WHERE id = target AND kind = 'DEMO' AND retired_at IS NOT NULL FOR UPDATE;
    IF NOT FOUND THEN
        RETURN NOT EXISTS (SELECT FROM workspaces WHERE id = target);
    END IF;
    PERFORM set_config('payengine.workspace', target::text, TRUE);
    IF EXISTS (SELECT FROM reconciliation_runs WHERE status IN ('REQUESTED', 'RUNNING', 'INTERRUPTED')) THEN
        PERFORM set_config('payengine.workspace', caller_workspace, TRUE);
        RETURN FALSE;
    END IF;
    UPDATE workspaces SET purging = TRUE WHERE id = target;
    DELETE FROM case_history WHERE workspace_id = target;
    DELETE FROM investigation_cases WHERE workspace_id = target;
    DELETE FROM operator_actions WHERE workspace_id = target;
    DELETE FROM reconciliation_findings WHERE workspace_id = target;
    DELETE FROM reconciliation_runs WHERE workspace_id = target;
    DELETE FROM ledger_integrity WHERE workspace_id = target;
    DELETE FROM verification_queue WHERE workspace_id = target;
    DELETE FROM refund_snapshots WHERE workspace_id = target;
    DELETE FROM payment_snapshots WHERE workspace_id = target;
    DELETE FROM ledger_snapshots WHERE workspace_id = target;
    DELETE FROM processed_events WHERE workspace_id = target;
    INSERT INTO purged_workspaces (id, purged_at) VALUES (target, now());
    -- From here on, a foreign key rejects everything that still wants to belong to it.
    DELETE FROM workspaces WHERE id = target;
    PERFORM set_config('payengine.workspace', caller_workspace, TRUE);
    RETURN TRUE;
END;
$$;

REVOKE EXECUTE ON FUNCTION purge_workspace FROM PUBLIC;
GRANT EXECUTE ON FUNCTION purge_workspace TO "${runtimeRole}";
GRANT SELECT, INSERT (id, kind, created_at), UPDATE (retired_at) ON workspaces TO "${runtimeRole}";
GRANT SELECT ON purged_workspaces TO "${runtimeRole}";
