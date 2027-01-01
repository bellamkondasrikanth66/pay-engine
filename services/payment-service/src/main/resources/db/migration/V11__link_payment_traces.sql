-- The span that requested the payment or refund, if it was recorded. Recovery links to it. It is only
-- used for diagnosis, and never changes.
ALTER TABLE payments ADD COLUMN trace_parent VARCHAR(55);

ALTER TABLE refunds ADD COLUMN trace_parent VARCHAR(55);
