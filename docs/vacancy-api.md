# ATW Admin API — Vacancy Module

Reference for the admin frontend. Covers the Vacancy module in full: vacancy CRUD and the
`DRAFT → PUBLISHED` lifecycle action (a fail-closed cost/compliance gate), the per-vacancy cost preview
and status-history audit trail, the vacancy-type dynamic-field-config sub-resource, directly
assigning/removing a worker on a published vacancy, and the auto-refill signal queue that assignment
endings feed.

- **Base URL (local):** `http://localhost:8080`
- **API version:** every path below is under `/api/v1` (e.g. `/api/v1/admin/vacancies/{id}/publish`).
- **Live, interactive docs:** Swagger UI at `/swagger-ui.html`, OpenAPI JSON at `/v3/api-docs`. This module
  spans three Swagger tags: **Admin - Vacancies** (CRUD, publish, cost preview, status history, field
  config), **Admin - Vacancy Applications** (direct-assign, remove, list applications), and
  **Admin - Vacancy Refill Signals** (the read-only auto-refill queue).
- **Content type:** `application/json` for every request and response in this module (no file uploads here).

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
    "message": "Hourly-equivalent pay rate (62.50/hour, after excluding [BONUS, EL]) is below the minimum wage rate (68.00/hour) for this state and skill category.",
    "fieldErrors": null,
    "timestamp": "2026-12-05T10:15:00Z",
    "traceId": "0f8c...-correlation-id"
} }
```

`fieldErrors` is present only for a Bean Validation failure; otherwise it is omitted (`null`).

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
| `MALFORMED_REQUEST` | 400 | `GlobalExceptionHandler` | The JSON request body is missing entirely or isn't parseable — including a body that parses as JSON but contains an invalid value for a typed field (an unknown enum literal such as `"vacancyType": "WEEKLY"`, or a bad day-of-week name in `weekOffDays`). Jackson rejects these **before** Bean Validation ever runs, so they surface as this code, not `VALIDATION_ERROR` — see §5.1's Create/Update notes. |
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
| `vacancy.view` | View vacancies | `GET /`, `GET /{id}`, `GET /{id}/cost-preview`, `GET /{id}/status-history` |
| `vacancy.create` | Create a draft vacancy | `POST /` |
| `vacancy.edit` | Edit a vacancy | `PUT /{id}` |
| `vacancy.delete` | Delete a draft vacancy | `DELETE /{id}` |
| `vacancy.publish` | Publish a draft vacancy | `POST /{id}/publish` |
| `vacancy.manage_field_config` | Manage per-vacancy-type dynamic field visibility and defaults | `GET /type-field-config`, `PUT /type-field-config/{vacancyType}/{fieldKey}` |
| `vacancy_application.view` | View the workers assigned/applied to a vacancy | `GET /{vacancyId}/applications` |
| `vacancy_application.assign` | Directly assign a worker to a published vacancy | `POST /{vacancyId}/applications/assign` |
| `vacancy_application.remove` | Remove a worker from a vacancy (company/admin-initiated) | `POST /{vacancyId}/applications/remove` |
| `vacancy_refill.view` | View vacancies currently flagged as needing a replacement worker (auto-refill signal) | `GET /refill-signals` |

**Removed codes:** `vacancy.view_applicants` and `vacancy.assign_worker` (seeded by `V47`, never wired
to any endpoint, superseded by `vacancy_application.view`/`vacancy_application.assign` above) were
deleted by `V67__cleanup_unused_placeholders.sql`, so `GET /api/v1/admin/permissions` no longer lists
them. `vacancy.cancel` (also seeded by `V47`) stays — it is reserved for the vacancy cancellation flow,
which has no endpoint anywhere in this codebase yet (see §3.1).

---

## 3. Shared concepts — read this first

### 3.1 Vacancy lifecycle (`VacancyStatus`)

```
DRAFT -> PUBLISHED -> CANCELLED
                   -> COMPLETED
