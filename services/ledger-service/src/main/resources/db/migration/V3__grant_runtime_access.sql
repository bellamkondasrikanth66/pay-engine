-- The service's login may add records and maintain balances. It may not change or delete
-- history, move a balance to another account, or change the schema.
GRANT USAGE ON SCHEMA public TO "${runtimeRole}";

GRANT SELECT, INSERT
    ON ledger_accounts, journal_transactions, ledger_entries, idempotency_records, account_balances
    TO "${runtimeRole}";

GRANT UPDATE (balance, version, updated_at) ON account_balances TO "${runtimeRole}";

GRANT SELECT ON balance_discrepancies TO "${runtimeRole}";
