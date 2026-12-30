-- Everything an operator did or tried to do. Requests without valid credentials never get here.
CREATE TABLE operator_actions (
    -- Chosen by the operator's client, so that a repeated request is recognised.
    action_id            UUID         NOT NULL,
    -- Follows the order of the actions on one payment, which timestamps might not.
    recorded_order       BIGINT GENERATED ALWAYS AS IDENTITY,
    action_type          VARCHAR(20)  NOT NULL,
    payment_id           UUID         NOT NULL,
    refund_id            UUID,
    operator             VARCHAR(64)  NOT NULL,
    reason               VARCHAR(255) NOT NULL,
    outcome              VARCHAR(20)  NOT NULL,
    refusal_code         VARCHAR(50),
    previous_status      VARCHAR(20)  NOT NULL,
    new_status           VARCHAR(20)  NOT NULL,
    -- What the fraud service had decided at that time; null if nothing.
    fraud_assessment_id  UUID,
    fraud_decision       VARCHAR(10),
    fraud_risk_score     INTEGER,
    -- What the ledger answered, whether or not it matches.
    ledger_transaction_id UUID,
    correlation_id       VARCHAR(64)  NOT NULL,
    occurred_at          TIMESTAMPTZ  NOT NULL,

    CONSTRAINT pk_operator_actions PRIMARY KEY (action_id),
    CONSTRAINT fk_operator_actions_payment FOREIGN KEY (payment_id) REFERENCES payments (id),
    CONSTRAINT fk_operator_actions_refund FOREIGN KEY (refund_id) REFERENCES refunds (id),
    CONSTRAINT ck_operator_actions_reason CHECK (btrim(reason) <> ''),
    CONSTRAINT ck_operator_actions_outcome CHECK (CASE action_type
        WHEN 'APPROVE' THEN outcome IN ('ACCEPTED', 'REFUSED')
        WHEN 'REJECT' THEN outcome IN ('ACCEPTED', 'REFUSED')
        WHEN 'RETRY_ASSESSMENT' THEN outcome IN ('ACCEPTED', 'REFUSED')
        WHEN 'RECHECK_LEDGER' THEN outcome IN ('CONFIRMED', 'MISMATCH', 'NOT_FOUND', 'UNAVAILABLE', 'REFUSED')
        ELSE FALSE
    END),
    CONSTRAINT ck_operator_actions_refusal CHECK ((outcome = 'REFUSED') = (refusal_code IS NOT NULL)),
    CONSTRAINT ck_operator_actions_evidence CHECK (
        (outcome IN ('CONFIRMED', 'MISMATCH')) = (ledger_transaction_id IS NOT NULL)),
    CONSTRAINT ck_operator_actions_refund CHECK (refund_id IS NULL OR action_type = 'RECHECK_LEDGER')
);

CREATE INDEX ix_operator_actions_payment ON operator_actions (payment_id, recorded_order);

CREATE UNIQUE INDEX ux_operator_actions_one_rejection ON operator_actions (payment_id)
    WHERE action_type = 'REJECT' AND outcome = 'ACCEPTED';

-- One operator's permission to send one payment with exactly these details, for a limited time.
CREATE TABLE payment_approvals (
    id                     UUID           NOT NULL,
    payment_id             UUID           NOT NULL,
    fraud_assessment_id    UUID           NOT NULL,
    fraud_decision         VARCHAR(10)    NOT NULL,
    source_account_id      UUID           NOT NULL,
    destination_account_id UUID           NOT NULL,
    amount                 NUMERIC(19, 2) NOT NULL,
    currency               VARCHAR(3)     NOT NULL,
    ledger_reference_id    UUID           NOT NULL,
    operator               VARCHAR(64)    NOT NULL,
    approved_at            TIMESTAMPTZ    NOT NULL,
    expires_at             TIMESTAMPTZ    NOT NULL,

    CONSTRAINT pk_payment_approvals PRIMARY KEY (id),
    CONSTRAINT fk_payment_approvals_payment FOREIGN KEY (payment_id) REFERENCES payments (id),
    -- Both are stored in one transaction, in either order.
    CONSTRAINT fk_payment_approvals_action FOREIGN KEY (id) REFERENCES operator_actions (action_id)
        DEFERRABLE INITIALLY DEFERRED,
    -- An approval answers the question that the fraud service left open. It never overrules a BLOCK.
    CONSTRAINT ck_payment_approvals_decision CHECK (fraud_decision = 'REVIEW'),
    CONSTRAINT ck_payment_approvals_period CHECK (expires_at > approved_at),
    CONSTRAINT uq_payment_approvals_scope UNIQUE (id, payment_id, fraud_assessment_id, fraud_decision,
        source_account_id, destination_account_id, amount, currency, ledger_reference_id, expires_at)
);

