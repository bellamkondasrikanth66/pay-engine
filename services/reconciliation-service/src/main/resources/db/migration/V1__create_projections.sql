-- Copies of what the payment and ledger services have said, from their events and from their
-- verification APIs. They speed up comparisons and are never evidence on their own.
CREATE TABLE payment_snapshots (
    payment_id             UUID           NOT NULL,
    payment_reference      VARCHAR(100)   NOT NULL,
    source_account_id      UUID           NOT NULL,
    destination_account_id UUID           NOT NULL,
    amount                 NUMERIC(19, 2) NOT NULL,
    currency               VARCHAR(3)     NOT NULL,
    status                 VARCHAR(30)    NOT NULL,
    -- Unknown if only events from before this field was introduced have arrived.
    ledger_reference_id    UUID,
    ledger_transaction_id  UUID,
    -- Version of the source record: its latest event, and its time of change within that.
    event_sequence         BIGINT         NOT NULL,
    -- An event tells less than the service that sent it. At the same version, the service wins.
    from_event             BOOLEAN        NOT NULL,
    source_created_at      TIMESTAMPTZ,
    source_updated_at      TIMESTAMPTZ    NOT NULL,
    projected_at           TIMESTAMPTZ    NOT NULL,
    -- The latest run whose scan returned this record.
    scanned_by_run         UUID,
    -- The result of the latest verification, or null before the first one.
    outcome                VARCHAR(20),
    verified_at            TIMESTAMPTZ,

    CONSTRAINT pk_payment_snapshots PRIMARY KEY (payment_id),
    CONSTRAINT ck_payment_snapshots_sequence CHECK (event_sequence >= 0),
    CONSTRAINT ck_payment_snapshots_outcome CHECK (
        outcome IN ('MATCHED', 'EXPECTED', 'PENDING', 'INCONCLUSIVE', 'DISCREPANCY')
        AND (outcome IS NULL) = (verified_at IS NULL))
);

CREATE INDEX ix_payment_snapshots_reference ON payment_snapshots (ledger_reference_id);
CREATE INDEX ix_payment_snapshots_transaction ON payment_snapshots (ledger_transaction_id);
CREATE INDEX ix_payment_snapshots_run ON payment_snapshots (scanned_by_run, payment_id);

-- A payment can have several refunds, because a rejected one can be followed by another.
CREATE TABLE refund_snapshots (
    refund_id                      UUID           NOT NULL,
    payment_id                     UUID           NOT NULL,
    refund_reference               VARCHAR(100)   NOT NULL,
    status                         VARCHAR(30)    NOT NULL,
    amount                         NUMERIC(19, 2) NOT NULL,
    currency                       VARCHAR(3)     NOT NULL,
    ledger_reference_id            UUID,
    original_ledger_transaction_id UUID,
    ledger_reversal_id             UUID,
    event_sequence                 BIGINT         NOT NULL,
    from_event                     BOOLEAN        NOT NULL,
    source_updated_at              TIMESTAMPTZ    NOT NULL,
    projected_at                   TIMESTAMPTZ    NOT NULL,

    CONSTRAINT pk_refund_snapshots PRIMARY KEY (refund_id),
    CONSTRAINT fk_refund_snapshots_payment FOREIGN KEY (payment_id) REFERENCES payment_snapshots (payment_id)
);

CREATE INDEX ix_refund_snapshots_payment ON refund_snapshots (payment_id, event_sequence);
CREATE INDEX ix_refund_snapshots_reference ON refund_snapshots (ledger_reference_id);
CREATE INDEX ix_refund_snapshots_reversal ON refund_snapshots (ledger_reversal_id);

-- No unique reference, because two transactions with the same one are something to detect.
CREATE TABLE ledger_snapshots (
    transaction_id      UUID           NOT NULL,
    reference_id        UUID           NOT NULL,
    transaction_type    VARCHAR(20)    NOT NULL,
    -- Null for a system account.
    debited_account_id  UUID,
    credited_account_id UUID,
    amount              NUMERIC(19, 2) NOT NULL,
    currency            VARCHAR(3)     NOT NULL,
    reversal_of         UUID,
    posted_at           TIMESTAMPTZ    NOT NULL,
    -- The event that announced the transaction. Transactions from before the first event have none.
    event_id            UUID,
    projected_at        TIMESTAMPTZ    NOT NULL,
    scanned_by_run      UUID,
    outcome             VARCHAR(20),
    verified_at         TIMESTAMPTZ,

    CONSTRAINT pk_ledger_snapshots PRIMARY KEY (transaction_id),
    CONSTRAINT ck_ledger_snapshots_type CHECK (transaction_type IN ('DEPOSIT', 'TRANSFER', 'REVERSAL')),
    CONSTRAINT ck_ledger_snapshots_outcome CHECK (
        outcome IN ('MATCHED', 'EXPECTED', 'PENDING', 'INCONCLUSIVE', 'DISCREPANCY')
        AND (outcome IS NULL) = (verified_at IS NULL))
);

CREATE INDEX ix_ledger_snapshots_reference ON ledger_snapshots (reference_id);
CREATE INDEX ix_ledger_snapshots_reversal_of ON ledger_snapshots (reversal_of);
CREATE INDEX ix_ledger_snapshots_run ON ledger_snapshots (scanned_by_run, transaction_id);

CREATE TABLE processed_events (
    consumer_name      VARCHAR(100) NOT NULL,
    event_id           UUID         NOT NULL,
    event_type         VARCHAR(50)  NOT NULL,
    aggregate_id       UUID         NOT NULL,
    aggregate_sequence BIGINT       NOT NULL,
    processed_at       TIMESTAMPTZ  NOT NULL,

    -- Makes processing idempotent: the second transaction for an event finds this row, or
    -- waits for the first one to commit it.
    CONSTRAINT pk_processed_events PRIMARY KEY (consumer_name, event_id),
    CONSTRAINT ck_processed_events_sequence CHECK (aggregate_sequence > 0)
);

-- What an event changed and nobody has compared since. It becomes due after a grace period,
-- because the other service's part may still be on its way.
CREATE TABLE verification_queue (
    subject_type VARCHAR(20) NOT NULL,
    subject_id   UUID        NOT NULL,
    due_at       TIMESTAMPTZ NOT NULL,
    attempts     INTEGER     NOT NULL,
    -- Changes with every new event and every claim, so that a worker only removes what it handled.
    ticket       UUID        NOT NULL,

    CONSTRAINT pk_verification_queue PRIMARY KEY (subject_type, subject_id),
    CONSTRAINT ck_verification_queue_subject CHECK (subject_type IN ('PAYMENT', 'LEDGER_TRANSACTION'))
);

CREATE INDEX ix_verification_queue_due ON verification_queue (due_at);

GRANT USAGE ON SCHEMA public TO "${runtimeRole}";
GRANT SELECT, INSERT, UPDATE ON payment_snapshots, refund_snapshots, ledger_snapshots TO "${runtimeRole}";
GRANT SELECT, INSERT ON processed_events TO "${runtimeRole}";
GRANT SELECT, INSERT, UPDATE, DELETE ON verification_queue TO "${runtimeRole}";
