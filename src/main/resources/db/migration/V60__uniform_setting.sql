-- V60__uniform_setting.sql
-- uniform_setting: admin-adjustable uniform-program thresholds (requirement #1 - how many days worked
-- unlock the first free uniform, how many free units a worker gets per year), effective-dated. Same
-- versioned/append-only shape as payroll_rate/payroll_setting (see UniformSetting.java's own Javadoc for
-- the full reasoning this shape follows, and the implementation plan for why this is the uniform module's
-- own table rather than two more PayrollRateType constants).
CREATE TABLE uniform_setting (
    id             UUID         PRIMARY KEY,
    setting_type   VARCHAR(40)  NOT NULL,
    setting_value  INTEGER      NOT NULL,
    effective_from DATE         NOT NULL,
    status         VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE',
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_by     VARCHAR(100) DEFAULT 'system',
    updated_by     VARCHAR(100),
    version        BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT chk_uniform_setting_value_positive CHECK (setting_value > 0)
);

-- Partial unique index, ACTIVE rows only - identical reasoning/shape to uq_payroll_rate_type_effective_active.
CREATE UNIQUE INDEX uq_uniform_setting_type_effective_active
    ON uniform_setting (setting_type, effective_from) WHERE status = 'ACTIVE';

-- Seed defaults: 7 days worked unlocks the first free uniform; 2 free units per calendar year - both
-- pilot defaults per the governing requirement, admin-adjustable from day one via this module's own API.
INSERT INTO uniform_setting (id, setting_type, setting_value, effective_from, status, created_at, updated_at, created_by, version) VALUES
    (gen_random_uuid(), 'MIN_DAYS_WORKED_FOR_FIRST_FREE', 7, DATE '2026-01-01', 'ACTIVE', now(), now(), 'system', 0),
    (gen_random_uuid(), 'FREE_UNITS_PER_YEAR', 2, DATE '2026-01-01', 'ACTIVE', now(), now(), 'system', 0);
