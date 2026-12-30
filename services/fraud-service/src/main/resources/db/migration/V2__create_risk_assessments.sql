-- One row per account that has sent an assessed payment. Locking it makes the assessments of
-- one account take turns, so that none of them can overlook another one.
CREATE TABLE account_locks (
    account_id UUID        NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,

    CONSTRAINT pk_account_locks PRIMARY KEY (account_id)
);

CREATE TABLE risk_assessments (
    id                     UUID           NOT NULL,
    -- Payments and accounts belong to other services, so there are no foreign keys.
    payment_id             UUID           NOT NULL,
    source_account_id      UUID           NOT NULL,
    destination_account_id UUID           NOT NULL,
    amount                 NUMERIC(19, 2) NOT NULL,
    currency               VARCHAR(3)     NOT NULL,
    request_fingerprint    VARCHAR(64)    NOT NULL,
    risk_score             INTEGER        NOT NULL,
    risk_level             VARCHAR(10)    NOT NULL,
    decision               VARCHAR(10)    NOT NULL,
    hard_blocked           BOOLEAN        NOT NULL,
    explanation            VARCHAR(500)   NOT NULL,
    ruleset_version        INTEGER        NOT NULL,
    assessment_timestamp   TIMESTAMPTZ    NOT NULL,
    correlation_id         VARCHAR(64)    NOT NULL,

    CONSTRAINT pk_risk_assessments PRIMARY KEY (id),
    -- A payment is assessed once, no matter how often the assessment is requested.
    CONSTRAINT uq_risk_assessments_payment_id UNIQUE (payment_id),
    CONSTRAINT ck_risk_assessments_accounts_differ CHECK (source_account_id <> destination_account_id),
    CONSTRAINT ck_risk_assessments_amount CHECK (amount > 0),
    CONSTRAINT ck_risk_assessments_currency CHECK (currency = 'USD'),
    CONSTRAINT ck_risk_assessments_fingerprint CHECK (request_fingerprint ~ '^[0-9a-f]{64}$'),
    -- Score, level and decision can never contradict each other.
    CONSTRAINT ck_risk_assessments_decision CHECK (
        (risk_score BETWEEN 0 AND 39 AND risk_level = 'LOW' AND decision = 'ALLOW')
        OR (risk_score BETWEEN 40 AND 79 AND risk_level = 'MEDIUM' AND decision = 'REVIEW')
        OR (risk_score BETWEEN 80 AND 100 AND risk_level = 'HIGH' AND decision = 'BLOCK')),
    CONSTRAINT ck_risk_assessments_hard_block CHECK (NOT hard_blocked OR risk_score = 100)
);

-- For statistics about a period.
CREATE INDEX ix_risk_assessments_time ON risk_assessments (assessment_timestamp DESC, id);

-- The result of every rule that was enabled, whether or not it was triggered.
CREATE TABLE risk_assessment_results (
    id                   UUID         NOT NULL,
    assessment_id        UUID         NOT NULL,
    rule_code            VARCHAR(50)  NOT NULL,
    rule_version         INTEGER      NOT NULL,
    triggered            BOOLEAN      NOT NULL,
    risk_points          INTEGER      NOT NULL,
    -- Amounts and counts, so there is no fixed scale.
    evaluated_value      NUMERIC      NOT NULL,
    configured_threshold NUMERIC      NOT NULL,
    explanation          VARCHAR(255) NOT NULL,

    CONSTRAINT pk_risk_assessment_results PRIMARY KEY (id),
    CONSTRAINT uq_risk_assessment_results_rule UNIQUE (assessment_id, rule_code),
    CONSTRAINT fk_risk_assessment_results_assessment FOREIGN KEY (assessment_id) REFERENCES risk_assessments (id),
    CONSTRAINT fk_risk_assessment_results_rule FOREIGN KEY (rule_code) REFERENCES fraud_rules (rule_code),
    CONSTRAINT ck_risk_assessment_results_version CHECK (rule_version > 0),
    CONSTRAINT ck_risk_assessment_results_points CHECK (
        risk_points BETWEEN 0 AND 100 AND (triggered OR risk_points = 0))
);

-- For statistics about rules and the filter by rule.
CREATE INDEX ix_risk_assessment_results_triggered ON risk_assessment_results (rule_code, assessment_id)
    WHERE triggered;

