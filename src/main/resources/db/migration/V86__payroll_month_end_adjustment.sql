-- =================================================================================================================
-- V86: the Fixed-mode month-end adjustment credit (payroll redesign step 2b; plan §18 AU).
--
-- Why
--   In Fixed Month days mode an unpaid absence must cost salary ÷ N, but every Salary day credit is worked out on the
--   calendar days, so it costs salary ÷ days in month. Step 2b posts the difference once per Salary assignment and work
--   month as a credit of its own, MONTH_END_ADJUSTMENT, with one earning line of the kind V74 already allowed
--   (MONTH_END_ADJUSTMENT). A saved credit is never edited (TRD TR-PAY-01), so when a later change (a correction, an
--   EL draw, a late day) moves the month's figure, a new adjustment row carries only the difference. Calendar mode (the
--   default) never writes one.
--
-- What this does
--   1. payroll_credit.credit_type: the new type MONTH_END_ADJUSTMENT (20 characters: fits VARCHAR(20), V58).
--   2. A month-end adjustment may be negative, like a correction (an absence costs more at ÷ N than at ÷ days in
--      month), so the two CHECKs V83 re-created for corrections leave it out too (same names).
--   3. Its interim shape: Salary only, no attendance row (a month line, not a day), never zero, and wallet money only:
--      no statutory, fund, deduction or minimum-wage top-up until the CA confirms how statutory treats it.
--   4. adjustment_seq: the adjustment's number within its assignment and work month (1, 2, ...), set on an adjustment
--      and only there. Unique per (assignment, work month, number), it is the database's stop against posting the
--      same difference twice (two writers that missed each other would pick the same next number).
--   5. Several adjustment rows of one month share its date (the window's last day), so the type is left out of the
--      original credit's key (assignment, day, type), as V83 did for corrections; the same name is kept.
--   6. The adjustment's earning line: no component, inside the pay rate (Pay Rate Breakup), not extra pay, to the
--      wallet, never zero; exactly one per credit (the existing unique line key can't hold that: its component is
--      NULL, and NULLs never collide).
--
-- No data changes: no row can have the new type, number or line yet (nothing ever wrote a MONTH_END_ADJUSTMENT
-- earning line), and every existing row passes the new CHECKs. Left as they are: V83's
-- chk_payroll_credit_statutory_totals_non_negative and chk_payroll_credit_min_wage_top_up_non_negative (they exempt
-- corrections only; an adjustment's values are 0, which step 3 requires).
--
-- Deploy and rollback: only a type, CHECKs, a nullable column and unique indexes are added or widened. The previous
-- app version, still serving while the new one starts, never writes an adjustment and doesn't read the new column, so
-- nothing it does fails while the revisions switch over. Rolling back to an image from before V86 is safe only until
-- the new version posts its first adjustment: the old image's CreditType doesn't know MONTH_END_ADJUSTMENT, so whatever
-- loads such a row fails (for example the credits list, the pay slip, the earning calendar, and the walk's day reads
-- on an adjustment's date). After that, roll forward instead, or restore the database from before V86; never delete
-- posted adjustments to make a rollback work (they are money history).
--
-- Every statement runs inside Flyway's one transaction (no CREATE INDEX CONCURRENTLY or anything else that can't).
-- =================================================================================================================

-- 1. The new credit type (20 characters: fits VARCHAR(20), V58).
ALTER TABLE payroll_credit DROP CONSTRAINT chk_payroll_credit_credit_type;
ALTER TABLE payroll_credit ADD CONSTRAINT chk_payroll_credit_credit_type
    CHECK (credit_type IN ('DAY', 'SALARY_DAY', 'OVERTIME', 'WEEK_OFF_WORK', 'FESTIVAL_WORK', 'CORRECTION',
                           'MONTH_END_ADJUSTMENT'));

-- 2. Only a correction or an adjustment may be negative (same names, re-created; V83).
ALTER TABLE payroll_credit
    DROP CONSTRAINT chk_payroll_credit_gross_amount_non_negative,
    DROP CONSTRAINT chk_payroll_credit_fund_total_range;
ALTER TABLE payroll_credit
    ADD CONSTRAINT chk_payroll_credit_gross_amount_non_negative
        CHECK (credit_type IN ('CORRECTION', 'MONTH_END_ADJUSTMENT') OR gross_amount >= 0),
    ADD CONSTRAINT chk_payroll_credit_fund_total_range
        CHECK (credit_type IN ('CORRECTION', 'MONTH_END_ADJUSTMENT')
               OR (fund_total >= 0 AND fund_total <= gross_amount));

-- 3. The interim shape: Salary only, no day row, never zero, wallet money only.
ALTER TABLE payroll_credit ADD CONSTRAINT chk_payroll_credit_month_end_adjustment_shape
    CHECK (credit_type <> 'MONTH_END_ADJUSTMENT' OR (
        vacancy_type = 'SALARY' AND attendance_id IS NULL AND gross_amount <> 0
        AND worker_statutory_total = 0 AND company_statutory_total = 0 AND fund_total = 0
        AND total_deductions_applied = 0 AND min_wage_top_up = 0 AND NOT below_minimum_wage));

-- 4. The database stop against a double post: a number per assignment and work month.
ALTER TABLE payroll_credit ADD COLUMN adjustment_seq INTEGER;
ALTER TABLE payroll_credit ADD CONSTRAINT chk_payroll_credit_adjustment_seq
    CHECK ((credit_type = 'MONTH_END_ADJUSTMENT') = (adjustment_seq IS NOT NULL)
           AND (adjustment_seq IS NULL OR adjustment_seq >= 1));
CREATE UNIQUE INDEX uq_payroll_credit_adjustment_seq
    ON payroll_credit (vacancy_application_id, (date_trunc('month', credit_date::timestamp)::date), adjustment_seq)
    WHERE credit_type = 'MONTH_END_ADJUSTMENT';

-- 5. Several adjustment rows may share a date: leave the type out of the original-credit key (as V83 did for
--    corrections; same name kept).
DROP INDEX uq_payroll_credit_app_date_type;
CREATE UNIQUE INDEX uq_payroll_credit_app_date_type ON payroll_credit (vacancy_application_id, credit_date, credit_type)
    WHERE credit_type NOT IN ('CORRECTION', 'MONTH_END_ADJUSTMENT');

-- 6. The adjustment line: no component, inside the pay rate, wallet, never zero; exactly one per credit.
ALTER TABLE payroll_credit_earning ADD CONSTRAINT chk_payroll_credit_earning_adjustment_shape
    CHECK (line_kind <> 'MONTH_END_ADJUSTMENT' OR (pay_component_id IS NULL AND section = 'PAY_RATE_BREAKUP'
           AND inside_pay_rate AND NOT extra_pay_part AND goes_to = 'WALLET' AND amount <> 0));
CREATE UNIQUE INDEX uq_payroll_credit_earning_one_adjustment ON payroll_credit_earning (payroll_credit_id)
    WHERE line_kind = 'MONTH_END_ADJUSTMENT';
