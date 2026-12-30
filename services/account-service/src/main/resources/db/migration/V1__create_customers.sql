CREATE TABLE customers (
    id         UUID         NOT NULL,
    first_name VARCHAR(100) NOT NULL,
    last_name  VARCHAR(100) NOT NULL,
    email      VARCHAR(254) NOT NULL,
    created_at TIMESTAMPTZ  NOT NULL,
    updated_at TIMESTAMPTZ  NOT NULL,
    version    BIGINT       NOT NULL,

    CONSTRAINT pk_customers PRIMARY KEY (id),
    -- Emails are stored normalized, so this also rejects duplicates that differ only by case.
    CONSTRAINT uq_customers_email UNIQUE (email),
    CONSTRAINT ck_customers_email_normalized CHECK (email = lower(btrim(email)) AND email <> ''),
    CONSTRAINT ck_customers_first_name_not_blank CHECK (btrim(first_name) <> ''),
    CONSTRAINT ck_customers_last_name_not_blank CHECK (btrim(last_name) <> '')
);
