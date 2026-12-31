-- Proof that a ledger transaction belongs to an automated test: the report that the test run
-- itself has written. It is registered by the owner of the database. The service, and so every
-- operator, can only read it.
CREATE TABLE test_runs (
    id            UUID         NOT NULL,
    test_class    VARCHAR(300) NOT NULL,
    source_commit VARCHAR(40)  NOT NULL,
    report_name   VARCHAR(255) NOT NULL,
    report_sha256 VARCHAR(64)  NOT NULL,
    started_at    TIMESTAMPTZ  NOT NULL,
    finished_at   TIMESTAMPTZ  NOT NULL,
    registered_by VARCHAR(64)  NOT NULL,
    registered_at TIMESTAMPTZ  NOT NULL,

    CONSTRAINT pk_test_runs PRIMARY KEY (id),
    CONSTRAINT uq_test_runs_report UNIQUE (report_sha256),
    CONSTRAINT ck_test_runs_commit CHECK (source_commit ~ '^[0-9a-f]{40}$'),
    CONSTRAINT ck_test_runs_names CHECK (btrim(report_name) <> '' AND btrim(registered_by) <> ''),
    CONSTRAINT ck_test_runs_times CHECK (started_at <= finished_at)
);

-- What the ledger under test logged when it posted a transaction.
CREATE TABLE test_run_postings (
    test_run_id      UUID        NOT NULL,
    transaction_id   UUID        NOT NULL,
    reference_id     UUID        NOT NULL,
    transaction_type VARCHAR(20) NOT NULL,
    logged_at        TIMESTAMPTZ NOT NULL,
    log_line         JSONB       NOT NULL,

    CONSTRAINT pk_test_run_postings PRIMARY KEY (test_run_id, transaction_id),
    CONSTRAINT fk_test_run_postings_run FOREIGN KEY (test_run_id) REFERENCES test_runs (id)
);

CREATE INDEX ix_test_run_postings_transaction ON test_run_postings (transaction_id);

CREATE TRIGGER tr_test_runs_immutable BEFORE UPDATE OR DELETE OR TRUNCATE ON test_runs
    FOR EACH STATEMENT EXECUTE FUNCTION refuse_history_change();

CREATE TRIGGER tr_test_run_postings_immutable BEFORE UPDATE OR DELETE OR TRUNCATE ON test_run_postings
    FOR EACH STATEMENT EXECUTE FUNCTION refuse_history_change();

-- Reads the transactions from the report itself, so that nobody has to choose or type them.
-- Registering the same report again changes nothing.
CREATE FUNCTION register_test_run(report TEXT, name VARCHAR, commit_hash VARCHAR, registrar VARCHAR)
    RETURNS UUID LANGUAGE plpgsql AS $$
DECLARE
    checksum VARCHAR := encode(sha256(convert_to(report, 'UTF8')), 'hex');
    class    VARCHAR := (regexp_match(report, '<testsuite\s[^>]*\mname="(com\.payengine\.[^"]+)"'))[1];
    run_id   UUID;
    found    INTEGER;
BEGIN
    SELECT id INTO run_id FROM test_runs WHERE report_sha256 = checksum;
    IF run_id IS NOT NULL THEN
        RETURN run_id;
    END IF;
    IF class IS NULL THEN
        RAISE EXCEPTION 'This is not the XML report of a PayEngine test class';
    END IF;
    IF strpos(report, '"message":"Transaction posted"') = 0 THEN
        RAISE EXCEPTION 'The report does not name any posted transaction';
    END IF;
    run_id := gen_random_uuid();
    INSERT INTO test_runs
        SELECT run_id, class, commit_hash, name, checksum, min(entry[1]::timestamptz), max(entry[1]::timestamptz),
            registrar, now()
        FROM regexp_matches(report, '"@timestamp":"([^"]+)"', 'g') AS entry;
    INSERT INTO test_run_postings
        SELECT run_id, (entry ->> 'transactionId')::uuid, (entry ->> 'referenceId')::uuid,
            entry ->> 'transactionType', (entry ->> '@timestamp')::timestamptz, entry
        FROM (SELECT substring(line FROM '\{"@timestamp".*\}')::jsonb AS entry
            FROM regexp_split_to_table(report, '\r?\n') AS line
            WHERE line LIKE '%"message":"Transaction posted"%') AS posted
        WHERE entry ->> 'message' = 'Transaction posted'
          AND entry -> 'log' ->> 'logger' = 'com.payengine.ledger.posting.PostingEngine'
          AND entry -> 'service' ->> 'name' = 'ledger-service';
    GET DIAGNOSTICS found = ROW_COUNT;
    IF found = 0 THEN
        RAISE EXCEPTION 'The report does not name any posted transaction';
    END IF;
    RETURN run_id;
END;
$$;

REVOKE EXECUTE ON FUNCTION register_test_run FROM PUBLIC;
GRANT SELECT ON test_runs, test_run_postings TO "${runtimeRole}";

