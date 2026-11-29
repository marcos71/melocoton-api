-- V7: index on booking (status, lesson_date). No new table, so no new GRANT.
-- It serves BookingRepositoryJpa.markUnrecorded (status = SCHEDULED AND lesson_date <= ?) and
-- PendingItemsQueriesJdbc.findUnrecordedBookings (status IN (...) AND lesson_date BETWEEN).
CREATE INDEX booking_status_date_ix ON booking (status, lesson_date);
