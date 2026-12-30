-- History, attempts and idempotency records are append-only for every login.
CREATE FUNCTION reject_modification() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION '% on % is not allowed because these records are immutable', TG_OP, TG_TABLE_NAME
        USING ERRCODE = 'restrict_violation';
END;
$$;

CREATE TRIGGER tr_payment_status_history_immutable
    BEFORE UPDATE OR DELETE OR TRUNCATE ON payment_status_history
    FOR EACH STATEMENT EXECUTE FUNCTION reject_modification();

CREATE TRIGGER tr_payment_attempts_immutable
    BEFORE UPDATE OR DELETE OR TRUNCATE ON payment_attempts
    FOR EACH STATEMENT EXECUTE FUNCTION reject_modification();

CREATE TRIGGER tr_payment_idempotency_immutable
    BEFORE UPDATE OR DELETE OR TRUNCATE ON payment_idempotency
    FOR EACH STATEMENT EXECUTE FUNCTION reject_modification();

-- Runs at commit. A status cannot be stored without the history entry that explains it.
CREATE FUNCTION check_payment_history() RETURNS trigger
    LANGUAGE plpgsql AS $$
DECLARE
    current_status TEXT;
    latest_status  TEXT;
BEGIN
    SELECT status INTO current_status FROM payments WHERE id = NEW.id;
    SELECT new_status INTO latest_status
    FROM payment_status_history WHERE payment_id = NEW.id ORDER BY id DESC LIMIT 1;

    IF latest_status IS DISTINCT FROM current_status THEN
        RAISE EXCEPTION 'Payment % has a status without history', NEW.id
            USING ERRCODE = 'check_violation', CONSTRAINT = 'tr_payments_status_has_history';
    END IF;
    RETURN NULL;
END;
$$;

CREATE CONSTRAINT TRIGGER tr_payments_status_has_history
    AFTER INSERT OR UPDATE OF status ON payments
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION check_payment_history();

-- Runs at commit. Money can only be moved for a request whose key was stored with it, so a
-- repeated request can always be recognised.
CREATE FUNCTION check_idempotency_record() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    IF NOT EXISTS (
        SELECT FROM payment_idempotency WHERE payment_id = NEW.id OR refund_id = NEW.id
    ) THEN
        RAISE EXCEPTION '% % has no idempotency record', TG_TABLE_NAME, NEW.id
            USING ERRCODE = 'check_violation', CONSTRAINT = TG_NAME;
    END IF;
    RETURN NULL;
END;
$$;

CREATE CONSTRAINT TRIGGER tr_payments_have_idempotency_record
    AFTER INSERT ON payments
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION check_idempotency_record();

CREATE CONSTRAINT TRIGGER tr_refunds_have_idempotency_record
    AFTER INSERT ON refunds
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION check_idempotency_record();

-- The service's login may add records and move work forward. It may not delete anything,
-- or change what a payment or refund is for or how the ledger identifies it.
GRANT USAGE ON SCHEMA public TO "${runtimeRole}";

GRANT SELECT, INSERT
    ON payments, refunds, payment_status_history, payment_attempts, payment_idempotency
    TO "${runtimeRole}";

GRANT UPDATE (status, ledger_transaction_id, failure_code, failure_reason, retry_count, next_retry_at, lease_owner,
        lease_expires_at, unconfirmed_submission_at, updated_at, completed_at, version)
    ON payments TO "${runtimeRole}";

GRANT UPDATE (status, ledger_reversal_id, failure_code, failure_reason, retry_count, next_retry_at, lease_owner,
        lease_expires_at, unconfirmed_submission_at, updated_at, completed_at, version)
    ON refunds TO "${runtimeRole}";
