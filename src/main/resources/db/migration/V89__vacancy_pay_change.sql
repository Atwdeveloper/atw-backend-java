-- =================================================================================================================
-- V89: a Super Admin's pay terms changes of running vacancies: move to a newer Pay Structure version, and break a
-- lock (payroll redesign step 2e; plan §18 AW, owner decisions of 27 Dec 2026).
--
-- Why
--   Publishing locks a vacancy's pay terms (V73): its Pay Structure version and the company's values. From step 2e a
--   Super Admin can change them from a later date: move one vacancy, or every running vacancy of a type, to a newer
--   ACTIVE version of the same Pay Structure, or break one vacancy's lock to change some of its company values on the
--   same version. A change never edits a period: it adds a new period to each vacancy it changes, so the days before
--   its date keep the old terms. The owner decided (27 Dec 2026) that a change is recorded once, with who, when and
--   why, that the companies' owners get 2d's emails about it (V88), that it can be cancelled before its date, and that
--   the workers to tell are recorded, although nothing is sent to them yet (there is no worker channel).
--
-- What this does
--   1. vacancy_pay_change: one row per saved change: a MOVE or a LOCK_BREAK, for one vacancy (scope VACANCY) or for
--      every running vacancy of a type (scope TYPE; a lock break is always one vacancy), the version moved to (a move
--      only), the date, the reason, the admin, how many vacancies were changed and skipped, how many workers to tell,
--      the details (every changed and skipped vacancy, as JSON), and the status: SAVED, or CANCELLED with who, when and
--      why. A change that would change no vacancy is never saved (vacancies_changed >= 1).
--   2. vacancy_pay_structure.vacancy_pay_change_id: each MOVE or LOCK_BREAK period names the change that added it, and
--      a PUBLISH period names none (CHECK). Cancelling a change deletes its periods (before their date, so no credit
--      used them; payroll_credit's RESTRICT foreign key to the periods backs that up) and keeps the change row.
--   3. vacancy_pay_change_worker: the workers a change must reach: one row per change, changed vacancy and worker
--      assigned to it when the change was saved. Kept for when a worker channel exists; nothing sends them yet.
--   4. payroll_change_notice: the source-kind CHECK learns VACANCY_PAY_CHANGE (re-created under the same name), so a
--      change's notices (CHANGE, REMINDER, WITHDRAWN) can point at its vacancy_pay_change row.
--
-- No data changes. No deployed database has a MOVE or LOCK_BREAK period (no code wrote one before step 2e), so the new
-- CHECK on vacancy_pay_structure applies cleanly; the re-created source-kind CHECK only adds a value.
--
-- Deploy and rollback: the previous app version, still serving while the new one starts, publishes vacancies with
-- PUBLISH periods that name no change (the new column stays empty, as the CHECK wants) and never reads the new tables.
-- An image from before V89 ignores the new tables and column, and reads a MOVE or LOCK_BREAK period by its date like
-- any other; but it doesn't know the source kind VACANCY_PAY_CHANGE, so it can't read a notice, or deliver a
-- change-notice event, about a step 2e change: roll forward instead.
--
-- Every statement runs inside Flyway's one transaction (no CREATE INDEX CONCURRENTLY or anything else that can't).
-- =================================================================================================================

