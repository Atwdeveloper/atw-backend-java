-- =================================================================================================================
-- V79: credits on events, the credited-day lock and late approvals paid in the next open month (payroll redesign step
-- 1h-3; plan §18 AJ-10, AJ-16, AJ-17, AL-4, AL-9).
--
-- Three independent changes:
--   1. payroll_credit.payroll_month: the month a credit is paid in. credit_date stays the day worked: it picks the
--      rates, minimum wage and settings, and it is part of the "one credit per assignment, day and type" key. The
--      payroll month is the work month, unless the company's work month was already fully closed when the credit was
--      made (or released from HELD); then it is the first later month that isn't fully closed (AJ-17). The pay slip,
--      salary sheet, ECR/ESIC file, month close and the monthly running totals (the PF wage ceiling, AL-9) go by the
--      payroll month. The earning calendar stays by work date.
--   2. attendance_pay_progress: how far each assignment's pay is settled. Days are now credited one at a time as they
--      become final (an event per day), so the newest credit date no longer says how far the days are done; this
--      mark replaces it as the point where the close-out and the payroll walk resume.
--   3. The credited-day lock (AJ-16): a check that no request other than overtime or week-off work is pending on a day
--      that already has a credit (nobody could ever decide it). None is expected; if one is found, re-seed.
--
-- Existing credits (local and Azure dev data) get their work month as payroll month. A credit made OPEN in an already
-- fully closed month before this change (plan §18 AI-24) stays in that month; re-seed to clear it.
-- No change to event_publication: V3__notification.sql already has the Spring Modulith 2.1 schema.
-- =================================================================================================================

-- ---------------------------------------------------------------------------------------------------------------
-- 1. The month a credit is paid in
-- ---------------------------------------------------------------------------------------------------------------
ALTER TABLE payroll_credit ADD COLUMN payroll_month DATE;

-- ::timestamp picks the time-zone-free (immutable) date_trunc, so the result never depends on the session time zone.
UPDATE payroll_credit SET payroll_month = date_trunc('month', credit_date::timestamp)::date;

ALTER TABLE payroll_credit
    ALTER COLUMN payroll_month SET NOT NULL,
    -- Always the 1st of its month, like payroll_month_close.period_month and payroll_running_total.period_month.
    ADD CONSTRAINT chk_payroll_credit_payroll_month_is_month_start CHECK (EXTRACT(DAY FROM payroll_month) = 1),
    -- A day is never paid in a month before the one it was worked in.
    ADD CONSTRAINT chk_payroll_credit_payroll_month_not_before_work_month
        CHECK (payroll_month >= date_trunc('month', credit_date::timestamp)::date);

-- Pay slip: one worker's credits of one payroll month, oldest work date first.
CREATE INDEX idx_payroll_credit_worker_payroll_month ON payroll_credit (worker_id, payroll_month, credit_date);

-- Month close, salary sheet and ECR/ESIC file: one company's credits of one payroll month.
CREATE INDEX idx_payroll_credit_company_payroll_month ON payroll_credit (company_id, payroll_month);

-- Kept: idx_payroll_credit_worker_date now serves the earning calendar, by work date (its V58 comment about the PF-cap
-- query is out of date); idx_payroll_credit_company_date the admin credit list (company, newest work date first);
-- uq_payroll_credit_app_date_type is unchanged and also answers "does this assignment have a credit on this date?"
-- (the credited-day lock, section 3). payroll_running_total is unchanged: its period_month now means the payroll
-- month. payroll_month_close is unchanged.

-- ---------------------------------------------------------------------------------------------------------------
-- 2. How far each assignment's pay is settled (plan §18 AJ-10, AL-4)
--    settled_through: every employed day up to and including it is settled - credited in full (the day credit and
--    every extra), or a day that pays nothing (an absence, leave, a non-Salary week-off, an ended assignment's missed
--    day). The mark never passes a row-less working day of an active assignment. The payroll walk moves it forward;
--    a manual entry on or before it moves it back. No backfill: without a row, the walk and the close-out start at
--    day 1, as before. ON DELETE CASCADE: it is derived progress, not financial history. The audit columns are
--    BaseEntity's.
-- ---------------------------------------------------------------------------------------------------------------
CREATE TABLE attendance_pay_progress (
    id                     UUID          PRIMARY KEY,
    vacancy_application_id UUID          NOT NULL REFERENCES vacancy_application (id) ON DELETE CASCADE,
    settled_through        DATE          NOT NULL,
    created_at             TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at             TIMESTAMPTZ   NOT NULL DEFAULT now(),
    created_by             VARCHAR(100)  DEFAULT 'system',
    updated_by             VARCHAR(100),
    version                BIGINT        NOT NULL DEFAULT 0,
    -- One mark per assignment. Its index serves the lookup by assignment and the upsert's ON CONFLICT; no other index
    -- is needed.
    CONSTRAINT uq_attendance_pay_progress_vacancy_application UNIQUE (vacancy_application_id)
);

-- ---------------------------------------------------------------------------------------------------------------
-- 3. The credited-day lock (plan §18 AJ-16, AP-6). A day is credited when it has any credit (any type, any status,
--    HELD and FORFEITED included), and on a credited day only overtime and week-off work can still be decided. Any
--    other request pending on one was opened by an edit made after the credit (the day entered again, its units
--    recorded again), which only the code of steps 1f to 1h-2 allowed, and could never be decided now. None is
--    expected: V74's clean start removed every credit, so a database only has one if that code ran on it after V74.
--    It can't be repaired here: the edit wrote facts the credit wasn't paid from. Cancelling the request would leave
--    unapproved times in force (their overtime or week-off work would then be paid), and a units request replaced the
--    decision the credit was paid from. So this only checks, and stops the migration if one is found: re-seed that
--    database (its dev data may be wiped).
-- ---------------------------------------------------------------------------------------------------------------
DO $$
BEGIN
    IF EXISTS (SELECT 1
               FROM attendance_approval ap
                        JOIN attendance a ON a.id = ap.attendance_id
               WHERE ap.status = 'PENDING'
                 AND ap.subject NOT IN ('OVERTIME', 'WEEK_OFF_WORK')
                 AND EXISTS (SELECT 1
                             FROM payroll_credit c
                             WHERE c.vacancy_application_id = a.vacancy_application_id
                               AND c.credit_date = a.attendance_date)) THEN
        RAISE EXCEPTION 'V79: an attendance request is pending on a day that already has a payroll credit, so it can never be decided (plan §18 AP-6). Re-seed this database.';
    END IF;
END $$;
