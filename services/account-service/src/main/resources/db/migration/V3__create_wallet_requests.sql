-- Remembers that the ledger service has to open a wallet for a new account. The row is written in the
-- transaction that creates the account, so neither can exist without the other. Whether an account has
-- a wallet, and what is in it, is only known to the ledger service.
--
-- Accounts that are older than this table get no row, so nothing is opened for them.
CREATE TABLE wallet_requests (
    account_id      UUID        NOT NULL,
    correlation_id  VARCHAR(64) NOT NULL,
    attempt_count   INTEGER     NOT NULL,
    requested_at    TIMESTAMPTZ NOT NULL,
    next_attempt_at TIMESTAMPTZ,
    completed_at    TIMESTAMPTZ,
    last_error      VARCHAR(50),
    CONSTRAINT pk_wallet_requests PRIMARY KEY (account_id),
    CONSTRAINT fk_wallet_requests_account FOREIGN KEY (account_id) REFERENCES accounts (id),
    CONSTRAINT ck_wallet_requests_attempt_count CHECK (attempt_count >= 0),
    -- A request is either finished or has a time for the next attempt, so none can be forgotten.
    CONSTRAINT ck_wallet_requests_open_or_completed CHECK ((completed_at IS NULL) <> (next_attempt_at IS NULL))
);

-- Supports finding what is due. It stays small, because finished requests are not in it.
CREATE INDEX ix_wallet_requests_due ON wallet_requests (next_attempt_at) WHERE completed_at IS NULL;
