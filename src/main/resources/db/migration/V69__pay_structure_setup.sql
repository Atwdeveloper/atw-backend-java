-- V69__pay_structure_setup.sql
-- Payroll redesign, step 1b (docs/payroll-redesign-plan.md §4.1, §9.2, §14): Pay Structures. One "recipe" per
-- vacancy type (Salary, Daily, Hourly, Piece Rate) that says how the pay rate is split (Pay Rate Breakup), which
-- benefits sit inside it or on top (Benefits), and what is paid per event (Extra Pay). Like statutory (V68),
-- everything is versioned: an admin edits a DRAFT, then activates it from a date; an ACTIVE version is never
-- edited again, so a vacancy published on version 3 keeps version 3.
--
--   pay_structure                      one recipe; version 1 of the app has one per vacancy type
--   pay_structure_version              one version of a recipe: DRAFT (at most one) or ACTIVE (from a date)
--   pay_component                      the IDENTITY of a component, e.g. "Basic Pay" - the same across versions
--   pay_structure_component            that component's settings inside one version: name, method, value, limits
--   pay_component_base_item            the "Of which components?" ticks: which components a component is worked
--                                      out on (e.g. HRA = 50% of Basic Pay)
--   pay_structure_component_statutory  the EPF / ESIC / Gratuity ticks: a row means "ticked"
--   pay_structure_statutory_category   the switch row "Statutory that applies to this type": no row = off
--
-- For a developer coming from Laravel: there are no Eloquent-style relations here. Every link is a plain UUID
-- column with a real FOREIGN KEY, and the Java entities hold the UUID only (no @ManyToOne), exactly like V68.
-- Nothing cascades on delete: the services delete children first, explicitly, so a delete never removes more
-- than the code intended.
--
-- Name and payslip name live on pay_structure_component (per version), not on the identity: a rename from a
-- version leaves older versions, and the payslips printed from them, untouched (plan §9.2, 19 Dec).
--
-- Enum-like VARCHAR columns carry no CHECK listing their values - the Java enums are the single source of
-- truth, as in every other table in this schema. The few CHECKs below that DO name values only tie columns
-- together ("the kind matches the section", "only Overtime has starts-after hours"), which plan §9.2 asks for.
-- There is deliberately NO unique index on component names: Copy may legitimately bring in a clashing name,
-- which the rule checker then reports as a block until it is fixed (plan §11 rule 8).
--
-- The file runs in this order (Flyway runs the whole file in ONE transaction, so any failure undoes all of it):
--   1. move the old pay_component tables aside (renamed legacy_*; the old engine still reads them until 1f);
--   2. create the 7 new tables;
--   3. seed version 1 of the 4 Pay Structures (effective 01-Jan-2026);
--   4. delete the 6 permission codes of the old pay-components admin API, which this step deletes;
--   5. add the 2 legal limits Activate needs, as dated payroll_rate rows (moved into Payroll Settings in 1c).

-- ---------------------------------------------------------------------------------------------------------------
-- 1. Move the old design aside (plan §9.2 "Name clash", §14). Nothing is deleted: the old engine keeps reading
--    these tables until step 1f (PayComponentLookupService -> VacancyService.publish and PayrollCreditService),
--    which drops them together with the old engine.
-- ---------------------------------------------------------------------------------------------------------------
ALTER TABLE pay_component RENAME TO legacy_pay_component;
ALTER TABLE pay_component_statutory_mapping RENAME TO legacy_pay_component_statutory_mapping;

-- PostgreSQL does not rename a table's constraints and indexes together with the table (same as V8). Rename
-- them, so the new pay_component table below gets the plain names (pay_component_pkey, not pay_component_pkey1).
-- Renaming a primary-key or unique constraint renames its index too. PostgreSQL 18's automatic NOT NULL
-- constraint names are left alone on purpose: they don't exist on PostgreSQL 15-17, which Azure may run, so a
-- rename by fixed name would fail there.
ALTER TABLE legacy_pay_component RENAME CONSTRAINT pay_component_pkey TO legacy_pay_component_pkey;
ALTER TABLE legacy_pay_component RENAME CONSTRAINT uq_pay_component_code TO uq_legacy_pay_component_code;
ALTER TABLE legacy_pay_component_statutory_mapping
    RENAME CONSTRAINT pay_component_statutory_mapping_pkey TO legacy_pay_component_statutory_mapping_pkey;
