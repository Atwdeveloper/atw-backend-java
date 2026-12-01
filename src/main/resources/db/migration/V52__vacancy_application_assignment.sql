-- V52__vacancy_application_assignment.sql
-- Activates vacancy_application's previously-inert Phase 2 scaffolding (see V45__vacancy.sql's own
-- comment: "no service/controller/business logic this round") for the real direct-assign/remove-worker
-- workflow - VacancyApplicationService is this migration's first real caller.
--
-- Scope confirmed from the governing spec (sections 5/6/7/9) for THIS migration/round only: an admin
-- directly assigning a worker to a PUBLISHED vacancy, and a company/admin-initiated removal of an
-- already-assigned worker (with a mandatory exit rating unless the removal was caused by the company
-- itself, e.g. suspension). Attendance-driven endings (3-consecutive-absence auto-exit, a day-1 no-show)
-- and vacancy-lifecycle-driven endings (the vacancy itself being cancelled or reaching its end date) are
-- NOT built this round - their assignment_ended_reason values are seeded now, as forward-looking
-- placeholders (same "define the name now, wire the caller later" precedent as ApplicationSource/
-- VacancyCancellationEventType), so a later phase needs no further schema change to adopt them.
--
-- NOTE ON STATEMENT ORDER: sections below are ordered so every column a later statement depends on is
-- added FIRST (assignment-ending columns, section 1) before anything that reads it (the corrected unique
-- index, section 3) - Flyway runs a versioned script top-to-bottom as a single unit, so a forward reference
-- within the same file would fail against a real database the moment it runs (caught and fixed before
-- this migration was ever applied anywhere).

-- ---------------------------------------------------------------------------
-- 1. Assignment-ending columns
-- ---------------------------------------------------------------------------
-- assignment_ended_at/assignment_ended_reason: the separate "is this accepted assignment still active"
-- fact - status records the historical decision outcome, while assignment_ended_at/assignment_ended_reason
-- separately record whether that accepted assignment is still active (see VacancyApplication's class
-- Javadoc). Both null together or both set together (chk_vacancy_application_assignment_ended_pair below) -
-- there is no state where one is known but not the other.
--
-- assignment_ended_by_admin_id: plain UUID column on the Java entity (no JPA relationship - same cross-
-- module-reference convention as every other *_by_admin_id column in this schema), but WITH a real DB
-- foreign key + ON DELETE SET NULL, mirroring vacancy_status_history.changed_by_admin_id (V45) exactly -
-- the audit fact survives the admin who performed it later leaving.
--
-- exit_rating: a plain INT, not NUMERIC - this is a small bounded 1-5 scale, not a money value, so it
-- follows this schema's convention for plain bounded counts (headcount_required, lunch_duration_minutes,
-- trial_period_days/hours), not its NUMERIC-for-money convention. Required for a worker-fault removal,
-- optional when company_caused (see chk_vacancy_application_removal_requires_reason_and_rating below) -
-- "no rating impact" per the governing spec's own wording for a company-caused removal. Deliberately just
-- this one numeric field - no broader rating computation/aggregation lives here (explicitly out of scope,
-- a future ratings module's job).
--
-- removal_reason: company-initiated-removal-specific (distinct from the broader assignment_ended_reason
-- category) - a short fixed list (PERFORMANCE/MISCONDUCT/ROLE_ENDED/OTHER), VARCHAR with no CHECK
-- enumerating its values, consistent with every other enum-backed column in this schema (the Java enum
-- WorkerRemovalReason is the single source of truth, not the DB - see e.g. vacancy_type/status/field_key).
--
-- company_caused: NOT NULL DEFAULT FALSE - true only when the removal was due to the COMPANY itself (e.g.
-- suspension), not the worker's fault; gates the exit-rating/removal-reason-required rule below.
ALTER TABLE vacancy_application ADD COLUMN assignment_ended_at TIMESTAMPTZ;
ALTER TABLE vacancy_application ADD COLUMN assignment_ended_reason VARCHAR(30);
ALTER TABLE vacancy_application ADD COLUMN assignment_ended_by_admin_id UUID REFERENCES admin_user (id) ON DELETE SET NULL;
ALTER TABLE vacancy_application ADD COLUMN exit_rating INT;
ALTER TABLE vacancy_application ADD COLUMN removal_reason VARCHAR(20);
ALTER TABLE vacancy_application ADD COLUMN company_caused BOOLEAN NOT NULL DEFAULT FALSE;

ALTER TABLE vacancy_application ADD CONSTRAINT chk_vacancy_application_exit_rating_range
    CHECK (exit_rating IS NULL OR exit_rating BETWEEN 1 AND 5);

-- Structural precondition, same style as chk_vacancy_first_applicant_requires_published (V45): the two
-- "did this assignment end" columns are always both-null or both-set, never one without the other.
ALTER TABLE vacancy_application ADD CONSTRAINT chk_vacancy_application_assignment_ended_pair
    CHECK ((assignment_ended_at IS NULL) = (assignment_ended_reason IS NULL));

-- removal_reason/exit_rating are a COMPANY_REMOVAL-specific pair - never populated for any other
-- assignment_ended_reason (an auto-exit/day-1-no-show/vacancy-ended row has no "removal reason" or
-- "exit rating" concept at all per the governing spec).
ALTER TABLE vacancy_application ADD CONSTRAINT chk_vacancy_application_removal_fields_require_company_removal
    CHECK ((removal_reason IS NULL AND exit_rating IS NULL) OR assignment_ended_reason = 'COMPANY_REMOVAL');

-- The governing spec's own rule: a company-initiated removal "requires a reason and a mandatory exit
-- rating" UNLESS company_caused (company itself suspended/ended - "no rating impact, no exit-rating
-- required in that specific case"). Mirrors VacancyApplicationService.removeWorker's own validation as a
-- defense-in-depth backstop, same reasoning as V50's chk_designation_max_daily_gross_pay_cap_positive.
ALTER TABLE vacancy_application ADD CONSTRAINT chk_vacancy_application_removal_requires_reason_and_rating
    CHECK (assignment_ended_reason IS DISTINCT FROM 'COMPANY_REMOVAL' OR company_caused
        OR (removal_reason IS NOT NULL AND exit_rating IS NOT NULL));

-- The hot-path query shape VacancyApplicationService needs constantly: "every currently-active assignment
-- for this vacancy" (the direct-assign duplicate-guard, remove-worker's own lookup, and a later phase's
-- headcount/refill queries all share this exact shape).
CREATE INDEX idx_vacancy_application_vacancy_id_active ON vacancy_application (vacancy_id)
    WHERE assignment_ended_at IS NULL AND status = 'ACCEPTED';

