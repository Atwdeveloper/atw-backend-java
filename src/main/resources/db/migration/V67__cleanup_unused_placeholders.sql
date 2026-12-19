-- V67__cleanup_unused_placeholders.sql
-- Clean-up before the payroll redesign starts (docs/payroll-redesign-plan.md). It removes placeholders that
-- were created early and never used by any code:
--
--   1. vacancy_cancellation + vacancy_cancellation_tier (V45). They were "schema only, no service, no seed
--      data" placeholders for a cancellation-fee design that was never specified. No code reads or writes
--      them. The payroll redesign replaces them with its own Cancellation Compensation tables (plan §4.7
--      and §9.5, Phase 2), with the windows kept in Payroll Settings.
--
--   2. The permission codes vacancy.view_applicants and vacancy.assign_worker (V47). No endpoint ever
--      checked them. V52 replaced them with vacancy_application.view / .assign and asked for this
--      clean-up. Any role grants go with them, because admin_role_permission cascades on delete.
--      vacancy.cancel stays: the redesign's cancel / shorten flow will use it.
--
-- Safety: if either table holds a row, the migration stops with an error instead of deleting data.

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM vacancy_cancellation) OR EXISTS (SELECT 1 FROM vacancy_cancellation_tier) THEN
        RAISE EXCEPTION 'V67: vacancy_cancellation or vacancy_cancellation_tier has rows. They were expected to be empty; check them before dropping.';
    END IF;
END $$;

-- vacancy_cancellation references vacancy_cancellation_tier, so it goes first.
DROP TABLE vacancy_cancellation;
DROP TABLE vacancy_cancellation_tier;

DELETE FROM admin_permission WHERE code IN ('vacancy.view_applicants', 'vacancy.assign_worker');