-- ---------------------------------------------------------------------------------------------------------------
-- 1. One saved pay terms change of running vacancies (payroll).
-- ---------------------------------------------------------------------------------------------------------------
CREATE TABLE vacancy_pay_change (
    id                        UUID          PRIMARY KEY,
    change_kind               VARCHAR(20)   NOT NULL,
    scope                     VARCHAR(20)   NOT NULL,
    vacancy_type              VARCHAR(20)   NOT NULL,
    -- RESTRICT, like the periods (V73): a vacancy that was changed keeps the record of its changes.
    vacancy_id                UUID          REFERENCES vacancy (id) ON DELETE RESTRICT,
    -- RESTRICT, like the periods (V73): the version moved to stays.
    pay_structure_version_id  UUID          REFERENCES pay_structure_version (id) ON DELETE RESTRICT,
    effective_from            DATE          NOT NULL,
    reason                    VARCHAR(500)  NOT NULL,
    -- SET NULL, like the periods (V73): the change outlives the admin's account.
    changed_by_admin_id       UUID          REFERENCES admin_user (id) ON DELETE SET NULL,
    vacancies_changed         INTEGER       NOT NULL,
    vacancies_skipped         INTEGER       NOT NULL,
    workers_to_notify         INTEGER       NOT NULL,
    details                   JSONB         NOT NULL,
    status                    VARCHAR(20)   NOT NULL DEFAULT 'SAVED',
    cancelled_at              TIMESTAMPTZ,
    cancelled_by_admin_id     UUID          REFERENCES admin_user (id) ON DELETE SET NULL,
    cancel_reason             VARCHAR(500),
    created_at                TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at                TIMESTAMPTZ   NOT NULL DEFAULT now(),
    created_by                VARCHAR(100)  DEFAULT 'system',
    updated_by                VARCHAR(100),
    version                   BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT chk_vacancy_pay_change_kind CHECK (change_kind IN ('MOVE', 'LOCK_BREAK')),
    CONSTRAINT chk_vacancy_pay_change_scope CHECK (scope IN ('VACANCY', 'TYPE')),
    CONSTRAINT chk_vacancy_pay_change_vacancy_type CHECK (vacancy_type IN ('SALARY', 'DAILY', 'HOURLY', 'PIECE_RATE')),
    CONSTRAINT chk_vacancy_pay_change_status CHECK (status IN ('SAVED', 'CANCELLED')),
    -- A change for one vacancy names it; a type move names none (its vacancies are in details and in their periods).
    CONSTRAINT chk_vacancy_pay_change_scope_vacancy CHECK ((scope = 'VACANCY') = (vacancy_id IS NOT NULL)),
    -- A move names the version it moves to; a lock break stays on the vacancy's own version.
    CONSTRAINT chk_vacancy_pay_change_target CHECK ((change_kind = 'MOVE') = (pay_structure_version_id IS NOT NULL)),
    -- A lock break is always for one vacancy.
    CONSTRAINT chk_vacancy_pay_change_lock_break_scope CHECK (change_kind <> 'LOCK_BREAK' OR scope = 'VACANCY'),
    -- Every change says why.
    CONSTRAINT chk_vacancy_pay_change_reason CHECK (btrim(reason) <> ''),
    -- A change that would change no vacancy is never saved.
    CONSTRAINT chk_vacancy_pay_change_counts
        CHECK (vacancies_changed >= 1 AND vacancies_skipped >= 0 AND workers_to_notify >= 0),
    -- A cancelled change says when and why; a saved one has neither.
    CONSTRAINT chk_vacancy_pay_change_cancelled CHECK (
        (status = 'CANCELLED') = (cancelled_at IS NOT NULL)
        AND (status = 'CANCELLED') = (cancel_reason IS NOT NULL AND btrim(cancel_reason) <> ''))
);
-- A vacancy's changes, and the foreign key's check when a vacancy row is deleted. A type move names no vacancy, so it
-- isn't in the index.
CREATE INDEX idx_vacancy_pay_change_vacancy ON vacancy_pay_change (vacancy_id) WHERE vacancy_id IS NOT NULL;

COMMENT ON TABLE vacancy_pay_change IS
    'One saved change of running vacancies'' pay terms by a Super Admin (payroll redesign step 2e): a move to a newer '
    'version of the vacancy''s Pay Structure (MOVE: one vacancy, or every running vacancy of a type) or a lock break '
    '(LOCK_BREAK: some company values of one vacancy changed on the same version). Each vacancy it changed got a new '
    'period in vacancy_pay_structure that names this row; the workers to tell are in vacancy_pay_change_worker. A '
    'cancelled change keeps its row (CANCELLED); its periods are deleted.';
COMMENT ON COLUMN vacancy_pay_change.change_kind IS
    'MOVE (to a newer ACTIVE version of the same Pay Structure) or LOCK_BREAK (company values changed on the same '
    'version, inside its limits). Never PUBLISH: publishing is not a change.';
