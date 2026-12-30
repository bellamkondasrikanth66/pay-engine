-- When both services were asked for the latest verification that asked them. A verification
-- that started earlier but ended later must not replace its result.
ALTER TABLE payment_snapshots ADD COLUMN evidence_at TIMESTAMPTZ;
ALTER TABLE ledger_snapshots ADD COLUMN evidence_at TIMESTAMPTZ;

CREATE INDEX ix_payment_snapshots_outcome ON payment_snapshots (outcome);
CREATE INDEX ix_ledger_snapshots_outcome ON ledger_snapshots (outcome);

-- The latest answer about the ledger's own consistency. There is only one row.
CREATE TABLE ledger_integrity (
    id                   INTEGER        NOT NULL DEFAULT 1,
    evidence_at          TIMESTAMPTZ    NOT NULL,
    consistent           BOOLEAN        NOT NULL,
    accounts_checked     BIGINT         NOT NULL,
    transactions_checked BIGINT         NOT NULL,
    system_funding       NUMERIC(21, 2) NOT NULL,
    customer_liabilities NUMERIC(21, 2) NOT NULL,
    currency             VARCHAR(3)     NOT NULL,

    CONSTRAINT pk_ledger_integrity PRIMARY KEY (id),
    CONSTRAINT ck_ledger_integrity_one_row CHECK (id = 1)
);

-- A difference that both services confirmed. It keeps its row for as long as the service
-- exists: it can be resolved and come back, but it is never deleted or recorded twice.
CREATE TABLE reconciliation_findings (
    id                    UUID           NOT NULL,
    finding_type          VARCHAR(40)    NOT NULL,
    -- What was verified, and which part of it differs.
    subject_type          VARCHAR(20)    NOT NULL,
    subject_id            UUID           NOT NULL,
    item_id               UUID           NOT NULL,
    severity              VARCHAR(10)    NOT NULL,
    status                VARCHAR(20)    NOT NULL,
    payment_id            UUID,
    payment_reference     VARCHAR(100),
    refund_id             UUID,
    ledger_transaction_id UUID,
    expected_value        VARCHAR(500)   NOT NULL,
    observed_value        VARCHAR(500)   NOT NULL,
    evidence              VARCHAR(1000)  NOT NULL,
    amount                NUMERIC(21, 2) NOT NULL,
    currency              VARCHAR(3)     NOT NULL,
    -- Findings about the same money share this ID, so that it is counted only once.
    root_id               UUID           NOT NULL,
    -- Whether it has no effect on any balance and can be acknowledged by an operator.
    reversed_exactly      BOOLEAN        NOT NULL,
    occurrences           INTEGER        NOT NULL,
    first_detected_at     TIMESTAMPTZ    NOT NULL,
    last_detected_at      TIMESTAMPTZ    NOT NULL,
    last_verified_at      TIMESTAMPTZ    NOT NULL,
    resolved_at           TIMESTAMPTZ,
    version               BIGINT         NOT NULL,

    CONSTRAINT pk_reconciliation_findings PRIMARY KEY (id),
    CONSTRAINT uq_reconciliation_findings_identity UNIQUE (subject_type, subject_id, finding_type, item_id),
    CONSTRAINT ck_reconciliation_findings_type CHECK (finding_type IN (
        'MISSING_LEDGER_POSTING', 'UNEXPECTED_LEDGER_POSTING', 'AMOUNT_MISMATCH', 'CURRENCY_MISMATCH',
        'ACCOUNT_MISMATCH', 'DUPLICATE_LEDGER_POSTING', 'MISSING_REVERSAL', 'UNEXPECTED_REVERSAL',
        'REVERSAL_MISMATCH', 'UNMATCHED_LEDGER_TRANSFER', 'PENDING_PAYMENT_WITH_POSTING',
        'HELD_PAYMENT_WITH_POSTING', 'BALANCE_PROJECTION_MISMATCH', 'UNBALANCED_JOURNAL',
        'NEGATIVE_CUSTOMER_BALANCE', 'FUNDING_MISMATCH', 'UNKNOWN_OR_INCONCLUSIVE')),
    CONSTRAINT ck_reconciliation_findings_subject CHECK (
        subject_type IN ('PAYMENT', 'LEDGER_TRANSACTION', 'LEDGER')),
    CONSTRAINT ck_reconciliation_findings_severity CHECK (severity IN ('LOW', 'MEDIUM', 'HIGH', 'CRITICAL')),
    CONSTRAINT ck_reconciliation_findings_status CHECK (status IN ('CONFIRMED', 'ACKNOWLEDGED', 'RESOLVED')),
    CONSTRAINT ck_reconciliation_findings_resolved CHECK ((status = 'RESOLVED') = (resolved_at IS NOT NULL)),
    CONSTRAINT ck_reconciliation_findings_acknowledged CHECK (status <> 'ACKNOWLEDGED' OR (reversed_exactly
        AND finding_type IN ('UNMATCHED_LEDGER_TRANSFER', 'UNEXPECTED_REVERSAL'))),
    CONSTRAINT ck_reconciliation_findings_amount CHECK (amount >= 0),
    CONSTRAINT ck_reconciliation_findings_occurrences CHECK (occurrences > 0),
    CONSTRAINT ck_reconciliation_findings_times CHECK (
        first_detected_at <= last_detected_at AND last_detected_at <= last_verified_at)
);

CREATE INDEX ix_reconciliation_findings_status ON reconciliation_findings (status, last_verified_at, id);
CREATE INDEX ix_reconciliation_findings_payment ON reconciliation_findings (payment_id);
CREATE INDEX ix_reconciliation_findings_reference ON reconciliation_findings (payment_reference);

GRANT SELECT, INSERT, UPDATE ON ledger_integrity, reconciliation_findings TO "${runtimeRole}";