CREATE INDEX ix_payment_approvals_payment ON payment_approvals (payment_id, approved_at);

ALTER TABLE payments
    ADD COLUMN fraud_approval_id         UUID,
    ADD COLUMN fraud_approval_expires_at TIMESTAMPTZ;

ALTER TABLE payments
    DROP CONSTRAINT ck_payments_screened,
    DROP CONSTRAINT ck_payments_fraud_outcome;

ALTER TABLE payments
    -- Every detail has to agree, so an approval fits only the payment it was given for.
    ADD CONSTRAINT fk_payments_fraud_approval FOREIGN KEY (fraud_approval_id, id, fraud_assessment_id,
        fraud_decision, source_account_id, destination_account_id, amount, currency, ledger_reference_id,
        fraud_approval_expires_at)
        REFERENCES payment_approvals (id, payment_id, fraud_assessment_id, fraud_decision, source_account_id,
        destination_account_id, amount, currency, ledger_reference_id, expires_at),
    -- The foreign key ignores rows with a null, so nothing it needs may be missing.
    ADD CONSTRAINT ck_payments_fraud_approval CHECK (
        (fraud_approval_id IS NULL) = (fraud_approval_expires_at IS NULL)
        AND (fraud_approval_id IS NULL
            OR (fraud_assessment_id IS NOT NULL AND fraud_decision IS NOT DISTINCT FROM 'REVIEW'
                AND status <> 'FRAUD_REVIEW'))),
    -- From PROCESSING on, a ledger request may have been sent. That takes the fraud service's
    -- approval, or an operator's if the fraud service asked for a review.
    ADD CONSTRAINT ck_payments_screened CHECK (
        NOT fraud_screening_required
        OR status IN ('INITIATED', 'VALIDATING', 'RETRY_SCHEDULED', 'FRAUD_REVIEW', 'REJECTED', 'FAILED')
        OR fraud_decision IS NOT DISTINCT FROM 'ALLOW'
        OR (fraud_decision IS NOT DISTINCT FROM 'REVIEW' AND fraud_approval_id IS NOT NULL)),
    ADD CONSTRAINT ck_payments_fraud_outcome CHECK (
        CASE fraud_decision
            WHEN 'BLOCK' THEN status = 'REJECTED'
            WHEN 'REVIEW' THEN status IN ('FRAUD_REVIEW', 'REJECTED') OR fraud_approval_id IS NOT NULL
            WHEN 'ALLOW' THEN status <> 'FRAUD_REVIEW'
            ELSE TRUE
        END);