ALTER TABLE legacy_pay_component_statutory_mapping
    RENAME CONSTRAINT pay_component_statutory_mapping_pay_component_id_fkey
    TO legacy_pay_component_statutory_mapping_pay_component_id_fkey;
-- A plain unique index, not a constraint, so it needs ALTER INDEX. The full "legacy_" name would be 68
-- characters; PostgreSQL's limit is 63.
ALTER INDEX uq_pay_comp_statutory_mapping_component_head_effective_active
    RENAME TO uq_legacy_pay_comp_stat_map_component_head_effective_active;

-- ---------------------------------------------------------------------------------------------------------------
-- 2. The 7 new tables.
-- ---------------------------------------------------------------------------------------------------------------

-- One recipe. company_id and vacancy_id are for Phase 3 (a company's or a vacancy's own recipe) and are always
-- NULL in step 1b, so there is one global recipe per vacancy type (the partial unique index below).
CREATE TABLE pay_structure (
    id            UUID         PRIMARY KEY,
    vacancy_type  VARCHAR(20)  NOT NULL,
    company_id    UUID         REFERENCES company (id) ON DELETE RESTRICT,
    vacancy_id    UUID         REFERENCES vacancy (id) ON DELETE RESTRICT,
    name          VARCHAR(100) NOT NULL,
    status        VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE',
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_by    VARCHAR(100) DEFAULT 'system',
    updated_by    VARCHAR(100),
    version       BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT chk_pay_structure_name_not_blank CHECK (btrim(name) <> '')
);
-- "One per vacancy type while company and vacancy are null" (plan §9.2).
CREATE UNIQUE INDEX uq_pay_structure_global_type ON pay_structure (vacancy_type)
    WHERE company_id IS NULL AND vacancy_id IS NULL;

-- One version of a recipe. A DRAFT has no date and was never activated; an ACTIVE version always has its date
-- and activation time (activated_by stays NULL for the seeds, which the screens show as "System"). The two state
-- CHECKs tie the fields to the states without listing every state value (the V68 convention).
CREATE TABLE pay_structure_version (
    id                UUID         PRIMARY KEY,
    pay_structure_id  UUID         NOT NULL REFERENCES pay_structure (id) ON DELETE RESTRICT,
    version_no        INTEGER      NOT NULL,
    state             VARCHAR(20)  NOT NULL,
    effective_from    DATE,
    activated_at      TIMESTAMPTZ,
    activated_by      UUID         REFERENCES admin_user (id) ON DELETE SET NULL,
    note              VARCHAR(500),
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_by        VARCHAR(100) DEFAULT 'system',
    updated_by        VARCHAR(100),
    version           BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT uq_pay_structure_version_structure_no UNIQUE (pay_structure_id, version_no),
    CONSTRAINT chk_pay_structure_version_no_positive CHECK (version_no > 0),
    CONSTRAINT chk_pay_structure_version_draft_fields
        CHECK (state <> 'DRAFT' OR (effective_from IS NULL AND activated_at IS NULL AND activated_by IS NULL)),
    CONSTRAINT chk_pay_structure_version_active_fields
        CHECK (state <> 'ACTIVE' OR (effective_from IS NOT NULL AND activated_at IS NOT NULL))
);
-- At most one DRAFT per recipe, and at most one ACTIVE version per recipe per date (plan §9.2).
CREATE UNIQUE INDEX uq_pay_structure_version_one_draft ON pay_structure_version (pay_structure_id)
    WHERE state = 'DRAFT';
CREATE UNIQUE INDEX uq_pay_structure_version_active_date ON pay_structure_version (pay_structure_id, effective_from)
    WHERE state = 'ACTIVE';

