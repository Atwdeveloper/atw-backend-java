-- V50__designation_statutory_settings.sql
-- Adds per-designation, Super-Admin-only overrides for the three employer statutory contributions
-- (PF, ESIC, Gratuity) plus an optional cap on the total DAILY gross pay a vacancy posted under that
-- designation may offer - see AdminDesignationController's new PUT /{id}/statutory-settings.
--
-- pf_enabled/esic_enabled/gratuity_enabled default TRUE (every contribution applies, same as today's
-- actual behavior before this column existed) - DEFAULT TRUE on a NOT NULL column backfills every
-- pre-existing row to TRUE as part of this single ALTER TABLE, no separate UPDATE needed.
--
-- max_daily_gross_pay_cap mirrors Vacancy.payRate's NUMERIC(10, 2) precision/scale exactly (see
-- V45__vacancy.sql's pay_rate column) - same money-column convention used throughout this schema.
-- "Daily" is explicit in the name for the same reason as MinimumWageRateSummary.minDailyRate - a floor
-- and a ceiling, both expressed on a daily basis, both money (see VacancyService.publish's gross-pay-cap
-- check, which converts a SALARY vacancy's monthly figures down to their daily equivalent before
-- comparing against this column).
-- Nullable (no cap by default) with a CHECK requiring strictly positive when present, consistent with
-- this project's standing rule to define check constraints intentionally for financial data (see
-- V48's comment) - DesignationService.updateStatutorySettings already rejects a zero/negative value
-- before this is ever reached, so this is a defense-in-depth backstop, not the primary guard.
ALTER TABLE designation
    ADD COLUMN pf_enabled              BOOLEAN NOT NULL DEFAULT TRUE,
    ADD COLUMN esic_enabled            BOOLEAN NOT NULL DEFAULT TRUE,
    ADD COLUMN gratuity_enabled        BOOLEAN NOT NULL DEFAULT TRUE,
    ADD COLUMN max_daily_gross_pay_cap NUMERIC(10, 2),
    ADD CONSTRAINT chk_designation_max_daily_gross_pay_cap_positive
        CHECK (max_daily_gross_pay_cap IS NULL OR max_daily_gross_pay_cap > 0);
