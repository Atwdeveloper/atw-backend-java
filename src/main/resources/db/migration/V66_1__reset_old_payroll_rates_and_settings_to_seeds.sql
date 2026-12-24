-- Payroll redesign: a deploy fix (24 Dec 2026). Version 66.1 runs on a database still at V66, before V67 to V80.
--
-- Why: V70 stops while an ACTIVE statutory payroll_rate row differs from the Statutory screen, and it copies every
-- other payroll_rate row into the new Payroll Settings without checking it. On Azure dev, testers had added rows on
-- the old Payroll Rates screen: one of them (Employee PF 20% from 13-Dec-2026) stopped the deploy of PR #38, and any
-- others would have been copied into Payroll Settings unchecked. The owner confirmed on 24 Dec 2026 that Azure dev
-- holds only test data, which may be deleted or renewed.
--
-- What: payroll_rate and the old one-key payroll_setting go back to exactly what the migrations seeded before this
-- step (V49, V53, V56 and V57; V69 adds two more seed rates after it): every row the old admin API added is deleted,
-- and every seed row is ACTIVE again. A seed row is one a migration inserted: created_by 'system', effective from
-- 01-Jan-2026. A row added through the old API carries the admin's id (the JWT subject, a UUID) in created_by, which
-- never changes (BaseEntity maps it updatable = false), and the old API never edited a row's value or date, only its
-- status. So V67 to V80 see the same rows as on a fresh database, and the new Payroll Settings start from the
-- documented starting values.
--
-- Safe elsewhere: on a fresh database it changes nothing (only seed rows, all ACTIVE). It acts only while
-- payroll_rate exists, so it can never touch the new Payroll Settings (V70 drops payroll_rate and reshapes
-- payroll_setting in the same step). The notices list every row it deletes or makes ACTIVE again, in the deploy log.
-- Its version sorts below V67, so a database that already ran V67 or later (only local ones) refuses to start until
-- it is recreated (HANDOVER.md section 6).
DO $$
DECLARE
    deleted_rates        TEXT;
    reactivated_rates    TEXT;
    deleted_settings     TEXT;
    reactivated_settings TEXT;
BEGIN
    IF to_regclass('payroll_rate') IS NULL THEN
        RAISE NOTICE 'V66.1: payroll_rate is already gone (V70 ran), so there is nothing to reset';
        RETURN;
    END IF;

    -- 1. Old payroll rates: delete what the admin API added, then make every seed row ACTIVE again. The delete goes
    --    first, so a seed row can take back its (rate_type, effective_from) slot in the ACTIVE-only unique index.
    WITH deleted AS (
        DELETE FROM payroll_rate
         WHERE created_by IS DISTINCT FROM 'system' OR effective_from <> DATE '2026-01-01'
        RETURNING rate_type, rate_value, effective_from, status)
    SELECT string_agg(rate_type || ' ' || rate_value || ' from ' || effective_from || ' (' || status || ')', '; '
                      ORDER BY rate_type, effective_from)
      INTO deleted_rates
      FROM deleted;

    WITH reactivated AS (
        UPDATE payroll_rate
           SET status = 'ACTIVE', updated_at = now(), updated_by = 'system', version = version + 1
         WHERE status <> 'ACTIVE'
        RETURNING rate_type)
    SELECT string_agg(rate_type, ', ' ORDER BY rate_type)
      INTO reactivated_rates
      FROM reactivated;

    -- 2. The old payroll_setting (one key, GROSS_PAY_CAP_ENFORCEMENT, seeded WARN): the same two steps.
    WITH deleted AS (
        DELETE FROM payroll_setting
         WHERE created_by IS DISTINCT FROM 'system' OR effective_from <> DATE '2026-01-01'
        RETURNING setting_key, setting_value, effective_from, status)
    SELECT string_agg(setting_key || ' ' || setting_value || ' from ' || effective_from || ' (' || status || ')', '; '
                      ORDER BY setting_key, effective_from)
      INTO deleted_settings
      FROM deleted;

    WITH reactivated AS (
        UPDATE payroll_setting
           SET status = 'ACTIVE', updated_at = now(), updated_by = 'system', version = version + 1
         WHERE status <> 'ACTIVE'
        RETURNING setting_key)
    SELECT string_agg(setting_key, ', ' ORDER BY setting_key)
      INTO reactivated_settings
      FROM reactivated;

    RAISE NOTICE 'V66.1: payroll_rate rows deleted: %', COALESCE(deleted_rates, 'none');
    RAISE NOTICE 'V66.1: payroll_rate seed rows made ACTIVE again: %', COALESCE(reactivated_rates, 'none');
    RAISE NOTICE 'V66.1: payroll_setting rows deleted: %', COALESCE(deleted_settings, 'none');
    RAISE NOTICE 'V66.1: payroll_setting seed rows made ACTIVE again: %', COALESCE(reactivated_settings, 'none');
END $$;
