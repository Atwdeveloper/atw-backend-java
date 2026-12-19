-- V68__statutory_setup.sql
-- Payroll redesign, step 1a (docs/payroll-redesign-plan.md §4.2, §9.1): ONE global copy of the statutory law,
-- grouped by category (EPF, ESIC, Gratuity). Everything follows the date: a change is a new VERSION of the whole
-- category from an effective date, and earlier credits keep the version they used.
--
--   statutory_category          a category (EPF, ESIC, Gratuity, or one an admin adds later)
--   statutory_category_version  the category's rules from a date (a full snapshot together with its rate rows)
--   statutory_component         the IDENTITY of one flat row, e.g. "Employee PF" - the same across versions
--   statutory_component_rate    that row's settings inside one version: name, paid by, report field, active,
--                               rate, wage ceiling, age rule, rounding
--
-- Name, paid by and report field live on the rate row (not the identity), because they are saved per version
-- (§18 round 2): a rename from a date leaves earlier payslips and government files untouched.
--
-- Versions are never edited. A FUTURE version can be cancelled: status becomes CANCELLED (kept for the audit
-- trail), and the partial unique index lets a new version take the same date afterwards. Enum-like VARCHAR
-- columns carry no CHECK listing their values - the Java enums are the single source of truth, as in every
-- other table in this schema.
--
-- Seeds: version 1 of each category, effective 01-Jan-2026, with the same values as today's active payroll_rate
-- rows (which match the spec). Wage ceilings are seeded only on Employee PF, as in the plan; ceilings for the
-- employer rows are an open CA question (§17 item 4) and can be added later as a dated change.
--
-- Nothing old is read or changed here: until step 1c the old engine keeps reading payroll_rate.

CREATE TABLE statutory_category (
    id            UUID         PRIMARY KEY,
    code          VARCHAR(30)  NOT NULL,
    name          VARCHAR(100) NOT NULL,
    display_order INT          NOT NULL,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_by    VARCHAR(100) DEFAULT 'system',
    updated_by    VARCHAR(100),
    version       BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT uq_statutory_category_code UNIQUE (code),
    CONSTRAINT chk_statutory_category_code_format CHECK (code ~ '^[A-Z][A-Z0-9_]*$'),
    CONSTRAINT chk_statutory_category_name_not_blank CHECK (btrim(name) <> ''),
    CONSTRAINT chk_statutory_category_display_order_positive CHECK (display_order > 0)
);
-- "Name unique, ignoring case and spaces" (§9.1): "E P F" and "epf" count as the same name.
CREATE UNIQUE INDEX uq_statutory_category_name_normalized
    ON statutory_category (lower(regexp_replace(name, '\s', '', 'g')));

CREATE TABLE statutory_category_version (
    id                       UUID          PRIMARY KEY,
    statutory_category_id    UUID          NOT NULL REFERENCES statutory_category (id) ON DELETE RESTRICT,
    effective_from           DATE          NOT NULL,
    category_active          BOOLEAN       NOT NULL,
    eligibility_rule         VARCHAR(20)   NOT NULL,
    wage_limit               NUMERIC(12, 2),
    eligibility_period       VARCHAR(20)   NOT NULL,
    apply_fifty_percent_rule BOOLEAN       NOT NULL,
    late_notice              BOOLEAN       NOT NULL DEFAULT FALSE,
    reason                   VARCHAR(500)  NOT NULL,
    status                   VARCHAR(20)   NOT NULL DEFAULT 'ACTIVE',
    created_at               TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at               TIMESTAMPTZ   NOT NULL DEFAULT now(),
    created_by               VARCHAR(100)  DEFAULT 'system',
    updated_by               VARCHAR(100),
    version                  BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT chk_statutory_category_version_wage_limit_positive CHECK (wage_limit IS NULL OR wage_limit > 0),
    -- A wage limit exists exactly when eligibility is "wages up to a limit".
    CONSTRAINT chk_statutory_category_version_wage_limit_matches_rule
        CHECK ((eligibility_rule = 'WAGE_LIMIT') = (wage_limit IS NOT NULL)),
    CONSTRAINT chk_statutory_category_version_reason_not_blank CHECK (btrim(reason) <> '')
);
-- One live version per category per date; a cancelled version frees its date.
CREATE UNIQUE INDEX uq_statutory_category_version_category_date
    ON statutory_category_version (statutory_category_id, effective_from) WHERE status = 'ACTIVE';
