# ATW Admin API — Attendance Module

Reference for the admin frontend. Covers the Attendance module in full: online check-in/check-out, the
company grace-window/approval-mode setting, manual attendance entry, the forgotten-checkout flow, the two
independent approval tracks (day-level and PIECE_RATE units — **read §2.2 before building any approval
UI**), the daily/monthly attendance reports, leave applications, the interim EL-balance tool, and the
on-demand payroll-credit sweep trigger that consumes everything this module records (since payroll step 1f it
also records missed days as absences first and returns a result object — §4.6).

- **Base URL (local):** `http://localhost:8080`
- **API version:** every path below is under `/api/v1` (e.g. `/api/v1/admin/attendance/{id}/approve`).
- **Live, interactive docs:** Swagger UI at `/swagger-ui.html`, OpenAPI JSON at `/v3/api-docs`. This module
  spans four Swagger tags: **Admin - Attendance** (check-in/out, single record, company setting),
  **Admin - Attendance (Manual Entry & Reports)**, **Admin - Leave Applications**, and
  **Payroll - Credit sweep**.
- **Content type:** `application/json` for every request and response, **except** check-in and check-out,
  which are submitted as `multipart/form-data` (the response is still JSON).

> **Admin-console-only — this matters most for check-in/check-out.** There is no worker-facing or
> company-facing portal/login anywhere in this codebase yet. "Online check-in/check-out" names the
> *capture method* (a live photo plus optional GPS) — every single call to every endpoint in this document,
> including check-in/check-out, is made by an **admin**, from the admin console, on a worker's behalf. The
> API has no way to distinguish "the worker's own device" from "an admin's device."

---

## 1. Response envelope & error codes

Same envelope as every other module:

```jsonc
// success
{ "success": true, "data": { /* ... */ } }

// failure
{ "success": false, "error": {
    "code": "BUSINESS_RULE_VIOLATION",
    "message": "This row was already self-approved at creation (no other eligible admin existed) and needs no further approval.",
    "fieldErrors": null,
    "timestamp": "2026-12-05T10:15:00Z",
    "traceId": "0f8c...-correlation-id"
} }
```

Centrally-produced codes that can occur on **any** endpoint below, before your controller code is even
reached (produced by `GlobalExceptionHandler` or a security filter) — listed once here rather than
repeated in every table:

| Code | HTTP | When |
|---|---|---|
| `UNAUTHENTICATED` | 401 | Missing, invalid, or expired bearer token. |
| `SESSION_REVOKED` | 401 | The token's embedded security version no longer matches the admin's current one (e.g. their password changed since the token was issued), or the admin is no longer `ACTIVE`. |
| `MUST_CHANGE_PASSWORD` | 403 | Token is flagged "must change password" and this path isn't on the small always-allowed list (`/me`, `/change-password`) — **every** endpoint in this document is blocked while that flag is set. |
| `ACCESS_DENIED` | 403 | Authenticated, but missing the permission code named for that endpoint below (and not a super-admin). |
| `METHOD_NOT_ALLOWED` | 405 | Wrong HTTP verb for the path. |
| `NOT_FOUND` | 404 | Mistyped/unknown path — Spring's own routing-level 404, distinct from the endpoint-specific `RESOURCE_NOT_FOUND` below. |
| `MALFORMED_REQUEST` | 400 | JSON request body missing entirely or not parseable. |
| `UNSUPPORTED_MEDIA_TYPE` | 415 | Wrong `Content-Type` header for a JSON endpoint. |
| `INTERNAL_ERROR` | 500 | Unexpected server error — §7 item 1: a missing-but-required multipart part still surfaces as this instead of a clean `400`. (A missing required query parameter is a `400 VALIDATION_ERROR` since payroll step 1b.) |

None of this module's endpoints are rate-limited (the platform's rate limiter only guards the fixed
login/OTP/password-reset endpoint set, none of which live here).

Per-endpoint tables below list only the **endpoint-specific** codes layered on top of the above table:
typically `VALIDATION_ERROR` (400), `RESOURCE_NOT_FOUND` (404), `BUSINESS_RULE_VIOLATION` (422), and
`CONFLICT` (409).

> A super-admin bypasses every permission check below. **Precision note, grounded in the actual
> authorization code (`PermissionChecker`):** the bypass checks *only* for the literal granted authority
> string `SUPER_ADMIN` — there is no `"*"`-wildcard check anywhere in that class. None of this module's
> permission codes are auto-granted to any role by default (confirmed in every migration that seeds them) —
> a staff admin only has one if it was explicitly assigned via the Roles screen.

---

## 2. Shared concepts — read this first

### 2.1 One calendar day = one record; which day does a punch belong to?

