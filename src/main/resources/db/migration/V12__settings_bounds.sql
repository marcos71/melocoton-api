-- Iteration 7 (settings, DI-196): the database bounds match the domain ranges.
-- No GRANT is needed: this migration changes constraints, not tables.

ALTER TABLE settings DROP CONSTRAINT settings_absence_max_age_months_check;
ALTER TABLE settings ADD CONSTRAINT settings_absence_max_age_months_check
    CHECK (absence_max_age_months BETWEEN 1 AND 12);

ALTER TABLE settings DROP CONSTRAINT settings_counter_proposal_ttl_hours_check;
ALTER TABLE settings ADD CONSTRAINT settings_counter_proposal_ttl_hours_check
    CHECK (counter_proposal_ttl_hours BETWEEN 1 AND 168);

ALTER TABLE settings DROP CONSTRAINT settings_makeup_horizon_days_check;
ALTER TABLE settings ADD CONSTRAINT settings_makeup_horizon_days_check
    CHECK (makeup_horizon_days BETWEEN 1 AND 180);
