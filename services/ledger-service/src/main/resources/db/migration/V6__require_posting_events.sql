-- Runs at commit. Money cannot move without the event that tells other services about it.
CREATE FUNCTION check_posting_event() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    IF NOT EXISTS (
        SELECT FROM outbox_events
        WHERE aggregate_type = 'LEDGER_TRANSACTION'
          AND aggregate_id = COALESCE(NEW.reversal_of, NEW.id)
          AND event_type = NEW.transaction_type || '_POSTED'
    ) THEN
        RAISE EXCEPTION 'Journal transaction % has no event', NEW.id
            USING ERRCODE = 'check_violation', CONSTRAINT = TG_NAME;
    END IF;
    RETURN NULL;
END;
$$;

CREATE CONSTRAINT TRIGGER tr_journal_transactions_have_event
    AFTER INSERT ON journal_transactions
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION check_posting_event();
