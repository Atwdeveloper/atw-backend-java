-- V55__worker_deduction.sql
-- Company-side worker deductions (governing spec Sec 5.6): food/lunch, accommodation, travel, and custom
-- deductions a company applies against a worker's pay, one-time or recurring (every attended day). Uniform
-- is explicitly NOT a company deduction per the spec, so no such type exists here.
--
-- This migration only builds the deduction CATALOG/APPROVAL side (this round's own task). The payroll-credit
-- engine that actually APPLIES a deduction against a day's credit is a separate, later phase - see
-- in.anytimework.atwbackend.payroll.application.lookup.DeductionLookupService, the real, working seam this
-- migration's own module exposes for that engine to consume (no placeholder/stub left behind - see that
-- interface's own Javadoc for why this matters).

-- ---------------------------------------------------------------------------
-- worker_deduction
-- ---------------------------------------------------------------------------
-- company_id/worker_id: plain UUID columns with a real DB foreign key but NO JPA relationship on the Java
-- side - this codebase's standing cross-module-reference convention (company/worker are different modules),
-- mirroring vacancy_application.worker_id/worker_el_balance.worker_id's identical choice. ON DELETE RESTRICT
-- for both: a deduction is financial-adjacent history that must never be silently lost because the company
-- or worker row disappears (same reasoning as worker_el_balance, V54).
--
-- vacancy_application_id: nullable, set only when this row was created via the "whole vacancy" bulk-
-- selection convenience (one deduction row per currently-assigned worker) - for audit/display ONLY. The
-- payroll engine's own per-credit read (DeductionLookupService.activeDeductionsFor) never looks at this
-- column, only at worker_id+company_id - a deduction keeps applying for as long as the worker has
-- attendance-driven credits at this company, regardless of which specific vacancy_application happened to
-- be selected at creation time (a worker can move between vacancies at the same company without losing or
-- gaining deductions by accident). ON DELETE SET NULL - vacancy_application rows are never hard-deleted in
-- practice (see that entity's own class Javadoc), so this FK action is a backstop that should not actually
-- fire; it is deliberately NOT ON DELETE RESTRICT/CASCADE because losing this purely-cosmetic audit pointer
-- must never block deleting (or be forced to delete) an unrelated row.
--
-- deduction_type: VARCHAR, no CHECK enumerating values - the Java enum DeductionType is the single source
-- of truth, this schema's standing convention for every other enum-backed status column (e.g. vacancy_type,
-- removal_reason - see V52's own migration comment for this exact precedent).
--
-- amount: NUMERIC(10,2), matching this schema's existing money-column convention (vacancy.pay_rate, V45) -
-- the per-OCCURRENCE rupee amount (charged once for a one-time deduction, or once per attended day for a
-- recurring one - see DeductionLookupService's own Javadoc for exactly how "per attended day" is read).
--
-- recurring: NOT NULL. Deliberately NO separate "is this recurring deduction still active" lifecycle/state
-- machine - a recurring deduction naturally stops mattering the moment the payroll engine has no more
-- attendance-driven credits to apply it against (worker exited => no assignment => no credits => no
-- occasions to deduct). Building a parallel active/stopped flag here would duplicate a fact the assignment
-- lifecycle (vacancy_application.assignment_ended_at, owned by the vacancy module) already carries, for no
-- behavioral benefit - see WorkerDeduction's own class Javadoc for the full reasoning.
--
-- applied_at: nullable, ONLY ever meaningful for a ONE-TIME (recurring = FALSE) deduction - marks the single
-- payroll credit that already consumed it, so the payroll engine's sweep never double-charges the same
-- one-time deduction against two different days. A RECURRING deduction has no such "already used" concept
-- (it is read again every eligible day), so applied_at must stay NULL for it - see
-- chk_worker_deduction_applied_at_only_one_time below. See DeductionLookupService.markApplied's own Javadoc
-- for the full "why a column, not a separate ledger table" reasoning.
--
-- approval_status: NOT_REQUIRED for FOOD/ACCOMMODATION/TRAVEL (the spec's own "No worker consent step" and
-- silence on any approval requirement for these three - they are usable immediately on creation); CUSTOM
-- alone starts PENDING_APPROVAL and requires a DIFFERENT admin's maker-checker decision (the spec's explicit
-- requirement) before DeductionLookupService will ever return it. chk_worker_deduction_custom_approval_only
-- below backstops that only CUSTOM rows may ever carry a status other than NOT_REQUIRED.
--
-- requested_by_admin_id: NOT NULL, ON DELETE RESTRICT - an audit fact ("who asked for this deduction") that
-- must never silently become orphaned, mirroring attendance_adjustment.changed_by_admin_id's identical
-- choice (V54); admin_user rows are soft-deleted in practice anyway (AdminUser's own @SQLRestriction), so
-- this RESTRICT is a structural backstop that should never actually fire.
--
-- decided_by_admin_id/decided_at: nullable, ON DELETE SET NULL for the admin id - mirrors
-- leave_application.decided_by_admin_id/decided_at (V54) exactly, including the structural "both null or
-- both set" pairing enforced below.
CREATE TABLE worker_deduction (
    id                     UUID          PRIMARY KEY,
    company_id             UUID          NOT NULL REFERENCES company (id) ON DELETE RESTRICT,
    worker_id              UUID          NOT NULL REFERENCES worker (id) ON DELETE RESTRICT,
    vacancy_application_id UUID REFERENCES vacancy_application (id) ON DELETE SET NULL,
    deduction_type         VARCHAR(20)   NOT NULL,
    amount                 NUMERIC(10, 2) NOT NULL,
    recurring              BOOLEAN       NOT NULL,
    approval_status        VARCHAR(20)   NOT NULL DEFAULT 'NOT_REQUIRED',
    requested_by_admin_id  UUID          NOT NULL REFERENCES admin_user (id) ON DELETE RESTRICT,
    decided_by_admin_id    UUID REFERENCES admin_user (id) ON DELETE SET NULL,
    decided_at             TIMESTAMPTZ,
    applied_at             TIMESTAMPTZ,
    reason                 VARCHAR(500),
    created_at             TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at             TIMESTAMPTZ   NOT NULL DEFAULT now(),
    created_by             VARCHAR(100)  DEFAULT 'system',
    updated_by             VARCHAR(100),
    version                BIGINT        NOT NULL DEFAULT 0,

    CONSTRAINT chk_worker_deduction_amount_positive CHECK (amount > 0),

    -- Structural pairing, identical shape to chk_leave_application_decision_consistency (V54): a decision
    -- is always both-fields-set, an undecided row always both-fields-null, and the status set carried by
    -- each side never overlaps the other.
    CONSTRAINT chk_worker_deduction_decision_consistency CHECK (
        (decided_by_admin_id IS NULL AND decided_at IS NULL AND approval_status IN ('NOT_REQUIRED', 'PENDING_APPROVAL'))
        OR (decided_by_admin_id IS NOT NULL AND decided_at IS NOT NULL AND approval_status IN ('APPROVED', 'REJECTED'))
    ),

    -- Only a CUSTOM deduction ever carries an approval_status other than NOT_REQUIRED - FOOD/ACCOMMODATION/
    -- TRAVEL are always immediately usable per the spec, never routed through maker-checker.
    CONSTRAINT chk_worker_deduction_custom_approval_only CHECK (
        deduction_type = 'CUSTOM' OR approval_status = 'NOT_REQUIRED'
    ),

    -- applied_at (one-time-consumption tracking) only ever makes sense for a ONE-TIME deduction - a
    -- recurring row is read fresh every eligible day and must never be marked "consumed".
    CONSTRAINT chk_worker_deduction_applied_at_only_one_time CHECK (
        NOT recurring OR applied_at IS NULL
    )
);

-- The hot-path read DeductionLookupService.activeDeductionsFor makes once per worker+company per payroll
-- credit - exactly the lookup this task's own design calls for.
CREATE INDEX idx_worker_deduction_worker_company ON worker_deduction (worker_id, company_id);

-- ---------------------------------------------------------------------------
-- Permission catalog - module 'deduction', mirrors V47/V49/V50/V52/V54's INSERT shape exactly. Deliberately
-- NOT auto-granted to any admin_role_permission row - standing precedent; super-admin bypass covers access
-- until a human deliberately assigns these via the Roles screen.
-- ---------------------------------------------------------------------------
INSERT INTO admin_permission (id, code, module, action, label) VALUES
    (gen_random_uuid(), 'deduction.view', 'deduction', 'view',
     'View worker deductions'),
    (gen_random_uuid(), 'deduction.create', 'deduction', 'create',
     'Create a worker deduction (single worker, several workers, or a whole vacancy)'),
    (gen_random_uuid(), 'deduction.approve', 'deduction', 'approve',
     'Approve or reject a pending CUSTOM worker deduction (maker-checker)');
