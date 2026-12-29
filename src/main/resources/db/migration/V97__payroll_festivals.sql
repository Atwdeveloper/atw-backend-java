-- =================================================================================================================
-- V97: the company festival calendar and Festival Pay (payroll redesign step 2f; plan §18 AY, owner decisions of
-- 29 Dec 2026).
--
-- Why
--   A company names its festivals: a date, a name, a multiplier and which vacancies it covers. A worker who works a
--   festival is paid the day plus Festival Pay, (multiplier - 1) x the day's pay (decision D: the festival's multiplier
--   is the only source of Festival Pay). A Salary worker is paid a festival whether or not they come, like a week-off;
--   every other worker who skips it has a day off. ATW admins enter festivals for the company (no company portal yet).
--   The company owner is emailed when a festival is added, changed or deleted (step 2d's change notices).
--
-- What
--   1. payroll_festival: one company festival. Dated tomorrow or later when saved (India time); changed or deleted
--      only until the day before its date (the service checks both). A delete keeps the row (status DELETED, with who
--      and when): its history and its notices still point at it. The multiplier is at least 1.
--   2. payroll_festival_site / payroll_festival_vacancy: what a SITE or VACANCY festival covers. A SITE festival
--      covers every vacancy at those company addresses, published before or after it. ALL covers every vacancy of the
--      company and lists neither. The service checks each address and vacancy belongs to the festival's company, and
--      that no vacancy is covered by two active festivals on one date.
--   3. payroll_festival_change: one row per add, change and delete, with who and when and the change in plain lines:
--      the festival's history, and what its change notice says (payroll_change_notice.source_kind = 'FESTIVAL',
--      source_id = this row's id).
--   4. payroll_change_notice's source_kind CHECK gains 'FESTIVAL'.
--   5. Two permissions, granted to no role (Super Admin passes every check).
--   6. leave_application.el_withheld_for_festival: a festival held this leave's Earned Leave back (not drawn, or
--      given back), so only such leave draws it again when the day stops being a festival (AY-26). Plus an index
--      on pending and approved leave by date for that recheck.
--   7. Deletes the Festival Pay values saved on vacancies: the vacancy form no longer takes one (AY-24).
--
-- Safe on existing data: new tables, one widened CHECK, one new column with a default, one index, and the delete in
-- 7 (all Azure dev data is test data; owner, 24 Dec 2026). Roll forward only: an image older than V97 still starts
-- (Hibernate's schema validation ignores the new tables and column), but it can't read a FESTIVAL change notice and
-- its vacancy form takes Festival Pay again.
-- =================================================================================================================

-- ---------------------------------------------------------------------------------------------------------------
-- 1. payroll_festival
-- ---------------------------------------------------------------------------------------------------------------
CREATE TABLE payroll_festival (
    id                   UUID          PRIMARY KEY,
    -- RESTRICT: a company with festivals keeps them (companies are never deleted in practice).
    company_id           UUID          NOT NULL REFERENCES company (id) ON DELETE RESTRICT,
    festival_date        DATE          NOT NULL,
    name                 VARCHAR(80)   NOT NULL,
    multiplier           NUMERIC(6, 4) NOT NULL,
    scope                VARCHAR(10)   NOT NULL,
    status               VARCHAR(10)   NOT NULL DEFAULT 'ACTIVE',
    -- SET NULL: the festival outlives the admin's account.
    created_by_admin_id  UUID          REFERENCES admin_user (id) ON DELETE SET NULL,
    updated_by_admin_id  UUID          REFERENCES admin_user (id) ON DELETE SET NULL,
    deleted_at           TIMESTAMPTZ,
    deleted_by_admin_id  UUID          REFERENCES admin_user (id) ON DELETE SET NULL,
    created_at           TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at           TIMESTAMPTZ   NOT NULL DEFAULT now(),
    created_by           VARCHAR(100)  DEFAULT 'system',
    updated_by           VARCHAR(100),
    version              BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT chk_payroll_festival_name CHECK (btrim(name) <> ''),
    -- At least 1: a festival never pays less than the day (F3). NUMERIC(6, 4) keeps it below 100.
    CONSTRAINT chk_payroll_festival_multiplier CHECK (multiplier >= 1),
    CONSTRAINT chk_payroll_festival_scope CHECK (scope IN ('ALL', 'SITE', 'VACANCY')),
    CONSTRAINT chk_payroll_festival_status CHECK (status IN ('ACTIVE', 'DELETED')),
    CONSTRAINT chk_payroll_festival_deleted CHECK ((status = 'DELETED') = (deleted_at IS NOT NULL))
);

COMMENT ON TABLE payroll_festival IS
    'A company festival (payroll redesign step 2f, plan §18 AY): a worked festival pays Festival Pay at its multiplier; '
    'a Salary worker is paid it as a day off. Changed or deleted only until the day before its date.';
COMMENT ON COLUMN payroll_festival.multiplier IS
    'The Festival Pay multiplier: the only source of Festival Pay (decision D). A worked festival pays the day plus '
    '(multiplier - 1) x the day''s pay. At least 1.';
COMMENT ON COLUMN payroll_festival.scope IS
    'ALL: every vacancy of the company. SITE: the vacancies at the addresses in payroll_festival_site. VACANCY: the '
    'vacancies in payroll_festival_vacancy.';

-- The calendar's reads: a company's festivals between two dates (crediting, the overlap check, the list).
CREATE INDEX idx_payroll_festival_company_date ON payroll_festival (company_id, festival_date)
    WHERE status = 'ACTIVE';

-- ---------------------------------------------------------------------------------------------------------------
-- 2. What a SITE or VACANCY festival covers
-- ---------------------------------------------------------------------------------------------------------------
CREATE TABLE payroll_festival_site (
    festival_id         UUID NOT NULL REFERENCES payroll_festival (id) ON DELETE CASCADE,
    -- RESTRICT: company addresses are only ever soft-deleted.
    company_address_id  UUID NOT NULL REFERENCES company_address (id) ON DELETE RESTRICT,
    PRIMARY KEY (festival_id, company_address_id)
);
CREATE INDEX idx_payroll_festival_site_address ON payroll_festival_site (company_address_id);

CREATE TABLE payroll_festival_vacancy (
    festival_id  UUID NOT NULL REFERENCES payroll_festival (id) ON DELETE CASCADE,
    vacancy_id   UUID NOT NULL REFERENCES vacancy (id) ON DELETE RESTRICT,
    PRIMARY KEY (festival_id, vacancy_id)
);
CREATE INDEX idx_payroll_festival_vacancy_vacancy ON payroll_festival_vacancy (vacancy_id);

-- ---------------------------------------------------------------------------------------------------------------
-- 3. payroll_festival_change: the history, and the change notices' source
-- ---------------------------------------------------------------------------------------------------------------
CREATE TABLE payroll_festival_change (
    id                   UUID          PRIMARY KEY,
    festival_id          UUID          NOT NULL REFERENCES payroll_festival (id) ON DELETE RESTRICT,
    action               VARCHAR(10)   NOT NULL,
    -- The date the change is about: the festival's date after the change (before it, for a delete).
    festival_date        DATE          NOT NULL,
    title                VARCHAR(200)  NOT NULL,
    -- The change in plain lines, one per line, as the notice sends them.
    lines                TEXT          NOT NULL,
    changed_by_admin_id  UUID          REFERENCES admin_user (id) ON DELETE SET NULL,
    created_at           TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at           TIMESTAMPTZ   NOT NULL DEFAULT now(),
    created_by           VARCHAR(100)  DEFAULT 'system',
    updated_by           VARCHAR(100),
    version              BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT chk_payroll_festival_change_action CHECK (action IN ('ADDED', 'CHANGED', 'DELETED')),
    CONSTRAINT chk_payroll_festival_change_title CHECK (btrim(title) <> ''),
    CONSTRAINT chk_payroll_festival_change_lines CHECK (btrim(lines) <> '')
);
CREATE INDEX idx_payroll_festival_change_festival ON payroll_festival_change (festival_id, created_at);

COMMENT ON TABLE payroll_festival_change IS
    'One add, change or delete of a festival (step 2f): its history, and the source of its change notice '
    '(payroll_change_notice.source_kind = ''FESTIVAL''). Never updated.';

-- ---------------------------------------------------------------------------------------------------------------
-- 4. Change notices about festivals
-- ---------------------------------------------------------------------------------------------------------------
ALTER TABLE payroll_change_notice DROP CONSTRAINT chk_payroll_change_notice_source_kind;
ALTER TABLE payroll_change_notice ADD CONSTRAINT chk_payroll_change_notice_source_kind
    CHECK (source_kind IN ('STATUTORY_VERSION', 'PAYROLL_SETTING', 'MINIMUM_WAGE_RATE', 'VACANCY_PAY_CHANGE',
                           'FESTIVAL'));

-- ---------------------------------------------------------------------------------------------------------------
-- 5. Permissions (granted to no role)
-- ---------------------------------------------------------------------------------------------------------------
INSERT INTO admin_permission (id, code, module, action, label) VALUES
    (gen_random_uuid(), 'payroll.view_festivals', 'payroll', 'view_festivals', 'View company festivals'),
    (gen_random_uuid(), 'payroll.manage_festivals', 'payroll', 'manage_festivals',
     'Add, change and delete company festivals');

-- ---------------------------------------------------------------------------------------------------------------
-- 6. Earned Leave on festival dates (AY-6)
-- ---------------------------------------------------------------------------------------------------------------
-- A festival's add, change or delete re-checks the leave on its dates: Earned Leave drawn for a day that became a
-- festival goes back, and a day that stopped being one draws it again. el_withheld_for_festival marks a leave day whose
-- Earned Leave a festival held back (not drawn at approval because the day was a festival, or given back when it
-- became one): only those draw again, so a leave left unpaid for want of balance is never drawn later by an unrelated
-- festival change. A leave day is never both EL-paid and held back.
ALTER TABLE leave_application
    ADD COLUMN el_withheld_for_festival BOOLEAN NOT NULL DEFAULT FALSE,
    ADD CONSTRAINT chk_leave_application_el_withheld_not_applied
        CHECK (NOT (el_applied AND el_withheld_for_festival));

-- Finds those few rows by date. Pending ones too: an approval deciding while a festival is saved is re-checked once it
-- commits (the recheck locks each row, so it waits for that decision).
CREATE INDEX idx_leave_application_festival_check_leave_date ON leave_application (leave_date)
    WHERE status IN ('PENDING', 'APPROVED', 'SILENTLY_APPROVED');

-- ---------------------------------------------------------------------------------------------------------------
-- 7. Festival Pay is no longer set on a vacancy (AY-3)
-- ---------------------------------------------------------------------------------------------------------------
-- Each company festival sets its own multiplier, so the vacancy form stops taking a Festival Pay value. A draft's
-- saved Festival Pay pick would now be refused when the vacancy is published, so the old picks are removed (the
-- version's default applies, which is what the cost preview shows). Published pay terms periods keep their rows (their
-- history, shown as saved on a vacancy's pay terms): crediting never reads them for Festival Pay, which comes from the
-- festival's multiplier, and the quotes show the version's default.
DELETE FROM vacancy_pay_value v
    USING pay_component c
    WHERE v.pay_component_id = c.id
      AND c.component_kind = 'FESTIVAL_PAY';
