-- What the fraud service decided about a payment, copied from its answer. The rules, their
-- results and the alerts stay in the fraud service.
ALTER TABLE payments
    -- False only for payments that had already reached the ledger when screening was introduced.
    ADD COLUMN fraud_screening_required BOOLEAN NOT NULL DEFAULT TRUE,
    ADD COLUMN fraud_assessment_id      UUID,
    ADD COLUMN fraud_decision           VARCHAR(10),
    ADD COLUMN fraud_risk_score         INTEGER,
    ADD COLUMN fraud_risk_level         VARCHAR(10),
    ADD COLUMN fraud_triggered_rules    VARCHAR(50)[],
    ADD COLUMN fraud_assessed_at        TIMESTAMPTZ;

-- Payments that had not been sent to the ledger yet are screened like new ones.
UPDATE payments SET fraud_screening_required = FALSE
WHERE status NOT IN ('INITIATED', 'VALIDATING', 'RETRY_SCHEDULED');

ALTER TABLE payments
    DROP CONSTRAINT ck_payments_status,
    DROP CONSTRAINT ck_payments_failure;

ALTER TABLE payments
    ADD CONSTRAINT ck_payments_status CHECK (status IN ('INITIATED', 'VALIDATING', 'PROCESSING', 'RETRY_SCHEDULED',
        'PENDING_CONFIRMATION', 'COMPLETED', 'REJECTED', 'FAILED', 'REFUND_PENDING', 'REFUNDED', 'MANUAL_REVIEW',
        'FRAUD_REVIEW')),
    ADD CONSTRAINT ck_payments_failure CHECK (
        (failure_code IS NOT NULL) = (status IN ('REJECTED', 'FAILED', 'MANUAL_REVIEW', 'FRAUD_REVIEW'))),
    ADD CONSTRAINT uq_payments_fraud_assessment_id UNIQUE (fraud_assessment_id),
    ADD CONSTRAINT ck_payments_fraud_assessment CHECK (
        num_nulls(fraud_assessment_id, fraud_decision, fraud_risk_score, fraud_risk_level, fraud_triggered_rules,
            fraud_assessed_at) IN (0, 6)),
    ADD CONSTRAINT ck_payments_fraud_values CHECK (
        fraud_decision IN ('ALLOW', 'REVIEW', 'BLOCK')
        AND fraud_risk_level IN ('LOW', 'MEDIUM', 'HIGH')
        AND fraud_risk_score BETWEEN 0 AND 100),
    -- From PROCESSING on, a ledger request may have been sent. That takes an approval.
    ADD CONSTRAINT ck_payments_screened CHECK (
        NOT fraud_screening_required
        OR status IN ('INITIATED', 'VALIDATING', 'RETRY_SCHEDULED', 'FRAUD_REVIEW', 'REJECTED', 'FAILED')
        OR fraud_decision IS NOT DISTINCT FROM 'ALLOW'),
    -- The decision and its consequence are stored together, so they cannot disagree. A held
    -- payment without a decision could not be screened.
    ADD CONSTRAINT ck_payments_fraud_outcome CHECK (
        CASE fraud_decision
            WHEN 'BLOCK' THEN status = 'REJECTED'
            WHEN 'REVIEW' THEN status = 'FRAUD_REVIEW'
            WHEN 'ALLOW' THEN status <> 'FRAUD_REVIEW'
            ELSE TRUE
        END),
    ADD CONSTRAINT ck_payments_held_before_ledger CHECK (
        status <> 'FRAUD_REVIEW' OR unconfirmed_submission_at IS NULL);

ALTER TABLE payment_attempts DROP CONSTRAINT ck_payment_attempts_operation;

ALTER TABLE payment_attempts ADD CONSTRAINT ck_payment_attempts_operation CHECK (operation_type IN (
    'ACCOUNT_VALIDATION', 'FRAUD_ASSESSMENT', 'LEDGER_TRANSFER', 'LEDGER_REVERSAL', 'LEDGER_LOOKUP'));

CREATE FUNCTION reject_fraud_assessment_change() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Payment % already has a fraud assessment, which is immutable', OLD.id
        USING ERRCODE = 'restrict_violation';
END;
$$;

CREATE TRIGGER tr_payments_fraud_assessment_immutable
    BEFORE UPDATE ON payments
    FOR EACH ROW
    WHEN (OLD.fraud_assessment_id IS NOT NULL AND (
        OLD.fraud_assessment_id, OLD.fraud_decision, OLD.fraud_risk_score, OLD.fraud_risk_level,
        OLD.fraud_triggered_rules, OLD.fraud_assessed_at) IS DISTINCT FROM (
        NEW.fraud_assessment_id, NEW.fraud_decision, NEW.fraud_risk_score, NEW.fraud_risk_level,
        NEW.fraud_triggered_rules, NEW.fraud_assessed_at))
    EXECUTE FUNCTION reject_fraud_assessment_change();

-- Not fraud_screening_required: the service cannot exempt a payment from screening later.
GRANT UPDATE (fraud_assessment_id, fraud_decision, fraud_risk_score, fraud_risk_level, fraud_triggered_rules,
        fraud_assessed_at)
    ON payments TO "${runtimeRole}";
