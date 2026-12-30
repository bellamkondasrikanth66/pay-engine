-- How people deal with a finding. Each finding has one case for as long as it exists, which
-- is opened again if the difference comes back.
CREATE TABLE investigation_cases (
    id             UUID        NOT NULL,
    case_number    BIGINT GENERATED ALWAYS AS IDENTITY,
    case_reference VARCHAR(30) GENERATED ALWAYS AS ('CASE-' || case_number) STORED,
    finding_id     UUID        NOT NULL,
    severity       VARCHAR(10) NOT NULL,
    status         VARCHAR(30) NOT NULL,
    resolution     VARCHAR(30),
    times_reopened INTEGER     NOT NULL,
    opened_at      TIMESTAMPTZ NOT NULL,
    updated_at     TIMESTAMPTZ NOT NULL,
    closed_at      TIMESTAMPTZ,
    version        BIGINT      NOT NULL,

    CONSTRAINT pk_investigation_cases PRIMARY KEY (id),
    CONSTRAINT uq_investigation_cases_reference UNIQUE (case_reference),
    CONSTRAINT uq_investigation_cases_finding UNIQUE (finding_id),
    CONSTRAINT fk_investigation_cases_finding FOREIGN KEY (finding_id) REFERENCES reconciliation_findings (id),
    CONSTRAINT ck_investigation_cases_severity CHECK (severity IN ('LOW', 'MEDIUM', 'HIGH', 'CRITICAL')),
    CONSTRAINT ck_investigation_cases_status CHECK (CASE status
        WHEN 'OPEN' THEN resolution IS NULL AND closed_at IS NULL
        WHEN 'INVESTIGATING' THEN resolution IS NULL AND closed_at IS NULL
        WHEN 'AWAITING_EVIDENCE' THEN resolution IS NULL AND closed_at IS NULL
        WHEN 'RESOLVED' THEN resolution IS NOT DISTINCT FROM 'EVIDENCE_CONSISTENT' AND closed_at IS NOT NULL
        WHEN 'ACKNOWLEDGED_EXCEPTION' THEN resolution IS NOT DISTINCT FROM 'NO_FINANCIAL_EFFECT'
            AND closed_at IS NOT NULL
        ELSE FALSE
    END)
);

CREATE INDEX ix_investigation_cases_status ON investigation_cases (status, opened_at, id);

CREATE TABLE case_history (
    -- Follows the order of the entries, which timestamps might not.
    recorded_order  BIGINT GENERATED ALWAYS AS IDENTITY,
    case_id         UUID         NOT NULL,
    entry_type      VARCHAR(30)  NOT NULL,
    previous_status VARCHAR(30),
    new_status      VARCHAR(30)  NOT NULL,
    -- The operator, or null for the reconciliation itself.
    operator        VARCHAR(64),
    action_id       UUID,
    detail          VARCHAR(500) NOT NULL,
    correlation_id  VARCHAR(64)  NOT NULL,
    occurred_at     TIMESTAMPTZ  NOT NULL,

    CONSTRAINT pk_case_history PRIMARY KEY (recorded_order),
    CONSTRAINT fk_case_history_case FOREIGN KEY (case_id) REFERENCES investigation_cases (id),
    -- The entry and the action are stored in one transaction, in either order.
    CONSTRAINT fk_case_history_action FOREIGN KEY (action_id) REFERENCES operator_actions (action_id)
        DEFERRABLE INITIALLY DEFERRED,
    CONSTRAINT ck_case_history_entry_type CHECK (CASE
        WHEN entry_type IN ('OPENED', 'EVIDENCE_CHANGED', 'RESOLVED', 'REOPENED')
            THEN operator IS NULL AND action_id IS NULL
        WHEN entry_type IN ('INVESTIGATION_STARTED', 'NOTE_ADDED', 'RECHECKED', 'ACKNOWLEDGED')
            THEN operator IS NOT NULL AND action_id IS NOT NULL
        ELSE FALSE
    END),
    CONSTRAINT ck_case_history_detail CHECK (btrim(detail) <> '')
);

CREATE INDEX ix_case_history_case ON case_history (case_id, recorded_order);

CREATE TRIGGER tr_case_history_immutable BEFORE UPDATE OR DELETE OR TRUNCATE ON case_history
    FOR EACH STATEMENT EXECUTE FUNCTION refuse_history_change();

-- Nobody can close a case by decision alone. It is resolved exactly while its finding is,
-- which depends on evidence, and an acknowledgement needs an operator's recorded action.
CREATE FUNCTION check_case_follows_evidence() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    finding_status VARCHAR;
    current_case   investigation_cases;
BEGIN
    IF TG_TABLE_NAME = 'investigation_cases' THEN
        SELECT * INTO current_case FROM investigation_cases WHERE id = NEW.id;
    ELSE
        SELECT * INTO current_case FROM investigation_cases WHERE finding_id = NEW.id;
    END IF;
    IF current_case.id IS NULL THEN
        RAISE EXCEPTION 'A finding needs a case'
            USING ERRCODE = 'integrity_constraint_violation', CONSTRAINT = 'tr_case_follows_evidence';
    END IF;
    SELECT status INTO finding_status FROM reconciliation_findings WHERE id = current_case.finding_id;
    IF (current_case.status = 'RESOLVED') <> (finding_status = 'RESOLVED')
        OR (current_case.status = 'ACKNOWLEDGED_EXCEPTION') <> (finding_status = 'ACKNOWLEDGED') THEN
        RAISE EXCEPTION 'The status of a case must fit the evidence'
            USING ERRCODE = 'integrity_constraint_violation', CONSTRAINT = 'tr_case_follows_evidence';
    END IF;
    IF finding_status = 'ACKNOWLEDGED' AND NOT EXISTS (
        SELECT FROM operator_actions WHERE target_id = current_case.id
            AND action_type = 'ACKNOWLEDGE_EXCEPTION' AND outcome = 'ACCEPTED') THEN
        RAISE EXCEPTION 'An acknowledgement needs an operator action'
            USING ERRCODE = 'integrity_constraint_violation', CONSTRAINT = 'tr_case_follows_evidence';
    END IF;
    RETURN NULL;
END;
$$;

CREATE CONSTRAINT TRIGGER tr_case_follows_evidence AFTER INSERT OR UPDATE ON investigation_cases
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION check_case_follows_evidence();

CREATE CONSTRAINT TRIGGER tr_finding_has_case AFTER INSERT OR UPDATE ON reconciliation_findings
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION check_case_follows_evidence();

GRANT SELECT, INSERT, UPDATE ON investigation_cases TO "${runtimeRole}";
GRANT SELECT, INSERT ON case_history TO "${runtimeRole}";
