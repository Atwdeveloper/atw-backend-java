-- V70__payroll_setting_rework.sql
-- Payroll redesign, step 1c (docs/payroll-redesign-plan.md §4.4, §9.4, §13, §14, §18 G/I/J): ONE dated, typed
-- payroll_setting table replaces both payroll_rate (V49) and the old one-key payroll_setting shape.
--
--   value_number  numbers (hours, %, ₹, days)                        e.g. NORMAL_WORKING_DAY_HOURS = 8
--   value_text    a choice token                                     e.g. GROSS_PAY_CAP_ENFORCEMENT = WARN
--   value_json    a structured value                                 e.g. CANCELLATION_WINDOWS, NIGHT_SHIFT_WINDOW
-- Exactly one of them is filled, except MONTH_DAYS: its mode in value_text (CALENDAR / FIXED) and, for FIXED only,
-- N in value_number. The keys, their types and their limits live in the Java enum PayrollSettingKey (no CHECK lists
-- them, as in every other table here).
--
-- Every change follows the date: a row from an effective date with a reason. Rows are never edited; a FUTURE row
-- can be cancelled (status CANCELLED, kept for the history), which frees its date in the partial unique index.
--
-- The statutory rates (EPF, ESIC, Gratuity and the PF wage ceiling) are NOT copied: since step 1a they live in the
-- statutory tables, and the old engine now reads them there through a thin adapter until step 1f. Step 1 below
-- refuses to run if the two copies disagree anywhere, so dropping payroll_rate can never change anyone's pay.

-- ---------------------------------------------------------------------------------------------------------------
-- 1. Guards.
--    a) Every ACTIVE statutory payroll_rate row must equal the Statutory screen's value in force on the row's date
--       (category on, row on), because from this step the old engine reads the Statutory screen.
--    b) Every payroll_rate key must be one this migration knows, so nothing is silently lost.
-- ---------------------------------------------------------------------------------------------------------------
DO $$
DECLARE
    mismatch TEXT;
    unknown  TEXT;
BEGIN
    WITH mapping (rate_type, code, display_order, ceiling) AS (
        VALUES ('EMPLOYEE_PF_PERCENT',       'EPF',      1, FALSE),
               ('EMPLOYER_EPF_PERCENT',      'EPF',      2, FALSE),
               ('EMPLOYER_EPS_PERCENT',      'EPF',      3, FALSE),
               ('EMPLOYER_EDLI_PERCENT',     'EPF',      4, FALSE),
               ('EMPLOYER_PF_ADMIN_PERCENT', 'EPF',      5, FALSE),
               ('PF_WAGE_CEILING',           'EPF',      1, TRUE),
               ('EMPLOYEE_ESIC_PERCENT',     'ESIC',     1, FALSE),
               ('EMPLOYER_ESIC_PERCENT',     'ESIC',     2, FALSE),
               ('GRATUITY_PERCENT',          'GRATUITY', 1, FALSE)),
    checked AS (
        SELECT r.rate_type, r.effective_from, r.rate_value,
               CASE WHEN ver.category_active AND cr.active
                    THEN CASE WHEN m.ceiling THEN cr.wage_ceiling ELSE cr.rate_percent END END AS statutory_value
          FROM payroll_rate r
          JOIN mapping m ON m.rate_type = r.rate_type
          LEFT JOIN LATERAL (
                SELECT v.id, v.category_active, c.id AS category_id
                  FROM statutory_category c
                  JOIN statutory_category_version v ON v.statutory_category_id = c.id
                 WHERE c.code = m.code AND v.status = 'ACTIVE' AND v.effective_from <= r.effective_from
                 ORDER BY v.effective_from DESC
                 LIMIT 1) ver ON TRUE
          LEFT JOIN statutory_component sc
                 ON sc.statutory_category_id = ver.category_id AND sc.display_order = m.display_order
          LEFT JOIN statutory_component_rate cr
                 ON cr.statutory_category_version_id = ver.id AND cr.statutory_component_id = sc.id
         WHERE r.status = 'ACTIVE')
    SELECT string_agg(rate_type || ' from ' || effective_from || ': payroll_rate ' || rate_value
                      || ', Statutory ' || COALESCE(statutory_value::text, 'none'), '; ')
      INTO mismatch
      FROM checked
     WHERE statutory_value IS NULL OR statutory_value <> rate_value;
    IF mismatch IS NOT NULL THEN
        RAISE EXCEPTION 'V70: the old statutory rates differ from the Statutory screen, so dropping payroll_rate would change pay. Make the Statutory screen match first: %', mismatch;
    END IF;

    SELECT string_agg(DISTINCT rate_type, ', ') INTO unknown
      FROM payroll_rate
     WHERE rate_type NOT IN (
           'EMPLOYEE_PF_PERCENT', 'EMPLOYER_EPF_PERCENT', 'EMPLOYER_EPS_PERCENT', 'EMPLOYER_EDLI_PERCENT',
           'EMPLOYER_PF_ADMIN_PERCENT', 'PF_WAGE_CEILING', 'EMPLOYEE_ESIC_PERCENT', 'EMPLOYER_ESIC_PERCENT',
           'GRATUITY_PERCENT',
           'STATUTORY_MIN_BONUS_PERCENT', 'BONUS_BASE_CEILING', 'GST_PERCENT', 'STANDARD_MONTH_DAYS',
           'NORMAL_WORKING_DAY_HOURS', 'TRIAL_MAX_DAYS_SALARY', 'TRIAL_MAX_HOURS_OTHER', 'AUTO_EXIT_ABSENCE_DAYS',
           'GRACE_PERIOD_DEFAULT_MINUTES', 'GRACE_PERIOD_MIN_MINUTES', 'GRACE_PERIOD_MAX_MINUTES',
           'AUTO_REFILL_MIN_DAYS_REMAINING', 'DEFAULT_BONUS_PERCENT', 'DEFAULT_EL_PERCENT',
           'STATUTORY_MIN_OVERTIME_MULTIPLIER', 'STATUTORY_MIN_EL_DAYS_SALARY');
    IF unknown IS NOT NULL THEN
        RAISE EXCEPTION 'V70: payroll_rate holds keys this migration does not know: %', unknown;
    END IF;