```

Only **`DRAFT -> PUBLISHED`** (§5.1 `POST /{id}/publish`) is actually implemented anywhere in this
codebase. `CANCELLED`/`COMPLETED` are real enum values and the field-locking rules below already assume
`PUBLISHED` is not necessarily final, but no transition method, service, or endpoint exists for either —
there is no cancel/complete action to call. A `DRAFT` vacancy that is abandoned is hard-deleted outright
(§5.1 `DELETE /{id}`); once `PUBLISHED`, a vacancy can currently never leave that state through any API in
this document.

### 3.2 Field-locking tiers — the single most important concept for building the edit screen

`PUT /{id}` (§5.1) is a **full replacement**, not a partial PATCH — the frontend must always submit every
field, even ones it doesn't intend to change. Which fields may actually *change* depends on the vacancy's
current state, re-checked fresh on every request (never against data the frontend might be holding
stale):

| Tier | Locks when | Fields |
|---|---|---|
| **Tier 1** | the instant `status` first becomes `PUBLISHED` — forever, regardless of anything else | `designationId`, `companyAddressId`, `vacancyType`, `shiftStartTime`, `shiftEndTime`, `lunchDurationMinutes`, `lunchPaid`, `foodProvided`, `weekOffDays` (compared as an order-independent set), `overtimeAllowed`, `overtimeRateMultiplier`, `overtimeMinimumHours`, `overtimeBase`, `payoutFrequency`, `bonusPercent`, `elAmount`, `transportSafetyConfirmed` |
| **Tier 2** | only once `PUBLISHED` **and** a worker has already joined (`firstApplicantAt` is set — see §3.4) | `startDate`, `trialPeriodDays`, `trialPeriodHours`, `trialPeriodPaid`, `autoRefillEnabled`, `minimumRating`, `nightAllowanceAmount` |
| **Directional, forever once `PUBLISHED`** (freely bidirectional while `DRAFT`) | — | `payRate` (increase-only), `headcountRequired` (increase-only, and never below `headcountFilled` **in any status**), `endDate` (extend-only, never moved earlier) |
| **Never editable via this endpoint** | — | `companyId` (no field for it at all — permanently fixed at creation) |

A submitted value **equal to the field's current persisted value always succeeds as a no-op** — only an
*actual* change to a locked field is rejected with `422 BUSINESS_RULE_VIOLATION`. `weekOffDays` is compared
as a set, so re-ordering the same days is a no-op, not a rejection.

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
  "status": "DRAFT",                 // DRAFT | PUBLISHED | CANCELLED | COMPLETED
  "headcountRequired": 5, "headcountFilled": 0,
  "payRate": 650.00,
  "startDate": "2026-12-01", "endDate": "2027-05-31",
  "shiftStartTime": "09:00:00", "shiftEndTime": "18:00:00",
  "lunchDurationMinutes": 30, "lunchPaid": false, "foodProvided": false,
  "weekOffDays": ["SUNDAY"],
  "overtimeAllowed": true, "overtimeRateMultiplier": 1.50, "overtimeMinimumHours": 8, "overtimeBase": "BASIC",
  "payoutFrequency": "WEEKLY",
  "bonusPercent": 8.33, "elAmount": 2500.00,
  "transportSafetyConfirmed": false,
  "trialPeriodDays": null, "trialPeriodHours": 40, "trialPeriodPaid": false,
  "autoRefillEnabled": true,
  "minimumRating": 3.5, "nightAllowanceAmount": null,
  "firstApplicantAt": null,          // stamped only by POST .../applications/assign, §5.2 — see §3.4
  "publishedAt": null,               // stamped only by POST /{id}/publish — null for a DRAFT vacancy
  "minimumWageRateSnapshot": null, "costPfPercentUsed": null, "costEsiPercentUsed": null,
  "costGratuityPercentUsed": null, "costBeforeFeePerWorkerSnapshot": null,
  "hourlyEquivalentWageBase": null,  // non-null ONLY on the Publish response itself — see §5.1
  "warnings": [],                   // non-empty ONLY on the Publish response itself — see §5.1
  "createdAt": "2026-11-20T06:00:00Z"
}
```

Every `cost*`/`minimumWageRateSnapshot` field, plus `publishedAt`, stays `null` until this vacancy is
published and is then **frozen forever** at the value computed at that moment — even if the underlying
payroll rates later change. `costBeforeFeePerWorkerSnapshot` is a **per-worker** figure (never
pre-multiplied by headcount, and excludes the platform fee/GST, which are resolved only at monthly
billing) — see `VacancyCostPreviewResponse` (§4.3) for the live, headcount-multiplied grand total.
`hourlyEquivalentWageBase`/`warnings` are transient and informational-only, populated **only** on the
response to `POST /{id}/publish` — every other endpoint that returns this same DTO always leaves them
`null`/`[]`.

### 4.3 `VacancyCostPreviewResponse`

```jsonc
{
  "vacancyId": "uuid", "headcountRequired": 5,
  "rate": 650.00, "bonus": 54.16, "el": 2500.00,
  "employerPf": 83.46, "employerEsi": 19.50, "gratuity": 31.26,
  "perWorkerSubtotal": 3338.38,
  "grandTotal": 16691.90
}
```

`perWorkerSubtotal` = `rate + bonus + el + employerPf + employerEsi + gratuity` for **one** worker.
`grandTotal` = `perWorkerSubtotal × headcountRequired`, always computed **live** from the vacancy's
*current* `headcountRequired` — never a stored, pre-multiplied figure (§5.1 explains exactly which
percentages are live vs. frozen depending on `DRAFT`/published status).

### 4.4 `VacancyStatusHistoryResponse`

```jsonc
{ "id": "uuid", "fromStatus": null, "toStatus": "DRAFT", "reason": null,
  "changedBy": { "id": "uuid", "name": "Rahul Prajapat", "userType": "ADMIN" },
  "changedAt": "2026-11-20T06:00:00Z" }
```

