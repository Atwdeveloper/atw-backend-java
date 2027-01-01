-- V103: vacancy clean-up after the four-module audit (2 Jan 2027, plan docs/payroll-redesign-plan.md §18 BC-9).
--
-- 1. Drops vacancy_lock_override_log (V45). It was created as "schema only, Phase 2" for a lock-override feature that
--    was never built: no code ever wrote a row, and the payroll redesign's lock break (step 2e, V89) keeps its own
--    records in payroll. The entity and repository are removed in the same change. As approved, the table is
--    dropped only when it is empty: a row means somebody wrote one by hand, so the migration stops instead of
--    losing it (and the deploy fails loudly, with the reason in the log).
-- 2. Drops the leftover DEFAULT 'WORKER_APPLIED' on vacancy_application.source (V52 added it to fill the rows that
--    existed then). Every insert names its source (the entity always sets it; today only ADMIN_ASSIGNED is written),
--    and a default naming a flow that doesn't exist would only hide a forgotten value.
--
-- Nothing else changes. Safe to run on a populated database: no data is rewritten.

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM vacancy_lock_override_log) THEN
        RAISE EXCEPTION 'V103: vacancy_lock_override_log has rows, so it is not dropped (plan 18 BC-9 expected it empty). Look at the rows and decide before running this migration again.';
    END IF;
END $$;

-- Its index (idx_vacancy_lock_override_log_vacancy_id) and foreign keys go with it.
DROP TABLE vacancy_lock_override_log;

ALTER TABLE vacancy_application ALTER COLUMN source DROP DEFAULT;
