-- Balances and transactions belong to the ledger service and must not be added here.
CREATE TABLE accounts (
    id             UUID        NOT NULL,
    account_number VARCHAR(14) NOT NULL,
    customer_id    UUID        NOT NULL,
    account_type   VARCHAR(20) NOT NULL,
    currency       VARCHAR(3)  NOT NULL,
    status         VARCHAR(20) NOT NULL,
    created_at     TIMESTAMPTZ NOT NULL,
    updated_at     TIMESTAMPTZ NOT NULL,
    version        BIGINT      NOT NULL,

    CONSTRAINT pk_accounts PRIMARY KEY (id),
    CONSTRAINT uq_accounts_account_number UNIQUE (account_number),
    CONSTRAINT fk_accounts_customer FOREIGN KEY (customer_id) REFERENCES customers (id),
    CONSTRAINT ck_accounts_account_number CHECK (account_number ~ '^PE[0-9]{12}$'),
    CONSTRAINT ck_accounts_account_type CHECK (account_type IN ('CHECKING', 'SAVINGS')),
    CONSTRAINT ck_accounts_currency CHECK (currency = 'USD'),
    CONSTRAINT ck_accounts_status CHECK (status IN ('ACTIVE', 'FROZEN'))
);

-- Supports listing one customer's accounts and the foreign key check.
CREATE INDEX ix_accounts_customer_id_created_at ON accounts (customer_id, created_at DESC, id);

-- Supports the default listing order across all accounts.
CREATE INDEX ix_accounts_created_at ON accounts (created_at DESC, id);
