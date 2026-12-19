# ATW Admin API — Payroll

Reference for the admin frontend. Covers the Payroll module: the per-credit computation engine, worker
deductions, the anomaly worklist, two-step month close, the four Sec 9.4 reports, the statutory
configuration screens (payroll rates, payroll settings, pay components + their statutory mappings), and the
first screen of the payroll redesign, Payroll Setup → Statutory Components (§6.9).

- **Base URL (local):** `http://localhost:8080`
- **API version:** every path below is under `/api/v1` (e.g. `/api/v1/admin/payroll/credits`).
- **Live, interactive docs:** Swagger UI at `/swagger-ui.html`, OpenAPI JSON at `/v3/api-docs`
- **Content type:** `application/json` for all requests/responses
- **Admin-console only:** there is currently **no worker-facing or company-facing portal auth** anywhere in
  this codebase. Every endpoint below is reachable only by an authenticated admin — never directly by a
  worker or a company user. If a future worker/company portal needs any of this data, it will go through a
  new, separately-designed read surface, not these endpoints.

> ## NEVER recompute a payroll amount on the frontend
>
> Every monetary field in every response below (`grossEarning`, `basic`, `hra`, `conveyance`, `bonus`, `el`,
> `employeePf`, `employeeEsic`, `employerPfTotal`, `employerEsic`, `gratuity`, `netAmount`, every `totalXxx`
> field on a report row, every deduction `amount`, every `rateValue`) **must be rendered exactly as the
> backend returns it** — never added, subtracted, re-split, re-rounded, or re-derived in JavaScript. The
> backend's rounding rules are deliberately inconsistent across endpoints (see §3 below): a credit row is
> 6-decimal-place raw arithmetic, a report total is independently CEILING-rounded to 2dp, and the two will
> not always cross-foot to the paisa. That is accepted, documented backend behavior, not a bug for the
> frontend to "fix" by recalculating. Treat every number here as a read-only fact from the one financial
> source of truth.

---

## 1. Response envelope

Every response uses the same wrapper used across this backend. On success, `error` is omitted; on failure,
`data` is omitted.

```jsonc
// success
{ "success": true, "data": { /* ... */ } }

// failure
{ "success": false, "error": {
    "code": "VALIDATION_ERROR",
    "message": "Request validation failed",
    "fieldErrors": [ { "field": "amount", "message": "must be greater than or equal to 0.01" } ],
    "timestamp": "2026-12-05T04:30:00Z",
    "traceId": "0f8c...-correlation-id"
} }
```

`fieldErrors` is present for a Bean Validation failure, and for a `BUSINESS_RULE_VIOLATION` that reports
several rule problems at once (the Statutory screen, §6.9: one entry per problem, `field` being a request path
such as `rows[2].ratePercent`); otherwise it is omitted (`null`).

### Centrally-produced error codes

These are produced by `GlobalExceptionHandler` or by a security filter **before any payroll controller
method runs** — they are not specific to this module, but are listed here with their HTTP status because
almost every endpoint below can realistically surface them:

| Code | HTTP | Produced by | When |
|---|---|---|---|
| `VALIDATION_ERROR` | 400 | `GlobalExceptionHandler` | A `@Valid` body fails Bean Validation, **or** a path/query value doesn't fit its target type (bad UUID, bad enum token, bad date, unsupported `sort` field) |
| `MALFORMED_REQUEST` | 400 | `GlobalExceptionHandler` | Request body is missing or isn't valid JSON (`POST`/body endpoints only) |
| `UNAUTHENTICATED` | 401 | Spring Security | No/invalid/expired bearer token |
| `SESSION_REVOKED` | 401 | `AdminSessionPolicyFilter` | The token's baked-in security version no longer matches the admin's current one (password changed/reset elsewhere), or the admin is no longer `ACTIVE` |
| `ACCESS_DENIED` | 403 | `GlobalExceptionHandler` | Authenticated, but missing the specific permission code this endpoint requires, and not a super-admin |
| `MUST_CHANGE_PASSWORD` | 403 | `AdminSessionPolicyFilter` | The token is flagged `must_change_password`, and this path isn't the change-password/`account/me` exemption |
| `RESOURCE_NOT_FOUND` | 404 | `GlobalExceptionHandler` | A business entity (credit, deduction, anomaly, rate, setting, pay component, mapping, company, month-close row) doesn't exist |
| `NOT_FOUND` | 404 | `GlobalExceptionHandler` | No controller mapping for this URL at all (typo'd path) — distinct from `RESOURCE_NOT_FOUND` |
| `METHOD_NOT_ALLOWED` | 405 | `GlobalExceptionHandler` | Wrong HTTP verb for an otherwise-real path |
| `CONFLICT` | 409 | `GlobalExceptionHandler` | A uniqueness rule was violated — either caught explicitly in Java (`ConflictException`) or only at the database (`DataIntegrityViolationException`/`ObjectOptimisticLockingFailureException`) |
| `UNSUPPORTED_MEDIA_TYPE` | 415 | `GlobalExceptionHandler` | Wrong `Content-Type` on a body-carrying request |
| `BUSINESS_RULE_VIOLATION` | 422 | `GlobalExceptionHandler` | Input is syntactically valid but violates a business rule (`BusinessRuleException`) |
| `INTERNAL_ERROR` | 500 | `GlobalExceptionHandler` | Generic catch-all — includes two **deliberate** cases documented per-endpoint below (a month-close state-machine guard, and a missing-not-malformed required query parameter) |

`RATE_LIMITED` (429) exists in this codebase but is **not reachable on any endpoint in this document** — the
rate limiter (`AuthRateLimitFilter`) only ever runs against the paths listed in `AdminAuthPaths.RATE_LIMITED`
(login, verify-otp, resend-otp, forgot-password, reset-password, accept-invite). Every
endpoint in this document requires a bearer token and is never on that path list.

The per-endpoint tables below list only the error codes that are realistically reachable for that specific
endpoint, on top of the always-possible `UNAUTHENTICATED` / `SESSION_REVOKED` / `MUST_CHANGE_PASSWORD` /
`ACCESS_DENIED` / `METHOD_NOT_ALLOWED` / `INTERNAL_ERROR` set above (not repeated in every table).

---

## 2. Auth model (read this first)

- Every endpoint below requires **`Authorization: Bearer <accessToken>`** — a short-lived (~15 min) access
  token obtained via password + email-OTP 2FA login (see `docs/admin-auth-api.md`).
- Every endpoint also requires one specific **permission code**, in `module.action` format (e.g.
  `payroll.view_credits`), checked server-side via `@PreAuthorize("@authz.has('...')")`.
- A **super-admin** (the caller's JWT authorities contain the literal granted-authority string
  `SUPER_ADMIN`) bypasses every permission check on every endpoint in this document — confirmed directly in
  `shared/security/PermissionChecker.java`. That class checks only the literal string `SUPER_ADMIN`; there is
  no `"*"` wildcard check anywhere in it (see Open Questions).
- None of this module's 21 permission codes (see §8's catalog table) are auto-granted to any role by their
  migrations — every one must be explicitly assigned to a staff role via the Roles screen before a
  non-super-admin can use it.
- **Exception — Super Admin only:** every statutory change (§6.9: create a category, preview, change from a
  date, cancel) is checked with `@authz.isSuperAdmin()`. No permission code grants it; `payroll.setup_view`
  only allows reading.
- `AdminSessionPolicyFilter` runs on every one of these paths (none of them start with `/admin/auth/`) and
  can reject a request before any payroll controller code runs at all — see `SESSION_REVOKED` and
  `MUST_CHANGE_PASSWORD` above.

**No row-level/company-level scoping exists anywhere in this module.** An admin holding only
`payroll.view_credits` can read any company's or any worker's credits; an admin holding only
`payroll.view_reports` can pull any company's salary sheet or any worker's payslip; `payroll.close_month`
lets an admin close any company's month. There is no concept of "this admin may only see their own assigned
companies" in this module today — flagged again in Open Questions.

---

## 3. Money, precision & rounding — read before building any report screen

This codebase's usual money column is `NUMERIC(10,2)` (2 decimal places). The payroll-credit engine
deliberately departs from that in several places, confirmed directly in the entity/migration source:

| Data | Column precision | Rounding | Why |
|---|---|---|---|
| `PayrollCreditResponse` — every money field (`grossEarning`, `basic`, `hra`, `conveyance`, `bonus`, `el`, `employeePf`, `employeeEsic`, `employerPfTotal`, `employerEsic`, `gratuity`, `totalDeductionsApplied`, `netAmount`) | `NUMERIC(14,6)` — 6dp | `HALF_UP` at every intermediate step; **never** collapsed to 2dp per credit | Sec 9.1: "Daily figures are kept to the paisa and rounded once at month end, per worker, upward." Collapsing per-credit would reintroduce drift the spec forbids. |
| `PayslipResponse.lineItems[]` (= `PayrollCreditResponse`) and every `EarningCalendarRowResponse` row | Same 6dp, unrounded | Same as above | A single day is never "month end" — confirmed by a dedicated unit test asserting 6dp precision survives into both. |
| `PayslipResponse` top-level `totalXxx` fields, every `SalarySheetRowResponse.totalXxx`, every `EcrEsicRowResponse.totalXxx` | 2dp | **`CEILING`**, never `HALF_UP` — applied **independently to each field** | Sec 9.1: "...rounded once at month end, per worker, **upward**." `CEILING` rounds a negative net (e.g. `-10.004`) to `-10.00` (less negative — still "upward"), the same direction as the ordinary positive case. |
| `DeductionResponse.amount` | `NUMERIC(10,2)` — this codebase's ordinary 2dp money convention | Admin-entered directly, not computed | A deduction is a flat, admin-entered rupee figure, not a derived payroll output. |
| `PayrollRateResponse.rateValue` | `NUMERIC(14,4)` — 4dp, **not** 2dp | Admin-entered directly | One column serves percentages (e.g. `3.6700`), rupee amounts (e.g. `15000.0000`), and plain counts (e.g. `26.0000`) — see §7. |

Because each report total is rounded **independently**, they will not always cross-foot exactly — e.g.
`totalGrossEarning − totalDeductions − totalEmployeePf − totalEmployeeEsic` can differ from the separately-
rounded `totalNet` by a paisa or two. This is accepted practice in real payroll systems and is not
reconciled further by this backend — do not "fix" it in the UI by recomputing one field from the others.

