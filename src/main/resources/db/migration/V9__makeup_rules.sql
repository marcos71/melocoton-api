-- Iteration 6a (makeups): DI-145 (two new columns) and DI-143 (close reason TARGET_UNAVAILABLE).
-- No GRANT is needed: this migration adds columns, not tables, and the API role already has its privileges.

-- A late cancellation consumes the make-up right (marked on the cancelled make-up booking).
ALTER TABLE booking ADD COLUMN late_cancellation boolean NOT NULL DEFAULT false;
ALTER TABLE booking ADD CONSTRAINT booking_late_cancellation_ck
    CHECK (NOT late_cancellation OR (type = 'MAKEUP' AND status = 'CANCELLED'));

-- An approved request points to the make-up booking it created, and a booking serves one request.
ALTER TABLE makeup_request ADD COLUMN makeup_booking_id bigint REFERENCES booking (id);
CREATE UNIQUE INDEX makeup_request_booking_uq ON makeup_request (makeup_booking_id) WHERE makeup_booking_id IS NOT NULL;
ALTER TABLE makeup_request ADD CONSTRAINT makeup_request_approved_booking_ck
    CHECK (status <> 'APPROVED' OR makeup_booking_id IS NOT NULL);

-- Close reason TARGET_UNAVAILABLE (DI-143). V1 left the CHECK unnamed, so look its name up.
DO $$
DECLARE
    constraint_name text;
BEGIN
    SELECT c.conname INTO constraint_name
    FROM pg_constraint c
    WHERE c.conrelid = 'makeup_request'::regclass
      AND c.contype = 'c'
      AND pg_get_constraintdef(c.oid) LIKE '%close_reason%';
    EXECUTE format('ALTER TABLE makeup_request DROP CONSTRAINT %I', constraint_name);
END $$;

ALTER TABLE makeup_request ADD CONSTRAINT makeup_request_close_reason_ck
    CHECK (close_reason IN (
        'EXPIRED', 'WITHDRAWAL', 'WORKSHOP_CLOSURE', 'ENROLLMENT_CHANGE',
        'SLOT_DEACTIVATED', 'BOOKING_CANCELLED', 'REJECTION', 'CANCELLATION', 'TARGET_UNAVAILABLE'));
