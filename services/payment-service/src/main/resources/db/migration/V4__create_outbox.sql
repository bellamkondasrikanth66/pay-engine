-- Events that describe committed changes and wait to be published to Kafka. The payment and
-- ledger services each have their own copy of this table in their own database.
CREATE TABLE outbox_events (
    -- Also the event's ID for consumers, so it stays the same however often it is published.
    id                 UUID         NOT NULL,
    aggregate_type     VARCHAR(50)  NOT NULL,
    aggregate_id       UUID         NOT NULL,
    -- Counts the events of one aggregate, starting at 1.
    aggregate_sequence BIGINT       NOT NULL,
    event_type         VARCHAR(50)  NOT NULL,
    schema_version     INTEGER      NOT NULL,
    topic              VARCHAR(249) NOT NULL,
    partition_key      VARCHAR(100) NOT NULL,
    payload            JSONB        NOT NULL,
    correlation_id     VARCHAR(64)  NOT NULL,
    occurred_at        TIMESTAMPTZ  NOT NULL,
    status             VARCHAR(20)  NOT NULL,
    attempt_count      INTEGER      NOT NULL,
    next_attempt_at    TIMESTAMPTZ,
    lease_owner        UUID,
    lease_expires_at   TIMESTAMPTZ,
    created_at         TIMESTAMPTZ  NOT NULL,
    published_at       TIMESTAMPTZ,
    last_error         VARCHAR(500),

    CONSTRAINT pk_outbox_events PRIMARY KEY (id),
    -- Also finds the earlier events of an aggregate.
    CONSTRAINT uq_outbox_events_sequence UNIQUE (aggregate_type, aggregate_id, aggregate_sequence),
    CONSTRAINT ck_outbox_events_sequence CHECK (aggregate_sequence > 0),
    CONSTRAINT ck_outbox_events_schema_version CHECK (schema_version > 0),
    CONSTRAINT ck_outbox_events_payload CHECK (jsonb_typeof(payload) = 'object'),
    CONSTRAINT ck_outbox_events_attempt_count CHECK (attempt_count >= 0),
    CONSTRAINT ck_outbox_events_status CHECK (status IN ('PENDING', 'PUBLISHED', 'FAILED')),
    -- Waiting events can always be found again, and finished ones are never picked up.
    CONSTRAINT ck_outbox_events_due CHECK ((status = 'PENDING') = (next_attempt_at IS NOT NULL)),
    CONSTRAINT ck_outbox_events_published CHECK ((status = 'PUBLISHED') = (published_at IS NOT NULL)),
    CONSTRAINT ck_outbox_events_failed CHECK (status <> 'FAILED' OR last_error IS NOT NULL),
    CONSTRAINT ck_outbox_events_lease CHECK (
        (lease_owner IS NULL) = (lease_expires_at IS NULL)
        AND (lease_owner IS NULL OR status = 'PENDING'))
);

-- Finds events that are due, or whose publisher disappeared. Published events are not in it.
CREATE INDEX ix_outbox_events_due ON outbox_events (COALESCE(lease_expires_at, next_attempt_at))
    WHERE status = 'PENDING';

-- Finds the oldest unpublished event and those that need an operator.
CREATE INDEX ix_outbox_events_unpublished ON outbox_events (created_at) WHERE status <> 'PUBLISHED';

-- The service may add events and record their publication. It may not change what an event
-- says, or delete it.
GRANT SELECT, INSERT ON outbox_events TO "${runtimeRole}";

GRANT UPDATE (status, attempt_count, next_attempt_at, lease_owner, lease_expires_at, published_at, last_error)
    ON outbox_events TO "${runtimeRole}";
