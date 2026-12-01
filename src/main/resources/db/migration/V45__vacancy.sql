-- V45__vacancy.sql
-- New `vacancy` module - Phase 1: the vacancy record itself (DRAFT -> PUBLISHED -> (CANCELLED |
-- COMPLETED), no other transitions), its append-only status history, and the per-vacancy-type
-- dynamic field visibility config the frontend reads to decide which form fields to show.
--
-- Also creates, full schema only (NO service/controller/business logic this round - see each
-- table's own comment below), the four Phase 2 tables that forward-reference vacancy:
-- vacancy_application, vacancy_cancellation, vacancy_cancellation_tier, vacancy_lock_override_log.
-- Their entities will get only the fields/constructors needed to represent a row faithfully until
-- Phase 2 defines the real workflow - see the explicit assumptions called out on each one below.
--
-- Dependency order below matches creation order: company_address (one additive constraint) ->
-- vacancy -> vacancy_status_history -> vacancy_type_field_config -> vacancy_cancellation_tier ->
-- vacancy_cancellation -> vacancy_application -> vacancy_lock_override_log.

-- ---------------------------------------------------------------------------
-- 0. company_address - one additive constraint, needed before vacancy can reference it safely
-- ---------------------------------------------------------------------------
-- vacancy stores BOTH company_id and company_address_id directly (by design - see section 1 below:
-- company_id is the fast tenant-scoping filter column, company_address_id is the specific worksite).
-- That is a deliberate denormalization: company_address_id alone already implies a company via
-- company_address.company_id, so nothing stops the two columns on vacancy from silently disagreeing
-- if application code ever has a bug. A single-column FK on company_address_id cannot catch that.
--
-- This adds a redundant-but-valid UNIQUE(id, company_id) on company_address - redundant because id
-- alone is already the primary key, so this ALTER can never fail against existing data - purely to
-- let vacancy declare a COMPOSITE foreign key (company_address_id, company_id) -> company_address
-- (id, company_id) below. That composite FK makes it structurally impossible to persist a vacancy
-- whose company_address_id belongs to a different company than its own company_id - enforced by
-- Postgres itself, not just by the service-layer "companyAddressId must belong to companyId" check.
-- Zero impact on the entity mapping: company_address_id/company_id stay plain UUID columns on the
-- Vacancy entity either way (no cross-module JPA relationship, per this codebase's standing rule).
ALTER TABLE company_address ADD CONSTRAINT uq_company_address_id_company UNIQUE (id, company_id);

-- ---------------------------------------------------------------------------
-- 1. vacancy
-- ---------------------------------------------------------------------------
-- No soft delete here (unlike most other entities in this codebase): a DRAFT vacancy is hard-deleted
-- (nothing references it yet - its own vacancy_status_history row cascades with it, see section 2),
-- and once PUBLISHED a vacancy is NEVER deleted at all, only cancelled - cancellation is Phase 2, but
-- CANCELLED/COMPLETED already exist as reachable status values here so the state machine needs no
-- schema change when that work lands.
--
-- FIELD LOCKING (enforced by VacancyService at the application layer, re-validated against a
-- pessimistically-locked fresh row on every update - the DB schema below only enforces what it
-- structurally can). For the next stage's implementer, the authoritative tiers are:
--   Tier 1 (locks the moment status becomes PUBLISHED): vacancy_type, designation_id,
--     company_address_id, shift_start_time, shift_end_time, lunch_duration_minutes, lunch_paid,
--     food_provided, week_off_days, overtime_allowed, overtime_rate_multiplier, payout_frequency,
--     bonus_percent, el_amount, transport_safety_confirmed.
--   Tier 2 (locks only once PUBLISHED *and* first_applicant_at is non-null): trial_period_days,
--     trial_period_paid, minimum_rating, night_allowance_amount, start_date.
--   Directional, forever once PUBLISHED (both tiers are moot while DRAFT - a DRAFT value may move
--   either way): pay_rate (increase-only), headcount_required (increase-only, never below
--   headcount_filled), end_date (extend-only, never earlier). These compare against the row's OWN
--   previous persisted value, which a static CHECK constraint cannot express in Postgres without a
--   trigger - left to VacancyService, not modeled here.
--   System-maintained only, never directly settable by any update request: headcount_filled.
--
-- first_applicant_at is the nullable timestamp column that gates Tier 2 (set by Phase 2's
-- direct-assign logic, never queried from vacancy_application this phase - it stays NULL throughout
-- Phase 1, but the column must exist now so the gating code in VacancyService has something real to
-- read). published_at and the five cost-preview snapshot columns are stamped once, at the moment
-- PUBLISHED is first reached, and never change again afterward even if the underlying platform rates
-- change later - see VacancyService.publish's cost-calculation step for how they are derived
-- (kept in its own VacancyCostCalculator, independently unit-tested).
--
-- shift_start_time/shift_end_time are plain TIME-of-day values (recurring daily, not tied to a
-- calendar date) - isNightShift is computed from them at publish time against a hardcoded 22:00-06:00
-- window (a private constant in VacancyService; belongs in a real settings table once one exists -
-- there is no vacancy_setting table yet, so nothing is persisted here for the window itself).
--
-- week_off_days is a native Postgres text array (same pattern already used by
-- worker_face_enrollment.embedding, V25) rather than a join table or CSV string - a small,
-- order-independent set of day names with no need for its own referential identity.
CREATE TABLE vacancy (
    id                             UUID           PRIMARY KEY,
    vacancy_code                   VARCHAR(20)    NOT NULL,
    company_id                     UUID           NOT NULL,
    company_address_id             UUID           NOT NULL,
    designation_id                 UUID           NOT NULL REFERENCES designation (id) ON DELETE RESTRICT,
    vacancy_type                   VARCHAR(20)    NOT NULL,
    status                         VARCHAR(20)    NOT NULL DEFAULT 'DRAFT',
    headcount_required             INT            NOT NULL,
    headcount_filled               INT            NOT NULL DEFAULT 0,
    pay_rate                       NUMERIC(10, 2) NOT NULL,
    start_date                     DATE           NOT NULL,
    end_date                       DATE           NOT NULL,
    shift_start_time               TIME           NOT NULL,
    shift_end_time                 TIME           NOT NULL,
    lunch_duration_minutes         INT            NOT NULL DEFAULT 0,
    lunch_paid                     BOOLEAN        NOT NULL DEFAULT FALSE,
    food_provided                  BOOLEAN        NOT NULL DEFAULT FALSE,
    week_off_days                  VARCHAR(10)[]  NOT NULL DEFAULT '{}',
    overtime_allowed               BOOLEAN        NOT NULL DEFAULT FALSE,
    overtime_rate_multiplier       NUMERIC(5, 2),
    payout_frequency               VARCHAR(20),
    bonus_percent                  NUMERIC(5, 2),
    el_amount                      NUMERIC(10, 2),
    transport_safety_confirmed     BOOLEAN        NOT NULL DEFAULT FALSE,
    trial_period_days              INT,
    trial_period_paid              BOOLEAN        NOT NULL DEFAULT FALSE,
    minimum_rating                 NUMERIC(2, 1),
    night_allowance_amount         NUMERIC(10, 2),
    first_applicant_at             TIMESTAMPTZ,
    published_at                   TIMESTAMPTZ,
    minimum_wage_rate_snapshot     NUMERIC(10, 2),
    cost_pf_percent_used           NUMERIC(5, 2),
    cost_esi_percent_used          NUMERIC(5, 2),
    cost_platform_fee_percent_used NUMERIC(5, 2),
    cost_gst_percent_used          NUMERIC(5, 2),
    cost_total_per_worker_snapshot NUMERIC(10, 2),
    created_at                     TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at                     TIMESTAMPTZ    NOT NULL DEFAULT now(),
    created_by                     VARCHAR(100)   DEFAULT 'system',
    updated_by                     VARCHAR(100),
    version                        BIGINT         NOT NULL DEFAULT 0,
    CONSTRAINT uq_vacancy_code UNIQUE (vacancy_code),
    CONSTRAINT fk_vacancy_company FOREIGN KEY (company_id) REFERENCES company (id) ON DELETE RESTRICT,
    -- Composite FK, not a plain single-column one - see section 0's comment above for why.
    CONSTRAINT fk_vacancy_company_address FOREIGN KEY (company_address_id, company_id)
        REFERENCES company_address (id, company_id) ON DELETE RESTRICT,
    -- Structural guards only (never go negative, filled can never exceed required, end can never
    -- precede start) - the *directional* monotonicity rules from the business spec are enforced at
    -- the application layer only, see the comment above.
    CONSTRAINT chk_vacancy_headcount_required_positive CHECK (headcount_required > 0),
    CONSTRAINT chk_vacancy_headcount_filled_range CHECK (headcount_filled >= 0 AND headcount_filled <= headcount_required),
    CONSTRAINT chk_vacancy_pay_rate_positive CHECK (pay_rate > 0),
    CONSTRAINT chk_vacancy_end_date_after_start CHECK (end_date >= start_date),
    CONSTRAINT chk_vacancy_lunch_duration_non_negative CHECK (lunch_duration_minutes >= 0),
    CONSTRAINT chk_vacancy_trial_period_days_non_negative CHECK (trial_period_days IS NULL OR trial_period_days >= 0),
    CONSTRAINT chk_vacancy_bonus_percent_non_negative CHECK (bonus_percent IS NULL OR bonus_percent >= 0),
    CONSTRAINT chk_vacancy_el_amount_non_negative CHECK (el_amount IS NULL OR el_amount >= 0),
    CONSTRAINT chk_vacancy_night_allowance_non_negative CHECK (night_allowance_amount IS NULL OR night_allowance_amount >= 0),
    CONSTRAINT chk_vacancy_overtime_rate_multiplier_non_negative CHECK (overtime_rate_multiplier IS NULL OR overtime_rate_multiplier >= 0),
    CONSTRAINT chk_vacancy_minimum_rating_non_negative CHECK (minimum_rating IS NULL OR minimum_rating >= 0),
    -- Tier 2's gating signal can only ever be set after publish - see first_applicant_at's comment.
    CONSTRAINT chk_vacancy_first_applicant_requires_published CHECK (first_applicant_at IS NULL OR published_at IS NOT NULL)
);
CREATE INDEX idx_vacancy_company_id ON vacancy (company_id);
CREATE INDEX idx_vacancy_company_address_id ON vacancy (company_address_id);
CREATE INDEX idx_vacancy_designation_id ON vacancy (designation_id);
CREATE INDEX idx_vacancy_status ON vacancy (status);

-- Backs Vacancy.vacancyCode generation (VAC + 7-digit zero-padded sequence value, formatted in
-- VacancyService, not here) - a plain sequence, not an identity column, same exact mechanism as
-- company_code_seq/worker_code_seq (see V37__company.sql / V22__worker.sql).
CREATE SEQUENCE vacancy_code_seq START WITH 1 INCREMENT BY 1;

-- ---------------------------------------------------------------------------
-- 2. vacancy_status_history
-- ---------------------------------------------------------------------------
-- Append-only, mirrors company_status_history (V37) field-for-field, including the "who did this"
-- admin snapshot (changed_by_admin_id/changed_by_admin_email - ON DELETE SET NULL + email snapshot,
-- never lose the history fact just because the admin who made the change later left).
--
-- ON DELETE CASCADE here specifically (unlike every other vacancy_id FK in this file, which is
-- RESTRICT) - a hard-deleted DRAFT vacancy's own history row has no reason to survive it; nothing
-- else ever references a vacancy_status_history row.
CREATE TABLE vacancy_status_history (
    id                     UUID        PRIMARY KEY,
    vacancy_id             UUID        NOT NULL REFERENCES vacancy (id) ON DELETE CASCADE,
    from_status            VARCHAR(20),
    to_status              VARCHAR(20) NOT NULL,
    reason                 VARCHAR(500),
    changed_by_admin_id    UUID REFERENCES admin_user (id) ON DELETE SET NULL,
    changed_by_admin_email VARCHAR(320),
    created_at             TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at             TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by             VARCHAR(100) DEFAULT 'system',
    updated_by             VARCHAR(100),
    version                BIGINT      NOT NULL DEFAULT 0
);
CREATE INDEX idx_vacancy_status_history_vacancy_id_created_at ON vacancy_status_history (vacancy_id, created_at DESC);

-- ---------------------------------------------------------------------------
-- 3. vacancy_type_field_config
-- ---------------------------------------------------------------------------
-- Pure config data for the FRONTEND: per (vacancy_type, field_key), whether that field should be
-- shown on the create/edit form (visible) and what value to pre-fill when hidden (default_value).
-- The backend does NOT enforce visibility as a validation rule - a hidden field's submitted value is
-- still accepted; only its default is served back to the frontend when hidden. Every (vacancy_type,
-- field_key) pair always has exactly one row (plain UNIQUE, not partial - there is no concept of an
-- inactive/historical version of a config row here, unlike minimum_wage_rate/platform_rate - a row is
-- upserted in place, never superseded).
--
-- field_key values (7): OVERTIME_TERMS -> overtime_allowed/overtime_rate_multiplier,
-- BONUS_PERCENT -> bonus_percent, EL_AMOUNT -> el_amount, PAYOUT_FREQUENCY -> payout_frequency,
-- NIGHT_ALLOWANCE -> night_allowance_amount, TRIAL_PERIOD -> trial_period_days/trial_period_paid,
-- WEEK_OFF_DAYS -> week_off_days.
CREATE TABLE vacancy_type_field_config (
    id            UUID         PRIMARY KEY,
    vacancy_type  VARCHAR(20)  NOT NULL,
    field_key     VARCHAR(30)  NOT NULL,
    visible       BOOLEAN      NOT NULL DEFAULT TRUE,
    default_value VARCHAR(255),
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_by    VARCHAR(100) DEFAULT 'system',
    updated_by    VARCHAR(100),
    version       BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT uq_vacancy_type_field_config_type_key UNIQUE (vacancy_type, field_key)
);

-- Seed: all 4 vacancy types x all 7 field keys = 28 rows, every one starting visible with no default
-- value (the safe "show everything, pre-fill nothing" starting point) - generated as a cross join
-- instead of 28 hand-written rows to make the full combinatorial coverage obviously correct at a
-- glance, with zero risk of a missed or duplicated pair.
INSERT INTO vacancy_type_field_config (id, vacancy_type, field_key, visible, default_value, created_at, updated_at, created_by, version)
SELECT gen_random_uuid(), t.vacancy_type, k.field_key, TRUE, NULL, now(), now(), 'system', 0
FROM (VALUES ('SALARY'), ('DAILY'), ('HOURLY'), ('PIECE_RATE')) AS t (vacancy_type)
CROSS JOIN (VALUES
    ('OVERTIME_TERMS'), ('BONUS_PERCENT'), ('EL_AMOUNT'), ('PAYOUT_FREQUENCY'),
    ('NIGHT_ALLOWANCE'), ('TRIAL_PERIOD'), ('WEEK_OFF_DAYS')
) AS k (field_key);

-- ---------------------------------------------------------------------------
-- 4. vacancy_cancellation_tier - OUT OF SCOPE this round (Phase 2). Full schema only, no service, no
--    controller, no business logic, no seed data - the real tiering policy (what determines which
--    tier applies: days before start? headcount already filled? something else?) is not specified yet
--    and is deliberately NOT guessed here. This is a conservative placeholder shape only - a named,
--    percentage-based policy row, mirroring the minimal common shape of minimum_wage_rate/
--    platform_rate (name + percent + status) without presuming the tiering dimension, which a later
--    migration can add once Phase 2 defines it. Confirm the real design before building on this.
-- ---------------------------------------------------------------------------
CREATE TABLE vacancy_cancellation_tier (
    id          UUID          PRIMARY KEY,
    name        VARCHAR(150)  NOT NULL,
    fee_percent NUMERIC(5, 2) NOT NULL,
    status      VARCHAR(20)   NOT NULL DEFAULT 'ACTIVE',
    created_at  TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ   NOT NULL DEFAULT now(),
    created_by  VARCHAR(100)  DEFAULT 'system',
    updated_by  VARCHAR(100),
    version     BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT uq_vacancy_cancellation_tier_name UNIQUE (name),
    CONSTRAINT chk_vacancy_cancellation_tier_fee_percent_non_negative CHECK (fee_percent >= 0)
);

-- ---------------------------------------------------------------------------
-- 5. vacancy_cancellation - OUT OF SCOPE this round (Phase 2). Full schema only, same caveat as
--    vacancy_cancellation_tier above. One row per vacancy (UNIQUE vacancy_id) - a vacancy can only
--    ever be cancelled once, since CANCELLED is a terminal state with no transition out of it.
--    tier_id is nullable: a cancellation before any worker joined may reasonably carry no fee tier at
--    all (free cancellation) - NULL is treated as "no fee", not as "not yet decided".
-- ---------------------------------------------------------------------------
CREATE TABLE vacancy_cancellation (
    id                    UUID        PRIMARY KEY,
    vacancy_id            UUID        NOT NULL REFERENCES vacancy (id) ON DELETE RESTRICT,
    tier_id               UUID REFERENCES vacancy_cancellation_tier (id) ON DELETE RESTRICT,
    reason                VARCHAR(500),
    cancelled_by_admin_id UUID REFERENCES admin_user (id) ON DELETE SET NULL,
    created_at            TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at            TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by            VARCHAR(100) DEFAULT 'system',
    updated_by            VARCHAR(100),
    version               BIGINT      NOT NULL DEFAULT 0,
    CONSTRAINT uq_vacancy_cancellation_vacancy_id UNIQUE (vacancy_id)
);
CREATE INDEX idx_vacancy_cancellation_tier_id ON vacancy_cancellation (tier_id);

-- ---------------------------------------------------------------------------
-- 6. vacancy_application - OUT OF SCOPE this round (Phase 2). Full schema only, same caveat as
--    section 4. Represents one worker's application-or-assignment against one vacancy; status is a
--    plain VARCHAR (no CHECK enumerating its values, consistent with every other status column in
--    this schema - the Java enum is the single source of truth, not the DB) with only 'ACCEPTED'
--    given meaning here since that is the only value the business rules above actually name (the
--    partial unique index below). assigned_by_admin_id/responded_at are a conservative guess at what
--    Phase 2's direct-assign flow will need to record - confirm the real workflow before building on
--    this (e.g. whether an application ever has a true "pending" state at all, or direct-assign
--    always writes an already-decided row).
-- ---------------------------------------------------------------------------
CREATE TABLE vacancy_application (
    id                   UUID        PRIMARY KEY,
    vacancy_id           UUID        NOT NULL REFERENCES vacancy (id) ON DELETE RESTRICT,
    worker_id            UUID        NOT NULL REFERENCES worker (id) ON DELETE RESTRICT,
    status               VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    assigned_by_admin_id UUID REFERENCES admin_user (id) ON DELETE SET NULL,
    responded_at         TIMESTAMPTZ,
    created_at           TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at           TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by           VARCHAR(100) DEFAULT 'system',
    updated_by           VARCHAR(100),
    version              BIGINT      NOT NULL DEFAULT 0
);
CREATE INDEX idx_vacancy_application_vacancy_id ON vacancy_application (vacancy_id);
CREATE INDEX idx_vacancy_application_worker_id ON vacancy_application (worker_id);
-- A worker may have several historical rows against the same vacancy (withdrawn/rejected then
-- re-applied) but only one ACCEPTED at a time - partial unique index, same mechanism as every other
-- date/status-scoped uniqueness rule in this schema (e.g. uq_minimum_wage_rate_state_category_effective_active).
CREATE UNIQUE INDEX uq_vacancy_application_vacancy_worker_accepted
    ON vacancy_application (vacancy_id, worker_id) WHERE status = 'ACCEPTED';

-- ---------------------------------------------------------------------------
-- 7. vacancy_lock_override_log - OUT OF SCOPE this round (Phase 2). Full schema only, same caveat as
--    section 4. An audit trail row for the (not-yet-built) ability for a sufficiently-permissioned
--    admin to deliberately override one of the field-locking rules in section 1. reason is NOT NULL -
--    an override log entry with no recorded justification would defeat its own audit purpose, so this
--    one field is treated as a structural requirement rather than a guessed business rule.
-- ---------------------------------------------------------------------------
CREATE TABLE vacancy_lock_override_log (
    id                     UUID         PRIMARY KEY,
    vacancy_id             UUID         NOT NULL REFERENCES vacancy (id) ON DELETE RESTRICT,
    field_name             VARCHAR(100) NOT NULL,
    old_value              VARCHAR(500),
    new_value               VARCHAR(500),
    reason                  VARCHAR(500) NOT NULL,
    overridden_by_admin_id  UUID REFERENCES admin_user (id) ON DELETE SET NULL,
    created_at              TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at              TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_by              VARCHAR(100) DEFAULT 'system',
    updated_by              VARCHAR(100),
    version                 BIGINT       NOT NULL DEFAULT 0
);
CREATE INDEX idx_vacancy_lock_override_log_vacancy_id ON vacancy_lock_override_log (vacancy_id);
