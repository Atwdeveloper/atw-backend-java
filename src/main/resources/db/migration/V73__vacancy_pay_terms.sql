-- V73: vacancy pay terms (payroll redesign step 1e; plan §4.5, §7, §9.3, §12, §13, §14).
--
-- What this does
--   1. vacancy_pay_value (vacancy module): the values the company picked on the vacancy form, one row per Benefit or
--      Extra Pay component it changed ("payValues" in the API). Saved with the draft; they can't change once the
--      vacancy is published. A component the company left alone has no row and gets the Pay Structure's default.
--   2. vacancy_pay_structure (payroll): one PERIOD of a vacancy's pay terms. Publish creates the first period on the
--      Pay Structure version in force that day, with the cost quote it used (quote_snapshot). Later periods (Super
--      Admin "move to a newer version" and "break a lock", Phase 2) are new rows from a later date. Never edited.
--   3. vacancy_pay_component_value (payroll): the complete set of values in force in one period: every active
--      Benefit and Extra Pay component that has a value, the fixed ones too, so the terms never depend on what the
--      company happened to send. Overtime also keeps its "starts after" hours. Cancellation Compensation has no row:
--      its amount comes from Payroll Settings (plan §4.7).
--   4. Backfill: every vacancy that is already published gets a PUBLISH period on the version of its type in force
--      on its publish date (the earliest active one if none had started), with that version's DEFAULT values. The
--      old per-vacancy values are not carried over: all data today is dev and test data, and the user decided on
--      21 Dec that the redesign keeps no old data safe ("build for the new version only"). Backfilled periods have
--      no quote: quote_snapshot is {"backfilled": true}.
--   5. DESTRUCTIVE (plan §13, §14): drops the old vacancy pay columns (bonus %, EL amount, overtime multiplier,
--      minimum hours and base, night allowance) and the cost snapshot stamped at publish (minimum wage used, PF /
--      ESIC / gratuity % used, cost per worker); their CHECK constraints go with them. The quote in
--      vacancy_pay_structure replaces the snapshot. Also deletes the vacancy form-config rows for Bonus %, EL and
--      Night allowance: the Pay Structure's limits decide what the company sees now (plan §4.5). The OVERTIME_TERMS
--      rows stay: they still show or hide the "overtime allowed" switch, which stays on the vacancy.

-- 1. The company's picks on the vacancy form (vacancy module).
CREATE TABLE vacancy_pay_value (
    vacancy_id          UUID           NOT NULL REFERENCES vacancy (id) ON DELETE CASCADE,
    pay_component_id    UUID           NOT NULL REFERENCES pay_component (id) ON DELETE RESTRICT,
    value               NUMERIC(14, 4) NOT NULL,
    starts_after_hours  INTEGER,
    CONSTRAINT pk_vacancy_pay_value PRIMARY KEY (vacancy_id, pay_component_id),
    CONSTRAINT chk_vacancy_pay_value_not_negative CHECK (value >= 0),
    CONSTRAINT chk_vacancy_pay_value_starts_after_range
        CHECK (starts_after_hours IS NULL OR (starts_after_hours >= 0 AND starts_after_hours <= 24))
);

-- 2. A period of a vacancy's pay terms (payroll).
CREATE TABLE vacancy_pay_structure (
    id                        UUID         PRIMARY KEY,
    vacancy_id                UUID         NOT NULL REFERENCES vacancy (id) ON DELETE RESTRICT,
    pay_structure_version_id  UUID         NOT NULL REFERENCES pay_structure_version (id) ON DELETE RESTRICT,
    effective_from            DATE         NOT NULL,
    change_kind               VARCHAR(20)  NOT NULL,
    reason                    VARCHAR(500),
    changed_by_admin_id       UUID         REFERENCES admin_user (id) ON DELETE SET NULL,
    quote_snapshot            JSONB        NOT NULL,
    created_at                TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at                TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_by                VARCHAR(100) DEFAULT 'system',
    updated_by                VARCHAR(100),
    version                   BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT uq_vacancy_pay_structure_vacancy_from UNIQUE (vacancy_id, effective_from),
    CONSTRAINT chk_vacancy_pay_structure_change_kind CHECK (change_kind IN ('PUBLISH', 'MOVE', 'LOCK_BREAK')),
    -- A move or a lock break always says why (plan §4.5); publish needs no reason.
    CONSTRAINT chk_vacancy_pay_structure_reason
        CHECK (change_kind = 'PUBLISH' OR (reason IS NOT NULL AND btrim(reason) <> ''))
);
-- Publish happens once per vacancy, whatever happens later.
CREATE UNIQUE INDEX uq_vacancy_pay_structure_one_publish ON vacancy_pay_structure (vacancy_id)
    WHERE change_kind = 'PUBLISH';

