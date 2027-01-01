# ATW Admin API — Attendance Module

Reference for the admin frontend. Covers the Attendance module in full: online check-in/check-out (with the
check-in window and the check-out closing time), the company grace-window/approval-mode setting, manual attendance
entry, the forgotten-checkout flow, a day's full history, PIECE_RATE units, **the attendance approvals queue**
(every decision a day waits for, in one list — **read §2.2 before building any approval UI**), the
daily/monthly attendance reports, leave applications, the interim EL-balance tool, the on-demand
payroll-credit sweep trigger (since payroll step 1f it also records missed days as absences first and returns a
result object; since step 1h-3 it is the "retry now" behind the days payroll credits in the background as soon
as they become final — §2.4, §4.6; since step 1h-4 the nightly job runs the same sweep every night), and the
background jobs that flag forgotten check-outs, silently approve unanswered leave and approve what is still
pending on billing day except correction requests (§2.5), and the **correction requests** that change a day already credited to payroll
(since step 2a-2, §4.8; since step 2a-3 also a day whose statutory rates a late government notice changed).

> **Changed in payroll redesign step 1h-2 (22 Dec 2026) — breaking for approval screens** (plan
> `docs/payroll-redesign-plan.md` §18 AL, AN and AO):
> - **Removed:** `POST /{attendanceId}/approve`, `POST /{attendanceId}/units/approve` and the daily report's
>   `approvalStatus` filter (an old client that still sends it is simply ignored). The fields `approvalStatus`,
>   `approvalReason`, `approvedByAdminId`, `approvedAt` (`AttendanceResponse`), `approvalStatus`,
>   `approvalReason`, `unitsApprovalStatus` (report row) and `approvedBy` (`ManualAttendanceResponse`) are gone,
>   and so are the values `NOT_REQUIRED` / `PENDING_APPROVAL` and the `ApprovalReason` enum.
> - **New:** every decision is its own record with its own id (§2.2), decided in **one approvals queue**
>   (§4.7): a list with filters, summary counts, approve (with an edit for overtime minutes, Piece Rate units
>   and a forgotten check-out's time), **reject with a reason**, and bulk approve. Every day shape carries
>   `approvals` (its current decisions); `ManualAttendanceResponse` adds `approvalHistory`;
>   `AttendanceResponse` adds `checkOutPrefilled`. A read-only `GET /{attendanceId}/history` (§4.2) returns
>   one day with every decision ever made about it and every edit (plan §18 AO-16).
> - **New time limits (§2.1):** a check-in outside its shift's check-in window is refused (`CHECK_IN_CLOSED`);
>   a check-out after the cut-off is refused (`CHECK_OUT_CLOSED`) and the day is flagged as a forgotten
>   check-out (since the AO follow-up below, the limit is the day's **closing time**, §2.1). Two new Payroll
>   Settings drive them: `EARLIEST_CHECK_IN_HOURS` (2) and `FORGOTTEN_CHECKOUT_CUTOFF_HOURS` (4)
>   (`docs/payroll-api.md` §6.6).
> - **Changed rules:** manual entry (§4.2: the same window as a punch, no future times, a check-out before
>   the cut-off (now the closing time) like a punch, can't replace a face-verified check-in, records
>   overtime), the forgotten check-out flag (§4.2), units (at most 2 decimals), bulk manual entry (at most 200;
>   an unexpected error fails only its own item).
> - **Review fixes (plan §18 AO-17 to AO-20):** a manual entry whose day has a face-verified check-out can't be
>   rejected, and a new entry can't change that check-out (sending it back in the same minute counts as
>   unchanged, and a check-in after it gets a message that names the face check-out); a day that was a
>   forgotten check-out can't be left open again by an entry; no manual entry for a day payroll never pays —
>   after the assignment ended, for a day-1 no-show, or for an application never accepted — and the check-in
>   must come before the moment the assignment ended (§4.2, §4.7). Bulk manual entry enters a repeated id
>   once; the 200 limit and the units limits (8 digits, 2 decimals) are checked by the service too, counted
>   like the request counts them (a trailing zero is a decimal: `12.340` is refused); the queue's sort always
>   ends with the id (stable paging); the reject reason's 500 characters are counted after trimming (§4.2,
>   §4.3, §4.7). The payroll sweep walks a day only once its shift has ended and reads each walk's days and
>   decisions from one snapshot (§4.6).
> - **Settings:** new `normalDayApprovalMode` (optional in the `PUT`); a company with no setting of its own now
>   has overtime **`MANUAL`** (it was `AUTO`).

> **Changed in the AO follow-up to step 1h-2 (23 Dec 2026)** (plan §18 AO-Q1 to AO-Q5, decided 22 Dec). No
> endpoint, field or error code was added or removed; some limits moved and there are new refusals:
> - **The check-out closing time (§2.1, AO-Q1):** a day stops taking its check-out at the **earlier** of its
>   shift end plus `FORGOTTEN_CHECKOUT_CUTOFF_HOURS` and the moment the next date's check-in opens — never
>   before its own shift end. A 09:00–18:00 shift still closes at 22:00; a very long shift closes sooner (a
>   24-hour shift at its own end). The messages read as before; only the time in them moves.
> - **An ending flags the open day (§2.1, AO-Q3):** when an assignment ends while the worker is checked in (a
>   removal, an auto-exit, a day-1 no-show or an extension clash), the system flags that day as a forgotten
>   check-out shortly after the ending is saved. Its check-out is pre-filled at the shift end, or at the moment
>   the assignment ended when that came earlier (an extension clash: always the shift end).
> - **An ended assignment takes no check-out (§4.1):** the attempt flags the open day and gets
>   `422 CHECK_OUT_CLOSED`. A check-in whose assignment ended during the face check is refused; nothing is saved.
> - **Day 1 (§2.1, AO-Q4):** the first shift that had not ended when the worker was accepted, never dated before
>   the acceptance date. A worker accepted after that day's shift ended starts the next day: no absence and no
>   day-1 no-show for the day of the acceptance. A worker accepted after the vacancy's last shift has no working
>   days. The refusals say so (§4.1).
> - **Manual entry (§4.2):** a check-in before the acceptance is refused. On an ended assignment the check-out
>   can't be after the ending (after an extension clash: after the day's shift end), and the day can't be left
>   open.
> - **Forgotten check-outs:** the flag action works before the shift end once the assignment has ended (§4.2);
>   an approver moves the check-out only between the check-in and the pre-filled limit (§4.7).
> - **AO-Q5 decided:** an entry for an assignment that ended as a day-1 no-show stays refused (§7 item 13).

> **Changed in payroll redesign step 1h-3 (23 Dec 2026) — credits on events and the credited-day lock** (plan
> `docs/payroll-redesign-plan.md` §18 AP-1 to AP-8). One new field (`credited`), one new error code
> (`DAY_CREDITED`) and one new status (`WEEK_OFF`); no endpoint was added or removed.
> - **Credits on events (§2.4, AP-4):** a day is credited **in the background, moments after the request that
>   makes it final** — a check-out, an approval or a rejection (bulk approve included), a self-approved manual
>   entry or self-approved units. The payroll sweep no longer does the everyday crediting.
> - **The sweep is "retry now" (§4.6, AP-5, AP-8):** it walks each assignment from its settled mark, carries on
>   past a day that isn't final (the final days after it are still credited) and lists the first such day in
>   `waiting[]`. It still runs the close-out first, pays the Salary week-offs and settles finished assignments.
> - **The credited-day lock (§2.4, AP-6):** once payroll holds any credit for a day, a manual entry (or a bulk
>   item) and units for it are refused with **`422 DAY_CREDITED`**, and so is deciding any request on it other
>   than overtime and week-off work. Every report row, and the `row` of a day's detail, now has **`credited`**
>   (show a lock icon; disable the entry and units actions). *(Since step 2a-2 a correction request can be
>   decided on a credited day too, and it is how a credited day is changed, §4.8.)*
> - **Settled assignments (§2.4, AP-1):** a manual entry or units on an assignment whose pay is settled are
>   refused (`422 BUSINESS_RULE_VIOLATION`). *(Since step 2a-2 the credited days of a settled assignment can
>   still be corrected, §2.4.)*
> - **`WEEK_OFF` (§2.4, AP-3):** rejecting a manual entry made on one of the assignment's week-off days makes the
>   day `WEEK_OFF` (an unworked week-off), not an absence: nothing toward the auto-exit, a paid day off on a
>   Salary vacancy (paid by the sweep, not at once) and nothing on other types. It can be entered again while it
>   isn't credited.
> - **Late approvals (AP-2):** a day approved after its month was fully closed is still credited, on its own
>   date, and paid in the next payroll month that isn't fully closed (`docs/payroll-api.md`, "Changes in step
>   1h-3").

> **Changed in payroll redesign step 1h-4 (24 Dec 2026) — the background jobs** (plan
> `docs/payroll-redesign-plan.md` §18 AJ-13, AJ-15, AJ-18, AJ-20, AL-7; migration `V81`). In this module no
> endpoint, field or error code was added or removed, and no request changed. Three timers (§2.5; times are
> India time) now do on their own what waited for a person or for "retry now":
> - **Forgotten check-outs are flagged on their own (§2.1):** an hourly job, at 5 past every hour, flags every
>   open day whose check-out has closed. Within about an hour of the closing time the day shows its pre-filled
>   check-out and a pending `FORGOTTEN_CHECKOUT` request, without waiting for the worker's next check-in. A late
>   check-out after that still gets `422 CHECK_OUT_CLOSED` while the flag waits for an approver (§4.1, rule 2).
> - **Silent leave approval (§4.5):** at 01:00 every leave application still `PENDING` whose leave date has
>   passed becomes `SILENTLY_APPROVED` (spec §7.6, "no response = approved leave"). An approval, explicit or
>   silent, now draws an Earned Leave day only for a Salary working day (not a week-off) the worker didn't come
>   to work on, and only when a whole day is left (§4.5).
> - **Billing-day approvals (§2.2):** once a month, on Billing day (a new Payroll Setting, `BILLING_DAY`, seeded
>   5), the nightly job approves every request still `PENDING` on a day before the 1st of that month:
>   `SYSTEM_APPROVED` (badge "System-approved"), `decidedBy` `{"name": "System", "userType": "SYSTEM"}` with no
>   `id`. Nothing wrote that status before. *(Since step 2a-2 billing day skips correction requests: a person
>   decides them, §2.2.)*
> - **The nightly payroll walk (§4.6):** at 01:00 the same sweep as `POST /api/v1/admin/payroll/credits/sweep`
>   runs on its own: the close-out, the Salary week-offs, trial releases and forfeits, the credits the events
>   left behind, settling. The endpoint stays as an optional "retry now"; nobody has to press it every day.
> - **Failed background credits are retried (§2.4):** 15 to 30 minutes later, then less and less often (8 tries
>   over about 16 hours). A restart of the backend no longer retries them.
>
> Also new, in Payroll Settings (§2.1): lowering `FORGOTTEN_CHECKOUT_CUTOFF_HOURS` or raising
> `EARLIEST_CHECK_IN_HOURS` now warns, without blocking, when published vacancies could no longer record their
> overtime (`docs/payroll-api.md` §6.6).