-- The identity of a component, the same across versions: bases, company values, vacancy locks and reports all
-- point here, so a rename never breaks a link. Section and kind never change. Built-ins (Basic Pay, Statutory
-- Bonus, Overtime Pay, ...) are created once per recipe by the system; "+ Add" makes the three plain kinds.
CREATE TABLE pay_component (
    id                UUID         PRIMARY KEY,
    pay_structure_id  UUID         NOT NULL REFERENCES pay_structure (id) ON DELETE RESTRICT,
    section           VARCHAR(30)  NOT NULL,
    component_kind    VARCHAR(40)  NOT NULL,
    built_in          BOOLEAN      NOT NULL,
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_by        VARCHAR(100) DEFAULT 'system',
    updated_by        VARCHAR(100),
    version           BIGINT       NOT NULL DEFAULT 0,
    -- Looks redundant next to the primary key, but it is what the composite foreign key on
    -- pay_structure_component points at, so a version row can never claim another section or kind.
    CONSTRAINT uq_pay_component_id_section_kind UNIQUE (id, section, component_kind),
    -- "A CHECK that the kind matches the section" (plan §9.2): the one place that lists the kinds.
    CONSTRAINT chk_pay_component_kind_section CHECK (
        (section = 'PAY_RATE_BREAKUP' AND component_kind IN ('BASIC_PAY', 'BALANCE_OF_PAY_RATE', 'ALLOWANCE'))
        OR (section = 'BENEFITS' AND component_kind IN ('STATUTORY_BONUS', 'EARNED_LEAVE', 'OTHER_BENEFIT'))
        OR (section = 'EXTRA_PAY' AND component_kind IN ('OVERTIME_PAY', 'NIGHT_ALLOWANCE', 'WEEK_OFF_WORK_PAY',
                                                         'FESTIVAL_PAY', 'CANCELLATION_COMPENSATION',
                                                         'OTHER_EXTRA_PAY'))),
    -- Every kind except the three plain ones is a built-in.
    CONSTRAINT chk_pay_component_built_in
        CHECK (built_in = (component_kind NOT IN ('ALLOWANCE', 'OTHER_BENEFIT', 'OTHER_EXTRA_PAY')))
);
-- "One row per built-in kind per structure" (plan §9.2): a recipe can never get a second Basic Pay.
CREATE UNIQUE INDEX uq_pay_component_structure_built_in_kind ON pay_component (pay_structure_id, component_kind)
    WHERE built_in;
CREATE INDEX idx_pay_component_structure ON pay_component (pay_structure_id);

