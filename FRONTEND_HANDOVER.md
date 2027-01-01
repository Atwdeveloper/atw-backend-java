# ATW Backend: Frontend Handover (start here)

**Updated 30 Dec 2026** for the payroll redesign: Phase 1 (steps 1a to 1i), Phase 2 steps 2a-1 to 2b, 2d, 2e and 2f,
and the deduction fix.
Phase 1 has been on Azure dev since the deploy of 24 Dec 2026 (database version V80), and step 1h-4, the background jobs
(V81), since the same day. Step 1i, Salary money Pending and Released (V82), and step 2a-1, the correction engine
(V83, nothing visible on its own), followed with their deploys; step 1i **broke the credits and month close
screens** of the deployed `atw-admin` (1.2). Step 2a-2, attendance correction requests (V84), followed on 25 Dec
2026, ahead of its `atw-admin` changes: ship them soon (1.3). Step 2a-3, late-notice arrears (V85), followed on 26 Dec
2026 (1.4). Step 2b, the Fixed-mode month-end adjustment (V86), is built and tested 26 Dec 2026, on Azure dev since 26 Dec 2026, revision 0000085
(1.5). Step 2d, the impact previews, the change notices to companies and the minimum-wage date rules, is built and
tested 26 Dec 2026 (V87, V88), on Azure dev since 27 Dec 2026, revision 0000087 (1.6). Step 2e, a Super Admin's tool
to move running vacancies to a newer Pay Structure version or break a vacancy's lock (V89), is built and tested 27 Dec
2026, on Azure dev since 27 Dec 2026, revision 0000089 (1.7). The deduction fix (V96), a deduction tied to one
vacancy assignment with dates, a preview, a Stop button and carry-forward, is on Azure dev since 29 Dec 2026, revision
0000093, and **breaks the Deductions screen's create and bulk calls** (1.9). Step 2f, each company's festival calendar
and Festival Pay (V97), is built and tested 29 Dec 2026, on Azure dev since 30 Dec 2026, revision 0000094 (1.8). Step
2c, the month-end rounding (V98: a Round off line, "Provisional" figures until "Close fully", and `ROUNDING` credits),
is built and tested 30 Dec 2026, on Azure dev since 30 Dec 2026, revision 0000096, and breaks no screen (1.10).
Wallet v1, the worker wallet (V99, V100: a worker's Earnings, withdrawals an admin asks for and finance pays by hand,
the wallet settings and the workers below zero), is built, on Azure dev since 30 Dec 2026, and breaks no screen (1.11).
Steps 2g and 2h (V101: the minimum-wage report, and cancelling or shortening a vacancy for the company with its
Cancellation Compensation) are built and tested 30 Dec 2026 and break no screen (1.12).

This is the page the admin frontend team (`atw-admin`) reads first. It says what changed, where to try the API,
which document answers which question, and the rules every screen follows. The details live in the documents it
links to; this page does not repeat them. It replaces `docs/frontend-handover-update.md`, which is now archived.

**Contents**

1. Start here: what changed on 24 and 25 Dec 2026
2. Environments, Swagger and Postman
3. The documents map
4. Conventions every screen needs
5. After the deploy: Retry now and approvals
6. Not built yet: do not build
7. Backend follow-ups proposed, and the workaround for each
8. Swagger caveats
9. Reference: login and sessions
10. Reference: staff, roles, masterdata and the other modules

---

## 1. Start here: what changed on 24 and 25 Dec 2026

The backend has finished the payroll redesign Phase 1 (steps 1a to 1i) and Phase 2 steps 2a-1 to 2a-3, and has
built step 2b (on Azure dev since 26 Dec 2026, revision 0000085), step 2d (built and tested 26 Dec 2026 (V87, V88), on
Azure dev since 27 Dec 2026, revision 0000087) and step 2e (V89; on Azure dev since 27 Dec 2026, revision 0000089):

- **Pay Structures.** A vacancy's pay comes from the Pay Structure of its vacancy type. The company only fills in
  the values the structure leaves open (`payValues`), and publishing locks the vacancy's pay terms.
- **Statutory Components.** PF, ESIC and the other statutory rows are dated versions that a Super Admin manages.
- **Payroll Settings and Deduction Types.** The old payroll rates and settings are gone. Their statutory
  percentages moved to Statutory Components (above); Payroll Settings hold the other numbers, and Deduction Types
  the kinds of deduction.
- **Credits are lines.** A payroll credit has one earning line per Pay Structure component and one statutory line
  per statutory row, instead of fixed Basic/HRA/PF/ESIC columns.
- **The approvals queue.** Attendance requests wait in one queue. A second admin approves or rejects them
  (maker-checker), one at a time or in bulk.
- **Background crediting and the credited lock.** A day is credited to payroll a moment after it becomes final, and
  from then on its attendance is locked. Each credit has a payroll month (`payrollMonth`): the month it is paid in.
  Since step 2a-2 a credited day is changed through a correction request (below).
- **Background jobs (step 1h-4).** Timers now do on their own what used to wait for a person: every night they do
  Retry now's work, approve unanswered leave and, on billing day, the attendance requests still pending from earlier
  months; every hour they flag forgotten check-outs; and they retry failed background work (1.1).
- **Salary money Pending and Released (step 1i).** A credit's status is now its money state. Daily, Hourly and Piece
  Rate pay is Released at once; Salary pay waits as Pending until its month is released ("Release last month"; if
  nobody does it, the nightly job does on billing day) or the worker leaves. Month close is rebuilt around it (1.2).
- **Attendance correction requests (step 2a-2).** A day already credited to payroll can now be corrected. One admin
  asks for the change, with a reason, after previewing what it does to the pay; a second admin approves it. The
  approval posts `CORRECTION` credits, positive or negative, for the difference: nothing saved before changes. The
  pay slip gets a Corrections block, payroll gets a corrections list, and a worker whose month's net pay goes below
  zero is flagged until it is back at zero or more (1.3).
- **Late-notice arrears (step 2a-3, on Azure dev since 26 Dec 2026).** When a Super Admin saves a back-dated statutory
  rate change (a late government notice), payroll posts an arrears correction for every credit already made for its
  dates, by itself, and a new read-only view lists the notices and what was posted (1.4).
- **Fixed-mode month-end adjustment (step 2b, built, on Azure dev since 26 Dec 2026, revision 0000085).** When the Month days setting is Fixed
  (for example 26 days), an unpaid absence of a Salary worker costs salary ÷ 26 instead of salary ÷ the days in the
  month. Payroll posts the difference by itself as one signed "Month-end adjustment" credit per Salary assignment and
  month. With Calendar, the default and production's setting, nothing changes (1.5).
- **Impact previews and change notices (step 2d, built and tested 26 Dec 2026 (V87, V88), on Azure dev since 27 Dec 2026, revision 0000087).**
  The statutory, Payroll Settings and minimum wage previews now say which running vacancies, workers and companies a
  change touches, with a money estimate for statutory and minimum wage changes. Saving such a change emails the owner
  of each company it touches (again 3 days before it starts, and when it is cancelled before its date), and a new
  read-only list shows each notice and who was told. A minimum wage now starts tomorrow or later: a date that has
  already started is a late government notice, Super Admin only, with a reason (1.6).
- **Moving running vacancies and breaking a lock (step 2e, V89, on Azure dev since 27 Dec 2026, revision 0000089).**
  A Super Admin can now change the locked pay terms of running vacancies from a future date: move one vacancy,
  or every running vacancy of a type, to a newer active Pay Structure version, or break the lock on 1 to 20 company
  values of one vacancy, inside its version's limits. Each has a preview (who it touches, the money per day, the
  vacancies changed or skipped and why), and a saved change can be cancelled before its date. Saving emails the
  company owners as in step 2d; workers are only recorded, not messaged (1.7).
- **Deductions: one vacancy, dates, preview and Stop (the deduction fix, V96, on Azure dev since 29 Dec 2026,
  revision 0000093).** A deduction now names the worker's row on one vacancy (`vacancyApplicationId`) instead of a
  company and worker, and payroll takes it only from that vacancy's pay. It has a start day (today or later, because
  pay already in the wallet can't be cut) and, if recurring, an optional end day. A preview says what will happen
  before Save, a Stop button ends it, and a one-time amount the 50% limit cuts short is carried to the next worked
  days. **The current create and bulk calls get 400 until the screen changes ship** (1.9).
- **Company festivals (step 2f, V97, on Azure dev since 30 Dec 2026, revision 0000094).** Each company gets a
  festival calendar: a new Festivals screen with two new permission codes. A worked festival pays the day plus
  Festival Pay (`FESTIVAL_WORK` credits, now produced); a Salary worker is paid it whether or not they come; other
  workers have a day off, never an absence. The company owner is emailed on every add, change and delete. Festival
  Pay leaves the vacancy form: the server now refuses it there (1.8).

**On Azure dev since 24 Dec 2026.** These changes reached Azure dev with the payroll redesign deploy of 24 Dec
2026 (database version V80; before it, Azure dev ran the old API, V66), and step 1h-4 (V81) has run there since
the same day. To check, open Swagger on Azure dev (section 2): it lists `/api/v1/admin/payroll/pay-structures`,
and `/api/v1/admin/payroll-rates` is gone. With step 1h-4, `GET /api/v1/admin/payroll/settings` also lists
`BILLING_DAY`. With step 1i (V82), Swagger also lists `GET /api/v1/admin/payroll/month-close` (the month overview),
with step 2a-2 (V84), `GET /api/v1/admin/payroll/corrections` (the corrections list), and with step 2a-3
(V85), `GET /api/v1/admin/payroll/late-notices` (the late-notices list). Step 2d (V87, V88) is on Azure dev since 27 Dec
2026, revision 0000087: with it, Swagger also lists `GET /api/v1/admin/payroll/change-notices` (the change notices) and
`POST /api/v1/admin/masterdata/minimum-wage-rates/preview` (the minimum wage preview). Step 2e (V89) is on Azure dev
since 27 Dec 2026, revision 0000089: with it, Swagger also lists `POST /api/v1/admin/payroll/vacancies/pay-terms/move`
and the other five step 2e endpoints (1.7). The deduction fix (V96) is on Azure dev since 29 Dec 2026, revision
0000093: Swagger also lists `POST /api/v1/admin/deductions/preview` and `POST /api/v1/admin/deductions/{id}/stop`
(1.9). Step 2f (V97) is on Azure dev since 30 Dec 2026, revision 0000094: Swagger also lists
`/api/v1/admin/payroll/festivals` (1.8). Step 2c (V98) adds no endpoint: the report and month close answers gain
`figuresStatus` and the rounding fields (1.10).

**How much changed, compared with the old API (V66):**

| Operations | Count |
|---|---|
| Removed | 28 |
| Added | 46 |
| Changed (request, response or rules) | 46 |

Step 1i adds 2 more endpoints, the month overview and "Release all", and changes the credits and month close
answers (1.2). Step 2a-2 adds 4 more: the correction preview and the correction request, the approver's preview,
and the corrections list. It also changes the approvals queue, the credit detail, the pay slip, the salary sheet and
the anomalies (1.3). Step 2a-3 adds 1 more, the late-notices list, and changes the corrections list, the credit
detail and the anomalies (1.4). The admin API then had 273 operations (272 before step 2a-3). Step 2b, on Azure dev since 26 Dec 2026
(revision 0000085), adds no endpoint (still 273) and changes the credits list filter, the credit detail, the pay slip, the salary
sheet, the earning calendar and the Month days preview text (1.5). Step 2d, built and tested 26 Dec 2026 (V87, V88),
on Azure dev since 27 Dec 2026, revision 0000087, adds 3 (276 operations): the minimum wage preview and the change notices list and detail. It
also changes the minimum wage create and status rules and answers, and the statutory and Payroll Settings previews
(1.6). Step 2e, on Azure dev since 27 Dec 2026 (V89, revision 0000089), adds 6 (282 operations), all Super Admin
only: the move preview and save, the lock break preview and save, one saved change and its cancel. It also adds fields
to the vacancy pay terms and a sentence to the Activate message (1.7). The deduction fix (V96) adds 2 (the deduction
preview and stop) and changes the deduction create, bulk, read and list (1.9); step 2f (V97) adds 5 (the festivals
list, one festival, add, change and delete; 1.8).

Some endpoints whose shape did not change behave differently too; for example, a credited attendance day refuses
edits (since step 2a-2 the refusal points to a correction request). Every removed, added and changed endpoint, with
the replacement for each removed one: [docs/frontend-api-changes.md](docs/frontend-api-changes.md). (A diff run
before the 23 Dec merge also showed 6 Uniform order endpoints as changed. They are not: the merge kept their worker
contact fields.)

**What breaks in `atw-admin` since the deploy** (branch `dev-test`). The full file-by-file list is in
[docs/frontend-atw-admin-changes.md](docs/frontend-atw-admin-changes.md). The main items:

| Screen | What happens |
|---|---|
| Daily Attendance: Approve Day, Approve Units | Those endpoints are gone. Decisions go through the approvals queue (`/api/v1/admin/attendance/approvals`) |
| Deductions | Create gives 400: `deductionTypeId` is now required. Sorting by type gives 400. The type filter is now `deductionTypeIds`. Since the deduction fix (V96, 29 Dec 2026), create and bulk also need `vacancyApplicationId` instead of `companyId`/`workerId` (400 without it), and `appliedAt` is now `fullyRecoveredAt` (1.9) |
| Payroll → Configuration | All four tabs call removed APIs. Replace it with the Payroll Setup screens |
| Vacancy → Field Config | Removed, with no replacement: the vacancy type rules drive the form |
| Vacancy create and update | The old pay fields (`bonusPercent`, `elAmount`, the overtime fields, `nightAllowanceAmount`, `payoutFrequency`) are ignored, so their values are lost. Send `payValues` |
| Vacancy view: cost preview and snapshot | Every field they read was removed |
| Payroll credits, credit detail, payslip, salary sheet, ECR | They show "N/A": the fixed columns became lines. Credits and credit detail: `grossEarning` is now `grossAmount`, and the detail has `earnings[]` and `statutory[]`. Payslip: `totalGross`, `earnings[]`, `workerStatutory[]` and `companyStatutory[]`. Salary sheet: `totalGross`, `earnings[]` and `statutory[]`. ECR: `fields[]` |
| Sweep result | The answer is now an object with counts, `problems[]` and `waiting[]`, not a number |
| Attendance approval badges and counters | Empty: the decisions now live in `approvals[]` |
| Company attendance settings | The grace range came from the removed payroll rates API (section 7, item 4) |
| Payroll credits and month close, again at the V82 deploy (step 1i) | New credit statuses, `payrollMonthCloseId` removed, the month close read answers 200 instead of 404, `creditsAdvanced` renamed `creditsReleased` (1.2) |

**Permissions.** 15 permission codes were deleted and 2 were added (section 4.6).

**Delete the legacy money maths.** The old Laravel salary pages (`salaryCalculationUtils.js`, the salary config and
salary structure pages, deduction settings and the legacy Payroll menu) calculate money in the browser. Delete them
and never port them: every amount comes from the API.

**Make the screens look like the mockups.** The new and changed payroll and attendance screens must look and behave
like the two clickable mockups (section 3). Each mockup screen carries a badge. "Live on Azure dev" means it is built
and on Azure dev. "Coming later (<step>)" means do not build it yet. Steps 1h-4 and 1i are built, so a part still badged "Coming
later" with one of those steps is live now (1.1, 1.2). Step 2a-2 is built and on Azure dev too (1.3): the operations
mockup v1.2 shows its correction parts with a blue "New in step 2a-2" badge, which means live like the green one.
Arrears for a late-notice statutory change (step 2a-3, V85) run on Azure dev since 26 Dec 2026, but no mockup shows
them yet (1.4): the setup mockup's late-notice warning is the old Phase 2 text. The Fixed-mode month-end adjustment
(step 2b, V86) is built, on Azure dev since 26 Dec 2026, revision 0000085 (1.5). The setup mockup v3.5 still badges it "Coming later (Phase 2)",
shows the old Month days note ("Payroll pays calendar days until the Fixed month-end adjustment arrives"), and its
Month days calculator rounds Example 4's adjustment to −₹248.14, which the pay slip also shows since step 2c (it showed
−₹248.13 before): follow the server. No mockup shows step 2d (built and tested 26 Dec 2026 (V87, V88), on Azure dev since 27 Dec 2026, revision 0000087) yet: the setup
mockup v3.5 still shows the statutory impact counts and notices as "Coming later (Phase 2)". Build the impact box,
the minimum wage form's new parts and the Change notices screen from the UI guide with the design kit (1.6). The setup
mockup v3.5 shows step 2e (V89; on Azure dev since 27 Dec 2026, revision 0000089) on the vacancy pay terms: "Move
to a newer version" and "Break a lock", their previews and the saved change, with a blue "New in step 2e" badge. Where
it differs from the server, the UI guide P6 says so: build them from 1.7 and the documents it names.

**Three UI decisions are final.** Hide Festival Pay on the vacancy form (section 6). Show the payslip's
`companyStatutory[]` in a separate "Paid by the company, for information" block (4.5). Don't offer "Enter the day
again" or "Enter manually" on a day whose `entryMethod` is `ONLINE_PUNCH`: the server refuses to replace a
face-verified check-in.

### 1.1 What changed with step 1h-4: the background jobs

Step 1h-4 (database version V81) adds three timers. Each runs on one backend copy only, however many copies Azure
runs, and the times are India time. No endpoint was added, removed or renamed, and no request body changed. What
the screens see:

- **Retry now is no longer a daily task.** Every night at 01:00 the nightly job does the same work as Retry now
  (5.3). Keep the "Retry now" button as an optional action. Since step 1i the nightly job also releases last
  month's Salary pay on billing day for every company that hasn't released it (1.2); it never fully closes a month.
- **Forgotten check-outs appear on their own.** Every hour, at 5 past, a job flags each open day (checked in, never
  checked out) whose check-out has closed. So within about an hour after the check-out closes, the day shows the
  pre-filled check-out (`checkOutPrefilled: true`) and a pending `FORGOTTEN_CHECKOUT` request, without waiting for
  the worker's next check-in. Example: a 09:00 to 18:00 shift with the seeded 4-hour cut-off is flagged by the 22:05
  run. A check-out for that day still gets 422 `CHECK_OUT_CLOSED` while the flag waits for an approver (4.2).
