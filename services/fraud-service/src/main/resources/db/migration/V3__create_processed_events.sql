-- Every payment event this service has handled, including those that change nothing.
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

GRANT SELECT, INSERT ON processed_events TO "${runtimeRole}";
