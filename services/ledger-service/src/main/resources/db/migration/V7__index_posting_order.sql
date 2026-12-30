-- Supports reading the whole journal in pages, oldest first.
CREATE INDEX ix_journal_transactions_created_at ON journal_transactions (created_at, id);
