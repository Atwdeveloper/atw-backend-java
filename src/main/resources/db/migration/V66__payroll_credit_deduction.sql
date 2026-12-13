-- V66__payroll_credit_deduction.sql
-- The per-credit breakdown of WHICH worker_deduction(s) actually contributed to one payroll_credit's own
-- total_deductions_applied - previously only the aggregate capped total was stored, with no record of which
-- deduction(s) made it up. This mattered for two confirmed reasons:
--   1. An admin/worker asking "why was X deducted on this exact day, for this exact vacancy" had no answer
--      beyond the lump total - the credit row already carries vacancy_application_id + credit_date, but
--      nothing connected it back to a specific worker_deduction.
--   2. PayrollReportService.earningCalendar's own "each deduction with reason" (Sec 9.4) column was built by
--      RE-DERIVING "what's currently active" for that worker+company+date (DeductionLookupService.
--      activeDeductionsFor) rather than reading what was actually applied historically - which silently goes
--      EMPTY for a day that consumed a ONE_TIME deduction, the moment that deduction's own applied_at gets
--      set (findActiveForCredit excludes it from then on), even though the money genuinely left that day's
--      pay. This table is the authoritative, point-in-time snapshot that fixes both - see
--      PayrollCreditDeduction.java's own class Javadoc.
--
-- Deliberately does NOT change worker_deduction.vacancy_application_id's own existing "audit/display only,
-- never scoping" semantics (V55) - that is a documented, intentional choice (a deduction follows a worker
-- across vacancies at the same company, e.g. a loan recovery that must keep collecting even after the
-- worker moves to a different gig for the same company) and stays exactly as-is.
--
-- amount: the ACTUAL rupee amount this one deduction contributed to THIS one credit - not the deduction's
-- own nominal amount - since the minimum-wage/50%-of-wages wall (Sec 9.1 step 3) can proportionally cap
-- several simultaneous deductions down from what was individually requested; PayrollCreditService allocates
-- the capped total across lines so they always sum exactly to that credit's own total_deductions_applied.
--
-- payroll_credit_id: ON DELETE CASCADE - a breakdown line has no meaning once its own parent credit is gone;
-- payroll_credit rows are never hard-deleted in practice (financial history), so this should not actually fire.
-- worker_deduction_id: ON DELETE RESTRICT - mirrors payroll_anomaly's own "financial-adjacent history must
-- never be silently orphaned" precedent (V58); worker_deduction rows are never hard-deleted either.
CREATE TABLE payroll_credit_deduction (
    id                   UUID           PRIMARY KEY,
    payroll_credit_id    UUID           NOT NULL REFERENCES payroll_credit (id) ON DELETE CASCADE,
    worker_deduction_id  UUID           NOT NULL REFERENCES worker_deduction (id) ON DELETE RESTRICT,
    amount               NUMERIC(14, 6) NOT NULL,
    created_at           TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at           TIMESTAMPTZ    NOT NULL DEFAULT now(),
    created_by           VARCHAR(100)   DEFAULT 'system',
    updated_by           VARCHAR(100),
    version              BIGINT         NOT NULL DEFAULT 0,

    CONSTRAINT chk_payroll_credit_deduction_amount_non_negative CHECK (amount >= 0),
    -- At most one breakdown line per (credit, deduction) - PayrollCreditService looks up and applies a given
    -- deduction at most once per credit (exactly one activeDeductionsFor call per DAY/WEEK_OFF_WORK/TRIAL
    -- credit, never for OVERTIME).
    CONSTRAINT uq_payroll_credit_deduction_credit_deduction UNIQUE (payroll_credit_id, worker_deduction_id)
);

-- The hot-path read: every breakdown line for one credit (single-credit detail view) or a batch of credits
-- (earning calendar, one month at a time) - leading column payroll_credit_id covers both.
CREATE INDEX idx_payroll_credit_deduction_credit ON payroll_credit_deduction (payroll_credit_id);
