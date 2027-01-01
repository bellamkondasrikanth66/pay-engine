-- The span that stored the event, if it was recorded. It is only used for diagnosis.
ALTER TABLE outbox_events ADD COLUMN trace_parent VARCHAR(55);