`fromStatus` is `null` only for the very first row (creation itself has no "from"). `reason` is **always
`null` today** — neither transition this module implements (creation's `null → DRAFT`, publish's
`DRAFT → PUBLISHED`) ever passes one.

### 4.5 `VacancyTypeFieldConfigResponse` / `UpdateVacancyTypeFieldConfigRequest`

```jsonc
// VacancyTypeFieldConfigResponse
{ "id": "uuid", "vacancyType": "SALARY", "fieldKey": "TRIAL_PERIOD", "visible": true, "defaultValue": null }

// UpdateVacancyTypeFieldConfigRequest — body of the PUT; the (vacancyType, fieldKey) pair itself is in the URL path
{ "visible": false, "defaultValue": "08:00" }
```

Purely descriptive of the vacancy create/edit **form** — whether a field should be shown, and what to
pre-fill when it's hidden. **Never enforced as a backend validation rule:** a hidden field's submitted
value on Create/Update is still accepted as-is.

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
`max-page-size=500` — not specific to this module. `GET /type-field-config` (§5.1) is the one exception: it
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
| `page`, `size`, `sort` | standard Spring `Pageable` | Default sort `createdAt,desc` when omitted. Allowed `sort` values: `vacancyCode`, `status`, `vacancyType`, `payRate`, `startDate`, `endDate`, `createdAt` — anything else is rejected (see errors). |

Every non-empty filter is **ANDed** with the others.

**Response:** `ApiResponse<PageResponse<VacancyResponse>>` (§4.2) — the identical DTO `GET /{id}`
(and create/update/publish) return; see §7.
**Status: 200 OK.**

| Code | HTTP | Why |
|---|---|---|
| `VALIDATION_ERROR` | 400 | An unsupported `sort` property name (the allowlist above is enforced server-side; the message names the allowed fields). |
| `VALIDATION_ERROR` | 400 | A `status`/`vacancyType` value that isn't a real enum constant, or `companyId`/a `designationId` entry that isn't a valid UUID — these are query *parameters*, so a type mismatch is a `MethodArgumentTypeMismatchException`, not a JSON body error. |

#### GET `/{id}`

**Permission:** `vacancy.view`

Path var `id`. **Response:** `ApiResponse<VacancyResponse>` (§4.2) — full detail, including the
cost/compliance snapshot (null until published, then frozen forever). `hourlyEquivalentWageBase`/
`warnings` are always `null`/`[]` here — only the Publish response itself populates them. **Status: 200
OK.**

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
| `payRate` | decimal | yes | `>= 0.01`, up to 8 integer + 2 fraction digits. Checked against the minimum-wage floor only at **Publish**, not here. |
| `startDate` | date | yes | — |
| `endDate` | date | yes | Must not be before `startDate` (class-level check). |
| `shiftStartTime` / `shiftEndTime` | time | yes | — |
| `lunchDurationMinutes` | int | yes | `@PositiveOrZero` (>= 0). |
| `lunchPaid` / `foodProvided` | boolean | yes | — |
| `weekOffDays` | `Set<DayOfWeek>` | no | Omit or send `[]` for none; defaults to empty. |
| `overtimeAllowed` | boolean | yes | — |
| `overtimeRateMultiplier` | decimal | no | `>= 0.0`, up to 3 integer + 2 fraction digits (e.g. `1.50`). |
| `overtimeMinimumHours` | int | no | `@PositiveOrZero`. |
| `overtimeBase` | enum | no | `BASIC` \| `GROSS`. |
| `payoutFrequency` | enum | no | `DAILY` \| `WEEKLY` \| `MONTHLY` (no `FORTNIGHTLY`). |
| `bonusPercent` | decimal | no | `>= 0.0`, up to 3 integer + 2 fraction digits. When set (zero counts as set), checked against the statutory minimum only at Publish. |
| `elAmount` | decimal | no | `>= 0.0`, up to 8 integer + 2 fraction digits. |
| `transportSafetyConfirmed` | boolean | yes | Must be `true` before publish if the shift overlaps the night window — Payroll Setting `NIGHT_SHIFT_WINDOW`, 22:00–06:00 from 01-Jan-2026 (checked at Publish, not here). |
| `trialPeriodDays` | int | no | `@PositiveOrZero`. Checked against a global cap **here** (see below) when `vacancyType=SALARY`. |
| `trialPeriodHours` | int | no | `@PositiveOrZero`. Checked against a global cap **here** when `vacancyType != SALARY`. |
| `trialPeriodPaid` | boolean | yes | — |
| `autoRefillEnabled` | boolean | yes | — |
| `minimumRating` | decimal | no | `0.0`–`9.9` (1 integer + 1 fraction digit). |
| `nightAllowanceAmount` | decimal | no | `>= 0.0`, up to 8 integer + 2 fraction digits. |

`vacancyCode` is **never** a request field — it is server-generated (`"VAC"` + a 7-digit zero-padded value
from a dedicated Postgres sequence) and returned in the response.

**Response:** `ApiResponse<VacancyResponse>` (§4.2) — the same shared DTO as list/get (see §7).
**Status: 200 OK.**

