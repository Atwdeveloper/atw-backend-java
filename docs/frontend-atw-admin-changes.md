# atw-admin: file-by-file changes for the payroll redesign

**For:** the frontend team of `Atwdeveloper/atw-admin`, branch `dev-test`.

**Analysed at commit `8a28662`** ("removed the mirroring of face auth images"). **Every line number below refers to
that commit and may shift.** If a line has moved, search for the quoted code.

**Backend:** branch `feature-rahul`, commit `31e4a19` plus the 24 Dec changes (Flyway V80), step 1h-4, the
background jobs (Flyway V81, section 1.3), step 1i, Salary money Pending and Released (Flyway V82, section 1.4), and
step 2a-2, attendance corrections (Flyway V84 on top of step 2a-1's V83, section 1.5). The payroll redesign deploy
landed on Azure dev on 24 Dec 2026 (V80), so Azure dev runs the **new** API. Step 1h-4 (V81) has run there since the
same day, and step 1i (V82) since 25 Dec 2026. Step 2a-1 (V83) adds no endpoint or field; step 2a-2 (V84) runs there
since 25 Dec 2026, ahead of the atw-admin changes of section 1.5: ship them soon (section 1.5 says what the deployed
atw-admin shows until then). Step 2a-3, late-notice arrears (Flyway V85, section 1.6), runs there since 26 Dec 2026;
its new view has no mockup yet. Step 2b, the Fixed-mode month-end adjustment (Flyway V86, section 1.7), is built and
tested 26 Dec 2026, on Azure dev since 26 Dec 2026, revision 0000085. Step 2d, impact previews, change notices and the
minimum-wage date rules (Flyway V87 and V88, section 1.8), is built and tested 26 Dec 2026, on Azure dev since 27 Dec
2026, revision 0000087; it has no mockup yet. Step 2e, moving running vacancies to a newer Pay Structure version and
breaking a lock (Flyway V89, section 1.9), is on Azure dev since 27 Dec 2026, revision 0000089; the setup mockup
v3.5 shows it on the `terms` screen, with a blue "New in step 2e" badge. Wallet v1, the worker wallet (Flyway V99 and
V100, section 1.12), is built and on Azure dev since 30 Dec 2026; it has no mockup.

Read this list together with:

| Document | What it gives you |
|---|---|
| `FRONTEND_HANDOVER.md` | The entry point: Azure dev, login, Postman, Swagger, reading order |
| `docs/frontend-api-changes.md` | Every removed, changed and new endpoint (old V66 → new V80); step 1h-4 (V81) in its §1.7; step 1i (V82) in its §1.8; step 2a-2 (V84) in its §1.9; step 2a-3 (V85) in its §1.10; step 2b (V86) in its §1.11; step 2d (V87, V88) in its §1.12; step 2e (V89) in its §1.13 |
| `docs/payroll-ui-guide.md` | Screen by screen: route, API binding, states, errors, permissions, design kit |
| `docs/payroll-redesign-mockup.html` | Setup mockup. Screens `ps`, `stat`, `ded`, `set`, `vac`, `terms`, `slip` |
| `docs/payroll-operations-mockup.html` | Operations mockup (v1.2). Screens `aq` (S1), `day` (S2), `daily` (S3a), `reg` (S3b), `entry` (S4), `cred` (S5), `corr` (S5b), `sweep` (S6), `close` (S7), `rep` (S8), `desig` (S9) |
| `docs/attendance-api.md`, `docs/payroll-api.md`, `docs/vacancy-api.md` | The full API references, with every error text |
| `docs/wallet-api.md`, `docs/wallet-ui-guide.md` | Wallet v1: the API contract and the screens (section 1.12, P1-22, P1-23) |

A screen id is the mockup's `data-screen` value. Each P1 item names its section in the UI guide (section 5, "Screen
by screen"). Careful: the UI guide numbers its **screens** P1-P7 (setup) and S1-S9 (operations), plus S10 (the
vacancy type rules, which sit inside `vac`); in this list, P0, P1 and P2 are **priorities**.

**Path shorthand used below**

| Short | Means |
|---|---|
| `api/` | `src/api/adminV1/` |
| `admin/` | `src/modules/admin/` |
| `app/` | `src/app/admin/(panel)/` |

`src/api/javaApi.js` and `src/common/...` are written out in full.

## Contents

1. Before you start
2. Checklist
3. P0: breaks the moment the new backend is deployed
4. P1: new screens and actions to build
5. P2: cleanup
6. Permissions
7. Navigation (`admin/components/Sidebar.jsx`)
8. Do not build yet
9. Backend follow-ups (proposed, not built)
10. Suggested split between developers
11. What was checked, and doubts

---

## 1. Before you start

### 1.1 Release timing

- The P0 fixes only work against the **new** API: they call new endpoints and send new fields. Azure dev runs the new
  API since the deploy of 24 Dec 2026, so release them as soon as they are ready. Don't release them to an
  environment that still runs V66.
- The deploy deletes every payroll credit **by design** (migration V74). The nightly job (step 1h-4, 01:00 India
  time) re-credits the existing attendance on the new engine. To see the credits sooner, one admin with
  `payroll.run_sweep` presses the sweep button once ("Run Sweep Now" today, "Retry now" after P1-10). Until one of
  them has run, credits, reports and month close show nothing.
  - Today's button still calls the right endpoint. Only its result dialog is broken (P0-10).
  - The first run also ends stale test assignments on Azure dev. It records the missed past working days as
    absences, and those end the assignments whose workers stopped coming (`AUTO_EXIT_ABSENCE` after
    `AUTO_EXIT_ABSENCE_DAYS` missed working days in a row, 3 as seeded; `DAY1_NO_SHOW` when the worker never came on
    day 1). That is the business rule working, not an error. Start new assignments to keep testing.
- Since step 1h-4, nobody has to press the sweep every day. The nightly job runs the same walk every night at 01:00
  India time. It does the five things that used to run only through the button:
  - the absences close-out
  - the Salary week-off paid days
  - the retry of a failed credit
  - the forfeit of a failed trial
  - settling an assignment
- The first nightly run after the step 1h-4 deploy also approves, as the system, every attendance request still
  pending from November 2026 or earlier (`SYSTEM_APPROVED`, section 1.3). It also silently approves every pending leave
  application dated up to the day before (`SILENTLY_APPROVED`). On Azure dev all of this is test data.
- Step 2d (V87, V88; built and tested 26 Dec 2026, on Azure dev since 27 Dec 2026, revision 0000087) changes the
  minimum wage rules under the current minimum wage screen: since its deploy, that screen gets 422 for a rate dated
  today or earlier, for switching a rate back on and for switching off a rate that has started. Ship P1-17 soon
  (section 1.8).
- Step 2e (V89; on Azure dev since 27 Dec 2026, revision 0000089) breaks nothing. Its screens (P1-19) call six
  endpoints, which Azure dev has served since that deploy, so release them as soon as they are ready (section 1.9).

### 1.2 Rules for every change

1. **Envelope.** Every response is `{success, data, error}`, and `unwrap` returns `data`. The error is
   `{code, message, fieldErrors[{field, message}], timestamp, traceId}`.
2. **Null fields are left out of the JSON** (`spring.jackson.default-property-inclusion=non_null`, backend
   `application.properties:69`). A renamed field therefore shows as "N/A", never as an error: `money()` prints "N/A"
   for a missing value (`admin/utils/engineMeta.js:203-205`).
3. **Stale data fails quietly.**
   - Unknown body fields and unknown query params are ignored.
   - An old enum value in a query param gives 400 "Invalid value for parameter '{name}'".
   - A missing required query param gives 400 "Missing parameter '{name}'". It used to be a 500.
4. **Paging.**
   - Query params: `page`, `size` (default 100, max 500) and `sort`.
   - Page shape: `{content, page, size, totalElements, totalPages, first, last}`.
   - A sort field that isn't allowed gives 400 "Cannot sort by '{field}'. Allowed fields: …".
   - Exception: a few lists check no sort fields yet: the daily attendance report, a vacancy's applications, leave
     applications, refill signals, the company, vacancy and worker status histories, and worker notes. Sort them only
     by `createdAt` (the daily report also by `checkInAt`): another field, such as `workerName`, can give 500 "An
     unexpected error occurred". The histories and notes always come newest first; the other four have no default
     order, so send a `sort`.
5. **Money.**
   - Never add, subtract or re-round amounts in the browser. Every total comes from the API.
   - Show amounts with `money()`: ₹, Indian grouping, 2 decimals.
   - Credits carry 6 decimals. They are rounded for display only.
6. **Dates and times are IST.**
7. **Crediting runs in the background**, moments after a day becomes final.
   - The response to the request that made the day final still says `credited: false`.
   - Re-fetch after a short wait before you show the lock.
8. **Super Admin.**
   - `GET /admin/account/my-permissions` returns `["*"]` for a Super Admin (backend `AdminAccountService.java:65`).
   - `codesToPermissionMap` (`api/permissions.js:51-57`) turns that into `{ "*": true }`. `hasPermission()` then
     answers `true` for every code (`src/common/hooks/useAdminPermissions.js:46-49`).
   - Super-Admin-only actions have **no permission code**. Gate them on the Super Admin flag, never on
     `hasPermission()`.
     - The flag is `useEntityNames().isSuperAdmin` (`admin/adminhooks/useEngineData.js:153`).
     - It comes from the stored `superAdmin` field (`api/session.js:12`).
9. **403** always says "You do not have permission to perform this action" (`ACCESS_DENIED`).
10. **Show the server's texts.** Don't pre-check business rules in the browser: windows, limits, duplicate names,
    minimum wage and so on. The server answers with exact sentences.
11. **Look and feel:** follow the mockups' design kit. The UI guide maps it to Tailwind.

### 1.3 Step 1h-4: the background jobs (24 Dec 2026)

Step 1h-4 (Flyway V81) adds three background jobs on the server, on India time: forgotten check-outs at 5 past every
hour, the nightly job at 01:00, and a retry of failed background work every 15 minutes. No endpoint was added, removed
or renamed, and no request changed; the responses only gain things (`docs/frontend-api-changes.md` §1.7). What
changes in atw-admin, screen by screen:

| Screen | What changes | Item |
|---|---|---|
| Payroll credits: the sweep button | Optional now: the nightly job runs the same walk every night at 01:00. Keep the button, labelled **"Retry now"**, as an optional action for an admin who wants the credits sooner, for example right after fixing a missing setting | P1-10 |
| Approvals queue, day view, daily report, monthly register | At 01:00 on the Billing day (the 5th as seeded), the system approves every request still pending from an earlier month. Show `SYSTEM_APPROVED` as a **"System-approved"** badge with the title "Approved by the system (billing day)" (UI guide §2.6), decided by "System" (`decidedBy.name`; `decidedBy` has no `id` key, so check `decidedBy.userType === "SYSTEM"`). It is final: no actions. *(Since step 2a-2: except correction requests, which always wait for an admin, section 1.5.)* | P0-4, P1-1 |
| Daily attendance, approvals queue, day view | Forgotten check-outs arrive on their own: within about an hour after a day's check-out closes, the day shows the check-out pre-filled at the shift end and a pending `FORGOTTEN_CHECKOUT` request with no `requestedBy`. The daily page's copy "nothing does this automatically" must go | P1-3 |
| Payroll Setup → Payroll Settings | 27 keys: a new **Billing day** row (`BILLING_DAY`, group Billing, a whole number from 2 to 28, narrowed to 2 to 7 by step 1i, seeded 5, shown as "5 of the month"). The preview's new `warnings[]` and the save's `warnings[]` show as **yellow notices** that never block Save | P1-5 |
| Leave applications, wherever atw-admin shows them (not analysed at `8a28662`) | A leave still `PENDING` turns `SILENTLY_APPROVED` at 01:00 on the day after its leave date, with no `decidedBy`. Add it to the status labels, for example "Approved (no answer)" (a recommendation). Deciding it afterwards gives 422 "This leave application has already been resolved (current status: SILENTLY_APPROVED)." Like an admin's approval, it draws 1 Earned Leave day (`elApplied: true`) only on a Salary assignment, and only when the leave date is one of the assignment's working days (not a week-off), the worker didn't come to work that day, and at least one whole EL day is left at that company; otherwise the leave is approved but unpaid (`elApplied: false`). These three conditions await the owner's confirmation | — |

Since step 1i the nightly job also releases last month's Salary pay on billing day for every company that hasn't
released it (section 1.4). It never fully closes a month: that stays manual (P1-11). Where the mockups or the UI
guide still mark one of these items "Coming later (1h-4)", it is built now.

### 1.4 Step 1i: Salary money Pending and Released (V82)

Step 1i (Flyway V82) makes a credit's `status` its money state, and rebuilds month close around "Release last month"
(`docs/frontend-api-changes.md` §1.8 has the full before and after). **V82 runs on Azure dev since 25 Dec 2026, so
the credits screen and the month close screen of the deployed atw-admin are broken until these changes ship: ship
them as soon as you can.**

- Daily, Hourly and Piece Rate pay is **Released** the moment it is credited. Salary pay waits as **Pending** until
  its payroll month is released ("Release last month", from the 1st; if nobody does, the nightly job does on billing
  day), or until the worker leaves (released at exit). An unpaid trial's pay is **Held** until the trial is passed,
  or **Forfeited**.
- **"Released" moves no money yet:** the wallet isn't built. *(Since wallet v1, section 1.12: Released pay is what
  the worker can withdraw.)*

| Screen | What changes | Item |
|---|---|---|
| Enum and label maps | Credit statuses are `HELD`, `PENDING`, `RELEASED`, `FORFEITED` (labels Held (trial), Pending, Released, Forfeited). The old values are gone: a filter that sends one gets 400 "Invalid value for parameter 'statuses'". New release kinds: `AT_ONCE`, `MONTH_RELEASE`, `EXIT` (At once, With the month, At exit) | P0-4 |
| Payroll credits: list and detail (`PayrollCredits.jsx`, `CreditDetailModal`, also used by `PayrollAnomalies.jsx`) | New badges and filter values; `payrollMonthCloseId` is gone, so drop the "Closed" mark; add the job type (`vacancyType`) and, on a Released credit, the release kind and `releasedAt`; a note on a Pending credit | P1-9 |
| Month close (`MonthClose.jsx`) | Rebuilt: a month overview of every company, "Release…" per company and "Release all…", a company card with Pending and Released totals and who released and fully closed it, "Close fully…" once released (the server refuses before billing day with a 422). The read answers 200 for a month never closed (no more 404), `creditsAdvanced` is now `creditsReleased`, and no call answers 500 for a wrong state | P1-11 |
| Payroll reports (`PayrollReports.jsx`) | Pay slip: "of which Pending" (`totalPendingNet`) and "of which Released" (`totalReleasedNet`) under the net. Salary sheet: Pending (`pendingNet`) and Released (`releasedNet`) columns. Earning calendar: the new status labels | P1-12 |
| Payroll Setup → Payroll Settings | Billing day takes a whole number from 2 to 7, with a new `usedFor` text. Built from the settings metadata, so no code change | P1-5 |

On Azure dev, the first nightly run after the V82 deploy (01:00) releases November 2026 Salary pay for every company
that hasn't released it (and any older month still holding Pending pay). During the few minutes of the deploy itself,
the credit screens may fail: reload once the new revision serves.

### 1.5 Step 2a-2: attendance corrections (V84)

Step 2a-2 (Flyway V84) lets an admin correct a day that is already credited to payroll (`docs/frontend-api-changes.md`
§1.9 has the full before and after; the endpoints are in its §3.4 and §7.2). A maker previews and submits a correction
request, a different admin reviews and approves it, and payroll then posts the pay difference as `CORRECTION`
credits. Step 2a-1 (Flyway V83) built that payroll part, with no endpoint or field of its own. **Nothing is removed or
renamed, but the label maps need the new codes** (a code without meta shows blank, or throws in a filter: P0-4).
V84 runs on Azure dev since 25 Dec 2026, ahead of these changes: until they ship, the deployed atw-admin shows a new
code blank and titles a new anomaly type's resolve dialog "Resolve undefined" (P0-4). Ship them soon.

- **Maker-checker.** The maker needs `attendance.manual_entry`. The checker needs `attendance.approve` and must be a
  different admin. The submit approves it at once (`SELF_APPROVED`) only when no other active admin holds
  `attendance.approve`, the gross change is at most ₹5,000.00 either way (and so is the day's self-approved change in
  all, its earlier self-approved corrections added), and nothing new becomes payable.
- **The fingerprint.** Preview first, then submit (or approve) with that preview's `fingerprint`. When the amounts
  changed in between, the server answers 409: preview again.
- **While a correction waits, the day stays paid as it was.** Rejecting one changes nothing. Billing day never
  approves one, and bulk approve refuses it.
- **Pay taken back** is "to recover" (`toRecover`). It is already inside the released totals, and since wallet v1
  it lowers what the worker can withdraw (section 1.12).

| Screen | What changes | Item |
|---|---|---|
| Enum and label maps | `APPROVAL_SUBJECTS` gains `CORRECTION` (the summary lists it last). `LIVE_CREDIT_TYPES` gains `CORRECTION`. `ANOMALY_TYPES` gains `CORRECTION_LIMITED`, `DEDUCTION_OVER_WALL`, `MONTH_NET_NEGATIVE` and `RELEASE_SHORTFALL`. New labels for the credit detail's line kinds | P0-4 |
| Attendance day view, daily report, monthly register | "Correct this day" on a credited row (`row.credited`), for `attendance.manual_entry` holders | P1-2, P1-3 |
| The correction dialog (new) | The check-in and check-out, or "Absent"; the units on a Piece Rate assignment; the overtime minutes only in Manual overtime mode; a required reason. Preview shows the day before and after, the money per credit, the months it is paid in, the day's age, `newCreditTypes` and `selfApproval`. Submit sends the preview's `fingerprint`, then shows `selfApproval.waitsBecause` | P1-13 |
| Approvals queue | A `CORRECTION` tab and rows: prior → corrected, the reason, the previewed amounts. Approve opens the checker's preview and sends its `fingerprint`; a 409 asks for a new review. Keep CORRECTION rows out of bulk approve. Reject works as for any subject | P0-2, P1-1 |
| Payroll credits: list and detail | `CORRECTION` credits, with signed amounts, in the list and the type filter. The detail shows the chain: a correction's approval record (`correction`) and the credit it corrects (`original`); any other credit's `corrections[]`; "To recover" (`toRecover`); the statutory `lineKind` | P1-9 |
| Corrections list (new) | `GET /admin/payroll/corrections`: its own page under Payroll, or a tab on the credits page (a recommendation) | P1-14 |
| Payroll reports (`PayrollReports.jsx`) | Pay slip: a Corrections block (`corrections[]`) and "To recover" (`toRecover`); the totals already include them. Salary sheet: `creditDaysCount` has a new rule (show it as sent). Earning calendar: correction rows (`correction: true`) after the day's own rows | P1-12 |
| Payroll anomalies (`PayrollAnomalies.jsx`) | Four new types; `periodMonth` on `MONTH_NET_NEGATIVE`; **no Resolve button** for `MONTH_NET_NEGATIVE` (it resolves by itself; a resolve gets 422) | P1-15 |

V84 adds columns, CHECKs and indexes only: it changes no existing row. Nothing is corrected on Azure dev until an
admin submits a correction request. From the first night after the deploy, the nightly job also runs a "Month net"
step: it checks again the open `MONTH_NET_NEGATIVE` anomalies and the worker-months with a credit created or changed
in the last 2 days.

### 1.6 Step 2a-3: late-notice arrears (V85)

Step 2a-3 (Flyway V85) posts arrears when a Super Admin saves a late government notice (a statutory change with
`lateNotice: true` for a date that has already started, for example Employee ESIC 0.75% → 1.00% from 1 April, saved on
20 May). `docs/frontend-api-changes.md` §1.10 has the full before and after; the endpoints are in its §7.2 and §7.3.
**On Azure dev since 26 Dec 2026 (V85).** **Nothing is removed or renamed, but the label maps need the new
codes** (P0-4). The late-notices view has **no mockup yet**: build it from the UI guide's S5c.

- **What payroll does.** When the notice only changes rates, every credit already made for its dates gets one arrears
  correction: a `CORRECTION` credit with a statutory line of the new kind `ARREARS` (base 0, the saved base × the
  rate difference), paid in the first month that isn't released. Payroll posts them in the background right after the
  save and checks again every night; nobody presses anything. A notice that changes more than rates gets none: it is
  `NOT_AUTOMATIC`, settled by hand. A credit payroll can't work out by itself raises `ARREARS_NOT_AUTOMATIC`.
- **No new permission.** The late-notices list uses `payroll.view_credits`.
- **Attendance:** a correction of a day whose statutory rules a late notice changed is no longer refused (the text
  changes; nothing to build).

| Screen | What changes | Item |
|---|---|---|
| Enum and label maps | `ANOMALY_TYPES` gains `ARREARS_NOT_AUTOMATIC`. The statutory line kinds gain `ARREARS`. New maps: the correction source (`ATTENDANCE`, `LATE_NOTICE`) and the late-notice status (`NOT_STARTED`, `PENDING`, `DONE`, `NOT_AUTOMATIC`) | P0-4 |
| Late notices (new, no mockup yet) | `GET /admin/payroll/late-notices`: a read-only table of the notices, their status, rate changes and what was posted; a tab next to the corrections list (a recommendation) | P1-16 |
| Corrections list | A Source column and filter (`source=ATTENDANCE` / `LATE_NOTICE`). A `LATE_NOTICE` row has no maker or checker: show "Payroll (late notice)" | P1-14 |
| Payroll credits: detail | The correction's source; on `LATE_NOTICE`, the notice and no maker or checker; the label "Arrears" for the statutory `lineKind` `ARREARS`, with its note | P1-9 |
| Payroll Setup: Statutory | The late-notice warnings now say what payroll does with the credits already made: show them as sent (as today), and after saving a late notice offer a link to the late-notices view | P1-5 |
| Payroll anomalies | One new type, `ARREARS_NOT_AUTOMATIC`, resolved by hand once the credit's arrears are settled; `statutoryCategoryVersionId` names the notice | P1-15 |
| Payroll reports | Nothing to build: the pay slip's Corrections block lists arrears too, with the rate change as "what changed" | — |

V85 adds columns, CHECKs, a unique key, a unique index and a table, and widens a column: it changes no existing row.
Nothing is posted on Azure dev until a Super Admin saves a late notice; the nightly job's new last step, "Arrears",
picks up any notice not finished.

### 1.7 Step 2b: the Fixed-mode month-end adjustment (V86)

Step 2b (Flyway V86) makes the Month days setting's Fixed mode change Salary pay. In Fixed mode an unpaid absence must
cost salary ÷ N, but the Salary day credits cut it at salary ÷ the days in the month, so payroll posts the difference
as one signed month-end adjustment credit per Salary assignment and month (Example 4: ₹20,000, a 31-day month, 2
unpaid absences, Fixed 26: −248.138958). `docs/frontend-api-changes.md` §1.11 has the full before and after; the
fields are in its §7.2 and §7.4, the preview text in its §6.5. **Built and tested 26 Dec 2026 (V86), on Azure dev since 26 Dec
2026, revision 0000085.** **Nothing is removed or renamed, and there is no new endpoint, screen or permission, but the label maps need
the new credit type** (P0-4).

- **What payroll does.** At a Salary month's end (the nightly walk, or Retry now), and again after a later change to
  the month (an approved correction, Earned Leave drawn for a past day, a day credited late), payroll posts a
  `MONTH_END_ADJUSTMENT` credit for what the month still owes or takes back. A later change posts a new difference
  row, never an edit. The credit has no attendance row and, for now, no statutory, fund or deduction, so its net
  equals its gross. With Calendar Month days, the default and production's setting, nothing is posted.
- **No new permission.** The credits screens and the reports keep their permissions.
- **The mockups are behind.** The setup mockup v3.5 still badges the adjustment "Coming later (Phase 2)" and shows the
  old Month days note; no mockup shows an adjustment row yet. Follow the server and the UI guide.

| Screen | What changes | Item |
|---|---|---|
| Enum and label maps | `CREDIT_TYPES`, `CREDIT_TYPE_META` and `LIVE_CREDIT_TYPES` gain `MONTH_END_ADJUSTMENT`. The earning `lineKind` `MONTH_END_ADJUSTMENT` is produced now. A new map for the adjustment's `trigger` (`WALK`, `CHECK`, `CORRECTION`, `EL_DRAW`, `DAY_CREDITED`) | P0-4 |
| Payroll credits: list and detail | The new type, with signed amounts and no attendance link. On the detail, a "Month-end adjustment" block from `monthEndAdjustment` (16 read-only fields) and "To recover" by the new rule | P1-9 |
| Payroll reports: pay slip | `earnings[]` rows gain `lineKind` and `workMonth`. The adjustment rows come after the component rows, named like "Month-end adjustment (Oct 2026)", with no `payComponentId`. `toRecover` can include an adjustment | P1-12 |
| Payroll reports: salary sheet and earning calendar | One "Month-end adjustment" entry per worker (key its column by `lineKind`); the calendar's adjustment row, last on its date | P1-12 |
| Payroll Setup: Payroll Settings | The Month days preview of a change to Fixed ends with a new note: show `text` as sent (as today) | P1-5 |
| Retry now, month close, anomalies, ECR/ESIC | Nothing to build. A refusal shows in Retry now's `problems[]` as sent; month close totals include the adjustments; no new anomaly type; an adjustment is never in the ECR/ESIC file | — |

