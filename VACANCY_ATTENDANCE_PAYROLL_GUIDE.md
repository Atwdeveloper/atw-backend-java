# Vacancy + Attendance + Payroll — Developer Learning Guide

This is a teacher-style walkthrough of the three modules you asked about, written for a backend developer
who knows the business (from the old Laravel app) but is still learning Spring Boot. It covers what each
module does, why it behaves the way it does, the full request→database flow, the complete database schema
(every table, every column, with example rows), and how the three modules talk to each other.

Everything here was read directly out of the real Flyway migrations (`V45`–`V63`) and the real service
classes (`VacancyService`, `VacancyApplicationService`, `AttendanceService`, `ManualAttendanceService`,
`LeaveApplicationService`, `PayrollCreditSweepService`, `PayrollCreditService`, `PayrollSplitCalculator`,
`PayrollMonthCloseService`, `DeductionService`) — not guessed. Where the code itself flags something as a
judgment call, a known gap, or a question for you, that is called out explicitly.

**Companion references already in the repo** (API-contract level detail, endpoint-by-endpoint):
`docs/vacancy-api.md`, `docs/attendance-api.md`, `docs/payroll-api.md`, `FRONTEND_FEATURE_GUIDE.md`, and the
3 Postman collections under `postman/`. This guide is the "why and how it fits together" layer underneath
those.

> **Payroll redesign step 1e (21 Dec 2026).** A vacancy no longer carries its own pay terms (bonus %, EL,
> overtime multiplier / minimum hours / base, night allowance) or a cost snapshot. Its pay comes from its type's
> **Pay Structure**; the company only picks the values the admin left open (`payValues`), and **publishing locks
> the pay terms in payroll** (`vacancy_pay_structure` + `vacancy_pay_component_value`). §2.3–§2.6 and the
> `vacancy` table below are updated. The credit sections (§4) still describe **today's** credit engine, which
> step 1f replaces; until then it makes no overtime credits and gives Salary day credits no Bonus or EL. Full
> rules: `docs/payroll-api.md` §6.12 and `docs/payroll-redesign-plan.md` §18 AH.

---

## Table of contents