`UNIQUE(vacancy_application_id, attendance_date)` is the single most load-bearing constraint in this
module — there is no half-day concept anywhere (a part day is still one record; since payroll step 1h it is paid by
its share of the shift, see `docs/payroll-api.md` credit type `DAY`). For a shift that crosses midnight, the **whole shift
belongs to the date it started**, not the date it ends: a check-in occurring before today's own scheduled
shift-end time-of-day is attributed to **yesterday's** still-open shift; everything else (including the
unusual early-morning "dead window" before today's shift has even started) is attributed to **today**. The
same rule governs the scheduled shift-end instant used by the forgotten-checkout flow (§4.2) and the
`FORGOTTEN_CHECKOUT` editing ceiling (§4.2's `/approve`).

### 2.2 The TWO independent approval tracks — do not conflate them

Every `Attendance` row carries two *completely separate* maker-checker tracks that happen to reuse the
same underlying `ApprovalStatus` Java enum (`NOT_REQUIRED` / `PENDING_APPROVAL` / `APPROVED` /
`SELF_APPROVED`) for two *different* JSON fields, driven by two *different* sets of endpoints. This is the
single easiest thing to get wrong when building an attendance approval screen.

| | Day-level approval | PIECE_RATE units approval |
|---|---|---|
| JSON fields (on `AttendanceReportRowResponse`, i.e. also the `row` inside `ManualAttendanceResponse`) | `approvalStatus`, `approvalReason` | `unitsCompleted`, `unitsApprovalStatus` |
| Applies to | **every** attendance row | **only** a `PIECE_RATE` assignment's `PRESENT` day — and only once a units figure has been recorded at least once (both fields are `null` until then) |
| Permission codes | `attendance.manual_entry` (record) / `attendance.approve` (approve) | Same two codes, reused — there is no dedicated `attendance.units_*` permission in the catalog |
| Set to `PENDING_APPROVAL` by | Online check-in/check-out (late-arrival / overtime / week-off-work, only when the company's matching mode is `MANUAL` — §4.1), `POST /manual-entry`(`/bulk`), `POST /{id}/forgotten-checkout` | `POST /{id}/units` |
| Resolved (accepted) by | `POST /{id}/approve` | `POST /{id}/units/approve` |
| Self-approval shortcut (§2.3) applies? | Yes, for manual-entry/bulk — **but never for a forgotten-checkout row**, and never for a row the online-punch engine itself routes to pending | Yes, every single time `POST /{id}/units` is called |
| Re-recording behavior | `POST /manual-entry` again resets approval back to `PENDING_APPROVAL` (or a fresh `SELF_APPROVED`) | `POST /{id}/units` again **unconditionally** overwrites the figure and resets status to `PENDING_APPROVAL` — even if it was already `(SELF_)APPROVED`. This track can cycle repeatedly; the day-level track cannot. |
| Reject/decline action | **None exists.** `ApprovalStatus` has no `REJECTED` value for attendance rows — only an accept (`/approve`). Contrast with leave applications (§4.5), which do have an explicit reject. | Same — no reject action, and (unlike `/approve`) no editable-amount parameter either; a correction is a fresh `POST /{id}/units` call. |
| Who resolved it, visible via the API? | Yes — `ManualAttendanceResponse.approvedBy` (resolved display name) | **No.** `unitsRecordedByAdminId`/`unitsApprovedByAdminId`/`unitsApprovedAt` exist on the underlying entity but are not exposed by any response DTO — see §7. |
| Gates the payroll sweep (§4.6)? | Yes — a `PENDING_APPROVAL` day stops the sweep for that assignment (and every later day on it, Salary week-offs included, since the walk never skips ahead). The sweep lists it in `waiting[]` with reason `APPROVAL_PENDING` | Yes, but **only** for a `PRESENT` `PIECE_RATE` day — `null` or `PENDING_APPROVAL` units also stop that day and everything after it; listed in `waiting[]` with reason `UNITS_PENDING` |

Both tracks independently resolve to `SELF_APPROVED` (never plain `APPROVED`) at the moment of recording,
under the identical rule — see §2.3. `SELF_APPROVED` and `APPROVED` are kept as distinct, permanent values
specifically so it stays knowable afterward whether a genuinely different admin ever reviewed the entry.

### 2.3 Self-approval ("maker-checker") shortcut

A manual entry or a units figure ordinarily needs a **different** admin to approve it. To avoid
deadlocking a record forever on a single-admin deployment, the service checks — immediately after
recording, inside the same request — whether any admin *other than the one who just recorded it* currently
holds `attendance.approve` (directly, or because they are a super-admin). If nobody else is eligible, the
row/figure is stamped `SELF_APPROVED` right away instead of `PENDING_APPROVAL`, and a later call to
`/approve` (or `/units/approve`) on it is rejected with `422 BUSINESS_RULE_VIOLATION` ("needs no further
approval"). **This check only asks whether someone else is eligible — it never checks whether the recorder
themselves holds `attendance.approve`**, so an admin who only has `attendance.manual_entry` can still end
up with their own entry self-approved under their own id if nobody else on the platform is eligible.

---

## 3. Shared response & request shapes

Defined once here; each endpoint in §4 just names which of these it uses and what is specifically
populated/null for that particular call.

### 3.1 `AttendanceResponse` — full raw-fact row

Returned by check-in, check-out, and `GET /{id}` **only** — deliberately **not** shared with the report
row shape below (§3.4): two differently-shaped halves of this module were originally built concurrently
over the same table, and the split is kept rather than merged, per the code's own comment, "to avoid any
ambiguity."

```jsonc
{
  "id": "uuid", "vacancyApplicationId": "uuid", "attendanceDate": "2026-12-05",
  "status": "PRESENT",            // PRESENT | ON_LEAVE_PAID | ABSENT_EXCUSED | ABSENT_UNEXCUSED
  "entryMethod": "ONLINE_PUNCH",  // ONLINE_PUNCH | MANUAL | SYSTEM_DERIVED
  "checkInAt": "2026-12-05T03:31:00Z", "checkInLatitude": 19.07, "checkInLongitude": 72.87,
  "checkInMockLocation": false, "checkInDeviceId": "device-123",
  "checkInFaceVerified": true, "checkInFaceScore": 0.92,
  "checkOutAt": null, "checkOutLatitude": null, "checkOutLongitude": null,
  "checkOutMockLocation": false, "checkOutDeviceId": null,
  "checkOutFaceVerified": null, "checkOutFaceScore": null,
  "overtimeMinutes": null,
  "approvalStatus": "NOT_REQUIRED", "approvalReason": null,
  "approvedByAdminId": null, "approvedAt": null,
  "recordedByAdminId": null,       // only ever set on a MANUAL row — an ONLINE_PUNCH row always leaves this null
  "createdAt": "2026-12-05T03:31:00Z"
}
```

GPS/mock-location/device-id/face fields are raw, **unvalidated** facts — never used to block anything (no
real geofencing exists yet). `unitsCompleted`/`unitsApprovalStatus` are **not** on this DTO at all (see
§3.4 for where they do appear).

### 3.2 `AttendanceSettingResponse` / `UpdateAttendanceSettingRequest`

```jsonc
// AttendanceSettingResponse
{
  "companyId": "uuid", "graceMinutes": 30,
  "lateArrivalApprovalMode": "AUTO", "overtimeApprovalMode": "AUTO", "weekOffWorkApprovalMode": "AUTO",
  "effectiveFrom": null,      // null when companyOverride is false
  "companyOverride": false    // false = every field above is the platform default, not a company customization
}
```

```jsonc
// UpdateAttendanceSettingRequest — request body of the PUT
{ "graceMinutes": 30, "lateArrivalApprovalMode": "MANUAL", "overtimeApprovalMode": "AUTO", "weekOffWorkApprovalMode": "AUTO" }
```

There is deliberately no `effectiveFrom` field on the request — a change always takes effect from tomorrow,
computed server-side (§4.1).

### 3.3 `ManualAttendanceResponse` — full detail after a manual-entry / forgotten-checkout / approve / units action

```jsonc
{
  "row": { /* AttendanceReportRowResponse, §3.4 */ },
  "recordedBy": { "id": "uuid", "name": "Rahul Prajapat", "userType": "ADMIN" },  // ActorRef, nullable
  "approvedBy": null,          // ActorRef, null until the DAY-LEVEL row is approved (see §2.2)
  "adjustments": [
    { "id": "uuid", "fieldName": "check_out_at", "oldValue": "2026-12-05T13:00:00Z",
      "newValue": "2026-12-05T12:40:00Z", "changedBy": { "id": "uuid", "name": "...", "userType": "ADMIN" },
      "reason": null, "createdAt": "2026-12-05T14:00:00Z" }
  ]
}
```

`ActorRef` (`{id, name, userType}`) is this codebase's shared "who did this" shape; `userType` is one of
`ADMIN` / `SYSTEM` / `COMPANY` (only `ADMIN` is ever produced anywhere in this module). `recordedBy`/
`approvedBy` are plain `null` (never a `"System"` placeholder) when nobody has recorded/approved yet — read
`null` here as "pending", not "automatic". `adjustments[].reason` is **always** `null` today — the column
and field exist, but nothing in this module's current code ever populates it (see §7).

### 3.4 `AttendanceReportRowResponse` — one attendance row in a report, or embedded as `ManualAttendanceResponse.row`

```jsonc
{
  "id": "uuid", "vacancyApplicationId": "uuid", "workerId": "uuid",
  "workerCode": "W-10234", "workerName": "Asha Devi",
  "attendanceDate": "2026-12-05", "status": "PRESENT", "entryMethod": "MANUAL",
  "checkInAt": "2026-12-05T09:05:00Z", "checkOutAt": "2026-12-05T17:00:00Z",
  "checkOutPrefilled": false, "overtimeMinutes": null,
  "approvalStatus": "PENDING_APPROVAL", "approvalReason": "MANUAL_ENTRY",
  "bulkEntry": false,
  "unitsCompleted": null, "unitsApprovalStatus": null    // PIECE_RATE-only — see §2.2
}
```

`workerCode`/`workerName` fall back to the literal string `"Unknown worker"` (never an error) if the
worker record can no longer be resolved. See §6 for exactly how this one DTO is (and is not) shared across
endpoints.

### 3.5 Manual-entry / approve / units request bodies

```jsonc
// RecordManualAttendanceRequest — body of POST /manual-entry
{ "vacancyApplicationId": "uuid", "attendanceDate": "2026-12-04", "checkInAt": "2026-12-04T09:00:00Z", "checkOutAt": "2026-12-04T17:00:00Z" }

// BulkRecordManualAttendanceRequest — body of POST /manual-entry/bulk; one shared date/time applied to every id
{ "vacancyApplicationIds": ["uuid", "uuid"], "attendanceDate": "2026-12-04", "checkInAt": "2026-12-04T09:00:00Z", "checkOutAt": "2026-12-04T17:00:00Z" }

// ApproveAttendanceRequest — body of POST /{id}/approve; the body itself is required, every field inside is optional
{ "editedCheckOutAt": null }

// RecordUnitsCompletedRequest — body of POST /{id}/units
{ "unitsCompleted": 42.50 }
```

### 3.6 Leave & EL-balance shapes

```jsonc
// ApplyLeaveRequest — body of POST /leave-applications
{ "vacancyApplicationId": "uuid", "leaveDate": "2026-12-20" }

// DecideLeaveRequest — body of POST /leave-applications/{id}/decide
{ "approved": true }

// LeaveApplicationResponse
{
  "id": "uuid", "vacancyApplicationId": "uuid", "workerId": "uuid",
  "workerCode": "W-10234", "workerName": "Asha Devi",
  "leaveDate": "2026-12-20", "appliedAt": "2026-12-05T10:00:00Z",
  "status": "PENDING",            // PENDING | APPROVED | REJECTED | SILENTLY_APPROVED
  "decidedBy": null, "decidedAt": null,
  "elApplied": false
}

// AdjustElBalanceRequest — body of PUT /leave-applications/el-balance
{ "workerId": "uuid", "companyId": "uuid", "elDaysAccrued": 12.00 }

// WorkerElBalanceResponse
{ "workerId": "uuid", "companyId": "uuid", "elDaysAccrued": 12.00, "elDaysUsed": 3.00, "elDaysAvailable": 9.00 }
```

### 3.7 `BulkActionResult` / `PageResponse<T>`

```jsonc
// BulkActionResult — returned 200 OK regardless of how many items failed
{ "successCount": 4, "failures": [ { "id": "uuid", "reason": "checkOutAt cannot be before checkInAt." } ] }

// PageResponse<T> — standard paginated envelope used by every paginated list endpoint in this module
{ "content": [ /* T[] */ ], "page": 0, "size": 20, "totalElements": 57, "totalPages": 3, "first": true, "last": false }
```

---

## 4. Endpoints

### 4.1 Online check-in / check-out, single record, company setting — `AdminAttendanceController`

Base path `/api/v1/admin/attendance`.

#### POST `/{vacancyApplicationId}/check-in`

**Permission:** `attendance.record`

Multipart form-data (**not** JSON) — no DTO backs this, so there is **no Bean Validation layer at all**
here, just plain `@RequestParam` bindings:

| Part | Type | Required | Notes |
|---|---|---|---|
| `file` | file | **yes** | Live reference photo, 1:1-verified against the assigned worker via the face-auth module. |
| `latitude` / `longitude` | number | no | Raw GPS, stored as-is — never validated (no geofencing exists yet). |
| `mockLocation` | boolean | no, default `false` | Device-reported mock-location flag. |
| `deviceId` | string | no | Free-text device identifier. |

**Response:** `ApiResponse<AttendanceResponse>` (§3.1), `entryMethod: "ONLINE_PUNCH"`, `status: "PRESENT"`.
**Status: 200 OK.**

Business rules (checked in this exact order):
1. `vacancyApplicationId` must resolve to a currently **ACTIVE** assignment (accepted, not yet ended).
2. No already-open check-in (a prior check-in on this assignment with no check-out yet) may exist.
3. The photo must 1:1-match the assigned worker — runs *after* #2, so a duplicate/mis-pointed request
   fails fast without wasting a face-auth call.
4. No attendance row may already exist for the resolved `attendanceDate` (§2.1).

Routes straight to `PENDING_APPROVAL`/`LATE_ARRIVAL_MANUAL_MODE` if the check-in is beyond the company's
grace window (§4.1 `GET /settings`) **and** `lateArrivalApprovalMode=MANUAL`; else to
`PENDING_APPROVAL`/`WEEK_OFF_WORK_MANUAL_MODE` if `attendanceDate` falls on one of the vacancy's configured
week-off days **and** `weekOffWorkApprovalMode=MANUAL`. Late-arrival wins if both apply the same day (one
`approvalReason` column can hold only one value).

| Code | HTTP | Why |
|---|---|---|
| `RESOURCE_NOT_FOUND` | 404 | Unknown `vacancyApplicationId`. |
| `BUSINESS_RULE_VIOLATION` | 422 | Assignment not currently active; an open check-in already exists; face verification did not match (the face-auth service may itself reject the photo for quality/liveness — surfaced identically); an attendance row for the resolved date already exists. |
| `VALIDATION_ERROR` | 400 | Uploaded file unreadable (an `IOException` while reading its bytes); `latitude`/`longitude` sent as a non-number. |
| `CONFLICT` | 409 | Rare race: two concurrent check-ins for the same assignment/date both pass every check above before either commits — the database's `UNIQUE(vacancy_application_id, attendance_date)` constraint rejects the loser. |
| `INTERNAL_ERROR` | 500 | **Gap, not by design:** omitting the required `file` part entirely has no dedicated handler anywhere in this codebase — see §7. |

#### POST `/{vacancyApplicationId}/check-out`

**Permission:** `attendance.record`

Same multipart shape as check-in (above) — no attendance id or date is supplied; the one currently-open
punch for this assignment is resolved automatically (this also transparently handles a midnight-crossing
shift, since its `attendanceDate` was already fixed at check-in time).

**Response:** `ApiResponse<AttendanceResponse>` — same DTO, now with every `checkOut*` field populated and
`overtimeMinutes` possibly set. **Status: 200 OK.**

Business rules — the four exact outcomes:
1. Checked out before/at scheduled shift-end, or within the grace window after it → no overtime.
2. Beyond grace, but overtime isn't allowed for this vacancy, or the vacancy has no locked pay terms on
   the attendance date, or Overtime Pay's "starts after" hours aren't reached → still no overtime.
3. Beyond grace **and** overtime allowed **and** minutes-past-shift-end ≥ Overtime Pay's "starts after"
   hours × 60 → `overtimeMinutes` = the **full** minutes past shift-end (not just the threshold). Since
   payroll redesign step 1e the hours come from the vacancy's pay terms in force on the attendance date
   (locked at publish, `docs/payroll-api.md` §6.12), no longer from a vacancy column.
4. If overtime applies **and** the company's `overtimeApprovalMode=MANUAL` **and** this row is not
   *already* pending for a different reason set at check-in → routes to
   `PENDING_APPROVAL`/`OVERTIME_MANUAL_MODE`.

`status` never flips away from `PRESENT` at check-out — there is no "left early = absent" concept anywhere
in this module.

| Code | HTTP | Why |
|---|---|---|
| `RESOURCE_NOT_FOUND` | 404 | Unknown `vacancyApplicationId`. |
| `BUSINESS_RULE_VIOLATION` | 422 | No open check-in to complete on this assignment; face verification did not match. |
| `VALIDATION_ERROR` | 400 | Unreadable file; non-numeric latitude/longitude. |
| `CONFLICT` | 409 | Theoretically possible `@Version` optimistic-lock conflict, though the row lock used to find the open punch is the primary concurrency guard here. |
| `INTERNAL_ERROR` | 500 | Same missing-`file`-part gap as check-in — see §7. |

#### GET `/{id}`

**Permission:** `attendance.view`

Path var `id` — the attendance row id. **Response:** `ApiResponse<AttendanceResponse>` — the **same**
full-detail DTO check-in/check-out return (not the lighter report-row shape, §3.4/§6). Plain lookup with no
filtering by `entryMethod` — returns any row (`ONLINE_PUNCH`, `MANUAL`, or `SYSTEM_DERIVED`); GPS/face
fields are simply null for a non-online row. **Status: 200 OK.**

| Code | HTTP | Why |
|---|---|---|
| `RESOURCE_NOT_FOUND` | 404 | Unknown attendance id. |
| `VALIDATION_ERROR` | 400 | `id` is not a valid UUID. |

#### GET `/settings/{companyId}`

**Permission:** `attendance.view`

**Response:** `ApiResponse<AttendanceSettingResponse>` (§3.2) — the company's own customized row if one is
effective **as of today**, else a synthesized platform default (currently seeded as 30 minutes grace, mode
`AUTO` for all three conditions — the grace minutes come from the Payroll Setting
`GRACE_PERIOD_DEFAULT_MINUTES` (`docs/payroll-api.md` §6.6), admin-editable data, not a hardcoded constant, so
confirm the live values before assuming them in UI copy). **Status: 200 OK.** Never 404s for an unknown
`companyId` — this read path is coded to never throw.

| Code | HTTP | Why |
|---|---|---|
| `VALIDATION_ERROR` | 400 | `companyId` is not a valid UUID. |

#### PUT `/settings/{companyId}`

**Permission:** none of the `attendance.*` codes — requires **`SUPER_ADMIN` specifically**. Holding
`attendance.approve` or any other `attendance.*` permission does **not** pass this check (same precedent as
the designation gross pay cap and the payroll designation statutory switches — this changes pay-adjacent,
platform-wide behavior for a company, not a routine `attendance.*`-scoped action).

**Request:** `UpdateAttendanceSettingRequest` (§3.2) — `graceMinutes` (`@Min(0)`), the three `ApprovalMode`
fields (`@NotNull`). No `effectiveFrom` field — deliberate, see below.

**Response:** `ApiResponse<AttendanceSettingResponse>` (`companyOverride` always `true`). **Status: 200 OK.**

Business rules:
- Always takes effect from **tomorrow** relative to the server clock — never today, never a caller-chosen
  date.
- `graceMinutes` must additionally fall inside an admin-configured, effective-dated platform range (today
  seeded 0–60 minutes) — checked by the service, not expressible as a fixed Bean Validation constant.
- If a row is already scheduled for that same "tomorrow" (the admin changed their mind twice in one day),
  this **edits that row in place** rather than inserting a second one.

| Code | HTTP | Why |
|---|---|---|
| `VALIDATION_ERROR` | 400 | Bean Validation (`graceMinutes < 0`, a null `ApprovalMode`); unknown `companyId` (**note:** this maps to `400 VALIDATION_ERROR`, *not* `404 RESOURCE_NOT_FOUND` — inconsistent with how most other "unknown parent id" checks elsewhere in this codebase behave, see §7); `graceMinutes` outside the platform-configured allowed range. |
| `MALFORMED_REQUEST` | 400 | Missing/unparseable JSON body. |
| `CONFLICT` | 409 | Plausible on a genuine concurrent double-submit hitting the `@Version` optimistic lock on the row being edited in place. |

---

### 4.2 Manual entry, forgotten check-out & day-level approval — `AdminAttendanceApprovalController`

Same base path, `/api/v1/admin/attendance` — a separate controller class from §4.1 (Swagger tag
**Admin - Attendance (Manual Entry & Reports)**), with no routing conflict (different sub-paths). Read
§2.2/§2.3 before this section.

#### POST `/manual-entry`

**Permission:** `attendance.manual_entry`

**Request:** `RecordManualAttendanceRequest` (§3.5) — `vacancyApplicationId`/`attendanceDate`/`checkInAt`
required, `checkOutAt` optional (the shift may still be ongoing).

**Response:** `ApiResponse<ManualAttendanceResponse>` (§3.3). **Status: 200 OK.**

Business rules:
- Creates a new row for `(vacancyApplicationId, attendanceDate)`, or **corrects** an existing one for that
  same pair — `entryMethod` is unconditionally re-stamped `MANUAL` even if the row started as
  `ONLINE_PUNCH` or a resolved `FORGOTTEN_CHECKOUT`.
- `status` is always forced to `PRESENT` — there is no "manually record an absence" concept via this
  endpoint.
- A correction resets day-level approval back to `PENDING_APPROVAL`/`MANUAL_ENTRY` (or a fresh
  `SELF_APPROVED`) and clears any prior `approvedByAdminId`/`approvedAt` — re-recording is a brand-new
  approval-worthy event, never an amendment of the old decision.
- If the row being corrected is currently `FORGOTTEN_CHECKOUT` and a new `checkOutAt` is supplied, it can
  never be later than the vacancy's own scheduled shift-end (the same ceiling `/approve` enforces —
  applied here too so this endpoint can't be used to route around it).
- Self-approval shortcut applies (§2.3). `bulkEntry` is always `false` on a row created here.

| Code | HTTP | Why |
|---|---|---|
| `VALIDATION_ERROR` | 400 | Missing required field; `attendanceDate` in the future; `checkOutAt` before `checkInAt`. |
| `RESOURCE_NOT_FOUND` | 404 | Unknown `vacancyApplicationId`. |
| `BUSINESS_RULE_VIOLATION` | 422 | Editing a `FORGOTTEN_CHECKOUT` row's check-out past the scheduled-shift-end ceiling. |
| `CONFLICT` | 409 | First-ever-insert race for a brand-new `(vacancyApplicationId, attendanceDate)` pair — nothing exists yet to lock, so the database's unique constraint is the only backstop (documented in the repository's own code as a known, accepted gap, not an oversight). |

#### POST `/manual-entry/bulk`

**Permission:** `attendance.manual_entry`

**Request:** `BulkRecordManualAttendanceRequest` (§3.5) — one shared date/check-in/check-out applied across
every listed `vacancyApplicationIds`.

**Response:** `ApiResponse<BulkActionResult>` (§3.7) — a count + failure list, **not** a per-item detail.
**Status: 200 OK, always** — regardless of how many individual items failed.

Business rules:
- The bulk sibling of `/manual-entry` — identical per-item validation/correction/self-approval rules,
  applied once per id.
- Each item runs in its **own** database transaction, not one shared transaction for the whole batch —
  partial success is the intended, normal outcome (a prior shared-transaction design was found to fail
  *every* item with an opaque error the moment any one item threw; fixed by isolating each item).
  Each resulting row is stamped `bulkEntry: true`.
- **Only** the module's own validation/business-rule/not-found exceptions are caught per item and turned
  into a `failures[]` entry. A lower-level database conflict on one item's own insert race (the same kind
  of race `/manual-entry` can hit) is **not** caught here and propagates out of the whole call, surfacing as
  a top-level `409 CONFLICT` for the **entire batch**, not a per-item failure entry.

| Code | HTTP | Why |
|---|---|---|
| `VALIDATION_ERROR` | 400 | Empty `vacancyApplicationIds`; missing `attendanceDate`/`checkInAt` at the request level. |
| `CONFLICT` | 409 | See the "not caught per item" note above — aborts the whole batch, not just the offending item. |

#### POST `/{attendanceId}/forgotten-checkout`

**Permission:** `attendance.mark_forgotten_checkout`

No request body — `attendanceId` path variable only. **Response:** `ApiResponse<ManualAttendanceResponse>`.
**Status: 200 OK.**

Business rules:
- A purely **explicit, trigger-agnostic** admin action — no scheduled sweep exists anywhere in this
  codebase to auto-flag a forgotten checkout; a day with an open check-in simply stays open indefinitely
  until an admin calls this.
- Pre-fills `checkOutAt` with the vacancy's own **scheduled** shift-end instant (never an observed time —
  by definition there is none), sets `checkOutPrefilled: true`, and **unconditionally** routes to
  `PENDING_APPROVAL`/`FORGOTTEN_CHECKOUT` — regardless of whatever state the row held before (including an
  already-`APPROVED` or `SELF_APPROVED` row being forced back to pending).