---

## 4. The payroll credit lifecycle — `PayrollCreditStatus`

Every `PayrollCreditResponse.status` value is one of five states. This status underlies almost every other
endpoint in this document (it decides what a credit list shows, what a report sums, and what the PF cap and
month-close actions touch), so it is worth understanding fully before reading the endpoint tables below.

```
                 ┌────────────────────────────────────────────┐
                 │   construction (PayrollCreditService)       │
                 └───────────────┬──────────────────┬─────────┘
                                 │                  │
                     unpaid trial, outcome      otherwise
                     not yet known              │
                                 ▼                  ▼
                              HELD ────────────► OPEN ─────────► EARNINGS_CLOSED ─────► PENDING_WALLET_CREDIT
                                 │          release()                      closeEarnings()         closeFully()
                                 │          (trial passed)
                                 ▼
                            FORFEITED
                       (assignment ended
                        before trial passed)
```

| Status | Meaning | Entered from | Advanced by |
|---|---|---|---|
| **`HELD`** | Computed and saved with its real, final amount, but **not yet payable**. Only ever applies to a credit that belongs to an **unpaid** trial window (`Vacancy.trialPeriodPaid == false`) whose pass/fail outcome is not yet known. | Set at construction, before the first save, whenever `!trialPeriodPaid && !trialPassed` at computation time — applied uniformly to every credit type a day produces (`DAY`/`WEEK_OFF_WORK`/`TRIAL`/`OVERTIME`), never to just one. | `release()` → `OPEN`, or `forfeit()` → `FORFEITED` |
| **`OPEN`** | Just computed (paid-trial or passed-trial credits start here directly), or just released from `HELD`. This credit's company+month is still open. | Construction default, or `release()` from `HELD` | `markEarningsClosed()` → `EARNINGS_CLOSED`, or `markFullyClosed()` → `PENDING_WALLET_CREDIT` directly |
| **`EARNINGS_CLOSED`** | This credit's company+month reached the Sec 9.2 **first** close ("earnings close" — salary workers' approved pending earnings become withdrawable). Stamped with `payrollMonthCloseId`. | `markEarningsClosed()`, called in bulk by `POST .../month-close/.../close-earnings` for every then-`OPEN` credit in that company+month | `markFullyClosed()` → `PENDING_WALLET_CREDIT` |
| **`PENDING_WALLET_CREDIT`** | This credit's company+month reached the Sec 9.2 **second** close ("full close" / billing). Named for what *should* happen next — no wallet module exists yet in this codebase to actually move money, so this is the credit's **final, stable state for now**. | `markFullyClosed()`, called in bulk by `POST .../month-close/.../close-fully` for every credit **not already** `PENDING_WALLET_CREDIT` (i.e. both still-`OPEN` and `EARNINGS_CLOSED`) | Terminal — nothing in this codebase advances it further |
| **`FORFEITED`** | This credit's unpaid trial **failed** (the assignment ended before the trial passed). The worker never receives this amount. Kept only for audit/traceability. | `forfeit()` | Terminal |

**Where this matters elsewhere in this document:**
- `GET /payroll/credits` and `GET /payroll/credits/{id}` return every status unfiltered unless you pass the
  `statuses` query filter yourself — including `HELD` and `FORFEITED` rows.
- `PayrollCreditRepository#sumEmployeePf` (the running monthly employee-PF cap, §6.1) **excludes** `HELD` and
  `FORFEITED` credits — nothing has actually been deducted from anyone for either.
- `POST .../close-earnings` only ever touches `OPEN` credits; `POST .../close-fully` only ever touches
  `OPEN`+`EARNINGS_CLOSED` credits. **`HELD` credits are silently skipped by both** — a month can be fully
  closed while credits for that same company+month are still sitting `HELD`, pending a trial outcome (see
  Open Questions).
- All four report endpoints (payslip, earning calendar, salary sheet, ECR/ESIC file) are **status-blind** —
  they sum every `PayrollCredit` row in the date range regardless of status, including `HELD` and
  `FORFEITED` ones. A `FORFEITED` credit (money the worker will never be paid) is summed into a payslip
  total exactly like an `OPEN` one. See Open Questions.

---

## 5. `CreditType` — what kind of earning a credit represents

`PayrollCreditResponse.creditType` (and `EarningCalendarRowResponse.jobType`, the same enum under a
different field name) is one of:

| Value | Meaning | Produced today? |
|---|---|---|
| `DAY` | An ordinary worked day. | Yes |
| `OVERTIME` | A **separate** lump-sum credit alongside a day's ordinary credit, only when overtime minutes exist and the vacancy allows overtime. No component split, no PF/ESIC/employer-cost step at all — see the null-field note below. | Yes |
| `WEEK_OFF_WORK` | A working day that falls on one of the assignment's configured week-off days. Takes precedence over `TRIAL` when both could apply to the same day. | Yes |
| `TRIAL` | A **label only** this phase — split and taxed identically to `DAY`. Its only real effect is making the credit eligible for the `HELD`/`release`/`forfeit` gate in §4 when the trial is unpaid and not yet passed. | Yes |
| `FESTIVAL` | Seeded for a future company holiday/festival-calendar concept that does not exist yet. | **No** — never produced by any code path today |
| `CORRECTION` | Seeded for the Sec 9.5 "post-close corrections become new rows next month" rule, not implemented this phase. | **No** — never produced by any code path today |

**OVERTIME's null-field shape** — a DB check constraint (`chk_payroll_credit_overtime_shape`) enforces this
exactly: for an `OVERTIME` credit, `basic`/`hra`/`conveyance`/`bonus`/`el`/`employeePf`/`employeeEsic`/
`employerPfTotal`/`employerEsic`/`gratuity` are **all `null`** (genuinely not applicable, not zero) and
`overtimeMinutes` is populated; `netAmount` equals `grossEarning` exactly, and `totalDeductionsApplied` is
always `0` (never `null`) because deductions are never looked up for an overtime credit at all. For every
**other** credit type, `basic` is guaranteed non-null and `overtimeMinutes` is always `null`.

`vacancyApplicationId` + `creditDate` + `creditType` together form this row's idempotency/uniqueness key (DB
unique index `uq_payroll_credit_app_date_type`) — an ordinary day credit and its `OVERTIME` sibling for the
same date are two separate rows, independently unique.

---

## 6. Endpoints

### 6.1 Credits (read-only) — `/api/v1/admin/payroll/credits`

`AdminPayrollCreditController` is deliberately **read-only**: there is no create/update/delete endpoint
here. A credit is only ever produced by the attendance module's sweep (a different controller,
`AdminPayrollSweepController.sweep`) or advanced by the month-close endpoints in §6.4. This is the per-credit
audit trail behind every report in §6.5 — this table "grows without bound over time (one row per worked day
per assignment)", per the service's own comment, so pagination here is a genuine scalability control.

**List and get share one DTO** (`PayrollCreditResponse`) — justified because the mapping from entity to DTO
is a flat 1:1 column copy with zero extra per-row lookups, so there is no heavier list-time cost a split
Summary/full-Response pair would need to economize on.

#### `GET /`
**Permission:** `payroll.view_credits`

Request — all query params optional except pagination:

| Param | Type | Notes |
|---|---|---|
| `companyId` | UUID | |
| `workerId` | UUID | |
| `vacancyApplicationId` | UUID | |
| `creditTypes` | `Set<CreditType>` | repeatable, multiselect |
| `statuses` | `Set<PayrollCreditStatus>` | repeatable, multiselect |
| `creditDateFrom` | ISO-8601 date | see note below |
| `creditDateTo` | ISO-8601 date | see note below |
| `page`, `size`, `sort` | standard Pageable | default sort `creditDate,DESC`. Allowed `sort` values: `creditDate`, `creditType`, `status`, `netAmount`, `createdAt`. Global ceiling: default page size 100, max 500. |

Every filter is independently optional and AND-combined — an absent filter is simply never applied (not
"match nothing"); with every filter absent, the query is genuinely unfiltered.

> **Date-range gotcha, confirmed in code:** `creditDateFrom`/`creditDateTo` are only applied as a predicate
> when **both** are supplied together. Passing only one of the two silently filters nothing by date at all —
> no validation error, and no open-ended range either. See Open Questions.

Response: `ApiResponse<PageResponse<PayrollCreditResponse>>`

```jsonc
// illustrative shape only — not a verified real-world calculation
{
  "id": "9b1e2c3d-4f5a-4b6c-8d7e-1a2b3c4d5e6f",
  "vacancyApplicationId": "a1b2c3d4-...",
  "workerId": "c3d4e5f6-...",
  "companyId": "e5f6a7b8-...",
  "attendanceId": "f7a8b9c0-...",
  "creditDate": "2026-12-01",
  "creditType": "DAY",
  "grossEarning": 807.692300,
  "basic": 403.846200,
  "hra": 201.923100,
  "conveyance": 168.653500,
  "bonus": 33.653800,
  "el": 20.192300,
  "employeePf": 48.461500,
  "employeeEsic": 3.028800,
  "employerPfTotal": 59.365100,
  "employerEsic": 13.125000,
  "gratuity": 19.425000,
  "totalDeductionsApplied": 0.000000,
  "netAmount": 756.201800,
  "overtimeMinutes": null,
  "status": "OPEN",
  "payrollMonthCloseId": null,
  "createdAt": "2026-12-02T04:30:00Z"
}
```

Errors (beyond the cross-cutting set in §1): none beyond `VALIDATION_ERROR` (bad sort field, or a query
param that fails type conversion — a malformed UUID, an unrecognized `CreditType`/`PayrollCreditStatus`
token, or a non-ISO-8601 date).

#### `GET /{id}`
**Permission:** `payroll.view_credits` — the **identical** code as list; there is no separate, finer-grained
permission for "get one" vs "list".

Request: path variable `id` (UUID).

Response: `ApiResponse<PayrollCreditResponse>` — same shape as one list row.

**No ownership check of any kind** — `PayrollCreditService.get()` is a plain `findById`; any admin holding
`payroll.view_credits` (or super-admin) can fetch any credit, for any company or worker, by id.