1. [The big picture — how the three modules connect](#1-the-big-picture)
2. [Vacancy module](#2-vacancy-module)
3. [Attendance module](#3-attendance-module)
4. [Payroll module](#4-payroll-module)
5. [One worker's story across all three modules](#5-one-workers-story-across-all-three-modules)
6. [Known gaps and decisions still waiting on you](#6-known-gaps-and-decisions-still-waiting-on-you)

---

## 1. The big picture

Think of the three modules as a pipeline, left to right:

```
VACANCY                 ATTENDANCE                  PAYROLL
--------                 ----------                  -------
A company posts a   →    A worker checks in/out  →   Every settled attendance day
job opening              each day. The system        is converted into money:
("vacancy"), an           turns raw punches into      gross pay, PF/ESIC/gratuity,
admin assigns a           a day-level FACT:           deductions, net pay. Grouped
worker to it.             PRESENT / ABSENT /          into a monthly close per
                          ON_LEAVE, with approval      company so it can eventually
                          routing for anything          be paid out.
                          unusual.
```

* **Vacancy** answers: *what is the job, what does it pay, who is allowed to do it, is a worker currently
  assigned to it?*
* **Attendance** answers: *did the worker actually show up today, and what are the raw facts about that
  day (check-in/out time, late, overtime, on leave, absent)?*
* **Payroll** answers: *given those facts, how much money does the worker earn for that day, and how much
  of it is PF/ESIC/tax/deductions?*

Each module **only reaches into the module before it through a narrow, named interface** — never by
touching another module's database tables directly. This is a deliberate architecture rule (Spring
Modulith enforces it at build/test time — `ModularityTests`) so that, for example, the Payroll module can
never accidentally query `vacancy_application` directly; it can only ask Vacancy's own
`VacancyAssignmentLookupService` for a read-only summary. You'll see this pattern named explicitly
throughout: *"depends on the vacancy module ONLY through `VacancyAssignmentLookupService`, never a direct
repository/entity reference."*

One consequence worth knowing: **Payroll is not allowed to depend on Attendance, and Attendance is not
allowed to depend on Payroll "backwards"** (that would create a dependency cycle, which Spring Modulith
forbids and the build literally fails on). So the class that bridges attendance-facts → payroll-money,
`PayrollCreditSweepService`, deliberately **lives inside the Attendance module**, not the Payroll module —
because Attendance is the one module that is already allowed to depend on *both* Vacancy and Payroll at
once. This is probably the single most important architectural fact to remember when you're trying to find
"where does X happen" in the codebase.

---

## 2. Vacancy module

### 2.1 What it's for

A **vacancy** is one job posting: "Security Guard, Pune Plant 1, ₹700/day, 2 openings, Jan–Jun 2026." A
company doesn't hire workers directly — they post a vacancy, and an admin assigns real workers into its
open slots. The vacancy record is also where every pay-structure decision lives (pay rate, bonus, EL,
overtime rules, trial period) — this is why it's the single most "locked down" entity in the whole backend:
once workers are relying on these terms, they can't be silently changed.

### 2.2 Lifecycle: DRAFT → PUBLISHED → (CANCELLED / COMPLETED)

```
         create()                    publish()
DRAFT ──────────────→  DRAFT  ─────────────────→  PUBLISHED  ──(not built yet)──→  CANCELLED / COMPLETED
                                                        │
                                                        └─ workers can be assigned once here
```

Only **`DRAFT → PUBLISHED`** actually exists today. `CANCELLED`/`COMPLETED` are real column values the
database already understands, but there is no code path that reaches them yet — cancellation is explicitly
future work ("Phase 2", not built).

* **DRAFT** — an admin is still configuring the posting. Almost everything can be freely edited.
* **PUBLISHED** — the vacancy is "live": workers can be assigned to it. From this point on, most of the
  commercial terms are frozen (see §2.4).
* A **DRAFT vacancy can be hard-deleted** (nothing points to it yet). A **PUBLISHED vacancy can never be
  deleted** — only cancelled (once that's built).

### 2.3 Vacancy types — the four shapes of "how this job pays"

| `vacancy_type` | `pay_rate` means... | Pay Structure (seed) | Has trial in... |
|---|---|---|---|
| `SALARY` | ₹ per **month** | Bonus and EL **on top** of the rate; the company may pick Bonus 8.33–20% and EL 1.25–3 days | **days** |
| `DAILY` | ₹ per **day** | Bonus 8.33% and EL 5% **inside** the rate, fixed | hours |
| `HOURLY` | ₹ per **hour** | as Daily | hours |
| `PIECE_RATE` | ₹ per **piece/unit completed** | as Daily, no Overtime Pay | hours |

The admin can change a Pay Structure (Payroll Setup); the company sees which values it may change from
`GET /api/v1/admin/payroll/pay-options?vacancyType=`.

This single field quietly changes dozens of downstream formulas — minimum-wage comparisons, bonus-base
ceilings, the component split, the trial-pass calculation, even which admin form fields are shown at all
(see `vacancy_type_field_config` below). It is a **Tier 1 locked field** — can never change after publish.

### 2.4 Field locking — the single most important rule in this module

Once a vacancy is published, a company cannot quietly change the deal a worker already joined under. The
rules come in two tiers plus a few "directional" ones, enforced in `VacancyService.update()` against a
freshly row-locked copy of the vacancy (so two concurrent edits can never both "win"):

**Tier 1 — locked the instant status becomes `PUBLISHED`** (never editable again, for the life of the
posting):
`vacancy_type`, `designation_id`, `company_address_id`, `shift_start_time`, `shift_end_time`,
`lunch_duration_minutes`, `lunch_paid`, `food_provided`, `week_off_days`, `overtime_allowed`,
`payout_frequency`, the pay picks (`vacancy_pay_value`, compared as a set), `transport_safety_confirmed`.

**Tier 2 — locked only once PUBLISHED *and* at least one worker has ever joined** (`first_applicant_at` is
set): `start_date`, `trial_period_days`, `trial_period_hours`, `trial_period_paid`, `auto_refill_enabled`,
`minimum_rating`.

*Why the two-step Tier 2 gate?* Before anyone has joined, there's no one to protect from a changed deal, so
these fields can still move. The moment the first worker is actually placed, freezing them too.

**Directional only (can move one way forever, once published):**
* `pay_rate` — can only go **up**.
* `headcount_required` — can only go **up**, and can never drop below `headcount_filled` (workers already
  placed), in any status.
* `end_date` — can only be **extended**, never moved earlier (there's no shortening/early-cancel flow yet
  — that's the not-yet-built cancellation feature).

A submitted value that's *identical* to what's already there is always accepted as a no-op — it's only a
genuine *change* to a locked field that's rejected.

**A subtle extension rule**: if you extend `end_date` and a worker currently on this vacancy also happens
to have *another* active assignment elsewhere that would now overlap the newly-added days, that worker's
assignment on **this** vacancy is ended immediately (reason `EXTENSION_CONFLICT`) rather than silently
double-booking them. This also raises an auto-refill signal for the now-reopened slot (§2.8).

### 2.5 Publishing — the compliance gate that locks the pay terms

`publish()` is a **fail-closed gate**: every check below runs in order, and the very first failure throws —
nothing is silently skipped just because a value happens to be missing. It is one transaction, so a refusal
anywhere leaves the vacancy `DRAFT` with nothing locked.

1. Must currently be `DRAFT`.
2. If the shift overlaps the **night window** (Payroll Setting `NIGHT_SHIFT_WINDOW`, 22:00–06:00 from
   01-Jan-2026), `transport_safety_confirmed` must be true.
3. **Payroll quotes the vacancy and locks its pay terms** (`VacancyPayTermsService.lockAtPublish`). It takes the
   Pay Structure version in force today and the company's picks, finds the minimum wage (company address's state
   + designation's skill category; missing → rejected), and runs the same engine Try it uses. It refuses if a
   pick is no longer valid, or the quote has a **block**:
   * **minimum wage** — the engine's own check (spec §6.3): the rate must carry Basic at the minimum wage with
     the Included Benefits on top. Daily and Hourly are checked on the shift's paid hours, Salary on 26 days
     ("salary minimum-wage check: days") × 8 hours; Piece Rate is not checked. Example: a 4-hour ₹200 day is
     ₹45.28 an hour after its Benefits, above a ₹35.38 minimum, so it passes. A failure names the lowest
     passing rate;
   * Bonus % below the legal minimum, or Salary EL days below the floor (Overtime below the legal multiplier only
     **warns**).
   Otherwise it saves `vacancy_pay_structure` (the version, effective today) and `vacancy_pay_component_value`
   (**every** value in force, the fixed ones too), with the quote as JSON.
4. **Only for `SALARY`/`DAILY`**: if the designation has a `max_daily_gross_pay_cap` and the quote's gross pay
   per day (the rate plus the Benefits paid on top) exceeds it, resolve the `GROSS_PAY_CAP_ENFORCEMENT` setting
   — `WARN` publishes anyway with a warning on the response; `BLOCK` rejects outright (and the lock is rolled
   back).
5. Stamp `status = PUBLISHED`, `published_at`, and write a status-history row. The answer to "what was this
   vacancy's pay at the moment it went live?" is now the lock: `GET /api/v1/admin/payroll/vacancies/{id}/pay-terms`.

### 2.6 Cost preview — "what will this actually cost the company?"

A live, on-demand quote from payroll's engine (`GET` cost preview): one worker for one shift (Salary: one
month), with the platform fee and GST, plus `totalForHeadcount` = the grand total × the **current**
`headcount_required` (headcount can increase after publish). A DRAFT is quoted on today's Pay Structure version
with its picks (exactly what publish would do, blocks included); a PUBLISHED vacancy on its **locked** version
and values, with today's law, settings and minimum wage and its current `pay_rate`.

### 2.7 Assigning and removing workers

This is `VacancyApplicationService` — the thing that turns an open slot into a real person doing the job.

**Direct-assign** (`directAssign`) — an admin places a worker straight into a `PUBLISHED` vacancy (there is
**no "worker applies, admin approves" flow in production use** — see §6). Checks, in order: vacancy is
`PUBLISHED`; there's an open slot (`headcount_filled < headcount_required`); the worker exists and is
active; the worker isn't *already* actively assigned to this same vacancy. On success: increments
`headcount_filled`, and — only the very first time this vacancy ever gets an assignment — stamps
`first_applicant_at` (which is what flips on Tier 2 locking, §2.4).

**Remove worker** (`removeWorker`) — ends a worker's *currently active* assignment. Requires a
`removal_reason` (`PERFORMANCE`/`MISCONDUCT`/`ROLE_ENDED`/`OTHER`) and a 1–5 `exit_rating` — **unless** the
removal is `company_caused` (e.g. the company itself is suspended), in which case both are optional ("no
rating impact" when it isn't the worker's fault). Decrements `headcount_filled` and raises an auto-refill
signal if eligible.

Both methods lock the **parent vacancy row** first and hold that lock for the whole transaction — this is
what makes it impossible for two concurrent assignments to ever overfill a vacancy, even under a genuine
race.

Note: one `vacancy_application` row represents **both** the historical decision (`status`: mostly always
`ACCEPTED` in practice) **and**, independently, whether that acceptance is still an active assignment today
(`assignment_ended_at`/`assignment_ended_reason`). `status` never moves away from `ACCEPTED` once an
assignment starts — "did it end" is a completely separate pair of columns. This lets a worker be
re-assigned to the same vacancy a second time later (after their first stint ends) without the database
thinking that's a contradiction.

### 2.8 Auto-refill signals — "this slot needs a replacement"

When a worker's assignment ends for any reason (removed, auto-exited by Attendance, an extension conflict),
`VacancyRefillSignalService` checks whether this vacancy still has an open slot, `auto_refill_enabled` is
true, and there's still enough runway left before `end_date` (≥ `AUTO_REFILL_MIN_DAYS_REMAINING`, 7 days by
default) — not worth chasing a replacement for a vacancy about to end anyway. If so, it raises an `OPEN`
signal row. **This is a signal only** — there is no worker-matching/outreach engine in this codebase at all
yet (that needs a worker-portal and a matching system that don't exist). An admin can see the open-signal
list and manually direct-assign a replacement, which automatically closes the signal.

### 2.9 Database tables — Vacancy module

#### `vacancy` — the job posting itself

| Column | Type | Notes |
|---|---|---|
| `id` | UUID PK | |
| `vacancy_code` | VARCHAR(20) UNIQUE | server-generated, `VAC` + 7-digit sequence, e.g. `VAC0000001` |
| `company_id` | UUID NOT NULL | FK → `company`, `RESTRICT` |
| `company_address_id` | UUID NOT NULL | FK → `company_address` — **composite** FK `(company_address_id, company_id)` so a mismatched pair is structurally impossible |
| `designation_id` | UUID NOT NULL | FK → `designation`, `RESTRICT` |
| `vacancy_type` | VARCHAR(20) | `SALARY` / `DAILY` / `HOURLY` / `PIECE_RATE` — Tier 1 |
| `status` | VARCHAR(20) default `DRAFT` | `DRAFT` / `PUBLISHED` / `CANCELLED` / `COMPLETED` |
| `headcount_required` | INT | > 0; increase-only once published |
| `headcount_filled` | INT default 0 | system-maintained only, 0 ≤ x ≤ `headcount_required` |
| `pay_rate` | NUMERIC(10,2) | > 0; increase-only once published |
| `start_date` / `end_date` | DATE | end ≥ start; end extend-only once published — Tier 2 / directional |
| `shift_start_time` / `shift_end_time` | TIME | Tier 1 |
| `lunch_duration_minutes` | INT default 0 | Tier 1 |
| `lunch_paid` / `food_provided` | BOOLEAN default false | Tier 1 |
| `week_off_days` | VARCHAR(10)[] default `{}` | native Postgres text array of day names, e.g. `{SUNDAY}` — Tier 1 |
| `overtime_allowed` | BOOLEAN default false | Tier 1 |
| `payout_frequency` | VARCHAR(20) nullable | `DAILY`/`WEEKLY`/`MONTHLY` — Tier 1 |
| `transport_safety_confirmed` | BOOLEAN default false | Tier 1 |
| `trial_period_days` | INT nullable | SALARY trials — Tier 2 |
| `trial_period_hours` | INT nullable | non-SALARY trials — Tier 2 (added V51) |
| `trial_period_paid` | BOOLEAN default false | Tier 2 |
| `auto_refill_enabled` | BOOLEAN default true | Tier 2 (added V51) |
| `minimum_rating` | NUMERIC(2,1) nullable | Tier 2 |
| `first_applicant_at` | TIMESTAMPTZ nullable | set on first ever assignment; gates Tier 2 |
| `published_at` | TIMESTAMPTZ nullable | |
| `created_at`/`updated_at`/`created_by`/`updated_by`/`version` | audit columns | standard on every table in this schema |

`V73` (step 1e) dropped `overtime_rate_multiplier`, `overtime_minimum_hours`, `overtime_base`, `bonus_percent`,
`el_amount`, `night_allowance_amount`, `minimum_wage_rate_snapshot` and the four `cost_*` columns. Their
replacements:

| Table (owner) | What it holds |
|---|---|
| `vacancy_pay_value` (vacancy) | The company's picks: PK (`vacancy_id`, `pay_component_id`), `value` NUMERIC(14,4) ≥ 0, `starts_after_hours` 0–24 (Overtime Pay only). Free while DRAFT, Tier 1 once published. |
| `vacancy_pay_structure` (payroll) | One row per period of a vacancy's pay terms: `vacancy_id`, `pay_structure_version_id`, `effective_from` (UNIQUE per vacancy), `change_kind` (`PUBLISH` now; `MOVE` / `LOCK_BREAK` later), `reason`, `changed_by_admin_id`, `quote_snapshot` JSONB. |
| `vacancy_pay_component_value` (payroll) | The complete values of one period: every active Benefit and Extra Pay component with a value, UNIQUE (period, component). |

Already-published vacancies were backfilled with a `PUBLISH` period on the version in force on their publish date,
with that version's **default** values (`quote_snapshot = {"backfilled": true}`); their old values were not kept.

**Example row** (what we'll follow through the rest of this guide):

| id | vacancy_code | company | designation | type | status | headcount req/filled | pay_rate | dates | shift |
|---|---|---|---|---|---|---|---|---|---|
| `vac-0001` | `VAC0000001` | BlueOak Facilities Pvt Ltd | Security Guard | `DAILY` | `PUBLISHED` | 2 / 1 | 700.00 | 2026-01-01 → 2026-06-30 | 09:00–18:00 |

#### `vacancy_status_history` — append-only audit trail

| Column | Type | Notes |
|---|---|---|
| `id` | UUID PK | |
| `vacancy_id` | UUID NOT NULL | FK → `vacancy`, `CASCADE` (a deleted DRAFT takes its own history with it) |
| `from_status` | VARCHAR(20) nullable | null on the very first row |
| `to_status` | VARCHAR(20) NOT NULL | |
| `reason` | VARCHAR(500) nullable | |
| `changed_by_admin_id` | UUID nullable | FK → `admin_user`, `SET NULL` |
| `changed_by_admin_email` | VARCHAR(320) nullable | snapshotted so history survives the admin's account later changing/leaving |
| audit columns | | |

**Example rows** for `vac-0001`: `(null → DRAFT)` on creation, `(DRAFT → PUBLISHED)` on publish.

#### `vacancy_type_field_config` — tells the frontend which fields to show per vacancy type

| Column | Type | Notes |
|---|---|---|
| `id` | UUID PK | |
| `vacancy_type` | VARCHAR(20) | |
| `field_key` | VARCHAR(30) | one of 5: `OVERTIME_TERMS`, `PAYOUT_FREQUENCY`, `TRIAL_PERIOD`, `WEEK_OFF_DAYS`, `LUNCH_TERMS` (`V73` deleted `BONUS_PERCENT`, `EL_AMOUNT`, `NIGHT_ALLOWANCE`) |
| `visible` | BOOLEAN default true | |
| `default_value` | VARCHAR(255) nullable | pre-fill value when hidden |
| UNIQUE (`vacancy_type`, `field_key`) | | |

20 rows total (4 types × 5 keys). The backend **never enforces this as validation** — a hidden field's
submitted value is still accepted; it only controls what the frontend *shows*. Example: `WEEK_OFF_DAYS` only
shows for `SALARY`; `LUNCH_TERMS` only shows for `HOURLY`. The pay fields come from the Pay Structure instead.

#### `vacancy_application` — one worker's application-or-assignment against one vacancy

This is the busiest table in the module — it doubles as both "the decision" and "is the assignment still
active," as explained in §2.7.

| Column | Type | Notes |
|---|---|---|
| `id` | UUID PK | |
| `vacancy_id` | UUID NOT NULL | FK → `vacancy`, `RESTRICT` |
| `worker_id` | UUID NOT NULL | FK → `worker`, `RESTRICT` |
| `status` | VARCHAR(20) default `PENDING` | `PENDING`/`ACCEPTED`/`REJECTED`/`WITHDRAWN` — only `ACCEPTED` is actually produced today |
| `assigned_by_admin_id` | UUID nullable | FK → `admin_user`, `SET NULL` |
| `responded_at` | TIMESTAMPTZ nullable | |
| `assignment_ended_at` | TIMESTAMPTZ nullable | **both null or both set** with `assignment_ended_reason` |
| `assignment_ended_reason` | VARCHAR(30) nullable | `AUTO_EXIT_ABSENCE`/`DAY1_NO_SHOW`/`COMPANY_REMOVAL`/`VACANCY_ENDED`/`VACANCY_CANCELLED`/`EXTENSION_CONFLICT` |
| `assignment_ended_by_admin_id` | UUID nullable | FK → `admin_user`, `SET NULL` |
| `exit_rating` | INT nullable | 1–5, required for `COMPANY_REMOVAL` unless `company_caused` |
| `removal_reason` | VARCHAR(20) nullable | `PERFORMANCE`/`MISCONDUCT`/`ROLE_ENDED`/`OTHER` — only meaningful for `COMPANY_REMOVAL` |
| `company_caused` | BOOLEAN default false | true = no rating/reason required |
| `source` | VARCHAR(20) default `WORKER_APPLIED` | `WORKER_APPLIED` (unused scaffolding) / `ADMIN_ASSIGNED` (the real flow) |
| UNIQUE (`vacancy_id`, `worker_id`) WHERE `status='ACCEPTED' AND assignment_ended_at IS NULL` | | at most one *currently active* assignment per worker per vacancy — but a worker CAN be reassigned after a prior stint ends |
| audit columns | | |

**Example row**: Ramesh Kumar assigned to `vac-0001` on 2026-01-05, `status=ACCEPTED`,
`source=ADMIN_ASSIGNED`, assignment still active (`assignment_ended_at = NULL`).

#### `vacancy_refill_signal` — "this slot needs a replacement"

| Column | Type | Notes |
|---|---|---|
| `id` | UUID PK | |
| `vacancy_id` | UUID NOT NULL | FK → `vacancy`, `CASCADE` |
| `triggered_at` | TIMESTAMPTZ NOT NULL | |
| `triggered_reason` | VARCHAR(30) | reuses `AssignmentEndedReason` values |
| `status` | VARCHAR(10) default `OPEN` | `OPEN`/`CLOSED` |
| `closed_at` | TIMESTAMPTZ nullable | |
| UNIQUE (`vacancy_id`) WHERE `status='OPEN'` | | at most one open signal per vacancy at a time |
| audit columns | | |

#### `vacancy_cancellation_tier`, `vacancy_cancellation`, `vacancy_lock_override_log` — schema only, not wired

These three tables exist (so a future migration doesn't need to add columns later) but have **zero service
logic behind them yet** — no controller calls them. They're placeholders for Phase 2 (cancellation fee
tiers, the cancellation record itself, and a future admin "override a locked field, with a reason" audit
log). Don't be surprised these appear empty in a running database — that's expected, not a bug.

#### A small but important cross-module addition: `company_address`

V45 adds one constraint to the pre-existing `company_address` table: `UNIQUE (id, company_id)`. This exists
purely so `vacancy.company_address_id` can declare a **composite** foreign key against
`(company_address_id, company_id)` together — making it *structurally impossible in the database* for a
vacancy's address and its company to silently disagree, not just a service-layer check that could have a
bug.

---

## 3. Attendance module

### 3.1 What it's for

Attendance turns "did the worker show up" into a precise, auditable daily fact that Payroll can trust
without re-deriving anything itself. **This module never computes or stores money** — only raw time facts
(check-in/out instants, overtime minutes, status, approval state). The payroll engine re-derives wages from
these facts later.

### 3.2 Online check-in / check-out

A worker (via a device) calls check-in with a selfie photo + GPS. The flow (`AttendanceService.checkIn`):

1. The assignment must be currently active.
2. No punch is already open for this assignment (can't check in twice without checking out first).
3. **Face verification** — the photo must match the assigned worker (`FaceAuthService`, the separate
   Python face-auth microservice). Rejected if it doesn't match.
4. No attendance row already exists for the resolved calendar date.

**Which calendar date does a late-night check-in belong to?** If the shift crosses midnight (e.g.
22:00–06:00), a check-in before today's own `shift_end` time belongs to **yesterday's** shift (still
ongoing). This is the "night-shift belongs to the date it starts" rule.

**Grace window and late arrival.** Each company has a configurable grace period (`attendance_setting`,
default 30 minutes, 0–60 minute range). If the check-in is later than `shift_start + grace`, it's a late
arrival. If the company's `late_arrival_approval_mode` is `MANUAL`, the row is routed to
`PENDING_APPROVAL`. If it also happens to land on a week-off day and the week-off mode is `MANUAL` too, late
arrival wins (only one `approval_reason` can be stored).

GPS/mock-location flags are stored **as raw facts only** — there is no real geofencing yet (no map data to
compare against), so nothing is ever blocked based on location.

**Check-out** (`AttendanceService.checkOut`) re-verifies the face, then computes four distinct outcomes
exactly per the business spec's worked example:

| Situation | Paid-to time | Approval? |
|---|---|---|
| Leaves **before** scheduled shift end | actual time (no grace applied) | none |
| Leaves **within grace** after shift end | scheduled shift end | none |
| Leaves **beyond grace**, but not enough extra time to count as overtime | still only scheduled shift end | none |
| Leaves beyond grace **and** meets the configured overtime minimum | full actual time past shift end is recorded as `overtime_minutes` | routed to approval only if the company's overtime mode is `MANUAL` |

### 3.3 Manual entry, bulk entry, and "forgotten checkout"

Sometimes a worker can't punch online (device issue, etc.) — an admin records it on their behalf
(`ManualAttendanceService`).

* **Single or bulk manual entry** — `checkInAt` is required (a manual entry always asserts "present," never
  "absent" — absence is a *derived* fact, not something manually asserted). `checkOutAt` is optional (shift
  may still be ongoing). Bulk applies the same date/time across several workers in one action; each worker
  succeeds or fails independently (partial success is expected, not all-or-nothing).
* **Self-approval**: a manual entry normally needs a *different* admin to approve it (maker-checker). But if
  no other admin currently holds the approval permission, demanding a second approver would deadlock the
  record forever — so the system detects this and marks the row `SELF_APPROVED` immediately instead of
  `PENDING_APPROVAL`.
* **Forgotten checkout** — an explicit admin action that pre-fills the missing check-out with the
  **scheduled** shift-end time (never a guessed actual time). A forgotten-checkout row can only ever be
  *corrected downward* — approved with an edited time **at or before** the scheduled shift end, never
  later. (The business spec also wants the *company owner specifically* to approve this — there's no
  company-portal login yet to enforce that distinction, so today any admin with the approve permission can
  do it; a known, documented limitation, not an oversight.)
* **PIECE_RATE units-completed** — a completely separate maker-checker track
  (`units_completed`/`units_approval_status`/etc., not the same columns as day-level approval, since one
  column can't hold two independent "pending" states at once). Only valid for a `PRESENT` day on a
  `PIECE_RATE` assignment.

### 3.4 Leave applications and EL (Earned Leave)

A worker's leave request, recorded by an admin on their behalf (again, no worker-portal self-service yet).

* **Must be applied strictly in the future** relative to today (before the shift it concerns).
* At most **one** leave application ever exists per (assignment, date) pair — even a rejected one blocks a
  second attempt for the same date.
* **Explicit decision** (`decide`) — approve or reject.
* **Silent approval** — the spec's own rule: if nobody ever responds and the leave date arrives, the
  application is automatically flipped to `SILENTLY_APPROVED` (same EL consequence as an explicit approval).
* **EL consumption** — only for a **`SALARY`**-type vacancy, and only if the worker has EL balance remaining
  at that company (`worker_el_balance`): approving (explicitly or silently) consumes exactly 1 EL day and
  marks the application `el_applied` (paid leave). No balance left → still counted as "leave, not absence"
  for attendance purposes, just unpaid.

### 3.5 Deriving absence, and the 3-day auto-exit rule

For every active assignment, a daily process (`closeOutMissedDays`, callable on demand — no scheduled job
wired yet) walks forward from the last recorded day through yesterday, and for every non-week-off day with
**no punch at all**, creates a `SYSTEM_DERIVED` row:

* Covered by an approved/pending leave application → `ABSENT_EXCUSED` (never counts toward auto-exit).
* Otherwise → `ABSENT_UNEXCUSED`.

**Day-1 no-show**: if the very first expected working day of a brand-new assignment has no punch at all,
the assignment is ended immediately with reason `DAY1_NO_SHOW` — this doesn't wait for 3 days.

**3-consecutive-absence auto-exit**: otherwise, after each new `ABSENT_UNEXCUSED` day, the system checks the
last `AUTO_EXIT_ABSENCE_DAYS` (3, by default) attendance rows — if **all** of them are `ABSENT_UNEXCUSED`,
the assignment ends automatically with reason `AUTO_EXIT_ABSENCE`. Both of these endings flow through the
same `VacancyAssignmentEndingService` entry point the Vacancy module itself uses, so they also correctly
decrement `headcount_filled` and raise an auto-refill signal.

### 3.6 Trial pass/fail

`isTrialPassed` — purely about **cumulative worked time**, never wall-clock calendar time. A `SALARY`
vacancy's trial is expressed in **days** (interpreted as that many equivalent shift-lengths of worked time);
every other type expresses it directly in **hours**. The trial is "passed" only once worked time is
*strictly greater* than the threshold (per the business spec's own worked example: exactly 4h00m is "not
yet passed," only 4h01m+ is). This is re-evaluated fresh every time it's asked — it never gets written down
as a one-time flag.

### 3.7 Database tables — Attendance module

#### `attendance` — one calendar day's fact for one assignment

| Column | Type | Notes |
|---|---|---|
| `id` | UUID PK | |
| `vacancy_application_id` | UUID NOT NULL | FK → `vacancy_application`, `RESTRICT` |
| `attendance_date` | DATE NOT NULL | UNIQUE with `vacancy_application_id` — one row per calendar day |
| `status` | VARCHAR(20) | `PRESENT`/`ON_LEAVE_PAID`/`ABSENT_EXCUSED`/`ABSENT_UNEXCUSED` |
| `entry_method` | VARCHAR(20) | `ONLINE_PUNCH`/`MANUAL`/`SYSTEM_DERIVED` |
| `check_in_at` / `check_in_latitude` / `check_in_longitude` | TIMESTAMPTZ / DOUBLE | raw facts, never validated against a geofence |
| `check_in_mock_location` | BOOLEAN default false | device-reported "fake GPS" flag |
| `check_in_device_id` | VARCHAR(255) nullable | |
| `check_in_face_verified` / `check_in_face_score` | BOOLEAN / DOUBLE (-1..1) | |
| `check_out_at` / `check_out_latitude` / `check_out_longitude` / `check_out_mock_location` / `check_out_device_id` / `check_out_face_verified` / `check_out_face_score` | mirror of the check-in columns | |
| `check_out_prefilled` | BOOLEAN default false | true only after `markForgottenCheckout` |
| `is_bulk_entry` | BOOLEAN default false | true only for a bulk manual-entry row |
| `overtime_minutes` | INT nullable | ≥ 0 |
| `approval_status` | VARCHAR(20) default `NOT_REQUIRED` | `NOT_REQUIRED`/`PENDING_APPROVAL`/`APPROVED`/`SELF_APPROVED` |
| `approval_reason` | VARCHAR(30) nullable | `MANUAL_ENTRY`/`FORGOTTEN_CHECKOUT`/`LATE_ARRIVAL_MANUAL_MODE`/`OVERTIME_MANUAL_MODE`/`WEEK_OFF_WORK_MANUAL_MODE` |
| `approved_by_admin_id` / `approved_at` | UUID / TIMESTAMPTZ nullable | both-null or both-set together |
| `recorded_by_admin_id` | UUID nullable | FK → `admin_user`, `SET NULL` |
| `units_completed` | NUMERIC(10,2) nullable | **PIECE_RATE only** — added V63 |
| `units_recorded_by_admin_id` / `units_approval_status` / `units_approved_by_admin_id` / `units_approved_at` | | a completely separate maker-checker track from the day-level one above |
| audit columns | | |

**Example row**: Ramesh Kumar, `attendance_date = 2026-01-05`, `status=PRESENT`, `entry_method=ONLINE_PUNCH`,
checked in 09:08 (8 min late — within the 30-min grace, so no approval routing), checked out 18:02 (within
grace, no overtime).

#### `attendance_setting` — one company's grace window + approval-routing modes

| Column | Type | Notes |
|---|---|---|
| `id` | UUID PK | |
| `company_id` | UUID NOT NULL | FK → `company`, `RESTRICT` |
| `grace_minutes` | INT | ≥ 0 |
| `late_arrival_approval_mode` / `overtime_approval_mode` / `week_off_work_approval_mode` | VARCHAR(10) default `AUTO` | `AUTO`/`MANUAL` only |
| `effective_from` | DATE | a change always schedules for **tomorrow** — never backdated |
| UNIQUE (`company_id`, `effective_from`) | | lighter-weight effective-dated shape than `payroll_setting` (no `status` column — see §4.2) since there's no "undo a past entry" workflow here |
| audit columns | | |

#### `attendance_adjustment` — append-only edit log

| Column | Type | Notes |
|---|---|---|
| `id` | UUID PK | |
| `attendance_id` | UUID NOT NULL | FK → `attendance`, `CASCADE` |
| `field_name` | VARCHAR(50) | today, always `check_out_at` |
| `old_value` / `new_value` | VARCHAR(255) | stringified, generic |
| `changed_by_admin_id` | UUID NOT NULL | FK → `admin_user`, `RESTRICT` (never null — always a real actor) |
| `reason` | VARCHAR(500) nullable | |
| `created_at` | TIMESTAMPTZ | no `updated_at`/`version` — this row is never edited once written |

#### `leave_application`

| Column | Type | Notes |
|---|---|---|
| `id` | UUID PK | |
| `vacancy_application_id` | UUID NOT NULL | FK → `vacancy_application`, `RESTRICT` |
| `leave_date` | DATE NOT NULL | UNIQUE with `vacancy_application_id` |
| `applied_at` | TIMESTAMPTZ | |
| `status` | VARCHAR(20) default `PENDING` | `PENDING`/`APPROVED`/`REJECTED`/`SILENTLY_APPROVED` |
| `decided_by_admin_id` / `decided_at` | UUID / TIMESTAMPTZ nullable | both-null or both-set, only for `APPROVED`/`REJECTED` |
| `el_applied` | BOOLEAN default false | only possible when `status` is `APPROVED` or `SILENTLY_APPROVED` |
| audit columns | | |

#### `worker_el_balance` — EL **days**, per (worker, company)

| Column | Type | Notes |
|---|---|---|
| `id` | UUID PK | |
| `worker_id` | UUID NOT NULL | FK → `worker`, `RESTRICT` |
| `company_id` | UUID NOT NULL | FK → `company`, `RESTRICT` |
| `el_days_accrued` | NUMERIC(6,2) default 0 | ≥ 0 |
| `el_days_used` | NUMERIC(6,2) default 0 | ≥ 0, and never > `el_days_accrued` (DB-enforced) |
| UNIQUE (`worker_id`, `company_id`) | | |
| audit columns | | |

Note: this tracks **days**, not money — EL *money* travels with the worker and is computed by Payroll at
credit time (`DEFAULT_EL_PERCENT` today; the Pay Structure from step 1f), never stored here.

---

## 4. Payroll module

### 4.1 What it's for — the engine

Payroll is where attendance facts become rupees. It is deliberately the module with the **most reference
data and the most guard rails**, because getting it wrong means either underpaying a worker or breaking a
statutory rule. Priority order, straight from the project charter: **correctness and security first, always
— never invent payroll/statutory numbers.**

### 4.2 Reference data — the constants everything else is computed from

Since payroll redesign step 1c (`V70`) there are two sources, both versioned by date (a change is a *new* row
from a future date, never an edit of an existing one) and both read "as of" the date being computed:

**Statutory law → the Statutory screen** (`statutory_category` / `statutory_version` / `statutory_row`,
`docs/payroll-api.md` §6.9). Today's engine and the vacancy cost read these nine numbers from it, from
01-Jan-2026: Employee PF 12%; Employer EPF 3.67%, EPS 8.33%, EDLI 0.50%, PF Admin 0.50% (together "employer PF",
13%); PF wage ceiling ₹15,000/month; Employee ESIC 0.75%; Employer ESIC 3.25%; Gratuity 4.81% (flat, uncapped).
A row or category Inactive on the date counts as 0; no version in force is an error.

**Everything else → Payroll Settings** (`payroll_setting`, `docs/payroll-api.md` §6.6 and §7, 26 keys). The ones
this guide's flows read:

| `setting_key` | Value from 01-Jan-2026 | What it's for |
|---|---|---|
| `STATUTORY_MIN_BONUS_PERCENT` | 8.33% | the legal floor a vacancy's Bonus % must meet (checked by the quote at publish) |
| `BONUS_BASE_CEILING` | ₹7,000 | government ceiling the bonus is calculated against |
| `GST_PERCENT` | 18% | (billing-time concern, not used per-credit) |
| `SALARY_MIN_WAGE_CHECK_DAYS` | 26 | days used in the SALARY minimum-wage check and SALARY↔hourly conversions (was `STANDARD_MONTH_DAYS`) |
| `NORMAL_WORKING_DAY_HOURS` | 8 | used in SALARY/DAILY↔hourly conversions |
| `NIGHT_SHIFT_WINDOW` | 22:00–06:00 | the night window for transport safety (§2.5) — no longer hardcoded |
| `MAX_TOTAL_DEDUCTION_PERCENT` / `MIN_WAGE_WALL` | 50% / On | the deduction walls (§4.7) |
| `TRIAL_MAX_DAYS_SALARY` | 2 days | hard cap a SALARY vacancy's own trial can't exceed |
| `TRIAL_MAX_HOURS_OTHER` | 4 hours | hard cap for DAILY/HOURLY/PIECE_RATE trials |
| `AUTO_EXIT_ABSENCE_DAYS` | 3 | the auto-exit threshold (§3.5) |
| `GRACE_PERIOD_DEFAULT_MINUTES` / `MIN` / `MAX` | 30 / 0 / 60 | attendance grace-window bounds |
| `AUTO_REFILL_MIN_DAYS_REMAINING` | 7 | the auto-refill eligibility threshold (§2.8) |
| `DEFAULT_BONUS_PERCENT` | 8.33% | today's engine: DAILY/HOURLY/PIECE_RATE's bonus % (SALARY credits get none between steps 1e and 1f) |
| `DEFAULT_EL_PERCENT` | 5% | today's engine: DAILY/HOURLY/PIECE_RATE's EL % (SALARY credits get none between steps 1e and 1f) |
| `GROSS_PAY_CAP_ENFORCEMENT` | Warn | whether exceeding a designation's daily gross pay cap warns or blocks publish |
| `STATUTORY_MIN_OVERTIME_MULTIPLIER` / `STATUTORY_MIN_EL_DAYS_SALARY` | 2× / 1.25 days a month | Pay Structure Activate checks (§6.10 of the payroll API doc) |

The old `payroll_rate` table and its admin API were dropped in step 1c.

`legacy_pay_component` (called `pay_component` until payroll redesign step 1b) is a simple catalog of named
pay pieces: `BONUS`, `EL`, `NIGHT_ALLOWANCE`, `HRA`, `CONVEYANCE`, `OVERTIME` (note: **no `BASIC` row** — it's
never excludable, so it never needed one). `legacy_pay_component_statutory_mapping` says, per component,
whether it's **excluded** from the "wage base" test — today, `HRA`/`CONVEYANCE`/`BONUS`/`EL`/`OVERTIME` are
all excluded; `NIGHT_ALLOWANCE` is not. This reproduces the business spec's fixed rule ("minimum-wage-relevant
pay = rate − bonus − EL") as data instead of hardcoded Java logic. **Read-only since redesign step 1b:** the
admin API that edited these rows (`/api/v1/admin/pay-components`) was deleted, so the flags no longer change.
The credit engine's 50% add-back (§4.6) keeps reading them until step 1f, which drops both tables (the vacancy
publish check stopped reading them in step 1e). The new admin screen that replaces them is Pay Structures
(`docs/payroll-api.md` §6.10).

### 4.3 Designation-level statutory switches

Since payroll redesign step 1c (`V72`), a statutory category (EPF, ESIC, Gratuity, or one added later) can be
switched **Off for one designation from a date** — table `designation_statutory_setting`, owned by Payroll,
screen `docs/payroll-api.md` §6.11. No row means On. `V72` copied the old `pf_enabled`/`esic_enabled`/
`gratuity_enabled` columns on `designation` as Off rows from 01-Jan-2026, then dropped those columns. Both
`VacancyService.publish()` and `PayrollCreditService` ask for the switches in force on their date — if a
designation has, say, ESIC Off, that contribution is **zeroed out and never even resolved** for every
vacancy/credit under that designation, not just "shown as zero." The optional `max_daily_gross_pay_cap` stays
on `designation` (Masterdata).

### 4.4 The sweep — turning a settled attendance day into money

`PayrollCreditSweepService` (lives in the Attendance module — see §1 for why) walks forward day-by-day for
every active assignment, from the day after its last payroll credit through yesterday or the vacancy's end
date. For each day, it **stops** (retries on the next run) the moment it meets:

* a day with no attendance fact at all,
* a day still `PENDING_APPROVAL`,
* a `PRESENT` day with no check-out time yet,
* a `PIECE_RATE` `PRESENT` day whose units figure isn't approved yet.

An `ABSENT_EXCUSED`/`ABSENT_UNEXCUSED` day earns nothing but **is** a settled fact — the walk advances past
it without calling the payroll engine at all. A `PRESENT` or `ON_LEAVE_PAID` day gets ingested.

**Before anything else**, every assignment with a trial configured gets checked against `isTrialPassed`
(§3.6): if passed, any `HELD` credits are released to `OPEN`; if not passed and the assignment has already
ended, they're `FORFEITED` instead (§4.8).

### 4.5 How gross pay splits into components

This is `PayrollSplitCalculator` — pure arithmetic, no database calls, independently unit-tested. Every
intermediate figure is kept at **6 decimal places**, not 2 — the business spec is explicit that daily
figures are kept to the paisa and only rounded once, at month end, upward. (`payroll_credit`'s money columns
are `NUMERIC(14,6)` for exactly this reason — don't "fix" this to 2dp to match other tables.)

**DAILY / HOURLY — the "carve-out" formula** (Sec 2.1): Basic is found first, then Bonus/EL are carved out
of the remaining gross, then whatever's left splits into HRA/Conveyance:

```
Basic      = max(50% × grossEarning, minimumWageFloor)
bonusBase  = min(Basic, dailyBonusBaseCeiling)
Bonus      = bonusPercent% × bonusBase
EL         = elPercent% × Basic
remaining  = grossEarning − Basic − Bonus − EL
HRA        = min(50% × Basic, remaining)
Conveyance = remaining − HRA
```

**Worked example** (our DAILY vacancy, `pay_rate = ₹700/day`, minimum wage floor ≈ ₹333.33/day, bonus 8.33%,
EL 5%, bonus-base ceiling ≈ ₹333.33/day):

| Component | Formula | Amount |
|---|---|---|
| Basic | max(350.00, 333.33) | **₹350.00** |
| Bonus | 8.33% × min(350, 333.33) = 8.33% × 333.33 | **₹27.77** |
| EL | 5% × 350.00 | **₹17.50** |
| Remaining | 700 − 350 − 27.77 − 17.50 | 304.73 |
| HRA | min(175.00, 304.73) | **₹175.00** |
| Conveyance | 304.73 − 175.00 | **₹129.73** |
| **Gross earning** | | **₹700.00** |

**SALARY — the opposite order** (Sec 2.3): for the **whole month**, Bonus/EL are **additional on top** of
`pay_rate`, not carved out of it — the split happens once per month, then divided evenly per day
(`perDayShare`):

```
Basic      = max(50% × monthlySalary, dailyMinimumWage × daysInMonth)
remaining  = monthlySalary − Basic            (bonus/EL NOT subtracted here!)
HRA        = min(50% × Basic, remaining)
Conveyance = remaining − HRA
Bonus      = bonusPercent% × min(Basic, monthlyBonusBaseCeiling)
EL         = Vacancy.elAmount  (a flat ₹ figure the company chose, not a %)
```

> **Between steps 1e and 1f** the vacancy's `bonusPercent` and `elAmount` no longer exist, so today's engine
> gives Salary day credits **no Bonus and no EL**. Step 1f moves credits onto the new engine and the locked
> pay terms.

**Worked example** (`pay_rate = ₹20,000/month`, 30-day month, min wage ≈ ₹333.33/day → ₹10,000/month floor,
bonus 8.33%, `el_amount = ₹833`):

| Component (monthly) | Formula | Amount |
|---|---|---|
| Basic | max(10,000, 10,000) | **₹10,000** |
| Remaining | 20,000 − 10,000 | 10,000 |
| HRA | min(5,000, 10,000) | **₹5,000** |
| Conveyance | 10,000 − 5,000 | **₹5,000** |
| Bonus | 8.33% × min(10,000, 10,000) | **₹833** |
| EL | flat | **₹833** |
| **Total remuneration** | | **₹21,666** |

Divided across 30 days → each day's credit: Basic ₹333.33, HRA ₹166.67, Conveyance ₹166.67, Bonus ₹27.77,
EL ₹27.77 (gross earning per day ≈ ₹722.20).

**PIECE_RATE — "low-earning day" formula** (Sec 2.2), applied to *every* PIECE_RATE credit (not just a
conditional "low" case — it's the only PIECE_RATE formula the business spec gives, flagged as an
interpretation):

```
grossEarning = max(unitsCompleted × payRate, minimumWageFloor)
Basic        = grossEarning / (1 + bonusFraction + elFraction)
Bonus        = bonusFraction × Basic
EL           = elFraction × Basic
HRA = Conveyance = 0
```

### 4.6 Statutory deductions — PF, ESIC, gratuity

All four percentages (employee PF, employee ESIC, employer PF, employer ESIC, gratuity) are applied against
a **statutory base**, not plain Basic — Sec 2.4's "50%-wage-test add-back": if the components marked
wage-base-excluded (HRA/Conveyance/Bonus/EL today) sum to **more than 50%** of the day's total remuneration,
the excess is added back onto Basic. In practice, since the split is designed so Basic ≈ 50% of gross and
the other four components make up the rest, this wall is very often hit exactly — the statutory base
converges to almost exactly 50% of total remuneration on most days. (This is a real, confirmed behavior of
the formula, not a bug.)

Continuing the DAILY worked example: excluded components sum to 175 + 129.73 + 27.77 + 17.50 = **350.00**,
exactly half of the ₹700 gross — no add-back needed, statutory base = Basic = ₹350.00.

| Deduction | Formula | Amount (this example) |
|---|---|---|
| Employee PF | 12% × 350.00 | ₹42.00 |
| Employee ESIC | 0.75% × 350.00 | ₹2.63 |
| Employer PF (total) | 13.00% × 350.00 | ₹45.50 |
| Employer ESIC | 3.25% × 350.00 | ₹11.38 |
| Gratuity | 4.81% × 350.00 | ₹16.84 |
| **Net pay** | 700 − 42.00 − 2.625 (no deductions), kept unrounded internally | **₹655.375** (shown as ₹655.38 if rounded for display) |

**Employee PF has a running monthly cap** — ₹1,800/month (`PF_WAGE_CEILING × EMPLOYEE_PF_PERCENT`), tracked
across **all companies** a worker works at, via a running-total query guarded by a Postgres advisory lock
(so two concurrent credits for the same worker/month can never both under-cap against a stale total).
Employer PF/ESIC and gratuity are **never capped** — flat percentages every time.

> ⚠️ **Flagged in the code itself, not by me**: the statutory base is hardcoded to "basic-plus-addback" because
> the governing spec's own checkbox matrix for this was corrupted/illegible in the source document, with an
> unresolved note: *"CA to confirm: ESIC on basic assumes HRA and conveyance are excluded components."* This
> has never been signed off by a chartered accountant. See §6.

### 4.7 Company deductions — one row per deduction type

`worker_deduction` — a company charges a worker under a **deduction type** from the `deduction_type` list
(redesign step 1c, `V71`; seeded Food, Accommodation, Travel — no approval needed, usable immediately — and
Custom, which needs a *different* admin's maker-checker approval first). Admins add types without a code
change (`docs/payroll-api.md` §6.7); whether a deduction needs approval is fixed from its type when it is made. Each
deduction is either **one-time** (consumed once, marked `applied_at`) or **recurring** (re-applied every
eligible attended day, forever, with no separate "still active" flag — it naturally stops mattering once the
worker has no more assignment to attach credits to).

**Two walls cap how much can actually be deducted from any one day**, whichever is smaller (both Payroll
Settings, read for the credit date since step 1c):
1. Gross earning minus the minimum-wage floor for that day (never push someone below minimum wage) — only
   while `MIN_WAGE_WALL` is On (seeded On).
2. `MAX_TOTAL_DEDUCTION_PERCENT` of gross earning (seeded 50%: never take more than half a day's pay).

If the requested deductions exceed what's allowed, only the capped amount is applied, and a
`DEDUCTION_CAPPED` anomaly is raised automatically (§4.9) — nothing fails silently.

### 4.8 Trial hold / release / forfeit

If a vacancy's trial is **unpaid** (`trial_period_paid = false`), every credit earned during the still-open
trial window is computed **in full** but saved `HELD` — not yet payable. Each sweep run re-checks
`isTrialPassed`:

* **Passed** → every `HELD` credit for that assignment flips to `OPEN` (now payable).
* **Not passed, and the assignment has ended** → every `HELD` credit is `FORFEITED` — the worker loses that
  pay permanently (**this is a deliberate business rule you confirmed**, not a default I chose).

If the trial is **paid** (`trial_period_paid = true`), nothing is ever held — the worker is paid normally
throughout; the credit is just *labeled* `TRIAL` while within the window, purely for reporting.

### 4.9 Overtime, and the anomaly worklist

**Overtime** is always a **separate credit row** (`credit_type = OVERTIME`) — it never goes through the
component split or any statutory step at all (per the spec). *Between steps 1e and 1f no overtime credits are
made:* attendance still records the overtime minutes (overtime starts after the locked Overtime Pay "starts
after" hours in force on the attendance date), and step 1f pays them with the new engine.

**Anomalies** (`payroll_anomaly`) are a live worklist, never something that stops payroll from running:

| Type | Raised when |
|---|---|
| `MISSING_UAN` / `MISSING_ESIC` | the worker has no UAN/ESIC number on file at the time a credit is computed (worker-level, not tied to one credit) |
| `NEGATIVE_NET` | a credit's own net amount computed below zero |
| `DEDUCTION_CAPPED` | requested deductions exceeded one of the two walls above |

### 4.10 Month close — the two-step close

`payroll_month_close`, one row per (company, calendar month), per Sec 9.2:

```
OPEN  ──closeEarnings()──→  EARNINGS_CLOSED  ──closeFully()──→  FULLY_CLOSED (terminal)
"1st, 10:00: no new            "3rd, billing: remaining items
 attendance for the month"      system-approved; salary sheets,
                                 ECR, ESIC file, invoice generated"
```

Both steps are explicit admin-triggered actions (no scheduler decides *when* the 1st/3rd has "arrived" —
that's an operational decision, not something this code assumes). `closeEarnings` moves every still-`OPEN`
credit to `EARNINGS_CLOSED`; `closeFully` moves everything not already `PENDING_WALLET_CREDIT` (i.e. `OPEN`
*or* `EARNINGS_CLOSED`) to `PENDING_WALLET_CREDIT` — named for what *should* happen next (an actual wallet
credit), since no Wallet module exists yet to actually move money. TRRN/challan filing details (government
portal reconciliation) are recorded manually afterward — never computed, since this codebase can't see a
government portal.

Once `FULLY_CLOSED`, a month can never be reopened — any correction becomes a **new** credit in a **later**
month (the `CORRECTION` credit type is seeded for this but not yet wired up).

### 4.11 Database tables — Payroll module

#### `payroll_setting` — dated Payroll Settings (reshaped by `V70`; `payroll_rate` was dropped)

| Column | Type | Notes |
|---|---|---|
| `id` | UUID PK | |
| `setting_key` | VARCHAR(40) | one of the 26 `PayrollSettingKey` values (keys, types and limits live in the Java enum) |
| `value_number` / `value_text` / `value_json` | NUMERIC(14,4) / VARCHAR(40) / JSONB | one is set, by the key's type: a number; a choice token; a time window or cancellation windows (JSON). Month days keeps its mode in `value_text` (plus the days in `value_number` when Fixed); a CHECK enforces this |
| `effective_from` | DATE | scheduled for a future date only, via the API |
| `reason` | VARCHAR(500) | why it changed |
| `status` | VARCHAR(20) default `ACTIVE` | `ACTIVE`/`CANCELLED` (a scheduled change cancelled before its date) |
| UNIQUE (`setting_key`, `effective_from`) WHERE `status='ACTIVE'` | | |
| audit columns | | |

#### `deduction_type` — the deduction types list (`V71`)

| Column | Type | Notes |
|---|---|---|
| `id` | UUID PK | |
| `name` / `payslip_name` | VARCHAR(100) | not blank; name unique ignoring case and all spaces |
| `needs_approval` | BOOLEAN | copied onto each deduction's approval status when it is made |
| `display_order` | INT | > 0, screen order |
| `status` | VARCHAR(20) default `ACTIVE` | `ACTIVE`/`INACTIVE` — never deleted |
| audit columns | | |

#### `designation_statutory_setting` — designation switches (`V72`)

| Column | Type | Notes |
|---|---|---|
| `id` | UUID PK | |
| `designation_id` | UUID NOT NULL | FK → `designation`, `CASCADE` |
| `statutory_category_id` | UUID NOT NULL | FK → `statutory_category`, `RESTRICT` |
| `enabled` | BOOLEAN | On/Off from `effective_from` |
| `effective_from` / `reason` / `status` | DATE / VARCHAR(500) / `ACTIVE`\|`CANCELLED` | |
| UNIQUE (`designation_id`, `statutory_category_id`, `effective_from`) WHERE `status='ACTIVE'` | | |
| audit columns | | |

#### `legacy_pay_component` — read-only since redesign step 1b (no admin API), dropped in 1f

Renamed from `pay_component` by `V69`; that name now belongs to the new Pay Structure component identity table
(`docs/payroll-api.md` §6.10).

| Column | Type | Notes |
|---|---|---|
| `id` | UUID PK | |
| `code` | VARCHAR(40) UNIQUE | `BONUS`/`EL`/`NIGHT_ALLOWANCE`/`HRA`/`CONVEYANCE`/`OVERTIME` |
| `name` | VARCHAR(100) | display label |
| `display_order` | INT | |
| `status` | VARCHAR(20) default `ACTIVE` | |
| audit columns | | |

#### `legacy_pay_component_statutory_mapping` — read-only since redesign step 1b (no admin API), dropped in 1f

Renamed from `pay_component_statutory_mapping` by `V69`.

| Column | Type | Notes |
|---|---|---|
| `id` | UUID PK | |
| `pay_component_id` | UUID NOT NULL | FK → `legacy_pay_component`, `RESTRICT` |
| `statutory_head` | VARCHAR(30) | only `WAGE_BASE_TEST` today |
| `excluded` | BOOLEAN | true for HRA/CONVEYANCE/BONUS/EL/OVERTIME, false for NIGHT_ALLOWANCE |
| `effective_from` / `status` | versioned by date, `ACTIVE`/`INACTIVE` | |
| UNIQUE (`pay_component_id`, `statutory_head`, `effective_from`) WHERE `status='ACTIVE'` | | |
| audit columns | | |

#### `payroll_credit` — one row per (assignment, day, credit type) — the heart of the engine

| Column | Type | Notes |
|---|---|---|
| `id` | UUID PK | |
| `vacancy_application_id` | UUID NOT NULL | FK → `vacancy_application`, `RESTRICT` |
| `worker_id` / `company_id` | UUID NOT NULL | FK, `RESTRICT` |
| `attendance_id` | UUID nullable | FK → `attendance`, `SET NULL` |
| `credit_date` | DATE | |
| `credit_type` | VARCHAR(20) | `DAY`/`OVERTIME`/`WEEK_OFF_WORK`/`TRIAL`/`FESTIVAL`(unwired)/`CORRECTION`(unwired) |
| `gross_earning` | NUMERIC(14,6) NOT NULL | ≥ 0 — **6 decimal places, not 2!** |
| `basic`/`hra`/`conveyance`/`bonus`/`el` | NUMERIC(14,6) nullable | always null together for `OVERTIME` credits, always set together otherwise |
| `employee_pf`/`employee_esic`/`employer_pf_total`/`employer_esic`/`gratuity` | NUMERIC(14,6) nullable | same null-pairing rule |
| `total_deductions_applied` | NUMERIC(14,6) default 0 | ≥ 0 |
| `net_amount` | NUMERIC(14,6) NOT NULL | can be negative (→ raises a `NEGATIVE_NET` anomaly, never blocked) |
| `overtime_minutes` | INT nullable | only for `OVERTIME` credits |
| `status` | VARCHAR(20) default `OPEN` | `HELD`/`OPEN`/`EARNINGS_CLOSED`/`PENDING_WALLET_CREDIT`/`FORFEITED` |
| `payroll_month_close_id` | UUID nullable | FK → `payroll_month_close`, `SET NULL` |
| UNIQUE (`vacancy_application_id`, `credit_date`, `credit_type`) | | the sweep's own idempotency key — never double-credits the same day |
| audit columns | | |

**Example row** for the DAILY worked example above: `credit_date=2026-01-05`, `credit_type=TRIAL` (first day,
still inside the trial window), `gross_earning=700.000000`, `basic=350.000000`, `hra=175.000000`,
`conveyance=129.730000`, `bonus=27.770000`, `el=17.500000`, `employee_pf=42.000000`,
`employee_esic=2.625000`, `employer_pf_total=45.500000`, `employer_esic=11.375000`, `gratuity=16.835000`,
`total_deductions_applied=0`, `net_amount=655.375000`, `status=OPEN` (trial was paid in this example, so
nothing was held).

#### `payroll_anomaly`

| Column | Type | Notes |
|---|---|---|
| `id` | UUID PK | |
| `worker_id` / `company_id` | UUID NOT NULL | FK, `RESTRICT` |
| `payroll_credit_id` | UUID nullable | FK → `payroll_credit`, `SET NULL` — null only for `MISSING_UAN`/`MISSING_ESIC` (worker-level facts) |
| `anomaly_type` | VARCHAR(20) | `MISSING_UAN`/`MISSING_ESIC`/`NEGATIVE_NET`/`DEDUCTION_CAPPED` |
| `detected_at` | TIMESTAMPTZ | |
| `details` | VARCHAR(500) nullable | |
| `resolved` | BOOLEAN default false | |
| `resolved_at` / `resolved_by_admin_id` / `resolution_note` | nullable, both-set-or-both-null with `resolved` | |
| audit columns | | |

#### `payroll_month_close`

| Column | Type | Notes |
|---|---|---|
| `id` | UUID PK | |
| `company_id` | UUID NOT NULL | FK → `company`, `RESTRICT` |
| `period_month` | DATE | always the 1st of the month |
| `state` | VARCHAR(20) default `OPEN` | `OPEN`/`EARNINGS_CLOSED`/`FULLY_CLOSED` |
| `earnings_closed_at` / `fully_closed_at` | TIMESTAMPTZ nullable | match `state` exactly |
| `trrn` / `challan_number` / `challan_filed_at` | nullable | manually admin-entered, never computed |
| UNIQUE (`company_id`, `period_month`) | | |
| audit columns | | |

#### `worker_deduction`

| Column | Type | Notes |
|---|---|---|
| `id` | UUID PK | |
| `company_id` / `worker_id` | UUID NOT NULL | FK, `RESTRICT` |
| `vacancy_application_id` | UUID nullable | FK, `SET NULL` — audit/display only, **never read by the payroll engine itself** |
| `deduction_type_id` | UUID NOT NULL | FK → `deduction_type`, `RESTRICT` (replaced the old `deduction_type` enum column in `V71`) |
| `amount` | NUMERIC(10,2) | > 0, per-occurrence |
| `recurring` | BOOLEAN | |
| `approval_status` | VARCHAR(20) default `NOT_REQUIRED` | `NOT_REQUIRED`/`PENDING_APPROVAL`/`APPROVED`/`REJECTED` — starts `PENDING_APPROVAL` only when its type needed approval when it was made |
| `requested_by_admin_id` | UUID NOT NULL | FK, `RESTRICT` |
| `decided_by_admin_id` / `decided_at` | nullable, paired | |
| `applied_at` | TIMESTAMPTZ nullable | one-time deductions only — a recurring one never gets "used up" |
| `reason` | VARCHAR(500) nullable | |
| audit columns | | |

---

## 5. One worker's story across all three modules

Let's trace **Ramesh Kumar** through all three modules with consistent IDs, so you can see exactly how a
row in one table creates a row in the next.

**1. Vacancy posted (Vacancy module)**

```
vacancy:
  id = vac-0001, vacancy_code = VAC0000001
  company = BlueOak Facilities Pvt Ltd, designation = Security Guard
  vacancy_type = DAILY, status = DRAFT → PUBLISHED (2026-01-02)
  pay_rate = 700.00/day, headcount_required = 2, headcount_filled = 0
  trial_period_hours = 4, trial_period_paid = true
```

Admin publishes it on 2026-01-02 — night shift (09:00–18:00, not a night shift, no transport-safety needed),
then payroll quotes it on the Daily Pay Structure: minimum wage (passes), legal limits (pass), statutory for
Security Guard (all switched on). Payroll locks the pay terms (version, every value, the quote) from 2026-01-02.

**2. Worker assigned (Vacancy module)**

```
vacancy_application:
  id = app-0001, vacancy_id = vac-0001, worker_id = worker-ramesh
  status = ACCEPTED, source = ADMIN_ASSIGNED
  assignment_ended_at = NULL   ← still active
```

`vacancy.headcount_filled` goes 0 → 1. Since this is the vacancy's first-ever assignment, `first_applicant_at`
is stamped — Tier 2 fields on `vac-0001` are now locked.

**3. Worker attends (Attendance module)**

```
attendance:
  id = att-0001, vacancy_application_id = app-0001, attendance_date = 2026-01-05
  status = PRESENT, entry_method = ONLINE_PUNCH
  check_in_at = 09:08 (8 min late, within 30-min grace → no approval routing)
  check_out_at = 18:02 (within grace → no overtime)
```

**4. Payroll sweep ingests the day (Payroll module)**

`PayrollCreditSweepService` (in the Attendance module) sees `att-0001` is `PRESENT` with a check-out time,
and calls into `PayrollCreditIngestionService` (in the Payroll module) with a plain data request — never a
direct reference to the `Attendance` or `Vacancy` entities themselves.

```
payroll_credit:
  id = credit-0001, vacancy_application_id = app-0001, worker_id = worker-ramesh
  attendance_id = att-0001, credit_date = 2026-01-05, credit_type = TRIAL
  gross_earning = 700.000000, basic = 350.000000, hra = 175.000000, conveyance = 129.730000
  bonus = 27.770000, el = 17.500000
  employee_pf = 42.000000, employee_esic = 2.625000
  employer_pf_total = 45.500000, employer_esic = 11.375000, gratuity = 16.835000
  net_amount = 655.375000, status = OPEN   ← paid trial, nothing held
```

**5. If the trial had been unpaid instead**: that same credit would have been saved `status = HELD`.
Every subsequent day's sweep re-checks `isTrialPassed` for `app-0001` — once Ramesh's cumulative worked
time exceeds 4 hours, every `HELD` credit for `app-0001` flips to `OPEN` in one step.

**6. End of month (Payroll module)**

An admin calls `closeEarnings` for BlueOak, January 2026 → every `OPEN` credit for that company/month
(including `credit-0001`) moves to `EARNINGS_CLOSED`. On the 3rd, `closeFully` moves everything to
`PENDING_WALLET_CREDIT` — waiting for a Wallet module that doesn't exist yet to actually pay it out.

**7. If Ramesh later quits or is removed** (Vacancy module, `removeWorker`): `app-0001.assignment_ended_at`
gets set, `vacancy.headcount_filled` drops back to 0, and — since `vac-0001.auto_refill_enabled = true` and
there's still plenty of runway before `end_date` — a `vacancy_refill_signal` row opens for `vac-0001`,
visible to an admin to manually assign a replacement.

This is the whole loop: **Vacancy decides the deal → Attendance records the facts → Payroll turns facts into
money**, and endings/removals in either Vacancy or Attendance always flow back through the same
`VacancyAssignmentEndingService`/`VacancyRefillSignalService` seam so the vacancy's own headcount and
refill-signal state never drifts out of sync.

---

## 6. Known gaps and decisions still waiting on you

These are flagged **in the code itself** (not my own invention) as things built conservatively, pending your
confirmation — collected here in one place since you asked to be told about anything like this:

1. **Statutory base is hardcoded to "Basic (+ 50%-wall add-back)."** The governing spec's own checkbox
   matrix for this was corrupted/illegible in the source document. There's a standing, unresolved note:
   *"CA to confirm: ESIC on basic assumes HRA and conveyance are excluded components."* This has never been
   signed off by a chartered accountant and underlies every PF/ESIC/gratuity figure platform-wide. Per the
   project charter, this needs explicit CA/business sign-off before it's trusted in production.
2. **No worker/company self-service portal exists anywhere yet.** Every "application," "leave request," and
   "direct assign" is recorded by an **admin acting on the worker/company's behalf** — there is no worker
   login, no company-owner login. The `WORKER_APPLIED` application source and the "company owner must
   approve a forgotten checkout" rule are both scaffolded for a self-service flow that doesn't exist yet.
3. **No tenant/company-level data isolation (row-level security) exists in the payroll module.** Any admin
   holding a bare permission code can currently read/act on *any* company's payroll data — there's no
   per-company scoping check yet.
4. **No worker-discovery/matching/notification engine** — `vacancy_refill_signal` only *detects and exposes*
   the need for a replacement; nothing searches for or contacts candidate workers automatically.
5. **No scheduled jobs are wired up yet** for: closing out missed attendance days, the leave silent-approval
   sweep, the payroll credit sweep, or month-close — all of these are currently **callable on demand only**
   (e.g. by an admin action or a future cron). Whether/how to schedule them is an infrastructure decision
   left open for you.
6. **Cancellation (Vacancy "Phase 2")** — `vacancy_cancellation`/`vacancy_cancellation_tier` tables exist
   with no logic behind them. A published vacancy today can only be extended, never cancelled or shortened.
7. **`FESTIVAL` and `CORRECTION` credit types, and `CreditType.CORRECTION`'s "a correction after month-close
   is a new credit in a later month"** are named in the schema/enum but have no wired caller yet.
8. **Wallet (actual money movement) and billing/invoicing modules don't exist yet.** `PENDING_WALLET_CREDIT`
   is payroll's current terminal state — correct money is computed and ready, but nothing yet moves it into
   a worker's wallet or bills the company.
