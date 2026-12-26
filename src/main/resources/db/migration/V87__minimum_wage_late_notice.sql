-- =================================================================================================================
-- V87: the minimum wage takes future dates only, plus a late government notice (payroll redesign step 2d; plan §18
-- AS-34, approved 25 Dec 2026).
--
-- Why
--   Until now a minimum wage could be saved for any date, and any row could be switched off or back on, so the floor
--   of a day already worked out could change afterwards. From step 2d a new rate starts tomorrow or later. A date that
--   has already started is saved only as a late government notice, by a Super Admin, with a reason: the same path as
--   the statutory one (V68). A late notice for a date that already has an ACTIVE rate replaces it: the old row is
--   switched off and the new row names it. Credits already made keep the minimum wage they were worked out with, and
--   staff settle them by hand (no automatic minimum-wage arrears yet).
--
-- What this does
--   1. minimum_wage_rate.late_notice: TRUE for a rate saved as a late government notice, FALSE for every other row.
--   2. minimum_wage_rate.reason: why the rate was saved, e.g. the government notification's number and date. Optional
--      for a future rate, required for a late notice, never blank.
--   3. minimum_wage_rate.replaces_rate_id: the row a late notice replaced (same state, skill category and date); set
--      on a late notice only. The foreign key keeps the default NO ACTION, which is checked at the end of each
--      statement, so one DELETE of a late notice together with the row it replaced works (test clean-ups). No index on
--      it: the table holds a few rows per state and skill category, so the check on a delete reads it quickly.
--
-- No data changes: every existing row gets late_notice FALSE, no reason and no replaced row, which pass the new CHECKs.
-- No CHECK on status is added: the rows already deployed are left exactly as they are.
--
-- Deploy and rollback: only a column with a default, two nullable columns, a foreign key and CHECKs are added. The
-- previous app version, still serving while the new one starts, doesn't map the new columns: its inserts take the
-- defaults (FALSE, no reason, no replaced row), which pass the CHECKs. An image from before V87 ignores the new columns,
-- and reads a late notice as an ordinary rate from its date.
--
-- Every statement runs inside Flyway's one transaction (nothing here needs to run outside one).
-- =================================================================================================================

ALTER TABLE minimum_wage_rate
    ADD COLUMN late_notice      BOOLEAN      NOT NULL DEFAULT FALSE,
    ADD COLUMN reason           VARCHAR(500),
    -- Default NO ACTION (checked at statement end), so one DELETE of a pair works in test clean-ups.
    ADD COLUMN replaces_rate_id UUID         REFERENCES minimum_wage_rate (id);

ALTER TABLE minimum_wage_rate
    -- A reason, when there is one, says something.
    ADD CONSTRAINT chk_minimum_wage_rate_reason_not_blank CHECK (reason IS NULL OR btrim(reason) <> ''),
    -- A late government notice always says why it was saved after its date.
    ADD CONSTRAINT chk_minimum_wage_rate_late_notice_reason CHECK (NOT late_notice OR reason IS NOT NULL),
    -- Only a late notice replaces another row; a future rate never does (a future row is switched off first).
    ADD CONSTRAINT chk_minimum_wage_rate_replaces_late CHECK (replaces_rate_id IS NULL OR late_notice);

COMMENT ON COLUMN minimum_wage_rate.late_notice IS
    'TRUE when the rate was saved as a late government notice: by a Super Admin, with a reason, for a date that had '
    'already started. FALSE for every other rate, which starts after the day it was saved.';
COMMENT ON COLUMN minimum_wage_rate.reason IS
    'Why the rate was saved, for example the government notification''s number and date. Optional for a future rate, '
    'required for a late government notice, never blank.';
COMMENT ON COLUMN minimum_wage_rate.replaces_rate_id IS
    'The rate this late government notice replaced: the ACTIVE row of the same state, skill category and date, '
    'switched off when the notice was saved. Empty on every other row.';
