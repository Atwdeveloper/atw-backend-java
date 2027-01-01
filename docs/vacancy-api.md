# ATW Admin API — Vacancy Module

Reference for the admin frontend. Covers the Vacancy module in full: vacancy CRUD and the
`DRAFT → PUBLISHED` lifecycle action (a fail-closed gate that locks the pay terms in payroll), the
per-vacancy cost preview and status-history audit trail, the read-only per-type rules (`GET /type-rules`), directly
assigning/removing a worker on a published vacancy, and the auto-refill signal queue that assignment
endings feed.

- **Base URL (local):** `http://localhost:8080`
- **API version:** every path below is under `/api/v1` (e.g. `/api/v1/admin/vacancies/{id}/publish`).
- **Live, interactive docs:** Swagger UI at `/swagger-ui.html`, OpenAPI JSON at `/v3/api-docs`. This module
  spans four Swagger tags: **Admin - Vacancies** (CRUD, publish, cost preview, status history, type
  rules), **Admin - Vacancy Applications** (direct-assign, remove, list applications),
  **Admin - Vacancy Refill Signals** (the read-only auto-refill queue) and, since step 2h,
  **Admin - Vacancy Cancellation** (cancel or shorten, §5.4).
- **Content type:** `application/json` for every request and response in this module (no file uploads here).

> **Vacancy hardening (2 Jan 2027, V102): the lists, a new status, and new refusals.** Plan
> `docs/payroll-redesign-plan.md` §18 BC.
> - **`COMPLETED` is now `EXPIRED`** and is written: a nightly step expires a published vacancy once its end date
>   has passed, its last shift's check-out has closed and payroll has settled every booking, and ends its workers'
>   bookings (`VACANCY_ENDED`) (§3.1).
>   An `EXPIRED` vacancy can't be edited, like a cancelled one.
> - **`GET /` lists only current vacancies by default.** New `scope`: `CURRENT` (DRAFT and PUBLISHED, the
>   default when neither `scope` nor `status` is sent), `HISTORY` (EXPIRED and CANCELLED) or `ALL` (§5.1 `GET /`).
>   A screen that relied on seeing every status with no filter must now send `scope=ALL`.
> - **`PUT /{id}`** refuses extending a vacancy whose end date has passed (item 6).
> - **Direct assign** refuses a worker who already has an active booking sharing a day with this vacancy, and
>   counts company festivals as days off in the "working day left" check (§5.2).
> - **Festivals are days off** in the trial-fit check (Publish, step 4; `PUT /{id}`, item 3) and in the
>   cancellation's first removed day (§5.4). The trial message now says "(week-off and festival days not counted)".

> **Payroll redesign step 1e (21 Dec 2026): breaking changes.** A vacancy's pay now comes from its type's
> **Pay Structure** (`docs/payroll-api.md` §6.10 and §6.12). Removed from requests and responses:
> `overtimeRateMultiplier`, `overtimeMinimumHours`, `overtimeBase`, `bonusPercent`, `elAmount`,
> `nightAllowanceAmount`, `minimumWageRateSnapshot`, `costPfPercentUsed`, `costEsiPercentUsed`,
> `costGratuityPercentUsed`, `costBeforeFeePerWorkerSnapshot`, `hourlyEquivalentWageBase`. Added: `payValues`
> (the company's picks). The cost preview's shape changed (§4.3), publishing now locks the pay terms in
> payroll (§5.1), and the field config lost `BONUS_PERCENT`, `EL_AMOUNT` and `NIGHT_ALLOWANCE` (20 rows) — the
> whole Field Config is gone since step 1g (below).

> **Payroll redesign step 2h (30 Dec 2026).** A published vacancy can now be **cancelled or shortened** by an admin at
> the company's request (§5.4, Swagger tag **Admin - Vacancy Cancellation**, permission `vacancy.cancel`): a preview
> shows the Cancellation Compensation, the confirm records it with who asked. `CANCELLED` is now written (§3.1), a
> cancelled vacancy can't be edited (`PUT /{id}` → 422), and an earlier `endDate` on `PUT /{id}` now points to the
> shorten. The charges are read in payroll (`docs/payroll-api.md` §6.17).

> **Payroll redesign step 2f (29 Dec 2026).** Festival Pay is no longer set on a vacancy: each company festival sets
> its own multiplier (`docs/payroll-api.md` §6.16). The pay options answer Festival Pay with `editable: false` and a
> `note`; a `payValues` entry for it is refused with 422 on Create, Update and Publish; the cost preview shows it at the
> default with the range. `V97` deleted the Festival Pay picks already saved on vacancies, so those drafts still
> publish. Nothing else in this module changed.

> **Payroll redesign step 1g (22 Dec 2026): breaking changes.**
> - **Field Config removed** (`V76__vacancy_type_rules.sql`): `GET /type-field-config`,
>   `PUT /type-field-config/{vacancyType}/{fieldKey}`, the permission `vacancy.manage_field_config`, the DTOs
>   `VacancyTypeFieldConfigResponse` / `UpdateVacancyTypeFieldConfigRequest` and the enum `VacancyTypeFieldKey`.
>   Lunch, trial and week-off days are now on the form for every type; the pay fields come from the type's Pay
>   Structure (`GET /api/v1/admin/payroll/pay-options`: show a field when `editable` is `true`).
> - **New `GET /type-rules`** (permission `vacancy.view`, §5.1): each type's fixed rules, read-only (§4.5).
> - **`payoutFrequency` is no longer a request field** on Create or Update — stop sending it (an old client that
>   still sends it is not refused: the field is ignored). The server copies it
>   from the type's rule (`SALARY` → `MONTHLY`; `DAILY`, `HOURLY`, `PIECE_RATE` → `DAILY`), so it is never `null`
>   in `VacancyResponse`. `WEEKLY` is gone from `PayoutFrequency`.
> - **Trial units:** `SALARY` uses `trialPeriodDays` only; `DAILY`, `HOURLY` and `PIECE_RATE` use
>   `trialPeriodHours` only. Sending the other unit is a `400 VALIDATION_ERROR`, so a vacancy never has both:
>   `V77__vacancy_trial_unit.sql` cleared old values in the unused unit (no code ever read them) and added a
>   database CHECK that keeps it that way.
> - **The trial is Tier 1 now** (locked the moment the vacancy is published, §3.2), and Publish refuses a trial no
>   worker could pass (§5.1 `POST /{id}/publish`, step 4): it counts from the later of `startDate` and today (since
>   the 23 Dec follow-up below: from day 1 of a worker joining now, §3.7), and re-checks the trial cap in force that
>   day. Until the first worker joins, a published vacancy's `startDate` can still move, but a start moved later
>   must still leave the trial room (§5.1 `PUT /{id}`, item 3).
> - **`overtimeAllowed: true` needs an active Overtime Pay with a value** in the type's Pay Structure in force
>   (never Piece Rate): a `422` with a `fieldErrors` entry on `overtimeAllowed` on Create/Update, and a block at
>   Publish. Pay options have a new `overtimeOffered` flag: show the "Overtime allowed" switch only when it is `true`.

> **Follow-up to payroll redesign step 1h-2 (23 Dec 2026): new refusals, and what an ending does.** The answers to
> the step 1h-2 review's questions AO-Q1 to AO-Q4 (plan `docs/payroll-redesign-plan.md` §18 AO). No request or
> response field changed.
> - **Day 1 of an assignment** is the first shift whose check-in window was still open when the worker was
>   accepted, never dated before the acceptance date (§3.7).
> - **Publish** has a new block: overtime that can never be recorded, because Overtime Pay's "starts after" hours
>   don't fit before the day's check-out closes. The cost preview shows it too. The trial must now fit from day 1
>   of a worker joining now, and the refusal when that day is after `endDate` is reworded (§5.1
>   `POST /{id}/publish`, steps 3 and 4; `GET /{id}/cost-preview`).
> - **Direct assign** refuses a vacancy on which a worker assigned now would have no working day left (§5.2).
> - **Every ending** (a removal, an extension clash, the attendance auto-exit or day-1 no-show) flags the worker's
>   open day as a forgotten check-out (§3.3).
> - **Extension clash:** the worker's other assignment is counted from its day 1 (§5.1 `PUT /{id}`, item 4).

> ## Admin-console-only — there is no worker or company portal yet
>
> There is no worker-facing or company-facing portal auth anywhere in this codebase. **Every single
> endpoint in this document — reads and writes — is reachable only by an authenticated admin, from the
> admin console.** "Directly assign a worker" names a business outcome, not a worker or company ever
> calling an API themselves: it is always an admin, on their behalf. If a future worker/company portal
> needs any of this data (e.g. a worker applying to a vacancy themselves), it will be a new, separately
> designed surface — the `WORKER_APPLIED`/`PENDING` scaffolding already sitting in this module's domain
> model is unused today (see §8, Open Question 6).

---

## 1. Response envelope & error codes

Every response uses the same wrapper used across this backend. On success, `error` is omitted; on
failure, `data` is omitted.

```jsonc
// success
{ "success": true, "data": { /* ... */ } }

// failure
{ "success": false, "error": {
    "code": "BUSINESS_RULE_VIOLATION",
    "message": "The pay rate after the Benefits inside it is ₹62.50 an hour, below minimum wage ₹70.00 an hour (§6.3). Raise the pay rate to at least ₹634.65 a day.",
    "fieldErrors": [ { "message": "The pay rate after the Benefits inside it is ₹62.50 an hour, ..." } ],  // one entry per problem; "field" left out when null
    "timestamp": "2026-12-05T10:15:00Z",
    "traceId": "0f8c...-correlation-id"
} }
```

`fieldErrors` is present for a Bean Validation failure and for payroll's pay checks (§5.1: the pay picks and
`overtimeAllowed` on Create/Update, and what payroll refuses at Publish); otherwise it is omitted (`null`).

### Centrally-produced error codes

These are produced by `GlobalExceptionHandler` or by a security filter **before any vacancy controller
method runs**. They are not specific to this module, but are listed here with their HTTP status because
almost every endpoint below can realistically surface them; per-endpoint tables in §5 list only the
codes specific to that endpoint, on top of this set.

| Code | HTTP | Produced by | When |
|---|---|---|---|
| `UNAUTHENTICATED` | 401 | Spring Security | Missing, invalid, or expired bearer token. |
| `SESSION_REVOKED` | 401 | `AdminSessionPolicyFilter` | The token's baked-in security version no longer matches the admin's current one (e.g. their password changed/reset since the token was issued), or the admin is no longer `ACTIVE`. |
| `MUST_CHANGE_PASSWORD` | 403 | `AdminSessionPolicyFilter` | The token is flagged `must_change_password` and this path isn't the small always-allowed list (`/admin/account/me`, `/admin/account/change-password`) — **every** endpoint in this document is blocked while that flag is set. |
| `ACCESS_DENIED` | 403 | `GlobalExceptionHandler` | Authenticated, but missing the specific permission code named for that endpoint in §2, and not a super-admin. |
| `METHOD_NOT_ALLOWED` | 405 | `GlobalExceptionHandler` | Wrong HTTP verb for an otherwise-real path. |
| `NOT_FOUND` | 404 | `GlobalExceptionHandler` | No controller mapping for this URL at all (a mistyped path) — distinct from the endpoint-specific `RESOURCE_NOT_FOUND` below. |
| `MALFORMED_REQUEST` | 400 | `GlobalExceptionHandler` | The JSON request body is missing entirely or isn't parseable — including a body that parses as JSON but contains an invalid value for a typed field (an unknown enum literal such as `"vacancyType": "CONTRACT"`, or a bad day-of-week name in `weekOffDays`). Jackson rejects these **before** Bean Validation ever runs, so they surface as this code, not `VALIDATION_ERROR` — see §5.1's Create/Update notes. |
| `UNSUPPORTED_MEDIA_TYPE` | 415 | `GlobalExceptionHandler` | Wrong `Content-Type` header on a body-carrying request. |
| `INTERNAL_ERROR` | 500 | `GlobalExceptionHandler` | Generic catch-all for anything unexpected. This module also has one **deliberate, non-generic** 500: `PAYROLL_RATE_NOT_CONFIGURED` (below) — always check `code`, not just the HTTP status, before treating a 500 as "something crashed". |