-- One component's settings inside one version. section and component_kind are copies of the identity's (the
-- composite foreign key keeps them equal), so the CHECKs below can read them: a CHECK can only see its own row.
CREATE TABLE pay_structure_component (
    id                          UUID           PRIMARY KEY,
    pay_structure_version_id    UUID           NOT NULL REFERENCES pay_structure_version (id) ON DELETE RESTRICT,
    pay_component_id            UUID           NOT NULL,
    section                     VARCHAR(30)    NOT NULL,
    component_kind              VARCHAR(40)    NOT NULL,
    name                        VARCHAR(100)   NOT NULL,
    payslip_name                VARCHAR(100)   NOT NULL,
    active                      BOOLEAN        NOT NULL,
    display_order               INTEGER        NOT NULL,
    calculation_method          VARCHAR(30),
    value                       NUMERIC(14, 4),
    inside_pay_rate             BOOLEAN        NOT NULL,
    company_min                 NUMERIC(14, 4),
    company_max                 NUMERIC(14, 4),
    counts_as_wages             BOOLEAN        NOT NULL,
    apply_bonus_ceiling         BOOLEAN        NOT NULL DEFAULT FALSE,
    paid_when                   VARCHAR(30),
    starts_after_hours_default  INTEGER,
    starts_after_hours_min      INTEGER,
    starts_after_hours_max      INTEGER,
    created_at                  TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at                  TIMESTAMPTZ    NOT NULL DEFAULT now(),
    created_by                  VARCHAR(100)   DEFAULT 'system',
    updated_by                  VARCHAR(100),
    version                     BIGINT         NOT NULL DEFAULT 0,
    CONSTRAINT fk_pay_structure_component_identity FOREIGN KEY (pay_component_id, section, component_kind)
        REFERENCES pay_component (id, section, component_kind) ON DELETE RESTRICT,
    CONSTRAINT uq_pay_structure_component_version_component UNIQUE (pay_structure_version_id, pay_component_id),
    CONSTRAINT chk_pay_structure_component_name_not_blank CHECK (btrim(name) <> ''),
    CONSTRAINT chk_pay_structure_component_payslip_name_not_blank CHECK (btrim(payslip_name) <> ''),
    CONSTRAINT chk_pay_structure_component_display_order_positive CHECK (display_order > 0),
    -- Only the Balance of Pay Rate and Cancellation Compensation have no method, and so no value (plan §9.2).
    CONSTRAINT chk_pay_structure_component_method_presence
        CHECK ((calculation_method IS NULL) = (component_kind IN ('BALANCE_OF_PAY_RATE', 'CANCELLATION_COMPENSATION'))),
    CONSTRAINT chk_pay_structure_component_value_presence CHECK ((value IS NULL) = (calculation_method IS NULL)),
    CONSTRAINT chk_pay_structure_component_value_not_negative CHECK (value IS NULL OR value >= 0),
    -- Company limits come as a pair, exist exactly on Benefits and Extra Pay (not Cancellation Compensation),
    -- and always hold the default: lower <= default <= upper, never below 0 (plan §9.2).
    CONSTRAINT chk_pay_structure_component_limits_pair CHECK ((company_min IS NULL) = (company_max IS NULL)),
    CONSTRAINT chk_pay_structure_component_limits_presence
        CHECK ((company_min IS NULL) = (section = 'PAY_RATE_BREAKUP' OR component_kind = 'CANCELLATION_COMPENSATION')),
    CONSTRAINT chk_pay_structure_component_limits_order
        CHECK (company_min IS NULL OR (company_min >= 0 AND company_min <= value AND value <= company_max)),
    -- The Pay Rate Breakup is always inside the pay rate; Extra Pay is always on top; and anything inside the
    -- rate is a percentage (the balance excepted), so the 100% check can work (plan §9.2, §4.1).
    CONSTRAINT chk_pay_structure_component_breakup_inside CHECK (section <> 'PAY_RATE_BREAKUP' OR inside_pay_rate),
    CONSTRAINT chk_pay_structure_component_extra_on_top CHECK (section <> 'EXTRA_PAY' OR NOT inside_pay_rate),
    CONSTRAINT chk_pay_structure_component_inside_is_percent
        CHECK (NOT inside_pay_rate OR component_kind = 'BALANCE_OF_PAY_RATE'
               OR calculation_method IN ('PCT_OF_PAY_RATE', 'PCT_OF_COMPONENTS')),
    -- The "Apply the government ceiling" tick exists only on Statutory Bonus.
    CONSTRAINT chk_pay_structure_component_ceiling_bonus_only
        CHECK (NOT apply_bonus_ceiling OR component_kind = 'STATUTORY_BONUS'),
    -- Only an Other Extra Pay picks its event under "Paid when"; a built-in's event comes from its kind.
    CONSTRAINT chk_pay_structure_component_paid_when CHECK ((paid_when IS NULL) = (component_kind <> 'OTHER_EXTRA_PAY')),
    -- Only Overtime Pay has "starts after" hours: all three or none, whole hours, lower <= default <= upper <= 24
    -- (plan §9.2, §11 rule 11).
    CONSTRAINT chk_pay_structure_component_starts_after_overtime_only
        CHECK ((component_kind = 'OVERTIME_PAY') = (starts_after_hours_default IS NOT NULL)),
    CONSTRAINT chk_pay_structure_component_starts_after_all_or_none
        CHECK ((starts_after_hours_default IS NULL) = (starts_after_hours_min IS NULL)
               AND (starts_after_hours_default IS NULL) = (starts_after_hours_max IS NULL)),
    CONSTRAINT chk_pay_structure_component_starts_after_range
        CHECK (starts_after_hours_default IS NULL
               OR (starts_after_hours_min >= 0 AND starts_after_hours_min <= starts_after_hours_default
                   AND starts_after_hours_default <= starts_after_hours_max AND starts_after_hours_max <= 24)),
    -- Cancellation Compensation is not wages (plan §4.1, spec §6.6).
    CONSTRAINT chk_pay_structure_component_cancellation_not_wages
        CHECK (component_kind <> 'CANCELLATION_COMPENSATION' OR NOT counts_as_wages)
);
CREATE INDEX idx_pay_structure_component_identity ON pay_structure_component (pay_component_id);

-- One tick under "Of which components?". It points at the IDENTITY of the base component, never its name, so a
-- rename never breaks a base. The order is not stored: names are always shown in calculation order.
CREATE TABLE pay_component_base_item (
    id                          UUID         PRIMARY KEY,
    pay_structure_component_id  UUID         NOT NULL REFERENCES pay_structure_component (id) ON DELETE RESTRICT,
    base_pay_component_id       UUID         NOT NULL REFERENCES pay_component (id) ON DELETE RESTRICT,
    created_at                  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at                  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_by                  VARCHAR(100) DEFAULT 'system',
    updated_by                  VARCHAR(100),
    version                     BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT uq_pay_component_base_item_component_base UNIQUE (pay_structure_component_id, base_pay_component_id)
);
CREATE INDEX idx_pay_component_base_item_base ON pay_component_base_item (base_pay_component_id);