V86 adds a column, CHECKs and two unique indexes, rewrites three CHECKs and re-creates one unique index: it changes no
existing row. On Azure dev (since 26 Dec 2026), nothing is posted while Month days is Calendar (as seeded); to see an
adjustment, a Super Admin schedules Fixed from a coming 1st, on test data only, and a Salary month under Fixed has to
end. `creditTypes=MONTH_END_ADJUSTMENT` works on Azure dev since the V86 deploy; a server before V86 answers 400.

### 1.8 Step 2d: impact previews, change notices and the minimum-wage date rules (V87, V88)

Step 2d (Flyway V87 and V88) does three things. The statutory and Payroll Settings previews, and a new minimum-wage
preview, say who a change touches. Saving a change emails the owners of the affected companies. And a minimum wage now
starts tomorrow or later, unless a Super Admin saves it as a late government notice. `docs/frontend-api-changes.md`
§1.12 has the full before and after, with every field and server text.
**Built and tested 26 Dec 2026 (V87, V88), on Azure dev since 27 Dec 2026, revision 0000087.** **Nothing is removed or renamed, but the minimum
wage screen breaks at the deploy**: a rate dated today or earlier, switching a rate back on, and switching off a rate
that has started all answer 422. The label maps need the new change-notice codes (P0-4).

- **What payroll does.** A moment after a statutory version, a Payroll Settings change that reaches running vacancies
  or a minimum wage is saved, payroll emails the owner of each company with a running vacancy the change touches, and
  records who was told. It sends a reminder 3 days before the change starts (09:00 India time), and a "withdrawn"
  email when a change is cancelled before its date. Nobody presses anything, and a failed email never undoes the
  change. The email shows the reason of a statutory or minimum wage change, never a Payroll Settings change's (that
  one is internal, kept for the audit trail). A late minimum wage posts nothing for the credits already made: staff
  settle them by hand.
- **No new permission.** The minimum-wage preview uses `minimum_wage.create`; the change-notices list uses
  `payroll.setup_view`, and a notice's detail, which shows the owners' emails, needs `payroll.setup_view` and
  `company.view` (403 when either is missing). A minimum wage late notice also needs a Super Admin (the server
  answers 403 otherwise).
- **No mockup yet.** The setup mockup v3.5 still marks the statutory counts and notices "Coming later (Phase 2)", and
  no mockup shows the minimum wage rules or a change-notices screen. Follow the server, `docs/frontend-api-changes.md`
  §1.12 and the UI guide.

