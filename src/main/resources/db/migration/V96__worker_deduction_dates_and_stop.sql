-- V96__worker_deduction_dates_and_stop.sql
-- The deduction fix (29 Dec 2026, approved by the owner; plan §18 AX):
--   1. A deduction belongs to ONE vacancy assignment (vacancy_application_id) and payroll takes it only from that
--      assignment's credits. Before, it followed worker + company (the column was display-only): a recurring deduction
--      never stopped and came back on a later assignment at the same company, and with two assignments it was taken
--      from whichever was credited first.
--   2. Dates. deduct_from: a one-time deduction comes out of the first credit dated on or after it; a recurring one is
--      charged on each worked day from it. deduct_until (recurring only, optional): the last day charged; empty = until
--      the worker leaves the vacancy.
--   3. Carry forward. A one-time deduction is taken over as many credits as it needs. What it has taken is always the
--      sum of its payroll_credit_deduction lines on credits that aren't FORFEITED (one source of truth, never a stored
--      counter). fully_recovered_at (renamed from applied_at, which the old code set when a credit "used" the
--      deduction, even when the 50% / minimum-wage walls let only part of it through) is set when that sum reaches the
--      amount, and cleared again if a credit that took part of it is forfeited.
--   4. Stop. stopped_at / stopped_by_admin_id / stop_reason: a stopped deduction is never taken again; what it already
--      took stays.
--
-- Existing rows (dev and test data only) are upgraded so that the upgrade itself never takes money nobody asked for:
--   * a vacancy_application_id that points at another worker's or another company's assignment is cleared (the old API
--     never checked it, and it is now what payroll reads);
--   * a missing vacancy_application_id is filled with the assignment of the latest credit that took the deduction, else
--     the worker's latest ACCEPTED assignment at that company (an active one first); a row with neither is stopped;
--   * deduct_from = the India date the row was made (the old rule: never taken by a credit dated before that day);
--   * a one-time row the old code marked used stays fully recovered when its lines add up to its amount; otherwise (cut
--     by the walls, or taken by a forfeited credit) it is stopped, so the old leftover is not collected now.

-- ---------------------------------------------------------------------------------------------------------- columns
ALTER TABLE worker_deduction
    ADD COLUMN deduct_from         DATE,
    ADD COLUMN deduct_until        DATE,
    ADD COLUMN stopped_at          TIMESTAMPTZ,
    ADD COLUMN stopped_by_admin_id UUID REFERENCES admin_user (id) ON DELETE SET NULL,
    ADD COLUMN stop_reason         VARCHAR(500);

ALTER TABLE worker_deduction RENAME COLUMN applied_at TO fully_recovered_at;
ALTER TABLE worker_deduction
    RENAME CONSTRAINT chk_worker_deduction_applied_at_only_one_time TO chk_worker_deduction_recovered_only_one_time;

-- ------------------------------------------------------------------------------------- 1. the assignment it belongs to
UPDATE worker_deduction wd
   SET vacancy_application_id = NULL, updated_at = now(), version = wd.version + 1
  FROM vacancy_application va
  JOIN vacancy v ON v.id = va.vacancy_id
 WHERE va.id = wd.vacancy_application_id
   AND (va.worker_id <> wd.worker_id OR v.company_id <> wd.company_id);

UPDATE worker_deduction wd
   SET vacancy_application_id = src.vacancy_application_id, updated_at = now(), version = wd.version + 1
  FROM (SELECT DISTINCT ON (l.worker_deduction_id) l.worker_deduction_id, c.vacancy_application_id
          FROM payroll_credit_deduction l
          JOIN payroll_credit c ON c.id = l.payroll_credit_id
         ORDER BY l.worker_deduction_id, c.credit_date DESC, c.created_at DESC) src
 WHERE wd.id = src.worker_deduction_id
   AND wd.vacancy_application_id IS NULL;

