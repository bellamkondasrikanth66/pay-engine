CREATE TABLE payments (
    id                        UUID           NOT NULL,
    payment_reference         VARCHAR(20)    NOT NULL,
    -- IDs from the account and ledger services. Those services have their own databases,
    -- so there are no foreign keys.
    source_account_id         UUID           NOT NULL,
    destination_account_id    UUID           NOT NULL,
    amount                    NUMERIC(19, 2) NOT NULL,
    currency                  VARCHAR(3)     NOT NULL,
    description               VARCHAR(255),
    status                    VARCHAR(20)    NOT NULL,
    -- Chosen before the ledger is called and never changed, so that every retry is
    -- recognised as the same transfer.
    ledger_reference_id       UUID           NOT NULL,
    ledger_idempotency_key    VARCHAR(100)   NOT NULL,
    ledger_transaction_id     UUID,
    failure_code              VARCHAR(50),
    failure_reason            VARCHAR(500),
    -- Work that is not finished is either leased to a worker or due at a certain time.
    retry_count               INTEGER        NOT NULL,
    next_retry_at             TIMESTAMPTZ,
    lease_owner               UUID,
    lease_expires_at          TIMESTAMPTZ,
    -- When the latest ledger request without a known outcome was sent.
    unconfirmed_submission_at TIMESTAMPTZ,
    correlation_id            VARCHAR(64)    NOT NULL,
    created_at                TIMESTAMPTZ    NOT NULL,
    updated_at                TIMESTAMPTZ    NOT NULL,
    completed_at              TIMESTAMPTZ,
    version                   BIGINT         NOT NULL,

    CONSTRAINT pk_payments PRIMARY KEY (id),
    CONSTRAINT uq_payments_payment_reference UNIQUE (payment_reference),
    CONSTRAINT uq_payments_ledger_reference_id UNIQUE (ledger_reference_id),
    CONSTRAINT uq_payments_ledger_idempotency_key UNIQUE (ledger_idempotency_key),
    CONSTRAINT uq_payments_ledger_transaction_id UNIQUE (ledger_transaction_id),
    CONSTRAINT ck_payments_accounts_differ CHECK (source_account_id <> destination_account_id),
    CONSTRAINT ck_payments_amount CHECK (amount > 0),
    CONSTRAINT ck_payments_currency CHECK (currency = 'USD'),
    CONSTRAINT ck_payments_status CHECK (status IN ('INITIATED', 'VALIDATING', 'PROCESSING', 'RETRY_SCHEDULED',
        'PENDING_CONFIRMATION', 'COMPLETED', 'REJECTED', 'FAILED', 'REFUND_PENDING', 'REFUNDED', 'MANUAL_REVIEW')),
    -- A payment is complete only with the ledger transaction that proves it.
    CONSTRAINT ck_payments_completion CHECK (
        (ledger_transaction_id IS NULL) = (completed_at IS NULL)
        AND (status NOT IN ('COMPLETED', 'REFUND_PENDING', 'REFUNDED') OR completed_at IS NOT NULL)
        AND (status IN ('COMPLETED', 'REFUND_PENDING', 'REFUNDED', 'MANUAL_REVIEW') OR completed_at IS NULL)),
    CONSTRAINT ck_payments_failure CHECK (
        (failure_code IS NOT NULL) = (status IN ('REJECTED', 'FAILED', 'MANUAL_REVIEW'))),
    CONSTRAINT ck_payments_retry_count CHECK (retry_count >= 0),
    CONSTRAINT ck_payments_lease CHECK ((lease_owner IS NULL) = (lease_expires_at IS NULL)),
    -- Unfinished work can always be found again, and finished work is never picked up.
    CONSTRAINT ck_payments_recoverable CHECK (
        (status IN ('INITIATED', 'VALIDATING', 'PROCESSING', 'RETRY_SCHEDULED', 'PENDING_CONFIRMATION'))
        = (COALESCE(lease_expires_at, next_retry_at) IS NOT NULL))
);