-- Assessments that someone should look at: those that hold or block a payment.
CREATE TABLE fraud_alerts (
    id            UUID         NOT NULL,
    assessment_id UUID         NOT NULL,
    payment_id    UUID         NOT NULL,
    -- The account that would have paid.
    account_id    UUID         NOT NULL,
    severity      VARCHAR(10)  NOT NULL,
    risk_score    INTEGER      NOT NULL,
    status        VARCHAR(10)  NOT NULL,
    reason        VARCHAR(500) NOT NULL,
    created_at    TIMESTAMPTZ  NOT NULL,

    CONSTRAINT pk_fraud_alerts PRIMARY KEY (id),
    CONSTRAINT uq_fraud_alerts_assessment_id UNIQUE (assessment_id),
    CONSTRAINT uq_fraud_alerts_payment_id UNIQUE (payment_id),
    CONSTRAINT fk_fraud_alerts_assessment FOREIGN KEY (assessment_id) REFERENCES risk_assessments (id),
    CONSTRAINT ck_fraud_alerts_severity CHECK (
        (severity = 'MEDIUM' AND risk_score BETWEEN 40 AND 79)
        OR (severity = 'HIGH' AND risk_score BETWEEN 80 AND 100)),
    CONSTRAINT ck_fraud_alerts_status CHECK (status = 'OPEN')
);

CREATE INDEX ix_fraud_alerts_created ON fraud_alerts (created_at DESC, id);
CREATE INDEX ix_fraud_alerts_account ON fraud_alerts (account_id, created_at DESC, id);

-- What the rules know about earlier payments. An assessment fills in the attempt and a
-- payment event the outcome. Both write to the row of the payment, so no payment counts twice.
CREATE TABLE payment_activity (
    payment_id             UUID           NOT NULL,
    source_account_id      UUID           NOT NULL,
    destination_account_id UUID           NOT NULL,
    amount                 NUMERIC(19, 2) NOT NULL,
    currency               VARCHAR(3)     NOT NULL,
    -- Null for a payment that was never assessed, which therefore is no attempt.
    assessed_at            TIMESTAMPTZ,
    -- Null until the event about the payment's end arrives.
    outcome                VARCHAR(20),
    outcome_reason         VARCHAR(50),
    outcome_at             TIMESTAMPTZ,
    -- Whether the outcome is a refusal that says something about the payer's behaviour.
    qualifying_failure     BOOLEAN        NOT NULL,

    CONSTRAINT pk_payment_activity PRIMARY KEY (payment_id),
    CONSTRAINT ck_payment_activity_amount CHECK (amount > 0),
    CONSTRAINT ck_payment_activity_currency CHECK (currency = 'USD'),
    CONSTRAINT ck_payment_activity_known CHECK (assessed_at IS NOT NULL OR outcome IS NOT NULL),
    CONSTRAINT ck_payment_activity_outcome CHECK (outcome IN ('COMPLETED', 'REJECTED', 'FAILED')),
    CONSTRAINT ck_payment_activity_outcome_at CHECK ((outcome IS NULL) = (outcome_at IS NULL)),
    CONSTRAINT ck_payment_activity_failure CHECK (NOT qualifying_failure OR outcome IN ('REJECTED', 'FAILED'))
);

-- Answers the three questions about attempts from the index alone.
CREATE INDEX ix_payment_activity_attempts ON payment_activity (source_account_id, assessed_at)
    INCLUDE (destination_account_id, amount) WHERE assessed_at IS NOT NULL;
CREATE INDEX ix_payment_activity_failures ON payment_activity (source_account_id, outcome_at)
    WHERE qualifying_failure;

CREATE TRIGGER tr_risk_assessments_immutable
    BEFORE UPDATE OR DELETE OR TRUNCATE ON risk_assessments
    FOR EACH STATEMENT EXECUTE FUNCTION reject_modification();

CREATE TRIGGER tr_risk_assessment_results_immutable
    BEFORE UPDATE OR DELETE OR TRUNCATE ON risk_assessment_results
    FOR EACH STATEMENT EXECUTE FUNCTION reject_modification();

GRANT SELECT, INSERT ON account_locks, risk_assessments, risk_assessment_results, fraud_alerts, payment_activity
    TO "${runtimeRole}";
-- PostgreSQL requires the right to change a row before it lets a login lock it.
GRANT UPDATE (created_at) ON account_locks TO "${runtimeRole}";
GRANT UPDATE (assessed_at, outcome, outcome_reason, outcome_at, qualifying_failure)
    ON payment_activity TO "${runtimeRole}";
