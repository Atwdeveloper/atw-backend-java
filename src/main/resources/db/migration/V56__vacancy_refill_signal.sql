-- V56__vacancy_refill_signal.sql
-- Vacancy auto-refill and end-date extension (governing spec Sec 6.5):
--   "Auto-refill (default on): when a worker exits or is removed, the slot reopens and the outreach queue
--   runs, provided at least the admin minimum days remain before the end date. End-date extension: workers
--   continue automatically and are notified. A worker whose extended days overlap another booking keeps
--   his old end date; his slot refills after it."
--
-- SCOPE, confirmed for this round: "the outreach queue runs" (finding/contacting candidate replacement
-- workers) needs a worker-discovery/matching/push-notification system that does not exist anywhere in this
-- codebase yet (no worker-portal auth, no matching engine) - building that is explicitly OUT OF SCOPE.
-- What this migration backs is the TRIGGER DETECTION and a QUERYABLE SIGNAL only - vacancy_refill_signal
-- below - the same "detect the condition, expose it as data, defer the actual downstream action" pattern
-- vacancy.application.VacancyApplicationService's own Javadoc already established for auto-refill in
-- general. See vacancy.application.VacancyRefillSignalService's own class Javadoc for the full design.
--
-- Dependency order: payroll_rate (one new admin-configurable constant) -> vacancy_refill_signal -> permissions.

-- ---------------------------------------------------------------------------
-- 1. payroll_rate - one new admin-configurable constant this module's auto-refill trigger needs
-- ---------------------------------------------------------------------------
-- AUTO_REFILL_MIN_DAYS_REMAINING: reuses the existing, already-effective-dated payroll_rate mechanism
-- (PayrollRateLookupService) rather than inventing a second one - PayrollRateType's own Javadoc already
-- anticipated "the handful of plain counts payroll/attendance formulas need" (see
-- GRACE_PERIOD_DEFAULT_MINUTES et al., seeded by V53 for the identical reason). 7 (days) is a PILOT
-- DEFAULT only - "is it even worth refilling a slot this close to the vacancy's own end" is an
-- operational-policy judgment call, not a statutory figure, and is flagged here for explicit developer/
-- business confirmation, same as every other pilot-default seed value in this codebase's migrations
-- (e.g. V53's GRACE_PERIOD_DEFAULT_MINUTES = 30).
INSERT INTO payroll_rate (id, rate_type, rate_value, effective_from, status, created_at, updated_at, created_by, version) VALUES
    (gen_random_uuid(), 'AUTO_REFILL_MIN_DAYS_REMAINING', 7.0000, DATE '2026-01-01', 'ACTIVE', now(), now(), 'system', 0);

-- ---------------------------------------------------------------------------
-- 2. vacancy_refill_signal
-- ---------------------------------------------------------------------------
-- The one new table this round owns outright - see vacancy.domain.VacancyRefillSignal's own class Javadoc
-- for the full field-by-field reasoning. ON DELETE CASCADE on vacancy_id - this signal is intra-module
-- data with no life of its own beyond its one owning vacancy, mirroring vacancy_status_history's identical
-- choice (unlike every OTHER vacancy_id column in this module, which is a plain cross-module-reference-
-- style UUID with no real FK).
--
-- triggered_reason reuses vacancy.domain.AssignmentEndedReason as its source of truth - a plain VARCHAR,
-- no CHECK enumerating its values, same convention as every other enum-backed column in this schema
-- (vacancy_application.removal_reason, vacancy_application.source, ...): the Java enum is authoritative,
-- not the database.
--
-- status (OPEN/CLOSED): CLOSED once a replacement is actually assigned via VacancyApplicationService
-- .directAssign (VacancyRefillSignalService.closeOpenSignal), or - NOT YET BUILT this round, flagged
-- explicitly in this phase's own final report, not a silent gap - once a still-OPEN signal's vacancy later
-- drifts to within AUTO_REFILL_MIN_DAYS_REMAINING days of its own endDate without ever being refilled (a
-- future scheduled sweep's job).
--
-- At most one OPEN signal per vacancy makes sense (a second one while the first is still unaddressed adds
-- no information) - enforced here as a genuine partial UNIQUE index (not merely documented), mirroring
-- vacancy_application's own uq_vacancy_application_vacancy_worker_accepted precedent for "at most one
-- active X per Y" as a real database guarantee. VacancyRefillSignalService also checks-before-insert as a
-- defense-in-depth backstop - this index is never expected to actually fire in practice, since every
-- caller already holds the owning vacancy row's pessimistic lock for the whole transaction before ever
-- raising a signal (see that service's own class Javadoc), the same "service checks first, DB constraint
-- is the structural guarantee, never the primary guard" discipline this codebase uses throughout.
CREATE TABLE vacancy_refill_signal (
    id               UUID         PRIMARY KEY,
    vacancy_id       UUID         NOT NULL REFERENCES vacancy (id) ON DELETE CASCADE,
    triggered_at     TIMESTAMPTZ  NOT NULL,
    triggered_reason VARCHAR(30)  NOT NULL,
    status           VARCHAR(10)  NOT NULL DEFAULT 'OPEN',
    closed_at        TIMESTAMPTZ,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_by       VARCHAR(100) DEFAULT 'system',
    updated_by       VARCHAR(100),
    version          BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT chk_vacancy_refill_signal_closed_pair
        CHECK ((status = 'CLOSED' AND closed_at IS NOT NULL) OR (status = 'OPEN' AND closed_at IS NULL))
);
CREATE UNIQUE INDEX uq_vacancy_refill_signal_vacancy_open ON vacancy_refill_signal (vacancy_id) WHERE status = 'OPEN';
CREATE INDEX idx_vacancy_refill_signal_status ON vacancy_refill_signal (status);

-- ---------------------------------------------------------------------------
-- 3. Permission catalog - module 'vacancy_refill', mirrors V52/V53/V54's INSERT shape exactly
-- ---------------------------------------------------------------------------
-- A single read-only permission - this round builds no mutating admin endpoint over this table at all
-- (every write happens internally, from VacancyApplicationService/VacancyAssignmentLookupServiceImpl/
-- VacancyService's own business logic, never from a direct admin action). Deliberately NOT auto-granted to
-- any admin_role_permission row - standing precedent; super-admin bypass covers access until a human
-- deliberately assigns it via the Roles screen.
INSERT INTO admin_permission (id, code, module, action, label) VALUES
    (gen_random_uuid(), 'vacancy_refill.view', 'vacancy_refill', 'view',
     'View vacancies currently flagged as needing a replacement worker (auto-refill signal)');
