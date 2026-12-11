-- V49__payroll.sql
-- New "payroll" module: versioned, effective-dated, Super-Admin-only, append-only statutory/payroll
-- reference data (payroll_rate, payroll_setting) plus a simple pay-component catalog and its versioned
-- statutory mapping (pay_component, pay_component_statutory_mapping). Modeled byte-for-byte on
-- minimum_wage_rate/platform_rate (V20/V46) for the two effective-dated tables - same immutability
-- philosophy (a correction is always a new row with a later effective_from, never an UPDATE of the value/
-- effective_from/key columns on an existing row - no such setter exists on any Java entity) and the same
-- partial-unique-index pattern scoped to ACTIVE rows only.
--
-- NOTE ON SCOPE (updated) - this migration originally left the old masterdata `platform_rate` table and
-- AdminPlatformRateController's permission rows in place, because at the time VacancyService.publish()
-- still had a hard runtime dependency on masterdata.application.lookup.PlatformRateLookupService. That
-- dependency has since been fully removed (VacancyService.publish() now resolves every statutory
-- percentage - employer PF/ESIC/gratuity, the bonus floor, the standard-month/working-day constants -
-- exclusively from this module's own payroll_rate, via PayrollRateLookupService/PayComponentLookupService)
-- and the old `platform_rate` table, its Java module, and its permission rows have since been deleted
-- outright in a later migration (see the migration that drops it). payroll_rate is now the sole source of
-- truth for these constants; there is no longer any coexisting or competing table.

-- ================================================================================================
-- payroll_rate: statutory/payroll numeric constants (PF/ESIC/gratuity/bonus/GST percentages, wage
-- ceilings, and the plain-count constants payroll/attendance formulas need - see PayrollRateType.java for
-- the one-line meaning of each). rate_value is a single generous NUMERIC(14,4) - deliberately wide enough
-- for a percentage (3.6700), a rupee amount (15000.0000), or a plain count (26.0000) alike; see
-- PayrollRate.java's own Javadoc for why one column serves all three.
-- ================================================================================================
CREATE TABLE payroll_rate (
    id             UUID           PRIMARY KEY,
    rate_type      VARCHAR(40)    NOT NULL,
    rate_value     NUMERIC(14, 4) NOT NULL,
    effective_from DATE           NOT NULL,
    status         VARCHAR(20)    NOT NULL DEFAULT 'ACTIVE',
    created_at     TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at     TIMESTAMPTZ    NOT NULL DEFAULT now(),
    created_by     VARCHAR(100)   DEFAULT 'system',
    updated_by     VARCHAR(100),
    version        BIGINT         NOT NULL DEFAULT 0,
    CONSTRAINT chk_payroll_rate_value_positive CHECK (rate_value > 0)
);

-- Partial unique index, ACTIVE rows only - identical reasoning/shape to
-- uq_platform_rate_type_effective_active (V46): a deactivated/superseded row's (rate_type, effective_from)
-- pair can be reused by a corrected replacement. rate_type is the leading column, so both "latest ACTIVE
-- version of rate X" and "every ACTIVE row of type X" use this same index directly.
CREATE UNIQUE INDEX uq_payroll_rate_type_effective_active
    ON payroll_rate (rate_type, effective_from) WHERE status = 'ACTIVE';

-- Seed: every PayrollRateType constant, one ACTIVE row each, effective from the governing spec's stated
-- date. These numbers were independently re-verified against the governing spec document - do not
-- "correct" them without re-checking that document first.
INSERT INTO payroll_rate (id, rate_type, rate_value, effective_from, status, created_at, updated_at, created_by, version) VALUES
    (gen_random_uuid(), 'EMPLOYEE_PF_PERCENT',        12.0000, DATE '2026-01-01', 'ACTIVE', now(), now(), 'system', 0),
    (gen_random_uuid(), 'EMPLOYER_EPF_PERCENT',        3.6700, DATE '2026-01-01', 'ACTIVE', now(), now(), 'system', 0),
    (gen_random_uuid(), 'EMPLOYER_EPS_PERCENT',        8.3300, DATE '2026-01-01', 'ACTIVE', now(), now(), 'system', 0),
    (gen_random_uuid(), 'EMPLOYER_EDLI_PERCENT',       0.5000, DATE '2026-01-01', 'ACTIVE', now(), now(), 'system', 0),
    (gen_random_uuid(), 'EMPLOYER_PF_ADMIN_PERCENT',   0.5000, DATE '2026-01-01', 'ACTIVE', now(), now(), 'system', 0),
    (gen_random_uuid(), 'PF_WAGE_CEILING',         15000.0000, DATE '2026-01-01', 'ACTIVE', now(), now(), 'system', 0),
    (gen_random_uuid(), 'EMPLOYEE_ESIC_PERCENT',       0.7500, DATE '2026-01-01', 'ACTIVE', now(), now(), 'system', 0),
    (gen_random_uuid(), 'EMPLOYER_ESIC_PERCENT',       3.2500, DATE '2026-01-01', 'ACTIVE', now(), now(), 'system', 0),
    (gen_random_uuid(), 'GRATUITY_PERCENT',            4.8100, DATE '2026-01-01', 'ACTIVE', now(), now(), 'system', 0),
    (gen_random_uuid(), 'STATUTORY_MIN_BONUS_PERCENT', 8.3300, DATE '2026-01-01', 'ACTIVE', now(), now(), 'system', 0),
    (gen_random_uuid(), 'BONUS_BASE_CEILING',       7000.0000, DATE '2026-01-01', 'ACTIVE', now(), now(), 'system', 0),
    (gen_random_uuid(), 'GST_PERCENT',                18.0000, DATE '2026-01-01', 'ACTIVE', now(), now(), 'system', 0),
    (gen_random_uuid(), 'STANDARD_MONTH_DAYS',        26.0000, DATE '2026-01-01', 'ACTIVE', now(), now(), 'system', 0),
    (gen_random_uuid(), 'NORMAL_WORKING_DAY_HOURS',    8.0000, DATE '2026-01-01', 'ACTIVE', now(), now(), 'system', 0),
    (gen_random_uuid(), 'TRIAL_MAX_DAYS_SALARY',       2.0000, DATE '2026-01-01', 'ACTIVE', now(), now(), 'system', 0),
    (gen_random_uuid(), 'TRIAL_MAX_HOURS_OTHER',       4.0000, DATE '2026-01-01', 'ACTIVE', now(), now(), 'system', 0),
    (gen_random_uuid(), 'AUTO_EXIT_ABSENCE_DAYS',      3.0000, DATE '2026-01-01', 'ACTIVE', now(), now(), 'system', 0);

-- ================================================================================================
-- payroll_setting: admin-configurable payroll policy switches. setting_value's allowed tokens are
-- enforced per setting_key by chk_payroll_setting_value below, NOT by a Java enum/Bean Validation - see
-- PayrollSetting.java's own Javadoc. Only GROSS_PAY_CAP_ENFORCEMENT exists this phase; a second key is
-- added later by a new migration that DROPs and re-ADDs this CHECK constraint with an extra
-- "OR (setting_key = '<NEW_KEY>' AND setting_value IN (...))" disjunct - this migration itself never needs
-- to change.
-- ================================================================================================
CREATE TABLE payroll_setting (
    id             UUID           PRIMARY KEY,
    setting_key    VARCHAR(40)    NOT NULL,
    setting_value  VARCHAR(20)    NOT NULL,
    effective_from DATE           NOT NULL,
    status         VARCHAR(20)    NOT NULL DEFAULT 'ACTIVE',
    created_at     TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at     TIMESTAMPTZ    NOT NULL DEFAULT now(),
    created_by     VARCHAR(100)   DEFAULT 'system',
    updated_by     VARCHAR(100),
    version        BIGINT         NOT NULL DEFAULT 0,
    CONSTRAINT chk_payroll_setting_value CHECK (
        (setting_key = 'GROSS_PAY_CAP_ENFORCEMENT' AND setting_value IN ('WARN', 'BLOCK'))
    )
);

CREATE UNIQUE INDEX uq_payroll_setting_key_effective_active
    ON payroll_setting (setting_key, effective_from) WHERE status = 'ACTIVE';

-- Seed: WARN is the governing spec's own stated pilot default - a payroll run that exceeds the gross-pay
-- cap is flagged, not blocked, until the business is confident enough in the rule to switch this to BLOCK.
INSERT INTO payroll_setting (id, setting_key, setting_value, effective_from, status, created_at, updated_at, created_by, version) VALUES
    (gen_random_uuid(), 'GROSS_PAY_CAP_ENFORCEMENT', 'WARN', DATE '2026-01-01', 'ACTIVE', now(), now(), 'system', 0);

-- ================================================================================================
-- pay_component: simple catalog, NOT effective-dated (a component exists or it doesn't - see
-- PayComponent.java's own Javadoc). Seeded with only BONUS/EL/NIGHT_ALLOWANCE this phase - Basic/HRA/
-- Conveyance/Overtime are deliberately NOT seeded, since none of them has a corresponding stored amount
-- anywhere yet in this codebase and would be unused placeholder rows; a later phase adds them when it
-- actually needs them.
-- ================================================================================================
CREATE TABLE pay_component (
    id             UUID           PRIMARY KEY,
    code           VARCHAR(40)    NOT NULL,
    name           VARCHAR(100)   NOT NULL,
    display_order  INT            NOT NULL,
    status         VARCHAR(20)    NOT NULL DEFAULT 'ACTIVE',
    created_at     TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at     TIMESTAMPTZ    NOT NULL DEFAULT now(),
    created_by     VARCHAR(100)   DEFAULT 'system',
    updated_by     VARCHAR(100),
    version        BIGINT         NOT NULL DEFAULT 0,
    CONSTRAINT uq_pay_component_code UNIQUE (code)
);

INSERT INTO pay_component (id, code, name, display_order, status, created_at, updated_at, created_by, version) VALUES
    (gen_random_uuid(), 'BONUS',            'Bonus',            1, 'ACTIVE', now(), now(), 'system', 0),
    (gen_random_uuid(), 'EL',               'EL Allowance',     2, 'ACTIVE', now(), now(), 'system', 0),
    (gen_random_uuid(), 'NIGHT_ALLOWANCE',  'Night Allowance',  3, 'ACTIVE', now(), now(), 'system', 0);

-- ================================================================================================
-- pay_component_statutory_mapping: versioned/effective-dated, same shape as payroll_rate. pay_component_id
-- is a plain UUID column with a DB foreign key, deliberately NOT a JPA relationship - see
-- PayComponentStatutoryMapping.java's own Javadoc (mirrors how minimum_wage_rate references
-- state_id/skill_category_id).
-- ================================================================================================
CREATE TABLE pay_component_statutory_mapping (
    id               UUID         PRIMARY KEY,
    pay_component_id UUID         NOT NULL REFERENCES pay_component (id) ON DELETE RESTRICT,
    statutory_head   VARCHAR(30)  NOT NULL,
    excluded         BOOLEAN      NOT NULL,
    effective_from   DATE         NOT NULL,
    status           VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE',
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_by       VARCHAR(100) DEFAULT 'system',
    updated_by       VARCHAR(100),
    version          BIGINT       NOT NULL DEFAULT 0
);

-- Partial unique index, ACTIVE rows only, two-dimension keyed (pay_component_id, statutory_head) - mirrors
-- minimum_wage_rate's (state_id, skill_category_id) precedent exactly (V20). pay_component_id leads, so
-- this index also directly serves "every current mapping for one component" lookups.
CREATE UNIQUE INDEX uq_pay_comp_statutory_mapping_component_head_effective_active
    ON pay_component_statutory_mapping (pay_component_id, statutory_head, effective_from) WHERE status = 'ACTIVE';

-- Seed: reproduces, as admin-editable data instead of hardcoded logic, the governing spec's fixed formula
-- "minimum-wage-relevant pay is rate minus bonus minus EL" - BONUS/EL excluded, NIGHT_ALLOWANCE not.
INSERT INTO pay_component_statutory_mapping (id, pay_component_id, statutory_head, excluded, effective_from, status, created_at, updated_at, created_by, version) VALUES
    (gen_random_uuid(), (SELECT id FROM pay_component WHERE code = 'BONUS'),           'WAGE_BASE_TEST', TRUE,  DATE '2026-01-01', 'ACTIVE', now(), now(), 'system', 0),
    (gen_random_uuid(), (SELECT id FROM pay_component WHERE code = 'EL'),              'WAGE_BASE_TEST', TRUE,  DATE '2026-01-01', 'ACTIVE', now(), now(), 'system', 0),
    (gen_random_uuid(), (SELECT id FROM pay_component WHERE code = 'NIGHT_ALLOWANCE'), 'WAGE_BASE_TEST', FALSE, DATE '2026-01-01', 'ACTIVE', now(), now(), 'system', 0);

-- ================================================================================================
-- RBAC permissions for the four new admin concepts - mirrors platform_rate's own precedent exactly
-- (V47__vacancy_platform_rate_permissions.sql): view/create/toggle_status only, no edit (a correction is
-- always a new effective-dated row) and no delete (append-only history / permanent catalog identity).
-- Deliberately NOT auto-granted to any admin_role_permission row - same precedent as every other fresh
-- module/action added in this codebase - super-admin bypass covers access until a human deliberately
-- assigns these via the Roles screen.
-- ================================================================================================
INSERT INTO admin_permission (id, code, module, action, label) VALUES
    (gen_random_uuid(), 'payroll_rate.view', 'payroll_rate', 'view', 'View payroll rates'),
    (gen_random_uuid(), 'payroll_rate.create', 'payroll_rate', 'create', 'Add a new effective-dated payroll rate'),
    (gen_random_uuid(), 'payroll_rate.toggle_status', 'payroll_rate', 'toggle_status', 'Activate or deactivate a payroll rate'),
    (gen_random_uuid(), 'payroll_setting.view', 'payroll_setting', 'view', 'View payroll settings'),
    (gen_random_uuid(), 'payroll_setting.create', 'payroll_setting', 'create', 'Add a new effective-dated payroll setting'),
    (gen_random_uuid(), 'payroll_setting.toggle_status', 'payroll_setting', 'toggle_status', 'Activate or deactivate a payroll setting'),
    (gen_random_uuid(), 'pay_component.view', 'pay_component', 'view', 'View pay components'),
    (gen_random_uuid(), 'pay_component.create', 'pay_component', 'create', 'Add a new pay component'),
    (gen_random_uuid(), 'pay_component.toggle_status', 'pay_component', 'toggle_status', 'Activate or deactivate a pay component'),
    (gen_random_uuid(), 'pay_component_statutory_mapping.view', 'pay_component_statutory_mapping', 'view', 'View pay-component statutory mappings'),
    (gen_random_uuid(), 'pay_component_statutory_mapping.create', 'pay_component_statutory_mapping', 'create', 'Add a new effective-dated pay-component statutory mapping'),
    (gen_random_uuid(), 'pay_component_statutory_mapping.toggle_status', 'pay_component_statutory_mapping', 'toggle_status', 'Activate or deactivate a pay-component statutory mapping');