-- Finds due work for the recovery worker. Finished payments are not in this index.
CREATE INDEX ix_payments_due ON payments (COALESCE(lease_expires_at, next_retry_at))
    WHERE COALESCE(lease_expires_at, next_retry_at) IS NOT NULL;

CREATE INDEX ix_payments_created_at ON payments (created_at DESC, id);
CREATE INDEX ix_payments_source_account ON payments (source_account_id, created_at DESC, id);
CREATE INDEX ix_payments_destination_account ON payments (destination_account_id, created_at DESC, id);
CREATE INDEX ix_payments_status ON payments (status, created_at DESC, id);

CREATE TABLE refunds (
    id                             UUID           NOT NULL,
    refund_reference               VARCHAR(20)    NOT NULL,
    payment_id                     UUID           NOT NULL,
    original_ledger_transaction_id UUID           NOT NULL,
    amount                         NUMERIC(19, 2) NOT NULL,
    currency                       VARCHAR(3)     NOT NULL,
    reason                         VARCHAR(255)   NOT NULL,
    status                         VARCHAR(20)    NOT NULL,
    ledger_reference_id            UUID           NOT NULL,
    ledger_idempotency_key         VARCHAR(100)   NOT NULL,
    ledger_reversal_id             UUID,
    failure_code                   VARCHAR(50),
    failure_reason                 VARCHAR(500),
    retry_count                    INTEGER        NOT NULL,
    next_retry_at                  TIMESTAMPTZ,
    lease_owner                    UUID,
    lease_expires_at               TIMESTAMPTZ,
    unconfirmed_submission_at      TIMESTAMPTZ,
    correlation_id                 VARCHAR(64)    NOT NULL,
    created_at                     TIMESTAMPTZ    NOT NULL,
    updated_at                     TIMESTAMPTZ    NOT NULL,
    completed_at                   TIMESTAMPTZ,
    version                        BIGINT         NOT NULL,

    CONSTRAINT pk_refunds PRIMARY KEY (id),
    CONSTRAINT uq_refunds_refund_reference UNIQUE (refund_reference),
    CONSTRAINT uq_refunds_ledger_reference_id UNIQUE (ledger_reference_id),
    CONSTRAINT uq_refunds_ledger_idempotency_key UNIQUE (ledger_idempotency_key),
    CONSTRAINT uq_refunds_ledger_reversal_id UNIQUE (ledger_reversal_id),
    CONSTRAINT fk_refunds_payment FOREIGN KEY (payment_id) REFERENCES payments (id),
    CONSTRAINT ck_refunds_amount CHECK (amount > 0),
    CONSTRAINT ck_refunds_currency CHECK (currency = 'USD'),
    CONSTRAINT ck_refunds_status CHECK (status IN ('INITIATED', 'PROCESSING', 'RETRY_SCHEDULED',
        'PENDING_CONFIRMATION', 'COMPLETED', 'REJECTED', 'FAILED', 'MANUAL_REVIEW')),
    CONSTRAINT ck_refunds_completion CHECK (
        (status = 'COMPLETED') = (ledger_reversal_id IS NOT NULL)
        AND (status = 'COMPLETED') = (completed_at IS NOT NULL)),
    CONSTRAINT ck_refunds_failure CHECK (
        (failure_code IS NOT NULL) = (status IN ('REJECTED', 'FAILED', 'MANUAL_REVIEW'))),
    CONSTRAINT ck_refunds_retry_count CHECK (retry_count >= 0),
    CONSTRAINT ck_refunds_lease CHECK ((lease_owner IS NULL) = (lease_expires_at IS NULL)),
    CONSTRAINT ck_refunds_recoverable CHECK (
        (status IN ('INITIATED', 'PROCESSING', 'RETRY_SCHEDULED', 'PENDING_CONFIRMATION'))
        = (COALESCE(lease_expires_at, next_retry_at) IS NOT NULL))
);

-- A payment has at most one refund that succeeded or still might.
CREATE UNIQUE INDEX ux_refunds_one_per_payment ON refunds (payment_id)
    WHERE status NOT IN ('REJECTED', 'FAILED');

CREATE INDEX ix_refunds_payment ON refunds (payment_id, created_at DESC, id);

