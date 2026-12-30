-- Support reading all payments, or the recently changed ones, in pages with the oldest first.
CREATE INDEX ix_payments_scan_created ON payments (created_at, id);
CREATE INDEX ix_payments_scan_updated ON payments (updated_at, id);
