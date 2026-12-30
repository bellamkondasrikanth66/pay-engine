-- Every event this service has handled, including those that lead to no notification.
CREATE TABLE processed_events (
    consumer_name      VARCHAR(100) NOT NULL,
    event_id           UUID         NOT NULL,
    event_type         VARCHAR(50)  NOT NULL,
    aggregate_id       UUID         NOT NULL,
    aggregate_sequence BIGINT       NOT NULL,
    processed_at       TIMESTAMPTZ  NOT NULL,

    -- Makes processing idempotent: the second transaction for an event finds this row, or
    -- waits for the first one to commit it.
    CONSTRAINT pk_processed_events PRIMARY KEY (consumer_name, event_id),
    CONSTRAINT ck_processed_events_sequence CHECK (aggregate_sequence > 0)
);

-- Finds later events of the same payment.
CREATE INDEX ix_processed_events_aggregate ON processed_events (aggregate_id, aggregate_sequence);

CREATE TABLE notifications (
    id                UUID         NOT NULL,
    event_id          UUID         NOT NULL,
    -- Accounts and payments belong to other services, so there are no foreign keys.
    account_id        UUID         NOT NULL,
    payment_id        UUID         NOT NULL,
    refund_id         UUID,
    notification_type VARCHAR(40)  NOT NULL,
    channel           VARCHAR(20)  NOT NULL,
    title             VARCHAR(100) NOT NULL,
    message           VARCHAR(500) NOT NULL,
    status            VARCHAR(20)  NOT NULL,
    correlation_id    VARCHAR(64)  NOT NULL,
    occurred_at       TIMESTAMPTZ  NOT NULL,
    created_at        TIMESTAMPTZ  NOT NULL,
    read_at           TIMESTAMPTZ,

    CONSTRAINT pk_notifications PRIMARY KEY (id),
    -- A second barrier against duplicates. One event may still notify both the payer and
    -- the recipient, and each of them through several channels.
    CONSTRAINT uq_notifications_event_recipient UNIQUE (event_id, account_id, notification_type, channel),
    CONSTRAINT ck_notifications_type CHECK (notification_type IN (
        'PAYMENT_COMPLETED', 'PAYMENT_RECEIVED', 'PAYMENT_REJECTED', 'PAYMENT_FAILED', 'PAYMENT_UNDER_REVIEW',
        'REFUND_RECEIVED', 'REFUND_ISSUED', 'REFUND_REJECTED', 'REFUND_FAILED', 'REFUND_UNDER_REVIEW')),
    CONSTRAINT ck_notifications_channel CHECK (channel IN ('IN_APP', 'EMAIL_SIMULATED', 'SMS_SIMULATED')),
    CONSTRAINT ck_notifications_status CHECK (status IN ('DELIVERED', 'READ')),
    CONSTRAINT ck_notifications_read CHECK ((status = 'READ') = (read_at IS NOT NULL))
);

-- The usual lists: everything, and everything for one account, newest first.
CREATE INDEX ix_notifications_created ON notifications (created_at DESC, id);
CREATE INDEX ix_notifications_account_created ON notifications (account_id, created_at DESC, id);

-- The service may add records and mark a notification as read. It may not change what a
-- notification says, forget a processed event or delete anything.
GRANT USAGE ON SCHEMA public TO "${runtimeRole}";
GRANT SELECT, INSERT ON processed_events, notifications TO "${runtimeRole}";
GRANT UPDATE (status, read_at) ON notifications TO "${runtimeRole}";