UPDATE worker_deduction wd
   SET vacancy_application_id = (SELECT va.id
                                   FROM vacancy_application va
                                   JOIN vacancy v ON v.id = va.vacancy_id
                                  WHERE va.worker_id = wd.worker_id
                                    AND v.company_id = wd.company_id
                                    AND va.status = 'ACCEPTED'
                                  ORDER BY (va.assignment_ended_at IS NULL) DESC,
                                           COALESCE(va.responded_at, va.created_at) DESC, va.id
                                  LIMIT 1),
       updated_at = now(), version = wd.version + 1
 WHERE wd.vacancy_application_id IS NULL;

-- --------------------------------------------------------------------------------------------------- 2. deduct_from
UPDATE worker_deduction SET deduct_from = (created_at AT TIME ZONE 'Asia/Kolkata')::date;
ALTER TABLE worker_deduction ALTER COLUMN deduct_from SET NOT NULL;

-- ------------------------------------------------------------------------- 3. old one-time rows used but not covered
UPDATE worker_deduction wd
   SET fully_recovered_at = NULL,
       stopped_at = now(),
       stop_reason = 'Stopped by the upgrade of 29 Dec 2026: the old rules used up this one-time deduction although '
           || 'less than its amount was taken, so the rest is not collected.',
       updated_at = now(), version = wd.version + 1
 WHERE NOT wd.recurring
   AND wd.fully_recovered_at IS NOT NULL
   AND COALESCE((SELECT SUM(l.amount)
                   FROM payroll_credit_deduction l
                   JOIN payroll_credit c ON c.id = l.payroll_credit_id
                  WHERE l.worker_deduction_id = wd.id
                    AND c.status <> 'FORFEITED'), 0) < wd.amount;

-- ------------------------------------------------------------------------------------- 4. rows with no assignment
UPDATE worker_deduction
   SET stopped_at = now(),
       stop_reason = 'Stopped by the upgrade of 29 Dec 2026: it could not be linked to one of the worker''s vacancy '
           || 'assignments at this company, and a deduction is now taken only from its own assignment''s pay.',
       updated_at = now(), version = version + 1
 WHERE vacancy_application_id IS NULL
   AND stopped_at IS NULL;

-- ------------------------------------------------------------------------------------------------------ constraints
-- The assignment is now what payroll reads, so it may never be silently cleared: RESTRICT instead of SET NULL
-- (vacancy_application rows are never hard-deleted in practice anyway).
ALTER TABLE worker_deduction DROP CONSTRAINT worker_deduction_vacancy_application_id_fkey;
ALTER TABLE worker_deduction ADD CONSTRAINT fk_worker_deduction_vacancy_application
    FOREIGN KEY (vacancy_application_id) REFERENCES vacancy_application (id) ON DELETE RESTRICT;

ALTER TABLE worker_deduction
    -- Every live deduction has its assignment; only an upgraded legacy row that couldn't be linked is without one, and
    -- it is stopped.
    ADD CONSTRAINT chk_worker_deduction_assignment_or_stopped
        CHECK (vacancy_application_id IS NOT NULL OR stopped_at IS NOT NULL),
    -- An end date belongs to a recurring deduction only, and never before its start.
    ADD CONSTRAINT chk_worker_deduction_until_recurring
        CHECK (deduct_until IS NULL OR (recurring AND deduct_until >= deduct_from)),
    -- Stopped: always when and why; who is null only for the upgrade's own stops (or a deleted admin).
    ADD CONSTRAINT chk_worker_deduction_stop_consistency
        CHECK ((stopped_at IS NULL) = (stop_reason IS NULL)
            AND (stopped_at IS NOT NULL OR stopped_by_admin_id IS NULL)),
    ADD CONSTRAINT chk_worker_deduction_stop_reason_not_blank
        CHECK (stop_reason IS NULL OR btrim(stop_reason) <> '');

-- ---------------------------------------------------------------------------------------------------------- indexes
-- The credit writer's read: the deductions of one assignment (a handful of rows each).
CREATE INDEX idx_worker_deduction_assignment ON worker_deduction (vacancy_application_id);
-- What each deduction has taken so far (carry forward, the list's totals) and the "already charged today" check of a
-- recurring one: both read the lines by deduction. The unique (credit, deduction) index leads with the credit.
CREATE INDEX idx_payroll_credit_deduction_deduction ON payroll_credit_deduction (worker_deduction_id);