- `entryMethod` is deliberately left **unchanged** (stays `ONLINE_PUNCH` if the check-in was a real punch) —
  only the check-out side becomes a system stand-in.
- **Unlike every other recording action in this module, this one never runs the self-approval shortcut**
  (§2.3) — a forgotten-checkout row always lands `PENDING_APPROVAL` and always needs a genuinely different
  admin to approve it, even on a single-admin platform. No test in this codebase confirms this is
  intentional rather than an oversight — see §7.
- **Known, code-documented limitation:** the governing spec wants the company *owner* specifically to
  approve a forgotten checkout. No company-portal auth/owner concept exists yet, so any `attendance.approve`
  holder (other than the original recorder) can approve it for now, via the same `/approve` endpoint below.

| Code | HTTP | Why |
|---|---|---|
| `RESOURCE_NOT_FOUND` | 404 | Unknown `attendanceId`. |
| `BUSINESS_RULE_VIOLATION` | 422 | No check-in recorded at all on this row; the row already carries a real (non-prefilled) check-out. |

#### POST `/{attendanceId}/approve`

**Permission:** `attendance.approve`

**Request:** `ApproveAttendanceRequest` (§3.5) — the body itself is required (sending nothing →
`400 MALFORMED_REQUEST`), but every field inside it is optional; `{}` means "approve exactly as recorded."
**Not** annotated `@Valid` on the controller (harmless today only because the record carries no
constraints of its own — see §7).

