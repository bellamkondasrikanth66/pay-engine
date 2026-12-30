-- A payment that is held before any money moves gets its own notification.
ALTER TABLE notifications DROP CONSTRAINT ck_notifications_type;

ALTER TABLE notifications ADD CONSTRAINT ck_notifications_type CHECK (notification_type IN (
    'PAYMENT_COMPLETED', 'PAYMENT_RECEIVED', 'PAYMENT_REJECTED', 'PAYMENT_FAILED', 'PAYMENT_UNDER_REVIEW',
    'PAYMENT_HELD_FOR_REVIEW', 'REFUND_RECEIVED', 'REFUND_ISSUED', 'REFUND_REJECTED', 'REFUND_FAILED',
    'REFUND_UNDER_REVIEW'));
