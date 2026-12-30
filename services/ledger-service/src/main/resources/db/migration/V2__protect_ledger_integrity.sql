-- Journal history is append-only for every login, including the owner of the tables.
CREATE FUNCTION reject_modification() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION '% on % is not allowed because posted records are immutable', TG_OP, TG_TABLE_NAME
        USING ERRCODE = 'restrict_violation';
END;
$$;

CREATE TRIGGER tr_ledger_accounts_immutable
    BEFORE UPDATE OR DELETE OR TRUNCATE ON ledger_accounts
    FOR EACH STATEMENT EXECUTE FUNCTION reject_modification();

CREATE TRIGGER tr_journal_transactions_immutable
    BEFORE UPDATE OR DELETE OR TRUNCATE ON journal_transactions
    FOR EACH STATEMENT EXECUTE FUNCTION reject_modification();

CREATE TRIGGER tr_ledger_entries_immutable
    BEFORE UPDATE OR DELETE OR TRUNCATE ON ledger_entries
    FOR EACH STATEMENT EXECUTE FUNCTION reject_modification();

-- Every balance starts at zero, so money can only appear through a journal transaction.
CREATE FUNCTION reject_opening_balance() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'A new account balance must be zero'
        USING ERRCODE = 'check_violation', CONSTRAINT = 'tr_account_balances_start_at_zero';
END;
$$;

CREATE TRIGGER tr_account_balances_start_at_zero
    BEFORE INSERT ON account_balances
    FOR EACH ROW WHEN (NEW.balance <> 0) EXECUTE FUNCTION reject_opening_balance();

-- Runs at commit, when the whole transaction is visible. It rejects a journal transaction
-- that has no entries, is incomplete or does not balance, and any entry that is added to
-- a transaction after it was posted. The argument names the column with the journal ID.
CREATE FUNCTION check_journal_transaction() RETURNS trigger
    LANGUAGE plpgsql AS $$
DECLARE
    journal  journal_transactions%ROWTYPE;
    original journal_transactions%ROWTYPE;
    debits   NUMERIC;
    credits  NUMERIC;
BEGIN
    SELECT * INTO STRICT journal
    FROM journal_transactions
    WHERE id = (to_jsonb(NEW) ->> TG_ARGV[0])::uuid;

    SELECT COALESCE(SUM(amount) FILTER (WHERE entry_type = 'DEBIT'), 0),
           COALESCE(SUM(amount) FILTER (WHERE entry_type = 'CREDIT'), 0)
    INTO debits, credits
    FROM ledger_entries
    WHERE journal_transaction_id = journal.id;

    IF debits <> journal.amount OR credits <> journal.amount THEN
        RAISE EXCEPTION 'Journal transaction % does not balance', journal.id
            USING ERRCODE = 'check_violation', CONSTRAINT = 'tr_journal_balanced';
    END IF;

    IF journal.reversal_of IS NOT NULL THEN
        SELECT * INTO STRICT original FROM journal_transactions WHERE id = journal.reversal_of;

        IF original.transaction_type = 'REVERSAL'
            OR original.amount <> journal.amount
            OR EXISTS (
                SELECT FROM ledger_entries reversed
                WHERE reversed.journal_transaction_id = journal.id
                  AND NOT EXISTS (
                      SELECT FROM ledger_entries entry
                      WHERE entry.journal_transaction_id = original.id
                        AND entry.ledger_account_id = reversed.ledger_account_id
                        AND entry.amount = reversed.amount
                        AND entry.entry_type <> reversed.entry_type)
            )
        THEN
            RAISE EXCEPTION 'Journal transaction % is not an exact reversal', journal.id
                USING ERRCODE = 'check_violation', CONSTRAINT = 'tr_journal_exact_reversal';
        END IF;
    END IF;

    RETURN NULL;
END;
$$;

CREATE CONSTRAINT TRIGGER tr_journal_transactions_balanced
    AFTER INSERT ON journal_transactions
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION check_journal_transaction('id');

CREATE CONSTRAINT TRIGGER tr_ledger_entries_balanced
    AFTER INSERT ON ledger_entries
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION check_journal_transaction('journal_transaction_id');

-- Recalculates every balance from the journal. It is empty when the ledger is consistent.
CREATE VIEW balance_discrepancies AS
SELECT account.id AS ledger_account_id,
       recorded.balance AS recorded_balance,
       COALESCE(SUM(CASE WHEN entry.entry_type = account.normal_balance THEN entry.amount
                         ELSE -entry.amount END), 0) AS journal_balance
FROM ledger_accounts account
LEFT JOIN account_balances recorded ON recorded.ledger_account_id = account.id
LEFT JOIN ledger_entries entry ON entry.ledger_account_id = account.id
GROUP BY account.id, recorded.balance
HAVING recorded.balance IS DISTINCT FROM
       COALESCE(SUM(CASE WHEN entry.entry_type = account.normal_balance THEN entry.amount
                         ELSE -entry.amount END), 0);