`RATE_LIMITED` (429) exists in this codebase but is **not reachable on any endpoint in this document** —
confirmed by reading `AuthRateLimitFilter`/`AdminAuthPaths` directly: the rate limiter only ever runs
against the public `/api/v1/admin/auth/*` paths (login, verify-otp, resend-otp, forgot-password,
reset-password, accept-invite). Every endpoint here requires a bearer token and is never on that list.

> **Super-admin bypass — precision note, grounded in the actual authorization code
> (`shared/security/PermissionChecker.java`).** A super-admin bypasses every permission check below. The
> bypass checks *only* for the literal granted-authority string `SUPER_ADMIN` — there is no `"*"`-wildcard
> check anywhere in that class (see §8, Open Question 5, in case a general description elsewhere suggests
> otherwise). None of this module's permission codes are auto-granted to any role by their seeding
> migrations (confirmed in `V47__vacancy_platform_rate_permissions.sql`,
> `V52__vacancy_application_assignment.sql`, `V56__vacancy_refill_signal.sql` — each migration's own comment
> states this explicitly) — a staff admin only has one if it was deliberately assigned via the Roles screen.

---

## 2. Authorization — permission catalog for this module

Every endpoint requires **`Authorization: Bearer <accessToken>`** (see `docs/admin-auth-api.md` for the
login/2FA/refresh flow) plus the one specific permission code listed below, enforced server-side via
`@PreAuthorize("@authz.has('...')")` — checked on **reads as well as writes**, not just mutating calls.

| Code | Label (from the migration) | Guards |
|---|---|---|
| `vacancy.view` | View vacancies | `GET /`, `GET /{id}`, `GET /{id}/cost-preview`, `GET /{id}/status-history`, `GET /type-rules` |
| `vacancy.create` | Create a draft vacancy | `POST /` |
| `vacancy.edit` | Edit a vacancy | `PUT /{id}` |
| `vacancy.delete` | Delete a draft vacancy | `DELETE /{id}` |
| `vacancy.publish` | Publish a draft vacancy | `POST /{id}/publish` |
| `vacancy_application.view` | View the workers assigned/applied to a vacancy | `GET /{vacancyId}/applications` |
| `vacancy_application.assign` | Directly assign a worker to a published vacancy | `POST /{vacancyId}/applications/assign` |
| `vacancy_application.remove` | Remove a worker from a vacancy (company/admin-initiated) | `POST /{vacancyId}/applications/remove` |
| `vacancy_refill.view` | View vacancies currently flagged as needing a replacement worker (auto-refill signal) | `GET /refill-signals` |
| `vacancy.cancel` | Cancel a vacancy | **Since step 2h:** `POST /{vacancyId}/cancellation/preview`, `POST /{vacancyId}/cancellation` (§5.4). Seeded by `V47`, granted to no role: give it in Roles |

**Removed codes:** `vacancy.view_applicants` and `vacancy.assign_worker` (seeded by `V47`, never wired
to any endpoint, superseded by `vacancy_application.view`/`vacancy_application.assign` above) were
deleted by `V67__cleanup_unused_placeholders.sql`, so `GET /api/v1/admin/permissions` no longer lists
them. `vacancy.cancel` (also seeded by `V47`) guards the cancel and shorten since step 2h (§5.4). `vacancy.manage_field_config` (also seeded by
`V47`) was deleted in step 1g by `V76__vacancy_type_rules.sql`, together with the Field Config endpoints it
guarded; its role grants went with it (they cascade on delete). The new read-only `GET /type-rules` needs only
`vacancy.view`.

---

## 3. Shared concepts — read this first

### 3.1 Vacancy lifecycle (`VacancyStatus`)

```
DRAFT -> PUBLISHED -> CANCELLED
                   -> EXPIRED
```

**`DRAFT -> PUBLISHED`** is §5.1 `POST /{id}/publish`. **`PUBLISHED -> CANCELLED`** (since step 2h) is §5.4's
confirm with `action` `CANCEL`: a cancelled vacancy takes no new workers, can't be edited and is never reopened
(create a new one). **`PUBLISHED -> EXPIRED`** (since 2 Jan 2027) is written by the nightly job, never by an
endpoint: once the end date has passed **and** the check-out of the last shift has closed (the shift end on the end
date plus the forgotten-check-out window; a night shift that ends after midnight waits one more night), the vacancy
becomes `EXPIRED` with a status-history row whose `changedBy` is empty (the system), and every booking still active
ends with `assignmentEndedReason` `VACANCY_ENDED` (`headcountFilled` goes down; no refill signal is raised). It also
waits until the payroll walk has settled every booking (every day credited, the last absences and a day-1 no-show
recorded): a day still waiting for attendance or an approval keeps the vacancy `PUBLISHED` until the walk settles it.
The walk has by then already released their pay up to the end date. An `EXPIRED` vacancy can't be edited and is
never reopened (create a new one), and its end date can't be extended. A `CANCELLED` vacancy that kept a started day
(§5.4) has its remaining bookings ended the same way once that day is over, with `VACANCY_CANCELLED`; it stays
`CANCELLED`. A `DRAFT` vacancy that is abandoned is hard-deleted outright (§5.1
`DELETE /{id}`); a published one is cancelled, never deleted.

### 3.2 Field-locking tiers — the single most important concept for building the edit screen

`PUT /{id}` (§5.1) is a **full replacement**, not a partial PATCH — the frontend must always submit every
field, even ones it doesn't intend to change. Which fields may actually *change* depends on the vacancy's
current state, re-checked fresh on every request (never against data the frontend might be holding
stale):