CREATE FUNCTION check_fraud_approval_use() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    -- Given only to a held payment, and taken away only by holding it again.
    IF NEW.fraud_approval_id IS DISTINCT FROM OLD.fraud_approval_id
        AND NOT (OLD.status = 'FRAUD_REVIEW' AND NEW.status = 'VALIDATING')
        AND NOT (NEW.status = 'FRAUD_REVIEW' AND NEW.fraud_approval_id IS NULL) THEN
        RAISE EXCEPTION 'The approval of payment % cannot change now', NEW.id
            USING ERRCODE = 'check_violation', CONSTRAINT = 'tr_payments_fraud_approval_use';
    END IF;
    -- PROCESSING is stored before the first request. Later requests repeat that one.
    IF NEW.status = 'PROCESSING' AND OLD.status <> 'PROCESSING'
        AND NEW.fraud_approval_expires_at <= NEW.updated_at THEN
        RAISE EXCEPTION 'The approval of payment % has expired', NEW.id
            USING ERRCODE = 'check_violation', CONSTRAINT = 'tr_payments_fraud_approval_use';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER tr_payments_fraud_approval_use
    BEFORE UPDATE ON payments
    FOR EACH ROW EXECUTE FUNCTION check_fraud_approval_use();

-- Runs at commit. What only an operator can cause needs the record of that operator's action.
CREATE FUNCTION check_operator_action() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.status = 'FRAUD_REVIEW' AND EXISTS (
        SELECT FROM operator_actions
        WHERE payment_id = NEW.id AND outcome = 'ACCEPTED'
          AND action_type = CASE WHEN NEW.status = 'REJECTED' THEN 'REJECT'
                                 WHEN NEW.fraud_approval_id IS NULL THEN 'RETRY_ASSESSMENT'
                                 ELSE 'APPROVE' END) THEN
        RETURN NULL;
    END IF;
    IF OLD.status = 'MANUAL_REVIEW' AND EXISTS (
        SELECT FROM operator_actions
        WHERE payment_id = NEW.id AND outcome = 'CONFIRMED'
          AND CASE WHEN NEW.status = 'REFUNDED' THEN refund_id IS NOT NULL
                   ELSE refund_id IS NULL AND ledger_transaction_id = NEW.ledger_transaction_id END) THEN
        RETURN NULL;
    END IF;
    RAISE EXCEPTION 'Payment % left % without an operator', NEW.id, OLD.status
        USING ERRCODE = 'check_violation', CONSTRAINT = 'tr_payments_review_has_action';
END;
$$;

CREATE CONSTRAINT TRIGGER tr_payments_review_has_action
    AFTER UPDATE OF status ON payments
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW WHEN (OLD.status IN ('FRAUD_REVIEW', 'MANUAL_REVIEW') AND NEW.status <> OLD.status)
    EXECUTE FUNCTION check_operator_action();

CREATE FUNCTION check_refund_evidence() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    IF NOT EXISTS (
        SELECT FROM operator_actions
        WHERE refund_id = NEW.id AND outcome = 'CONFIRMED' AND ledger_transaction_id = NEW.ledger_reversal_id) THEN
        RAISE EXCEPTION 'Refund % left % without evidence', NEW.id, OLD.status
            USING ERRCODE = 'check_violation', CONSTRAINT = 'tr_refunds_review_has_action';
    END IF;
    RETURN NULL;
END;
$$;

CREATE CONSTRAINT TRIGGER tr_refunds_review_has_action
    AFTER UPDATE OF status ON refunds
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW WHEN (OLD.status = 'MANUAL_REVIEW' AND NEW.status <> OLD.status)
    EXECUTE FUNCTION check_refund_evidence();

CREATE TRIGGER tr_operator_actions_immutable
    BEFORE UPDATE OR DELETE OR TRUNCATE ON operator_actions
    FOR EACH STATEMENT EXECUTE FUNCTION reject_modification();

CREATE TRIGGER tr_payment_approvals_immutable
    BEFORE UPDATE OR DELETE OR TRUNCATE ON payment_approvals
    FOR EACH STATEMENT EXECUTE FUNCTION reject_modification();

-- Finds what waits for an operator.
CREATE INDEX ix_payments_under_review ON payments (updated_at, id)
    WHERE status IN ('FRAUD_REVIEW', 'MANUAL_REVIEW');

GRANT SELECT, INSERT ON operator_actions, payment_approvals TO "${runtimeRole}";

GRANT UPDATE (fraud_approval_id, fraud_approval_expires_at) ON payments TO "${runtimeRole}";
