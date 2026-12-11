-- V48__vacancy_cost_snapshot_non_negative_check.sql
-- Follow-up to V45__vacancy.sql: adds the missing non-negativity CHECK constraints on vacancy's six
-- publish-time snapshot columns (minimum_wage_rate_snapshot, cost_pf_percent_used, cost_esi_percent_used,
-- cost_platform_fee_percent_used, cost_gst_percent_used, cost_total_per_worker_snapshot).
--
-- V45 already applies the same "IS NULL OR x >= 0" pattern to every other nullable numeric column on this
-- table (bonus_percent, el_amount, night_allowance_amount, overtime_rate_multiplier, minimum_rating -
-- chk_vacancy_*_non_negative) but omitted it for these six - an oversight, not a deliberate choice. A
-- separate migration rather than an edit to V45 itself: V45 is already applied (this follows the project's
-- own Flyway rule - never alter an applied migration; a correction is always a new one).
--
-- Low risk in practice - these columns are nullable, written exactly once by Vacancy.publish() from values
-- already resolved from platform_rate/minimum_wage_rate rows that are themselves CHECK'd positive
-- (chk_platform_rate_percent_positive, chk_minimum_wage_rate_positive) and from VacancyCostCalculator's own
-- arithmetic (which can only add/multiply non-negative inputs) - but added anyway for defense-in-depth
-- consistency with every other financial column on this table, per the project's standing rule to define
-- check constraints intentionally for financial data, not just where a bug happens to make it necessary.
ALTER TABLE vacancy ADD CONSTRAINT chk_vacancy_minimum_wage_rate_snapshot_non_negative
    CHECK (minimum_wage_rate_snapshot IS NULL OR minimum_wage_rate_snapshot >= 0);
ALTER TABLE vacancy ADD CONSTRAINT chk_vacancy_cost_pf_percent_used_non_negative
    CHECK (cost_pf_percent_used IS NULL OR cost_pf_percent_used >= 0);
ALTER TABLE vacancy ADD CONSTRAINT chk_vacancy_cost_esi_percent_used_non_negative
    CHECK (cost_esi_percent_used IS NULL OR cost_esi_percent_used >= 0);
ALTER TABLE vacancy ADD CONSTRAINT chk_vacancy_cost_platform_fee_percent_used_non_negative
    CHECK (cost_platform_fee_percent_used IS NULL OR cost_platform_fee_percent_used >= 0);
ALTER TABLE vacancy ADD CONSTRAINT chk_vacancy_cost_gst_percent_used_non_negative
    CHECK (cost_gst_percent_used IS NULL OR cost_gst_percent_used >= 0);
ALTER TABLE vacancy ADD CONSTRAINT chk_vacancy_cost_total_per_worker_snapshot_non_negative
    CHECK (cost_total_per_worker_snapshot IS NULL OR cost_total_per_worker_snapshot >= 0);
