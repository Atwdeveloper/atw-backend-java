-- V58__payroll_credit.sql
-- Second of the payroll-processing-engine migrations (see V57's own header comment). This one:
--   1. payroll_credit - one row per (vacancy_application_id, credit_date, credit_type), the per-credit
--      output of Sec 9.1's whole order-of-operations. Money columns are NUMERIC(14,6), NOT the usual
--      NUMERIC(10,2) this codebase's other money columns use - a DELIBERATE, spec-mandated departure
--      (Sec 9.1: "Daily figures are kept to the paisa and rounded once at month end... upward") - see
--      PayrollCredit.java's own Javadoc. Do not "fix" this to 2dp to match other tables.
--   2. payroll_anomaly - the Sec 9.5 worklist.
--   3. RBAC permissions for the new payroll-credit admin surface - mirrors every prior phase's own
--      precedent: view/action permissions only, NOT auto-granted to any admin_role_permission row
--      (super-admin bypass covers access until a human assigns these via the Roles screen).

-- ================================================================================================
-- payroll_credit
-- ================================================================================================
CREATE TABLE payroll_credit (
    id                        UUID           PRIMARY KEY,
    vacancy_application_id    UUID           NOT NULL REFERENCES vacancy_application (id) ON DELETE RESTRICT,
    worker_id                 UUID           NOT NULL REFERENCES worker (id) ON DELETE RESTRICT,
    company_id                UUID           NOT NULL REFERENCES company (id) ON DELETE RESTRICT,
    attendance_id             UUID           REFERENCES attendance (id) ON DELETE SET NULL,
    credit_date               DATE           NOT NULL,
    credit_type               VARCHAR(20)    NOT NULL,
    gross_earning             NUMERIC(14, 6) NOT NULL,
    basic                     NUMERIC(14, 6),
    hra                       NUMERIC(14, 6),
    conveyance                NUMERIC(14, 6),
    bonus                     NUMERIC(14, 6),
    el                        NUMERIC(14, 6),
    employee_pf               NUMERIC(14, 6),
    employee_esic             NUMERIC(14, 6),
    employer_pf_total         NUMERIC(14, 6),
    employer_esic             NUMERIC(14, 6),
    gratuity                  NUMERIC(14, 6),
    total_deductions_applied  NUMERIC(14, 6) NOT NULL DEFAULT 0,
    net_amount                NUMERIC(14, 6) NOT NULL,
    overtime_minutes          INT,
    status                    VARCHAR(20)    NOT NULL DEFAULT 'OPEN',
    payroll_month_close_id    UUID           REFERENCES payroll_month_close (id) ON DELETE SET NULL,
    created_at                TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at                TIMESTAMPTZ    NOT NULL DEFAULT now(),
    created_by                VARCHAR(100)   DEFAULT 'system',
    updated_by                VARCHAR(100),
    version                   BIGINT         NOT NULL DEFAULT 0,
    CONSTRAINT chk_payroll_credit_gross_earning_non_negative CHECK (gross_earning >= 0),
    CONSTRAINT chk_payroll_credit_deductions_non_negative CHECK (total_deductions_applied >= 0),
    -- OVERTIME never runs the component split or any statutory step at all (Sec 2.5) - every other type
    -- always has at least a basic figure. See PayrollCredit.java's own Javadoc.
    CONSTRAINT chk_payroll_credit_overtime_shape CHECK (
        (credit_type = 'OVERTIME' AND basic IS NULL AND hra IS NULL AND conveyance IS NULL AND bonus IS NULL
            AND el IS NULL AND employee_pf IS NULL AND employee_esic IS NULL AND employer_pf_total IS NULL
            AND employer_esic IS NULL AND gratuity IS NULL)
        OR (credit_type <> 'OVERTIME' AND basic IS NOT NULL)
    )
);

-- The sweep's own idempotency key - see PayrollCreditRepository#existsByVacancyApplicationIdAndCreditDateAndCreditType.
CREATE UNIQUE INDEX uq_payroll_credit_app_date_type ON payroll_credit (vacancy_application_id, credit_date, credit_type);

-- Leading column worker_id - backs the running-monthly-PF-cap aggregate query (PayrollCreditRepository#sumEmployeePf),
-- the single hottest query this table serves.
CREATE INDEX idx_payroll_credit_worker_date ON payroll_credit (worker_id, credit_date);

-- Backs the salary-sheet/ECR-ESIC/month-close per-company-per-month queries.
CREATE INDEX idx_payroll_credit_company_date ON payroll_credit (company_id, credit_date);

-- ================================================================================================
-- payroll_anomaly (Sec 9.5 worklist)
-- ================================================================================================
CREATE TABLE payroll_anomaly (
    id                   UUID         PRIMARY KEY,
    worker_id            UUID         NOT NULL REFERENCES worker (id) ON DELETE RESTRICT,
    company_id           UUID         NOT NULL REFERENCES company (id) ON DELETE RESTRICT,
    payroll_credit_id    UUID         REFERENCES payroll_credit (id) ON DELETE SET NULL,
    anomaly_type         VARCHAR(20)  NOT NULL,
    detected_at          TIMESTAMPTZ  NOT NULL,
    details              VARCHAR(500),
    resolved             BOOLEAN      NOT NULL DEFAULT FALSE,
    resolved_at          TIMESTAMPTZ,
    resolved_by_admin_id UUID         REFERENCES admin_user (id) ON DELETE SET NULL,
    resolution_note      VARCHAR(500),
    created_at           TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at           TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_by           VARCHAR(100) DEFAULT 'system',
    updated_by           VARCHAR(100),
    version              BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT chk_payroll_anomaly_resolution_consistency CHECK (
        (resolved = FALSE AND resolved_at IS NULL AND resolved_by_admin_id IS NULL)
        OR (resolved = TRUE AND resolved_at IS NOT NULL AND resolved_by_admin_id IS NOT NULL)
    ),
    -- MISSING_UAN/MISSING_ESIC are worker-level facts, never tied to one credit - see PayrollAnomaly.java.
    CONSTRAINT chk_payroll_anomaly_credit_required_for_type CHECK (
        anomaly_type IN ('MISSING_UAN', 'MISSING_ESIC') OR payroll_credit_id IS NOT NULL
    )
);

-- Backs PayrollAnomalyRepository#existsByWorkerIdAndAnomalyTypeAndResolvedFalse - the de-duplication check
-- PayrollCreditService runs before raising the SAME worker-level anomaly again.
CREATE INDEX idx_payroll_anomaly_worker_type_unresolved ON payroll_anomaly (worker_id, anomaly_type) WHERE resolved = FALSE;

-- ================================================================================================
-- RBAC permissions - module 'payroll'. Deliberately NOT auto-granted to any admin_role_permission row -
-- same precedent as every other fresh module/action added in this codebase.
-- ================================================================================================
INSERT INTO admin_permission (id, code, module, action, label) VALUES
    (gen_random_uuid(), 'payroll.view_credits',    'payroll', 'view_credits',    'View payroll credits and reports (pay slip, earning calendar, salary sheet, ECR/ESIC)'),
    (gen_random_uuid(), 'payroll.view_reports',    'payroll', 'view_reports',    'View payroll reports (pay slip, earning calendar, salary sheet, ECR/ESIC file)'),
    (gen_random_uuid(), 'payroll.run_sweep',       'payroll', 'run_sweep',       'Run the attendance-to-payroll-credit sweep on demand'),
    (gen_random_uuid(), 'payroll.close_month',     'payroll', 'close_month',     'Advance a company''s month through the earnings-close / full-close steps'),
    (gen_random_uuid(), 'payroll.manage_anomalies', 'payroll', 'manage_anomalies', 'View and resolve payroll anomaly worklist entries');