- **Unanswered leave is approved.** At 01:00 after its leave date, a leave application still `PENDING` turns
  `SILENTLY_APPROVED`, with the same Earned Leave draw-down an approval makes. Until then an admin can decide it;
  after that, deciding it gives 422 "This leave application has already been resolved (current status:
  SILENTLY_APPROVED)." An approval (an admin's or the silent one) draws 1 Earned Leave day (`elApplied: true`) only
  on a Salary assignment, and only when the leave date is one of the assignment's working days (a week-off is not
  one: it is paid as a day off anyway), the worker did not come to work that day, and at least one whole EL day is
  left at that company. Otherwise the leave is still approved and excused, but unpaid (`elApplied: false`); these
  three conditions await the owner's confirmation. To try leave decisions on Azure dev, apply for a leave date after
  today (today or earlier gives 400).
- **Billing day and `SYSTEM_APPROVED`.** There is a new Payroll Setting, `BILLING_DAY` ("Billing day", group
  `BILLING`, a whole number from 2 to 28, narrowed to 2 to 7 by step 1i (1.2), seeded 5 and shown as "5 of the
  month"), so
  `GET /api/v1/admin/payroll/settings` now lists 27 keys. Once a month, on the first night on or after that day, the nightly job approves every attendance request
  still pending on a day before the 1st of that month. Example: with billing day 5, at 01:00 on 5 Jan everything
  still pending from 31 Dec or earlier is approved; a request about 3 Jan waits for 5 Feb. Such a request becomes
  `SYSTEM_APPROVED` (the status existed, but nothing produced it until now), approved as recorded: `decidedBy` is
  `{"name": "System", "userType": "SYSTEM"}` with no `id` key (detect it with `decidedBy.userType === "SYSTEM"`),
  overtime gets `approvedMinutes` = `requestedMinutes`, units get `approvedUnits` = `requestedUnits`, and a
  forgotten check-out keeps its pre-filled check-out. Show it as approved: a "System-approved" badge with the title
  "Approved by the system (billing day)" (label and colour: [docs/payroll-ui-guide.md](docs/payroll-ui-guide.md)
  §2.6). It is final, like `APPROVED`. A missed night is caught up the next night. If a request fails unexpectedly,
  the month stays open: the next night approves the ones still pending, until none fails (a request that can no
  longer be approved, for example one decided meanwhile, is skipped, not failed). *(Since step 2a-2 the nightly job
  never approves a correction request: it waits for a person, 1.3.)*
- **`warnings` on the Payroll Settings preview.** `POST /api/v1/admin/payroll/settings/preview` now answers
  `warnings` (a list of texts, always present, usually empty), as saving a change already did. Lowering the
  "Forgotten check-out cut-off" or raising the "Earliest check-in" (more hours before the shift start) so that
  overtime could no longer be recorded on published vacancies names those vacancies in a warning, on the preview and
  again after saving. Show each warning as a yellow notice on the preview step and after saving. Warnings never
  block: never disable Save for them.
- **Failed background work is retried.** Every 15 minutes a job sends failed background work again, such as a day's
  credit or an e-mail: 15 minutes after the failure, then after 30 minutes, 1 hour, 2 hours and every 4 hours, 8 tries
  in all (about 16 hours). Before, only a backend restart retried it. A login-code e-mail sent late carries an
  expired code: the admin asks for a new one.

Details: [docs/payroll-api.md](docs/payroll-api.md) ("Changes in step 1h-4", §6.6 Payroll Settings) and
[docs/attendance-api.md](docs/attendance-api.md) (§2.1 the check-out closing time, §2.2 the decision statuses, §4.5
leave, §4.6 Retry now).

### 1.2 What changes with step 1i: Salary money Pending and Released (V82)

Step 1i (database version V82) makes a credit's status its money state, and rebuilds month close around "Release
last month". It reached Azure dev with the V82 deploy on 25 Dec 2026, so **the credits screen and the month close
screen of the deployed `atw-admin` are broken** (the Vercel deployment too) until the frontend changes below are
released: release them as soon as you can.

The rule:

- Daily, Hourly and Piece Rate pay is **Released** the moment it is credited.
- Salary pay waits as **Pending** until its payroll month is released: by an admin ("Release last month", from the
  1st of the next month), or by the nightly job on billing day if nobody did. When a Salary worker leaves (the
  assignment ends, or the vacancy's end date passes), that assignment's Pending pay is released at once.
- An unpaid trial's pay stays **Held** until the trial is passed (then the rules above apply), or becomes
  **Forfeited**.
- **"Released" moves no money yet.** The wallet isn't built; when it is, it pays out Released credits. *(Since
  wallet v1, 1.11: Released pay is what the worker can withdraw.)*

**Every breaking change:**

| What | Before (V81) | After (V82) |
|---|---|---|
| Credit `status` | `HELD`, `OPEN`, `EARNINGS_CLOSED`, `PENDING_WALLET_CREDIT`, `FORFEITED` | `HELD`, `PENDING`, `RELEASED`, `FORFEITED` (labels Held (trial), Pending, Released, Forfeited). An old value in the credits' `statuses` filter gives 400 "Invalid value for parameter 'statuses'" |
| Credit fields (list, detail, payslip `lineItems[]`) | `payrollMonthCloseId` | `payrollMonthCloseId` is removed. New: `vacancyType` (`SALARY`, `DAILY`, `HOURLY`, `PIECE_RATE`) and, on a Released credit only, `releaseKind` (`AT_ONCE`, `MONTH_RELEASE`, `EXIT`: At once, With the month, At exit) and `releasedAt` |
| `GET /api/v1/admin/payroll/month-close/{companyId}/{yearMonth}` on a month never closed | 404 | **200**: an `OPEN` view without `id`. A 404 now means "Company not found" |
| Month close answers | `creditsAdvanced` | **Renamed `creditsReleased`.** New: `earningsClosedBy` and `fullyClosedBy` (`{id, name, userType}`; "System" when the nightly job released it), `pendingNet`, `releasedNet`, `pendingCredits` and `changed` |
| `POST .../close-earnings` | "Close earnings"; a repeat answered 500 | **"Release last month"**: the month becomes `EARNINGS_CLOSED` and its Pending credits Released. A repeat answers 200 with `changed: false` |
| `POST .../close-fully` | Moved the credits on again; the wrong state answered 500 | Touches no credit. Already fully closed: 200 with `changed: false`. Before the month's billing day: 422. Not released yet: 422 |
| New endpoints | None | `GET /api/v1/admin/payroll/month-close?yearMonth=` (the month overview: one row per company with Pending or Released pay that month, most Pending first) and `POST /api/v1/admin/payroll/month-close/all-companies/{yearMonth}/close-earnings` ("Release all": `{yearMonth, companiesReleased, companiesAlreadyReleased, creditsReleased, failures[{id, reason}]}`). Both need `payroll.close_month` |
| Payslip and salary sheet | `totalNet` | The payslip adds `totalPendingNet` and `totalReleasedNet`; each salary sheet row adds `pendingNet` and `releasedNet`. Payable credits are Pending and Released (the same credits as before) |
| Billing day (`BILLING_DAY`) | A whole number from 2 to 28 | A whole number from **2 to 7**, with a new `usedFor` text. A save outside it gives 422 "Billing day must be between 2 and 7 of the month." The settings screen shows both from the metadata, with no code change |
| The nightly job (01:00) | Never released or closed a month | From billing day, releases last month for every company that hasn't released it (and any older month still holding Pending pay), with System as the actor. It never fully closes a month |

**What to build:**

1. **Credits:** the new status badges and filter values; drop `payrollMonthCloseId` and any "Closed" mark; show the
   job type and, on a Released credit, the release kind and time.
2. **Month close, rebuilt:** a payroll month picker; the overview table (company, state, Pending, Released, released
   by and at); "Release…" on each Open row; "Release all…" with the confirm "Release {Month yyyy} for every company
   that hasn't released it? Each company's Salary pay becomes Released." and a table of its failures; a company card
   with its totals and who released and fully closed it; "Close fully…" enabled once the month is released (the
   server refuses before billing day with a 422 you show as sent); the challan card.
3. **Reports:** "of which Pending" and "of which Released" under the payslip's net, and Pending and Released columns
   on the salary sheet.
4. **Remove** the month close page's "404 means Open" path and its 500 workaround.

The month close refusals, as the server words them (the month and dates change):

- "December 2026 hasn't ended yet, so it can't be released or closed. It can be released from 1 Jan 2027."
- "December 2026 can't be fully closed before its billing day, 5 Jan 2027: until then companies can still approve
  its attendance, and on billing day the system approves what is left."
- "December 2026 can't be fully closed yet: it hasn't been released. Release it first ("Release last month"): that
  closes its earnings and releases its Salary pay."

**On Azure dev:**

- V82 keeps the existing credits and maps them onto the money state: a Salary credit paid in a month whose earnings
  were closed becomes Released, any other Salary credit Pending, and every Daily, Hourly or Piece Rate credit
  Released; Held and Forfeited credits stay as they are. The Pending pay of Salary workers who have already left is
  released at the deploy (At exit).
- **The first nightly run after the deploy (01:00) releases November 2026 Salary pay** for every company that hasn't
  released it (billing day 5 has passed), and any older month still holding Pending pay, with System as the actor.
  December 2026 stays Pending until someone releases it from 1 Jan 2027, or the nightly job does on 5 Jan 2027.
- "Released" moves no money until the wallet exists. *(Since wallet v1, 1.11, the wallet exists.)*
- During the few minutes of the deploy, the credit screens may fail. Reload once the new version serves.

Details: [docs/frontend-api-changes.md](docs/frontend-api-changes.md) §1.8 and §7.5,
[docs/payroll-ui-guide.md](docs/payroll-ui-guide.md) S5, S7, S8 and P7,
[docs/frontend-atw-admin-changes.md](docs/frontend-atw-admin-changes.md) section 1.4, and
[docs/payroll-api.md](docs/payroll-api.md).

### 1.3 What changes with step 2a-2: attendance correction requests (V84)

Step 2a-2 (database version V84) lets admins correct a day that is already credited to payroll. It uses step
2a-1's correction engine (V83), which had no endpoint of its own. Step 2a-2 runs on Azure dev since its V84 deploy of
25 Dec 2026, ahead of these `atw-admin` changes: ship them soon (until then the deployed `atw-admin` shows the new
codes blank, `docs/frontend-atw-admin-changes.md` P0-4). Nothing is removed or renamed, but the approvals queue can now hold an
eighth subject and the anomaly list four new types, and some refusal texts changed (below).

The rule:

- A credited day stays locked for entries, units and ordinary decisions. To change it, an admin with
  `attendance.manual_entry` (the maker) previews the corrected day and sends a **correction request** with a reason.
- A second admin with `attendance.approve` (the checker) opens a fresh preview and approves or rejects it. Approval
  changes the day's facts and, in the same moment, payroll posts **`CORRECTION` credits**: one for each of the day's
  credits whose pay changes, positive or negative, pointing at the credit it corrects (`correctsCreditId`). Nothing
  saved before changes.
- A correction is paid in the corrected credit's payroll month while that month isn't released, otherwise in the
  next month that isn't. It starts like any credit: Daily, Hourly and Piece Rate pay Released at once, Salary pay
  Pending (Released, as at exit, when the worker has already left), and the correction of an unpaid trial's held day
  Held with the trial. A forfeited day gets no correction credit: only its attendance changes.
- A correction that lowers pay already released is Released with a negative net: **"to recover"**. Since wallet v1
  it lowers what the worker can withdraw, and an admin's correction that would take that below zero is refused (1.11).
- The maker may approve their own request only when no other active admin holds `attendance.approve`, the change in
  gross pay is at most ₹5,000.00 either way (and so is the day's self-approved change in all, its earlier
  self-approved corrections added), and the correction makes no new kind of pay payable. Billing day never
  approves a correction, and bulk approve refuses it. A waiting correction holds nothing: the day stays paid as it
  was until the correction is approved.
- Approving a correction is final. A later change to the same day is another correction request.

**Every change:**

| What | Before (V83) | After (V84) |
|---|---|---|
| A credited day | Locked; nothing could change it | Locked for entries, units and decisions, but open to a correction request. The `DAY_CREDITED` texts point to it (below) |
| A settled assignment | Every entry and units refused | Still refused, but its credited days can be corrected. New text (below) |
| New endpoints | None | `POST /api/v1/admin/attendance/assignments/{assignmentId}/days/{date}/corrections/preview` and `POST .../corrections` (`attendance.manual_entry`; `date` as `yyyy-MM-dd`), `GET /api/v1/admin/attendance/approvals/{approvalId}/correction-preview` (`attendance.approve`) and `GET /api/v1/admin/payroll/corrections` (`payroll.view_credits`) |
| Approvals queue `subject` | 7 subjects | 8: `CORRECTION` is added last. The summary's `bySubject[]` lists 8, and its pending and overdue counts include corrections. A `CORRECTION` item has a `correction` object: the reason, the prior and corrected facts, the previewed gross and net change, the fingerprint, the day's age and, once approved, what payroll posted (`posted`) |
| Approve | A body with minutes, units or a check-out, all optional | A `CORRECTION` needs `{"fingerprint": "..."}` from the checker's preview: without it 400; when the amounts changed since that preview 409 `CONFLICT`. A repeat on an approved correction answers 200 with the same item. `fingerprint` on another subject gives 400 |
| Reject | What a rejection means depends on the subject | A rejected correction changes nothing: the day keeps its facts and pay |
| Bulk approve | Every item approved as it stands | A `CORRECTION` item fails on its own (`failures[]`); the others go through |
| Billing day | Every request still pending from an earlier month approved by the system | The same, except correction requests: they wait for a person and become overdue |
| `CORRECTION` credits | A listed type that nothing made | Made by an approved correction: signed amounts, `correctsCreditId`, earning lines of kind `ARREARS` |
| Credit detail | No correction fields | New: `payrollCorrectionId`, `toRecover`, `correction` (the approval record: reason, change summary, maker and checker with their names, self-approved, posted at), `original` (the credit it corrects) and, on every other credit, `corrections[]`. Statutory lines have `lineKind` (`CALCULATED` or `CORRECTION`) |
| Pay slip | No Corrections block | New: `toRecover` (the month's total to recover, positive, `0.00` when none) and `corrections[]`, the Corrections block. The totals already include the corrections |
| Salary sheet `creditDaysCount` | Distinct work dates among the month's payable credits | A date counts only when the worker has a `DAY` or `SALARY_DAY` credit for it paid in this month and that credit plus its corrections paid in this month nets above zero in gross: a day corrected to Absent drops out, and a date whose only credit paid this month is extra pay doesn't count. A correction paid in a later month never adds or removes a day. An interim rule, for the CA to confirm |
| Earning calendar rows | No correction marker | New: `correction` (true on a correction's row) and `correctsCreditId`; correction rows follow the day's own |
| Anomalies | 5 types could appear | 9: also `CORRECTION_LIMITED` and `DEDUCTION_OVER_WALL` (defined in step 2a-1, raised only by a correction), `MONTH_NET_NEGATIVE` and `RELEASE_SHORTFALL`. New field `periodMonth` (`yyyy-MM`, `MONTH_NET_NEGATIVE` only). Resolving a `MONTH_NET_NEGATIVE` gives 422: it resolves by itself |
| The nightly job (01:00) | Four steps | A fifth step re-checks the month-net anomalies |

**What to build:**

1. **Attendance day (S2): "Correct this day…".** On a day with `credited: true`, for admins with
   `attendance.manual_entry`. A credited Salary week-off with no attendance row has no report row: let the admin
   pick the date (the preview refuses a date with no credit). The dialog takes the check-in and the check-out, or
   "Absent"; the units on Piece Rate (left out, the approved units stay); the overtime minutes in Manual overtime mode
   (left out means 0; in Auto mode the times decide); and a required reason (1 to 500 characters). "Preview" shows
   the day before and after, each credit's change (gross, statutory, net, the payroll month and the status it starts
   in), the new pay worked out only after approval (`newCreditTypes`), what is left as it is (`notCorrected`), the
   warnings, the day's age and the months it is paid in. Show `selfApproval.waitsBecause` under it. "Send" posts the
   same body with the preview's `fingerprint`; on 409, preview again.
2. **Approvals queue (S1):** a "Correction" tab. A row shows prior → corrected, the reason and the previewed gross and
   net change. "Approve…" loads the checker's preview and sends its `fingerprint`; on 409, load it again. Leave
   `CORRECTION` rows out of bulk approve. Hide Approve and Reject for the maker, as for every request.
3. **Credit detail (S5):** the chain. On a correction: its approval record and the credit it corrects. On any other
   credit: its corrections, with a "To recover" tag on a Released one whose net is below zero. Allow the
   `CORRECTION` type in the credits filter.
4. **Corrections list:** a payroll screen, or a tab on the credits screen, from `GET /api/v1/admin/payroll/corrections`
   (`companyId` and `month`, both optional): work date, what changed, reason, maker, checker, self-approved, posted
   at, `status` (`HELD` and `FORFEITED` rows aren't on the pay slip), gross and net change, to recover.
5. **Pay slip (P7):** a "Corrections" block from `corrections[]`, and "To recover" when `toRecover` is above zero. The
   totals already include the corrections: never add them again.
6. **Anomaly worklist:** the four new types. A `MONTH_NET_NEGATIVE` row shows its month (`periodMonth`) and has no
   Resolve button.

The new and changed texts, as the server words them (the dates and amounts change):

- A credited day, manual entry: "The shift of 4 Dec 2026 is already credited to payroll, so its attendance is locked
  and can't be entered again. Overtime or week-off work still waiting for a decision can be approved (overtime with
  fewer minutes) or rejected; to change anything else, send a correction request for the day."
- A credited Salary week-off: "The week-off of 6 Dec 2026 is already credited to payroll as a paid day off, so
  attendance can't be entered for it. To record work on it, send a correction request for the day."
- Units: "The shift of 4 Dec 2026 is already credited to payroll with its approved units, so units can't be recorded
  again. To change the count, send a correction request for the day."
- A decision: "The shift of 5 Dec 2026 is already credited to payroll, so this request can't be decided any more: on a
  credited day only overtime, week-off work and correction requests can still be approved or rejected. To change
  anything else, send a correction request for the day."
- A settled assignment: "This assignment's pay is settled, so attendance can't be entered or changed here any more. A
  day already credited to payroll can still be corrected with a correction request."
- 409: "The amounts changed since they were reviewed (the month was released, or another change reached this day).
  Review the correction again."
- Bulk approve: "A correction request is approved on its own, after reviewing its amounts: open it and approve it."
- Waiting for a second admin: "Another admin with the approve permission will review it." When nobody else can
  approve yet, the text names the reason, for example "The change in gross pay is −₹6,000.00, above ₹5,000, so another
  admin with the approve permission must approve it, and there is none yet: add one."
- Resolving a `MONTH_NET_NEGATIVE`: "This anomaly resolves by itself once the worker's net for the month is back at
  zero or more, so it can't be resolved by hand."

**On Azure dev:**

- V84 adds columns, checks and indexes only; it changes no data. Existing credits, requests and anomalies stay as they
  are.
- The two new anomaly types can appear without any correction: `MONTH_NET_NEGATIVE` whenever a worker's net pay for a
  month is below zero (checked after crediting, a trial release and a correction, and from the first night after the
  deploy by the nightly job's fifth step, for the worker-months with credits created or changed in the last 2 days),
  and
  `RELEASE_SHORTFALL` after a trial release.
- To try a correction you need two admin accounts: the maker (`attendance.manual_entry`) and the checker (a Super
  Admin or an admin with `attendance.approve`). Approving a correction can't be undone: try it only on data you
  created for the test.
- During the few minutes of the deploy, a screen served by the old version may fail on a correction request or a new
  anomaly type that the new version has just written. Reload once the new version serves.

Details: [docs/frontend-api-changes.md](docs/frontend-api-changes.md) §1.9,
[docs/payroll-ui-guide.md](docs/payroll-ui-guide.md) S1, S2, S5, P7 and the anomaly worklist,
[docs/frontend-atw-admin-changes.md](docs/frontend-atw-admin-changes.md) section 1.5,
[docs/attendance-api.md](docs/attendance-api.md) §4.8, and [docs/payroll-api.md](docs/payroll-api.md) ("Changes in
step 2a-2").

### 1.4 What changes with step 2a-3: late-notice arrears (V85)

Step 2a-3 (database version V85) runs on Azure dev since its deploy of 26 Dec 2026. It posts arrears when a
Super Admin saves a late government notice: a statutory change with `lateNotice: true` for a date that has already
started. Nothing is removed or renamed, but the anomaly list gets one more type, the statutory lines one more kind,
and there is one new read-only screen, which has **no mockup yet**.

The rule:
- When the notice only changes rates (for example Employee ESIC 0.75% → 1.00% from 1 April, saved on 20 May), every
  credit already made for its dates gets one **arrears correction**: a `CORRECTION` credit whose statutory lines have
  the new `lineKind` `ARREARS` (base 0; the amount is the saved base × the rate difference). It has no earning lines,
  so its gross is 0 and its net is minus the worker's statutory change. Nothing saved before changes.
- It is paid in the first month that isn't released, and starts like any correction: Daily, Hourly and Piece Rate
  pay Released at once, Salary pay Pending (Released, as at exit, when the worker has already left), and Held with an
  unpaid trial. A Released one that lowers pay is "to recover".
- Payroll does it by itself, in the background, right after the save, and checks once more every night (the nightly
  job's new sixth step, Arrears). Nobody presses anything, and there is no button for it.
- A notice that changes more than rates (a wage ceiling, an age rule, who is eligible, a row added or removed, and so
  on) gets no arrears: it is marked "settle by hand" (`NOT_AUTOMATIC`). A credit with a line payroll can't work out
  exactly (capped at a ceiling, moved at an age or cut by an earlier correction) gets no arrears on any row, and the
  anomaly `ARREARS_NOT_AUTOMATIC` instead (once per notice and credit).
- A correction request on a day whose rates a late notice changed is no longer refused: the day is worked out again
  under the rules it was last paid under.

**Every change:**

| What | Before (V84) | After (V85) |
|---|---|---|
| New endpoint | None | `GET /api/v1/admin/payroll/late-notices` (`payroll.view_credits`): the late notices, their status (`NOT_STARTED`, `PENDING`, `DONE`, `NOT_AUTOMATIC`), their rate changes and what was posted. A plain list, not a page |
| Corrections list | Attendance corrections only | The arrears too. New `source` filter (`ATTENDANCE` or `LATE_NOTICE`; anything else gives 400). Rows gain `source` and `statutoryCategoryVersionId`; a `LATE_NOTICE` row has no maker or checker fields (`selfApproved` false) |
| Credit detail | `correction` is an approval record | `correction` gains `source` and `statutoryCategoryVersionId`; on `LATE_NOTICE` the maker and checker fields are left out. A statutory `lineKind` can be `ARREARS` |
| Anomalies | 9 types | 10: also `ARREARS_NOT_AUTOMATIC`, raised at most once per notice and credit. New field `statutoryCategoryVersionId` (that type only) |
| Statutory save and preview warnings | A late notice: "… will be corrected with arrears lines, which arrive in Phase 2." | One of three texts: arrears for the rate change, nothing for names only, or settle by hand (below) |
| Correction refusals | "The statutory rules for … changed after the day was paid (a late government notice), so it can't be corrected until arrears for that notice exist." | Gone. A day for which a category started or stopped applying still can't be corrected (new text below) |
| Pay slip | The Corrections block lists approved corrections | It lists the arrears too, with the rate change as what changed. No field changes |
| The nightly job (01:00) | Five steps | A sixth step, Arrears, picks up any late notice not finished |

**What to build:**

1. **Label maps** (`docs/frontend-atw-admin-changes.md` P0-4): `ARREARS_NOT_AUTOMATIC`, the statutory `lineKind`
   `ARREARS`, the correction source and the late-notice status.
2. **Late notices (new, no mockup yet).** A read-only table, as a tab next to the corrections list (a
   recommendation): the category, its dates, the reason, who saved it and when, the status, the rate changes, the
   days and credits posted, the worker and company statutory totals, and the last run. No run, retry or done button.
   UI guide S5c.
3. **Corrections list:** a Source column and filter. A `LATE_NOTICE` row shows "Payroll (late notice)" for the maker
   and the checker.
4. **Credit detail:** the correction's source, "Posted by payroll" on a `LATE_NOTICE` correction, and "Arrears" for
   its statutory lines, with their `note`.
5. **Statutory Components:** show the new warnings as sent (as today), and after saving a late notice point to the
   late-notices view. The setup mockup v3.5 still shows the old warning: follow the server.
6. **Anomalies:** the new type, resolved by hand once the credit's arrears are settled.

**Texts the server now sends** (examples):

- Save warning, rates only: "Back-dated change (late government notice): credits already made from 01-Apr-2026 get
  arrears for the rate change (Employee ESIC 0.75% → 1.00%), one correction credit per credit, paid in the first
  month that isn't released. Payroll posts them right after you save and checks again every night."
- Names only: "Back-dated change (late government notice): only names or report fields change, so no credit already
  made changes."
- More than rates: "Back-dated change (late government notice) that isn't only a rate change (the wage ceiling of
  Employee PF changed): payroll works out no arrears for credits already made from 01-Apr-2026. Settle what they owe
  by hand (CA list item 16)."
- Correction refusal: "The statutory rules for 05-Dec-2026 changed after the day was paid in a way a correction can't
  follow (a category started or stopped applying), so it can't be corrected."

**On Azure dev:**

- V85 adds columns, checks, a unique key, a unique index and a table, and widens a column; it changes no data.
- Nothing is posted until a Super Admin saves a late notice. Saving one posts arrears on the credits already made,
  and they can't be undone: try it only on data you created for the test.
- A rate notice stays `PENDING` until a nightly run at least 10 minutes after the save, even when its arrears were
  posted at once: payroll checks once more for days credited while the notice was being saved.
- During the few minutes of the deploy, a screen served by the old version may fail on the new anomaly type or line
  kind. Reload once the new version serves.

Details: [docs/frontend-api-changes.md](docs/frontend-api-changes.md) §1.10,
[docs/payroll-ui-guide.md](docs/payroll-ui-guide.md) S5c, S5b, S5, P2 and the anomaly worklist,
[docs/frontend-atw-admin-changes.md](docs/frontend-atw-admin-changes.md) section 1.6, and
[docs/payroll-api.md](docs/payroll-api.md) ("Changes in step 2a-3", §6.14).

### 1.5 What changes with step 2b: the Fixed-mode month-end adjustment (V86)

Step 2b (database version V86) is **built and tested 26 Dec 2026, on Azure dev since 26 Dec 2026, revision 0000085**. It makes the Month days
setting's Fixed mode change Salary pay. Nothing is removed or renamed, and there is no new endpoint, screen or
permission, but the credits get one more type, and the credit detail, the pay slip, the salary sheet and the earning
calendar show it.

The rule:
- A Salary day credit always pays salary ÷ the days in the month, and an unpaid absence (absent, excused or not)
  pays nothing. So in Calendar mode an absence costs salary ÷ the days in the month. In Fixed mode with N days it must
  cost salary ÷ N: at the month's end payroll posts the difference as one **month-end adjustment**, a credit of the
  new type `MONTH_END_ADJUSTMENT`, per Salary assignment and month.
- Example 4: salary ₹20,000, a 31-day month, 2 unpaid absences, Fixed 26. The 29 paid days pay 18,709.677410 (29 ×
  645.161290). Each absence should cost ₹20,000 ÷ 26 instead of ₹20,000 ÷ 31, so the adjustment is 2 × 20,000 × (1 ÷
  31 − 1 ÷ 26) = −248.138958 (the pay slip shows −₹248.14 since step 2c), and the month comes to 18,461.538452 (₹18,461.54).
  It is negative when N is less than the month's days and positive when N is more (Fixed 30 in February). In Calendar
  mode it is always 0, so nothing is posted.
- It is a month line, not a day: no attendance row, dated on the month's last employed day, and one earning line
  (`lineKind` `MONTH_END_ADJUSTMENT`, no component, Pay Rate Breakup, to the wallet). For now it carries no PF, ESIC,
  Bonus or EL and takes no deduction, so its net equals its gross. It never counts as a day.
- It is never changed. When the month's figure moves later (an approved correction, Earned Leave drawn for a past day,
  a day of the month credited late), payroll posts one more adjustment for the difference, numbered 2, 3 and so on. It
  never takes back more than the month's Salary days paid.
- It is paid in its month while that month isn't released, otherwise in the first later month that isn't (like a
  correction). It starts Pending, Released (at exit) when the worker has already left, or Held with the month's
  undecided unpaid-trial days.
- Payroll does it by itself: the nightly walk (and Retry now) checks each Salary month when it reaches the month's
  last employed day, and the events above check it again. Nobody presses anything, and there is no button for it.

**Every change:**

| What | Before (V85) | After (V86) |
|---|---|---|
| Credits list (`GET /api/v1/admin/payroll/credits`) | `creditTypes`: `DAY`, `SALARY_DAY`, `OVERTIME`, `WEEK_OFF_WORK`, `FESTIVAL_WORK`, `CORRECTION` | Also `MONTH_END_ADJUSTMENT` (any other value still gives 400). An adjustment row has no `attendanceId`, either sign, net = gross, and every statutory, fund, deduction and top-up amount 0. `trial` marks one held with the month's unpaid-trial days |
| Credit detail | No such block | A `monthEndAdjustment` block, on an adjustment only: 16 fields (the month, what asked for the check, the salary, the days, the dates of the unpaid absences, paid leave and waiting days, each step of the arithmetic and this credit's `difference`). Its one earning line has `lineKind` `MONTH_END_ADJUSTMENT` and no component; `corrections` is always empty |
| `toRecover` | True for a Released correction whose net is below zero | Also for a Released adjustment below zero, but only when some of its month's Salary day pay was released before it: a leaver's adjustment posted after the exit, or a difference paid in a later month. One released together with its month's Salary days is not to recover |
| Pay slip | `earnings[]`: one row per component and destination | Every row gains `lineKind` (`COMPONENT` or `MONTH_END_ADJUSTMENT`). After the component rows: one row per month adjusted and destination, named like "Month-end adjustment (Oct 2026)", with `workMonth` (`yyyy-MM`, can be an earlier month), no `payComponentId` or `kind`, either sign. The totals and `lineItems` include it; `toRecover` follows the rule above |
| Salary sheet | Component entries | One more "Month-end adjustment" entry per worker, after the components: every adjustment paid in the month, whatever month it adjusts (no `workMonth`). `creditDaysCount` never counts it |
| Earning calendar | No such row | A row of its own (`jobType` `MONTH_END_ADJUSTMENT`) on the month's last employed day, after every other row of that date |
| Month days preview (Super Admin) | Fixed ends with "Payroll pays calendar days until the Fixed month-end adjustment arrives (Phase 2)." | Fixed ends with the new note (below) |

**Not changing:** no new endpoint (the admin API stays at 273 operations) and no new permission. The ECR/ESIC file
never shows an adjustment, because it carries no statutory. Month close needs nothing new: its totals include the
adjustments like any credit. No new anomaly type: an adjustment never raises `NEGATIVE_NET`, but a Fixed month in
which every working day was an unpaid absence can push the worker's month below zero and open `MONTH_NET_NEGATIVE`
(1.3).

**What to build:**

1. **Label maps** (`docs/frontend-atw-admin-changes.md` P0-4): the credit type `MONTH_END_ADJUSTMENT` ("Month-end
   adjustment") in the type list, the filter and the type tag. The earning `lineKind` `MONTH_END_ADJUSTMENT` is
   already in the map since step 2a-2; it is now produced. A new map labels the detail's `trigger` (`WALK`, `CHECK`,
   `CORRECTION`, `EL_DRAW`, `DAY_CREDITED`; the UI guide's 4.3 recommends the labels).
2. **Credits list and detail** (UI guide S5): the new type, with signed amounts. On the detail, a "Month-end
   adjustment" block from `monthEndAdjustment`: the month, the Fixed days, the unpaid absence, paid leave and waiting
   dates, the paid salary, the formula's figure, "floor applied", the target, what was posted before and this
   credit's difference. "To recover" where `toRecover` is true; no attendance link and no corrections.
3. **Pay slip** (P7): the adjustment rows after the component rows. Key the rows by `lineKind`, `workMonth` and
   `goesTo` (an adjustment row has no `payComponentId`), and treat a row with no `lineKind` (a server before V86) as
   `COMPONENT`. Show `name` as sent and the amount with its sign. Never add the rows to a total yourself: the totals
   already include them.
4. **Salary sheet and earning calendar** (S8): one "Month-end adjustment" column, keyed by `lineKind`; the calendar's
   adjustment row with its own type label. It is not a day worked.
5. **Payroll Settings** (P4): show the preview `text` as sent, as today. The setup mockup's Month days note is the old
   text. Don't build the mockup's Month days calculator card: it computes money in the browser.

**Texts the server now sends** (examples):

- Month days preview, Calendar → Fixed 26 from 01-Feb-2027 (the whole `text`): "Impact preview (example): Calendar
  (28–31) → Fixed: 26 days. Applies from 01-Feb-2027 for all companies (it follows the date): earlier dates keep the
  old value, and closed months never change. Example (salary ₹20,000, 31-day month, 2 unpaid absences): ₹18,709.68
  now → ₹18,461.54. Fixed adds a month-end adjustment line to each Salary worker's month. Until the CA confirms how
  statutory treats it, the line carries no PF, ESIC, Bonus or EL, so keep Calendar in production."
- Pay slip row: "Month-end adjustment (Oct 2026)" (the month it adjusts). Salary sheet entry: "Month-end adjustment".
- Retry now's `problems[]`, only if attendance and payroll ever disagree (not expected): "The month-end adjustment for
  October 2026 can't be worked out: attendance says 12 Oct 2026 was an unpaid absence, but payroll still pays a
  Salary day for it. Correct the day first."

**On Azure dev (V86 deployed 26 Dec 2026, revision 0000085):**

- V86 adds a column, checks and two unique indexes, rewrites three checks and re-creates one unique index; it changes
  no data.
- Month days is seeded Calendar, and while it is Calendar nothing is posted. To try it, a Super Admin schedules Fixed
  from a coming 1st, on test data only. An adjustment appears once a Salary month under Fixed (or the assignment)
  has ended and the nightly run or Retry now has walked its last employed day.
- With Fixed, press Retry now before releasing a month by hand on the 1st or 2nd: a month released before the walk
  reaches its last day gets its adjustment in the next month (the money is right, a month late).
- V86 is on Azure dev since 26 Dec 2026 (revision 0000085), so `creditTypes=MONTH_END_ADJUSTMENT` works there; a
  server before V86 answers 400 "Invalid value for parameter 'creditTypes'", like any unknown type.

Details: [docs/frontend-api-changes.md](docs/frontend-api-changes.md) §1.11,
[docs/payroll-ui-guide.md](docs/payroll-ui-guide.md) S5, P7, S8, P4, S6 and S7,
[docs/frontend-atw-admin-changes.md](docs/frontend-atw-admin-changes.md) section 1.7, and
[docs/payroll-api.md](docs/payroll-api.md) ("Changes in step 2b").

### 1.6 What changes with step 2d: impact previews, change notices and the minimum-wage date rules (V87, V88)

Step 2d (database versions V87 and V88) is **built and tested 26 Dec 2026 (V87, V88), on Azure dev since 27 Dec 2026, revision 0000087**. It
does three things. It adds no permission and no mockup screen, and it changes no credit, pay slip or month close:

- The statutory, Payroll Settings and minimum wage previews gain an `impact` block: the running vacancies, workers
  and companies a change touches, and for statutory and minimum wage changes an estimate of the money.
- Saving such a change emails the owner of each company it touches, and cancelling it before its date tells those
  companies again. A new read-only list, the change notices, shows each round of emails and who was told.
- Minimum wage rates follow the statutory date rules: a new rate starts tomorrow or later, and a date that has
  already started is saved only as a late government notice.

The rules:
- **Which vacancies count.** A vacancy counts when it is published and its end date is on or after the change's
  date; its workers are the ones assigned to it today. A statutory change counts the vacancies whose Pay Structure and
  designation have the category switched on. A minimum wage change counts those whose designation is in its skill
  category, at a company address in its state. A Payroll Setting counts the vacancies its rule reaches: every
  vacancy, the Salary ones, the Daily, Hourly and Piece Rate ones, the Piece Rate ones, or (the night shift window)
  those whose shift touches the old or the new window. Eight settings that only new Pay Structures, new vacancies or
  internal checks use reach no vacancy and tell nobody. The counts are a forecast from today's data, not a promise.
- **Who is told.** The owner login of each company counted (an active company with an active owner; staff logins
  are not emailed) gets one email per notice. A company with no such owner is skipped and counted in the notice's
  summary.
- **When.** A `CHANGE` notice when the change is saved; a late government notice is told after the fact, with its
  own wording. A `REMINDER` 3 days before the change starts, from a daily job at 09:00 IST, to the companies it
  touches that day: never for a late notice, nor for a change saved inside those 3 days. A `WITHDRAWN` notice when a
  change the companies were told about is cancelled before its date, to the same companies at the same emails. The
  emails go out after the change is saved: a failed email never undoes the change, and it is tried again.
- **The switch.** The notices are on unless the server setting `ATW_CHANGE_NOTICES_ENABLED` is false (Azure dev
  needs no new setting). While it is off, no notice is recorded or emailed and no reminder runs, and a change saved
  then is never told later.
- **What sends a notice.** Saving a statutory version (future or late) and cancelling an upcoming one; scheduling or
  cancelling a Payroll Setting, except the eight above; creating a minimum wage rate, and switching off one that
  hasn't started. A rate replaced by a late notice gets no withdrawn notice: the late notice's own notice tells
  the companies. New statutory categories and designation statutory switches send nothing and have no impact preview.
- **Minimum wage dates.** A new rate starts tomorrow (IST) or later. A date that has already started is saved only
  as a late government notice: `lateNotice: true`, Super Admin only, today or earlier, with a `reason`. A late
  notice for a date that already has an active rate replaces it in one step: the old row is switched off, and the new
  row names it in `replacesRateId`. A rate equal to the one already in force on its date is refused. Nothing is
  posted for the credits already made with the old minimum wage: staff settle them by hand.
- **Switching a rate off.** Only a rate that hasn't started can be switched off; a rate that has started is history.
  A rate switched off stays off: switching it back on is refused. Asking for the status a rate already has changes
  nothing.

**Every change:**

| What | Before (V86) | After (V88) |
|---|---|---|
| Create a minimum wage (`POST /api/v1/admin/masterdata/minimum-wage-rates`) | Any date. Body `{stateId, skillCategoryId, minDailyRate, effectiveFrom}` | Tomorrow (IST) or later, else 422. The body also takes `lateNotice` (optional, default false; true saves a late government notice: Super Admin only, else 403; today or earlier; a `reason` is required) and `reason` (optional otherwise, at most 500 characters). A rate equal to the one in force on its date gives 422. The 409 for a date that already has an active rate has a new text. Saving emails the affected companies' owners |
| Minimum wage answers (list, `/current`, `/effective`, detail, create, status) | `{id, stateId, stateName, skillCategoryId, skillCategoryName, minDailyRate, effectiveFrom, status}` | Also `lateNotice` (always sent), `reason` (left out when none) and `replacesRateId` (only on a late notice that replaced a rate) |
| Minimum wage preview | No such endpoint | New: `POST /api/v1/admin/masterdata/minimum-wage-rates/preview` (`minimum_wage.create`). The create body and the same checks; saves nothing. Answers the rate before and after, `changes`, `warnings` and `impact` (10.3) |
| Minimum wage status (`POST /{id}/status`) | Any change, at any time | `INACTIVE` only for a rate that hasn't started (422 otherwise); `ACTIVE` on a switched-off rate gives 422; the status a rate already has changes nothing (200). Switching off a future rate emails a withdrawn notice to the companies told about it |
| Minimum wage bulk status (`POST /bulk-status`) | `failures` lists only unknown ids ("Not found") | Also every refused id, with the refusal text; the others still change |
| Statutory preview (`POST /api/v1/admin/payroll/statutory-categories/{id}/versions/preview`) | `changes`, `warnings`, `sample` | Also `impact`, always sent, with `statutoryMoney` and, for a late notice, `alreadyCredited` |
| Payroll Settings preview (`POST /api/v1/admin/payroll/settings/preview`) | The value before and after, `text`, `warnings` | Also `impact`, always sent: counts only, no money |
| Change notices | No such list | New: `GET /api/v1/admin/payroll/change-notices` (paged; filters `sourceKind` and `noticeKind`; no email address), `payroll.setup_view`, and `GET /api/v1/admin/payroll/change-notices/{id}` (with `recipients` and the owners' emails), `payroll.setup_view` and `company.view` (403 when either is missing) |
| Saving a statutory version, scheduling a Payroll Setting, cancelling either | Nobody told | Emails the owners of the companies it touches (the rules above). Their answers don't change |

**Not changing:** no new permission. The minimum wage preview needs `minimum_wage.create` (and a Super Admin for a
late notice), the change-notices list `payroll.setup_view` and a notice's detail also the existing `company.view`
(it shows the owners' emails), and the statutory and Payroll Settings previews stay Super Admin only. No change to
credits, pay slips, month close or the late-notice arrears of step 2a-3 (1.4): a late minimum wage posts nothing.
The statutory and Payroll Settings save, schedule and cancel answers keep their shape. Minimum wage rates still
can't be edited or deleted, and `GET /current` and `GET /effective` work as before.

**What to build:**

1. **Label maps** (`docs/frontend-atw-admin-changes.md` P0-4): the change notice `sourceKind` (`STATUTORY_VERSION`,
   `PAYROLL_SETTING`, `MINIMUM_WAGE_RATE`), `noticeKind` (`CHANGE`, `REMINDER`, `WITHDRAWN`) and `status`
   (`PENDING`, `DONE`); the UI guide's 4.3 recommends the labels.
2. **The impact box** (UI guide P8, shown by P2, P4 and the minimum wage form): the counts and `scope`, the top
   companies, the money block that is sent, the credits already made for a late notice, the `notes`, and one line
   that says whether saving emails the companies (`companiesNotified`). Show every figure as sent: work nothing out.
3. **Minimum wage form and list** (masterdata; UI guide P8): the date from tomorrow; a "Late government notice"
   switch for a Super Admin only, which allows today or an earlier date and needs a reason; Preview before Save, with
   its warnings (a late notice, a replaced rate, a later rate already saved); `lateNotice`, `reason` and
   `replacesRateId` on the list and the detail. "Switch off" only on an `ACTIVE` rate whose `effectiveFrom` is after
   today, and no "Switch on" for a switched-off rate. Bulk status shows each failure with its reason.
4. **Change notices screen** (new, no mockup; UI guide P8): a read-only list with the two filters, and a detail with
   the companies told. Put it under Payroll Setup, for `payroll.setup_view` **(recommendation for the place)**. The
   detail shows the owners' emails, so open it only for an admin who also has `company.view` (403 otherwise).
5. **After saving** (P2, P4, the minimum wage form): when the preview's `companiesNotified` was true, say that the
   affected companies' owners will be emailed, and link to the change notices **(recommendation)**.

**Texts the server now sends** (examples):

- Minimum wage preview `changes`: "Minimum wage, Rajasthan · Skilled: ₹650.00 → ₹700.00 a day, from 1 Apr 2027."
  (`none` in place of the old rate when no rate was in force).
- Minimum wage late-notice warning: "This is a late government notice: the new rate counts from 1 Dec 2026, a date
  that has already started. Credits already made from that date keep the old minimum wage; nothing is posted
  automatically, so staff settle them by hand."
- `impact.scope` of a statutory change: "Running vacancies whose Pay Structure and designation have ESIC switched
  on"; of a setting that reaches no vacancy: "This setting is used only for new Pay Structures, new vacancies or
  internal checks: no running vacancy changes, and no notice is sent."
- `impact.notes`: "Counts are the vacancies published and running on or after 01-Apr-2027 and the workers assigned
  to them today."
- A change notice: `title` "Minimum wage change: Rajasthan · Skilled", `lastSummary` "Queued 2 emails; 1 affected
  company has no active owner to email." A reminder that a failed run left unfinished is closed by itself once its
  change is withdrawn or has started: "Closed: the change was withdrawn before the reminder finished." or "Closed:
  the change started before the reminder finished."
- Email subject: "Anytime Work: Minimum wage change: Rajasthan · Skilled from 1 Apr 2027" ("Reminder: " or
  "Withdrawn: " in front, " (late government notice)" after it for a late notice). The email shows the reason of a
  statutory or minimum wage change, never a Payroll Settings change's (internal, kept for the audit trail). A
  withdrawn email opens "The change below, due from 1 Apr 2027, has been withdrawn. If a corrected change replaces
  it, you get a separate notice."

**On Azure dev (V87 and V88 deployed 27 Dec 2026, revision 0000087):**

- V87 adds three columns and three checks to the minimum wage table; V88 adds the two change notice tables and the
  `PAYROLL_CHANGE_NOTICE` email template. Neither changes existing data: every existing rate reads
  `lateNotice: false` and keeps its status. From then on, a rate that has started can't be switched off.
- **The emails are real** (ZeptoMail). Every statutory save or cancel, every scheduled or cancelled setting change
  (except the eight settings that tell nobody), and every minimum wage save or switch-off emails the owners of the
  test companies with running vacancies. Try these only on test data, and read the change notices list to see who
  was told.
- The reminder job runs every day at 09:00 IST. The notices need no new Azure setting: the switch (above) is on
  unless set to false.
- V87 and V88 are on Azure dev since 27 Dec 2026 (revision 0000087), so the three new endpoints and the late-notice
  option work there: build against Azure dev, or a local backend on V88. A server before V87 still accepts a minimum
  wage for any date and has no late-notice option, and the three new endpoints fail there.

Details: [docs/frontend-api-changes.md](docs/frontend-api-changes.md) §1.12,
[docs/payroll-ui-guide.md](docs/payroll-ui-guide.md) P8, P2, P4 and 4.3,
[docs/frontend-atw-admin-changes.md](docs/frontend-atw-admin-changes.md) section 1.8,
[docs/payroll-api.md](docs/payroll-api.md) ("Changes in step 2d"), and section 10.3 below (minimum wage rates).
The decisions: [docs/payroll-redesign-plan.md](docs/payroll-redesign-plan.md) §18 AV.

### 1.7 What changes with step 2e: moving running vacancies to a newer version, and breaking a lock (V89)

Step 2e (database version V89) is **on Azure dev since 27 Dec 2026, revision 0000089**. It gives a Super Admin
a tool for the locked pay terms of running vacancies (published, ending on or after the change's date). It adds no
permission and no screen of its own (the setup mockup v3.5 shows it on the vacancy pay terms screen, with a blue "New
in step 2e" badge), removes and renames nothing, and changes no credit, pay slip or month close:

- **Move to a newer version.** One vacancy (`scope` `VACANCY`), or every running vacancy of a type (`scope` `TYPE`),
  moves to a newer ACTIVE version of its Pay Structure from a date.
- **Break a lock.** 1 to 20 company values of one vacancy change from a date, on the vacancy's own version and inside
  that version's limits.
- Each has a **preview** that saves nothing, and a saved change can be **cancelled** before its date.

The rules:
- **From tomorrow, never back.** A change starts tomorrow (IST) or later, any day of the month, and after the start of
  the vacancy's latest period. Days before it keep the old terms, and nothing already credited changes: only one
  period pays on a given day, the latest one that has started. Only payroll's terms change: the vacancy's own fields
  (pay rate, shift, dates) and its `payValues` stay as published.
- **Which company values a move keeps.** A value the company really chose (not the old version's default) carries over
  when the new version still lets the company set it, in the same unit and inside its new limits; otherwise the new
  version's default applies. Overtime's "starts after" hours follow the same rule. The preview lists each value that
  changes, and why.
- **The checks.** The new terms are quoted on the date, as at publish. A legal limit (Bonus, EL), overtime allowed
  with no Overtime Pay, overtime out of reach, or the gross pay cap while it is enforced blocks a vacancy. A minimum
  wage failure blocks only when the change causes it: when the current terms already fail on that day, it is a warning
  (the automatic top-up pays the difference; never for Piece Rate, which has no minimum wage check). Lowered pay only
  warns. A type move skips a blocked vacancy; a change of one vacancy is refused.
- **Who is told.** Saving emails the owner of each company with a changed vacancy, through step 2d's change notices
  (1.6): right after the save, again 3 days before the date, and "withdrawn" when it is cancelled. The reason is
  internal: it is never emailed. Workers are not messaged (there is no worker app or SMS yet): the save records the
  workers to tell.
- **Cancel.** Only before the change's date, with a reason, and not while a later change is saved for one of its
  vacancies. Its periods are deleted (they never paid); the change stays, `CANCELLED`.
- **A save checks everything again**, in one transaction: a vacancy the preview showed as changing can be skipped, and
  when the pay terms changed in the meantime the save answers 409 "… Preview again."

**Every change:**

| What | Before (V88) | After (V89) |
|---|---|---|
| Vacancy pay terms (`GET /api/v1/admin/payroll/vacancies/{vacancyId}/pay-terms`) | Periods with `changeKind` `PUBLISH` only; each value `{componentId, name, value, unitLabel, startsAfterHours}` | Each period also has `effectiveTo` (left out for the last), `status` (`ENDED`, `IN_FORCE` or `SCHEDULED`, on today's date) and `changeId` (the change that added a `MOVE` or `LOCK_BREAK` period). Each value also has its version's limits (`companyMin`, `companyMax`; `startsAfterMin`, `startsAfterMax` for Overtime Pay) and `breakable`: read it on the last period |
| Move | No such endpoint | New, Super Admin only: `POST /api/v1/admin/payroll/vacancies/pay-terms/move/preview` and `POST /api/v1/admin/payroll/vacancies/pay-terms/move` |
| Break a lock | No such endpoint | New, Super Admin only: `POST /api/v1/admin/payroll/vacancies/{vacancyId}/pay-terms/break-lock/preview` and `.../break-lock` |
| A saved change | No such endpoint | New, Super Admin only: `GET /api/v1/admin/payroll/vacancies/pay-terms/changes/{changeId}` and `POST .../changes/{changeId}/cancel`. There is no list of changes: the `changeId` comes from a period, the save's answer or a change notice's `sourceId` |
| Activate a Pay Structure draft (`message`) | "Daily v3 activated from 01-Feb-2027. Running vacancies keep their version." | The same, plus " Use Move to a newer version on a vacancy's pay terms to move them." |
| Change notices | `sourceKind` `STATUTORY_VERSION`, `PAYROLL_SETTING`, `MINIMUM_WAGE_RATE` | Also `VACANCY_PAY_CHANGE`, in the filter and the rows |

**Not changing:** no new permission: the 6 new endpoints are Super Admin only (4.6), and reading the pay terms stays
`vacancy.view`. No change to credits, pay slips, month close, the vacancy form or the vacancy's own fields.

**What to build:**

1. **Label maps** (`docs/frontend-atw-admin-changes.md` P0-4): the period `status`, `MOVE` and `LOCK_BREAK`, the
   change's `scope` and `status`, the row `outcome`, the skip reasons, the value change reasons, and
   `VACANCY_PAY_CHANGE` for the change notices (the step 2d list can show it since the V89 deploy).
2. **The pay terms page** (UI guide P6; atw-admin P1-8): each period's status and last day. For a Super Admin, "Move
   to a newer version" and "Break a lock" (only when a value of the last period is `breakable`), and a link from a
   period's `changeId` to the saved change.
3. **The two dialogs** (atw-admin P1-19): the inputs, Preview (the impact box, the money per day, the vacancies to
   change or skip with their reasons, warnings and blocks, and the notes), then Save with a required reason. Show
   every figure and text as sent.
4. **The type move** (P1-19; **recommendation for the place**): on Pay Structures, after Activate, move every running
   vacancy of the type to the version just activated, with the same preview.
5. **The saved change and Cancel** (P1-19): what was saved, by whom and for which vacancies; Cancel before its date,
   with a reason.
6. **Change notices** (P1-18): the new `sourceKind`.

**Texts the server now sends** (examples):

- Activate: "Daily v3 activated from 01-Feb-2027. Running vacancies keep their version. Use Move to a newer version on
  a vacancy's pay terms to move them."
- Preview `notes`: "Saving runs every check again and saves only the vacancies that still pass." and "Workers aren't
  messaged yet (no worker app or SMS template): saving records the workers to tell."
- Save `notes`: "Company owners are emailed about the change and reminded 3 days before 01-Feb-2027." and "Workers
  aren't messaged yet: 8 workers are recorded to tell."
- A date too early: "Pick a date from tomorrow (28-Dec-2026) or later: a pay terms change never starts today or
  earlier."
- A skip: "A change from 15-Feb-2027 is already saved: pick a later date, or cancel that change first."
- A lock break outside the limits: "Night Allowance must be between ₹30 and ₹60. To go outside them, activate a
  new Pay Structure version and move the vacancy."
- A stale save (409): "The vacancy's pay terms changed while you were saving. Preview again."
- A change notice: `title` "Pay terms change: Daily Pay Structure version 3" (a move) or "Pay terms change:
  VAC0000123" (a lock break); email subject "Anytime Work: Pay terms change: Daily Pay Structure version 3 from 1 Feb
  2027".

**On Azure dev (V89 and V90 deployed 27 Dec 2026, revision 0000089):**

- V89 is on Azure dev since 27 Dec 2026 (revision 0000089), so the 6 endpoints, the new pay terms fields and the
  Activate message's Move sentence work there: build against Azure dev, and release these screens once they are
  ready. On a server before V89 the 6 endpoints answer 404, the pay terms answer has none of the new fields, and the
  Activate message has no Move sentence. Treat a period with no `status` as a server before V89: show neither tool
  (recommendation).
- V89 adds two tables and a column, and changes no existing row: every existing period stays a `PUBLISH` period.
  V90 only adds two indexes.
- **The emails are real** (ZeptoMail): every move or lock break saved there, and every cancel,
  emails the owners of the test companies whose vacancies it changes. Try it only on test data, and read the change
  notices list to see who was told.

Details: [docs/frontend-api-changes.md](docs/frontend-api-changes.md) §1.13,
[docs/frontend-atw-admin-changes.md](docs/frontend-atw-admin-changes.md) section 1.9 and P1-19,
[docs/payroll-api.md](docs/payroll-api.md) ("Changes in step 2e"), and
[docs/payroll-ui-guide.md](docs/payroll-ui-guide.md) P6 (vacancy pay terms) and P1 (Pay Structures). The decisions:
[docs/payroll-redesign-plan.md](docs/payroll-redesign-plan.md) D11 and §18 AW.

### 1.8 What changes with step 2f: company festivals and Festival Pay (V97)

Step 2f (database version V97) is **built and tested 29 Dec 2026, on Azure dev since 30 Dec 2026, revision 0000094**.
It removes and renames nothing; the only break is that the vacancy form must stop sending Festival Pay.

- **A new Festivals screen** (UI guide P9; `atw-admin` P1-20): per company, a list of festivals with Add, Change and
  Delete (only before the festival's date). A festival is a date tomorrow or later (India time), a name, a Festival Pay
  multiplier (at least 1) and what it covers: all the company's vacancies, those at chosen addresses, or chosen
  vacancies. The save is refused when the multiplier is outside a covered vacancy's Festival Pay limits, or when a
  vacancy would have two festivals on one day; the message names them.
- **Two new permission codes**, granted to no role: `payroll.view_festivals` and `payroll.manage_festivals`. A Super
  Admin grants them in Roles.
- **Pay:** a worked festival gets a `FESTIVAL_WORK` credit of (multiplier − 1) × the day's pay on top of the day's own
  credit (label "Festival work"). On a festival that is also a week-off, only the higher of the two extras is paid.
- **Attendance:** a festival is a day off. No absence, no auto-exit count, no Earned Leave drawn; a Salary worker is
  paid the day. No attendance endpoint changed.
- **One more anomaly type** (`FESTIVAL_OUTSIDE_LIMITS`) and **one more change notice source** (`FESTIVAL`): every add,
  change and delete emails the company owner. On Azure dev these emails are real (ZeptoMail).
- **Vacancy form:** the pay options answer Festival Pay with `editable: false` and a `note`; show the note and never
  send Festival Pay in `payValues` (it is refused with 422).

Details: [docs/frontend-api-changes.md](docs/frontend-api-changes.md) §1.15,
[docs/frontend-atw-admin-changes.md](docs/frontend-atw-admin-changes.md) section 1.10 and P1-20,
[docs/payroll-api.md](docs/payroll-api.md) ("Changes in step 2f" and §6.16), and
[docs/payroll-ui-guide.md](docs/payroll-ui-guide.md) P9. The decisions:
[docs/payroll-redesign-plan.md](docs/payroll-redesign-plan.md) §18 AY.

### 1.9 What changes with the deduction fix: one vacancy, dates, preview and Stop (V96)

The deduction fix (database version V96) is **built and tested 29 Dec 2026, on Azure dev since 29 Dec 2026, revision
0000093**. It **breaks the Deductions screen's create and bulk calls**: ship the changes below now.

Why: a deduction used to follow "this worker at this company", with no dates. A recurring one never stopped and came
back on the worker's next vacancy at the same company, and a one-time one that the 50% limit cut short lost the rest.
Pay goes into the wallet when the worker checks out, so a deduction must be in place before that day is credited.

- **Pick the vacancy, not the company and worker.** Create and bulk send `vacancyApplicationId`, the worker's row on
  the vacancy, instead of `companyId` and `workerId` (400 `VALIDATION_ERROR` without it). Bulk `targets` are
  `[{vacancyApplicationId}]`, and a failure's `id` is that id. The easiest way in is an "Add deduction" item on an
  active vacancy worker row: the row's `id` is the `vacancyApplicationId`.
- **Dates.** "Cut from" (`deductFrom`): today or later and inside the vacancy's dates; left out, it is today (or the
  vacancy's first day when that is later). "Until" (`deductUntil`): recurring only, optional; empty means until the
  worker leaves. For money owed for an earlier day, start today and name the day in the reason. Date problems come back
  as 422 with one `fieldErrors` entry per problem.
- **Preview before Save.** `POST /api/v1/admin/deductions/preview` takes the same body, saves nothing, and returns
  `notes`: sentences to show as sent (for example, that today's pay is already credited, so it starts with the next
  worked day). A problem gives the same error Save would.
- **Stop.** `POST /api/v1/admin/deductions/{id}/stop` with a required `reason` (permission `deduction.create`). Nothing
  more is cut; what was already cut stays cut.
- **The list.** New fields: `status` (8 values, each with a label in the UI guide §7), `totalDeducted`,
  `amountRemaining`, `vacancyId`, `vacancyCode`, `deductFrom`, `deductUntil` and the stop fields. `appliedAt` is
  renamed `fullyRecoveredAt`. New filters `vacancyId` and `vacancyApplicationId`; the default sort is newest first.
- **Carry forward.** A one-time amount is taken over as many worked days as it needs (₹1,200 when the limits allow
  ₹500 a day: ₹500, ₹500, ₹200). If the worker leaves first, it shows `NOT_RECOVERED`; it never blocks the exit.
- **Existing deductions on Azure dev** were linked to their vacancy by V96. One it couldn't link, and an old one-time
  one that was marked used although less than its amount was taken, show `STOPPED` with a `stopReason`.

Details: [docs/frontend-api-changes.md](docs/frontend-api-changes.md) §1.14,
[docs/frontend-atw-admin-changes.md](docs/frontend-atw-admin-changes.md) P0-7 and P0-8,
[docs/payroll-api.md](docs/payroll-api.md) ("Changes in the deduction fix" and §6.2), and
[docs/payroll-ui-guide.md](docs/payroll-ui-guide.md) §7, "Deductions" (the dialog, list columns, status labels and the
Stop button). Postman: `ATW-Payroll` › Deductions (7 requests). The decisions:
[docs/payroll-redesign-plan.md](docs/payroll-redesign-plan.md) §18 AX.


### 1.10 What changes with step 2c: month-end rounding (V98)

Step 2c (database version V98) is **built and tested 30 Dec 2026, on Azure dev since 30 Dec 2026, revision 0000096**. It removes and renames nothing and breaks no
current screen; the report totals change amount and gain fields.

- **Rounding once per worker per company per month** (plan rule P): every earnings row to the paisa (one row takes
  the leftover paisa, so the rows add up to the gross), every statutory row to the paisa for now, and the net up to the
  next rupee, shown as "Round off". *Example:* net before rounding 2,340.62, round off +0.38, net 2,341.00.
- **Provisional until fully closed:** every pay slip, salary sheet and ECR row says `figuresStatus` `PROVISIONAL`,
  `FINAL` or `CLOSED_BEFORE_ROUNDING`; show a badge. New fields `netBeforeRounding`, `roundOff` and the pay slip's
  `companies[]`.
- **"Close fully" freezes the figures** and posts one `ROUNDING` credit per worker (label "Rounding"), so the month's
  credits add up to the net; ATW pays it. The month view shows a `rounding` summary.
- **Pending / Released** stay the money credited: until "Close fully" they leave out the round off.
- **A 28th Payroll Setting**, "Month-end net rounding" (Up to the rupee / Paisa, from a 1st).

Details: [docs/frontend-api-changes.md](docs/frontend-api-changes.md) §1.16,
[docs/frontend-atw-admin-changes.md](docs/frontend-atw-admin-changes.md) section 1.11 and P1-21,
[docs/payroll-api.md](docs/payroll-api.md) ("Changes in step 2c", §3, §6.4, §6.5), and
[docs/payroll-ui-guide.md](docs/payroll-ui-guide.md) P10. The decisions:
[docs/payroll-redesign-plan.md](docs/payroll-redesign-plan.md) §18 AZ.

### 1.11 What changes with wallet v1: the worker wallet (V99, V100)

Wallet v1 (database versions V99 and V100) is built and **on Azure dev since 30 Dec 2026** (PR #60). It removes
and renames nothing and breaks no current screen.

- **What it is:** each worker's wallet, read from payroll every time. **Available = Released pay − withdrawals on
  their way − withdrawals paid.** Pending Salary pay and unpaid trial pay show too, but can't be withdrawn yet.
- **Withdrawals:** an admin asks for one **for** the worker (there is no worker login), after a quote that shows the
  charge and what the bank sends. Finance pays it by hand in the bank portal: take to the bank, then mark paid with
  the bank's UTR (or failed, returned, rejected; the requester may cancel). One open withdrawal per worker.
- **Two-person rule:** the admin who asked for a withdrawal can't take it further, a Super Admin neither.
- **Settings:** Minimum withdrawal, Free withdrawals per month, Charge per extra withdrawal; dated, Super Admin only.
- **Below zero:** automatic payroll postings may take a worker's Available below zero; a list shows those workers.
  An admin's attendance correction that would do it is refused with 422 `CORRECTION_MAKES_BALANCE_NEGATIVE`, and the
  correction preview warns first with a new `balanceImpact` field.
- **18 new endpoints** under `/api/v1/admin/wallet` and **3 new permission codes** (`wallet.view`,
  `wallet.withdraw`, `wallet.payout`), granted to no role.
- **Not in v1** (don't build): a worker app, automatic bank payouts, SMS, a bulk bank file, limits and holds. The
  uniform module's charges are not taken from the wallet yet.

Details: [docs/wallet-api.md](docs/wallet-api.md) (the contract), [docs/wallet-ui-guide.md](docs/wallet-ui-guide.md)
(the screens; there is no mockup), [docs/frontend-api-changes.md](docs/frontend-api-changes.md) §1.17,
[docs/frontend-atw-admin-changes.md](docs/frontend-atw-admin-changes.md) section 1.12, P1-22 and P1-23, and
`postman/ATW-Wallet.postman_collection.json`.

### 1.12 What changes with steps 2g and 2h: the minimum-wage report and Cancellation Compensation (V101)

Steps 2g (no migration) and 2h (V101) are **built and tested 30 Dec 2026**, simple versions to grow later. They
remove and rename nothing and break no current screen.

- **Minimum-wage report (2g):** one admin list per company and vacancy for a payroll month: workers, days topped up
  to the minimum wage, the top-up total and Piece Rate days below it (`payroll.view_reports`). The credit list gains
  two filters, `toppedUp` and `belowMinimumWage`, to list one worker's credits behind a row (a per-credit view,
  so its count won't match the row's).
- **Cancel or shorten a vacancy (2h):** there is no company portal, so an admin does it at the company's request
  (`vacancy.cancel`): a preview shows the Cancellation Compensation (only the first removed working day, at the
  window's %, for each booked worker not on leave), then the confirm with who at the company asked. A cancel keeps
  the days already started and marks the vacancy `CANCELLED`; a shorten moves its end date earlier.
- **The charges (2h):** a list, one charge with each worker's share, and what each company owes (all
  `payroll.view_reports`); a Super Admin voids a mistake. Nothing is emailed or paid yet: billing and the payout
  come later.
- **7 new endpoints, no new permission code.** `vacancy.cancel` is granted to no role: give it in Roles.

Details: [docs/frontend-api-changes.md](docs/frontend-api-changes.md) §1.18,
[docs/frontend-atw-admin-changes.md](docs/frontend-atw-admin-changes.md) section 1.13 and P1-24,
[docs/payroll-api.md](docs/payroll-api.md) §6.5 and §6.17, [docs/vacancy-api.md](docs/vacancy-api.md) §5.4. The
decisions: [docs/payroll-redesign-plan.md](docs/payroll-redesign-plan.md) §18 BA and BB.

### 1.13 What changes with the vacancy hardening (V102, 2 Jan 2027)

Four fixes after the four-module review, and a clean-up. One change can affect a current screen: the vacancy list.

- **The vacancy list shows current vacancies only.** With no `status` and no new `scope`, `GET /admin/vacancies`
  now returns only `DRAFT` and `PUBLISHED`. Build two tabs: **Current** (no `scope`, or `scope=CURRENT`) and
  **History** (`scope=HISTORY`: `EXPIRED` and `CANCELLED`). `scope=ALL` returns every status. A `status` filter
  alone still searches every vacancy.
- **New status `EXPIRED`** (it replaces `COMPLETED`, which was never used). The night after a vacancy's end date,
  once its last shift's check-out has closed and payroll has settled every booking, the nightly job marks it `EXPIRED` and ends each booking still active
  with `assignmentEndedReason` `VACANCY_ENDED` (a cancelled vacancy's bookings end with `VACANCY_CANCELLED` once its
  kept day is over). Show `EXPIRED` with a neutral "finished" badge. An `EXPIRED` vacancy can't be edited: hide Edit.
- **An ended vacancy can't be extended.** Once the end date has passed, the edit refuses a later end date (422).
  Hide or disable the end date field on a vacancy whose end date is before today.
- **One booking per worker per day.** Direct assign refuses a worker already booked on another vacancy that shares a
  day with this one (422, the message names the other vacancy and its dates). Show the message as it comes.
- **Festivals count as days off** in the trial-fit check, the "working day left" check on assign and the
  Cancellation Compensation's first removed day. Nothing to build: the messages say "week-off and festival days".
- **The cost preview checks decimals like the save** (clean-up, V103). `POST /admin/payroll/cost-preview` now refuses
  a `payValues[i].value` with more than 4 decimals with 400 `VALIDATION_ERROR` (field `payValues[i].value`), as the
  vacancy create and edit already did; before, the preview answered 422. Limit the input to 4 decimals and both agree.

No new endpoint and no new permission. Details: [docs/vacancy-api.md](docs/vacancy-api.md) (the note at the top,
§3.1, §5.1 `GET /` and `PUT /{id}` item 6, §5.2). The decisions: [docs/payroll-redesign-plan.md](docs/payroll-redesign-plan.md) §18 BC.

---

## 2. Environments, Swagger and Postman

| | Local | Azure dev |
|---|---|---|
| Base URL | `http://localhost:8080` | `https://ca-atw-be-dev-si-01.mangocliff-a44a4caf.southindia.azurecontainerapps.io` |
| Swagger UI | `/swagger-ui/index.html` | `/swagger-ui/index.html` |
| OpenAPI JSON | `/v3/api-docs` | `/v3/api-docs` |
| Health | `/actuator/health` | `/actuator/health` |
| Login code (OTP) | E-mailed. A local run may also return it as `testOtp` (section 9.8) | E-mailed only |
| Browser origins allowed (CORS) | `http://localhost:3000` by default | Five: the deployed `atw-admin` sites and `http://localhost:3000` (below) |

- Every API path starts with `/api/v1`. Admin endpoints are under `/api/v1/admin/...`; the two geography lookups
  are under `/api/v1/masterdata/...`.
- Swagger UI, the OpenAPI JSON and the health check need no login. `/swagger-ui.html` redirects to
  `/swagger-ui/index.html`.
- **CORS.** Browsers may call Azure dev from five origins: `https://atw-admin-atw14.vercel.app`,
  `https://atw-admin-pearl.vercel.app`, `https://atw-admin-git-dev-test-atw14.vercel.app`,
  `https://admin-dev.anytimework.in` and `http://localhost:3000` (credentials are allowed and the
  `X-Correlation-Id` header is readable). Any other origin is refused with 403. To call Azure dev from a new origin
  (another deployed frontend, say), ask the backend lead: they add it through the deploy configuration, and the
  frontend can't add one itself.
- **Your account.** Ask the backend lead for an admin account on Azure dev and for the permissions your screens
  need. Never put a password, an OTP or a token in a document, a Postman file or a commit.
- **Shared data.** Everyone shares Azure dev's data. Some actions can't be undone: activating a Pay Structure draft,
  creating a statutory category, releasing or fully closing a month ("Release all" releases the month for every
  company), and posting an attendance correction (approving it, or sending one that approves itself; a later change
  to that day is another correction). Try them only on data you created for the test. Step 2d (on Azure dev since 27 Dec 2026, revision 0000087)
  adds one more: saving or cancelling a statutory, Payroll Settings or minimum wage change emails the owners of the
  companies it touches, for real (1.6).
  Step 2e (V89; on Azure dev since 27 Dec 2026, revision 0000089) adds another: saving or cancelling a pay terms
  move or lock break does the same (1.7).

### 2.1 Postman

Import every file in `postman/`: fourteen collections and two environments. Choose the environment in Postman's
environment selector; every request uses `{{baseUrl}}`.

| File | What it covers |
|---|---|
| `ATW-Local.postman_environment.json` | `baseUrl` = `http://localhost:8080`, plus the ids the requests save as you go |
| `ATW-Azure-Dev.postman_environment.json` | The same, with `baseUrl` = Azure dev. No credentials or tokens are stored in it |
| `ATW-Health.postman_collection.json` | The public health check |
| `ATW-Auth-Account.postman_collection.json` | Login (password, then OTP), resend OTP, refresh, logout, forgot and reset password, accept invite; my profile, my permissions, change password |
| `ATW-RBAC-Staff.postman_collection.json` | The permission catalogue, roles, and staff with their profile, address, KYC and bank detail |
| `ATW-Masterdata.postman_collection.json` | Geography, departments, industries, skill categories, designations (with the gross pay cap), skills, minimum wage rates |
| `ATW-Company.postman_collection.json` | Company profile, status, GST verification, addresses, deletion |
| `ATW-Worker.postman_collection.json` | Worker profile, status, designations and skills, KYC bridge, photo, address, bank detail, statutory detail, notes, deletion |
| `ATW-Worker-KYC.postman_collection.json` | Worker intake with Aadhaar e-KYC, and manual KYC |
| `ATW-Worker-FaceAuth.postman_collection.json` | Face enrollment and Identify Face |
| `ATW-Vacancy.postman_collection.json` | Vacancies, publish, cost preview, status history, type rules, assigning and removing workers, refill signals |
| `ATW-Attendance.postman_collection.json` | Check-in and check-out, company attendance settings, manual entry, forgotten check-out, day history, units, reports, the approvals queue, correction requests, leave, and the payroll sweep (Retry now) |
| `ATW-Payroll.postman_collection.json` | Payroll Setup (Pay Structures and Statutory, added 23 Dec 2026; the two actions that can't be undone sit apart in "Permanent actions (run by hand only)"), credits, the corrections list, the late notices (arrears, step 2a-3), the change notices (step 2d), the festivals (step 2f), Payroll Settings, Deduction Types, designation statutory switches, vacancy pay terms, deductions (with the preview and Stop of the deduction fix), anomalies, month close, reports |
| `ATW-Uniform.postman_collection.json` | Dress types, catalogue items, uniform settings, orders |
| `ATW-Partner.postman_collection.json` | Partners: commission rules, partners, adding one through Aadhaar e-KYC, profile, commission rule timeline, company and worker links |
| `ATW-Wallet.postman_collection.json` | Wallet v1 (1.11): a worker's wallet, Earnings and withdrawals, the workers below zero; the withdrawal quote and request, the finance queue and the six actions; the wallet settings. The finance steps need a second admin's token (two-person rule) |

**Logging in to Azure dev from Postman:**

1. Choose the **ATW Backend - Azure Dev** environment. Type your user name or e-mail into `adminUsernameOrEmail` and your password
   into `adminPassword`, as the **Current value** only. The Initial value is saved into the file and can end up in
   git.
2. Run **Auth › Login (step 1 - password)**. It saves `challengeId`.
3. Type the code from the e-mail into `testOtp` (Current value) and run **Auth › Verify OTP (step 2 - 2FA)**. It
   saves `accessToken` and `refreshToken`, which every collection uses.
4. The access token lasts 15 minutes. After that, run **Auth › Refresh Token**.

---

## 3. The documents map

| Document | What it is for | When to read it |
|---|---|---|
| `FRONTEND_HANDOVER.md` (this page) | Environments, conventions, what to build now and what not to build | First |
| [docs/frontend-api-changes.md](docs/frontend-api-changes.md) | Every endpoint removed, added or changed between the old API (V66) and the redesign (V80), plus step 1h-4 (V81) in its §1.7, step 1i (V82) in its §1.8, step 2a-2 (V84) in its §1.9, step 2a-3 (V85) in its §1.10, step 2b (V86) in its §1.11, step 2d (V87, V88) in its §1.12, step 2e (V89) in its §1.13, the deduction fix (V96) in its §1.14, step 2f (V97) in its §1.15 and step 2c (V98) in its §1.16 and wallet v1 (V99, V100) in its §1.17, with the replacement for each removed one | Before you change any API call |
| [docs/frontend-atw-admin-changes.md](docs/frontend-atw-admin-changes.md) | What to remove, update and add in `atw-admin` (`dev-test`), file by file | While you make the changes |
| [docs/payroll-ui-guide.md](docs/payroll-ui-guide.md) | Each mockup screen mapped to a route, its API calls, states, errors and permissions, plus the design kit | When you build a payroll or attendance screen |
| [docs/payroll-redesign-mockup.html](docs/payroll-redesign-mockup.html) | Clickable mockup (v3.5) of the Payroll Setup screens: Pay Structures, Statutory Components, Deduction Types, Payroll Settings, the vacancy form's pay section, vacancy pay terms, the payslip | The visual target for those screens. Open it in a browser |
| [docs/payroll-operations-mockup.html](docs/payroll-operations-mockup.html) | Companion clickable mockup (v1.2): approvals queue, attendance day, daily report, monthly register, manual entry, payroll credits, payroll corrections, Retry now, month close, reports, designation pay settings | The visual target for those screens |
| [docs/vacancy-api.md](docs/vacancy-api.md), [docs/attendance-api.md](docs/attendance-api.md), [docs/payroll-api.md](docs/payroll-api.md) | The endpoint references: every field, rule and error text | When you wire an API call |
| [docs/admin-auth-api.md](docs/admin-auth-api.md) | Auth, account, permission catalogue, staff and roles | Login, staff and roles screens |
| [docs/uniform-module-guide.md](docs/uniform-module-guide.md) | The uniform module | Uniform screens |
| [docs/wallet-api.md](docs/wallet-api.md), [docs/wallet-ui-guide.md](docs/wallet-ui-guide.md) | Wallet v1: the endpoint reference, and the screens with their buttons, labels and error handling | When you build a wallet screen, or the correction dialog's balance warning |
| [FRONTEND_FEATURE_GUIDE.md](FRONTEND_FEATURE_GUIDE.md) | Why Vacancy, Attendance and Payroll behave as they do, with status colours, icons and layout guidance | Before you design a screen in those modules |
| [VACANCY_ATTENDANCE_PAYROLL_GUIDE.md](VACANCY_ATTENDANCE_PAYROLL_GUIDE.md) | The backend learning guide: tables and flows | Optional background |
| [docs/payroll-redesign-plan.md](docs/payroll-redesign-plan.md) | The redesign's business plan. §18 holds the business decisions, §20 the frontend impact | When a business rule is unclear |
| Swagger UI and `postman/` | Try any endpoint | Any time |

Company, Worker, KYC and Face have no separate document: use Swagger and their Postman collections, where every
request has a description. If two documents disagree, trust the module reference (vacancy, attendance, payroll, wallet, auth,
uniform), check the real response, and tell the backend lead.

---

## 4. Conventions every screen needs

### 4.1 The response envelope

Every endpoint answers with the same wrapper:

```json
{ "success": true, "data": { } }

{
  "success": false,
  "error": {
    "code": "VALIDATION_ERROR",
    "message": "Request validation failed",
    "fieldErrors": [ { "field": "name", "message": "must not be blank" } ],
    "timestamp": "2026-12-23T05:30:00Z",
    "traceId": "3d6f0a52-8c1e-4b7a-9f2d-61c5e8a4b913"
  }
}
```

- `data` is left out on an error, and `error` on success. An action with nothing to return answers
  `{ "success": true }`.
- **Null fields are left out** of every response, so treat a missing field as `null`.
- Switch on `error.code`, never on `error.message`. Show `error.message` as sent: the texts are written for admins.
- `traceId` also comes back as the `X-Correlation-Id` response header. Log it, and put it in bug reports.
- Send JSON bodies with `Content-Type: application/json`. Uploads are `multipart/form-data`, with the file in the
  part named `file`.
- The server ignores JSON fields and query parameters it does not know. A stale field is not refused, it is lost,
  so remove old fields on purpose. (An old enum value in a query parameter is refused: 400 "Invalid value for
  parameter 'x'".)

### 4.2 Errors and `fieldErrors`

`fieldErrors` comes with:

- 400 `VALIDATION_ERROR` "Request validation failed": the body broke a field rule;
- 422 `BUSINESS_RULE_VIOLATION` when the server reports several rule problems at once (the Pay Structure component
  form does this).

Show each `fieldErrors[].message` next to the input named by `field`. Show an entry whose `field` is null or
missing, or names no input on the screen, at the top of the form.

Every error code, with its HTTP status:

| HTTP | `error.code` | When | What the screen does |
|---|---|---|---|
| 400 | `VALIDATION_ERROR` | The request failed validation: "Request validation failed" (with `fieldErrors`), "Missing parameter 'x'", "Invalid value for parameter 'x'", "Cannot sort by 'x'. Allowed fields: …", "Uploaded file is too large", or a specific message such as an unknown id | Show `fieldErrors` by their inputs, otherwise the message |
| 400 | `MALFORMED_REQUEST` | "Request body is missing or malformed": unreadable JSON, an unknown enum code, or a plain `boolean` or `integer` field left out of the body (section 7, item 7) | A frontend bug: fix the request |
| 401 | `UNAUTHENTICATED` | No token, or an expired, malformed or badly signed one | Refresh once (9.2) and retry; if the refresh fails, go to login |
| 401 | `UNAUTHORIZED` | Login failed ("Invalid credentials", "Account is disabled."), or the refresh token is expired, revoked or reused | Show the message. After a failed refresh, go to login |
| 401 | `SESSION_REVOKED` | "This session is no longer valid. Please sign in again." The password was changed or reset, or the account was disabled | Log out at once. Do not refresh (9.4) |
| 403 | `ACCESS_DENIED` | "You do not have permission to perform this action" | See 4.6 |
| 403 | `MUST_CHANGE_PASSWORD` | "You must change your password before continuing." | Go to the change-password screen (9.3) |
| 404 | `RESOURCE_NOT_FOUND` | A record named in the path or body doesn't exist; the message says which | Show the message and refresh the list |
| 404 | `NOT_FOUND` | "No such endpoint" | A wrong URL in the frontend |
| 405 | `METHOD_NOT_ALLOWED` | "HTTP method not supported for this endpoint" | A frontend bug |
| 409 | `CONFLICT` | A duplicate ("This conflicts with an existing record (e.g. a duplicate email, username, or name)", or a specific text); "This record was changed by someone else just now - please refresh and try again"; a stale Pay Structure draft (4.7); a correction whose amounts changed since they were reviewed (1.3); a delete refused because the row is still in use | Show the message. For a change made by someone else, reload; for a correction, load its preview again |
| 415 | `UNSUPPORTED_MEDIA_TYPE` | "Content-Type must be application/json" | Send JSON, or multipart where the endpoint says so |
| 422 | `BUSINESS_RULE_VIOLATION` | A business rule refused the action; the message says why. It may carry `fieldErrors` | Show the message (and `fieldErrors`) as sent |
| 422 | `DAY_CREDITED` (new) | The attendance day is already credited to payroll, so it is locked ([docs/attendance-api.md](docs/attendance-api.md) §2.4). Nothing is saved. Since step 2a-2 the message points to a correction request (1.3) | Show the message and refresh the row: its `credited` is now true. Offer "Correct this day" (1.3) |
| 422 | `CHECK_IN_CLOSED` (new) | A check-in outside every shift's check-in window. Nothing is saved | Show the message |
| 422 | `CHECK_OUT_CLOSED` (new) | A check-out after the day's check-out closed. The day **was** flagged as a forgotten check-out (by this call, or earlier by the hourly job, 1.1, or by an admin) and now waits for an approver. A check-out gets 422 `BUSINESS_RULE_VIOLATION` "No open check-in to check out of on this assignment." instead once that flag was decided, or before the closing time of a day an admin flagged early; on an ended assignment whose open day was already flagged, that refusal ends "(it ended at ...)" | Show the message and refresh the day |
| 429 | `RATE_LIMITED` | "Too many requests. Please try again later." (the public auth endpoints, 9.8) | Ask the admin to wait a moment |
| 500 | `PAYROLL_RATE_NOT_CONFIGURED` (new meaning) | A Payroll Setting has no value for the date needed: a setup gap on ATW's side | Show the message. A Super Admin fixes it in Payroll Setup → Payroll Settings |
| 500 | `INTERNAL_ERROR` | "An unexpected error occurred" | A generic error with the `traceId`. Since step 1i a month-close action in the wrong state answers 200 or 422, not 500 (1.2) |

Most bulk actions (bulk status, bulk delete, bulk approve) answer 200 with `{successCount, failures: [{id, reason}]}`.
Show each failure with its reason.

### 4.3 Lists and pagination

- Paged lists take `page` (from 0), `size` (default 100, at most 500) and `sort=field,asc` or `sort=field,desc`
  (repeat `sort` for a second key).
- They answer `data: {content, page, size, totalElements, totalPages, first, last}`. Read `data.content`.
- Each list sorts only by the fields its Swagger description names. Any other field gives 400 "Cannot sort by 'x'.
  Allowed fields: …". Exception: a few lists name no sort fields and check none yet: the daily attendance report
  (`GET /api/v1/admin/attendance/reports/daily`), a vacancy's applications
  (`GET /api/v1/admin/vacancies/{vacancyId}/applications`), leave applications, refill signals, the company,
  vacancy and worker status histories, and worker notes. Sort them only by `createdAt` (the daily report also by
  `checkInAt`): another field, such as `workerName`, can give 500 `INTERNAL_ERROR`. The histories and notes always
  come newest first; the other four have no default order, so send a `sort`.
- A multi-value filter repeats its parameter: `?statuses=ACTIVE&statuses=INACTIVE`.
- A few lists are not paged and return a plain array (for example the monthly attendance register and the
  geography lookups). Swagger shows which.

### 4.4 Dates and times (IST)

- Dates are `yyyy-MM-dd` and months `yyyy-MM`. They are calendar days in India time (IST). Show them as they are.
  Don't pass a date through `new Date("2026-12-05")`, which reads it as midnight UTC.
- Timestamps (such as `checkInAt` or `createdAt`) are UTC with a `Z`, for example `"2026-12-05T03:56:00Z"`. Show
  them in IST (`Asia/Kolkata`, UTC+5:30): that one is 09:26 on 5 Dec 2026.
- When you send a timestamp (a manual entry's check-in, for example), convert the IST time the admin picked to UTC
  and send it with a `Z`.
- The server's "today" is the IST date, and a month has ended when it has ended in India.

### 4.5 Money

- Show every amount exactly as the API sends it, formatted for display: 2 decimals, Indian digit grouping and ₹.
  For example, `Intl.NumberFormat('en-IN', { style: 'currency', currency: 'INR' })` shows `1234567.5` as
  `₹12,34,567.50`.
- Credits and their lines carry 6 decimals (`935.861111`). Round them to 2 decimals for display only.
- **Never calculate money in the browser.** Don't add up rows, subtract, split or re-round: every total comes from
  the API. Show the API's figure.
- Report figures follow rule P since step 2c (1.10): each row half-up to the paisa, one row taking the leftover
  paisa so the rows add up to the gross, and the net up to the rupee with its own Round off line. So the pay slip
  shows Example 4's month-end adjustment of −248.138958 as −₹248.14, like the credit. "of which Pending / Released"
  are rounded on their own and, before "Close fully", leave out the round off, so they need not add up to the net. A
  month fully closed before step 2c keeps the old interim rounding (3 decimals half up, then up to the paisa).
- Show Hourly amounts with 3 decimals in a pay quote and in Try it, as the setup mockup does; see
  [docs/payroll-ui-guide.md](docs/payroll-ui-guide.md).
- The admin payslip shows `companyStatutory[]` in a separate "Paid by the company, for information" block, as the
  setup mockup does (decided 24 Dec). The company pays those amounts, so they never reduce the worker's `totalNet`.

### 4.6 Permissions and the Super Admin

- Each protected endpoint checks a permission code, `module.action` (for example `attendance.approve`). Swagger's
  description of each endpoint names it, and so do the module references.
- After login, call `GET /api/v1/admin/account/my-permissions`. It returns the admin's codes, or `["*"]` for a Super
  Admin: treat `"*"` as every code. (`atw-admin`'s `hasPermission` already does.)
- **Detecting a Super Admin.** Read `admin.superAdmin` (true or false) from the login answer or from
  `GET /api/v1/admin/account/me`; `"*"` from my-permissions means the same. A Super Admin's `authorities` is
  `["SUPER_ADMIN"]`. A role that holds every code is still not a Super Admin.
- **31 endpoints are Super Admin only** (25 before step 2e, on Azure dev since 27 Dec 2026, revision 0000089, added
  its 6). No permission code opens them, so gate them on `admin.superAdmin`, never on a code:

| Area (base path) | Super Admin only |
|---|---|
| Pay Structures (`/api/v1/admin/payroll/pay-structures`) | Every draft write: start, copy from, add, save, validate, delete and switch a component, order, statutory categories, activation check, activate, discard (12) |
| Statutory Components (`/api/v1/admin/payroll/statutory-categories`) | Create a category, preview a change, add a version, cancel an upcoming version (4) |
| Payroll Settings (`/api/v1/admin/payroll/settings`) | Preview, schedule a change, cancel a scheduled change (3) |
| Designation statutory switches (`/api/v1/admin/payroll/designations/{designationId}/statutory`) | Set a switch, remove an upcoming one (2) |
| Designation gross pay cap | `PUT /api/v1/admin/masterdata/designations/{id}/gross-pay-cap` (1) |
| Company attendance settings | `PUT /api/v1/admin/attendance/settings/{companyId}` (1) |
| Uniform settings (`/api/v1/admin/uniform/settings`) | Create a setting, change its status (2) |
| Vacancy pay terms changes (`/api/v1/admin/payroll/vacancies/...`; step 2e, on Azure dev since 27 Dec 2026, revision 0000089) | Preview and save a move, preview and save a lock break, read a saved change, cancel it (6) |

- Deduction Types also need a Super Admin for a type that needs no approval: creating one with
  `needsApproval: false`, or switching approval off. The refusal is the same 403.
- A minimum wage late government notice also needs a Super Admin (step 2d, on Azure dev since 27 Dec 2026, revision 0000087): `lateNotice: true`
  on `POST /api/v1/admin/masterdata/minimum-wage-rates` or on its `/preview`, on top of `minimum_wage.create`. The
  refusal is the same 403 (10.3).
- **Not Super Admin:** vacancy pay terms (`GET /api/v1/admin/payroll/vacancies/{vacancyId}/pay-terms`), the pay
  options and the cost preview need `vacancy.view`.
- **New codes**, given to no role by the migrations: `payroll.setup_view` (read the Payroll Setup screens, Try it
  included) and `payroll.deduction_type_manage` (manage Deduction Types). A Super Admin grants them on the Roles
  screen. Build the Roles screen from `GET /api/v1/admin/permissions`, so new codes appear without a code change.
- **Deleted codes**; stop checking them: `vacancy.view_applicants`, `vacancy.assign_worker`,
  `vacancy.manage_field_config`; `pay_component.view`, `.create`, `.toggle_status`;
  `pay_component_statutory_mapping.view`, `.create`, `.toggle_status`; `payroll_rate.view`, `.create`,
  `.toggle_status`; `payroll_setting.view`, `.create`, `.toggle_status`.
- **The 403 text.** Every refusal is 403 `ACCESS_DENIED` with the same message, "You do not have permission to
  perform this action". It never says why, not even "Super Admin only". So hide or disable what the admin can't
  do, label the Super-Admin-only actions, and still handle a 403.

### 4.7 The 409 revision conflict on Pay Structure drafts

- Each Pay Structure has a `revision`. Every draft write sends it back as `expectedRevision`: in the body, or as a
  query parameter on the two DELETEs (discard the draft, delete a component), for example
  `DELETE /api/v1/admin/payroll/pay-structures/{id}/draft?expectedRevision=7`. Leaving it out of a DELETE gives 400
  "Missing parameter 'expectedRevision'".
- Each successful write moves `revision` up by one. Read the new value from the answer (`data.draft.revision` after a
  write) and send it with the next write.
- A stale value gives 409 `CONFLICT` "Someone else changed this draft just now. Reload it and try again.", and
  nothing changes. Reload the structure and its draft, show what changed, and let the admin redo the change. Never
  retry automatically.
- Starting a draft when one exists gives 409 "This Pay Structure already has a draft. Open it, or discard it first."
- Details: [docs/payroll-api.md](docs/payroll-api.md) §6.10.1.

---

## 5. After the deploy: Retry now and approvals

### 5.1 What the deploy does to Azure dev's data

The deploy migrates Azure dev's data. Only payroll starts again:

- Companies, workers (with KYC and face), vacancies and attendance stay.
- Each published vacancy gets its Pay Structure's default pay terms (V73), starting on the vacancy's first day: the
  earliest of its start date, its first attendance day and its publish day (V80), so all of its existing attendance
  can be credited. Its old pay values (bonus %, EL, overtime terms, night allowance) and cost snapshots are gone. In
  the pay terms answer such a period shows `quoteSnapshot: {"backfilled": true}` and
  `changedBy: {"name": "System", "userType": "SYSTEM"}`.
- All payroll credits, credit deductions, anomalies and month closes are deleted, on purpose: the new engine makes
  the credits again (5.2). One-time deductions are marked not applied, so the new credits apply them.
- Each vacancy's payout frequency is reset from its type: Salary is MONTHLY, every other type DAILY. WEEKLY no longer
  exists.
- A trial saved in the wrong unit is cleared (Salary keeps days, the other types keep hours).

**The first night after step 1h-4** (V81) catches up on the decisions nobody made. At 01:00 the nightly job approves,
as the system (`SYSTEM_APPROVED`), every attendance request still pending from November 2026 or earlier: billing day
5 has passed in December, so requests about December days wait for 5 Jan 2027. It also turns every leave
application still pending for a date up to the day before into `SILENTLY_APPROVED`. This is expected (1.1).

**The V82 deploy (step 1i)** keeps the credits and maps them onto the money state, and the first night after it
releases November 2026 Salary pay for every company that hasn't released it (1.2).

### 5.2 Press Retry now once, right after the deploy

After the deploy the Credits, Reports, Anomalies and Month close screens are empty. Right after it, one admin with
`payroll.run_sweep` presses Retry now once: `POST /api/v1/admin/payroll/credits/sweep` (Postman: **Attendance ›
Payroll Sweep › Run the Payroll-Credit Sweep**). It credits the existing attendance on the new engine. It is safe to
run again: a day is never credited twice. If nobody presses it, the nightly job (step 1h-4) does the same at 01:00
(5.3).

Know what the first run (the first press, or the first nightly job) also does, because it runs the attendance rules
that had nothing to run them before:

- every missed past working day of an active assignment is recorded as an absence;
- an assignment whose worker missed `AUTO_EXIT_ABSENCE_DAYS` working days in a row (Payroll Settings; 3 as seeded)
  ends with reason `AUTO_EXIT_ABSENCE`, and one whose worker never came on day 1 ends with `DAY1_NO_SHOW`;
- finished assignments with every day credited are settled.

On Azure dev this means the test assignments whose workers stopped checking in will end. That is the business rule
working, not an error; start new assignments to keep testing. The deploy was tested on a copy of real local data
(470 attendance days): the first press credited 473 days (worked days plus Salary paid week-offs) with no problems,
recorded 22 absences, ended 10 stale assignments, settled 11, and left 3 days waiting (2 for an approval, 1 for its
Piece Rate units).

### 5.3 Retry now is optional: the nightly job does its work at 01:00

A worked day is credited in the background a moment after it becomes final. The rest used to wait until someone
pressed Retry now. Since step 1h-4 the nightly job does it every night at 01:00 India time:

- recording missed working days as absences, and the day-1 no-show and auto-exit that follow from them;
- paying a Salary worker's week-off days;
- crediting the days whose background credit failed (each failure is also retried on its own, 1.1);
- forfeiting a failed trial's held credits;
- settling finished assignments.

So nobody needs to press Retry now every day. Keep the Retry now button (the mockup's Retry now screen) as an
optional action for an admin who wants the credits sooner, for example right after fixing a missing Payroll
Setting. Its endpoint, permission (`payroll.run_sweep`), request and answer are unchanged. It answers counts, plus
`problems[]` (one message per failed assignment) and `waiting[]` (the first day each assignment waits at, with a
reason: `ATTENDANCE_MISSING`, `APPROVAL_PENDING`, `CHECKOUT_MISSING`, `UNITS_PENDING` or `FIRST_DAY_PENDING`). Each
list holds the first 100 entries; `problemCount` and `waitingCount` give the totals. No endpoint returns the nightly
run's own counts: its work shows in the credits, approvals and leave lists. A waiting day is normal. A Salary
worker's paid week-off also waits while an earlier working day is still open (for example a manual entry waiting
for approval); the next nightly run (or Retry now) after that day is decided pays it. Details:
[docs/attendance-api.md](docs/attendance-api.md) §4.6.

### 5.4 Approvals: maker-checker

- These wait in the approvals queue: manual entries, forgotten check-outs, Piece Rate units, correction requests
  (since step 2a-2, 1.3), and, when the company's mode for them is MANUAL, late arrivals, normal days, overtime and
  week-off work. The queue is
  `GET /api/v1/admin/attendance/approvals` (`attendance.view`), with the waiting count at
  `GET /api/v1/admin/attendance/approvals/summary`.
- An admin with `attendance.approve` approves (`POST .../approvals/{approvalId}/approve`), rejects with a reason
  (`POST .../approvals/{approvalId}/reject`, `{reason}`, 1 to 500 characters) or approves up to 200 at once
  (`POST .../approvals/bulk-approve`, `{approvalIds}`).
- **Maker-checker.** The admin who made a request can't decide it: 422 "You made this request, so a different admin
  must decide it." Two exceptions:
  - the admin who flagged a forgotten check-out may approve it;
  - when no other active admin can approve (no other Super Admin and no other admin with `attendance.approve`), the
    request is `SELF_APPROVED` at once and never reaches the queue. Forgotten check-outs are never self-approved. A
    correction request self-approves only when, in addition, the change in gross pay is at most ₹5,000.00 either way
    (counting the day's earlier self-approved corrections too) and it makes no new kind of pay payable; otherwise it
    waits (1.3).
- A forgotten check-out can't be rejected: approve it, moving the check-out earlier if needed.
- On a credited day only overtime, week-off work and correction requests can still be decided; anything else gives
  422 `DAY_CREDITED`. To change such a day, send a correction request (1.3).
- **Billing day.** Once a month the nightly job approves, as the system, every request still pending on a day
  before the 1st of that month, except correction requests: `SYSTEM_APPROVED`, decided by "System" (1.1). It can't be
  decided again. A correction request waits for a person, and shows as overdue after 24 hours.
- **Corrections are approved one by one.** Approve a correction request with the `fingerprint` of the preview you
  reviewed (`GET .../approvals/{approvalId}/correction-preview`); bulk approve refuses it in its `failures[]` (1.3).
- Apart from that, until a company portal exists, ATW admins decide everything.
- To try the queue on Azure dev you need two admin accounts: one makes the request, the other (a Super Admin or an
  admin with `attendance.approve`) decides it. A correction request's maker needs `attendance.manual_entry`.
- The full rules: [docs/attendance-api.md](docs/attendance-api.md) §2.2, §2.3, §4.7 and, for corrections, §4.8.

---

## 6. Not built yet: do not build

The mockups may show these with a "Coming later" badge. Build none of them: no button, menu item or placeholder
(decided 24 Dec: "Coming later" means "do not build").

| Item | When |
|---|---|
| Nothing left from Phase 2's payslip work | Payslip rounding lines are built since step 2c, on Azure dev since 30 Dec 2026, revision 0000096: 1.10. (Arrears for a late-notice statutory change are built since step 2a-3 and run on Azure dev since 26 Dec 2026: 1.4. The Fixed month-days adjustment is built in step 2b, on Azure dev since 26 Dec 2026, revision 0000085: 1.5. The statutory change impact counts and notices to companies are built in step 2d, on Azure dev since 27 Dec 2026, revision 0000087: 1.6) |
| Festival Pay on the vacancy form | Never: the pay options answer it with `editable: false` and a `note`; show the note and leave it out of `payValues` (sending it is refused with 422). The festival calendar itself and `FESTIVAL_WORK` pay are built since step 2f (1.8). (Corrections, `CORRECTION`, are built since step 2a-2: 1.3) |
| Billing the Cancellation Compensation and paying it to workers, minimum-wage top-up billing, invoice data | Later, with billing. The charge, its pending list and the cancel / shorten are built since step 2h (1.12) |
| The receipt email to the company on a cancel | Later. (Completing a vacancy is built since 2 Jan 2027: the nightly job sets `EXPIRED` and ends its bookings; the list shows finished vacancies under `scope=HISTORY`, `docs/vacancy-api.md` §3.1 and §5.1) |
| The company portal and the worker portal (their own logins) | Not scheduled. Every endpoint today is for ATW admins |
| A worker applying to a vacancy | Not built: admins assign workers directly |
| The wallet's later parts: the worker's own wallet in a worker app, automatic bank payouts, SMS, a bulk bank file, withdrawal limits and holds, uniform charges from the wallet | Later. Wallet v1 is built (1.11): Released pay can be withdrawn through a withdrawal an admin asks for and finance pays by hand |
| Admin documents, "resend invite", an audit-log read API | Not built |

Step 2e took "Move to a newer version" and "Break a lock" (Super Admin) off this list: built and tested 27 Dec 2026
(V89), on Azure dev since 27 Dec 2026, revision 0000089 (1.7). The setup mockup v3.5 shows them with a blue "New in
step 2e" badge: build them from 1.7 and the UI guide P6. V89 is on Azure dev, so they can be released once built.

---

## 7. Backend follow-ups proposed, and the workaround for each

These are proposed to the backend lead and are **not built**. Until they are, use the workaround.

| # | Gap | Workaround |
|---|---|---|
| 1 | The approvals queue item has no `credited` flag and no "the check-out was face-verified" flag | Offer the actions. When the server refuses, show its 422 text as sent (`DAY_CREDITED`, or the refusal to reject a manual entry whose day has a face-verified check-out) and refresh the row. Since step 2a-2 the `DAY_CREDITED` text points to a correction request: offer "Correct this day" from the day (1.3) |
| 2 | The payroll credits list has `workerId` and `companyId` but no names | Collect the distinct ids on the page and look each one up once (`GET /api/v1/admin/workers/{id}`, `workers.view`; `GET /api/v1/admin/companies/{id}`, `company.view`), then cache them. Never call once per row. Those lists have no "by ids" filter |
| 3 | The attendance report row has no `vacancyType`, which Record units needs (Piece Rate only) | When the report is filtered by `vacancyId`, read `vacancyType` from `GET /api/v1/admin/vacancies/{id}`. Otherwise show the server's 422 "Units-completed can only be recorded for a PIECE_RATE assignment." as sent |
| 4 | The company attendance settings need the grace range, which is a Payroll Setting (`payroll.setup_view`) | Only a Super Admin can save the settings, and a Super Admin can read `GET /api/v1/admin/payroll/settings` (`GRACE_PERIOD_MIN_MINUTES`, `GRACE_PERIOD_MAX_MINUTES`). Load the range in the editor only; others see the saved value. The server checks it anyway: 400 "graceMinutes must be between … and … minutes (platform-configured range)." |
| 5 | Fixed by step 1i (V82): a month-close action in the wrong state no longer answers 500 `INTERNAL_ERROR` | Nothing to work around. A repeat release or close fully answers 200 with `changed: false`, and close fully on a month not released yet, or before its billing day, answers 422 with a text that says why (1.2) |
| 6 | A few lists check no sort fields (4.3): an unknown sort field gives 500 `INTERNAL_ERROR`, not 400 | Sort them only by `createdAt` (the daily report also by `checkInAt`) |
| 7 | A body field Swagger shows as a plain `boolean` or `integer` can be required without being listed as required: leaving it out gives 400 `MALFORMED_REQUEST` "Request body is missing or malformed", with no field named | Always send these fields, `0` and `false` included. Vacancy create and edit: `headcountRequired`, `lunchDurationMinutes`, `lunchPaid`, `foodProvided`, `overtimeAllowed`, `transportSafetyConfirmed`, `trialPeriodPaid`, `autoRefillEnabled`. Cost preview: `lunchDurationMinutes`, `lunchPaid`, `overtimeAllowed`. Attendance settings: `graceMinutes`. Company addresses: `primary`, when adding or editing an address and in every `addresses[]` entry of create company. Aadhaar OTP: `consentGiven`. Deductions, single and bulk: `recurring`. Remove a worker from a vacancy: `companyCaused`. Leave decide: `approved` |

---

## 8. Swagger caveats

1. **Every response is wrapped** in the envelope (4.1), even where Swagger shows a bare type. For example,
   my-permissions really answers `{ "success": true, "data": ["attendance.view", "..."] }`.
2. **Lists show a `pageable` object.** It is really three query parameters: `page`, `size` and `sort` (4.3). In
   "Try it out", delete the placeholder `sort` value, or the call fails with 400 "Cannot sort by …" (a 500 on the
   few lists in 4.3 that check no sort fields).
3. **Multipart form fields appear as query parameters**: check-in and check-out (`latitude`, `longitude`,
   `mockLocation`, `deviceId`) and face enrollment (`consentGiven`). Send them as form fields next to `file`.
4. **Null fields are left out** of real responses, although Swagger lists them. And some plain `boolean` and
   `integer` body fields are required although Swagger doesn't list them as required (section 7, item 7).
5. **The payroll redesign's schemas.** Springdoc merged some records that share a name and typed a few fields
   loosely: `Category`, `Line`, `Overtime`, `StatutoryRow`, `StatutoryVersionUsed`, a `snapshot` shown as a string,
   the Payroll Setting `value`, the gross pay cap's 200 body, and the bulk id lists' size (1 to 200 ids; an empty
   list is refused). The deploy carries documentation fixes for these. If a schema still disagrees with a module
   reference, trust the module reference and the real response, and tell the backend lead. Don't generate types
   from those schemas without checking them.

---

## 9. Reference: login and sessions

The full request and response shapes are in [docs/admin-auth-api.md](docs/admin-auth-api.md).

### 9.1 Login is two steps: password, then the e-mailed code

```
POST /api/v1/admin/auth/login       {usernameOrEmail, password}
     -> {otpRequired: true, challengeId}        the normal case
     -> {otpRequired: false, tokens: {...}}     only where OTP is switched off
POST /api/v1/admin/auth/verify-otp  {challengeId, otp}
     -> AuthTokens {accessToken, tokenType, expiresIn, refreshToken, admin}
```

The code has 6 digits and is valid for 10 minutes. Check `admin.mustChangePassword` straight after login (9.3).

`AuthTokens` (made-up example):

```json
{
  "accessToken": "<access token>",
  "tokenType": "Bearer",
  "expiresIn": 900,
  "refreshToken": "<refresh token>",
  "admin": {
    "id": "6f1c2a9e-0b7d-4e3a-9c5f-2d8e4b1a7c30",
    "username": "ops.sample",
    "email": "ops.sample@example.com",
    "fullName": "Sample Operator",
    "superAdmin": false,
    "roles": ["Payroll Operator"],
    "authorities": ["attendance.view", "attendance.approve", "payroll.view_credits"],
    "mustChangePassword": false
  }
}
```

For a Super Admin, `superAdmin` is `true` and `authorities` is `["SUPER_ADMIN"]`. `GET /api/v1/admin/account/me`
returns the same `admin` object.

### 9.2 Tokens, refresh and reuse

- Send `Authorization: Bearer <accessToken>` on every call outside `/api/v1/admin/auth/`.
- The access token lasts 15 minutes (`expiresIn: 900`). On 401 `UNAUTHENTICATED`, call
  `POST /api/v1/admin/auth/refresh` with `{refreshToken}` once, then retry the request once.
- Refresh **rotates**: the answer has a new refresh token, and the old one stops working. Always store the new one.
- The refresh token lasts 7 days, but logout, a password change or reset, or a disabled account revokes it at once.
- **Reusing an already-rotated refresh token ends the whole session.** The server treats it as theft and revokes
  every token of that session, including the one another tab just received; both calls get 401 `UNAUTHORIZED`. So
  run one refresh at a time: share one in-flight refresh promise across tabs and requests.

### 9.3 `mustChangePassword` is a hard gate

While `admin.mustChangePassword` is true, every endpoint except `GET /api/v1/admin/account/me` and
`POST /api/v1/admin/account/change-password` answers 403 `MUST_CHANGE_PASSWORD`, my-permissions included. Send the
admin straight to change password after login, and block the rest of the app until it succeeds.

### 9.4 `SESSION_REVOKED`: log out

A valid, unexpired token can still get 401 `SESSION_REVOKED` after a password change or reset, or when the account
is disabled. Clear the tokens and go to login. Don't try to refresh: the refresh token was revoked too.

### 9.5 Forgot and reset password

```
POST /api/v1/admin/auth/forgot-password  {email}             -> always {success: true}
e-mailed link: {FRONTEND_BASE_URL}/admin/reset-password?token=<token>    (valid 30 minutes, single use)
POST /api/v1/admin/auth/reset-password   {token, newPassword} -> {success: true}
```

Your reset page reads `token` from the query string. A bad or used link gives 400 "Invalid or expired reset link". A
reset signs the admin out everywhere and cancels their other reset links and pending login codes.

### 9.6 Staff invites

A new staff account gets an invite e-mail linking to `{FRONTEND_BASE_URL}/admin/accept-invite?token=<token>` (valid
3 days). Your page posts `POST /api/v1/admin/auth/accept-invite` with `{token, password}`, which sets the first
password. A bad or used link gives 400 "Invalid or expired invite link".

### 9.7 Logout

`POST /api/v1/admin/auth/logout` with `{refreshToken}` always answers success. Drop the access token too: it stays
valid until it expires, at most 15 minutes later.

### 9.8 Limits, and the local `testOtp`

- `login`, `verify-otp`, `resend-otp`, `forgot-password`, `reset-password` and `accept-invite` each accept 10
  requests a minute from one IP address; then 429 `RATE_LIMITED`. There is no `Retry-After` header.
- A wrong or expired code gives 400 "Invalid or expired verification code". After 5 wrong codes even the right one
  is refused (422 "Too many invalid attempts. Please request a new code.") until the admin gets a new code.
- Resend: wait 60 seconds between resends (422 "Please wait before requesting another code.") and resend at most 3
  times per login (422 "Too many resend attempts. Please start over by logging in again."). `resend-otp` returns a
  new `challengeId`; the old one stops working.
- On a local run, the login and resend answers may include the code as `testOtp`. Azure never sends it. Never build
  behaviour on it.

### 9.9 Auth and account endpoints

| Method and path | Body | `data` in the answer |
|---|---|---|
| `POST /api/v1/admin/auth/login` | `{usernameOrEmail, password}` | `{otpRequired, challengeId?, tokens?, testOtp?}` |
| `POST /api/v1/admin/auth/verify-otp` | `{challengeId, otp}` | `AuthTokens` |
| `POST /api/v1/admin/auth/resend-otp` | `{challengeId}` | `{challengeId, testOtp?}`: a new challenge |
| `POST /api/v1/admin/auth/refresh` | `{refreshToken}` | `AuthTokens` |
| `POST /api/v1/admin/auth/logout` | `{refreshToken}` | none |
| `POST /api/v1/admin/auth/forgot-password` | `{email}` | none |
| `POST /api/v1/admin/auth/reset-password` | `{token, newPassword}` | none |
| `POST /api/v1/admin/auth/accept-invite` | `{token, password}` | none |
| `GET /api/v1/admin/account/me` | | the `admin` object |
| `GET /api/v1/admin/account/my-permissions` | | the permission codes, or `["*"]` for a Super Admin |
| `POST /api/v1/admin/account/change-password` | `{currentPassword, newPassword}` | none. It signs the admin out everywhere, this session included: log in again |

---

## 10. Reference: staff, roles, masterdata and the other modules

### 10.1 Staff: `/api/v1/admin/staff`

| Method and path | Permission | Notes |
|---|---|---|
| `GET /` | `admin_staff.view` | Paged. Filters: `status`, `roleId`, `stateId`, `cityId` (each repeatable), `superAdmin` (true or false), `search` (name, e-mail, user name, phone) |
| `GET /filter-options` | `admin_staff.view` | `{states, cities, roles}` that staff actually use today. Build the list's filter dropdowns from it |
| `GET /{id}` | `admin_staff.view` | |
| `POST /` | `admin_staff.create` | `{username?, email, fullName, phone?, roleIds[]}`. No password: the new admin gets an invite e-mail (9.6). There is no `superAdmin` field |
| `PUT /{id}` | `admin_staff.edit` | `{username?, fullName, phone?, roleIds[]}`. Replaces the roles; changing them signs that admin out everywhere. The e-mail can't be edited |
| `POST /{id}/status` | `admin_staff.toggle_status` | `{status: "ACTIVE" or "DISABLED"}`. Disabling signs that admin out everywhere |
| `DELETE /{id}` | `admin_staff.delete` | A soft delete: the e-mail and user name can be used again |
| `GET` and `PUT /{id}/profile`, `/{id}/address`, `/{id}/kyc`, `/{id}/bank-detail` | read `admin_staff.view`, write `admin_staff.edit` | Optional details, each replaced whole. The address answers all-null (not 404) until it is saved |

- Edits, status changes and deletes are refused (422) on a Super Admin account; status changes and deletes also on
  your own account.
- KYC numbers and the bank account number come back masked (for example `"********9012"`) unless the caller also
  holds `admin_staff.view_kyc` or `admin_staff.view_bank_details`. Show masked values by default.
- `AdminStaffResponse`: `{id, username, email, fullName, phone, superAdmin, status, roles: [{id, name}],
  lastLoginAt, createdAt, city, state}`. `city` and `state` come from the saved address.

### 10.2 Roles: `/api/v1/admin/roles`

| Method and path | Permission | Notes |
|---|---|---|
| `GET /` | `admin_roles.view` | Paged: read `data.content`. Filters `search` and `systemRole` (true or false) |
| `GET /{id}` | `admin_roles.view` | |
| `POST /` | `admin_roles.create` | `{name, description?, permissionCodes[]}`. 409 on a duplicate name, 400 on an unknown code, 422 when it grants a code the caller doesn't hold (a Super Admin may grant any) |
| `PUT /{id}` | `admin_roles.edit` | Replaces the codes. The same rules, plus 422 on a system role |
| `DELETE /{id}` | `admin_roles.delete` | 422 on a system role, 409 while staff still hold it |
| `GET /api/v1/admin/permissions` | `admin_roles.view` | The catalogue: `[{module, permissions: [{code, action, label}]}]`. Build the role editor from it |

`AdminRoleResponse`: `{id, name, description, systemRole, permissionCodes[]}`. Assigning roles to staff follows the
same rule: nobody can grant more than they hold.

### 10.3 Masterdata

**Geography** (any signed-in admin; no permission code): `GET /api/v1/masterdata/states` answers
`[{id, name, code}]` (the 36 states and union territories), and `GET /api/v1/masterdata/states/{stateId}/cities`
answers `[{id, name}]` (districts; an unknown state gives `[]`, not 404).

**Admin resources** under `/api/v1/admin/masterdata/`:

| Resource | Path | Permissions | Create body |
|---|---|---|---|
| Departments (ATW's own teams) | `departments` | `department.*` | `{name}` |
| Industries | `industries` | `industry.*` | `{name}`. The server makes the `code` (`IND0000001`) |
| Skill categories (for minimum wages) | `skill-categories` | `skill_category.*` | `{name}`. The server makes the `code` (`SKC0000001`) |
| Designations | `designations` | `designation.*` | `{name, industryIds[], primaryIndustryId, skillCategoryId?}` |
| Skills | `skills` | `skill.*` | `{name, designationId}`. A name is unique within its designation |
| Minimum wage rates | `minimum-wage-rates` | `minimum_wage.*` | `{stateId, skillCategoryId, minDailyRate, effectiveFrom, lateNotice?, reason?}`. Its own date and status rules (below) |

- `status` is `ACTIVE` or `INACTIVE`. `POST /{id}/status` with `{status}` sets one; `POST /bulk-status` with
  `{ids, status}` sets many.
- Lists are paged and take `statuses` and `search`, plus their own filters: designations `industryIds` and
  `skillCategoryIds`, skills `designationIds`, minimum wage rates `stateIds` and `skillCategoryIds` (no `search`).
- Delete: `DELETE /{id}` and `POST /bulk-delete` with `{ids}` exist for departments, industries, skill categories,
  designations and skills. A row still in use gives 409 with the reason, and bulk delete lists it in `failures`.
  Minimum wage rates can't be deleted.
- Designations: `primaryIndustryId` is required on create and update, and must be one of `industryIds`. Update takes
  `{name, industryIds[], primaryIndustryId}` and never touches the skill category: set or clear it with
  `PUT`/`DELETE /designations/{id}/skill-category`. `PUT /designations/{id}/gross-pay-cap` with
  `{maxDailyGrossPayCap}` is **Super Admin only**; null removes the cap, otherwise it must be above 0. The response
  also has `industries[].primary`, `skillCategoryName` and `maxDailyGrossPayCap`. The PF, ESIC and gratuity switches
  moved to `/api/v1/admin/payroll/designations/{designationId}/statutory`.
- Minimum wage rates are dated and never edited: a change is a new row with its own `effectiveFrom`. Their dates,
  status changes and preview follow the rules of step 2d (below). Also: `GET /current` (the current rate for every
  state and category), `GET /effective` with `stateId`, `skillCategoryId` and an optional `asOf` (the rate in force
  on that date; today in IST by default; 404 when there is none), and `GET /filter-options`.
- **Images and file URLs** (industries, designations, skills): upload with `PUT /{id}/image` (multipart, part
  `file`) and remove with `DELETE /{id}/image`. PNG, JPEG or WebP only (no SVG), at most 2 MB, and the file's bytes
  must match its declared type. `imageUrl` is a signed link that expires after about 15 minutes: read it from
  `GET /{id}` when you show the image, and don't store it. Lists never fill it in. A worker's photo
  (`PUT /api/v1/admin/workers/{id}/photo`) follows the same signed-link rule.

**Minimum wage rates** (the rules of step 2d, built and tested 26 Dec 2026 (V87, V88), on Azure dev since 27 Dec
2026, revision 0000087). Reading needs
`minimum_wage.view`, creating and the preview `minimum_wage.create`, and the status changes
`minimum_wage.toggle_status`. A late notice also needs a Super Admin. The plan: `docs/payroll-redesign-plan.md`
§18 AV (AV-5, AV-16).

- **Dates.** A new rate starts tomorrow (IST) or later. A date that has already started is saved only as a **late
  government notice**: send `"lateNotice": true` and a `reason` (for example the government notification's number
  and date; at most 500 characters). Only a Super Admin may send `lateNotice: true` (403 for anyone else, on create
  and on the preview). A late notice is dated today or earlier. A future rate may carry a `reason` too, but needs
  none. `lateNotice` left out or `false` is a normal rate.
- **Correcting a rate.** A future rate: switch it off, then create the right one (409 while an active rate exists
  for the same state, skill category and date). A rate that has started can't be switched off: a Super Admin saves a
  late notice for the same date instead. It replaces the old rate in one step: the old row becomes `INACTIVE`, and
  the new row's `replacesRateId` names it. Credits already made with the old rate keep it: nothing is posted, and
  staff settle them by hand.
- **Preview first.** `POST /preview` takes the create body, runs the same checks in the same order (so it gives the
  same errors, below) and saves nothing. Call it before Save. Example, a future rate (figures made up, texts
  shortened with "…"):

```
POST /api/v1/admin/masterdata/minimum-wage-rates/preview
{
  "stateId": "4b2f8e1a-6c3d-4f9a-9e21-7a5d3c8f10b2",
  "skillCategoryId": "8c7b6a5d-4e3f-4d2c-9b1a-7f6e5d4c3b2a",
  "minDailyRate": 700.00,
  "effectiveFrom": "2027-04-01"
}
```

`data`:

```json
{
  "stateId": "4b2f8e1a-6c3d-4f9a-9e21-7a5d3c8f10b2",
  "stateName": "Rajasthan",
  "skillCategoryId": "8c7b6a5d-4e3f-4d2c-9b1a-7f6e5d4c3b2a",
  "skillCategoryName": "Skilled",
  "effectiveFrom": "2027-04-01",
  "lateNotice": false,
  "rateBefore": 650.00,
  "rateAfter": 700.00,
  "changes": ["Minimum wage, Rajasthan · Skilled: ₹650.00 → ₹700.00 a day, from 1 Apr 2027."],
  "warnings": [],
  "impact": {
    "countedOn": "2027-04-01",
    "scope": "Running vacancies whose designation is in this skill category, at a company address in this state",
    "vacancies": 5,
    "workers": 52,
    "companies": 2,
    "companiesNotified": true,
    "topCompanies": [
      { "companyId": "1d2e3f4a-5b6c-4d7e-8f90-a1b2c3d4e5f6", "companyName": "Acme Packaging Pvt Ltd",
        "vacancies": 3, "workers": 40 },
      { "companyId": "2e3f4a5b-6c7d-4e8f-9a01-b2c3d4e5f6a7", "companyName": "Sample Foods Pvt Ltd",
        "vacancies": 2, "workers": 12 }
    ],
    "minimumWageMoney": {
      "vacanciesBelow": 2, "workersBelow": 18,
      "companyBillChangePerDay": 1450.00, "workerWagesChangePerDay": 1260.00,
      "vacanciesQuoted": 5, "vacanciesNotQuoted": 0,
      "notes": ["Per day: each quoted vacancy's cost quote on 01-Apr-2027 with the new minimum wage minus … The company bill includes GST."]
    },
    "notes": [
      "Counts are the vacancies published and running on or after 01-Apr-2027 and the workers assigned to them today.",
      "A vacancy counts by its designation's skill category and its company address's state as they are today."
    ]
  }
}
```

- In the preview, `rateBefore` is the rate in force on that date until now (for a late notice that replaces a rate,
  the replaced rate). When no rate was in force, `rateBefore` is left out and `changes` reads "none" for the old
  rate. `replacesRateId` is sent only when a late notice replaces a rate. `warnings` never block, and can hold:
  "This is a late government notice: the new rate counts from 1 Dec 2026, a date that has already started. Credits
  already made from that date keep the old minimum wage; nothing is posted automatically, so staff settle them by
  hand.", "It replaces the rate of ₹680.00 a day saved for the same date." and "A later rate already starts on 1 Jun
  2027: this one counts only until the day before." When that later rate is the same amount as the new one, the last
  reads instead "A later rate already starts on 1 Jun 2027 and is also ₹700.00 a day, so it would change nothing
  then: switch it off if it is no longer needed."
- `impact` has the same shape as in the statutory and Payroll Settings previews (1.6; how to show it: UI guide P8).
  Here `companiesNotified` is always true, `statutoryMoney` is always left out and `minimumWageMoney` is always sent.
  Its two money figures are left out when they aren't worked out (no rate was in force before, or a later rate
  already starts by the quote date); `notes` then says why. A vacancy that ended before the quote date (a late
  notice is quoted on today) is not quoted: it counts in `vacanciesNotQuoted`, its workers are not in
  `workersBelow`, and `notes` says "1 vacancy ended before 26-Dec-2026: no change per day." A late notice also gets
  `alreadyCredited`, for example
  `{"from": "2026-12-01", "to": "2026-12-26", "credits": 310, "workers": 25, "companies": 3, "text": "310 credits
  already made for 25 workers of 3 companies, from 01-Dec-2026 to 26-Dec-2026, were worked out with the old minimum
  wage. Nothing is posted automatically: staff settle them by hand."}`.
- **Status.** `POST /{id}/status` with `{"status": "INACTIVE"}` switches off a rate that hasn't started
  (`effectiveFrom` after today). It answers the rate, now `INACTIVE`, and the companies told about it get a
  withdrawn notice. A rate that has started, or `{"status": "ACTIVE"}` on a switched-off rate, gives 422. The status
  a rate already has changes nothing (200, no email). `POST /bulk-status` applies the same rules to each id and
  answers 200; the ids not listed in `failures` were changed (or already had that status):

```json
{
  "successCount": 1,
  "failures": [
    { "id": "5b6c7d8e-9f0a-4b1c-8d2e-3f4a5b6c7d8e",
      "reason": "A minimum wage that has already started can't be switched off: it is history for the days it covered. To correct it, a Super Admin saves a late government notice for the same date." },
    { "id": "99999999-9999-4999-8999-999999999999", "reason": "Not found" }
  ]
}
```

- **Answers** (`MinimumWageRateResponse`): `{id, stateId, stateName, skillCategoryId, skillCategoryName,
  minDailyRate, effectiveFrom, status, lateNotice, reason, replacesRateId}`. `lateNotice` is always sent; `reason` is
  left out when none was given; `replacesRateId` is sent only on a late notice that replaced a rate. The replaced
  rate stays in the list as `INACTIVE`.
- **Emails.** Creating a rate emails the owners of the companies whose running vacancies it touches (with its
  `reason`, when it has one); switching off a future rate emails a withdrawn notice to the companies told about it;
  a rate replaced by a late notice gets no withdrawn notice (1.6).
- **Errors** (exact texts; the dates and amounts are examples). The checks run in this order: the state and skill
  category; for a late notice, the Super Admin, its date and its reason; for a normal rate, its date; the clash with
  an active rate of the same date; the rate already in force.

| Status | When | Message |
|---|---|---|
| 400 `VALIDATION_ERROR` | Unknown state or skill category | "Unknown state." or "Unknown skill category." |
| 400 `VALIDATION_ERROR` | A field fails validation, for example `reason` over 500 characters or an empty `ids` in bulk | "Request validation failed", with `fieldErrors` |
| 403 `ACCESS_DENIED` | `lateNotice: true` from an admin who isn't a Super Admin | "You do not have permission to perform this action" |
| 422 `BUSINESS_RULE_VIOLATION` | A normal rate dated today or earlier (the date in the text is tomorrow's) | "A minimum wage starts from tomorrow (27 Dec 2026) or later. A date that has already started is saved only as a late government notice (Super Admin, with a reason)." |
| 422 `BUSINESS_RULE_VIOLATION` | A late notice dated after today | "A late government notice starts today or earlier. For a future date, leave the late-notice option off." |
| 422 `BUSINESS_RULE_VIOLATION` | A late notice without a reason (a blank one counts as none) | "A late government notice needs a reason, for example the government notification's number and date." |
| 422 `BUSINESS_RULE_VIOLATION` | The same rate as the one in force on that date | "₹650.00 a day is already the minimum wage in force on 1 Apr 2027." |
| 409 `CONFLICT` | A normal rate for a date that already has an active rate | "An active rate for this state and skill category already starts on 1 Apr 2027. Switch it off first (only a rate that hasn't started can be switched off), then create the new one." |
| 409 `CONFLICT` | Another admin saved a rate for the same date at the same moment | "This conflicts with an existing record (e.g. a duplicate email, username, or name)" |
| 422 `BUSINESS_RULE_VIOLATION` | `ACTIVE` on a switched-off rate | "A minimum wage that was switched off stays off. Create it again with a future date, or a Super Admin saves a late government notice." |
| 422 `BUSINESS_RULE_VIOLATION` | `INACTIVE` on a rate that has started | "A minimum wage that has already started can't be switched off: it is history for the days it covered. To correct it, a Super Admin saves a late government notice for the same date." |
| 404 `RESOURCE_NOT_FOUND` | An unknown rate id (detail, status) | "Minimum wage rate not found" |

### 10.4 The other modules

| Module | Base path | Where the details are |
|---|---|---|
| Companies | `/api/v1/admin/companies` | Swagger; `ATW-Company` |
| Workers | `/api/v1/admin/workers` | Swagger; `ATW-Worker` |
| Worker intake and KYC | `/api/v1/admin/workers/intake`, `/api/v1/admin/workers/{workerId}/kyc` | Swagger; `ATW-Worker-KYC` |
| Face enrollment and Identify Face | `/api/v1/admin/workers/{workerId}/face-enrollment`, `/api/v1/admin/face-identify` | Swagger; `ATW-Worker-FaceAuth` |
| Vacancies | `/api/v1/admin/vacancies` | [docs/vacancy-api.md](docs/vacancy-api.md); `ATW-Vacancy` |
| Attendance, approvals, correction requests, leave, Retry now | `/api/v1/admin/attendance`, `/api/v1/admin/leave-applications`, `/api/v1/admin/payroll/credits/sweep` | [docs/attendance-api.md](docs/attendance-api.md); `ATW-Attendance` |
| Payroll (with the corrections list, `/api/v1/admin/payroll/corrections`, and with step 2d, on Azure dev since 27 Dec 2026, revision 0000087, the change notices, `/api/v1/admin/payroll/change-notices`) and deductions | `/api/v1/admin/payroll/...`, `/api/v1/admin/deductions` | [docs/payroll-api.md](docs/payroll-api.md); `ATW-Payroll` |
| Uniform | `/api/v1/admin/uniform/...` | [docs/uniform-module-guide.md](docs/uniform-module-guide.md); `ATW-Uniform` |
| Wallet (v1; on Azure dev since 30 Dec 2026) | `/api/v1/admin/wallet/...` | [docs/wallet-api.md](docs/wallet-api.md); `ATW-Wallet` |

Worth knowing from the worker round (still true):

- The KYC permission codes are `workers.kyc.view`, `workers.kyc.submit` and `workers.kyc.view_sensitive`. There is
  no `kyc` group any more.
- `POST /api/v1/admin/workers/bank-detail/check` checks a bank account before a worker exists. It is advisory and
  saves nothing; only `POST /api/v1/admin/workers/{id}/bank-detail/verify` marks a worker's account verified.
- Face enrollment answers 409 `CONFLICT` when the photo matches a face already enrolled to a different worker. Show
  it apart from the 400 and 422 cases.
- Identify Face (`POST /api/v1/admin/face-identify`, `faceauth.identify`) finds which enrolled worker a photo
  matches. `matched: false` is a normal answer, not an error.
- Workers no longer have a `departmentId`; departments are only ATW's own teams.