END $$;

-- ---------------------------------------------------------------------------------------------------------------
-- 2. Reshape payroll_setting in place. Its one key (GROSS_PAY_CAP_ENFORCEMENT) keeps its rows: the token moves to
--    value_text. INACTIVE meant "retracted" in the old API; it becomes CANCELLED.
-- ---------------------------------------------------------------------------------------------------------------
ALTER TABLE payroll_setting
    ADD COLUMN value_number NUMERIC(14, 4),
    ADD COLUMN value_text   VARCHAR(40),
    ADD COLUMN value_json   JSONB,
    ADD COLUMN reason       VARCHAR(500);

UPDATE payroll_setting
   SET value_text = setting_value,
       reason     = 'Copied from the old payroll settings (V70)',
       status     = CASE WHEN status = 'ACTIVE' THEN 'ACTIVE' ELSE 'CANCELLED' END;

ALTER TABLE payroll_setting DROP CONSTRAINT chk_payroll_setting_value;
ALTER TABLE payroll_setting DROP COLUMN setting_value;
ALTER TABLE payroll_setting ALTER COLUMN reason SET NOT NULL;

-- ---------------------------------------------------------------------------------------------------------------
-- 3. Copy every non-statutory payroll_rate row (every date and status, so scheduled and retracted rows keep their
--    history). STANDARD_MONTH_DAYS becomes SALARY_MIN_WAGE_CHECK_DAYS ("Salary minimum-wage check: days", §4.4),
--    so it can't be mistaken for the new MONTH_DAYS; every other key keeps its name.
-- ---------------------------------------------------------------------------------------------------------------
INSERT INTO payroll_setting (id, setting_key, value_number, effective_from, status, reason,
                             created_at, updated_at, created_by, updated_by, version)
SELECT gen_random_uuid(),
       CASE r.rate_type WHEN 'STANDARD_MONTH_DAYS' THEN 'SALARY_MIN_WAGE_CHECK_DAYS' ELSE r.rate_type END,
       r.rate_value,
       r.effective_from,
       CASE WHEN r.status = 'ACTIVE' THEN 'ACTIVE' ELSE 'CANCELLED' END,
       'Copied from the old payroll rates (V70)',
       r.created_at, r.updated_at, r.created_by, r.updated_by, 0
  FROM payroll_rate r
 WHERE r.rate_type NOT IN (
       'EMPLOYEE_PF_PERCENT', 'EMPLOYER_EPF_PERCENT', 'EMPLOYER_EPS_PERCENT', 'EMPLOYER_EDLI_PERCENT',
       'EMPLOYER_PF_ADMIN_PERCENT', 'PF_WAGE_CEILING', 'EMPLOYEE_ESIC_PERCENT', 'EMPLOYER_ESIC_PERCENT',
       'GRATUITY_PERCENT');