**Response:** `ApiResponse<ManualAttendanceResponse>`. **Status: 200 OK.**

Business rules — rejected, in this exact order:
1. Row is already `SELF_APPROVED` → needs no further approval, ever.
2. Row is not currently `PENDING_APPROVAL` (covers `NOT_REQUIRED` and an already-`APPROVED` row).
3. The approving admin is the **same** admin who recorded the entry.

`editedCheckOutAt`, when supplied and different from the current value: for a `FORGOTTEN_CHECKOUT` row, it
may only move **down** (earlier) — never later than the vacancy's scheduled shift-end (rejected otherwise);
an ordinary `MANUAL_ENTRY` row carries no such ceiling. Every edit is logged as a new `AttendanceAdjustment`
(§3.3) *before* being applied — `reason` is always written `null` in this flow (see §7). Editing the
check-out does **not** clear `checkOutPrefilled` — that flag is permanent provenance, not a live "still a
guess" indicator. On success, `approvalStatus` becomes `APPROVED` (never `SELF_APPROVED` — that value is
only ever reachable at record time, §2.3). **There is no reject/decline action for attendance rows at
all** — see §2.2.

| Code | HTTP | Why |
|---|---|---|
| `MALFORMED_REQUEST` | 400 | Request body entirely missing/unparseable. |
| `RESOURCE_NOT_FOUND` | 404 | Unknown `attendanceId`. |
| `BUSINESS_RULE_VIOLATION` | 422 | Already `SELF_APPROVED`; not currently `PENDING_APPROVAL`; same admin as the recorder; a `FORGOTTEN_CHECKOUT` row's edited time is later than the scheduled shift-end. |