-- One statutory tick: this component is part of that category's base (plan §4.1 "Tick columns").
CREATE TABLE pay_structure_component_statutory (
    id                          UUID         PRIMARY KEY,
    pay_structure_component_id  UUID         NOT NULL REFERENCES pay_structure_component (id) ON DELETE RESTRICT,
    statutory_category_id       UUID         NOT NULL REFERENCES statutory_category (id) ON DELETE RESTRICT,
    created_at                  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at                  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_by                  VARCHAR(100) DEFAULT 'system',
    updated_by                  VARCHAR(100),
    version                     BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT uq_pay_structure_component_statutory_component_category
        UNIQUE (pay_structure_component_id, statutory_category_id)
);
CREATE INDEX idx_pay_structure_component_statutory_category ON pay_structure_component_statutory (statutory_category_id);

-- "Statutory that applies to this type": one row per category the version decided about. No row means off, so a
-- category an admin creates later starts OFF in every version until someone switches it on.
CREATE TABLE pay_structure_statutory_category (
    id                        UUID         PRIMARY KEY,
    pay_structure_version_id  UUID         NOT NULL REFERENCES pay_structure_version (id) ON DELETE RESTRICT,
    statutory_category_id     UUID         NOT NULL REFERENCES statutory_category (id) ON DELETE RESTRICT,
    enabled                   BOOLEAN      NOT NULL,
    created_at                TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at                TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_by                VARCHAR(100) DEFAULT 'system',
    updated_by                VARCHAR(100),
    version                   BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT uq_pay_structure_statutory_category_version_category
        UNIQUE (pay_structure_version_id, statutory_category_id)
);
CREATE INDEX idx_pay_structure_statutory_category_category ON pay_structure_statutory_category (statutory_category_id);

-- ---------------------------------------------------------------------------------------------------------------
-- 3. Seeds: version 1 of each recipe, ACTIVE from 01-Jan-2026, exactly the plan §4.1 "Starting data" tables.
--    Daily, Hourly and Piece Rate are the same, except that Piece Rate has no Overtime Pay at all (no row and no
--    identity, spec §3.6). Salary differs only in Benefits: Bonus and Earned Leave are on top, with wider limits.
--    The EPF / ESIC / Gratuity ticks sit on Basic Pay, Week-off Work Pay and Festival Pay, which also count as
--    wages; the switch row turns all three categories on. Display order is 1, 2, 3, ... inside each section.
--    Placeholders the PO may change on the screen later: Overtime 1x-3x and "starts after" 1 h (0-4), Night
--    Allowance 0, Week-off 1x, Festival 1x-3x, Salary EL 1.25-3 days (plan §4.1).
-- ---------------------------------------------------------------------------------------------------------------
DO $$
DECLARE
    epf         UUID;
    esic        UUID;
    gratuity    UUID;
    seed_note   CONSTANT VARCHAR := 'Seeded from the spec (§2.1, §2.3, §3.1)';
    t           VARCHAR;
    type_label  VARCHAR;
    salary      BOOLEAN;
    has_ot      BOOLEAN;
    x           INT;      -- 1 when the type has Overtime Pay (it takes Extra Pay order 1), else 0
    s_id        UUID;     -- the pay_structure
    v_id        UUID;     -- its version 1
    -- identities (pay_component)
    basic       UUID;
    hra         UUID;
    balance     UUID;
    bonus       UUID;
    el          UUID;
    overtime    UUID;
    night       UUID;
    week_off    UUID;
    festival    UUID;
    cancel      UUID;
    -- their rows in version 1 (pay_structure_component)
    r_basic     UUID;
    r_hra       UUID;
    r_balance   UUID;
    r_bonus     UUID;
    r_el        UUID;
    r_overtime  UUID;
    r_night     UUID;
    r_week_off  UUID;
    r_festival  UUID;
    r_cancel    UUID;