> **Changed in payroll redesign step 2a-2 (25 Dec 2026) — correction requests for credited days** (plan
> `docs/payroll-redesign-plan.md` §18 AS-43 to AS-66; migration `V84`). Three new endpoints in this module (the
> admin API gains four in all and now has 272 operations; it had 268), one new subject (`CORRECTION`), one new
> field on a queue item (`correction`) and one on the approve body (`fingerprint`); no endpoint was removed or
> renamed. V84 runs on Azure dev since 25 Dec 2026. While V84 deploys, the
> previous app version, still serving until it stops, may fail to read a day that has a correction request (its
> approvals queue, say): it doesn't know the subject (plan §18 AS-66; not tested).
> - **Correct a credited day (§4.8, AS-44, AS-45):** a day already credited to payroll changes only through a
>   correction request: new times for a worked day, a Piece Rate day's units, the overtime minutes in Manual
>   mode, or "absent", always with a reason. The maker (`attendance.manual_entry`) previews it with
>   `POST /api/v1/admin/attendance/assignments/{assignmentId}/days/{date}/corrections/preview` (the day before
>   and after, the pay difference, the months it is paid in and a `fingerprint`), then submits it with that
>   `fingerprint` to `POST .../corrections`.
> - **The checker (§4.7, AS-56 to AS-58):** gets a fresh preview with
>   `GET /api/v1/admin/attendance/approvals/{approvalId}/correction-preview` and approves in the queue with its
>   `fingerprint`. Amounts that changed in between answer **`409 CONFLICT`** (§1). Approving an approved
>   correction again answers 200 with the same item. Bulk approve refuses every correction, item by item. A
>   rejected correction changes nothing (AS-13).
> - **Self-approval (§2.3, AS-55):** only when no other admin holds `attendance.approve`, the gross change is at
>   most ₹5,000.00 either way (and so is the day's self-approved change in all, its earlier self-approved
>   corrections added) and nothing new becomes payable. The preview's `selfApproval` says which applies.
> - **What an approval writes (§4.8, AS-59 to AS-61):** the corrected facts (a changed time is marked `MANUAL`),
>   one adjustment per changed field with the correction's reason (`GET /{attendanceId}/history`), and the
>   `CORRECTION` credits payroll posts, in one transaction. The queue item shows them as `correction.posted`.
> - **Billing day skips corrections (§2.2, AS-17):** a correction nobody decided stays `PENDING` and shows as
>   overdue. A pending correction holds no pay: the day stays paid as it was until it is approved.
> - **New texts (§2.4):** the `DAY_CREDITED` and settled refusals now point to a correction request. The
>   credited days of a settled assignment can still be corrected (AS-14).
> - **The nightly job (§2.5, AS-62):** a new last step re-checks workers' month net and raises or resolves the
>   `MONTH_NET_NEGATIVE` anomaly (`docs/payroll-api.md` §6.3).
>
> The payroll side (each credit's chain of corrections, the list `GET /api/v1/admin/payroll/corrections`, the
> pay slip's Corrections block, the salary sheet and the new anomalies) is in `docs/payroll-api.md`.

> **Changed in payroll redesign step 2a-3 (26 Dec 2026) — late-notice arrears** (plan
> `docs/payroll-redesign-plan.md` §18 AT; migration `V85`). **On Azure dev since 26 Dec 2026 (V85).** No
> endpoint, field or code of this module changes; the admin API gains one payroll endpoint
> (`GET /api/v1/admin/payroll/late-notices`, 273 operations in all).
> - **One refusal is gone (§4.8, AT-7):** a correction of a day whose statutory rules a late government notice
>   changed after the day was paid is no longer refused (the text "… so it can't be corrected until arrears for that
>   notice exist." is gone). The corrected day is worked out under the statutory versions it was last priced under:
>   the notice's once payroll has posted that day's arrears, else the ones it was paid under. The checks against the
>   day as it was paid are unchanged.
> - **A new text for what is still refused:** a day for which a statutory category started or stopped applying since
>   it was paid: "The statutory rules for 01-Dec-2026 changed after the day was paid in a way a correction can't
>   follow (a category started or stopped applying), so it can't be corrected."
> - **The nightly job (§2.5, AT-5):** a sixth and last step, Arrears, runs a pass for every late notice payroll
>   hasn't finished with (`docs/payroll-api.md` §6.14).
>
> The arrears themselves (for each credit already made, a `CORRECTION` credit with `ARREARS` statutory lines,
> posted by payroll with no request and no approval) are in `docs/payroll-api.md` ("Changes in step 2a-3"). They
> touch no attendance record: no queue item, no decision, no adjustment.

> **Changed in payroll redesign step 2b (26 Dec 2026) — the Fixed month-end adjustment** (plan
> `docs/payroll-redesign-plan.md` §18 AU; migration `V86`). **Built and tested 26 Dec 2026 (V86), on Azure dev since 26
> Dec 2026, revision 0000085.** No endpoint, field, error code or permission of this module changes (the admin API keeps its 273
> operations). In Fixed Month days mode payroll now posts a `MONTH_END_ADJUSTMENT` credit per Salary assignment and
> month (and a row for the difference when a later change moves the month's figure), and three attendance actions now
> also make payroll check that month again, in the background after their commit (the action's response is the same,
> and the check can't fail it):
> - **an approved correction** of a Salary assignment's day (§4.8): a new event, `SalaryMonthChangedEvent` (cause
>   `CORRECTION`, listener `attendance.salary-month-changed`);
> - **an Earned Leave draw for a past day** (§4.5: a leave approved after its date, normally by the nightly silent
>   approval): the same event, cause `EL_DRAW`;
> - **a day of an ended month credited late** (§2.4): the day's own credit event checks the month after crediting.
>
> The payroll walk (§4.6; the nightly job's step 3, §2.5) checks each Salary month when it reaches the month's last
> employed day. If payroll's safety check refuses (a day attendance counts as an unpaid absence still has a Salary day
> that pays; it should never happen), the message is in the walk's `problems[]` and the walk stops at that month's
> last day for the assignment until the day is corrected. `creditsCreated` never counts an adjustment. With Month days
> on Calendar (the default) nothing is posted or refused. The adjustment itself (the credits list filter, the credit
> detail's `monthEndAdjustment` block, the pay slip and salary sheet rows) is in `docs/payroll-api.md`.

> **Changed in payroll redesign step 2f (29 Dec 2026) — company festivals** (plan `docs/payroll-redesign-plan.md`
> §18 AY; migration `V97`). **Built and tested 29 Dec 2026, on Azure dev since 30 Dec 2026, revision 0000094.** No endpoint, request or response
> field, error code or permission of this module changes. Festivals are entered in payroll
> (`docs/payroll-api.md` §6.16); attendance now treats a festival that covers the worker's vacancy as a **day off,
> like a week-off**:
> - **No absence:** the close-out (§2.5) records no absence on a festival, so it never counts toward the auto-exit run.
>   When day 1 is a festival, the day-1 no-show check waits for the next day that is neither a festival nor a week-off.
> - **Salary:** a festival nobody worked is paid as a day off (a `SALARY_DAY` credit) by the payroll walk, like a
>   week-off, and it waits before the worker's first attendance like a week-off. A part day worked on it still pays the
>   whole day, plus Festival Pay for the share worked.
> - **Worked:** the day goes to payroll with its festival, so it also gets a `FESTIVAL_WORK` credit; overtime as usual.
> - **A festival on a week-off, Manual week-off mode:** the `WEEK_OFF_WORK` decision (§2.2) is opened only when the
>   week-off extra pays more than Festival Pay (worked out at check-in or when the manual entry is saved, on one whole
>   shift; Piece Rate on one unit); otherwise no decision is opened and only Festival Pay is credited with the day,
>   whatever share is worked (plan AY-26). When the decision is rejected, the day still gets Festival Pay. Approved,
>   payroll pays the higher of the two extras. A day checked in before its date began (a shift just after midnight)
>   whose festival is then deleted or lowered gets its `WEEK_OFF_WORK` decision opened then, if it now needs one
>   (AY-27; in the background, with the Earned Leave recheck below).
> - **A rejected manual entry** on a festival leaves an unworked `WEEK_OFF` row (a day off, §4.2), like on a week-off.
> - **Earned Leave** (§4.5): leave on a festival draws no Earned Leave. When a festival is added on a date a Salary
>   worker's approved leave already drew it, it is given back; when a festival is deleted, only leave the festival held
>   back draws it again (unpaid excused leave when none is left; plan AY-26). Leave left unpaid for want of balance is
>   never touched. Leave still pending is waited for and checked once decided. This runs in the background after the
>   festival is saved (listener `attendance.festival-calendar-changed`).
> - A correction request (§4.8) that makes a day a worked festival on a week-off uses the same week-off check, and a
>   corrected festival day keeps the extra it was paid.

> **Changed in wallet v1, slice 3 (30 Dec 2026) — corrections and the worker's wallet** (`docs/wallet-api.md` §9;
> migration `V100`). **Additive: nothing that exists changes. On Azure dev since 30 Dec 2026.** Since wallet v1 a worker's
> wallet shows what they can withdraw (Available = Released pay − their withdrawals), so a correction that takes back
> pay already released lowers it:
> - Both correction previews (§4.8) carry a new field, **`balanceImpact`** (§3.9): Available now, the change, and
>   Available after. Left out when the correction doesn't lower Available.
> - A correction that would take the worker's Available below zero (or further below it) is **refused when it is
>   posted**: on approval (§4.7, item 7) and on a submit that approves itself (§4.8) → new **422
>   `CORRECTION_MAKES_BALANCE_NEGATIVE`**, and nothing is saved. Only pay already `RELEASED` counts: a correction of a
>   `PENDING` Salary month or of `HELD` trial pay is never refused, and neither is one that raises pay. Automatic
>   payroll postings (late-notice arrears, say) are never refused.

- **Base URL (local):** `http://localhost:8080`
- **API version:** every path below is under `/api/v1` (e.g. `/api/v1/admin/attendance/approvals/{approvalId}/approve`).
- **Live, interactive docs:** Swagger UI at `/swagger-ui.html`, OpenAPI JSON at `/v3/api-docs`. This module
  spans six Swagger tags: **Admin - Attendance** (check-in/out, single record, company setting),
  **Admin - Attendance (Manual Entry & Reports)**, **Admin - Attendance Approvals** (the queue, since step
  1h-2), **Admin - Attendance Corrections** (correction requests, since step 2a-2),
  **Admin - Leave Applications**, and **Payroll - Credit sweep**.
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
    "message": "You made this request, so a different admin must decide it.",
    "timestamp": "2026-12-05T10:15:00Z",
    "traceId": "0f8c...-correlation-id"
} }
```

**Null fields are left out of the JSON** (`spring.jackson.default-property-inclusion=non_null`); booleans are
always present. Where an example below shows a `null` or says "left out", the field is simply absent.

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
| `MALFORMED_REQUEST` | 400 | JSON request body missing entirely (where one is required) or not parseable. |
| `UNSUPPORTED_MEDIA_TYPE` | 415 | Wrong `Content-Type` header for a JSON endpoint. |
| `VALIDATION_ERROR` | 400 | A path/query value of the wrong type (`Invalid value for parameter 'status'`), a missing required query parameter (`Missing parameter 'attendanceDate'`), or a Bean Validation failure on a body (`Request validation failed`, with `fieldErrors`). |
| `INTERNAL_ERROR` | 500 | Unexpected server error — §7 item 1: a missing-but-required multipart part still surfaces as this instead of a clean `400`. (A missing required query parameter is a `400 VALIDATION_ERROR` since payroll step 1b.) |

None of this module's endpoints are rate-limited (the platform's rate limiter only guards the fixed
login/OTP/password-reset endpoint set, none of which live here).

Per-endpoint tables below list only the **endpoint-specific** codes layered on top of the above table:
typically `VALIDATION_ERROR` (400), `RESOURCE_NOT_FOUND` (404), `BUSINESS_RULE_VIOLATION` (422), and
`CONFLICT` (409). This module adds three 422 codes of its own, and since wallet slice 3 a correction can also get
the wallet's `CORRECTION_MAKES_BALANCE_NEGATIVE`, so the app can show a clear screen instead of a generic rule
failure (show their `error.message` as it is: it names the dates, times and amounts):

| Code | HTTP | When |
|---|---|---|
| `CHECK_IN_CLOSED` | 422 | A check-in outside every shift's check-in window (§2.1, §4.1). Nothing is saved. |
| `CHECK_OUT_CLOSED` | 422 | A check-out after the day's closing time, or on an ended assignment (§2.1, §4.1). The forgotten check-out flag **is** saved: refresh the day. Since step 1h-4 also a late check-out when nothing is open but the assignment's latest day is already flagged (by the hourly job, say) and its `FORGOTTEN_CHECKOUT` request is still pending, once that day's closing time has passed (§4.1, rule 2); the flag is already there, so nothing new is saved. |
| `DAY_CREDITED` | 422 | Since step 1h-3: the day is already credited to payroll, so its attendance is locked (§2.4) — a manual entry (single, or one bulk item), recording units, or approving or rejecting a request other than overtime, week-off work and (since step 2a-2) a correction. Nothing is saved. The bulk answers list the same message per item, without the code. Since step 2a-2 the messages point to a correction request, the way to change a credited day (§4.8). |
| `CORRECTION_MAKES_BALANCE_NEGATIVE` | 422 | Since wallet slice 3 (the wallet's code): approving a correction (§4.7), or submitting one that approves itself (§4.8), would take back pay already released and leave the worker's wallet Available below zero (or further below it). Nothing is saved. The message names the amounts, for example "This correction takes back ₹1,000.00 of pay the worker already has, and their available balance is ₹850.50, so it would go to −₹149.50. It can't be approved until the worker's available balance covers it (for example after more pay is released, or an open withdrawal is cancelled or rejected)." The preview warns first (`balanceImpact`, §3.9). |

**`409 CONFLICT` on a correction** (since step 2a-2, plan §18 AS-8, AS-56): submitting a correction (§4.8) or
approving one (§4.7) works its amounts out again. When they differ from the preview the `fingerprint` came from,
it is refused and nothing is written: "The amounts changed since they were reviewed (the month was released, or
another change reached this day). Review the correction again." Preview again and send the new `fingerprint`.

> A super-admin bypasses every permission check below. **Precision note, grounded in the actual
> authorization code (`PermissionChecker`):** the bypass checks *only* for the literal granted authority
> string `SUPER_ADMIN` — there is no `"*"`-wildcard check anywhere in that class. None of this module's
> permission codes are auto-granted to any role by default (confirmed in every migration that seeds them) —
> a staff admin only has one if it was explicitly assigned via the Roles screen. Step 1h-2 added no new
> permission code: the queue reuses `attendance.view` and `attendance.approve`. Step 2a-2 added none either
> (plan §18 AS-11): a correction's maker needs `attendance.manual_entry` (preview and submit), its checker
> `attendance.approve` (the checker's preview, approve and reject).

---

## 2. Shared concepts — read this first

### 2.1 One calendar day = one record; the check-in window, the check-out closing time and day 1

`UNIQUE(vacancy_application_id, attendance_date)` is the single most load-bearing constraint in this
module — there is no half-day concept anywhere (a part day is still one record; since payroll step 1h it is paid by
its share of the shift, see `docs/payroll-api.md` credit type `DAY`). For a shift that crosses midnight, the **whole shift
belongs to the date it started**, not the date it ends. A shift whose end time is at or before its start time
ends the next day (an end equal to the start is a 24-hour shift). All times are IST (Asia/Kolkata); messages
show them as `18:00 on 5 Dec 2026`.

**The check-in window** (since step 1h-2, plan §18 AN-1, AM-12). The shift of date D takes its check-in from
`EARLIEST_CHECK_IN_HOURS` before its start (a Payroll Setting: whole hours 0–12, seeded 2; the value in force
on D) **up to its end** — the end itself is outside. A check-in belongs to the shift whose window holds it.
Two days' windows overlap only for very long shifts (the shift plus the earliest check-in over 24 hours); then
the **next** shift wins. A check-in outside every window is refused with **`422 CHECK_IN_CLOSED`** and nothing
is saved; the message says when the next window opens. Manual entries use the same window (§4.2).

| Shift | Window of the shift of 5 Dec (earliest check-in 2 h) | A check-in at... | Belongs to |
|---|---|---|---|
| 09:00–18:00 | 07:00 to 18:00 on 5 Dec | 08:10 on 5 Dec | 5 Dec |
| 09:00–18:00 | the same | 18:00 or 19:30 on 5 Dec | refused, `CHECK_IN_CLOSED` ("The next check-in opens at 07:00 on 6 Dec 2026.") |
| 22:00–06:00 (night) | 20:00 on 5 Dec to 06:00 on 6 Dec | 01:15 on 6 Dec | 5 Dec |
| 00:00–08:00 | 22:00 on 4 Dec to 08:00 on 5 Dec | 23:50 on 4 Dec | 5 Dec (before step 1h-2 it was dated 4 Dec, plan §18 AM-12) |

**The check-out closing time** (plan §18 AL-10, AJ-13; changed in the AO follow-up, AO-Q1). The shift of date D
takes its check-out until its **closing time**, the **earlier** of:

- its end plus `FORGOTTEN_CHECKOUT_CUTOFF_HOURS` (a Payroll Setting: whole hours 1–12, seeded 4; the value in
  force on D), and
- the moment the **next date's** check-in opens: the start of the shift of D+1 minus `EARLIEST_CHECK_IN_HOURS`
  (the value in force on D+1).

It is never before D's own shift end. The next date counts even when the worker can't work it (a week-off, or a
date after the vacancy's end): the closing time depends only on the vacancy's shift and the two settings. Before
the AO follow-up it was always the end plus the cut-off, so a very long shift kept taking its check-out after the
next shift's check-in had opened. For most shifts nothing changed (cut-off 4 h, earliest check-in 2 h):

| Shift | The shift of 5 Dec closes at | Why |
|---|---|---|
| 09:00–18:00 | 22:00 on 5 Dec | the end plus the cut-off |
| 22:00–06:00 (night) | 10:00 on 6 Dec | the end plus the cut-off |
| 06:00–02:00 (20 hours) | 04:00 on 6 Dec | the check-in for the shift of 6 Dec opens then |
| 08:00–08:00 (24 hours) | 08:00 on 6 Dec, its own end | the check-in for the shift of 6 Dec opens at 06:00, before that end |

A 24-hour shift is the edge case. From 06:00 to 07:59 on 6 Dec a check-in is refused: "Still checked in for the
shift of 5 Dec 2026: check out first (check-out is taken until 08:00 on 6 Dec 2026)." At 08:00 the open day is
flagged and the check-in goes ahead; a check-out at 08:00 or later gets `CHECK_OUT_CLOSED`. (A manual entry
can still record 08:00, the full shift — §4.2 rule 6.) A new
`EARLIEST_CHECK_IN_HOURS` value from date X also moves the closing time of the shift of X-1. Since step 1h-4 a
higher earliest check-in or a lower `FORGOTTEN_CHECKOUT_CUTOFF_HOURS` gets a warning, which never blocks, when
published vacancies that allow overtime could no longer record it: their overtime would start after the closing
time. The warning names those vacancies and the first shift affected (for the earliest check-in, the shift of
X-1); it is in `warnings` of the Payroll Settings preview and save answers (`docs/payroll-api.md` §6.6).

After the closing time the day is **flagged as a forgotten check-out**: its check-out is pre-filled with the day's
**limit** — the scheduled shift end, or the moment the assignment ended when that came earlier (below) — never
earlier than the check-in. `checkOutPrefilled` becomes `true` for good (an approved correction keeps it too, so
every later correction of the day stays capped at the limit, §4.8), no overtime is recorded, and a
`FORGOTTEN_CHECKOUT` decision waits for an approver, who may move the time earlier but never past the limit
(§4.7); if it is still pending on billing day and its day is in an earlier month, the system approves it at the
pre-filled time (§2.2). Today a day is flagged by:

- the **hourly job** (since step 1h-4, plan §18 AJ-13, AJ-18; §2.5): at 5 past every hour (India time) it flags
  every open day whose closing time has passed, and every open day of an ended assignment. A 09:00–18:00 shift
  that closes at 22:00 is flagged by the 22:05 run, with no `requestedBy` (the system flagged it);
- a **check-out** at or after the closing time — refused with **`422 CHECK_OUT_CLOSED`**, but **the flag is
  saved** (the message says so). Once the assignment's latest day is flagged (by the hourly job, say), a later
  check-out gets the same refusal and message while its `FORGOTTEN_CHECKOUT` request is still pending, once the
  day's closing time has passed (§4.1, rule 2);
- a **check-in** for a later shift while a day is still open past its closing time — the old day is flagged and
  the check-in goes ahead (if that check-in is refused for another reason, the flag is undone with it and made
  again at the next punch, plan §18 AO-8). Since step 1h-4 this is the backstop for a day that closed after the
  job's last run;
- the **end of the assignment** (since the AO follow-up, below);
- the admin's **flag** action, `POST /{attendanceId}/forgotten-checkout` (§4.2), once the shift has ended — or
  at any time once the assignment has ended.

Before step 1h-4 a running assignment's day stayed open past its closing time until one of the other four
happened. While a day is still open **before** its closing time, a new check-in on the same assignment is refused
("check out first"). A manual entry's check-out must be before the closing time too — the same limit a punch has
(§4.2, plan §18 AO-15).

**When an assignment ends** (since the AO follow-up, plan §18 AO-Q3). Every ending — the company removes the
worker (`COMPANY_REMOVAL`), the auto-exit after unexcused absences (`AUTO_EXIT_ABSENCE`), a day-1 no-show
(`DAY1_NO_SHOW`) or an extension clash (`EXTENSION_CONFLICT`: a vacancy's end date was extended into days the
worker has booked on another vacancy, so their assignment on the extended vacancy ended) — flags the
assignment's open day (checked in, never checked out) as a forgotten check-out. This runs in the background
shortly after the ending is saved and is safe to repeat. The
`FORGOTTEN_CHECKOUT` decision has no `requestedBy` (the system flagged it). The pre-filled check-out is the day's
limit:

| Ending | Pre-filled check-out |
|---|---|
| a removal, an auto-exit or a day-1 no-show | the shift end, or the moment the assignment ended when that came earlier; never before the check-in |
| an extension clash | always the shift end: the worker keeps the shift they were on (the company's extension caused the clash) |

An extension clash in the middle of a shift is therefore pre-filled at a shift end still to come; approving it
before then pays the same. After the ending:

- a **check-out** is refused at any time (§4.1): while a day is still open, with `422 CHECK_OUT_CLOSED` — every
  open day of the assignment is flagged at its limit (this is saved) and the message names the latest one; once
  the ending has flagged them, with `422 BUSINESS_RULE_VIOLATION` "No open check-in to check out of on this
  assignment (it ended at 14:00 on 1 Dec 2026).";
- a **check-in** is refused ("This assignment is not currently active ..."), also when the assignment ended while
  the face was being checked; nothing is saved;
- a **manual entry** can still record a day up to the ending, but its check-out can't be after the ending (after
  an extension clash: after that day's shift end) and the day can't be left open (§4.2).

An entry or a check-in saved just after the ending flagged the open days can still leave a day open. Since step
1h-4 the hourly job flags it at its next run, at most about an hour later; the flag action (§4.2) does it at once.
The pre-fill is never before the check-in, so such a day is never paid extra.

**Day 1 and the working days** (since the AO follow-up, plan §18 AO-Q4). An assignment's working days run from
its **day 1** to the vacancy's end date (and stop at the ending, if it ended). Day 1 is the shift of the date the
worker was accepted (IST; the application's `respondedAt`), or of the vacancy's start date when that is later —
unless that shift had already **ended** when the worker was accepted; then the next date. Day 1 never goes back
to a date before the acceptance date. Before the AO follow-up day 1 was simply the later of the acceptance date
and the vacancy's start date, so a worker accepted after that day's shift was counted absent for it (or ended as a
day-1 no-show).

| Shift | Accepted at | Day 1 |
|---|---|---|
| 09:00–18:00 | 17:30 on 1 Dec | 1 Dec (the shift is still running) |
| 09:00–18:00 | 20:00 on 1 Dec | 2 Dec: no absence and no day-1 no-show for 1 Dec |
| 09:00–18:00 | any time before the vacancy's start date | the start date |
| 22:00–06:00 (night) | 01:00 on 2 Dec | 2 Dec, the shift starting at 22:00 — not the shift of 1 Dec still running at 01:00 |

What follows from it:

- a check-in or manual entry for a shift before day 1 is refused; when the worker was accepted after that shift,
  the message says so (§4.1);
- a worker accepted after the vacancy's last shift ended has **no working days**: every date is refused, and the
  payroll sweep credits nothing and settles the assignment (§4.6);
- a manual entry's check-in can't be before the acceptance (§4.2);
- the **day-1 no-show** is judged on the first working day (not a week-off) from day 1; when every day of the week
  is a week-off there is no working day and never a day-1 no-show (§4.6);
- the vacancy module counts from the same day 1 for the extension-clash check, the trial fit at publish and the
  direct-assign refusal when no working day is left (`docs/vacancy-api.md`).

### 2.2 Attendance decisions — the approvals model (since step 1h-2)

Anything about a day that needs a person's decision is its own **decision** record (table
`attendance_approval`, plan §18 AL-2, AO-2) with its own id — the `{approvalId}` of the approve/reject
endpoints. A day can wait for several decisions at once (for example a late arrival, overtime and week-off
work), and each is decided on its own. A day has **at most one current decision per subject**; older ones stay
as history ("Current and history" below). Every day shape lists its current decisions as `approvals`
(`AttendanceApprovalResponse`, §3.8), and every pending one is in the **approvals queue** (§4.7). A day that
needs nothing has `approvals: []`.

**Subjects** (`ApprovalSubject`):

| Subject | Opened when | `requestedBy` (the maker) | Holds the day? | Approve can change | Reject does (always with a reason) |
|---|---|---|---|---|---|
| `MANUAL_ENTRY` | every manual entry, single or bulk (§4.2) | the recording admin | yes | nothing — to correct an entry, enter the day again (AO-6) | the day becomes an **absence**: `ABSENT_EXCUSED` when a leave application that isn't rejected (pending, approved or silently approved — the close-out's rule) covers it, else `ABSENT_UNEXCUSED` (counts toward the auto-exit) — on one of the assignment's week-off days it becomes `WEEK_OFF` instead, an unworked week-off and never an absence (step 1h-3, AP-3, §2.4). Its check-in/out, overtime and units are cleared and its other current decisions are retired; the entered times stay on the decision (`enteredCheckInAt` / `enteredCheckOutAt`); an admin may enter a corrected entry (AN-2, AO-7). **Refused** while the day has a face-verified check-out (the worker checked out by face after the entry): correct the check-in with a new entry without a check-out instead (AO-17, §4.7) |
| `FORGOTTEN_CHECKOUT` | a day is flagged as a forgotten check-out (§2.1) | the admin who used the flag action; left out when the system flagged it | yes | `checkOutAt`: earlier, between the check-in and the day's limit — the shift end, or the moment the assignment ended when that came earlier (§2.1; logged as an adjustment) | **can't be rejected** (422): approve it, moving the time earlier (AJ-13, AJ-14) |
| `LATE_ARRIVAL` | a check-in after the shift start + the company's grace, when its late-arrival mode is `MANUAL` | left out (the worker's punch) | yes | nothing | still paid for the time worked; the rejection stays as a flag (AJ-14) |
| `NORMAL_DAY` | a check-in that didn't open `LATE_ARRIVAL`, when the company's normal-day mode is `MANUAL` (AJ-12; a late check-in opens only `LATE_ARRIVAL`, AO-4) | left out | yes | nothing | like a rejected late arrival: paid for the time worked, flagged (AN-3) |
| `OVERTIME` | overtime recorded at check-out or by a manual entry, when the overtime mode is `MANUAL` (the default, AJ-11) | left out for a check-out; the recording admin for a manual entry | no — only the overtime pay | `approvedMinutes`: 1 up to the minutes recorded | no overtime paid; the day stays paid (AJ-14) |
| `WEEK_OFF_WORK` | a check-in or manual entry on one of the vacancy's week-off days, when the week-off mode is `MANUAL` | left out for a check-in; the recording admin for a manual entry | no — only the week-off extra | nothing | the hours are paid, the week-off extra (the `WEEK_OFF_WORK` credit) isn't (AJ-14, AL-3) |
| `UNITS` | every `POST /{attendanceId}/units` (§4.3) — always maker-checker | the recording admin | no — but a Piece Rate day's pay waits for it | `approvedUnits`: 0 up to the units recorded | 0 units paid; the minimum-wage top-up still applies when `PIECE_RATE_MIN_WAGE_TOP_UP` is On (AN-4) |
| `CORRECTION` | **New in step 2a-2.** every correction request for a day already credited to payroll (§4.8, AS-44) — maker-checker, self-approved only within the limits of §2.3 | the admin who submitted it | no — the day is already paid, and stays paid as it was until the correction is approved (AS-57) | nothing: approved as submitted, with the `fingerprint` of the checker's fresh preview (§4.7); approving writes the corrected facts, and payroll posts the difference as `CORRECTION` credits | nothing changes: the day keeps its credited facts and pay, and the request keeps the reason (AS-13) |

**"Holds the day"** (plan §18 AO-1): until such a decision is made the day isn't final, so the trial clock
doesn't count it; a pending manual entry also keeps the day out of the uniform free-quota count of days worked
(AO-10). A pending overtime or week-off decision holds only its own extra pay. **Payroll since step 1h-3**
(AP-4, §2.4): the day's own credit is made in the background as soon as nothing that holds the day is pending
(on Piece Rate, once its units are decided too); a pending overtime or week-off decision doesn't hold it, and its
extra credit (`OVERTIME` / `WEEK_OFF_WORK`) follows once that decision is approved — none when it is rejected.
(In step 1h-2 the sweep waited while **anything** on the day was pending.) A pending `CORRECTION` (since step
2a-2) holds nothing at all: the day it corrects is already paid, and the walk, the settled mark and a Salary
paid day off never wait for it (AS-57).

**Statuses** (`ApprovalStatus`):

| Status | Meaning | `decidedBy` / `decidedAt` |
|---|---|---|
| `PENDING` | waiting for a person, or for billing day ("Billing day" below; a `CORRECTION` waits for a person only, since step 2a-2); always a current decision | both left out |
| `APPROVED` | approved by an admin; `approvedMinutes` / `approvedUnits` may be lower than requested | the approver / when |
| `SELF_APPROVED` | approved by its maker at the moment of recording, because no other active admin could approve it (§2.3); the approved figures equal the requested ones. Never on `FORGOTTEN_CHECKOUT`. Since step 2a-2 a `CORRECTION` is self-approved at its submit only within the limits of §2.3, and the `OVERTIME` decision a self-approved correction writes may allow fewer minutes than recorded (the correction's minutes, §4.8) | the maker / the recording time |
| `SYSTEM_APPROVED` | approved by the system on **billing day** (since step 1h-4, AJ-15, AL-7; "Billing day" below): a request of any subject except `CORRECTION` (since step 2a-2, AS-17) still pending on a day of an earlier month, approved as it stands — overtime and units in full, a forgotten check-out at its pre-filled time | `{"name": "System", "userType": "SYSTEM"}` (no `id`) / when the nightly job approved it |
| `REJECTED` | rejected by an admin, always with `rejectReason`. Never on `FORGOTTEN_CHECKOUT` | the admin who rejected / when |
| `CANCELLED` | retired before anyone decided it: replaced by a newer request of the same subject (the day or its units entered again, or since step 2a-2 a newer correction of the day), or no longer applying — for example a manual entry replaced the day's forgotten check-out, late arrival or normal day, or a rejected manual entry retired the day's other requests (full list under "Current and history" below). Never a current decision | `decidedBy` left out / when it was cancelled |

`APPROVED`, `SELF_APPROVED` and `SYSTEM_APPROVED` all count as approved for pay. A decided record never
changes again (AO-2).

**Current and history.** A decision stops being current when a new request of the same subject on the same day
replaces it, or when it no longer applies: a pending one becomes `CANCELLED`, a decided one keeps its decision,
and both get `supersededAt` (AO-2). That happens when:

- a day is **entered again** by hand (§4.2): its decided `FORGOTTEN_CHECKOUT` (a pending one refuses the
  entry), `LATE_ARRIVAL` and `NORMAL_DAY` decisions are retired; a new `MANUAL_ENTRY` opens; a new `OVERTIME`
  opens when the new times record overtime in Manual mode, otherwise the old one is retired; an existing
  `WEEK_OFF_WORK` decision is kept (AO-5);
- **units are recorded again** (§4.3): the new `UNITS` decision replaces the old one;
- a **manual entry is rejected**: every other current decision of the day is retired (AO-7);
- a **correction is submitted** (since step 2a-2, §4.8): it replaces the day's current `CORRECTION` (a pending
  one becomes `CANCELLED`);
- a **correction is approved** (since step 2a-2, §4.8): on a worked day, changed Piece Rate units get a new
  decided `UNITS` decision; in Manual overtime mode, when the corrected times record overtime, a new `OVERTIME`
  decision for those minutes is approved for the correction's minutes (or `REJECTED` with "Corrected to no
  overtime: " and the correction's reason when they are 0; the current one is kept when it already says exactly
  that), otherwise the day's `OVERTIME` decision is retired;
  a week-off newly worked in Manual week-off mode opens a `WEEK_OFF_WORK` request (self-approved by the rule of
  §2.3). These new decisions have the maker as `requestedBy`, and the decided ones the approver (the maker, when
  the correction is self-approved) as `decidedBy`. A day corrected to absent has every current decision retired
  except its `WEEK_OFF_WORK` decision and the correction itself (AS-52).

`approvals` (on every day shape) lists only current decisions; `ManualAttendanceResponse.approvalHistory` lists
every decision ever made on the day — `GET /{attendanceId}/history` (§4.2) reads it for any day; the queue
(§4.7) lists by status, so with a decided status it also shows decisions that are no longer current —
`approval.supersededAt` (left out = current) tells them apart.

**Overdue** (AJ-15, AL-6): a `PENDING` decision requested 24 hours ago or more has `overdue: true`; the
summary counts them and `overdue=true` lists them (§4.7). It is only a flag and a count: no reminder email is
sent (that waits for the company portal, AL-6).

**Billing day** (since step 1h-4, plan §18 AJ-15, AJ-20, AL-7). Once a month the nightly job (01:00, India time,
§2.5) approves what nobody decided in time. It runs on the first night on or after **Billing day**, the Payroll
Setting `BILLING_DAY` (a day of the month from 2 to 7 since step 1i, it was 2 to 28; seeded 5; `docs/payroll-api.md` §6.6), and approves every
request still `PENDING` whose **day is before the 1st of that month**, whatever its subject (except a correction,
since step 2a-2: below), as it stands:

| Subject | Approved as |
|---|---|
| `MANUAL_ENTRY`, `LATE_ARRIVAL`, `NORMAL_DAY`, `WEEK_OFF_WORK` | they are |
| `FORGOTTEN_CHECKOUT` | at its pre-filled check-out (the day's limit, §2.1) |
| `OVERTIME` | for all the minutes recorded: `approvedMinutes` = `requestedMinutes` |
| `UNITS` | for all the units recorded: `approvedUnits` = `requestedUnits` |

**Never a correction** (since step 2a-2, plan §18 AS-17): the job skips `CORRECTION` requests, and a database
CHECK refuses `SYSTEM_APPROVED` on one. A correction nobody decides stays `PENDING`, shows as overdue in the
queue (§4.7) and waits for a person. The day it corrects is already paid, so waiting holds back no pay.

Each becomes `SYSTEM_APPROVED`, with `decidedBy` `{"name": "System", "userType": "SYSTEM"}` (no `id`: detect it
with `decidedBy.userType === "SYSTEM"`) and `decidedAt` the moment it was approved; show it as a "System-approved"
badge with the title "Approved by the system (billing day)" (the labels of `docs/payroll-ui-guide.md` §2.6), and
list them with `status=SYSTEM_APPROVED` in the queue (§4.7). No admin is involved, so maker-checker doesn't apply.
Each request is approved the way an admin's approval goes (its day locked, then the request), in its own
transaction: one that can't be approved any more (decided meanwhile, or its day already credited, §2.4) is skipped
and logged, and the others go on. A skipped request is not a failure. If a request **fails** unexpectedly, the
month is not marked done: the next night approves the ones still pending (the approved ones no longer are), and so
on until none fails. If they keep failing until the month ends, they are picked up again on the next month's
billing day: a month late, never lost. A day left final is credited in the background moments later, as after an admin's
approval (§2.4).

For example, with Billing day 5 the run at 01:00 on 5 Jan approves everything still pending on 31 Dec or earlier
(except corrections);
a request about 3 Jan, if nobody decides it, waits for 5 Feb. The run happens once a month: a night it missed (the
backend was down, or the run failed) is caught up by the next nightly run, and a request about an earlier month
opened after this month's run (an entry made on 10 Jan for 20 Dec, say) waits for the next billing day (5 Feb). A Piece
Rate day whose units were never recorded has nothing to approve, so it keeps waiting (`UNITS_PENDING`, §4.6). The
job only approves: it never closes or releases a payroll month.

**Days already credited** (since step 1h-3, AP-6). A credited day's attendance is locked: on it only overtime,
week-off work and (since step 2a-2) correction requests can still be approved (overtime with fewer minutes) or
rejected; any other decision, a new entry and new units are refused with `422 DAY_CREDITED` (§2.4). Since step
2a-2 a credited day is changed with a correction request (§4.8).

### 2.3 Who may decide — maker-checker and self-approval (plan §18 AO-3)

- Deciding needs `attendance.approve` (or a super-admin).
- The **maker** of a decision is its `requestedBy` admin: the admin who entered the day by hand (for the
  `MANUAL_ENTRY` decision and the `OVERTIME` / `WEEK_OFF_WORK` decisions that entry opened), who recorded the
  units, or (since step 2a-2) who submitted a correction. **A maker never decides their own request:** approve
  and reject answer
  `422 BUSINESS_RULE_VIOLATION` "You made this request, so a different admin must decide it." (bulk approve
  lists it as a failure).
- A decision that the worker's own punch or the system opened has no maker (`requestedBy` left out): any
  `attendance.approve` holder decides it.
- **Forgotten check-out:** the admin who used the flag action is kept as `requestedBy`, but flagging isn't
  entering attendance (the time comes from the shift, or from the ending), so **the flagger may approve it**.
- **Self-approval shortcut.** Right after a manual entry or a units figure is recorded, inside the same request,
  the service asks whether any **other, active** admin could approve: another `ACTIVE` super-admin, or another
  `ACTIVE` admin holding `attendance.approve` (since step 1h-2 a disabled admin no longer counts). If none can,
  the maker's new decisions are stamped `SELF_APPROVED` at once instead of `PENDING`. Never for a
  `FORGOTTEN_CHECKOUT` (it waits for a person, or for billing day, §2.2) and never for a decision a punch opened
  (no maker).
  **This check only asks whether someone else is eligible — it never checks whether the recorder themselves
  holds `attendance.approve`**, so an admin who only has `attendance.manual_entry` can still end up with their
  own entry self-approved if nobody else on the platform is eligible.
- **Corrections** (since step 2a-2, plan §18 AS-11, AS-55, AS-57). A correction request always carries a reason
  (1 to 500 characters), and its maker can't approve it in the queue. It is `SELF_APPROVED` at its submit only
  when all three hold: no other active admin could approve it (the check above), the change in gross pay is at
  most ₹5,000.00 either way, and so is the day's self-approved change in all (this one added, with its sign, to the
  day's corrections self-approved before, so a change can't be split into small self-approved ones, while a maker
  can still take back their own mistake), and nothing new becomes payable (`newCreditTypes` is empty: new pay is
  worked out only after approval, so its amount can't be checked first). Otherwise it waits for a checker, who approves it
  with the `fingerprint` of their own fresh preview (§4.7). The preview's `selfApproval` (§3.9) says which
  applies, and `waitsBecause` why it waits (when the last two both apply, the limit text is given):
  - "Another admin with the approve permission will review it."
  - "The change in gross pay is −₹6,000.00, above ₹5,000, so another admin with the approve permission must
    approve it, and there is none yet: add one." (the signed change, to 2 decimals);
  - "The change in gross pay is −₹1,311.11, and with the −₹3,933.33 already self-approved on this day the day's self-approved change comes to −₹5,244.44, above ₹5,000, so another admin with the approve permission must approve it, and there is none yet: add one." (the change alone is within the limit, the day's
    total isn't; signed amounts);
  - "The correction makes new pay payable (overtime), which is worked out only after approval, so another admin
    with the approve permission must approve it, and there is none yet: add one." (the new types in words, for
    example "overtime, week-off work").
- `SELF_APPROVED` and `APPROVED` are kept as distinct, permanent values specifically so it stays knowable
  afterward whether a genuinely different admin ever reviewed the entry.
- **The system** (billing day, since step 1h-4, §2.2) is nobody's maker and needs no permission: it approves
  what is still pending from earlier months, as it stands, but never a correction (since step 2a-2, AS-17).
  `SYSTEM_APPROVED` is distinct from both, so it stays clear that no admin reviewed the request.
- **Known gap** (AO-14): the governing spec wants the company **owner** to approve a forgotten check-out. No
  company login exists yet, so ATW admins approve them for now.

### 2.4 Credits on events, the credited-day lock and settled assignments (since step 1h-3)

Plan `docs/payroll-redesign-plan.md` §18 AP-1 to AP-8.

**When a day is credited** (AP-4). A day is **final** when it is checked out, nothing that holds it is pending
(a manual entry, forgotten check-out, late arrival or normal day decision) and, on Piece Rate, its units are
decided: one rule, shared by the trial clock, the background credit and the sweep. Payroll credits a day **in the
background, moments after the request that makes it final** has been saved. The request doesn't wait for
payroll: its answer comes first. The requests that can make a day final:

- a check-out (§4.1);
- a manual entry, single or bulk (§4.2), or units (§4.3), when the new decisions are self-approved (§2.3);
  otherwise the approval that follows;
- an approve, a reject or a bulk approve (§4.7);
- since step 2a-2, an approved correction (§4.8): the day is offered to payroll again, so the credit types it
  newly needs are made (AS-33); the credits it already had are changed by `CORRECTION` credits instead.

Never a check-in, a forgotten check-out flag or the close-out. A pending overtime or week-off decision holds only
its own extra pay: the day is credited without it, and the `OVERTIME` / `WEEK_OFF_WORK` credit follows once that
decision is approved (none when it is rejected). Payroll makes only the credits a day doesn't have yet, so a day
reaching payroll twice is harmless and its own credit is never worked out again.

- **Unworked week-offs are paid by the sweep only.** A Salary week-off with no row, or with a `WEEK_OFF` row
  (below), is a paid day off (`SALARY_DAY`) that only the payroll sweep makes (§4.6), with its waits: not before
  the worker's first attendance (`FIRST_DAY_PENDING`), and not while an earlier working day of the same walk is
  still open as a whole — no row yet, a pending manual entry, forgotten check-out, late arrival or normal day,
  or no check-out (§4.6 item 3). Since step 1h-4 the nightly run (01:00, §2.5) pays them once nothing makes
  them wait, so one usually appears the morning after its day (a shift still going on at 01:00: one night
  later, §4.6 item 2), or after a "retry now" — never at once.
- **When crediting fails** (for example a Payroll Setting isn't set for the date), the day stays uncredited and
  the reason goes to the server log; the request that made the day final has already succeeded. Since step 1h-4
  the background credit is retried on its own (§2.5): 15 to 30 minutes later, then less and less often, 8 tries
  over about 16 hours. The nightly run and a "retry now" (§4.6) retry the day too, and list the reason in
  `problems[]` if it still fails. A restart of the backend no longer retries it (it did before step 1h-4).
- **Late approvals** (AP-2). A day approved after the company's month for it was fully closed is still credited
  on its own date (`creditDate`) and paid in the next payroll month that isn't fully closed
  (`docs/payroll-api.md` §6.1, §6.4). Entering such a day by hand is allowed.

**`credited` on a day** (§3.4): `true` once payroll holds **any** credit for the day — any type (the day,
overtime, week-off work, a Salary paid day off) in any status (`HELD` and `FORFEITED` too). Credits are never
deleted, so a credited day never unlocks. It is on every report row (§4.4) and on the `row` of every
`ManualAttendanceResponse` (manual entry, forgotten check-out, units, the day history). It is worked out when the
answer is built, so the request that itself makes the day final still answers `credited: false` (the credit
lands moments later): re-fetch the day to show the lock. `AttendanceResponse` (check-in, check-out, `GET /{id}`)
and the queue item don't carry it (§7 item 17).

**The credited-day lock** (AP-6). On a credited day these are refused with `422 DAY_CREDITED`, and nothing is
saved (the date in the message is the attendance date; since step 2a-2 each message points to a correction
request, §4.8):

| Change | Message |
|---|---|
| a manual entry, single or one bulk item (§4.2) | "The shift of 4 Dec 2026 is already credited to payroll, so its attendance is locked and can't be entered again. Overtime or week-off work still waiting for a decision can be approved (overtime with fewer minutes) or rejected; to change anything else, send a correction request for the day." |
| a manual entry on one of the assignment's week-off days that has no row, or only a `WEEK_OFF` row (its credit is a Salary paid day off) | "The week-off of 6 Dec 2026 is already credited to payroll as a paid day off, so attendance can't be entered for it. To record work on it, send a correction request for the day." |
| recording units (§4.3) | "The shift of 4 Dec 2026 is already credited to payroll with its approved units, so units can't be recorded again. To change the count, send a correction request for the day." |
| approving or rejecting any request other than `OVERTIME`, `WEEK_OFF_WORK` and `CORRECTION`, single or bulk (§4.7) | "The shift of 5 Dec 2026 is already credited to payroll, so this request can't be decided any more: on a credited day only overtime, week-off work and correction requests can still be approved or rejected. To change anything else, send a correction request for the day." |

**What stays decidable:** a pending `OVERTIME` decision (approve, also with fewer minutes, or reject), a
pending `WEEK_OFF_WORK` decision (approve or reject) and, since step 2a-2, a pending `CORRECTION` (approve with
its `fingerprint`, or reject, §4.7). Overtime and week-off work pay only their own extra credit, or none, and
change no attendance fact. No other request can normally still be pending on a credited day (a day's first
credit needs every request that holds the day decided); migration `V79` checks that none is left over from
before step 1h-3 and stops if one is (none is expected: re-seed that database). Reads, check-ins, check-outs,
the forgotten check-out flag and leave decisions are not affected: they never reach a credited day. Since step
2a-2 a credited day is changed with a correction request (§4.8), which a second admin approves. The bulk
answers give the same message per item in `failures[].reason`, without the code.

**Settled assignments** (AP-1). Once the sweep has settled an assignment (§4.6, item 5) its pay is final: a
manual entry (single or one bulk item) and recording units for **any** of its days are refused with
`422 BUSINESS_RULE_VIOLATION` "This assignment's pay is settled, so attendance can't be entered or changed here
any more. A day already credited to payroll can still be corrected with a correction request." (a manual entry
checks it right after the 404, before every other rule; the text changed in step 2a-2). Since step 2a-2 (plan
§18 AS-14) a correction request still works on a settled assignment's credited days (§4.8): it never checks the
settlement. Days that were never credited stay closed. Nothing reopens a settled assignment: since 2 Jan 2027 a
vacancy whose end date has passed can't be extended (`docs/vacancy-api.md` §5.1 `PUT /{id}` item 6). A known and accepted race: an entry saved in the same instant as the settlement
still goes through, and its day is credited by its own background credit.

**`WEEK_OFF`** (AP-3): an unworked week-off that has a row. It is written by **rejecting a manual entry made on
one of the assignment's week-off days** (§4.7) and, since step 2a-2, by a correction (§4.8): a worked week-off
corrected to absent (AS-52), and the row a correction request creates for a credited Salary week-off that had
none (AS-53). It is never an absence: nothing toward the
auto-exit, and it doesn't count as attendance for the day-1 no-show check, the Salary week-off's wait for day 1
or an ended assignment's leaving day (§4.6). It pays like a week-off with no row: on a Salary vacancy a paid day
off (`SALARY_DAY`, with the row's id as `attendanceId`) made by the **next sweep, not at once**; nothing on other
vacancy types. While it isn't credited it can be entered again by hand, and it becomes `PRESENT`. Once
credited, it changes only through a correction request (§4.8).

**The settled mark** (AP-5) is the sweep's bookmark per assignment (not on any response): every employed day up
to it is credited in full or pays nothing. The close-out and the sweep resume after it; a manual entry on or
before it moves it back to the day before the entry, so the sweep walks that day again. Since step 2a-2 an
approved correction moves it back the same way.

### 2.5 The background jobs (since step 1h-4)

Plan `docs/payroll-redesign-plan.md` §18 AJ-13, AJ-15, AJ-18, AJ-20, AL-7; migration `V81`. Three timers run inside
the backend (a fourth since step 2d, the change-notice reminders: built and tested 26 Dec 2026 (V87, V88), on Azure
dev since 27 Dec 2026, revision 0000087), always at India time (IST), whatever the server's own zone. However many copies of the backend run,
only one copy runs each job each time. They have no endpoint and no response of their own: the screens see what
they did.

| Job | When | What it does | What the screens see |
|---|---|---|---|
| Forgotten check-outs | at 5 past every hour | flags every open day (checked in, never checked out) whose closing time has passed, and every open day of an ended assignment (§2.1) | the day's pre-filled check-out (`checkOutPrefilled: true`) and a pending `FORGOTTEN_CHECKOUT` request with no `requestedBy`, within about an hour of the closing time |
| Nightly | at 01:00; the timers at 02:00 to 06:00 only run again a night that failed or that no copy ran | in this order: **(1) silent leave approval** — every leave application still `PENDING` whose leave date is yesterday or earlier becomes `SILENTLY_APPROVED` (§4.5); **(2) billing-day approvals**, once a month on the first night on or after Billing day — every request still pending on a day before the 1st of the month becomes `SYSTEM_APPROVED`, except correction requests (since step 2a-2, §2.2); **(3) the payroll walk** — exactly what `POST /api/v1/admin/payroll/credits/sweep` does (§4.6): the close-out (absences, day-1 no-shows, auto-exits), the Salary week-offs, trial releases and forfeits, the credits the events left behind, settling, and (since step 2b; built and tested 26 Dec 2026, on Azure dev since 26 Dec 2026, revision 0000085) each Salary month's Fixed month-end adjustment at its last employed day (nothing in Calendar mode); **(4) the expiry** (since 2 Jan 2027, V102, plan §18 BC-5) — every published vacancy past its end date whose last check-out has closed and whose bookings the walk has settled becomes `EXPIRED`, and its bookings end with `VACANCY_ENDED` (a cancelled vacancy's, once its kept day is over, with `VACANCY_CANCELLED`); a vacancy that fails is tried again the next night; **(5) the Salary release** (since step 1i) — from billing day on, last month's Salary pay is released for every company whose month nobody has released yet, and any older month still holding Pending pay too (`docs/payroll-api.md` §6.4); **(6) the month-net re-check** (since step 2a-2, plan §18 AS-62) — every open `MONTH_NET_NEGATIVE` anomaly, and every worker-month that got a credit, or had one changed (a trial's release), in the last two days, is checked again: one anomaly per worker and payroll month while the worker's payable net for that month is below zero, resolved by itself once it is back at zero or more (`docs/payroll-api.md` §6.3). Every posting already checks the months it changed; this step puts right what two postings at the same moment left out of date. **(7) the late-notice arrears** (since step 2a-3, V85, plan §18 AT-5; on Azure dev since 26 Dec 2026) — a pass for every live late government notice payroll hasn't finished with posts the arrears of the credits already made for its dates (`docs/payroll-api.md` §6.14); it runs last, so a long run never delays the Salary release, and a day that fails is counted in its text and tried again the next night without failing this one. A step that fails doesn't stop the steps after it; the night then counts as failed, and the next timer runs it again | in the morning: the leave statuses, `SYSTEM_APPROVED` decisions, `SYSTEM_DERIVED` absence rows and the assignments they ended, the Salary week-offs paid, settled assignments, last month's Salary pay released (since step 1i), `MONTH_NET_NEGATIVE` anomalies raised or resolved (since step 2a-2), late-notice arrears posted (since step 2a-3) |
| Retries (the outbox) | every 15 minutes | sends again the background work that failed after a request was saved — a day's credit (§2.4), an ending's flags (§2.1), since step 2b a Salary month's month-end adjustment check after a correction or an EL draw — 15 to 30 minutes later, then less and less often: 8 tries over about 16 hours | `credited` turns `true` on a day whose credit had failed, once the cause is fixed (a missing Payroll Setting set, say) |
| Change-notice reminders (since step 2d, V87/V88; built and tested 26 Dec 2026 (V87, V88), on Azure dev since 27 Dec 2026, revision 0000087) | at 09:00 every day | emails a reminder to the owner of each company whose running vacancies a statutory change, Payroll Setting change or minimum wage touches, 3 days before the change starts (`docs/payroll-api.md` §6.15); none for a late government notice, a change saved inside those 3 days or a change withdrawn meanwhile; a missed day is caught up while the change is still ahead | nothing on the attendance screens: the payroll change-notices list (`GET /api/v1/admin/payroll/change-notices`) shows each `REMINDER` notice and the companies it went to |

Things to know:

- **"Retry now" is optional** (§4.6). Nobody has to press it every day: the nightly job runs the same walk. Keep
  the button for an admin who wants the result sooner, for example right after fixing a missing Payroll Setting.
  The nightly walk's `problems[]` and `waiting[]` aren't shown anywhere (each problem goes to the server log), so
  pressing it is also how to see those lists on screen.
- **A shift still going on at 01:00** (a night shift, 22:00–06:00 say) isn't walked by that night's run: an
  absence or a Salary week-off on that day, and the settling of an assignment that ended with it, come with the
  next night's run (§4.6, Step 1 and item 2). A worked day is still credited as soon as it is final (§2.4).
- **A missed night is caught up.** A later run picks up everything an earlier one would have done (leave up to
  yesterday, the requests of every earlier month, each assignment from its settled mark), so a night the backend
  was down loses nothing. A billing-day request that failed is tried again the next night (§2.2).
- **The jobs never close or release a payroll month.** *(Since step 1i the nightly job releases last month's
  Salary pay on billing day when nobody did, step (4) above; it still never fully closes a month.)* Two parts
  have a manual twin: the hourly flagging (the flag action, §4.2) and the payroll walk ("retry now", §4.6).
  Silent leave approval and the billing-day approvals can't be run by hand.
- A local backend runs the jobs too, at the same times; `JOBS_ENABLED=false` switches them all off on that copy
  (the tests and the `seed` profile do so; `HANDOVER.md` lists every timer setting). The change-notice reminders
  also need the change-notice switch on (`ATW_CHANGE_NOTICES_ENABLED`, on by default; off, no change notice is sent
  at all, `docs/payroll-api.md` §6.15).
- Before step 1h-4 none of this ran on its own: the close-out, the Salary week-offs, trial forfeits and settling
  waited for "retry now", a running assignment's forgotten check-out waited for the worker's next punch (or the
  flag action), leave was never silently approved, nothing wrote `SYSTEM_APPROVED`, and a failed background credit
  was retried only at a restart.

---

## 3. Shared response & request shapes

Defined once here; each endpoint in §4 just names which of these it uses and what is specifically
populated/left out for that particular call.

### 3.1 `AttendanceResponse` — full raw-fact row

Returned by check-in, check-out, and `GET /{id}` **only** — deliberately **not** shared with the report
row shape below (§3.4): two differently-shaped halves of this module were originally built concurrently
over the same table, and the split is kept rather than merged, per the code's own comment, "to avoid any
ambiguity."

```jsonc
// a late check-in (09:26 IST, grace 15 minutes) at a company whose late-arrival mode is MANUAL
{
  "id": "uuid", "vacancyApplicationId": "uuid", "attendanceDate": "2026-12-05",
  "status": "PRESENT",            // PRESENT | ON_LEAVE_PAID | ABSENT_EXCUSED | ABSENT_UNEXCUSED |
                                  // WEEK_OFF (since 1h-3)
  "entryMethod": "ONLINE_PUNCH",  // ONLINE_PUNCH | MANUAL | SYSTEM_DERIVED
  "checkInAt": "2026-12-05T03:56:00Z", "checkInLatitude": 19.07, "checkInLongitude": 72.87,
  "checkInMockLocation": false, "checkInDeviceId": "device-123",
  "checkInFaceVerified": true, "checkInFaceScore": 0.92,
  "checkOutMockLocation": false,  // the other checkOut* fields and overtimeMinutes are left out until check-out
  "checkOutPrefilled": false,     // since 1h-2: true = checkOutAt was pre-filled for a forgotten check-out (its limit, §2.1)
  "approvals": [                  // since 1h-2: the day's current decisions (§3.8), oldest request first; [] when none
    { "id": "uuid", "attendanceId": "uuid", "subject": "LATE_ARRIVAL", "status": "PENDING",
      "requestedAt": "2026-12-05T03:56:00Z", "overdue": false }
  ],
  "createdAt": "2026-12-05T03:56:00Z"
  // recordedByAdminId: only ever set on a MANUAL row — left out on an ONLINE_PUNCH row
}
```

GPS/mock-location/device-id/face fields are raw, **unvalidated** facts — never used to block anything (no
real geofencing exists yet). `unitsCompleted` is **not** on this DTO at all (see §3.4 for where it does
appear; its decision is a `UNITS` entry in `approvals`), and neither is `credited` (since step 1h-3 it is on the
report row only, §3.4; §7 item 17).

### 3.2 `AttendanceSettingResponse` / `UpdateAttendanceSettingRequest`

```jsonc
// AttendanceSettingResponse — the platform default for a company with no setting of its own
{
  "companyId": "uuid", "graceMinutes": 30,
  "lateArrivalApprovalMode": "AUTO", "overtimeApprovalMode": "MANUAL", "weekOffWorkApprovalMode": "AUTO",
  "normalDayApprovalMode": "AUTO",   // since 1h-2 (plan §18 AJ-12)
  "companyOverride": false           // false = every field above is the platform default; effectiveFrom is then left out
}
```

```jsonc
// UpdateAttendanceSettingRequest — request body of the PUT
{ "graceMinutes": 30, "lateArrivalApprovalMode": "MANUAL", "overtimeApprovalMode": "MANUAL",
  "weekOffWorkApprovalMode": "AUTO", "normalDayApprovalMode": "AUTO" }   // normalDayApprovalMode is optional
```

There is deliberately no `effectiveFrom` field on the request — a change always takes effect from tomorrow,
computed server-side (§4.1).

### 3.3 `ManualAttendanceResponse` — one day's full detail (after an action, or the day history)

Returned by manual entry, the forgotten-checkout flag and record units (§4.2, §4.3) — the day after the
action — and by the read-only `GET /{attendanceId}/history` (§4.2) for any day.

```jsonc
{
  "row": { /* AttendanceReportRowResponse, §3.4 — row.approvals = the day's current decisions */ },
  "recordedBy": { "id": "uuid", "name": "Priya Sharma", "userType": "ADMIN" },  // ActorRef; left out for an online punch or a system absence
  "approvalHistory": [ /* AttendanceApprovalResponse, §3.8: every decision ever made on the day, replaced and cancelled ones included, oldest request first */ ],
  "adjustments": [
    { "id": "uuid", "fieldName": "check_out_at", "oldValue": "2026-12-05T12:30:00Z",
      "newValue": "2026-12-05T11:45:00Z", "changedBy": { "id": "uuid", "name": "...", "userType": "ADMIN" },
      "createdAt": "2026-12-06T05:00:00Z" }   // reason: left out here; a correction's adjustments carry its reason (since step 2a-2)
  ]
}
```

`approvedBy` is gone since step 1h-2: who decided is on each decision (`decidedBy`). `ActorRef`
(`{id, name, userType}`) is this codebase's shared "who did this" shape; `userType` is one of `ADMIN` /
`SYSTEM` / `COMPANY` (this module produces `ADMIN`, and `SYSTEM` only for a `SYSTEM_APPROVED` decision — the
billing-day approvals, §2.2 — as `{"name": "System", "userType": "SYSTEM"}` with no `id`). An
admin whose name can't be found shows as `"Unknown admin"`. `recordedBy` is left out (never a `"System"`
placeholder) when nobody entered the day by hand. An `adjustments[]` entry is written when an approver moves
a forgotten check-out's time (§4.7; no `reason`) and, since step 2a-2, for each field an approved correction
changes (§4.8: `check_in_at`, `check_out_at`, `status`, `units_completed` or `overtime_minutes`, with the
approver as `changedBy` and the correction's reason as `reason`). Approve answers with the queue item, so read
them back with `GET /{attendanceId}/history`.

### 3.4 `AttendanceReportRowResponse` — one attendance row in a report, or embedded as `ManualAttendanceResponse.row`

```jsonc
{
  "id": "uuid", "vacancyApplicationId": "uuid", "workerId": "uuid",
  "workerCode": "W-10234", "workerName": "Asha Devi",
  "attendanceDate": "2026-12-05", "status": "PRESENT", "entryMethod": "MANUAL",
  "checkInAt": "2026-12-05T03:35:00Z", "checkOutAt": "2026-12-05T12:30:00Z",
  "checkOutPrefilled": false,
  "bulkEntry": false,
  "credited": false,                 // since 1h-3: true once payroll has credited the day (its attendance
                                     // is then locked, §2.4)
  "approvals": [                     // since 1h-2: the day's current decisions (§3.8)
    { "id": "uuid", "attendanceId": "uuid", "subject": "MANUAL_ENTRY", "status": "PENDING",
      "requestedBy": { "id": "uuid", "name": "Priya Sharma", "userType": "ADMIN" },
      "requestedAt": "2026-12-05T13:10:00Z",
      "enteredCheckInAt": "2026-12-05T03:35:00Z", "enteredCheckOutAt": "2026-12-05T12:30:00Z",
      "overdue": false }
  ]
  // overtimeMinutes and unitsCompleted (PIECE_RATE only) are left out when empty
}
```

`workerCode`/`workerName` fall back to the literal string `"Unknown worker"` (never an error) if the
worker record can no longer be resolved. `approvalStatus`, `approvalReason` and `unitsApprovalStatus` were
removed in step 1h-2 — read `approvals` instead (a units decision is the entry with `subject: "UNITS"`). See §6
for exactly how this one DTO is (and is not) shared across endpoints.

**`credited`** (since step 1h-3, always present): whether payroll has already credited the day. A credited day's
attendance is locked: it can't be entered again or have its units recorded, and only its overtime or week-off
work can still be decided; any other change goes through a correction request for the day (since step 2a-2,
§4.8; §2.4). Show a lock icon, disable the entry and units actions, and offer a correction instead. It is
worked out when the answer is built, so the answer of
the request that itself makes the day final still says `false` (the credit lands moments later). `status` can be
`WEEK_OFF` since step 1h-3 (§2.4).

### 3.5 Manual-entry / units request bodies

```jsonc
// RecordManualAttendanceRequest — body of POST /manual-entry
{ "vacancyApplicationId": "uuid", "attendanceDate": "2026-12-04", "checkInAt": "2026-12-04T03:30:00Z", "checkOutAt": "2026-12-04T12:30:00Z" }

// BulkRecordManualAttendanceRequest — body of POST /manual-entry/bulk; one shared date/time applied to every id (1 to 200 ids; a repeated id is entered once)
{ "vacancyApplicationIds": ["uuid", "uuid"], "attendanceDate": "2026-12-04", "checkInAt": "2026-12-04T03:30:00Z", "checkOutAt": "2026-12-04T12:30:00Z" }

// RecordUnitsCompletedRequest — body of POST /{attendanceId}/units; zero or more, at most 8 digits before the decimal point and 2 after it (a trailing zero counts: 12.340 is refused, send 12.34)
{ "unitsCompleted": 42.50 }
```

The approvals-queue bodies (`ApproveAttendanceRequest`, `RejectAttendanceRequest`,
`BulkApproveAttendanceRequest`) are in §3.8, and the correction bodies (since step 2a-2) in §3.9.

### 3.6 Leave & EL-balance shapes

```jsonc
// ApplyLeaveRequest — body of POST /leave-applications
{ "vacancyApplicationId": "uuid", "leaveDate": "2026-12-20" }

// DecideLeaveRequest — body of POST /leave-applications/{id}/decide; always send approved, true or false
// (left out → 400 MALFORMED_REQUEST, §4.5)
{ "approved": true }

// LeaveApplicationResponse
{
  "id": "uuid", "vacancyApplicationId": "uuid", "workerId": "uuid",
  "workerCode": "W-10234", "workerName": "Asha Devi",
  "leaveDate": "2026-12-20", "appliedAt": "2026-12-05T10:00:00Z",
  "status": "PENDING",            // PENDING | APPROVED | REJECTED | SILENTLY_APPROVED (nobody answered:
                                  // set at 01:00 after the leave date, since 1h-4, §4.5)
  // decidedBy, decidedAt: left out while PENDING and on SILENTLY_APPROVED (nobody decided it; the API omits null fields)
  "elApplied": false
}

// AdjustElBalanceRequest — body of PUT /leave-applications/el-balance
{ "workerId": "uuid", "companyId": "uuid", "elDaysAccrued": 12.00 }

// WorkerElBalanceResponse
{ "workerId": "uuid", "companyId": "uuid", "elDaysAccrued": 12.00, "elDaysUsed": 3.00, "elDaysAvailable": 9.00 }
```

### 3.7 `BulkActionResult` / `PageResponse<T>`

```jsonc
// BulkActionResult — returned 200 OK regardless of how many items failed (bulk manual entry and bulk approve)
{ "successCount": 4, "failures": [ { "id": "uuid", "reason": "checkOutAt cannot be before checkInAt." } ] }

// PageResponse<T> — standard paginated envelope used by every paginated list endpoint in this module
{ "content": [ /* T[] */ ], "page": 0, "size": 20, "totalElements": 57, "totalPages": 3, "first": true, "last": false }
```

Paging parameters on every paginated endpoint: `page` (from 0), `size` (default 100, at most 500) and `sort`
(`property,asc` or `property,desc`, repeatable).

### 3.8 The approvals shapes (since step 1h-2)

**`AttendanceApprovalResponse`** — one decision. Used in `approvals` (every day shape), in
`ManualAttendanceResponse.approvalHistory` and as `approval` in a queue item:

```jsonc
// overtime recorded at check-out (a punch asked, so requestedBy is left out), approved for fewer minutes
{
  "id": "uuid",                            // the {approvalId} of approve/reject
  "attendanceId": "uuid",
  "subject": "OVERTIME",                   // §2.2
  "status": "APPROVED",                    // §2.2
  "requestedAt": "2026-12-05T14:30:00Z",
  "requestedMinutes": 120,
  "approvedMinutes": 90,
  "decidedBy": { "id": "uuid", "name": "Priya Sharma", "userType": "ADMIN" },
  "decidedAt": "2026-12-06T04:40:00Z",
  "overdue": false
}
```

| Field | Present |
|---|---|
| `id`, `attendanceId`, `subject`, `status`, `requestedAt`, `overdue` | always (`overdue` is `true` only on a `PENDING` decision requested 24 hours ago or more) |
| `requestedBy` | the admin who asked: entered the day or the units, flagged the forgotten check-out, or (since step 2a-2) submitted the correction. Left out when the worker's punch or the system asked |
| `requestedMinutes` / `approvedMinutes` | `OVERTIME` only: the minutes recorded / the minutes allowed, once approved (any approved status; `SELF_APPROVED` and `SYSTEM_APPROVED` allow them all) |
| `requestedUnits` / `approvedUnits` | `UNITS` only: the units recorded / the units allowed, once approved (any approved status; `SELF_APPROVED` and `SYSTEM_APPROVED` allow them all) |
| `enteredCheckInAt` / `enteredCheckOutAt` | `MANUAL_ENTRY` only: the check-in the entry gave the day, and the check-out it left the day with (its own, or the one already on file), if any. Kept after a rejection clears them from the day |
| `decidedBy` | who decided: the approver or rejecter; the maker for `SELF_APPROVED`; `"System"` (`userType: SYSTEM`, no `id`: detect it with `decidedBy.userType === "SYSTEM"`) for `SYSTEM_APPROVED`, the billing-day approvals (§2.2). Left out while pending and on a cancelled decision |
| `decidedAt` | once decided or cancelled |
| `rejectReason` | `REJECTED` only |
| `supersededAt` | when it stopped being current: a newer request of the same subject replaced it, or it no longer applied (§2.2, "Current and history"); left out for a current decision |

**`AttendanceApprovalQueueItemResponse`** — one row of the queue: the decision plus the day it is about (also
the answer of approve and reject, showing the day after the change):

```jsonc
{
  "approval": { /* AttendanceApprovalResponse */ },
  "vacancyApplicationId": "uuid", "vacancyId": "uuid", "companyId": "uuid", "workerId": "uuid",
  "workerCode": "W-10234", "workerName": "Asha Devi",   // "Unknown worker" when the worker can't be found
  "attendanceDate": "2026-12-05",
  "attendanceStatus": "PRESENT",      // the day's status NOW (a rejected manual entry shows ABSENT_EXCUSED /
                                      // ABSENT_UNEXCUSED, or WEEK_OFF on a week-off date)
  "entryMethod": "ONLINE_PUNCH",
  "checkInAt": "2026-12-05T03:28:00Z",
  "checkOutAt": "2026-12-05T14:30:00Z",
  "checkOutPrefilled": false,         // true = checkOutAt was pre-filled for a forgotten check-out (its limit, §2.1)
  "overtimeMinutes": 120,             // the overtime recorded for the day; unitsCompleted (PIECE_RATE) likewise; left out when empty
  "correction": { /* below */ }       // New in step 2a-2: CORRECTION only, left out for every other subject
}
```

**`correction`** (`CorrectionRequestResponse`) — **New in step 2a-2.** Only on a `CORRECTION` item, left out for
every other subject: what the maker asked for and why, the day as it was, the amounts of the preview the maker
reviewed and, once approved, what payroll posted (plan §18 AS-44, AS-58). The item's own day fields
(`attendanceStatus`, `checkInAt`, ...) show the day as it stands now: the prior facts while the request waits,
the corrected ones once it is approved.

```jsonc
// 1 Dec 2026's check-out corrected from 17:00 to 18:00 (a Daily vacancy that pays overtime, Manual overtime
// mode), approved by a checker
"correction": {
  "reason": "The worker stayed until 18:00 to finish the order.",
  "corrected": {                       // the facts asked for; status is left out (worked out at the approval)
    "checkInAt": "2026-12-01T03:30:00Z", "checkOutAt": "2026-12-01T12:30:00Z",
    "overtimeMinutes": 0,              // Manual mode: the approved minutes asked for (0: none)
    "absent": false
  },
  "prior": {                           // the day before the correction, kept at the submit
    "status": "PRESENT", "checkInAt": "2026-12-01T03:30:00Z", "checkOutAt": "2026-12-01T11:30:00Z",
    "overtimeMinutes": 0, "absent": false
  },
  "previewGrossChange": 88.888889,     // the maker's preview (6 decimals; either sign)
  "previewNetChange": 88.888889,
  "previewFingerprint": "7c4a8d09ca37...",   // 64 lower-case hex characters, shortened here
  "dayAgeDays": 24,                    // whole days from the date to today (India time)
  "posted": {                          // left out while it waits, and for a rejected, cancelled or replaced one
    "payrollCorrectionId": "uuid", "attendanceApprovalId": "b5555555-...", "postedAt": "2026-12-25T06:10:00Z",
    "selfApproved": false,
    "changeSummary": "Check-out 17:00 → 18:00",
    "credits": [
      { "creditId": "uuid", "correctsCreditId": "uuid", "correctedCreditType": "DAY", "payrollMonth": "2026-12",
        "status": "RELEASED", "releaseKind": "AT_ONCE", "grossChange": 88.888889, "netChange": 88.888889,
        "toRecover": false }
    ],
    "grossChange": 88.888889, "netChange": 88.888889
  }
}
```

| Field | Meaning |
|---|---|
| `reason` | why the maker asked for the correction (trimmed, 1 to 500 characters) |
| `corrected` | the facts asked for: `checkInAt` / `checkOutAt` (left out when `absent`), `units` (Piece Rate only; left out when the day's approved units are kept), `overtimeMinutes` (Manual overtime mode: the approved minutes asked for, 0 for none; left out in Auto mode, where the times decide them), `absent`. `status` is left out: it is worked out at the approval (an absence is excused when leave covers the day) |
| `prior` | the day before the correction, kept at the submit: `status`, `checkInAt` / `checkOutAt` (left out for an absence or an unworked week-off), `units` (Piece Rate: the units the day paid), `overtimeMinutes` (the minutes the day paid, 0 for none; left out for a day not worked or a vacancy without overtime), `absent` |
| `previewGrossChange` / `previewNetChange` | the change in gross and net pay the maker's preview showed (6 decimals; either sign) |
| `previewFingerprint` | the fingerprint of the maker's preview. **Don't approve with it:** the checker approves with the `fingerprint` of their own fresh preview (`GET .../approvals/{approvalId}/correction-preview`, §4.8) |
| `dayAgeDays` | how old the corrected day is: whole days from its date to today (India time) |
| `posted` | once approved (`APPROVED` or `SELF_APPROVED`): what payroll posted — `payrollCorrectionId` (payroll's audit record of the approval), `attendanceApprovalId`, `postedAt`, `selfApproved`, `changeSummary` (what changed, as the pay slip shows it, e.g. "Check-out 17:00 → 18:00; overtime 0 → 60 min"), `credits[]` (oldest payroll month first; empty when no pay changed) and their total `grossChange` / `netChange`. Left out while the request waits, and for a rejected, cancelled or replaced one |
| `posted.credits[]` | one `CORRECTION` credit each: `creditId`, `correctsCreditId` (the day's credit it corrects), `correctedCreditType` (`DAY`, `SALARY_DAY`, `OVERTIME`, ...), `payrollMonth` (`yyyy-MM`), `status` (`HELD`, `PENDING`, `RELEASED` or `FORFEITED`), `releaseKind` (`AT_ONCE`, `MONTH_RELEASE` or `EXIT`; left out until released), `grossChange`, `netChange`, `toRecover` (`true` for a `RELEASED` credit whose net change is below zero: pay already released that is owed back; show it as "to recover", never as paid, AS-10) |

**`AttendanceApprovalSummaryResponse`** — the counts for the badge and the queue's tabs. Every subject is
listed (8 since step 2a-2), always in this order, with zeros when nothing waits:

```jsonc
{
  "pending": 7, "overdue": 2,
  "bySubject": [
    { "subject": "MANUAL_ENTRY", "pending": 2, "overdue": 1 },
    { "subject": "FORGOTTEN_CHECKOUT", "pending": 1, "overdue": 1 },
    { "subject": "LATE_ARRIVAL", "pending": 0, "overdue": 0 },
    { "subject": "NORMAL_DAY", "pending": 0, "overdue": 0 },
    { "subject": "OVERTIME", "pending": 3, "overdue": 0 },
    { "subject": "WEEK_OFF_WORK", "pending": 0, "overdue": 0 },
    { "subject": "UNITS", "pending": 1, "overdue": 0 },
    { "subject": "CORRECTION", "pending": 0, "overdue": 0 }   // since step 2a-2
  ]
}
```

**Request bodies:**

```jsonc
// ApproveAttendanceRequest — OPTIONAL body of POST /approvals/{approvalId}/approve; each field fits one subject only
{ "approvedMinutes": 90 }                         // OVERTIME: 1 up to requestedMinutes (left out: all of them)
{ "approvedUnits": 38.5 }                         // UNITS: 0 up to requestedUnits, at most 2 decimals, a trailing zero counting as one (left out: all of them)
{ "checkOutAt": "2026-12-05T11:45:00Z" }          // FORGOTTEN_CHECKOUT: between the check-in and the day's limit (left out: the pre-filled time)
{ "fingerprint": "7c4a8d09ca37..." }              // CORRECTION, required (since step 2a-2): the fingerprint of your own fresh preview, 64 lower-case hex characters (§4.8); no other field applies

// RejectAttendanceRequest — body of POST /approvals/{approvalId}/reject
{ "reason": "The worker was on leave that day." } // required, 1 to 500 characters after trimming

// BulkApproveAttendanceRequest — body of POST /approvals/bulk-approve
{ "approvalIds": ["uuid", "uuid"] }               // 1 to 200 ids
```

### 3.9 The correction shapes (since step 2a-2)

**New in step 2a-2** (plan `docs/payroll-redesign-plan.md` §18 AS-44, AS-45, AS-50, AS-55, AS-56): the bodies of
the maker's preview and submit, and the preview both the maker and the checker get (§4.8).

```jsonc
// PreviewAttendanceCorrectionRequest — body of POST /assignments/{assignmentId}/days/{date}/corrections/preview
// a worked day: both times (Manual overtime mode, so overtimeMinutes is the approved minutes; left out = 0)
{ "checkInAt": "2026-12-01T03:30:00Z", "checkOutAt": "2026-12-01T12:30:00Z", "overtimeMinutes": 0,
  "reason": "The worker stayed until 18:00 to finish the order." }

// a Piece Rate day's units: a worked day still sends both times (the ones on file, to keep them)
{ "checkInAt": "2026-12-02T03:30:00Z", "checkOutAt": "2026-12-02T12:30:00Z", "unitsCompleted": 44,
  "reason": "The tally sheet shows 44 units, not 40." }

// a day not worked: no times, units or minutes
{ "absent": true, "reason": "The day was entered by mistake: the worker didn't come." }

// SubmitAttendanceCorrectionRequest — body of POST /assignments/{assignmentId}/days/{date}/corrections:
// the same fields, plus the fingerprint of the preview you reviewed
{ "checkInAt": "2026-12-01T03:30:00Z", "checkOutAt": "2026-12-01T12:30:00Z", "overtimeMinutes": 0,
  "reason": "The worker stayed until 18:00 to finish the order.",
  "fingerprint": "7c4a8d09ca37..." }            // 64 lower-case hex characters, shortened here
```

| Field | Type | Rules |
|---|---|---|
| `checkInAt` / `checkOutAt` | ISO instant | a worked day needs both, the check-out after the check-in; left out when `absent`. A time sent in the same minute as the one on file is that time, kept to the second (the app shows times to the minute). A face-verified time can't change: send it as the app shows it to keep it (AS-46) |
| `unitsCompleted` | number | `PIECE_RATE` only; 0 or more, at most 8 digits before the decimal point and 2 after it, a trailing zero counting (`38.500` is refused: send `38.5`). Left out: the day's approved units are kept. A day with no approved units to keep (it was corrected to absent) must send them |
| `overtimeMinutes` | integer | Manual overtime mode only: the approved overtime minutes of the corrected day; left out means 0. Above 0 they need a vacancy that pays overtime, at most the time from the shift end to the check-out, and at least the vacancy's "starts after" minimum (AS-50). In Auto mode leave it out: the times decide the overtime |
| `absent` | boolean | `true`: the day was not worked. It becomes an absence (`ABSENT_EXCUSED` when a leave application that isn't rejected covers it, else `ABSENT_UNEXCUSED`), or `WEEK_OFF` on one of the assignment's week-off days. Send no times, units or minutes with it. Left out: `false` |
| `reason` | string | required, 1 to 500 characters. Over HTTP the 500 are counted as sent, spaces included (`fieldErrors`); the service then trims the spaces at either end and keeps the trimmed text. The request, the day's history and the pay slip keep it |
| `fingerprint` | string | submit only, required: the preview's `fingerprint`, 64 lower-case hexadecimal characters (`^[0-9a-f]{64}$`) |

**`AttendanceCorrectionPreviewResponse`** — the answer of both previews: the maker's
`POST .../corrections/preview` and the checker's `GET /approvals/{approvalId}/correction-preview`. Money is kept
to 6 decimals, as payroll stores it, and is signed: a negative change takes money back.

```jsonc
{
  "assignmentId": "a1111111-...",
  "date": "2026-12-01",
  "dayAgeDays": 24,
  "prior":     { "status": "PRESENT", "checkInAt": "2026-12-01T03:30:00Z", "checkOutAt": "2026-12-01T11:30:00Z",
                 "overtimeMinutes": 0, "absent": false },
  "corrected": { "status": "PRESENT", "checkInAt": "2026-12-01T03:30:00Z", "checkOutAt": "2026-12-01T12:30:00Z",
                 "overtimeMinutes": 0, "absent": false },
  "corrections": [
    { "originalCreditId": "uuid", "creditType": "DAY", "payrollMonth": "2026-12",
      "status": "RELEASED", "releaseKind": "AT_ONCE",
      "grossChange": 88.888889, "workerStatutoryChange": 0.000000, "companyStatutoryChange": 0.000000,
      "fundChange": 0.000000, "minWageTopUpChange": 0.000000, "netChange": 88.888889,
      "earnings": [ { "payComponentId": "uuid", "extraPayPart": false, "amount": 88.888889 } ],
      "statutory": [],               // no statutory row changes on this day
      "warnings": [] }
  ],
  "newCreditTypes": [],
  "notCorrected": [],
  "grossChange": 88.888889,
  "netChange": 88.888889,
  "fingerprint": "7c4a8d09ca37...",  // 64 lower-case hex characters, shortened here
  "paidInMonths": ["2026-12"],
  "selfApproval": { "willSelfApprove": false,
                    "waitsBecause": "Another admin with the approve permission will review it." }
  // balanceImpact: left out here, because this correction raises pay (since wallet slice 3)
}

// balanceImpact of a correction that takes back ₹1,000.00 of released pay (since wallet slice 3)
"balanceImpact": {
  "availableNow": 850.50,
  "change": -1000.00,
  "availableAfter": -149.50,
  "blocked": true,
  "message": "This correction takes back ₹1,000.00 of pay the worker already has, and their available balance is ₹850.50, so it would go to −₹149.50. It can't be approved until the worker's available balance covers it (for example after more pay is released, or an open withdrawal is cancelled or rejected)."
}
```

| Field | Meaning |
|---|---|
| `assignmentId`, `date` | the assignment (vacancy application) and the attendance date |
| `dayAgeDays` | how old the day is: whole days from its date to today (India time). There is no age limit (AS-19) |
| `prior` | the day as it is now: `status` (`PRESENT`, `ABSENT_EXCUSED`, `ABSENT_UNEXCUSED` or `WEEK_OFF`), `checkInAt` / `checkOutAt` (left out for a day not worked), `units` (Piece Rate only: the units the day pays), `overtimeMinutes` (the minutes the day pays, 0 for none; left out for a day not worked or a vacancy without overtime), `absent` (whether the day is an absence) |
| `corrected` | the day once corrected, in the same terms, with its `status` worked out (an absence is excused when leave covers the day; a week-off date becomes `WEEK_OFF`); `absent` says whether it becomes a day not worked |
| `corrections[]` | one per credit of the day whose amounts change (empty when no pay changes): the `CORRECTION` credit approving would post — `originalCreditId`; `creditType` (the corrected credit's type: `DAY`, `SALARY_DAY`, `OVERTIME` or `WEEK_OFF_WORK`); `payrollMonth` (the credit's own month while it isn't released, else the first later month that isn't, AS-6); `status` (`HELD`, `PENDING` or `RELEASED`: how it starts, AS-7); `releaseKind` (`AT_ONCE` or `EXIT` when `RELEASED`, left out otherwise); `grossChange`, `workerStatutoryChange`, `companyStatutoryChange`, `fundChange`, `minWageTopUpChange` and `netChange` (= gross change − worker statutory change − fund change); `earnings[]` (`{payComponentId, extraPayPart, amount}`: one per component that changes, never 0); `statutory[]` (`{statutoryComponentId, paidBy, baseChange, amountChange, notDeducted}`: one per row that changes; `notDeducted` is the part of an increase the row's monthly wage ceiling cut, never collected later, AS-20, AS-26); `warnings[]` (in words: a ceiling cut, say) |
| `newCreditTypes[]` | credit types the corrected day needs that it has no credit of yet (for example `OVERTIME`). The correction doesn't make them: normal crediting does after the approval, so they **aren't in the amounts** (AS-33). A correction with any is never self-approved (§2.3) |
| `notCorrected[]` | why a credit of the day is left as it is, in words: a day forfeited by a failed unpaid trial — "The day credit of 01-Dec-2026 was forfeited (the unpaid trial wasn't passed), so it isn't corrected." Its attendance still changes (AS-15, AS-54) |
| `grossChange` / `netChange` | the totals of `corrections[]` |
| `fingerprint` | what would be posted, 64 lower-case hexadecimal characters: the maker submits with it, the checker approves with the one from their own preview. When the amounts change in between, that call answers `409 CONFLICT` (§1) |
| `paidInMonths[]` | the payroll months the corrections are paid in (`yyyy-MM`), earliest first; empty when no pay changes |
| `selfApproval` | `willSelfApprove`: whether submitting approves it at once (§2.3). `waitsBecause`: why it waits, in words (§2.3); left out when it self-approves, and on a checker's preview, where `willSelfApprove` is `false` (the checker approves it) |
| `balanceImpact` | since wallet slice 3: what posting the correction does to the money the worker can withdraw (their wallet's Available, `docs/wallet-api.md` §9). **Left out** when the correction doesn't lower Available (it changes no released pay, or raises it). Otherwise `availableNow` (can already be below zero), `change` (= `availableAfter` − `availableNow`, below zero), `availableAfter` — rupees with 2 decimals, each payroll month rounded like the pay slip, so `change` can differ from `netChange` — `blocked` (`true`: posting it would be refused with 422 `CORRECTION_MAKES_BALANCE_NEGATIVE`) and `message` (in words: show it as sent). The preview never refuses, and it reads the balance without a lock, so the answer at posting time can differ. Not part of the `fingerprint`: a change in the balance alone never makes a `409` |

---

## 4. Endpoints

Sections follow the controllers. The approvals queue is **§4.7** — numbered last so existing links to §4.6 (the
sweep) keep working — and the correction requests (since step 2a-2) are **§4.8**, after it, for the same reason.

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

**Response:** `ApiResponse<AttendanceResponse>` (§3.1), `entryMethod: "ONLINE_PUNCH"`, `status: "PRESENT"`,
`approvals` = the decisions this check-in opened. **Status: 200 OK.**

Business rules (checked in this exact order, step 1h-2; rule 7 is new in the AO follow-up):
1. `vacancyApplicationId` must resolve to a currently **ACTIVE** assignment (accepted, not yet ended).
2. The assignment's open days (checked in, never checked out) are locked. One still **before** its closing time
   (§2.1) refuses the check-in: "Still checked in for the shift of 5 Dec 2026: check out first (check-out is taken
   until 22:00 on 5 Dec 2026)." One **past** it is flagged as a forgotten check-out (§2.1) and the check-in
   goes on.
3. The shift the check-in belongs to: the one whose check-in window holds it (§2.1). Outside every window →
   `422 CHECK_IN_CLOSED`, nothing saved.
4. That date must be one of the assignment's working days — from its day 1 (§2.1) to the vacancy's end date:
   "The shift of 5 Dec 2026 is outside this assignment's working days (1 Dec 2026 to 31 Dec 2026)." (such a day
   would never be paid). When the date is before day 1 only because the worker was accepted after that shift,
   the message says so: "The shift of 1 Dec 2026 is outside this assignment's working days (2 Dec 2026 to 31 Dec
   2027): the worker was accepted at 20:00 on 1 Dec 2026, too late for that shift." A worker accepted after the
   vacancy's last shift has no working days at all: "This assignment has no working days: the worker was
   accepted at 19:00 on 4 Dec 2026, too late for the vacancy's last shift (4 Dec 2026)."
5. No attendance row may already exist for that date.
6. The photo must 1:1-match the assigned worker — checked after every rule above, so a request refused above
   never costs a face-auth call.
7. The assignment is read once more after the face check (plan §18 AO-Q3). If it ended during the face call,
   the check-in is refused with rule 1's message and nothing is saved: the ending has already flagged the open
   days it saw, so a day opened now would never be flagged.

**Decisions opened** (§2.2, all without a `requestedBy`; the company modes in force on the attendance date):
`LATE_ARRIVAL` when the check-in is after the shift start plus the grace and the late-arrival mode is `MANUAL`;
otherwise `NORMAL_DAY` when the normal-day mode is `MANUAL`. And `WEEK_OFF_WORK` on one of the vacancy's
week-off days when the week-off mode is `MANUAL` — next to the other one (before step 1h-2 a single
`approvalReason` column held one reason, so a late arrival hid the week-off work).

| Code | HTTP | Why |
|---|---|---|
| `RESOURCE_NOT_FOUND` | 404 | Unknown `vacancyApplicationId`. |
| `CHECK_IN_CLOSED` | 422 | Outside every shift's check-in window (§2.1), e.g. "Check-in is closed now: a shift's check-in opens 2 hours before it starts and closes when it ends. The next check-in opens at 07:00 on 6 Dec 2026." Nothing is saved. |
| `BUSINESS_RULE_VIOLATION` | 422 | Assignment not currently active ("This assignment is not currently active (already ended, or never accepted)." — also when it ended during the face check, rule 7); still checked in for a shift whose check-out is still taken; the shift's date is outside the assignment's working days, or the assignment has none (rule 4); an attendance row for that date already exists; face verification did not match ("Face verification failed - the photo does not match the assigned worker."; the face-auth service may itself reject the photo for quality/liveness — surfaced identically). |
| `VALIDATION_ERROR` | 400 | Uploaded file unreadable (an `IOException` while reading its bytes); `latitude`/`longitude` sent as a non-number. |
| `CONFLICT` | 409 | Rare race: two concurrent check-ins for the same assignment/date both pass every check above before either commits — the database's `UNIQUE(vacancy_application_id, attendance_date)` constraint rejects the loser. |
| `PAYROLL_RATE_NOT_CONFIGURED` | 500 | No `EARLIEST_CHECK_IN_HOURS` / `FORGOTTEN_CHECKOUT_CUTOFF_HOURS` value in force on a date the rules read (the shift's date, and the next date for the closing time, §2.1). Both are seeded from 01-Jan-2026 (`V78`), so this only happens if the Payroll Settings data is broken. |
| `INTERNAL_ERROR` | 500 | **Gap, not by design:** omitting the required `file` part entirely has no dedicated handler anywhere in this codebase — see §7. |

#### POST `/{vacancyApplicationId}/check-out`

**Permission:** `attendance.record`

Same multipart shape as check-in (above) — no attendance id or date is supplied; the open day for this
assignment is resolved automatically (this also handles a midnight-crossing shift, since its `attendanceDate`
was fixed at check-in time).

**Response:** `ApiResponse<AttendanceResponse>` — same DTO, now with every `checkOut*` field populated,
`overtimeMinutes` possibly set and `approvals` holding a new `OVERTIME` decision when one was opened.
**Status: 200 OK.**

Business rules (in this order, step 1h-2; rule 3 is new in the AO follow-up, rule 2's flagged day in step 1h-4):
1. `vacancyApplicationId` must exist (404). The assignment's open days (checked in, never checked out) are
   locked first, and the assignment is read after the lock, so an ending saved before the check-out is always
   seen.
2. An open check-in must exist on the assignment. When nothing is open, the assignment hasn't ended, and its
   **latest day was flagged as a forgotten check-out** (by the hourly job, say) whose `FORGOTTEN_CHECKOUT`
   request is still `PENDING`, and that day's closing time has passed → **`422 CHECK_OUT_CLOSED`**, the same
   answer the check-out got before the flag
   (since step 1h-4): "Check-out for the shift of 1 Dec 2026 closed at 22:00 on 1 Dec 2026. The day is flagged as
   a forgotten check-out with the check-out at the shift end (18:00 on 1 Dec 2026); an approver may move it
   earlier." Nothing new is saved. Otherwise (the flag was already decided, the latest day isn't flagged, or an
   admin flagged it before its closing time and that time hasn't come yet) →
   `422 BUSINESS_RULE_VIOLATION` "No open check-in to check out of on this assignment." On an ended assignment
   the message adds when it ended: "No open check-in to check out of on this assignment (it ended at 14:00 on 1
   Dec 2026)."
3. **An ended assignment takes no check-out** (plan §18 AO-Q3; before, a worker whose assignment had just ended
   could still check out). Every open day is flagged as a forgotten check-out at its limit (§2.1) →
   **`422 CHECK_OUT_CLOSED` — and the flags are saved anyway**. The message names the ending and the latest open
   day: "This assignment ended at 14:00 on 1 Dec 2026, so it takes no more check-outs. The shift of 1 Dec 2026
   is flagged as a forgotten check-out with the check-out at 14:00 on 1 Dec 2026; an approver may move it
   earlier." After an extension clash the check-out is the shift end ("This assignment ended at 11:00 on 1 Dec
   2026, ... with the check-out at 18:00 on 1 Dec 2026; ..."). No face check is made. If the ending is saved
   while the face is being checked, the check-out is recorded, and the ending then finds the day closed.
4. **The closing time** (§2.1): every open day at or past its closing time is flagged as a forgotten check-out.
   When no open day still takes its check-out → **`422 CHECK_OUT_CLOSED` — and the flag is saved anyway**:
   refresh the day, its `FORGOTTEN_CHECKOUT` decision is in the queue (§4.7). The closing time is checked before
   the face (it needs no outside call).
5. The photo must 1:1-match the assigned worker (a refused check-out saves nothing).
6. **Overtime** — the four exact outcomes:
   1. Checked out before/at the scheduled shift end, or within the grace window after it → no overtime.
   2. Beyond grace, but overtime isn't allowed for this vacancy, or the vacancy has no locked pay terms on
      the attendance date, or Overtime Pay's "starts after" hours aren't reached → still no overtime.
   3. Beyond grace **and** overtime allowed **and** minutes past the shift end ≥ the larger of grace + 1 and
      Overtime Pay's "starts after" hours × 60 → `overtimeMinutes` = the **full** minutes past the shift end (not
      just the threshold). Since payroll redesign step 1e the hours come from the vacancy's pay terms in force
      on the attendance date (locked at publish, `docs/payroll-api.md` §6.12), no longer from a vacancy column.
   4. Recorded overtime opens an `OVERTIME` decision (no `requestedBy`) when the company's overtime mode is
      `MANUAL` — the default since step 1h-2 (AJ-11) — **always**, whatever else the day waits for (before step
      1h-2 an approved late arrival let that day's overtime through without approval, the 22 Dec bug, AL-2).
      In `AUTO` mode no decision is opened and payroll pays the recorded minutes.

`status` never flips away from `PRESENT` at check-out — there is no "left early = absent" concept anywhere
in this module.

**Payroll** (since step 1h-3, §2.4): once nothing that holds the whole day waits for a decision (a late arrival,
a normal day, and on Piece Rate the units), payroll credits the day in the background moments after the
check-out; from then on the day's attendance is locked (a manual entry or units for it are refused with
`422 DAY_CREDITED`; since step 2a-2 a change goes through a correction request, §4.8). A pending `OVERTIME` or
`WEEK_OFF_WORK` decision doesn't hold the day back: its extra
credit follows when it is approved. A check-out refused with `CHECK_OUT_CLOSED` credits nothing: the day waits
for its `FORGOTTEN_CHECKOUT` decision.

| Code | HTTP | Why |
|---|---|---|
| `RESOURCE_NOT_FOUND` | 404 | Unknown `vacancyApplicationId`. |
| `CHECK_OUT_CLOSED` | 422 | The open day's closing time has passed (rule 4), e.g. "Check-out for the shift of 5 Dec 2026 closed at 22:00 on 5 Dec 2026. The day is flagged as a forgotten check-out with the check-out at the shift end (18:00 on 5 Dec 2026); an approver may move it earlier." Or the assignment has ended (rule 3): "This assignment ended at 14:00 on 1 Dec 2026, so it takes no more check-outs. The shift of 1 Dec 2026 is flagged as a forgotten check-out with the check-out at 14:00 on 1 Dec 2026; an approver may move it earlier." **The flag is saved** even though the request failed. Since step 1h-4 also when nothing is open but the assignment's latest day is already flagged and its `FORGOTTEN_CHECKOUT` request is still pending (rule 2): the same message as for rule 4, about that day; the flag is already there, so nothing new is saved. |
| `BUSINESS_RULE_VIOLATION` | 422 | No open check-in to complete on this assignment (rule 2): on a running assignment whose latest day has no pending forgotten check-out flag, "No open check-in to check out of on this assignment."; on an ended assignment, flagged or not, "No open check-in to check out of on this assignment (it ended at 14:00 on 1 Dec 2026)."; face verification did not match. |
| `VALIDATION_ERROR` | 400 | Unreadable file; non-numeric latitude/longitude. |
| `CONFLICT` | 409 | Theoretically possible `@Version` optimistic-lock conflict, though the row lock used to find the open day is the primary concurrency guard here. |
| `INTERNAL_ERROR` | 500 | Same missing-`file`-part gap as check-in — see §7. (A missing `FORGOTTEN_CHECKOUT_CUTOFF_HOURS` or `EARLIEST_CHECK_IN_HOURS` value gives `500 PAYROLL_RATE_NOT_CONFIGURED`, as check-in.) |

#### GET `/{id}`

**Permission:** `attendance.view`

Path var `id` — the attendance row id. **Response:** `ApiResponse<AttendanceResponse>` — the **same**
full-detail DTO check-in/check-out return (not the lighter report-row shape, §3.4/§6), with the day's current
`approvals`. Plain lookup with no filtering by `entryMethod` — returns any row (`ONLINE_PUNCH`, `MANUAL`, or
`SYSTEM_DERIVED`); GPS/face fields are simply left out for a non-online row. **Status: 200 OK.** For the day's
full history (every decision ever made about it, and every edit) use `GET /{attendanceId}/history` (§4.2).

| Code | HTTP | Why |
|---|---|---|
| `RESOURCE_NOT_FOUND` | 404 | Unknown attendance id. |
| `VALIDATION_ERROR` | 400 | `id` is not a valid UUID. |

#### GET `/settings/{companyId}`

**Permission:** `attendance.view`

**Response:** `ApiResponse<AttendanceSettingResponse>` (§3.2) — the company's own customized row if one is
effective **as of today**, else a synthesized platform default: grace from the Payroll Setting
`GRACE_PERIOD_DEFAULT_MINUTES` (seeded 30; `docs/payroll-api.md` §6.6, admin-editable data, not a hardcoded
constant, so confirm the live value before assuming it in UI copy), late arrival `AUTO`, **overtime `MANUAL`**
(since step 1h-2, plan §18 AJ-11 — it was `AUTO`), week-off work `AUTO`, normal day `AUTO`. **Status: 200 OK.**
Never 404s for an unknown `companyId` — this read path is coded to never throw.

What each `MANUAL` mode opens is in §2.2: late arrival → `LATE_ARRIVAL`; overtime → `OVERTIME`; week-off work →
`WEEK_OFF_WORK`; normal day → `NORMAL_DAY` for every punched day that didn't open `LATE_ARRIVAL`. `AUTO` opens
nothing.

| Code | HTTP | Why |
|---|---|---|
| `VALIDATION_ERROR` | 400 | `companyId` is not a valid UUID. |

#### PUT `/settings/{companyId}`

**Permission:** none of the `attendance.*` codes — requires **`SUPER_ADMIN` specifically**. Holding
`attendance.approve` or any other `attendance.*` permission does **not** pass this check (same precedent as
the designation gross pay cap and the payroll designation statutory switches — this changes pay-adjacent,
platform-wide behavior for a company, not a routine `attendance.*`-scoped action).

**Request:** `UpdateAttendanceSettingRequest` (§3.2) — `graceMinutes` (`@Min(0)`), the
`lateArrivalApprovalMode` / `overtimeApprovalMode` / `weekOffWorkApprovalMode` fields (`@NotNull`), and
`normalDayApprovalMode`, which is **optional**: left out, the mode in force for the company tomorrow is kept
(`AUTO` for a company that never chose one), so a screen that doesn't know the field yet changes nothing (plan
§18 AO-11). No `effectiveFrom` field — deliberate, see below.

**Response:** `ApiResponse<AttendanceSettingResponse>` (`companyOverride` always `true`). **Status: 200 OK.**

Business rules:
- Always takes effect from **tomorrow** relative to the server clock — never today, never a caller-chosen
  date.
- `graceMinutes` must additionally fall inside an admin-configured, effective-dated platform range (today
  seeded 0–60 minutes) — checked by the service, not expressible as a fixed Bean Validation constant.
- If a row is already scheduled for that same "tomorrow" (the admin changed their mind twice in one day),
  this **edits that row in place** rather than inserting a second one.
- A company row saved before step 1h-2 keeps the overtime mode it chose (the migration only changed the
  default for companies without a row).

| Code | HTTP | Why |
|---|---|---|
| `VALIDATION_ERROR` | 400 | Bean Validation (`graceMinutes < 0`, a null required `ApprovalMode`); unknown `companyId` ("Unknown company." — **note:** this maps to `400 VALIDATION_ERROR`, *not* `404 RESOURCE_NOT_FOUND` — inconsistent with how most other "unknown parent id" checks elsewhere in this codebase behave, see §7); `graceMinutes` outside the platform-configured allowed range. |
| `MALFORMED_REQUEST` | 400 | Missing/unparseable JSON body. |
| `CONFLICT` | 409 | Plausible on a genuine concurrent double-submit hitting the `@Version` optimistic lock on the row being edited in place. |

---

### 4.2 Manual entry, forgotten check-out & day history — `AdminAttendanceApprovalController`

Same base path, `/api/v1/admin/attendance` — a separate controller class from §4.1 (Swagger tag
**Admin - Attendance (Manual Entry & Reports)**), with no routing conflict (different sub-paths). The decisions
these actions open are decided in the approvals queue (§4.7); `GET /{attendanceId}/history` (below) shows one
day's full history. Read §2.2/§2.3 before this section.

> **Removed in step 1h-2:** `POST /{attendanceId}/approve`. Approve or reject in the queue instead (§4.7).

#### POST `/manual-entry`

**Permission:** `attendance.manual_entry`

**Request:** `RecordManualAttendanceRequest` (§3.5) — `vacancyApplicationId`/`attendanceDate`/`checkInAt`
required, `checkOutAt` optional (the shift may still be going on).

**Response:** `ApiResponse<ManualAttendanceResponse>` (§3.3). **Status: 200 OK.**

Business rules, in this order (since step 1h-2 a manual entry follows the punch rules, plan §18 AO-5; the AO
follow-up added the acceptance check in rule 4, rule 8 and the first refusal of rule 10; step 1h-3 added the
settled refusal in rule 3 and the credited-day lock in rule 4, §2.4):
1. `checkOutAt`, when given, can't be before `checkInAt` — 400 "checkOutAt cannot be before checkInAt."
2. No time in the future — 400 "Attendance can't be recorded for a time still to come."
3. `vacancyApplicationId` must exist (404). The assignment need not still be active, but its pay must not be
   settled (step 1h-3, AP-1, §2.4) — 422 "This assignment's pay is settled, so attendance can't be entered or
   changed here any more. A day already credited to payroll can still be corrected with a correction request."
   (the text since step 2a-2; a correction is §4.8).
4. The date must be a day payroll walks, and the check-in must come before the assignment ended and not before
   the worker was accepted (plan §18 AO-18 — such days used to be accepted and approved, then never paid),
   checked in this order (all 422):
   - the application was accepted — "This application was never accepted, so it has no working days to
     record.";
   - the assignment didn't end as a day-1 no-show, which is paid nothing at all — "This assignment ended as a
     day-1 no-show on 1 Dec 2026, so payroll pays none of its days; no day can be recorded for it." (decided
     22 Dec, plan §18 AO-Q5: this stays refused; undoing a no-show would be an admin action of its own);
   - the assignment has working days at all — "This assignment has no working days: the worker was accepted at
     19:00 on 4 Dec 2026, too late for the vacancy's last shift (4 Dec 2026)." (§2.1, AO-Q4);
   - the date is one of the working days, from day 1 (§2.1) — the same rule and messages as check-in ("The shift
     of 4 Dec 2026 is outside this assignment's working days (1 Dec 2026 to 31 Dec 2026).", or, for a date
     before day 1 because the worker was accepted after that shift, "... (2 Dec 2026 to 31 Dec 2027): the worker
     was accepted at 20:00 on 1 Dec 2026, too late for that shift.");
   - the date isn't after the day the assignment ended — "The assignment ended on 3 Dec 2026, so the shift of
     4 Dec 2026 can't be recorded: payroll pays no day after the ending." The ending day itself is accepted,
     but see the check-in checks below;
   - **the day isn't credited to payroll yet** (step 1h-3, AP-6, §2.4; read under the day's locks, before every
     time rule) — `422 DAY_CREDITED` "The shift of 4 Dec 2026 is already credited to payroll, so its attendance
     is locked and can't be entered again. Overtime or week-off work still waiting for a decision can be
     approved (overtime with fewer minutes) or rejected; to change anything else, send a correction request for
     the day." On one of the assignment's week-off days with no row, or only a `WEEK_OFF` row, the credit is a
     Salary paid day off and the message says so: "The week-off of 6 Dec 2026 is already credited to payroll as
     a paid day off, so attendance can't be entered for it. To record work on it, send a correction request for
     the day." (The texts since step 2a-2; a correction is §4.8.) A day of an already closed payroll month can
     still be entered: once final it is paid in the next month that isn't fully closed (AP-2);
   - `checkInAt` is **before the moment** the assignment ended (the vacancy application's `assignmentEndedAt`).
     A punch needs an active assignment, so an entry follows the same rule. For example, an auto-exit recorded
     at 00:15 on 5 Dec ends the assignment before that date's 09:00 shift, so that shift can't be entered —
     "The assignment ended at 00:15 on 5 Dec 2026, so a check-in at 09:00 on 5 Dec 2026 can't be recorded:
     attendance must start before the ending." A worker removed at 17:00 after working from 09:00 can still
     have that day entered;
   - `checkInAt` is **not before the acceptance** (the vacancy application's `respondedAt`, compared to the
     minute as the app shows both times; plan §18 AO-Q4). Day 1 can be the acceptance date itself, so the date
     check alone would let in a check-in from earlier that day — "The worker was accepted at 17:30 on 30 Nov
     2026, so a check-in at 09:00 on 30 Nov 2026 can't be recorded: attendance must start after the
     acceptance." A check-in typed as 17:30 for an acceptance at 17:30:40 is accepted.
5. `checkInAt` must lie inside the check-in window of that date's shift (§2.1, AN-1) — 422 "The check-in must
   be inside the check-in window of the shift of 4 Dec 2026 (07:00 on 4 Dec 2026 to 18:00 on 4 Dec 2026)."
6. `checkOutAt`, when given, must be **before** that shift's check-out closing time (§2.1: the shift end plus
   `FORGOTTEN_CHECKOUT_CUTOFF_HOURS`, 4 hours by default, or sooner when the next date's check-in opens first)
   — the same limit a punch has, so no more overtime can be recorded by hand than by face, and a mistyped
   next-morning check-out isn't saved as a night of overtime (plan §18 AO-15, AO-Q1; longer overtime needs a
   higher cut-off setting, at most 12 hours) — 422 "The check-out must be before the shift of 4 Dec 2026 stops
   taking check-outs (22:00 on 4 Dec 2026), the same limit a punch has." The shift end itself is always
   allowed: a day that closes at its shift end (§2.1: a 24-hour shift, or a long one whose next check-in opens by
   then) takes a check-out at the shift end — the full shift, as a forgotten check-out pre-filled there would
   pay — but none after it: 422 "The check-out can be at most the shift end (08:00 on 2 Dec 2026): the shift of
   1 Dec 2026 stops taking check-outs at its end, the same limit a punch has." When an ended assignment's own
   cap (rule 8) comes before the closing time, a check-out past both gets rule 8's message, which names the
   limit that binds.
7. When the day already has a row, in this order:
   - a face-verified check-in (`ONLINE_PUNCH`) is never replaced — 422 "This day has a face-verified check-in,
     which a manual entry can't replace. If the worker forgot to check out, flag a forgotten check-out instead.";
   - a forgotten check-out still waiting for its decision must be decided first — 422 "This day's forgotten
     check-out is waiting for a decision; decide it first." (approve it in the queue, moving the time, instead);
   - a **face-verified check-out** (`checkOutFaceVerified: true` in `GET /{attendanceId}`, §4.1) is never
     changed (plan §18 AO-17). A day entered by hand without a check-out gets one when the worker then checks
     out by face. Leaving `checkOutAt` out keeps it. So does a `checkOutAt` in the **same minute** as that
     check-out (the app shows times to the minute, so it sends back `18:07` for a punch at 18:07:37): the exact
     punch is kept, to the second, and the new `MANUAL_ENTRY` decision's `enteredCheckOutAt` is the punch time.
     A different minute is refused — 422 "This day's check-out (18:07 on 4 Dec 2026) was face-verified, which a
     manual entry can't replace; leave the check-out out to keep it." This is how to correct the check-in of
     such a day, whose manual entry can't be rejected (§4.7);
   - a day that was a forgotten check-out (`checkOutPrefilled: true`, which stays for good, even after an approved
     correction) but has no check-out
     on file — only a rejected entry leaves one like that — can't be left open again: the entry must give a
     check-out — 422 "This day was a forgotten check-out, so it can't be left open again; enter its check-out
     time too (no later than the shift end, 18:00 on 4 Dec 2026)." (AO-17);
   - on a day that was a forgotten check-out the check-out can't be later than the day's limit (§2.1) — 422
     "This day was a forgotten check-out, so its check-out can't be later than the shift end (18:00 on 4 Dec
     2026)." When the assignment ended before that shift end, both messages name the ending instead: "... (no
     later than the moment the assignment ended, 14:00 on 30 Nov 2026)." (AO-Q3);
   - the rows it may replace: a close-out absence the worker did come for after all, an earlier manual entry,
     and a rejected manual entry (entered again, AN-2) — on a week-off date that is a `WEEK_OFF` row, which can
     be entered again while it isn't credited (step 1h-3, AP-3).
8. On an **ended** assignment, an entered `checkOutAt` can't be after the ending (plan §18 AO-Q3; a punch takes
   no check-out at all then) — 422 "The assignment ended at 14:00 on 30 Nov 2026, so a check-out at 15:00 on 30
   Nov 2026 can't be recorded: attendance must end by the ending." After an **extension clash** the worker keeps
   the shift they were on, so the limit is that day's shift end when it is later than the ending — 422 "The
   assignment ended at 11:00 on 30 Nov 2026 (an extension clash), so this day's check-out can be at most its
   shift end (18:00 on 30 Nov 2026); a check-out at 18:30 on 30 Nov 2026 can't be recorded."
9. The resulting check-out (the new one, or the one on file when `checkOutAt` is left out or is the same minute
   as a face-verified check-out) can't be before the check-in — 400. When it is a face-verified check-out, which
   an entry can't change, the message asks for an earlier check-in: "This day's face-verified check-out (12:00
   on 4 Dec 2026) is before this check-in; enter a check-in before it." Otherwise: "The check-out on file (12:00
   on 4 Dec 2026) is before this check-in; enter the check-out time too."
10. Without any check-out the worker stays checked in, so it is refused, in this order: once the assignment
    has ended (422 "The assignment ended at 10:00 on 1 Dec 2026, so this day can't be left open; enter its
    check-out time too." — an ended assignment takes no check-out, so the day would never close, AO-Q3); while
    the worker is checked in on another day (422 "The worker is still checked in on another day; record that
    day's check-out first, or enter this day's check-out time."); and once the day's closing time has passed
    (422 "The shift of 4 Dec 2026 no longer takes a check-out (it closed at 22:00 on 4 Dec 2026); enter the
    check-out time too.").

What it saves:
- A new `MANUAL` / `PRESENT` row, or a correction of the existing row: `entryMethod` is re-stamped `MANUAL`,
  `status` is forced to `PRESENT` (there is no "manually record an absence" concept); a time given overwrites,
  a left-out `checkOutAt` keeps the one on file (and so does a same-minute one on a face-verified check-out,
  rule 7); `checkOutPrefilled` is never cleared; `bulkEntry` is `false`.
- **Overtime is recorded from the entered times**, by the check-out rules (§4.1) — new in step 1h-2 (before, a
  manual entry never recorded overtime).
- **Decisions** (§2.2), all with the recorder as `requestedBy`: the day's `FORGOTTEN_CHECKOUT`, `LATE_ARRIVAL`
  and `NORMAL_DAY` decisions are retired; a `MANUAL_ENTRY` decision opens (with the entered times); an `OVERTIME`
  decision opens when overtime was recorded and the overtime mode is `MANUAL` (otherwise the old one is retired);
  a `WEEK_OFF_WORK` decision opens on a week-off day in `MANUAL` mode unless the day already has one. The
  self-approval shortcut (§2.3) applies to each of them. To correct an entry, enter the day again: it reopens
  its manual-entry and overtime decisions (AO-5, AO-6).
- **Payroll** (since step 1h-3, §2.4): an entry on a day the sweep had already passed (a close-out absence the
  worker did come for, say) moves the assignment's settled mark back before it, so the sweep walks it again.
  Once nothing that holds the whole day waits for a decision (the `MANUAL_ENTRY`, decided at once when
  self-approved, and on Piece Rate the units), payroll credits the day in the background moments later; from
  then on its attendance is locked and `row.credited` is `true` (this answer itself still shows `false`), and
  since step 2a-2 it changes only through a correction request (§4.8). A pending `OVERTIME` or `WEEK_OFF_WORK`
  decision doesn't hold the day back: its extra credit follows when it is approved.

| Code | HTTP | Why |
|---|---|---|
| `VALIDATION_ERROR` | 400 | Missing required field (`fieldErrors`); `checkOutAt` before `checkInAt`; a time in the future; the check-out on file before the new check-in ("The check-out on file (12:00 on 4 Dec 2026) is before this check-in; enter the check-out time too.", or, when it is a face-verified check-out, "This day's face-verified check-out (12:00 on 4 Dec 2026) is before this check-in; enter a check-in before it."). |
| `RESOURCE_NOT_FOUND` | 404 | Unknown `vacancyApplicationId`. |
| `BUSINESS_RULE_VIOLATION` | 422 | An assignment whose pay is settled (rule 3, step 1h-3); an application never accepted, an assignment that ended as a day-1 no-show, an assignment with no working days (accepted after the vacancy's last shift), a date outside the assignment's working days (before day 1, or after the vacancy's end) or after the day it ended, a check-in at or after the moment the assignment ended (AO-18) or before the worker was accepted (AO-Q4); check-in outside the window; a check-out at or after the shift's check-out closing time; a face-verified check-in; a check-out in a different minute from the day's face-verified check-out (AO-17); a forgotten check-out still waiting for its decision; on a forgotten-check-out day, no check-out when none is on file (AO-17) or one past its limit (the shift end, or the moment the assignment ended); on an ended assignment, a check-out after the ending (after an extension clash: after the day's shift end) or no check-out at all (AO-Q3); no check-out while checked in on another day, or after the closing time. |
| `DAY_CREDITED` | 422 | The day is already credited to payroll (rule 4, step 1h-3, §2.4): its attendance is locked; nothing is saved. |
| `CONFLICT` | 409 | First-ever-insert race for a brand-new `(vacancyApplicationId, attendanceDate)` pair — nothing exists yet to lock, so the database's unique constraint is the only backstop (documented in the repository's own code as a known, accepted gap, not an oversight). |

#### POST `/manual-entry/bulk`

**Permission:** `attendance.manual_entry`

**Request:** `BulkRecordManualAttendanceRequest` (§3.5) — one shared date/check-in/check-out applied across
every listed `vacancyApplicationIds`: **1 to 200 ids** (`@NotEmpty @Size(max = 200)`, the limit is new in step
1h-2, AO-13), none of them null. The limit counts the ids as sent, repeats included. Since plan §18 AO-20 the
service checks both again (over HTTP Bean Validation answers first, with `fieldErrors`): "vacancyApplicationIds
is required." / "At most 200 assignments can be entered at once." (400 `VALIDATION_ERROR`).

**Response:** `ApiResponse<BulkActionResult>` (§3.7) — a count + failure list, **not** a per-item detail.
**Status: 200 OK, always** — regardless of how many individual items failed.

Business rules:
- The bulk sibling of `/manual-entry` — identical per-item validation/correction/decision/self-approval rules,
  applied once per id, each against its own assignment's shift, acceptance and ending (so the check-out closing
  time, rule 6 above, a check-in at or after the moment an assignment ended or before its worker was accepted,
  rule 4, or a check-out after an ending, rule 8, can fail some items and not others).
  The face-verified check-out rule (rule 7) is per item too: a shared `checkOutAt` in the same minute as an
  item's face-verified check-out keeps that punch; a different minute fails that item only.
- A repeated id is entered **once** (in the order first listed), so `successCount` counts each assignment once
  (plan §18 AO-20; before, the repeat was entered again over its own fresh entry and counted twice).
- Each item runs in its **own** database transaction, not one shared transaction for the whole batch —
  partial success is the intended, normal outcome. Each resulting row is stamped `bulkEntry: true`.
- **Every** failure of one item becomes its own `failures[]` entry and the other items go on: a rule's own
  message, or "Unexpected error; see the server logs." for anything unexpected (the details go to the server
  log only). Before step 1h-2 an unexpected database error aborted the whole batch with `409 CONFLICT`.
- An assignment whose pay is settled, or a day already credited to payroll, fails only its own item, with the
  same message as the single entry (step 1h-3, §2.4); `failures[].reason` carries the message only, not the
  `DAY_CREDITED` code.

| Code | HTTP | Why |
|---|---|---|
| `VALIDATION_ERROR` | 400 | Empty `vacancyApplicationIds`, more than 200 (counted as sent, repeats included), or a null id; missing `attendanceDate`/`checkInAt` at the request level (`fieldErrors`). The service repeats the two list checks (AO-20): "vacancyApplicationIds is required." / "At most 200 assignments can be entered at once." |
| `MALFORMED_REQUEST` | 400 | Missing/unparseable JSON body. |

#### POST `/{attendanceId}/forgotten-checkout`

**Permission:** `attendance.mark_forgotten_checkout`

No request body — `attendanceId` path variable only. **Response:** `ApiResponse<ManualAttendanceResponse>`.
**Status: 200 OK.**

Business rules (step 1h-2, plan §18 AO-8; relaxed in the AO follow-up, AO-Q3):
- The admin's "flag as forgotten check-out" action, for a day checked in but never checked out, **once its
  shift has ended** (before step 1h-2: at any time) — or at any time once the assignment has ended (since the
  AO follow-up: the worker can't check out any more, so there is nothing to wait for). The system flags days the
  same way (§2.1): the hourly job (since step 1h-4) flags every open day within about an hour of its closing time,
  and a late punch or an ending flags it at once. The action is for a day you don't want to wait for.
- Refused (422), in this order: no check-in recorded ("Cannot mark a forgotten check-out for a day with no
  check-in recorded."); a check-out already on file — "This day is already flagged as a forgotten check-out."
  when the day was flagged (a day is flagged once — re-flagging used to reset an already-approved day),
  otherwise "This day already has a check-out recorded."; the shift hasn't ended yet while the assignment still
  runs ("The shift of 5 Dec 2026 hasn't ended yet (it ends at 18:00 on 5 Dec 2026); the worker can still check
  out.").
- Pre-fills `checkOutAt` with the day's **limit** (§2.1): the vacancy's own **scheduled** shift-end instant, or
  the moment the assignment ended when that came earlier (after an extension clash always the shift end) —
  never an observed time (by definition there is none), and never before the check-in. Sets
  `checkOutPrefilled: true` for good, records no overtime, and opens a `FORGOTTEN_CHECKOUT` decision with you
  as `requestedBy`.
- `entryMethod` is deliberately left **unchanged** (stays `ONLINE_PUNCH` if the check-in was a real punch) —
  only the check-out side becomes a system stand-in.
- The decision is never self-approved, but **you may approve it yourself** in the queue (§2.3). The approver
  may move the time earlier, never past the limit (§4.7); the logged change shows in the day history (below).
  Still pending on billing day, for a day of an earlier month, it is approved by the system at the pre-filled
  time (§2.2).
- **Known, code-documented limitation:** the governing spec wants the company *owner* specifically to
  approve a forgotten checkout. No company-portal auth/owner concept exists yet, so any `attendance.approve`
  holder approves it for now (AO-14).

| Code | HTTP | Why |
|---|---|---|
| `RESOURCE_NOT_FOUND` | 404 | Unknown `attendanceId`. |
| `BUSINESS_RULE_VIOLATION` | 422 | No check-in recorded on this row; a check-out already on file (the day is already flagged, or has a real check-out); the shift hasn't ended yet (only while the assignment still runs). |

#### GET `/{attendanceId}/history`

**Permission:** `attendance.view`

Read-only, new in step 1h-2 (plan §18 AO-16). Path var `attendanceId` — the attendance row id (`id` on any day
shape, or `attendanceId` on a decision). **Response:** `ApiResponse<ManualAttendanceResponse>` (§3.3) — one
day's full history, the approvals queue's "open the day" view. **Status: 200 OK.**

- `row` — the day as a report row (§3.4), with its current decisions in `row.approvals`; `row.credited` says
  whether payroll has already credited the day (its attendance is then locked, §2.4).
- `recordedBy` — the admin who entered the day by hand; left out for an online punch or a system absence.
- `approvalHistory` — **every** decision ever made about the day, oldest first, replaced and cancelled ones
  included, each with `supersededAt` (left out = still current). The queue lists one `status` per call; this
  shows them all.
- `adjustments` — every logged edit, oldest first: an approver moving a forgotten check-out's time
  (`fieldName: "check_out_at"`, §4.7, no `reason`) and, since step 2a-2, each field an approved correction
  changed (`check_in_at`, `check_out_at`, `status`, `units_completed`, `overtime_minutes`; by the approver, with
  the correction's reason, §4.8). This is the only way to read an adjustment back: approve answers with the
  queue item, which has none.

It works for any row (`ONLINE_PUNCH`, `MANUAL` or `SYSTEM_DERIVED`) and changes nothing; a day that never needed
a decision has `approvalHistory: []`. Worker and admin names are looked up once per call (`"Unknown worker"` /
`"Unknown admin"` when they can't be found), and `overdue` is worked out at the time of the call.

Example — a late punch (09:26, late-arrival mode `MANUAL`) flagged as a forgotten check-out; the approver moved
the check-out from the shift end (18:00) to 17:15:

```jsonc
// GET /api/v1/admin/attendance/c3333333-.../history
{
  "success": true,
  "data": {
    "row": {
      "id": "c3333333-...", "vacancyApplicationId": "uuid", "workerId": "uuid",
      "workerCode": "W-10234", "workerName": "Asha Devi",
      "attendanceDate": "2026-12-05", "status": "PRESENT", "entryMethod": "ONLINE_PUNCH",
      "checkInAt": "2026-12-05T03:56:00Z", "checkOutAt": "2026-12-05T11:45:00Z",
      "checkOutPrefilled": true, "bulkEntry": false, "credited": true,
      "approvals": [ /* the current decisions: here the same two records as approvalHistory */ ]
    },
    // recordedBy left out: nobody entered this day by hand
    "approvalHistory": [
      { "id": "b3333333-...", "attendanceId": "c3333333-...", "subject": "LATE_ARRIVAL", "status": "APPROVED",
        "requestedAt": "2026-12-05T03:56:00Z",
        "decidedBy": { "id": "uuid", "name": "Arjun Mehta", "userType": "ADMIN" },
        "decidedAt": "2026-12-06T05:00:00Z", "overdue": false },
      { "id": "b4444444-...", "attendanceId": "c3333333-...", "subject": "FORGOTTEN_CHECKOUT", "status": "APPROVED",
        "requestedBy": { "id": "uuid", "name": "Priya Sharma", "userType": "ADMIN" },
        "requestedAt": "2026-12-05T13:00:00Z",
        "decidedBy": { "id": "uuid", "name": "Arjun Mehta", "userType": "ADMIN" },
        "decidedAt": "2026-12-06T05:01:00Z", "overdue": false }
    ],
    "adjustments": [
      { "id": "uuid", "fieldName": "check_out_at", "oldValue": "2026-12-05T12:30:00Z",
        "newValue": "2026-12-05T11:45:00Z", "changedBy": { "id": "uuid", "name": "Arjun Mehta", "userType": "ADMIN" },
        "createdAt": "2026-12-06T05:01:00Z" }
    ]
  }
}
```

| Code | HTTP | Why |
|---|---|---|
| `RESOURCE_NOT_FOUND` | 404 | Unknown `attendanceId` ("Attendance record not found"). |
| `VALIDATION_ERROR` | 400 | `attendanceId` is not a valid UUID. |

---

### 4.3 PIECE_RATE units completed

The units figure is a fact on the day (`unitsCompleted` on the report row, §3.4); its decision is a `UNITS`
decision (§2.2), decided in the approvals queue (§4.7) like any other. Reuses the
`attendance.manual_entry`/`attendance.approve` permission codes (there is no dedicated `attendance.units_*`
permission anywhere in the catalog).

> **Removed in step 1h-2:** `POST /{attendanceId}/units/approve`. Approve (perhaps fewer units) or reject the
> `UNITS` decision in the queue instead (§4.7).

#### POST `/{attendanceId}/units`

**Permission:** `attendance.manual_entry`

**Request:** `RecordUnitsCompletedRequest` (§3.5) — `unitsCompleted` (`BigDecimal`, `@NotNull
@PositiveOrZero` — zero is a valid count — and, since step 1h-2, at most 8 digits before the decimal point and 2
after it, `@Digits(integer = 8, fraction = 2)`). Stored as `NUMERIC(10,2)`. The digits are counted as sent, so a
trailing zero counts as a decimal: `12.340` is refused (send `12.34`; `12.3` is fine). Over HTTP the request's
`@Digits` answers first (400 with a `fieldErrors` entry on `unitsCompleted`). Since plan §18 AO-20 the service
checks the same limits again, counted the same way (for callers that don't come through HTTP), so no caller can
store a figure the column would round.

**Response:** `ApiResponse<ManualAttendanceResponse>` — `row.unitsCompleted` updated, `row.approvals` holding
the new `UNITS` decision. **Status: 200 OK.**

Business rules:
- Only valid for a `PIECE_RATE` assignment's `PRESENT` day — rejects every other `vacancyType` and every
  non-`PRESENT` status.
- Recording again **overwrites** the figure and opens a new `UNITS` decision that replaces the old one (a
  pending one is cancelled, a decided one stays in the history). The recorder may enter units again until the
  day is credited (AN-4); after that it is refused (step 1h-3, AP-6, §2.4) — `422 DAY_CREDITED` "The shift of
  4 Dec 2026 is already credited to payroll with its approved units, so units can't be recorded again. To
  change the count, send a correction request for the day." (the text since step 2a-2; a correction can change
  the units, §4.8).
- Also refused for an assignment whose pay is settled (step 1h-3, AP-1) — 422 "This assignment's pay is settled,
  so attendance can't be entered or changed here any more. A day already credited to payroll can still be
  corrected with a correction request." The refusals come in this order: a non-`PRESENT` day, a non-`PIECE_RATE`
  assignment, a settled assignment, a credited day.
- Self-approval shortcut applies (§2.3), keyed on the **units** recorder.
- The approver may approve the count or fewer, or reject it: 0 units are paid, and the minimum-wage top-up
  still applies when `PIECE_RATE_MIN_WAGE_TOP_UP` is On (AN-4). The recorder (`requestedBy`) can't decide it.
- Payroll pays a `PRESENT` Piece Rate day only once its units are decided. Once they are (at once when
  self-approved) and nothing else holds the day, payroll credits it in the background moments later (since
  step 1h-3, §2.4); until then the sweep lists the day as `UNITS_PENDING` (§4.6).

| Code | HTTP | Why |
|---|---|---|
| `VALIDATION_ERROR` | 400 | `unitsCompleted` null, negative, or with more than 8 digits before the decimal point or 2 after it — a trailing zero counts, so `12.340` is refused (`fieldErrors` on `unitsCompleted`; over HTTP this check answers first). The service repeats the checks, counted the same way, for callers that don't come through HTTP (AO-20): "unitsCompleted is required and cannot be negative." / "unitsCompleted can have at most 8 digits before the decimal point and 2 after it." |
| `RESOURCE_NOT_FOUND` | 404 | Unknown `attendanceId`. |
| `BUSINESS_RULE_VIOLATION` | 422 | The day's `status` is not `PRESENT`; the assignment's `vacancyType` is not `PIECE_RATE`; the assignment's pay is settled (step 1h-3). |
| `DAY_CREDITED` | 422 | The day is already credited to payroll (step 1h-3, §2.4); nothing is saved. |

---

### 4.4 Attendance reports

Both endpoints below live on the same controller as §4.2/§4.3.

#### GET `/reports/daily`

**Permission:** `attendance.view`

Query params: `attendanceDate` (**required**, ISO date), `vacancyApplicationId` / `vacancyId` / `companyId`
(all optional — most-specific wins, in that order), `status` (optional `AttendanceStatus`; `WEEK_OFF` since
step 1h-3), plus standard `page`/`size`/`sort`. **The `approvalStatus` filter was removed in step 1h-2** (an
old client that still sends it is simply ignored): to find what waits for a decision, use the approvals queue
(§4.7).

**Response:** `ApiResponse<PageResponse<AttendanceReportRowResponse>>` (§3.4, §3.7) — each row with its current
`approvals`. **Status: 200 OK.**

Business rules:
- `attendanceDate` is logically required — this report is always exactly one calendar day, never "every
  row ever."
- An id filter that resolves to nothing (e.g. a vacancy/company with zero assignments) short-circuits to
  an **empty page**, never an error.
- Worker names, assignment context and the rows' decisions are batch-resolved once per page, never once per
  row.
- `credited` (since step 1h-3, §2.4) says whether payroll has already credited the day: show a lock icon and
  disable manual entry and units for it. It is read for the whole page in one query.

| Code | HTTP | Why |
|---|---|---|
| `VALIDATION_ERROR` | 400 | Invalid `status` enum literal. |
| `VALIDATION_ERROR` | 400 | `attendanceDate` omitted entirely: `Missing parameter 'attendanceDate'`. Spring's own parameter binding refuses it before the service's own "required" check runs (a 500 before payroll step 1b, §7). |
| `INTERNAL_ERROR` | 500 | A `sort` on a field the stored attendance row doesn't have, for example `workerName` (the response adds it per page): this report checks no sort list (no `SortValidation`). Sort by a column such as `checkInAt` or `createdAt`. With no `sort` the rows come in no set order. |

#### GET `/reports/monthly`

**Permission:** `attendance.view`

Query params: `vacancyApplicationId` (optional UUID) / `workerId` (optional UUID) — **exactly one** of the
two is required (enforced by the service, since both are genuinely optional at the HTTP-binding layer);
`month` (**required**, pattern `yyyy-MM`).

**Response:** `ApiResponse<List<AttendanceReportRowResponse>>` — a **plain list, not paginated** (bounded
by a calendar month's own day count, ≤31 rows), oldest first, each row with its current `approvals`.
**Status: 200 OK.**

Business rules:
- For a `workerId` filter, resolves **every** assignment the worker has ever held (not just a currently
  active one) — a worker who changed assignments mid-month sees both in the same grid.
- Unknown `vacancyApplicationId` → 404. Unknown `workerId` → an **empty list**, never an error — a
  documented asymmetry between the two filter modes.
- Each row's `credited` (since step 1h-3, §2.4) says whether payroll has already credited the day, as in the
  daily report: show the lock in the grid.

| Code | HTTP | Why |
|---|---|---|
| `VALIDATION_ERROR` | 400 | Neither or both of `vacancyApplicationId`/`workerId` supplied — this specific check reliably reaches the service since both are genuinely optional at the binding layer. |
| `RESOURCE_NOT_FOUND` | 404 | `vacancyApplicationId` supplied but unknown. |
| `VALIDATION_ERROR` | 400 | `month` omitted entirely: `Missing parameter 'month'` (as `reports/daily`). |

---

### 4.5 Leave applications & EL balance — `AdminLeaveApplicationController`

Base path `/api/v1/admin/leave-applications`. No worker/company self-service exists — every endpoint
records/decides/adjusts something on a worker's behalf.

**Silent approval** (since step 1h-4; spec §7.6, "no response = approved leave"; plan §18 AJ-18). Every night at
01:00 (India time, §2.5) each leave application still `PENDING` whose leave date is yesterday or earlier becomes
`SILENTLY_APPROVED`, with the same Earned Leave (EL) rule an explicit approval has (`elApplied`: 1 EL day only
for a Salary working day the worker didn't come to work on, and only when a whole day is left; see
`POST /{leaveApplicationId}/decide` below). `decidedBy` and `decidedAt` stay empty: nobody decided it. So a
company can answer until the nightly run at 01:00 after the leave day; from then on, silence means approved. For
example, a
leave for 20 Dec still pending at 01:00 on 21 Dec becomes `SILENTLY_APPROVED` then. Nothing in pay waited for it:
the close-out already treats a pending leave like an approved one (`ABSENT_EXCUSED`, §4.6).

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
nothing for it to check). **Always send `approved`, `true` or `false`.** A JSON body that leaves it out is not
read as a rejection: it is refused with `400 MALFORMED_REQUEST` "Request body is missing or malformed", which
names no field, and Swagger doesn't mark the field required — see §7 item 6.

**Response:** `ApiResponse<LeaveApplicationResponse>`. **Status: 200 OK.**

Business rules:
- Rejected if not currently `PENDING`: already decided, or already silently approved by the nightly job
  (above) — so from 01:00 after the leave date the answer is 422 "This leave application has already been
  resolved (current status: SILENTLY_APPROVED)." Until then it can be decided, on the leave day itself too
  (there is no date check).
- `approved: true` → `status: APPROVED`, `decidedBy`/`decidedAt` populated, **then** exactly 1 EL day is drawn
  (a leave application is always exactly one calendar day) and `elApplied` becomes `true` only if **all** of
  these hold (the nightly silent approval uses the same rule):
  1. the owning assignment is a `SALARY` vacancy (`DAILY`/`HOURLY`/`PIECE_RATE` have no EL);
  2. the leave date is one of the assignment's working days (§2.1) — not for an application never accepted, an
     assignment that ended as a day-1 no-show, a date before day 1 or after the vacancy's end date, a date after
     the assignment ended, or a week-off (Salary already pays a week-off as a day off, so EL would be spent on a
     paid day);
  3. the worker's attendance that day is not `PRESENT` (they did not come to work);
  4. at least one **whole** EL day remains at that company. A part-day balance such as 0.5 draws nothing (before
     the step 1h-4 review the approval then failed).

  Otherwise the application is still approved and `elApplied` stays `false`: the leave is unpaid, but still
  "applied", never treated as an unannounced absence. Rules 2 to 4 are new in the step 1h-4 review and are not
  in the spec (spec §7.6 says only that applied leave with an EL balance is filled from EL and paid): they await
  the owner's confirmation (§7 item 19). An EL day drawn by an approval made in advance is kept even if the worker
  then works that day (a known limit, also in §7 item 19). Since step 2b a draw for a day before today also makes
  payroll check that Salary month's Fixed month-end adjustment again, after the commit; the response is unchanged.
- `approved: false` → `status: REJECTED`; `elApplied` stays `false` permanently.

| Code | HTTP | Why |
|---|---|---|
| `RESOURCE_NOT_FOUND` | 404 | Unknown `leaveApplicationId`. |
| `BUSINESS_RULE_VIOLATION` | 422 | Application is not currently `PENDING` (already decided, or silently approved at 01:00 after its leave date). |
| `MALFORMED_REQUEST` | 400 | Missing/unparseable JSON body, or `approved` left out ("Request body is missing or malformed", naming no field). |
| `VALIDATION_ERROR` | 400 | Malformed UUID in the path. |

#### GET `/`

**Permission:** `leave_application.view`

Query params: `vacancyApplicationId` (**required**, no default), plus standard `page`/`size`/`sort`.

**Response:** `ApiResponse<PageResponse<LeaveApplicationResponse>>` — every leave application **ever**
recorded against this one assignment, in no set order unless you send a `sort` such as `createdAt,desc` (no
sort list is checked: a field the stored row lacks gives 500 `INTERNAL_ERROR`); no status or date-range filter
exists on this endpoint. **Status: 200 OK.**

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
  silently-approved leave application drawing it down (`POST .../decide`, or the nightly silent approval at the
  top of §4.5).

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
>
> **Changed in step 1h-2 (22 Dec 2026):** the sweep reads the decisions (§2.2): a day waits while any decision
> on it is pending; it pays the overtime minutes an approver allowed, the units an approver allowed (0 when
> rejected), and no week-off extra when the week-off work was rejected. It walks a day only once its shift has
> ended — the close-out's boundary, so a night shift's yesterday waits until that shift ends this morning — and
> reads each walk's days and their decisions from one database snapshot (plan §18 AO-19).
>
> **Changed in step 1h-3 (23 Dec 2026) — "retry now"** (plan §18 AP-4, AP-5, AP-8): days are now credited in the
> background as soon as they become final (§2.4), so this endpoint is the **retry now** behind that. It still
> runs the close-out first, pays the Salary week-offs (only the sweep pays them) and settles finished
> assignments, and it credits any final day not credited yet (after a failed background credit, say). It walks
> each assignment from the day after its **settled mark** instead of its latest credit; a day that isn't final
> **no longer stops the walk** (the final days after it are still credited, and the first one is still listed
> in `waiting[]`); and before settling an assignment it checks the whole window again from day 1. The request
> and the response shape are unchanged.
>
> **Changed in step 1h-4 (24 Dec 2026) — optional** (plan §18 AJ-18): **the nightly job runs this same sweep
> every night at 01:00**, India time (§2.5), so nobody has to call it every day any more. The endpoint stays as
> an optional "retry now" (Swagger says so) for an admin who wants the result sooner, for example right after
> fixing a missing Payroll Setting. The path, permission, request and response are unchanged.

No request body, no path or query parameters at all. **Response:** `ApiResponse<PayrollSweepResponse>`.
**Status: 200 OK** — also when some assignments failed or are waiting (they are listed in the body).

| Field | Type | Meaning |
|---|---|---|
| `absencesRecorded` | int | absence rows the attendance close-out recorded first (past working days nobody checked in for, see "Step 1" below) |
| `assignmentsVisited` | int | assignments looked at: every accepted assignment whose payroll isn't settled yet |
| `daysProcessed` | int | employed days the walk handed to the crediting routine, from the day after each assignment's settled mark: worked days, and Salary week-offs paid as days off. A day its background credit already credited counts too and adds no credit (step 1h-3) |
| `creditsCreated` | int | payroll credits saved (one day can make several: the day itself, week-off work, overtime); never a month-end adjustment (since step 2b) |
| `assignmentsSettled` | int | assignments settled in this run: finished (ended, or the vacancy's end date has passed), every employed day credited and no `HELD` trial credit left. The sweep stops visiting them |
| `problemCount` | int | assignments that failed in this run (all of them) |
| `problems[]` | `{vacancyApplicationId, message}` | the **first 100** failures, each with a reason the admin can act on. The days credited before a failure are kept and the settled mark is moved over the settled ones, so the next run retries from the first day that isn't settled (the failing day at the latest) |
| `waitingCount` | int | assignments with a day that isn't final yet (all of them); since step 1h-3 their walks carried on past it |
| `waiting[]` | `{vacancyApplicationId, date, reason}` | the **first 100** of those: the first day that isn't final, or whose overtime or week-off work still waits for a decision, and what it waits for. The final days after it are still credited; the settled mark stops before it, so the next run walks it again |

`waiting[].reason` values:

| Reason | The day... | What the admin does |
|---|---|---|
| `ATTENDANCE_MISSING` | is a working day of an **active** assignment with no attendance row at all (the close-out records absences up to the same day the walk stops at, also a day missed before a later check-in, so this is rare: e.g. today's close-out failed for that assignment). Since step 1h-3 a later Salary week-off of the same walk waits too (unpaid for now), as it does after a working day still waiting `APPROVAL_PENDING` on a request that holds it, or `CHECKOUT_MISSING`: that day may still become an absence that ends the assignment before the week-off (item 3 below) | record the day (manual entry, §4.2) |
| `APPROVAL_PENDING` | has a decision still pending that holds the day (a manual entry, forgotten check-out, late arrival or normal day), or — since step 1h-3 — is already credited but its overtime or week-off work still waits for its decision (that extra is credited once it is decided). In step 1h-2 a pending overtime or week-off decision held the whole day. A pending correction request never makes a day wait (since step 2a-2, AS-57) | decide it in the approvals queue (§4.7); on billing day the system approves what is still pending from earlier months, never a correction (§2.2) |
| `CHECKOUT_MISSING` | is `PRESENT` but has no check-out yet | the worker checks out; once the day's check-out closes, the hourly job flags it as a forgotten check-out (§2.1), or use the flag action at once (§4.2) |
| `UNITS_PENDING` | is a `PRESENT` Piece Rate day whose units are not recorded yet, or whose `UNITS` decision is still pending | record the units (§4.3) / decide them in the queue (§4.7); on billing day the system approves pending units from earlier months, but units nobody recorded keep waiting (§2.2) |
| `FIRST_DAY_PENDING` | is a Salary week-off (no row, or a `WEEK_OFF` row, §2.4) before the worker's first attendance (e.g. the vacancy starts on a Sunday), on an assignment that has a working day (§2.1). It is paid once the worker has attended (a `WEEK_OFF` row doesn't count as attending); a day-1 no-show gets nothing at all | nothing: the next run after day 1 pays it (or the no-show ends the assignment) |

Example (fictional ids):

```json
{
  "success": true,
  "data": {
    "absencesRecorded": 3,
    "assignmentsVisited": 42,
    "daysProcessed": 118,
    "creditsCreated": 9,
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

> **Since step 1h-3 this is no longer the only way attendance becomes payroll credits:** a worked day is
> credited in the background as soon as it becomes final (§2.4), so `creditsCreated` is usually small. **Since
> step 1h-4 the nightly job runs this same walk at 01:00** (§2.5): the close-out, the Salary week-offs (with no
> row, or a `WEEK_OFF` row), forfeiting a failed unpaid trial and settling assignments happen every night on
> their own. Call this endpoint only to have them sooner ("retry now"), or to see the current `problems[]` and
> `waiting[]`: the nightly run shows them nowhere (each problem goes to the server log).

**Step 1 — attendance close-out first.** The run starts with the absence close-out
(`AttendanceService.closeOutMissedDays`): for every **active** assignment it records a `SYSTEM_DERIVED` row for
each past working day (not a week-off) with no punch, up to yesterday — or the day before while yesterday's
shift is still going on (a night shift ending this morning still takes its check-in until it ends, so it isn't
marked absent before then; step 1h-2, plan §18 AO-9). The row is `ABSENT_EXCUSED` when a leave application
that isn't rejected (pending, approved or silently approved) covers the day, otherwise `ABSENT_UNEXCUSED`. It
starts the day after the assignment's **settled mark** (since step 1h-3, AP-5, §2.4; before, the day after its
latest payroll credit) — not after its newest attendance row, so a working day missed before a later check-in
still gets its absence — and never before the assignment's **day 1**
(§2.1): a worker assigned before the vacancy starts is not absent before it starts (step 1f), and one accepted
at 20:00, after that day's 09:00–18:00 shift, is not absent that day (AO follow-up, plan §18 AO-Q4). An
assignment whose day 1 is after the vacancy's end has no day to close. It can also **end** an assignment: a
**day-1 no-show** (judged on the first working day from day 1, and only while the worker has no attendance row
at all — a `WEEK_OFF` row doesn't count, since step 1h-3; with a later row a missed first day is an ordinary
absence; never when every day of the week is a week-off), or the auto-exit after `AUTO_EXIT_ABSENCE_DAYS`
unexcused absences in a row (seeded 3, counted on the newest rows, a `WEEK_OFF` row skipped like a week-off with
no row; a rejected manual entry that becomes an unexcused absence is checked the same way, §4.7). One
assignment's close-out failing is logged and skipped; the rest go on. `absencesRecorded` counts these rows.

**Step 2 — credits, assignment by assignment.** For every accepted assignment whose payroll isn't settled
(all dates in IST):

1. **Employed window.** From day 1 (§2.1) to the vacancy's end date, or earlier to the **leaving day**
   of an ended assignment: a day-1 no-show has no employed day at all (no credits); an auto-exit ends on the
   absence that triggered it; any other ending (e.g. removed by the company) ends on the day it happened when
   the worker has an attendance row that day, else on the day before. The leaving day never depends on when
   the sweep happened to run. A worker accepted after the vacancy's last shift has an empty window: nothing is
   credited and the assignment settles (AO-Q4).
2. **Days walked.** From the day after the assignment's **settled mark** (day 1 while it has none; before step
   1h-3, the day after its latest credit) up to the **last day whose shift has ended** or the end of the
   window, whichever comes first — the close-out's boundary (Step 1), one shared rule since plan §18 AO-19:
   yesterday, or the day before while yesterday's shift is still going on. Today may still be going on, so it
   is never credited. On a night shift (22:00–06:00) a sweep at 00:15 doesn't walk yesterday yet — a Salary
   week-off yesterday with no row isn't paid yet (the worker may still check in for it), and an assignment
   whose last day was yesterday isn't settled yet — and from 06:00 it does. Day shifts walk up to yesterday as
   before. The nightly run at 01:00 (since step 1h-4, §2.5) is such a run: when the vacancy's shift is still
   going on at 01:00, yesterday is walked by the next night's run (or by a "retry now" once the shift has ended).
   The walk reads its days and their decisions 31 days at a time, each page from **one database
   snapshot** (read-only, repeatable read), so a day approved or rejected during the run is seen wholly before
   or wholly after the change — never the old day with the new decision (AO-19). Since step 1h-3 a day with a
   credit to make is then credited in its own transaction by the same routine as the background credit, which
   locks the day's row (a Salary week-off with no row: the assignment's day lock) and reads it again: what the
   day says then is what is paid.
