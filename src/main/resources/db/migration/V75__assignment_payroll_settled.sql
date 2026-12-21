-- V75: mark when an ended assignment's payroll is settled (payroll redesign step 1f; plan §8.2 flow 3, §18 AI).
--
-- What this does
--   1. vacancy_application.payroll_settled_at (vacancy module column, written through its assignment-ending API): set
--      by the payroll sweep once a FINISHED assignment (ended, or its vacancy's end date has passed) has every
--      employed day walked and no unpaid-trial (HELD) credit left. Until then the sweep keeps visiting it. Before this
--      column the sweep only visited active assignments, so the days just before an assignment ended were never
--      credited and a failed trial's held credits were never forfeited. Extending a vacancy's end date clears it on
--      the vacancy's assignments that haven't ended, so their new days are credited too.
--   2. A partial index over exactly the assignments the sweep visits: accepted and not settled. It stays small
--      however many old assignments pile up.
--   No data change: every assignment starts unsettled, so the first sweep after V74's clean start credits their days
--   again and then settles the finished ones.

ALTER TABLE vacancy_application ADD COLUMN payroll_settled_at TIMESTAMPTZ;

-- No CHECK ties it to assignment_ended_at: an assignment whose vacancy simply reached its end date is finished
-- without being ended (the vacancy end date lives on another table). The vacancy module enforces the rule.
CREATE INDEX idx_vacancy_application_to_sweep ON vacancy_application (id)
    WHERE status = 'ACCEPTED' AND payroll_settled_at IS NULL;