| Screen | What changes | Item |
|---|---|---|
| Enum and label maps | New maps: the change notice's `sourceKind` (`STATUTORY_VERSION`, `PAYROLL_SETTING`, `MINIMUM_WAGE_RATE`), `noticeKind` (`CHANGE`, `REMINDER`, `WITHDRAWN`) and `status` (`PENDING`, `DONE`) | P0-4 |
| Minimum wage: form | The date from tomorrow (India date). For a Super Admin only, a "Late government notice" option that allows today or earlier and makes a reason required (at most 500 characters); otherwise an optional reason. A Preview step (`POST .../minimum-wage-rates/preview`) with the change line, the warnings and the impact box, and a confirm that says the affected companies are emailed | P1-17 |
| Minimum wage: list and history | A "Late notice" tag (`lateNotice`), the reason, and on a late notice the rate it replaced (`replacesRateId`). "Switch off" only on an ACTIVE rate whose date is after today; no "Switch on" on an INACTIVE rate; bulk status shows each refused id's reason | P1-17 |
| Payroll Setup: Statutory and Payroll Settings previews | An impact box from the new `impact` block: the scope, the counts, the top 10 companies, the money (statutory only), the credits already made (late notice only) and the notes. The confirm says when saving emails the companies (`companiesNotified`) | P1-5 |
| Change notices (new, no mockup yet) | `GET /admin/payroll/change-notices` and `.../{id}`: a read-only list under Payroll Setup, with a detail of who was told (the detail also needs `company.view`: it shows the owners' emails) | P1-18 |

V87 adds three columns to the minimum wage rates, with their checks (every existing rate reads `lateNotice: false`).
V88 adds the two change-notice tables and the email template. Neither changes an existing row. **V87 and V88 are on
Azure dev since 27 Dec 2026, so the emails there are real** (ZeptoMail): every statutory save or cancel, every save or cancel of a setting
that tells companies, and every minimum wage save or switch-off emails the owners of the test companies with running
vacancies. Make such changes there only when that is meant, and check the change-notices list for who was told.
The notices are on unless the server switch `ATW_CHANGE_NOTICES_ENABLED` is set to false (Azure dev needs no new
setting). While it is off, no notice is recorded or emailed and no reminder runs, and a change saved then is never
told later, so the list has no row for it.

### 1.9 Step 2e: moving running vacancies to a newer Pay Structure version, and breaking a lock (V89)

Step 2e (Flyway V89) gives a Super Admin a tool for the locked pay terms of running vacancies. A **move** puts one
vacancy, or every running vacancy of a type, on a newer ACTIVE Pay Structure version from a future date. A **lock
break** changes 1 to 20 company values of one vacancy from a future date, on its own version and inside that version's
limits. Each has a preview, and a saved change can be cancelled before its date. `docs/frontend-api-changes.md` §1.13
has every field, rule and server text.
**On Azure dev since 27 Dec 2026 (V89, revision 0000089).** **Nothing is removed or renamed, and no current screen
breaks**: the pay terms answer only gains fields, and the Activate message gains a sentence. The label maps need the
new codes (P0-4).

- **What payroll does.** From the change's date, payroll pays the vacancy with the new terms; the days before keep the
  old ones, and nothing already credited changes. Only payroll's terms change: the vacancy's own fields and its
  `payValues` stay as published. Right after a save, payroll emails the owner of each company with a changed vacancy
  (step 2d's change notices, section 1.8), reminds them 3 days before the date, and tells them when the change is
  cancelled. The reason stays internal. Workers are not messaged: the save records which workers to tell later.
- **No new permission.** All six new endpoints are Super Admin only (section 6.3). Reading the pay terms stays
  `vacancy.view`.
- **The mockup.** The setup mockup v3.5 shows both tools on the `terms` screen with a blue "New in step 2e" badge:
  their dialogs and previews, "View change" and the cancel (`?shot=terms-move-preview`, `?shot=terms-change`). It
  differs from the server in a few points (UI guide P6, "Differs from the mockup"): its break dialog sets one value
  and no Overtime hours, where the server takes 1 to 20 values and Overtime's hours; it works out its previews, skips
  and money in the browser (`carryMove`, `pcPreview`, `moveAnswer`, `breakAnswer`, …): never port them; and its
  other running Daily vacancies are demo data. Follow the server, `docs/frontend-api-changes.md` §1.13 and the UI
  guide.

| Screen | What changes | Item |
|---|---|---|
| Enum and label maps | New maps: the pay terms period `status` (`ENDED`, `IN_FORCE`, `SCHEDULED`); the `changeKind` labels `MOVE` and `LOCK_BREAK`; the change's `scope` (`VACANCY`, `TYPE`) and `status` (`SAVED`, `CANCELLED`); the row `outcome` (`CHANGE`, `SKIP`); the 9 skip reasons and the 8 value change reasons; and `VACANCY_PAY_CHANGE` in the change notice's `sourceKind` | P0-4 |
| Vacancy pay terms | Each period's `status` badge and its last day (`effectiveTo`); MOVE and LOCK_BREAK periods with their reason and who saved them. For a Super Admin: "Move to a newer version" and "Break a lock", each with a preview dialog and a Save that needs a reason, and a link from a period's `changeId` to the saved change | P1-8, P1-19 |
| Payroll Setup: Pay Structures | For a Super Admin, after Activate: move every running vacancy of the type to the version just activated (scope `TYPE`), with the same preview (a recommendation for the place) | P1-5, P1-19 |
| Saved pay terms change (new dialog; mockup `?shot=terms-change`) | `GET /admin/payroll/vacancies/pay-terms/changes/{changeId}`: what was saved, by whom, for which vacancies, and what was skipped; "Cancel" before its date, with a reason. There is no list of changes | P1-19 |
| Change notices | The rows and the filter gain `sourceKind` `VACANCY_PAY_CHANGE` | P1-18 |

V89 adds two tables and a column, and changes no existing row: every existing pay terms period stays a PUBLISH period.
**V89 is on Azure dev since 27 Dec 2026, revision 0000089, so the emails there are real** (ZeptoMail): every move or
lock break saved there, and every cancel, emails the owners of the test companies whose vacancies it changes. Make
such changes there only when that is meant, and check the change-notices list for who was told.

### 1.10 Step 2f: company festivals and Festival Pay (V97)

Step 2f (Flyway V97) gives each company a festival calendar. An admin adds a festival (a date tomorrow or later, a
name, a Festival Pay multiplier, and what it covers: all the company's vacancies, those at some addresses, or chosen
vacancies). A worked festival then pays the day plus (multiplier − 1) × the day's pay as a `FESTIVAL_WORK` credit; a
Salary worker is paid it whether or not they come; the other workers have a day off (no absence). The company owner
is emailed on every add, change and delete. `docs/frontend-api-changes.md` §1.15 has every field, rule and server
text; `docs/payroll-api.md` §6.16 the full contract; the UI guide P9 the screen.
**Built and tested 29 Dec 2026, on Azure dev since 30 Dec 2026, revision 0000094.** **Nothing is removed or renamed, and no current screen
breaks**, but the vacancy form must stop offering Festival Pay (the server now refuses it).

| Screen | What changes | Item |
|---|---|---|
| Festivals (new page) | The list per company, the detail drawer (covered vacancies, history), the Add / Change dialog and Delete | P1-20 |
| Enum and label maps | `FESTIVAL_WORK` is now produced (label "Festival work"); new anomaly type `FESTIVAL_OUTSIDE_LIMITS`; change notice `sourceKind` `FESTIVAL`; festival `scope` (`ALL`, `SITE`, `VACANCY`), `status` (`ACTIVE`, `DELETED`) and history `action` (`ADDED`, `CHANGED`, `DELETED`) | P0-4 |
| Vacancy form | Festival Pay comes with `editable: false` and a `note`: show the note read-only, never send it in `payValues` | P1-7 |
| Payroll credits | Show `FESTIVAL_WORK` in the type filter and the rows | P1-9 |
| Payroll anomalies | `FESTIVAL_OUTSIDE_LIMITS` | P1-15 |
| Change notices | The rows and the filter gain `sourceKind` `FESTIVAL` | P1-18 |
| Sidebar | Payroll → **"Festivals"** | section 7 |

Two new permission codes, granted to no role: `payroll.view_festivals` and `payroll.manage_festivals` (section 6.2).

### 1.11 Step 2c: month-end rounding (V98)

Step 2c (Flyway V98) rounds each worker's month at each company once, at month end: every earnings row to the paisa
(the rows add up to the gross), every statutory row to the paisa for now, and the net up to the next rupee as its own
Round off line. "Close fully" freezes those figures and posts one `ROUNDING` credit per worker so the month's credits
add up to the net (ATW pays it). `docs/frontend-api-changes.md` §1.16 lists every new field; `docs/payroll-api.md` §3
and §6.4–§6.5 the full contract; the UI guide P10 the screens. **Built and tested 30 Dec 2026, on Azure dev since 30 Dec 2026, revision 0000096.** **Nothing is removed
or renamed, and no current screen breaks**; the report totals change amount.

| Screen | What changes | Item |
|---|---|---|
| Pay slip, salary sheet | "Net before rounding" and "Round off" rows above the net; a "Provisional" badge until the month is fully closed; the pay slip's per-company block | P1-21 |
| ECR / ESIC file | A "Provisional" badge per row (`figuresStatus`) | P1-21 |
| Month close | The `rounding` summary after "Close fully" | P1-21 |
| Enum and label maps | Credit type `ROUNDING` ("Rounding"); figures status `PROVISIONAL`, `FINAL`, `CLOSED_BEFORE_ROUNDING`; setting choices `UP_TO_RUPEE`, `PAISA` | P0-4 |
| Payroll credits, earning calendar | `ROUNDING` rows (type filter and rows) | P1-9 |
| Payroll Settings | The new key "Month-end net rounding" shows on its own (the screen lists what the server sends) | — |

No new permission code.

### 1.12 Wallet v1: the worker wallet (V99, V100)

Wallet v1 (Flyway V99 for slices 1 and 2, V100 for slice 3) shows each worker's pay and lets an admin ask for a
withdrawal **for** the worker; finance then pays it **by hand** in the bank portal and records the bank's UTR. The
wallet keeps no copy of pay: Available = Released − withdrawals on their way − withdrawals paid, read from payroll
every time. `docs/frontend-api-changes.md` §1.17 lists what is new; `docs/wallet-api.md` is the full contract;
`docs/wallet-ui-guide.md` the screens (there is no mockup); `postman/ATW-Wallet.postman_collection.json` the
requests. **On Azure dev since 30 Dec 2026** (PR #60). **Nothing is removed or
renamed, and no current screen breaks.**

| Screen | What changes | Item |
|---|---|---|
| Worker wallet (new page) | The figures, the open withdrawal, this month's free withdrawals, the bank status, the Earnings and Withdrawals tabs, and the Withdraw dialog (quote, then request) | P1-22 |
| Withdrawals (new page) | The finance queue, oldest first, and one withdrawal with its actions (take to bank, paid with UTR, failed, returned, reject, cancel) and the two-person rule | P1-22 |
| Wallet settings (new page) | The three settings, their history, and (Super Admin) schedule and cancel a change | P1-22 |
| Workers below zero (new page) | The list of workers whose Available is below zero | P1-22 |
| Worker profile | A "Wallet" button or tab that opens the worker's wallet | P1-22 |
| Correction dialog and the checker's correction preview | The new `balanceImpact` warning, and the new 422 `CORRECTION_MAKES_BALANCE_NEGATIVE` on approve and on a self-approving submit | P1-23 |
| Enum and label maps | Withdrawal statuses (`REQUESTED`, `PROCESSING`, `PAID`, `FAILED`, `RETURNED`, `REJECTED`, `CANCELLED`), earnings statuses, release kinds, the below-zero `lastSource` values | P1-22 (labels in `docs/wallet-ui-guide.md` §4) |
| Sidebar | A **Wallet** section: Withdrawals, Workers below zero, Settings | section 7 |

Three new permission codes, granted to no role: `wallet.view`, `wallet.withdraw`, `wallet.payout` (section 6.2).
Changing a wallet setting is Super Admin only (section 6.3).

### 1.13 Steps 2g and 2h: the minimum-wage report and Cancellation Compensation (V101)

Built and tested 30 Dec 2026, simple versions (plan §18 BA, BB). Step 2g adds a minimum-wage report and two
credit-list filters; step 2h lets an admin **cancel or shorten a published vacancy for the company** (there is no
company portal), see the Cancellation Compensation first, confirm it with who asked, and read the charges.
`docs/frontend-api-changes.md` §1.18 lists what is new; `docs/payroll-api.md` §6.5 and §6.17 and
`docs/vacancy-api.md` §5.4 are the contracts. **Nothing is removed or renamed, and no current screen breaks.**

| Screen | What changes | Item |
|---|---|---|
| Payroll Reports | A **"Minimum wage"** tab: month (required) and company (optional) filters, one row per company and vacancy | P1-24 |
| Credits | Two filters: "Topped up" and "Below minimum (Piece Rate)"; a report row links here with them | P1-24 |
| Vacancy detail | **"Cancel vacancy"** and **"Shorten"** buttons on a published vacancy (`vacancy.cancel`), each a preview then confirm dialog | P1-24 |
| Cancellation Compensation (new page) | The list (filters: company, vacancy, status), one charge with each worker's share, what each company owes, and (Super Admin) Void | P1-24 |
| Pay Structure editor | Cancellation Compensation can't be made inactive: the server answers 422 with the reason; hide or disable that switch | P1-24 |
| Enum and label maps | Charge statuses `AWAITING_PAYMENT` (Awaiting payment), `NO_CHARGE` (No charge), `VOIDED` (Voided); actions `CANCEL`, `SHORTEN`; vacancy status `CANCELLED` and booking end reason `VACANCY_CANCELLED` now appear | P1-24 |

No new permission code: `vacancy.cancel` (V47) is used for the first time, granted to no role; the reads use
`payroll.view_reports`; Void is Super Admin only.

### 1.14 Vacancy hardening: current and history lists, EXPIRED, one booking per day (V102)

Built and tested 2 Jan 2027 (plan §18 BC). `docs/frontend-api-changes.md` §1.19 lists what is new;
`docs/vacancy-api.md` is the contract. **One change can affect a current screen: the vacancy list now shows only
current vacancies (`DRAFT`, `PUBLISHED`) when no status filter is chosen.**

| Screen | What changes |
|---|---|
| Vacancy list | Two tabs: **Current** (no `scope`) and **History** (`scope=HISTORY`: expired and cancelled). A status filter alone still searches every vacancy |
| Vacancy status badge and filter | `COMPLETED` is now `EXPIRED` ("Expired", neutral badge) |
| Vacancy detail and edit | An `EXPIRED` vacancy is read-only (hide Edit, Cancel, Shorten). A vacancy whose end date has passed can't get a later end date: disable that field |
| Assign worker dialog | Show the new 422 as it comes: the worker is already booked on another vacancy on shared days (the message names it), or every working day left is a festival |
| Booking end reason labels | `VACANCY_ENDED` ("Vacancy ended") and `VACANCY_CANCELLED` ("Vacancy cancelled") now appear in live data |

No new endpoint and no new permission.

---

## 2. Checklist

Tick an item when it is merged. Section 10 suggests who takes what.

| ID | What | Main files | Mockup | Done |
|---|---|---|---|---|
| **P0-1** | **Show every problem of a 422 (do this first)** | `src/api/javaApi.js`, `admin/components/engine/ui.jsx` | — | [ ] |
| P0-2 | Approving attendance is impossible: the old approve calls are gone | `api/attendanceAPI.js`, `DailyAttendance.jsx`, `AttendanceModals.jsx` | `aq` | [ ] |
| P0-3 | Daily attendance and monthly register lose their approval data | `DailyAttendance.jsx`, `MonthlyRegister.jsx` | `daily`, `reg` | [ ] |
| P0-4 | Enum and label maps (WEEK_OFF, approval statuses, SALARY_DAY, MISSING_DOB, credit statuses of step 1i, the `CORRECTION` subject and the anomaly types of step 2a-2, and step 2a-3's `ARREARS_NOT_AUTOMATIC`, `ARREARS` line kind, correction source and late-notice status, and step 2b's `MONTH_END_ADJUSTMENT` credit type and adjustment trigger, and step 2d's change-notice `sourceKind`, `noticeKind` and `status`, and step 2e's `VACANCY_PAY_CHANGE` and pay terms change codes, and step 2f's `FESTIVAL_WORK` label, `FESTIVAL_OUTSIDE_LIMITS`, `FESTIVAL` source and festival codes) | `api/attendanceAPI.js`, `api/payrollAPI.js`, `admin/utils/engineMeta.js` | — | [ ] |
| P0-5 | Attendance modals: result texts and the raw-record dialog | `AttendanceModals.jsx` | `entry`, `day` | [ ] |
| P0-6 | Company Settings: grace range from a removed API; normal-day mode | `AttendanceSettings.jsx` | — | [ ] |
| P0-7 | Deduction create → 400 | `DeductionModal.jsx`, `api/payrollAPI.js` | — | [ ] |
| P0-8 | Deductions list: filter ignored, Type sort → 400, Approve/Reject gone | `Deductions.jsx` | — | [ ] |
| P0-9 | Payroll credits: Gross and every split show "N/A" | `PayrollCredits.jsx` | `cred` | [ ] |
| P0-10 | Sweep result shows "[object Object]" | `PayrollCredits.jsx` | `sweep` | [ ] |
| P0-11 | Payroll reports: four tabs show "N/A" | `PayrollReports.jsx` | `rep`, `slip` | [ ] |
| P0-12 | Vacancy form: dead fields, overtime 422, trial lock | `vacancyUtils.js`, `VacancyForm.jsx` | `vac` | [ ] |
| P0-13 | Vacancy view: cost card and snapshot show "N/A" | `VacancyViewModal.jsx` | `vac`, `terms` | [ ] |
| P0-14 | Hide the two dead menu entries | `Sidebar.jsx` | — | [ ] |
| P1-1 | Approvals queue (full), with the sidebar badge, and `CORRECTION` rows (step 2a-2) | new page + route | `aq` | [ ] |
| P1-2 | Attendance day view: history, the credited lock and "Correct this day" (step 2a-2) | new drawer | `day` | [ ] |
| P1-3 | Daily attendance and monthly register: decisions, lock, counts | `DailyAttendance.jsx`, `MonthlyRegister.jsx` | `daily`, `reg` | [ ] |
| P1-4 | Manual entry, units, forgotten check-out, face punch | `AttendanceModals.jsx` | `entry` | [ ] |
| P1-5 | Payroll Setup: Pay Structures, Statutory, Deduction Types, Payroll Settings, with the impact box on the Statutory and Settings previews (step 2d), and the type move entry after Activate (step 2e) | new pages, routes, `api/payrollSetupAPI.js` | `ps`, `stat`, `ded`, `set` (step 2d's counts not shown yet) | [ ] |
| P1-6 | Designation: statutory switches and the gross pay cap | both `EditDesignation.jsx` | `desig` | [ ] |
| P1-7 | Vacancy form: pay options, live cost, type rules, trial unit | `VacancyForm.jsx`, `vacancyUtils.js` | `vac` | [ ] |
| P1-8 | Vacancy view: pay terms (with step 2e's period statuses), cost from the quote, publish | `VacancyViewModal.jsx` | `terms`, `vac` | [ ] |
| P1-9 | Payroll credits: new columns, filters and detail, and the correction chain (step 2a-2; the source and `ARREARS` lines of step 2a-3; the month-end adjustment block of step 2b) | `PayrollCredits.jsx` | `cred` | [ ] |
| P1-10 | "Retry now" (the sweep) | `PayrollCredits.jsx` | `sweep` | [ ] |
| P1-11 | Month close: rebuilt for Release and Release all (step 1i) | `MonthClose.jsx` | `close` | [ ] |
| P1-12 | Reports and the payslip, with the Corrections block (step 2a-2) and the month-end adjustment rows (step 2b) | `PayrollReports.jsx` | `rep`, `slip` | [ ] |
| P1-13 | Correct a credited day: the correction dialog (step 2a-2) | new dialog, `api/attendanceAPI.js` | `day` | [ ] |
| P1-14 | Corrections list (step 2a-2), with the Source column and filter (step 2a-3) | new page or a tab on `PayrollCredits.jsx`, `api/payrollAPI.js` | `corr` | [ ] |
| P1-15 | Payroll anomalies: the four new types, and the one that resolves by itself (step 2a-2); `ARREARS_NOT_AUTOMATIC` (step 2a-3) | `PayrollAnomalies.jsx` | — | [ ] |
| P1-16 | Late notices / arrears (step 2a-3) | a new tab next to the corrections list, `api/payrollAPI.js` | no mockup yet | [ ] |
| P1-17 | Minimum wage: future dates, the late-notice option, the preview and the status rules (step 2d; **breaks at its deploy**) | the existing minimum wage pages and their API wrappers (not analysed at `8a28662`) | no mockup yet | [ ] |
| P1-18 | Change notices: list and detail (step 2d), with step 2e's `VACANCY_PAY_CHANGE` notices | new page under Payroll Setup, `api/payrollSetupAPI.js` | no mockup yet | [ ] |
| P1-19 | Vacancy pay terms: move to a newer version, break a lock, the saved change and its cancel (step 2e; on Azure dev since 27 Dec 2026, revision 0000089) | the pay terms page of P1-8, the Pay Structures page of P1-5, `api/payrollSetupAPI.js` | `terms` (v3.5, "New in step 2e"; differences in section 1.9) | [ ] |
| P1-20 | Festivals: list, detail, add, change, delete (step 2f; on Azure dev since 30 Dec 2026, revision 0000094) | new page + route, `api/payrollAPI.js`, `Sidebar.jsx` | no mockup | [ ] |
| P1-21 | Month-end rounding on the reports and month close (step 2c; on Azure dev since 30 Dec 2026, revision 0000096) | `PayrollReports.jsx`, `MonthClose.jsx` | no mockup | [ ] |
| P1-22 | Wallet v1: the worker's wallet, the finance queue and one withdrawal, the settings, the workers below zero (V99, V100; on Azure dev since 30 Dec 2026) | new pages + routes, new `api/walletAPI.js`, `Sidebar.jsx`, the worker profile | no mockup | [ ] |
| P1-23 | Correction dialog: the wallet balance warning and the new 422 (wallet slice 3, V100) | the dialog of P1-13, the checker's preview of P1-1 | no mockup | [ ] |
| P1-24 | Minimum-wage report, Cancel / Shorten on a vacancy, the Cancellation Compensation page (steps 2g and 2h, V101) | `PayrollReports.jsx`, the credits list, the vacancy detail, a new page + route, `api/payrollAPI.js`, `Sidebar.jsx` | no mockup | [ ] |
| P2-1 | Delete Field Config and Payroll Configuration | pages, routes, wrappers | — | [ ] |
| P2-2 | Delete dead constants; fix stale comments and copy | `api/*.js`, `engineMeta.js` | — | [ ] |
| P2-3 | KYC permission mismatch (pre-existing) | `api/permissions.js`, worker components | — | [ ] |
| P2-4 | Delete the legacy salary screens that do money maths | `salaryCalculationUtils.js` and others | — | [ ] |
| P2-5 | Show times in IST in every browser (pre-existing) | `admin/utils/engineMeta.js` | — | [ ] |

---

## 3. P0: breaks the moment the new backend is deployed

Each item lists the files, what breaks and the exact fix. "Breaks" means: after the deploy, on Azure dev, with the code
of `8a28662`.

### P0-1. Show every problem of a 422 (do this first)

**Files:** `src/api/javaApi.js:148-172` (`apiError`); `admin/components/engine/ui.jsx:24-36` (`showApiError`).

**What breaks**

- The new 422 `BUSINESS_RULE_VIOLATION` answers list **one `fieldErrors` entry per problem**. The entries often have
  **no `field`**: it is null, so the JSON leaves it out. Examples:
  - a vacancy publish with several blocks;
  - Pay Structure, Statutory, Payroll Settings and Deduction Type saves;
  - designation switch changes.
- With several problems, `message` is only a count sentence. Examples from the code:
  - "The vacancy can't be published yet: 3 problems. Fix them and try again."
  - "The change has 2 problems. Fix them and try again."
- `apiError` builds `Object.fromEntries(fieldErrors.map((f) => [f.field, f.message]))` (:151-153). Every entry
  without a field lands on the key `"undefined"`, so **only the last one survives**. Two entries for the same field
  also keep only the last.
- Result: the admin sees "3 problems" and none of the three.

**Fix.** Keep the `fieldErrors` map for the 130 existing callers. Add the full list and the field-less messages.

```js
// src/api/javaApi.js, inside apiError, replacing :151-153
const fieldErrorList = (body.fieldErrors || []).map((f) => ({ field: f.field || null, message: f.message }));
const fieldErrors = {};
fieldErrorList.forEach(({ field, message }) => {
  if (field) fieldErrors[field] = fieldErrors[field] ? `${fieldErrors[field]} ${message}` : message;
});
const generalErrors = fieldErrorList.filter((f) => !f.field).map((f) => f.message);
// ...and return them (:162):
return { code: body.code, message, fieldErrors, fieldErrorList, generalErrors, traceId: body.traceId, status: err.response.status };
```

Then make the other changes:

- Add `fieldErrorList: []` and `generalErrors: []` to the two other returns (:164-170 and :171).
- In `showApiError` (`ui.jsx:24-36`): render a bulleted list under the message when `err.fieldErrorList` has more
  than one entry, or one entry whose text differs from `err.message`.
  - Each line is `{field}: {message}`, or just `{message}` when there is no field.
  - Escape each line with the existing `escapeHtml`.
  - With one problem, the server's `message` already is that problem, so the rule above doesn't repeat it.
- Copy at :32: "an admin must configure it under Payroll → Configuration first" is outdated.
  - `PAYROLL_RATE_NOT_CONFIGURED` (still HTTP 500) now means a Payroll Setting has no value on that date. The
    message is "No value for the payroll setting {KEY} ({label}) on {date}." (backend
    `PayrollSettingLookupImpl.java:49-50`).
  - New text: "A Super Admin must set it in Payroll Setup → Payroll Settings."
- Recommendation: give the new `DAY_CREDITED` code its own look: an info icon and the title "Already credited to
  payroll". Show the server message as it is.

**Done when:** publishing a vacancy that has two blocks shows both texts.

### P0-2. Approving attendance is impossible: the old approve calls are gone

**Files**

- `api/attendanceAPI.js`:
  - :46-48 `approveAttendanceAPI` calls `POST /admin/attendance/{id}/approve`, which was **removed**.
  - :51 `approveUnitsAPI` calls `POST /admin/attendance/{id}/units/approve`, which was **removed**.
  - The comment at :6-9 ("Two independent approval tracks… Neither has a reject action") is false now.
- `admin/pages/attendanceV1/DailyAttendance.jsx`:
  - The row actions "Approve Day" (:246) and "Approve Units" (:249) are `hidden` unless `r.approvalStatus` /
    `r.unitsApprovalStatus` is pending. Both fields were removed, so both actions are **always hidden**.
  - The `ApproveAttendanceModal` mount at :264, and the imports at :31-37.
- `admin/components/attendanceV1/AttendanceModals.jsx`:
  - `ApproveAttendanceModal` (:240-328) and the `approveUnits` helper (:386-403).
  - Their imports at :25 and :27.

**What breaks**

- After the deploy, **nobody can approve or reject attendance in the UI**.
- Pending manual entries, forgotten check-outs, late arrivals, normal days in Manual mode and units hold back the
  day's credit. Pending overtime and week-off work hold back their own extra credit.
- Overtime now defaults to **MANUAL** approval for every company without its own setting (backend
  `AttendanceSettingService.java:33`). So overtime decisions pile up from the first day.

**Fix**

1. Delete the two wrappers, the modal and the helper.
2. Add these six wrappers to `api/attendanceAPI.js`:

```js
const APPROVALS = `${BASE}/approvals`;
export const APPROVAL_SUBJECTS = ["MANUAL_ENTRY", "FORGOTTEN_CHECKOUT", "LATE_ARRIVAL", "NORMAL_DAY", "OVERTIME", "WEEK_OFF_WORK", "UNITS", "CORRECTION"]; // CORRECTION: step 2a-2
// params: { status (default PENDING), subject, companyId | vacancyId | vacancyApplicationId, from, to, overdue, page, size, sort }
//   -> PageResponse<AttendanceApprovalQueueItemResponse>
export const getAttendanceApprovalsAPI = (params) => javaApi.get(APPROVALS, { params }).then(unwrap);
// params: { companyId | vacancyId | vacancyApplicationId } -> { pending, overdue, bySubject[{ subject, pending, overdue }] }
export const getAttendanceApprovalSummaryAPI = (params) => javaApi.get(`${APPROVALS}/summary`, { params }).then(unwrap);
// body is optional: OVERTIME { approvedMinutes } | UNITS { approvedUnits } | FORGOTTEN_CHECKOUT { checkOutAt }; other subjects: none
// CORRECTION (step 2a-2): { fingerprint } is required: the fingerprint of getAttendanceCorrectionPreviewAPI (P1-13)
export const approveAttendanceRequestAPI = (approvalId, body) =>
  javaApi.post(`${APPROVALS}/${approvalId}/approve`, body).then(unwrap);
export const rejectAttendanceRequestAPI = (approvalId, reason) =>
  javaApi.post(`${APPROVALS}/${approvalId}/reject`, { reason }).then(unwrap);
// 1-200 ids -> BulkActionResult { successCount, failures[{ id, reason }] } (always 200)
export const bulkApproveAttendanceAPI = (approvalIds) =>
  javaApi.post(`${APPROVALS}/bulk-approve`, { approvalIds }).then(unwrap);
// -> ManualAttendanceResponse { row, recordedBy, approvalHistory[], adjustments[] }
export const getAttendanceHistoryAPI = (attendanceId) => javaApi.get(`${BASE}/${attendanceId}/history`).then(unwrap);
```

3. **Ship a minimum Approvals queue in the same release.** The rest of P1-1 can follow. The minimum:
   - The route `app/attendance/approvals/page.js`.
   - A list of PENDING requests: worker, date, subject, what was asked, and who asked.
   - **Approve** and **Reject** (with a reason).
   - Hide both buttons on the admin's own requests.

**Rules the actions must follow** (backend `AttendanceApprovalService.java`)

| Subject | Approve body | Reject (and what it does) |
|---|---|---|
| `OVERTIME` | Optional `{approvedMinutes}`, from 1 to the minutes recorded. Leave it out to approve as recorded | Yes: the overtime isn't paid |
| `UNITS` | Optional `{approvedUnits}`, from 0 to the units recorded, at most 2 decimals | Yes: 0 units are paid |
| `FORGOTTEN_CHECKOUT` | Optional `{checkOutAt}` (ISO instant). It may only move the check-out earlier: between the check-in and the pre-filled check-out (the shift end, or the end of the assignment if that came first). Otherwise 422 "A forgotten check-out must be between the check-in (…) and …" | **Never**: 422 "A forgotten check-out can't be rejected: approve it, moving the check-out earlier if the worker left before the shift end." |
| `MANUAL_ENTRY` | **No body** (this row and the next two). Sending anything gives 400 "A MANUAL_ENTRY request is approved as it is: approvedMinutes, approvedUnits and checkOutAt don't apply." | Yes: the day becomes an absence (an unworked week-off on a week-off date). Not when the day's check-out was face-verified (422) |
| `LATE_ARRIVAL`, `NORMAL_DAY` | No body | Yes: the day is still paid, and flagged |
| `WEEK_OFF_WORK` | No body | Yes: the extra week-off pay isn't paid; the hours are |
| `CORRECTION` (step 2a-2) | Required `{fingerprint}`, from the checker's correction preview (P1-1, P1-13). No other field (400). 409 when the amounts changed since that preview: preview again | Yes: nothing changes, and the day keeps its credited facts and pay |

- **Reject reason:** required, 1-500 characters after trimming.
- **A field that doesn't belong to the subject** gives 400, for example "checkOutAt doesn't apply to an OVERTIME
  request."
- **Already decided** (another admin was faster): 422 "This request is no longer waiting for a decision (it is
  APPROVED)." Re-fetch the list.
- **Maker-checker:** the person who asked can't decide. The server answers 422 "You made this request, so a different
  admin must decide it." **The exception is a forgotten check-out:** the admin who flagged it may approve it.
- **Credited day:** only `OVERTIME`, `WEEK_OFF_WORK` and, since step 2a-2, `CORRECTION` can still be decided.
  Everything else gives 422 `DAY_CREDITED`.
- **Permissions:**
  - list, summary and history: `attendance.view`;
  - approve, reject and bulk approve: `attendance.approve`.

### P0-3. Daily attendance and monthly register lose their approval data

**Files**

- `admin/pages/attendanceV1/DailyAttendance.jsx`:
  - :85 is the page's own pending count. It reads removed fields, so it is always 0.
  - :176 (header) and :208-212 (cell): the Approval column reads `r.approvalStatus` and `r.approvalReason`. It is
    always empty.
  - :233-237: the Units cell reads `unitsApprovalStatus` (:236). It is always empty.
  - The approval filter (:8, :49, :51, :71, :147, :171) sends `approvalStatus`. That query param no longer exists and
    is ignored, so **the filter silently returns every row**.
  - :154: the pending notice.
- `admin/pages/attendanceV1/MonthlyRegister.jsx`: the import at :14, the header at :121, the approval cell at
  :143-144, and the units status at :153.

**Fix**

- Read `row.approvals[]`. Each entry is `AttendanceApprovalResponse`: `{id, attendanceId, subject, status, requestedBy,
  requestedAt, requestedMinutes, approvedMinutes, requestedUnits, approvedUnits, enteredCheckInAt, enteredCheckOutAt,
  decidedBy, decidedAt, rejectReason, supersededAt, overdue}`.
  - Show one small badge per entry: "{subject}: {status}". Amber for `PENDING`, red for `REJECTED`, green for the
    approved ones.
  - Units cell: the status of the `UNITS` entry, plus `approvedUnits` when the decision lowered the units.
- Delete the approval filter and the page's own pending count.
  - Link to the Approvals queue instead (P0-2), filtered to the same company or vacancy.
- Show a lock badge when `row.credited` is true. The rest of the lock behaviour is in P1-3.

### P0-4. Enum and label maps

**Files:** `api/attendanceAPI.js:14-15`, `api/payrollAPI.js:10-16`, `admin/utils/engineMeta.js:98-168`.

**What breaks**

- **`WEEK_OFF`**, the new attendance status:
  - it shows as the raw text "WEEK_OFF" (`StatusBadge` falls back to the raw string, `admin/components/engine/ui.jsx:55-70`);
  - it is missing from the status filter (`DailyAttendance.jsx:50`) and from the register tally
    (`MonthlyRegister.jsx:61`).
- **Credit type `SALARY_DAY`** renders as blank: `MetaTag` returns null for an unknown value (`ui.jsx:73-82`). It also
  can't be filtered.
- **Credit type `TRIAL` is gone.** Picking "Trial" in the credits type filter (`PayrollCredits.jsx:231`, which uses
  `LIVE_CREDIT_TYPES`) gives 400 "Invalid value for parameter 'creditTypes'".
- **Anomaly `MISSING_DOB`:**
  - it renders as blank (`PayrollAnomalies.jsx:168`);
  - its resolve dialog is titled "Resolve undefined" (:71).
- **Step 2a-2 (V84)** adds the subject `CORRECTION` and four anomaly types (`CORRECTION_LIMITED`,
  `DEDUCTION_OVER_WALL`, `MONTH_NET_NEGATIVE`, `RELEASE_SHORTFALL`; section 1.5). A new anomaly type renders as blank
  and titles the resolve dialog "Resolve undefined", as `MISSING_DOB` does.
- **Step 2a-3 (V85)** adds the anomaly type `ARREARS_NOT_AUTOMATIC`, the statutory line kind
  `ARREARS`, the correction `source` (`ATTENDANCE`, `LATE_NOTICE`) and the late-notice `status` (`NOT_STARTED`,
  `PENDING`, `DONE`, `NOT_AUTOMATIC`; section 1.6). The anomaly type breaks the list as above.
- **Step 2b (V86, on Azure dev since 26 Dec 2026, revision 0000085)** adds the credit type `MONTH_END_ADJUSTMENT` and the adjustment's `trigger`
  (`WALK`, `CHECK`, `CORRECTION`, `EL_DRAW`, `DAY_CREDITED`; section 1.7). Like `SALARY_DAY`, the credit type renders
  as blank in `MetaTag` and can't be filtered until it is in the maps. It appears only with Month days Fixed.
- **Step 2d (V87, V88; built and tested 26 Dec 2026, on Azure dev since 27 Dec 2026, revision 0000087)** adds the change notice's `sourceKind`
  (`STATUTORY_VERSION`, `PAYROLL_SETTING`, `MINIMUM_WAGE_RATE`), `noticeKind` (`CHANGE`, `REMINDER`, `WITHDRAWN`) and
  `status` (`PENDING`, `DONE`; section 1.8). They are used only by the new change-notices screen (P1-18), so nothing
  existing breaks; add them before that screen.
- **Step 2e (V89; on Azure dev since 27 Dec 2026, revision 0000089)** adds `VACANCY_PAY_CHANGE` to the change
  notice's `sourceKind`, the `changeKind` values `MOVE` and `LOCK_BREAK` on pay terms periods, and the codes of the
  move and lock break screens (section 1.9). Since the V89 deploy, the change-notices list (P1-18) gets
  `VACANCY_PAY_CHANGE` rows, which show blank, or throw in the filter, until the map has them; the other codes are
  used only by P1-8 and P1-19.

**Fix**

| Constant or map | Change |
|---|---|
| `ATTENDANCE_STATUSES` (`api/attendanceAPI.js:14`) and `ATTENDANCE_STATUS_META` (`engineMeta.js:98-103`) | Add `WEEK_OFF` |
| `APPROVAL_STATUSES` (`api/attendanceAPI.js:15`) and `APPROVAL_STATUS_META` (`engineMeta.js:105-110`) | Replace with `PENDING`, `APPROVED`, `SELF_APPROVED`, `SYSTEM_APPROVED`, `REJECTED`, `CANCELLED`. Label `SYSTEM_APPROVED` "System-approved", with the title "Approved by the system (billing day)" (UI guide §2.6): the nightly job writes it since step 1h-4 (section 1.3) |
| New `APPROVAL_SUBJECTS` (P0-2) and `APPROVAL_SUBJECT_META` | `MANUAL_ENTRY`, `FORGOTTEN_CHECKOUT`, `LATE_ARRIVAL`, `NORMAL_DAY`, `OVERTIME`, `WEEK_OFF_WORK`, `UNITS`, and `CORRECTION` since step 2a-2 (a correction of a credited day, section 1.5; the summary lists it last) |
| `APPROVAL_REASON_META` (`engineMeta.js:111-117`) | Delete it once P0-3 and P0-5 have removed its uses: `AttendanceModals.jsx:39, :200, :289, :541`; `DailyAttendance.jsx:39, :211`; `MonthlyRegister.jsx:14, :144` |
| `CREDIT_TYPES` (`api/payrollAPI.js:10`) and `CREDIT_TYPE_META` (`engineMeta.js:138-145`) | `DAY`, `SALARY_DAY`, `OVERTIME`, `WEEK_OFF_WORK`, `FESTIVAL_WORK`, `CORRECTION`, and since step 2b `MONTH_END_ADJUSTMENT` ("Month-end adjustment", section 1.7). Remove `TRIAL` (:142) and `FESTIVAL` (:143) |
| `LIVE_CREDIT_TYPES` (`api/payrollAPI.js:12`) | `DAY`, `SALARY_DAY`, `OVERTIME`, `WEEK_OFF_WORK`, and `CORRECTION` since step 2a-2 (made by an approved correction request, section 1.5), and `MONTH_END_ADJUSTMENT` since step 2b (only with Month days Fixed; a server before V86 answers 400 to it; section 1.7). Nothing produces `FESTIVAL_WORK` yet. "Trial" becomes the separate `trial=true/false` filter (P1-9) |
| The credit status list and its meta map (search for `PENDING_WALLET_CREDIT`) | Step 1i (section 1.4): `HELD` "Held (trial)" neutral, `PENDING` "Pending" warning, `RELEASED` "Released" success, `FORFEITED` "Forfeited" danger. Remove the old values: one sent in `statuses` gives 400 |
| New `RELEASE_KIND_META` | Step 1i: `AT_ONCE` "At once", `MONTH_RELEASE` "With the month", `EXIT` "At exit". Only a `RELEASED` credit has a `releaseKind` |
| New line-kind labels (step 2a-2) | The credit detail's earning `lineKind`: `COMPONENT`, `MONTH_END_ADJUSTMENT` (produced since step 2b: "Month-end adjustment", the one line of an adjustment, with no component), `ARREARS` (a correction's change on a component). Since step 2b the pay slip's and salary sheet's `earnings[]` rows carry it too (P1-12). Its statutory `lineKind`: `CALCULATED`, `CORRECTION` (a correction's change on a row), and since step 2a-3 `ARREARS` ("Arrears": a late notice's rate change on a row, base 0) |
| New `MONTH_END_TRIGGER_META` (step 2b) | `WALK`, `CHECK`, `CORRECTION`, `EL_DRAW`, `DAY_CREDITED`: what asked payroll to check the month (the UI guide §4.3 recommends the labels). Shown on the credit detail's month-end adjustment block (P1-9); show nothing when `trigger` is left out |
| New `CORRECTION_SOURCE_META` (step 2a-3) | `ATTENDANCE` "Attendance" (an approved correction request), `LATE_NOTICE` "Late notice" (arrears posted by payroll). Used by the corrections list's filter and column (P1-14) and the credit detail (P1-9) |
| New `LATE_NOTICE_STATUS_META` (step 2a-3) | `NOT_STARTED` "Not started" neutral, `PENDING` "In progress" warning, `DONE` "Done" success, `NOT_AUTOMATIC` "Settle by hand" danger (P1-16) |
| New `CHANGE_SOURCE_KIND_META` (step 2d) | `STATUTORY_VERSION` "Statutory", `PAYROLL_SETTING` "Payroll setting", `MINIMUM_WAGE_RATE` "Minimum wage", and since step 2e `VACANCY_PAY_CHANGE` "Vacancy pay terms" (a recommendation). The change-notices filter and column (P1-18) |
| New `CHANGE_NOTICE_KIND_META` (step 2d) | `CHANGE` "Change", `REMINDER` "Reminder", `WITHDRAWN` "Withdrawn" (a recommendation; P1-18) |
| New `CHANGE_NOTICE_STATUS_META` (step 2d) | `PENDING` "Sending" warning, `DONE` "Done" success (a recommendation; P1-18). Not the same list as the late-notice status |
| New `PAY_TERMS_PERIOD_STATUS_META` (step 2e) | `ENDED` "Ended" neutral, `IN_FORCE` "In force" success, `SCHEDULED` "Scheduled" warning (a recommendation; P1-8) |
| New `PAY_TERMS_CHANGE_KIND_META` (step 2e) | `PUBLISH` "Published", `MOVE` "Moved", `LOCK_BREAK` "Lock break" (a recommendation, as in the UI guide 4.3 and the mockup): a period's `changeKind` and a change's `kind` (P1-8, P1-19) |
| New `PAY_TERMS_CHANGE_SCOPE_META` and `PAY_TERMS_CHANGE_STATUS_META` (step 2e) | Scope `VACANCY` "This vacancy", `TYPE` "Every running vacancy of the type"; status `SAVED` "Saved" success, `CANCELLED` "Cancelled" neutral (recommendations; P1-19) |
| New `PAY_CHANGE_OUTCOME_META`, `PAY_CHANGE_SKIP_REASON_META` and `PAY_VALUE_CHANGE_REASON_META` (step 2e) | Outcome `CHANGE`, `SKIP`. Skip reasons `NOT_RUNNING`, `NO_PAY_TERMS`, `ALREADY_ON_VERSION`, `OTHER_STRUCTURE`, `DATE_NOT_AFTER_CURRENT`, `CHANGE_ALREADY_SCHEDULED`, `BLOCKED`, `QUOTE_REFUSED`, `CHANGED_WHILE_SAVING`. Value change reasons `NEW_DEFAULT`, `OUT_OF_LIMITS`, `UNIT_CHANGED`, `NOW_FIXED`, `FIXED_VALUE_CHANGED`, `NEW_COMPONENT`, `DROPPED`, `BROKEN`. `docs/frontend-api-changes.md` §1.13 says what each means; the labels are yours (P1-19). Next to a skip reason's label, show the server's `skipText`: it says why in a sentence |
| `ANOMALY_TYPES` (`api/payrollAPI.js:16`) and `ANOMALY_TYPE_META` (`engineMeta.js:163-168`) | Add `MISSING_DOB` to **both in the same commit**, and with step 2a-2 `CORRECTION_LIMITED`, `DEDUCTION_OVER_WALL`, `MONTH_NET_NEGATIVE` and `RELEASE_SHORTFALL` (P1-15), and with step 2a-3 `ARREARS_NOT_AUTOMATIC`. `PayrollAnomalies.jsx:44` reads `ANOMALY_TYPE_META[t].label` and throws for a type that has no meta |
| New `SWEEP_WAITING_REASON_META` | `ATTENDANCE_MISSING`, `APPROVAL_PENDING`, `CHECKOUT_MISSING`, `UNITS_PENDING`, `FIRST_DAY_PENDING` (texts in P1-10) |
| New `EARNING_SECTION_META` | `PAY_RATE_BREAKUP`, `BENEFITS`, `EXTRA_PAY` |

Add each code to its constant **and** its meta map in the same commit. The filters read `META[code].label` and throw
for a code without meta: `DailyAttendance.jsx:50-51`, `PayrollCredits.jsx:231`, `Deductions.jsx:106`,
`PayrollAnomalies.jsx:44`.

The codes are the API's. The labels are yours; the UI guide recommends some.

### P0-5. Attendance modals: result texts and the raw-record dialog

**File:** `admin/components/attendanceV1/AttendanceModals.jsx`.

| Where | What breaks | Fix |
|---|---|---|
| `ManualEntryModal`, :104-111 | It reads `res.row.approvalStatus`, which was removed, so it picks the wrong message | Read `res.row.approvals`. If every new entry is `SELF_APPROVED`: "Recorded and self-approved (no other admin could approve it)." Otherwise: "Recorded. Another admin must approve it in Attendance approvals." (Both texts are recommendations.) Re-fetch the day afterwards |
| Face punch, :193-200 | It reads `res.approvalStatus === "PENDING_APPROVAL"` and `res.approvalReason`, so the "Routed to approval" line never shows | Use `res.approvals.filter((a) => a.status === "PENDING")` and show one line per subject |
| `RecordUnitsModal`, :351 | It reads `res.row.unitsApprovalStatus`, which was removed | Use the `UNITS` entry of `res.row.approvals` |
| `AttendanceDetailModal`, :538-547 ("Approval" card) | It reads `approvalStatus`, `approvalReason`, `approvedByAdminId` and `approvedAt`, all removed, so the card is empty | Show the decisions from `getAttendanceHistoryAPI(id)`: `approvalHistory[]`, `adjustments[]` and `recordedBy`. Also remove `approvedByAdminId` from the `useEntityNames` call at :487: `decidedBy.name` comes in the payload. P1-2 turns this into the day view |

### P0-6. Company Settings: grace range from a removed API, plus the normal-day mode

**File:** `admin/pages/attendanceV1/AttendanceSettings.jsx`.

**What breaks (silently)**

- The effect at :37-47 calls `payrollRatesAPI.current` (import at :9), whose endpoint was removed. It is gated on the
  deleted `payroll_rate.view` (:38).
- So a Super Admin's call fails and the grace hint disappears. Everyone else skips the call and never gets the hint.
- Saving still works.

**Fix**

- **Grace range.** Read it from `GET /admin/payroll/settings` (permission `payroll.setup_view`). The answer is a plain
  list of settings. Take the keys `GRACE_PERIOD_MIN_MINUTES` and `GRACE_PERIOD_MAX_MINUTES` and use `current.value`
  (`current` is missing when the setting is not set).
  - Gate the call on `hasPermission("payroll", "setup_view")`. Without that permission, hide the hint: the server
    still validates.
  - Use the `getPayrollSettingsAPI` wrapper from P1-5.
- **Normal-day approval mode** (new, same file):
  - Add "Normal day" to `MODES` (:16-20). The field is `normalDayApprovalMode`, `AUTO` or `MANUAL`.
  - Load it into the form (:58). Send it in the PUT (:76).
  - The field is optional in the PUT: when it is left out, the current mode is kept.
- **Copy.** A company without its own setting now has overtime `MANUAL` (it used to be `AUTO`). Update the subtitle
  at :89 and the hint at :131.
- **Keep** the Super Admin gate at :123: the PUT is still Super Admin only.

### P0-7. Deduction create → 400

**File:** `admin/components/payrollV1/DeductionModal.jsx`. The modal is also opened from
`admin/pages/vacancyV1/VacancyWorkers.jsx:446-451`. Its `preset` there carries only company, worker and assignment,
so nothing changes in that file.

**What breaks**

- `POST /admin/deductions` and `POST /admin/deductions/bulk` now require `deductionTypeId` (UUID, `@NotNull`).
- The modal still sends `deductionType: "FOOD"`: `EMPTY.deductionType` at :13, the body at :64, and the four
  hard-coded buttons at :137-153.
- So every create, single or bulk, fails with 400 `VALIDATION_ERROR` (field `deductionTypeId`). **No deduction can be
  created.**

**Fix**

- Add `getDeductionTypesAPI(params)` → `GET /admin/payroll/deduction-types?status=ACTIVE`.
  - Readable with `deduction.view`, `deduction.create` or `payroll.deduction_type_manage`.
  - Returns a plain list in display order: `[{id, name, payslipName, needsApproval, displayOrder, status, createdAt, updatedAt}]`.
  - Put it in `api/payrollAPI.js` with the other three deduction-type wrappers (P1-5).
- Replace the four buttons with a picker that shows `name`.
- Set `EMPTY.deductionTypeId: null`. Require a choice in the validation at :53. Send `deductionTypeId` in both the
  single and the bulk body (:64).
- Copy at :85-87 and :173-177: it hard-codes "Custom" and "loses more than half its gross".
  - Drive the approval note from the chosen type's `needsApproval`.
  - The cap is the dated Payroll Setting `MAX_TOTAL_DEDUCTION_PERCENT` (plus `MIN_WAGE_WALL`). Don't hard-code 50%.
- Remove the `DEDUCTION_TYPES` and `DEDUCTION_TYPE_META` imports (:6, :9).

**Since the deduction fix (V96, on Azure dev since 29 Dec 2026, revision 0000093; [frontend-api-changes.md](frontend-api-changes.md) §1.14, [payroll-ui-guide.md](payroll-ui-guide.md) §7 "Deductions"):**

- The body sends **`vacancyApplicationId`** (required) and no longer `companyId`/`workerId`. From
  `VacancyWorkers.jsx` the `preset` already carries the assignment: send it as `vacancyApplicationId`. From the
  Deductions page the modal must pick a worker row of a vacancy (company, vacancy, then a row from
  `GET /admin/vacancies/{vacancyId}/applications`, active rows only). Bulk: `targets: [{vacancyApplicationId}]`, no
  `companyId`; a failure's `id` is the `vacancyApplicationId`.
- Add "Cut from" (`deductFrom`, no day before today, pre-filled with today) and, for recurring only, "Until
  (optional)" (`deductUntil`). Show the 422 `fieldErrors` under those two fields (P0-1).
- Before Save, call `POST /admin/deductions/preview` with the same body and show its `notes` (recommendation).

### P0-8. Deductions list: filter ignored, Type sort → 400, Approve/Reject gone

**File:** `admin/pages/payrollV1/Deductions.jsx`.

| Where | What breaks | Fix |
|---|---|---|
| :34 `DEFAULT.types`, :49 sends `types` | The param was renamed to `deductionTypeIds`, so the type filter is **silently ignored** | Send `deductionTypeIds` (ids). The `get` helper in `api/payrollAPI.js:6-8` already repeats array params |
| :106 the filter options | They come from the removed enum | Build them from `getDeductionTypesAPI()` with **no** status filter, so deductions of an inactive type can still be found |
| :128 `SortableHeader sortKey="deductionType"` | Clicking it gives 400 "Cannot sort by 'deductionType'. Allowed fields: amount, approvalStatus, createdAt, recurring" | Make the Type column not sortable |
| :139 and :176: `d.deductionType === "CUSTOM" && …` | The field is gone, so `decidable` is always false. **Pending deductions can never be approved or rejected** | :139 becomes `decidable = d.approvalStatus === "PENDING_APPROVAL" && canApprove && !mine`. Drop the `CUSTOM` check at :176 too. Any type with `needsApproval` makes pending deductions |
| :145 `MetaTag … value={d.deductionType}` | Blank | Show `d.deductionTypeName` |
| :9, :32 imports; copy at :69 and :85 | Fixed list of types | Remove the imports. Drop the fixed type names from the copy |

Since the deduction fix (V96, §1.14 of the API changes): read `fullyRecoveredAt` instead of `appliedAt`; add the
columns Vacancy (`vacancyCode`), Dates (`deductFrom`–`deductUntil`), Deducted (`totalDeducted`), Remaining
(`amountRemaining`, one-time only) and Status (`status`); add a Stop action (`POST /admin/deductions/{id}/stop`
`{reason}`, `deduction.create`) on `PENDING_APPROVAL`, `SCHEDULED` and `ACTIVE` rows; the list now sorts by
`createdAt,desc` by default, and `deductFrom` is a sort key. Labels: [payroll-ui-guide.md](payroll-ui-guide.md) §7.

### P0-9. Payroll credits: Gross and every split show "N/A"

**File:** `admin/pages/payrollV1/PayrollCredits.jsx`. `CreditDetailModal` is also used by
`PayrollAnomalies.jsx:35, :196`.

**What breaks**

- List, :306: `money(c.grossEarning…)` shows "N/A". The field is now `grossAmount`.
- Detail (`CreditDetailModal`, :59-139):
  - :97 `p6(c.grossEarning)` shows "N/A".
  - The earnings card (:103-111: `basic`, `hra`, `conveyance`, `bonus`, `el`) and the statutory cards (:112-126:
    `employeePf`, `employeeEsic`, `employerPfTotal`, `employerEsic`, `gratuity`) show "Not applicable" (`na()` at :75).
  - The note at :102 ("Overtime is a single lump-sum gross…") is outdated.
- The type filter's `TRIAL` → 400 (fixed by P0-4).

**Fix (the minimum for P0; the full rework is P1-9)**

- List: show `grossAmount`.
- Detail: replace the fixed cards with the line lists of `GET /admin/payroll/credits/{id}`:
  - `earnings[]` grouped by `section`: `name`, `payslipName`, `kind`, `lineKind`, `insidePayRate`, `extraPayPart`,
    `goesTo` (`WALLET`/`FUND`), `amount`;
  - `statutory[]`: `categoryCode`, `name`, `paidBy`, `reportField`, `ratePercent`, `baseAmount`, `amount`, `note`;
  - `deductions[]`: `deductionTypeName`, `amount`, `recurring`, `reason`;
  - the totals as sent: `grossAmount`, `workerStatutoryTotal`, `companyStatutoryTotal`, `fundTotal`,
    `totalDeductionsApplied`, `netAmount`.
- Keep the HELD and FORFEITED notices (:94-95), with the step 1i labels "Held (trial)" and "Forfeited" (P0-4).

### P0-10. Sweep result shows "[object Object]"

**File:** `PayrollCredits.jsx:184-211`.

**What breaks**

- :199 `const count = await runPayrollSweepAPI()` and :203 `${count} working day(s) ingested` print
  "[object Object] working day(s) ingested".
- `POST /admin/payroll/credits/sweep` now returns `PayrollSweepResponse`: `{absencesRecorded, assignmentsVisited,
  daysProcessed, creditsCreated, assignmentsSettled, problemCount, problems[{vacancyApplicationId, message}],
  waitingCount, waiting[{vacancyApplicationId, date, reason}]}`. The two lists hold the first 100 entries.

**Fix (the minimum for P0; the full "Retry now" is P1-10):** show the five counts, then `problems[]` and `waiting[]`.
Right after the deploy, this button is the quick way to re-credit; otherwise the nightly job does it at 01:00
(section 1.1).

### P0-11. Payroll reports: four tabs show "N/A"

**File:** `admin/pages/payrollV1/PayrollReports.jsx`.

| Tab | Removed fields it reads (lines) | Read instead |
|---|---|---|
| Pay slip | `totalGrossEarning`, `totalOvertimeGross` (:132); `totalEmployeePf/Esic` (:134); the Earnings card (:138-152); the Employer Cost card (:153-164); line headers (:175-176); lines `grossEarning`, `employeePf`, `employeeEsic` (:191-193) | `earnings[]{payComponentId, name, kind, section, goesTo, amount}`, `workerStatutory[]` and `companyStatutory[]` (`{statutoryComponentId, categoryCode, name, amount}`), `deductions[]{deductionId, deductionTypeId, payslipName, reason, amount}`, `totalGross`, `totalWorkerStatutory`, `totalCompanyStatutory`, `totalDeductions`, `totalToFunds`, `totalNet`, and `lineItems[]` (credit rows: use `grossAmount`, `workerStatutoryTotal`, `fundTotal`). `workerName`, `workerCode` and `yearMonth` (:124-126) are still valid |
| Earning calendar | Headers (:214-215); `employeePf/employeeEsic` (:230-231); `DEDUCTION_TYPE_META[d.type]` (:238) | `workerStatutory[]`, `workerStatutoryTotal`, `fundTotal`, `deductions[].deductionTypeName`. There are also new columns: `payrollMonth`, `status` and `trial` |
| Salary sheet | Headers (:264-268); the fixed totals (:281-286) | `totalGross`, `earnings[]`, `totalToFunds`, `statutory[]{name, paidBy, amount}`, `totalWorkerStatutory`, `totalCompanyStatutory`, `totalDeductions`, `totalNet`, `creditDaysCount` |
| ECR/ESIC | Headers (:310-313); the four fixed totals (:328-331) | `fields[]{reportField, categoryCode, paidBy, wages, amount}`, with `uanNumber` and `esicNumber` |

Also on this page:

- **HELD/FORFEITED counts (:69-76).** They query `creditDateFrom/To`. The payslip, salary sheet and ECR now use the
  **payroll month** and leave out HELD and FORFEITED credits. So count with `payrollMonth=<month>`.
- **The notice at :103-110** ("These totals include every credit regardless of status") is now false.
- **The comment at :62** ("backend 500s") is outdated: a missing param is now a 400.

The layout details are in P1-12.

### P0-12. Vacancy form: dead fields, the overtime 422 and the trial lock

**Files:** `admin/utils/vacancyUtils.js`, `admin/components/vacancyV1/VacancyForm.jsx`.

**What breaks**

1. **Removed fields are still sent.** `buildVacancyPayload` (:259-264, :271) sends `overtimeRateMultiplier`,
   `overtimeMinimumHours`, `overtimeBase`, `payoutFrequency`, `bonusPercent`, `elAmount` and
   `nightAllowanceAmount`.
   - The server drops them silently. The admin believes the values were saved.
   - The inputs are at `VacancyForm.jsx` :374-399 and :410-434.
2. **`payValues` is never sent.** So the vacancy uses its Pay Structure's default values. That is valid, but the
   company can't choose anything.
3. **The overtime toggle.** `overtimeAllowed: true` fails when the type's Pay Structure in force has no active
   Overtime Pay (always the case for `PIECE_RATE`).
   - The server answers 422 with a `fieldErrors` entry on `overtimeAllowed`: "Overtime can’t be allowed: the {Type}
     Pay Structure in force has no active Overtime Pay. Turn overtime off."
   - The toggle is at `VacancyForm.jsx:401-409`.
4. **The trial now locks at publish (Tier 1).** The UI still has it in Tier 2 (`TIER2_FIELDS`, `vacancyUtils.js:26-28`).
   - So the UI offers to edit the trial on a published vacancy that nobody has joined yet.
   - The server refuses with 422, for example "'trialPeriodHours' cannot be changed once a vacancy is published."
5. **`vacancyToForm` (:118-123, :130) reads removed fields.** They become empty strings. This is harmless once the
   inputs are gone.

**Fix (the minimum for P0; the full pay part is P1-7)**

- Remove the seven fields from `EMPTY_VACANCY_FORM` (:84-89, :96), `vacancyToForm`, `validateVacancy` (:208-217),
  `buildVacancyPayload`, and the inputs listed above.
- Show the overtime toggle only when the type offers overtime.
  - Read `overtimeOffered` from `getPayOptionsAPI(vacancyType)` (P1-7). Until that wrapper exists, hide the toggle for
    `PIECE_RATE`.
  - Send `overtimeAllowed: false` whenever the toggle is hidden.
- Lock tiers (`vacancyUtils.js:5-32`): remove the dead fields from `TIER1_FIELDS` (:16-21), move the trial out of
  `TIER2_FIELDS` (:26-28) and remove `nightAllowanceAmount` (:31). The result:
  - **Tier 1:** `designationId`, `companyAddressId`, `vacancyType`, `shiftStartTime`, `shiftEndTime`,
    `lunchDurationMinutes`, `lunchPaid`, `foodProvided`, `weekOffDays`, `overtimeAllowed`, `payValues`,
    `transportSafetyConfirmed`, `trialPeriodDays`, `trialPeriodHours`, `trialPeriodPaid`.
  - **Tier 2:** `startDate`, `autoRefillEnabled`, `minimumRating`.
  - Backend source: `UpdateVacancyCommand.java:26-33`.
- Map save errors from `err.fieldErrorList` (P0-1) before falling back to `fieldFromMessage` (`VacancyForm.jsx:219-227`).

### P0-13. Vacancy view: cost card and snapshot show "N/A"

**File:** `admin/components/vacancyV1/VacancyViewModal.jsx`.

| Where | What breaks | Fix |
|---|---|---|
| Cost card, :256-289 | It reads `cost.rate`, `bonus`, `el`, `employerPf`, `employerEsi`, `gratuity`, `perWorkerSubtotal` and `grandTotal`, all removed, so every figure is "N/A". `GET /admin/vacancies/{id}/cost-preview` now returns `{vacancyId, headcountRequired, locked, quote, totalForHeadcount}` | Render `cost.quote.quotedFor` and `cost.quote.totals` (`total`, `workerStatutory`, `companyStatutory`, `fund`, `wallet`, `companyCost`, `fee`, `gst`, `grandTotal`). Show `cost.totalForHeadcount` with `cost.headcountRequired`, then `quote.blocks` (red) and `quote.warnings` (amber) |
| Text at :283-286 | "Platform fee and GST are … not included" is false now: the quote includes both | Remove it |
| "Publish-time Snapshot", :291-307 | It reads `minimumWageRateSnapshot`, `costBeforeFeePerWorkerSnapshot`, `costPfPercentUsed`, `costEsiPercentUsed` and `costGratuityPercentUsed`, all removed (only `publishedAt` is still sent) | Replace the card with the pay terms card (P1-8), or hide it until then |
| "Pay & Trial Terms", :236-240 | `bonusPercent`, `elAmount`, `overtimeRateMultiplier/MinimumHours/Base` and `nightAllowanceAmount` were removed. Overtime shows as "×— after —h" | Remove those rows. `payoutFrequency` is still valid |
| Publish dialog, :128-136 | `hourlyEquivalentWageBase` was removed. The `!= null` check hides it | Delete that line. Keep `warnings` |
| `loadCost`, :68-77 | It shows a message only for `PAYROLL_RATE_NOT_CONFIGURED` | Show `apiError(e).message` for every error |

### P0-14. Hide the two dead menu entries

**File:** `admin/components/Sidebar.jsx`.

- "Field Config" (:103-108) is gated on `vacancy.manage_field_config`. "Configuration" (:213-224) uses `anyOf` with
  the four deleted configuration codes.
- Only a Super Admin still sees these entries, because `hasPermission()` answers `true` for every code.
- Both pages call removed endpoints:
  - `admin/pages/vacancyV1/VacancyFieldConfig.jsx:24, :41`;
  - `admin/pages/payrollV1/PayrollConfiguration.jsx`, through the four `config()` clients in
    `api/payrollAPI.js:84-96`.

**Fix:** remove both menu items now. Delete the pages, routes and wrappers in P2-1.

---

## 4. P1: new screens and actions to build

For every item: the UI guide screen, the mockup screen, the wrappers to add and the files to touch. The P0 item that
prepares the ground is named where there is one.

### P1-1. Approvals queue (full)

- **UI guide:** "S1. Attendance approvals queue (`aq`)". **Mockup:** `aq` in `docs/payroll-operations-mockup.html`.
- **Builds on:** P0-2 (the wrappers and the minimum page).
- **New files** (the names are a recommendation):
  - `admin/pages/attendanceV1/AttendanceApprovals.jsx`;
  - the route `app/attendance/approvals/page.js`;
  - the Sidebar item with a badge (section 7).
- **Build**
  - **Tabs:** "All", then one tab per subject. Take the counts from `getAttendanceApprovalSummaryAPI()`:
    `bySubject` lists every subject in a fixed order, with zeros (eight since step 2a-2, `CORRECTION` last).
  - **Filters:** status (default `PENDING`), subject, company, vacancy or assignment (the most specific id wins),
    from and to (attendance dates), and "Overdue only" (pending for 24 hours or more).
    - Allow "Overdue only" only with `PENDING`. Otherwise the server answers 400 "overdue applies to pending requests
      only."
  - **Sort fields:** `requestedAt`, `decidedAt`, `subject` and `status`. The default is the oldest request first.
  - **Columns:** take them from the item `{approval, vacancyApplicationId, vacancyId, companyId, workerId, workerCode,
    workerName, attendanceDate, attendanceStatus, entryMethod, checkInAt, checkOutAt, checkOutPrefilled,
    overtimeMinutes, unitsCompleted}`.
    - Show "Overdue" from `approval.overdue`. Never compute it.
    - Show "Replaced" when `approval.supersededAt` is set.
  - **Approve dialogs:** `OVERTIME` (minutes), `UNITS` (units) and `FORGOTTEN_CHECKOUT` (check-out time) open a dialog
    with the recorded value filled in. `CORRECTION` opens a review dialog (below). The other subjects ask for a
    confirmation only.
  - **Reject dialog:** a reason of 1-500 characters. Hide Reject for `FORGOTTEN_CHECKOUT`.
  - **Bulk approve:** select up to 200 rows, then call `bulkApproveAttendanceAPI`. Don't offer `CORRECTION` rows for
    selection: the server refuses each one (step 2a-2).
    - Show the result with the existing `showBulkSummary` (`admin/utils/workerUtils.js:100`). It already takes
      `{successCount, failures[{id, reason}]}`.
    - Pass a `nameOf` that maps an approval id to "worker · date" from the loaded rows.
  - **Maker-checker:** hide Approve and Reject when `approval.requestedBy?.id === meId` (`useEntityNames().meId`).
    The exception is `FORGOTTEN_CHECKOUT`.
  - **System approvals (billing day, since step 1h-4):** at 01:00 on the Billing day, the system approves every
    request still pending from an earlier month (section 1.3), except correction requests (step 2a-2): they wait for
    an admin.
    - Show `SYSTEM_APPROVED` as a "System-approved" badge with the title "Approved by the system (billing day)", with
      "System" as the decider (`approval.decidedBy.name`; `decidedBy` has no `id` key, so check
      `decidedBy.userType === "SYSTEM"`). Overtime is approved for the full minutes and units for the units recorded.
    - It is final, like `APPROVED`: no actions. A late click gets 422 "This request is no longer waiting for a
      decision (it is SYSTEM_APPROVED)."
  - **Correction requests (`CORRECTION`, step 2a-2, section 1.5).** The row carries `correction`:
    - show `correction.prior` → `correction.corrected` (the times, units and overtime minutes, or "Absent"), the
      reason (`correction.reason`), the maker's previewed `previewGrossChange` and `previewNetChange`, and the day's
      age (`dayAgeDays`);
    - **Approve** opens a review dialog: call `getAttendanceCorrectionPreviewAPI(approvalId)` (P1-13), show the
      fresh preview, then call `approveAttendanceRequestAPI(approvalId, { fingerprint })` with **that** preview's
      `fingerprint`, never the stored `correction.previewFingerprint`;
    - a **409** means the amounts changed since the preview: show the text and load the preview again;
    - **Reject** works as for any subject (a reason). It changes nothing: the day keeps its pay;
    - once approved, show what was posted (`correction.posted`: `changeSummary`, the credits and their totals);
    - a pending correction holds nothing back: the day stays paid as it was until it is approved.
  - **After every decision,** re-fetch the list and the summary.
- **The item has no `credited` flag and no face-verified flag** (backend follow-up, section 9).
  - Don't hide the buttons on a guess.
  - Show the server's 422 texts: `DAY_CREDITED`, and the face-verified refusal of a manual entry.
- **Permissions:**
  - the page: `attendance.view`;
  - the buttons: `attendance.approve`.

### P1-2. Attendance day view: history and the credited lock

- **UI guide:** "S2. Attendance day: history and the credited lock (`day`)". **Mockup:** `day`.
- **What to build:** a drawer, opened from P1-1, P1-3 and the raw-record dialog. It can replace
  `AttendanceDetailModal` (`AttendanceModals.jsx:485-555`). A file name such as
  `admin/components/attendanceV1/AttendanceDayDrawer.jsx` is a recommendation; the UI guide's route map also allows
  a page at `/admin/attendance/day/[attendanceId]`.
- **Calls** (both need `attendance.view`):
  - `getAttendanceHistoryAPI(attendanceId)` (P0-2);
  - `getAttendanceAPI(id)` (`api/attendanceAPI.js:34`) for the face, GPS and device details.
- **Show:**
  - the header, with the lock badge when `row.credited`;
  - the current decisions (`row.approvals[]`, with the P1-1 actions);
  - "Decision history" (`approvalHistory[]`, oldest first; "Replaced" when `supersededAt` is set);
  - "Changes" (`adjustments[]`).
- **Actions:**
  - "Enter the day again": only when the day is not credited and its `entryMethod` isn't `ONLINE_PUNCH` (the server refuses
    to replace a face-verified check-in: flag a forgotten check-out instead). Needs `attendance.manual_entry`.
  - "Record units": only when the day is not credited and `PRESENT`. Needs `attendance.manual_entry`.
    - The row has **no `vacancyType`** (backend follow-up). For a non-Piece-Rate assignment the server answers 422
      "Units-completed can only be recorded for a PIECE_RATE assignment."
  - "Flag forgotten check-out": needs `attendance.mark_forgotten_checkout`.
  - "Correct this day" (step 2a-2): only when `row.credited` is true. It opens the correction dialog (P1-13). Needs
    `attendance.manual_entry`.
- **A credited day never unlocks:** it changes only through a correction request. Outside the correction dialog's
  preview (P1-13), never show pay figures here.
- Since step 2a-2, a correction request shows in the decisions and the history like any request. An approved one adds
  one "Changes" entry per changed field, by the approver, with the request's reason.

### P1-3. Daily attendance and monthly register: decisions, lock and counts

- **UI guide:** "S3a. Daily attendance report (`daily`)" and "S3b. Monthly register (`reg`)". **Mockup:** `daily`
  and `reg`.
- **Builds on:** P0-3 and P0-4.
- **Files:** `DailyAttendance.jsx`, `MonthlyRegister.jsx`.
- **Build**
  - **Lock badge and actions.** Show a lock badge and "Credited" when `row.credited`. Then:
    - hide or disable "Record/Correct Units" (:248) and manual entry on a credited row, and manual entry on an
      `ONLINE_PUNCH` row;
    - add an "Open day" action (P1-2);
    - on a credited row, add "Correct this day" (P1-13, step 2a-2).
  - **Approval counts in the banner** (it replaces the :154 notice).
    - The summary endpoint has **no date filter**.
    - For the date shown, call `getAttendanceApprovalsAPI({ from: date, to: date, companyId, size: 1 })` and read
      `totalElements`. Add `overdue: true` for the overdue count.
    - Link to the queue.
  - **Monthly register:** show pending-decision dots and the lock icon per day.
- **Copy**
  - :90 says a forgotten check-out "always needs a different admin". It is outdated: the admin who flagged it may
    approve it.
  - :159 says "nothing does this automatically". That is false now. Since step 1h-4, an hourly job (5 past every
    hour, India time) flags a day as a forgotten check-out once its check-out has closed. When an assignment ends, its
    open day is flagged at once. Keep the manual flag action: it can flag a day as soon as its shift has ended,
    before the check-out closes.

### P1-4. Manual entry, units, forgotten check-out and the face punch

- **UI guide:** "S4. Manual entry: single, bulk, units and forgotten check-out (`entry`)". **Mockup:** `entry`.
  Keeping the existing modal (single and bulk) is fine; the UI guide's separate bulk page is optional.
- **Builds on:** P0-5.
- **File:** `AttendanceModals.jsx`.
- **Build**
  - **Bulk manual entry:** cap the selection at **200** (the bulk path at :99 has no cap today). The server refuses
    more than 200 with a 400.
  - **New refusals:** show the server texts as they are.
    - `DAY_CREDITED`, and the settled-assignment refusal: "This assignment's pay is settled, so attendance can't be
      entered or changed here any more. …" (both have a new wording since step 2a-2, which points to a correction
      request).
    - The check-in and check-out window texts.
    - The full list is in the UI guide and in `docs/attendance-api.md`.
  - **Face punch (`FacePunch`, :182-224).** There are two new 422 codes:
    - `CHECK_IN_CLOSED`: nothing was saved. Show the message ("… The next check-in opens at …").
    - `CHECK_OUT_CLOSED`: the day **was** flagged as a forgotten check-out, with the check-out at the shift end
      (or at the moment the assignment ended, when that came first). It was flagged by this punch, or earlier by the
      hourly job: a check-out for a day the job flagged gets this same answer while the flag waits for a decision.
      - Today :206-209 returns `{success: false}`, so `src/modules/attendance/FaceScanner.jsx:690` shows it as a
        failure.
      - Instead, close the scanner, show the message as information, and call `onDone` to refresh.
  - **Units:** disable the units modal on a credited day. The regex at :344 (8 digits, 2 decimals) still matches the
    server rule.
  - **Copy:** the notice at :161-164 says re-recording a day "resets its approval". Now the earlier request is
    marked replaced (`supersededAt`), and a credited day can't be entered again (`DAY_CREDITED`): since step 2a-2 it
    is changed with a correction request (P1-13).

### P1-5. Payroll Setup: four new screens

- **UI guide:** "P1. Pay Structures (`ps`)", "P2. Statutory Components (`stat`)", "P3. Deduction Types (`ded`)" and
  "P4. Payroll Settings (`set`)".
- **Mockup:** `ps`, `stat`, `ded` and `set` in `docs/payroll-redesign-mockup.html`.
- **New files** (the names are a recommendation):
  - pages `admin/pages/payrollSetupV1/PayStructures.jsx`, `StatutoryComponents.jsx`, `DeductionTypes.jsx` and
    `PayrollSettings.jsx`;
  - routes `app/payroll-setup/pay-structures/page.js`, `app/payroll-setup/statutory/page.js`,
    `app/payroll-setup/deduction-types/page.js` and `app/payroll-setup/settings/page.js`;
  - a new wrapper file `api/payrollSetupAPI.js`;
  - the Sidebar section (section 7).
- **Permissions:**
  - **Viewing** Pay Structures, Statutory and Settings needs `payroll.setup_view`. Viewing Deduction Types needs
    `payroll.deduction_type_manage`, `deduction.view` or `deduction.create`.
  - **Every write is Super Admin only**, except Deduction Types, which need `payroll.deduction_type_manage`.
  - Making a deduction type that needs **no** approval also needs a Super Admin: on create, and when switching
    `needsApproval` from true to false. Without it the server answers 403.
- **Rules**
  - **Pay Structures:**
    - Send `expectedRevision` with every draft write. Take it from `GET /` (`revision`), from `form-rules`, from the
      last draft response, or from `activation-check`. On a 409, reload and tell the admin.
    - Build the component dialog **only** from `GET /form-rules?vacancyType=`. Hard-code no method, event, unit or
      limit.
    - Call `validate` debounced while the admin types, and drop answers that arrive out of order.
    - Call `activation-check` when the Activate dialog opens and on every date change.
    - Take the 100% bar text from `pctUse.barText`.
    - **Never port the mockup's `calc()`.** Try it is a server call.
    - **Since step 2e** (section 1.9), Activate's toast (`message`) ends "Running vacancies keep their version. Use
      Move to a newer version on a vacancy's pay terms to move them." Show it as sent. For a Super Admin, offer the
      type move right after a successful Activate, and on the versions list (P1-19).
  - **Statutory:** a change from a date sends the **full snapshot**: every row once, by `componentId`. To stop a row,
    switch it off.
    - The response has no `message`, so the toast is your own text. Always show `warnings[]`.
    - **Since step 2a-3,** a late notice (`lateNotice: true`) gets one of three warnings saying what payroll does with
      the credits already made: arrears for a rate change, nothing for names only, or "settle by hand" for anything
      more (texts in `docs/frontend-api-changes.md` §1.10). The preview gives the same one. Show them as sent, never
      block on them, and after the save offer a link to the late-notices view (P1-16): payroll posts the arrears in the
      background a moment later.
    - **Since step 2d** (section 1.8), the preview also returns `impact`. Show it as an impact box under the sample:
      `scope`, the counts (`vacancies`, `workers`, `companies` on `countedOn`), `topCompanies` (up to 10), the
      monthly money from `statutoryMoney` (`workerDeductionChange` and `companyCostChange` for a month like
      `basedOn`, with each `notEstimated[]` line), `alreadyCredited.text` on a late notice, and `notes[]`. Show the
      figures as sent; never add them up. On the confirm step, say that saving emails the owner of each company
      counted (always, for a statutory change), with the version's reason, and on Cancel that the companies told get
      a "withdrawn" email. This replaces the mockup's "Coming later (Phase 2)" line under the sample.
  - **Settings:** build the table from `GET /admin/payroll/settings` (27 keys). The `type` field picks the editor:
    `NUMBER`, `CHOICE`, `MONTH_DAYS`, `TIME_WINDOW` or `CANCELLATION_WINDOWS`. Send codes, not labels.
    - Step 1h-4 added the **Billing day** row (`BILLING_DAY`, group Billing): seeded 5 and shown as "5 of the
      month". Since step 1i it takes a whole number from 2 to 7 (it was 2 to 28), and its `usedFor` says it also
      releases last month's Salary pay. A table built from the metadata shows both with no code change.
    - **The preview step:** `previewPayrollSettingAPI` now also returns `warnings[]`, usually empty. Show each one as
      a yellow notice under the preview text. After saving, show the save response's `warnings[]` the same way on
      the saved-change toast or banner. They never block: never disable Save for them.
    - Today the only warning names published vacancies whose overtime could no longer be recorded after a lower
      Forgotten check-out cut-off or a higher Earliest check-in (more hours before the shift start). Its text is in
      `docs/frontend-api-changes.md` §6.5.
    - **Since step 2b,** the Month days preview of a change to Fixed ends its `text` with a new note: "Fixed adds a
      month-end adjustment line to each Salary worker's month. Until the CA confirms how statutory treats it, the line
      carries no PF, ESIC, Bonus or EL, so keep Calendar in production." It replaces "Payroll pays calendar days until
      the Fixed month-end adjustment arrives (Phase 2)." It is part of `text`, not a warning: show it as sent. The
      `set` mockup still shows the old note. Don't build its Month days calculator card: it computes money in the
      browser (UI guide P4).
    - **Since step 2d** (section 1.8), the preview also returns `impact`, with no money: `scope`, the counts, the top
      10 companies and `notes[]`. `companiesNotified` says whether saving emails those companies. When it is false
      (8 settings that only new Pay Structures, new vacancies or internal checks use), every count is 0: show the
      scope text and say that no company is told. When it is true, say on the confirm step that saving emails the owner
      of each company counted (the email doesn't show the change's reason: it stays internal, for the audit trail),
      and on Cancel that the companies told get a "withdrawn" email. Read the reach from the response; don't hardcode
      which setting reaches which vacancies.
  - **Deduction Types:** `needsApproval` is required. Use a Yes/No choice with no default. Disable "No" for anyone who
    is not a Super Admin.
- **Wrappers** (in their style; Pay Structures, Statutory and Settings go in `api/payrollSetupAPI.js`):

| Wrapper | Call | Who |
|---|---|---|
| `getPayStructuresAPI()` | `GET /admin/payroll/pay-structures` | `payroll.setup_view` |
| `getPayStructureFormRulesAPI(vacancyType)` | `GET /admin/payroll/pay-structures/form-rules?vacancyType=` | `payroll.setup_view` |
| `getPayStructureVersionsAPI(id)` | `GET /admin/payroll/pay-structures/{id}/versions` | `payroll.setup_view` |
| `getPayStructureVersionAPI(id, versionId)` | `GET /admin/payroll/pay-structures/{id}/versions/{versionId}` | `payroll.setup_view` |
| `tryPayStructureVersionAPI(versionId, body)` | `POST /admin/payroll/pay-structures/versions/{versionId}/try` | `payroll.setup_view` |
| `startPayStructureDraftAPI(id, expectedRevision)` | `POST /admin/payroll/pay-structures/{id}/draft` `{expectedRevision}` | Super Admin |
| `copyPayStructureDraftAPI(id, sourceStructureId, expectedRevision)` | `POST /admin/payroll/pay-structures/{id}/draft/copy-from/{sourceStructureId}` `{expectedRevision}` | Super Admin |
| `discardPayStructureDraftAPI(id, expectedRevision)` | `DELETE /admin/payroll/pay-structures/{id}/draft?expectedRevision=` | Super Admin |
| `addPayComponentAPI(id, body)` | `POST /admin/payroll/pay-structures/{id}/draft/components` | Super Admin |
| `updatePayComponentAPI(id, componentId, body)` | `PUT /admin/payroll/pay-structures/{id}/draft/components/{componentId}` | Super Admin |
| `validatePayComponentAPI(id, body, { signal })` | `POST /admin/payroll/pay-structures/{id}/draft/components/validate` | Super Admin |
| `deletePayComponentAPI(id, componentId, expectedRevision)` | `DELETE /admin/payroll/pay-structures/{id}/draft/components/{componentId}?expectedRevision=` | Super Admin |
| `setPayComponentStatusAPI(id, componentId, body)` | `PATCH /admin/payroll/pay-structures/{id}/draft/components/{componentId}/status` `{active, expectedRevision}` | Super Admin |
| `reorderPayComponentsAPI(id, body)` | `PUT /admin/payroll/pay-structures/{id}/draft/order` `{allowanceIds, expectedRevision}` | Super Admin |
| `setPayStructureCategoriesAPI(id, body)` | `PUT /admin/payroll/pay-structures/{id}/draft/statutory-categories` `{categories[{statutoryCategoryId, enabled}], expectedRevision}` | Super Admin |
| `checkPayStructureActivationAPI(id, effectiveFrom)` | `POST /admin/payroll/pay-structures/{id}/draft/activation-check` `{effectiveFrom}` | Super Admin |
| `activatePayStructureDraftAPI(id, body)` | `POST /admin/payroll/pay-structures/{id}/draft/activate` `{effectiveFrom, note, expectedRevision}` | Super Admin |
| `getStatutoryCategoriesAPI(asOf)` | `GET /admin/payroll/statutory-categories?asOf=` | `payroll.setup_view` |
| `getStatutoryVersionsAPI(id)` | `GET /admin/payroll/statutory-categories/{id}/versions` | `payroll.setup_view` |
| `createStatutoryCategoryAPI(body)` | `POST /admin/payroll/statutory-categories` `{code, name, firstVersion}` | Super Admin |
| `previewStatutoryVersionAPI(id, body, sampleMonthlyBase)` | `POST /admin/payroll/statutory-categories/{id}/versions/preview?sampleMonthlyBase=` | Super Admin |
| `scheduleStatutoryVersionAPI(id, body)` | `POST /admin/payroll/statutory-categories/{id}/versions` | Super Admin |
| `cancelStatutoryVersionAPI(id, versionId)` | `DELETE /admin/payroll/statutory-categories/{id}/versions/{versionId}` | Super Admin |
| `getPayrollSettingsAPI(asOf)` | `GET /admin/payroll/settings?asOf=` | `payroll.setup_view` |
| `getPayrollSettingHistoryAPI(key)` | `GET /admin/payroll/settings/{key}/history` | `payroll.setup_view` |
| `previewPayrollSettingAPI(body)` | `POST /admin/payroll/settings/preview` `{key, value, effectiveFrom}` | Super Admin |
| `schedulePayrollSettingAPI(body)` | `POST /admin/payroll/settings` `{key, value, effectiveFrom, reason}` | Super Admin |
| `cancelPayrollSettingAPI(id)` | `DELETE /admin/payroll/settings/{id}` | Super Admin |
| `getDeductionTypesAPI(params)` (in `api/payrollAPI.js`, P0-7) | `GET /admin/payroll/deduction-types?status=` | `payroll.deduction_type_manage`, `deduction.view` or `deduction.create` |
| `createDeductionTypeAPI(body)` (in `api/payrollAPI.js`) | `POST /admin/payroll/deduction-types` `{name, payslipName, needsApproval}` | `payroll.deduction_type_manage` |
| `updateDeductionTypeAPI(id, body)` (in `api/payrollAPI.js`) | `PUT /admin/payroll/deduction-types/{id}` (same body) | `payroll.deduction_type_manage` |
| `setDeductionTypeStatusAPI(id, status)` (in `api/payrollAPI.js`) | `PATCH /admin/payroll/deduction-types/{id}/status` `{status: "ACTIVE" \| "INACTIVE"}` | `payroll.deduction_type_manage` |

### P1-6. Designation: statutory switches and the gross pay cap

- **UI guide:** "S9. Designation pay settings: statutory switches and the gross pay cap (`desig`)". **Mockup:** `desig`.
- **Files:**
  - Both designation edit pages:
    - `admin/pages/designation-management/EditDesignation.jsx` (permission hook :33, load :59, save :181,
      `designation.edit` gate :259);
    - `admin/pages/industry-management/EditDesignation.jsx` (hook :49, load :75, save :180, gate :256).
  - Recommended: one shared card component used by both pages, such as
    `admin/components/payrollV1/DesignationPayrollCard.jsx` (the UI guide's name), so the two pages don't drift apart.
- **Wrappers:**

| Wrapper | Call | Who |
|---|---|---|
| `updateDesignationGrossPayCapAPI(id, maxDailyGrossPayCap)` (in `api/masterdataAPI.js`) | `PUT /admin/masterdata/designations/{id}/gross-pay-cap` `{maxDailyGrossPayCap}`. `null` removes the cap; a value must be at least 0.01, with up to 8 integer and 2 decimal digits | Super Admin |
| `getDesignationStatutoryAPI(designationId, asOf)` (in `api/payrollSetupAPI.js`) | `GET /admin/payroll/designations/{designationId}/statutory?asOf=` | `payroll.setup_view` |
| `scheduleDesignationStatutoryAPI(designationId, body)` | `PUT /admin/payroll/designations/{designationId}/statutory` `{effectiveFrom, reason, switches[{statutoryCategoryId, enabled}]}` | Super Admin |
| `cancelDesignationStatutoryAPI(designationId, switchId)` | `DELETE /admin/payroll/designations/{designationId}/statutory/{switchId}` | Super Admin |

- **Reading the cap:** `maxDailyGrossPayCap` comes on the designation the pages already load (`getDesignationAPI`).
  `null` means there is no cap.
- **The switches response:** `{designationId, designationName, asOf, categories[{statutoryCategoryId, code, name,
  enabled, current, upcoming[]}]}`. `current` and each `upcoming[]` entry are `{id, enabled, effectiveFrom, reason,
  status, createdBy, createdAt}`. `current` is missing when no switch row exists: the category is then On.
  - An OpenAPI generated before the handover showed `categories[]` as the Pay Structure switch row
    (`{statutoryCategoryId, enabled}`, a schema-name clash). If yours still does, trust the shape above; the fixed
    schema is named `DesignationStatutoryCategory`.
- **Don't compare pay against the cap in the browser.** The cap is checked at publish.

### P1-7. Vacancy form: pay options, live cost, type rules and the trial unit

- **UI guide:** "P5. Company vacancy form: the pay part (`vac`), with S10 type rules" and "S10. Vacancy type rules
  (inside `vac`)".
- **Mockup:** `vac` in `docs/payroll-redesign-mockup.html`, including the read-only payout line (S10).
- **Builds on:** P0-12.
- **Files:** `VacancyForm.jsx`, `vacancyUtils.js`, `api/vacancyAPI.js`.
- **Wrappers** (in `api/vacancyAPI.js`, which the vacancy screens already import):

| Wrapper | Call | Who |
|---|---|---|
| `getVacancyTypeRulesAPI()` | `GET /admin/vacancies/type-rules` → `[{vacancyType, payoutFrequency}]` | `vacancy.view` |
| `getPayOptionsAPI(vacancyType)` | `GET /admin/payroll/pay-options?vacancyType=` → `{vacancyType, payStructureVersionId, versionNo, effectiveFrom, overtimeOffered, options[]}` | `vacancy.view` |
| `previewVacancyCostAPI(body, { signal })` | `POST /admin/payroll/cost-preview` → `VacancyPayQuote` | `vacancy.view` |
| `getVacancyPayTermsAPI(vacancyId)` (used by P1-8) | `GET /admin/payroll/vacancies/{vacancyId}/pay-terms` | `vacancy.view` |

- **Remove Field Config from the form**
  - In `VacancyForm.jsx`:
    - the imports at :31 and :44 (`applyFieldDefault`), the state at :89, and the field-config call inside the load
      effect (:104-109, gated on the deleted `vacancy.manage_field_config`; keep the designations load);
    - `hiddenKeys` and `visible()` at :121-126, and all 8 uses: :338, :348, :374, :385, :390, :395, :401, :440;
    - the defaults effect at :128-141;
    - `hiddenCount` at :238 and the notice at :249-254.
  - In `vacancyUtils.js`: `FIELD_KEY_FIELDS` (:35-44), `FIELD_KEY_LABELS` (:45-54) and `applyFieldDefault`
    (:133-158).
  - Lunch, trial and week-off days are now **always** shown.
- **Pay fields**
  - Load `getPayOptionsAPI(form.vacancyType)` and re-load it when the type changes.
  - Show one input per `options[]` entry with `editable: true` (for Overtime Pay, also when only
    `startsAfter.editable` is true):
    - the label is `name` and `unitLabel`, plus "({lowerLimit} – {upperLimit})";
    - the help text is `paidWhen`, `baseText` and `legalMinimum`;
    - show a "starts after" input only when `startsAfter.editable`, limited to `startsAfter.lowerLimit` to
      `upperLimit` (for example 0-4 hours), with `defaultHours` as the default.
  - Show no input for the other entries: their fixed value is used as it is and appears read-only in the cost
    preview (`valuesUsed`).
  - The form keeps `payValues: [{componentId, value, startsAfterHours}]` (at most 50 entries). Add it to
    `EMPTY_VACANCY_FORM`, `vacancyToForm` (from `vacancy.payValues`) and `buildVacancyPayload`. Compare it as a set
    for the Tier-1 lock.
- **Overtime toggle (:401-409):** show it only when `overtimeOffered` is true. Otherwise send `overtimeAllowed: false`.
- **Payout:** show a read-only line "Payout: Monthly" or "Payout: Daily" from `getVacancyTypeRulesAPI()`. Cache it per
  session.
  - **Never send `payoutFrequency`.** Delete `PAYOUT_FREQUENCIES`, which still lists `WEEKLY` (`api/vacancyAPI.js:18`).
- **Live cost panel** ("Cost (live)" in the mockup)
  - Call `previewVacancyCostAPI` debounced, and cancel stale calls with an `AbortController`.
  - Start once company, address, designation, pay rate and shift are all set: the endpoint requires all of them.
    Before that, show a short hint, for example "Pick the company, address and designation to see the cost."
  - The body: `{vacancyType, companyId, companyAddressId, designationId, payRate, shiftStartTime, shiftEndTime,
    lunchDurationMinutes, lunchPaid, weekOffDays, overtimeAllowed, payValues, expectedWorkedShifts, expectedUnits}`.
    Always send `lunchDurationMinutes`, `lunchPaid` and `overtimeAllowed`, 0 and `false` included: without one of
    them the server answers 400 `MALFORMED_REQUEST` with no field named.
    - `expectedWorkedShifts`: Salary only, 0-31, default 26.
    - `expectedUnits`: Piece Rate only, default 1.
  - Render the quote as sent: `quotedFor`, `lines`, `statutoryRows`, `totals`, `overtime`, `paidPerEvent`,
    `minimumWage.message`, `assumptions`, then `blocks` (red), `warnings` (amber) and `notes`.
  - **No arithmetic in the browser.**
- **Night shift.** Delete `overlapsNightWindow` (`vacancyUtils.js:164-176`; used at `VacancyForm.jsx:176` and
  `VacancyViewModal.jsx:111`). It hard-codes 22:00-06:00, while the server uses the dated `NIGHT_SHIFT_WINDOW`
  setting.
  - Use `quote.nightShift` for the transport-safety warning (:472-490).
- **Trial**
  - The units stay: Salary in days, the other types in hours. `buildVacancyPayload` (:266-267) already sends the
    other unit as `null`.
  - The hints at :443 and :447 call the caps "the platform's … rate". They are now the Payroll Settings "Trial max
    days (Salary)" and "Trial max hours (others)".
  - The trial is checked on save **and** at publish.
- **Copy**
  - :244 lists "overtime, payout, bonus, EL" as locked.
  - :246 lists the trial and the night allowance as Tier 2.
  - :503 says "Minimum wage, bonus floor and payroll-rate checks run when you publish, not here". The live cost
    panel now shows the blocks while the admin edits.
- **Decided (23 Dec):** Festival Pay is not set on the vacancy form: the festival multiplier belongs to the company's
  festival calendar. Hide it and leave it out of `payValues` (UI guide, section 8, question 1). **Since step 2f**
  (section 1.10) the API agrees: it answers Festival Pay with `editable: false` and a `note` ("Set per festival: each
  company festival sets its own multiplier, 1× to 3×; shown at the default 2×."): show the note read-only. A
  `payValues` entry for it is refused with 422. The setup mockup v3.5 shows a "Coming later" badge there: drop it.

### P1-8. Vacancy view: pay terms, cost from the quote, publish

- **UI guide:** "P6. Vacancy pay terms (`terms`)". **Mockup:** `terms`, and the cost card of `vac`.
- **Builds on:** P0-13.
- **File:** `VacancyViewModal.jsx`.
- **Pay terms** (it replaces "Publish-time Snapshot", :291-307). The UI guide recommends a page,
  `/admin/vacancies/[vacancyId]/pay-terms` (`vacancyV1/VacancyPayTerms.jsx`), opened from a "Pay terms" button in
  this view.
  - Call `getVacancyPayTermsAPI(vacancyId)`. It returns `{vacancyId, periods[{id, effectiveFrom, effectiveTo, status,
    changeKind, changeId, reason, changedBy, createdAt, payStructureVersionId, versionNo, values[{componentId, name,
    value, unitLabel, startsAfterHours, companyMin, companyMax, startsAfterMin, startsAfterMax, breakable}],
    quoteSnapshot}]}`, oldest first. `effectiveTo`, `status`, `changeId`, the value limits and `breakable` come with
    step 2e (section 1.9); a server before V89 leaves them out.
  - A draft gives 404 "This vacancy has no pay terms: it is not published, or it doesn't exist." Show it as a state,
    for example "No pay terms yet: the vacancy isn't published." (UI guide P6).
  - A period whose `quoteSnapshot` is `{"backfilled": true}` (and whose `changedBy.userType` is `SYSTEM`) was made
    by migration V73 for a vacancy published before the deploy. Show "Backfilled at migration" (recommendation).
    V80 moved its start to the vacancy's first day (the earliest of its start date, first attendance day and publish
    day), so its `effectiveFrom` can be earlier than `publishedAt`.
  - **Periods (step 2e).** Show each period's last day, `effectiveTo` (left out for the last period, which runs until
    the vacancy ends), and a `status` badge: `ENDED`, `IN_FORCE` (the terms that pay today) or `SCHEDULED` (starts
    after today). A `MOVE` or `LOCK_BREAK` period comes from a Super Admin's change: show its `reason` and
    `changedBy.name`, and for a Super Admin a link from its `changeId` to the saved change (P1-19). Show the values of
    the `IN_FORCE` period, and those of a `SCHEDULED` one as coming from its date (a recommendation).
- **"Pay & Trial Terms" (:234-254):** show the chosen values with their names.
  - `VacancyResponse.payValues` has no names: only `{componentId, value, startsAfterHours}`.
  - Take the names from the latest pay-terms period, or for a draft from `getPayOptionsAPI(vacancyType)`.
  - Since step 2e, `payValues` stays what the company chose at publish: a move or a lock break changes only the pay
    terms periods. For the values in force, read the `IN_FORCE` period (a recommendation).
- **Cost card:** the full quote layout, the same as the live panel in P1-7, plus `totalForHeadcount`.
- **Publish (:110-143)**
  - The confirmation copy (:115) lists checks that the quote now reports as `blocks`.
  - After success, show `warnings` (:129-135).
  - Several blocks come back as one 422 with field-less entries, which needs P0-1.
- **"Move to a newer version" and "Break a lock"** are P1-19 (step 2e, Super Admin only; on Azure dev since 27 Dec
  2026, revision 0000089), so they can be released as soon as they are ready.

### P1-9. Payroll credits: new columns, filters and detail

- **UI guide:** "S5. Payroll credits: list and detail (`cred`)". **Mockup:** `cred`.
- **Builds on:** P0-4 and P0-9.
- **File:** `PayrollCredits.jsx`.
- **Columns:**
  - `payrollMonth`, with a "paid later" badge when it differs from the month of `creditDate` (a date comparison, not
    money);
  - `trial`;
  - `grossAmount`, `workerStatutoryTotal`, `companyStatutoryTotal`, `fundTotal`, `totalDeductionsApplied` and
    `netAmount`;
  - `minWageTopUp`, with the note "already inside the lines";
  - `belowMinimumWage`;
  - `overtimeMinutes`;
  - the job type, `vacancyType` (`SALARY`, `DAILY`, `HOURLY`, `PIECE_RATE`; step 1i);
  - on a `RELEASED` credit, the release kind (`releaseKind`, labels in P0-4) and `releasedAt` (step 1i);
  - drop any "Closed" mark: `payrollMonthCloseId` was removed by step 1i.
  - Allowed sort fields: `netAmount`, `creditDate`, `payrollMonth`, `creditType`, `status` and `createdAt`.
- **Filters:**
  - **Status** takes `HELD`, `PENDING`, `RELEASED`, `FORFEITED` (step 1i);
  - add **Trial** (`trial=true|false`) and **Payroll month** (`payrollMonth=yyyy-MM`);
  - `creditDateFrom` and `creditDateTo` now work **each on its own**. Delete the "both bounds" logic (:163-165), the
    warning (:239-241) and the comment at `api/payrollAPI.js:46`.
- **Names:** the list row has ids only. Keep resolving them once per page with `useEntityNames` (:170), as today.
  Never call the detail once per row.
- **Detail:**
  - add `versions` (`vacancyPayStructureId`, `payStructureVersionId`, `payStructureVersionNo`, `minimumWageRateId`);
  - add `attendanceId` (a link to P1-2);
  - add `snapshot` as a collapsed, read-only JSON view. Build no logic on its keys;
  - on a `PENDING` credit, a note such as "Pending: Salary pay waits for its month's release ("Release last month"
    on the Month close screen, from the 1st; if nobody does it, the nightly job releases it on billing day). If the
    worker leaves first, it is released at exit. The pay slip, the salary sheet and the ECR count it already." (the
    mockup's text, a recommendation);
  - **the correction chain (step 2a-2):** on a `CORRECTION` credit, its approval record (`correction`: the reason,
    what changed, the maker and the checker, "Self-approved" when `selfApproved`, `postedAt`) and a link to the
    credit it corrects (`original`); on any other credit, the corrections posted against it (`corrections[]`, as
    links); "To recover" when `toRecover` is true (pay already released that is owed back; since wallet v1 it
    lowers what the worker can withdraw); the statutory lines' `lineKind` and the earning lines' `ARREARS`;
  - **arrears (step 2a-3):** `correction.source` is `ATTENDANCE` or `LATE_NOTICE`. A `LATE_NOTICE` correction is a
    late notice's arrears: show its `reason` and `changeSummary` (the rate change), a link to the notice
    (`correction.statutoryCategoryVersionId`, on the late-notices view, P1-16) and "Posted by payroll" instead of the
    maker and checker (those fields are left out, `selfApproved` is false). Its statutory lines have `lineKind`
    `ARREARS`: label them "Arrears" and show their `note` (e.g. "Arrears: ₹500.00 × (1.00% − 0.75%), late government
    notice of 20-May-2026"); `baseAmount` is 0;
  - **the month-end adjustment (step 2b):** on a `MONTH_END_ADJUSTMENT` credit, a "Month-end adjustment" block from
    `monthEndAdjustment`, read-only: the work month (`workMonth`) and what asked for the check (`trigger`,
    `MONTH_END_TRIGGER_META`, P0-4); the salary (S), the days in the month (D), the Fixed days (N; "Calendar" when
    `fixedDays` is left out), the absence divisor (M) and the employed days (E); the unpaid absence, paid leave and
    waiting dates; then `paidSalary`, `formulaAdjustment`, "Floor applied" when `floorApplied`, `target`,
    `postedBefore` and `difference` (this credit's amount). Its one earning line has no component name: label it
    from its `lineKind`. It has no attendance link (`attendanceId` is left out) and no corrections (`corrections[]`
    is always empty: a later change posts a new difference row). "To recover" when `toRecover` is true: since step 2b
    a `RELEASED` adjustment below zero is to recover only when some of its month's Salary day pay was released before
    it (for example a leaver's adjustment posted after the exit), never when it was released together with the
    month's Salary days. The block is left out on every other credit, and on an adjustment whose snapshot can't be
    read (the read-only `snapshot` view still shows what was saved).
- **Correction credits in the list (step 2a-2):** `CORRECTION` is a live type now (P0-4). Show its amounts with their
  sign, and link `correctsCreditId` to the credit it corrects.
- **Month-end adjustments in the list (step 2b):** `MONTH_END_ADJUSTMENT` is a live type too (P0-4). Show its amounts
  with their sign; its date is the month's last employed day, and it has no attendance row to link.
- **Empty text (:268):** "Credits are created only by the payroll sweep…" is wrong now. Days are credited
  automatically moments after they become final, and the nightly run at 01:00 credits the rest, such as Salary
  week-offs.

### P1-10. "Retry now" (the sweep)

- **UI guide:** "S6. Retry now: the payroll sweep (`sweep`)". **Mockup:** `sweep`.
- **Builds on:** P0-10.
- **File:** `PayrollCredits.jsx:184-219`.
- **Optional since step 1h-4.** The nightly job runs the same walk every night at 01:00 India time, so nobody has to
  press the button. It stays for an admin who wants the credits sooner, for example right after fixing a missing
  setting. The endpoint, permission and response are unchanged.
- **Build**
  - Rename "Run Sweep Now" (:217-219) to **"Retry now"**, the label the UI guide and the mockup use: an optional
    action, no longer a daily duty. Keep it visible to `payroll.run_sweep` holders.
  - Replace the confirmation copy (:186-190). It says "There's no scheduler yet, so credits only appear when someone
    runs this". That is false now: days are credited on events (since step 1h-3), and the nightly job runs this same
    walk at 01:00 (since step 1h-4). A suggested text: "This runs now what the nightly job does at 01:00: it records
    past absences, pays Salary week-offs, retries any day that failed, releases or forfeits trials and settles
    finished assignments."
  - **Result card:**
    - the five counts;
    - "Problems ({problemCount})": a table of `problems[]`;
    - "Waiting ({waitingCount})": a table of `waiting[]` with a "What to do" column;
    - when a count is above 100: "Showing the first 100 of {count}."
  - **"What to do" texts:**

| `reason` | What to do |
|---|---|
| `ATTENDANCE_MISSING` | Record the day (manual entry). |
| `APPROVAL_PENDING` | Decide it in the approvals queue (link to P1-1, filtered to the assignment). If nobody does, the system approves it on a later Billing day (section 1.3). |
| `CHECKOUT_MISSING` | The worker checks out, or flag a forgotten check-out. The hourly job flags it anyway once its check-out closes. |
| `UNITS_PENDING` | Record the units, or decide them in the queue. |
| `FIRST_DAY_PENDING` | Nothing: the next run after day 1 pays it. |

- **Don't** run it on page load or on a timer: the nightly job already runs it every night.

### P1-11. Month close: rebuilt for Release and Release all (step 1i)

- **UI guide:** "S7. Month close (`close`)". **Mockup:** `close`.
- **File:** `admin/pages/payrollV1/MonthClose.jsx`. Release it as soon as it is ready: V82 is already on Azure dev (section 1.4).
- **What breaks at the V82 deploy**
  - The read no longer answers 404 for a month never closed: it answers 200 with `state: "OPEN"` and no `id`. A 404
    now means "Company not found". The 404 path (:38, :61, :163) is dead code.
  - `creditsAdvanced` is gone: read `creditsReleased` (search for `creditsAdvanced`).
  - "Close fully" on an `EARNINGS_CLOSED` month before its billing day answers 422; on an `OPEN` month too. No call
    answers 500 for a wrong state any more, so the fallback text at :85 only covers real errors.
- **Build** (the UI guide's S7 has the layout and texts)
  - **A payroll month picker** defaulting to last month (:23), and a **State** filter.
  - **The month overview** table from `GET /admin/payroll/month-close?yearMonth=&state=`: Company, State, Pending
    (`pendingNet`, `pendingCredits`), Released (`releasedNet`), released by and at (`earningsClosedBy.name`,
    `earningsClosedAt`), fully closed at. Keep the server's order (highest Pending first); a `sort` gives 400. One
    call per page: never one read per company.
  - **"Release…"** on each `OPEN` row and on the card: `POST /{companyId}/{yearMonth}/close-earnings`, enabled once
    the month has ended (IST). A repeat answers 200 with `changed: false`.
  - **"Release all…"**: `POST /all-companies/{yearMonth}/close-earnings`, with the confirm "Release {Month yyyy} for
    every company that hasn't released it? Each company's Salary pay becomes Released." Show `companiesReleased`,
    `companiesAlreadyReleased`, `creditsReleased`, and a table of `failures[]` (`id` is a company id: resolve the
    names once) with each `reason` as sent.
  - **The company card** from `GET /{companyId}/{yearMonth}`: state, Pending, Released, released at and by,
    fully closed at and by (`fullyClosedBy`), and the challan details. "System" (`userType` `SYSTEM`, no `id`)
    means the nightly job released it.
  - **"Close fully…"** enabled when the state is `EARNINGS_CLOSED`. Show the server's 422 as sent, for example
    "December 2026 can't be fully closed before its billing day, 5 Jan 2027: until then companies can still approve
    its attendance, and on billing day the system approves what is left." Don't work out the billing day in the
    browser.
  - **The current month can't be released until it ends.** The server answers 422: "December 2026 hasn't ended yet,
    so it can't be released or closed. It can be released from 1 Jan 2027." Disable the buttons with that reason.
  - **The HELD count (:46-51)** can go: a release never moves `HELD` credits. If you keep it, query
    `payrollMonth=<month>` with status `HELD`, not the work dates.
  - **Copy:** :159 says a held credit released after the full close "stays open in a month that can't close
    again", and :64 only says it "can't be swept into this month". Now it is paid in the **first later month that
    isn't fully closed** (its `payrollMonth`); Salary pay is Pending there until that month's release. Say that in
    both places, and rename "Close earnings" to **"Release last month"**.
- **Don't build** a payout on this screen: since wallet v1, withdrawals are asked for and paid on the wallet pages
  (P1-22).

### P1-12. Reports and the payslip

- **UI guide:** "S8. Reports: pay slip, earning calendar, salary sheet, ECR/ESIC (`rep`)" and "P7. Payslip (`slip`)".
- **Mockup:** `rep` in the operations mockup, and `slip` in the setup mockup.
- **Builds on:** P0-11.
- **File:** `PayrollReports.jsx`.
- **Build**
  - **Month labels.** The pay slip, salary sheet and ECR/ESIC take the **payroll month** ("credits paid in it"). The
    earning calendar takes the **work month**. The month input at :96 must say which.
  - **Pay slip** (the `slip` layout):
    - earnings grouped by section;
    - deductions (`payslipName`, `reason`) and worker statutory;
    - "Total deductions" = `totalDeductions`, "Total worker statutory" = `totalWorkerStatutory`, "Into the Bonus and
      EL funds" = `totalToFunds` (when it isn't 0), then "Net to wallet" = `totalNet`;
    - under it (step 1i), "of which Pending" = `totalPendingNet` and "of which Released" = `totalReleasedNet`, as
      sent (each is rounded up on its own, so they can differ from `totalNet` by a paisa);
    - a collapsible "Credits in this payslip" table from `lineItems`;
    - `companyStatutory` (Gratuity included) in a separate "Paid by the company, for information" block, with
      `totalCompanyStatutory` (decided 24 Dec, as in the setup mockup v3.4). It is never part of the worker's totals;
    - since step 2c, "Net before rounding" (`netBeforeRounding`) and "Round off" (`roundOff`) above the net when
      the fields are present (P1-21);
    - **a "Corrections" block (step 2a-2)** from `corrections[]`: for each correction, the corrected day
      (`workDate`), the type corrected (`correctedCreditType`), what changed (`changeSummary`), the reason, and the
      signed changes in gross, worker statutory and net, with the status. The totals above already include them:
      never add them again. Show "To recover" = `toRecover` when it isn't 0.00 (pay already released that is owed
      back, already inside `totalReleasedNet`; since step 2b it can also hold a month-end adjustment that is to
      recover, P1-9);
    - **month-end adjustment rows (step 2b):** every `earnings[]` row now has `lineKind` (`COMPONENT` or
      `MONTH_END_ADJUSTMENT`) and, on an adjustment row, `workMonth`. The adjustment rows come after every component
      row, one per month adjusted, oldest first. Their `section` is `PAY_RATE_BREAKUP`, but show them after the last
      section's rows, just above "Gross earnings" (UI guide P7, a recommendation): `name` as sent (e.g. "Month-end
      adjustment (Oct 2026)"; `workMonth` can be an earlier month) and the amount with its sign. They have no
      `payComponentId` or `kind`, so key the rows by `lineKind`, `workMonth` and `goesTo`, and read a row with no
      `lineKind` (a server before V86) as `COMPONENT`. The totals and `lineItems` already include them, and the
      Corrections block never lists them. Example 4 shows −248.14 since step 2c (−248.13 before it), the same as its
      credit's 2 decimals: show both as sent.
  - **Earning calendar:** one row per credit; `creditId` opens the credit detail (P0-9) for admins with
    `payroll.view_credits`. Since step 2a-2, a correction is a row of its own after the day's own rows
    (`correction: true`, `correctsCreditId`, signed amounts): mark it. Since step 2b, a month-end adjustment is a row
    of its own (`jobType` `MONTH_END_ADJUSTMENT`) on the month's last employed day, after every other row of that
    date, with signed amounts: label it from its type. It is not a day worked.
  - **Salary sheet:** build the columns from the union of the rows' `earnings[]` and `statutory[]` entries. That is
    layout, not money. Add **Pending** (`pendingNet`) and **Released** (`releasedNet`) after Net (step 1i).
    `creditDaysCount` has a new rule in step 2a-2 (for example, a day corrected to Absent drops out): show it as sent.
    Since step 2b a row can have one "Month-end adjustment" entry after its component entries (`lineKind`
    `MONTH_END_ADJUSTMENT`, no `payComponentId`): key that column by `lineKind`, not `payComponentId`. It adds up
    every adjustment paid in the month, and never adds a day to `creditDaysCount`.
  - **Payable credits** (pay slip, salary sheet, ECR/ESIC) are `PENDING` and `RELEASED` since step 1i; `HELD` and
    `FORFEITED` stay out, as before.
  - **ECR/ESIC:** `uanNumber` and `esicNumber` come **unmasked**, because the files need them.
    - Keep them masked on screen by default (all but the last 4 characters), as the tab already does (`mask`, :21,
      :325) and the operations mockup does. Show the full numbers only on this tab. Never log them and never put
      them in a URL.
    - Show a "missing" badge when a number is absent.
  - **Never cross-foot or fix totals.** Since step 2c the rows add up to the gross and the net is net before
    rounding plus the round off, but Pending / Released (and every figure of a month fully closed before step 2c)
    are rounded up to the paisa on their own, so they may differ from the net by a paisa, or by the round off before
    "Close fully".

### P1-13. Correct a credited day: the correction dialog (step 2a-2)

- **UI guide:** "S2. Attendance day: history and the credited lock (`day`)", its correction dialog. **Mockup:** `day` in
  `docs/payroll-operations-mockup.html` (`?shot=day-correct`, `?shot=day-correct-preview`).
- **Builds on:** P1-2 (the day view opens it). The API is in `docs/frontend-api-changes.md` §3.4 ("Correction
  requests") and §1.9.
- **Wrappers** (add them to `api/attendanceAPI.js`; the names are a recommendation):

```js
// date: yyyy-MM-dd. body: { checkInAt, checkOutAt, unitsCompleted?, overtimeMinutes?, absent?, reason }
//   -> AttendanceCorrectionPreviewResponse (writes nothing)
export const previewAttendanceCorrectionAPI = (assignmentId, date, body) =>
  javaApi.post(`${BASE}/assignments/${assignmentId}/days/${date}/corrections/preview`, body).then(unwrap);
// the same body plus { fingerprint } from the preview -> the queue item, with `correction`
export const submitAttendanceCorrectionAPI = (assignmentId, date, body) =>
  javaApi.post(`${BASE}/assignments/${assignmentId}/days/${date}/corrections`, body).then(unwrap);
// the checker's fresh preview of a pending correction request (P1-1) -> AttendanceCorrectionPreviewResponse
export const getAttendanceCorrectionPreviewAPI = (approvalId) =>
  javaApi.get(`${APPROVALS}/${approvalId}/correction-preview`).then(unwrap);
```

- **Where:** "Correct this day" in the day view (P1-2), and on a credited row of the daily report and the monthly
  register (P1-3). Only when `row.credited` is true and the admin holds `attendance.manual_entry`.
  - The endpoints take the assignment and the date, not an attendance id. A credited Salary week-off with no
    attendance row (a paid day off) can be corrected too: the submit first creates its unworked `WEEK_OFF` row. The
    reports list only days that have a row, so such a day has no row to start from: where to offer it is open.
- **The form:**
  - "Worked": the check-in and the check-out, both required, filled in with the day's times. Keep a face-verified
    time as it is (`checkInFaceVerified`, `checkOutFaceVerified` from `getAttendanceAPI`): the server refuses to
    change it, and keeps a time sent to the minute.
  - "Absent": no times, units or minutes. Turn it off when the day has a face-verified punch (the server refuses).
  - Units: only on a Piece Rate assignment. The row has no `vacancyType` (section 9): read it from the assignment,
    or rely on the server's 422 "Units apply only to Piece rate vacancies." Leave the field empty to keep the
    approved units.
  - Overtime minutes: only when the company's overtime mode in force on that date is Manual. The settings endpoint
    (`GET /admin/attendance/settings/{companyId}`, `overtimeApprovalMode`) gives today's mode; a change takes effect
    the next day, so an older date can differ. In Auto mode never send the field: the server answers 422 "The
    overtime mode is Auto, so the overtime minutes are worked out from the times: leave them out." Then drop the
    field and preview again.
  - A reason: required, 1-500 characters.
- **Preview:** call `previewAttendanceCorrectionAPI` and show:
  - `prior` → `corrected` (the status, times, units and overtime minutes);
  - each `corrections[]` entry: the credit type, `payrollMonth`, `status`, the signed `grossChange` and `netChange`,
    and its `warnings`;
  - the totals `grossChange` and `netChange`, `paidInMonths` and `dayAgeDays`;
  - `newCreditTypes`, as "worked out after the approval: not in these amounts";
  - the `notCorrected` texts;
  - `selfApproval`: "Approved at once on submit" when `willSelfApprove`, else `waitsBecause`.
- **Submit:** send the same body plus the preview's `fingerprint`. Any change to the form clears the preview:
  preview again before Submit.
  - The answer is the queue item. When `correction.posted` is there, the correction was self-approved and posted:
    say so and refresh the day. Otherwise it waits for approval: show the preview's `selfApproval.waitsBecause`.
  - **409:** the amounts changed since the preview. Show the text, keep the form, and ask for a new preview.
  - 400 and 422: show the text as it is (the list is in `docs/frontend-api-changes.md` §3.4).
- **Never work out money in the browser.** Show the amounts as sent.
- **Permissions:** `attendance.manual_entry`.

### P1-14. Corrections list (step 2a-2)

- **UI guide:** the corrections list, as its own screen or a tab on S5 (a recommendation). **Mockup:** `corr` in
  `docs/payroll-operations-mockup.html` (`?shot=corr-posted`).
- **Wrapper:** add `getPayrollCorrectionsAPI(params)` to `api/payrollAPI.js`: `GET /admin/payroll/corrections`, with
  `{ companyId?, month? (yyyy-MM, the payroll month), source? (ATTENDANCE or LATE_NOTICE, since step 2a-3), page,
  size }`, answering a page of rows.
- **Columns** (row `{payrollCorrectionId, source, statutoryCategoryVersionId, payrollMonth, companyId,
  vacancyApplicationId, workerId, workDate, reason, changeSummary, requestedByAdminId, requestedBy, approvedByAdminId,
  approvedBy, selfApproved, postedAt, status, creditCount, grossChange, netChange, toRecover}`):
  - **the source (step 2a-3):** "Attendance" or "Late notice" (`CORRECTION_SOURCE_META`, P0-4);
  - the worker and the company (resolve the ids once per page, as on the credits list);
  - the corrected day (`workDate`) and the payroll month;
  - what changed (`changeSummary`) and the reason;
  - the maker and the checker (`requestedBy.name`, `approvedBy.name`; "Self-approved" when `selfApproved`) and
    `postedAt`; on a `LATE_NOTICE` row they are left out: show "Payroll (late notice)", and link the notice
    (`statutoryCategoryVersionId`) to the late-notices view (P1-16);
  - `status` with the credit status badge (HELD waits for an unpaid trial's release and FORFEITED is never paid, so
    their amounts aren't on that month's pay slip);
  - `creditCount`, the signed `grossChange` and `netChange`, and "To recover" when `toRecover` isn't 0.
- **Filters:** company, payroll month and, since step 2a-3, source (All / Attendance / Late notice; leave `source`
  out for All). The order is fixed (newest first): offer no sort.
- **A row opens** the credits list filtered to that day's corrections: its `vacancyApplicationId`,
  `creditTypes=CORRECTION`, and `creditDateFrom` = `creditDateTo` = `workDate` (P1-9). A correction paid in two
  months has a row in each.
- **Permissions:** `payroll.view_credits`, as for the credits list.

### P1-15. Payroll anomalies: the four new types (step 2a-2)

- **File:** `PayrollAnomalies.jsx`. **Builds on:** P0-4 (the four types in `ANOMALY_TYPES` and `ANOMALY_TYPE_META`).
- **The new types.** Each names its credit (`payrollCreditId` opens the credit detail). Show `details` as sent: the
  server's text explains each one (`docs/frontend-api-changes.md` §7.3).
  - `CORRECTION_LIMITED`: a correction's statutory increase was cut by the month's wage ceiling.
  - `DEDUCTION_OVER_WALL`: after a correction lowered a day's pay, the deductions already taken that day no longer
    fit the wall. Nothing is refunded automatically: an admin settles the difference by hand.
  - `MONTH_NET_NEGATIVE`: the worker's payable net for one payroll month (Pending and Released, at every company) is
    below zero. Show its `periodMonth` (`yyyy-MM`). **No Resolve button:** it resolves by itself once the month's
    net is back at zero or more, and a resolve gets 422 "This anomaly resolves by itself once the worker's net for
    the month is back at zero or more, so it can't be resolved by hand." A resolved one has no `resolvedByAdminId`;
    its `resolutionNote` says it resolved automatically.
  - `RELEASE_SHORTFALL`: a trial release couldn't take part of its lines off a month's running totals. Check that
    month's PF/ESIC figures, then resolve it.
- **Permissions:** `payroll.manage_anomalies`, unchanged.
- **Step 2a-3:** `ARREARS_NOT_AUTOMATIC` names a credit whose late-notice arrears payroll couldn't work out by itself
  (a statutory line capped at a ceiling, moved at an age or cut by an earlier correction, a notice that changes more
  than rates for that credit, or a saved calculation that can't be read); none of the credit's rows got arrears. Show
  `details` as sent and link the credit; `statutoryCategoryVersionId` names the
  notice (link it to P1-16). Staff settle that credit's arrears by hand, then resolve it as usual. A notice raises it
  at most once per credit, even after it was resolved.

### P1-16. Late notices / arrears (step 2a-3)

- **UI guide:** S5c, "Late notices (arrears)". **Mockup: no mockup yet.** On Azure dev since 26 Dec 2026 (V85).
- **Where:** a "Late notices" tab next to the corrections list (P1-14), or its own page under Payroll (a
  recommendation; section 7).
- **Wrapper:** add `getPayrollLateNoticesAPI()` to `api/payrollAPI.js`: `GET /admin/payroll/late-notices`, no
  parameters, answering a plain list (not a page).
- **Columns** (row `{statutoryCategoryVersionId, categoryId, categoryCode, categoryName, effectiveFrom, effectiveTo,
  reason, savedAt, savedBy, status, notAutomaticReason, rateChanges[], daysPosted, creditsPosted,
  workerStatutoryTotal, companyStatutoryTotal, lastRunAt, completedAt, lastSummary}`):
  - the category (`categoryName`) and its dates: "from `effectiveFrom`", plus "to `effectiveTo`" when it is there;
  - the reason, who saved it (`savedBy.name`) and when (`savedAt`);
  - the status badge (`LATE_NOTICE_STATUS_META`, P0-4); on `NOT_AUTOMATIC`, show `notAutomaticReason` under it
    ("Not only a rate change: …") and that staff settle the arrears by hand;
  - the rate changes: one "name old% → new%" per `rateChanges[]` entry (rates as sent, with their decimals);
  - what was posted: `daysPosted`, `creditsPosted`, and the signed `workerStatutoryTotal` and
    `companyStatutoryTotal` (never recompute them);
  - the last run: `lastRunAt`, `completedAt` and `lastSummary`. `lastSummary` describes the **last** pass only (the
    nightly pass that finishes a notice often says "0 day(s) posted …"), so show the posted counts above as the
    totals.
- **A row opens** the corrections list filtered to `source=LATE_NOTICE` (P1-14); its rows name the notice by
  `statutoryCategoryVersionId`. Link the `ARREARS_NOT_AUTOMATIC` anomalies too (P1-15).
- **No actions.** Payroll runs every pass itself (right after the save, then every night): offer no "run", "retry" or
  "mark done" button. A `PENDING` notice right after the save is normal: a rate notice is finished by the next
  nightly run (its `lastSummary` says so).
- **States:** an empty list ("No late government notices yet"); a loading state; the 403 of a missing permission
  (hide the tab without `payroll.view_credits`).
- **Permissions:** `payroll.view_credits`, as for the credits list.

### P1-17. Minimum wage: future dates, the late-notice option, the preview and the status rules (step 2d)

- **API:** `docs/frontend-api-changes.md` §1.12 (every field and server text). **Mockup: no mockup yet.** Built and
  tested 26 Dec 2026 (V87, V88), on Azure dev since 27 Dec 2026, revision 0000087. **It breaks at the deploy**: the current screen gets 422 for a
  rate dated today or earlier, for switching a rate back on and for switching off a rate that has started.
- **Where:** the existing minimum wage pages (Masterdata) and their API wrappers. They were not analysed at
  `8a28662`: find them by their calls to `/admin/masterdata/minimum-wage-rates`.
- **Wrappers:** the create wrapper also sends `lateNotice` and `reason`. Add `previewMinimumWageRateAPI(body)`:
  `POST /admin/masterdata/minimum-wage-rates/preview` with the same body as create.
- **The form:**
  - The date: tomorrow or later (India date), unless the late-notice option is on.
  - "Late government notice" (`lateNotice: true`): show it **only to a Super Admin** (`isSuperAdmin`, section 6.3).
    With it on, the date is today or earlier and the reason is required.
  - The reason (`reason`): optional otherwise, at most 500 characters; suggest "the government notification's number
    and date". The change notice email shows it to the owners of the affected companies: say so under the field (a
    recommendation).
  - **Preview** (before Save): show `changes[0]` ("Minimum wage, Rajasthan · Skilled: ₹650.00 → ₹700.00 a day, from
    1 Apr 2027."), each `warnings[]` text as a yellow notice that never blocks, and the impact box from `impact`:
    `scope`, the counts on `countedOn`, `topCompanies`, `minimumWageMoney` (`vacanciesBelow` and `workersBelow`;
    `companyBillChangePerDay` and `workerWagesChangePerDay` only when present; `vacanciesQuoted`,
    `vacanciesNotQuoted` and its `notes[]`), `alreadyCredited.text` on a late notice, and `notes[]`. Show the figures
    as sent.
  - **Confirm:** say that saving emails the owner of each company counted. **Save** sends the same body.
  - Errors: show the 400, 403, 409 and 422 texts as sent (the 403 is the usual "You do not have permission to perform
    this action").
- **The list and the rate's history:**
  - a "Late notice" tag when `lateNotice` is true, the `reason`, and on a late notice the rate it replaced
    (`replacesRateId`: open it with `GET /admin/masterdata/minimum-wage-rates/{id}`). A replaced rate shows as
    INACTIVE.
  - **"Switch off"** only on an ACTIVE rate whose `effectiveFrom` is after today (India date), with a confirm that the
    companies told about it get a "withdrawn" email. **No "Switch on"** on an INACTIVE rate: it stays off.
  - **Bulk status:** switching on can no longer turn anything on, so offer only "Switch off" (a recommendation). Show
    each `failures[].reason` next to its row; the other rows still change.
- **States:** the 422s and the 409 as sent; a preview with `vacancies` 0 (say that no running vacancy is affected:
  saving then emails nobody).
- **Permissions:** `minimum_wage.view` (the list), `minimum_wage.create` (create and preview), and
  `minimum_wage.toggle_status` (status and bulk status), as today. The late-notice option also needs a Super Admin.

### P1-18. Change notices: list and detail (step 2d)

- **API:** `docs/frontend-api-changes.md` §1.12. **Mockup: no mockup yet.** Built and tested 26 Dec 2026 (V87, V88),
  on Azure dev since 27 Dec 2026, revision 0000087.
- **Where:** a "Change notices" page under Payroll Setup (a recommendation; section 7), for example
  `admin/pages/payrollSetupV1/ChangeNotices.jsx` and `app/payroll-setup/change-notices/page.js`.
- **Wrappers** in `api/payrollSetupAPI.js`:
  - `getPayrollChangeNoticesAPI(params)`: `GET /admin/payroll/change-notices` with `sourceKind`, `noticeKind`,
    `page`, `size` and `sort`, answering a page;
  - `getPayrollChangeNoticeAPI(id)`: `GET /admin/payroll/change-notices/{id}`.
- **Filters:** `sourceKind` and `noticeKind` (P0-4's maps). Sort by `createdAt` (the default, newest first),
  `effectiveFrom`, `completedAt` or `title`; any other key gives 400.
- **Since step 2e** (section 1.9; on Azure dev since 27 Dec 2026, revision 0000089), `sourceKind` has a fourth
  value, `VACANCY_PAY_CHANGE`: a Super Admin's pay terms change (a move or a lock break). Its `title` is "Pay terms
  change: Daily Pay Structure version 3" for a move, or "Pay terms change: VAC0000123" for a lock break, and its
  `sourceId` is the change's id: for a Super Admin, link the row to the saved change (P1-19). Its notices are never
  late (`lateNotice` false).
- **Columns** (row `{id, sourceKind, sourceId, noticeKind, title, effectiveFrom, lateNotice, status,
  companiesNotified, lastSummary, createdAt, completedAt}`):
  - `title` (for example "Minimum wage change: Rajasthan · Skilled") and the notice kind badge;
  - a "Late government notice" tag when `lateNotice` is true;
  - `effectiveFrom`, the status badge, `companiesNotified` (the companies emailed so far) and `lastSummary` (left
    out before the first run ends);
  - `createdAt` and `completedAt` (left out while PENDING).
- **A row opens** the detail: the same fields plus `recipients[]` (by company name): `companyName`, `email`,
  `vacancyCount` and `queuedAt` (when the email was put in the email outbox; delivery isn't shown). The detail shows
  the owners' emails, so it also needs `company.view` (403 without it): check `hasPermission("company", "view")`
  before opening it, and otherwise show the list alone (a recommendation). The list shows no email.
- **No actions.** The server sends, reminds and retries by itself: offer no "send", "retry" or "resend" button. A
  PENDING notice right after a save is normal. One that stays PENDING has a `lastSummary` such as "Queued 3 emails;
  1 failed and will be tried again." A reminder left PENDING is closed by itself, DONE with the companies it had
  told, once its change is withdrawn ("Closed: the change was withdrawn before the reminder finished.") or has
  started ("Closed: the change started before the reminder finished."). A run that failed for a company and then met
  the change's withdrawal is DONE too, and its `lastSummary` says "1 failed" without "will be tried again".
- **States:** an empty list ("No change notices yet"; a server with the change-notice switch off records none); a
  loading state; a 404 on a detail ("Payroll change notice not found"); the 403 of a missing permission (hide the menu
  entry without `payroll.setup_view`, and don't open the detail without `company.view`).
- **Permissions:** `payroll.setup_view` for the list, as for the other Payroll Setup screens; `payroll.setup_view`
  and `company.view` for the detail.

### P1-19. Vacancy pay terms: move to a newer version, break a lock, and cancel a change (step 2e)

- **API:** `docs/frontend-api-changes.md` §1.13. **UI guide:** "P6. Vacancy pay terms (`terms`)". **Mockup:** `terms`
  in the setup mockup v3.5, badge "New in step 2e" (`?shot=terms-move-preview`, `?shot=terms-change`); it differs
  from the server in a few points (section 1.9). On Azure dev since 27 Dec 2026 (V89, revision 0000089), so it can
  be released as soon as it is ready.
- **Builds on:** P1-8 (the pay terms page), P1-5 (Pay Structures, for the type move), P0-1 (the 422 lists) and P0-4
  (the label maps).
- **Who:** a Super Admin only, for every button and dialog below (section 6.3). Everyone else sees the pay terms
  read-only, as in P1-8.
- **Wrappers** (next to `getVacancyPayTermsAPI`, or in `api/payrollSetupAPI.js`; the names are a recommendation):

| Wrapper | Call | Who |
|---|---|---|
| `previewPayTermsMoveAPI(body)` | `POST /admin/payroll/vacancies/pay-terms/move/preview` `{scope, vacancyId, payStructureVersionId, effectiveFrom}` | Super Admin |
| `movePayTermsAPI(body)` | `POST /admin/payroll/vacancies/pay-terms/move` `{scope, vacancyId, payStructureVersionId, effectiveFrom, reason}` | Super Admin |
| `previewLockBreakAPI(vacancyId, body)` | `POST /admin/payroll/vacancies/{vacancyId}/pay-terms/break-lock/preview` `{effectiveFrom, values[{componentId, value, startsAfterHours}]}` | Super Admin |
| `breakLockAPI(vacancyId, body)` | `POST /admin/payroll/vacancies/{vacancyId}/pay-terms/break-lock` `{effectiveFrom, reason, values[...]}` | Super Admin |
| `getPayTermsChangeAPI(changeId)` | `GET /admin/payroll/vacancies/pay-terms/changes/{changeId}` | Super Admin |
| `cancelPayTermsChangeAPI(changeId, reason)` | `POST /admin/payroll/vacancies/pay-terms/changes/{changeId}/cancel` `{reason}` | Super Admin |

- **"Move to a newer version"** (on the pay terms page; scope `VACANCY` with the `vacancyId`):
  - The newer versions: from `GET /admin/payroll/pay-structures/{id}/versions` (A-27; the `id` of the vacancy's type
    comes from `GET /admin/payroll/pay-structures`), the `ACTIVE` ones whose `versionNo` is above the last period's
    `versionNo`. Send the chosen one's `versionId` as `payStructureVersionId`. With none, say so and point to Pay
    Structures to activate a draft first, as the mockup does.
  - The date: from tomorrow (India date), not before the chosen version's `effectiveFrom`, and after the last period's
    `effectiveFrom`. The server checks all three again.
  - The reason: required to save, at most 500 characters. The server keeps it for the audit trail and never emails it.
  - The mockup's "All running {Type} vacancies" option is the type move (below): scope `TYPE`, no `vacancyId`. Offer
    it here too, or only on Pay Structures (a recommendation).
- **"Break a lock"** (on the pay terms page):
  - Show it only when a value of the **last** period has `breakable: true`. List those values with their limits:
    `companyMin` to `companyMax` with the unit, and for Overtime Pay also the hours, `startsAfterMin` to
    `startsAfterMax`. When `companyMin` equals `companyMax`, only the hours can move: show the value read-only.
  - The admin changes 1 to 20 of them. Send only those, each as `{componentId, value, startsAfterHours}`. `value` is
    always required: for an hours-only change, send the current value. Leaving `startsAfterHours` out keeps the
    current hours. Festival Pay is never breakable.
  - The date: from tomorrow, and after the last period's `effectiveFrom`. Then Preview, and Save with the reason.
- **The preview dialog** (both tools): "Preview" sends the body without the reason. Send it on click, and again
  after the inputs change, never on every keystroke: each call plans and quotes every vacancy it reaches (UI guide
  P6). Keep only the latest answer. Show `PayChangePreviewResponse` as sent:
  - the impact box of P1-5 from `impact`: the counts on `countedOn`, the top companies and the notes.
    `companiesNotified` is always true here: say that saving emails the owner of each company counted;
  - the money per day: `money.companyBillChangePerDay` (with GST) and `money.workerWagesChangePerDay`, with their
    sign, and `money.notes`. Both are left out when nothing was quoted: show the notes alone. Never add them up or
    multiply them by days;
  - the counts: `toChange`, `skipped` with each `skippedByReason` entry, and `workersToNotify`;
  - a table from `vacancies[]`: code, company, workers, version from → to and the outcome. A changing row shows its
    `valueChanges` (name, before → after with `unitLabel`, the hours when they change, the reason label) and its
    `warnings` in yellow. A skipped row shows its `skipText`, and on a `BLOCKED` one its `blocks` in red. When
    `vacanciesCut` is true, say that only the first 200 rows are listed;
  - the `notes` at the bottom;
  - keep Save enabled whatever the preview shows, `toChange` 0 included: the save runs every check again and
    answers 422 when nothing can change (plan, UI guide P6). Warnings never block Save.
- **Save:** the same body with the reason. Show the result: `changed`, `skipped` with `skippedByReason`,
  `companiesToNotify`, `workersToNotify` and the two `notes` (the email and reminder line, and the workers line). Then
  reload the pay terms: the new period shows as `SCHEDULED` with its `changeId`. Offer links to the saved change and
  to the change notices (P1-18) (recommendations).
- **Errors:** 400 and 422 `fieldErrors` next to their fields (`effectiveFrom`, `payStructureVersionId`, `reason`,
  `values[i].componentId`, `values[i].value`, `values[i].startsAfterHours`), and the field-less ones at the top
  (P0-1). A 409 ("… Preview again."): keep the dialog and what was typed, run the preview again, and let the admin
  save again. A 404 (no pay terms, an unknown version or change): show the text. The texts are in
  `docs/frontend-api-changes.md` §1.13.
- **The type move** (Payroll Setup → Pay Structures; the place is a recommendation): for a Super Admin, after a
  successful Activate, offer "Move running vacancies…" for the version just activated (`draft.versionId` and
  `draft.effectiveFrom` in the Activate answer), and on each `ACTIVE` version of the versions list. It sends scope
  `TYPE`, no `vacancyId`, that version's id, and a date from tomorrow that is not before the version's
  `effectiveFrom`. The same preview dialog follows; expect skipped rows (`ALREADY_ON_VERSION` for vacancies already on
  that version, `DATE_NOT_AFTER_CURRENT` for vacancies whose pay terms start on or after the date, such as one that
  starts later). Save needs a reason. With nothing to move, the save answers 422 "Nothing to move: …" with one
  field-less line per skip reason.
- **The saved change** (a dialog or a drawer; a recommendation), from `getPayTermsChangeAPI(changeId)`:
  - the kind, scope, `vacancyType`, the version moved to (`versionNo`, a move only), `effectiveFrom`, `reason`,
    `changedBy.name`, `createdAt`, the counts and the `status` badge;
  - `details.changed[]` (code, versions from → to, workers, value changes, warnings) and `details.skipped[]` (code,
    skip reason label, `text`);
  - on a `CANCELLED` change: `cancelledAt`, `cancelledBy.name` and `cancelReason`.
  - **There is no list of changes.** Open a change from a period's `changeId`, from a save's `changeId`, or from a
    `VACANCY_PAY_CHANGE` change notice's `sourceId`. A cancelled change has no period left, so only its change notices
    lead to it.
- **Cancel** (Super Admin): only on a `SAVED` change whose `effectiveFrom` is after today (India date). Ask for a
  reason (required, at most 500 characters) and say that the companies told get a "withdrawn" email. The answer is the
  change, now `CANCELLED`: show it and reload the pay terms (its period is gone). Show the 422 texts as sent: already
  cancelled, its date has come (make a new change instead), or a later change saved for one of its vacancies (cancel
  that one first).
- **Not provided by the backend** (don't build): a list or search of the pay terms changes; editing a saved change
  (cancel it and save a new one); a change from today or an earlier date; changing the vacancy's own fields through
  these tools; messages to workers (they are only recorded); moving to an older version or to another type's Pay
  Structure; going outside a version's limits with a lock break (activate a new version and move instead); Festival
  Pay.
- **States:** a 404 on the pay terms as in P1-8; no newer `ACTIVE` version (Move explains, as above); no `breakable`
  value (hide "Break a lock"); a server before V89 (no `status` on the periods: show neither tool).

### P1-20. Festivals (step 2f)

**Built and tested 29 Dec 2026 (V97), on Azure dev since 30 Dec 2026, revision 0000094.** No mockup. Contract: `docs/payroll-api.md` §6.16;
screen: UI guide P9; changes: `docs/frontend-api-changes.md` §1.15.

- **Route and menu:** `/admin/payroll/festivals` (a recommendation), Payroll → "Festivals", shown with
  `payroll.view_festivals` or `payroll.manage_festivals`. Add, Change and Delete need `payroll.manage_festivals`.
- **API wrappers** (`api/payrollAPI.js`): `GET /admin/payroll/festivals` (`companyId`, `from`, `to`, `status`, page,
  size, sort), `GET /admin/payroll/festivals/{id}`, `POST /admin/payroll/festivals`, `PUT /admin/payroll/festivals/{id}`,
  `DELETE /admin/payroll/festivals/{id}`.
- **List:** a company picker first; columns Date, Festival, Festival Pay (`multiplier` + "×"), Covers, Status, Added by;
  Change and Delete only on rows with `editable: true`.
- **Dialog:** company (read-only on Change), date (tomorrow or later, India time), name (up to 80), multiplier (at
  least 1, up to 4 decimals), covers (`ALL`, `SITE` with addresses, `VACANCY` with vacancies). After a save show
  `coveredVacancies` and every `warnings` line; `changed: false` means nothing changed and no email went out.
- **Errors:** every 422 through P0-1: put `fieldErrors` on their fields (`multiplier`, `date`, `scope`,
  `siteIds[0]`, `vacancyIds[1]`), the message at the top. Show the texts as sent: they name the vacancies whose
  limits the multiplier misses, or the festival it overlaps.
- **Not provided by the backend** (don't build): festivals for a past date or today; changing a festival on or after
  its date; moving a festival to another company (delete it and add it there); a Festival Pay value on a vacancy;
  national or state holiday lists (company festivals only).
- **States:** a server before V97 answers 404 "No such endpoint": hide the menu item there.

### P1-21. Month-end rounding on the reports and month close (step 2c)

**Built and tested 30 Dec 2026 (V98), on Azure dev since 30 Dec 2026, revision 0000096.** No new mockup. Contract: `docs/payroll-api.md` §3, §6.4, §6.5; screen: UI
guide P10; changes: `docs/frontend-api-changes.md` §1.16.

- **Pay slip and salary sheet:** after "Total deductions" (and "Into the Bonus and EL funds"), show "Net before
  rounding" = `netBeforeRounding`, "Round off" = `roundOff` (signed, e.g. `+0.38`), then "Net to wallet" =
  `totalNet`. Hide both rows when they are absent (a month fully closed before step 2c, or a server before V98).
- **Badge:** `figuresStatus` `PROVISIONAL` → a "Provisional" badge with the tooltip "The month isn't fully closed yet:
  these figures can still change." `FINAL` → nothing, or "Final". `CLOSED_BEFORE_ROUNDING` → "Closed before
  rounding" in grey **(recommendations)**.
- **Pay slip per company:** when `companies` has more than one entry, a small table under the totals: Company, Gross,
  Net before rounding, Round off, Net, each company's badge.
- **Pending / Released:** keep showing them as sent; until "Close fully" they don't include the round off, so they
  don't add up to the net. Never recompute.
- **Month close:** after "Close fully" (and on the view of a `FINAL` month) show `rounding`: "{workers} workers'
  months frozen · round off ₹{roundOff} · {roundingCredits} rounding credits (₹{roundingTotal}, paid by ATW)".
- **Credits and calendar:** label `ROUNDING` "Rounding"; it has no lines, so the detail's earnings, statutory and
  deductions blocks are empty; its saved calculation (`rule` `MONTH_END_ROUNDING`) can be shown as key-value pairs.
- **Not provided by the backend** (don't build): rounding a month again, or rounding a month fully closed before
  step 2c; per-company or per-vacancy rounding settings; billing the round off to the company.

### P1-22. Wallet v1: the worker wallet, withdrawals, settings and workers below zero

**On Azure dev since 30 Dec 2026** (V99, V100). No mockup. Contract: `docs/wallet-api.md`;
screens, labels and error handling: `docs/wallet-ui-guide.md` (W1 to W8); changes: `docs/frontend-api-changes.md`
§1.17. Postman: `postman/ATW-Wallet.postman_collection.json`.

- **Wrappers:** a new `api/walletAPI.js` **(recommendation)** with one function per endpoint (18), all under
  `/api/v1/admin/wallet`. List calls pass `page`, `size` and `sort`; **never send `sort` to the Earnings list** (400).
- **Pages** (routes are recommendations, `docs/wallet-ui-guide.md` §1):
  - the worker's wallet `/admin/wallet/workers/[workerId]`, opened from a "Wallet" button on the worker profile: the
    figures, the open withdrawal, this month's free withdrawals, the bank status, the Earnings and Withdrawals tabs,
    and the Withdraw dialog (quote, then request);
  - the finance queue `/admin/wallet/withdrawals` (default filter `REQUESTED` and `PROCESSING`, oldest first) and one
    withdrawal (page or drawer) with its actions;
  - the settings `/admin/wallet/settings`;
  - the workers below zero `/admin/wallet/below-zero`.
- **Buttons by permission and status** (`docs/wallet-ui-guide.md` §2): `wallet.view` for every page; `wallet.withdraw`
  for Withdraw and Cancel; `wallet.payout` for Take to bank, Reject (`REQUESTED`), Mark paid, Mark failed
  (`PROCESSING`) and Mark returned (`PAID`). Settings changes: Super Admin only.
- **Two-person rule:** compare `requestedBy.id` with the signed-in admin's id (`/admin/account/me`). When they match,
  show the payout buttons disabled with a short note, a Super Admin too; keep Cancel. The server still answers 422
  `SAME_ADMIN_NOT_ALLOWED`.
- **Every action sends `version`**; on 409 `CONFLICT` reload the withdrawal. Put `fieldErrors` under `reason`, `utr`,
  `value` and `effectiveFrom`, and the wallet's error codes as `docs/wallet-ui-guide.md` §5 says.
- **Bank details:** show what the server sends; they are in full only when `bank.unmasked` is true (the admin holds
  `workers.view_bank_details`).
- **Never compute money** in the browser: Available, the charge and what the bank sends all come from the API.
- **Do not build** (wallet-api.md §11): a worker app, automatic payouts, SMS, a bulk bank file, limits or holds, a
  "resolve" button on the below-zero list.
- **Permissions:** `wallet.view`, `wallet.withdraw`, `wallet.payout` (section 6.2); Super Admin for settings changes.

### P1-23. Correction dialog: the wallet balance warning (wallet slice 3)

**On Azure dev since 30 Dec 2026** (V100). Contract: `docs/attendance-api.md` §3.9, §4.7 (item 7), §4.8 (submit item 4) and
`docs/wallet-api.md` §9; screen: `docs/wallet-ui-guide.md` W9.

- **Builds on:** P1-13 (the maker's correction dialog) and P1-1 (the checker's preview before Approve).
- **Preview:** both previews may now carry `balanceImpact` `{availableNow, change, availableAfter, blocked,
  message}`. Left out: show nothing new. `blocked: false`: a warning box with `message` and "Available
  {availableNow} → {availableAfter}". `blocked: true`: the same as a danger box **(recommendations)**.
- **Approve / a self-approving submit:** can answer **422 `CORRECTION_MAKES_BALANCE_NEGATIVE`**. Show the message at
  the top of the dialog, keep the form, and say nothing was saved. A waiting request stays in the queue: it can be
  approved later, once the worker's Available covers it.
- **Permissions:** unchanged (`attendance.manual_entry`, `attendance.approve`).

### P1-24. Minimum-wage report and Cancellation Compensation (steps 2g and 2h)

**Built and tested 30 Dec 2026** (2g no migration, 2h V101). No mockup. Contracts: `docs/payroll-api.md` §6.1,
§6.5 (`GET /min-wage`), §6.17 and `docs/vacancy-api.md` §5.4; changes: `docs/frontend-api-changes.md` §1.18.

- **Wrappers** **(recommendation)**: in `api/payrollAPI.js`, `getMinWageReport(month, companyId)`, the two new
  credit-list params, and the four Cancellation Compensation calls; in the vacancy API file, `previewCancellation`
  and `confirmCancellation`.
- **Minimum-wage report:** a tab on Payroll Reports. Show the rows as sent (the server sorts them); `topUpTotal` is
  money with 2 decimals. There is no row drill-down yet: to show a worker's days, open the credit list with
  `payrollMonth`, that worker's `vacancyApplicationId` and `toppedUp=true` (or `belowMinimumWage=true` for a Piece
  Rate row). It lists credits, so a corrected day shows more than once and the count won't match the row.
- **Cancel / Shorten dialog** on a published vacancy, `vacancy.cancel` only:
  1. Pick the action (Shorten asks for the new end date), then call the preview. Show the dates, `hoursBefore`,
     `windowPercent`, `oneDayWage`, the shares by worker and the `total`, and the `notes` lines as they are.
  2. Ask for **"Who at the company asked, when and how"** (required, up to 500 characters).
  3. Make a `requestId` (UUID) **once when the dialog opens**, and send it with the preview's `fingerprint` on
     Confirm. A retry or a double click sends the same `requestId`.
  4. On **409 `CONFLICT`**: say the figures changed, preview again and show the new ones; keep the typed text.
     On 422: show the message (for example "the earliest end date is …").
  5. After the confirm: show `status` and `total`, link to the charge, and reload the vacancy (status or end date
     changed).
- **Cancellation Compensation page** (route `/admin/payroll/cancellation-compensations` is a recommendation): the
  list (default newest first), the detail with shares, and a "What companies owe" view from
  `awaiting-payment-by-company`. **Void** (Super Admin only, on `AWAITING_PAYMENT`) asks for a reason.
- **Never compute money** in the browser. No email is sent to the company or the workers: the screen can say so.
- **Do not build:** billing or paying the charge, a receipt email, a "reopen" button (a cancelled vacancy is never
  reopened), worklist entries or emails for the minimum wage.
- **Permissions:** `vacancy.cancel` (the dialog), `payroll.view_reports` (the report and the charge pages), Super
  Admin (Void).

---

## 5. P2: cleanup

### P2-1. Delete Field Config and Payroll Configuration

The menu entries were already removed in P0-14. Delete the rest:

- **Pages:**
  - `admin/pages/payrollV1/PayrollConfiguration.jsx` (465 lines);
  - `admin/pages/vacancyV1/VacancyFieldConfig.jsx`.
- **Routes:**
  - `app/payroll/configuration/page.js`;
  - `app/vacancies/field-config/page.js`.
- **Wrappers:**
  - `api/payrollAPI.js:84-96`: the `config()` factory and `payrollRatesAPI`, `payrollSettingsAPI`,
    `payComponentsAPI`, `statutoryMappingsAPI`;
  - `api/vacancyAPI.js:50-53`: `getFieldConfigAPI`, `updateFieldConfigAPI`.
- **Deleted permission codes still checked:** every row of section 6.1.

### P2-2. Delete dead constants; fix stale comments and copy

- **Constants to delete:**
  - `api/payrollAPI.js`: `RATE_TYPES` (:17-41; the payroll-rate API it served was removed), `SETTING_KEYS` (:42),
    `STATUTORY_HEADS` (:43) and `DEDUCTION_TYPES` (:14).
  - `api/vacancyAPI.js`: `PAYOUT_FREQUENCIES` (:18), `WAGE_BASES` (:19) and `FIELD_KEYS` (:21-30).
  - `admin/utils/engineMeta.js`: `APPROVAL_REASON_META` (:111-117) and `DEDUCTION_TYPE_META` (:151-156).
  - The leftovers in `admin/utils/vacancyUtils.js` named in P0-12 and P1-7.
- **Comments to fix:**
  - `api/attendanceAPI.js:6-9` (the "two tracks" model);
  - `api/attendanceAPI.js:53-55` ("a missing one is a 500"; `approvalStatus?`);
  - `api/payrollAPI.js:46` (the date bounds) and `:49` ("-> number of working days");
  - `api/vacancyAPI.js:44` (`hourlyEquivalentWageBase`).

### P2-3. KYC permission mismatch (pre-existing, already on Azure dev)

- **The cause:**
  - V64 renamed `kyc.view`, `kyc.submit` and `kyc.view_sensitive` to `workers.kyc.view`, `workers.kyc.submit` and
    `workers.kyc.view_sensitive`. The backend enforces the new names (`AdminWorkerKycController.java:53, :120, :177`).
  - The UI still checks `hasPermission("kyc", "view")` (`admin/components/worker/ViewWorkerModal.jsx:84`,
    `admin/components/worker/WorkerForm.jsx:232`) and `("kyc", "submit")` (`WorkerForm.jsx:233`).
  - `codesToPermissionMap` (`api/permissions.js:51-57`) keeps only the first two dot parts. `workers.kyc.view`
    therefore becomes `{workers: ["kyc"]}`, which no check can match.
- **The effect:** only a Super Admin sees the KYC panels.
- **The fix:**
  - Split each code at the **first** dot only: module `workers`, action `kyc.view`. Do it in `codesToPermissionMap`
    and in `groupCodes` (:33-37, which mis-groups the same codes on the role list).
  - Then check `hasPermission("workers", "kyc.view")` and `hasPermission("workers", "kyc.submit")`.
  - The role form already builds the codes correctly (`admin/adminhooks/useRoleForm.js:65`).

### P2-4. Delete the legacy salary screens that do money maths

These Laravel-era screens are hidden unless `NEXT_PUBLIC_LEGACY_ADMIN_FEATURES=true`. Their routes call `notFound()`
(for example `app/salary-structure/page.js`), and their menu, the legacy "Payroll" at `Sidebar.jsx:362-386`, is
filtered out by `ADMIN_V1_SECTIONS` (:547).

They compute money in the browser:

- `admin/utils/salaryCalculationUtils.js`:
  - `new Function` at :18 runs admin-entered formulas as code;
  - it computes component amounts (:243-248), and PF and ESI with fall-back caps of 15000 and 21000 (:259-283);
  - it is used by `admin/adminhooks/useSalaryStructureForm.js`.
- `admin/pages/salary/EmployeeSalaraySetup.jsx:144-169` computes basic, HRA, bonus, PF and ESI.
- `admin/pages/salary/AddSalaryConfig.jsx:867, :876` show example amounts.

**Recommendation:** delete them, their routes (`app/salary/…`, `app/salary-structure/…`, `app/deductionsettings`)
and the legacy "Payroll" menu once Payroll Setup ships. **Never port or re-enable them.** Payroll Setup replaces them.

### P2-5. Show times in IST in every browser (pre-existing)

- The formatters in `admin/utils/engineMeta.js:209-225` and the date and input helpers at :239-255 use the
  **browser's** time zone.
- Dates and times are IST, and the server's error texts quote IST times ("09:05 on 5 Dec 2026").
- **Recommendation:**
  - add `timeZone: "Asia/Kolkata"` to the `Intl` options;
  - convert `datetime-local` inputs as IST.
- This only changes anything for a browser outside IST.

---

## 6. Permissions

### 6.1 Codes to delete from the UI

| Code | Deleted by | Checked at | Action |
|---|---|---|---|
| `pay_component.view`, `.create`, `.toggle_status` | V69 | `Sidebar.jsx:221`; `PayrollConfiguration.jsx:99, :445` | Goes with the screen (P0-14, P2-1) |
| `pay_component_statutory_mapping.view`, `.create`, `.toggle_status` | V69 | `Sidebar.jsx:222`; `PayrollConfiguration.jsx:112` | Goes with the screen |
| `payroll_rate.view`, `.create`, `.toggle_status` | V70 | `Sidebar.jsx:219`; `PayrollConfiguration.jsx:71`; `AttendanceSettings.jsx:38` | Screen; P0-6 |
| `payroll_setting.view`, `.create`, `.toggle_status` | V70 | `Sidebar.jsx:220`; `PayrollConfiguration.jsx:85` | Goes with the screen |
| `vacancy.manage_field_config` | V76 | `Sidebar.jsx:107`; `VacancyForm.jsx:105`; `VacancyFieldConfig.jsx:20` | P0-14, P1-7, P2-1 |
| `vacancy.view_applicants`, `vacancy.assign_worker` | V67 | Not checked by the UI | Nothing to do |

No code was renamed.

### 6.2 New codes

| Code | Grants | Check it at |
|---|---|---|
| `payroll.setup_view` (V68) | Reading Pay Structures (Try it included), Statutory Components, Payroll Settings and the designation switches; since step 2d, also the change-notices list, and with `company.view` a notice's detail (it shows the owners' emails) | The Pay Structures, Statutory and Settings menu items and pages (P1-5), the grace range (P0-6), the designation card (P1-6), the Change notices menu item and page (P1-18; the detail also checks `company.view`) |
| `payroll.deduction_type_manage` (V71) | Adding, editing and (de)activating deduction types | The Deduction Types menu item (with `deduction.view` / `deduction.create`) and its write buttons (P1-5) |
| `payroll.view_festivals` (V97, step 2f) | The festivals list and one festival | The Festivals menu item and page (P1-20) |
| `payroll.manage_festivals` (V97, step 2f) | Adding, changing and deleting festivals (and reading them) | The Festivals menu item and page, and their Add, Change and Delete buttons (P1-20) |
| `wallet.view` (V99, wallet v1) | Every wallet read: a worker's wallet, Earnings and withdrawals, the finance queue, one withdrawal, the settings, the workers below zero | The Wallet menu items and pages, the worker profile's Wallet button (P1-22) |
| `wallet.withdraw` (V99, wallet v1) | Asking for a withdrawal for a worker (quote and request) and cancelling a requested one | The Withdraw button and Cancel (P1-22) |
| `wallet.payout` (V99, wallet v1) | The finance steps: take to bank, mark paid, failed or returned, reject | Those buttons, disabled for the admin who asked for the withdrawal (P1-22) |
| `vacancy.cancel` (V47, first used in step 2h) | Cancelling or shortening a published vacancy for the company (preview and confirm) | The Cancel vacancy and Shorten buttons and their dialog (P1-24) |

**No role has these codes after the deploy.** A Super Admin grants them in Roles. The role form lists the permission
catalogue (`admin/adminhooks/useRoleForm.js:58`), so these codes appear under "Payroll" with no code change (since step 2f, four). The wallet codes appear under the
module "wallet" the same way. `wallet.withdraw` and `wallet.payout` don't include `wallet.view`: grant it with them.

### 6.3 Super Admin only (no permission code: gate on `isSuperAdmin`)

- **Pay Structures:** every draft write (12 operations).
- **Statutory:** create, preview, change from a date, cancel.
- **Payroll Settings:** preview, schedule, cancel.
- **Designation:** switch schedule and cancel; the gross pay cap.
- **Attendance:** `PUT /admin/attendance/settings/{companyId}` (already gated at `AttendanceSettings.jsx:123`).
- **Deduction types:** a type that needs **no** approval, on create, or when switching `needsApproval` from true to
  false.
- **Minimum wage (step 2d, P1-17):** a late government notice (`lateNotice: true`) on create and preview. The call
  itself still needs `minimum_wage.create`.
- **Vacancy pay terms (step 2e, P1-19):** move to a newer version (preview and save), break a lock (preview and save),
  read a saved change and cancel it: six endpoints. Reading the pay terms stays `vacancy.view`.
- **Wallet settings (wallet v1, P1-22):** schedule a change and cancel a future one. Reading them is `wallet.view`.

### 6.4 Codes still valid that the new screens reuse

| Code | Used for |
|---|---|
| `attendance.view` | The approvals list, summary and history; the day view |
| `attendance.approve` | Approve, reject, bulk approve; the checker's correction preview (step 2a-2, P1-1) |
| `attendance.manual_entry` | Manual entry (single and bulk), record units; the correction preview and submit (step 2a-2, P1-13) |
| `attendance.mark_forgotten_checkout` | Flag a forgotten check-out |
| `payroll.view_credits`, `payroll.view_reports`, `payroll.close_month`, `payroll.manage_anomalies`, `payroll.run_sweep` | Unchanged. Step 1i gives `payroll.close_month` a new label ("Release a company's month (close its earnings) and fully close it; record challan details") and the two new month close endpoints (P1-11); its code and grants are the same. Step 2a-2's corrections list (P1-14) and step 2a-3's late-notices view (P1-16) need `payroll.view_credits` |
| `deduction.view`, `deduction.create`, `deduction.approve` | Unchanged; `view` and `create` also read the deduction types |
| `vacancy.view` | Type rules, pay options, both cost previews, pay terms |
| `vacancy_application.view` | The assignment picker of manual entry |
| `designation.view` | Reading the gross pay cap |
| `minimum_wage.view`, `minimum_wage.create`, `minimum_wage.toggle_status` | Unchanged. Since step 2d, `minimum_wage.create` also reads the new minimum-wage preview (P1-17) |

---

## 7. Navigation (`admin/components/Sidebar.jsx`)

| Action | Item | Where now | Change |
|---|---|---|---|
| REMOVE (P0-14) | Vacancy → "Field Config" | :103-108 | Delete the item. The route is deleted in P2-1 |
| REMOVE (P0-14) | Payroll → "Configuration" | :213-224 | Delete the item. The route is deleted in P2-1 |
| ADD (P0-2, P1-1) | Attendance → **"Approvals"**, with a badge | the Attendance section, :132-175 | `requiredPermission {attendance, view}`. Path `/admin/attendance/approvals` |
| ADD (P1-5) | A **"Payroll Setup"** section: Pay Structures, Statutory Components, Deduction Types, Payroll Settings | new section, after Payroll (:176-226) | See the rows below |
| KEEP | Payroll → Credits, Anomalies, Deductions, Month Close, Payroll Reports | :183-212 | Routes and permissions unchanged |
| ADD (P1-14, if it is a page) | Payroll → **"Corrections"** (step 2a-2), or a tab on Credits instead (a recommendation) | the Payroll section, :176-226 | `requiredPermission {payroll, view_credits}` |
| ADD (P1-16, if it is a page) | Payroll → **"Late notices"** (step 2a-3), or a tab next to the corrections list instead (a recommendation) | the Payroll section, :176-226 | `requiredPermission {payroll, view_credits}` |
| ADD (P1-20) | Payroll → **"Festivals"** (step 2f; a recommendation) | the Payroll section, :176-226 | `requiredPermission` `{payroll, view_festivals}` or `{payroll, manage_festivals}`. Path `/admin/payroll/festivals` |
| ADD (P1-24) | Payroll → **"Cancellation Compensation"** (step 2h; a recommendation) | the Payroll section, :176-226 | `requiredPermission {payroll, view_reports}`. Path `/admin/payroll/cancellation-compensations` |
| ADD (P1-18) | Payroll Setup → **"Change notices"** (step 2d; a recommendation) | the new Payroll Setup section | `requiredPermission {payroll, setup_view}`. Path `/admin/payroll-setup/change-notices`. A notice's detail also needs `{company, view}` (P1-18) |
| ADD (P1-22) | A **"Wallet"** section: **Withdrawals**, **Workers below zero**, **Settings** (wallet v1; a recommendation) | new section, after Payroll | `requiredPermission {wallet, view}` for each. Paths `/admin/wallet/withdrawals`, `/admin/wallet/below-zero`, `/admin/wallet/settings`. A worker's wallet is opened from the worker profile, not the menu |
| KEEP | Attendance → "Company Settings" | :162-167 | Same route. It gains "Normal day" (P0-6) |
| QUESTION | Vacancy → "Demo Dash" | :109-114 | Demo data only. Keeping or dropping it is a product call |
| LEGACY | The legacy "Payroll" (`id: "deductionsettings"`) | :362-386 | Hidden. Delete it with P2-4 |

**The Approvals badge**

- The Sidebar has no badge support today, so add an optional `badge` to sub-items.
- Fill it from `getAttendanceApprovalSummaryAPI()` with no filters: `pending`, with `overdue` in red.
- Call it only when `hasPermission("attendance", "view")`.
- Refresh it on navigation and after each decision. No polling is needed.

**The Payroll Setup section**

- Give the section an id such as `payroll-setup`, with paths under `/admin/payroll-setup/`.
- Add the id to `ADMIN_V1_SECTIONS` (:547) and `PREFIX_SECTIONS` (:549).
  - The prefix check (:738) uses `/admin/${id}/`, so it doesn't clash with `payroll`.
- Gate the items:
  - Pay Structures, Statutory and Settings: `requiredPermission {payroll, setup_view}`.
  - Deduction Types: `anyOf [{payroll, deduction_type_manage}, {deduction, view}, {deduction, create}]`, the API's
    read rule. `payroll.setup_view` alone can't read the list (403). Sub-items already support `anyOf` (:856-857).
- The mockup marks Pay Structures, Statutory and Settings with an "SA" badge, because their writes are Super Admin
  only.

**Vacancy pay terms** is not a menu item. It is opened from the vacancy view (P1-8). Step 2e adds no menu item either:
its dialogs open from the pay terms page and from Pay Structures, and a saved change from a pay terms period or a
change notice (P1-19).

---

## 8. Do not build yet

None of these has an endpoint. Build none of them: no button, menu item or placeholder (decided 24 Dec: "Coming
later" means "do not build"). The mockups show them with a "Coming later" badge.

| Item | Arrives in |
|---|---|
| The wallet's later parts: the worker's own wallet in a worker app, automatic bank payouts, SMS, a bulk bank file, withdrawal limits and holds, uniform charges from the wallet (wallet v1 itself is built: P1-22) | Later wallet phases |
| Billing and paying the Cancellation Compensation, the receipt email on a cancel (the charge, its list and the cancel / shorten are built: P1-24) | Later, with billing |
| Minimum-wage top-up billing, worklist alerts and company emails (the minimum-wage report is built: P1-24) | Later |
| Company and worker portals: owner approval of forgotten check-outs, overdue reminder e-mails, the worker's own payslip, the company's own vacancy form | Portals |
| Upload-ready government ECR/ESIC files | Phase 3 (the ECR tab shows the filing **data**) |

Step 1h-4, the background jobs, and step 1i, Salary money Pending and Released, are no longer on this list: they
are built (sections 1.3 and 1.4). That covers the hourly
forgotten check-out job, the nightly close-out and Salary week-off credits, the regular retry, the billing-day
`SYSTEM_APPROVED` approvals and the settings warning about unreachable overtime.

Step 2a-2 took correction credits (`CORRECTION`) and changing a credited day off the list too: they are built
(section 1.5). Step 2a-3, which runs on Azure dev since 26 Dec 2026 (V85), took arrears for a late statutory notice
off it (section 1.6, P1-16). Step 2b took the Month days "Fixed" month-end adjustment line off it: built and tested
26 Dec 2026 (V86), on Azure dev since 26 Dec 2026, revision 0000085 (section 1.7, P1-9, P1-12). The mockups still badge it "Coming later".
Step 2d took the statutory impact counts (companies, vacancies, workers) and the notices to companies off it: built
and tested 26 Dec 2026 (V87, V88), on Azure dev since 27 Dec 2026, revision 0000087 (section 1.8, P1-5, P1-17, P1-18). The setup mockup still
marks them "Coming later (Phase 2)".
Step 2e took "Move to a newer version" and "Break a lock" on the vacancy pay terms off it: built and tested 27 Dec
2026 (V89), on Azure dev since 27 Dec 2026, revision 0000089 (section 1.9, P1-19). The setup mockup v3.5 shows them
with a blue "New in step 2e" badge.

---

## 9. Backend follow-ups (proposed, not built)

These were proposed to the backend owner. **None is in the deploy.** Use the workaround until one ships. (Month
close in the wrong state answering 500 was fixed by step 1i: P1-11.)

| Gap | Workaround now |
|---|---|
| The approvals queue item has no `credited` flag and no face-verified check-out flag | Don't guess. Show the 422 text (`DAY_CREDITED`, or the face-verified refusal of a manual entry) |
| The credits list has no worker or company names | Resolve the ids once per page with `useEntityNames`, as `PayrollCredits.jsx:170` already does. Never once per row |
| The attendance report row has no `vacancyType` (needed for "Record units") | Read it from the assignment, or rely on the server's 422 |
| Company Settings' grace range needs `payroll.setup_view` | Hide the hint without that permission (P0-6) |

---

## 10. Suggested split between developers

| Developer | Takes | Notes |
|---|---|---|
| A: shared code and attendance | P0-1, P0-4, P0-2, P0-3, P0-5, P0-6, then P1-1 to P1-4, then P1-13 (step 2a-2) | Merge **P0-1 first**: everyone shows errors through it. Do all of P0-4 in one early PR, because `engineMeta.js`, `api/attendanceAPI.js` and `api/payrollAPI.js` are shared |
| B: payroll operations | P0-7 to P0-11, then P1-9 to P1-12, then P1-14 and P1-15 (step 2a-2), then P1-16 (step 2a-3), then the step 2b parts of P1-9 and P1-12, then P1-22 (wallet v1) | Needs P0-4 for the credit types. P1-22's Wallet menu goes through D (`Sidebar.jsx`); P1-23 goes with A's correction dialog (P1-13) |
| C: vacancy and designation | P0-12, P0-13, then P1-7, P1-8, P1-6, then P1-17 (step 2d, the minimum wage screen), then P1-19 (step 2e) | Needs P0-1 for the publish and save errors. Ship P1-17 soon: the V87 deploy of 27 Dec 2026 broke the current minimum wage screen. V89 is on Azure dev (27 Dec 2026, revision 0000089), so P1-19 can be released; D adds its type move on Pay Structures |
| D: Payroll Setup, navigation and cleanup | P0-14, the Sidebar changes of section 7, P1-5 (with step 2d's impact box), then P1-18 (step 2d), then the type move of P1-19 on Pay Structures (step 2e), then P2-1 to P2-5 | Owns `Sidebar.jsx`, so the menu edits don't conflict. Needs P0-1 for the 422 lists, and P0-4 for the change-notice codes |

**Release order:** ship all P0 items together, with the deploy or after it. The minimum Approvals queue of P0-2
belongs in that release. The P1 items can ship one by one.

---

## 11. What was checked, and doubts

### 11.1 What was checked

- **Every file and line in this list** was re-read in a read-only clone of `dev-test` at `8a28662`. Nothing was run
  from the clone.
- **Endpoints, fields, permissions and error texts** come from the backend code at `31e4a19` (the controllers, DTOs
  and services named above). They were cross-checked with the new OpenAPI. For example, the deductions list param
  `types` became `deductionTypeIds`. On 24 Dec they were re-checked against the code with V80, the real responses of
  an upgraded copy of local data, and the setup mockup v3.4.
- **Step 1h-4 (V81)**, in section 1.3 and the items it names, was checked against the backend code on 24 Dec 2026
  (read, not run): the Billing day setting, the preview `warnings`, `SYSTEM_APPROVED`, the hourly forgotten
  check-outs, the silent leave approval and the sweep.
- **Step 1i (V82)**, in section 1.4 and the items it names (P0-4, P1-9, P1-11, P1-12), was checked against the
  backend code on 24 Dec 2026 (read, not run). Its atw-admin places reuse the lines already found at `8a28662`; no
  clone was re-read for step 1i, so search for the quoted code (`PENDING_WALLET_CREDIT`, `creditsAdvanced`).
- **Step 2a-2 (V84)**, in section 1.5 and the items it names (P0-2, P0-4, P1-1 to P1-4, P1-9, P1-12 to P1-15), was
  checked against the backend code on 25 Dec 2026 (read, not run). Its atw-admin places reuse the lines already found
  at `8a28662`; no clone was re-read for step 2a-2, so search for the quoted code (`APPROVAL_SUBJECTS`,
  `LIVE_CREDIT_TYPES`, `ANOMALY_TYPE_META`).
- **Step 2a-3 (V85)**, in section 1.6 and the items it names (P0-4, P1-5, P1-9, P1-14 to P1-16), was checked against
  the backend code on 26 Dec 2026 (read, not run). No clone was re-read for it, and its new view has no mockup yet;
  the labels it suggests are recommendations.
- **Step 2b (V86)**, in section 1.7 and the items it names (P0-4, P1-5, P1-9, P1-12), was checked against the backend
  code on 26 Dec 2026 (read, not run): the controllers' and DTOs' texts, the report service and the settings preview.
  No clone was re-read for it, and no mockup shows it yet; its labels are the UI guide's recommendations.
- **Step 2d (V87, V88)**, in section 1.8 and the items it names (P0-4, P1-5, P1-17, P1-18), was checked against the
  backend code on 26 Dec 2026 (read, not run): the minimum wage controller, DTOs and service, the change-notice
  controller, DTOs, services and email texts, and the impact and money estimators. No clone was re-read for it: the
  minimum wage pages of atw-admin were never analysed, so P1-17 names no file. No mockup shows it yet; its labels are
  recommendations. It was re-checked the same day after the step 2d review fixes (read, not run): the detail's
  `company.view`, the change-notice switch, the reminders' closing summaries, the email's reason and withdrawn
  wording, the same-amount later-rate warning and the money estimators.
- **Step 2e (V89)**, in section 1.9 and the items it names (P0-4, P1-5, P1-8, P1-18, P1-19), was checked against the
  backend code on 27 Dec 2026 (read, not run): the new controller, its request and answer records, the planner's,
  writer's and query service's texts, the pay terms view, the Activate message, the change-notice texts and the
  controller test's JSON field lists. No clone was re-read for it. The setup mockup, updated the same day to v3.5, shows
  the tools with a blue "New in step 2e" badge (its differences: section 1.9); the labels this list suggests are
  recommendations.
- **Wallet v1 (V99, V100)**, in section 1.12 and P1-22 and P1-23, was checked against the backend code on 30 Dec 2026
  (read, not run): the three wallet controllers, their DTOs, the withdrawal, balance, settings and below-zero
  services, `WalletException`, V99 and V100, and the attendance correction preview's new field. No clone of atw-admin
  was read for it and there is no mockup, so it names no existing file except `Sidebar.jsx`; its routes and labels
  are recommendations.

### 11.2 Doubts

- **Line numbers** are from `8a28662`. If `dev-test` has moved, they shift.
- **Removed endpoints.** Their exact status was inferred from the error handlers, not observed on a running server:
  - most removed paths should answer 404 `NOT_FOUND` "No such endpoint";
  - `GET /admin/vacancies/type-field-config` should match `GET /admin/vacancies/{id}` and answer 400
    "Invalid value for parameter 'id'".
- **The companion documents** were written in parallel. The UI guide's section names were checked against its draft;
  `docs/frontend-api-changes.md` was not final when this list was written. The screen ids and the labels quoted from
  `docs/payroll-operations-mockup.html` were re-checked against its final v1.0 (all ten screens) on 24 Dec, and
  against v1.1 (step 1i: credits, month close and reports) the same day. v1.2 (step 2a-2, 25 Dec) adds the
  correction screens that P1-13 and P1-14 point to; the labels of this list were not re-checked against it.
- **Labels** (subjects, statuses, "What to do" texts, toast texts) are recommendations. The codes are the API's.
- **Decided 23-24 Dec:** Festival Pay stays hidden on the vacancy form (P1-7); the admin payslip shows `companyStatutory` in a separate "for information" block, as the setup mockup v3.4 does.
- **The legacy Laravel salary code** was checked for money maths with grep, not reviewed line by line.
