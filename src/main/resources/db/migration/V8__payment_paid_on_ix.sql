-- V8: index on payment (paid_on, id). No new table, so no new GRANT.
-- It serves PaymentQueriesJdbc.findPage: ORDER BY paid_on DESC, id DESC with the keyset (paid_on, id) < (?, ?) (DI-115).
CREATE INDEX payment_paid_on_id_ix ON payment (paid_on, id);
