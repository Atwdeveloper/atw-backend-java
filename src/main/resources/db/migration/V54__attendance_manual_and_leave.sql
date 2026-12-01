-- V54__attendance_manual_and_leave.sql
-- Extends the brand-new "attendance" table (created by V53, owned by a separate, concurrently-written
-- migration/agent building online-punch capture and the daily-fact derivation engine - see
-- in.anytimework.atwbackend.attendance.domain.Attendance's own class Javadoc for the SHARED SCHEMA
-- CONTRACT both agents were given identically, and for why this migration does not and structurally
-- cannot re-declare that table) with the two columns THIS round's own module needs, and adds three new
-- tables this module owns outright: attendance_adjustment (the manual-entry/forgotten-checkout edit audit
-- log), leave_application, and worker_el_balance.
--
-- Dependency order: attendance (ALTER only - V53 must already have run; Flyway's own version ordering
-- guarantees this) -> attendance_adjustment -> leave_application -> worker_el_balance -> permissions.

-- ---------------------------------------------------------------------------
-- 1. attendance - two additive columns this module's manual-entry/forgotten-checkout flows need
-- ---------------------------------------------------------------------------
-- check_out_prefilled: true only for a row ManualAttendanceService.markForgottenCheckout() has touched -
-- distinguishes a REAL check-out time (worker or admin actually recorded one) from a SYSTEM-STAMPED
-- stand-in (the vacancy's own scheduled shift-end, written in because the worker never checked out) -
-- needed because approveAttendance's "never move a forgotten-checkout's time LATER than scheduled end"
-- ceiling rule cares about this specific fact. Kept as its own column rather than piggy-backing on
-- approval_reason = 'FORGOTTEN_CHECKOUT' (which a future caller could in principle reuse for a row this
-- particular ceiling rule shouldn't apply to) - deliberately decoupled.
--
-- is_bulk_entry: true only for a MANUAL row created via the bulk-mark-several-workers action (one shared
-- date/time applied to many vacancy_application_ids in one admin action) - a simple provenance flag for
-- display/audit ("was this one of N rows from a single bulk action, or an individual entry"), not a
-- foreign key to any batch/job table (no such table is warranted for this - see ManualAttendanceService's
-- own Javadoc).
ALTER TABLE attendance ADD COLUMN check_out_prefilled BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE attendance ADD COLUMN is_bulk_entry BOOLEAN NOT NULL DEFAULT FALSE;

-- ---------------------------------------------------------------------------
-- 2. attendance_adjustment - append-only edit audit log (was/now/who/when), one row per EDITED field
-- ---------------------------------------------------------------------------
-- Every value is stringified (old_value/new_value) rather than typed per-field - this is a generic audit
-- log for ANY attendance field a future edit path might touch (today: only check_out_at, via
-- approveAttendance's editedCheckOutAt), not a bespoke table per editable column. No updated_at/version -
-- deliberately: this row is never updated once written (an edit is always a NEW adjustment row, never a
-- correction of a previous one's own old_value/new_value), so BaseEntity's optimistic-locking/auditing
-- shape would be pure overhead here - same reasoning vacancy_status_history (V45) and
-- vacancy_lock_override_log (V45) already establish for this codebase's other append-only logs.
--
-- ON DELETE CASCADE on attendance_id - mirrors vacancy_status_history's identical choice: this log's only
-- reason to exist is as a detail view of its one parent attendance row, so it has no independent life of
-- its own if that row is ever removed (attendance rows are expected to be permanent historical facts in
-- practice, never actually deleted by any code in this module - this FK action only matters if that ever
-- changes). changed_by_admin_id is NOT NULL (every adjustment has a real actor - never SYSTEM) with
-- ON DELETE RESTRICT, not SET NULL like most "who did this" columns elsewhere in this schema - a NOT NULL
-- audit fact must never silently become orphaned/null; admin_user rows are soft-deleted in practice anyway
-- (AdminUser's own @SQLRestriction), so this RESTRICT is a structural backstop that should never actually
-- fire.
CREATE TABLE attendance_adjustment (
    id                  UUID         PRIMARY KEY,
    attendance_id       UUID         NOT NULL REFERENCES attendance (id) ON DELETE CASCADE,
    field_name          VARCHAR(50)  NOT NULL,
    old_value           VARCHAR(255),
    new_value           VARCHAR(255) NOT NULL,
    changed_by_admin_id UUID         NOT NULL REFERENCES admin_user (id) ON DELETE RESTRICT,
    reason              VARCHAR(500),
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX idx_attendance_adjustment_attendance_id ON attendance_adjustment (attendance_id, created_at);

-- ---------------------------------------------------------------------------
-- 3. leave_application
-- ---------------------------------------------------------------------------
-- One row per (vacancy_application_id, leave_date) - UNIQUE, so a worker can apply at most once for any
-- given shift date on a given assignment (a second application for the same date is always a logic error,
-- never a legitimate "second opinion" row - LeaveApplicationService.apply rejects the duplicate before it
-- ever reaches this constraint). status distinguishes an explicit company decision (APPROVED/REJECTED)
-- from the no-response-within-the-window case (SILENTLY_APPROVED) - both are "leave, not absence" per the
-- governing spec, but the ledger must keep them distinguishable (see LeaveApplicationService's own Javadoc
-- on the resolver that performs this transition). el_applied is a plain boolean read by this module's own
-- LeaveApplicationService.isElCovered - whether that day drew down the worker's EL balance at this company
-- (SALARY-type vacancy only; see worker_el_balance below).
--
-- vacancy_application_id REFERENCES vacancy_application(id) ON DELETE RESTRICT - mirrors every other FK
-- vacancy_application itself takes against vacancy/worker (V45): a leave record is permanent history, never
-- silently orphaned by a parent row disappearing (vacancy_application itself is never hard-deleted either -
-- see that entity's own class Javadoc).
--
-- "Must be submitted BEFORE the shift it concerns" is NOT a column-level CHECK here (leave_date >
-- CURRENT_DATE would freeze an otherwise-valid historical row the moment that date arrives, since
-- CURRENT_DATE advances - a CHECK constraint is re-validated on every write, not just insert, and "before
-- the shift" really means before that vacancy's own shift START time, a fact this table cannot see at all)
-- - enforced instead in LeaveApplicationService.apply at application time, the only point this rule can
-- actually mean anything (see that method's own Javadoc).
CREATE TABLE leave_application (
    id                     UUID         PRIMARY KEY,
    vacancy_application_id UUID         NOT NULL REFERENCES vacancy_application (id) ON DELETE RESTRICT,
    leave_date             DATE         NOT NULL,
    applied_at             TIMESTAMPTZ  NOT NULL,
    status                 VARCHAR(20)  NOT NULL DEFAULT 'PENDING',
    decided_by_admin_id    UUID REFERENCES admin_user (id) ON DELETE SET NULL,
    decided_at             TIMESTAMPTZ,
    el_applied             BOOLEAN      NOT NULL DEFAULT FALSE,
    created_at             TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at             TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_by             VARCHAR(100) DEFAULT 'system',
    updated_by             VARCHAR(100),
    version                BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT uq_leave_application_vacancy_application_date UNIQUE (vacancy_application_id, leave_date),
    -- Single constraint capturing BOTH the structural pairing (decided_by_admin_id/decided_at always
    -- both-null or both-set together) AND which statuses each state belongs to: PENDING/SILENTLY_APPROVED
    -- never have an explicit decider (a SILENTLY_APPROVED row's entire point is that nobody ever decided
    -- it); APPROVED/REJECTED always do.
    CONSTRAINT chk_leave_application_decision_consistency CHECK (
        (decided_by_admin_id IS NULL AND decided_at IS NULL AND status IN ('PENDING', 'SILENTLY_APPROVED'))
        OR (decided_by_admin_id IS NOT NULL AND decided_at IS NOT NULL AND status IN ('APPROVED', 'REJECTED'))
    ),
    -- el_applied (this day drew down the worker's EL balance, so it is PAID leave) only ever makes sense
    -- once the day is actually leave, not while still undecided or if ultimately rejected.
    CONSTRAINT chk_leave_application_el_applied_requires_approval CHECK (
        NOT el_applied OR status IN ('APPROVED', 'SILENTLY_APPROVED')
    )
);
CREATE INDEX idx_leave_application_vacancy_application_id ON leave_application (vacancy_application_id, leave_date);
-- Backs LeaveApplicationService's on-demand silent-approval resolver: "every still-PENDING row whose
-- leave_date has arrived" - a small, cheap partial index since PENDING rows are a small, constantly-
-- draining subset of the table (every row eventually leaves PENDING for good, one way or another).
CREATE INDEX idx_leave_application_pending_leave_date ON leave_application (leave_date) WHERE status = 'PENDING';

-- ---------------------------------------------------------------------------
-- 4. worker_el_balance - EL days PER (worker, company); EL MONEY (not modeled here - a payroll-engine
--    concern) travels with the worker instead, per the governing spec.
-- ---------------------------------------------------------------------------
-- el_days_used <= el_days_accrued is enforced by CHECK, not just application logic - a worker's EL balance
-- going negative (more used than ever accrued) would be a genuine data-integrity bug, worth a DB-level
-- backstop (same "defense in depth" reasoning as
-- chk_vacancy_application_removal_requires_reason_and_rating, V52). NUMERIC(6,2) allows half-day-equivalent
-- fractional EL accrual up to 9999.99 days - generous headroom over any realistic tenure, consistent with
-- this schema's "wide enough, never force a redesign for a plausible real value" convention (e.g.
-- payroll_rate's NUMERIC(14,4)).
--
-- worker_id/company_id are plain UUID columns with real DB foreign keys but NO JPA relationship on the
-- Java side (this codebase's standing cross-module-reference convention - see WorkerElBalance.java's own
-- Javadoc), mirroring vacancy_application.worker_id's identical choice (V45). ON DELETE RESTRICT for both -
-- an EL balance is real financial-adjacent history (EL money eventually gets paid out) that must never be
-- silently lost because the worker or company row disappeared.
CREATE TABLE worker_el_balance (
    id              UUID          PRIMARY KEY,
    worker_id       UUID          NOT NULL REFERENCES worker (id) ON DELETE RESTRICT,
    company_id      UUID          NOT NULL REFERENCES company (id) ON DELETE RESTRICT,
    el_days_accrued NUMERIC(6, 2) NOT NULL DEFAULT 0,
    el_days_used    NUMERIC(6, 2) NOT NULL DEFAULT 0,
    created_at      TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ   NOT NULL DEFAULT now(),
    created_by      VARCHAR(100)  DEFAULT 'system',
    updated_by      VARCHAR(100),
    version         BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT uq_worker_el_balance_worker_company UNIQUE (worker_id, company_id),
    CONSTRAINT chk_worker_el_balance_accrued_non_negative CHECK (el_days_accrued >= 0),
    CONSTRAINT chk_worker_el_balance_used_non_negative CHECK (el_days_used >= 0),
    CONSTRAINT chk_worker_el_balance_used_not_above_accrued CHECK (el_days_used <= el_days_accrued)
);

-- ---------------------------------------------------------------------------
-- 5. Permission catalog - modules 'attendance' and 'leave_application', mirrors V47/V49/V50/V52's INSERT
--    shape exactly. Deliberately NOT auto-granted to any admin_role_permission row - standing precedent;
--    super-admin bypass covers access until a human deliberately assigns these via the Roles screen.
-- ---------------------------------------------------------------------------
INSERT INTO admin_permission (id, code, module, action, label) VALUES
    (gen_random_uuid(), 'attendance.view', 'attendance', 'view',
     'View daily/monthly attendance reports'),
    (gen_random_uuid(), 'attendance.manual_entry', 'attendance', 'manual_entry',
     'Record manual attendance (single or bulk) for a day that could not be punched online'),
    (gen_random_uuid(), 'attendance.approve', 'attendance', 'approve',
     'Approve a pending manual-entry or forgotten-checkout attendance row'),
    (gen_random_uuid(), 'attendance.mark_forgotten_checkout', 'attendance', 'mark_forgotten_checkout',
     'Flag an attendance row as a forgotten check-out, pre-filling the scheduled shift-end time'),
    (gen_random_uuid(), 'leave_application.view', 'leave_application', 'view',
     'View leave applications'),
    (gen_random_uuid(), 'leave_application.apply', 'leave_application', 'apply',
     'Record a worker leave application for a future shift date'),
    (gen_random_uuid(), 'leave_application.approve', 'leave_application', 'approve',
     'Approve or reject a pending leave application'),
    (gen_random_uuid(), 'leave_application.el_balance_manage', 'leave_application', 'el_balance_manage',
     'View or adjust a worker''s EL day balance at a company (interim stand-in for the real accrual engine)');