-- The foreign key makes sure that the report names exactly the transaction of the finding.
ALTER TABLE reconciliation_findings
    ADD COLUMN test_run_id UUID,
    ADD CONSTRAINT fk_reconciliation_findings_test_run FOREIGN KEY (test_run_id, subject_id)
        REFERENCES test_run_postings (test_run_id, transaction_id),
    DROP CONSTRAINT ck_reconciliation_findings_acknowledged,
    ADD CONSTRAINT ck_reconciliation_findings_acknowledged CHECK (CASE
        WHEN status <> 'ACKNOWLEDGED' THEN test_run_id IS NULL
        -- Nothing that both services know, or that is missing for a payment, can be a test artifact.
        WHEN test_run_id IS NOT NULL THEN finding_type = 'UNKNOWN_OR_INCONCLUSIVE'
            AND subject_type = 'LEDGER_TRANSACTION'
        ELSE reversed_exactly AND finding_type IN ('UNMATCHED_LEDGER_TRANSFER', 'UNEXPECTED_REVERSAL')
    END);

ALTER TABLE reconciliation_findings ALTER COLUMN category SET EXPRESSION AS (
    CASE
        WHEN status = 'RESOLVED' THEN 'RESOLVED'
        WHEN status = 'ACKNOWLEDGED' AND test_run_id IS NOT NULL THEN 'VERIFIED_TEST_ARTIFACT'
        WHEN status = 'ACKNOWLEDGED' THEN 'HISTORICAL_EXCEPTION'
        WHEN finding_type = 'UNKNOWN_OR_INCONCLUSIVE' THEN 'INCONCLUSIVE'
        ELSE 'FINANCIAL_DISCREPANCY'
    END);

ALTER TABLE investigation_cases
    DROP CONSTRAINT ck_investigation_cases_status,
    ADD CONSTRAINT ck_investigation_cases_status CHECK (CASE status
        WHEN 'OPEN' THEN resolution IS NULL AND closed_at IS NULL
        WHEN 'INVESTIGATING' THEN resolution IS NULL AND closed_at IS NULL
        WHEN 'AWAITING_EVIDENCE' THEN resolution IS NULL AND closed_at IS NULL
        WHEN 'RESOLVED' THEN resolution IS NOT DISTINCT FROM 'EVIDENCE_CONSISTENT' AND closed_at IS NOT NULL
        WHEN 'ACKNOWLEDGED_EXCEPTION' THEN COALESCE(resolution, '') IN ('NO_FINANCIAL_EFFECT', 'VERIFIED_TEST_ARTIFACT')
            AND closed_at IS NOT NULL
        ELSE FALSE
    END);

ALTER TABLE case_history
    DROP CONSTRAINT ck_case_history_entry_type,
    ADD CONSTRAINT ck_case_history_entry_type CHECK (CASE
        WHEN entry_type IN ('OPENED', 'EVIDENCE_CHANGED', 'RESOLVED', 'REOPENED')
            THEN operator IS NULL AND action_id IS NULL
        WHEN entry_type IN ('INVESTIGATION_STARTED', 'NOTE_ADDED', 'RECHECKED', 'ACKNOWLEDGED',
                'CLASSIFIED_AS_TEST_ARTIFACT')
            THEN operator IS NOT NULL AND action_id IS NOT NULL
        ELSE FALSE
    END);

-- As before, and the case also has to say why the finding was acknowledged.
CREATE OR REPLACE FUNCTION check_case_follows_evidence() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    finding      reconciliation_findings;
    current_case investigation_cases;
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
    SELECT * INTO finding FROM reconciliation_findings WHERE id = current_case.finding_id;
    IF (current_case.status = 'RESOLVED') <> (finding.status = 'RESOLVED')
        OR (current_case.status = 'ACKNOWLEDGED_EXCEPTION') <> (finding.status = 'ACKNOWLEDGED')
        OR (current_case.resolution IS NOT DISTINCT FROM 'VERIFIED_TEST_ARTIFACT')
            <> (finding.test_run_id IS NOT NULL) THEN
        RAISE EXCEPTION 'The status of a case must fit the evidence'
            USING ERRCODE = 'integrity_constraint_violation', CONSTRAINT = 'tr_case_follows_evidence';
    END IF;
    IF finding.status = 'ACKNOWLEDGED' AND NOT EXISTS (
        SELECT FROM operator_actions WHERE target_id = current_case.id AND outcome = 'ACCEPTED'
            AND CASE WHEN finding.test_run_id IS NULL THEN action_type = 'ACKNOWLEDGE_EXCEPTION'
                ELSE action_type = 'CLASSIFY_TEST_ARTIFACT' AND strpos(parameters, finding.test_run_id::text) > 0
            END) THEN
        RAISE EXCEPTION 'An acknowledgement needs an operator action'
            USING ERRCODE = 'integrity_constraint_violation', CONSTRAINT = 'tr_case_follows_evidence';
    END IF;
    RETURN NULL;
END;
$$;