| Tier | Locks when | Fields |
|---|---|---|
| **Tier 1** | the instant `status` first becomes `PUBLISHED` — forever, regardless of anything else | `designationId`, `companyAddressId`, `vacancyType`, `shiftStartTime`, `shiftEndTime`, `lunchDurationMinutes`, `lunchPaid`, `foodProvided`, `weekOffDays` (compared as an order-independent set), `overtimeAllowed`, `payValues` (compared as a set: order and trailing zeros don't matter), `transportSafetyConfirmed`, `trialPeriodDays`, `trialPeriodHours`, `trialPeriodPaid` (the trial moved here from Tier 2 in step 1g: it locks at publish, whether or not a worker has joined) |
| **Tier 2** | only once `PUBLISHED` **and** a worker has already joined (`firstApplicantAt` is set — see §3.4) | `startDate` (until it locks, a published vacancy's start moved later must still leave its trial room to be passed — §5.1 `PUT /{id}`, item 3), `autoRefillEnabled`, `minimumRating` |
| **Directional, forever once `PUBLISHED`** (freely bidirectional while `DRAFT`) | — | `payRate` (increase-only), `headcountRequired` (increase-only, and never below `headcountFilled` **in any status**), `endDate` (extend-only, never moved earlier) |
| **Never editable via this endpoint** | — | `companyId` (no field for it at all — permanently fixed at creation) |

A submitted value **equal to the field's current persisted value always succeeds as a no-op** — only an
*actual* change to a locked field is rejected with `422 BUSINESS_RULE_VIOLATION`. `weekOffDays` is compared
as a set, so re-ordering the same days is a no-op, not a rejection.

`payoutFrequency` is not in this table because it is no longer a request field (step 1g): the server copies it
from the vacancy type's rule (§4.5) on every save while `DRAFT` — so changing a draft's `vacancyType` changes it
too — and from publish on it never changes, even if the type's rule is changed later.

### 3.3 One row is both "the application" and "the assignment" — `status` vs. `assignmentEndedAt`

There is exactly one table/entity (`VacancyApplication`, surfaced as `VacancyApplicationResponse`, §4) for
both concepts a frontend might otherwise expect to be separate. A row with `status: "ACCEPTED"` and
`assignmentEndedAt: null` simultaneously **is** the accepted application **and** the currently-active
assignment. These are two deliberately independent facts, never folded into one:

- **`status`** — the decision outcome this application ever reached. Once `ACCEPTED`, it **never changes
  again**, even after the worker is later removed. (It is also, today, the *only* value this module's
  endpoints ever write — see §3.6.)
- **`assignmentEndedAt` / `assignmentEndedReason` / `assignmentEndedBy`** — whether that accepted
  assignment is *still active right now*. `assignmentEndedAt: null` means still active; once set, it never
  reverts.

A worker whose assignment ended can later be **directly re-assigned to the same vacancy** — that creates a
brand-new row with the same (vacancy, worker) pair, which is why the database only enforces "at most one
*currently active* row per (vacancy, worker)", not "at most one ever".

**What an ending does to the worker's open day** (since the 23 Dec follow-up, plan §18 AO-Q3). An ended assignment
takes no more check-outs. So every ending — a removal (§5.2), an extension clash (§5.1 `PUT /{id}`, item 4), and
the attendance module's auto-exit and day-1 no-show — is passed on to the attendance module. A moment after the
ending is saved, it flags the worker's **open day** on that assignment (checked in, never checked out) as a
**forgotten check-out**: the check-out is pre-filled at the shift end, or at the moment the assignment ended when
that came earlier (never before the check-in), no overtime is recorded, and a `FORGOTTEN_CHECKOUT` decision waits
for an approver (`docs/attendance-api.md`). After an **extension clash** the pre-fill is always the shift end: the
worker keeps the shift they were on, because the company's extension caused the clash. So a clash in the middle of
a shift is pre-filled at a shift end still to come, and approving it before that time pays the same. The ending
itself never waits for this and never fails because of it.

### 3.4 `headcountFilled` and `firstApplicantAt` — system-maintained, set only by §5.2

Both fields are read-only on every vacancy endpoint in §5.1 — there is no request field for either on
Create or Update. They are mutated **only** by the direct-assign/remove-worker endpoints documented in
§5.2 of **this same document**:

- `headcountFilled` is incremented by `POST .../applications/assign` and decremented by
  `POST .../applications/remove` — it can never be set directly, and `headcountRequired` can never be
  lowered below it (§3.2).
- `firstApplicantAt` is stamped, once, the very first time a vacancy ever gets an accepted application
  (via `POST .../applications/assign`) — never reset afterward, never touched by any other endpoint.

**Practical consequence for the edit screen:** a vacancy only ever reaches **Tier 2 locked** (§3.2) once at
least one `POST .../applications/assign` call has succeeded against it. `PUT /{id}`/`POST /{id}/publish` on
their own can never produce a Tier-2-locked vacancy — the frontend must look at the *combination* of this
module's endpoints, not `AdminVacancyController`'s create/update/publish endpoints in isolation.

### 3.5 Auto-refill signals are detection only — never outreach

`GET /refill-signals` (§5.3) is a pure data-visibility endpoint. **Nothing in this codebase searches for,
contacts, or notifies a replacement worker** — that candidate-matching/outreach engine does not exist yet.
A signal firing only means "this vacancy's slot is open, auto-refill is on, and it's still worth chasing a
replacement" — an admin reading this list (or a future system) is expected to act on it manually. See §5.3
for the exact trigger/close rules.

### 3.6 No worker-initiated "apply" flow exists (yet)

The domain model already contains `VacancyApplicationStatus.PENDING`/`REJECTED`/`WITHDRAWN` and
`ApplicationSource.WORKER_APPLIED`, naming a future flow where a worker applies themselves and an admin
accepts/rejects it. **No endpoint anywhere in this codebase reads, lists, or decides a `PENDING`
application, and nothing ever constructs one** — `POST .../applications/assign` (§5.2) always creates an
already-`ACCEPTED` row directly; it never touches a pre-existing `PENDING` one, because none can exist.
Treat this as scaffolding for later, not a hidden endpoint to go looking for (see §8, Open Question 6).

### 3.7 Day 1 of an assignment — the first shift the worker can work

*(Since the 23 Dec follow-up, plan §18 AO-Q4.)* An assignment's **day 1** is the first shift whose check-in window
was still open when the worker was accepted (`respondedAt`, in IST): the acceptance date, or `startDate` when that
is later — unless that shift had already ended at the acceptance; then the next date. A shift is named by the date
it starts on: the 22:00–06:00 shift of 1 Dec runs until 06:00 on 2 Dec. The worker's **first working day** is
day 1, or the first date after it that is not one of the `weekOffDays`.

- Accepted at 17:30 onto a 09:00–18:00 vacancy that has started: day 1 is that day, because its check-in window is
  open until 18:00. A worker with no attendance at all who doesn't check in by then is a day-1 no-show.
- Accepted at 20:00, after that day's 09:00–18:00 shift ended: day 1 is the next day. The day of the acceptance is
  neither an absence nor a day-1 no-show.
- **Never goes back:** day 1 is never dated before the acceptance date. Accepted at 01:00 on 2 Dec onto a
  22:00–06:00 vacancy: day 1 is the shift of 2 Dec, from 22:00 that evening, not the shift of 1 Dec still running at
  01:00.
- When every day of the week is a week-off, the assignment has no working day.

The same rule is used everywhere: direct assign (§5.2), Publish's trial fit (§5.1 `POST /{id}/publish`, step 4),
the extension-clash check (§5.1 `PUT /{id}`, item 4), and the attendance module's check-in, close-out, day-1 no-show
check and manual entries (`docs/attendance-api.md`). `VacancyApplicationResponse` doesn't show day 1 yet: a
`firstWorkingDay` field is deferred.

---

## 4. Shared response & request shapes

Defined once here; each endpoint in §5 just names which of these it uses (see §7 for exactly which
endpoints share a DTO and why).

### 4.1 `CompanyRef` / `DesignationRef` / `WorkerRef` / `ActorRef`

```jsonc
// CompanyRef — embedded in VacancyResponse
{ "id": "uuid", "companyCode": null, "name": "Acme Facilities Pvt Ltd" }

// DesignationRef — embedded in VacancyResponse
{ "id": "uuid", "name": "Security Guard" }

// WorkerRef — embedded in VacancyApplicationResponse
{ "id": "uuid", "workerCode": "W-10234", "name": "Asha Devi" }

// ActorRef — this codebase's shared "who did this" shape, embedded in several DTOs below
{ "id": "uuid", "name": "Rahul Prajapat", "userType": "ADMIN" }  // userType: ADMIN | SYSTEM | COMPANY
```

`CompanyRef.companyCode` is **always `null`** on every response in this document this phase — a known,
flagged limitation, not a bug (see §8, Open Question 10). `ActorRef.id` is `null` only when `userType` is
`SYSTEM` (no principal to point at); every actor this module ever produces is `ADMIN` in practice, since
every write path here is admin-initiated. `workerCode`/`name`/designation `name`/company `name` fall back to
a literal `"Unknown worker"` / `"Unknown company"` / `"Unknown designation"` string (never an error) if the
referenced record can no longer be resolved (e.g. soft-deleted after the vacancy/application was created).

### 4.2 `VacancyResponse` — full vacancy detail

Returned by **five** different endpoints in §5.1 (list, get, create, update, publish — see §7):

```jsonc
{
  "id": "uuid", "vacancyCode": "VAC0000123",
  "company": { "id": "uuid", "companyCode": null, "name": "Acme Facilities Pvt Ltd" },
  "companyAddressId": "uuid",
  "designation": { "id": "uuid", "name": "Security Guard" },
  "vacancyType": "DAILY",            // SALARY | DAILY | HOURLY | PIECE_RATE
  "status": "DRAFT",                 // DRAFT | PUBLISHED | CANCELLED | EXPIRED
  "headcountRequired": 5, "headcountFilled": 0,
  "payRate": 650.00,
  "startDate": "2026-12-01", "endDate": "2027-05-31",
  "shiftStartTime": "09:00:00", "shiftEndTime": "18:00:00",
  "lunchDurationMinutes": 30, "lunchPaid": false, "foodProvided": false,
  "weekOffDays": ["SUNDAY"],
  "overtimeAllowed": true,           // true only with an active Overtime Pay in the type's Pay Structure (§5.1)
  "payoutFrequency": "DAILY",        // DAILY | MONTHLY — set by the server from the type's rule (§4.5), never null
  "payValues": [                     // the company's picks; [] = every Pay Structure default
    { "componentId": "uuid", "value": 2.5, "startsAfterHours": 2 }
  ],
  "transportSafetyConfirmed": false,
  "trialPeriodDays": null, "trialPeriodHours": 4, "trialPeriodPaid": false,  // DAILY: hours only (SALARY: days only)
  "autoRefillEnabled": true,
  "minimumRating": 3.5,
  "firstApplicantAt": null,          // stamped only by POST .../applications/assign, §5.2 — see §3.4
  "publishedAt": null,               // stamped only by POST /{id}/publish — null for a DRAFT vacancy
  "warnings": [],                   // non-empty ONLY on the Publish response itself — see §5.1
  "createdAt": "2026-11-20T06:00:00Z"
}
```

`payValues` holds **only the company's picks** (sorted by `componentId`), each `{componentId, value,
startsAfterHours}`; a component left out gets its Pay Structure default. The values payroll actually uses
after publish (all of them, defaults included, with the version and the quote) are the vacancy's **pay
terms**: `GET /api/v1/admin/payroll/vacancies/{id}/pay-terms` (`docs/payroll-api.md` §6.12). Since payroll
redesign step 2e (on Azure dev since 27 Dec 2026, revision 0000089) a Super Admin can change a published
vacancy's pay terms from a date tomorrow or later, by moving it to a newer Pay Structure version or breaking its
lock on some values (`docs/payroll-api.md` §6.12.1): payroll adds a later pay terms period, and `payValues` stays as
it was published. The vacancy keeps no cost snapshot of its own any more. `warnings` is transient and
informational-only, populated **only** on the response to `POST /{id}/publish`; every other endpoint that returns
this DTO leaves it `[]`.

`payoutFrequency` is always set (no longer nullable since step 1g): the server copies it from the vacancy type's
rule (§4.5) — while `DRAFT` it follows the type, and from publish on it is fixed. A vacancy uses one trial unit:
`trialPeriodDays` for `SALARY`, `trialPeriodHours` for the other types (Create/Update refuse the other one, §5.1).

### 4.3 `VacancyCostPreviewResponse`

```jsonc
{
  "vacancyId": "uuid", "headcountRequired": 5,
  "locked": false,                  // true once published: the quote uses the locked pay terms
  "quote": { /* VacancyPayQuote, docs/payroll-api.md §6.12 */
    "quotedFor": "One day: a shift of 8 h", "payRate": 1000.00, "payableHours": 8,
    "minimumWage": { "applies": true, "passed": true, "hourlyWageAfterBenefits": 116.67, "minimumHourlyWage": 35.38,
                     "minimumPayRate": null, "message": "..." },
    "grossPayPerDay": 1000.000000,
    "totals": { "wallet": 936.25, "companyCost": 1105.30, "fee": 80, "gst": 213.354, "grandTotal": 1398.654 /* ... */ },
    "blocks": [], "warnings": [] /* ...lines, statutoryRows, paidPerEvent, valuesUsed, notes, assumptions... */
  },
  "totalForHeadcount": 6993.27    // quote.totals.grandTotal × headcountRequired, 2 decimals
}
```

The quote is **one worker** for one shift (Salary: one month), with the platform fee and GST included, from
payroll's engine: the same numbers as the Pay Structure's Try it. Its null fields (here `minimumPayRate`) are left
out of the real JSON, so treat a missing key as `null`. `totalForHeadcount` multiplies its grand total
by the vacancy's **current** `headcountRequired`, so a headcount increase after publish always shows.

### 4.4 `VacancyStatusHistoryResponse`

```jsonc
{ "id": "uuid", "fromStatus": null, "toStatus": "DRAFT", "reason": null,
  "changedBy": { "id": "uuid", "name": "Rahul Prajapat", "userType": "ADMIN" },
  "changedAt": "2026-11-20T06:00:00Z" }
```

`fromStatus` is `null` only for the very first row (creation itself has no "from"). `reason` is **always
`null` today** — neither transition this module implements (creation's `null → DRAFT`, publish's
`DRAFT → PUBLISHED`) ever passes one.

### 4.5 `VacancyTypeRuleResponse`

```jsonc
// VacancyTypeRuleResponse — one row per vacancy type, returned by GET /type-rules (§5.1)
{ "vacancyType": "SALARY", "payoutFrequency": "MONTHLY" }   // payoutFrequency: DAILY | MONTHLY
```

One vacancy type's **fixed rules** — today only its `payoutFrequency` (`SALARY` → `MONTHLY`; `DAILY`, `HOURLY`
and `PIECE_RATE` → `DAILY`). The server copies it into every vacancy of that type on Create, and on Update while
`DRAFT` (§3.2), so the form shows it **read-only**. Changed only by a database migration; no endpoint edits it.
(Step 1g: this replaced the deleted `VacancyTypeFieldConfigResponse` / `UpdateVacancyTypeFieldConfigRequest`.)

### 4.6 `VacancyApplicationResponse`

```jsonc
{
  "id": "uuid", "vacancyId": "uuid",
  "worker": { "id": "uuid", "workerCode": "W-10234", "name": "Asha Devi" },
  "status": "ACCEPTED",               // PENDING | ACCEPTED | REJECTED | WITHDRAWN — see §3.6
  "source": "ADMIN_ASSIGNED",         // WORKER_APPLIED | ADMIN_ASSIGNED — always ADMIN_ASSIGNED in this module today
  "assignedBy": { "id": "uuid", "name": "Rahul Prajapat", "userType": "ADMIN" },
  "respondedAt": "2026-12-01T05:00:00Z",
  "assignmentEndedAt": null,          // null while still active — see §3.3
  "assignmentEndedReason": null,      // AUTO_EXIT_ABSENCE | DAY1_NO_SHOW | COMPANY_REMOVAL | VACANCY_ENDED | VACANCY_CANCELLED | EXTENSION_CONFLICT
  "assignmentEndedBy": null,
  "removalReason": null,              // PERFORMANCE | MISCONDUCT | ROLE_ENDED | OTHER
  "exitRating": null,                 // 1-5
  "companyCaused": false,
  "createdAt": "2026-12-01T05:00:00Z"
}
```

### 4.7 `DirectAssignWorkerRequest` / `RemoveWorkerRequest`

```jsonc
// DirectAssignWorkerRequest — body of POST .../applications/assign
{ "workerId": "uuid" }

// RemoveWorkerRequest — body of POST .../applications/remove
{ "workerId": "uuid", "removalReason": "ROLE_ENDED", "exitRating": 4, "companyCaused": false }
```

`removalReason`/`exitRating` are required **unless** `companyCaused: true` — see §5.2 for the exact rule.
`companyCaused` itself must always be sent, `false` included (§5.2).

### 4.8 `VacancyRefillSignalResponse`

```jsonc
{
  "id": "uuid", "vacancyId": "uuid", "vacancyCode": "VAC0000123", "companyId": "uuid",
  "triggeredAt": "2026-12-04T11:00:00Z",
  "triggeredReason": "COMPANY_REMOVAL",
  "status": "OPEN",                   // OPEN | CLOSED — this endpoint only ever returns OPEN rows
  "closedAt": null,
  "createdAt": "2026-12-04T11:00:00Z"
}
```

### 4.9 `PageResponse<T>`

```jsonc
{ "content": [ /* T[] */ ], "page": 0, "size": 100, "totalElements": 57, "totalPages": 1, "first": true, "last": true }
```

Standard paginated envelope used by every paginated list endpoint in this module (`GET /`,
`GET /{id}/status-history`, `GET /{vacancyId}/applications`, `GET /refill-signals`). Pagination follows
this backend's **application-wide** default (`spring.data.web.pageable.*`): `default-page-size=100`,
`max-page-size=500` — not specific to this module. `GET /type-rules` (§5.1) is the one exception: it
returns a **plain, unpaginated `List`**, never a `PageResponse` (see that endpoint's own notes for why).

---

## 5. Endpoints

### 5.1 Vacancy CRUD & lifecycle — `AdminVacancyController`

Base path `/api/v1/admin/vacancies`.

#### GET `/`

**Permission:** `vacancy.view`

Query params (all optional and independent):

| Param | Type | Notes |
|---|---|---|
| `status` | `Set<VacancyStatus>` | Repeat the param for multiple values (OR within this filter). |
| `vacancyType` | `Set<VacancyType>` | OR within this filter. |
| `companyId` | `UUID` | Single-valued — exactly one company, not a set. |
| `designationId` | `Set<UUID>` | OR within this filter. |
| `search` | `String` | Case-insensitive **substring match against `vacancyCode` only** — not company/designation name. |
| `scope` | `VacancyListScope` | `CURRENT` (`DRAFT` and `PUBLISHED`), `HISTORY` (`EXPIRED` and `CANCELLED`) or `ALL`. Left out: `CURRENT` when no `status` is sent, otherwise `ALL` (a `status` filter alone searches every vacancy). Both sent: both apply (`status=EXPIRED&scope=CURRENT` finds nothing). Use it for a "Current" and a "History" tab. |
| `page`, `size`, `sort` | standard Spring `Pageable` | Default sort `createdAt,desc` when omitted. Allowed `sort` values: `vacancyCode`, `status`, `vacancyType`, `payRate`, `startDate`, `endDate`, `createdAt` — anything else is rejected (see errors). |

Every non-empty filter is **ANDed** with the others.

**Response:** `ApiResponse<PageResponse<VacancyResponse>>` (§4.2) — the identical DTO `GET /{id}`
(and create/update/publish) return; see §7.
**Status: 200 OK.**

| Code | HTTP | Why |
|---|---|---|
| `VALIDATION_ERROR` | 400 | An unsupported `sort` property name (the allowlist above is enforced server-side; the message names the allowed fields). |
| `VALIDATION_ERROR` | 400 | A `status`/`vacancyType`/`scope` value that isn't a real enum constant, or `companyId`/a `designationId` entry that isn't a valid UUID — these are query *parameters*, so a type mismatch is a `MethodArgumentTypeMismatchException`, not a JSON body error. |

#### GET `/{id}`

**Permission:** `vacancy.view`

Path var `id`. **Response:** `ApiResponse<VacancyResponse>` (§4.2) — full detail, including the
company's pay picks (`payValues`). `warnings` is always `[]` here — only the Publish response itself
populates it. **Status: 200 OK.**

| Code | HTTP | Why |
|---|---|---|
| `RESOURCE_NOT_FOUND` | 404 | Unknown vacancy id. |
| `VALIDATION_ERROR` | 400 | `id` path segment isn't a valid UUID. |

#### POST `/`

**Permission:** `vacancy.create`

Request body `CreateVacancyRequest`:

| Field | Type | Required | Constraints |
|---|---|---|---|
| `companyId` | UUID | yes | Must reference an existing company that is currently `ACTIVE`. |
| `companyAddressId` | UUID | yes | Must be an address belonging to `companyId`. |
| `designationId` | UUID | yes | Must reference an existing designation. |
| `vacancyType` | enum | yes | `SALARY` \| `DAILY` \| `HOURLY` \| `PIECE_RATE`. |
| `headcountRequired` | int | yes | `@Positive` (> 0). |
| `payRate` | decimal | yes | `>= 0.01`, up to 8 integer + 2 fraction digits. Checked against the minimum wage only at **Publish** (and shown by the cost preview), not here. |
| `startDate` | date | yes | — |
| `endDate` | date | yes | Must not be before `startDate` (class-level check). |
| `shiftStartTime` / `shiftEndTime` | time | yes | — |
| `lunchDurationMinutes` | int | yes | `@PositiveOrZero` (>= 0). |
| `lunchPaid` / `foodProvided` | boolean | yes | — |
| `weekOffDays` | `Set<DayOfWeek>` | no | Omit or send `[]` for none; defaults to empty. |
| `overtimeAllowed` | boolean | yes | May be `true` only when the type's Pay Structure in force has an **active Overtime Pay with a value** (never `PIECE_RATE`) — else `422` with a `fieldErrors` entry on `overtimeAllowed` (see below). Show the switch only when pay options' `overtimeOffered` is `true` (even if Overtime Pay's own values are fixed). |
| `payoutFrequency` | — | — | **Removed in step 1g — don't send it** (if an old client still does, the field is ignored, not refused). The server sets it from the type's rule (§4.5, §3.2). |
| `payValues` | list | no | The company's pay picks, at most 50: `[{componentId, value, startsAfterHours}]`. Omit or send `[]` for every Pay Structure default. `componentId` and `value` (up to 10 integer + 4 fraction digits) required; `startsAfterHours` 0–24, Overtime Pay only. **Checked here** by payroll against the vacancy type's Pay Structure in force today (see below). Build the form from `GET /api/v1/admin/payroll/pay-options?vacancyType=` (`docs/payroll-api.md` §6.12). |
| `transportSafetyConfirmed` | boolean | yes | Must be `true` before publish if the shift overlaps the night window — Payroll Setting `NIGHT_SHIFT_WINDOW`, 22:00–06:00 from 01-Jan-2026 (checked at Publish, not here). |
| `trialPeriodDays` | int | no | **`SALARY` only** — the trial in days. `@PositiveOrZero`, at most the `TRIAL_MAX_DAYS_SALARY` Payroll Setting (starting value 2), checked **here** (see below). Sent for any other type: `400`. Tier 1 once published (§3.2). |
| `trialPeriodHours` | int | no | **`DAILY`/`HOURLY`/`PIECE_RATE` only** — the trial in paid hours. `@PositiveOrZero`, at most the `TRIAL_MAX_HOURS_OTHER` Payroll Setting (starting value 4), checked **here**. Sent for `SALARY`: `400`. Tier 1 once published. |
| `trialPeriodPaid` | boolean | yes | Tier 1 once published (§3.2). |
| `autoRefillEnabled` | boolean | yes | — |
| `minimumRating` | decimal | no | `0.0`–`9.9` (1 integer + 1 fraction digit). |

`vacancyCode` is **never** a request field — it is server-generated (`"VAC"` + a 7-digit zero-padded value
from a dedicated Postgres sequence) and returned in the response.

**Response:** `ApiResponse<VacancyResponse>` (§4.2) — the same shared DTO as list/get (see §7).
**Status: 200 OK.**

1. Created in status `DRAFT`; `headcountFilled` starts at `0`; `payoutFrequency` is copied from the type's
   rule (§4.5). Every field is freely re-editable later while it stays `DRAFT` — no lock tier applies yet (§3.2).
2. **Checks the pay picks** (`payValues`) **and `overtimeAllowed`** at once against the Pay Structure in force
   today: each pick must be a value the company may change, inside its limits, with at most 4 decimals, sent
   once; `startsAfterHours` only on Overtime Pay and inside its range; and (step 1g) `overtimeAllowed: true`
   needs an active Overtime Pay with a value in that version. Refused with `422`, one `fieldErrors` entry per
   problem, all in the same response (`payValues[0].value`: *"Bonus must be between 8.33% and 20%."*;
   `overtimeAllowed`: *"Overtime can’t be allowed: the Piece Rate Pay Structure in force has no active Overtime
   Pay. Turn overtime off."* — the label is the type's: Salary, Daily, Hourly or Piece Rate). With no picks and
   overtime off nothing is read here, so a draft can be saved before any Pay Structure version is in force.
   **Since step 2f** a Festival Pay pick is refused (`payValues[i].componentId`: *"Festival Pay isn't set on a
   vacancy: each company festival sets its own multiplier (Payroll → Festivals)."*): the pay options mark it
   `editable: false` with a `note`, so the form never sends it. `V97` deleted the Festival Pay picks saved on
   vacancies (`docs/payroll-api.md` §6.16).
   **Deliberately does not check** the minimum wage, the legal limits or any statutory value here — those are
   Publish-only (§5.1 `POST /{id}/publish`), so an admin can start a draft before every value is configured.
3. Service-layer checks beyond the table above: `companyId` active, `companyAddressId` belongs to that
   company, `designationId` exists — each a plain `400 VALIDATION_ERROR` with a specific message, not a
   field-level Bean Validation error.
4. **Trial — unit, then cap (step 1g):** runs before the pay check in item 2. The unit follows
   `vacancyType`: `SALARY` uses `trialPeriodDays` only, every other type `trialPeriodHours` only. The other unit
   is a `400 VALIDATION_ERROR` — *"'trialPeriodHours' is not used by a SALARY vacancy: its trial is set in days
   (trialPeriodDays). Leave trialPeriodHours empty."* or *"'trialPeriodDays' is only for a SALARY vacancy: a
   DAILY vacancy's trial is set in hours (trialPeriodHours). Leave trialPeriodDays empty."* (it names the
   vacancy's own type). Then the cap: `trialPeriodDays` must be `<=` the `TRIAL_MAX_DAYS_SALARY` Payroll
   Setting (as of today), `trialPeriodHours` `<=` `TRIAL_MAX_HOURS_OTHER` — else `422`. Each check is skipped
   when its field is `null`. Publish checks the cap again, against the value in force that day. Whether the trial
   fits inside the vacancy's working days is checked at Publish (step 4 there), and again when a published
   vacancy's `startDate` moves later (Update, item 3).
5. Writes an initial status-history row (`fromStatus: null → toStatus: "DRAFT"`, §4.4).

| Code | HTTP | Why |
|---|---|---|
| `VALIDATION_ERROR` | 400 | A Bean Validation failure from the table above (missing required field, non-positive amount, `endDate` before `startDate`, digit/scale/decimal-min violation) — comes back with `fieldErrors`. |
| `VALIDATION_ERROR` | 400 | `companyId` unknown or not currently `ACTIVE`; `companyAddressId` doesn't belong to `companyId`; `designationId` unknown; the trial in the wrong unit (`trialPeriodHours` on `SALARY`, `trialPeriodDays` on any other type — item 4). |
| `MALFORMED_REQUEST` | 400 | A plain `boolean` or `int` field left out of the body: `headcountRequired`, `lunchDurationMinutes`, `lunchPaid`, `foodProvided`, `overtimeAllowed`, `transportSafetyConfirmed`, `trialPeriodPaid`, `autoRefillEnabled`. Swagger doesn't list them as required, and the 400 names no field: always send them, `0` and `false` included (checked at runtime on 24 Dec). |
| `MALFORMED_REQUEST` | 400 | An unknown enum literal anywhere in the body (`vacancyType`, or a `weekOffDays` entry that isn't a real day-of-week name) — Jackson rejects this while deserializing, before Bean Validation runs, so it is this code, not `VALIDATION_ERROR`. |
| `BUSINESS_RULE_VIOLATION` | 422 | `trialPeriodDays` exceeds `TRIAL_MAX_DAYS_SALARY` (`SALARY` only) or `trialPeriodHours` exceeds `TRIAL_MAX_HOURS_OTHER` (non-`SALARY` only) — the message explains which cap and the exact limit; a pay pick refused by payroll, or `overtimeAllowed: true` without an active Overtime Pay (with `fieldErrors`, item 2). |
| `PAYROLL_RATE_NOT_CONFIGURED` | 500 | The relevant trial-cap Payroll Setting (`TRIAL_MAX_DAYS_SALARY`/`TRIAL_MAX_HOURS_OTHER`) has **no configured value at all** for today. **Important:** this is reachable from Create (and Update while `DRAFT`), not only Publish, the moment the matching trial field is supplied — a genuine configuration gap on ATW's own side, not something the caller's input could have avoided. |

#### PUT `/{id}`

**Permission:** `vacancy.edit`

Path `id` + body `UpdateVacancyRequest` — **a full replacement**: every field below is always required in
the request, even one the caller doesn't intend to change (see §3.2 for the field-locking tiers this
enforces). Same structural constraints as `CreateVacancyRequest` on the shared fields (table above),
except: `companyId` has no field here at all (permanently immutable after creation); `vacancyCode`/
`status` have their own dedicated actions (below); `headcountFilled` is never a request field (system
maintained, §3.4); `startDate` is `@NotNull` here (it already was on Create too).

**Response:** `ApiResponse<VacancyResponse>` (§4.2) — same shared DTO. **Status: 200 OK.**

1. Re-validated against a **freshly pessimistically-locked** row (not a possibly-stale instance the
   caller might be holding), so a concurrent update/publish can never be judged against stale state.
2. Enforces the Tier 1 / Tier 2 / directional / floor rules exactly as described in §3.2. A submitted
   value equal to the current one is always a silent no-op for a locked field; only an actual change is
   rejected.
3. **While `DRAFT` only**, the trial (unit and cap, item 4 under Create), the **pay picks** and
   **`overtimeAllowed`** (item 2 under Create) are checked exactly as on Create, against the *submitted*
   `vacancyType`, and `payoutFrequency` is copied again from the submitted type's rule — so changing a draft
   from `DAILY` to `SALARY` turns `payoutFrequency` from `DAILY` into `MONTHLY`, and its trial must move to
   `trialPeriodDays`. Once published, all of these are Tier 1 (§3.2) and none of these checks runs again:
   resubmitting the same trial is a no-op even if the cap has been lowered since, payroll is not asked again,
   and `payoutFrequency` keeps its publish-time value even if the type's rule has changed. **One exception:** a
   published vacancy's `startDate` stays open until the first worker joins (Tier 2), and a start moved **later**
   (past both the old start and today) leaves fewer days for a trial that can no longer shrink. So Publish's
   trial-fit rule (Publish, step 4) runs again on the new dates, counting an `endDate` extended in the same
   request. A trial no worker could pass is refused with `422` and nothing changes, e.g. *"The trial (2 days)
   doesn't fit this vacancy: from 2027-01-07 to 2027-01-08 it has 2 working days (week-off and festival days not counted), and
   a worker passes a trial only by working longer than it. Choose an earlier start date or extend the end date (the
   trial can't change once published)."* A start moved earlier, or to a day that is still not after today, is
   never checked: it takes away no day a worker could still work.
4. A genuine `endDate` **extension** (only reachable once Tier 1 is locked, since any decrease is already
   rejected) additionally walks every worker currently and actively assigned to this vacancy (§3.3): for
   each one, if they hold another currently-active assignment elsewhere whose own window overlaps the
   newly-added date range (the day after the *old* `endDate` through the *new* one), **that worker's
   assignment on *this* vacancy is ended immediately**, reason `EXTENSION_CONFLICT` (cross-reference §5.3
   — this may also raise a refill signal). The other assignment's window runs from **its day 1** (§3.7) to its
   vacancy's `endDate`; one whose day 1 falls after that `endDate` books no day, so it never clashes (since the
   23 Dec follow-up; before, the window started on the raw acceptance date). This models "a worker whose extended
   days overlap another booking keeps their old end date" as an immediate ending, since this codebase has no
   concept of a future-dated/scheduled assignment ending. A worker checked in on this vacancy at that moment has
   the open day flagged as a forgotten check-out, pre-filled at the shift end (§3.3).
5. **Does not** re-validate that a changed `designationId`/`companyAddressId` pair (only possible while
   `DRAFT`) still belong together — relies on a composite database foreign key to make a mismatched pair
   structurally impossible. A violation here is not a clean `400` (see errors below).
6. **An ended vacancy can't be extended** (since 2 Jan 2027). Once `endDate` is before today, moving it later is
   refused with `422` and nothing changes: *"This vacancy ended on 2026-12-30, so its end date can't be extended
   any more. Create a new vacancy for the new dates."* An `EXPIRED` or `CANCELLED` vacancy can't be edited at all:
   *"This vacancy is expired (EXPIRED), so it can't be edited. Create a new vacancy instead."* An end date still
   today or later can be extended as before (item 4). Before item 4 checks the workers' other bookings, it takes
   each worker's booking lock (§5.2, item 4), so a direct assign of the same worker can't slip in between.

| Code | HTTP | Why |
|---|---|---|
| `VALIDATION_ERROR` | 400 | Bean Validation failures, as Create; while `DRAFT`, the trial in the wrong unit (Create, item 4). |
| `MALFORMED_REQUEST` | 400 | An unknown enum literal in the body, or a plain `boolean` or `int` field left out of it, as Create. |
| `RESOURCE_NOT_FOUND` | 404 | Unknown vacancy id. |
| `BUSINESS_RULE_VIOLATION` | 422 | An actual change to any Tier 1/Tier 2 field (§3.2), `payValues` and the trial included; `payRate` decreased, `headcountRequired` decreased (or set below `headcountFilled`, in any status), or `endDate` moved earlier, once published; once published, a `startDate` moved later that leaves the trial no room (item 3); `endDate` moved later after it has passed, or any edit of an `EXPIRED` or `CANCELLED` vacancy (item 6); while `DRAFT`: trial-period cap exceeded (see Create), a pay pick refused by payroll, or `overtimeAllowed: true` without an active Overtime Pay (with `fieldErrors`). |
| `PAYROLL_RATE_NOT_CONFIGURED` | 500 | Same trial-cap rate-missing condition as Create (while `DRAFT` only — on Update a published vacancy's trial is never re-checked against its cap; the fit re-check on a later start reads no setting). |
| `CONFLICT` | 409 | **Plausible but not runtime-verified in this review:** changing `designationId`/`companyAddressId` to a mismatched pair while `DRAFT` would violate the composite database foreign key; `GlobalExceptionHandler` maps any such `DataIntegrityViolationException` to `409`, but this exact path wasn't exercised against a live database for this document (see §8, Open Question 4). |

#### POST `/{id}/publish`

**Permission:** `vacancy.publish`

No request body. The single implemented lifecycle transition: `DRAFT → PUBLISHED`. A **fail-closed gate**
— every check below runs in this exact order, and the first one that fails rejects immediately; nothing
is ever silently skipped or defaulted just because a value happens to be missing. Everything runs in one
transaction: a refusal at any step leaves the vacancy `DRAFT` and **nothing locked**.

**Response:** `ApiResponse<VacancyResponse>` (§4.2) — the **only** call in this entire module that
populates `warnings`. **Status: 200 OK.**

1. Must currently be `DRAFT`, else `422`.
2. If the shift overlaps the night window **at all** (any partial overlap counts) — Payroll Setting
   `NIGHT_SHIFT_WINDOW` as of today, 22:00–06:00 from 01-Jan-2026 — `transportSafetyConfirmed` must
   already be `true`, else `422`.
3. **Payroll checks and locks the pay terms** (`docs/payroll-api.md` §6.12): it quotes the vacancy on the
   Pay Structure version in force today with the company's picks, and refuses with `422` if:
   - a pick is no longer valid for today's version (`fieldErrors` as on Create);
   - the minimum wage can't be found (designation without a skill category, an address without a state, no
     minimum-wage rate for that state and skill category today), a Payroll Setting the quote needs is
     missing, or the shift has no paid hours;
   - the quote has a **block**: below the minimum wage (`SALARY`/`DAILY`/`HOURLY`; checked as the engine pays,
     with the Benefits inside the rate removed — the message names the lowest passing rate), Bonus % below the
     legal minimum, Salary EL days below the floor, a missing legal-limit setting, (step 1g)
     `overtimeAllowed: true` while today's version has no active Overtime Pay (e.g. the Pay Structure changed
     after the draft was saved; the same text as on Create, but here — like every block — its `fieldErrors`
     entry has no `field`, i.e. `null`), or (since the 23 Dec follow-up) overtime that can never be recorded. A
     day takes its check-out only until its closing time (with the seeded settings, 4 h after the end of any
     shift of up to 18 hours), so Overtime Pay's "starts after" hours must be less than that, e.g. *"No overtime
     can be recorded on this vacancy: it starts after 4 h, but a check-out is taken only until 4 h after the shift
     end (the “Forgotten check-out cut-off” in Payroll Settings). Lower “starts after” to 3 h or ask a Super Admin
     to raise the cut-off."* The rule and the other texts: `docs/payroll-api.md` §6.12, "The overtime block".
   Otherwise it saves the lock: the version, **every** value in force (defaults too) and the quote, effective
   today (IST). A vacancy is locked once; its quote's `warnings` (e.g. Overtime below the legal multiplier)
   become the response's `warnings`.
4. **The trial** (step 1g). First, it must be within the cap **in force today** (Create, item 4: e.g. *"'trialPeriodHours'
   (5) exceeds the maximum allowed for a non-SALARY vacancy (4 hours)."*): the draft may have been saved under a
   higher cap, and after publish the trial can't change. Then it **must fit** inside the working days a worker
   can still join for: from **day 1 of a worker joining now** (§3.7: the later of `startDate` and today, or the
   next day when that day's shift has already ended — nobody can join before publish, so a shift already over
   doesn't count) to `endDate`, both included, without the `weekOffDays` (an overnight shift counts on the day it
   starts). A worker passes a trial only by working **longer** than it (4h00m of a 4-hour trial is not
   yet passed, 4h01m is), so the vacancy must offer more than the trial: a `SALARY` vacancy needs more working
   days than `trialPeriodDays` (a 2-day trial needs 3); any other type needs more paid time than
   `trialPeriodHours`, counting working days × the shift's paid time per day (the quote's `payableHours`: the
   shift minus an unpaid lunch), compared in whole minutes (so a 7 h 40 min shift is exact). A trial no worker
   could pass is refused with `422`, e.g. *"The trial (2 days) doesn't fit this vacancy: from 2026-12-05 to
   2026-12-07 it has 2 working days (week-off and festival days not counted), and a worker passes a trial only by working
   longer than it. Shorten the trial or extend the vacancy."* or *"The trial (4 hours) doesn't fit this vacancy:
   on 2026-12-01 it has 3 h of paid work (1 working day x 3 h), and a worker passes a trial only by working longer
   than it. Shorten the trial or extend the vacancy."* (paid time reads like `7 h 40 min`). When a worker joining
   now would start after `endDate` (it has passed, or its last shift has ended), no day is left: *"The trial (1
   day) doesn't fit this vacancy: a worker joining now would start on 2026-11-27, after its end date (2026-11-26),
   so no worker can work it. Extend the vacancy."* A vacancy without a trial
   (`null` or `0`) skips this step. A shift with no paid hours never gets here — step 3 already refuses it (*"The
   shift has no paid hours: check the shift times and the unpaid lunch."*); this step's own message for that case
   (*"The trial (4 hours) can't be passed: this vacancy's shift has no paid hours."*) is only a backstop. The fit
   is checked again on Update when a published vacancy's `startDate` moves later (Update, item 3). A refusal here
   also rolls back step 3's lock — nothing changes.
5. **Gross-pay cap — `SALARY`/`DAILY` only** (the quote gives no gross pay per day for `HOURLY`/`PIECE_RATE`,
   so the designation's cap and the enforcement setting aren't even read for those): the quote's
   `grossPayPerDay` (the pay rate plus the Benefits paid on top, per day) is compared against the
   designation's configured daily cap. If set and exceeded: the admin-configured enforcement setting
   decides — `WARN` (the current platform default) allows publishing with a message appended to
   `warnings`; `BLOCK` rejects with `422` (and the lock from step 3 is rolled back with everything else).
6. On success: stamps `status=PUBLISHED`, `publishedAt=now` and writes a status-history row
   (`DRAFT → PUBLISHED`, §4.4).

| Code | HTTP | Why |
|---|---|---|
| `RESOURCE_NOT_FOUND` | 404 | Unknown vacancy id. |
| `BUSINESS_RULE_VIOLATION` | 422 | Not currently `DRAFT`; a night shift without `transportSafetyConfirmed`; anything payroll refuses in step 3, `overtimeAllowed` without an active Overtime Pay and overtime that can never be recorded included (each message names the figure and the threshold, e.g. *"The pay rate after the Benefits inside it is ₹62.50 an hour, below minimum wage ₹70.00 an hour (§6.3). Raise the pay rate to at least ₹634.65 a day."*); a trial over today's cap or one no worker could pass (step 4); gross-pay cap exceeded under `BLOCK` enforcement. |
| `PAYROLL_RATE_NOT_CONFIGURED` | 500 | The night shift window, the trial cap setting of a vacancy with a trial, or, when the cap is set and exceeded, the gross-pay-cap enforcement setting has no value for today — a configuration gap on ATW's own side; an admin must configure the missing value first. |

#### GET `/{id}/cost-preview`

**Permission:** `vacancy.view`

Path `id` only. **Response:** `ApiResponse<VacancyCostPreviewResponse>` (§4.3) — its own dedicated DTO;
there is no "list of cost previews" to compare it against (§7). **Status: 200 OK.**

1. The quote is payroll's (`docs/payroll-api.md` §6.12), plus `totalForHeadcount = quote.totals.grandTotal ×`
   this vacancy's **current** `headcountRequired` — always computed live, so a headcount increase after
   publish is always reflected.
2. **`DRAFT` vacancy** (`locked: false`): today's Pay Structure version with the company's picks — exactly
   what Publish would quote right now, `blocks` included (since step 1g also `overtimeAllowed` without an active
   Overtime Pay, and since the 23 Dec follow-up overtime that can never be recorded), so the form can show them
   before publishing. Publish's trial check (step 4) is not part of
   the quote.
3. **Published vacancy** (`locked: true`): the **locked** version and values of its pay terms period in force
   today (never re-picked by the company; since step 2e a Super Admin's move or lock break shows here only from its
   date, `docs/payroll-api.md` §6.12.1), with today's law, Payroll Settings and minimum wage, and the vacancy's
   **current** `payRate` (it can only have gone up since publish). Because the settings are today's, the overtime
   block can appear here after publish (a Super Admin lowered the cut-off or raised the earliest check-in); the
   vacancy stays published and its locked "starts after" doesn't change.

| Code | HTTP | Why |
|---|---|---|
| `RESOURCE_NOT_FOUND` | 404 | Unknown vacancy id. |
| `BUSINESS_RULE_VIOLATION` | 422 | The quote can't be made: no minimum-wage rate, a missing Payroll Setting, or (published) no locked pay terms. |

#### GET `/{id}/status-history`

**Permission:** `vacancy.view`

Path `id` + a plain `Pageable` (`page`/`size`/`sort`; no default sort annotation on this endpoint — see
below). **Response:** `ApiResponse<PageResponse<VacancyStatusHistoryResponse>>` (§4.4) — this **is** the
list; there's no single-row GET to compare it against (§7). **Status: 200 OK.**

1. Immutable audit trail, newest first.
2. At most **3 rows per vacancy today**: `null → DRAFT` at creation, `DRAFT → PUBLISHED` at publish and, since
   step 2h, `PUBLISHED → CANCELLED` at a cancel (§5.4; its `reason` is "Cancelled for the company: " and who
   asked). A shorten adds no row.
3. **Sort:** unlike `GET /` (list), this endpoint's incoming `sort` parameter is **not** checked against an
   allowlist. An unknown `sort` property, such as `workerName`, gives 500 `INTERNAL_ERROR` "An unexpected error
   occurred" (checked at runtime on 24 Dec; §8, Open Question 2). Sort only by `createdAt`.

| Code | HTTP | Why |
|---|---|---|
| `RESOURCE_NOT_FOUND` | 404 | Unknown vacancy id (checked explicitly before querying history). |

#### DELETE `/{id}`

**Permission:** `vacancy.delete`

Path `id` only, no body. **Response:** `ApiResponse<Void>` (the `data` key is omitted from the JSON
entirely, not sent as `null`). **Status: 200 OK.**

1. **Hard SQL `DELETE`** — `Vacancy` has no soft-delete column at all.
2. `DRAFT`-only precondition, checked against the **same pessimistic lock** `PUT`/`POST /publish` use — a
   deliberate strengthening so a publish racing a delete can never leave a `PUBLISHED` vacancy
   hard-deleted.
3. This vacancy's status-history rows cascade-delete with it at the database level — no orphaned history
   survives.
4. Once `PUBLISHED`, a vacancy is **never** deletable through this endpoint — and since no
   cancel/complete transition exists anywhere yet (§3.1), there is currently no way out of `PUBLISHED` at
   all through this API.

| Code | HTTP | Why |
|---|---|---|
| `RESOURCE_NOT_FOUND` | 404 | Unknown vacancy id. |
| `BUSINESS_RULE_VIOLATION` | 422 | The vacancy is not currently `DRAFT`. |

#### GET `/type-rules`

**Permission:** `vacancy.view`

No parameters. **Response:** `ApiResponse<List<VacancyTypeRuleResponse>>` (§4.5) — a **plain
`List`, not a `PageResponse`** (the one unpaginated list endpoint in this module). **Status: 200 OK.**

```jsonc
{ "success": true, "data": [
    { "vacancyType": "SALARY",     "payoutFrequency": "MONTHLY" },
    { "vacancyType": "DAILY",      "payoutFrequency": "DAILY" },
    { "vacancyType": "HOURLY",     "payoutFrequency": "DAILY" },
    { "vacancyType": "PIECE_RATE", "payoutFrequency": "DAILY" }
] }
```

New in step 1g (it replaces the deleted `GET /type-field-config` and
`PUT /type-field-config/{vacancyType}/{fieldKey}`).

1. One row per vacancy type, always in the order `SALARY`, `DAILY`, `HOURLY`, `PIECE_RATE`, from the read-only
   table `vacancy_type_rule` seeded by `V76`. Unpaginated by design — it can never hold more than these 4 rows.
2. Read-only: the rules change only through a database migration; there is no endpoint to edit them. Today the
   only rule is `payoutFrequency`, which the server copies into the vacancy on Create, and on Update while
   `DRAFT` (§3.2) — the form shows it **read-only**.
3. What the old Field Config decided now comes from elsewhere: lunch, trial and week-off days are on the form
   for **every** type (the trial in days for `SALARY`, in hours for the others — Create, item 4); the pay
   fields come from `GET /api/v1/admin/payroll/pay-options?vacancyType=` (`docs/payroll-api.md` §6.12: show a
   field when `editable` is `true`, and the "Overtime allowed" switch only when `overtimeOffered` is `true`).

No endpoint-specific error cases exist for this one beyond the centrally-produced set in §1.

---

### 5.2 Vacancy Applications & Assignments — `AdminVacancyApplicationController`

Base path `/api/v1/admin/vacancies` (sub-paths below). Both mutating actions are `POST`, not `DELETE` —
deliberate, since `removeWorker` carries a non-trivial JSON body that a `DELETE` request body isn't
uniformly supported for by every HTTP client.

#### POST `/{vacancyId}/applications/assign`

**Permission:** `vacancy_application.assign`

Path `vacancyId` + body `DirectAssignWorkerRequest` (§4.7): `workerId` (UUID, required).

**Response:** `ApiResponse<VacancyApplicationResponse>` (§4.6) — shared with `removeWorker` and
`listApplications` below (§7). **Status: 200 OK.**

Places a worker into this vacancy **immediately** — arrives already-decided (`status: "ACCEPTED"`),
**never** a pending request awaiting the worker's own response (§3.6).

1. Validated, in order: the vacancy must exist and currently be `PUBLISHED`; it must have an open slot
   (`headcountFilled < headcountRequired`); the worker must exist and currently be `ACTIVE`; the worker
   must not already be actively assigned to this same vacancy (§3.3); and (since the 23 Dec follow-up) a
   worker assigned now must have a working day left. Their day 1 would be the first shift still open now (§3.7),
   and the first working day from it (week-off days and, since 2 Jan 2027, company festivals skipped) must not be
   after `endDate`. Otherwise `422` and
   nothing changes: *"This vacancy has no working day left: a worker assigned now could first work on
   2026-11-28, after its end date (2026-11-27). Extend the vacancy's end date first."* (assigned at 18:00 on
   27 Nov, the last day of a 09:00–17:00 vacancy), or, when every day of the week is a week-off, *"This vacancy
   has no working day: every day of the week is a week-off."*, or, when every working day left is a festival,
   *"This vacancy has no working day left: every working day from 2026-11-30 to its end date (2026-12-01) is a
   festival. Extend the vacancy's end date first."*
   **One booking per worker per day** (since 2 Jan 2027): the worker must have no other active booking that shares
   a day with this vacancy. The other booking runs from its day 1 (§3.7) to its vacancy's `endDate`; this one from
   the first working day left to `endDate`. Only dates are compared, not shift times. Otherwise `422` and nothing
   changes: *"This worker is already booked on vacancy VAC0000001 from 2026-11-25 to 2026-12-05, which shares days
   with this vacancy (from 2026-12-01 to 2026-12-31). A worker can have only one booking on any day: end the other
   booking first, or choose another worker."*
2. On success: increments `headcountFilled`, and — **only the first time** this vacancy ever gets an
   accepted application — stamps `firstApplicantAt` (unlocks Tier 2 field locks, §3.2/§3.4).
3. Also **unconditionally closes** any currently-`OPEN` auto-refill signal for this vacancy (§5.3) — a
   placement always counts as "the slot was refilled", regardless of whether it was this vacancy's last
   open slot. A no-op if no signal is currently `OPEN`.
4. Runs under one pessimistic lock on the **parent vacancy row**, held for the whole transaction — this,
   not the headcount check alone, is what prevents a vacancy from ever being overfilled by two concurrent
   assigns racing each other. It also takes the **worker's booking lock** (a database advisory lock per worker), so
   two admins booking the same worker onto two different vacancies at the same moment take turns: the second sees
   the first booking and is refused.

| Code | HTTP | Why |
|---|---|---|
| `RESOURCE_NOT_FOUND` | 404 | Unknown `vacancyId`. |
| `BUSINESS_RULE_VIOLATION` | 422 | Vacancy isn't currently `PUBLISHED`; no open slot (`headcountFilled` already equals `headcountRequired`); the worker is already actively assigned to this same vacancy; the worker has another active booking that shares a day with this vacancy; no working day left before `endDate` (week-offs and festivals skipped), or every day of the week is a week-off (item 1). |
| `VALIDATION_ERROR` | 400 | `workerId` doesn't exist, is soft-deleted, or isn't currently `ACTIVE` ("Unknown or inactive worker."), or is missing/null from the body (Bean Validation). |
| `MALFORMED_REQUEST` | 400 | Body missing or unparseable JSON. |

#### POST `/{vacancyId}/applications/remove`

**Permission:** `vacancy_application.remove`

Path `vacancyId` + body `RemoveWorkerRequest` (§4.7): `workerId` (UUID, required), `removalReason`
(`PERFORMANCE`\|`MISCONDUCT`\|`ROLE_ENDED`\|`OTHER`, conditionally required — see below), `exitRating`
(integer 1–5, conditionally required), `companyCaused` (boolean, **required**: always send it, `false` included.
Leaving it out gives `400 MALFORMED_REQUEST`, which names no field; Swagger doesn't list it as required).

**Response:** `ApiResponse<VacancyApplicationResponse>` (§4.6) — same shared DTO, now reflecting the
ended assignment. **Status: 200 OK.**

Ends the worker's **currently-active** assignment on this vacancy — company/admin-initiated, independent
of attendance (the attendance module's own auto-exit/no-show endings are a separate code path, not
reachable through this endpoint).

1. Looks up the currently-active row for this exact `(vacancyId, workerId)` pair (`status=ACCEPTED`,
   `assignmentEndedAt` still null) — `422` if none exists.
2. `removalReason` and `exitRating` are each **independently required unless `companyCaused=true`** — a
   cross-field rule enforced in the service (not Bean Validation on the DTO itself), so this surfaces as
   `400 VALIDATION_ERROR`, naming exactly which field is missing.
3. `companyCaused=true` means the removal is due to the **company itself** (e.g. suspended/ended), not the
   worker's fault — in that case `removalReason`/`exitRating` are genuinely optional, and per the governing
   spec carry no rating impact.
4. On success: stamps `assignmentEndedAt=now`, `assignmentEndedReason` **always** exactly `COMPANY_REMOVAL`
   on this path, `assignmentEndedBy` = the calling admin. `status` itself is **never** touched — it stays
   `ACCEPTED` forever (§3.3).
5. Decrements `headcountFilled` (floor-guarded at zero defensively — cannot actually trip today).
6. Immediately afterward, in the same transaction, checks whether this vacancy is now eligible for an
   auto-refill signal (§5.3) — **this endpoint itself never searches for, queues, or notifies a
   replacement worker.**
7. Once the removal is saved, the worker's open day on this assignment (checked in, never checked out), if any,
   is flagged as a forgotten check-out, pre-filled at the earlier of the shift end and the removal moment (§3.3;
   since the 23 Dec follow-up). It happens a moment later, in the background: the response doesn't wait for it.

| Code | HTTP | Why |
|---|---|---|
| `RESOURCE_NOT_FOUND` | 404 | Unknown `vacancyId`. |
| `BUSINESS_RULE_VIOLATION` | 422 | The worker has no currently-active assignment on this vacancy. |
| `VALIDATION_ERROR` | 400 | `removalReason` missing while `companyCaused=false`; `exitRating` missing while `companyCaused=false`; `exitRating` outside 1–5 (Bean Validation); `workerId` missing. |
| `MALFORMED_REQUEST` | 400 | Body missing or unparseable JSON, `removalReason` is an unknown enum literal, or `companyCaused` left out of the body (a plain `boolean`: send `false` too). |

#### GET `/{vacancyId}/applications`

**Permission:** `vacancy_application.view`

Path `vacancyId` + a plain `Pageable` (no default sort annotation and no `ORDER BY` baked into the
underlying query — pass an explicit `sort` if row order matters to the UI).

**Response:** `ApiResponse<PageResponse<VacancyApplicationResponse>>` (§4.6) — same shared DTO as both
endpoints above (§7). **Status: 200 OK.**

1. `404`s if the vacancy itself doesn't exist, before any application row is queried.
2. Returns **every** application/assignment row ever recorded against this vacancy — **not** filtered to
   only currently-active ones. A row whose assignment has since ended (e.g. via `removeWorker` above, or
   via the `EXTENSION_CONFLICT` path in §5.1 `PUT /{id}`) stays in this list forever; tell "still active"
   apart purely by `assignmentEndedAt == null` (§3.3).
3. `worker`/`assignedBy`/`assignmentEndedBy` display data is batch-resolved once per page, never once per
   row.

| Code | HTTP | Why |
|---|---|---|
| `RESOURCE_NOT_FOUND` | 404 | Unknown `vacancyId`. |
| `VALIDATION_ERROR` | 400 | `vacancyId` path segment isn't a valid UUID. |

---

### 5.3 Vacancy Auto-Refill Signals — `AdminVacancyRefillSignalController`

Base path `/api/v1/admin/vacancies/refill-signals`. Read-only visibility over the auto-refill *trigger*
only — see §3.5.

#### GET `/`

**Permission:** `vacancy_refill.view`

Query params: `companyId` (UUID, optional — restricts to one company's own vacancies) + a plain
`Pageable`.

**Response:** `ApiResponse<PageResponse<VacancyRefillSignalResponse>>` (§4.8) — the only endpoint on this
controller; there is no single-GET-by-id to compare it against (§7). **Status: 200 OK.**

1. **Only ever returns signals currently `OPEN`** — a `CLOSED` signal is never returned here, and there is
   no separate "closed history" view anywhere in this module.
2. `companyId` is an optional filter; an unrecognized/non-existent `companyId` is **not** rejected — it
   simply yields an empty page, never a `404`.
3. A signal is raised (`OPEN`) the instant a worker's assignment ends on an **eligible** vacancy — all
   three must hold: `autoRefillEnabled=true`; a genuine open slot (`headcountFilled < headcountRequired`)
   right then; and at least an admin-configured minimum number of days remain before the vacancy's own
   `endDate` (seeded as a **pilot default of 7 days** — explicitly flagged in its own migration as needing
   business confirmation; the boundary is inclusive — exactly the minimum still fires). In the endpoints
   documented in *this* document, that trigger fires from two places: `POST .../applications/remove`
   (§5.2, reason `COMPANY_REMOVAL`) and `PUT /{id}`'s end-date-extension overlap check (§5.1, reason
   `EXTENSION_CONFLICT`). It also fires from the attendance module's own auto-exit/no-show endings
   (`AUTO_EXIT_ABSENCE`/`DAY1_NO_SHOW`), which are outside this document's scope but still surface here.
4. At most **one** `OPEN` signal can ever exist per vacancy at a time — a worker leaving a vacancy that
   already has an `OPEN` signal raises nothing new.
5. A signal is **closed** (`OPEN → CLOSED`) **exclusively** by a successful
   `POST .../applications/assign` (§5.2) against that vacancy — the only closing path. Closed signals are
   permanent history and are never shown by this endpoint.
6. **Confirmed gap, not a silent omission:** no scheduled job auto-closes a stale `OPEN` signal once a
   vacancy's `endDate` later drifts to within the minimum-days window without ever being refilled. None of the
   background jobs of step 1h-4 closes one: the nightly payroll sweep's auto-exit and day-1 no-show endings can only
   raise one (item 3). Flagged directly in the owning migration's own column comment (see §8, Open Question 9).
7. This endpoint (and this whole sub-module) **never** searches for, contacts, or notifies a candidate
   replacement worker — see §3.5.

| Code | HTTP | Why |
|---|---|---|
| `VALIDATION_ERROR` | 400 | `companyId` query param present but not a valid UUID. |

---

### 5.4 Cancel or shorten — `AdminVacancyCancellationController`

**New in payroll redesign step 2h** (plan §4.7, §18 BB). The company has no portal yet, so an admin cancels or
shortens a **published** vacancy at the company's request: first a **preview** (saves nothing), then a **confirm**
with who at the company asked. The confirm changes the vacancy and records the **Cancellation Compensation** the
company owes its booked workers (read it in `docs/payroll-api.md` §6.17). **Permission:** `vacancy.cancel` for both.

**The rules:**

- **A started day is kept.** A day whose check-in has opened (the shift start minus the "Earliest check-in" setting,
  2 h by default) is worked and paid as normal wages; it can't be removed.
- **`CANCEL`** keeps every started day and ends the vacancy after the last one: `endDate` moves to `lastKeptDay` and
  the vacancy becomes `CANCELLED` at once (no new workers, no edits, never reopened); its workers finish that day and
  the payroll sweep credits and settles their pay after it, as for any vacancy that reached its end date. Their
  bookings stay active until that day's check-out has closed; then the nightly job ends them with
  `assignmentEndedReason` `VACANCY_CANCELLED` (since 2 Jan 2027, §3.1). A cancel **before the first day** keeps no day: every booking ends at once
  (`assignmentEndedReason` `VACANCY_CANCELLED`) and `endDate` stays as it was. Nothing left to cancel (every day
  started) → 422.
- **`SHORTEN`** moves `endDate` earlier to `newEndDate` (≥ the last started day, ≥ `startDate`, < the current end
  date). The vacancy stays `PUBLISHED`; it can be extended again later (free, `PUT /{id}`) while its new end date
  hasn't passed, or shortened again (charged again). Once the new end date has passed it can't be extended any
  more, and the nightly job expires it (§3.1).
- **The charge:** only the **first removed working day** (week-offs and, since 2 Jan 2027, company festivals skipped) is charged, for each worker booked that
  day, except those on approved leave that day (and those whose booking already ended): one-day wage × the
  Cancellation window's % for the hours left before that day's shift (more than 24 h 0%, within 24 h 25%, within
  12 h 50%, within 3 h 100% by default), to the paisa. The confirm works it out again: **409** when it differs from
  the preview. The amount never changes after the confirm.
- Both close the vacancy's open refill signal, and Earned Leave drawn in advance for a removed day goes back to the
  worker (in the background). If a later extension (`PUT /{id}`) brings that day back, the approved leave draws the
  Earned Leave again when the balance allows (also in the background). Workers get no message, and the company gets
  no email yet: tell the company.

#### `POST /api/v1/admin/vacancies/{vacancyId}/cancellation/preview`

Body:

```json
{ "action": "SHORTEN", "newEndDate": "2027-01-18" }
```

`action` is required (`CANCEL` or `SHORTEN`); `newEndDate` is required for `SHORTEN` and must be left out for
`CANCEL`. **Response 200:** `ApiResponse<VacancyCancellationQuoteResponse>`:

```json
{
  "vacancyId": "…", "vacancyCode": "VAC-204", "companyId": "…", "vacancyType": "DAILY", "action": "SHORTEN",
  "currentEndDate": "2027-01-25", "lastKeptDay": "2027-01-18", "newStatus": "PUBLISHED",
  "firstRemovedDay": "2027-01-19", "shiftStartsAt": "2027-01-19T03:30:00Z", "hoursBefore": 13.00,
  "windowPercent": 25.0000, "payRate": 1000.00, "oneDayWage": 1000.000000,
  "workersBooked": 5, "workersOnLeave": 0,
  "shares": [ { "vacancyApplicationId": "…", "workerId": "…", "workerCode": "W-1001", "workerName": "Amit",
                "amount": 250.00 } ],
  "total": 1250.00,
  "fingerprint": "3f9c2a7e1b4d8c60a1b2c3d4e5f60718",
  "notes": [ "The day charged is 2027-01-19, the first removed working day; its shift starts in 13.00 h, so the window is 25%." ]
}
```

| Field | Notes |
|---|---|
| `lastKeptDay` | the vacancy's last day after the change; left out for a cancel before the first day |
| `newStatus` | `CANCELLED` for a cancel, `PUBLISHED` for a shorten |
| `firstRemovedDay`, `shiftStartsAt`, `hoursBefore` | the day charged and how far away its shift is (whole minutes, 2dp, rounded down); left out when only week-offs or festivals are removed |
| `windowPercent`, `oneDayWage` | the window's % (4dp, as set in Payroll Settings) and one worker's one-day wage (Daily = day rate; Hourly = rate × the shift's paid hours; Salary = salary ÷ days in that month; Piece Rate = the setting) |
| `workersBooked`, `workersOnLeave` | booked that day (leave not counted); on approved leave that day (not charged for) |
| `shares[]`, `total` | one share per worker charged, by name; empty when there is no charge. `total` is what the company will owe |
| `fingerprint` | send it back with the confirm |
| `notes[]` | plain lines that explain the figures: show them as they are |

#### `POST /api/v1/admin/vacancies/{vacancyId}/cancellation`

Body:

```json
{
  "action": "SHORTEN",
  "newEndDate": "2027-01-18",
  "fingerprint": "3f9c2a7e1b4d8c60a1b2c3d4e5f60718",
  "requestedBy": "Ravi Kumar, HR, phoned at 19:45",
  "requestId": "6f1d2c3b-4a59-4e8f-9c0d-1e2f3a4b5c6d"
}
```

| Field | Rule |
|---|---|
| `action`, `newEndDate` | the same as the preview |
| `fingerprint` | required: the preview's |
| `requestedBy` | required, at most 500 characters: who at the company asked, when and how (the proof the admin acted at its request). Kept in full on the compensation record; a cancel's status-history `reason` is `Cancelled for the company: ` + this text, cut to 500 characters |
| `requestId` | required UUID, made by the screen once per confirm dialog. The same one again (a double click, a retry) answers the first confirm with `alreadyConfirmed: true` and changes nothing |

**Response 200:** `ApiResponse<VacancyCancellationResultResponse>`:

```json
{
  "compensationId": "…", "status": "AWAITING_PAYMENT", "total": 1250.00, "workersCharged": 5,
  "action": "SHORTEN", "lastKeptDay": "2027-01-18", "vacancyStatus": "PUBLISHED",
  "vacancyEndDate": "2027-01-18", "confirmedAt": "2027-01-18T14:30:00Z", "alreadyConfirmed": false
}
```

`status` is `AWAITING_PAYMENT` (something to pay: billed to the company later, its workers paid once it pays) or
`NO_CHARGE`. Open the record with `GET /api/v1/admin/payroll/cancellation-compensations/{compensationId}`.

**Errors (both endpoints):**

| Code | HTTP | When |
|---|---|---|
| `BUSINESS_RULE_VIOLATION` | 422 | the vacancy isn't `PUBLISHED` (a draft, or already cancelled); `newEndDate` sent on a cancel, or missing / not before the current end date / before the first day / before the last started day on a shorten; nothing left to cancel; a Cancellation setting missing in Payroll Settings |
| `CONFLICT` | 409 | confirm only: the charge differs from the preview (a window's time passed, a worker joined or left, a setting changed) — preview again and show the new figures; or the `requestId` was already used on another vacancy |
| `RESOURCE_NOT_FOUND` | 404 | the vacancy doesn't exist |
| `VALIDATION_ERROR` | 400 | a missing `action`, or (confirm) a missing or too long `fingerprint` / `requestedBy`, or a missing `requestId` |
| `ACCESS_DENIED` | 403 | no `vacancy.cancel` |

---

## 6. Enum & state-machine reference

| Enum | Values | Where it's used |
|---|---|---|
| `VacancyStatus` | `DRAFT`, `PUBLISHED`, `CANCELLED`, `EXPIRED` | `status`. `DRAFT → PUBLISHED` (§5.1), since step 2h `PUBLISHED → CANCELLED` (§5.4), and since 2 Jan 2027 `PUBLISHED → EXPIRED` (the nightly job, §3.1). `EXPIRED` replaced the never-written `COMPLETED`. |
| `VacancyType` | `SALARY`, `DAILY`, `HOURLY`, `PIECE_RATE` | `vacancyType`. Picks the Pay Structure (same names as payroll's `PayStructureType`) and so how the quote and the minimum-wage check work (`docs/payroll-api.md` §6.12). Also gates the gross-pay-cap check (`SALARY`/`DAILY` only), and picks the payout frequency (§4.5) and the trial unit (`SALARY` days, the others hours). Tier 1 locked once published. |
| `PayoutFrequency` | `DAILY`, `MONTHLY` | `payoutFrequency` on `VacancyResponse` and `VacancyTypeRuleResponse` — never a request field. Set by the server from the type's rule (§4.5: `SALARY` → `MONTHLY`, the others → `DAILY`); fixed from publish on. `WEEKLY` was removed in step 1g (and there is no `FORTNIGHTLY`). |
| `VacancyApplicationStatus` | `PENDING`, `ACCEPTED`, `REJECTED`, `WITHDRAWN` | `status` on `VacancyApplicationResponse`. Only `ACCEPTED` is ever written by any endpoint in this document — see §3.6. |
| `ApplicationSource` | `WORKER_APPLIED`, `ADMIN_ASSIGNED` | `source`. Only `ADMIN_ASSIGNED` is ever produced by any endpoint here. |
| `AssignmentEndedReason` | `AUTO_EXIT_ABSENCE`, `DAY1_NO_SHOW`, `COMPANY_REMOVAL`, `VACANCY_ENDED`, `VACANCY_CANCELLED`, `EXTENSION_CONFLICT` | `assignmentEndedReason` / refill signal `triggeredReason`. Of the six, this document's own endpoints write exactly two: `COMPANY_REMOVAL` (§5.2 remove) and `EXTENSION_CONFLICT` (§5.1 `PUT /{id}`, end-date extension). `AUTO_EXIT_ABSENCE`/`DAY1_NO_SHOW` are written by the attendance module (out of scope here). `VACANCY_CANCELLED` is written by a cancel before the first day (§5.4) and, for a cancel that kept a started day, by the nightly job once that day is over; `VACANCY_ENDED` is written by the nightly job when the vacancy expires (§3.1). Neither raises a refill signal. |
| `WorkerRemovalReason` | `PERFORMANCE`, `MISCONDUCT`, `ROLE_ENDED`, `OTHER` | `removalReason` on a `COMPANY_REMOVAL` removal (§5.2) — required unless `companyCaused=true`. |
| `VacancyRefillSignalStatus` | `OPEN`, `CLOSED` | `status` on a refill signal (§5.3). `GET /refill-signals` only ever returns `OPEN` rows. |

---

## 7. DTO reuse pattern in this module

This codebase's locked standard: a list and a single-GET endpoint normally **share** one response DTO,
unless a genuinely heavier per-row cost justifies a split Summary/full pair. Reported exactly as found in
this module, endpoint by endpoint:

- **`VacancyResponse` (§4.2) is shared across *five* endpoints**, not just list/get: `GET /`, `GET /{id}`,
  `POST /` (create), `PUT /{id}` (update), **and** `POST /{id}/publish`. One shape throughout, because
  `company`/`designation` display names are cheap to batch-resolve once per page or per record — exactly
  this codebase's stated rule for when sharing is appropriate. The only difference between calls is which
  fields are populated (`warnings` only on the Publish response).
- **`VacancyApplicationResponse` (§4.6) is shared across *three* endpoints**: `POST .../applications/assign`,
  `POST .../applications/remove`, and `GET .../applications` — the same reasoning (worker/admin names are
  cheap to batch-resolve).
- **`VacancyTypeRuleResponse` (§4.5)** is a dedicated DTO for `GET /type-rules`, the only endpoint that returns
  it (a plain list; there is no single-type GET). It replaced the Field Config DTOs deleted in step 1g.
- **`VacancyCostPreviewResponse` (§4.3) and `VacancyStatusHistoryResponse` (§4.4) are each a dedicated,
  single-purpose DTO**, not a list-vs-view split of anything — neither has a sibling single-GET/list
  endpoint of the same resource to share with in the first place (`GET /{id}/status-history` *is* the
  list; `GET /{id}/cost-preview` has no plural form at all).
- **`VacancyRefillSignalResponse` (§4.8)** is likewise a dedicated DTO for the one endpoint that returns it
  — there is no single-signal GET anywhere.

---

## 8. Open Questions for the Backend Team

1. *(Obsolete since step 1g.)* Was about `VacancyTypeFieldConfigService`'s Javadoc row count (corrected in
   step 1e); Field Config, that service included, was deleted by `V76`.
2. *(Answered 24 Dec.)* **`GET /{id}/status-history`'s `sort` parameter is not run through the same allowlist
   `GET /` uses.** An unknown `sort` property falls through to the generic `500 INTERNAL_ERROR` catch-all
   (checked at runtime). Backend follow-up: check the sort list and answer 400, as `GET /` does.
3. *(Resolved in step 1e; tightened in step 1g.)* The overtime terms now come from the Pay Structure's
   Overtime Pay (its value and "starts after" hours), and since step 1g `overtimeAllowed=true` is refused unless
   the version in force has an active Overtime Pay with a value (§5.1), so it can no longer leave them unset.
4. **`PUT /{id}`'s reliance on the database foreign key for a mismatched `designationId`/`companyAddressId`
   pair while `DRAFT`** is architecturally consistent with how `GlobalExceptionHandler` maps
   `DataIntegrityViolationException` to `409 CONFLICT`, but this specific path was not traced through an
   actual failing database call for this document — the exact resulting error code for that scenario is
   inferred, not directly observed.
5. **Super-admin bypass detail, stated precisely rather than generally:** `PermissionChecker.has(...)`
   (read directly) grants access only to the literal authority string `SUPER_ADMIN`, plus the exact
   requested permission code — there is no `"*"`-wildcard check anywhere in that class. Flagging in case a
   `"*"` authority is assigned or interpreted elsewhere in the broader security configuration that wasn't
   part of this module-scoped review.
6. **No worker-initiated "apply" flow exists anywhere** (§3.6) — `VacancyApplicationStatus.PENDING`/
   `REJECTED`/`WITHDRAWN` and `ApplicationSource.WORKER_APPLIED` are unused scaffolding with zero callers in
   this codebase. There is consequently no "admin accepts/rejects a pending application" endpoint either.
   Flagging explicitly rather than inventing one.
7. **`AUTO_REFILL_MIN_DAYS_REMAINING` is seeded at 7 days** with the owning migration's own comment calling
   it "a PILOT DEFAULT only ... flagged here for explicit developer/business confirmation" — surfaced
   verbatim in §5.3 rather than presented as a settled business rule.
8. **Two older permission codes were removed** (`vacancy.view_applicants`, `vacancy.assign_worker`, both
   from `V47`) by `V67__cleanup_unused_placeholders.sql`. They were never wired to any endpoint and were
   superseded by `vacancy_application.view`/`vacancy_application.assign` (§2), so the live permission
   catalog (`GET /api/v1/admin/permissions`) no longer lists them. `vacancy.cancel` guards the cancel and shorten
   since step 2h (§5.4).
9. **Confirmed, deliberately deferred gap:** no scheduled job auto-closes a stale `OPEN` refill signal (step
   1h-4's background jobs close none) once a vacancy's `endDate` later drifts to within the minimum-days window
   without ever being refilled (§5.3) — documented directly in the owning migration's own column comment, not a
   silent omission.
10. **`CompanyRef.companyCode` (§4.1) is always `null` on every response in this document this phase** —
    the underlying view only batch-resolves the company's display name, not its code. A known, flagged
    limitation in the code itself, not a bug.
11. **`GET /{vacancyId}/applications` has no explicit default sort** — no `@SortDefault` on the
    endpoint, and the repository query behind it has no baked-in `ORDER BY` either. Row order is
    unspecified unless the caller passes an explicit `sort` query param.
12. **Known gap: assignments with no working day, made before the 23 Dec follow-up** (a worker accepted after
    the vacancy's last shift had ended, §3.7). They are never closed out and keep their headcount slot, because
    the `VACANCY_ENDED` ending isn't wired yet; attendance refuses every check-in and entry for them. Direct
    assign now refuses to make new ones (§5.2). Only dev data is known to have them (plan §18 AO-Q4).

---

*Cross-doc note: this document's error-code table (§1) states `UNAUTHENTICATED` as the code for a
missing/invalid bearer token, matching `GlobalExceptionHandler`'s actual implementation exactly (confirmed
by reading it directly). `docs/admin-auth-api.md`'s own example response uses `UNAUTHORIZED` for the same
case — that is the older document's wording, not a second valid code; treat `UNAUTHENTICATED` as
authoritative for every module, this one included.*