Errors: `RESOURCE_NOT_FOUND` (no credit with this id — `PayrollCreditService.get()` throws explicitly, and a
dedicated integration test confirms it), `VALIDATION_ERROR` (id not a parseable UUID).

---

### 6.2 Deductions — `/api/v1/admin/deductions`

Company-side worker deductions (FOOD / ACCOMMODATION / TRAVEL / CUSTOM). **Uniform is explicitly not a
deduction type** — it is a separate module. Statutory values (PF/ESIC/gratuity) are **not** represented here
at all — those are computed directly inside the credit engine (§6.1) from `payroll_rate` percentages, never
as a `WorkerDeduction` row. TDS/income tax is explicitly out of scope and not implemented anywhere in this
codebase.

**List, get, create, and decide all share one DTO** (`DeductionResponse`) — a flat read of one row, no
heavier per-row cost anywhere in this module.

#### `POST /`
**Permission:** `deduction.create`

Request (`CreateDeductionRequest`):

| Field | Type | Validation |
|---|---|---|
| `companyId` | UUID | required |
| `workerId` | UUID | required |
| `vacancyApplicationId` | UUID | optional — **audit/display only**, never ownership-validated against `workerId`/`companyId` |
| `deductionType` | `FOOD`\|`ACCOMMODATION`\|`TRAVEL`\|`CUSTOM` | required |
| `amount` | BigDecimal | required, `>= 0.01`, up to 8 integer + 2 fraction digits |
| `recurring` | boolean | primitive — defaults `false` if omitted (no `@NotNull`) |
| `reason` | string | optional, max 500 chars |

`requestedByAdminId` is **not** a request field — the controller fills it server-side from the caller's own
JWT subject (`CurrentAdmin.id()`).

Response: `ApiResponse<DeductionResponse>` — `{id, companyId, workerId, vacancyApplicationId, deductionType,
amount, recurring, approvalStatus, requestedByAdminId, decidedByAdminId, decidedAt, appliedAt, reason,
createdAt}`.

Business rules:
- Only `CUSTOM` starts `approvalStatus: PENDING_APPROVAL`. `FOOD`/`ACCOMMODATION`/`TRAVEL` start
  `NOT_REQUIRED` and are usable **immediately** — no worker-consent step exists for any type.
- Both `companyId` and `workerId` must resolve to real rows, but there is **no check that the worker is
  actually assigned to/employed by that company** — flagged in Open Questions.

