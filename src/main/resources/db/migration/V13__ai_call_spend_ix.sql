-- V13: partial index on ai_call (created_at). No new table, so no new GRANT.
-- It serves the global monthly spend (AiCallJpaRepository.sumCost): only rows that called the provider (model IS NOT NULL)
-- have a cost, and the REJECTED_QUOTA rows, which keep growing, stay out of the index.
CREATE INDEX ai_call_provider_created_ix ON ai_call (created_at) WHERE model IS NOT NULL;
