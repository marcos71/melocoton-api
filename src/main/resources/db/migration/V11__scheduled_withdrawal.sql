-- Iteration 7a (scheduled withdrawal, DI-187): a monthly student whose current month is paid leaves on the
-- 1st of next month. Until then the student stays active; a daily job applies it (RN-21).
-- No GRANT is needed: this migration adds columns, constraints and an index, not tables.

ALTER TABLE student ADD COLUMN withdrawal_effective_date date;
ALTER TABLE student ADD CONSTRAINT student_withdrawal_monthly_ck
    CHECK (withdrawal_effective_date IS NULL OR enrollment_type = 'MONTHLY');
ALTER TABLE student ADD CONSTRAINT student_withdrawal_first_day_ck
    CHECK (withdrawal_effective_date IS NULL OR EXTRACT(DAY FROM withdrawal_effective_date) = 1);
CREATE INDEX student_withdrawal_due_ix ON student (withdrawal_effective_date) WHERE withdrawal_effective_date IS NOT NULL;

-- student_audit: the two new events, the scheduled date, and the job as an actor without a user.
ALTER TABLE student_audit DROP CONSTRAINT student_audit_event_check;
ALTER TABLE student_audit ADD CONSTRAINT student_audit_event_ck CHECK (event IN
    ('WITHDRAWAL', 'REACTIVATION', 'ENROLLMENT_CHANGE', 'WITHDRAWAL_SCHEDULED', 'WITHDRAWAL_SCHEDULE_CANCELLED'));
ALTER TABLE student_audit ADD COLUMN withdrawal_effective_date date;
ALTER TABLE student_audit ADD CONSTRAINT student_audit_effective_date_ck
    CHECK ((event = 'WITHDRAWAL_SCHEDULED') = (withdrawal_effective_date IS NOT NULL));
ALTER TABLE student_audit DROP CONSTRAINT student_audit_enrollment_type_ck;
ALTER TABLE student_audit ADD CONSTRAINT student_audit_enrollment_type_ck
    CHECK ((event IN ('REACTIVATION', 'ENROLLMENT_CHANGE')) = (enrollment_type IS NOT NULL));
ALTER TABLE student_audit DROP CONSTRAINT student_audit_reactivation_no_span_ck;
ALTER TABLE student_audit ADD CONSTRAINT student_audit_span_events_ck
    CHECK (event IN ('WITHDRAWAL', 'ENROLLMENT_CHANGE') OR closed_span_start IS NULL);
-- The job has no user (RN-21): only its WITHDRAWAL row may omit it.
ALTER TABLE student_audit ALTER COLUMN user_id DROP NOT NULL;
ALTER TABLE student_audit ADD CONSTRAINT student_audit_actor_ck CHECK (user_id IS NOT NULL OR event = 'WITHDRAWAL');
