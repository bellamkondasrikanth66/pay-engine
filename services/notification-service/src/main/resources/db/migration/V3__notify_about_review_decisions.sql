-- An operator's decision about a held payment gets its own notification. Being approved is not
-- the same as being completed.
ALTER TABLE notifications DROP CONSTRAINT ck_notifications_type;

ALTER TABLE notifications ADD CONSTRAINT ck_notifications_type CHECK (notification_type IN (
    'PAYMENT_COMPLETED', 'PAYMENT_RECEIVED', 'PAYMENT_REJECTED', 'PAYMENT_FAILED', 'PAYMENT_UNDER_REVIEW',
    'PAYMENT_HELD_FOR_REVIEW', 'PAYMENT_REVIEW_APPROVED', 'PAYMENT_REVIEW_REJECTED', 'REFUND_RECEIVED',
    'REFUND_ISSUED', 'REFUND_REJECTED', 'REFUND_FAILED', 'REFUND_UNDER_REVIEW'));