---

### 4.3 PIECE_RATE units-completed track

Read §2.2 first — this is a **separate** approval lane from §4.2's day-level approval, reusing the
`attendance.manual_entry`/`attendance.approve` permission codes (there is no dedicated
`attendance.units_*` permission anywhere in the catalog).

#### POST `/{attendanceId}/units`

**Permission:** `attendance.manual_entry`

**Request:** `RecordUnitsCompletedRequest` (§3.5) — `unitsCompleted` (`BigDecimal`,
`@NotNull @PositiveOrZero` — zero is a valid count, not just a positive one). Stored as `NUMERIC(10,2)`.

**Response:** `ApiResponse<ManualAttendanceResponse>` — `row.unitsCompleted`/`row.unitsApprovalStatus` now
populated/updated. **Status: 200 OK.**

Business rules:
- Only valid for a `PIECE_RATE` assignment's `PRESENT` day — rejects every other `vacancyType` and every
  non-`PRESENT` status.
- **Unconditionally overwrites** any previous figure for this day (treated as a correction) and **always**
  resets `unitsApprovalStatus` back to `PENDING_APPROVAL`, clearing any prior units approval — unlike the
  day-level track, this endpoint can be called repeatedly, cycling
  `PENDING_APPROVAL → (SELF_)APPROVED → PENDING_APPROVAL` again on every re-record.
- Self-approval shortcut applies (§2.3), evaluated **independently** of the day-level track, keyed on the
  **units** recorder's id.

| Code | HTTP | Why |
|---|---|---|
| `VALIDATION_ERROR` | 400 | `unitsCompleted` null or negative. |
| `RESOURCE_NOT_FOUND` | 404 | Unknown `attendanceId`. |
| `BUSINESS_RULE_VIOLATION` | 422 | The day's `status` is not `PRESENT`; the assignment's `vacancyType` is not `PIECE_RATE`. |

#### POST `/{attendanceId}/units/approve`

**Permission:** `attendance.approve`

No request body — `attendanceId` path variable only. **Response:** `ApiResponse<ManualAttendanceResponse>`.
**Status: 200 OK.**

Business rules — the exact units counterpart of `/approve` (§4.2), with the identical 3-way rejection order
(already self-approved → not pending → same admin), operating on `unitsApprovalStatus`/
`unitsApprovedByAdminId`/`unitsApprovedAt` instead. **Unlike `/approve`, there is no editable-amount
parameter at all** — a pure accept, no correction path (a correction can only be made by calling
`POST /{attendanceId}/units` again, which resets approval back to pending). This is the exact gate the
payroll sweep (§4.6) checks before ingesting a `PRESENT` `PIECE_RATE` day: `APPROVED` or `SELF_APPROVED`
both count as resolved; `null`/`PENDING_APPROVAL` blocks that day and every later day on the same
assignment.

| Code | HTTP | Why |
|---|---|---|
| `RESOURCE_NOT_FOUND` | 404 | Unknown `attendanceId`. |
| `BUSINESS_RULE_VIOLATION` | 422 | Units already `SELF_APPROVED`; units not currently `PENDING_APPROVAL` (covers never-recorded and already-`APPROVED`); approving admin is the same admin who recorded the units. |

---

### 4.4 Attendance reports

Both endpoints below live on the same controller as §4.2/§4.3.

#### GET `/reports/daily`

**Permission:** `attendance.view`

Query params: `attendanceDate` (**required**, ISO date), `vacancyApplicationId` / `vacancyId` / `companyId`
(all optional — most-specific wins, in that order), `status` (optional `AttendanceStatus`),
`approvalStatus` (optional — filters the **day-level** `approvalStatus` only; there is no equivalent filter
for `unitsApprovalStatus`), plus standard `page`/`size`/`sort`.

**Response:** `ApiResponse<PageResponse<AttendanceReportRowResponse>>` (§3.4, §3.7). **Status: 200 OK.**

Business rules:
- `attendanceDate` is logically required — this report is always exactly one calendar day, never "every
  row ever."
- An id filter that resolves to nothing (e.g. a vacancy/company with zero assignments) short-circuits to
  an **empty page**, never an error.
- Worker names and assignment context are batch-resolved once per page, never once per row.

| Code | HTTP | Why |
|---|---|---|
| `VALIDATION_ERROR` | 400 | Invalid `status`/`approvalStatus` enum literal. |
| `VALIDATION_ERROR` | 400 | `attendanceDate` omitted entirely: `Missing parameter 'attendanceDate'`. Spring's own parameter binding refuses it before the service's own "required" check runs (a 500 before payroll step 1b, §7). |

#### GET `/reports/monthly`

**Permission:** `attendance.view`

Query params: `vacancyApplicationId` (optional UUID) / `workerId` (optional UUID) — **exactly one** of the
two is required (enforced by the service, since both are genuinely optional at the HTTP-binding layer);
`month` (**required**, pattern `yyyy-MM`).

