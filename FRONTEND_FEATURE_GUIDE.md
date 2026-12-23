# ATW Backend — Frontend Feature Guide

This guide explains how the Vacancy, Attendance, and Payroll modules actually behave in practice — the
business rules, lifecycle gaps, and UI-facing consequences a frontend developer needs to design around —
plus shared UX guidance (colors, icons, layout) for building admin-console screens against them. It is
deliberately **not** an API/DTO reference: for the response envelope, auth flow, and error-code catalog see
[FRONTEND_HANDOVER.md](FRONTEND_HANDOVER.md), and for the exact request/response shape of every endpoint in
these three modules see [docs/vacancy-api.md](docs/vacancy-api.md), [docs/attendance-api.md](docs/attendance-api.md),
and [docs/payroll-api.md](docs/payroll-api.md). Read this document for *why* a screen should look or behave a
certain way; read those for *exactly what* to send and expect back.

---

## Vacancy

### Scope and access model

Every endpoint below lives under `/api/v1/admin/vacancies` and is **admin-console-only**. There is no worker-facing or company-facing portal auth anywhere in this codebase yet — a company never logs in and posts its own vacancy, and a worker never logs in and applies to one. Every action a frontend built against this API performs (creating a vacancy, assigning a worker, removing a worker) is literally an ATW admin acting on a company's or worker's behalf. Build the UI with that framing: labels like "Assign worker" and "Remove worker," not "Approve application," because there is no pending application for an admin to approve (see below).

Every endpoint requires a bearer access token **plus** one specific `vacancy.*` / `vacancy_application.*` / `vacancy_refill.*` permission code, checked server-side via `@PreAuthorize("@authz.has('...')")`. Confirmed directly in `PermissionChecker`: a super-admin bypasses every check by carrying the literal authority string `SUPER_ADMIN` — there is no `"*"` wildcard anywhere in that class. None of these permission codes are auto-granted to any role by their seeding migrations, so a staff admin sees `403 ACCESS_DENIED` on all of this until someone with the Roles screen grants it explicitly.

Two controllers share the `/admin/vacancies` base path with no routing conflict:
- `AdminVacancyController` — CRUD, publish, cost preview, status history, and the read-only vacancy type rules (`GET /admin/vacancies/type-rules`, which replaced the vacancy-type field config in payroll redesign step 1g).
- `AdminVacancyApplicationController` — direct-assign / remove-worker / list-applications (the `.../applications/...` sub-paths), gated by `vacancy_application.*` permissions, not the older `vacancy.*` ones.
- `AdminVacancyRefillSignalController` — one read-only endpoint, `GET /admin/vacancies/refill-signals`.

### The lifecycle: DRAFT → PUBLISHED

`VacancyStatus` has four values (`DRAFT`, `PUBLISHED`, `CANCELLED`, `COMPLETED`), but **only `DRAFT → PUBLISHED` is actually implemented**. `Vacancy.java` has exactly one lifecycle mutator besides its constructor: `publish()`. There is no cancel or complete endpoint anywhere in the codebase yet, even though the enum, and the field-locking rules, already assume `PUBLISHED` won't always be final. Build the status filter/badge UI to show all four values, but don't build a "Cancel vacancy" button — there's nothing for it to call.

#### Creating a draft (`POST /admin/vacancies`, `vacancy.create`)

A vacancy is created in `DRAFT` with `headcountFilled = 0` and every statutory check deferred. `CreateVacancyRequest` takes `companyId`/`companyAddressId`/`designationId`/`vacancyType`/`headcountRequired`/`payRate`/`startDate`/`endDate`/shift times/lunch terms/`weekOffDays`/`overtimeAllowed`/`payValues`/`transportSafetyConfirmed`/trial terms (`trialPeriodDays` for `SALARY` only, `trialPeriodHours` for the other types only, `trialPeriodPaid`)/`autoRefillEnabled`/`minimumRating`. **`payoutFrequency` is no longer a request field** (payroll redesign step 1g) — stop sending it (if an old build still sends it, the field is ignored, not refused). The server copies it from the vacancy type's rule (`SALARY` → `MONTHLY`; `DAILY`/`HOURLY`/`PIECE_RATE` → `DAILY`, see `GET /admin/vacancies/type-rules` below) and always returns it on `VacancyResponse`.

**Pay fields come from the Pay Structure (payroll redesign step 1e).** There are no `bonusPercent`/`elAmount`/overtime-multiplier/night-allowance fields any more. Build the pay part of the form from `GET /admin/payroll/pay-options?vacancyType=` (`vacancy.view`, [docs/payroll-api.md](docs/payroll-api.md) §6.12): it lists every active Benefit and Extra Pay component that has a value, with its default, the company's lower/upper limit and an `editable` flag, plus Overtime Pay's "starts after" hours (`startsAfter`, with its own `editable`). Since step 1g the form shows a field **only when it is `editable`** (for Overtime Pay, also when `startsAfter.editable` is true). A fixed value is used silently, so leave it off the form; the cost preview shows it read-only. An inactive component isn't listed and isn't paid. Send only what the company changed, as `payValues: [{componentId, value, startsAfterHours}]`; anything left out gets its default. For a live quote while the form is being filled (before saving), call `POST /admin/payroll/cost-preview` with the form values. `vacancyCode` is **never** a request field — it's server-generated (`VAC` + a 7-digit sequence value) and returned in the response.