COMMENT ON COLUMN vacancy_pay_change.scope IS
    'VACANCY (one vacancy: vacancy_id) or TYPE (every running vacancy of vacancy_type on effective_from). A lock break '
    'is always VACANCY.';
COMMENT ON COLUMN vacancy_pay_change.vacancy_type IS
    'The vacancy type the change is about: the vacancy''s type (scope VACANCY), or the type whose running vacancies '
    'were moved (scope TYPE).';
COMMENT ON COLUMN vacancy_pay_change.vacancy_id IS 'The vacancy changed, for scope VACANCY; empty for scope TYPE.';
COMMENT ON COLUMN vacancy_pay_change.pay_structure_version_id IS
    'The Pay Structure version moved to (MOVE only); empty for a lock break, which stays on the vacancy''s version.';
COMMENT ON COLUMN vacancy_pay_change.effective_from IS
    'The date the new pay terms start (tomorrow or later when saved): the start of every period the change added.';
COMMENT ON COLUMN vacancy_pay_change.reason IS
    'Why the change was made, as the Super Admin wrote it. Internal: not emailed to companies. Never blank.';
COMMENT ON COLUMN vacancy_pay_change.changed_by_admin_id IS
    'The Super Admin who saved the change; cleared if that admin is deleted.';
COMMENT ON COLUMN vacancy_pay_change.vacancies_changed IS
    'How many vacancies got a new period (at least 1: a change that would change no vacancy is not saved).';
COMMENT ON COLUMN vacancy_pay_change.vacancies_skipped IS
    'How many running vacancies a type move left out, each listed with its reason in details.';
COMMENT ON COLUMN vacancy_pay_change.workers_to_notify IS
    'How many different workers the changed vacancies had when the change was saved (vacancy_pay_change_worker '
    'holds one row per change, vacancy and worker).';
COMMENT ON COLUMN vacancy_pay_change.details IS
    'Every changed vacancy (code, company, versions from and to, workers, the values that changed, warnings) and every '
    'skipped one with its reason, as JSON written by the app.';
COMMENT ON COLUMN vacancy_pay_change.status IS
    'SAVED, or CANCELLED when a Super Admin cancelled it before its date (its periods were deleted, never used for '
    'pay). CANCELLED is final.';
COMMENT ON COLUMN vacancy_pay_change.cancelled_at IS 'When the change was cancelled (set exactly when CANCELLED).';
COMMENT ON COLUMN vacancy_pay_change.cancelled_by_admin_id IS
    'The Super Admin who cancelled the change; cleared if that admin is deleted.';
COMMENT ON COLUMN vacancy_pay_change.cancel_reason IS
    'Why the change was cancelled (set, never blank, exactly when CANCELLED). Internal: not emailed to companies.';

-- ---------------------------------------------------------------------------------------------------------------
-- 2. Each move or lock break period names its change; a publish period names none.
-- ---------------------------------------------------------------------------------------------------------------
-- RESTRICT: a change can't be deleted while it has periods; a cancel deletes its periods and keeps the change row.
ALTER TABLE vacancy_pay_structure
    ADD COLUMN vacancy_pay_change_id UUID REFERENCES vacancy_pay_change (id) ON DELETE RESTRICT;
ALTER TABLE vacancy_pay_structure
    ADD CONSTRAINT chk_vacancy_pay_structure_change_link
        CHECK ((change_kind = 'PUBLISH') = (vacancy_pay_change_id IS NULL));
-- A change's periods (a cancel deletes them), and the foreign key's check when a change row is deleted. A PUBLISH
-- period names no change, so it isn't in the index.
CREATE INDEX idx_vacancy_pay_structure_change ON vacancy_pay_structure (vacancy_pay_change_id)
    WHERE vacancy_pay_change_id IS NOT NULL;

COMMENT ON COLUMN vacancy_pay_structure.vacancy_pay_change_id IS
    'The vacancy_pay_change that added this period (a MOVE or LOCK_BREAK period, payroll redesign step 2e); empty for '
    'the PUBLISH period.';

