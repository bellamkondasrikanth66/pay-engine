-- The asset account that represents the outside source of simulated money.
INSERT INTO ledger_accounts (id, account_code, account_type, normal_balance, currency, created_at)
VALUES ('00000000-0000-0000-0000-000000000001', 'SYSTEM_FUNDING_USD', 'SYSTEM_FUNDING', 'DEBIT', 'USD', now())
ON CONFLICT DO NOTHING;

INSERT INTO account_balances (ledger_account_id, balance, currency, version, updated_at)
VALUES ('00000000-0000-0000-0000-000000000001', 0.00, 'USD', 0, now())
ON CONFLICT DO NOTHING;
