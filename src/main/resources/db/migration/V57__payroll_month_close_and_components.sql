-- V57__payroll_month_close_and_components.sql
-- First of three migrations for the payroll PROCESSING ENGINE (spec Sec 9, plus the Sec 2/3 formulas it
-- depends on). Split into V57 (no forward references needed by anything else) / V58 (payroll_credit +
-- payroll_anomaly, which reference this migration's payroll_month_close) purely to keep each migration's
-- FK graph acyclic without an ALTER-after-the-fact.
--
-- This migration:
--   1. payroll_month_close - one row per (company, calendar month), the Sec 9.2 two-step close state
--      machine. Created here (not alongside payroll_credit in V58) only so V58's payroll_credit.
--      payroll_month_close_id FK can reference an already-existing table.
--   2. Two new payroll_rate constants (DEFAULT_BONUS_PERCENT, DEFAULT_EL_PERCENT) - see
--      PayrollRateType.java's own Javadoc on exactly when these, vs. Vacancy.bonusPercent/elAmount, apply.
--   3. Three new pay_component rows (HRA, CONVEYANCE, OVERTIME) and their WAGE_BASE_TEST statutory
--      mappings - V49's own comment on pay_component flagged these three as "a later phase adds them when
--      it actually needs them"; this phase is that later phase, since PayrollCredit now stores real HRA/
--      conveyance/overtime amounts. Reuses the EXISTING pay_component_statutory_mapping admin-configurable
--      matrix for Sec 2.4's "components excluded from wages" test, rather than inventing a second,
--      parallel constants mechanism - see PayrollSplitCalculator.java's own Javadoc.

-- ================================================================================================
-- payroll_month_close
-- ================================================================================================
CREATE TABLE payroll_month_close (
    id                 UUID         PRIMARY KEY,
    company_id         UUID         NOT NULL REFERENCES company (id) ON DELETE RESTRICT,
    period_month       DATE         NOT NULL,
    state              VARCHAR(20)  NOT NULL DEFAULT 'OPEN',
    earnings_closed_at TIMESTAMPTZ,
    fully_closed_at    TIMESTAMPTZ,
    -- Sec 9.4: "last page carries TRRN and challan details (second edition after challan)" - TRRN/challan
    -- are post-filing banking reconciliation details from an external government-portal filing step this
    -- codebase has no way to automate or know about. Modeled as plain, nullable, manually-admin-entered
    -- fields (PayrollMonthCloseService.recordChallanDetails) - never computed.
    trrn               VARCHAR(50),
    challan_number     VARCHAR(50),
    challan_filed_at   DATE,
    created_at         TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at         TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_by         VARCHAR(100) DEFAULT 'system',
    updated_by         VARCHAR(100),
    version            BIGINT       NOT NULL DEFAULT 0,
    -- period_month always stores the 1st of its month - YearMonth.atDay(1), see PayrollMonthClose.java.
    CONSTRAINT chk_payroll_month_close_period_is_month_start CHECK (EXTRACT(DAY FROM period_month) = 1),
    CONSTRAINT chk_payroll_month_close_state_consistency CHECK (
        (state = 'OPEN' AND earnings_closed_at IS NULL AND fully_closed_at IS NULL)
        OR (state = 'EARNINGS_CLOSED' AND earnings_closed_at IS NOT NULL AND fully_closed_at IS NULL)
        OR (state = 'FULLY_CLOSED' AND earnings_closed_at IS NOT NULL AND fully_closed_at IS NOT NULL)
    )
);

CREATE UNIQUE INDEX uq_payroll_month_close_company_period ON payroll_month_close (company_id, period_month);

-- ================================================================================================
-- Two new payroll_rate constants - same ACTIVE/effective-dated shape as every other PayrollRateType row
-- (V49). Seeded at the governing spec's own stated percentages (8.33% bonus Sec 3.5/9.1 worked examples,
-- 5% EL Sec 2.1's own worked example) - these are the ADMIN-set defaults DAILY/HOURLY/PIECE_RATE credits
-- use; SALARY credits instead read the company-chosen Vacancy.bonusPercent/elAmount (see
-- PayrollRateType.java's own Javadoc for the full reasoning and the real-code confirmation behind it).
-- ================================================================================================
INSERT INTO payroll_rate (id, rate_type, rate_value, effective_from, status, created_at, updated_at, created_by, version) VALUES
    (gen_random_uuid(), 'DEFAULT_BONUS_PERCENT', 8.3300, DATE '2026-01-01', 'ACTIVE', now(), now(), 'system', 0),
    (gen_random_uuid(), 'DEFAULT_EL_PERCENT',    5.0000, DATE '2026-01-01', 'ACTIVE', now(), now(), 'system', 0);

-- ================================================================================================
-- New pay_component rows + their WAGE_BASE_TEST mappings. Sec 2.4's own prose names exactly these five
-- as wage-excluded: "HRA, conveyance, bonus, EL, overtime" - BONUS/EL were already excluded=TRUE (V49);
-- these three complete that list. display_order continues after NIGHT_ALLOWANCE's 3.
-- ================================================================================================
INSERT INTO pay_component (id, code, name, display_order, status, created_at, updated_at, created_by, version) VALUES
    (gen_random_uuid(), 'HRA',         'House Rent Allowance', 4, 'ACTIVE', now(), now(), 'system', 0),
    (gen_random_uuid(), 'CONVEYANCE',  'Conveyance Allowance', 5, 'ACTIVE', now(), now(), 'system', 0),
    (gen_random_uuid(), 'OVERTIME',    'Overtime',             6, 'ACTIVE', now(), now(), 'system', 0);

INSERT INTO pay_component_statutory_mapping (id, pay_component_id, statutory_head, excluded, effective_from, status, created_at, updated_at, created_by, version) VALUES
    (gen_random_uuid(), (SELECT id FROM pay_component WHERE code = 'HRA'),        'WAGE_BASE_TEST', TRUE, DATE '2026-01-01', 'ACTIVE', now(), now(), 'system', 0),
    (gen_random_uuid(), (SELECT id FROM pay_component WHERE code = 'CONVEYANCE'), 'WAGE_BASE_TEST', TRUE, DATE '2026-01-01', 'ACTIVE', now(), now(), 'system', 0),
    (gen_random_uuid(), (SELECT id FROM pay_component WHERE code = 'OVERTIME'),   'WAGE_BASE_TEST', TRUE, DATE '2026-01-01', 'ACTIVE', now(), now(), 'system', 0);