-- ---------------------------------------------------------------------------------------------------------------
-- 3. The workers a change must reach (today's workers of each changed vacancy; no worker channel yet).
-- ---------------------------------------------------------------------------------------------------------------
CREATE TABLE vacancy_pay_change_worker (
    id                     UUID          PRIMARY KEY,
    -- RESTRICT: the rows are part of the change's record.
    vacancy_pay_change_id  UUID          NOT NULL REFERENCES vacancy_pay_change (id) ON DELETE RESTRICT,
    -- RESTRICT, like the change's own link to its vacancy.
    vacancy_id             UUID          NOT NULL REFERENCES vacancy (id) ON DELETE RESTRICT,
    -- CASCADE: a row only says whom to tell, so it never stops a worker being deleted; the change keeps its count.
    worker_id              UUID          NOT NULL REFERENCES worker (id) ON DELETE CASCADE,
    created_at             TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at             TIMESTAMPTZ   NOT NULL DEFAULT now(),
    created_by             VARCHAR(100)  DEFAULT 'system',
    updated_by             VARCHAR(100),
    version                BIGINT        NOT NULL DEFAULT 0,
    -- One row per change, vacancy and worker. Its index (the change first) also serves a change's list and count, and
    -- the foreign key's check when a change row is deleted.
    CONSTRAINT uq_vacancy_pay_change_worker UNIQUE (vacancy_pay_change_id, vacancy_id, worker_id)
);
-- A worker's rows (for a future worker channel), and the foreign key's check when a worker row is deleted.
CREATE INDEX idx_vacancy_pay_change_worker_worker ON vacancy_pay_change_worker (worker_id);

COMMENT ON TABLE vacancy_pay_change_worker IS
    'One worker to tell about one vacancy_pay_change: a worker assigned to a changed vacancy on the day the change was '
    'saved (payroll redesign step 2e). There is no worker channel yet, so nothing is sent: the rows keep whom to tell.';
COMMENT ON COLUMN vacancy_pay_change_worker.vacancy_pay_change_id IS 'The change (vacancy_pay_change).';
COMMENT ON COLUMN vacancy_pay_change_worker.vacancy_id IS 'The changed vacancy the worker was assigned to.';
COMMENT ON COLUMN vacancy_pay_change_worker.worker_id IS 'The worker to tell.';

-- ---------------------------------------------------------------------------------------------------------------
-- 4. Change notices learn the new source kind (re-create the CHECK; same name).
-- ---------------------------------------------------------------------------------------------------------------
ALTER TABLE payroll_change_notice DROP CONSTRAINT chk_payroll_change_notice_source_kind;
ALTER TABLE payroll_change_notice ADD CONSTRAINT chk_payroll_change_notice_source_kind
    CHECK (source_kind IN ('STATUTORY_VERSION', 'PAYROLL_SETTING', 'MINIMUM_WAGE_RATE', 'VACANCY_PAY_CHANGE'));

COMMENT ON TABLE payroll_change_notice IS
    'One email notice about a payroll change (statutory, Payroll Settings, minimum wage, or a Super Admin''s pay terms '
    'change of running vacancies) to the owners of the companies whose vacancies it affects: CHANGE when the change is '
    'saved, REMINDER a few days before it starts, WITHDRAWN when it is cancelled before its date (payroll redesign '
    'steps 2d and 2e). Who was told is in payroll_change_notice_recipient.';
COMMENT ON COLUMN payroll_change_notice.source_kind IS
    'What kind of change the notice is about: STATUTORY_VERSION (a statutory_category_version), PAYROLL_SETTING (a '
    'payroll_setting row), MINIMUM_WAGE_RATE (a minimum_wage_rate row) or VACANCY_PAY_CHANGE (a vacancy_pay_change '
    'row: a Super Admin''s move or lock break, step 2e).';
COMMENT ON COLUMN payroll_change_notice.source_id IS
    'The id of the changed row, in the table source_kind names: a statutory_category_version, payroll_setting, '
    'minimum_wage_rate or vacancy_pay_change (VACANCY_PAY_CHANGE) row. No foreign key: one column points into four '
    'tables, and the notice is kept as history.';