-- ---------------------------------------------------------------------------
-- 2. Wire ApplicationSource to a real column
-- ---------------------------------------------------------------------------
-- V45 defined vacancy.domain.ApplicationSource (WORKER_APPLIED / ADMIN_ASSIGNED) but deliberately left it
-- unwired to any column, flagging two options for this stage: derive it from assigned_by_admin_id's
-- nullability, or add a real column. Decision: a real column - deriving from nullability is fragile
-- against a plausible future change (e.g. an admin recording their own approval of a WORKER_APPLIED row
-- would also populate assigned_by_admin_id, silently breaking a "null means worker-applied" derivation),
-- and VacancyApplicationService.directAssign needs to stamp this explicitly regardless. NOT NULL with a
-- default backfills the table's current rows (there are none yet - nothing writes to this table before
-- this migration - but the column must still be NOT NULL-safe for any future bulk load).
ALTER TABLE vacancy_application ADD COLUMN source VARCHAR(20) NOT NULL DEFAULT 'WORKER_APPLIED';

-- ---------------------------------------------------------------------------
-- 3. Correct a V45 constraint that predates this column set
-- ---------------------------------------------------------------------------
-- uq_vacancy_application_vacancy_worker_accepted (V45) was written when ACCEPTED was assumed to be a
-- terminal, mutually-exclusive-per-(vacancy,worker) state ("at most one ACCEPTED at a time"). That
-- assumption no longer holds now that an ACCEPTED row's assignment can END (removal/auto-exit/vacancy-
-- ended - see section 1 above) while deliberately STAYING status='ACCEPTED' forever: status records the
-- historical decision outcome, while assignment_ended_at/assignment_ended_reason separately record
-- whether that accepted assignment is still active (see VacancyApplication's class Javadoc). Left
-- unchanged, the old index would permanently block ever re-assigning the same worker to the same vacancy
-- again after their first assignment ends - directly breaking this migration's own
-- VacancyApplicationService.directAssign for the realistic "worker left, slot was refilled" case the
-- business rules describe (auto-refill). Corrected to the real invariant: at most one CURRENTLY ACTIVE
-- (accepted and not yet ended) assignment per (vacancy, worker) pair. A partial unique index carries no
-- data of its own, so dropping and recreating it is non-destructive (no rows are touched). By this point
-- in the script, assignment_ended_at already exists (section 1 above), so this index's predicate resolves.
DROP INDEX uq_vacancy_application_vacancy_worker_accepted;
CREATE UNIQUE INDEX uq_vacancy_application_vacancy_worker_accepted
    ON vacancy_application (vacancy_id, worker_id) WHERE status = 'ACCEPTED' AND assignment_ended_at IS NULL;

-- ---------------------------------------------------------------------------
-- 4. Permission catalog - module 'vacancy_application', mirrors V47/V49/V50's INSERT shape exactly
-- ---------------------------------------------------------------------------
-- Deliberately a NEW module/code set, not a reuse of vacancy.assign_worker/vacancy.view_applicants
-- (seeded already by V47, still unwired) - this is what this round's own task explicitly specified.
-- NOTE for the developer: this does leave vacancy.assign_worker/vacancy.view_applicants permanently
-- orphaned (seeded, never wired to any endpoint, now redundant with vacancy_application.assign/.view
-- below) - flagging this rather than silently deleting/renaming already-seeded permission rows from a
-- prior migration; consider removing those two specific codes in a future cleanup migration once
-- confirmed unused (vacancy.cancel is NOT orphaned by this - it remains reserved for the genuinely
-- separate, not-yet-built cancellation flow). Deliberately NOT auto-granted to any admin_role_permission
-- row - same precedent as every other fresh module/action in this codebase; super-admin bypass covers
-- access until a human deliberately assigns these via the Roles screen.
INSERT INTO admin_permission (id, code, module, action, label) VALUES
    (gen_random_uuid(), 'vacancy_application.view', 'vacancy_application', 'view',
     'View the workers assigned/applied to a vacancy'),
    (gen_random_uuid(), 'vacancy_application.assign', 'vacancy_application', 'assign',
     'Directly assign a worker to a published vacancy'),
    (gen_random_uuid(), 'vacancy_application.remove', 'vacancy_application', 'remove',
     'Remove a worker from a vacancy (company/admin-initiated)');