BEGIN
    SELECT id INTO epf FROM statutory_category WHERE code = 'EPF';
    SELECT id INTO esic FROM statutory_category WHERE code = 'ESIC';
    SELECT id INTO gratuity FROM statutory_category WHERE code = 'GRATUITY';
    IF epf IS NULL OR esic IS NULL OR gratuity IS NULL THEN
        RAISE EXCEPTION 'V69 needs the statutory categories EPF, ESIC and GRATUITY (seeded by V68)';
    END IF;

    FOREACH t IN ARRAY ARRAY['SALARY', 'DAILY', 'HOURLY', 'PIECE_RATE'] LOOP
        type_label := CASE t WHEN 'SALARY' THEN 'Salary' WHEN 'DAILY' THEN 'Daily'
                             WHEN 'HOURLY' THEN 'Hourly' ELSE 'Piece Rate' END;
        salary := (t = 'SALARY');
        has_ot := (t <> 'PIECE_RATE');
        x := CASE WHEN has_ot THEN 1 ELSE 0 END;

        s_id := gen_random_uuid();
        v_id := gen_random_uuid();
        INSERT INTO pay_structure (id, vacancy_type, name) VALUES (s_id, t, type_label);
        INSERT INTO pay_structure_version (id, pay_structure_id, version_no, state, effective_from, activated_at,
                                           activated_by, note)
            VALUES (v_id, s_id, 1, 'ACTIVE', DATE '2026-01-01', now(), NULL, seed_note);

        -- Identities: the 9 built-ins (8 for Piece Rate) plus the one seeded allowance, House Rent Allowance.
        basic := gen_random_uuid();     r_basic := gen_random_uuid();
        hra := gen_random_uuid();       r_hra := gen_random_uuid();
        balance := gen_random_uuid();   r_balance := gen_random_uuid();
        bonus := gen_random_uuid();     r_bonus := gen_random_uuid();
        el := gen_random_uuid();        r_el := gen_random_uuid();
        night := gen_random_uuid();     r_night := gen_random_uuid();
        week_off := gen_random_uuid();  r_week_off := gen_random_uuid();
        festival := gen_random_uuid();  r_festival := gen_random_uuid();
        cancel := gen_random_uuid();    r_cancel := gen_random_uuid();
        overtime := CASE WHEN has_ot THEN gen_random_uuid() END;
        r_overtime := CASE WHEN has_ot THEN gen_random_uuid() END;

        INSERT INTO pay_component (id, pay_structure_id, section, component_kind, built_in) VALUES
            (basic,    s_id, 'PAY_RATE_BREAKUP', 'BASIC_PAY',                 TRUE),
            (hra,      s_id, 'PAY_RATE_BREAKUP', 'ALLOWANCE',                 FALSE),
            (balance,  s_id, 'PAY_RATE_BREAKUP', 'BALANCE_OF_PAY_RATE',       TRUE),
            (bonus,    s_id, 'BENEFITS',         'STATUTORY_BONUS',           TRUE),
            (el,       s_id, 'BENEFITS',         'EARNED_LEAVE',              TRUE),
            (night,    s_id, 'EXTRA_PAY',        'NIGHT_ALLOWANCE',           TRUE),
            (week_off, s_id, 'EXTRA_PAY',        'WEEK_OFF_WORK_PAY',         TRUE),
            (festival, s_id, 'EXTRA_PAY',        'FESTIVAL_PAY',              TRUE),
            (cancel,   s_id, 'EXTRA_PAY',        'CANCELLATION_COMPENSATION', TRUE);
        IF has_ot THEN
            INSERT INTO pay_component (id, pay_structure_id, section, component_kind, built_in)
                VALUES (overtime, s_id, 'EXTRA_PAY', 'OVERTIME_PAY', TRUE);
        END IF;

        -- Pay Rate Breakup: always inside the rate, no company limits. Basic 50% of the rate, HRA 50% of Basic,
        -- and the balance ("Conveyance Allowance") takes whatever is left.
        INSERT INTO pay_structure_component (id, pay_structure_version_id, pay_component_id, section, component_kind,
                                             name, payslip_name, active, display_order, calculation_method, value,
                                             inside_pay_rate, company_min, company_max, counts_as_wages) VALUES
            (r_basic, v_id, basic, 'PAY_RATE_BREAKUP', 'BASIC_PAY', 'Basic Pay', 'Basic', TRUE, 1,
             'PCT_OF_PAY_RATE', 50.0000, TRUE, NULL, NULL, TRUE),
            (r_hra, v_id, hra, 'PAY_RATE_BREAKUP', 'ALLOWANCE', 'House Rent Allowance', 'HRA', TRUE, 2,
             'PCT_OF_COMPONENTS', 50.0000, TRUE, NULL, NULL, FALSE),
            (r_balance, v_id, balance, 'PAY_RATE_BREAKUP', 'BALANCE_OF_PAY_RATE', 'Conveyance Allowance', 'Conveyance',
             TRUE, 3, NULL, NULL, TRUE, NULL, NULL, FALSE);

        -- Benefits. Daily / Hourly / Piece Rate: Bonus 8.33% and EL 5% are Included (inside the rate), fixed for
        -- companies. Salary: both on top, Bonus 8.33-20% and EL 1.25-3 days of pay a month.
        IF salary THEN
            INSERT INTO pay_structure_component (id, pay_structure_version_id, pay_component_id, section,
                                                 component_kind, name, payslip_name, active, display_order,
                                                 calculation_method, value, inside_pay_rate, company_min,
                                                 company_max, counts_as_wages, apply_bonus_ceiling) VALUES
                (r_bonus, v_id, bonus, 'BENEFITS', 'STATUTORY_BONUS', 'Bonus', 'Bonus', TRUE, 1,
                 'PCT_OF_COMPONENTS', 8.3300, FALSE, 8.3300, 20.0000, FALSE, FALSE),
                (r_el, v_id, el, 'BENEFITS', 'EARNED_LEAVE', 'Earned Leave', 'EL', TRUE, 2,
                 'DAYS_OF_PAY', 1.2500, FALSE, 1.2500, 3.0000, FALSE, FALSE);
        ELSE
            INSERT INTO pay_structure_component (id, pay_structure_version_id, pay_component_id, section,
                                                 component_kind, name, payslip_name, active, display_order,
                                                 calculation_method, value, inside_pay_rate, company_min,
                                                 company_max, counts_as_wages, apply_bonus_ceiling) VALUES
                (r_bonus, v_id, bonus, 'BENEFITS', 'STATUTORY_BONUS', 'Bonus', 'Advance bonus', TRUE, 1,
                 'PCT_OF_COMPONENTS', 8.3300, TRUE, 8.3300, 8.3300, FALSE, FALSE),
                (r_el, v_id, el, 'BENEFITS', 'EARNED_LEAVE', 'Earned Leave', 'EL', TRUE, 2,
                 'PCT_OF_COMPONENTS', 5.0000, TRUE, 5.0000, 5.0000, FALSE, FALSE);
        END IF;

        -- Extra Pay: always on top, paid per event. Overtime Pay (not Piece Rate) 2x the hourly rate of Basic Pay,
        -- starts after 1 h (the company may pick 0-4 h).
        IF has_ot THEN
            INSERT INTO pay_structure_component (id, pay_structure_version_id, pay_component_id, section,
                                                 component_kind, name, payslip_name, active, display_order,
                                                 calculation_method, value, inside_pay_rate, company_min,
                                                 company_max, counts_as_wages, starts_after_hours_default,
                                                 starts_after_hours_min, starts_after_hours_max) VALUES
                (r_overtime, v_id, overtime, 'EXTRA_PAY', 'OVERTIME_PAY', 'Overtime Pay', 'Overtime', TRUE, 1,
                 'MULTIPLE_OF_RATE', 2.0000, FALSE, 1.0000, 3.0000, FALSE, 1, 0, 4);
        END IF;
        INSERT INTO pay_structure_component (id, pay_structure_version_id, pay_component_id, section, component_kind,
                                             name, payslip_name, active, display_order, calculation_method, value,
                                             inside_pay_rate, company_min, company_max, counts_as_wages) VALUES
            (r_night, v_id, night, 'EXTRA_PAY', 'NIGHT_ALLOWANCE', 'Night Allowance', 'Night allowance', TRUE,
             1 + x, 'FLAT_AMOUNT', 0.0000, FALSE, 0.0000, 0.0000, FALSE),
            (r_week_off, v_id, week_off, 'EXTRA_PAY', 'WEEK_OFF_WORK_PAY', 'Week-off Work Pay', 'Week-off work', TRUE,
             2 + x, 'MULTIPLE_OF_RATE', 1.0000, FALSE, 1.0000, 1.0000, TRUE),
            (r_festival, v_id, festival, 'EXTRA_PAY', 'FESTIVAL_PAY', 'Festival Pay', 'Festival pay', TRUE,
             3 + x, 'MULTIPLE_OF_RATE', 2.0000, FALSE, 1.0000, 3.0000, TRUE),
            (r_cancel, v_id, cancel, 'EXTRA_PAY', 'CANCELLATION_COMPENSATION', 'Cancellation Compensation',
             'Cancellation compensation', TRUE, 4 + x, NULL, NULL, FALSE, NULL, NULL, FALSE);

        -- "Of which components?" ticks, by identity. Week-off and Festival day pay = the three Breakup rows.
        INSERT INTO pay_component_base_item (id, pay_structure_component_id, base_pay_component_id) VALUES
            (gen_random_uuid(), r_hra,      basic),
            (gen_random_uuid(), r_bonus,    basic),
            (gen_random_uuid(), r_bonus,    week_off),
            (gen_random_uuid(), r_bonus,    festival),
            (gen_random_uuid(), r_week_off, basic),
            (gen_random_uuid(), r_week_off, hra),
            (gen_random_uuid(), r_week_off, balance),
            (gen_random_uuid(), r_festival, basic),
            (gen_random_uuid(), r_festival, hra),
            (gen_random_uuid(), r_festival, balance);
        IF NOT salary THEN
            -- EL 5% of Basic Pay. Salary EL is Days of Pay, which needs no base.
            INSERT INTO pay_component_base_item (id, pay_structure_component_id, base_pay_component_id)
                VALUES (gen_random_uuid(), r_el, basic);
        END IF;
        IF has_ot THEN
            INSERT INTO pay_component_base_item (id, pay_structure_component_id, base_pay_component_id)
                VALUES (gen_random_uuid(), r_overtime, basic);
        END IF;

        -- Statutory ticks (the CA must confirm them, plan §4.1): EPF, ESIC and Gratuity on Basic Pay, Week-off Work
        -- Pay and Festival Pay.
        INSERT INTO pay_structure_component_statutory (id, pay_structure_component_id, statutory_category_id) VALUES
            (gen_random_uuid(), r_basic,    epf),
            (gen_random_uuid(), r_basic,    esic),
            (gen_random_uuid(), r_basic,    gratuity),
            (gen_random_uuid(), r_week_off, epf),
            (gen_random_uuid(), r_week_off, esic),
            (gen_random_uuid(), r_week_off, gratuity),
            (gen_random_uuid(), r_festival, epf),
            (gen_random_uuid(), r_festival, esic),
            (gen_random_uuid(), r_festival, gratuity);

        -- The switch row: EPF, ESIC and Gratuity apply to all four types.
        INSERT INTO pay_structure_statutory_category (id, pay_structure_version_id, statutory_category_id, enabled)
            VALUES (gen_random_uuid(), v_id, epf, TRUE),
                   (gen_random_uuid(), v_id, esic, TRUE),
                   (gen_random_uuid(), v_id, gratuity, TRUE);
    END LOOP;
