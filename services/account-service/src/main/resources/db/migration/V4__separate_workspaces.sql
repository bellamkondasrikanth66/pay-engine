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

CALL separate_workspaces('customers');
CALL separate_workspaces('accounts');
CALL separate_workspaces('wallet_requests');

DROP PROCEDURE separate_workspaces;

-- The same person can be a customer in several workspaces.
ALTER TABLE customers
    DROP CONSTRAINT uq_customers_email,
    ADD CONSTRAINT uq_customers_email UNIQUE (email, workspace_id);

-- A record can only refer to records of its own workspace.
ALTER TABLE customers ADD CONSTRAINT uq_customers_workspace UNIQUE (id, workspace_id);
ALTER TABLE accounts ADD CONSTRAINT uq_accounts_workspace UNIQUE (id, workspace_id);

ALTER TABLE accounts
    DROP CONSTRAINT fk_accounts_customer,
    ADD CONSTRAINT fk_accounts_customer FOREIGN KEY (customer_id, workspace_id)
        REFERENCES customers (id, workspace_id);
ALTER TABLE wallet_requests
    DROP CONSTRAINT fk_wallet_requests_account,
    ADD CONSTRAINT fk_wallet_requests_account FOREIGN KEY (account_id, workspace_id)
        REFERENCES accounts (id, workspace_id);

-- Removes a demo workspace that was retired and has no unfinished work, and remembers its ID.
-- Returns false if it cannot be removed now, and true if it is gone. The development workspace is
-- never retired, so it can never be removed.
CREATE FUNCTION purge_workspace(target UUID) RETURNS BOOLEAN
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