-- ---------------------------------------------------------------------------------------------------------------
-- 4. The new settings, with plan §4.4's starting values from 01-Jan-2026 (the date every other setting starts).
--    The night window was hardcoded in VacancyService; the rest are new.
-- ---------------------------------------------------------------------------------------------------------------
INSERT INTO payroll_setting (id, setting_key, value_number, value_text, value_json, effective_from, status, reason,
                             created_at, updated_at, created_by, version) VALUES
    (gen_random_uuid(), 'MONTH_DAYS',                       NULL, 'CALENDAR',         NULL,
        DATE '2026-01-01', 'ACTIVE', 'Starting value (plan §4.4)', now(), now(), 'system', 0),
    (gen_random_uuid(), 'NIGHT_SHIFT_WINDOW',               NULL, NULL, '{"start": "22:00", "end": "06:00"}',
        DATE '2026-01-01', 'ACTIVE', 'Starting value (plan §4.4)', now(), now(), 'system', 0),
    (gen_random_uuid(), 'MAX_TOTAL_DEDUCTION_PERCENT',      50.0000, NULL,            NULL,
        DATE '2026-01-01', 'ACTIVE', 'Starting value (plan §4.4)', now(), now(), 'system', 0),
    (gen_random_uuid(), 'MIN_WAGE_WALL',                    NULL, 'ON',               NULL,
        DATE '2026-01-01', 'ACTIVE', 'Starting value (plan §4.4)', now(), now(), 'system', 0),
    (gen_random_uuid(), 'PIECE_RATE_MIN_WAGE_TOP_UP',       NULL, 'OFF',              NULL,
        DATE '2026-01-01', 'ACTIVE', 'Starting value (plan §4.4)', now(), now(), 'system', 0),
    (gen_random_uuid(), 'CANCELLATION_WINDOWS',             NULL, NULL,
        '[{"withinHours": null, "percent": 0}, {"withinHours": 24, "percent": 25}, {"withinHours": 12, "percent": 50}, {"withinHours": 3, "percent": 100}]',
        DATE '2026-01-01', 'ACTIVE', 'Starting value (plan §4.4)', now(), now(), 'system', 0),
    (gen_random_uuid(), 'CANCELLATION_PIECE_RATE_DAY_WAGE', 300.0000, NULL,           NULL,
        DATE '2026-01-01', 'ACTIVE', 'Starting value (plan §4.4, a placeholder the PO sets)', now(), now(), 'system', 0),
    (gen_random_uuid(), 'BONUS_EL_PAYOUT_OTHER',            NULL, 'WITH_EACH_CREDIT', NULL,
        DATE '2026-01-01', 'ACTIVE', 'Starting value (plan §4.4)', now(), now(), 'system', 0),
    (gen_random_uuid(), 'BONUS_EL_PAYOUT_SALARY',           NULL, 'INTO_FUND',        NULL,
        DATE '2026-01-01', 'ACTIVE', 'Starting value (plan §4.4)', now(), now(), 'system', 0);

-- ---------------------------------------------------------------------------------------------------------------
-- 5. Shape rules now that every row is filled.
-- ---------------------------------------------------------------------------------------------------------------
ALTER TABLE payroll_setting
    ADD CONSTRAINT chk_payroll_setting_one_value CHECK (
            (value_json IS NOT NULL AND value_number IS NULL AND value_text IS NULL)
         OR (value_json IS NULL AND num_nonnulls(value_number, value_text) = 1)
         OR (value_json IS NULL AND value_number IS NOT NULL AND value_text IS NOT NULL AND setting_key = 'MONTH_DAYS')),
    ADD CONSTRAINT chk_payroll_setting_reason_not_blank CHECK (btrim(reason) <> '');

-- ---------------------------------------------------------------------------------------------------------------
-- 6. The old rates table and the two old admin APIs' permission codes go (plan §13, §14). Role grants go with the
--    codes (admin_role_permission's foreign key is ON DELETE CASCADE). They are NOT remapped to payroll.setup_view
--    (user decision 2026-12-21: new permissions are never auto-granted); reading Payroll Settings needs
--    payroll.setup_view (V68), and every change is Super Admin only, checked in code.
-- ---------------------------------------------------------------------------------------------------------------
DROP TABLE payroll_rate;

DELETE FROM admin_permission WHERE code IN (
    'payroll_rate.view', 'payroll_rate.create', 'payroll_rate.toggle_status',
    'payroll_setting.view', 'payroll_setting.create', 'payroll_setting.toggle_status');
