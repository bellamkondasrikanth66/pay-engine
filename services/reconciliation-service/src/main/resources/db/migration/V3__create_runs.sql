CREATE TABLE reconciliation_runs (
    id                    UUID         NOT NULL,
    run_type              VARCHAR(20)  NOT NULL,
    triggered_by          VARCHAR(20)  NOT NULL,
    requested_by          VARCHAR(64),
    status                VARCHAR(20)  NOT NULL,
    result                VARCHAR(30),
    -- The scope: records from scan_from, or from the beginning if it is null, until the cutoff.
    scan_from             TIMESTAMPTZ,
    cutoff                TIMESTAMPTZ  NOT NULL,
    -- The progress. Both change in the same transaction as the counters, so a run that was
    -- interrupted continues exactly where it stopped.
    phase                 VARCHAR(20)  NOT NULL,
    phase_cursor          VARCHAR(200),
    payments_scanned      INTEGER      NOT NULL DEFAULT 0,
    transactions_scanned  INTEGER      NOT NULL DEFAULT 0,
    payments_examined     INTEGER      NOT NULL DEFAULT 0,
    transactions_examined INTEGER      NOT NULL DEFAULT 0,
    matched               INTEGER      NOT NULL DEFAULT 0,
    expected              INTEGER      NOT NULL DEFAULT 0,
    pending               INTEGER      NOT NULL DEFAULT 0,
    inconclusive          INTEGER      NOT NULL DEFAULT 0,
    discrepancies         INTEGER      NOT NULL DEFAULT 0,
    findings_rechecked    INTEGER      NOT NULL DEFAULT 0,
    -- Known only at the end.
    not_examined          INTEGER,
    open_findings         INTEGER,
    acknowledged_findings INTEGER,
    -- Only the worker that holds the lease may change the run.
    lease_owner           UUID,
    lease_until           TIMESTAMPTZ,
    failed_attempts       INTEGER      NOT NULL DEFAULT 0,
    next_attempt_at       TIMESTAMPTZ,
    error_code            VARCHAR(50),
    error_detail          VARCHAR(255),
    correlation_id        VARCHAR(64)  NOT NULL,
    created_at            TIMESTAMPTZ  NOT NULL,
    started_at            TIMESTAMPTZ,
    finished_at           TIMESTAMPTZ,

    CONSTRAINT pk_reconciliation_runs PRIMARY KEY (id),
    CONSTRAINT ck_reconciliation_runs_type CHECK (run_type IN ('FULL', 'INCREMENTAL')),
    CONSTRAINT ck_reconciliation_runs_trigger CHECK (CASE triggered_by
        WHEN 'OPERATOR' THEN requested_by IS NOT NULL
        WHEN 'SCHEDULE' THEN requested_by IS NULL
        ELSE FALSE
    END),
    CONSTRAINT ck_reconciliation_runs_status CHECK (CASE status
        WHEN 'REQUESTED' THEN lease_owner IS NULL AND finished_at IS NULL
        WHEN 'RUNNING' THEN lease_owner IS NOT NULL AND lease_until IS NOT NULL AND finished_at IS NULL
        WHEN 'INTERRUPTED' THEN lease_owner IS NULL AND next_attempt_at IS NOT NULL AND finished_at IS NULL
        WHEN 'COMPLETED' THEN lease_owner IS NULL AND finished_at IS NOT NULL
        WHEN 'PARTIAL' THEN lease_owner IS NULL AND finished_at IS NOT NULL AND error_code IS NOT NULL
        WHEN 'FAILED' THEN lease_owner IS NULL AND finished_at IS NOT NULL AND error_code IS NOT NULL
        ELSE FALSE
    END),
    CONSTRAINT ck_reconciliation_runs_phase CHECK (phase IN ('PAYMENT_SCAN', 'LEDGER_SCAN', 'PAYMENT_CHECK',
        'LEDGER_CHECK', 'INTEGRITY_CHECK', 'FINDING_RECHECK', 'DONE')),
    -- Every examined record has exactly one outcome.
    CONSTRAINT ck_reconciliation_runs_counts CHECK (payments_examined + transactions_examined
        = matched + expected + pending + inconclusive + discrepancies),
    -- A run that did not examine everything, or that left something open, can never look clean.
    CONSTRAINT ck_reconciliation_runs_result CHECK (CASE
        WHEN status IN ('PARTIAL', 'FAILED') THEN result = 'INCOMPLETE'
        WHEN status <> 'COMPLETED' THEN result IS NULL
        WHEN phase <> 'DONE' OR not_examined IS DISTINCT FROM 0 THEN FALSE
        WHEN result = 'DISCREPANCIES' THEN open_findings > 0
        WHEN result = 'UNDECIDED_RECORDS' THEN open_findings = 0 AND pending + inconclusive + discrepancies > 0
        WHEN result = 'ACKNOWLEDGED_EXCEPTIONS' THEN open_findings = 0 AND pending = 0 AND acknowledged_findings > 0
        WHEN result = 'CLEAN' THEN open_findings = 0 AND pending = 0 AND acknowledged_findings = 0
            AND inconclusive = 0 AND discrepancies = 0
        ELSE FALSE
    END),
    CONSTRAINT ck_reconciliation_runs_scope CHECK (scan_from IS NULL OR scan_from < cutoff)
);

-- One run at a time. A second one would examine the same records, whatever its type.
CREATE UNIQUE INDEX ux_reconciliation_runs_one_active ON reconciliation_runs ((TRUE))
    WHERE status IN ('REQUESTED', 'RUNNING', 'INTERRUPTED');

CREATE INDEX ix_reconciliation_runs_created ON reconciliation_runs (created_at DESC, id);

-- What operators did, including what was refused. The ID is chosen by the operator's client,
-- so that a repeated request is recognised.
CREATE TABLE operator_actions (
    action_id      UUID         NOT NULL,
    recorded_order BIGINT GENERATED ALWAYS AS IDENTITY,
    action_type    VARCHAR(30)  NOT NULL,
    -- What the action refers to. A refused start of a run has no target.
    target_id      UUID,
    parameters     VARCHAR(100) NOT NULL,
    operator       VARCHAR(64)  NOT NULL,
    reason         VARCHAR(255) NOT NULL,
    outcome        VARCHAR(20)  NOT NULL,
    refusal_code   VARCHAR(50),
    correlation_id VARCHAR(64)  NOT NULL,
    occurred_at    TIMESTAMPTZ  NOT NULL,

    CONSTRAINT pk_operator_actions PRIMARY KEY (action_id),
    CONSTRAINT ck_operator_actions_reason CHECK (btrim(reason) <> ''),
    CONSTRAINT ck_operator_actions_outcome CHECK (outcome IN ('ACCEPTED', 'REFUSED')
        AND (outcome = 'REFUSED') = (refusal_code IS NOT NULL)),
    CONSTRAINT ck_operator_actions_target CHECK (target_id IS NOT NULL OR outcome = 'REFUSED')
);

CREATE FUNCTION refuse_history_change() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION '% on % is not allowed, because it is a permanent record', TG_OP, TG_TABLE_NAME
        USING ERRCODE = 'integrity_constraint_violation';
END;
$$;

CREATE TRIGGER tr_operator_actions_immutable BEFORE UPDATE OR DELETE OR TRUNCATE ON operator_actions
    FOR EACH STATEMENT EXECUTE FUNCTION refuse_history_change();

GRANT SELECT, INSERT, UPDATE ON reconciliation_runs TO "${runtimeRole}";
GRANT SELECT, INSERT ON operator_actions TO "${runtimeRole}";
