CREATE TABLE ledger_accounts (
    id                  UUID        NOT NULL,
    -- The account's ID in the account service. That service has its own database, so
    -- there is no foreign key.
    external_account_id UUID,
    account_code        VARCHAR(50),
    account_type        VARCHAR(20) NOT NULL,
    normal_balance      VARCHAR(6)  NOT NULL,
    currency            VARCHAR(3)  NOT NULL,
    created_at          TIMESTAMPTZ NOT NULL,

    CONSTRAINT pk_ledger_accounts PRIMARY KEY (id),
    CONSTRAINT uq_ledger_accounts_external_account_id UNIQUE (external_account_id),
    CONSTRAINT uq_ledger_accounts_account_code UNIQUE (account_code),
    CONSTRAINT ck_ledger_accounts_currency CHECK (currency = 'USD'),
    -- Wallets are liabilities identified by the external account. The funding account is
    -- an asset identified by its code.
    CONSTRAINT ck_ledger_accounts_classification CHECK (
        (account_type = 'CUSTOMER_WALLET' AND normal_balance = 'CREDIT'
            AND external_account_id IS NOT NULL AND account_code IS NULL)
        OR
        (account_type = 'SYSTEM_FUNDING' AND normal_balance = 'DEBIT'
            AND external_account_id IS NULL AND account_code IS NOT NULL)
    )
);

CREATE TABLE account_balances (
    ledger_account_id UUID           NOT NULL,
    -- Positive on the account's normal side: credit for wallets, debit for funding.
    balance           NUMERIC(19, 2) NOT NULL,
    currency          VARCHAR(3)     NOT NULL,
    version           BIGINT         NOT NULL,
    updated_at        TIMESTAMPTZ    NOT NULL,

    CONSTRAINT pk_account_balances PRIMARY KEY (ledger_account_id),
    CONSTRAINT fk_account_balances_ledger_account FOREIGN KEY (ledger_account_id) REFERENCES ledger_accounts (id),
    CONSTRAINT ck_account_balances_not_negative CHECK (balance >= 0),
    CONSTRAINT ck_account_balances_currency CHECK (currency = 'USD')
);

CREATE TABLE journal_transactions (
    id                    UUID           NOT NULL,
    external_reference_id UUID           NOT NULL,
    transaction_type      VARCHAR(20)    NOT NULL,
    currency              VARCHAR(3)     NOT NULL,
    amount                NUMERIC(19, 2) NOT NULL,
    description           VARCHAR(255),
    reversal_of           UUID,
    created_at            TIMESTAMPTZ    NOT NULL,

    CONSTRAINT pk_journal_transactions PRIMARY KEY (id),
    CONSTRAINT uq_journal_transactions_external_reference_id UNIQUE (external_reference_id),
    -- Allows at most one reversal of each transaction.
    CONSTRAINT uq_journal_transactions_reversal_of UNIQUE (reversal_of),
    CONSTRAINT fk_journal_transactions_reversal_of FOREIGN KEY (reversal_of) REFERENCES journal_transactions (id),
    CONSTRAINT ck_journal_transactions_type CHECK (transaction_type IN ('DEPOSIT', 'TRANSFER', 'REVERSAL')),
    CONSTRAINT ck_journal_transactions_reversal CHECK ((transaction_type = 'REVERSAL') = (reversal_of IS NOT NULL)),
    CONSTRAINT ck_journal_transactions_amount CHECK (amount > 0),
    CONSTRAINT ck_journal_transactions_currency CHECK (currency = 'USD')
);

CREATE TABLE ledger_entries (
    id                     UUID           NOT NULL,
    -- Assigned while the account's balance is locked, so for any one account it follows
    -- the order in which entries were posted.
    entry_number           BIGINT GENERATED ALWAYS AS IDENTITY,
    journal_transaction_id UUID           NOT NULL,
    ledger_account_id      UUID           NOT NULL,
    entry_type             VARCHAR(6)     NOT NULL,
    amount                 NUMERIC(19, 2) NOT NULL,
    currency               VARCHAR(3)     NOT NULL,
    created_at             TIMESTAMPTZ    NOT NULL,

    CONSTRAINT pk_ledger_entries PRIMARY KEY (id),
    CONSTRAINT uq_ledger_entries_transaction_account UNIQUE (journal_transaction_id, ledger_account_id),
    CONSTRAINT fk_ledger_entries_journal_transaction FOREIGN KEY (journal_transaction_id)
        REFERENCES journal_transactions (id),
    CONSTRAINT fk_ledger_entries_ledger_account FOREIGN KEY (ledger_account_id) REFERENCES ledger_accounts (id),
    CONSTRAINT ck_ledger_entries_entry_type CHECK (entry_type IN ('DEBIT', 'CREDIT')),
    CONSTRAINT ck_ledger_entries_amount CHECK (amount > 0),
    CONSTRAINT ck_ledger_entries_currency CHECK (currency = 'USD')
);

-- Supports listing an account's history, newest first.
CREATE UNIQUE INDEX ux_ledger_entries_account_entry_number ON ledger_entries (ledger_account_id, entry_number DESC);

CREATE TABLE idempotency_records (
    idempotency_key        VARCHAR(255) NOT NULL,
    operation_type         VARCHAR(20)  NOT NULL,
    request_fingerprint    VARCHAR(64)  NOT NULL,
    -- Required, so a key can only be stored together with the transaction it produced.
    journal_transaction_id UUID         NOT NULL,
    recorded_result        JSONB        NOT NULL,
    created_at             TIMESTAMPTZ  NOT NULL,

    CONSTRAINT pk_idempotency_records PRIMARY KEY (idempotency_key),
    CONSTRAINT uq_idempotency_records_journal_transaction_id UNIQUE (journal_transaction_id),
    CONSTRAINT fk_idempotency_records_journal_transaction FOREIGN KEY (journal_transaction_id)
        REFERENCES journal_transactions (id),
    CONSTRAINT ck_idempotency_records_operation_type CHECK (operation_type IN ('DEPOSIT', 'TRANSFER', 'REVERSAL')),
    CONSTRAINT ck_idempotency_records_fingerprint CHECK (request_fingerprint ~ '^[0-9a-f]{64}$')
);
