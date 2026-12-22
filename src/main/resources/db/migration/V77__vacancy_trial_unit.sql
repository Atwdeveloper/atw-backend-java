-- Payroll redesign step 1g (plan §18 AJ-6): a vacancy's trial has exactly one unit, set by its type.
--   SALARY                      -> trial_period_days only
--   DAILY / HOURLY / PIECE_RATE -> trial_period_hours only
-- The vacancy service refuses the other unit with a 400 (VacancyService.validateTrial). This CHECK makes the rule
-- hold for every row, whatever writes it.
--
-- Rows saved before step 1g may hold a value in the other unit. No code ever read it: attendance and payroll read a
-- SALARY trial in days and every other type's trial in hours (AttendanceService.trialThresholdMinutes,
-- PayrollCreditSweepService.trialOn and trialWindowEnd). Clearing it changes no pay and no trial outcome, and lets
-- such a draft be saved again (its next update would otherwise be refused for the unused unit).

UPDATE vacancy SET trial_period_hours = NULL
WHERE vacancy_type = 'SALARY' AND trial_period_hours IS NOT NULL;

UPDATE vacancy SET trial_period_days = NULL
WHERE vacancy_type <> 'SALARY' AND trial_period_days IS NOT NULL;

ALTER TABLE vacancy ADD CONSTRAINT chk_vacancy_trial_unit CHECK (
    (vacancy_type = 'SALARY' AND trial_period_hours IS NULL)
    OR (vacancy_type <> 'SALARY' AND trial_period_days IS NULL)
);