1. Created in status `DRAFT`; `headcountFilled` starts at `0`. Every field is freely re-editable later
   while it stays `DRAFT` — no lock tier applies yet (§3.2).
2. **Deliberately does not check** the minimum-wage floor, the bonus floor, or any statutory or Payroll
   Settings value here — those are Publish-only (§5.1 `POST /{id}/publish`), so an admin can start a draft
   before every value is configured.
3. Service-layer checks beyond the table above: `companyId` active, `companyAddressId` belongs to that
   company, `designationId` exists — each a plain `400 VALIDATION_ERROR` with a specific message, not a
   field-level Bean Validation error.
4. **Trial-period cap, new this session:** if `vacancyType=SALARY` and `trialPeriodDays` is supplied, it
   must be `<=` the globally-configured `TRIAL_MAX_DAYS_SALARY` Payroll Setting (as of today); if
   `vacancyType != SALARY` and `trialPeriodHours` is supplied, it must be `<=` `TRIAL_MAX_HOURS_OTHER`.
   Only **one** of the two is ever checked, selected purely by `vacancyType` — and each check is skipped
   entirely when its own field is `null`.
5. Writes an initial status-history row (`fromStatus: null → toStatus: "DRAFT"`, §4.4).

| Code | HTTP | Why |
|---|---|---|
| `VALIDATION_ERROR` | 400 | A Bean Validation failure from the table above (missing required field, non-positive amount, `endDate` before `startDate`, digit/scale/decimal-min violation) — comes back with `fieldErrors`. |
| `VALIDATION_ERROR` | 400 | `companyId` unknown or not currently `ACTIVE`; `companyAddressId` doesn't belong to `companyId`; `designationId` unknown. |
| `MALFORMED_REQUEST` | 400 | An unknown enum literal anywhere in the body (`vacancyType`, `overtimeBase`, `payoutFrequency`, or a `weekOffDays` entry that isn't a real day-of-week name) — Jackson rejects this while deserializing, before Bean Validation runs, so it is this code, not `VALIDATION_ERROR`. |
| `BUSINESS_RULE_VIOLATION` | 422 | `trialPeriodDays` exceeds `TRIAL_MAX_DAYS_SALARY` (`SALARY` only) or `trialPeriodHours` exceeds `TRIAL_MAX_HOURS_OTHER` (non-`SALARY` only). The message explains which cap and the exact limit. |
| `PAYROLL_RATE_NOT_CONFIGURED` | 500 | The relevant trial-cap Payroll Setting (`TRIAL_MAX_DAYS_SALARY`/`TRIAL_MAX_HOURS_OTHER`) has **no configured value at all** for today. **Important:** this is reachable from Create (and Update), not only Publish, the moment the matching trial field is supplied — a genuine configuration gap on ATW's own side, not something the caller's input could have avoided. |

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
3. The trial-period cap check (item 4 under Create, above) **also re-runs here**, using the *submitted*
   (not persisted) `vacancyType`/`trialPeriodDays`/`trialPeriodHours`, and runs **before** the Tier 1/Tier
   2 checks. Concrete consequence: even resubmitting an *unchanged* trial value can now be rejected with
   `422` if the global cap has been tightened since this vacancy was created or last updated.
4. A genuine `endDate` **extension** (only reachable once Tier 1 is locked, since any decrease is already
   rejected) additionally walks every worker currently and actively assigned to this vacancy (§3.3): for
   each one, if they hold another currently-active assignment elsewhere whose own window overlaps the
   newly-added date range (the day after the *old* `endDate` through the *new* one), **that worker's
   assignment on *this* vacancy is ended immediately**, reason `EXTENSION_CONFLICT` (cross-reference §5.3
   — this may also raise a refill signal). This models "a worker whose extended days overlap another
   booking keeps his old end date" as an immediate ending, since this codebase has no concept of a
   future-dated/scheduled assignment ending.
5. **Does not** re-validate that a changed `designationId`/`companyAddressId` pair (only possible while
   `DRAFT`) still belong together — relies on a composite database foreign key to make a mismatched pair
   structurally impossible. A violation here is not a clean `400` (see errors below).

| Code | HTTP | Why |
|---|---|---|
| `VALIDATION_ERROR` | 400 | Bean Validation failures, as Create. |
| `MALFORMED_REQUEST` | 400 | An unknown enum literal in the body, as Create. |
| `RESOURCE_NOT_FOUND` | 404 | Unknown vacancy id. |
| `BUSINESS_RULE_VIOLATION` | 422 | An actual change to any Tier 1/Tier 2 field (§3.2); `payRate` decreased, `headcountRequired` decreased (or set below `headcountFilled`, in any status), or `endDate` moved earlier, once published; trial-period cap exceeded (see Create). |
| `PAYROLL_RATE_NOT_CONFIGURED` | 500 | Same trial-cap rate-missing condition as Create. |
| `CONFLICT` | 409 | **Plausible but not runtime-verified in this review:** changing `designationId`/`companyAddressId` to a mismatched pair while `DRAFT` would violate the composite database foreign key; `GlobalExceptionHandler` maps any such `DataIntegrityViolationException` to `409`, but this exact path wasn't exercised against a live database for this document (see §8, Open Question 4). |

#### POST `/{id}/publish`

**Permission:** `vacancy.publish`

No request body. The single implemented lifecycle transition: `DRAFT → PUBLISHED`. A **fail-closed gate**
— every check below runs in this exact order, and the first one that fails rejects immediately; nothing
is ever silently skipped or defaulted just because a rate happens to be missing.

**Response:** `ApiResponse<VacancyResponse>` (§4.2) — the **only** call in this entire module that
populates `hourlyEquivalentWageBase` and `warnings`. **Status: 200 OK.**

1. Must currently be `DRAFT`, else `422`.
2. Resolves this vacancy's minimum-wage rate from the designation's skill category and the company
   address's state. A designation with no skill category assigned, an unresolvable state, or no matching
   minimum-wage row at all → `422` (a missing *business* rate, deliberately not the `500` used below for a
   missing *payroll* rate).
3. **Minimum-wage check, for all four `vacancyType` values.** Converts `payRate` to its hourly equivalent
   (the formula differs per `vacancyType` — see §6), subtracts the hourly-equivalent contribution of
   whichever pay components are currently flagged as excluded from the wage-base test (today, only
   `bonusPercent`/`elAmount` are actually wired; the flags are a legacy list, fixed since payroll redesign
   step 1b deleted its admin API), and compares the result to the minimum wage's own hourly
   equivalent. **Hard-blocks** `SALARY`/`DAILY`/`HOURLY` with `422` if below. **Never hard-blocks**
   `PIECE_RATE` — a per-piece rate has no principled time basis to convert cleanly — the figure is still
   computed and returned only as the informational `hourlyEquivalentWageBase`.
4. If `bonusPercent` is set at all (zero counts as set), it must be `>=` the current statutory minimum
   bonus rate, else `422`. Skipped entirely if `bonusPercent` is unset.
5. If the shift overlaps the night window **at all** (any partial overlap counts) — Payroll Setting
   `NIGHT_SHIFT_WINDOW` as of today, 22:00–06:00 from 01-Jan-2026, no longer hardcoded —
   `transportSafetyConfirmed` must already be `true`, else `422`.
6. Resolves employer PF/ESIC/gratuity percentages from the Statutory screen (version in force today) — each
   individually **zero**, and never even looked up, when this vacancy's designation has that statutory
   category switched Off today (designation switches, `docs/payroll-api.md` §6.11). A statutory row or
   category Inactive today also counts as zero.
   Computes the full per-worker cost breakdown.
7. **Gross-pay cap — `SALARY`/`DAILY` only** (never `HOURLY`/`PIECE_RATE`, regardless of pay rate — the
   designation's cap and the enforcement setting aren't even resolved for those two): `payRate + bonus +
   el` converted to its daily equivalent is compared against the designation's configured daily cap. If
   set and exceeded: the admin-configured enforcement setting decides the outcome — `WARN` (the current
   platform default) allows publishing with a message appended to `warnings`; `BLOCK` rejects with `422`.
8. On success: stamps `status=PUBLISHED`, `publishedAt=now`, and every `cost*`/`minimumWageRateSnapshot`
   field from exactly what was just computed — **frozen forever**, never recomputed later even if the
   underlying rates change (§4.2). Writes a status-history row (`DRAFT → PUBLISHED`, §4.4).

| Code | HTTP | Why |
|---|---|---|
| `RESOURCE_NOT_FOUND` | 404 | Unknown vacancy id. |
| `BUSINESS_RULE_VIOLATION` | 422 | Not currently `DRAFT`; no resolvable state/minimum-wage row for this designation+address; below minimum wage (`SALARY`/`DAILY`/`HOURLY` only); `bonusPercent` set but below the statutory minimum; a night shift without `transportSafetyConfirmed`; gross-pay cap exceeded under `BLOCK` enforcement. Each message explains which specific figure and threshold were compared. |
| `PAYROLL_RATE_NOT_CONFIGURED` | 500 | Any of the numeric payroll rates/settings this gate reads is genuinely unconfigured for today (the month-days/hours settings, the night shift window, the wage-base-exclusion list, the statutory minimum bonus when `bonusPercent` is set, no statutory version in force today for EPF/ESIC/Gratuity when its designation switch is On, or the gross-pay-cap enforcement setting when the cap is set and exceeded). This represents a configuration gap on ATW's own side — the frontend should surface this differently from a `422` (the caller's input didn't cause it, and retrying with different input won't fix it; an admin must configure the missing value first). |