**Response:** `ApiResponse<List<AttendanceReportRowResponse>>` — a **plain list, not paginated** (bounded
by a calendar month's own day count, ≤31 rows), oldest first. **Status: 200 OK.**

Business rules:
- For a `workerId` filter, resolves **every** assignment the worker has ever held (not just a currently
  active one) — a worker who changed assignments mid-month sees both in the same grid.
- Unknown `vacancyApplicationId` → 404. Unknown `workerId` → an **empty list**, never an error — a
  documented asymmetry between the two filter modes.

| Code | HTTP | Why |
|---|---|---|
| `VALIDATION_ERROR` | 400 | Neither or both of `vacancyApplicationId`/`workerId` supplied — this specific check reliably reaches the service since both are genuinely optional at the binding layer. |
| `RESOURCE_NOT_FOUND` | 404 | `vacancyApplicationId` supplied but unknown. |
| `VALIDATION_ERROR` | 400 | `month` omitted entirely: `Missing parameter 'month'` (as `reports/daily`). |

---

### 4.5 Leave applications & EL balance — `AdminLeaveApplicationController`

Base path `/api/v1/admin/leave-applications`. No worker/company self-service exists — every endpoint
records/decides/adjusts something on a worker's behalf.

#### POST `/`

**Permission:** `leave_application.apply`

**Request:** `ApplyLeaveRequest` (§3.6) — both fields `@NotNull`. `leaveDate` is **deliberately not**
`@Future`-annotated: Bean Validation's `@Future` checks the JVM default clock/zone, not this application's
IST-zoned `Clock` bean, so "strictly in the future" is checked in the service instead, against the correct
clock.

**Response:** `ApiResponse<LeaveApplicationResponse>` (§3.6) — always `status: "PENDING"`,
`elApplied: false` on creation. **Status: 200 OK** (note: a creating `POST`, but still 200, not 201 — no
`@ResponseStatus` override exists on this or any controller in this module).

Business rules:
- `leaveDate` must be strictly after today.
- **Rejected if ANY application already exists for this exact `(vacancyApplicationId, leaveDate)` pair,
  regardless of that row's own status** — even a previously `REJECTED` one **permanently** blocks a new
  attempt for that same date. This is a plain, non-partial `UNIQUE` database constraint, not a refinement —
  there is no way to "try again" for a date once any application for it exists, decided or not.
- No cap on how many leave applications a worker may submit overall (across different dates).

| Code | HTTP | Why |
|---|---|---|
| `VALIDATION_ERROR` | 400 | Missing field; `leaveDate` not strictly in the future. |
| `RESOURCE_NOT_FOUND` | 404 | Unknown `vacancyApplicationId`. |
| `BUSINESS_RULE_VIOLATION` | 422 | An application (any status, including `REJECTED`) already exists for this assignment/date. |

#### POST `/{leaveApplicationId}/decide`

**Permission:** `leave_application.approve`

**Request:** `DecideLeaveRequest` (§3.6) — a **bare, unvalidated** `boolean approved` with zero Bean
Validation annotations; the controller does not mark this `@RequestBody` as `@Valid` either (there is
nothing for it to check). **A JSON body that omits `approved` entirely silently deserializes to `false` —
i.e. a rejection — rather than erroring.** Confirm this is acceptable before relying on an omitted field
meaning anything other than "reject" — see §7.

**Response:** `ApiResponse<LeaveApplicationResponse>`. **Status: 200 OK.**

Business rules:
- Rejected if not currently `PENDING` (already decided, or already silently-approved by an on-demand
  resolver that, as of this pass, is not wired to any scheduler or endpoint — see §7).
- `approved: true` → `status: APPROVED`, `decidedBy`/`decidedAt` populated, **then** EL is consumed if (and
  only if) the owning assignment is a `SALARY` vacancy **and** the worker has EL balance remaining at that
  company: draws down exactly 1 day (a leave application is always exactly one calendar day) and sets
  `elApplied: true`. `DAILY`/`HOURLY`/`PIECE_RATE` vacancies, or a `SALARY` vacancy with zero balance, leave
  `elApplied: false` — unpaid, but still "applied", never treated as an unannounced absence.
- `approved: false` → `status: REJECTED`; `elApplied` stays `false` permanently.

| Code | HTTP | Why |
|---|---|---|
| `RESOURCE_NOT_FOUND` | 404 | Unknown `leaveApplicationId`. |
| `BUSINESS_RULE_VIOLATION` | 422 | Application is not currently `PENDING`. |
| `MALFORMED_REQUEST` | 400 | Missing/unparseable JSON body. |
| `VALIDATION_ERROR` | 400 | Malformed UUID in the path. |

#### GET `/`

**Permission:** `leave_application.view`

Query params: `vacancyApplicationId` (**required**, no default), plus standard `page`/`size`/`sort`.

**Response:** `ApiResponse<PageResponse<LeaveApplicationResponse>>` — every leave application **ever**
recorded against this one assignment, newest first by default; no status or date-range filter exists on
this endpoint. **Status: 200 OK.**

| Code | HTTP | Why |
|---|---|---|
| `RESOURCE_NOT_FOUND` | 404 | Unknown `vacancyApplicationId`. |
| `VALIDATION_ERROR` | 400 | Malformed UUID. |
| `VALIDATION_ERROR` | 400 | `vacancyApplicationId` omitted entirely: `Missing parameter 'vacancyApplicationId'` (since payroll step 1b; it was a 500 before, §7). |

#### GET `/el-balance`

**Permission:** `leave_application.el_balance_manage`

Query params: `workerId`, `companyId` (both **required**, no defaults).

**Response:** `ApiResponse<WorkerElBalanceResponse>` (§3.6) — `0/0/0` if no balance row has ever been
created for this pair (never an error; "no balance recorded" and "zero balance" are the same thing to a
caller). Does **not** itself validate that `workerId`/`companyId` refer to real rows (unlike the `PUT`
below) — an arbitrary/nonexistent pair simply returns zero. **Status: 200 OK.**

| Code | HTTP | Why |
|---|---|---|
| `VALIDATION_ERROR` | 400 | Malformed UUID. |
| `VALIDATION_ERROR` | 400 | `workerId`/`companyId` omitted entirely: `Missing parameter '{name}'` (as above). |

#### PUT `/el-balance`

**Permission:** `leave_application.el_balance_manage`

**Request:** `AdjustElBalanceRequest` (§3.6) — all three fields `@NotNull`, `elDaysAccrued`
`@DecimalMin("0")`.

**Response:** `ApiResponse<WorkerElBalanceResponse>`. **Status: 200 OK.**

Business rules:
- Sets `elDaysAccrued` **directly** — an explicitly interim stand-in for a real accrual engine that does
  not exist yet; read every balance as "as of the last time an admin manually updated it."
- Validates `workerId`/`companyId` each refer to a real, existing row (**note:** both failures map to
  `400 VALIDATION_ERROR`, *not* `404` — inconsistent with `POST /` above throwing `404` for an unknown
  `vacancyApplicationId`; see §7).
- Rejected if the new `elDaysAccrued` would fall below `elDaysUsed` already recorded for that pair.
- Creates a fresh zero/zero balance row on first use for a pair that has never had one.
- `elDaysUsed` can **never** be set through this endpoint — it only ever changes via an approved or
  silently-approved leave application drawing it down (`POST .../decide`).

| Code | HTTP | Why |
|---|---|---|
| `VALIDATION_ERROR` | 400 | Missing/negative `elDaysAccrued`; unknown `workerId`; unknown `companyId`; new accrued value would fall below days already used. |
| `MALFORMED_REQUEST` | 400 | Missing/unparseable JSON body. |

---

### 4.6 Payroll credit sweep trigger — `AdminPayrollSweepController`

#### POST `/api/v1/admin/payroll/credits/sweep`

**Permission:** `payroll.run_sweep` — a **payroll**-module permission code, not an `attendance.*` one, even
though this endpoint is hosted inside the attendance module's admin API (an acyclic-dependency placement
decision in the backend's architecture, not a documentation error).

> **Changed in payroll redesign step 1f (21 Dec 2026) — breaking:** the response is now an **object**
> (`PayrollSweepResponse`), not a bare integer; the sweep runs the attendance close-out first; it credits up
> to **yesterday**; it now reports failures and waiting days instead of hiding them; and it keeps visiting an
> assignment until it is **settled** (also after the assignment ended). Credits are worked out by the new
> payroll engine (`docs/payroll-api.md` §5, plan `docs/payroll-redesign-plan.md` §18 AI-19).

No request body, no path or query parameters at all. **Response:** `ApiResponse<PayrollSweepResponse>`.
**Status: 200 OK** — also when some assignments failed or are waiting (they are listed in the body).

| Field | Type | Meaning |
|---|---|---|
| `absencesRecorded` | int | absence rows the attendance close-out recorded first (past working days nobody checked in for, see "Step 1" below) |
| `assignmentsVisited` | int | assignments looked at: every accepted assignment whose payroll isn't settled yet |
| `daysProcessed` | int | employed days handed to payroll: worked days, and Salary week-offs paid as days off |
| `creditsCreated` | int | payroll credits saved (one day can make several: the day itself, week-off work, overtime) |
| `assignmentsSettled` | int | assignments settled in this run: finished (ended, or the vacancy's end date has passed), every employed day credited and no `HELD` trial credit left. The sweep stops visiting them |
| `problemCount` | int | assignments that failed in this run (all of them) |
| `problems[]` | `{vacancyApplicationId, message}` | the **first 100** failures, each with a reason the admin can act on |
| `waitingCount` | int | assignments whose walk stopped at a day that isn't final yet (all of them) |
| `waiting[]` | `{vacancyApplicationId, date, reason}` | the **first 100** of those: the first day that isn't final and what it is waiting for |

`waiting[].reason` values:

| Reason | The day... | What the admin does |
|---|---|---|
| `ATTENDANCE_MISSING` | is a working day of an **active** assignment with no attendance row at all (the close-out records absences up to yesterday, also a day missed before a later check-in, so this is rare: e.g. today's close-out failed for that assignment) | record the day (manual entry, §4.2) |
| `APPROVAL_PENDING` | waits for an admin's day-level approval (late arrival, manual entry, overtime, week-off work, forgotten check-out) | approve it (§4.2) |
| `CHECKOUT_MISSING` | is `PRESENT` but has no check-out yet | use the forgotten check-out flow (§4.2) |
| `UNITS_PENDING` | is a `PRESENT` Piece Rate day whose units are not recorded and approved yet | record / approve the units (§4.3) |
| `FIRST_DAY_PENDING` | is a Salary week-off before the worker's first attendance (e.g. the vacancy starts on a Sunday). It is paid once the worker has attended; a day-1 no-show gets nothing at all | nothing: the next run after day 1 pays it (or the no-show ends the assignment) |

Example (fictional ids):

```json
{
  "success": true,
  "data": {
    "absencesRecorded": 3,
    "assignmentsVisited": 42,
    "daysProcessed": 118,
    "creditsCreated": 131,
    "assignmentsSettled": 2,
    "problemCount": 1,
    "problems": [
      {
        "vacancyApplicationId": "a1111111-1111-4111-8111-111111111111",
        "message": "Payroll Settings are incomplete on 05-Oct-2026: set Normal working-day hours."
      }
    ],
    "waitingCount": 2,
    "waiting": [
      {"vacancyApplicationId": "a2222222-2222-4222-8222-222222222222", "date": "2026-10-05", "reason": "APPROVAL_PENDING"},
      {"vacancyApplicationId": "a3333333-3333-4333-8333-333333333333", "date": "2026-10-06", "reason": "CHECKOUT_MISSING"}
    ]
  }
}
```

> This is the **only** place attendance facts described in this document — check-ins, manual entries,
> units, and both approval tracks — actually become payroll credits. Nothing runs automatically yet; this
> endpoint must be called (no scheduler exists this round).

**Step 1 — attendance close-out first.** The run starts with the absence close-out
(`AttendanceService.closeOutMissedDays`): for every **active** assignment it records a `SYSTEM_DERIVED` row for
each past working day (not a week-off) with no punch, up to yesterday — `ABSENT_EXCUSED` when an approved
leave covers the day, otherwise `ABSENT_UNEXCUSED`. It starts the day after the assignment's **latest payroll
credit** — not after its newest attendance row, so a working day missed before a later check-in still gets its
absence — and never before the **first employed day**: the later of the day the worker was assigned and the
vacancy's start date (since step 1f — a worker assigned before the vacancy starts is not absent before it starts).
It can also **end** an assignment: a **day-1 no-show** (only while the worker has no attendance row at all — with a
later row a missed first day is an ordinary absence), or the auto-exit after `AUTO_EXIT_ABSENCE_DAYS` unexcused
absences in a row (seeded 3, counted on the newest rows). One assignment's close-out failing is logged and skipped;
the rest go on. `absencesRecorded` counts these rows.

**Step 2 — credits, assignment by assignment.** For every accepted assignment whose payroll isn't settled
(all dates in IST):

1. **Employed window.** From the first employed day to the vacancy's end date, or earlier to the **leaving day**
   of an ended assignment: a day-1 no-show has no employed day at all (no credits); an auto-exit ends on the
   absence that triggered it; any other ending (e.g. removed by the company) ends on the day it happened when
   the worker has an attendance row that day, else on the day before. The leaving day never depends on when
   the sweep happened to run.
2. **Days walked.** From the day after the latest credit (or the first employed day) up to **yesterday** or
   the end of the window, whichever comes first — today may still be going on, so it is never credited.
3. **Each day:**
   - `PRESENT`, checked out, day-level approval settled (and, for Piece Rate, units approved) → handed to
     payroll as a worked day. Payroll saves the day credit (`DAY`, or `SALARY_DAY` on a Salary vacancy), plus
     `WEEK_OFF_WORK` when the day is one of the vacancy's week-offs, plus `OVERTIME` when the vacancy allows
     overtime and overtime was recorded.
   - **Paid overtime** = the overtime minutes recorded at check-out, but never more than the time from the
     **scheduled shift end** to the check-out, and nothing when that time doesn't pass the check-out rule (more
     than the grace, at least Overtime Pay's "starts after" hours). A later manual edit of the check-out does not
     recompute the recorded overtime, so the sweep re-checks it against the check-out on file.
   - No row on a **week-off** → a paid day off (`SALARY_DAY`) on a **Salary** vacancy, so a full month pays the
     whole salary; nothing on other vacancy types. Exception: while the worker has **no attendance row at all**, a
     Salary week-off waits for day 1 (`FIRST_DAY_PENDING`) — day 1 may still be a no-show, which gets nothing.
   - `ABSENT_EXCUSED`, `ABSENT_UNEXCUSED`, `ON_LEAVE_PAID` → no credit (an EL leave day is paid later from the
     EL fund, Phase 2).
   - No row on a working day → on an **active** assignment the walk stops (`ATTENDANCE_MISSING`); on an
     **ended** assignment it counts as an unpaid absence and the walk goes on (the close-out never visits
     ended assignments).
   - A day that isn't final yet (see the `waiting[].reason` table) **stops the walk** for that assignment:
     nothing after it is credited until it is sorted out, and the next run picks up from there.
4. **Unpaid trial.** While an unpaid trial is not passed, payroll saves the credits as `HELD`. Once it is
   passed, the held credits are released (→ `OPEN`) before the walk.
5. **Finished and settled.** An assignment is finished once its window has ended (before today) and every day
   of it was walked — it ended, or its vacancy's end date passed. Then the trial is checked one last time:
   passed → release; not passed → the `HELD` credits are **forfeited** (also when the vacancy simply reached
   its end date). With no `HELD` credit left, the assignment is marked **settled** (`assignmentsSettled`) and
   later runs skip it. **Extending the vacancy's end date reopens** its not-ended assignments for payroll
   (forfeited credits stay forfeited). A vacancy reaching its end date does **not** end the assignment itself
   (no headcount or refill side effects).

Business rules:
- Platform-wide only — never scoped to one assignment or company; there is no identifier of any kind to
  pass in.
- Fully synchronous — the HTTP call blocks until every assignment has been visited; no job id, no
  202/polling pattern.
- **Safe to run again at any time:** a day is never credited twice (payroll's unique key per assignment, date
  and credit type). Each payroll call (one day's credits, a release, a forfeit) and the settle mark is its own
  transaction, so a failing day keeps the days before it.
- **Failures are reported, not hidden:** an assignment that fails is listed in `problems` and the run goes on
  with the others. A business reason keeps its own message — e.g. `No locked pay terms for this vacancy on
  05-Oct-2026: its pay terms start on the day it was published.`, `Payroll Settings are incomplete on
  05-Oct-2026: set {labels}.`, `The night shift window isn't set in Payroll Settings on 05-Oct-2026.`, a
  missing minimum wage, `The units for 05-Oct-2026 aren't approved yet.`, `The vacancy's shift has no paid
  hours (its lunch break is as long as the shift).`, or `Can't work out the day credit for 05-Oct-2026: …`. (Since
  step 1h a day with no minute inside the shift is not a problem: it simply earns no day credit, plan §18 AJ-8;
  a Piece Rate day still pays its approved units.) Anything unexpected reads
  `Unexpected error; see the server logs.` — database or constraint details never reach the response.
- `problems` and `waiting` list at most **100** entries each (the first ones met), so the response stays small
  even with thousands of assignments; `problemCount` and `waitingCount` always give the full numbers.
- A `0` in every count is a normal, successful result (nothing new to process).

| Code | HTTP | Why |
|---|---|---|
| `INTERNAL_ERROR` | 500 | Only when the run itself can't start or finish — e.g. the close-out step or the very first lookup of assignments fails. A failure inside one assignment is **not** an error response: it is listed in `problems`. |

---

## 5. Enum & state-machine reference

| Enum | Values | Where it's used |
|---|---|---|
| `AttendanceStatus` | `PRESENT`, `ON_LEAVE_PAID`, `ABSENT_EXCUSED`, `ABSENT_UNEXCUSED` | `status` on every attendance row. Check-in and manual entry produce `PRESENT`. `ABSENT_EXCUSED` / `ABSENT_UNEXCUSED` are written by the absence close-out, which (since payroll step 1f) runs as the first step of the payroll sweep (§4.6). `ON_LEAVE_PAID` is never written by anything today. Only `PRESENT` rows earn payroll credits (a Salary week-off with no row is paid too, §4.6). |
| `EntryMethod` | `ONLINE_PUNCH`, `MANUAL`, `SYSTEM_DERIVED` | `entryMethod`. `ONLINE_PUNCH` is "never overwrite" (preserved even by forgotten-checkout, §4.2); `MANUAL` is unconditionally re-stamped on every manual correction; `SYSTEM_DERIVED` marks the absence rows the close-out writes (first step of the payroll sweep, §4.6). |
| `ApprovalStatus` (day-level) | `NOT_REQUIRED`, `PENDING_APPROVAL`, `APPROVED`, `SELF_APPROVED` | `approvalStatus`. See §2.2 — do not conflate with the units track below. |
| `ApprovalReason` | `MANUAL_ENTRY`, `FORGOTTEN_CHECKOUT`, `LATE_ARRIVAL_MANUAL_MODE`, `OVERTIME_MANUAL_MODE`, `WEEK_OFF_WORK_MANUAL_MODE` | `approvalReason` — only ever non-null once `approvalStatus` has moved off `NOT_REQUIRED`. A single column, so only one reason is ever recorded even when more than one condition applies the same day (§4.1 check-in). |
| `ApprovalStatus` (units, same Java enum reused) | `null` (never recorded yet), `PENDING_APPROVAL`, `APPROVED`, `SELF_APPROVED` (`NOT_REQUIRED` never produced here) | `unitsApprovalStatus`. Same Java type as the day-level track, but a fully independent column — see §2.2. |
| `ApprovalMode` | `AUTO`, `MANUAL` | `lateArrivalApprovalMode` / `overtimeApprovalMode` / `weekOffWorkApprovalMode` on the company setting (§4.1). Platform default `AUTO` for all three. |
| `LeaveApplicationStatus` | `PENDING`, `APPROVED`, `REJECTED`, `SILENTLY_APPROVED` | `status` on a leave application. `SILENTLY_APPROVED` is kept distinct from `APPROVED` so the ledger can always tell an explicit decision apart from "nobody ever looked at it" — see §4.5's note that the resolver producing it isn't wired to anything yet. |

---

## 6. DTO reuse pattern in this module

This codebase's locked standard: a list and a single-get endpoint normally **share** one response DTO,
unless a heavier per-row cost justifies a split Summary/full pair. This module uses **both** patterns, in
different places — reported exactly as found, not assumed either way:

- **Genuinely shared:** `AttendanceReportRowResponse` backs *both* `GET /reports/daily` and
  `GET /reports/monthly` (§4.4) — one shape, no split, since every field is cheap to batch-resolve once per
  page/range. `LeaveApplicationResponse` likewise backs `POST /` (create), `POST /decide`, **and**
  `GET /` (list) — a three-way share, for the identical "cheap per page, not per row" reason.
- **Genuinely split:** `GET /{id}` (§4.1) does **not** share a DTO with the report-listing endpoints. It
  deliberately returns the same heavier, raw-fact `AttendanceResponse` that check-in/check-out return (full
  GPS/face/device detail per side, no worker name/code resolved) — a real split from
  `AttendanceReportRowResponse`, historically because two independently-built halves of this module once
  modeled the same table differently, kept apart ever since "to avoid any ambiguity."
- **A third pattern, not quite either label:** `AttendanceReportRowResponse` is also embedded verbatim as
  the `row` field inside `ManualAttendanceResponse` (§3.3) — the heavier envelope every
  manual-entry/forgotten-checkout/approve/units action returns, which adds resolved `recordedBy`/
  `approvedBy` actors and the adjustment audit trail. This *is* the "per-row cost justifies a split" case —
  one extra lookup is acceptable for a single mutated row, not for a whole report page — but note this
  controller has no classic single-`GET` endpoint of its own to pair it against at all.
- `AttendanceSettingResponse` and `WorkerElBalanceResponse` are each shared between their own `GET`/`PUT`
  pair — point lookups, not paginated lists, so the list-vs-view question doesn't really apply to either.

---

## 7. Open Questions for the Backend Team

1. **Missing required multipart parts surface as `500 INTERNAL_ERROR`, not `400`.** The central exception
   handler has no handler for Spring's own "missing multipart part" exception. This affects check-in/check-out's
   required `file` part. **Query parameters are fixed** (payroll step 1b): a missing `attendanceDate`
   (`GET /reports/daily`), `month` (`GET /reports/monthly`), `vacancyApplicationId` (`GET /leave-applications`)
   or `workerId`/`companyId` (`GET /leave-applications/el-balance`) now gives `400 VALIDATION_ERROR`
   `Missing parameter '{name}'`. The service-level "this is required" checks for them still can't be reached
   via HTTP, since Spring's own parameter binding refuses first. Frontend code must never omit the `file`
   part; the same one-handler fix would close it.
2. **`markForgottenCheckout` never runs the self-approval shortcut** (§2.3), unlike every other recording
   action in this module (§4.2) — a forgotten-checkout row always needs a genuinely different admin to
   approve it, even on a single-admin platform where every sibling action would self-approve. This is
   plausible as deliberate (the spec wants the company *owner*, never the flagger, to approve it) but has
   no test confirming intent either way.
3. **No way to see who recorded/approved a PIECE_RATE units figure, or when.** The day-level track exposes
   `ManualAttendanceResponse.approvedBy`/`recordedBy`; the units track's equivalent fields
   (`unitsRecordedByAdminId`/`unitsApprovedByAdminId`/`unitsApprovedAt`) exist on the underlying entity but
   are not surfaced by any response DTO found in this pass. Confirm whether that's intentional before a
   frontend assumes an audit trail exists for units the way it does for the day-level approval.
4. **Two inconsistent "unknown parent id" status codes inside this same module:**
   `PUT /attendance/settings/{companyId}` maps an unknown `companyId` to `400 VALIDATION_ERROR`;
   `PUT /leave-applications/el-balance` maps an unknown `workerId`/`companyId` the same way — but
   `POST /leave-applications` maps an unknown `vacancyApplicationId` to `404 RESOURCE_NOT_FOUND`, which is
   how most other "unknown FK id" checks elsewhere in this codebase behave. Confirm which is "correct"
   before a frontend writes generic error-code handling that assumes one or the other.
5. **No scheduled trigger exists yet for the on-demand processes** this module's own data depends on
   being run regularly. Since payroll step 1f the absence close-out (which produces
   `ABSENT_EXCUSED`/`ABSENT_UNEXCUSED` rows and can end an assignment as a day-1 no-show or auto-exit) runs
   as the **first step of the payroll sweep** (`POST /api/v1/admin/payroll/credits/sweep`, §4.6), so both run
   whenever an admin calls the sweep; neither has a scheduled job. The sweep credits days up to yesterday and
   reports what failed (`problems[]`) and what is waiting (`waiting[]`), but a day still waits until someone
   calls it. The leave "silent approval" resolver that produces `SILENTLY_APPROVED` still has neither an HTTP
   endpoint nor a scheduled job. Confirm the intended production trigger (e.g. a nightly sweep after
   midnight IST) before relying on any of their effects appearing automatically.
6. **`DecideLeaveRequest.approved` has no validation and isn't `@Valid`-checked** — omitting the field from
   the request JSON entirely silently deserializes to `false` (a rejection), rather than any kind of error.
   Confirm this silent default is intended before a frontend treats "I didn't send a value" as safe.
7. **`AttendanceAdjustment.reason` is always written `null`** by the one code path that logs an adjustment
   (`POST /{attendanceId}/approve`'s `editedCheckOutAt` handling) — the column and the response field both
   exist, but there is currently no way to actually supply a reason through any endpoint in this module.
8. **The permission-catalog seeding of `attendance.view` is split across two migrations** written
   concurrently (one explicitly skips re-inserting it because it discovered the other migration already
   does) — flagged in that migration's own comment as needing explicit confirmation it was resolved
   correctly; worth a sanity check if the migration order is ever touched.
9. **Super-admin bypass detail:** this document's error-code table states the rule as actually implemented
   (literal authority `SUPER_ADMIN` only) because the authorization code read for this pass has no
   `"*"`-wildcard check anywhere — flagging in case a `"*"` authority is assigned somewhere in seed/role
   data and would silently never match.