Errors: `VALIDATION_ERROR` (missing/invalid fields per the table above), `RESOURCE_NOT_FOUND` ("Company not
found" or "Worker not found").

#### `POST /bulk`
**Permission:** `deduction.create`

Request (`CreateBulkDeductionRequest`): one shared `companyId`/`deductionType`/`amount`/`recurring`/`reason`
fanned out across `targets: [{workerId, vacancyApplicationId?}]` (`@NotEmpty`) — one `WorkerDeduction` row
created per target.

Response: `ApiResponse<BulkActionResult>` — `{successCount: int, failures: [{id: UUID, reason: string}]}`
(`id` here is the **failing target's `workerId`**, not a deduction id).

Business rules:
- The caller (admin frontend) must already have resolved a "whole vacancy" selection into its currently-
  assigned worker list itself — `DeductionService` deliberately has no dependency on the vacancy module
  (doing so would form a forbidden Spring Modulith cycle, since vacancy already depends on payroll).
- Each target runs in its **own `REQUIRES_NEW` transaction** — a deliberate fix for a trap where one shared
  transaction would silently roll back *every* row (not just the bad one) the instant one cross-module
  lookup throws. Only `ResourceNotFoundException`/`ValidationException`-shaped per-item failures are caught
  into `failures`; this is a genuine partial-success endpoint.

Errors: `VALIDATION_ERROR` (request-level only — null `companyId`/`deductionType`/`amount`, empty `targets`,
or a target missing its own `workerId`; an individual bad `workerId` instead lands in `data.failures`, not a
top-level error).

#### `POST /{id}/decide`
**Permission:** `deduction.approve`

Request: path `id` (UUID). Body (`DecideDeductionRequest`): `{approved: Boolean}` — **boxed** `Boolean`, so
an omitted/null value is rejected (unlike the primitive `recurring` field elsewhere in this module).

Response: `ApiResponse<DeductionResponse>` — same shape as create.

Business rules (maker-checker, all enforced in `DeductionService.decide`):
- Only a deduction whose `deductionType == CUSTOM` may ever be decided.
- The deduction must currently be `approvalStatus == PENDING_APPROVAL`.
- The deciding admin must **differ** from the deduction's own `requestedByAdminId` — the same admin who
  requested it cannot also decide it.
- The row is fetched with a pessimistic write lock, serializing two concurrent decide calls on the same row.
- `approved: true` → `APPROVED`; `approved: false` → `REJECTED`. Both are terminal.

Errors: `VALIDATION_ERROR` (`approved` missing/null), `RESOURCE_NOT_FOUND` ("Worker deduction not found"),
`BUSINESS_RULE_VIOLATION` (one of three distinct causes — type is not `CUSTOM`; status is not
`PENDING_APPROVAL`; deciding admin == requesting admin — the message text names which one).

#### `GET /{id}`
**Permission:** `deduction.view`

Response: `ApiResponse<DeductionResponse>`.

Errors: `RESOURCE_NOT_FOUND` ("Worker deduction not found"), `VALIDATION_ERROR` (bad UUID).

#### `GET /`
**Permission:** `deduction.view`

Request — all optional: `companyId`, `workerId` (UUID), `types: Set<DeductionType>`,
`approvalStatuses: Set<DeductionApprovalStatus>`, `createdFrom`/`createdTo` (ISO date, filters on
`createdAt` — row creation time, **not** any business-effective date), plus standard Pageable. Allowed
`sort` values: `deductionType`, `amount`, `recurring`, `approvalStatus`, `createdAt`.

> **Confirmed documentation/code mismatch:** this endpoint's own API description states "Default sort is
> `createdAt,desc`", but unlike every other list endpoint in this module, the controller method's
> `Pageable` parameter carries **no `@PageableDefault` annotation**, and the service passes it straight
> through with no fallback. Calling this endpoint with no `?sort=` returns database-decided (effectively
> unsorted) order, not `createdAt,desc`. Flagged in Open Questions rather than papered over.

Response: `ApiResponse<PageResponse<DeductionResponse>>`.

Errors: `VALIDATION_ERROR` (bad sort field, or a query param that fails type conversion).

---

### 6.3 Anomalies — `/api/v1/admin/payroll/anomalies`

The Sec 9.5 live worklist: *"Anomalies (missing UAN, ESIC breach, negative net) go to a live worklist with
inline fixes and ageing; payroll never stops."* Every row here is raised **automatically** by the credit
engine (§6.1) at the moment it computes a credit — this controller only **lists** and **resolves**; it never
creates or deletes a row. A single permission, `payroll.manage_anomalies`, gates both actions.

**An anomaly never blocks, delays, or rolls back anything.** Confirmed by reading `PayrollCreditService` in
full: the credit is always built and saved *before* any anomaly check runs. Confirmed again by reading
`PayrollMonthCloseService` in full: neither `closeEarnings` nor `closeFully` reference `PayrollAnomaly` at
all — an unresolved anomaly can never block a month from closing.

**List and resolve share one DTO** (`PayrollAnomalyResponse`) — flat scalar fields, no heavier per-row cost.

#### `GET /`
**Permission:** `payroll.manage_anomalies`

Request — all optional: `companyId`, `workerId` (UUID), `anomalyType` (single `PayrollAnomalyType`,
**not** a Set — unlike most other multiselect filters in this module), `resolved` (Boolean), plus Pageable
(default sort `detectedAt,DESC`). Allowed `sort` values: `anomalyType`, `detectedAt`, `resolved`.

"Ageing" is **not** a server-computed field anywhere — the admin UI is expected to derive it directly from
`detectedAt` itself (stated explicitly in the controller's own description).

Response: `ApiResponse<PageResponse<PayrollAnomalyResponse>>` — `{id, workerId, companyId,
payrollCreditId, anomalyType, detectedAt, details, resolved, resolvedAt, resolvedByAdminId,
resolutionNote}`.

Errors: `VALIDATION_ERROR` (bad sort field, or a query param that fails type conversion).

#### `POST /{id}/resolve`
**Permission:** `payroll.manage_anomalies`

Request: path `id` (UUID). Body (`ResolveAnomalyRequest`): `{resolutionNote?: string}` (optional, max 500
chars, free text).

Response: `ApiResponse<PayrollAnomalyResponse>` — same shape, now `resolved: true` with
`resolvedAt`/`resolvedByAdminId`/`resolutionNote` populated.

Business rules:
- **One-way only**: `unresolved → resolved`. There is no "reopen"/"dismiss"/"reject" action anywhere in this
  controller, service, or entity — resolving is the *only* terminal action, for every anomaly type.
- The row is pessimistic-write-locked for the duration, serializing two concurrent resolve attempts.
- `resolvedAt` comes from the server clock (never client-supplied); `resolvedByAdminId` comes from the
  caller's own JWT subject.
- Resolving is a pure **admin attestation** — nothing re-checks the underlying condition (e.g. whether the
  worker's UAN is actually on file now) at resolve time.

Errors: `RESOURCE_NOT_FOUND` ("Payroll anomaly not found"), `BUSINESS_RULE_VIOLATION` (already resolved —
"This anomaly is already resolved."), `VALIDATION_ERROR` (`resolutionNote` over 500 chars, or `id` not a
parseable UUID).

#### `PayrollAnomalyType` reference

| Value | Meaning | Tied to one credit? |
|---|---|---|
| `MISSING_UAN` | The worker has no UAN number on file at the moment a credit was computed for them. | No — worker-level fact; `payrollCreditId` is `null` (DB-enforced) |
| `MISSING_ESIC` | The worker has no ESIC number on file. A stand-in for the spec's "ESIC breach" example — a real breach/ceiling isn't modeled this phase since ESIC itself has no cap in this codebase. | No — worker-level fact |
| `NEGATIVE_NET` | One specific credit's own `netAmount` computed below zero. | Yes — always set |
| `DEDUCTION_CAPPED` | This credit's requested active-deduction total exceeded the minimum-wage/50%-of-wages wall (§6.5's deduction-wall note), so less than the full requested amount was actually applied. | Yes — always set |

`MISSING_UAN`/`MISSING_ESIC` are de-duplicated — a new row is only raised if no unresolved row of that exact
type already exists for that worker (checked via a plain `exists` query, **not** lock-protected — see Open
Questions). `NEGATIVE_NET`/`DEDUCTION_CAPPED` are never de-duplicated; every qualifying credit raises its own
row.

---

### 6.4 Month close — `/api/v1/admin/payroll/month-close`

Sec 9.2's "two-step month close", per company per calendar month. **An admin, not a scheduler, decides when
each step happens** — there is no `@Scheduled` trigger anywhere in this codebase for either step. All four
endpoints require `payroll.close_month`, **including the plain read** — per the controller's own
description, seeing a month's current close state is part of deciding whether to advance it further, not a
separate reporting concern (that is §6.5's `payroll.view_reports`).

There is no list endpoint on this controller at all — every action reads or mutates exactly one
`(companyId, yearMonth)` row, so the list-vs-get DTO question does not arise here.

#### `GET /{companyId}/{yearMonth}`
**Permission:** `payroll.close_month`

Request: path `companyId` (UUID), `yearMonth` (`yyyy-MM`).

Response: `ApiResponse<PayrollMonthCloseResponse>` — `{id, companyId, yearMonth, state, earningsClosedAt,
fullyClosedAt, trrn, challanNumber, challanFiledAt, creditsAdvanced}`. `creditsAdvanced` is always `0` on
this read-only endpoint (it only has meaning for the two close actions below).

Business rules: pure lookup — never creates the row. Does **not** check whether the company itself exists
(no `CompanyLookupService` call at all on this one endpoint) — an unknown `companyId` produces the exact
same 404 as a real company that simply has no close activity yet.

Errors: `RESOURCE_NOT_FOUND` ("No month-close record yet for this company and month — nothing has been
closed."), `VALIDATION_ERROR` (bad `companyId`/`yearMonth`).

#### `POST /{companyId}/{yearMonth}/close-earnings`
**Permission:** `payroll.close_month`

Sec 9.2 stage 1 — *"1st, 10:00: Earnings close — no new attendance for the month. Salary workers' approved
pending earnings become withdrawable."*

Request: path params only, no body.

Response: `ApiResponse<PayrollMonthCloseResponse>` — `creditsAdvanced` is the real count of credits moved
`OPEN → EARNINGS_CLOSED` by this exact call.

Business rules:
- Scope is strictly **per-company, per-calendar-month** (DB-unique-indexed) — never platform-wide.
- Validates the company exists (`CompanyLookupService.exists`) — `RESOURCE_NOT_FOUND` if not.
- Creates the `payroll_month_close` row (starting `OPEN`) if this is the very first close action ever taken
  for this company+month, then immediately advances it.
- Serialized via a Postgres transaction-scoped advisory lock keyed on `(companyId, yearMonth)`, acquired
  *before* the find-or-create, plus a pessimistic row lock afterward — specifically prevents two concurrent
  first-ever close attempts from both missing the lookup and both trying to insert.
- Every then-`OPEN` credit for this company+month moves to `EARNINGS_CLOSED` (stamped with
  `payrollMonthCloseId`). `HELD`, `FORFEITED`, and already-`PENDING_WALLET_CREDIT` credits are simply
  excluded from the query — never a precondition failure, just silently skipped.
- **No anomaly check exists anywhere in this path** (confirmed by reading `PayrollMonthCloseService` in
  full — zero references to `PayrollAnomaly`).

Errors: `RESOURCE_NOT_FOUND` (company doesn't exist). `INTERNAL_ERROR` (500) — **deliberately**, not a 422 —
if this month is not currently `OPEN` (e.g. a repeat call after it's already `EARNINGS_CLOSED`): the entity
throws a plain `IllegalStateException`, which has no dedicated handler in `GlobalExceptionHandler` and falls
through to the generic catch-all. This is an explicit design choice ("close a month twice is an operator
mistake, not an expected business outcome a typed 422 needs to describe to an end user" — the service's own
documented reasoning), not an oversight.

#### `POST /{companyId}/{yearMonth}/close-fully`
**Permission:** `payroll.close_month`

Sec 9.2 stage 2 — *"3rd, billing: Full close — remaining items system-approved at billing."*

Request: path params only, no body.

Response: `ApiResponse<PayrollMonthCloseResponse>` — `creditsAdvanced` is the count moved to
`PENDING_WALLET_CREDIT` by this call.

Business rules:
- Same per-company-per-month scope, same company-existence check, same advisory-lock + row-lock concurrency
  protection as close-earnings.
- Can only run from `EARNINGS_CLOSED` — **cannot** be called directly from `OPEN` (close-earnings must run
  first).
- Every credit **not already** `PENDING_WALLET_CREDIT` (both still-`OPEN` and `EARNINGS_CLOSED`) moves to
  `PENDING_WALLET_CREDIT`. `HELD`/`FORFEITED` are again excluded, not blocked.
- `PENDING_WALLET_CREDIT` is each affected credit's actual final, stable state for now — no wallet module
  exists yet to move money further.
- `FULLY_CLOSED` is **terminal** for this company+month — no code path anywhere reverts it. A later
  correction is designed to post as a brand-new `CORRECTION` credit in a later month, which is explicitly
  not wired this phase (see §5).

Errors: `RESOURCE_NOT_FOUND` (company doesn't exist). `INTERNAL_ERROR` (500, same deliberate
`IllegalStateException`-falls-through pattern) if this month is not currently `EARNINGS_CLOSED` (still
`OPEN`, or already `FULLY_CLOSED`).

#### `POST /{companyId}/{yearMonth}/challan-details`
**Permission:** `payroll.close_month`

Sec 9.4 — *"last page carries TRRN and challan details"* — a manual admin entry reflecting an external
government-portal filing step this codebase cannot automate or compute.

Request (`RecordChallanDetailsRequest`): `{trrn?: string (max 50), challanNumber?: string (max 50),
challanFiledAt?: LocalDate}` — all three individually optional, but **at least one must be given**
(enforced in the service, not via a cross-field Bean Validation annotation).

Response: `ApiResponse<PayrollMonthCloseResponse>` — `creditsAdvanced` is always `0` (this action never
touches `PayrollCredit` rows).

Business rules:
- Requires a **pre-existing** `payroll_month_close` row — unlike the two close actions, this one never
  creates it; close-earnings must have run at least once first.
- **Deliberately not validated against the month's current state** — callable while `EARNINGS_CLOSED` or
  `FULLY_CLOSED` alike, since a real-world challan filing may need recording either side of the final close
  action. (`OPEN` is not a reachable state here in practice: a `payroll_month_close` row is only ever
  constructed already mid-transition to `EARNINGS_CLOSED`, so this endpoint — which requires a pre-existing
  row — never observably finds one still `OPEN`.)
- A full-replace "dumb setter" — every call overwrites all three fields together; no partial-update/merge,
  no history of previous values kept.
- Does **not** call `CompanyLookupService` at all — relies entirely on a pre-existing month-close row already
  implying a real company.

Errors: `VALIDATION_ERROR` (all three body fields null, or `trrn`/`challanNumber` over 50 chars),
`RESOURCE_NOT_FOUND` (no month-close row exists yet for this company+month), `MALFORMED_REQUEST`,
`UNSUPPORTED_MEDIA_TYPE`.

#### `PayrollMonthCloseState` reference

| Value | Meaning |
|---|---|
| `OPEN` | Ordinary, ongoing — the attendance sweep keeps creating new credits for this company+month. |
| `EARNINGS_CLOSED` | Reached by `close-earnings`. |
| `FULLY_CLOSED` | Reached by `close-fully`. **Terminal** — no reopen operation exists anywhere in this codebase. |

---

### 6.5 Reports — `/api/v1/admin/payroll/reports`

The four Sec 9.4 outputs — read-only, one calendar month at a time, all gated by the single permission
`payroll.view_reports`. None of the four paginate: each returns either a single object (payslip) or a plain
JSON array (the other three) — this is safe only because each query is naturally bounded to one worker's or
one company's one month of credits. **None of the four filter by `PayrollCreditStatus`** — they sum every
credit in the date range regardless of status, including `HELD` and `FORFEITED` (see §4 and Open Questions).

> **A real, confirmed gap, common to all four:** `workerId`/`month`/`companyId` are all **required** query
> params with no `required = false`. Spring's `MissingServletRequestParameterException` (omitting one
> entirely) has **no dedicated handler** in `GlobalExceptionHandler`, so it falls through to the generic
> catch-all and returns `INTERNAL_ERROR` (500), **not** `VALIDATION_ERROR` (400). A **malformed** value
> (bad UUID, bad `yyyy-MM`) correctly 400s via `MethodArgumentTypeMismatchException` — only a fully
> **missing** parameter hits this gap. This is a pre-existing, codebase-wide gap, not unique to this
> controller.

#### `GET /payslip`
**Permission:** `payroll.view_reports`

Request: `workerId` (UUID, required), `month` (`yyyy-MM`, required).

Response: `ApiResponse<PayslipResponse>` — a **single object**, not a list:

```
{workerId, workerCode, workerName, yearMonth,
 totalGrossEarning, totalBasic, totalHra, totalConveyance, totalBonus, totalEl,
 totalEmployeePf, totalEmployeeEsic, totalEmployerPf, totalEmployerEsic, totalGratuity,
 totalDeductions, totalOvertimeGross, totalNet,
 lineItems: PayrollCreditResponse[]}
```

Business rules:
- **One ATW slip per worker per month, aggregated across every company/assignment** that worker had a
  credit under that month — never scoped to one company.
- Every `totalXxx` field is CEILING-rounded to 2dp independently (§3); `lineItems` stays at full 6dp
  precision, unrounded.
- `totalOvertimeGross` is the subset of `totalGrossEarning` coming from `OVERTIME` credits only.
- `workerId` existence **is** checked (`WorkerLookupService.get`, uncaught) — an unknown or soft-deleted
  worker fails the whole request with a 404, rather than returning an empty payslip.
- No credits for this worker+month is **not** an error — `200` with every total `"0.00"` and an empty
  `lineItems`.

Errors: `RESOURCE_NOT_FOUND` (unknown/soft-deleted `workerId`), `VALIDATION_ERROR` (malformed `workerId`/
`month`), `INTERNAL_ERROR` (missing — not malformed — `workerId` or `month`, see the gap noted above).

#### `GET /earning-calendar`
**Permission:** `payroll.view_reports`

Request: `workerId` (UUID, required), `month` (`yyyy-MM`, required).

Response: `ApiResponse<List<EarningCalendarRowResponse>>` — one row per credit (**not** deduplicated per
calendar date — a day with both a `DAY` and an `OVERTIME` credit produces two rows for that date):

```
{creditDate, companyId, companyName, jobType, gross, employeePf, employeeEsic,
 deductions: [{deductionId, type, amount, recurring, reason}],
 totalDeductionsApplied, net}
```

Business rules:
- Day-wise, full 6dp precision throughout — this is the one report **never** CEILING-rounded.
- **Check-in/check-out are deliberately absent** — this module cannot depend on the attendance module's
  lookup layer without recreating a Spring Modulith cycle. Join with
  `GET /api/v1/admin/attendance/reports/monthly` by date for the full in/out picture.
- `companyName` is batch-resolved once per distinct `companyId` across the whole result set, falling back to
  `"Unknown company"` if that lookup fails.
- `deductions` is, by contrast, recomputed via a **separate call per row** (not batched even when several
  rows share the same worker+company) — bounded to roughly a month's credits per call so not severe, but
  worth flagging against this codebase's own stated "prevent N+1 queries" standard.
- A deduction only appears in `deductions[]` if its `approvalStatus` is `NOT_REQUIRED` or `APPROVED` (never
  `PENDING_APPROVAL`/`REJECTED`), and it was created on or before this row's own `creditDate`.
- **Unlike payslip, there is no `workerId` existence check at all** on this identical parameter — an
  unknown/mistyped worker simply yields an empty array, `200`, never a 404. This is a confirmed asymmetry
  with the payslip endpoint on the same parameter.

Errors: `VALIDATION_ERROR` (malformed `workerId`/`month`), `INTERNAL_ERROR` (missing param, see the gap
above). No `RESOURCE_NOT_FOUND` case exists on this endpoint.

#### `GET /salary-sheet`
**Permission:** `payroll.view_reports`

Request: `companyId` (UUID, required), `month` (`yyyy-MM`, required).

Response: `ApiResponse<List<SalarySheetRowResponse>>` — one row per worker who had ≥1 credit at this company
this month:

```
{workerId, workerCode, workerName, creditDaysCount,
 totalGrossEarning, totalEmployeePf, totalEmployeeEsic, totalEmployerPf, totalEmployerEsic,
 totalGratuity, totalDeductions, totalNet}
```

Business rules:
- **Per-company, that company's days only** — totaled across only that worker's credits for this one
  company+month. A worker who also worked for a second company that month gets an entirely separate row,
  visible only by calling this report again with that other `companyId`.
- `creditDaysCount` counts credit **rows/events**, not strictly unique calendar days — a day with both a
  `DAY` and an `OVERTIME` credit counts as 2.
- `companyId` must exist (`CompanyLookupService.exists`) — checked unconditionally; 404 if not.
- Rows are explicitly sorted ascending by `workerCode` — `GET /ecr-esic-file` applies the identical re-sort;
  payslip and earning-calendar are the only two of the four that keep the database's own `creditDate` order
  instead.
- A worker who no longer resolves (soft-deleted/deleted) does **not** fail the request — falls back to
  `workerCode: "Unknown"`, `workerName: "Unknown worker"`.

Errors: `RESOURCE_NOT_FOUND` (`companyId` doesn't exist), `VALIDATION_ERROR` (malformed params),
`INTERNAL_ERROR` (missing param). Zero credits this month is `200` with an empty array, not an error.

#### `GET /ecr-esic-file`
**Permission:** `payroll.view_reports`

Request: `companyId` (UUID, required), `month` (`yyyy-MM`, required).

Response: `ApiResponse<List<EcrEsicRowResponse>>` — one row per worker for this company+month:

```
{workerId, workerCode, workerName, uanNumber, esicNumber,
 totalEmployeePf, totalEmployerPf, totalEmployeeEsic, totalEmployerEsic}
```

Business rules:
- Returns the structured **data** an EPFO/ESIC filing needs — explicitly **not** a literal upload-ready file
  in the real government portal's exact layout (that format isn't in the governing spec and is not guessed
  here).
- **Security-relevant:** `uanNumber`/`esicNumber` are returned **fully decrypted and unmasked** — confirmed
  directly in `WorkerLookupServiceImpl.statutoryDetail`, which returns the plain entity values with no
  masking applied. This is a deliberate departure from the worker module's own HTTP response (which masks
  these numbers unless the caller holds a separate `workers.kyc.view_sensitive` permission) — the reasoning
  documented in code is that this cross-module read's only consumers are equally admin-only, equally-
  permissioned (`payroll.view_reports`). Treat this field as sensitive personal data in the frontend
  regardless (avoid logging it, avoid showing it outside an authorized screen) — see Open Questions on
  whether this should instead respect `workers.kyc.view_sensitive`.
- A `null` `uanNumber`/`esicNumber` means that number is missing on file — already separately surfaced as a
  `payroll.manage_anomalies` worklist entry (`MISSING_UAN`/`MISSING_ESIC`, §6.3) by the credit engine itself,
  not generated by this endpoint.
- Same `companyId`-must-exist precondition, same ascending-`workerCode` sort, same `"Unknown"` fallback, same
  status-blind aggregation as salary-sheet.

Errors: identical shape to salary-sheet — `RESOURCE_NOT_FOUND` (`companyId` doesn't exist),
`VALIDATION_ERROR`, `INTERNAL_ERROR` (missing param).

---

### 6.6 Payroll rates — `/api/v1/admin/payroll-rates`

Statutory/payroll numeric constants (PF/ESIC/gratuity/bonus/GST percentages, wage ceilings, plus plain
operational counts) — see the full `PayrollRateType` catalog in §7. **Rows are immutable once created: there
is no edit endpoint and no delete/bulk-delete endpoint anywhere** — a correction is always a brand-new
`create` carrying its own `effectiveFrom`; a mis-entered row is retracted via status only, never removed.
This is a platform-wide table — no `companyId` column exists anywhere in this concept.

**List, current, get, create, and status-update all share one DTO** (`PayrollRateResponse`) — a tiny flat
row with no heavier per-row cost.

| Method & path | Permission | Request | Notes |
|---|---|---|---|
| `GET /` | `payroll_rate.view` | query: `rateTypes` (`Set<PayrollRateType>`), `statuses` (`Set<ActiveStatus>`), Pageable | Every version of every rate type ever created (full append-only history). Default sort `effectiveFrom,DESC`. Allowed `sort`: `rateType`, `effectiveFrom`, `rateValue`, `status`, `createdAt`. |
| `GET /current` | `payroll_rate.view` | query: `rateTypes`, `asOf` (date, defaults to today), Pageable | Exactly **one row per `rateType`** — the latest `ACTIVE` row with `effectiveFrom <= asOf`. Uses the **identical** resolution rule the real calculation engine (`PayrollRateLookupService.getRateValue`) uses internally — this screen previews exactly what the engine would resolve as of that date. A type with no `ACTIVE` row in force simply does not appear — never an error. No `statuses` filter exposed (every row is `ACTIVE` by construction). Allowed `sort`: `rateType`, `effectiveFrom`, `rateValue`, `createdAt` (no `status`). |
| `GET /{id}` | `payroll_rate.view` | path `id` | One specific version row, whatever its status. `RESOURCE_NOT_FOUND` if unknown. |
| `POST /` | `payroll_rate.create` | `{rateType, rateValue, effectiveFrom}` | See validation/business-rule notes below. |
| `POST /{id}/status` | `payroll_rate.toggle_status` | `{status: ACTIVE\|INACTIVE}` | Explicit target, not a blind toggle — the **only** retraction mechanism. |
| `POST /bulk-status` | `payroll_rate.toggle_status` | `{ids: Set<UUID>, status}` | Partial success is normal — check `data.failures`. |

`CreatePayrollRateRequest` validation: `rateType` required; `rateValue` required, **`>= 0.0001`** (strictly
positive), up to 10 integer + 4 fraction digits; `effectiveFrom` required — **no `@Future`/`@FutureOrPresent`
constraint**, so a past date is accepted (a deliberate design allowing a backdated correction, see §8's
retroactive-vs-prospective note).

> **Confirmed bug, not a guess:** the database's own `chk_payroll_rate_value_positive` CHECK constraint was
> deliberately narrowed (migration `V53`) to allow `rate_value = 0` specifically for
> `rate_type = 'GRACE_PERIOD_MIN_MINUTES'` (since "no grace period" is a legitimate, strictly-zero company
> configuration — and the original seed row for this exact type relies on the value being `0`). The DTO's
> `@DecimalMin("0.0001")` above does **not** carve out this exception — it rejects `0` for every rate type,
> `GRACE_PERIOD_MIN_MINUTES` included. As it stands, **this endpoint can never be used to (re-)create a
> zero-valued `GRACE_PERIOD_MIN_MINUTES` version**, even though the database explicitly allows it. See Open
> Questions — flagging this rather than guessing a fix.

Business rules:
- Rejects (`CONFLICT` 409, via an explicit check) if an `ACTIVE` row already exists for the exact same
  `(rateType, effectiveFrom)` pair — backstopped by a partial unique DB index for the same rule under a race.
- Reactivating a retracted row (`INACTIVE → ACTIVE` via the status endpoint) is subject to the **same**
  uniqueness rule, but — unlike `create` — **performs no pre-check for it**; a collision surfaces only as a
  generic DB-level `CONFLICT`, not a clear business message.
- Changing a rate's value **never** alters an already-computed `PayrollCredit` row (§6.1) — it only changes
  what a **future** lookup resolves, for any business date on/after its own `effectiveFrom`, including a past
  business date whose payroll hasn't actually been computed yet.
- The bulk-status endpoint runs its whole id loop inside **one single transaction** — only an unknown id
  (`ResourceNotFoundException`) is caught per-item into `failures`; any *other* failure (e.g. the
  reactivation-collision case above) would roll back the **entire batch**, not just the offending id.

Errors (beyond the cross-cutting set): `VALIDATION_ERROR` (bad sort field; missing/invalid create fields),
`RESOURCE_NOT_FOUND` (unknown id on get/status), `CONFLICT` (duplicate active rate, or a reactivation
collision, or a concurrent-edit optimistic-lock conflict on status-update).

---

### 6.7 Payroll settings — `/api/v1/admin/payroll-settings`

Admin-configurable payroll **policy switches** — only one key exists this phase, `GROSS_PAY_CAP_ENFORCEMENT`
(`WARN` or `BLOCK` — whether exceeding the gross-pay cap during a payroll run only warns or actually blocks
it; seeded `WARN`). Same immutable-version/no-edit/no-delete shape as §6.6 — read that section's shared
reasoning first.

**List, current, get, create, and status-update all share one DTO** (`PayrollSettingResponse`).

| Method & path | Permission | Request | Notes |
|---|---|---|---|
| `GET /` | `payroll_setting.view` | query: `settingKeys`, `statuses`, Pageable | Full version history. Default sort `effectiveFrom,DESC`. Allowed `sort`: `settingKey`, `effectiveFrom`, `settingValue`, `status`, `createdAt`. |
| `GET /current` | `payroll_setting.view` | query: `settingKeys`, `asOf`, Pageable | One row per key, same "latest ACTIVE as-of" resolution the real engine uses. Allowed `sort`: `settingKey`, `effectiveFrom`, `settingValue`, `createdAt`. |
| `GET /{id}` | `payroll_setting.view` | path `id` | `RESOURCE_NOT_FOUND` if unknown. |
| `POST /` | `payroll_setting.create` | `{settingKey, settingValue, effectiveFrom}` | See below. |
| `POST /{id}/status` | `payroll_setting.toggle_status` | `{status}` | Explicit target, only retraction mechanism. |
| `POST /bulk-status` | `payroll_setting.toggle_status` | `{ids, status}` | Partial success — check `data.failures`. |

`CreatePayrollSettingRequest` validation: `settingKey` required; `settingValue` required, non-blank, max 20
chars; `effectiveFrom` required (no past/future restriction).

> **`settingValue` is deliberately not validated against its allowed token set (`WARN`/`BLOCK`) in Java** —
> only `@NotBlank`/`@Size` at the DTO layer. The database's `chk_payroll_setting_value` CHECK constraint is
> the single source of truth for which values are allowed per key. Consequence: an out-of-set value (e.g.
> `"MAYBE"`) passes Bean Validation and is rejected only at the database — surfacing as `CONFLICT` (409),
> **not** `VALIDATION_ERROR` (400). This is intentional (so a future key's allowed values are purely a
> migration change), but it means a `CONFLICT` from this endpoint can mean either "duplicate active row" or
> "invalid token for this key" — a client cannot distinguish the two from the response alone.

Business rules: same duplicate-`(key, effectiveFrom)` rejection, same no-pre-check-on-reactivation caveat,
same "a new version never rewrites an already-computed result" guarantee, same single-transaction
bulk-status shape as §6.6.

Errors: `VALIDATION_ERROR` (bad sort field; blank/oversized `settingValue`; missing fields),
`RESOURCE_NOT_FOUND`, `CONFLICT` (duplicate active setting, **or** an out-of-allowed-token `settingValue`,
**or** a reactivation collision — all three map to the identical generic message).

---

### 6.8 Pay components & statutory mappings — `/api/v1/admin/pay-components`

One controller, **two independent permission families** (`pay_component.*` for the catalog,
`pay_component_statutory_mapping.*` for the mapping) — a staff role could be granted one half without the
other.

**Pay component catalog** — a simple, **not** effective-dated reference list (a component either exists or
it doesn't). Seeded codes (two migrations): `BONUS`, `EL`, `NIGHT_ALLOWANCE`, then `HRA`, `CONVEYANCE`,
`OVERTIME` — **there is no `BASIC` row**, since Basic always counts toward the statutory wage base and never
needed an exclusion-flag row. This catalog's whole purpose is to drive the statutory-mapping/wage-base-
exclusion data below — it is not a complete payslip line-item master.

| Method & path | Permission | Request | Notes |
|---|---|---|---|
| `GET /` | `pay_component.view` | query: `statuses`, `search` (free text, case-insensitive over `code` OR `name`), Pageable | Default sort `displayOrder,ASC`. Allowed `sort`: `code`, `name`, `displayOrder`, `status`, `createdAt`. |
| `GET /{id}` | `pay_component.view` | path `id` | `RESOURCE_NOT_FOUND` if unknown. |
| `POST /` | `pay_component.create` | `{code (<=40, unique), name (<=100), displayOrder (>=0)}` | `code` is a **permanent** identity — the DB unique constraint is **not** scoped to `ACTIVE` rows (unlike every effective-dated table below), so a deactivated component's code can never be reused. |
| `POST /{id}/status` | `pay_component.toggle_status` | `{status}` | **No** rename/reorder endpoint exists anywhere — create and status-toggle are the only two mutations. |
| `POST /bulk-status` | `pay_component.toggle_status` | `{ids, status}` | Partial success — check `data.failures`. |

Errors (catalog): `VALIDATION_ERROR` (bad sort; blank/oversized `code`/`name`; missing/negative
`displayOrder`), `RESOURCE_NOT_FOUND`, `CONFLICT` ("A pay component with code '…' already exists.", checked
in Java, backstopped by a DB unique constraint).

**Statutory mappings** — versioned/effective-dated, immutable once created, same shape as §6.6/§6.7. Each
row's `excluded` flag says whether one pay component counts toward a named statutory test's base. Only one
`StatutoryHead` exists this phase, `WAGE_BASE_TEST` — the minimum-wage comparison base ("rate minus every
`excluded: true` component"). Seed data: `BONUS`/`EL`/`HRA`/`CONVEYANCE`/`OVERTIME` are `excluded: true`;
`NIGHT_ALLOWANCE` is `excluded: false` — reproducing the governing spec's fixed exclusion list as
admin-editable data instead of hardcoded logic.

| Method & path | Permission | Request | Notes |
|---|---|---|---|
| `GET /statutory-mappings` | `pay_component_statutory_mapping.view` | query: `payComponentIds`, `statutoryHeads`, `statuses`, Pageable | Full version history of every (component, head) pair. Default sort `effectiveFrom,DESC`. Allowed `sort`: `payComponentId`, `statutoryHead`, `effectiveFrom`, `excluded`, `status`, `createdAt`. Response carries the raw `payComponentId` UUID — the frontend must join against the catalog list for a human-readable label. |
| `GET /statutory-mappings/current` | `pay_component_statutory_mapping.view` | query: `payComponentIds`, `statutoryHeads`, `asOf`, Pageable | One row per (component, head) pair — same "latest ACTIVE as-of" resolution `PayComponentLookupService.wageBaseExcludedComponentCodes` uses internally. |
| `GET /statutory-mappings/{id}` | `pay_component_statutory_mapping.view` | path `id` | `RESOURCE_NOT_FOUND` if unknown. |
| `POST /statutory-mappings` | `pay_component_statutory_mapping.create` | `{payComponentId, statutoryHead, excluded, effectiveFrom}` | See below. |
| `POST /statutory-mappings/{id}/status` | `pay_component_statutory_mapping.toggle_status` | `{status}` | Explicit target, only retraction mechanism. |
| `POST /statutory-mappings/bulk-status` | `pay_component_statutory_mapping.toggle_status` | `{ids, status}` | Partial success. |

Business rules (create): `payComponentId` existence is checked (`RESOURCE_NOT_FOUND` if unknown) — but
**not** whether that component is currently `ACTIVE`; a mapping can legally be created against an
already-deactivated pay component. Rejects (`CONFLICT`) a duplicate `ACTIVE` row for the exact same
`(payComponentId, statutoryHead, effectiveFrom)`. Same no-pre-check-on-reactivation caveat as §6.6/§6.7.
Changing a mapping never alters an already-computed credit — only future resolutions.

Errors (mappings): `VALIDATION_ERROR` (bad sort; missing fields), `RESOURCE_NOT_FOUND` (unknown
`payComponentId` on create, or unknown mapping `id`), `CONFLICT` (duplicate active mapping, or reactivation
collision).

---

### 6.9 Statutory components (payroll redesign, step 1a) — `/api/v1/admin/payroll/statutory-categories`

> **New, and not read by any calculation yet.** Until redesign step 1c the credit engine still reads the old
> payroll rates (§6.6), so changing a number here changes no pay. Step 1c switches the engine's rate lookup to
> these tables; step 1f removes the old ones. Plan: `docs/payroll-redesign-plan.md` §4.2, §9.1, §10, §11.

**ONE global copy of the statutory law**, one tab per **category**: EPF, ESIC and Gratuity (seeded, in force
from 01-Jan-2026, the same values as the old rates), plus any category a Super Admin adds. Every change is a
new **version of the whole category from a date**: its rules and every **row** (e.g. Employee PF). A version
is never edited; only a future one can be cancelled. Each row has a stable identity, `componentId`, the same
in every version — a rename never breaks an age rule or a saved credit.

| Method & path | Who | Request | Response `data` |
|---|---|---|---|
| `GET /` | `payroll.setup_view` | query `asOf` (date, default today IST) | `StatutoryCategoryResponse[]` in tab order: `inForce` (the version in force on `asOf`; `null` if the category starts later) + `upcoming` (later versions, oldest first; cancelled ones not listed) |
| `GET /{id}/versions` | `payroll.setup_view` | — | `StatutoryVersionResponse[]`: the full history, newest date first, cancelled ones included |
| `POST /` | **Super Admin** | `CreateStatutoryCategoryRequest` `{code, name, firstVersion}` | `StatutoryChangeResponse` |
| `POST /{id}/versions/preview` | **Super Admin** | query `sampleMonthlyBase` (above 0, default `10000`) + `StatutoryVersionRequest` | `StatutoryPreviewResponse` — **saves nothing** |
| `POST /{id}/versions` | **Super Admin** | `StatutoryVersionRequest` | `StatutoryChangeResponse` |
| `DELETE /{id}/versions/{versionId}` | **Super Admin** | — | `StatutoryChangeResponse` (the version, now `status: CANCELLED`) |

`StatutoryVersionRequest` — "change from a date" (also the `firstVersion` of a new category). It is a **full
snapshot**: list every existing row exactly once by `componentId`, and switch a row off (`active: false`)
instead of leaving it out. A row without `componentId` is a new row.

```jsonc
{
  "effectiveFrom": "2027-04-01",
  "lateNotice": false,                       // optional, default false
  "reason": "EPFO notification 12/2027: EDLI rate revised",
  "categoryActive": true,                    // false = the whole category is inactive from this date
  "eligibilityRule": "EVERYONE",             // or "WAGE_LIMIT" together with "wageLimit": 21000
  "wageLimit": null,
  "eligibilityPeriod": "MONTH",              // or "HALF_YEAR" (Apr-Sep, Oct-Mar)
  "applyFiftyPercentRule": true,
  "rows": [
    { "componentId": "6f1c…", "name": "Employee PF", "paidBy": "WORKER", "reportField": "ECR: employee share",
      "active": true, "ratePercent": 12, "wageCeiling": 15000, "stopAtAge": null, "moveToComponentId": null,
      "rounding": "UP" },
    { "componentId": "a93e…", "name": "Employer EPS", "paidBy": "COMPANY", "reportField": "ECR: EPS",
      "active": true, "ratePercent": 8.33, "wageCeiling": null, "stopAtAge": 58, "moveToComponentId": "0b7d…",
      "rounding": "UP" }
    // … every other row of the category
  ]
}
```

`StatutoryChangeResponse`:

```jsonc
{
  "categoryId": "…", "categoryCode": "EPF", "categoryName": "EPF",
  "version": {
    "id": "…", "effectiveFrom": "2027-04-01", "status": "ACTIVE", "categoryActive": true,
    "eligibilityRule": "EVERYONE", "wageLimit": null, "eligibilityPeriod": "MONTH",
    "applyFiftyPercentRule": true, "lateNotice": false, "reason": "EPFO notification 12/2027: …",
    "createdAt": "2026-12-19T10:00:00Z",
    "createdBy": { "id": "…", "name": "A. Admin", "userType": "ADMIN" },   // "System" for the seeds
    "rows": [
      { "componentId": "6f1c…", "rateId": "…", "displayOrder": 1, "name": "Employee PF", "paidBy": "WORKER",
        "reportField": "ECR: employee share", "active": true, "ratePercent": 12.0000, "wageCeiling": 15000.00,
        "stopAtAge": null, "moveToComponentId": null, "moveToName": null, "rounding": "UP" }
      // …
    ]
  },
  "warnings": [ "From 01-Apr-2027, \"EDLI\" is paid by the worker: it is deducted from the worker's payout instead of being added to the company bill." ]
}
```

`rateId` is the version's own settings row — the one a payroll credit will store from step 1d on, so a
payslip always shows the name and Paid by of its date. `moveToName` is the age rule's target as named in that
same version.

**Rules** (save and preview run the same checker, and report every problem at once):

1. **Date:** from tomorrow (IST). Today or a past date only with `lateNotice: true` (a late government notice;
   arrears for credits already made come in Phase 2), and never before the category's first version.
   `lateNotice` with a future date is refused. One live version per category per date.
2. `reason` always required.
3. **Eligibility:** `WAGE_LIMIT` needs `wageLimit` above 0; `EVERYONE` must not send one.
4. **Rows:** every existing row listed exactly once, no row of another category; a name (unique across ALL
   categories, ignoring case and spaces) and a report field (write "Not in any file" if none); rate 0-100%
   (a new row: above 0); wage ceiling above 0 or empty.
5. **Age rule** (`stopAtAge` + `moveToComponentId`, both or neither): age 1-100; the target is another
   **existing** row of the same category (a row added in the same change can be picked in a later change),
   paid by the same side, and active while the row moving to it is active — so Employer EPF can't be switched
   off while EPS moves its amount there at 58.
6. An active category keeps at least one active row.
7. New category only: the `code` is new (capital letters, digits, `_`; it never changes), the `name` is new
   (ignoring case and spaces), and the first version is active. It starts **OFF in every Pay Structure**.
8. Cancel: only a live version whose date is still ahead, and never the category's only version. The version
   stays in the history as `CANCELLED` and its date is free again.

**Warnings** (never block, returned in `warnings`): a Paid by change; a later change is already scheduled
("made from the older values, check it"); a back-dated change (arrears follow in Phase 2); nothing changes
compared with the version before. Cancelling warns about any later change made while it was scheduled.

**Impact preview** (`StatutoryPreviewResponse`): `changes` (what changes in plain words, e.g. `"Rate of EDLI:
0.5% → 0.75%."`), `warnings`, and `sample`: every row worked out on `sampleMonthlyBase` before and after —
`min(base, wageCeiling) × rate`, then the row's rounding (`UP` = next rupee, `NEAREST` = nearest rupee,
`NONE` = paisa) — with `workerDeductionBefore/After` (WORKER rows, deducted from the payout) and
`companyCostBefore/After` (COMPANY rows, added to the bill). On ₹10,000, switching off Admin Charges takes the
company cost from ₹1,300 to ₹1,250. The sample is deliberately simple (no age rules, no 50% add-back, no caps
across companies — `notes` says so). Counts of affected vacancies, workers and companies arrive with steps
1d/1e.

Errors (beyond the cross-cutting set): `VALIDATION_ERROR` (missing/oversized fields, too many digits, a bad
`code` format, more than 50 rows, `sampleMonthlyBase` not above 0, a bad `asOf`), `RESOURCE_NOT_FOUND`
(unknown category, or a `versionId` that isn't this category's), `BUSINESS_RULE_VIOLATION` (any rule above;
`fieldErrors` holds one entry per problem — `effectiveFrom`, `lateNotice`, `reason`, `wageLimit`, `rows`,
`rows[3].ratePercent`, `rows[0].name`, `code`, `name`, … — and `message` is the problem itself when there is
one, otherwise "The change has N problems. Fix them and try again."). Every write takes one statutory lock, so
two Super Admins saving at once are checked one after the other; `CONFLICT` is only a database backstop.

---

## 7. Configuration reference

### `PayrollRateType` (23 values, all platform-wide, all seeded with an `ACTIVE` row from day one)

| Value | What it is |
|---|---|
| `EMPLOYEE_PF_PERCENT` | Employee's EPF contribution %, deducted from wages |
| `EMPLOYER_EPF_PERCENT` | Employer's EPF (provident fund) cost % |
| `EMPLOYER_EPS_PERCENT` | Employer's EPS (pension) cost % |
| `EMPLOYER_EDLI_PERCENT` | Employer's EDLI (insurance) cost % |
| `EMPLOYER_PF_ADMIN_PERCENT` | Employer's PF admin-charges % |
| `PF_WAGE_CEILING` | Statutory wage ceiling PF contributions are capped against |
| `EMPLOYEE_ESIC_PERCENT` | Employee's ESIC contribution %, deducted from wages |
| `EMPLOYER_ESIC_PERCENT` | Employer's ESIC cost % |
| `GRATUITY_PERCENT` | Gratuity accrual % of wages |
| `STATUTORY_MIN_BONUS_PERCENT` | Statutory minimum bonus % |
| `BONUS_BASE_CEILING` | Wage ceiling the bonus calculation base is capped against |
| `GST_PERCENT` | GST % for billing/invoicing |
| `STANDARD_MONTH_DAYS` | Standard working days/month (derives a per-day rate from a monthly salary) |
| `NORMAL_WORKING_DAY_HOURS` | Normal working hours/day (overtime threshold) |
| `TRIAL_MAX_DAYS_SALARY` | Max trial days for salary-basis workers |
| `TRIAL_MAX_HOURS_OTHER` | Max trial hours for hourly/other-basis workers |
| `AUTO_EXIT_ABSENCE_DAYS` | Consecutive unexcused-absence days after which a worker auto-exits |
| `GRACE_PERIOD_DEFAULT_MINUTES` | Default company check-in grace window (minutes) |
| `GRACE_PERIOD_MIN_MINUTES` | Lowest grace-window a company may configure (see §6.6's confirmed bug) |
| `GRACE_PERIOD_MAX_MINUTES` | Highest grace-window a company may configure |
| `AUTO_REFILL_MIN_DAYS_REMAINING` | Min days before a vacancy's `endDate` for an auto-refill signal to be worth raising (vacancy module) |
| `DEFAULT_BONUS_PERCENT` | Bonus % a `DAILY`/`HOURLY`/`PIECE_RATE` credit's split uses — **never** read for `SALARY` credits, which instead use the company-chosen `Vacancy.bonusPercent` |
| `DEFAULT_EL_PERCENT` | EL % (of basic) a `DAILY`/`HOURLY`/`PIECE_RATE` credit's split uses — the non-SALARY counterpart of `Vacancy.elAmount` |

### `PayrollSettingKey`

| Value | Allowed values | Meaning |
|---|---|---|
| `GROSS_PAY_CAP_ENFORCEMENT` | `WARN`, `BLOCK` | Whether exceeding the gross-pay cap during a payroll run only warns or blocks it. Seeded `WARN`. Read by the vacancy module when projecting a new vacancy's pay structure. |

### `StatutoryHead`

| Value | Meaning |
|---|---|
| `WAGE_BASE_TEST` | The minimum-wage comparison base: "pay rate minus every component this mapping flags `excluded: true` for". |

### `DeductionType` / `DeductionApprovalStatus`

See §6.2 — `FOOD`/`ACCOMMODATION`/`TRAVEL`/`CUSTOM`, and `NOT_REQUIRED`/`PENDING_APPROVAL`/`APPROVED`/
`REJECTED` respectively.

### `ActiveStatus`

`ACTIVE`/`INACTIVE` — shared by `payroll_rate`, `payroll_setting`, `pay_component`, and
`pay_component_statutory_mapping`. Always an **explicit target value** on the status-update endpoints, never
a blind toggle, specifically so two concurrent calls cannot race into an unpredictable end state. Setting a
row to the status it already has succeeds silently (no-op, still `200`).

### How a rate/setting/mapping change interacts with time

Confirmed directly from the real call sites (not assumed): callers pass different kinds of "as of" dates.
The vacancy module passes **today** when projecting a *new* vacancy's pay structure — naturally
forward-looking. The credit engine (§6.1), however, passes the actual **`creditDate`** being computed, which
can itself be in the past relative to when the attendance sweep finally processes it. None of the three
`effectiveFrom` fields across §6.6/§6.7/§6.8 carry a `@Future`/`@FutureOrPresent` constraint, so an admin
**can** backdate a correction. The precise rule: a new version changes the answer for every **future
resolution** (every lookup made from the moment the row is saved onward), for any business date on/after its
own `effectiveFrom` — including a past business date whose payroll hasn't actually been computed yet. What it
can **never** do is reach back and change a result that has already been computed and persisted — a
`PayrollCredit` row, once saved, is never recomputed by any code path in this codebase.

---

## 8. Permission catalog (this document's endpoints)

| Code | Grants |
|---|---|
| `payroll.view_credits` | List/get payroll credits (§6.1) |
| `payroll.view_reports` | All four reports (§6.5) |
| `payroll.run_sweep` | Not covered in this document — lives on a different controller (`AdminPayrollSweepController`, attendance module) |
| `payroll.close_month` | All four month-close endpoints, **including the plain read** (§6.4) |
| `payroll.manage_anomalies` | List + resolve anomalies (§6.3) — one code for both read and the one write action |
| `deduction.view` | Get/list deductions (§6.2) |
| `deduction.create` | Create single/bulk deductions (§6.2) |
| `deduction.approve` | Decide a pending `CUSTOM` deduction (§6.2) |
| `payroll_rate.view` / `.create` / `.toggle_status` | Payroll rates (§6.6) |
| `payroll_setting.view` / `.create` / `.toggle_status` | Payroll settings (§6.7) |
| `pay_component.view` / `.create` / `.toggle_status` | Pay component catalog (§6.8) |
| `pay_component_statutory_mapping.view` / `.create` / `.toggle_status` | Statutory mappings (§6.8) — independent from the `pay_component.*` family above |
| `payroll.setup_view` | Read Payroll Setup: statutory categories and their history (§6.9); pay structures and settings use it too once they are built. Seeded by `V68`. Statutory **changes** need Super Admin — no code grants them |

None of these are auto-granted to any role — confirmed in every migration that seeds them. A super-admin
bypasses all of them (§2).

---

## Open Questions for the Backend Team

These are gaps, inconsistencies, or genuinely ambiguous points found directly in the source while writing
this document. None are guessed at or papered over — each is exactly what the code does today, flagged
because it may not be what the business actually wants.

1. **`GRACE_PERIOD_MIN_MINUTES` can never be (re-)created as `0` through the API**, even though the database
   explicitly allows it and the original seed row relies on exactly that value. `CreatePayrollRateRequest`'s
   `@DecimalMin("0.0001")` rejects `0` for every rate type, with no carve-out for this one — but migration
   `V53` deliberately narrowed the DB's own CHECK constraint to permit `rate_value = 0` only for this type
   ("no grace period" is a legitimate, strict company configuration). This looks like an unreviewed gap
   between the validation layer and the database layer, not an intentional restriction. (§6.6)

2. **A month can be fully closed while credits for that same company+month are still `HELD`.** Neither
   `close-earnings` nor `close-fully` check for `HELD` credits — they simply exclude them from their own
   queries rather than blocking. If a `HELD` credit later resolves to `OPEN` via the attendance sweep's
   trial-outcome logic (which never checks `PayrollMonthCloseState`), it becomes a plain `OPEN` credit dated
   inside an already-`FULLY_CLOSED` (terminal) month, with no further close action able to ever sweep it
   forward. Nothing in the code says whether this is an accepted, low-probability edge case (trials assumed
   to resolve well before full-close in practice) or a genuine gap. (§4, §6.4)

3. **All four report endpoints (payslip, earning calendar, salary sheet, ECR/ESIC file) are status-blind** —
   none of the underlying queries filter by `PayrollCreditStatus`. A `FORFEITED` credit (money the worker
   will never be paid) and a `HELD` credit (not yet payable, outcome still unknown) are both summed into
   report totals exactly like an ordinary `OPEN` credit. Confirmed deliberate per the service's own
   documented intent ("historical/current-period reports, not a month-close gate"), but worth an explicit
   product decision given these reports are presented as a worker's payslip / a company's salary register.
   (§4, §6.5)

4. **No row-level or company-level scoping exists anywhere in this module.** Any admin holding only
   `payroll.view_credits` (or `.view_reports`, or `.close_month`) can read or act on **any** company's or
   worker's data — there is no "this admin may only see their own assigned companies" concept today. Given
   no company-portal/worker-portal auth exists yet this may be acceptable for the current phase, but is
   worth an explicit confirmation given this is financial data. (§2, §6.1, §6.4, §6.5)

5. **`GET /payroll/credits`'s `creditDateFrom`/`creditDateTo` filter is all-or-nothing.** Supplying only one
   of the two bounds silently applies no date filter at all — no validation error, and no open-ended range
   either. Confirm whether a single bound should instead produce an open-ended filter. (§6.1)

6. **`GET /admin/deductions`'s own description claims a default sort of `createdAt,desc`, but the code has no
   `@PageableDefault` on this one endpoint** (every sibling list endpoint in this module does). Calling it
   with no `?sort=` returns database-decided order, not `createdAt,desc`. This looks like a missing
   annotation rather than intentional. (§6.2)

7. **ECR/ESIC file data returns a worker's UAN/ESIC numbers fully decrypted and unmasked**, a deliberate
   departure from the worker module's own masking convention (which normally requires a separate
   `workers.kyc.view_sensitive` permission). The reasoning in code is that both consumers are equally admin-only —
   but it means any admin holding only `payroll.view_reports` (without `workers.kyc.view_sensitive`) sees these
   numbers in the clear, which is worth an explicit security sign-off given this codebase's own
   resource-level-authorization standard for KYC/statutory data. (§6.5)

8. **The documented auth model says a super-admin's authorities contain `"*"` or `SUPER_ADMIN`** — but the
   actual bean behind every `@PreAuthorize` check in this module (`shared.security.PermissionChecker.has()`)
   only ever compares against the literal string `SUPER_ADMIN`. There is no `"*"` wildcard handling anywhere
   in that class. It's possible a separate JWT-claims-mapping step converts a `"*"` claim into the
   `SUPER_ADMIN` authority before it reaches this bean, but that was not traced in this pass — flagging
   rather than asserting either way. (§2)

9. **Bulk-status endpoints are not truly all-or-nothing-safe nor truly independent.** Every bulk-status
   action across this module (rates, settings, pay components, mappings) runs its whole id loop inside
   **one single transaction**, catching only `ResourceNotFoundException` per item into `failures`. Any other
   failure mid-batch (e.g. the documented reactivation-uniqueness collision, or a concurrent-edit
   optimistic-lock conflict) would silently roll back every id's update in that call, not just the offending
   one — only partially matching each endpoint's own "partial success is normal" description. (§6.6–§6.8)

10. **`PayrollSplitCalculator.splitLowEarning`'s own code comment says it is "NOT wired into the live sweep
    (PIECE_RATE credit generation is deferred)"** — this is stale. `PayrollCreditService` demonstrably calls
    it directly for every `PIECE_RATE` day, and that class's own class-level documentation independently
    confirms PIECE_RATE credit generation is wired end-to-end. The actual code is authoritative here, not
    the one stale method comment — flagged so nobody relies on the comment instead of the verified behavior.
    (§5)

11. **Missing (not malformed) required query parameters on all four report endpoints produce `INTERNAL_ERROR`
    (500) instead of `VALIDATION_ERROR` (400)**, because `GlobalExceptionHandler` has no handler for Spring's
    `MissingServletRequestParameterException`. This is a pre-existing, codebase-wide gap (not unique to
    payroll), surfaced here because every report endpoint has two always-required parameters with no
    defaults. (§6.5)

12. **The statutory base used for every PF/ESIC/gratuity calculation is "Basic only" (plus the Sec 2.4
    50%-wage-test add-back)** — the credit engine's own code comment states this reading was hardcoded
    because the governing spec's own checkbox matrix for this rule is "corrupted/illegible in the source
    document", and includes its own hedge: *"CA to confirm: ESIC on basic assumes HRA and conveyance are
    excluded components."* This has not been confirmed by a chartered accountant per the code's own comment.
    This underlies every `employeePf`/`employeeEsic`/`employerPfTotal`/`employerEsic`/`gratuity` figure
    returned by this entire module — flagging rather than asserting it as settled, per this backend's own
    rule against inventing statutory/compliance figures. (§6.1)

13. **`DesignationSummary.maxDailyGrossPayCap()` is fetched by the credit engine but never actually checked**
    against a computed day's `grossEarning` — grep-confirmed zero references to it anywhere in the credit
    computation path. The cap is enforced only once, at vacancy-publish time, by a different module. Whether
    re-checking this cap at actual per-day credit-computation time is intentionally out of scope, or a
    latent gap (e.g. a `PIECE_RATE` day's `unitsCompleted` could push a real day's earning above a cap only
    checked once at publish time), was not resolved in the source and needs developer confirmation. (§6.1)

14. **`MISSING_UAN`/`MISSING_ESIC` de-duplication has no lock or unique constraint behind it, confirmed in
    code.** `PayrollCreditService.raiseWorkerAnomalyIfNotAlreadyOpen` only runs a plain
    `existsByWorkerIdAndAnomalyTypeAndResolvedFalse` check before `save`-ing a new anomaly, with no
    transaction-level lock around the check-then-save pair. The one supporting index
    (`idx_payroll_anomaly_worker_type_unresolved`) is a non-unique partial index — it speeds up the check but
    cannot prevent a race. Two concurrent credit computations for the same worker (e.g. two different
    assignments swept in parallel) could each pass the `exists` check before either commits, producing two
    open, duplicate worklist rows for the same worker+anomaly type. Whether this is an accepted,
    low-probability risk or needs a fix (e.g. a unique partial index, or a pessimistic lock around the
    check) was not resolved anywhere in the source. (§6.3)