#### GET `/{id}/cost-preview`

**Permission:** `vacancy.view`

Path `id` only. **Response:** `ApiResponse<VacancyCostPreviewResponse>` (§4.3) — its own dedicated DTO;
there is no "list of cost previews" to compare it against (§7). **Status: 200 OK.**

1. Same per-worker formula as the Publish-time snapshot, plus `grandTotal = perWorkerSubtotal ×` this
   vacancy's **current** `headcountRequired` — always computed live, never a stored pre-multiplied figure,
   so a headcount increase after publish is always reflected.
2. **`DRAFT` vacancy:** PF/ESI/gratuity percentages are freshly resolved from today's rates, gated by the
   designation's *current* statutory switches — exactly what Publish would compute right now.
3. **Published vacancy:** reuses the percentages `POST /{id}/publish` already froze — **never**
   re-resolved, so this preview never silently drifts an already-published vacancy's compliance snapshot.
4. Either way, uses this vacancy's **current** `payRate`/`bonusPercent`/`elAmount` — `payRate` specifically
   can have increased since publish (it's directional-only, not Tier-1-locked), so a since-increased rate
   is always reflected here even though the percentages stay frozen.

| Code | HTTP | Why |
|---|---|---|
| `RESOURCE_NOT_FOUND` | 404 | Unknown vacancy id. |
| `PAYROLL_RATE_NOT_CONFIGURED` | 500 | The month-days/hours constants or the PF wage ceiling are missing, or — `DRAFT` path only — any designation-gated PF/ESIC/gratuity rate is missing while its switch is on. |

#### GET `/{id}/status-history`

**Permission:** `vacancy.view`

Path `id` + a plain `Pageable` (`page`/`size`/`sort`; no default sort annotation on this endpoint — see
below). **Response:** `ApiResponse<PageResponse<VacancyStatusHistoryResponse>>` (§4.4) — this **is** the
list; there's no single-row GET to compare it against (§7). **Status: 200 OK.**

1. Immutable audit trail, newest first.
2. At most **2 rows per vacancy today** (`null → DRAFT` at creation, `DRAFT → PUBLISHED` at publish) —
   `CANCELLED`/`COMPLETED` have no implemented transition anywhere (§3.1), so no further rows are possible
   yet.
3. **Unverified asymmetry, flagged rather than guessed:** unlike `GET /` (list), this endpoint's incoming
   `sort` parameter is **not** checked against an allowlist. An unknown `sort` property name here was not
   exercised against a live database for this document — see §8, Open Question 2, before assuming it fails
   as cleanly as `GET /`'s does.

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

#### GET `/type-field-config`

**Permission:** `vacancy.manage_field_config`

No parameters. **Response:** `ApiResponse<List<VacancyTypeFieldConfigResponse>>` (§4.5) — a **plain
`List`, not a `PageResponse`** (the one unpaginated list endpoint in this module). **Status: 200 OK.**

1. Returns **all 32 rows** (4 `VacancyType` values × 8 `VacancyTypeFieldKey` values), ordered by
   `vacancyType` then `fieldKey` — effectively already grouped by type. See §8, Open Question 1: the
   service class's own code comment still says "28 rows" / "7 keys per type", which is stale — the real,
   current count (confirmed against both the live enum and the migrations) is 32, after a later migration
   added an 8th field key (`LUNCH_TERMS`) for all four types.
2. Unpaginated by design — this table can never grow past 32 rows (no create/delete endpoint exists for
   it anywhere).
3. Purely descriptive of the create/edit **form** — never enforced as a backend validation rule (§4.5).

No endpoint-specific error cases exist for this one beyond the centrally-produced set in §1.

#### PUT `/type-field-config/{vacancyType}/{fieldKey}`

**Permission:** `vacancy.manage_field_config`

Path `vacancyType` + `fieldKey` (both enums, in the URL) + body `UpdateVacancyTypeFieldConfigRequest`
(§4.5): `visible` (boolean, required), `defaultValue` (string, optional, max 255 chars).

**Response:** `ApiResponse<VacancyTypeFieldConfigResponse>` (§4.5) — same shared shape as the list
endpoint's rows (§7). **Status: 200 OK.**

1. Every `(vacancyType, fieldKey)` pair always has exactly one existing row (all 32 are seeded upfront) —
   this is always an **in-place update** of `visible`/`defaultValue`, never a true insert, despite being
   called "upsert" internally.
2. Returns `404` only in the should-never-happen case the pair is somehow missing, rather than silently
   creating an unexpected 33rd row.

| Code | HTTP | Why |
|---|---|---|
| `RESOURCE_NOT_FOUND` | 404 | The should-never-happen missing `(vacancyType, fieldKey)` row. |
| `VALIDATION_ERROR` | 400 | `defaultValue` over 255 characters (Bean Validation), or `vacancyType`/`fieldKey` isn't a real enum literal — these are **path** segments, so this is a type-mismatch `400`, not `MALFORMED_REQUEST`. |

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
   must not already be actively assigned to this same vacancy (§3.3).
2. On success: increments `headcountFilled`, and — **only the first time** this vacancy ever gets an
   accepted application — stamps `firstApplicantAt` (unlocks Tier 2 field locks, §3.2/§3.4).
3. Also **unconditionally closes** any currently-`OPEN` auto-refill signal for this vacancy (§5.3) — a
   placement always counts as "the slot was refilled", regardless of whether it was this vacancy's last
   open slot. A no-op if no signal is currently `OPEN`.
4. Runs under one pessimistic lock on the **parent vacancy row**, held for the whole transaction — this,
   not the headcount check alone, is what prevents a vacancy from ever being overfilled by two concurrent
   assigns racing each other.

| Code | HTTP | Why |
|---|---|---|
| `RESOURCE_NOT_FOUND` | 404 | Unknown `vacancyId`. |
| `BUSINESS_RULE_VIOLATION` | 422 | Vacancy isn't currently `PUBLISHED`; no open slot (`headcountFilled` already equals `headcountRequired`); the worker is already actively assigned to this same vacancy. |
| `VALIDATION_ERROR` | 400 | `workerId` doesn't exist, is soft-deleted, or isn't currently `ACTIVE` ("Unknown or inactive worker."), or is missing/null from the body (Bean Validation). |
| `MALFORMED_REQUEST` | 400 | Body missing or unparseable JSON. |

#### POST `/{vacancyId}/applications/remove`

**Permission:** `vacancy_application.remove`

Path `vacancyId` + body `RemoveWorkerRequest` (§4.7): `workerId` (UUID, required), `removalReason`
(`PERFORMANCE`\|`MISCONDUCT`\|`ROLE_ENDED`\|`OTHER`, conditionally required — see below), `exitRating`
(integer 1–5, conditionally required), `companyCaused` (boolean, defaults `false` if omitted).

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

| Code | HTTP | Why |
|---|---|---|
| `RESOURCE_NOT_FOUND` | 404 | Unknown `vacancyId`. |
| `BUSINESS_RULE_VIOLATION` | 422 | The worker has no currently-active assignment on this vacancy. |
| `VALIDATION_ERROR` | 400 | `removalReason` missing while `companyCaused=false`; `exitRating` missing while `companyCaused=false`; `exitRating` outside 1–5 (Bean Validation); `workerId` missing. |
| `MALFORMED_REQUEST` | 400 | Body missing or unparseable JSON, or `removalReason` is an unknown enum literal. |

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
6. **Confirmed gap, not a silent omission:** no scheduled sweep exists to auto-close a stale `OPEN` signal
   once a vacancy's `endDate` later drifts to within the minimum-days window without ever being refilled —
   flagged directly in the owning migration's own column comment (see §8, Open Question 9).
7. This endpoint (and this whole sub-module) **never** searches for, contacts, or notifies a candidate
   replacement worker — see §3.5.

| Code | HTTP | Why |
|---|---|---|
| `VALIDATION_ERROR` | 400 | `companyId` query param present but not a valid UUID. |

---

## 6. Enum & state-machine reference

| Enum | Values | Where it's used |
|---|---|---|
| `VacancyStatus` | `DRAFT`, `PUBLISHED`, `CANCELLED`, `COMPLETED` | `status`. Only `DRAFT → PUBLISHED` is implemented anywhere (§3.1); the other two have no transition method or endpoint at all. |
| `VacancyType` | `SALARY`, `DAILY`, `HOURLY`, `PIECE_RATE` | `vacancyType`. Drives the hourly-equivalent formula at Publish (§5.1): `SALARY` divides by both the configured month-days and daily-hours constants; `DAILY` divides by the hours constant only; `HOURLY`/`PIECE_RATE` are unchanged. Also gates the gross-pay-cap check (`SALARY`/`DAILY` only). Tier 1 locked once published. |
| `PayoutFrequency` | `DAILY`, `WEEKLY`, `MONTHLY` | `payoutFrequency`. Deliberately no `FORTNIGHTLY`. Tier 1 locked once published. |
| `WageBase` | `BASIC`, `GROSS` | `overtimeBase` — which figure the overtime-minimum-hours threshold is calculated against. Only meaningful when `overtimeAllowed=true`. Tier 1 locked. |
| `VacancyTypeFieldKey` | `OVERTIME_TERMS`, `BONUS_PERCENT`, `EL_AMOUNT`, `PAYOUT_FREQUENCY`, `NIGHT_ALLOWANCE`, `TRIAL_PERIOD`, `WEEK_OFF_DAYS`, `LUNCH_TERMS` | `fieldKey` on `GET/PUT .../type-field-config`. 8 values × 4 `VacancyType` = 32 rows (§5.1; see §8, Open Question 1 for a stale "28 rows" code comment elsewhere in this module). |
| `VacancyApplicationStatus` | `PENDING`, `ACCEPTED`, `REJECTED`, `WITHDRAWN` | `status` on `VacancyApplicationResponse`. Only `ACCEPTED` is ever written by any endpoint in this document — see §3.6. |
| `ApplicationSource` | `WORKER_APPLIED`, `ADMIN_ASSIGNED` | `source`. Only `ADMIN_ASSIGNED` is ever produced by any endpoint here. |
| `AssignmentEndedReason` | `AUTO_EXIT_ABSENCE`, `DAY1_NO_SHOW`, `COMPANY_REMOVAL`, `VACANCY_ENDED`, `VACANCY_CANCELLED`, `EXTENSION_CONFLICT` | `assignmentEndedReason` / refill signal `triggeredReason`. Of the six, this document's own endpoints write exactly two: `COMPANY_REMOVAL` (§5.2 remove) and `EXTENSION_CONFLICT` (§5.1 `PUT /{id}`, end-date extension). `AUTO_EXIT_ABSENCE`/`DAY1_NO_SHOW` are written by the attendance module (out of scope here). `VACANCY_ENDED`/`VACANCY_CANCELLED` have no writer anywhere yet. |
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
  fields are populated (`hourlyEquivalentWageBase`/`warnings` only on the Publish response; every `cost*`
  field only once published).
- **`VacancyApplicationResponse` (§4.6) is shared across *three* endpoints**: `POST .../applications/assign`,
  `POST .../applications/remove`, and `GET .../applications` — the same reasoning (worker/admin names are
  cheap to batch-resolve).
- **`VacancyTypeFieldConfigResponse` (§4.5) is shared** between `GET /type-field-config` (the list) and
  `PUT /type-field-config/{vacancyType}/{fieldKey}` (the single-row update's response).
- **`VacancyCostPreviewResponse` (§4.3) and `VacancyStatusHistoryResponse` (§4.4) are each a dedicated,
  single-purpose DTO**, not a list-vs-view split of anything — neither has a sibling single-GET/list
  endpoint of the same resource to share with in the first place (`GET /{id}/status-history` *is* the
  list; `GET /{id}/cost-preview` has no plural form at all).
- **`VacancyRefillSignalResponse` (§4.8)** is likewise a dedicated DTO for the one endpoint that returns it
  — there is no single-signal GET anywhere.

---

## 8. Open Questions for the Backend Team

1. **Stale code comment, confirmed by direct reading, not a functional bug.** `VacancyTypeFieldConfigService`'s
   own class/method Javadoc still says "always exactly 28 rows" / "every type's 7 rows sort together". The
   real, current count — confirmed independently from `VacancyTypeFieldKey`'s 8 live enum constants, the
   controller's own Javadoc ("All 32 rows"), and the migrations (`V45` seeded 7 keys × 4 types = 28;
   `V51__vacancy_payroll_alignment.sql` later added the 8th key, `LUNCH_TERMS`, for all 4 types = 32) — is
   **32**. `list()` has no hardcoded row count, so nothing is actually broken; worth a quick doc fix in that
   service class.
2. **`GET /{id}/status-history`'s `sort` parameter is not run through the same allowlist `GET /` uses**
   (confirmed by reading both service methods side by side). Whether an unknown `sort` property here fails
   cleanly with `400` or falls through to the generic `500 INTERNAL_ERROR` catch-all was not exercised
   against a live database for this document — flagging rather than guessing.
3. **No cross-field validation (DTO or service) requires `overtimeRateMultiplier`/`overtimeMinimumHours`/
   `overtimeBase` to be non-null when `overtimeAllowed=true`** — confirmed absent by reading both
   `CreateVacancyRequest`/`UpdateVacancyRequest` and the full `VacancyService` end to end (the only
   class-level `@AssertTrue` anywhere on either DTO is the `endDate >= startDate` check). Unclear whether
   this is deliberately left to the frontend form (§4.5's field-config sub-resource already drives which
   fields the form shows) or a genuine gap.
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
   catalog (`GET /api/v1/admin/permissions`) no longer lists them. `vacancy.cancel` stays — reserved for the
   not-yet-built cancellation flow (§3.1).
9. **Confirmed, deliberately deferred gap:** no scheduled sweep exists to auto-close a stale `OPEN` refill
   signal once a vacancy's `endDate` later drifts to within the minimum-days window without ever being
   refilled (§5.3) — documented directly in the owning migration's own column comment, not a silent
   omission.
10. **`CompanyRef.companyCode` (§4.1) is always `null` on every response in this document this phase** —
    the underlying view only batch-resolves the company's display name, not its code. A known, flagged
    limitation in the code itself, not a bug.
11. **`GET /{vacancyId}/applications` has no explicit default sort** — no `@PageableDefault` on the
    endpoint, and the repository query behind it has no baked-in `ORDER BY` either. Row order is
    unspecified unless the caller passes an explicit `sort` query param.

---

*Cross-doc note: this document's error-code table (§1) states `UNAUTHENTICATED` as the code for a
missing/invalid bearer token, matching `GlobalExceptionHandler`'s actual implementation exactly (confirmed
by reading it directly). `docs/admin-auth-api.md`'s own example response uses `UNAUTHORIZED` for the same
case — that is the older document's wording, not a second valid code; treat `UNAUTHENTICATED` as
authoritative for every module, this one included.*