CREATE INDEX ix_refunds_due ON refunds (COALESCE(lease_expires_at, next_retry_at))
    WHERE COALESCE(lease_expires_at, next_retry_at) IS NOT NULL;

CREATE TABLE payment_status_history (
    -- Follows the order of the changes to one payment, which timestamps might not.
    id              BIGINT GENERATED ALWAYS AS IDENTITY,
    payment_id      UUID        NOT NULL,
    previous_status VARCHAR(20),
    new_status      VARCHAR(20) NOT NULL,
    reason_code     VARCHAR(50),
    description     VARCHAR(500) NOT NULL,
    correlation_id  VARCHAR(64) NOT NULL,
    occurred_at     TIMESTAMPTZ NOT NULL,

    CONSTRAINT pk_payment_status_history PRIMARY KEY (id),
    CONSTRAINT fk_payment_status_history_payment FOREIGN KEY (payment_id) REFERENCES payments (id),
    CONSTRAINT ck_payment_status_history_changes CHECK (previous_status IS DISTINCT FROM new_status)
);

CREATE INDEX ix_payment_status_history_payment ON payment_status_history (payment_id, id);

-- Calls to other services. A call that was interrupted by a crash leaves no row.
CREATE TABLE payment_attempts (
    id              BIGINT GENERATED ALWAYS AS IDENTITY,
    payment_id      UUID        NOT NULL,
    refund_id       UUID,
    operation_type  VARCHAR(20) NOT NULL,
    attempt_number  INTEGER     NOT NULL,
    outcome         VARCHAR(20) NOT NULL,
    response_status INTEGER,
    error_code      VARCHAR(50),
    duration_ms     BIGINT      NOT NULL,
    started_at      TIMESTAMPTZ NOT NULL,
    finished_at     TIMESTAMPTZ NOT NULL,

    CONSTRAINT pk_payment_attempts PRIMARY KEY (id),
    CONSTRAINT uq_payment_attempts_number UNIQUE (payment_id, attempt_number),
    CONSTRAINT fk_payment_attempts_payment FOREIGN KEY (payment_id) REFERENCES payments (id),
    CONSTRAINT fk_payment_attempts_refund FOREIGN KEY (refund_id) REFERENCES refunds (id),
    CONSTRAINT ck_payment_attempts_operation CHECK (operation_type IN ('ACCOUNT_VALIDATION', 'LEDGER_TRANSFER',
        'LEDGER_REVERSAL', 'LEDGER_LOOKUP')),
    CONSTRAINT ck_payment_attempts_outcome CHECK (outcome IN ('SUCCEEDED', 'NOT_FOUND', 'REJECTED',
        'INVALID_REQUEST', 'CONFLICT', 'UNAVAILABLE', 'UNKNOWN'))
);

CREATE TABLE payment_idempotency (
    idempotency_key     VARCHAR(255) NOT NULL,
    operation_type      VARCHAR(20)  NOT NULL,
    request_fingerprint VARCHAR(64)  NOT NULL,
    -- The resource that the request created. Two columns allow real foreign keys.
    payment_id          UUID,
    refund_id           UUID,
    created_at          TIMESTAMPTZ  NOT NULL,

    CONSTRAINT pk_payment_idempotency PRIMARY KEY (idempotency_key),
    CONSTRAINT uq_payment_idempotency_payment_id UNIQUE (payment_id),
    CONSTRAINT uq_payment_idempotency_refund_id UNIQUE (refund_id),
    CONSTRAINT fk_payment_idempotency_payment FOREIGN KEY (payment_id) REFERENCES payments (id),
    CONSTRAINT fk_payment_idempotency_refund FOREIGN KEY (refund_id) REFERENCES refunds (id),
    CONSTRAINT ck_payment_idempotency_resource CHECK (
        (operation_type = 'PAYMENT' AND payment_id IS NOT NULL AND refund_id IS NULL)
        OR (operation_type = 'REFUND' AND refund_id IS NOT NULL AND payment_id IS NULL)),
    CONSTRAINT ck_payment_idempotency_fingerprint CHECK (request_fingerprint ~ '^[0-9a-f]{64}$')
);
