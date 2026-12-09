-- Iteration 7a (withdrawals): RN-07 / RF-20 (one pending withdrawal request per student) and DI-111 / DI-173
-- (the monthly spans a student has closed are kept in the audit).
-- No GRANT is needed: this migration adds an index and columns, not tables.

-- A student has at most one pending withdrawal request; the index is the last barrier behind the use case.
CREATE UNIQUE INDEX withdrawal_request_one_pending_per_student_uq
    ON withdrawal_request (student_id) WHERE status = 'PENDING';

-- The enrollment type after the event, and the monthly span the event closes (DI-111).
ALTER TABLE student_audit ADD COLUMN enrollment_type text CHECK (enrollment_type IN ('MONTHLY', 'DROP_IN'));
ALTER TABLE student_audit ADD COLUMN closed_span_start date;
ALTER TABLE student_audit ADD COLUMN closed_span_end date;

ALTER TABLE student_audit ADD CONSTRAINT student_audit_span_ends_ck
    CHECK ((closed_span_start IS NULL) = (closed_span_end IS NULL));
ALTER TABLE student_audit ADD CONSTRAINT student_audit_span_order_ck
    CHECK (closed_span_end IS NULL OR closed_span_end >= closed_span_start);
-- A withdrawal leaves no enrollment type to report; reactivations and changes always do.
ALTER TABLE student_audit ADD CONSTRAINT student_audit_enrollment_type_ck
    CHECK ((event = 'WITHDRAWAL') = (enrollment_type IS NULL));
ALTER TABLE student_audit ADD CONSTRAINT student_audit_reactivation_no_span_ck
    CHECK (event <> 'REACTIVATION' OR closed_span_start IS NULL);