END $$;

-- ---------------------------------------------------------------------------------------------------------------
-- 4. The old pay-components admin API (/api/v1/admin/pay-components) is deleted in this step (plan §10, §13,
--    §14), so its six permission codes (V49) go too. Any role grants go with them, because
--    admin_role_permission's foreign key is ON DELETE CASCADE. Reading Pay Structures uses payroll.setup_view
--    (V68); every change is Super Admin only, checked in code, so no new code is added.
-- ---------------------------------------------------------------------------------------------------------------
DELETE FROM admin_permission WHERE code IN (
    'pay_component.view', 'pay_component.create', 'pay_component.toggle_status',
    'pay_component_statutory_mapping.view', 'pay_component_statutory_mapping.create',
    'pay_component_statutory_mapping.toggle_status');

-- ---------------------------------------------------------------------------------------------------------------
-- 5. Two legal limits Activate needs (plan §4.4 "Legal limits"): the overtime legal minimum multiplier (2x, a
--    warning below it) and the Salary EL floor (1.25 days a month, a block below it). They are dated rows like
--    every other payroll constant, so a law change is a new row from a date; step 1c moves them into the new
--    Payroll Settings together with the other keys. Both names exist in the Java enum PayrollRateType: an
--    unknown name would break every payroll-rates list with a 500.
-- ---------------------------------------------------------------------------------------------------------------
INSERT INTO payroll_rate (id, rate_type, rate_value, effective_from, status, created_at, updated_at, created_by, version) VALUES
    (gen_random_uuid(), 'STATUTORY_MIN_OVERTIME_MULTIPLIER', 2.0000, DATE '2026-01-01', 'ACTIVE', now(), now(), 'system', 0),
    (gen_random_uuid(), 'STATUTORY_MIN_EL_DAYS_SALARY',      1.2500, DATE '2026-01-01', 'ACTIVE', now(), now(), 'system', 0);