CREATE INDEX idx_statutory_category_version_category ON statutory_category_version (statutory_category_id);

CREATE TABLE statutory_component (
    id                    UUID         PRIMARY KEY,
    statutory_category_id UUID         NOT NULL REFERENCES statutory_category (id) ON DELETE RESTRICT,
    display_order         INT          NOT NULL,
    created_at            TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at            TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_by            VARCHAR(100) DEFAULT 'system',
    updated_by            VARCHAR(100),
    version               BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT chk_statutory_component_display_order_positive CHECK (display_order > 0)
);
CREATE INDEX idx_statutory_component_category ON statutory_component (statutory_category_id);

CREATE TABLE statutory_component_rate (
    id                            UUID          PRIMARY KEY,
    statutory_category_version_id UUID          NOT NULL REFERENCES statutory_category_version (id) ON DELETE RESTRICT,
    statutory_component_id        UUID          NOT NULL REFERENCES statutory_component (id) ON DELETE RESTRICT,
    name                          VARCHAR(100)  NOT NULL,
    paid_by                       VARCHAR(20)   NOT NULL,
    report_field                  VARCHAR(100)  NOT NULL,
    active                        BOOLEAN       NOT NULL,
    rate_percent                  NUMERIC(7, 4) NOT NULL,
    wage_ceiling                  NUMERIC(12, 2),
    stop_at_age                   INTEGER,
    move_to_component_id          UUID          REFERENCES statutory_component (id) ON DELETE RESTRICT,
    rounding                      VARCHAR(20)   NOT NULL,
    created_at                    TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at                    TIMESTAMPTZ   NOT NULL DEFAULT now(),
    created_by                    VARCHAR(100)  DEFAULT 'system',
    updated_by                    VARCHAR(100),
    version                       BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT uq_statutory_component_rate_version_component UNIQUE (statutory_category_version_id, statutory_component_id),
    CONSTRAINT chk_statutory_component_rate_name_not_blank CHECK (btrim(name) <> ''),
    CONSTRAINT chk_statutory_component_rate_report_field_not_blank CHECK (btrim(report_field) <> ''),
    CONSTRAINT chk_statutory_component_rate_rate_range CHECK (rate_percent >= 0 AND rate_percent <= 100),
    CONSTRAINT chk_statutory_component_rate_wage_ceiling_positive CHECK (wage_ceiling IS NULL OR wage_ceiling > 0),
    CONSTRAINT chk_statutory_component_rate_stop_at_age_positive CHECK (stop_at_age IS NULL OR stop_at_age > 0),
    -- An age rule always names the row its amount moves to (e.g. EPS from 58 -> Employer EPF), never itself.
    CONSTRAINT chk_statutory_component_rate_age_rule_pair CHECK ((stop_at_age IS NULL) = (move_to_component_id IS NULL)),
    CONSTRAINT chk_statutory_component_rate_move_to_not_self CHECK (move_to_component_id <> statutory_component_id)
);
CREATE INDEX idx_statutory_component_rate_component ON statutory_component_rate (statutory_component_id);
CREATE INDEX idx_statutory_component_rate_move_to ON statutory_component_rate (move_to_component_id);

-- ---------------------------------------------------------------------------------------------------------------
-- Seeds: version 1 of each category, effective 01-Jan-2026 (plan §4.2 "Starting data").
-- ---------------------------------------------------------------------------------------------------------------
DO $$
DECLARE
    epf         UUID := gen_random_uuid();
    esic        UUID := gen_random_uuid();
    gratuity    UUID := gen_random_uuid();
    epf_v1      UUID := gen_random_uuid();
    esic_v1     UUID := gen_random_uuid();
    gratuity_v1 UUID := gen_random_uuid();
    ee_pf       UUID := gen_random_uuid();
    er_epf      UUID := gen_random_uuid();
    er_eps      UUID := gen_random_uuid();
    edli        UUID := gen_random_uuid();
    pf_admin    UUID := gen_random_uuid();
    ee_esic     UUID := gen_random_uuid();
    er_esic     UUID := gen_random_uuid();
    grat        UUID := gen_random_uuid();
    seed_reason CONSTANT VARCHAR := 'Starting data: the rates in force on 01-Jan-2026 (spec), the same values as the old payroll_rate seeds';