**The "Overtime allowed" switch (payroll redesign step 1g).** Show it only when the pay options' `overtimeOffered` is `true`: the type's Pay Structure in force has an active Overtime Pay with a value. With the seeded Pay Structures that is Salary, Daily and Hourly — never Piece Rate. `overtimeOffered` is `true` even when every Overtime Pay value is fixed, so the switch can show while no Overtime Pay field does. Sending `overtimeAllowed: true` when `overtimeOffered` is `false` is refused on create, and on update while `DRAFT`, with `422 BUSINESS_RULE_VIOLATION` and a `fieldErrors` entry `{field: "overtimeAllowed", message: "Overtime can’t be allowed: the Piece Rate Pay Structure in force has no active Overtime Pay. Turn overtime off."}` (the text names the vacancy's type: Salary, Daily, Hourly or Piece Rate). It comes in the same response as any `payValues` problems. The same text also shows up in the cost preview's `blocks`, and publish refuses such a vacancy.

The service validates `companyId` is an existing, active company, `companyAddressId` belongs to it, and `designationId` exists, and payroll checks each pay pick and the overtime switch at once (a value the company may change, inside its limits; `overtimeAllowed` only with an active Overtime Pay — refused with `422` and `fieldErrors` like `payValues[0].value` or `overtimeAllowed`) — but it deliberately does **not** check the minimum wage, the legal limits or any statutory configuration at this point, so an admin can start drafting before every statutory rate exists. It does, however, check the trial immediately (step 1g). The unit is fixed by type: a `SALARY` trial goes in `trialPeriodDays` only, every other type's in `trialPeriodHours` only. Sending the other one is `400 VALIDATION_ERROR`: *"'trialPeriodHours' is not used by a SALARY vacancy: its trial is set in days (trialPeriodDays). Leave trialPeriodHours empty."* or *"'trialPeriodDays' is only for a SALARY vacancy: a DAILY vacancy's trial is set in hours (trialPeriodHours). Leave trialPeriodDays empty."* (the text names the vacancy's own type). The value is then checked against the Payroll Settings caps `TRIAL_MAX_DAYS_SALARY`/`TRIAL_MAX_HOURS_OTHER` — this can reject with `422 BUSINESS_RULE_VIOLATION`, or even `500 PAYROLL_RATE_NOT_CONFIGURED` if that setting is simply missing, on create itself, not only at publish. Update runs the same trial, pay-pick and overtime checks again while the vacancy is `DRAFT` (against the submitted `vacancyType`); once it is published they don't run again (see the tiers below).

#### Editing — field-locking tiers (`PUT /admin/vacancies/{id}`, `vacancy.edit`)

Update is a **full replacement**, not a PATCH — the frontend must submit every field every time, even ones it isn't changing. Which fields can actually change depends on `status` and `firstApplicantAt`, re-checked server-side against a freshly row-locked read on every call (so a concurrent publish/update race is never missed). Structure your edit form around this table:

| Tier | Fields | Locks when |
|---|---|---|
| **Tier 1** — locked forever | `designationId`, `companyAddressId`, `vacancyType`, `shiftStartTime`, `shiftEndTime`, `lunchDurationMinutes`, `lunchPaid`, `foodProvided`, `weekOffDays`, `overtimeAllowed`, `payValues` (compared as a set), `transportSafetyConfirmed`, `trialPeriodDays`, `trialPeriodHours`, `trialPeriodPaid` (the trial moved here from Tier 2 in step 1g) | the instant `status` first becomes `PUBLISHED` |
| **Tier 2** — locks later | `startDate` (a later start must still leave a published vacancy's trial room — see below), `autoRefillEnabled`, `minimumRating` | `PUBLISHED` **and** `firstApplicantAt` is set (a worker has joined) |
| **Directional**, forever once published | `payRate` (increase-only), `headcountRequired` (increase-only, and never below `headcountFilled`), `endDate` (extend-only) | `PUBLISHED` |
| Never editable here at all | `companyId`, `vacancyCode`, `status`, `headcountFilled` | always |

`payoutFrequency` isn't in the table because it isn't a request field any more (step 1g). While `DRAFT`, the server sets it again on every update from the submitted `vacancyType`'s rule, so changing the type changes it. From publish on it is fixed: it stays as it was at publish, even if the rule changes later. The trial is now locked the moment the vacancy is published, whether or not a worker has joined. Its unit and cap checks run only while `DRAFT` (and once more at publish, against that day's cap): on a published vacancy, resubmitting the same trial is a no-op even if the cap was lowered since. **But `startDate` is still open (Tier 2) until the first worker joins:** a published vacancy's start moved *later* (past the old start and today) must still leave the trial room, exactly as at publish (step 4 below), or the update is refused with `422 BUSINESS_RULE_VIOLATION`, e.g. *"The trial (2 days) doesn't fit this vacancy: from 2027-01-07 to 2027-01-08 it has 2 working days (week-off days not counted), and a worker passes a trial only by working longer than it. Choose an earlier start date or extend the end date (the trial can't change once published)."* An `endDate` extended in the same request counts. Show that message next to the start date.

Resubmitting a locked field with its **current** value is always a silent no-op, never rejected — only an actual change to a locked field throws `422 BUSINESS_RULE_VIOLATION`. Still, disable/hide locked fields proactively in the UI based on `status`/`firstApplicantAt` rather than relying on the 422, both for UX clarity and because a directional violation (e.g. decreasing `payRate`) is also a 422.

**Important correction to the in-code documentation, verified by reading `Vacancy.java` and `VacancyApplicationService` together:** `Vacancy.java`'s own column comment and `VacancyResponse`'s own `@Schema` text both say `firstApplicantAt`/`headcountFilled` are "always null"/"always 0 this phase (no direct-assign flow exists yet)." That is **stale** — `AdminVacancyApplicationController.directAssign` is a real, live, wired endpoint, and tracing it confirms: it does call `vacancy.incrementHeadcountFilled()` and, on the first accepted application, `vacancy.markFirstApplicant(now)`. Build the frontend to expect `headcountFilled` to be genuinely live (0 up to `headcountRequired`) and `firstApplicantAt` to genuinely become non-null — Tier 2 locking is reachable in practice today, not a dead code path.

A genuine `endDate` **extension** on an already-published vacancy additionally walks every currently-assigned worker: if extending this vacancy's dates would now overlap another vacancy that same worker is already actively booked on, that worker's assignment on *this* vacancy is ended immediately (reason `EXTENSION_CONFLICT`) rather than deferred — this codebase has no concept of a future-dated assignment ending. The other vacancy's booked days start on that assignment's own day 1 (see Attendance → "Day 1 and the end of an assignment"), so an assignment accepted after its vacancy's last shift books no day and never clashes (AO follow-up, 23 Dec). If the worker is checked in when their assignment ends this way, the open day is flagged as a forgotten check-out pre-filled at the shift end: they finish the shift they were on. If your UI lets an admin extend `endDate`, consider warning that this can silently end an assignment.

#### Publishing (`POST /admin/vacancies/{id}/publish`, `vacancy.publish`)

No request body. This is a **fail-closed gate** — checks run in a fixed order and the first failure rejects immediately (one transaction: a refusal leaves the vacancy `DRAFT` with nothing locked):
1. Must currently be `DRAFT`.
2. If the shift overlaps the night window (Payroll Setting `NIGHT_SHIFT_WINDOW`, 22:00–06:00 from 01-Jan-2026), `transportSafetyConfirmed` must already be `true`.
3. **Payroll quotes the vacancy and locks its pay terms** ([docs/payroll-api.md](docs/payroll-api.md) §6.12): today's Pay Structure version, the company's picks, the minimum wage for the address's state and the designation's skill category (missing → `422`). It refuses on a **block**: below the minimum wage (`SALARY`/`DAILY`/`HOURLY`; the message names the lowest passing rate), Bonus % below the legal minimum, Salary EL days below the floor, and (step 1g) `overtimeAllowed: true` without an active Overtime Pay. Since the AO follow-up (23 Dec, plan §18 AO-Q2) it also blocks **overtime that could never be recorded**: overtime is recorded only from a check-out, and a day takes its check-out only until its closing time (see Attendance → the daily cycle), so a "starts after" at or beyond that window can never be reached. The seeded case — a 09:00–18:00 Daily vacancy with the seed's highest choice, 4 h — is refused: *"No overtime can be recorded on this vacancy: it starts after 4 h, but a check-out is taken only until 4 h after the shift end (the “Forgotten check-out cut-off” in Payroll Settings). Lower “starts after” to 3 h or ask a Super Admin to raise the cut-off."* Choosing 3 h publishes. It is checked on today's two Payroll Settings, only when `overtimeAllowed` is `true` and the Pay Structure offers overtime; the company's grace isn't counted. The text names only the fixes that each help on their own (lower "starts after", turn overtime off, raise the cut-off, shorten the shift, lower the earliest check-in). The same block shows in the draft's cost preview and in the live cost box (`POST /admin/payroll/cost-preview`). A refusal is `422` with the block as the message and as a `fieldErrors` entry with `field: null` (with several blocks the message is "The vacancy can't be published yet: 2 problems. Fix them and try again." and each block is its own entry). Otherwise it saves the version, every value in force and the quote.
4. **The trial** (step 1g): within the cap **in force today** (a draft saved under a higher cap is refused here: *"'trialPeriodHours' (5) exceeds the maximum allowed for a non-SALARY vacancy (4 hours)."*), and it **must fit** inside the working days a worker can still join for: from day 1 of a worker joining now (the later of `startDate` and today, or the next day when that day's shift has already ended — AO follow-up) to `endDate`, minus `weekOffDays`. A worker passes a trial only by working *longer* than it, so the vacancy must offer more than the trial: more working days than a `SALARY` trial's days or, for the other types, more paid time (working days × the shift's paid time, i.e. the quote's `payableHours` = the shift minus an unpaid lunch, compared in whole minutes) than the trial's hours. Otherwise `422 BUSINESS_RULE_VIOLATION`, e.g. *"The trial (4 hours) doesn't fit this vacancy: on 2026-12-01 it has 3 h of paid work (1 working day x 3 h), and a worker passes a trial only by working longer than it. Shorten the trial or extend the vacancy."* or, for Salary, *"The trial (2 days) doesn't fit this vacancy: from 2026-12-05 to 2026-12-07 it has 2 working days (week-off days not counted), and a worker passes a trial only by working longer than it. Shorten the trial or extend the vacancy."* Paid time reads like `7 h 40 min`. A vacancy where a worker joining now would start after its end date gets *"The trial (1 day) doesn't fit this vacancy: a worker joining now would start on 2026-11-27, after its end date (2026-11-26), so no worker can work it. Extend the vacancy."*; a shift with no paid hours *"The trial (4 hours) can't be passed: this vacancy's shift has no paid hours."* The refusal also undoes step 3's lock. This is the vacancy's own check, not a quote block, so the cost preview never shows it — only the publish response does.
5. Gross-pay cap, **SALARY/DAILY only**: the quote's gross pay per day over the designation's cap either warns (appended to the response's `warnings`) or blocks, depending on an admin-configured setting (`WARN` is the seeded default).
6. On success: stamps `publishedAt` and records a `VacancyStatusHistory` row.

`warnings` (the quote's warnings, e.g. Overtime below the legal multiplier, plus a gross-pay-cap warning) is populated **only** on this publish response — every other read leaves it empty. What was locked can always be re-read later: `GET /admin/payroll/vacancies/{id}/pay-terms` (`vacancy.view`) returns the version, every value and the saved quote.

A business-rule failure here is `422 BUSINESS_RULE_VIOLATION`; a genuinely *unconfigured* setting (not something the admin's input could have avoided, e.g. the night window) is `500 PAYROLL_RATE_NOT_CONFIGURED` — worth a distinct error-banner treatment ("ATW configuration gap" vs. "this vacancy doesn't qualify") rather than lumping both under one generic failure message.

#### Live cost preview (`GET /admin/vacancies/{id}/cost-preview`, `vacancy.view`)

`VacancyCostPreviewResponse` = `{vacancyId, headcountRequired, locked, quote, totalForHeadcount}`. `quote` is payroll's `VacancyPayQuote` for **one worker** (one shift; Salary: one month), with the platform fee and GST — the same numbers as the Pay Structure's Try it: pay lines, statutory rows, totals, the minimum-wage check, `blocks`, `warnings`, "paid per event" rows. `totalForHeadcount = quote.totals.grandTotal × headcountRequired`, always live, so it reflects a since-increased headcount. A `DRAFT` (`locked: false`) is quoted on today's version with its picks, `blocks` included (the overtime block from Publishing step 3 among them), so show them before the admin presses Publish; a `PUBLISHED` vacancy (`locked: true`) on its locked version and values with today's law and minimum wage and its current `payRate`. A published vacancy can show the overtime block too, when the Payroll Settings changed since publish: it stops nothing there, but it tells you that overtime can't be recorded on it now.

#### Deleting a draft (`DELETE /admin/vacancies/{id}`, `vacancy.delete`)

Hard SQL delete — `Vacancy` has no soft-delete column. Only works while `DRAFT` (`422` otherwise); once published, there is no delete path (cancellation isn't built). Only show a delete action for `DRAFT` rows.

#### Status history and vacancy type rules

`GET /admin/vacancies/{id}/status-history` is an immutable audit trail — today it can contain at most two rows per vacancy (creation's `null → DRAFT`, publish's `DRAFT → PUBLISHED`), since no other transition exists.

`GET /admin/vacancies/type-rules` (`vacancy.view`) returns each vacancy type's fixed rules: a plain list (not paged) of four `VacancyTypeRuleResponse` rows `{vacancyType, payoutFrequency}`, in the order `SALARY`, `DAILY`, `HOURLY`, `PIECE_RATE`. Today: `SALARY` → `MONTHLY`; `DAILY`, `HOURLY` and `PIECE_RATE` → `DAILY`. The rules change only by a database migration; there is no edit endpoint. This replaced Field Config in payroll redesign step 1g: `GET /admin/vacancies/type-field-config`, `PUT /admin/vacancies/type-field-config/{vacancyType}/{fieldKey}` and the `vacancy.manage_field_config` permission are gone (delete any Field Config screen). How the create/edit form decides what to show now:
- **Lunch terms, trial and week-off days** — always on the form, for every type. Only the trial's unit depends on the type: days (`trialPeriodDays`) for `SALARY`, hours (`trialPeriodHours`) for the others.
- **Payout frequency** — read-only text from the type's rule (update it when the admin changes `vacancyType`); never an input.
- **Pay fields** — from the pay options (see "Creating a draft" above): a field shows only when it is `editable`.
- **"Overtime allowed" switch** — only when the pay options' `overtimeOffered` is `true`.

### From "application" to active assignment — there is no apply step yet

This is the part most likely to surprise a frontend developer coming from a "worker applies, admin approves" mental model: **that flow does not exist in this codebase.** `VacancyApplicationStatus` has `PENDING`/`ACCEPTED`/`REJECTED`/`WITHDRAWN`, and `ApplicationSource` has `WORKER_APPLIED`/`ADMIN_ASSIGNED` — but reading `VacancyApplication.java` end to end confirms: the `PENDING`-starting, `WORKER_APPLIED` constructor has **zero callers anywhere in this codebase**. The only thing that ever creates a `vacancy_application` row is `VacancyApplicationService.directAssign`, called from `POST /admin/vacancies/{vacancyId}/applications/assign` (`vacancy_application.assign`) — and it arrives **already decided**: `status = ACCEPTED`, `source = ADMIN_ASSIGNED`, `respondedAt` stamped immediately. There is no "list of pending applications to review" screen to build, because nothing ever creates a pending one.

So "application" and "assignment" are the same database row and the same `VacancyApplicationResponse` DTO — there's no separate assignment entity. The id this endpoint returns is literally the `vacancyApplicationId` that every attendance and leave endpoint below keys off.

**Direct-assign** (`vacancy_application.assign`) validates, in order: the vacancy is currently `PUBLISHED`; it has an open slot (`headcountFilled < headcountRequired`); the worker exists and is currently `ACTIVE`; the worker isn't already actively assigned to this same vacancy; and (AO follow-up, 23 Dec) a worker assigned now has a working day before `endDate`, counted from their day 1 (see Attendance → "Day 1 and the end of an assignment") — `422` *"This vacancy has no working day left: a worker assigned now could first work on 2026-11-28, after its end date (2026-11-27). Extend the vacancy's end date first."* or *"This vacancy has no working day: every day of the week is a week-off."* For example, assigning at 20:00 on the last day of a 09:00–18:00 vacancy is refused. On success it increments `headcountFilled` and — only the very first time — stamps `firstApplicantAt`. It also closes any `OPEN` auto-refill signal for this vacancy unconditionally (see below).

**Removing a worker** (`POST /admin/vacancies/{vacancyId}/applications/remove`, `vacancy_application.remove`) ends the worker's currently-active row: `assignmentEndedAt`/`assignmentEndedReason` (always `COMPANY_REMOVAL` on this path) are stamped, but **`status` itself never changes away from `ACCEPTED`** — status (the decision outcome) and "is this still active" are deliberately independent facts, read instead from `assignmentEndedAt == null`. `removalReason` (`PERFORMANCE`/`MISCONDUCT`/`ROLE_ENDED`/`OTHER`) and `exitRating` (1–5) are both required **unless** `companyCaused=true` (the company itself ended it, not the worker's fault) — build the form to make these two fields conditionally required based on a `companyCaused` toggle, not always-required. This decrements `headcountFilled` and may raise an auto-refill signal; it does **not** search for or notify a replacement worker — nothing in this codebase does. If the worker is checked in at that moment, the attendance module flags their open day as a forgotten check-out shortly after the removal is saved, pre-filled at the removal time (or at the shift end if that came first), for an approver to confirm. Every other ending does the same (AO follow-up; see Attendance → "Day 1 and the end of an assignment").

`AssignmentEndedReason` has two more values with real callers elsewhere in this same module (not this controller): `AUTO_EXIT_ABSENCE`/`DAY1_NO_SHOW` are stamped by the attendance module's 3-consecutive-absence / day-1-no-show rules (see Attendance below), and `EXTENSION_CONFLICT` by the `endDate`-extension overlap check above. `VACANCY_ENDED`/`VACANCY_CANCELLED` are defined but have no caller anywhere — don't expect to see them yet.

`GET /admin/vacancies/{vacancyId}/applications` (`vacancy_application.view`) returns **every** row ever recorded against this vacancy, not filtered to active ones — tell "still active" apart from "history" purely by `assignmentEndedAt == null` in your row rendering, same as the backend does.

#### Auto-refill signals (brief)

`GET /admin/vacancies/refill-signals` (`vacancy_refill.view`, optional `companyId` filter) is a pure read-only worklist of vacancies that lost a worker and still have `autoRefillEnabled=true`, an open slot, and enough runway before `endDate` (an admin-configurable minimum, seeded at 7 days). It is detection-only — there is no candidate-matching or notification engine behind it. A signal closes automatically the next time anyone direct-assigns into that vacancy, regardless of whether it's the "same" replacement.

### Backend-computed fields — never recompute these client-side

- **`headcountFilled`** — system-maintained; mutated only by direct-assign/remove-worker. Never send it on an update request (it isn't even a field there).
- **`publishedAt`** — stamped once, at publish. The pay locked at that moment lives in payroll (`GET /admin/payroll/vacancies/{id}/pay-terms`), not on the vacancy; use the live cost preview for a current figure.
- **`warnings`** — transient; non-empty only in the direct response to the publish call.
- **`vacancyCode`** — server-generated; never a request field.
- **`payoutFrequency`** — server-set from the vacancy type's rule (`GET /admin/vacancies/type-rules`) on every save while `DRAFT` (it follows `vacancyType`), then fixed from publish on. Not a request field since step 1g.
- **`firstApplicantAt`** — system-stamped the first time a worker is assigned; see the correction above.

### DTO patterns used here

`VacancyResponse` is shared between list and single-GET (company/designation names are cheap to batch-resolve per page). `VacancyApplicationResponse` is shared across direct-assign, remove-worker, and the applications list. `VacancyCostPreviewResponse`, `VacancyStatusHistoryResponse` and `VacancyTypeRuleResponse` (step 1g, only used by `GET /type-rules`) are each their own dedicated, single-purpose DTO — none is a list/single-view pair of the same resource in the first place, so there was no sharing decision to make for them. (`VacancyTypeFieldConfigResponse` was deleted with Field Config in step 1g.)

---

## Attendance

### Scope and access model

Same story as Vacancy: **admin-console-only, no worker- or company-facing portal auth exists.** Even "check-in"/"check-out" — nominally the worker's own action — is actually an admin operation performed on the worker's behalf; nothing in these endpoints can distinguish "the worker's own device" from "an admin's device." Design your UI copy accordingly (e.g., "Record check-in for this worker," not an assumption that the worker is self-service).

Three controllers share the `/admin/attendance` base path:
- `AdminAttendanceController` — online check-in/check-out (multipart, face-verified), single-record `GET`, and company attendance settings.
- `AdminAttendanceApprovalController` — manual entry (single + bulk), flag a forgotten checkout, one day's full history, PIECE_RATE units, and the two reports.
- `AdminAttendanceApprovalQueueController` (`/admin/attendance/approvals`, since payroll step 1h-2) — **the approvals queue**: list, summary counts, approve, reject and bulk approve for every attendance decision.

Plus `AdminLeaveApplicationController` (`/admin/leave-applications`) for leave and EL balance.

> **What changed in payroll step 1h-2 (22 Dec 2026)** — full detail in [docs/attendance-api.md](docs/attendance-api.md):
> - **One approvals queue replaces the old approve buttons.** `POST /{attendanceId}/approve`, `POST /{attendanceId}/units/approve` and the daily report's `approvalStatus` filter are gone. Each thing to decide is its own decision with its own id, listed in the queue and on every day as `approvals`; **reject (with a reason) now exists** for everything except a forgotten check-out.
> - **Removed fields:** `approvalStatus`, `approvalReason`, `approvedByAdminId`, `approvedAt`, `unitsApprovalStatus` and `ManualAttendanceResponse.approvedBy`; the values `NOT_REQUIRED` / `PENDING_APPROVAL` and the `ApprovalReason` enum. **New fields:** `approvals` (every day shape), `approvalHistory` (`ManualAttendanceResponse`) and `checkOutPrefilled` (now on `AttendanceResponse` too). **New read:** `GET /admin/attendance/{attendanceId}/history` (`attendance.view`) — one day with every decision ever made about it and every edit (the queue's "open the day" view).
> - **New time limits:** a check-in only inside its shift's check-in window (`422 CHECK_IN_CLOSED`); a check-out only until the cut-off (`422 CHECK_OUT_CLOSED`, and the day is flagged as a forgotten check-out anyway). Since the AO follow-up below the limit is the day's **closing time**.
> - **Stricter manual entry and forgotten-check-out flag** (below); bulk manual entry takes at most 200 workers; units have at most 2 decimals.
> - **Review fixes (plan §18 AO-17 to AO-20):** a manual entry can't be rejected while its day has a face-verified check-out, and a new entry can't change that check-out (sending it back in the same minute counts as unchanged, and a check-in after it gets a message that names the face check-out); a forgotten-check-out day can't be left open again by an entry; no manual entry for a day payroll never pays (after the assignment ended, for a day-1 no-show, or for an application never accepted), and the check-in must come before the moment the assignment ended; bulk entry enters a repeated worker once; the service checks the units limits the same way the request does, so a trailing zero is a decimal (`12.340` is refused); the queue's sort always ends with the id (stable paging); the reject reason's 500 characters are counted after trimming; the payroll sweep walks a day only once its shift has ended.
> - **Settings:** new `normalDayApprovalMode` (optional on save); overtime now defaults to `MANUAL`.

> **What changed in the AO follow-up to step 1h-2 (23 Dec 2026)** — no endpoint, field or error code was added; some limits moved and there are new `422` messages (full detail in [docs/attendance-api.md](docs/attendance-api.md) §2.1, §4.1, §4.2):
> - **Check-out closing time:** a day takes its check-out until the **earlier** of the shift end plus the cut-off and the moment the next date's check-in opens — never before the shift end. Day shifts are unchanged (09:00–18:00 still closes at 22:00); a 24-hour shift now closes at its own end.
> - **An ending flags the open day:** a removal, an auto-exit, a day-1 no-show or an extension clash flags the worker's open day as a forgotten check-out, and an ended assignment takes no check-out (`422 CHECK_OUT_CLOSED`, the flag saved).
> - **Day 1:** an assignment's first working day is the first shift that hadn't ended when the worker was accepted. A worker accepted at 20:00 after a 09:00–18:00 shift starts the next day.
> - **Manual entry:** no check-in before the acceptance; on an ended assignment, no check-out after the ending and no day left open.
> - **Forgotten check-outs:** the flag action works before the shift end once the assignment has ended; an approver can move the time only between the check-in and the pre-filled limit.
> - **Decided:** an entry for an assignment that ended as a day-1 no-show stays refused (plan §18 AO-Q5).

One invariant underlies everything here: **one calendar day = one attendance record**, keyed by `(vacancyApplicationId, attendanceDate)` with a real DB unique constraint. There is no half-day concept.

### The daily cycle: check-in → check-out

**Check-in** (`POST /admin/attendance/{vacancyApplicationId}/check-in`, `attendance.record`) is multipart form-data: `file` (required live photo), optional `latitude`/`longitude`/`mockLocation`/`deviceId`. It validates, in order: the assignment exists and is currently active; no earlier day is still open and still taking its check-out (`422` "Still checked in for the shift of 5 Dec 2026: check out first (check-out is taken until 22:00 on 5 Dec 2026).") — an open day **past** its closing time is flagged as a forgotten check-out instead and the check-in goes on; the check-in lies inside a shift's **check-in window**; that shift's date is one of the assignment's working days (from day 1, see below); no attendance row already exists for that date; then the photo 1:1-matches the assigned worker via the face-auth service (422 either way — match failure or the face service's own quality/liveness rejection); and last, read fresh, that the assignment is still active — if it ended during the face check, the check-in is refused with the same "not currently active" message and nothing is saved (AO follow-up). GPS/mock-location/device id are stored as **raw facts only** — never validated or used to block the check-in; there's no real geofencing yet, so don't build any client-side "too far away" gate expecting the backend to agree with it.

**The check-in window** (since payroll step 1h-2): a shift's check-in opens `EARLIEST_CHECK_IN_HOURS` before it starts (a Payroll Setting, 2 hours by default) and closes **when the shift ends**. A night shift belongs to the date it starts; when two windows overlap (very long shifts) the next shift wins. Outside every window the call fails with **`422 CHECK_IN_CLOSED`** and nothing is saved — switch on that `error.code` and show a clear "Check-in is closed" screen with the backend's `error.message`, which already says when the next check-in opens (e.g. "Check-in is closed now: a shift's check-in opens 2 hours before it starts and closes when it ends. The next check-in opens at 07:00 on 6 Dec 2026."). `attendanceDate` is resolved server-side from the window — don't try to infer it client-side from the device clock; always use what the response returns.

The check-in response's `approvals` list shows what the day now waits for, depending on company settings (see below): `LATE_ARRIVAL` for a check-in after the shift start plus the grace when the late-arrival mode is `MANUAL`, otherwise `NORMAL_DAY` when the normal-day mode is `MANUAL`; and `WEEK_OFF_WORK` on one of the vacancy's week-off days when that mode is `MANUAL`. Several can apply to the same day now — each is its own decision.

**Check-out** (same multipart shape) resolves the open day automatically — you never supply an attendance id or date. On an **ended** assignment it is always refused (see "Day 1 and the end of an assignment" below). **The closing time** comes first: a check-out is taken until the **earlier** of the shift end plus `FORGOTTEN_CHECKOUT_CUTOFF_HOURS` (a Payroll Setting, 4 hours by default) and the moment the next date's check-in opens (its start minus `EARLIEST_CHECK_IN_HOURS`) — never before the shift end. So a 09:00–18:00 shift closes at 22:00 and a 22:00–06:00 shift at 10:00 the next morning, as before, but a 20-hour 06:00–02:00 shift closes at 04:00 and a 24-hour shift at its own end (AO follow-up, plan §18 AO-Q1). After that the call fails with **`422 CHECK_OUT_CLOSED` — but the day *is* flagged as a forgotten check-out, and that is saved** (check-out pre-filled at the shift end, `checkOutPrefilled: true`, a pending `FORGOTTEN_CHECKOUT` decision). Show the message ("Check-out for the shift of 5 Dec 2026 closed at 22:00 on 5 Dec 2026. The day is flagged as a forgotten check-out with the check-out at the shift end (18:00 on 5 Dec 2026); an approver may move it earlier.") and **refresh the day** rather than treating it as a plain failure. Otherwise the face is re-verified the same way, and overtime has four possible outcomes, computed entirely server-side: leaving before/at scheduled end, or within the company's grace window after it → no overtime; beyond grace but overtime isn't allowed or its minimum-hours threshold isn't met → still no overtime; beyond grace **and** the threshold is met → `overtimeMinutes` is set to the **full** minutes past shift-end, not just the configured minimum. Recorded overtime opens an `OVERTIME` decision when the company's `overtimeApprovalMode` is `MANUAL` (the default since step 1h-2) — always, whatever else the day already waits for. `status` never flips away from `PRESENT` at check-out, even for an early departure — there's no "left early = absent" concept.

Neither endpoint exposes any wage/pay figure — this module deliberately only persists raw check-in/out facts, `overtime_minutes` (a duration), and the decisions on the day; a payroll engine derives money from these later.

### Day 1 and the end of an assignment (since the AO follow-up, 23 Dec 2026)

**Day 1** (plan §18 AO-Q4) is the first shift an assignment can record: the shift of the date the worker was accepted (`respondedAt`, IST) — or of the vacancy's `startDate` when that is later — unless that shift had already ended at the acceptance; then the next date. It never goes back to an earlier date: a worker accepted at 01:00 on 2 Dec onto a 22:00–06:00 vacancy starts with the shift of 2 Dec at 22:00, not the shift of 1 Dec still running. A worker accepted at 20:00 after a 09:00–18:00 shift starts the next day, with no absence and no day-1 no-show for the day of the acceptance. What the UI sees:

- A check-in or manual entry for a date before day 1 is refused with a message that names the acceptance: "The shift of 1 Dec 2026 is outside this assignment's working days (2 Dec 2026 to 31 Dec 2027): the worker was accepted at 20:00 on 1 Dec 2026, too late for that shift."
- An assignment accepted after the vacancy's last shift has no working days: "This assignment has no working days: the worker was accepted at 19:00 on 4 Dec 2026, too late for the vacancy's last shift (4 Dec 2026)." Direct-assign now refuses such an assignment up front (see Vacancy).
- The day-1 no-show is judged on the first working day (not a week-off) from day 1; a vacancy whose every day is a week-off never makes one.
- Day 1 isn't on any response yet (a field for it is a deferred idea). A date picker may grey out dates before the `respondedAt` date as a hint, but the backend's refusal is the final word.

**When an assignment ends** (plan §18 AO-Q3) — a removal, an auto-exit, a day-1 no-show or an extension clash — the worker's open day (checked in, not checked out) is flagged as a forgotten check-out shortly after the ending is saved (it runs in the background). The check-out is pre-filled at the shift end, or at the moment the assignment ended when that came earlier. After an extension clash it is always the shift end, because the worker keeps the shift they were on; so a clash in the middle of a shift is pre-filled at a shift end still to come, and approving it early pays the same. A pending `FORGOTTEN_CHECKOUT` decision with no `requestedBy` waits in the queue. After the ending:

- **Check-out** is refused at any time with `422 CHECK_OUT_CLOSED`, and every open day is flagged (saved): "This assignment ended at 14:00 on 1 Dec 2026, so it takes no more check-outs. The shift of 1 Dec 2026 is flagged as a forgotten check-out with the check-out at 14:00 on 1 Dec 2026; an approver may move it earlier." Handle it like the closing-time refusal: show the message and refresh the day. With nothing open the `422` is "No open check-in to check out of on this assignment (it ended at 14:00 on 1 Dec 2026)."
- **Check-in** is refused ("This assignment is not currently active (already ended, or never accepted).") — also when the assignment ended while the face was being checked.
- **Manual entry** still works for days up to the ending, with the ending as the check-out limit (see Manual entry below).
- **Flag as forgotten checkout** works at once, even before the shift end.

Rarely, an entry or a check-in saved just after the ending leaves a day open. Step 1h-4's hourly job will flag it; until then the flag action does.

### PIECE_RATE: units recording and approval

For a `PIECE_RATE` assignment's `PRESENT` day, `POST /admin/attendance/{attendanceId}/units` (`attendance.manual_entry`, reusing that code — there's no separate units permission) records `unitsCompleted` (`BigDecimal`, zero is valid, at most 8 digits before the decimal point and 2 after it since step 1h-2 — more is `400 VALIDATION_ERROR` with a `fieldErrors` entry on `unitsCompleted`, checked by the request and again by the service, plan §18 AO-20). A trailing zero counts as a decimal: `12.340` is refused (`12.34` and `12.3` are fine). So send the number as the user typed it, without padding zeros — `JSON.stringify(12.34)` is fine; don't format it with `toFixed(3)` or send a padded string. It opens a **`UNITS` decision** in the approvals queue (below) with the recorder as `requestedBy`, so the queue shows who recorded the units. Recording again **overwrites** the figure and replaces the decision (a pending one becomes `CANCELLED`; a decided one stays in the day's history). The approver may approve the count **or fewer** (`approvedUnits`), or reject it — then 0 units are paid (the minimum-wage top-up still applies when the `PIECE_RATE_MIN_WAGE_TOP_UP` setting is On). The old `POST /{attendanceId}/units/approve` is gone. Payroll pays a Piece Rate day only once its units are decided.

### Leave: applying, deciding, and how it actually touches attendance

Leave lives in this same Java module (`attendance.*`), under `/admin/leave-applications`, but **`LeaveApplication` and `Attendance` are two fully independent tables**, connected only by sharing a plain `vacancyApplicationId` — never a foreign key, never a JPA relationship. This has a concrete, non-obvious consequence worth building the UI around:

- `POST /admin/leave-applications` (`leave_application.apply`) records an admin-entered leave for a **future** date only (`leaveDate` must be strictly after today) and never itself touches the `attendance` table.
- `POST /admin/leave-applications/{id}/decide` (`leave_application.approve`) with `{approved: boolean}` moves a `PENDING` row to `APPROVED` or `REJECTED`. Approving a `SALARY`-vacancy worker with EL balance remaining also draws down exactly 1 EL day and sets `elApplied=true` on the response; `DAILY`/`HOURLY`/`PIECE_RATE` vacancies have no EL concept at all, and a `SALARY` worker with zero balance simply stays unpaid (still "leave, not absence"). A row already resolved (not `PENDING`) rejects with `422`.
- `SILENTLY_APPROVED` is a fourth, deliberately distinct status for "the leave date arrived with no explicit decision" — but the method that produces it (`resolveSilentApprovals`) has **no HTTP endpoint and no scheduled trigger anywhere in this codebase**. In practice today, a `PENDING` leave application stays `PENDING` forever unless an admin explicitly calls `decide`.
- Critically: **turning a leave application into an actual `ABSENT_EXCUSED` attendance row (instead of `ABSENT_UNEXCUSED`) is not done by `apply`/`decide` at all.** It happens inside `AttendanceService.closeOutMissedDays`, a separate batch method with **no endpoint of its own and no scheduled trigger** (and, since payroll step 1h-2, when an approver rejects a manual entry for a day the leave covers). Since payroll step 1f it runs as the **first step of the payroll sweep** (`POST /api/v1/admin/payroll/credits/sweep`), so absences (excused or not) appear on the grid only after someone runs the sweep. Practically: don't assume applying/approving leave for a future date will, by itself, cause that day's attendance grid to show anything — nothing drives that derivation on a timer in a running system. Flag this to your backend counterpart if the UI needs it to "just work" day-to-day.
- A rejected leave application is treated identically to no leave at all once the sweep eventually runs — it does **not** excuse the day.

`GET /admin/leave-applications?vacancyApplicationId=` lists every application ever made for one assignment (no status/date filter available). `GET`/`PUT /admin/leave-applications/el-balance` is a simple admin override tool (`elDaysAccrued` set directly) standing in for a real accrual engine that doesn't exist yet — `elDaysUsed` is never directly settable, only ever changed by leave approval's own consumption.

### The approvals queue and the maker-checker rule — concrete UI guidance (since payroll step 1h-2)

This is the mechanic most important to translate into UI rules. Anything about a day that needs a person's decision is its own **decision** (`AttendanceApprovalResponse`) with its own `id`. A day can wait for several at once (say a late arrival, overtime and week-off work), and each is approved or rejected on its own. Every day shape carries its current decisions as `approvals` (`[]` when the day needs nothing); `ManualAttendanceResponse.approvalHistory` lists every decision ever made on the day (read it for any day with `GET /admin/attendance/{attendanceId}/history`, step 7 below). All queue endpoints are under `/admin/attendance/approvals` — full contract, examples and every error message in [docs/attendance-api.md](docs/attendance-api.md) §2.2, §2.3, §3.8 and §4.7 (plan §18 AL-2, AO-1 to AO-16).

**What a decision is about** (`approval.subject`) and what approve/reject can do:

| `subject` | Opened by | Approve can change | Reject means (reason required) |
|---|---|---|---|
| `MANUAL_ENTRY` | every manual entry, single or bulk | nothing (to correct an entry, enter the day again) | the day becomes an **absence** (`ABSENT_EXCUSED` when a leave application that isn't rejected — pending, approved or silently approved, plan §18 AO-7 — covers it, else `ABSENT_UNEXCUSED`, which counts toward the auto-exit); its times, overtime and units are cleared and its other current decisions are retired |
| `FORGOTTEN_CHECKOUT` | a day flagged as a forgotten check-out | `checkOutAt`, only **earlier**: between the day's `checkInAt` and its limit, the pre-filled time (the shift end, or the moment the assignment ended when that came earlier) | **can't be rejected** — hide Reject |
| `LATE_ARRIVAL` | a check-in after the shift start + grace, late-arrival mode `MANUAL` | nothing | the day is still paid for the time worked; the rejection stays as a flag |
| `NORMAL_DAY` | any other check-in, normal-day mode `MANUAL` | nothing | as a rejected late arrival |
| `OVERTIME` | overtime recorded at check-out or by a manual entry, overtime mode `MANUAL` | `approvedMinutes`: 1 up to `requestedMinutes` | no overtime is paid; the day stays paid |
| `WEEK_OFF_WORK` | work on one of the vacancy's week-off days, week-off mode `MANUAL` | nothing | the hours are paid, the week-off extra isn't |
| `UNITS` | every Piece Rate units figure | `approvedUnits`: 0 up to `requestedUnits`, at most 2 decimals, a trailing zero counting as one (send `38.5`, not `38.500`) | 0 units are paid (the minimum-wage top-up still applies when `PIECE_RATE_MIN_WAGE_TOP_UP` is On) |

`approval.status` is one of `PENDING`, `APPROVED`, `SELF_APPROVED`, `SYSTEM_APPROVED` (nothing writes it yet — it is for step 1h-4's billing-day approvals), `REJECTED` or `CANCELLED` (retired before anyone decided it: replaced by a newer request of the same subject, or no longer applying — a manual entry replaced the day's forgotten check-out, late arrival or normal day, or a rejected manual entry retired the day's other requests). Badge colors are in §3.4 below. **Only a `PENDING` decision takes actions**; a decided one never changes again.

**Build the screen like this:**

1. **Badge and tabs** — `GET /admin/attendance/approvals/summary` (`attendance.view`; optional `companyId` / `vacancyId` / `vacancyApplicationId`) returns `pending` and `overdue` totals plus `bySubject[]`: all seven subjects, always in the same order, zeros included. Use `pending` for the navigation badge (with `overdue` as a second, red count) and `bySubject` for per-subject tab counts. Re-fetch it after every approve, reject or bulk approve.
2. **The list** — `GET /admin/attendance/approvals` (`attendance.view`), paged (`page` from 0, `size` default 100, at most 500). Every filter is optional: `status` (default `PENDING`, one per call — use it for "Pending / Approved / Rejected / …" tabs), `subject`, `companyId` / `vacancyId` / `vacancyApplicationId` (the most specific one wins; an id with no assignments gives an empty page), `from` / `to` (the **attendance date**, both inclusive; `from` after `to` is `400`), and `overdue=true` (pending only; `overdue=false` means "no filter", not "only on time"). Sort only by `requestedAt` (the default, oldest first), `decidedAt`, `subject` or `status`; any other field is `400`. The backend always adds the decision `id` as the last tie-breaker, so paging is stable — no row on two pages, none skipped (plan §18 AO-20). Each item is the `approval` plus the day: `workerCode` / `workerName`, `attendanceDate`, the day's status **now** (`attendanceStatus`), `entryMethod`, `checkInAt` / `checkOutAt`, `checkOutPrefilled`, `overtimeMinutes` / `unitsCompleted`. Show the subject's own figures in a column: requested vs approved minutes or units, the entered times of a manual entry (`enteredCheckInAt` / `enteredCheckOutAt`), `rejectReason` on a rejected one, `requestedBy` / `decidedBy` names.
3. **Overdue** — `approval.overdue: true` marks a decision pending for 24 hours or more. Show a warning marker on the row (and offer the `overdue=true` filter). It is only a flag and a count: no reminder email is sent yet.
4. **Approve** — `POST /admin/attendance/approvals/{approvalId}/approve` (`attendance.approve`). The body is **optional**: no body approves the request as it stands. Show an edit field only for three subjects: `OVERTIME` → minutes (1 to `requestedMinutes`, pre-filled with `requestedMinutes`; to pay none, reject instead); `UNITS` → units (0 to `requestedUnits`, 2 decimals, pre-filled with `requestedUnits`); `FORGOTTEN_CHECKOUT` → a time between `checkInAt` and the day's `checkOutAt` while it is pending (the pre-filled limit: the shift end, or the moment the assignment ended when that came earlier), pre-filled with that `checkOutAt`. Send only the field of that subject — another subject's field is `400`. Validate the same ranges in the form; the backend's messages ("approvedMinutes must be between 1 and the 120 minutes recorded; reject the overtime to pay none.") are still the final word. The answer is the updated queue item; replace the row with it.
5. **Reject** — `POST /admin/attendance/approvals/{approvalId}/reject` with `{ "reason": "..." }`: required, 1 to 500 characters counted after trimming spaces at either end (show a counter on the trimmed text; blank is `400` with `fieldErrors`, longer is `400` "The reason can be at most 500 characters.", plan §18 AO-20). Hide the button for `FORGOTTEN_CHECKOUT`. For a `MANUAL_ENTRY`, say in the dialog that the day becomes an absence — excused when a leave application that isn't rejected (pending, approved or silently approved) covers the day, otherwise unexcused (plan §18 AO-7) — that its other decisions are retired, and that an unexcused absence counts toward the auto-exit; afterwards an admin may enter a corrected entry for the day. A `MANUAL_ENTRY` whose day has a **face-verified check-out** (the worker checked out by face after an entry without one) can't be rejected: `422` "This day has a face-verified check-out (18:07 on 4 Dec 2026), so the worker was there and the manual entry can't be rejected. To correct its check-in, enter the day again without a check-out (the face check-out stays), then decide that entry." (plan §18 AO-17). The queue item doesn't carry the face flag (`GET /admin/attendance/{attendanceId}` has `checkOutFaceVerified`), so show that message when it comes back.
6. **Bulk approve** — let the admin select rows and call `POST /admin/attendance/approvals/bulk-approve` with `{ "approvalIds": [...] }`: 1 to 200 ids (cap the selection at 200). Each is approved **as it stands** — overtime and units in full, a forgotten check-out at its pre-filled time — on its own, so one failure doesn't stop the rest. The answer is always `200` with `successCount` and `failures[]` (`{id, reason}`, the same message the single approve would give): show each reason next to its row and keep the failed rows selected. For fewer minutes or units, or an earlier check-out, use the single approve.
7. **Open the day** — `GET /admin/attendance/{attendanceId}/history` (`attendance.view`; `approval.attendanceId` from a queue row) returns a `ManualAttendanceResponse` for that one day: `row` (the day, with its current `approvals`), `recordedBy` (who entered it by hand, left out otherwise), `approvalHistory` (**every** decision ever made about the day, oldest first — replaced and cancelled ones included, with `supersededAt`) and `adjustments` (every edit, e.g. an approver moving a forgotten check-out's time: `fieldName: "check_out_at"`, old and new value, who, when). Use it for a detail drawer or page; it's the only way to read an adjustment back, since approve answers with the queue item. Unknown id → `404`.

**Maker-checker — hide what will fail** (plan §18 AO-3):

- The admin who made a request — `approval.requestedBy`: who entered the day by hand (for the `MANUAL_ENTRY` decision and the `OVERTIME` / `WEEK_OFF_WORK` decisions that entry opened) or who recorded the units — **can't decide it**: approve and reject answer `422 BUSINESS_RULE_VIOLATION` "You made this request, so a different admin must decide it." Hide or disable both buttons when `approval.requestedBy.id` is the logged-in admin's id, **except for `FORGOTTEN_CHECKOUT`**, where the admin who flagged it may approve it. Leave such rows out of the bulk selection (or expect them in `failures[]`). Since every decision has its own `requestedBy`, this now works for units too.
- A decision opened by the worker's punch or by the system has no `requestedBy`: anyone with `attendance.approve` decides it.
- **Self-approval:** right after an admin records a manual entry or units, the backend checks whether any **other, active** admin could approve (another `ACTIVE` super-admin, or another `ACTIVE` admin holding `attendance.approve`; a disabled admin no longer counts). If none can, the maker's new decisions are stamped `SELF_APPROVED` at once (`decidedBy` = the maker), in the same request. Never for a `FORGOTTEN_CHECKOUT`, and never for a decision a punch opened. `SELF_APPROVED` is a deliberately distinct, permanent value — show it differently from `APPROVED`, so it stays visible that nobody else reviewed it.
- Two admins deciding the same row: the second one gets `422` "This request is no longer waiting for a decision (it is APPROVED)." — refresh the row instead of showing a raw error.

**Current vs history:** with a decided `status` (e.g. the `REJECTED` tab, the flags ATW staff follow up), the list also returns decisions that are no longer current (a newer request replaced them, or they no longer applied); `approval.supersededAt` is set on those (left out = current). Show them muted as history, or hide them — the backend has no "current only" filter yet (Open Questions). For one day's whole story, open the day (step 7).

**What payroll does with the decisions:** a day is credited only once nothing on it is pending — the sweep's `waiting[]` shows such a day as `APPROVAL_PENDING` (or `UNITS_PENDING` while a Piece Rate day's units are missing or undecided). Payroll pays the **approved** overtime minutes and units, no overtime when it was rejected, and no week-off extra when week-off work was rejected (Payroll §1 below).

### Forgotten checkout

Since payroll step 1h-2 the backend flags a forgotten check-out by itself: on a **check-out after the closing time** (refused with `CHECK_OUT_CLOSED`, flag saved — see the daily cycle above), on a **check-in for a later shift** while a day is still open past its closing time (the old day is flagged and the check-in goes ahead; if that check-in is then refused, the flag is undone with it and made again at the next punch), and — since the AO follow-up — when **the assignment ends** (see "Day 1 and the end of an assignment" above). There is still **no scheduled job**: a day nobody punches again stays open until one of these happens or an admin flags it (an hourly job comes with step 1h-4). So keep offering the manual action: list report rows where `checkInAt` is set, `checkOutAt` is missing and the shift has ended (or the assignment has ended), and show "Flag as forgotten checkout" on them.

`POST /admin/attendance/{attendanceId}/forgotten-checkout` (`attendance.mark_forgotten_checkout`, no body) is refused (`422`), in this order, when: there is no check-in; the day already has a check-out — "This day is already flagged as a forgotten check-out." when it was **already flagged** (a day is flagged once — re-flagging used to reopen an already-approved day), otherwise "This day already has a check-out recorded."; or the shift **hasn't ended yet** while the assignment still runs ("The shift of 5 Dec 2026 hasn't ended yet (it ends at 18:00 on 5 Dec 2026); the worker can still check out."). So show the action once the shift end has passed — or at once when the assignment has ended (`assignmentEndedAt` is set): since the AO follow-up the worker can't check out any more, so there is nothing to wait for. On success, `checkOutAt` is pre-filled with the day's limit: the vacancy's own *scheduled* shift end, or the moment the assignment ended when that came earlier (after an extension clash always the shift end) — never an observed time, `checkOutPrefilled` becomes `true` (use this flag to render a "system-filled, pending verification" visual treatment on the row, distinct from a real punch time), no overtime is recorded, and a pending `FORGOTTEN_CHECKOUT` decision opens with you as `requestedBy`.

A forgotten check-out **never self-approves**, even on a single-admin platform — it always waits for a person in the queue. But unlike other requests, **the admin who flagged it may approve it** (the time comes from the shift or the ending, not from them), so a single-admin platform is no longer stuck. It **can't be rejected**: the approver approves it, optionally moving `checkOutAt` **earlier** (between the day's check-in and its limit — the pre-filled time — both included; anything else is `422`, e.g. "A forgotten check-out must be between the check-in (09:00 on 1 Dec 2026) and the moment the assignment ended (14:00 on 1 Dec 2026)."; on a running assignment the message names "the shift end"). A moved time is logged as an `AttendanceAdjustment` (`fieldName`, `oldValue`, `newValue`, `changedBy`, `reason` — `reason` is always empty; there's no field to supply one), which `ManualAttendanceResponse.adjustments` lists — read it back with `GET /admin/attendance/{attendanceId}/history`, since approve answers with the queue item. While the decision is pending, a manual entry for that day is refused ("decide it first"); on a day that was a forgotten check-out, a later manual entry can't move the check-out past that limit either, nor leave the day open again: after a rejected entry cleared its times, the corrected entry must give a check-out, no later than the limit (`422` "This day was a forgotten check-out, so it can't be left open again; enter its check-out time too (no later than the shift end, 18:00 on 4 Dec 2026).", plan §18 AO-17; "the moment the assignment ended" when that is the limit).

**Known, code-documented limitation** worth surfacing to your product owner: the governing spec wants the company *owner* specifically to approve a forgotten checkout. Since no company-portal login/owner concept exists at all, *any* `attendance.approve` holder can approve it for now (plan §18 AO-14).

### Manual entry (single and bulk) — what changed in step 1h-2

`POST /admin/attendance/manual-entry` (`attendance.manual_entry`) now follows the punch rules (plan §18 AO-5), so the form should validate the same things up front: the check-in must be **inside the check-in window** of that date's shift (from `EARLIEST_CHECK_IN_HOURS` before the start to the shift end); **no time in the future**; the date must be one of the assignment's working days (from day 1, see above); the check-in can't be before the worker was accepted (the application's `respondedAt`, compared to the minute; AO follow-up, plan §18 AO-Q4 — `422` "The worker was accepted at 17:30 on 30 Nov 2026, so a check-in at 09:00 on 30 Nov 2026 can't be recorded: attendance must start after the acceptance."); and the check-out, when given, can't be before the check-in and must be **before the shift's check-out closing time** (the shift end plus `FORGOTTEN_CHECKOUT_CUTOFF_HOURS`, 4 hours by default, or sooner when the next date's check-in opens first — the same limit a punch has, plan §18 AO-15, AO-Q1; `422` "The check-out must be before the shift of 4 Dec 2026 stops taking check-outs (22:00 on 4 Dec 2026), the same limit a punch has."). The shift end itself is always allowed: on a day that closes at its shift end (a 24-hour shift, or a long one whose next check-in opens by then) the check-out can be the shift end but not later (`422` "The check-out can be at most the shift end (08:00 on 2 Dec 2026): the shift of 1 Dec 2026 stops taking check-outs at its end, the same limit a punch has."). It is refused for a day with a **face-verified check-in** (offer "Flag as forgotten checkout" instead) and while that day's forgotten check-out waits for a decision. A day whose **check-out** was face-verified (`checkOutFaceVerified: true` in `GET /admin/attendance/{attendanceId}`; the worker checked out by face after a manual entry without one) keeps it: leave the check-out empty, or send it back as the form shows it — the **same minute** counts as unchanged (e.g. `18:07` for a punch at 18:07:37) — and the exact punch stays, to the second (the new `MANUAL_ENTRY` decision's `enteredCheckOutAt` is the punch time). A different minute is `422` ("This day's check-out (18:07 on 4 Dec 2026) was face-verified, which a manual entry can't replace; leave the check-out out to keep it."). That is also how to correct the check-in of such a day, whose manual entry can't be rejected (plan §18 AO-17). If the face check-out is before the check-in typed, the entry is `400` "This day's face-verified check-out (12:00 on 4 Dec 2026) is before this check-in; enter a check-in before it." — ask for an earlier check-in, because the face check-out can't change. (Any other check-out on file before the check-in gives `400` "The check-out on file (12:00 on 4 Dec 2026) is before this check-in; enter the check-out time too.") The date must also be a day payroll pays (plan §18 AO-18, `422`): nothing for an application that was never accepted, nothing for an assignment that ended as a day-1 no-show, and nothing after the day an assignment ended — e.g. "The assignment ended on 3 Dec 2026, so the shift of 4 Dec 2026 can't be recorded: payroll pays no day after the ending." The ending day itself is fine, but its check-in must be **before the moment** the assignment ended (a punch needs an active assignment, so an entry follows the same rule): an auto-exit recorded at 00:15 on 5 Dec ends the assignment before that date's 09:00 shift, so that shift can't be entered (`422` "The assignment ended at 00:15 on 5 Dec 2026, so a check-in at 09:00 on 5 Dec 2026 can't be recorded: attendance must start before the ending."), while a worker removed at 17:00 after working from 09:00 can still have that day entered. On an ended assignment the check-out can't be after the ending either (AO follow-up, plan §18 AO-Q3): `422` "The assignment ended at 14:00 on 30 Nov 2026, so a check-out at 15:00 on 30 Nov 2026 can't be recorded: attendance must end by the ending." (A check-out past both the ending and the closing time gets this message, the limit that binds.) After an extension clash the limit is that day's shift end when it is later — `422` "The assignment ended at 11:00 on 30 Nov 2026 (an extension clash), so this day's check-out can be at most its shift end (18:00 on 30 Nov 2026); a check-out at 18:30 on 30 Nov 2026 can't be recorded." The vacancy application's `assignmentEndedAt` / `assignmentEndedReason` let the form grey out such dates, and on the ending date take only a check-in before `assignmentEndedAt`. Leaving the check-out empty (the shift is still going on) is refused when the assignment has ended (`422` "The assignment ended at 10:00 on 1 Dec 2026, so this day can't be left open; enter its check-out time too."), when the worker is checked in on another day, or once the day's closing time has passed. **Overtime is now recorded from the entered times** (before, a manual entry never recorded any), and opens its own `OVERTIME` decision in Manual mode. A manual entry opens a `MANUAL_ENTRY` decision (plus `OVERTIME` / `WEEK_OFF_WORK` when they apply), all with the recorder as `requestedBy`; to correct an entry, enter the day again — the approver can't edit it. A rejected manual entry (an absence now) may also be entered again.

`POST /admin/attendance/manual-entry/bulk` applies one date and time to **1 to 200** assignments (more is `400`; the limit counts the ids as sent, and the service checks it too), with the same rules per item, each against its own shift and its own assignment's acceptance and ending (so the closing time, a check-in at or after the moment an assignment ended or before its acceptance, a check-out after an ending, or a check-out in a different minute from a day's face-verified one can fail some items and not others — each such item is listed in `failures[]` with the single entry's message). A repeated id is entered **once**, so `successCount` counts each assignment once (plan §18 AO-20). It still answers `200` with `successCount` and `failures[]`; since step 1h-2 **every** failure, an unexpected one included ("Unexpected error; see the server logs."), is reported for its own item and the rest go on.

### Company attendance settings (grace window & approval modes)

`GET /admin/attendance/settings/{companyId}` (`attendance.view`) never 404s — it returns the company's own customized row if one is effective today, else a synthesized platform default (`companyOverride: false`, no `effectiveFrom`, `AUTO` for late arrival, week-off work and normal day, and — since payroll step 1h-2 — **`MANUAL` for overtime**; it was `AUTO`). `PUT /admin/attendance/settings/{companyId}` requires **`SUPER_ADMIN` specifically** — `@authz.isSuperAdmin()`, not any `attendance.*` permission code, so an admin holding `attendance.approve` (or even all of `attendance.*`) still gets `403` here. A change **always** takes effect from tomorrow — there's no `effectiveFrom` field on the request, by design; don't build a date picker for this.

These four modes (`lateArrivalApprovalMode`/`overtimeApprovalMode`/`weekOffWorkApprovalMode`/`normalDayApprovalMode`, each `AUTO`/`MANUAL`) are exactly what decides whether a punch opens a `LATE_ARRIVAL`, `OVERTIME`, `WEEK_OFF_WORK` or `NORMAL_DAY` decision for a given company (`MANUAL` opens one, `AUTO` opens nothing) — if you're building an admin screen to explain *why* a day waits in the queue, this is the configuration to surface alongside it. `normalDayApprovalMode` is new in step 1h-2 ("approve every normal day") and **optional** in the `PUT`: left out, the mode in force for the company is kept, so an older settings screen that doesn't send it changes nothing. A company row saved before step 1h-2 keeps the overtime mode it chose.

### Reports

`GET /admin/attendance/reports/daily` (`attendance.view`) is paginated and requires `attendanceDate`; the most specific of `vacancyApplicationId` > `vacancyId` > `companyId` wins if more than one is given. `GET /admin/attendance/reports/monthly` is a **plain, unpaginated list** (bounded by a calendar month's own day count) and requires **exactly one** of `vacancyApplicationId`/`workerId` — giving both or neither rejects with `400`. A `workerId` monthly register resolves every assignment that worker has *ever* held, so a worker who changed assignments mid-month shows rows from both in the same grid. Since payroll step 1h-2 every report row carries its current `approvals` (show a small "waiting" marker when one is `PENDING`), and the daily report's `approvalStatus` filter is gone (an old client that still sends it is simply ignored) — to list what waits for a decision, use the approvals queue.

### Backend-computed fields — never recompute these client-side

- **`attendanceDate`** on check-in — resolved server-side via the night-shift rule; don't derive it from the device's local date.
- **`overtimeMinutes`** — always server-computed from the shift config, grace window, and company overtime settings.
- **`approvals`** (which decisions a day waits for, their `status` and `overdue`) — entirely routing logic owned by the backend (grace window breach, week-off work, overtime threshold, the company modes, self-approval detection). The client never opens a decision; it only approves or rejects one in the queue. (`approvalStatus`/`approvalReason`/`unitsApprovalStatus` were removed in step 1h-2.)
- **The check-in window and the check-out closing time** — never decide client-side whether a check-in or check-out is still allowed; call the endpoint and handle `CHECK_IN_CLOSED` / `CHECK_OUT_CLOSED` (their messages carry the exact times).
- **Day 1** — which dates an assignment can record is decided server-side (from `respondedAt`, the shift and the vacancy's start date); handle the refusal messages rather than computing it.
- **`checkOutPrefilled`** — a provenance flag, not a live "still a guess" indicator; it stays `true` forever once set, even after a human edits the value during approval.
- **`status`** (`PRESENT`/`ABSENT_EXCUSED`/`ABSENT_UNEXCUSED`/`ON_LEAVE_PAID`) — a derived fact, never asserted by the manual-entry form (manual entry can only create `PRESENT` rows; there is no "manually record an absence" action — the only way a person makes an absence is rejecting a manual entry in the queue, since step 1h-2).
- **Trial-pass status** — `AttendanceService.isTrialPassed(vacancyApplicationId)` genuinely exists and is computed server-side (cumulative worked minutes vs. a threshold derived from `trialPeriodDays`×shift-length for SALARY, or `trialPeriodHours` for everything else) — but tracing every caller confirms **it is not exposed on any response DTO in either the Vacancy or Attendance admin APIs**. It's consumed only internally by the payroll credit sweep (releasing/forfeiting `HELD` payroll credits). If your UI needs to show "has this worker passed their trial?" today, there is currently no endpoint to call for it in these two modules — see Open Questions.

### DTO patterns used here

`AttendanceReportRowResponse` is genuinely shared between the daily and monthly reports (the locked "share unless a heavier per-row cost justifies a split" rule). The three single-row mutating endpoints (manual entry, forgotten-checkout, units) all return the heavier `ManualAttendanceResponse` instead, and so does the read-only day history (`GET /admin/attendance/{attendanceId}/history`, since step 1h-2); it embeds that same `AttendanceReportRowResponse` as its `row` field plus `recordedBy`/`approvalHistory`/`adjustments` — an acceptable one-time extra lookup for a single day, not for a whole report page (bulk manual entry returns only a `BulkActionResult`). Since step 1h-2 one decision shape, `AttendanceApprovalResponse`, is used everywhere (`approvals`, `approvalHistory`, and `approval` in a queue item), and `AttendanceApprovalQueueItemResponse` is shared by the queue list and the approve/reject answers. Separately, `GET /admin/attendance/{id}` (the online-punch side) returns its own `AttendanceResponse` (raw GPS/face-score/device detail per side) — a genuine split from the report DTOs, but this split is a historical artifact (two concurrently-built halves of the module once modeled the same table independently), not a deliberate per-row-cost decision. Leave applications share one `LeaveApplicationResponse` across apply/decide/list; EL balance shares one `WorkerElBalanceResponse` across get/adjust.

---

## Payroll

Payroll is ATW's financial engine: it turns a worker's attendance (or, for piece-rate work, approved output) into real money figures — gross pay, one **earning line** per Pay Structure component (Basic, HRA, Conveyance, Bonus, EL, overtime, night allowance, ...), one **statutory line** per statutory row (PF, ESIC, gratuity, ...), deductions, the part paid into funds, and a final net amount — then carries those figures through a two-stage monthly close. *(Since payroll redesign step 1f, 21 Dec 2026, credits come from the new engine and the old fixed Basic/HRA/PF/ESIC fields are gone — see the "Breaking changes in step 1f" box in [docs/payroll-api.md](docs/payroll-api.md).)* Everything in this section is served under `/api/v1/admin/payroll/...` (plus `/api/v1/admin/deductions`), and **every one of these endpoints is admin-console-only today** — there is no worker-facing or company-facing portal auth anywhere in this backend yet. If product wants a company dashboard or a worker-facing payslip view, that is new backend work, not a frontend-only task; nothing currently exposed would be safe to expose directly to a non-admin caller (several endpoints return completely unmasked financial/statutory data — see `GET /payroll/credits` and the ECR/ESIC report).

Every call needs a bearer access token plus one exact `module.action` permission string (e.g. `payroll.view_credits`); a super-admin bypasses every check, but — confirmed directly in this codebase's permission-check code (`PermissionChecker`) — that bypass only ever matches the literal granted-authority string `SUPER_ADMIN`. There is no `"*"` wildcard bypass anywhere, regardless of how the auth model is described elsewhere.

### 1. From a worked day (or unit of output) to a payroll credit

The core data model is simple: one **payroll credit** row = one `(assignment, calendar day, credit type)` earning event. A credit is never created directly by an admin action — it is only ever produced by a **sweep** that walks every assignment's settled attendance up to the **last day whose shift has ended** (yesterday, or the day before while a night shift that started yesterday is still running — since payroll step 1h-2, plan §18 AO-19), and computes credits for each day that is actually final:

- A worked day must be checked out, and **none of its attendance decisions may still be pending** (since payroll step 1h-2: a pending manual entry, forgotten check-out, late arrival, normal day, overtime or week-off decision all hold it, `APPROVAL_PENDING`; see Attendance → the approvals queue).
- A `PIECE_RATE` day additionally needs its units recorded **and decided** (`UNITS_PENDING` until then); payroll pays the approved units — perhaps fewer than recorded, 0 when rejected.
- A day that isn't final yet **stops** that assignment's walk (retried on the next sweep run); since step 1f the sweep's response lists it under `waiting[]` with the reason (`ATTENDANCE_MISSING`, `APPROVAL_PENDING`, `CHECKOUT_MISSING`, `UNITS_PENDING`, `FIRST_DAY_PENDING`).
- An absent day (excused or not) earns nothing but still counts as "settled," so the walk moves past it.
- A **Salary** vacancy pays **every employed calendar day**, week-offs included (one `SALARY_DAY` credit each, salary ÷ days in the month), so a full month pays exactly the salary. Absences get nothing. A week-off before the worker's first attendance waits for day 1 (`FIRST_DAY_PENDING`) and is paid once the worker comes; a day-1 no-show gets nothing. Employed days start at day 1 (see Attendance → "Day 1 and the end of an assignment"); an assignment with no working day at all (every day a week-off, or none left before the vacancy's end) can never be a day-1 no-show, so its week-offs don't wait (AO follow-up).

Once a day is eligible, the engine (the same one Pay Structures' Try it uses) works out, in this order: the **earning** (a daily rate; an hourly rate × the shift's paid hours; a piece-rate day is `units × rate`; a Salary day is salary ÷ days in the month; since step 1h a part day earns its **share of the shift**, the minutes present inside the shift ÷ the shift's minutes, so 13:00–18:00 of a 9:00–18:00 shift is 300/540 of the day; Piece Rate still earns per unit) → the **earning lines** from the vacancy's locked Pay Structure (Basic, allowances, benefits, Extra Pay such as night allowance) → the **deduction walls** (see §4) → the **statutory lines** (each zeroed out if the worker's designation has that statutory switch turned off) → a final **net amount** = gross − worker statutory − the part paid into funds − deductions.

One worked day can produce **up to three credits** for the same date: the day itself (`DAY`, or `SALARY_DAY` for Salary), a `WEEK_OFF_WORK` credit when the day is one of the vacancy's week-offs, and an `OVERTIME` credit for approved overtime (only when the vacancy allows it). Since step 1h-2 those two follow the day's decisions: `OVERTIME` pays the minutes the approver allowed (the recorded minutes in Auto mode) and is not made when the overtime was rejected; `WEEK_OFF_WORK` is not made when the week-off work was rejected (the day's own credit still pays the hours). Since step 1f these Extra Pay credits are ordinary credits with totals and earning lines (no more all-`null` overtime rows). A trial day is a normal credit with `trial: true` (the `TRIAL` type is gone). Every credit is keyed uniquely by its `(assignment, date, credit type)` triple, so re-running the sweep is always safe — it never double-books a day.

One detail worth knowing before you render anything: every money field on a payroll credit (and on each of its lines) is stored to **6 decimal places** (not the 2dp you'll see almost everywhere else in this system), by deliberate design — daily figures stay at full precision and are only rounded once, at month-end, inside the reports (and with `CEILING` rounding, not the usual `HALF_UP`). So a single credit row showing `142.857143` is correct and expected; a monthly total showing `142.86` is also correct — they are not the same kind of number, and the frontend should never try to reconcile one from the other itself (see the Standing Rule below).

**Operationally important, and worth surfacing to whoever owns the admin UI:** this entire computation — and everything in §3 below about a trial resolving — only happens when something actually calls the sweep. The sweep service and its controller have **no `@Scheduled` trigger anywhere in this codebase**. The endpoint (`POST /api/v1/admin/payroll/credits/sweep`, permission `payroll.run_sweep`) is explicitly documented in its own code as callable on demand, with no scheduled trigger. Since step 1f it first records missed attendance days as absences, then credits, and **answers with a result object** (counts, `problems[]` with a message per failed assignment, `waiting[]` with the day and reason) instead of a bare number — show it after a "Run sweep now" action ([docs/attendance-api.md](docs/attendance-api.md) §4.6). The same is true of month-close (§6). In other words: despite the business process being designed around something like a nightly job, nothing in this repository runs it on a timer today. Until either an external scheduler (e.g., an Azure-side scheduled job) is wired up outside this codebase, or the admin frontend exposes an explicit "Run sweep now" action, new credits simply will not appear and held trial credits will not resolve. This is flagged again in Open Questions below because it's a real gap the developer should consciously decide on, not something to silently assume away.

### 2. Trial credits: the `HELD` state, and what the UI must show

A vacancy's trial period can be configured as **paid** or **unpaid**. A paid trial changes nothing about payability — the worker is paid normally throughout; the credit merely carries `trial: true` for the record (since step 1f; it used to be a `TRIAL` credit type). An **unpaid** trial is different: every credit a day produces (the day credit, and a same-day week-off-work or overtime credit, independently) is computed **in full** — same precision, same lines, same statutory treatment as any other day — but is saved with status `HELD` instead of `OPEN`, for as long as the trial hasn't been passed. This applies uniformly to every credit type a day can produce, not just one.

`HELD` is a real, deliberate state with real consequences elsewhere in the system, not just a cosmetic flag:
- A `HELD` credit is excluded from both stages of month-close (§6) — a company's month can close in full while that worker's trial-pending days just sit there, untouched.
- A `HELD` credit is worked out against the worker's running monthly employee-PF cap but not added to it until it is released, because nothing has actually been deducted from anyone yet.
- Since step 1f, a `HELD` (or `FORFEITED`) credit is **left out of the payslip, salary sheet and ECR/ESIC report** totals.

**What this means for the frontend:** a `HELD` credit must be rendered as visually and functionally distinct from a normal, payable credit — think a neutral/amber "Pending trial outcome" badge, never the same green/confirmed styling as an `OPEN` credit, and never folded into any "available," "payable," or "withdrawable" total shown to a company or admin. **Changed in step 1f:** the payslip, salary sheet and ECR/ESIC reports (under `/api/v1/admin/payroll/reports/...`, permission `payroll.view_reports`) now sum **payable** credits only (`OPEN`, `EARNINGS_CLOSED`, `PENDING_WALLET_CREDIT`), so their totals no longer include `HELD` or `FORFEITED` money. The earning calendar still lists **every** credit, now with its `status` and `trial` flag, so it can show "pending trial" and "forfeited" days. To say "N days are still pending a trial outcome", count them from the earning calendar or the credit ledger (`GET /api/v1/admin/payroll/credits?statuses=HELD`, or `?trial=true`).

| `PayrollCreditStatus` | What it means | Treat as payable/withdrawable in the UI? |
|---|---|---|
| `HELD` | Computed in full, but belongs to an unresolved unpaid trial | **No** — show a distinct "pending" state |
| `OPEN` | Just computed, or just released from `HELD`; company+month still open | Yes |
| `EARNINGS_CLOSED` | Company+month passed the first month-close stage | Yes |
| `PENDING_WALLET_CREDIT` | Company+month fully closed | Yes — and currently the final state any credit ever reaches (see §7) |
| `FORFEITED` | Unpaid trial not passed when the assignment finished | **No, never** — terminal, kept only for audit/record |

### 3. Release vs. forfeit: how a trial actually resolves

Whether a `HELD` credit turns into something payable or disappears is **never an individual admin judgment call**. There is no "approve this worker's trial" button anywhere for a single credit. Instead, every time the sweep runs, it checks each assignment with a trial configured against one real, worked-time-based fact — whether the trial has actually passed — and then:

- If the trial has passed: **every currently-`HELD` credit for that assignment is released at once** (`HELD → OPEN`), as a batch, not one at a time. A released credit becomes an ordinary payable credit — there is no "this used to be held" flag left anywhere on the row; `status` is simply `OPEN`.
- If the trial has **not** passed when the assignment **finishes** — the worker left or was exited, or (since step 1f) the vacancy simply reached its end date: **every currently-`HELD` credit for that assignment is forfeited instead** (`HELD → FORFEITED`) — terminal, the worker never receives this amount, kept in the ledger purely so a report can show "this day was worked and computed, but forfeited on trial failure" rather than the row simply vanishing. After that the sweep marks the assignment **settled** and stops visiting it.

So: the *decision* is fully automatic and deterministic — correct, in the sense that no admin needs to individually adjudicate a trial outcome. But as covered in §1, the *trigger* for that decision (the sweep) is on-demand only in this codebase today, not an actual nightly job. Practically, that means: a trial can sit "obviously passed" or "obviously failed" for real-world days without its `HELD` credits actually flipping, until someone or something calls the sweep endpoint again.

There is also no notification, email, or in-app alert wired to a `HELD → OPEN` or `HELD → FORFEITED` transition anywhere in the code read for this guide. There is no push event the frontend can subscribe to. The practical implication: **the frontend should treat credit status as something to re-fetch, not cache** — re-pull a worker's or company's credits after you know a sweep has run (e.g., right after your own UI triggers one, if that action is exposed), and avoid holding onto an assumption that a credit you fetched earlier as `HELD` is still `HELD` by the time it's displayed again. If the product intent is for a company/admin to be told "your worker's trial just passed, these N days are now payable," that notification does not exist yet and would need new backend work — surfaced as an open question below.

### 4. Deductions: how they attach to a credit

A company-side deduction (of any deduction type: seeded Food, Accommodation, Travel and Custom, plus any an admin adds — [docs/payroll-api.md](docs/payroll-api.md) §6.7) is looked up fresh every time a day's credit is computed: the engine resolves which deductions apply to that worker at that company on that credit date. **What each deduction actually took is then stored with the credit** (table `payroll_credit_deduction`, since `V66`) and never recomputed. Since step 1f a deduction is taken **only from the day credit of a worked day** — never from an overtime or week-off-work credit, and never from a Salary week-off.

Two practical consequences worth knowing:
- A **recurring** deduction applies to every future eligible day indefinitely. There is deliberately no "still active" flag on it — it naturally stops mattering the moment the worker's assignment ends and no more credits are ever generated for that worker+company pair. This is a stated design choice, not a gap.
- A **one-time** deduction is consumed — marked "applied" — the very first time it's counted into a credit's deduction pool at all, even if the wall below (DEDUCTION_CAPPED) reduced how much of it was actually deducted that day. There is no partial-consumption or roll-forward-to-next-day concept; once counted, it's done. The claim is atomic, so two sweeps at once can't both take it. A recurring deduction is taken at most once per date.

Only deductions whose type needs approval (seeded: Custom) require maker-checker approval (a *different* admin than whoever requested it must approve it) before they count toward anything; the others (seeded: Food, Accommodation, Travel) are usable the instant they're created. The need is fixed when the deduction is made. A deduction still `PENDING_APPROVAL` or `REJECTED` is simply never counted — it can never silently reduce a worker's pay.

The amount actually deducted from one credit is capped at the **lower** of two walls, both measured on the pay that goes to the wallet (gross minus the part paid into funds): (that wallet pay minus the day's minimum-wage floor, while the Payroll Setting `MIN_WAGE_WALL` is On) and (`MAX_TOTAL_DEDUCTION_PERCENT` of that wallet pay, seeded 50%), each floored at zero — so with the seeded settings a worker's take-home can never be pushed below minimum wage, and no more than half of one day's pay can ever be deducted this way. The credit row carries the capped total (`totalDeductionsApplied`); the **breakdown** (type, amount actually taken, whether recurring, and the admin's stated reason) is in the credit detail (`GET /api/v1/admin/payroll/credits/{id}` → `deductions[]`), on the earning-calendar report (per day, next to that day's statutory lines and net) and on the payslip (`deductions[]`, one per deduction, with its reason).

### 5. Anomalies: build this as a prominent "needs attention" widget

Anomalies are raised automatically, as a pure side effect of computing a credit — never a precondition. The credit is always saved in full; an anomaly is only a note next to it. Nothing is ever blocked, delayed, or rolled back because of one; this "payroll never stops" behavior is explicit and repeated throughout the codebase, not incidental.

Five kinds exist: `MISSING_UAN` / `MISSING_ESIC` (worker-level — the worker has no UAN/ESIC number on file and the credit has EPF/ESIC lines), `MISSING_DOB` (worker-level, new in step 1f — no date of birth on file, so the statutory age rules such as "EPS stops at 58" used age 0), `NEGATIVE_NET` (one specific day's net came out below zero), and `DEDUCTION_CAPPED` (the wall in §4 actually reduced what was requested). The worker-level ones are de-duplicated so the same worker isn't re-flagged every day while one is already open — since step 1f safely, even when two sweeps run at once (a unique database index). Resolving one is a one-way administrative attestation — an admin marks it fixed, optionally with a free-text note — and **nothing re-checks the underlying condition at resolve time** (resolving a `MISSING_UAN` anomaly doesn't itself add a UAN number anywhere). If the same condition is still true next time a credit is computed for that worker, a brand-new anomaly is raised; the old resolved one is never reopened.

**Why this deserves a dashboard-level "needs attention" widget rather than being buried in a report screen:** by design, nothing else in the system ever stops or flags these conditions on its own. A negative-net day still pays out as a negative net, over and over, with no other visual cue. A worker with no ESIC number on file keeps having payroll computed for them, sweep after sweep, with their ESIC effectively calculated against incomplete statutory data. The **only** place any of this surfaces at all is the anomaly worklist (`GET /api/v1/admin/payroll/anomalies`, permission `payroll.manage_anomalies`). If this worklist isn't visible, filterable (by `resolved=false` as the default working view), and easy to act on from a prominent spot — not several clicks deep — these conditions can silently accumulate indefinitely. One small implementation note: "ageing" (how long an anomaly has sat open) is deliberately *not* computed server-side — the API itself documents that the caller derives it from `detectedAt`. That's fine for the frontend to compute itself: it's plain elapsed-time display math, not a financial or business-rule value (see the Standing Rule — the line is about money and business-rule outputs, not date arithmetic for display).

### 6. Month-close: what becomes locked, and when

Closing is **per company, per calendar month** — never platform-wide, never per-worker — and strictly two-stage and sequential: `OPEN → EARNINGS_CLOSED → FULLY_CLOSED`.

- **Stage 1 (earnings close):** every then-`OPEN` credit for that company+month moves to `EARNINGS_CLOSED`.
- **Stage 2 (full close):** everything not already at the wallet stage (both still-`OPEN` and `EARNINGS_CLOSED`) moves to `PENDING_WALLET_CREDIT`.
- **`FULLY_CLOSED` is permanently terminal** for that company+month — no code path anywhere ever reopens it. A correction after this point is designed to become a brand-new credit dated in a *later* month, a mechanism that isn't built yet.

`HELD` credits are invisible to both stages — they're simply excluded from the underlying queries, which means a company's month can be fully closed while that same company's trial-pending credits are still sitting `HELD`. There is no code path that later sweeps a credit released after that point back into an already-fully-closed month — once released, it just becomes an ordinary `OPEN` row sitting inside a month that can never be closed again. This is a genuine, confirmed gap worth flagging to the developer rather than assuming is handled (see Open Questions).

Like the credit sweep, both close actions are **on-demand only** — no scheduled trigger exists for either stage; an admin explicitly decides when the real-world moment has arrived and calls the corresponding action. One behavioral quirk worth building the UI around: calling a close action when the month isn't in the right starting state (e.g., closing an already-closed month) surfaces as a generic `INTERNAL_ERROR` (500), not a clean `422` — by explicit design, since the backend treats this as "an operator mistake," not a user-facing business rule violation. The frontend should pre-fetch the month's current state and disable/relabel the action once it's already past the relevant stage, rather than relying on the error response to explain what went wrong.

Separately, TRRN/challan-filing details (a post-filing banking reconciliation record) can be recorded at any time, regardless of the month's close state — this is always a manual admin data-entry action reflecting a real government-portal filing step, never computed by this system.

### 7. A note on `PENDING_WALLET_CREDIT` and the wallet

`PENDING_WALLET_CREDIT` is named for what should happen next — crediting a worker's wallet — but a full codebase search confirms **no wallet module exists anywhere in this backend today.** This status is, right now, simply each affected credit's final, stable resting state. Nothing currently reads or advances a credit further once it reaches this status. Do not build any frontend flow that assumes a wallet balance, a disbursement, or a payout actually happens when a credit reaches `PENDING_WALLET_CREDIT` — as far as this backend is concerned, nothing further occurs.

---

> ### Standing rule: the frontend never calculates payroll, attendance, or financial values
>
> **Every payroll, attendance, or financial figure the frontend displays must come directly from a backend response field — never be computed, re-derived, rounded, or "sanity-checked" by frontend code.** This includes, without exception:
> - Gross pay (`grossAmount`), and every earning line (Basic, HRA, Conveyance, Bonus, EL, overtime, night allowance, ...)
> - Every statutory line (employee and employer PF, EPS, EDLI, admin charges, employee and employer ESIC, gratuity, any row added later) and the `workerStatutoryTotal` / `companyStatutoryTotal` / `fundTotal` figures
> - Any individual deduction amount, and the aggregate `totalDeductionsApplied`
> - The final net/payable amount
> - Any monthly total shown on a payslip, earning calendar, salary sheet, or ECR/ESIC screen
>
> This holds **even when a value looks like simple arithmetic you could trivially redo** — e.g., `netAmount = grossAmount − workerStatutoryTotal − fundTotal − totalDeductionsApplied` looks obvious (and does hold exactly on one credit), but the real computation behind each of those figures involves deduction walls, a running monthly PF cap, per-designation statutory on/off switches, and each vacancy's own Pay Structure — none of which the frontend can see. Separately, month-end totals are rounded independently of each other using `CEILING` (not the more familiar `HALF_UP`), so they will not always cross-foot to the exact paisa against one another — another reason reconstructing one figure from the others will produce a number that looks "wrong" even when the backend's own numbers are correct.
>
> The one narrow, confirmed exception is **display-only date arithmetic that carries no financial meaning** — e.g., computing an anomaly's "age" from its `detectedAt` timestamp is explicitly left to the caller by this API. That is the boundary: elapsed-time display math is fine; any rupee figure is never fine to re-derive.

---

## Frontend UX & Visualization Guidance

### Scope of this section

This section gives screen-level UX guidance — colors, icons, layout, and empty/loading/error patterns — for the **Vacancy**, **Attendance**, and **Payroll** admin-console modules covered elsewhere in this guide. It assumes a Next.js/React frontend but makes no assumption about which component library you've picked (Tailwind, shadcn/ui, MUI, Ant Design, or plain CSS): colors are given as literal hex values, not tied to any one framework's theme system, and icons are named from `lucide-react` (a common, dependency-light icon set in the Next.js ecosystem) purely as a reference point. If your project uses a different icon library, map each suggested icon to its nearest equivalent — these are suggestions to keep the UI visually consistent, not a hard requirement.

Important constraint to design around: **none of these three modules has worker-facing or company-facing portal auth yet** — every screen below is an internal admin-console screen used by your own ops/support staff. Keep that in mind for empty states and calls-to-action (e.g. "no vacancies yet" always means "no admin has created one," never "no company has posted one" — there is no company self-service posting flow to wait on).

### 1. Semantic color tokens

Define these once as design tokens (CSS variables, a Tailwind theme extension, an MUI/AntD theme object — whatever your stack expects), then reference the token name everywhere below instead of hardcoding hex per screen.

| Token | Meaning | Icon/text hex | Background tint hex | Border/accent hex |
|---|---|---|---|---|
| `success` | Positive, approved, healthy, or a good outcome — terminal or ongoing | `#16A34A` | `#DCFCE7` | `#86EFAC` |
| `warning` | Needs attention soon, pending, held, or a caution-level state | `#D97706` | `#FEF3C7` | `#FCD34D` |
| `danger` | Rejected, cancelled, forfeited, or an unresolved problem | `#DC2626` | `#FEE2E2` | `#FCA5A5` |
| `info` | Ordinary, in-progress, or purely informational — not good or bad | `#2563EB` | `#DBEAFE` | `#93C5FD` |
| `progress` | An advanced-but-not-final step in a multi-stage lifecycle | `#7C3AED` | `#EDE9FE` | `#C4B5FD` |
| `neutral` | A plain category/provenance tag, or "closed/archived — nothing left to do" | `#64748B` | `#F1F5F9` | `#CBD5E1` |

Notes:
- These are light-mode starting values, not independently contrast-audited for every background — confirm actual contrast against your final surface colors (WCAG 1.4.11 for icons/UI components, 1.4.3 for text), and derive dark-mode tints from the same hue rather than reusing these tints directly (they read as washed-out on a dark surface).
- **Never encode status by color alone.** Every mapping below pairs a color with both an icon and a visible text label. This isn't just an accessibility nicety here — a few statuses below (e.g. `APPROVED` vs `SELF_APPROVED`, `APPROVED` vs `SILENTLY_APPROVED`) are deliberately kept as *separate backend values specifically so the UI can tell them apart*; collapsing them to the same color+icon would defeat the reason the backend distinguishes them at all.

### 2. Icon convention

A small, reused "core" icon set carries most of the meaning below; a handful of domain-specific icons are layered in only where they genuinely aid recognition. Reusing the same icon for the same meaning everywhere (e.g. `AlertTriangle` always means "needs attention," never anything else) compounds in value as the admin console grows — prefer that over a uniquely clever icon per row.

| Icon (`lucide-react`) | Core meaning |
|---|---|
| `FileEdit` | Draft / freely editable |
| `CircleDot` | Live / open / actively ongoing |
| `Clock` | Pending a decision |
| `Hourglass` | Held, awaiting a future/uncertain outcome |
| `CheckCircle2` | Approved / done / good outcome |
| `UserCheck` | Approved automatically, without a distinct second approver |
| `XCircle` | Rejected / declined |
| `Ban` | Cancelled / forfeited — a stronger, more final negative than "rejected" |
| `AlertTriangle` | Anomaly / unresolved, needs attention |
| `Lock` | Closed, locked, no further action possible |
| `MinusCircle` | Not required / not applicable |
| `Wallet` | A pending money movement |
| `RefreshCw` | Needs a replacement/refill, or a retry |
| `FileClock` | A multi-step close/approval process, partway through |

These exact export names could not be verified against an installed `lucide-react` version — this backend repo has no frontend code to check against. Confirm each import resolves and swap in the nearest equivalent your installed version actually exports; treat every icon name in this document the same way.

### 3. Status → color → icon mapping

#### 3.1 Vacancy lifecycle — `vacancy.domain.VacancyStatus`

| Value | Token | Icon | Why |
|---|---|---|---|
| `DRAFT` | `neutral` | `FileEdit` | Freely editable, nothing public yet — a plain "in progress" draft, not a judgment call |
| `PUBLISHED` | `success` | `CircleDot` | The vacancy is live and workers can apply/be assigned — the healthy, working-as-intended state |
| `CANCELLED` | `danger` | `Ban` | Admin-initiated stop — a genuinely terminal negative outcome |
| `COMPLETED` | `neutral` | `CheckCircle2` | Ran its course normally — a good but archival outcome, so it reads as "settled," not "actively good" |

Build this, but know the limit of what's live today: per `VacancyStatus`'s own Javadoc (`vacancy/domain/VacancyStatus.java`), only `DRAFT → PUBLISHED` has a real transition this phase (`Vacancy#publish`). `CANCELLED` and `COMPLETED` are modeled and safe to build the badge for, but no backend flow writes them yet — don't expect to exercise those two rows against live data.

#### 3.2 Vacancy applications & assignments — `vacancy.domain.VacancyApplicationStatus`

| Value | Token | Icon | Why |
|---|---|---|---|
| `PENDING` | `warning` | `Clock` | Awaiting a decision |
| `ACCEPTED` | `success` | `CheckCircle2` | The worker is assigned |
| `REJECTED` | `danger` | `XCircle` | A company/admin decision against the applicant |
| `WITHDRAWN` | `neutral` | `LogOut` | The worker's own choice to step back — not a rejection, so it shouldn't look like one |

**Important, non-obvious point grounded directly in the entity's own Javadoc:** `ACCEPTED` is a one-way decision value that *never changes again*, even after the assignment ends — "is this assignment still active" is a **separate fact**, read from `assignmentEndedAt`/`assignmentEndedReason`, not from `status`. Do not treat an `ACCEPTED` badge alone as "currently active." If `assignmentEndedAt` is non-null, show a secondary "Ended" indicator alongside the still-`ACCEPTED` badge, labeled with the reason (see 3.10 below).

#### 3.3 Vacancy refill signals — `vacancy.domain.VacancyRefillSignalStatus`

| Value | Token | Icon | Why |
|---|---|---|---|
| `OPEN` | `warning` | `RefreshCw` | This vacancy's slot still needs a replacement worker |
| `CLOSED` | `success` | `CheckCircle2` | A replacement was assigned and the signal was closed |

A signal is append-only history (never deleted, only closed) per its own Javadoc — a worklist/filterable list view suits this better than a detail page.

#### 3.4 Attendance facts & approvals

**`attendance.domain.AttendanceStatus`**

| Value | Token | Icon | Why |
|---|---|---|---|
| `PRESENT` | `success` | `CheckCircle2` | Worked as expected |
| `ON_LEAVE_PAID` | `info` | `CalendarCheck2` | Not a problem, but also not a workday — purely informational |
| `ABSENT_EXCUSED` | `warning` | `CalendarOff` | Absent, but covered by a leave application — doesn't count toward auto-exit, so it shouldn't look as severe as unexcused |
| `ABSENT_UNEXCUSED` | `danger` | `CalendarX2` | Unannounced absence — this is the value that counts toward the 3-consecutive-day auto-exit rule |

**`attendance.domain.ApprovalStatus`** — the status of one attendance decision (`approval.status`), reworked in payroll step 1h-2. The old `NOT_REQUIRED` / `PENDING_APPROVAL` values are gone: a day that needs nothing simply has `approvals: []` (render nothing, not a "Not required" badge).

| Value | Token | Icon | Why |
|---|---|---|---|
| `PENDING` | `warning` | `Clock` | Waiting for an admin's decision — the only status with actions. Add an `AlarmClock` marker when `overdue` is `true` (24 hours or more) |
| `APPROVED` | `success` | `CheckCircle2` | A distinct eligible admin approved it (for overtime/units perhaps fewer than requested — show `approvedMinutes` / `approvedUnits` next to the requested figure) |
| `SELF_APPROVED` | `info` | `UserCheck` | Approved at recording time because no other active admin could approve it — deliberately *not* the same green `CheckCircle2` as `APPROVED`, since the backend keeps these as separate values specifically so a reviewer can tell "checked by someone else" apart from "nobody else was available to check it" |
| `SYSTEM_APPROVED` | `info` | `Cpu` | Approved by the system. Nothing writes it yet (step 1h-4's billing-day approvals); `decidedBy` is `"System"` |
| `REJECTED` | `danger` | `XCircle` | An admin rejected it; always show `rejectReason`. On a manual entry the day became an absence |
| `CANCELLED` | `neutral` | `MinusCircle` | Retired before anyone decided it — replaced by a newer request, or no longer applying (a manual entry replaced the day's forgotten check-out, late arrival or normal day, or a rejected manual entry retired the day's other requests). History only, muted |

**`attendance.domain.ApprovalSubject`** — what a decision is about. A category tag, not a sentiment: use `neutral`, vary only the icon, and show it next to the status badge.

| Value | Icon | Note |
|---|---|---|
| `MANUAL_ENTRY` | `PenLine` | An admin entered the day by hand |
| `FORGOTTEN_CHECKOUT` | `Clock3` | The check-out was pre-filled at the day's limit (the shift end, or the moment the assignment ended when that came earlier); approve-only, the time can only move earlier |
| `LATE_ARRIVAL` | `AlarmClockOff` | A check-in after the shift start + grace (late-arrival mode `MANUAL`) |
| `NORMAL_DAY` | `CalendarCheck2` | Any other punched day (normal-day mode `MANUAL`) |
| `OVERTIME` | `Timer` | Recorded overtime (overtime mode `MANUAL`, the default) |
| `WEEK_OFF_WORK` | `CalendarDays` | Work on one of the vacancy's week-off days (week-off mode `MANUAL`) |
| `UNITS` | `Package` | A Piece Rate units figure — always maker-checker |

#### 3.5 Leave applications — `attendance.domain.LeaveApplicationStatus`

| Value | Token | Icon | Why |
|---|---|---|---|
| `PENDING` | `warning` | `Clock` | Awaiting a company decision |
| `APPROVED` | `success` | `CheckCircle2` | An explicit company approval |
| `REJECTED` | `danger` | `XCircle` | An explicit company rejection |
| `SILENTLY_APPROVED` | `success` | `Hourglass` | Counts exactly like `APPROVED` for every downstream purpose (not an absence), but *nobody actually decided* — the window simply elapsed. Same success color as `APPROVED` (it behaves the same way), but a different icon, and the text label must stay visible since color alone can't carry this distinction |

#### 3.6 Payroll credit lifecycle & credit type

**`payroll.credit.domain.PayrollCreditStatus`**

| Value | Token | Icon | Why |
|---|---|---|---|
| `HELD` | `warning` | `Hourglass` | Computed with a final amount, but withheld — belongs to an unpaid trial whose pass/fail outcome isn't known yet |
| `OPEN` | `info` | `CircleDot` | Just computed (or just released from `HELD`); the month hasn't closed yet — ordinary, not yet evaluated |
| `EARNINGS_CLOSED` | `progress` | `FileClock` | First month-close reached; salary workers' earnings become withdrawable, but billing hasn't happened yet |
| `PENDING_WALLET_CREDIT` | `success` | `Wallet` | Reached the full/billing close — the best, most-settled state this phase can reach (no wallet module exists yet to actually move the money, so this is the stable "done, for now" state) |
| `FORFEITED` | `danger` | `Ban` | The worker's unpaid trial was not passed when the assignment finished — a genuinely terminal negative outcome, kept only for audit |

**`payroll.credit.domain.CreditType`** (reworked in payroll step 1f) — a category tag, not a sentiment. Use `neutral` for all values; vary only the icon.

| Value | Icon | Note |
|---|---|---|
| `DAY` | `Sun` | A worked day of a Daily, Hourly or Piece Rate vacancy |
| `SALARY_DAY` | `CalendarCheck` | **New.** One employed calendar day of a Salary month (salary ÷ days in the month) — worked days **and week-offs** alike; a week-off one has no `attendanceId` |
| `OVERTIME` | `Timer` | Approved overtime of one day, its own credit (only when the vacancy allows overtime). Since step 1f it has normal totals and earning lines (no more all-`null` fields); `overtimeMinutes` is the minutes paid |
| `WEEK_OFF_WORK` | `CalendarDays` | Extra pay for working on a week-off day, **on top of** that day's own `DAY` / `SALARY_DAY` credit |
| `FESTIVAL_WORK` | `PartyPopper` | Was `FESTIVAL`. Defined in code but **not yet produced** — no festival-calendar concept exists in the backend yet. Consider hiding this from any filter/legend UI until it actually appears in data |
| `CORRECTION` | `RotateCcw` | Defined in code but **not yet produced** — the "corrections become a new credit in a later month" rule isn't implemented yet |

`TRIAL` is no longer a credit type: show a small `neutral` `FlaskConical` "Trial" tag on any credit with `trial: true` (whatever its type), next to the status badge — the status (`HELD`/`OPEN`/`FORFEITED`) still carries the payability meaning.

#### 3.7 Payroll month close — `payroll.domain.PayrollMonthCloseState`

| Value | Token | Icon | Why |
|---|---|---|---|
| `OPEN` | `info` | `CircleDot` | Ordinary, ongoing — new credits keep being created |
| `EARNINGS_CLOSED` | `progress` | `FileClock` | First close reached (1st, 10:00) — partway through, not final |
| `FULLY_CLOSED` | `neutral` | `Lock` | Billing close reached (3rd) — terminal, no "re-open" operation exists. Neutral/locked rather than celebratory green, because the useful signal here for an admin is "nothing more can be done on this month," not "good job" |

#### 3.8 Worker deductions

**Deduction type** — no longer an enum (step 1c): a list admins grow at `GET /api/v1/admin/payroll/deduction-types` ([docs/payroll-api.md](docs/payroll-api.md) §6.7). Show `deductionTypeName` as a `neutral` category tag. Pick icons by the seeded names if you like (Food `Utensils`, Accommodation `Home`, Travel `Bus`, Custom `Tag`) with `Tag` for any other type; never key logic off the name — use `needsApproval` and the deduction's own `approvalStatus`. Food is available even when the vacancy posting says "food provided" — canteen use is a separate concept.

**`payroll.domain.DeductionApprovalStatus`**

| Value | Token | Icon | Why |
|---|---|---|---|
| `NOT_REQUIRED` | `neutral` | `MinusCircle` | Permanent, terminal state for a deduction whose type needed no approval when it was made — usable the instant it's created, per the spec's "no worker consent step" rule |
| `PENDING_APPROVAL` | `warning` | `Clock` | Its type needed approval when it was made — awaiting a different admin's maker-checker decision |
| `APPROVED` | `success` | `CheckCircle2` | Approval types only |
| `REJECTED` | `danger` | `XCircle` | Approval types only |

Practical layout tip grounded in the above: most rows (seeded Food/Accommodation/Travel) are *permanently* `NOT_REQUIRED`, so don't render an always-visible "Approval status" column that just shows a muted "Not Required" badge on every single one of those rows forever — that's noise, not signal. Only surface it when the value isn't `NOT_REQUIRED`.

#### 3.9 Payroll anomalies — `payroll.domain.PayrollAnomalyType` (two-axis badge)

An anomaly's color should be driven by its **`resolved` boolean** (a real field on the `PayrollAnomaly` entity, `payroll/domain/PayrollAnomaly.java`, set via its `resolve(adminId, resolvedAt, note)` method) — not by `anomalyType` itself, since the type is just *what's* wrong, not *whether it's still a problem*:

| Resolved? | Token | Primary icon | Why |
|---|---|---|---|
| `false` | `danger` | `AlertTriangle` | An open worklist item needing a fix |
| `true` | `neutral` | `CheckCircle2` | Resolved and now historical — muted, not celebratory, since it's audit trail at this point |

Pair that primary badge with a secondary, small icon for `anomalyType` itself (always `neutral`, since the type is a category, not a severity):

| Value | Icon | Note |
|---|---|---|
| `MISSING_UAN` | `IdCard` | Worker-level fact, not tied to one credit (`payrollCreditId` is null for this type) |
| `MISSING_ESIC` | `ShieldAlert` | Same — worker-level |
| `MISSING_DOB` | `CalendarX` | **New in step 1f.** Same — worker-level: no date of birth on file, so the statutory age rules used age 0. Link to the worker's profile to fix it |
| `NEGATIVE_NET` | `TrendingDown` | This specific credit's net computed below zero |
| `DEDUCTION_CAPPED` | `Scissors` | Requested deductions exceeded the minimum-wage or 50%-of-wages wall, so less than the full amount was applied |

#### 3.10 Provenance / category tags (neutral, not sentiment-coded)

These describe *how* or *why* something happened, not whether it's good or bad. Use `neutral` for all of them; vary only the icon, and keep them visually smaller/quieter than the primary status badge on the same row.

| Enum | Value(s) | Icon | Note |
|---|---|---|---|
| `attendance.domain.EntryMethod` | `ONLINE_PUNCH` | `Smartphone` | Worker's own device — never overwritten once recorded |
| | `MANUAL` | `PenLine` | Admin-entered, even when correcting an existing row |
| | `SYSTEM_DERIVED` | `Cpu` | An absence row (`ABSENT_EXCUSED` / `ABSENT_UNEXCUSED`) written by the attendance close-out, which since payroll step 1f runs as the first step of the payroll sweep |
| `vacancy.domain.ApplicationSource` | `WORKER_APPLIED` | `User` | Self-initiated |
| | `ADMIN_ASSIGNED` | `UserCog` | Direct-assign path |
| `vacancy.domain.AssignmentEndedReason` | `COMPANY_REMOVAL` | `UserMinus` | Has a real caller this phase (`VacancyApplicationService#removeWorker`) |
| | `EXTENSION_CONFLICT` | `RefreshCw` | New this phase — the worker's own assignment ends early so the extended vacancy can look for a replacement with a full runway; nobody's "fault" |
| | `AUTO_EXIT_ABSENCE` / `DAY1_NO_SHOW` / `VACANCY_ENDED` / `VACANCY_CANCELLED` | `UserX` / `UserX` / `CalendarCheck2` / `Ban` | `AUTO_EXIT_ABSENCE` and `DAY1_NO_SHOW` are written by the attendance close-out, which the payroll sweep runs first (since step 1f) — expect them in live data after a sweep. `VACANCY_ENDED` and `VACANCY_CANCELLED` have **no writer yet** (a vacancy reaching its end date finishes its assignments for payroll without ending them) |
| `vacancy.domain.WorkerRemovalReason` | `PERFORMANCE` | `TrendingDown` | Sub-reason shown only alongside `COMPANY_REMOVAL` |
| | `MISCONDUCT` | `ShieldAlert` | |
| | `ROLE_ENDED` | `CheckCircle2` | Normal/expected, despite appearing alongside a "removal" |
| | `OTHER` | `HelpCircle` | |

#### 3.11 Enums intentionally left out of the color/icon table

Not everything in the inventory is a "status" a human scans for sentiment — forcing a color onto these would add noise, not clarity:

- **`attendance.domain.ApprovalMode`** (`AUTO`/`MANUAL`) — a per-company settings toggle (late-arrival/overtime/week-off-work/normal-day approval routing; the normal-day one since payroll step 1h-2), not a row-level status. Render as a segmented control/switch in a settings screen, not a badge. (`ApprovalSubject`, the decision's category tag, is in §3.4; the old `ApprovalReason` enum was deleted in step 1h-2.)
- **`vacancy.domain.VacancyType`, `PayoutFrequency`** — fixed, Tier-1-locked structural configuration of a vacancy (how it pays, how often). `PayoutFrequency` is only `DAILY`/`MONTHLY` since step 1g (`WEEKLY` is gone), and nobody picks it: the server sets it from the vacancy type's rule (`SALARY` → `MONTHLY`, every other type → `DAILY`). Render both as plain labeled fields in the vacancy detail card (the payout frequency is read-only on the form too), not status badges. (`WageBase` was deleted in payroll redesign step 1e.)
- **`vacancy.domain.VacancyTypeFieldKey`** — deleted in payroll redesign step 1g together with Field Config. Nothing replaces it: the form's fields now come from the type rules and the pay options (see Vacancy → "Status history and vacancy type rules").
- **Payroll Settings (`PayrollSettingKey`, 26 keys since payroll step 1h-2, which added `EARLIEST_CHECK_IN_HOURS` and `FORGOTTEN_CHECKOUT_CUTOFF_HOURS`; since the AO follow-up the two together set each day's check-out closing time, and publish refuses overtime that could never be recorded before it)** — admin-editable, dated values in groups (Month & time, Legal limits, Deductions, …), shown as a grouped table (label, current `displayValue`, from date, upcoming change) with a Super Admin "Schedule a change" form per key — [docs/payroll-api.md](docs/payroll-api.md) §6.6. There's no inherent "good/bad" meaning to any individual value. (`PayrollRateType` and the old rates/settings screens were deleted in step 1c.) (The old pay-component catalog and its statutory mappings, with `StatutoryHead`, no longer have an admin screen: payroll redesign step 1b deleted that API. Build Payroll Setup → Pay Structures from [docs/payroll-api.md](docs/payroll-api.md) §6.10 instead.) On that screen, since step 1g **Bonus and Earned Leave can't be made inactive**, just like Basic Pay and the balance. Their `canBeInactive` is `false` in the version responses and in form-rules, whose `cannotBeInactiveTitle` ("Bonus is always paid" / "Earned Leave is always paid") is the status button's title while the row is active (it can't be switched off; an inactive row can still be made active). A status change to inactive is refused with `422` and `fieldErrors: [{field: null, message: "Bonus is always paid, so it can’t be made inactive."}]` (the component's name in the text). Activate blocks a version in which either is inactive: `BONUS_INACTIVE` / `EL_INACTIVE` are BLOCK lines now, not warnings.
- **`vacancy.domain.VacancyCancellationEventType`** (`CANCELLATION`/`SHORTENING`) — defined in code but **not wired to any database column** (confirmed: `vacancy_cancellation`'s own migration has no `event_type` column, and its own comment says the real cancellation/tiering design is still unspecified). Don't build UI for this enum yet.

### 4. Layout & readability guidance

#### 4.1 Spacing and whitespace

- Use a consistent spacing scale (e.g. 4px base unit → 4/8/12/16/24/32/48). Resist the urge to tighten it to fit more on screen — these are dense operational data (money, dates, statutory figures); cramped spacing is where real mistakes get missed.
- Minimum ~16–24px padding inside any card/panel; ~24–32px between major sections of a page; ~8–12px between a field's label and its value.
- Table rows: a minimum ~44–48px row height (comfortable to scan, not just comfortable to tap) — avoid the temptation to shrink rows to fit more of a wide payroll table above the fold; let the table scroll instead.
- Prefer whitespace and a light divider between sections over boxing every single field in its own bordered card — nested borders-within-borders is a common source of "busy/congested" screens.
- This is primarily a desktop/tablet tool for internal ops staff, not a phone app — optimize first for wide, table-dense layouts, and collapse secondary columns below roughly 1024px rather than redesigning each screen for phone width.

#### 4.2 Card layout for a single complex record

Use a card/detail-panel layout — not a dense table — for one complex record a user is reading in full: one payroll credit, one vacancy, one leave application, one deduction.

Recommended structure:
1. **Header zone** — identity (e.g. worker name + vacancy/company), the single primary status badge from §3 above, and the record's own primary actions (approve/reject/resolve), gated by permission (see §5).
2. **Summary strip** — 2–4 key numbers at a glance (for a payroll credit: credit date, credit type, gross, net); these are what someone scans for first.
3. **Grouped, labeled sections** below that, each with its own sub-heading and a label/value grid (label above or beside its value — never crammed inline as "Label: value, Label: value" prose). For a payroll credit (`GET /admin/payroll/credits/{id}`, since step 1f), natural groupings are: Earnings (`earnings[]`, grouped by `section`, with a "to fund" tag where `goesTo` is `FUND`), Worker statutory (`statutory[]` with `paidBy: WORKER`), Company statutory (`paidBy: COMPANY`), Deductions (`deductions[]` with each reason), Totals (`grossAmount`, `workerStatutoryTotal`, `fundTotal`, `totalDeductionsApplied`, `netAmount`), Audit (`versions`, `attendanceId`, `payrollMonthCloseId`, timestamps, and the `snapshot` as collapsed read-only JSON).
4. Stack sections in a single column on narrow viewports; use a 2-column label/value grid per section on wide viewports.

**Grounded example — absent is not zero, and a zero can carry a reason.** Since payroll step 1f a credit has no fixed Basic/HRA/PF/ESIC fields: it has **lines**, and the API leaves out empty fields. So a component that doesn't apply to a credit simply has **no line** (render nothing, not "₹0.00"), and a field such as `overtimeMinutes` (only on `OVERTIME` credits) or `attendanceId` (absent on a Salary week-off) is missing from the JSON rather than `null`. The other case is a statutory line that **is** ₹0 for a reason — e.g. Employee PF "capped: ₹1,800 already this month (all companies), max ₹1,800 a month" or EPS "worker is 58+: moved to Employer EPF": show it as ₹0.00 **with its `note`**, because there the zero is the real, explained amount.

#### 4.3 Table layout for lists, with column hierarchy

Use a dense table for lists (attendance report rows, payroll credit lists, vacancy lists). Recommended column order, left to right:
1. Identity — who/what (worker name/code, vacancy title)
2. Date/time
3. The **one** primary status badge (the single most important signal — e.g. `AttendanceStatus` on an attendance report row)
4. Secondary status badges, if genuinely needed (e.g. a "waiting for a decision" marker alongside `AttendanceStatus` when one of the row's `approvals` is `PENDING`)
5. Numeric/money columns, right-aligned
6. Low-priority metadata, or hidden behind a details affordance (see below)
7. Row actions (icon buttons), pinned to the far right

**Grounded example** — `AttendanceReportRowResponse` (`attendance/api/admin/dto/AttendanceReportRowResponse.java`) carries `workerName`/`attendanceDate`/`status` as the always-relevant columns, plus a compact summary of `approvals` (e.g. one small marker per `PENDING` decision with its subject as the tooltip — `approvals` is `[]` on most rows), plus several fields that are only sometimes meaningful: `checkInAt`/`checkOutAt` (always present for online punches, often absent otherwise), `checkOutPrefilled` (a boolean, better shown as a small inline icon/tooltip on the check-out cell than as its own column), `overtimeMinutes` (often absent), and `unitsCompleted` (PIECE_RATE-only, absent for every other vacancy type; its decision is the `UNITS` entry in `approvals`). Don't give every nullable field its own always-visible column — a table that's mostly blank cells is exactly the "compacted/congested" look to avoid. Put PIECE_RATE-only and other sparse fields behind a row-expand/details drawer instead.

- Freeze the identity column and header row on horizontal scroll for wide tables (payroll especially has many money columns).
- Paginate server-side; don't pull an entire unpaged result set to sort/filter client-side.

#### 4.4 Progressive disclosure for secondary/snapshot fields

Some fields are legitimately `null` until a specific later event — that's not missing data or an error, and shouldn't be presented as either.

**Grounded example — a vacancy's locked pay terms.** A `DRAFT` vacancy has no pay terms yet (`GET /admin/payroll/vacancies/{id}/pay-terms` answers 404), and `publishedAt` is `null`. For a `DRAFT` vacancy:
- Hide the "Locked pay terms" section entirely, or show it collapsed with an explicit "Locked at publish time" placeholder — never an empty/zero-looking panel. Show the live cost preview instead.
- Once `publishedAt` is non-null, load the pay terms and show the version, the values and the saved quote (with a small "as of publish" label: the saved quote doesn't change when the law or settings change later).

Apply the same pattern to `PayrollCredit.payrollMonthCloseId` (absent until a month-close event stamps it — see §3.6/3.7) and to the type-dependent absent fields from §4.2: a collapsed-by-default, clearly-labeled section for anything that's "not yet populated" rather than "not applicable," expanding automatically once the backend populates it.

#### 4.5 Empty, loading, and error states

Keep one consistent pattern per screen *type* (list screen vs. detail/card screen) across the whole admin console, so the pattern is learned once:

- **Loading** — skeleton placeholders shaped like the real layout (skeleton rows for tables, skeleton blocks for card sections), not a single spinner over a blank page.
- **Empty** — a dedicated state with a short explanation, a `neutral`-toned icon, and (only if the viewer has the relevant permission) a primary action. Distinguish "no results for this filter" (offer "clear filters") from "nothing exists yet" (offer the create action, e.g. gated on `vacancy.create`).
- **Error** — an inline, retry-capable state, not a silent blank screen. Every error response from this backend has the shape `{ success: false, error: { code, message, fieldErrors, timestamp, traceId } }` — switch on `error.code` to show a short, specific, human message for codes you handle deliberately (e.g. `BUSINESS_RULE_VIOLATION`, `CONFLICT`, `ACCESS_DENIED`), and reserve the raw `error.message` as a fallback only for codes you haven't specifically mapped. Surface `error.traceId` somewhere visible (even just in a "copy error details" affordance) for support/debugging.

### 5. Permission-aware UI (closing note)

Every admin endpoint in these modules enforces one specific permission code in `module.action` format server-side (e.g., `attendance.approve`, `payroll.manage_anomalies`, `vacancy_application.assign`, `deduction.approve`), and a super-admin bypasses every check — confirmed directly in `PermissionChecker`, this only ever matches the literal granted authority `SUPER_ADMIN`; there is no `"*"` wildcard anywhere in that class, regardless of how the auth model is described elsewhere.

**The UI should hide or disable an action the logged-in admin lacks permission for — not render it and let the backend's `403 ACCESS_DENIED` be the first signal.** Concretely: hide the "Approve", "Reject" and "Bulk approve" actions in the attendance approvals queue if the viewer lacks `attendance.approve` (and the queue itself without `attendance.view`); disable "Run Sweep" if lacking `payroll.run_sweep`; hide "Resolve" on an anomaly row if lacking `payroll.manage_anomalies`; and so on for every action gated behind a permission code elsewhere in this guide. Relying on the backend 403 alone means a user clicks a dead action, waits on a round trip, and gets a generic error — and it needlessly reveals which actions exist to people who can never use them.

This is UX, not security: the backend check is the actual access-control boundary regardless of what the frontend shows or hides, and must stay enforced exactly as documented elsewhere in this guide — hiding/disabling in the UI is purely so a capable, permitted action reads as clickable and an action the viewer can't use doesn't invite a dead click.

---

## Open Questions for the Developer

Every question below comes directly from reading the relevant controller, request/response DTOs, service class(es), and domain entity/enum source in this repository — none are invented or inferred from this guide's own framing, per this codebase's engineering charter. Grouped by module for easier triage. Checked across all three source passes for duplicates: none were exact repeats, so every item below is kept — each concerns a genuinely distinct endpoint, method, or enum.

### Vacancy

- **No cancellation/completion flow for vacancies.** `VacancyStatus.CANCELLED`/`COMPLETED` and `AssignmentEndedReason.VACANCY_ENDED`/`VACANCY_CANCELLED` are defined in enums with no implementing transition anywhere — don't build UI entry points for them yet.
- **`VacancyCancellationEventType` (`CANCELLATION`/`SHORTENING`) is defined in code but not wired to any database column** — confirmed: `V45__vacancy.sql`'s own migration has no `event_type` column, and its own comment says the real cancellation/tiering design is still unspecified. Confirm with the backend developer before any frontend work assumes this enum is readable/writable.
- **Vacancy's worker-application flow (`WORKER_APPLIED`/`PENDING`) is entirely unused scaffolding.** If product requirements still describe a future worker self-apply screen, that's new backend work, not something partially built to extend.
- **Stale in-code documentation on `headcountFilled`/`firstApplicantAt`.** `Vacancy.java`'s own comments and `VacancyResponse`'s `@Schema` text describe both as effectively inert ("always 0"/"always null this phase") — verified stale, since `AdminVacancyApplicationController`'s direct-assign/remove-worker endpoints are live and do mutate them. Worth a quick doc fix in the codebase; no functional bug, but anyone reading only the Swagger text (rather than the code) would be misled.
- **`WorkerRemovalReason`'s exact requiredness rule** ("required unless the removal is `companyCaused`," as stated above from `VacancyApplicationService#removeWorker`) was flagged by one research pass as not itself fully re-read in that pass (out of scope for an enum-focused inventory). The Vacancy section above states the rule directly from the service, but it's worth a final confirmation from whoever owns `vacancy_application.remove` before the frontend builds a conditional-required form field around it.

### Attendance

- **Resolved in payroll step 1h-2: who recorded the units.** Every decision now carries its own `requestedBy`, so the queue can hide Approve/Reject on a `UNITS` decision for the admin who recorded those units.
- **Resolved in payroll step 1h-2: reject exists.** Every attendance decision can be rejected with a reason, except a forgotten check-out (approve it, moving the time earlier).
- **The approvals queue has no "current only" filter.** With a decided `status` (e.g. `REJECTED`) the list also returns decisions that are no longer current; hide or mute them by `approval.supersededAt` until the backend decides whether to filter them.
- **Resolved in payroll step 1h-2: a day's full history can be read.** `GET /admin/attendance/{attendanceId}/history` (`attendance.view`, plan §18 AO-16) returns the day with every decision ever made about it and every edit, the forgotten check-out adjustment included (see "Open the day" in the approvals queue section).
- **Resolved in payroll step 1h-2: which leave excuses a rejected manual entry.** Any leave application that isn't rejected — pending, approved or silently approved — makes the absence `ABSENT_EXCUSED`, the same rule as the close-out (plan §18 AO-7). Safe to show in UI copy.
- **Leave → attendance derivation runs only with the payroll sweep; silent approval has no trigger at all.** Since payroll step 1f, `AttendanceService.closeOutMissedDays` (which turns an approved/pending leave into `ABSENT_EXCUSED`, and a day nobody punched into `ABSENT_UNEXCUSED`, on the attendance grid) runs as the first step of `POST /api/v1/admin/payroll/credits/sweep` — so absences appear only after someone runs the sweep. `LeaveApplicationService.resolveSilentApprovals` still has no HTTP endpoint and no `@Scheduled` job. Confirm with the backend team whether/when these get a schedule before building UI that assumes leave "just shows up" as excused attendance automatically.
- **Forgotten-checkout detection is only partly automatic.** Since step 1h-2 a late check-out or the next check-in flags an open day past its closing time, and since the AO follow-up an assignment's ending flags its open day, but there's no scheduled job yet (the hourly one comes with step 1h-4): a day nobody punches again stays open, so the frontend still has to surface those candidates itself, by comparing report rows' `checkOutAt`/scheduled shift-end.
- **Resolved (decided 22 Dec, plan §18 AO-Q5): a day-1 no-show who did come.** A manual entry for an assignment that ended as a day-1 no-show stays refused (AO-18); show the backend's message. Undoing a no-show, if it is ever needed, would be an admin action of its own.
- **The queue item doesn't show a face-verified check-out.** Rejecting a manual entry whose day has one is refused (`422`, AO-17), but only `GET /admin/attendance/{attendanceId}` carries `checkOutFaceVerified` (the queue item and report rows don't), so the Reject button can't be hidden up front. Ask the backend team whether the queue item should carry the flag.
- **Trial-pass status has no exposed endpoint** in the Vacancy or Attendance admin APIs — if a frontend screen needs to show it, that's a gap to raise, not something to infer from `trialPeriodDays`/`trialPeriodPaid` client-side (those are just the vacancy's configured terms, not the outcome).

### Payroll

- **Scheduling gap (sweep and month-close).** Nothing in this codebase triggers the credit sweep or either month-close stage on a timer — both are on-demand endpoints only, confirmed directly in the code. Is an external scheduler (e.g., an Azure-side scheduled job) planned in production, or does the admin frontend need to expose explicit "Run sweep now" / "Close earnings" / "Close fully" actions? This materially affects admin UI design. If a "Run sweep now" action is built, show the sweep's result object (since step 1f): the counts, `problems[]` (assignments that failed, with a message to act on) and `waiting[]` (days waiting for attendance, approval, a check-out or units).
- **No notification on trial release/forfeit.** No email, in-app notification, or event is wired to a `HELD → OPEN`/`HELD → FORFEITED` transition. Should the frontend simply re-poll credit status after a known sweep run, or is a notification hook planned that the frontend should design around?
- **`PENDING_WALLET_CREDIT` with no wallet module.** Confirmed — no wallet integration exists anywhere in this codebase today; this status is each credit's final resting state for now. What should the frontend actually show for a credit in this state (e.g., "paid," "finalized," or something more neutral like "closed — awaiting disbursement setup"), and is there a target phase for the real wallet module the frontend should anticipate?
- **A `HELD` credit resolved after its month is already `FULLY_CLOSED`.** No code path sweeps a late-released credit into a closed month — it just becomes a permanently `OPEN` row inside a month that can never close again. Is this an accepted, low-probability edge case (trials assumed to resolve well before close), or a gap that needs a fix before the frontend builds against the current close semantics?
- **Resolved in payroll step 1f: reports no longer sum every credit status.** Payslip, salary sheet and ECR/ESIC now count payable credits only (`OPEN`, `EARNINGS_CLOSED`, `PENDING_WALLET_CREDIT`); the earning calendar lists every credit with its `status`.
- **Step-1f product questions that change what screens show** (listed in [docs/payroll-redesign-plan.md](docs/payroll-redesign-plan.md) §18 AI; the PO answered them on 22 Dec, §18 AJ): today a day waiting for approval holds back every later day's credits for that assignment, Salary week-offs included (still true after step 1h-2, where any pending decision on the day — overtime and week-off work included — holds it; from step 1h-3 each day stands alone, AJ-10); week-offs inside a run of absences are paid (no "sandwich" rule, confirmed); a vacancy shorter than its unpaid trial forfeits all trial pay at the end (since step 1g publish refuses a vacancy whose working time can't fit its trial — see Publishing, step 4; the forfeit itself is unchanged); no gross pay cap per credit (confirmed). Design screens so these can change without a redesign (e.g. show held-back days via the sweep's `waiting[]`).
- **Repeat/out-of-order month-close calls return a generic 500, not 422.** Worth explicit confirmation this is acceptable for the frontend to rely on (pre-fetch state and disable the action) rather than something to special-case by parsing error text.

### Cross-cutting (permissions & UX assets)

- **The shape of the logged-in admin's own permission-code list is unverified for this pass.** §5 of the UX guidance (Permission-aware UI) assumes the frontend can learn the admin's own granted permission codes from an auth/profile response, to drive the hide/disable-by-permission pattern. The exact field name/shape of that list was not verified here (it belongs to the auth module, out of scope for this pass) — confirm it against the actual login/verify-otp or admin-profile endpoint response before implementing that section.
- **`lucide-react` icon export names are unverified.** The icon names used throughout the color/icon mapping tables could not be checked against an installed package version — this backend repo has no frontend code to check against. Confirm each import resolves against whatever version is actually installed, and swap in the nearest equivalent where a name has changed.