-- 3. The values in force in one period (payroll).
CREATE TABLE vacancy_pay_component_value (
    id                        UUID           PRIMARY KEY,
    vacancy_pay_structure_id  UUID           NOT NULL REFERENCES vacancy_pay_structure (id) ON DELETE CASCADE,
    pay_component_id          UUID           NOT NULL REFERENCES pay_component (id) ON DELETE RESTRICT,
    value                     NUMERIC(14, 4) NOT NULL,
    starts_after_hours        INTEGER,
    created_at                TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at                TIMESTAMPTZ    NOT NULL DEFAULT now(),
    created_by                VARCHAR(100)   DEFAULT 'system',
    updated_by                VARCHAR(100),
    version                   BIGINT         NOT NULL DEFAULT 0,
    CONSTRAINT uq_vacancy_pay_component_value_period_component UNIQUE (vacancy_pay_structure_id, pay_component_id),
    CONSTRAINT chk_vacancy_pay_component_value_not_negative CHECK (value >= 0),
    CONSTRAINT chk_vacancy_pay_component_value_starts_after_range
        CHECK (starts_after_hours IS NULL OR (starts_after_hours >= 0 AND starts_after_hours <= 24))
);

-- 4. Backfill the vacancies that are already published.
INSERT INTO vacancy_pay_structure (id, vacancy_id, pay_structure_version_id, effective_from, change_kind, reason,
                                   changed_by_admin_id, quote_snapshot)
SELECT gen_random_uuid(), v.id, pv.id, d.published_on, 'PUBLISH', NULL, NULL, '{"backfilled": true}'::jsonb
FROM vacancy v
CROSS JOIN LATERAL (SELECT COALESCE((v.published_at AT TIME ZONE 'Asia/Kolkata')::date, CURRENT_DATE)
                           AS published_on) d
JOIN pay_structure ps
  ON ps.vacancy_type = v.vacancy_type AND ps.company_id IS NULL AND ps.vacancy_id IS NULL
CROSS JOIN LATERAL (
    SELECT x.id
    FROM pay_structure_version x
    WHERE x.pay_structure_id = ps.id AND x.state = 'ACTIVE'
    ORDER BY (x.effective_from <= d.published_on) DESC,
             CASE WHEN x.effective_from <= d.published_on THEN x.effective_from END DESC,
             x.effective_from ASC
    LIMIT 1) pv
WHERE v.status <> 'DRAFT';

INSERT INTO vacancy_pay_component_value (id, vacancy_pay_structure_id, pay_component_id, value, starts_after_hours)
SELECT gen_random_uuid(), vps.id, psc.pay_component_id, psc.value, psc.starts_after_hours_default
FROM vacancy_pay_structure vps
JOIN pay_structure_component psc ON psc.pay_structure_version_id = vps.pay_structure_version_id
WHERE psc.section IN ('BENEFITS', 'EXTRA_PAY') AND psc.active AND psc.value IS NOT NULL;

-- 5. Drop what the new tables replace.
ALTER TABLE vacancy
    DROP COLUMN bonus_percent,
    DROP COLUMN el_amount,
    DROP COLUMN overtime_rate_multiplier,
    DROP COLUMN overtime_minimum_hours,
    DROP COLUMN overtime_base,
    DROP COLUMN night_allowance_amount,
    DROP COLUMN minimum_wage_rate_snapshot,
    DROP COLUMN cost_pf_percent_used,
    DROP COLUMN cost_esi_percent_used,
    DROP COLUMN cost_gratuity_percent_used,
    DROP COLUMN cost_before_fee_per_worker_snapshot;

DELETE FROM vacancy_type_field_config WHERE field_key IN ('BONUS_PERCENT', 'EL_AMOUNT', 'NIGHT_ALLOWANCE');
