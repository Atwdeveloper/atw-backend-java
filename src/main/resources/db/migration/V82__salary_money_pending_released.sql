-- =================================================================================================================
-- V82: Salary money Pending / Released (payroll redesign step 1i; plan §18 AJ-19 to AJ-21 and AR-1 to AR-27).
--
-- What this does
--   1. payroll_credit.status becomes the credit's money state: HELD (an unpaid trial not decided yet), PENDING (Salary
--      pay waiting for its month's release or the worker's exit), RELEASED (officially credited; the future wallet
--      reads these) or FORFEITED. OPEN, EARNINGS_CLOSED and PENDING_WALLET_CREDIT go: a month's stage lives only on
--      payroll_month_close. New: vacancy_type (the vacancy type the credit was paid under, AJ-19's key), released_at
--      and release_kind (AT_ONCE: Daily, Hourly, Piece Rate; MONTH_RELEASE: with its payroll month; EXIT: at the
--      worker's exit). payroll_month_close_id goes: a credit's company and payroll month already name its month's
--      close row (uq_payroll_month_close_company_period, V57).
--   2. payroll_month_close records who released (closed the earnings of) the month and who fully closed it. NULL on a
--      step that happened = the system (the V78 convention); rows closed before V82 show the system.
--   3. payroll_exit_release: one row per Salary assignment whose worker has left (AJ-21): ENDED (every credit it has
--      or gets is released) or VACANCY_END_DATE (credits for days up to released_through). Read and written only
--      under payroll's per-assignment advisory lock (PayrollCreditRepository#lockAssignment).
--   4. Indexes: (payroll_month, company_id) replaces (company_id, payroll_month); a partial index finds the PENDING
--      credits.
--   5. The label of the permission payroll.close_month (its code, grants and checks are unchanged).
--
-- Existing rows (local and Azure dev test data) are mapped by step 1i's start rule, not deleted (plan §18 AR-18). The
-- new CHECKs are added after the mapping, so a row that breaks a rule fails the whole migration (and, with
-- spring.flyway.group=true, every migration pending with it): nothing is half applied.
--
-- DESTRUCTIVE (approved by the developer on 24 Dec 2026): drops payroll_credit.payroll_month_close_id
-- and its foreign key (derivable: company + payroll month), the status default 'OPEN', chk_payroll_credit_status
-- (re-created with the new values) and idx_payroll_credit_company_payroll_month (replaced by the reversed index).
--
-- Deploy and rollback: the previous app version, still serving while the new one starts, can't read the new status
-- values and still writes payroll_month_close_id, so its payroll credit reads and writes fail until the new revision
-- takes the traffic (a day credit that fails then is retried later by the background jobs). A rollback to an image from
-- before V82 needs a database restore or a re-seed.
--
-- Every statement runs inside Flyway's one transaction (no CREATE INDEX CONCURRENTLY or anything else that can't).
-- =================================================================================================================

-- ---------------------------------------------------------------------------------------------------------------
-- 1. New credit columns; the vacancy type every existing credit was paid under
-- ---------------------------------------------------------------------------------------------------------------
ALTER TABLE payroll_credit
    ADD COLUMN vacancy_type VARCHAR(20),
    ADD COLUMN released_at  TIMESTAMPTZ,
    ADD COLUMN release_kind VARCHAR(20);

-- The credit writer stores the type attendance sends (PayrollIngestionRequest.vacancyType), which is the vacancy's own
-- type: Tier 1, fixed from publish on. So the vacancy's type is what each existing credit was written with.
UPDATE payroll_credit c
SET vacancy_type = v.vacancy_type
FROM vacancy_application a
JOIN vacancy v ON v.id = a.vacancy_id
WHERE a.id = c.vacancy_application_id;

-- Every credit has an assignment and every assignment a vacancy (NOT NULL foreign keys), so none is left empty.
ALTER TABLE payroll_credit ALTER COLUMN vacancy_type SET NOT NULL;

-- ---------------------------------------------------------------------------------------------------------------
-- 2. Old statuses mapped onto the money state (plan §18 AR-3, AR-18):
--    - HELD and FORFEITED stay as they are.
--    - Any other Daily, Hourly or Piece Rate credit: RELEASED / AT_ONCE, released when it was made.
--    - A Salary credit already moved by a close (EARNINGS_CLOSED, PENDING_WALLET_CREDIT), or paid in a month whose
--      earnings are closed: RELEASED / MONTH_RELEASE, released at the later of its creation and that close (test data:
--      approximate when the close row is missing).
--    - Any other Salary credit: PENDING (no release time or kind).
-- ---------------------------------------------------------------------------------------------------------------
ALTER TABLE payroll_credit DROP CONSTRAINT chk_payroll_credit_status;
-- No default: the application always sets the money state (a credit can start HELD, PENDING or RELEASED).
ALTER TABLE payroll_credit ALTER COLUMN status DROP DEFAULT;

UPDATE payroll_credit c
SET status       = CASE WHEN m.salary AND NOT m.month_released THEN 'PENDING' ELSE 'RELEASED' END,
    release_kind = CASE WHEN NOT m.salary THEN 'AT_ONCE'
                        WHEN m.month_released THEN 'MONTH_RELEASE' END,
    released_at  = CASE WHEN NOT m.salary THEN c.created_at
                        WHEN m.month_released
                            THEN GREATEST(c.created_at, COALESCE(m.earnings_closed_at, c.created_at)) END,
    updated_at   = now(),
    updated_by   = 'system',
    version      = c.version + 1
FROM (
    SELECT c2.id,
           c2.vacancy_type = 'SALARY' AS salary,
           (c2.status IN ('EARNINGS_CLOSED', 'PENDING_WALLET_CREDIT')
               OR COALESCE(mc.state, 'OPEN') <> 'OPEN') AS month_released,
           mc.earnings_closed_at
    FROM payroll_credit c2
    LEFT JOIN payroll_month_close mc
           ON mc.company_id = c2.company_id AND mc.period_month = c2.payroll_month
    WHERE c2.status IN ('OPEN', 'EARNINGS_CLOSED', 'PENDING_WALLET_CREDIT')
) m
WHERE m.id = c.id;

-- Its foreign key (payroll_credit_payroll_month_close_id_fkey, V58) goes with the column.
ALTER TABLE payroll_credit DROP COLUMN payroll_month_close_id;

-- ---------------------------------------------------------------------------------------------------------------
-- 3. Release at exit (plan §18 AJ-21, AR-10, AR-11): one marker per Salary assignment whose worker has left
-- ---------------------------------------------------------------------------------------------------------------
CREATE TABLE payroll_exit_release (
    id                     UUID          PRIMARY KEY,
    -- ON DELETE CASCADE, like attendance_pay_progress (V79): the marker is state derived from the assignment (its
    -- ending, or its vacancy's end date), not money history - that stays on the credits (release_kind EXIT,
    -- released_at), whose own RESTRICT foreign key keeps an assignment that has credits from being deleted at all.
    vacancy_application_id UUID          NOT NULL REFERENCES vacancy_application (id) ON DELETE CASCADE,
    exit_kind              VARCHAR(20)   NOT NULL,
    -- ENDED: NULL (every day). VACANCY_END_DATE: the vacancy end date walked through; only ever moved later (an
    -- extension's added days wait for their month's release again until the new end date passes).
    released_through       DATE,
    created_at             TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at             TIMESTAMPTZ   NOT NULL DEFAULT now(),
    created_by             VARCHAR(100)  DEFAULT 'system',
    updated_by             VARCHAR(100),
    version                BIGINT        NOT NULL DEFAULT 0,
    -- One marker per assignment; its index serves the lookup by assignment (no other index needed).
    CONSTRAINT uq_payroll_exit_release_vacancy_application UNIQUE (vacancy_application_id),
    CONSTRAINT chk_payroll_exit_release_kind CHECK (exit_kind IN ('ENDED', 'VACANCY_END_DATE')),
    CONSTRAINT chk_payroll_exit_release_through CHECK ((exit_kind = 'ENDED') = (released_through IS NULL))
);

-- Salary assignments whose worker has already left: ended, or the vacancy's end date is before today (IST). An
-- accepted assignment stays ACCEPTED after it ends (assignment_ended_at says it ended, V52).
INSERT INTO payroll_exit_release (id, vacancy_application_id, exit_kind, released_through,
                                  created_at, updated_at, created_by, version)
SELECT gen_random_uuid(), a.id,
       CASE WHEN a.assignment_ended_at IS NOT NULL THEN 'ENDED' ELSE 'VACANCY_END_DATE' END,
       CASE WHEN a.assignment_ended_at IS NOT NULL THEN NULL ELSE v.end_date END,
       now(), now(), 'system', 0
FROM vacancy_application a
JOIN vacancy v ON v.id = a.vacancy_id
WHERE a.status = 'ACCEPTED'
  AND v.vacancy_type = 'SALARY'
  AND (a.assignment_ended_at IS NOT NULL OR v.end_date < (now() AT TIME ZONE 'Asia/Kolkata')::date);

-- Their covered Pending credits are released at the exit (they stay in their payroll months).
UPDATE payroll_credit c
SET status       = 'RELEASED',
    release_kind = 'EXIT',
    released_at  = now(),
    updated_at   = now(),
    updated_by   = 'system',
    version      = c.version + 1
FROM payroll_exit_release e
WHERE e.vacancy_application_id = c.vacancy_application_id
  AND c.status = 'PENDING'
  AND (e.released_through IS NULL OR c.credit_date <= e.released_through);

-- ---------------------------------------------------------------------------------------------------------------
-- 4. The money-state rules
-- ---------------------------------------------------------------------------------------------------------------
ALTER TABLE payroll_credit
    ADD CONSTRAINT chk_payroll_credit_status
        CHECK (status IN ('HELD', 'PENDING', 'RELEASED', 'FORFEITED')),
    ADD CONSTRAINT chk_payroll_credit_vacancy_type
        CHECK (vacancy_type IN ('SALARY', 'DAILY', 'HOURLY', 'PIECE_RATE')),
    -- A Salary vacancy's day credit is SALARY_DAY; every other type's is DAY (the Extra Pay credits fit every type).
    ADD CONSTRAINT chk_payroll_credit_day_type_fits_vacancy_type
        CHECK (credit_type NOT IN ('DAY', 'SALARY_DAY') OR (credit_type = 'SALARY_DAY') = (vacancy_type = 'SALARY')),
    ADD CONSTRAINT chk_payroll_credit_release_kind
        CHECK (release_kind IS NULL OR release_kind IN ('AT_ONCE', 'MONTH_RELEASE', 'EXIT')),
    -- Released means released at a time and for a reason; no other status carries either.
    ADD CONSTRAINT chk_payroll_credit_release_consistency
        CHECK ((status = 'RELEASED') = (released_at IS NOT NULL)
               AND (status = 'RELEASED') = (release_kind IS NOT NULL)),
    -- Only Salary pay waits (AJ-19) ...
    ADD CONSTRAINT chk_payroll_credit_pending_is_salary CHECK (status <> 'PENDING' OR vacancy_type = 'SALARY'),
    -- ... Daily, Hourly and Piece Rate pay is released at once, Salary pay only with its month or at the exit.
    ADD CONSTRAINT chk_payroll_credit_release_kind_fits_vacancy_type
        CHECK (release_kind IS NULL OR (release_kind = 'AT_ONCE') = (vacancy_type <> 'SALARY'));

-- ---------------------------------------------------------------------------------------------------------------
-- 5. Who released and who fully closed a month (NULL on a closed step = the system; rows closed before V82 show it)
-- ---------------------------------------------------------------------------------------------------------------
ALTER TABLE payroll_month_close
    ADD COLUMN earnings_closed_by_admin_id UUID REFERENCES admin_user (id) ON DELETE SET NULL,
    ADD COLUMN fully_closed_by_admin_id    UUID REFERENCES admin_user (id) ON DELETE SET NULL,
    -- An actor only on a step that happened.
    ADD CONSTRAINT chk_payroll_month_close_closed_by CHECK (
        (earnings_closed_by_admin_id IS NULL OR earnings_closed_at IS NOT NULL)
        AND (fully_closed_by_admin_id IS NULL OR fully_closed_at IS NOT NULL));

-- ---------------------------------------------------------------------------------------------------------------
-- 6. Indexes
-- ---------------------------------------------------------------------------------------------------------------
DROP INDEX idx_payroll_credit_company_payroll_month;

-- One company's credits of one payroll month (salary sheet, ECR/ESIC, a month's release, its totals) and one month's
-- companies (the all-companies release, the nightly release, the month overview).
CREATE INDEX idx_payroll_credit_payroll_month_company ON payroll_credit (payroll_month, company_id);

-- The credits still waiting: the nightly release looks for the months that still hold one, and a release or an exit
-- release updates them. Small: only Salary credits of months not released yet. Its predicate is written word for word
-- ('PENDING' as a literal) by the queries that use it.
CREATE INDEX idx_payroll_credit_pending ON payroll_credit (payroll_month, company_id) WHERE status = 'PENDING';

-- ---------------------------------------------------------------------------------------------------------------
-- 7. The permission's label (its code, grants and checks are unchanged). The table is admin_permission: V4 created
--    it as "permission" and V16 renamed it.
-- ---------------------------------------------------------------------------------------------------------------
UPDATE admin_permission
SET label      = 'Release a company''s month (close its earnings) and fully close it; record challan details',
    updated_at = now(),
    updated_by = 'system'
WHERE code = 'payroll.close_month';