3. **Each day** (the checks run in this order: a pending decision that holds the day, the day's status, the
   check-out, the Piece Rate units):
   - `PRESENT`, checked out, **nothing that holds the day pending** (and, for Piece Rate, its units decided) →
     handed to payroll as a worked day, through the same routine as the background credit (§2.4); payroll makes
     only the credits the day doesn't have yet. Payroll saves the day credit (`DAY`, or `SALARY_DAY` on a Salary
     vacancy), plus `WEEK_OFF_WORK` when the day is one of the vacancy's week-offs — **not while its
     `WEEK_OFF_WORK` decision is pending, and never when it was rejected** (the hours are still paid, AJ-14) —
     plus `OVERTIME` when the vacancy allows overtime and there is overtime to pay (not while its `OVERTIME`
     decision is pending). A day credited while such a decision is pending is listed as `APPROVAL_PENDING`; its
     extra is credited once the decision is made.
   - **Paid overtime** = the minutes an approver allowed (`approvedMinutes` of an approved `OVERTIME` decision),
     **none** when it was rejected, or — when the day has no `OVERTIME` decision (the company's overtime mode was
     `AUTO`) — the minutes recorded at check-out. In every case never more than the time from the **scheduled
     shift end** to the check-out, and nothing when that time doesn't pass the check-out rule (more than the
     grace, at least Overtime Pay's "starts after" hours). A later manual edit of the check-out does not
     recompute the recorded overtime, so the crediting (background or sweep) re-checks it against the check-out
     on file.
   - **Paid units** (Piece Rate) = the approved units (perhaps fewer than recorded); **0** when the `UNITS`
     decision was rejected.
   - No row on a **week-off**, or a `WEEK_OFF` row (since step 1h-3, AP-3, §2.4) → a paid day off
     (`SALARY_DAY`; a `WEEK_OFF` row's carries the row's id as `attendanceId`) on a **Salary** vacancy, so a full
     month pays the whole salary; nothing on other vacancy types. Only the sweep pays it, never the background
     credit. Exceptions: while the worker has **no attendance row at all** (a `WEEK_OFF` row doesn't count), a
     Salary week-off waits for day 1 (`FIRST_DAY_PENDING`) — day 1 may still be a no-show, which gets nothing;
     and since step 1h-3 it also waits while an earlier working day of the same walk is still open as a whole:
     no row yet (`ATTENDANCE_MISSING`), or a row still waiting on something that holds the day — a pending
     manual entry, forgotten check-out, late arrival or normal day (`APPROVAL_PENDING`), or no check-out
     (`CHECKOUT_MISSING`). Such a day may still become an absence (a rejected manual entry makes a working day
     absent) that ends the assignment before the week-off (the auto-exit), and a paid day off is never taken
     back. A day already credited whose overtime or week-off work alone still waits holds nothing (it is
     locked), and neither does a pending correction (since step 2a-2, AS-57) or a pending entry on a week-off
     date (rejected, it is an unworked week-off). When
     the assignment has no working day (every day a week-off, or none before the vacancy's end) there is no
     no-show to wait for, so the week-off is paid (AO-Q4).
   - `ABSENT_EXCUSED`, `ABSENT_UNEXCUSED`, `ON_LEAVE_PAID` → no credit (an EL leave day is paid later from the
     EL fund, Phase 2). A manual entry rejected on a working day is such an absence, and so is a working day
     corrected to absent (since step 2a-2, §4.8).
   - No row on a working day → on an **active** assignment the day waits (`ATTENDANCE_MISSING`); on an
     **ended** assignment it counts as an unpaid absence (the close-out never visits ended assignments).
   - A day that isn't final yet (see the `waiting[].reason` table) **no longer stops the walk** (since step
     1h-3, AP-8): a day's own credit never depends on another day (only a Salary week-off waits, above), so the
     final days after it are still credited, and the first waiting day is listed in `waiting[]`. The settled
     mark moves over the unbroken run of settled days the walk began with and stops before that day, so the
     next run walks it again. (Before step 1h-3 nothing after it was credited until it was sorted out.)
4. **Unpaid trial.** While an unpaid trial is not passed, payroll saves the credits as `HELD`. Once it is
   passed, the held credits are released (→ `OPEN`) before the walk, and again after a walk that made credits
   (the trial may have been passed while it ran); since step 1h-3 the background credit of a day releases them
   too: first when the trial is already passed (so the day's Employee PF is capped with them counted), and after
   the day when that day passes it. A released credit is paid in the first month that isn't fully closed, counting
   from its own payroll month (AP-2, `docs/payroll-api.md` §4). The trial clock also reads its days and their
   decisions from one snapshot (AO-19).
5. **Finished and settled.** An assignment is finished once every day of its window is settled, its last day
   included — so that day's shift must have ended (item 2; a night shift's last day: the next morning) — and it
   ended, or its vacancy's end date passed. Since step 1h-3 (AP-5) a walk that began after the settled mark
   first walks the whole window again from day 1 (the check before settling): a day the mark passed while it
   wasn't settled is credited when it can be; otherwise it is listed in `waiting[]`, the mark moves back to the
   day before it, and the assignment isn't settled. Then the trial is checked one last time:
   passed → release; not passed → the `HELD` credits are **forfeited** (also when the vacancy simply reached
   its end date). With no `HELD` credit left, the assignment is marked **settled** (`assignmentsSettled`) and
   later runs skip it; from then on a manual entry or units for any of its days are refused (AP-1, §2.4).
   A settled assignment is **never reopened**: since 2 Jan 2027 a vacancy whose end date has passed can't be
   extended. Once every booking of a vacancy past its end date is settled, the nightly **Expire** step (right after
   the walk) marks the vacancy `EXPIRED` and ends the bookings with `VACANCY_ENDED` (headcount goes down; no refill
   signal), `docs/vacancy-api.md` §3.1.

Business rules:
- Platform-wide only — never scoped to one assignment or company; there is no identifier of any kind to
  pass in.
- Fully synchronous — the HTTP call blocks until every assignment has been visited; no job id, no
  202/polling pattern.
- **Safe to run again at any time:** a day is never credited twice (payroll's unique key per assignment, date
  and credit type). Each payroll call (one day's credits, a release, a forfeit) and the settle mark is its own
  transaction, so a failing day keeps the days before it. It also runs safely next to the background credits
  (§2.4): a worked day (or a `WEEK_OFF` row) is credited under its attendance row lock (`FOR UPDATE`), which the
  background credit takes too; a Salary week-off with no row under the assignment's day lock; and payroll makes
  only the credits a day doesn't have yet (its per-assignment lock and the unique key), so whichever comes
  second adds nothing.
- **Failures are reported, not hidden:** an assignment that fails is listed in `problems` and the run goes on
  with the others. A business reason keeps its own message — e.g. `No locked pay terms for this vacancy on
  05-Oct-2026: its pay terms start on the day it was published.`, `Payroll Settings are incomplete on
  05-Oct-2026: set {labels}.`, `The night shift window isn't set in Payroll Settings on 05-Oct-2026.`, a
  missing minimum wage, `The units for 05-Oct-2026 aren't approved yet.`, `The vacancy's shift has no paid
  hours (its lunch break is as long as the shift).`, `Can't work out the day credit for 05-Oct-2026: …`, or (since
  step 2b, payroll's month-end adjustment check, which should never refuse) `The month-end adjustment for October
  2026 can't be worked out: attendance says 14 Oct 2026 was an unpaid absence, but payroll still pays a Salary day for
  it. Correct the day first.` (Since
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

### 4.7 The attendance approvals queue — `AdminAttendanceApprovalQueueController` (since step 1h-2)

Base path `/api/v1/admin/attendance/approvals`, Swagger tag **Admin - Attendance Approvals**. Every decision a
day waits for — manual entries, forgotten check-outs, late arrivals and normal days in Manual mode, overtime,
week-off work, Piece Rate units, and since step 2a-2 corrections of days already credited to payroll (§4.8) —
listed, counted, approved and rejected in one place (plan §18 AO-12). Read §2.2/§2.3 first.

#### GET `/api/v1/admin/attendance/approvals`

**Permission:** `attendance.view`

Query params (all optional):

| Param | Type | Default | Notes |
|---|---|---|---|
| `status` | `ApprovalStatus` | `PENDING` | one status per call (§2.2) |
| `subject` | `ApprovalSubject` | every subject | §2.2 — since step 2a-2 also `CORRECTION` |
| `companyId` / `vacancyId` / `vacancyApplicationId` | UUID | — | the most specific one given wins: `vacancyApplicationId` > `vacancyId` > `companyId` (the others are ignored). An id that matches no assignment gives an **empty page**, never an error |
| `from` / `to` | ISO date | — | the **attendance dates** (the day a decision is about, not when it was asked), both inclusive |
| `overdue` | boolean | — | `true`: only pending decisions requested 24 hours ago or more (only with `status` `PENDING`, the default). `false` or left out: no overdue filter (it does **not** mean "only not overdue") |
| `page` / `size` / `sort` | | `0` / `100` (at most 500) / oldest request first (`requestedAt` then `id`, ascending) | sortable fields: `requestedAt`, `decidedAt`, `subject`, `status`. A requested `sort` always gets `id` (ascending) added as the last tie-breaker — decisions opened together share one `requestedAt` — so paging never shows a decision on two pages or skips one (plan §18 AO-20) |

**Response:** `ApiResponse<PageResponse<AttendanceApprovalQueueItemResponse>>` (§3.8, §3.7). **Status: 200 OK.**

Business rules:
- The list filters by `status`, not by "current": every `PENDING` row is current, but with a decided status
  (for example `REJECTED`, the flags ATW staff follow up, AN-3) decisions that are no longer current (a newer
  request replaced them, or they no longer applied) are listed too — check `approval.supersededAt` (left out =
  current). A `CANCELLED` row is never current. To see everything about one day, open it with
  `GET /api/v1/admin/attendance/{attendanceId}/history` (§4.2).
- `status=SYSTEM_APPROVED` lists what the system approved on billing day (since step 1h-4, §2.2): `decidedBy` is
  `{"name": "System", "userType": "SYSTEM"}` there, with no `id`; show the "System-approved" badge (§2.2).
- Since step 2a-2 a `CORRECTION` item carries `correction` (§3.8): the maker's reason, the corrected and prior
  facts, the amounts of the maker's preview, the day's age and, once approved, what payroll posted. Every other
  item leaves it out.
- Worker names, assignments, admin names and (since step 2a-2) what payroll posted for approved corrections are
  read once per page, never once per row.

Example — `GET /api/v1/admin/attendance/approvals` (pending, oldest first), asked at 16:00 UTC on 6 Dec:

```jsonc
{
  "success": true,
  "data": {
    "content": [
      {
        "approval": { "id": "b1111111-...", "attendanceId": "c1111111-...", "subject": "OVERTIME", "status": "PENDING",
                      "requestedAt": "2026-12-05T14:30:00Z", "requestedMinutes": 120, "overdue": true },
        "vacancyApplicationId": "uuid", "vacancyId": "uuid", "companyId": "uuid", "workerId": "uuid",
        "workerCode": "W-10234", "workerName": "Asha Devi", "attendanceDate": "2026-12-05",
        "attendanceStatus": "PRESENT", "entryMethod": "ONLINE_PUNCH",
        "checkInAt": "2026-12-05T03:28:00Z", "checkOutAt": "2026-12-05T14:30:00Z",
        "checkOutPrefilled": false, "overtimeMinutes": 120
      },
      {
        "approval": { "id": "b2222222-...", "attendanceId": "c2222222-...", "subject": "MANUAL_ENTRY", "status": "PENDING",
                      "requestedBy": { "id": "uuid", "name": "Priya Sharma", "userType": "ADMIN" },
                      "requestedAt": "2026-12-06T13:10:00Z",
                      "enteredCheckInAt": "2026-12-06T03:30:00Z", "enteredCheckOutAt": "2026-12-06T12:30:00Z",
                      "overdue": false },
        "vacancyApplicationId": "uuid", "vacancyId": "uuid", "companyId": "uuid", "workerId": "uuid",
        "workerCode": "W-10311", "workerName": "Ravi Kumar", "attendanceDate": "2026-12-06",
        "attendanceStatus": "PRESENT", "entryMethod": "MANUAL",
        "checkInAt": "2026-12-06T03:30:00Z", "checkOutAt": "2026-12-06T12:30:00Z",
        "checkOutPrefilled": false
      }
    ],
    "page": 0, "size": 100, "totalElements": 2, "totalPages": 1, "first": true, "last": true
  }
}
```

| Code | HTTP | Why |
|---|---|---|
| `VALIDATION_ERROR` | 400 | `from` after `to` ("from must be on or before to."); `overdue=true` with a status other than `PENDING` ("overdue applies to pending requests only."); a sort on any other field ("Cannot sort by 'workerName'. Allowed fields: decidedAt, requestedAt, status, subject"); a bad enum, UUID, date or boolean ("Invalid value for parameter 'status'"). |

#### GET `/api/v1/admin/attendance/approvals/summary`

**Permission:** `attendance.view`

Query params: `companyId` / `vacancyId` / `vacancyApplicationId` only, narrowed like the list (no status,
subject or date filters). **Response:** `ApiResponse<AttendanceApprovalSummaryResponse>` (§3.8): how many
decisions are **pending** and how many of those are **overdue**, in total and per subject — every subject
(8 since step 2a-2, `CORRECTION` last) listed in a fixed order, with zeros — for the dashboard badge and the queue's tabs. An id that matches no
assignment gives all zeros. **Status: 200 OK.**

| Code | HTTP | Why |
|---|---|---|
| `VALIDATION_ERROR` | 400 | A malformed UUID. |

#### POST `/api/v1/admin/attendance/approvals/{approvalId}/approve`

**Permission:** `attendance.approve`

Path var `approvalId` — the decision id (`approval.id` in the queue).

**Request:** `ApproveAttendanceRequest` (§3.8) — **optional**: send no body (or `{}`) to approve the request as
it stands. Each field applies to one subject only (plan §18 AO-6):

| Subject | Field | Allowed | Left out |
|---|---|---|---|
| `OVERTIME` | `approvedMinutes` | 1 up to `requestedMinutes` (to pay none, reject it) | all the minutes recorded |
| `UNITS` | `approvedUnits` | 0 up to `requestedUnits`, at most 2 decimals, a trailing zero counting as one (`38.500` is refused: send `38.5`); the service checks this too | all the units recorded |
| `FORGOTTEN_CHECKOUT` | `checkOutAt` | from the day's `checkInAt` to the day's limit, both included: the shift end, or the moment the assignment ended when that came earlier (§2.1) | the pre-filled time (the limit) |
| `MANUAL_ENTRY`, `LATE_ARRIVAL`, `NORMAL_DAY`, `WEEK_OFF_WORK` | none | approved as they are | — |
| `CORRECTION` (since step 2a-2) | `fingerprint`, **required** | the `fingerprint` of the preview you reviewed (`GET .../approvals/{approvalId}/correction-preview`, §4.8): 64 lower-case hexadecimal characters. `approvedMinutes`, `approvedUnits` and `checkOutAt` don't apply | — (400) |

`fingerprint` applies to a `CORRECTION` only: on any other subject it is refused (400 "fingerprint doesn't apply
to an OVERTIME request.").

**Response:** `ApiResponse<AttendanceApprovalQueueItemResponse>` (§3.8) — the decision and the day after the
change. **Status: 200 OK.**

What happens:
- The decision becomes `APPROVED`, with you as `decidedBy` (never `SELF_APPROVED` — that only happens when
  recording, §2.3). For overtime and units the approved figure is saved as `approvedMinutes` /
  `approvedUnits`; the day's own `overtimeMinutes` / `unitsCompleted` keep the recorded values, and payroll pays
  the approved ones (§4.6).
- A forgotten check-out with a different `checkOutAt`: the day's check-out moves, and the change is logged as an
  attendance adjustment (`check_out_at`, old and new value, you as `changedBy`, no reason — §3.3). The answer
  below doesn't carry adjustments: read it back with `GET /api/v1/admin/attendance/{attendanceId}/history`
  (§4.2). `checkOutPrefilled` stays `true`. Sending the time already on file changes nothing.
- Once nothing that holds the whole day waits for a decision (a manual entry, a forgotten check-out, a late
  arrival, a normal day, and on Piece Rate the units), the day is final: the trial clock counts it, and payroll
  credits it in the background moments later (since step 1h-3, §2.4); from then on its attendance is locked. A
  pending `OVERTIME` or `WEEK_OFF_WORK` decision doesn't hold the day back: approving it adds only that extra
  credit (`OVERTIME` / `WEEK_OFF_WORK`), in the background too, also on a day already credited.
- **A `CORRECTION`** (since step 2a-2): the corrected facts are written to the day and payroll posts the pay
  difference as `CORRECTION` credits, in one transaction ("What approving a correction does", §4.8). The answer
  carries `correction.posted` (§3.8) and shows the day as corrected. **A retry is safe** (AS-58): approving a
  correction that is already `APPROVED` or `SELF_APPROVED`, and still the day's current one, answers 200 with
  the same item, `correction.posted` included, and checks and writes nothing.

Refused, in this order:
1. Unknown `approvalId` → 404 "Attendance request not found".
2. No longer pending → 422 "This request is no longer waiting for a decision (it is APPROVED)." (already
   decided, self-approved, approved by the system on billing day — `SYSTEM_APPROVED`, §2.2 — or retired before
   anyone decided it — `CANCELLED`). An approved correction gets the retry answer above instead; a rejected,
   cancelled or replaced one gets this 422.
3. On a day already credited to payroll, any request other than `OVERTIME`, `WEEK_OFF_WORK` or `CORRECTION`
   (since step 1h-3, AP-6, §2.4; `CORRECTION` since step 2a-2) → `422 DAY_CREDITED` "The shift of 5 Dec 2026 is
   already credited to payroll, so this request can't be decided any more: on a credited day only overtime,
   week-off work and correction requests can still be approved or rejected. To change anything else, send a
   correction request for the day."
4. You made it → 422 "You made this request, so a different admin must decide it." (not for
   `FORGOTTEN_CHECKOUT`, §2.3).
5. A field of another subject → 400, e.g. "approvedUnits doesn't apply to an OVERTIME request." or "A
   MANUAL_ENTRY request is approved as it is: approvedMinutes, approvedUnits and checkOutAt don't apply." Since
   step 2a-2 also `fingerprint` on a subject other than `CORRECTION` ("fingerprint doesn't apply to a
   MANUAL_ENTRY request."), and a figure on a `CORRECTION` ("A CORRECTION request is approved as it is:
   approvedMinutes, approvedUnits and checkOutAt don't apply.").
6. Out of range → 400 "approvedMinutes must be between 1 and the 120 minutes recorded; reject the overtime to
   pay none." / "approvedUnits must be between 0 and the 40 units recorded."; for a forgotten check-out 422 "A
   forgotten check-out must be between the check-in (09:05 on 5 Dec 2026) and the shift end (18:00 on 5 Dec
   2026)." — or, when the assignment ended before the shift end, "A forgotten check-out must be between the
   check-in (09:00 on 1 Dec 2026) and the moment the assignment ended (14:00 on 1 Dec 2026)."
7. A `CORRECTION` (since step 2a-2): no `fingerprint` → 400 "A correction is approved with the fingerprint of
   the preview you reviewed (fingerprint)."; then the request is checked again against the day as it stands now
   (§4.8, the checker's preview, item 4): a paid leave day, the facts' shape, a face-verified punch it would
   change, overtime minutes outside the limits, another request of the day waiting → 422; payroll's own
   refusals → 422; amounts that changed since your preview → `409 CONFLICT` "The amounts changed since they
   were reviewed (the month was released, or another change reached this day). Review the correction again."
   Nothing is written: preview again and approve with the new `fingerprint`. Last (since wallet slice 3), under
   the worker's wallet lock: a correction that would take the worker's wallet Available below zero, or further
   below it → 422 `CORRECTION_MAKES_BALANCE_NEGATIVE` (§1), and nothing is written. The request stays pending:
   approve it later, once the worker's Available covers it. The preview's `balanceImpact` (§3.9) warns first.

Example — approve 90 of 120 overtime minutes: `POST .../approvals/b1111111-.../approve` with
`{ "approvedMinutes": 90 }` →

```jsonc
{
  "success": true,
  "data": {
    "approval": { "id": "b1111111-...", "attendanceId": "c1111111-...", "subject": "OVERTIME", "status": "APPROVED",
                  "requestedAt": "2026-12-05T14:30:00Z", "requestedMinutes": 120, "approvedMinutes": 90,
                  "decidedBy": { "id": "uuid", "name": "Priya Sharma", "userType": "ADMIN" },
                  "decidedAt": "2026-12-06T16:02:00Z", "overdue": false },
    "vacancyApplicationId": "uuid", "vacancyId": "uuid", "companyId": "uuid", "workerId": "uuid",
    "workerCode": "W-10234", "workerName": "Asha Devi", "attendanceDate": "2026-12-05",
    "attendanceStatus": "PRESENT", "entryMethod": "ONLINE_PUNCH",
    "checkInAt": "2026-12-05T03:28:00Z", "checkOutAt": "2026-12-05T14:30:00Z",
    "checkOutPrefilled": false, "overtimeMinutes": 120
  }
}
```

| Code | HTTP | Why |
|---|---|---|
| `VALIDATION_ERROR` | 400 | Bean Validation: `approvedMinutes` 0 or negative, `approvedUnits` negative or with more than 2 decimals, a trailing zero counting as one, and since step 2a-2 a `fingerprint` that isn't 64 lower-case hexadecimal characters (`fieldErrors`; a caller that doesn't come through HTTP gets the service's own "approvedUnits can have at most 8 digits before the decimal point and 2 after it." / "fingerprint must be the 64 lower-case hexadecimal characters of the preview you reviewed."); a field that doesn't apply to the subject (`fingerprint` included); a `CORRECTION` without `fingerprint`; minutes or units out of range; a malformed `approvalId`. |
| `MALFORMED_REQUEST` | 400 | A body that isn't valid JSON (no body at all is fine). |
| `RESOURCE_NOT_FOUND` | 404 | Unknown `approvalId`. |
| `BUSINESS_RULE_VIOLATION` | 422 | No longer pending; your own request; a forgotten check-out time outside the range from the check-in to the day's limit; since step 2a-2, a `CORRECTION` the day no longer allows or that payroll refuses (item 7, §4.8). |
| `DAY_CREDITED` | 422 | A request other than overtime, week-off work or a correction on a day already credited to payroll (item 3, since step 1h-3). |
| `CORRECTION_MAKES_BALANCE_NEGATIVE` | 422 | Since wallet slice 3: a `CORRECTION` that would take the worker's wallet Available below zero, or further below it (item 7). Nothing is written. |
| `CONFLICT` | 409 | Since step 2a-2: a `CORRECTION` whose amounts changed since your preview (item 7) — "The amounts changed since they were reviewed (the month was released, or another change reached this day). Review the correction again." Nothing is written: preview again and approve with the new `fingerprint`. Otherwise rare: a concurrent write hit the optimistic lock. Approve and reject lock the day, then the decision, so two admins deciding the same day normally just wait for each other; the second one then gets the 422 "no longer waiting" above (or, for a correction the first one approved, the 200 retry answer). |

#### POST `/api/v1/admin/attendance/approvals/{approvalId}/reject`

**Permission:** `attendance.approve`

**Request:** `RejectAttendanceRequest` (§3.8) — `reason`, **required**, 1 to 500 characters counted after the
spaces at either end are trimmed (a 500-character reason with a trailing newline is accepted); the trimmed text
is saved as `rejectReason` (plan §18 AJ-14, AO-12, AO-20). **Response:**
`ApiResponse<AttendanceApprovalQueueItemResponse>` — `approval.status: "REJECTED"` with `rejectReason`, and the
day after the change. **Status: 200 OK.**

What a rejection does:

| Subject | Effect |
|---|---|
| `MANUAL_ENTRY` | The day becomes an absence: `ABSENT_EXCUSED` when a leave application that isn't rejected (pending, approved or silently approved — the close-out's rule) covers it, otherwise `ABSENT_UNEXCUSED`. **On one of the assignment's week-off days it becomes `WEEK_OFF` instead** (since step 1h-3, AP-3): an unworked week-off, never an absence and nothing toward the auto-exit; a Salary vacancy pays it as a day off (`SALARY_DAY`, with the row's id as `attendanceId`) at the next payroll sweep, not at once (§4.6), and other vacancy types pay nothing for it. Its check-in, check-out, overtime and units are cleared (`entryMethod` stays `MANUAL`), and its other current decisions are retired (pending ones → `CANCELLED`). An unexcused absence is checked against the auto-exit (`AUTO_EXIT_ABSENCE_DAYS` unexcused absences in a row ends the assignment), as in the close-out. The entered times stay on the decision; an admin may enter a corrected entry for the day (§4.2). (AN-2, AO-7) **Refused while the day has a face-verified check-out** (below, AO-17). |
| `LATE_ARRIVAL`, `NORMAL_DAY` | Nothing changes on the day: it is paid for the time worked, and the rejection with its reason stays as a flag (AJ-14, AN-3). |
| `OVERTIME` | No overtime is paid; the day stays paid. |
| `WEEK_OFF_WORK` | The day's hours are paid; the week-off extra (`WEEK_OFF_WORK` credit) isn't. |
| `UNITS` | 0 units are paid; the minimum-wage top-up still applies when `PIECE_RATE_MIN_WAGE_TOP_UP` is On (AN-4). |
| `CORRECTION` (since step 2a-2) | Nothing changes: the day keeps its credited facts and pay, and the request keeps your reason (AS-13). Payroll isn't asked again. The maker may submit a new correction of the day. |
| `FORGOTTEN_CHECKOUT` | Refused — 422 "A forgotten check-out can't be rejected: approve it, moving the check-out earlier if the worker left before the shift end." |

Refused, in this order:
1. `reason` missing or blank → 400 with `fieldErrors` (Bean Validation); longer than 500 characters once
   trimmed → 400 "The reason can be at most 500 characters." (no `fieldErrors`, AO-20).
2. Like approve: unknown `approvalId` → 404, no longer pending → 422 (an approved correction too: approve's 200
   retry answer doesn't apply to reject), on a day already credited to payroll any request other than
   `OVERTIME`, `WEEK_OFF_WORK` or `CORRECTION` → `422 DAY_CREDITED` (since step 1h-3, the same message;
   `CORRECTION` since step 2a-2), your own request → 422.
3. A `FORGOTTEN_CHECKOUT` → 422 (the table above).
4. A `MANUAL_ENTRY` whose day has a **face-verified check-out** (the worker checked out by face on a day entered
   by hand without a check-out) → 422 "This day has a face-verified check-out (18:07 on 5 Dec 2026), so the
   worker was there and the manual entry can't be rejected. To correct its check-in, enter the day again without
   a check-out (the face check-out stays), then decide that entry." Rejecting would make the day an absence and
   erase the punch for good (plan §18 AO-17). The new entry (§4.2 rule 7: no `checkOutAt`, or the same minute
   as the face check-out) opens a new `MANUAL_ENTRY` decision with the exact punch time as `enteredCheckOutAt`;
   decide that one (it can't be rejected either while the face check-out is on file). The queue item doesn't
   carry the face flag: `GET /api/v1/admin/attendance/{id}` (§4.1) shows it as `checkOutFaceVerified` (§7 item
   14).

Example — reject a manual entry: `POST .../approvals/b2222222-.../reject` with
`{ "reason": "The worker was not on site that day." }` → `data.approval` `{"status": "REJECTED", "rejectReason":
"The worker was not on site that day.", "enteredCheckInAt": ..., "enteredCheckOutAt": ..., "decidedBy": {...}}`,
`data.attendanceStatus: "ABSENT_UNEXCUSED"` (no leave covers the day), `data.entryMethod: "MANUAL"`, and
`checkInAt` / `checkOutAt` left out. On one of the assignment's week-off days the same rejection answers
`data.attendanceStatus: "WEEK_OFF"` (since step 1h-3).

**Payroll** (since step 1h-3, §2.4): a rejection that leaves nothing pending that holds the day makes the day
final, and payroll credits what it pays in the background moments later: the hours after a rejected late
arrival, normal day or week-off work (without the week-off extra), the day without its overtime after a
rejected overtime, 0 units (plus the top-up when it applies) after rejected units. A rejected manual entry pays
nothing (an absence), or, as `WEEK_OFF` on a Salary vacancy, a paid day off at the next sweep. A rejected
correction (since step 2a-2) changes nothing, so payroll isn't asked again (AS-13).

| Code | HTTP | Why |
|---|---|---|
| `VALIDATION_ERROR` | 400 | `reason` missing or blank (`fieldErrors`); longer than 500 characters once trimmed ("The reason can be at most 500 characters.", no `fieldErrors`, AO-20); a malformed `approvalId`. |
| `MALFORMED_REQUEST` | 400 | No body at all, or not valid JSON. |
| `RESOURCE_NOT_FOUND` | 404 | Unknown `approvalId`. |
| `BUSINESS_RULE_VIOLATION` | 422 | No longer pending; your own request; a forgotten check-out; a manual entry whose day has a face-verified check-out (AO-17). |
| `DAY_CREDITED` | 422 | As approve: a request other than overtime, week-off work or a correction on a day already credited to payroll (since step 1h-3). |
| `CONFLICT` | 409 | Rare: a concurrent write hit the optimistic lock, as for approve. A rejection posts nothing, so the correction's amounts 409 never happens here. |

#### POST `/api/v1/admin/attendance/approvals/bulk-approve`

**Permission:** `attendance.approve`

**Request:** `BulkApproveAttendanceRequest` (§3.8) — `approvalIds`, **1 to 200** (an id listed twice is
approved once). Each is approved **as it stands** — overtime and units in full, a forgotten check-out at the
pre-filled time (its limit, §2.1) — in its own transaction (plan §18 AO-6, AO-12). To allow fewer minutes or units, or an
earlier check-out, use the single approve.

**A `CORRECTION` is never approved here** (since step 2a-2, plan §18 AS-57): each one fails with "A correction
request is approved on its own, after reviewing its amounts: open it and approve it." The check comes right after
the request is found, before its status, so a decided correction fails with this message too. The other requests
still go through. Approve a correction on its own, with the `fingerprint` of the preview you reviewed (§4.7,
§4.8); leave `CORRECTION` rows out of a bulk selection.

**Response:** `ApiResponse<BulkActionResult>` (§3.7). **Status: 200 OK, always** — partial success is the normal
outcome. Each failure carries the message the single approve would give (e.g. "You made this request, so a
different admin must decide it.", "This request is no longer waiting for a decision (it is APPROVED).",
"Attendance request not found", or since step 1h-3 the `DAY_CREDITED` message for a request other than overtime,
week-off work or a correction on a day already credited to payroll — the message only, without the code), the
correction message above, or "Unexpected error; see the server logs." for anything unexpected.

```jsonc
// POST /api/v1/admin/attendance/approvals/bulk-approve
{ "approvalIds": ["b1111111-...", "b2222222-...", "b3333333-..."] }

// response
{ "success": true, "data": {
    "successCount": 2,
    "failures": [ { "id": "b2222222-...", "reason": "You made this request, so a different admin must decide it." } ]
} }
```

| Code | HTTP | Why |
|---|---|---|
| `VALIDATION_ERROR` | 400 | `approvalIds` missing or empty, more than 200, or a null id (`fieldErrors`). |
| `MALFORMED_REQUEST` | 400 | Missing/unparseable JSON body. |

---

### 4.8 Correction requests — `AdminAttendanceCorrectionController` (since step 2a-2)

**New in step 2a-2** (plan `docs/payroll-redesign-plan.md` §18 AS-43 to AS-61). Base path
`/api/v1/admin/attendance`, Swagger tag **Admin - Attendance Corrections**. A day already credited to payroll is
locked (§2.4) and changes only through a **correction request**: a maker previews and submits it; a second admin
(the checker) gets a fresh preview and approves or rejects it in the approvals queue (§4.7). On approval the
day's facts are written and payroll posts the pay difference as `CORRECTION` credits, in one transaction: a
saved credit never changes, a fix is a new credit, positive or negative (AS-2, AS-3; `docs/payroll-api.md`). The
shapes are in §3.9, the queue item's `correction` in §3.8, and who may do what in §2.3.

The flow:
1. The maker opens a credited day (`credited: true`, §3.4) and fills in the corrected facts and a reason.
2. **Preview** (`POST .../corrections/preview`): the day before and after, the pay difference, the months it is
   paid in, whether submitting approves it at once, and a `fingerprint`. Nothing is written.
3. **Submit** (`POST .../corrections`) with that `fingerprint`: the request is saved as a pending `CORRECTION`,
   or approved at once when the maker may self-approve (§2.3).
4. The checker finds it in the queue (`subject=CORRECTION`) and gets a **fresh preview**
   (`GET /approvals/{approvalId}/correction-preview`): the amounts as they stand now.
5. The checker **approves** it with that preview's `fingerprint` (`POST /approvals/{approvalId}/approve`,
   §4.7), or **rejects** it with a reason, which changes nothing.

**What a correction can change** (AS-45, AS-50, AS-52):
- a worked day's check-in and check-out (both are always sent);
- a Piece Rate day's units (left out: the day's approved units are kept);
- the approved overtime minutes, in Manual overtime mode (left out: 0). In Auto mode the corrected times decide
  them, by the check-out rule;
- or "absent": a working day becomes an absence (`ABSENT_EXCUSED` when a leave application that isn't rejected
  covers it, else `ABSENT_UNEXCUSED`, which counts toward the auto-exit), and one of the assignment's week-off
  days becomes `WEEK_OFF`. The day loses its times, recorded overtime and units.

It can't change a face-verified check-in or check-out (send it as the app shows it, to the minute, to keep it),
and a day with a face-verified punch can't become absent: the punch proves the worker was there (AS-46). A paid
leave day belongs to the leave flow, and there is no field for leave or festival work. A day that was never
credited isn't corrected: enter it normally (§4.2). There is no age limit (AS-19); the preview shows the day's
age (`dayAgeDays`) and the months the change is paid in (`paidInMonths`).

#### POST `/api/v1/admin/attendance/assignments/{assignmentId}/days/{date}/corrections/preview`

**Permission:** `attendance.manual_entry`

Path vars: `assignmentId` — the assignment (vacancy application) id; `date` — the attendance date,
`yyyy-MM-dd`. A date, not an attendance id: a credited Salary week-off may have no row yet (AS-53).

**Request:** `PreviewAttendanceCorrectionRequest` (§3.9) — `checkInAt` / `checkOutAt` (a worked day),
`unitsCompleted`, `overtimeMinutes`, `absent`, and `reason` (required).

**Response:** `ApiResponse<AttendanceCorrectionPreviewResponse>` (§3.9). **Status: 200 OK.** Writes nothing (a
credited Salary week-off with no row is previewed as an unworked `WEEK_OFF` day).

Refused, in this order:
1. Bean Validation (400 `VALIDATION_ERROR`, `fieldErrors`): `reason` missing, blank or over 500 characters as
   sent; `unitsCompleted` negative, or with more than 8 digits before the decimal point or 2 after it;
   `overtimeMinutes` negative. The service checks the reason and the signs again, for callers that don't come
   through HTTP: "reason is required: 1 to 500 characters once spaces at either end are removed." /
   "unitsCompleted cannot be negative." / "overtimeMinutes cannot be negative."
2. Unknown `assignmentId` → 404 "Vacancy application not found".
3. The date isn't one of the assignment's employed days → 422, with the manual entry's texts (§4.2 rule 4): the
   application was never accepted, the assignment ended as a day-1 no-show or has no working days, the date is
   outside its working days, or after the day it ended.
4. The day has no credit → 422 "1 Dec 2026 has no credit for this assignment, so there is nothing to correct:
   enter the day normally."
5. A paid leave day → 422 "1 Dec 2026 is a paid leave day; change it through the leave application, not a
   correction." (no code writes `ON_LEAVE_PAID` today, §5).
6. The facts' shape → 422, in this order:
   - `absent` with a time, units or minutes — "A day marked absent carries no times, units or overtime
     minutes.";
   - a worked day without both times — "A worked day needs both the check-in and the check-out.";
   - a check-out not after the check-in — "The check-out must be after the check-in.";
   - units on a vacancy that isn't Piece Rate — "Units apply only to Piece rate vacancies.";
   - minutes in Auto overtime mode — "The overtime mode is Auto, so the overtime minutes are worked out from
     the times: leave them out.";
   - a Piece Rate worked day with no approved units to keep (it was corrected to absent) and none sent — "A
     Piece Rate day needs its units: 1 Dec 2026 has none approved to keep, so send them."
7. A first entry's checks, for a worked day (AS-47), with the manual entry's texts (§4.2 rules 2 and 4 to 8): a
   time still to come (400 "Attendance can't be recorded for a time still to come."); a check-in not before the
   moment the assignment ended, or before the acceptance; a check-in outside the shift's check-in window; a
   check-out after the day stopped taking check-outs, or after the ending; on a day that was a forgotten
   check-out, a check-out after its limit (all 422). Units beyond their limits → 400 "unitsCompleted can have
   at most 8 digits before the decimal point and 2 after it."
8. Face-verified punches (AS-46) → 422: "1 Dec 2026 has a face-verified punch, which proves the worker was
   there, so it can't be corrected to absent." / "The check-in at 09:02 on 1 Dec 2026 was verified by face, so
   a correction can't change it." (the check-out the same way).
9. Manual overtime mode, minutes above 0 (AS-50) → 422: a vacancy that doesn't pay overtime — "This vacancy
   doesn't pay overtime; send 0 or leave the minutes out."; more than the time after the shift end — "The
   overtime can be at most 45 minutes: the time from the shift end to the check-out."; fewer than the "starts
   after" minimum — "Overtime counts only from 30 minutes after the shift end; send 0 for none."
10. Another request of the day waiting (AS-49) → 422 "1 Dec 2026 has an overtime request waiting for a
    decision. Decide it first, then correct the day." (named with its article: a manual entry, a forgotten
    check-out, a late arrival, a normal day, an overtime, a week-off work or a units request). A pending
    correction doesn't count: a new one replaces it.
11. Nothing changes (AS-48) → 422 "These are the day's current facts, so there is nothing to correct." (both
    days not worked, or the same times to the minute, the same paid units and, in Manual mode, the same paid
    overtime minutes).
12. Payroll's own refusals → 422 (payroll writes dates as `01-Dec-2026`), for example:
    - "The festival work credit of 01-Dec-2026 can't be corrected yet: payroll doesn't work out festival pay,
      so correcting the day would reverse it. Nothing was changed." (AS-37);
    - "The vacancy's pay terms for 01-Dec-2026 changed after the day was paid, so it can't be corrected."
      (AS-29);
    - "The statutory rules for 01-Dec-2026 changed after the day was paid in a way a correction can't follow (a
      category started or stopped applying), so it can't be corrected." (AT-7, since step 2a-3, on Azure dev since
      26 Dec 2026. It replaces "… changed after the day was paid (a late government notice), so it can't be corrected
      until arrears for that notice exist.": a day whose rates a late notice changed is now corrected under the
      statutory versions it was last priced under, the notice's once its arrears are posted);
    - "The day credit of 01-Dec-2026 can't be worked out again exactly from what it saved, so it can't be
      corrected safely. Nothing was changed." (AS-5; since step 2a-3 also when one of its saved statutory lines
      isn't on the rate row of the statutory versions it was paid under);
    - "Can't work out the corrected day credit for 01-Dec-2026: " and the engine's reason.

```jsonc
// POST /api/v1/admin/attendance/assignments/a1111111-.../days/2026-12-01/corrections/preview
{ "checkInAt": "2026-12-01T03:30:00Z", "checkOutAt": "2026-12-01T12:30:00Z", "overtimeMinutes": 0,
  "reason": "The worker stayed until 18:00 to finish the order." }

// → 200: { "success": true, "data": { /* the AttendanceCorrectionPreviewResponse example of §3.9 */ } }

// the day's own facts sent back unchanged → 422
{ "success": false, "error": { "code": "BUSINESS_RULE_VIOLATION",
    "message": "These are the day's current facts, so there is nothing to correct.",
    "timestamp": "2026-12-25T05:35:00Z", "traceId": "..." } }
```

| Code | HTTP | Why |
|---|---|---|
| `VALIDATION_ERROR` | 400 | Bean Validation (item 1, `fieldErrors`); a time still to come or units beyond their limits (item 7); a malformed `assignmentId` or `date` ("Invalid value for parameter 'date'"). |
| `MALFORMED_REQUEST` | 400 | No body, or not valid JSON. |
| `RESOURCE_NOT_FOUND` | 404 | Unknown `assignmentId`. |
| `BUSINESS_RULE_VIOLATION` | 422 | Items 3 to 12 (but for item 7's two 400s). |

#### POST `/api/v1/admin/attendance/assignments/{assignmentId}/days/{date}/corrections`

**Permission:** `attendance.manual_entry`

Path vars as the preview.

**Request:** `SubmitAttendanceCorrectionRequest` (§3.9) — the same facts and `reason` as the preview, plus
`fingerprint` (required): the `fingerprint` of the preview you reviewed.

**Response:** `ApiResponse<AttendanceApprovalQueueItemResponse>` (§3.8) — the request as the approvals queue
shows it, with `correction`. **Status: 200 OK.**

Refused, in this order (every refusal writes nothing):
1. The preview's 400s (its item 1), and a missing or malformed `fingerprint` (400: `fieldErrors` over HTTP; the
   service's own text "fingerprint must be the 64 lower-case hexadecimal characters of the preview you
   reviewed.").
2. The preview's items 2 to 12; from item 4 on they are checked under the day's locks.
3. The amounts changed since your preview (a month was released, or another change reached the day) →
   `409 CONFLICT` "The amounts changed since they were reviewed (the month was released, or another change
   reached this day). Review the correction again." Preview again and submit with the new `fingerprint`.
4. Since wallet slice 3, only when the submit approves itself (§2.3): posting it would take the worker's wallet
   Available below zero, or further below it → 422 `CORRECTION_MAKES_BALANCE_NEGATIVE` (§1). Nothing is saved, not
   even the request. A submit that waits for a checker is not checked here: its approval is (§4.7, item 7). The
   preview's `balanceImpact` (§3.9) warns first.

What it saves:
- A credited Salary week-off with no attendance row first gets the unworked `WEEK_OFF` row its paid day off
  stands for, so the request has a day to belong to (AS-53). It moves no money, and it stays if the request is
  rejected.
- A `CORRECTION` request (§2.2) with you as `requestedBy`: the facts asked for, the day's prior facts, the
  reason, the fingerprint and the previewed gross and net change (`correction`, §3.8). It replaces any pending
  correction of the day, which becomes `CANCELLED` (AS-49).
- When you may self-approve (§2.3: no other active admin holds `attendance.approve`, the gross change is at most
  ₹5,000.00 either way, also with the day's earlier self-approved corrections added, and nothing new becomes
  payable), it is `SELF_APPROVED` at once and applied in this same
  call ("What approving a correction does", below): the answer carries `correction.posted`. Otherwise it is
  `PENDING`, and the day stays paid as it was until a checker approves it. A pending correction holds nothing
  (§2.2), and billing day never approves it (AS-17).

```jsonc
// POST /api/v1/admin/attendance/assignments/a1111111-.../days/2026-12-01/corrections
{ "checkInAt": "2026-12-01T03:30:00Z", "checkOutAt": "2026-12-01T12:30:00Z", "overtimeMinutes": 0,
  "reason": "The worker stayed until 18:00 to finish the order.", "fingerprint": "7c4a8d09ca37..." }

// → 200: waiting for a checker
{ "success": true, "data": {
    "approval": { "id": "b5555555-...", "attendanceId": "c5555555-...", "subject": "CORRECTION",
                  "status": "PENDING",
                  "requestedBy": { "id": "uuid", "name": "Priya Sharma", "userType": "ADMIN" },
                  "requestedAt": "2026-12-25T05:40:00Z", "overdue": false },
    "vacancyApplicationId": "a1111111-...", "vacancyId": "uuid", "companyId": "uuid", "workerId": "uuid",
    "workerCode": "W-10234", "workerName": "Asha Devi", "attendanceDate": "2026-12-01",
    "attendanceStatus": "PRESENT", "entryMethod": "MANUAL",
    "checkInAt": "2026-12-01T03:30:00Z", "checkOutAt": "2026-12-01T11:30:00Z",   // the day as it is now
    "checkOutPrefilled": false,
    "correction": {
      "reason": "The worker stayed until 18:00 to finish the order.",
      "corrected": { "checkInAt": "2026-12-01T03:30:00Z", "checkOutAt": "2026-12-01T12:30:00Z",
                     "overtimeMinutes": 0, "absent": false },
      "prior": { "status": "PRESENT", "checkInAt": "2026-12-01T03:30:00Z", "checkOutAt": "2026-12-01T11:30:00Z",
                 "overtimeMinutes": 0, "absent": false },
      "previewGrossChange": 88.888889, "previewNetChange": 88.888889,
      "previewFingerprint": "7c4a8d09ca37...", "dayAgeDays": 24
      // posted: left out while it waits
    }
} }
```

| Code | HTTP | Why |
|---|---|---|
| `VALIDATION_ERROR` | 400 | As the preview, plus `fingerprint` missing or not 64 lower-case hexadecimal characters. |
| `MALFORMED_REQUEST` | 400 | No body, or not valid JSON. |
| `RESOURCE_NOT_FOUND` | 404 | Unknown `assignmentId`. |
| `BUSINESS_RULE_VIOLATION` | 422 | As the preview. |
| `CORRECTION_MAKES_BALANCE_NEGATIVE` | 422 | Since wallet slice 3: a self-approving submit that would take the worker's wallet Available below zero, or further below it (item 4). Nothing is saved. |
| `CONFLICT` | 409 | The amounts changed since the preview whose `fingerprint` you sent. |

#### GET `/api/v1/admin/attendance/approvals/{approvalId}/correction-preview`

**Permission:** `attendance.approve`

Path var `approvalId` — the correction request's id (`approval.id` in the queue).

**Response:** `ApiResponse<AttendanceCorrectionPreviewResponse>` (§3.9) — a fresh preview of the request's
facts against the day as it stands now, in the same shape as the maker's. **Status: 200 OK.** Writes nothing.
`selfApproval` is `{ "willSelfApprove": false }` (`waitsBecause` left out): you approve it. Approve with this
preview's `fingerprint` (§4.7). Its amounts can differ from the maker's (`correction.previewGrossChange`), for
example when a month was released in between: only the fresh one can be approved.

Refused, in this order:
1. Unknown `approvalId` → 404 "Attendance request not found".
2. A request that isn't a correction → 422 "Only a correction request has a correction preview."
3. One no longer pending (decided, cancelled, or replaced by a newer correction) → 422 "This correction is no
   longer waiting for a decision."
4. The day changed since the submit, so the request no longer applies → 422, with the preview's texts (its
   items 5, 6 and 8 to 10): a paid leave day, the facts' shape (a Piece Rate day with no units to keep, say), a
   face-verified punch it would change, overtime minutes outside the limits, another request of the day
   waiting. A first entry's checks and "nothing changes" aren't checked again: the facts passed them at the
   submit.
5. Payroll's own refusals → 422 (the preview's item 12).

It doesn't check who asks: the maker may look too, but approve refuses them (§2.3).

| Code | HTTP | Why |
|---|---|---|
| `VALIDATION_ERROR` | 400 | A malformed `approvalId`. |
| `RESOURCE_NOT_FOUND` | 404 | Unknown `approvalId`. |
| `BUSINESS_RULE_VIOLATION` | 422 | Not a correction; no longer pending; the day changed so the request no longer applies; payroll's own refusals. |

#### What approving a correction does

A checker's approve (§4.7) and a self-approved submit do the same, in one transaction, in this order (plan §18
AS-56, AS-59 to AS-61). A refusal on the way rolls everything back.

1. The request is checked again against the day as it stands now (the checker's preview, item 4).
2. The corrected facts are written to the day:
   - a worked day gets its check-in and check-out, status `PRESENT`, and the overtime minutes the corrected
     times record (by the check-out rule). A changed time is marked as entered by hand: `entryMethod` becomes
     `MANUAL` (also on an `ONLINE_PUNCH` day whose face-verified time it keeps) and `recordedBy` the maker
     (AS-60). `checkOutPrefilled` is kept: a day that was a forgotten check-out stays capped at its limit for every
     later correction too (AS-47). A correction that changes only the units or the overtime minutes keeps the entry
     method;
   - changed Piece Rate units: the day's `unitsCompleted`, and a decided `UNITS` decision;
   - Manual overtime mode, when the corrected times record overtime: a decided `OVERTIME` decision for the
     recorded minutes, approved for the correction's minutes, or rejected with "Corrected to no overtime: " and
     the reason when they are 0 (the day's current one is kept when it already says exactly that). Otherwise
     (Auto mode, or no overtime recorded) the day's `OVERTIME` decision is retired, and the recorded minutes are
     paid as after any check-out;
   - a week-off newly worked in Manual week-off mode opens a `WEEK_OFF_WORK` request, self-approved by the rule
     a manual entry uses (§2.3); otherwise it waits in the queue, and its extra credit follows its approval;
   - "absent": the day becomes the absence (or `WEEK_OFF`) the preview showed, loses its times, recorded
     overtime and units, and its current decisions are retired except `WEEK_OFF_WORK` (AS-52). A Salary
     week-off corrected to absent keeps its paid day off and loses only its week-off work (AS-38). The uniform's
     first free unlock is never taken back (AS-52).

   The new decided decisions have the maker as `requestedBy` and the approver as `decidedBy` (§2.2).
3. The request becomes `APPROVED` with you as `decidedBy` (a self-approved one is already `SELF_APPROVED`).
4. Payroll posts the difference with the reviewed `fingerprint`: one `CORRECTION` credit per credit whose
   amounts change, in its month and state (AS-6, AS-7), and an audit record with the reason, the maker, the
   approver, whether it was self-approved, and a short change summary (AS-61). Examples: "Check-out 17:00 →
   18:00", "Check-out 17:00 → 18:00; overtime 0 → 60 min", "Marked absent (was 09:00–17:00)", "Marked as an
   unworked week-off (was 09:00–17:00)", "Worked 09:00–17:00 (was an unworked week-off)", "Units 40 → 44"
   (times in India time; "Facts unchanged" when nothing changed). Amounts that changed since the preview give
   `409 CONFLICT`, and nothing is written. A negative `RELEASED` correction is recorded "to recover"
   (`toRecover`, AS-10); since wallet v1 it lowers what the worker can withdraw (their wallet's Available,
   `docs/wallet-api.md` §9), and one that would take Available below zero is refused with 422
   `CORRECTION_MAKES_BALANCE_NEGATIVE`, checked after the `409`, before anything is written. A day forfeited by a failed unpaid trial gets no correction credit: only
   its attendance changes, and the preview lists it in `notCorrected` (AS-15, AS-54).
5. One attendance adjustment per changed field (AS-59): `check_in_at`, `check_out_at` (times as ISO instants),
   `status`, `units_completed`, `overtime_minutes` (the units and minutes the day pays); a missing value is
   written `none`. `changedBy` is the approver (the maker when self-approved) and `reason` the correction's
   reason. Read them with `GET /{attendanceId}/history` (§4.2).
6. The day is offered to payroll again when it is final, so a credit type the day newly needs
   (`newCreditTypes`: overtime that a later check-out first earns, say) is made by the normal crediting moments
   later, in its own month and state (AS-33). This is skipped when payroll left a forfeited credit as it was.
7. The assignment's settled mark moves back to the day before (§2.4). A day corrected to `ABSENT_UNEXCUSED` is
   checked against the auto-exit (`AUTO_EXIT_ABSENCE_DAYS` unexcused absences in a row ends the assignment), as
   after a rejected manual entry.
8. On a Salary assignment (since step 2b), `SalaryMonthChangedEvent` is published, so after the commit payroll checks
   the day's month's Fixed month-end adjustment again (`docs/payroll-api.md`); nothing in the response changes.

Nobody is notified yet (AS-18).

```jsonc
// 1. the checker's fresh preview
// GET /api/v1/admin/attendance/approvals/b5555555-.../correction-preview
// → 200: as the §3.9 example, with "selfApproval": { "willSelfApprove": false }

// 2. approve with its fingerprint
// POST /api/v1/admin/attendance/approvals/b5555555-.../approve
{ "fingerprint": "7c4a8d09ca37..." }

// → 200: the queue item, now APPROVED, the day as corrected, and what payroll posted
{ "success": true, "data": {
    "approval": { "id": "b5555555-...", "attendanceId": "c5555555-...", "subject": "CORRECTION",
                  "status": "APPROVED",
                  "requestedBy": { "id": "uuid", "name": "Priya Sharma", "userType": "ADMIN" },
                  "requestedAt": "2026-12-25T05:40:00Z",
                  "decidedBy": { "id": "uuid", "name": "Arjun Mehta", "userType": "ADMIN" },
                  "decidedAt": "2026-12-25T06:10:00Z", "overdue": false },
    "attendanceDate": "2026-12-01", "attendanceStatus": "PRESENT", "entryMethod": "MANUAL",
    "checkInAt": "2026-12-01T03:30:00Z", "checkOutAt": "2026-12-01T12:30:00Z",
    "correction": { /* as in §3.8, with "posted" */ }
    // the other queue-item fields as in the submit example
} }

// the fingerprint of an older preview (December was released in between, say) → 409; nothing is written
{ "success": false, "error": { "code": "CONFLICT",
    "message": "The amounts changed since they were reviewed (the month was released, or another change reached this day). Review the correction again.",
    "timestamp": "2026-12-25T06:10:00Z", "traceId": "..." } }
```

---

## 5. Enum & state-machine reference

| Enum | Values | Where it's used |
|---|---|---|
| `AttendanceStatus` | `PRESENT`, `ON_LEAVE_PAID`, `ABSENT_EXCUSED`, `ABSENT_UNEXCUSED`, `WEEK_OFF` | `status` on every attendance row (`attendanceStatus` in a queue item). Check-in and manual entry produce `PRESENT`. `ABSENT_EXCUSED` / `ABSENT_UNEXCUSED` are written by the absence close-out, which (since payroll step 1f) runs as the first step of the payroll sweep (§4.6; every night at 01:00 since step 1h-4, §2.5), and since step 1h-2 by a rejected manual entry (§4.7), and since step 2a-2 by a correction to absent (§4.8). `WEEK_OFF` (since step 1h-3, §2.4) is written by a manual entry rejected on one of the assignment's week-off days and, since step 2a-2, by a correction (a worked week-off corrected to absent, or the row a correction request creates for a credited Salary week-off with no row, §4.8): an unworked week-off, never an absence. `ON_LEAVE_PAID` is never written by anything today. Only `PRESENT` rows earn pay for work; a Salary week-off, with no row or a `WEEK_OFF` row, is paid as a day off by the sweep (§4.6). |
| `EntryMethod` | `ONLINE_PUNCH`, `MANUAL`, `SYSTEM_DERIVED` | `entryMethod`. `ONLINE_PUNCH` is never overwritten by a manual entry or the forgotten-checkout flag (§4.2); since step 2a-2 an approved correction that changes a time stamps `MANUAL`, also on an `ONLINE_PUNCH` row whose face-verified time it keeps (§4.8, AS-60); `MANUAL` is re-stamped on every manual entry and stays on a rejected one; `SYSTEM_DERIVED` marks the absence rows the close-out writes (first step of the payroll sweep, §4.6). |
| `ApprovalSubject` | `MANUAL_ENTRY`, `FORGOTTEN_CHECKOUT`, `LATE_ARRIVAL`, `NORMAL_DAY`, `OVERTIME`, `WEEK_OFF_WORK`, `UNITS`, `CORRECTION` (since step 2a-2) | `approval.subject` — what a decision is about (§2.2). The first four hold the day; `CORRECTION` (a correction of a day already credited to payroll, §4.8) holds nothing, and is never approved by the system or in bulk. Only `FORGOTTEN_CHECKOUT` can't be rejected. Replaces the old `ApprovalReason` enum. |
| `ApprovalStatus` | `PENDING`, `APPROVED`, `SELF_APPROVED`, `SYSTEM_APPROVED`, `REJECTED`, `CANCELLED` | `approval.status` (§2.2). `PENDING` → `APPROVED` / `SELF_APPROVED` / `REJECTED` / `SYSTEM_APPROVED` (written since step 1h-4 by the billing-day approvals: a request still pending from an earlier month, approved as it stands, `decidedBy` "System", §2.2; never on a `CORRECTION`, since step 2a-2); `PENDING` → `CANCELLED` when retired before anyone decided it (replaced by a newer request, or no longer applying — §2.2); a decided status never changes again. The old `NOT_REQUIRED` / `PENDING_APPROVAL` values are gone — a day that needs nothing simply has `approvals: []`. (Payroll deductions keep their own, unrelated approval status, `docs/payroll-api.md`.) |
| `ApprovalMode` | `AUTO`, `MANUAL` | `lateArrivalApprovalMode` / `overtimeApprovalMode` / `weekOffWorkApprovalMode` / `normalDayApprovalMode` on the company setting (§4.1). Platform default `AUTO`, except overtime `MANUAL` (since step 1h-2). |
| `LeaveApplicationStatus` | `PENDING`, `APPROVED`, `REJECTED`, `SILENTLY_APPROVED` | `status` on a leave application. `SILENTLY_APPROVED` is kept distinct from `APPROVED` so the ledger can always tell an explicit decision apart from "nobody ever looked at it". Since step 1h-4 the nightly job writes it at 01:00 for every application still `PENDING` whose leave date has passed, with no `decidedBy` / `decidedAt` (§4.5). |

---

## 6. DTO reuse pattern in this module

This codebase's locked standard: a list and a single-get endpoint normally **share** one response DTO,
unless a heavier per-row cost justifies a split Summary/full pair. This module uses **both** patterns, in
different places — reported exactly as found, not assumed either way:

- **Genuinely shared:** `AttendanceReportRowResponse` backs *both* `GET /reports/daily` and
  `GET /reports/monthly` (§4.4) — one shape, no split, since every field (the current `approvals` included) is
  cheap to batch-resolve once per page/range. `LeaveApplicationResponse` likewise backs `POST /` (create),
  `POST /decide`, **and** `GET /` (list) — a three-way share, for the identical "cheap per page, not per row"
  reason. `AttendanceApprovalQueueItemResponse` backs the queue list **and** the approve/reject answers (§4.7),
  and since step 2a-2 the correction submit's answer too (§4.8). `AttendanceCorrectionPreviewResponse` (§3.9)
  backs both correction previews, the maker's and the checker's.
- **One decision shape everywhere:** `AttendanceApprovalResponse` is the decision in `approvals` (check-in,
  check-out, `GET /{id}`, report rows), in `ManualAttendanceResponse.approvalHistory`, and as `approval` in a
  queue item.
- **Genuinely split:** `GET /{id}` (§4.1) does **not** share a DTO with the report-listing endpoints. It
  deliberately returns the same heavier, raw-fact `AttendanceResponse` that check-in/check-out return (full
  GPS/face/device detail per side, no worker name/code resolved) — a real split from
  `AttendanceReportRowResponse`, historically because two independently-built halves of this module once
  modeled the same table differently, kept apart ever since "to avoid any ambiguity."
- **A third pattern, not quite either label:** `AttendanceReportRowResponse` is also embedded verbatim as
  the `row` field inside `ManualAttendanceResponse` (§3.3) — the heavier envelope every
  manual-entry/forgotten-checkout/units action returns, which adds the resolved `recordedBy` actor, the full
  `approvalHistory` and the adjustment audit trail. This *is* the "per-row cost justifies a split" case — a few
  extra lookups are acceptable for a single day, not for a whole report page. Since step 1h-2 this controller
  also has its own single-day `GET` returning that envelope, `GET /{attendanceId}/history` (§4.2): the reports
  list the light row, the history `GET` shows the full day.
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
2. **Resolved in step 1h-2: who approves a forgotten check-out.** It is still never self-approved, but the
   admin who flagged it may now approve it (plan §18 AO-3), so a single-admin platform is no longer stuck with
   a day nobody can approve. Still open: the spec wants the company *owner* to approve it, which needs the
   company portal (AO-14).
3. **Resolved in step 1h-2: who recorded and who decided a PIECE_RATE units figure.** The units decision is a
   `UNITS` entry in `approvals` with `requestedBy` (the recorder), `decidedBy` and `decidedAt`, and every
   earlier figure stays in `ManualAttendanceResponse.approvalHistory`.
4. **Two inconsistent "unknown parent id" status codes inside this same module:**
   `PUT /attendance/settings/{companyId}` maps an unknown `companyId` to `400 VALIDATION_ERROR`;
   `PUT /leave-applications/el-balance` maps an unknown `workerId`/`companyId` the same way — but
   `POST /leave-applications` maps an unknown `vacancyApplicationId` to `404 RESOURCE_NOT_FOUND`, which is
   how most other "unknown FK id" checks elsewhere in this codebase behave. Confirm which is "correct"
   before a frontend writes generic error-code handling that assumes one or the other.
5. **Resolved in step 1h-4: scheduled triggers for the on-demand processes** (plan §18 AJ-18; see §2.5). The
   nightly job (01:00, India time) now runs the payroll sweep every night — the absence close-out
   (`ABSENT_EXCUSED`/`ABSENT_UNEXCUSED` rows, day-1 no-shows and auto-exits), the Salary week-offs' paid days
   off, forfeiting a failed unpaid trial, settling assignments and crediting what the events left behind — after
   the leave silent approval (`SILENTLY_APPROVED`) and, once a month, the billing-day approvals
   (`SYSTEM_APPROVED`). An hourly job flags forgotten check-outs, and a job every 15 minutes retries a failed
   background credit (a restart no longer does). `POST /api/v1/admin/payroll/credits/sweep` (§4.6) stays as an
   optional "retry now". Still open: the nightly run's `problems[]` and `waiting[]` are shown nowhere (each
   problem goes to the server log, and only the counts are kept), so an admin sees them only by pressing "retry
   now". Confirm whether a screen should show the last nightly run's result.
6. **`DecideLeaveRequest.approved` is a plain `boolean` with no validation and isn't `@Valid`-checked.**
   Leaving the field out of the request JSON is not read as `false`: the request fails with
   `400 MALFORMED_REQUEST` "Request body is missing or malformed", which names no field, and Swagger doesn't
   mark the field required. Always send `true` or `false`. Confirm whether the error should name the field (a
   boxed `@NotNull Boolean`, as the payroll deduction decide has, answers `400 VALIDATION_ERROR` naming
   `approved`).
7. **Partly resolved in step 2a-2: `AttendanceAdjustment.reason`.** An approved correction's adjustments carry
   the correction's reason (§4.8). The other code path that logs an adjustment (an approver moving a forgotten
   check-out's time, §4.7) still has no reason field to fill it from, so its `reason` stays empty.
8. **The permission-catalog seeding of `attendance.view` is split across two migrations** written
   concurrently (one explicitly skips re-inserting it because it discovered the other migration already
   does) — flagged in that migration's own comment as needing explicit confirmation it was resolved
   correctly; worth a sanity check if the migration order is ever touched.
9. **Super-admin bypass detail:** this document's error-code table states the rule as actually implemented
   (literal authority `SUPER_ADMIN` only) because the authorization code read for this pass has no
   `"*"`-wildcard check anywhere — flagging in case a `"*"` authority is assigned somewhere in seed/role
   data and would silently never match.
10. **The queue has no "current only" filter (step 1h-2).** With a decided status (e.g. `REJECTED`) the list
    also returns decisions that are no longer current (e.g. a rejected manual entry that was entered again). The
    frontend can hide them by `approval.supersededAt`; confirm whether the backend should filter them instead.
11. **Resolved in step 1h-2: which leave excuses a rejected manual entry.** The close-out's rule (plan §18
    AO-7): a leave application that isn't rejected — pending, approved or silently approved — makes the absence
    `ABSENT_EXCUSED`, so a rejected entry and a missed day are treated alike (§2.2, §4.7).
12. **Resolved in step 1h-2: reading a day's full history.** `GET /{attendanceId}/history` (`attendance.view`,
    §4.2, plan §18 AO-16) returns the day with every decision ever made about it and every edit — including the
    adjustment written when an approver moves a forgotten check-out's time, which the approve answer (a queue
    item) doesn't carry.
13. **Resolved (decided 22 Dec, plan §18 AO-Q5): a day-1 no-show who did come.** A manual entry for an
    assignment that ended as a day-1 no-show stays refused (§4.2, AO-18). Undoing a no-show, if it is ever
    needed, would be an admin action of its own (for example, one that first checks whether the place was
    filled again).
14. **The queue item doesn't show a face-verified check-out (step 1h-2 review).** A manual entry whose day has
    one can't be rejected (§4.7, AO-17), but neither the queue item nor the report row carries
    `checkOutFaceVerified` — only `GET /{id}` (§4.1) does — so a Reject button can't be hidden up front; the
    frontend shows the 422 message instead. Confirm whether the queue item should carry the flag.
15. **An ending at the same moment as a punch or an entry (AO follow-up, plan §18 AO-Q3).** The ending flags
    the open days it can see once it is saved. A manual entry or a check-in saved just after that can leave a
    day open on an ended assignment (the check-in's second "still active" check after the face call makes this
    rare). Since step 1h-4 the hourly job is the backstop: it flags such a day at its next run, at most about an
    hour later; the flag action (§4.2) does it at once. The pre-fill is never before the check-in, so such a day
    is never paid extra. Two smaller points: an extension clash in the middle of a shift is pre-filled at a
    shift end still to come (approving it before then pays the same), and a check-out refused on an ended
    assignment with several open days names only the latest one.
16. **Assignments with no working day keep their slot (AO follow-up, plan §18 AO-Q4).** An assignment accepted
    after its vacancy's last shift (possible before direct assign started refusing it) has no working day: the
    close-out finds nothing to close on it (it still visits it on every run), it can never be a day-1 no-show, and
    nothing ends it, so it keeps counting in the vacancy's filled headcount — no code ends assignments at a
    vacancy's end yet (`VACANCY_ENDED` has no writer). Payroll credits nothing for it and settles it. Old
    development data can simply be wiped; decide whether such assignments should be ended automatically.
17. **`credited` is only on the report row (step 1h-3).** `AttendanceReportRowResponse.credited` (§3.4) — every
    report row, and the `row` of a day's detail — says whether a day is locked, but `AttendanceResponse`
    (check-in, check-out, `GET /{id}`) and the queue item (`AttendanceApprovalQueueItemResponse`) don't carry
    it, so a queue screen can't hide Approve / Reject up front on a credited day: it shows the `DAY_CREDITED`
    message instead (only overtime, week-off work and, since step 2a-2, correction requests can still be decided
    there). Confirm whether the queue item should carry it.
18. **Known limits of credits on events (step 1h-3, plan §18 AP-1, AP-4, AP-8):**
    - the answer of the request that makes a day final still says `credited: false`: the credit is made
      moments after it is saved, so re-fetch the day to show the lock;
    - a background credit that fails shows only in the server log (the request that made the day final has
      already succeeded); since step 1h-4 it is retried on its own (15 to 30 minutes later, then less and less
      often, 8 tries over about 16 hours), and the nightly run and "retry now" retry the day too, listing the
      reason in `problems[]` (§2.4);
    - Salary week-offs (with no row, or a `WEEK_OFF` row) are paid only by the sweep (every night since step
      1h-4, or "retry now"), so they appear after the next nightly run, not at once;
    - an entry or units saved in the same instant as an assignment's settlement can still go through; the day
      is then credited by its own background credit (on an unpaid trial that credit stays `HELD`, because the
      release or forfeit has already run).
19. **Earned Leave on a leave approval, awaiting the owner's confirmation (step 1h-4 review).** An approval,
    explicit or silent, draws 1 EL day only for a `SALARY` assignment's working day (§2.1, not a week-off) on
    which the worker was not `PRESENT`, and only when a whole EL day is left (§4.5,
    `POST /{leaveApplicationId}/decide`).
    Otherwise the leave is approved unpaid. Spec §7.6 says only that applied leave with an EL balance is filled
    from EL and paid; these three limits are the backend's reading, because the nightly job now approves
    applications after their date: a day that isn't a working day, or that the worker worked, has no absence to
    fill, and a part-day balance can't fill a whole day. Known limit: an EL day drawn by an approval made in
    advance is kept even if the worker then works that day. Confirm both with the owner.
20. **Resolved in step 2a-2: changing a day already credited to payroll** (plan §18 AS-43 to AS-66). A
    correction request (§4.8) changes a credited day's times, units or Manual-mode overtime minutes, or marks it
    absent; a second admin approves it with the fingerprint of a fresh preview, and payroll posts the difference
    as `CORRECTION` credits. Known limits:
    - new pay types (`newCreditTypes`: overtime a later check-out first earns, say) aren't priced in the
      preview: normal crediting makes them after the approval (AS-33), so the checker approves without seeing
      their amount, and a correction that makes one is never self-approved (§2.3);
    - nobody is notified of a correction (AS-18): it is data only until the notifications work;
    - there is no age limit: any credited day can be corrected, however old (AS-19; a limit may come with the
      lawyer's answer on record keeping);
    - a correction that lowers pay already released is recorded "to recover" (`toRecover`, AS-10); since wallet
      v1 it lowers what the worker can withdraw (`docs/wallet-api.md` §9), and since wallet slice 3 one that would
      take that below zero is refused (422 `CORRECTION_MAKES_BALANCE_NEGATIVE`);
    - refused until a later step: a day with a festival work credit (AS-37, until festival pay exists). A day whose
      statutory rates a late notice changed after it was paid is no longer refused since step 2a-3 (AT-7; on Azure dev
      since 26 Dec 2026); a day for which a statutory category started or stopped applying since still is.
21. **A correction's `reason` is counted before trimming over HTTP (step 2a-2).** The request's
    `@Size(max = 500)` counts the reason as sent, spaces at either end included, while the service and the
    reject reason (§4.7) count it after trimming. So a reason of 500 characters plus a trailing newline is
    refused on a correction and accepted on a rejection. Confirm whether the correction should count it after
    trimming too.