BEGIN
    INSERT INTO statutory_category (id, code, name, display_order) VALUES
        (epf, 'EPF', 'EPF', 1),
        (esic, 'ESIC', 'ESIC', 2),
        (gratuity, 'GRATUITY', 'Gratuity', 3);

    INSERT INTO statutory_category_version (id, statutory_category_id, effective_from, category_active,
                                            eligibility_rule, wage_limit, eligibility_period,
                                            apply_fifty_percent_rule, late_notice, reason) VALUES
        -- Everyone gets PF (spec §3.2); monthly; the 50% wage rule applies.
        (epf_v1, epf, DATE '2026-01-01', TRUE, 'EVERYONE', NULL, 'MONTH', TRUE, FALSE, seed_reason),
        -- Eligible if wages are up to Rs 21,000 a month, decided per half-year (Apr-Sep, Oct-Mar); contributions
        -- continue to the period end (spec §3.2).
        (esic_v1, esic, DATE '2026-01-01', TRUE, 'WAGE_LIMIT', 21000.00, 'HALF_YEAR', TRUE, FALSE, seed_reason),
        -- Everyone (payout eligibility is a fund rule, plan §11).
        (gratuity_v1, gratuity, DATE '2026-01-01', TRUE, 'EVERYONE', NULL, 'MONTH', TRUE, FALSE, seed_reason);

    INSERT INTO statutory_component (id, statutory_category_id, display_order) VALUES
        (ee_pf, epf, 1), (er_epf, epf, 2), (er_eps, epf, 3), (edli, epf, 4), (pf_admin, epf, 5),
        (ee_esic, esic, 1), (er_esic, esic, 2),
        (grat, gratuity, 1);

    INSERT INTO statutory_component_rate (id, statutory_category_version_id, statutory_component_id, name, paid_by,
                                          report_field, active, rate_percent, wage_ceiling, stop_at_age,
                                          move_to_component_id, rounding) VALUES
        (gen_random_uuid(), epf_v1, ee_pf, 'Employee PF', 'WORKER', 'ECR: employee share', TRUE, 12.0000, 15000.00, NULL, NULL, 'UP'),
        (gen_random_uuid(), epf_v1, er_epf, 'Employer EPF', 'COMPANY', 'ECR: employer EPF', TRUE, 3.6700, NULL, NULL, NULL, 'UP'),
        -- From age 58 (from the 1st of the next month): EPS stops and its amount moves to Employer EPF.
        (gen_random_uuid(), epf_v1, er_eps, 'Employer EPS', 'COMPANY', 'ECR: EPS', TRUE, 8.3300, NULL, 58, er_epf, 'UP'),
        (gen_random_uuid(), epf_v1, edli, 'EDLI', 'COMPANY', 'ECR: EDLI', TRUE, 0.5000, NULL, NULL, NULL, 'UP'),
        (gen_random_uuid(), epf_v1, pf_admin, 'Admin Charges', 'COMPANY', 'ECR: admin charges', TRUE, 0.5000, NULL, NULL, NULL, 'UP'),
        (gen_random_uuid(), esic_v1, ee_esic, 'Employee ESIC', 'WORKER', 'ESIC file: IP share', TRUE, 0.7500, NULL, NULL, NULL, 'UP'),
        (gen_random_uuid(), esic_v1, er_esic, 'Employer ESIC', 'COMPANY', 'ESIC file: employer share', TRUE, 3.2500, NULL, NULL, NULL, 'UP'),
        (gen_random_uuid(), gratuity_v1, grat, 'Gratuity', 'COMPANY', 'Gratuity pool', TRUE, 4.8100, NULL, NULL, NULL, 'UP');
END $$;

-- View permission for the whole Payroll Setup menu (statutory now; pay structures and settings in later steps).
-- Every change is Super Admin only, checked in code. Not auto-granted to any role: super admins bypass, and a
-- human assigns it to staff roles on the Roles screen - same precedent as every other new permission.
INSERT INTO admin_permission (id, code, module, action, label) VALUES
    (gen_random_uuid(), 'payroll.setup_view', 'payroll', 'setup_view',
     'View payroll setup: statutory components, pay structures and payroll settings');
