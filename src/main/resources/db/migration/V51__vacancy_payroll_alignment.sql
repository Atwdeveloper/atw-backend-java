-- V51__vacancy_payroll_alignment.sql
-- Re-aligns `vacancy`'s pay-structure/engagement columns and publish-time cost snapshot with the new
-- `payroll` module (V49) and the designation-level statutory opt-outs (V50), now that VacancyService
-- resolves PF/ESIC/gratuity from PayrollRateLookupService instead of the old platform_rate rows - see
-- VacancyService's own class Javadoc for the full new publish-time cost/compliance chain.

-- ---------------------------------------------------------------------------
-- 1. New pay-structure / engagement columns
-- ---------------------------------------------------------------------------
-- overtime_minimum_hours/overtime_base extend the existing OVERTIME_TERMS field-config key (Tier 1,
-- same lock tier as overtime_allowed/overtime_rate_multiplier - see Vacancy.updatePayStructure).
-- overtime_base is a plain VARCHAR, no CHECK enumerating BASIC/GROSS - consistent with every other
-- enum-backed status/type column in this schema (vacancy_type, status, payout_frequency, field_key):
-- the Java enum (WageBase) is the single source of truth, not the DB.
ALTER TABLE vacancy ADD COLUMN overtime_minimum_hours INT;
ALTER TABLE vacancy ADD COLUMN overtime_base VARCHAR(10);
ALTER TABLE vacancy ADD CONSTRAINT chk_vacancy_overtime_minimum_hours_non_negative
    CHECK (overtime_minimum_hours IS NULL OR overtime_minimum_hours >= 0);

-- trial_period_hours extends the existing TRIAL_PERIOD field-config key (Tier 2, same lock tier as
-- trial_period_days/trial_period_paid - see Vacancy.updateEngagementTerms).
ALTER TABLE vacancy ADD COLUMN trial_period_hours INT;
ALTER TABLE vacancy ADD CONSTRAINT chk_vacancy_trial_period_hours_non_negative
    CHECK (trial_period_hours IS NULL OR trial_period_hours >= 0);

-- auto_refill_enabled: whether this vacancy automatically keeps seeking a replacement when a worker who
-- already joined later leaves a filled slot - a concern that only ever bites once a worker has actually
-- engaged, so it is grouped with Vacancy's Tier 2 (updateEngagementTerms), not Tier 1 - see that method's
-- own Javadoc for the full reasoning. Defaults TRUE (today's implicit behavior - nothing currently
-- distinguishes "refill automatically" from "leave it short-handed"), backfilling every pre-existing row
-- in this one statement.
ALTER TABLE vacancy ADD COLUMN auto_refill_enabled BOOLEAN NOT NULL DEFAULT TRUE;

-- ---------------------------------------------------------------------------
-- 2. Publish-time cost snapshot: drop platform-fee/GST, add gratuity, rename the per-worker total
-- ---------------------------------------------------------------------------
-- cost_platform_fee_percent_used/cost_gst_percent_used are dropped, not merely left unused: the real
-- ATW platform fee is a whole-month wage-bill slab computed only at monthly billing time (not
-- resolvable per-vacancy at publish time), and GST is charged on that fee, so it belongs there too -
-- neither has a place in a per-vacancy publish-time snapshot any more. Postgres drops the matching V48
-- non-negative CHECK constraints automatically along with their columns.
ALTER TABLE vacancy DROP COLUMN cost_platform_fee_percent_used;
ALTER TABLE vacancy DROP COLUMN cost_gst_percent_used;

-- cost_gratuity_percent_used: same NUMERIC(5, 2) precision/scale as the sibling
-- cost_pf_percent_used/cost_esi_percent_used columns it is stamped alongside.
ALTER TABLE vacancy ADD COLUMN cost_gratuity_percent_used NUMERIC(5, 2);
ALTER TABLE vacancy ADD CONSTRAINT chk_vacancy_cost_gratuity_percent_used_non_negative
    CHECK (cost_gratuity_percent_used IS NULL OR cost_gratuity_percent_used >= 0);

-- cost_total_per_worker_snapshot -> cost_before_fee_per_worker_snapshot: it was never actually a "total"
-- in the sense of "what the company pays" (platform fee/GST were never part of it either, by design -
-- see VacancyCostCalculator's own pre-existing Javadoc on why GST applies only to the fee), and it is a
-- PER-WORKER figure, not pre-multiplied by headcount (headcount can increase after publish - see
-- VacancyService's new cost-preview capability, which multiplies this by the vacancy's LIVE
-- headcountRequired on every read rather than ever storing a pre-multiplied total). The rename makes
-- both facts explicit in the column name itself. RENAME COLUMN carries the column's own CHECK
-- constraint along automatically; only its NAME is updated here for clarity.
ALTER TABLE vacancy RENAME COLUMN cost_total_per_worker_snapshot TO cost_before_fee_per_worker_snapshot;
ALTER TABLE vacancy RENAME CONSTRAINT chk_vacancy_cost_total_per_worker_snapshot_non_negative
    TO chk_vacancy_cost_before_fee_per_worker_snapshot_non_negative;

-- ---------------------------------------------------------------------------
-- 3. vacancy_type_field_config: data-only corrections + the new LUNCH_TERMS key
-- ---------------------------------------------------------------------------
-- NIGHT_ALLOWANCE: was seeded visible=true for all 4 types (V45's safe "show everything" baseline) -
-- correcting to hidden everywhere now that the business rule is confirmed.
UPDATE vacancy_type_field_config SET visible = FALSE WHERE field_key = 'NIGHT_ALLOWANCE';

-- WEEK_OFF_DAYS: was seeded visible=true for all 4 types - correcting to SALARY-only (a week-off pattern
-- is a SALARY-specific concept here; DAILY/HOURLY/PIECE_RATE workers are not assumed to have one).
UPDATE vacancy_type_field_config SET visible = FALSE
    WHERE field_key = 'WEEK_OFF_DAYS' AND vacancy_type IN ('DAILY', 'HOURLY', 'PIECE_RATE');

-- OVERTIME_TERMS: was seeded visible=true for all 4 types - correcting to SALARY/DAILY only (HOURLY pay
-- is already a per-hour rate with no separate "overtime" concept distinct from simply working more
-- hours; PIECE_RATE pay has no time basis to apply an overtime multiplier against at all).
UPDATE vacancy_type_field_config SET visible = FALSE
    WHERE field_key = 'OVERTIME_TERMS' AND vacancy_type IN ('HOURLY', 'PIECE_RATE');

-- LUNCH_TERMS: the 8th field-config key, backed by the existing lunch_duration_minutes/lunch_paid
-- columns (both already on `vacancy` since V45 - this is a config-visibility addition only, no new
-- Vacancy column). Seeded visible=true only for HOURLY (where unpaid lunch time directly affects the
-- worker's take-home pay, unlike the other three types), false elsewhere.
INSERT INTO vacancy_type_field_config (id, vacancy_type, field_key, visible, default_value, created_at, updated_at, created_by, version)
SELECT gen_random_uuid(), t.vacancy_type, 'LUNCH_TERMS', (t.vacancy_type = 'HOURLY'), NULL, now(), now(), 'system', 0
FROM (VALUES ('SALARY'), ('DAILY'), ('HOURLY'), ('PIECE_RATE')) AS t (vacancy_type);
