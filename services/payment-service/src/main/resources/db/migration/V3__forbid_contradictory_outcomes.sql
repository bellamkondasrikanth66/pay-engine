-- An unanswered ledger request might still take effect, so its payment or refund can never be
-- called rejected or failed. NOT VALID applies this to every new change and leaves outcomes
-- that were already final untouched.
ALTER TABLE payments ADD CONSTRAINT ck_payments_no_contradiction CHECK (
    status NOT IN ('REJECTED', 'FAILED') OR unconfirmed_submission_at IS NULL) NOT VALID;

ALTER TABLE refunds ADD CONSTRAINT ck_refunds_no_contradiction CHECK (
    status NOT IN ('REJECTED', 'FAILED') OR unconfirmed_submission_at IS NULL) NOT VALID;
