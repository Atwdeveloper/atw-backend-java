# Frontend API changes: Azure dev before the deploy (V66) to the payroll redesign deploy (V80, then V81 to V89)

This is the API change guide for the atw-admin (Next.js) team. It lists every admin API change between what Azure dev ran before the payroll redesign deploy (V66) and the redesign itself. Azure dev runs the redesign (V80) since the deploy of 24 Dec 2026, and step 1h-4, the background jobs (V81), since the same day. Step 1i, Salary money Pending and Released (V82), runs there since 25 Dec 2026. Step 2a-1, the payroll correction engine (V83), adds no endpoint or field. Step 2a-2, attendance corrections (V84), runs there since 25 Dec 2026 too. Step 2a-3, late-notice arrears (V85), runs there since 26 Dec 2026. Step 2b, the Fixed-mode month-end adjustment (V86), is built and tested 26 Dec 2026, on Azure dev since 26 Dec 2026, revision 0000085. Step 2d, impact previews, change notices and the minimum-wage date rules (V87, V88), is built and tested 26 Dec 2026, on Azure dev since 27 Dec 2026, revision 0000087. Step 2e, moving running vacancies to a newer Pay Structure version and breaking a vacancy's lock (V89), is on Azure dev since 27 Dec 2026, revision 0000089. For each change it says what the frontend must change, remove or add.

- Written on 23 Dec 2026 from the backend code on `feature-rahul` (HEAD 31e4a19).
- Updated on 24 Dec 2026 for step 1h-4, the background jobs (V81). What it changes for the frontend is in §1.7.
- Updated on 24 Dec 2026 for step 1i, Salary money Pending and Released (V82). What it changes for the frontend is in §1.8: **it breaks the credits screen and the month close screen**, so release those changes as soon as you can (V82 runs on Azure dev since 25 Dec 2026).
- Updated on 25 Dec 2026 for step 2a-2, attendance corrections (V84, on top of step 2a-1's V83). What it changes for the frontend is in §1.9: **a credited day can now be corrected through a correction request**, with 4 new endpoints, new fields on the approvals queue, the credit detail and the pay slip, and new codes. V84 runs on Azure dev since 25 Dec 2026, ahead of the atw-admin changes: ship them soon.
- Updated on 26 Dec 2026 for step 2a-3, late-notice arrears (V85). What it changes for the frontend is in §1.10: **a late government notice's arrears are posted as correction credits**, with 1 new endpoint (the late-notices list), a `source` filter on the corrections list, and new fields and codes. V85 runs on Azure dev since 26 Dec 2026; the late-notices view has no mockup yet.
- Updated on 26 Dec 2026 for step 2b, the Fixed-mode month-end adjustment (V86). What it changes for the frontend is in §1.11: **in Fixed Month days mode each Salary month gets a signed month-end adjustment credit**, with no new endpoint, one more credit type (`MONTH_END_ADJUSTMENT`), a `monthEndAdjustment` block on the credit detail, `lineKind` and `workMonth` on the pay slip's and salary sheet's earning rows, and a new Month days preview note. Built and tested 26 Dec 2026 (V86), on Azure dev since 26 Dec 2026, revision 0000085.
- Updated on 26 Dec 2026 for step 2d, impact previews, change notices and the minimum-wage date rules (V87, V88). What it changes for the frontend is in §1.12: **the statutory and Payroll Settings previews say who a change touches, saving a change emails the owners of the affected companies, and a minimum wage takes future dates only (a date already started is a Super Admin's late government notice)**, with 3 new endpoints (the minimum-wage preview, and the change-notices list and detail), an `impact` block on the two previews, new fields on the minimum wage rates, and new 422s on the minimum wage create and status calls. Built and tested 26 Dec 2026 (V87, V88), on Azure dev since 27 Dec 2026, revision 0000087.
- Updated on 27 Dec 2026 for step 2e, moving running vacancies to a newer Pay Structure version and breaking a lock (V89). What it changes for the frontend is in §1.13: **a Super Admin can change the locked pay terms of running vacancies from a future date**, by moving one vacancy, or every running vacancy of a type, to a newer ACTIVE Pay Structure version, or by breaking the lock on 1 to 20 company values of one vacancy, and can cancel such a change before its date. It adds 6 Super Admin-only endpoints (the move preview and save, the lock break preview and save, one saved change and its cancel), new fields on the vacancy pay terms (A-10), a new sentence in the Activate message (A-40) and the change notice `sourceKind` `VACANCY_PAY_CHANGE`. It breaks no current screen. On Azure dev since 27 Dec 2026 (V89, revision 0000089).
- Updated on 29 Dec 2026 for the deduction fix (V96). What it changes for the frontend is in §1.14: **a deduction now belongs to one vacancy assignment and has dates**, so the create and bulk bodies change (`vacancyApplicationId` required, `companyId`/`workerId` gone), `appliedAt` is renamed `fullyRecoveredAt`, and it adds 2 endpoints (preview and stop) and a derived `status`. **It breaks the current deduction create and bulk calls.** Built and tested 29 Dec 2026, on Azure dev since 29 Dec 2026, revision 0000093: ship the §1.14 changes now.
- Updated on 29 Dec 2026 for step 2f, company festivals (V97). What it changes for the frontend is in §1.15: **each company gets a festival calendar** (5 new endpoints, 2 new permission codes, a new Festivals screen), `FESTIVAL_WORK` credits are produced, one anomaly type and one change-notice source are new, and **Festival Pay leaves the vacancy form** (the pay options mark it not editable; a `payValues` entry for it is refused). Built and tested 29 Dec 2026, on Azure dev since 30 Dec 2026, revision 0000094.
- Updated on 30 Dec 2026 for wallet v1, the worker wallet (V99, V100). What it changes for the frontend is in §1.17: **18 new endpoints under `/api/v1/admin/wallet`** (a worker's wallet and Earnings, withdrawals an admin asks for and finance pays by hand, the wallet settings, and the workers-below-zero list), 3 new permission codes, and on the attendance correction previews a new `balanceImpact` field and a new 422 `CORRECTION_MAKES_BALANCE_NEGATIVE` on approve. **Nothing breaks.** On Azure dev since 30 Dec 2026.
- Updated on 30 Dec 2026 for steps 2g and 2h (V101). What they change for the frontend is in §1.18: **a minimum-wage report and two credit-list filters (2g), and cancelling or shortening a published vacancy for the company with its Cancellation Compensation (2h)**: 7 new endpoints, no new permission code, nothing removed or renamed.
- Updated on 30 Dec 2026 for step 2c, month-end rounding (V98). What it changes for the frontend is in §1.16: **every report rounds each worker's month once, by rule P**, with a Round off line, a `figuresStatus` on every row, `companies[]` on the pay slip and a `ROUNDING` credit per worker at "Close fully"; no new endpoint; on Azure dev since 30 Dec 2026, revision 0000096.
- The code is the final authority. Every JSON shape here comes from the Java records, not from Swagger.
- JSON examples are trimmed and use made-up ids, names and amounts. Show the labels and amounts the server sends; don't copy them from the examples.

Start at [FRONTEND_HANDOVER.md](../FRONTEND_HANDOVER.md). The companion docs are:

| Doc | What it gives you |
|---|---|
| [docs/frontend-atw-admin-changes.md](frontend-atw-admin-changes.md) | The file-by-file change list for atw-admin (branch dev-test) |
| [docs/payroll-ui-guide.md](payroll-ui-guide.md) | Screens, routes, API bindings, states, errors, permissions and the design kit |
| [docs/payroll-redesign-mockup.html](payroll-redesign-mockup.html) | Clickable mockup: Payroll Setup, the vacancy form's pay part, vacancy pay terms and the payslip |
| [docs/payroll-operations-mockup.html](payroll-operations-mockup.html) | Clickable mockup (v1.2): approvals queue, attendance day, daily report, monthly register, manual entry, credits, payroll corrections, Retry now, month close, reports, designation pay settings |
| [postman/ATW-Payroll.postman_collection.json](../postman/ATW-Payroll.postman_collection.json) | Payroll requests, with the "Payroll Setup" folder (Pay Structures, Statutory) |
| [postman/ATW-Masterdata.postman_collection.json](../postman/ATW-Masterdata.postman_collection.json) | Designations and the other masterdata requests |
| [postman/ATW-Azure-Dev.postman_environment.json](../postman/ATW-Azure-Dev.postman_environment.json) | The Azure dev environment for Postman |
| [docs/wallet-api.md](wallet-api.md) and [docs/wallet-ui-guide.md](wallet-ui-guide.md) | Wallet v1: the API contract and the screens (§1.17) |
| [postman/ATW-Wallet.postman_collection.json](../postman/ATW-Wallet.postman_collection.json) | The 18 wallet requests (§1.17) |

## Contents

1. How to read this
2. Breaks at the deploy
3. Attendance and approvals
4. Vacancy form, type rules, pay options, cost preview and pay terms
5. Masterdata designations: gross pay cap and statutory switches
6. Payroll Setup: Statutory, Pay Structures, Deduction Types, Payroll Settings
7. Payroll credits, Retry now, anomalies, reports and month close
8. Deductions
9. Errors
10. Permissions
11. Behaviours the UI must reflect
12. Data after the deploy
13. Final table: old endpoint to new endpoint

---

## 1. How to read this

### 1.1 From, to and when

| | Backend branch | Database |
|---|---|---|
| From: Azure dev before the deploy | `develop` | Flyway V66 |
| To: the payroll redesign deploy of 24 Dec 2026 | `feature-rahul` | Flyway V80 |
| Then, the same day: step 1h-4, the background jobs (§1.7) | `feature-rahul` | Flyway V81 |
| Then: step 1i, Salary money Pending and Released (§1.8) | `feature-rahul` | Flyway V82 |
| Then: step 2a-1, the payroll correction engine (no new endpoint or field) | `feature-rahul` | Flyway V83 |
| Then: step 2a-2, attendance corrections (§1.9) | `feature-rahul` | Flyway V84 |
| Then: step 2a-3, late-notice arrears (§1.10) | `feature-rahul` | Flyway V85 |
| Then: step 2b, the Fixed-mode month-end adjustment (§1.11; built, on Azure dev since 26 Dec 2026, revision 0000085) | `feature-rahul` | Flyway V86 |
| Then: step 2d, impact previews, change notices and the minimum-wage date rules (§1.12; built, on Azure dev since 27 Dec 2026, revision 0000087) | `feature-rahul` | Flyway V87, V88 |
| Then: step 2e, moving running vacancies to a newer Pay Structure version and breaking a lock (§1.13; on Azure dev since 27 Dec 2026, revision 0000089) | `feature-rahul` | Flyway V89, V90 |
| Then: the deduction fix (§1.14; on Azure dev since 29 Dec 2026, revision 0000093). The partner module (V91 to V95) came in between from `develop` | `feature-rahul` | Flyway V96 |
| Then: step 2f, company festivals and Festival Pay (§1.15; on Azure dev since 30 Dec 2026, revision 0000094) | `feature-rahul` | Flyway V97 |
| Then: step 2c, month-end rounding (§1.16; on Azure dev since 30 Dec 2026, revision 0000096) | `feature-rahul` | Flyway V98 |
| Then: wallet v1, the worker wallet (§1.17; on Azure dev since 30 Dec 2026) | `feature-rahul` | Flyway V99, V100 |
| Then: steps 2g and 2h, the minimum-wage report and Cancellation Compensation (§1.18; built and tested 30 Dec 2026) | `feature-rahul` | Flyway V101 |

- **Since the deploy of 24 Dec 2026, Azure dev serves the new API**, and its Swagger shows the new API. Step 1h-4 (V81) has run there since the same day; it adds no endpoint. Step 1i (V82) runs there since 25 Dec 2026: it changes the credit statuses and the month close API, and adds 2 endpoints (§1.8). Step 2a-1 (V83) adds no endpoint and no field: its two new anomaly types (§7.3) are raised only by corrections, which step 2a-2 makes possible. Step 2a-2 (V84) runs there since 25 Dec 2026: it adds 4 endpoints and changes the approvals queue, the credit detail, the reports and the anomalies (§1.9). Step 2a-3 (V85) runs there since 26 Dec 2026: it adds 1 endpoint and changes the corrections list, the credit detail, the anomalies and the statutory warnings (§1.10). Step 2b (V86) is built and tested 26 Dec 2026, on Azure dev since 26 Dec 2026, revision 0000085: it adds no endpoint and changes the credits list filter, the credit detail, the pay slip, the salary sheet, the earning calendar and the Month days preview (§1.11). Step 2d (V87, V88) is built and tested 26 Dec 2026, on Azure dev since 27 Dec 2026, revision 0000087: it adds 3 endpoints, the `impact` block of the statutory and Payroll Settings previews and new fields on the minimum wage rates, and its minimum-wage date and status rules refuse calls the current minimum wage screen can make (§1.12). Step 2e (V89) is on Azure dev since 27 Dec 2026, revision 0000089: it adds 6 Super Admin-only endpoints and new fields on the vacancy pay terms, adds a sentence to the Activate message and a fourth change notice `sourceKind` (§1.13).
- Build and test your changes against Azure dev, with this doc, the mockups and the Postman collections.
- Release them as soon as they are ready. The old and new APIs can't run side by side, so until then the current atw-admin hits the breaks in §2.
- Azure dev host: `https://ca-atw-be-dev-si-01.mangocliff-a44a4caf.southindia.azurecontainerapps.io`.
  - Swagger UI: `/swagger-ui/index.html`.
  - OpenAPI spec: `/v3/api-docs`.

### 1.2 Counts

The admin API grows from 248 to 266 endpoints:

| Removed | Added | Changed | Unchanged |
|---|---|---|---|
| 28 | 46 | 46 | 174 |

| Module (section) | Removed | Changed | Added |
|---|---|---|---|
| Attendance and approvals (§3) | 2 | 11 | 6 |
| Vacancy (§4) | 2 | 6 | 4 |
| Designations, skill categories, worker filters (§5) | 1 | 15 | 4 |
| Payroll Setup (§6) | 23 | 0 | 32 |
| Credits, Retry now, anomalies, reports (§7) | 0 | 9 | 0 |
| Deductions (§8) | 0 | 5 | 0 |
| **Total** | **28** | **46** | **46** |

Step 1i (V82) adds 2 more endpoints, so the admin API has 268: the month overview and "Release all" (§1.8, §7.5).

Step 2a-2 (V84) adds 4 more, so the admin API has 272: the correction preview, the correction submit, the checker's correction preview (§3.4) and the corrections list (§7.2); see §1.9. Step 2a-1 (V83) adds none.

Step 2a-3 (V85) adds 1 more, so the admin API has 273: the late-notices list (§7.2); see §1.10.

Step 2b (V86) adds none, so the admin API stays at 273; see §1.11.

Step 2d (V87, V88) adds 3 more, so the admin API has 276: the minimum-wage preview, and the change-notices list and detail; see §1.12.

Step 2e (V89) adds 6 more, so the admin API has 282: the move preview and save, the lock break preview and save, one saved change and its cancel, all Super Admin only; see §1.13. On Azure dev since 27 Dec 2026, revision 0000089.

The deduction fix (V96) adds 2 more (preview and stop; see §1.14); on Azure dev since 29 Dec 2026, revision 0000093. Step 2f (V97) adds 5 more (the festivals list, one festival, add, change and delete; see §1.15); on Azure dev since 30 Dec 2026, revision 0000094.

Step 2c (V98) adds none (§1.16). Wallet v1 (V99, V100) adds 18 more, all under `/api/v1/admin/wallet` (§1.17); on Azure dev since 30 Dec 2026. Steps 2g and 2h (V101) add 7 more: the minimum-wage report, the cancel/shorten preview and confirm, and the Cancellation Compensation list, detail, what-each-company-owes and void (§1.18).

- **Uniform is not a change.** An earlier API diff listed 6 uniform order endpoints as changed. The branch now contains develop's uniform change (PR #37, merged into `feature-rahul` in 31e4a19). So `UniformOrderResponse` keeps `workerMobileNumber`, `workerEmail`, `workerCurrentAddress` and `workerPermanentAddress`. Uniform needs no frontend work.
- Some unchanged paths now behave differently. Each module lists them under "Same path, new behaviour".
- **Ids:** R-n is a removed endpoint, C-n a changed one and A-n an added one. They match the analysis the other handover docs use. C-47 to C-52 were the uniform endpoints and are retired.

### 1.3 What "breaks at the deploy" means

The deploy of 24 Dec 2026 switched Azure dev from the old API to the new one in a single step. It also ran migrations V66.1 and V67 to V80 on Azure's data. From that moment, the current atw-admin (dev-test, analysed at commit 8a28662) will:
- get **404** on every removed endpoint;
- get **400 or 422** wherever a request still sends a removed enum value or sort key, leaves out a new required field (such as `deductionTypeId`), or breaks a new rule (such as a trial in the wrong unit);
- show **"N/A" or blanks** wherever it reads a removed response field;
- **silently lose data** wherever it sends a field the server now ignores.

§2 is the short list. The fixes are in the module sections.

### 1.4 Conventions that matter for the new endpoints

- **The envelope is unchanged.**
  - Success: `{"success": true, "data": ...}`.
  - Error: `{"success": false, "error": {"code", "message", "fieldErrors": [{"field", "message"}], "timestamp", "traceId"}}`.
- **Null fields are left out of every response** (`spring.jackson.default-property-inclusion=non_null`).
  - Many new fields are optional: `current`, `inForce`, `draft`, `overtime`, `requestedBy`, and others. Treat a missing field as null.
  - A `fieldErrors` entry that is not tied to one field has no `field` key.
- **Paths** all start with `/api/v1`. This doc leaves the prefix out.
- **Pages** come back as `PageResponse`: `{content, page, size, totalElements, totalPages, first, last}`.
  - Query parameters: `page` (counted from 0), `size` (default 100, at most 500), and `sort=field,asc` or `sort=field,desc`.
  - An unknown sort key gives 400 "Cannot sort by 'x'. Allowed fields: ...".
  - Exception: a few lists check no sort keys yet: the daily attendance report (C-10), a vacancy's applications, leave applications, refill signals, the company, vacancy and worker status histories, and worker notes. Sort them only by `createdAt` (the daily report also by `checkInAt`): another key, such as `workerName`, can give 500 INTERNAL_ERROR. The histories and notes always come newest first; the other four have no default order, so send a `sort`.
- **Dates and times:**
  - Dates are `yyyy-MM-dd` and months are `yyyy-MM`.
  - Times are ISO-8601 instants in UTC, for example `2026-12-22T13:05:00Z`.
  - Show every date and time in IST. The server works out "today" in IST.
- **Money:**
  - Amounts are JSON numbers. Payroll credit amounts have 6 decimals.
  - Show amounts as sent, formatted for display only: 2 decimals, Indian grouping, ₹. Hourly quotes and Try it show 3 decimals ([docs/payroll-ui-guide.md](payroll-ui-guide.md)).
  - Never add up rows or compute money in the browser. Every total comes from the API.
- **Unknown request fields are ignored, not refused.** A form that still sends a removed field gets no error, and the value is simply lost. Remove old fields on purpose. (This follows from the app's JSON settings; it was not run against Azure.)

### 1.5 Swagger caveats

Since the deploy, Swagger on Azure dev shows the new API. Three long-standing caveats still apply:
1. Responses are wrapped in the envelope above, even where Swagger shows a bare DTO.
2. A `pageable` object on a list endpoint really means the `page`, `size` and `sort` query parameters.
3. Multipart form fields are shown as query parameters. This affects attendance check-in and check-out, and face enrolment. Send them as `multipart/form-data` fields.

### 1.6 Not in this deploy

These don't exist yet. Build none of them: no button, menu item or placeholder (decided 24 Dec). The mockups mark them "Coming later".
- **The wallet's later parts:** the worker's own wallet in a worker app, automatic bank payouts, SMS, a bulk bank file, and withdrawal limits and holds. Wallet v1 itself is built (§1.17).
- **The company and worker portals.** Until they exist, admins decide every approval. The one exception is the billing-day run, where the system approves what is still pending from earlier months (§1.7), except correction requests (§1.9).

Payroll corrections (`CORRECTION` credits) left this list with step 2a-2: they are built (§1.9). Arrears for a late statutory notice left it with step 2a-3, which runs on Azure dev since 26 Dec 2026 (V85, §1.10). The Fixed-mode month-end adjustment, which the mockups still mark "Coming later (Phase 2)", is built in step 2b: built and tested 26 Dec 2026 (V86), on Azure dev since 26 Dec 2026, revision 0000085 (§1.11). Statutory impact counts and notices to companies, which the setup mockup still marks "Coming later (Phase 2)", left it with step 2d: built and tested 26 Dec 2026 (V87, V88), on Azure dev since 27 Dec 2026, revision 0000087 (§1.12). Moving a running vacancy to a newer Pay Structure version and breaking its lock, which the setup mockup v3.5 shows with a blue "New in step 2e" badge, left it with step 2e: built and tested 27 Dec 2026 (V89), on Azure dev since 27 Dec 2026, revision 0000089 (§1.13). The festival calendar and `FESTIVAL_WORK` credits left it with step 2f: built and tested 29 Dec 2026 (V97), on Azure dev since 30 Dec 2026, revision 0000094 (§1.15). Payslip rounding lines left it with step 2c: built and tested 30 Dec 2026 (V98), on Azure dev since 30 Dec 2026, revision 0000096 (§1.16). The worker wallet left it with wallet v1 (V99, V100; on Azure dev since 30 Dec 2026): Released pay can now be withdrawn, through a withdrawal an admin asks for and finance pays by hand (§1.17).

Backend follow-ups were proposed but not built. Use these workarounds now:

| Gap | Workaround |
|---|---|
| The approvals queue item has no `credited` flag and no "face-verified check-out" flag | Let the server refuse. Show the 422 `DAY_CREDITED` text or the reject refusal text (§3.4). |
| The credits list has worker and company ids, not names | Resolve the ids once per page in one batch, never per row |
| The attendance report row has no `vacancyType` | Read it from the assignment or the vacancy |
| Reading the grace range on the attendance settings screen needs `payroll.setup_view` | Only a Super Admin can save the settings, and a Super Admin passes every check. Show the range to others only when they hold `payroll.setup_view`. |

### 1.7 24 Dec 2026: step 1h-4 (background jobs)

Step 1h-4 (Flyway V81) adds three background jobs. They run on the server, on India time. However many server copies Azure runs, one copy runs each job.
- **Every hour, at 5 past:** forgotten check-outs (item 4 below).
- **Every night, at 01:00:** unanswered leave (item 5), the billing-day approvals (item 3), then the payroll walk that Retry now runs (item 6). The timers from 02:00 to 06:00 only re-run a night that failed or found no server running.
- **Every 15 minutes:** background work that failed (crediting a day, sending an email) runs again: first after 15 minutes, then less often, up to 8 tries (about 16 hours). Before, it was retried only when the server restarted.

No endpoint was added, removed or renamed, and no request body changed. The responses only gain things:

1. **Payroll Settings: a new key, `BILLING_DAY`.** There are 27 keys now, not 26 (§6.5).
   - Group BILLING ("Billing"), label "Billing day", type NUMBER, unit "of the month", a whole number from 2 to 28 (step 1i narrows it to 2 to 7, §1.8). A change can start on any future date, not only on the 1st (`changesOnlyFromFirstOfMonth` is false).
   - Seeded 5 from 01-Jan-2026, with the reason "Starting value (plan §18 AJ-20)". It shows as "5 of the month". The spec says the 3rd; the plan chose the 5th as the default, and a Super Admin can change it.
   - Its `usedFor`: "On this day of each month (at 01:00) the system approves the attendance requests still pending from earlier months". Step 1i extends it (§1.8).
   - A Settings screen built from the A-42 metadata, as §6.5 asks, shows it with no code change.
2. **Settings preview: `warnings[]`.** The A-45 preview response adds `warnings` (a list of texts, always present, usually empty). The A-44 save already returned `warnings[]`; it now carries the same new warning. §6.5 (A-45) says when it appears and gives an example text.
   - Show the warnings as yellow notices on the preview step and on the saved-change toast or banner. They never block: never disable Save for them.
3. **Attendance decisions can now be `SYSTEM_APPROVED`: the billing-day approvals.** The value and the System actor were already in the API (§3.1), but nothing wrote them until now.
   - Once a month, at 01:00 on the Billing day (5 as seeded), the system approves every decision still PENDING on a day before the 1st of the current month. This covers all seven subjects. No admin and no maker-checker is involved. *(Since step 2a-2 there are eight subjects, and the new one, CORRECTION, is never approved on billing day: a correction request always waits for an admin, §1.9.)*
   - The decision gets `status` SYSTEM_APPROVED, `decidedBy` `{"name": "System", "userType": "SYSTEM"}` (no `id` key: detect it with `decidedBy.userType === "SYSTEM"`) and `decidedAt`. Overtime is approved for the full `requestedMinutes` (`approvedMinutes` = `requestedMinutes`), units for the units recorded (`approvedUnits` = `requestedUnits`), and a forgotten check-out at its pre-filled time. The day is then credited, as after an admin's approval.
   - It is final, like APPROVED. Deciding it again gives 422 "This request is no longer waiting for a decision (it is SYSTEM_APPROVED)."
   - Example, with Billing day 5: at 01:00 on 5 Jan 2027, everything still pending from 31 Dec 2026 or earlier is approved. A request about 3 Jan waits for 5 Feb.
   - A missed night is caught up the next night. A request about an earlier month that is entered after that month's run waits for the next Billing day. A request that can't be approved any more (for example, a request other than overtime or week-off work on a day already credited, §11.2) is skipped and stays PENDING. If a request fails unexpectedly, the month isn't marked done: the next night approves the ones still pending, until none fails; if they keep failing all month, the next month's Billing day picks them up again. A skipped request is not a failure.
   - Show it as a "System-approved" badge with the title "Approved by the system (billing day)" (label and colour: [docs/payroll-ui-guide.md](payroll-ui-guide.md) §2.6).
4. **Forgotten check-outs are flagged on their own.** Within about an hour after a running assignment's check-out closes (§11.6), the day shows the check-out pre-filled at the shift end (`checkOutPrefilled: true`) and a PENDING FORGOTTEN_CHECKOUT decision with no `requestedBy`. Before, such a day waited for the worker's next check-in or for the assignment to end; both still flag it too. Example: a 09:00 to 18:00 shift with the 4-hour cut-off closes at 22:00, and the 22:05 run flags it. A check-out for that day still gets 422 `CHECK_OUT_CLOSED` while its FORGOTTEN_CHECKOUT decision is pending (§3.3).
5. **Leave: no answer means approved.** A leave application still PENDING becomes `SILENTLY_APPROVED` at 01:00 on the day after its leave date (the spec's "no response = approved leave"). So an admin can still decide it during the leave day itself.
   - The status already existed in `GET /admin/leave-applications`; nothing wrote it until now. It has no `decidedBy` and no `decidedAt`. It uses Earned Leave exactly as an approval does (`elApplied`).
   - For an admin's or a silent approval alike, 1 Earned Leave day is drawn (`elApplied: true`) only on a Salary assignment, and only when the leave date is one of the assignment's working days (so not before day 1, after the vacancy's end date or after the assignment ended, not a week-off, which Salary pays as a day off anyway, nor on an application never accepted or a day-1 no-show), the worker didn't come to work that day (the day isn't PRESENT), and at least one whole EL day is left at that company (a part-day balance such as 0.5 draws nothing). Otherwise the leave is still approved and excused, but unpaid (`elApplied: false`); these three conditions are not in the spec and await the owner's confirmation.
   - Deciding it afterwards (`POST /admin/leave-applications/{id}/decide`) gives 422 "This leave application has already been resolved (current status: SILENTLY_APPROVED)."
   - Pay never waited for it: the close-out already treats a pending leave like an approved one.
6. **Retry now is optional.** `POST /admin/payroll/credits/sweep` (C-33) keeps its path, permission, request and response. The nightly job runs the same walk at 01:00, so nobody has to press it every day. Keep the "Retry now" button as an optional action for an admin who wants the credits sooner, for example right after fixing a missing setting (§7.1).

Step 1i (§1.8) adds one more step to the nightly job: from billing day, it releases last month's Salary pay for every company that hasn't released it. *(Step 2a-2 adds a fifth step, "Month net", §1.9, and step 2a-3 a sixth and last, "Arrears", §1.10.)* The jobs never fully close a month: that stays manual (§7.5). Where a mockup still marks one of the items above "Coming later (1h-4)", it is built now. On Azure dev, the first nightly run after the step 1h-4 deploy approves the attendance requests still pending from November 2026 or earlier, and silently approves the pending leave dated up to the day before (§12).

### 1.8 Step 1i (V82): Salary money Pending and Released

Step 1i (Flyway V82) makes a credit's `status` its **money state**, and rebuilds month close around "Release last month". It runs on Azure dev since 25 Dec 2026.

**It broke two screens of the deployed atw-admin:** the credits list and detail (old status values, `payrollMonthCloseId`) and month close (the 404 it expects, `creditsAdvanced`). They stay broken until the frontend changes below are released: release them as soon as you can.

**The rule** (spec §9.1 step 5; plan §18 AJ-19 to AJ-22):
- Daily, Hourly and Piece Rate pay is **Released** the moment it is credited (release kind `AT_ONCE`).
- Salary pay waits as **Pending** until its payroll month is released (release kind `MONTH_RELEASE`). An admin releases a month with "Release last month", from the 1st of the next month. If nobody does, the nightly job releases it on billing day (the `BILLING_DAY` setting, 5 as seeded). A Salary day credited later in a released month starts Released.
- When a Salary worker leaves (the assignment ends, or the vacancy's end date passes), that assignment's Pending pay is released at once (release kind `EXIT`).
- An unpaid trial's pay stays **Held** until the worker passes the trial (it then follows the rules above) or the assignment finishes without a pass (**Forfeited**).
- **"Released" moves no money yet.** It means officially credited: the wallet, when it is built, pays out Released credits. *(Since wallet v1, §1.17: Released pay is what the worker can withdraw; an admin asks for a withdrawal and finance pays it by hand.)*

**Before and after:**

| What | Before (V81) | After (V82) |
|---|---|---|
| Credit `status` (C-34, C-35, payslip `lineItems[]`, earning calendar) | HELD, OPEN, EARNINGS_CLOSED, PENDING_WALLET_CREDIT, FORFEITED: the month's stage, copied onto each credit | HELD, PENDING, RELEASED, FORFEITED: the money state. Labels: Held (trial), Pending, Released, Forfeited |
| C-34 `statuses` filter | The old values | The new values. An old value gives 400 "Invalid value for parameter 'statuses'" |
| Credit row fields | `payrollMonthCloseId` | `payrollMonthCloseId` is removed. New: `vacancyType` (SALARY, DAILY, HOURLY, PIECE_RATE), and on a RELEASED credit only, `releaseKind` (AT_ONCE, MONTH_RELEASE, EXIT) and `releasedAt` |
| `GET /admin/payroll/month-close/{companyId}/{yearMonth}`, month never closed | 404 "No month-close record yet for this company and month - nothing has been closed." | **200**: an OPEN month view without `id`. 404 "Company not found" for an unknown or deleted company |
| The month view (all month close answers) | `{id, companyId, yearMonth, state, earningsClosedAt, fullyClosedAt, trrn, challanNumber, challanFiledAt, creditsAdvanced}` | `{id, companyId, yearMonth, state, earningsClosedAt, earningsClosedBy, fullyClosedAt, fullyClosedBy, trrn, challanNumber, challanFiledAt, pendingNet, releasedNet, pendingCredits, changed, creditsReleased}`. **`creditsAdvanced` is renamed `creditsReleased`** |
| `POST .../close-earnings` | "Close earnings": needed OPEN and moved the month's credits on; a repeat answered 500 | **"Release last month"**: the month becomes EARNINGS_CLOSED and its PENDING credits RELEASED. A repeat answers 200 with `changed: false` |
| `POST .../close-fully` | Needed EARNINGS_CLOSED and moved the credits on again; the wrong state answered 500 | Touches no credit (`creditsReleased: 0`). Already fully closed: 200 with `changed: false`. Before the month's billing day, or not released yet: **422** |
| A list of companies for a month | None: one read per company | **New:** `GET /admin/payroll/month-close?yearMonth=` (the month overview) |
| Release for every company | None | **New:** `POST /admin/payroll/month-close/all-companies/{yearMonth}/close-earnings` ("Release all") |
| Payslip (C-40) | `totalNet` | Adds `totalPendingNet` and `totalReleasedNet` |
| Salary sheet row (C-41) | `totalNet` | Adds `pendingNet` and `releasedNet` |
| Payable credits (payslip, salary sheet, ECR/ESIC) | OPEN, EARNINGS_CLOSED, PENDING_WALLET_CREDIT | PENDING and RELEASED. The same credits count: HELD and FORFEITED stay out |
| `BILLING_DAY` | A whole number from 2 to 28 | A whole number from **2 to 7**. A save outside it gives 422 "Billing day must be between 2 and 7 of the month." |
| `BILLING_DAY` `usedFor` | "On this day of each month (at 01:00) the system approves the attendance requests still pending from earlier months" | "On this day of each month (at 01:00) the system approves the attendance requests still pending from earlier months and releases last month's Salary pay if nobody did. A month can be fully closed from its billing day." |
| The nightly job (01:00) | Never closed or released a month | Adds a "Salary release" step after the payroll walk: once billing day has come, it releases last month for every company that hasn't released it (and any older month still holding Pending pay), with System as the actor. It never fully closes a month |
| Permission `payroll.close_month` | The old label | Same code, grants and checks. New label: "Release a company's month (close its earnings) and fully close it; record challan details" |

**The new server texts** (month and dates change):
- Release, Release all and close fully, before the month has ended (IST), 422: "December 2026 hasn't ended yet, so it can't be released or closed. It can be released from 1 Jan 2027."
- Close fully before the month's billing day, 422: "December 2026 can't be fully closed before its billing day, 5 Jan 2027: until then companies can still approve its attendance, and on billing day the system approves what is left." The billing day is the setting in force today.
- Close fully on a month not released yet, 422: "December 2026 can't be fully closed yet: it hasn't been released. Release it first ("Release last month"): that closes its earnings and releases its Salary pay."
- The month overview with a `sort`, 400: "The month overview has a fixed order (most Pending first) and can't be sorted."
- A Release all failure's `reason` that isn't a business rule: "Unexpected error; see the server log."

**What to build** (screens: [docs/payroll-ui-guide.md](payroll-ui-guide.md) S5, S7, P7 and S8; files: [docs/frontend-atw-admin-changes.md](frontend-atw-admin-changes.md) §1.4):
1. **Credits:** the new status badges and filter values; drop `payrollMonthCloseId` and any "Closed" mark; add the job type (`vacancyType`) and, on a Released credit, the release kind and time (§7.2).
2. **Month close, rebuilt:** a payroll month picker and the month overview table; "Release…" on each Open row and "Release all…" with a confirm; a company card with its Pending and Released totals and who released and fully closed it; "Close fully…" enabled once the month is released (the server refuses before billing day with a 422 you show as sent); the challan card. Drop the 404 handling and the 500 workaround (§7.5).
3. **Reports:** "of which Pending" and "of which Released" under the payslip's net, and Pending and Released columns on the salary sheet (§7.4).
4. **Settings:** nothing. The Billing day range and text come from the settings metadata (§6.5).

**On Azure dev:**
- V82 maps the existing credits instead of deleting them (§12). During the few minutes of the deploy, the payroll credit screens may fail: reload once the new revision serves.
- **The first nightly run after the V82 deploy (01:00) releases November 2026 Salary pay** for every company that hasn't released it (billing day 5 has passed), and any older month still holding Pending pay. December 2026 stays Pending until an admin releases it from 1 Jan 2027, or the nightly job does on 5 Jan 2027.
- "Released" moves no money until the wallet exists. *(Since wallet v1, §1.17, the wallet exists: Released pay is what the worker can withdraw.)*

### 1.9 Step 2a-2 (V84): attendance corrections

Step 2a-2 (Flyway V84) lets an admin correct a day that is already credited to payroll. Until now a credited day was locked for good (`DAY_CREDITED`). Now a maker previews and submits a correction request, a different admin reviews and approves it, and payroll posts the pay difference as `CORRECTION` credits. Step 2a-1 (Flyway V83) built that payroll part, with no endpoint or field of its own. V84 runs on Azure dev since 25 Dec 2026, ahead of the atw-admin changes.

**It removes and renames nothing.** It adds 4 endpoints, and the responses gain fields and values. V84 already runs on Azure dev, so add the new codes now to every label map that looks a code up (atw-admin P0-4): the subject `CORRECTION` and the anomaly types `CORRECTION_LIMITED`, `DEDUCTION_OVER_WALL`, `MONTH_NET_NEGATIVE` and `RELEASE_SHORTFALL`. A code with no label shows blank, or throws in a filter.

**The rule** (spec §0.4 and §9.5; plan `docs/payroll-redesign-plan.md` §18 AS-43 to AS-66):
- A correction changes one credited day of one assignment. It may change a worked day's check-in and check-out (both are sent), a Piece Rate day's units (left out: the approved units are kept) and, in Manual overtime mode, the overtime minutes (left out: 0). Or it marks the day absent: an absence (excused when leave covers the day), or an unworked week-off on a week-off date. A reason is always required.
- A face-verified punch never changes: send it as the app shows it, to the minute, to keep it. A day with one can't be marked absent. The corrected facts pass the checks a first entry of the day passes.
- A paid leave day is changed through the leave application, not a correction. A correction can't be asked for while another request of the day waits for a decision.
- **Preview, then submit.** The preview writes nothing. It shows the day before and after, the pay change per credit, the months it is paid in, how old the day is, whether submitting approves it at once, and a `fingerprint`. The submit sends the same facts with that fingerprint.
- **Maker-checker.** The maker needs `attendance.manual_entry`. A different admin holding `attendance.approve` approves the request in the approvals queue, with the fingerprint of their own fresh preview. The submit approves it at once (`SELF_APPROVED`) only when all three hold: no other active admin holds `attendance.approve`; the gross change is at most ₹5,000.00 either way, and so is the day's self-approved change in all (its earlier self-approved corrections added, with their signs, so a change can't be split into small self-approved ones); and nothing new becomes payable (`newCreditTypes` is empty). Otherwise it waits, and `selfApproval.waitsBecause` says why.
- **The fingerprint guards the amounts.** When they change between the preview and the submit or the approval (the month was released, or another change reached the day), the call answers 409 and writes nothing. Preview again.
- **Approving** writes the corrected facts to the day and posts the pay difference as `CORRECTION` credits, in one step. A correction credit goes into the month of the credit it corrects while that month isn't released, else into the first later month that isn't. Credit types the corrected day newly needs (for example `OVERTIME`) are not in the correction: normal crediting makes them after the approval.
- **While a correction waits, the day stays paid as it was.** A newer correction of the same day replaces a pending one. **Rejecting** a correction changes nothing: the day keeps its facts and pay.
- **Billing day never approves a correction**, and bulk approve refuses it. It waits for an admin, and shows as overdue after 24 hours like any decision.
- A correction to an unexcused absence counts like any absence: it can end the assignment by the auto-exit rule.
- **Pay taken back.** A RELEASED correction whose net is below zero is "to recover" (`toRecover: true`): pay already released that is owed back. It is already inside the released totals, and since wallet v1 it lowers what the worker can withdraw (§1.17). When a worker's payable net for a payroll month goes below zero, a `MONTH_NET_NEGATIVE` anomaly opens. It resolves by itself once the month's net is back at zero or more.
- Arrears for a late statutory notice are not built: they come in step 2a-3. Until then, a day whose statutory rules changed after it was paid can't be corrected. *(Since step 2a-3, §1.10: arrears are built, and such a day is corrected under the law it was last priced under.)*

**Before and after:**

| What | Before (V82) | After (V84) |
|---|---|---|
| A credited day | Locked: manual entry, units and most decisions answer 422 `DAY_CREDITED`. Nothing could change it | Still locked for those, with new texts (§9.2). **New:** a correction request changes it |
| New endpoints | None | Correction preview and submit (`attendance.manual_entry`), the checker's correction preview (`attendance.approve`), the corrections list (`payroll.view_credits`). See §3.4 and §7.2 |
| Decision `subject` | 7 values | 8: CORRECTION, last |
| A-1 queue item | No `correction` | `correction` on a CORRECTION item: the reason, the corrected and prior facts, the maker's previewed amounts, the day's age, and once approved what was posted (`correction.posted`) |
| A-2 summary | `bySubject` lists 7 subjects | 8 subjects, CORRECTION last |
| A-3 approve | Body `{approvedMinutes?, approvedUnits?, checkOutAt?}` | Adds `fingerprint`: required for a CORRECTION, 400 for any other subject. A CORRECTION takes no other field. 409 when the amounts changed. A retry of an approved correction answers 200 with the same item |
| A-4 reject | No CORRECTION | A CORRECTION can be rejected on a credited day. It changes nothing else |
| A-5 bulk approve | Approves every subject | Each CORRECTION fails: "A correction request is approved on its own, after reviewing its amounts: open it and approve it." |
| Billing day (01:00) | Approves every decision still pending from an earlier month | The same, except correction requests |
| `DAY_CREDITED` and settled texts | End "… needs a payroll correction, which isn't available yet." | Point to a correction request (§9.2) |
| Credits list (C-34) | CORRECTION was a filter value that nothing produced | CORRECTION credits exist: signed amounts, `correctsCreditId` set |
| Credit detail (C-35) | No chain | Adds `payrollCorrectionId`, `toRecover`, `correction`, `original` and `corrections[]`. Statutory lines add `lineKind` (CALCULATED or CORRECTION); a correction's earning lines are ARREARS |
| Pay slip (C-40) | No corrections | Adds `toRecover` and `corrections[]` (the Corrections block). The totals already include the corrections |
| Salary sheet (C-41) `creditDaysCount` | The distinct work dates among the credits paid this month | A date counts only when its DAY or SALARY_DAY credit paid this month, plus its corrections paid this month, nets above zero in gross (an interim rule for the CA) |
| Earning calendar (C-38) | No correction rows | Rows add `correction` and `correctsCreditId`. A correction is a row of its own after the day's own rows |
| ECR/ESIC (C-39) | No corrections | A correction's statutory differences count in the month it is paid |
| Anomalies (C-36, C-37) | 5 types | 9 types: adds CORRECTION_LIMITED, DEDUCTION_OVER_WALL, MONTH_NET_NEGATIVE and RELEASE_SHORTFALL. Adds `periodMonth`. A MONTH_NET_NEGATIVE can't be resolved by hand (422) |
| The nightly job (01:00) | 4 steps: leave, billing day, the payroll walk, the Salary release | Adds a 5th, "Month net": it checks again the open MONTH_NET_NEGATIVE anomalies and every worker-month with a credit created or changed (a trial's release) in the last 2 days |

**The new server texts** (dates and amounts change):
- Submit or approve after the amounts changed, 409: "The amounts changed since they were reviewed (the month was released, or another change reached this day). Review the correction again."
- Bulk approve, for each CORRECTION item: "A correction request is approved on its own, after reviewing its amounts: open it and approve it."
- Approve a CORRECTION without `fingerprint`, 400: "A correction is approved with the fingerprint of the preview you reviewed (fingerprint)."
- `selfApproval.waitsBecause`, one of:
  - "Another admin with the approve permission will review it."
  - "The change in gross pay is −₹6,000.00, above ₹5,000, so another admin with the approve permission must approve it, and there is none yet: add one."
  - "The change in gross pay is −₹1,311.11, and with the −₹3,933.33 already self-approved on this day the day's self-approved change comes to −₹5,244.44, above ₹5,000, so another admin with the approve permission must approve it, and there is none yet: add one."
  - "The correction makes new pay payable (overtime, week-off work), which is worked out only after approval, so another admin with the approve permission must approve it, and there is none yet: add one."
- The refusals of a correction (no credit, paid leave, the facts' shape, face-verified punches, overtime minutes, another request waiting, nothing to correct): §3.4.
- The new `DAY_CREDITED` and settled texts: §9.2.
- The anomaly texts, and the 422 for resolving a MONTH_NET_NEGATIVE by hand: §7.3.

**What to build** (screens: [docs/payroll-ui-guide.md](payroll-ui-guide.md) S1, S2, S5, P7 and S8; files: [docs/frontend-atw-admin-changes.md](frontend-atw-admin-changes.md) §1.5):
1. **Attendance day (S2): "Correct this day".** On a credited day (`row.credited`), for `attendance.manual_entry` holders. The dialog has the check-in and check-out, or "Absent"; the units on a Piece Rate assignment; the overtime minutes only when the company's overtime mode on that date is Manual; and a required reason. "Preview" shows prior → corrected, each credit's change, `grossChange` and `netChange`, `paidInMonths`, `dayAgeDays`, `newCreditTypes` ("worked out after approval"), `notCorrected` and each correction's `warnings`. "Submit" sends the same facts with the preview's `fingerprint`. Any change to the facts needs a new preview first. After the submit, show `selfApproval.waitsBecause`, or that it was approved and posted when `correction.posted` is there. On a 409, preview again.
2. **Approvals queue (S1):** a CORRECTION tab, and rows that show prior → corrected, the reason, the previewed amounts (`previewGrossChange`, `previewNetChange`) and the day's age. Approve opens the checker's preview, shows it, and approves with its `fingerprint`. On a 409, show the text and load the preview again. Reject works as for any subject. Leave CORRECTION rows out of bulk approve.
3. **Credits (S5):** CORRECTION in the type filter and in the list, with signed amounts. In the detail, the chain: on a correction, its approval record (`correction`) and a link to `original`; on any other credit, `corrections[]` with links; "To recover" where `toRecover` is true; the statutory `lineKind`.
4. **Corrections list:** `GET /admin/payroll/corrections`, as its own screen under Payroll or a tab on the credits screen **(recommendation)**. Filters: company and payroll month. Its order is fixed: offer no sort.
5. **Pay slip (P7):** a "Corrections" block from `corrections[]`, and "To recover" from `toRecover` when it isn't 0.00. The totals already include them: never add them again.
6. **Reports (S8):** show `creditDaysCount` as sent, and mark the correction rows (`correction: true`) on the earning calendar.
7. **Anomalies:** labels for the four new types; `periodMonth` on a MONTH_NET_NEGATIVE; no Resolve button for MONTH_NET_NEGATIVE.

**On Azure dev:**
- V84 adds columns, CHECKs and indexes only. It changes no existing row.
- The new endpoints answer only once the new revision serves: reload after the deploy.
- Nothing is corrected until an admin submits a correction request. The maker and the checker are two different admins, unless the submit self-approves (above).
- From the first night after the deploy, the nightly job runs the "Month net" step.

### 1.10 Step 2a-3 (V85): late-notice arrears

Step 2a-3 (Flyway V85) posts arrears when a Super Admin saves a late government notice. **On Azure dev since 26 Dec 2026 (V85).** Build against this section; the new endpoint and fields already answer there.

**It removes and renames nothing.** It adds 1 endpoint (the late-notices list), a filter on the corrections list, and fields and codes on the credit detail, the corrections list and the anomalies. Add the new codes to every label map that looks a code up (atw-admin P0-4): the anomaly type `ARREARS_NOT_AUTOMATIC`, the statutory line kind `ARREARS`, the correction sources `ATTENDANCE` and `LATE_NOTICE`, and the late-notice statuses `NOT_STARTED`, `PENDING`, `DONE` and `NOT_AUTOMATIC`.

**The rule** (spec §0.4; plan `docs/payroll-redesign-plan.md` §18 AT-1 to AT-31 and AS-22, Example 9):
- A **late notice** is a statutory change saved with `lateNotice: true` for a date that has already started (A-22), for example Employee ESIC 0.75% → 1.00% from 1 April, saved on 20 May. A saved credit is never worked out again, so the credits already made for those dates still carry the old rate.
- When the notice **only changes rates**, each of those credits gets one **arrears correction**: a CORRECTION credit pointing at it (`correctsCreditId`), with one statutory line per changed row, `lineKind` ARREARS, `baseAmount` 0 and `amount` = the base the credit saved for that row × (new rate − old rate) ÷ 100, of either sign. It has no earning lines and no deductions, so its gross is 0. A second notice adds only its own change.
- It is paid in the first month that isn't released, with any correction's money state: HELD with an unpaid trial's held credit (it moves with the trial), Daily, Hourly and Piece Rate RELEASED at once, Salary PENDING (RELEASED after the exit). A RELEASED one whose net is below zero is "to recover". A FORFEITED credit gets none.
- Payroll posts them **in the background right after the save** (a moment later, not in the save's response) and checks again **every night** (the nightly job's new sixth and last step, "Arrears"). Running it again posts nothing new.
- A notice that changes **more than rates** (a ceiling, who is eligible, the wage limit, the 50% rule, Paid by, a row added, removed or switched off, an age rule, rounding) gets no automatic arrears: it is NOT_AUTOMATIC with the reasons, and staff settle what the credits owe by hand. A notice that changes only names or report fields changes no money. A new category's back-dated first version changes nothing (it starts OFF everywhere).
- A credit with a line that isn't exactly base × rate (capped at a ceiling, moved at an age or cut by an earlier correction), or whose saved calculation can't be read, gets no arrears on any of its rows and one ARREARS_NOT_AUTOMATIC anomaly for staff (once per notice and credit, even after it was resolved).
- The day's arrears share one correction header: `source` LATE_NOTICE, with the notice's `statutoryCategoryVersionId`, and no approval, maker or checker (payroll posts it).
- **Attendance corrections:** a day whose statutory rules a late notice changed is no longer refused. It is priced under the law the day was last priced under (the notice's, once its arrears are posted).

**Before and after:**

| What | Before (V84) | After (V85) |
|---|---|---|
| Saving a late notice (A-22) | Saved the version. Warning: "Back-dated change (late government notice): credits already made from <date> will be corrected with arrears lines, which arrive in Phase 2." The credits already made kept the old rate | Payroll posts the arrears right after the save and checks every night. The warning is one of three new texts (below); the preview (A-23) gives the same one |
| New endpoint | None | `GET /admin/payroll/late-notices` (`payroll.view_credits`): each notice's status, rate changes, what was posted and its last run (§7.2) |
| Corrections list (`GET /admin/payroll/corrections`) | Every row was an attendance correction | New optional `source` filter (`ATTENDANCE` or `LATE_NOTICE`; a bad value gives 400). Rows add `source` and `statutoryCategoryVersionId`. A LATE_NOTICE row has no maker or checker (`requestedBy…` and `approvedBy…` left out, `selfApproved` false) |
| Credit detail (C-35) `correction` | `{id, attendanceApprovalId, reason, changeSummary, requestedByAdminId, requestedBy, approvedByAdminId, approvedBy, selfApproved, postedAt}` | `{id, source, attendanceApprovalId, statutoryCategoryVersionId, reason, …}`. A LATE_NOTICE record has `statutoryCategoryVersionId` and no `attendanceApprovalId`, maker or checker |
| Statutory `lineKind` (C-35) | CALCULATED or CORRECTION | Adds ARREARS: `baseAmount` 0, the rate row and `ratePercent` of the notice, and a note with the working |
| Pay slip (C-40) Corrections block | Attendance corrections only | Arrears too: `changeSummary` is the rate change, `grossChange` 0 |
| ECR/ESIC (C-39) | A correction's differences count in the month it is paid | ARREARS amounts count the same way; they add no wages (base 0) |
| Anomalies (C-36, C-37) | 9 types | 10: adds ARREARS_NOT_AUTOMATIC. The response adds `statutoryCategoryVersionId` (on that type only) |
| Attendance correction (§3.4) of a day whose statutory rules a late notice changed | 422 "The statutory rules for <dd-MMM-yyyy> changed after the day was paid (a late government notice), so it can't be corrected until arrears for that notice exist." | Allowed. Only a day where a category started or stopped applying is refused, with a new text (below) |
| The nightly job (01:00) | 5 steps | Adds a 6th and last, "Arrears": a pass for every late notice not finished |

**The new server texts** (names, rates and dates change):
- The late-notice warning on the save and the preview, one of (`<range>` is "from 01-Apr-2026", plus " to 30-Jun-2026" when a later version is saved):
  - "Back-dated change (late government notice): credits already made <range> get arrears for the rate change (Employee ESIC 0.75% → 1.00%), one correction credit per credit, paid in the first month that isn't released. Payroll posts them right after you save and checks again every night."
  - "Back-dated change (late government notice): only names or report fields change, so no credit already made changes."
  - "Back-dated change (late government notice) that isn't only a rate change (the wage ceiling of Employee PF changed): payroll works out no arrears for credits already made <range>. Settle what they owe by hand (CA list item 16)."
  - A new category's first version keeps its text: "Back-dated from <date> (late government notice). The new category starts OFF in every Pay Structure, so no credit already made changes."
- The attendance correction refusal that replaces the old one, 422: "The statutory rules for <dd-MMM-yyyy> changed after the day was paid in a way a correction can't follow (a category started or stopped applying), so it can't be corrected."
- ARREARS_NOT_AUTOMATIC `details`, one of:
  - "The late government notice of 20-May-2026 for EPF (from 01-Apr-2026) changes rates, but this credit's Employee PF was capped at a ceiling, moved at an age or cut by an earlier correction, so no arrears were worked out automatically for any of this credit's rows: settle them by hand." (several rows: "Employee PF and Employer EPS were …")
  - "The late government notice of <date> for <category> (from <date>) changes more than rates for this credit (<reasons>), so its arrears weren't worked out automatically: settle them by hand."
  - "The late government notice of <date> for <category> (from <date>) can't be applied to this credit automatically: its saved calculation can't be read or doesn't match its statutory lines, so its arrears weren't worked out: settle them by hand."
- An arrears line's `note`: "Arrears: ₹500.00 × (1.00% − 0.75%), late government notice of 20-May-2026". The header's `reason`: "Late government notice (ESIC from 01-Apr-2026): <the notice's reason>"; its `changeSummary`: "Arrears: Employee ESIC 0.75% → 1.00% from 01-Apr-2026".
- The late-notices list: `notAutomaticReason` "Not only a rate change: <reasons>"; `lastSummary` like "42 day(s) posted (42 credit(s)), 0 line(s) not automatic, 0 failed.", "New category: no credit already made changes." or "Only names or report fields changed: no credit already made changes."; right after the save, a rate notice stays PENDING and its summary ends "The next nightly run checks once more for days credited while the notice was being saved."

**What to build** (screens: [docs/payroll-ui-guide.md](payroll-ui-guide.md) S5c, S5b, S5, P2 and §7; files: [docs/frontend-atw-admin-changes.md](frontend-atw-admin-changes.md) §1.6). **The late-notices view has no mockup yet.**
1. **Late notices (new, S5c):** a "Late notices" tab on the corrections screen **(recommendation)**. One row per notice: the category, the dates, the reason, who saved it and when, the status badge, the rate changes (old → new), `daysPosted`, `creditsPosted`, the two totals and the last run. On NOT_AUTOMATIC, show `notAutomaticReason` and "Settle by hand". A row opens the corrections list filtered to `source=LATE_NOTICE`. No action buttons: payroll runs the passes itself.
2. **Corrections list (S5b):** a Source column and filter ("Attendance" / "Late notice"). On a LATE_NOTICE row show "Payroll (late notice)" where the maker and checker go.
3. **Credit detail (S5):** the correction's source; on LATE_NOTICE, the notice (a link to the late-notices view) and no maker or checker; the label "Arrears" for the statutory `lineKind` ARREARS, with its `note`.
4. **Statutory form (P2):** show the warnings as sent; after saving a late notice, offer a link to the late-notices view.
5. **Anomalies:** a label for ARREARS_NOT_AUTOMATIC ("Arrears to settle by hand"), its `details`, and a link to the credit; it is resolved by hand like any other.
6. **Attendance (S2):** nothing to build: the refusal text changes, and is shown as sent.

**On Azure dev:**
- V85 adds columns, CHECKs, a unique key, a unique index and a table, and widens a column. It changes no existing row.
- The first nightly run picks up any late notice saved before V85. All Azure dev data is test data.
- Nothing is posted until a Super Admin saves a late notice. Right after the save the late-notices view shows it PENDING (or already DONE / NOT_AUTOMATIC when it reads no credit: a new category, names or report fields only, or more than rates); the nightly pass finishes it.

### 1.11 Step 2b (V86): the Fixed-mode month-end adjustment

Step 2b (Flyway V86) makes the Month days setting's Fixed mode change Salary pay: each Salary month gets one month-end adjustment credit for the difference. **Built and tested 26 Dec 2026 (V86); on Azure dev since 26 Dec 2026 (PR #47, revision 0000085).** Build against this section; the new type, block and fields answer on Azure dev now.

**It removes and renames nothing, and adds no endpoint and no permission.** It adds a credit type, a block on the credit detail and two fields on the pay slip's and salary sheet's earning rows. Add the new code to every label map that looks a code up (atw-admin P0-4): the credit type `MONTH_END_ADJUSTMENT`. The earning `lineKind` MONTH_END_ADJUSTMENT was already listed (C-35) and is produced now. The detail's `trigger` codes (WALK, CHECK, CORRECTION, EL_DRAW, DAY_CREDITED) need labels too.

**The rule** (plan `docs/payroll-redesign-plan.md` §18 AU, Example 4):
- A Salary day credit always pays salary ÷ D (the days in the month), and an unpaid absence (absent, excused or not) pays nothing, so the credits always cut an absence at salary ÷ D. The Month days setting (MONTH_DAYS, §6.5) says what an absence should cost: salary ÷ D in Calendar mode (the default), salary ÷ N in Fixed mode (`{"mode": "FIXED", "days": 26}`). The month-end adjustment carries the difference.
- At the month's end: the month total = S × E ÷ D − U × S ÷ M, never below 0 (S the salary, E the employed days, U the unpaid absences, M = N in Fixed mode, else D), and the adjustment = the month total − what the month's Salary days paid. Above that floor it is U × S × (1 ÷ D − 1 ÷ M): 0 in Calendar mode (nothing is posted), negative when N is less than D, positive when N is more. Days paid as Earned Leave are left out of both sides (the exact formula is in `formulaAdjustment`, C-35).
- Example 4: S ₹20,000, D 31, 2 unpaid absences, Fixed 26. The 29 paid days paid 18,709.677410 (29 × 645.161290). The adjustment is worked out exactly, 2 × 20,000 × (1 ÷ 31 − 1 ÷ 26) = −248.138958, not from the 6-decimal day credits, so the month comes to 18,709.677410 − 248.138958 = 18,461.538452 (₹18,461.54). The pay slip shows the adjustment as −248.13 for now: report figures keep the interim rounding (3 decimals half up, then up to the paisa), which moves a negative figure toward zero, until step 2c's month-end rounding. The plan's Example 4 says −248.14.
- **The carrier.** A credit of type MONTH_END_ADJUSTMENT (`vacancyType` SALARY), dated on the month's last employed day (the month's end, or the assignment's last day when that comes first), with no `attendanceId`. Exactly one earning line: `lineKind` MONTH_END_ADJUSTMENT, no component (no `payComponentId`, `name` or `kind`), section PAY_RATE_BREAKUP, `goesTo` WALLET, either sign, never 0. For now it has no statutory lines, no fund part, no deductions and no minimum-wage top-up (interim, until the CA confirms how statutory treats it), so its net equals its gross.
- **Never edited.** Each check works the month out from scratch and posts only the difference from what the month's earlier adjustments (not FORFEITED) posted, so a repeat posts nothing. A later change posts a new difference row, numbered 2, 3 and so on per assignment and month; it keeps the salary of the month's first adjustment.
- **It never takes back more** than the month's Salary days (and their corrections) paid to the wallet in the Pay Rate Breakup (`paidSalary`; `floorApplied` says when that floor was used).
- **When it is checked:** by the payroll walk (the nightly job at 01:00, and Retry now) right after it walks the month's last employed day; after an approved attendance correction of a day of the month; after Earned Leave is drawn for a past day of the month; and when a day of an ended month is credited later by its own event. Only a month whose last shift has ended is checked. A day still waiting (a pending decision, or no attendance yet on a running assignment) isn't counted until it is decided; the next check posts the difference.
- **Paid in** its work month while that month isn't released, else in the first later month that isn't (as a correction). **Money state:** HELD when one of the month's Salary day credits is HELD (an undecided unpaid trial; it is released or forfeited with them), else PENDING, or RELEASED (`EXIT`) when the worker has already left.
- **Never a day.** The credited-day lock, the salary sheet's `creditDaysCount` and the late-notice arrears leave it out; the earning calendar lists it last on its date.
- **To recover.** A RELEASED adjustment whose net is below zero is "to recover" (`toRecover: true`) only when some of its work month's Salary day pay was released before it: a leaver's adjustment posted after the exit released the month's days, or a difference posted after its month's release and paid in a later month. One released in the same batch as the month's Salary days (the month's release, an exit that releases a Pending month, or a trial's release) was netted there, so it is not to recover. A RELEASED correction below zero is always to recover, as before.
- **Calendar mode posts nothing** and never refuses anything. Month days is seeded CALENDAR, and production stays on Calendar until the CA confirms how statutory treats the adjustment (the preview says so).

**Before and after:**

| What | Before (V85) | After (V86) |
|---|---|---|
| Credit types (C-34 `creditTypes` and `creditType`, C-38 `jobType`) | DAY, SALARY_DAY, OVERTIME, WEEK_OFF_WORK, FESTIVAL_WORK, CORRECTION | Adds MONTH_END_ADJUSTMENT. Before V86, `creditTypes=MONTH_END_ADJUSTMENT` gives 400 "Invalid value for parameter 'creditTypes'" |
| Credit detail (C-35) | No such block | Adds `monthEndAdjustment` (16 fields) on an adjustment; left out on every other credit. Its `corrections` list is always empty |
| Earning `lineKind` (C-35) | MONTH_END_ADJUSTMENT listed, never produced | On the adjustment's one line, with no component |
| `toRecover` (C-35, C-40) | RELEASED corrections below zero | Also RELEASED adjustments below zero that are to recover (above) |
| Pay slip (C-40) `earnings[]` | `{payComponentId, name, kind, section, goesTo, amount}`, one per (component, destination) | Adds `lineKind` and `workMonth`. After the component rows: one row per (month adjusted, destination), named like "Month-end adjustment (Oct 2026)" |
| Salary sheet (C-41) `earnings[]` | One per (component, destination) | Adds `lineKind` (`workMonth` is always left out here); one "Month-end adjustment" entry per worker after the components. `creditDaysCount` never counts an adjustment |
| Earning calendar (C-38) | No such row | An adjustment row on the month's last employed day, after every other row of that date |
| Month days preview (A-45) | Fixed: "… Payroll pays calendar days until the Fixed month-end adjustment arrives (Phase 2)." | Fixed: the new note (below) |
| ECR/ESIC (C-39), month close (§7.5), anomalies (§7.3) | — | No change. An adjustment carries no statutory line, so it is never in the file. Month close totals include it like any credit. No new anomaly type: an adjustment never raises NEGATIVE_NET, but a Fixed month in which every working day was an unpaid absence can push the worker's month below zero and open MONTH_NET_NEGATIVE |

**The new server texts** (months, dates and amounts change):
- The Month days preview (A-45) when the new value is Fixed, for example Calendar → Fixed 26 from 01-Feb-2027 (the whole `text`): "Impact preview (example): Calendar (28–31) → Fixed: 26 days. Applies from 01-Feb-2027 for all companies (it follows the date): earlier dates keep the old value, and closed months never change. Example (salary ₹20,000, 31-day month, 2 unpaid absences): ₹18,709.68 now → ₹18,461.54. Fixed adds a month-end adjustment line to each Salary worker's month. Until the CA confirms how statutory treats it, the line carries no PF, ESIC, Bonus or EL, so keep Calendar in production."
- The pay slip's adjustment row: `name` "Month-end adjustment (<MMM yyyy>)", the month it adjusts, e.g. "Month-end adjustment (Oct 2026)". The salary sheet's entry: "Month-end adjustment".
- Retry now's `problems[]` (C-33), when a check refuses (not expected in practice; the day is retried on every walk until fixed):
  - "The month-end adjustment for October 2026 can't be worked out: attendance says 12 Oct 2026 was an unpaid absence, but payroll still pays a Salary day for it. Correct the day first." (several dates: "12 Oct 2026, 13 Oct 2026 were unpaid absences, … for them")
  - "The month-end adjustment for October 2026 can't be worked out: the Salary day credit of 31-Oct-2026 didn't save a usable salary or Month days. Nothing was posted."

**What to build** (screens: [docs/payroll-ui-guide.md](payroll-ui-guide.md) S5, P7, S8, P4, S6 and S7; files: [docs/frontend-atw-admin-changes.md](frontend-atw-admin-changes.md) §1.7):
1. **Label maps (P0-4):** MONTH_END_ADJUSTMENT ("Month-end adjustment") in the credit type list, the live types and the type tag; the earning `lineKind` MONTH_END_ADJUSTMENT; labels for the `trigger` codes (the UI guide §4.3 recommends them; show nothing when `trigger` is left out).
2. **Credits list (S5):** MONTH_END_ADJUSTMENT in the type filter and the list, with signed amounts. It has no attendance link.
3. **Credit detail (S5):** a "Month-end adjustment" block from `monthEndAdjustment`: the work month and trigger; S, D, N (or "Calendar"), M and E; the unpaid absence, paid leave and waiting dates; `paidSalary`, `formulaAdjustment`, "Floor applied" when `floorApplied`, `target`, `postedBefore` and `difference` (this credit's amount). "To recover" where `toRecover` is true. Label its earning line from its `lineKind` (it has no component name). No corrections list and no attendance link.
4. **Pay slip (P7):** the adjustment rows after the component rows, with `name` as sent and the signed amount. Key the rows by `lineKind`, `workMonth` and `goesTo` (an adjustment row has no `payComponentId`); a row with no `lineKind` (a server before V86) is a COMPONENT row. The totals already include the adjustments: never add them again.
5. **Salary sheet (S8):** one "Month-end adjustment" column after the component columns, keyed by `lineKind`; `creditDaysCount` as sent.
6. **Earning calendar (S8):** the adjustment row, labelled from its `jobType`, with its sign.
7. **Payroll Settings (P4):** show the preview `text` as sent, as today. Don't build the mockup's Month days calculator card: it computes money in the browser.
8. **Retry now (S6):** nothing new: a refusal shows in `problems[]` as sent.

**On Azure dev (V86 deployed 26 Dec 2026, revision 0000085):**
- V86 adds a column (`adjustment_seq`), CHECKs and two unique indexes, rewrites three CHECKs and re-creates one unique index. It changes no existing row.
- Month days is seeded CALENDAR, so nothing is posted until a Super Admin schedules Fixed (from a coming 1st, §6.5) and a Salary month under Fixed ends (or its assignment does). Try it only on test data; all Azure dev data is test data.
- No backfill: months walked before V86 get no adjustment.
- With Fixed, press Retry now before releasing a month by hand on the 1st or 2nd: a month released before the walk reaches its last day gets its adjustment in the next month (the money is right, a month late).

### 1.12 Step 2d (V87, V88): impact previews, change notices and the minimum-wage date rules

Step 2d (Flyway V87 and V88) says who a payroll change touches before it is saved, emails the owners of the affected companies once it is saved, and makes the minimum wage follow the statutory date rules: a future date, or a Super Admin's late government notice. **Built and tested 26 Dec 2026 (V87, V88); on Azure dev since 27 Dec 2026 (PR #49, revision 0000087).** Build against this section; the new endpoints, fields and rules answer on Azure dev now.

**It removes and renames nothing, and adds no permission, but the minimum wage endpoints now refuse calls they used to accept** (below). It adds 3 endpoints (the minimum-wage preview, and the change-notices list and detail), an `impact` block on the statutory preview (A-23) and the Payroll Settings preview (A-45), `lateNotice` and `reason` on the minimum wage create body, and `lateNotice`, `reason` and `replacesRateId` on the minimum wage rate. Add the new codes to every label map that looks a code up (atw-admin P0-4): the change notice's `sourceKind` (STATUTORY_VERSION, PAYROLL_SETTING, MINIMUM_WAGE_RATE), `noticeKind` (CHANGE, REMINDER, WITHDRAWN) and `status` (PENDING, DONE).

**The rule** (plan `docs/payroll-redesign-plan.md` §18 AV; AS-34 for the minimum wage):
- **Minimum wage dates.** A new minimum wage starts tomorrow or later (India date). A date that has already started (today or earlier) is saved only as a **late government notice**: `lateNotice: true`, by a Super Admin (anyone else gets 403), with a `reason` such as the government notification's number and date. A late notice for a date that already has an ACTIVE rate **replaces** it in one step: that rate is switched off (INACTIVE) and the new one names it in `replacesRateId`. A rate equal to the one already in force on that date is refused.
- **Credits already made keep their minimum wage.** The credits already made for the days a late notice reaches back to keep the minimum wage they were worked out with. Nothing is posted for them: staff settle them by hand (automatic minimum-wage arrears are a later step). The preview counts them (`alreadyCredited`).
- **Minimum wage status.** Only a rate that hasn't started (its date is after today) can be switched off: a rate that has started is history for the days it covered. A rate switched off stays off: switching it back on is refused (create it again). Asking for the status a rate already has changes nothing. Bulk status applies the same rules to each id and changes the others.
- **One `impact` block in three previews.** The statutory preview (A-23), the Payroll Settings preview (A-45) and the new minimum-wage preview answer the same shape: the running vacancies the change touches, their workers assigned today and their companies, the 10 companies with the most workers, and money where it is cheap to work out. A statutory change gets a monthly figure from last full month's credits (`statutoryMoney`), a minimum wage the change per day from the pay engine's quotes (`minimumWageMoney`), and a setting none (its `text` keeps the worked examples). A late notice's preview also counts the credits already made from its date (`alreadyCredited`).
- **Which vacancies count.** A vacancy counts when it is PUBLISHED and its end date is on or after the change's date; its workers are the ones assigned to it today. The counts are a forecast from today's vacancies and assignments, not a promise: a vacancy published or a worker assigned later is not in them.
  - A statutory change: the running vacancies whose locked Pay Structure version on that date has the category switched on, and whose designation has it switched on then.
  - A minimum wage: the running vacancies whose designation is in the skill category and whose company address is in the state, both as they are today.
  - A Payroll Setting: by the setting's reach. The preview says it (`scope`, `companiesNotified`), so don't hardcode this table:

| Reach | Keys | `impact.scope` |
|---|---|---|
| Every running vacancy | NORMAL_WORKING_DAY_HOURS, BONUS_BASE_CEILING, MAX_TOTAL_DEDUCTION_PERCENT, MIN_WAGE_WALL, CANCELLATION_WINDOWS, GRACE_PERIOD_DEFAULT_MINUTES, GRACE_PERIOD_MIN_MINUTES, GRACE_PERIOD_MAX_MINUTES, EARLIEST_CHECK_IN_HOURS, FORGOTTEN_CHECKOUT_CUTOFF_HOURS, AUTO_EXIT_ABSENCE_DAYS, GST_PERCENT, BILLING_DAY | "Every running vacancy"; for BONUS_BASE_CEILING "Every running vacancy (the bonus base ceiling counts only where Statutory Bonus uses the government ceiling)" |
| The Salary vacancies | MONTH_DAYS, BONUS_EL_PAYOUT_SALARY | "Running Salary vacancies" |
| The Daily, Hourly and Piece Rate vacancies | BONUS_EL_PAYOUT_OTHER | "Running Daily, Hourly and Piece Rate vacancies" |
| The Piece Rate vacancies | PIECE_RATE_MIN_WAGE_TOP_UP, CANCELLATION_PIECE_RATE_DAY_WAGE | "Running Piece Rate vacancies" |
| The vacancies whose shift touches the old or the new night window (a shift without times counts) | NIGHT_SHIFT_WINDOW | "Running vacancies whose shift overlaps the night shift window, before or after the change" |
| None: these only set limits for new Pay Structures or vacancies, or internal checks. They tell nobody (`companiesNotified: false`, every count 0) | STATUTORY_MIN_BONUS_PERCENT, STATUTORY_MIN_OVERTIME_MULTIPLIER, STATUTORY_MIN_EL_DAYS_SALARY, SALARY_MIN_WAGE_CHECK_DAYS, GROSS_PAY_CAP_ENFORCEMENT, AUTO_REFILL_MIN_DAYS_REMAINING, TRIAL_MAX_DAYS_SALARY, TRIAL_MAX_HOURS_OTHER | "This setting is used only for new Pay Structures, new vacancies or internal checks: no running vacancy changes, and no notice is sent." |

- **Change notices.** These saves email the owner of every affected company, a moment after the save commits: a statutory version, future or late (A-22); a change of a setting that reaches running vacancies (A-44); a minimum wage rate. A notice that fails never undoes the change: it stays PENDING and the background outbox job runs it again. Each notice is recorded per company, so the change-notices list shows who was told, at which email and when. The responses of the saves don't change.
  - `CHANGE`: when the change is saved. A late government notice is told the same way, after the fact, with its own wording (`lateNotice: true`).
  - `REMINDER`: 3 days before the change starts, by a daily job at 09:00 India time (both are server settings), to the companies the change touches on that day (worked out again). None for a late notice, for a change saved inside those 3 days (it was just told) or for a withdrawn change. A missed day is caught up while the change is still ahead, and so is a reminder that a failed run left PENDING. Such a reminder is closed (DONE, with the companies it had told) once its change is withdrawn, or by the first daily run on or after the change's date (the `lastSummary` texts are below).
  - `WITHDRAWN`: when a change the companies were told about is cancelled before its date: deleting a future statutory version (A-24), cancelling a future change of a setting that tells companies (A-46), or switching off a minimum wage that hasn't started. It goes to the companies told before (by the change notice and its reminder), at the email they were told at. A change cancelled before its notice went out tells nobody. A rate replaced by a late notice gets no withdrawn notice: the late notice's own notice tells the companies.
  - Who is emailed: the ACTIVE owner login of each ACTIVE company (with several owners, the earliest created). A company without one is skipped and counted in the notice's `lastSummary`. A company gets one email per notice, never two, even when a run is retried.
  - The email's subject is "Anytime Work: <title> from <d MMM yyyy>", with " (late government notice)" on a late notice, and "Reminder: " or "Withdrawn: " in front. It lists the change in words, the reason of a statutory or minimum wage change when one was saved (usually the government notification; a Payroll Settings change's reason is internal, kept for the audit trail, and never sent) and the company's affected vacancy codes (the first 20, then "and N more"). A withdrawn email lists only the change: it opens "The change below, due from <d MMM yyyy>, has been withdrawn. If a corrected change replaces it, you get a separate notice." and closes "No action is needed. This is an automatic message from Anytime Work."
  - **The switch.** The server setting `atw.payroll.change-notices.enabled` (environment variable `ATW_CHANGE_NOTICES_ENABLED`) is on unless set to false, so Azure dev needs no new setting. While it is off, no change notice is recorded or emailed and no reminder runs. A change saved while it is off is never told later (switching it back on sends nothing for it), so the change-notices list has no row for it. The reminder job runs only while both the background jobs (`JOBS_ENABLED`) and this switch are on.
- **Told nobody:** a new statutory category (A-21: it starts OFF in every Pay Structure), a designation's statutory switches (A-13, A-14), and the 8 settings that reach no vacancy (above).

**Before and after:**

| What | Before (V86) | After (V88) |
|---|---|---|
| Minimum wage create (`POST /admin/masterdata/minimum-wage-rates`) | Body `{stateId, skillCategoryId, minDailyRate, effectiveFrom}`; any date, past included | Body adds `lateNotice` and `reason`. `effectiveFrom` is tomorrow or later; today or earlier only as a late notice (Super Admin, with a reason), which replaces the ACTIVE rate of its date. A rate equal to the one in force on that date: 422 |
| A normal rate on the date of an ACTIVE rate | 409 "An active rate for this state/skill-category already exists effective from <yyyy-MM-dd>. Deactivate it first if this is a correction, then create the new version." | Still 409, with a new text (below). A rate that has started can't be switched off and created again any more: a late notice replaces it |
| The minimum wage rate (every minimum wage endpoint that returns a rate) | `{id, stateId, stateName, skillCategoryId, skillCategoryName, minDailyRate, effectiveFrom, status}` | Adds `lateNotice` (always present), `reason` and `replacesRateId` (left out when empty) |
| Minimum wage status (`POST .../{id}/status`) | Any rate on or off | `INACTIVE` switches off an ACTIVE rate only before its date (422 once it has started); `ACTIVE` on a rate that was switched off: 422; the status a rate already has changes nothing |
| Minimum wage bulk status (`POST .../bulk-status`) | Only an unknown id failed ("Not found") | Each refused id is in `failures` with the refusal text; the others still change |
| Minimum wage preview | None | **New:** `POST /admin/masterdata/minimum-wage-rates/preview` (`minimum_wage.create`) |
| Statutory preview (A-23) | `{changes[], warnings[], sample}` | Adds `impact` |
| Payroll Settings preview (A-45) | `{key, effectiveFrom, valueBefore, displayBefore, valueAfter, displayAfter, text, warnings[]}` | Adds `impact` |
| Saving or cancelling a statutory version (A-22, A-24), a setting change (A-44, A-46) or a minimum wage | Told no company | Emails the owners of the affected companies a moment later (not for the 8 settings that reach no vacancy). The responses don't change |
| Change notices | None | **New:** `GET /admin/payroll/change-notices` (`payroll.setup_view`; no email address) and `GET /admin/payroll/change-notices/{id}` (`payroll.setup_view` and `company.view`: it shows the owners' emails) |

**The minimum wage endpoints:**

**Create, `POST /admin/masterdata/minimum-wage-rates`** (`minimum_wage.create`; a late notice also needs a Super Admin)
- Body: `{stateId, skillCategoryId, minDailyRate, effectiveFrom, lateNotice, reason}`. The first four are unchanged: `stateId` and `skillCategoryId` must exist, and `minDailyRate` is at least 0.01, with up to 8 integer and 2 fraction digits.
  - `lateNotice` (boolean, optional): leave it out or send `false` for a normal rate, from tomorrow. `true` saves a late government notice, for today or earlier.
  - `reason` (optional, at most 500 characters; longer gives 400 "Request validation failed" with a field error on `reason`): why the rate is saved, for example the government notification's number and date. It is trimmed, and blank counts as none. Required for a late notice; kept when sent with a normal rate. The change notice email shows it to the owners of the affected companies.
- The checks, in this order: an unknown state or skill category (400 "Unknown state." or "Unknown skill category."); a late notice from anyone who isn't a Super Admin (403); a late notice for a future date (422); a late notice without a reason (422); a normal rate for today or earlier (422); a normal rate on the date of an ACTIVE rate (409); the rate already in force on that date (422). The texts are below.
- Returns the rate (below). A late notice that replaced a rate carries `replacesRateId`, and the replaced rate is now INACTIVE.

```json
{"stateId": "3a000000-0000-0000-0000-000000000001", "skillCategoryId": "3b000000-0000-0000-0000-000000000002", "minDailyRate": 700.00, "effectiveFrom": "2026-12-01", "lateNotice": true, "reason": "Labour Department notification F.12(3)/2026 of 20 Dec 2026"}
```

**The rate** (`MinimumWageRateResponse`, from the list, `/current`, `/{id}`, `/effective`, create and status): `{id, stateId, stateName, skillCategoryId, skillCategoryName, minDailyRate, effectiveFrom, status, lateNotice, reason, replacesRateId}`.
- `status`: ACTIVE (in force from its date), or INACTIVE (switched off, or replaced by a late notice).
- `lateNotice`: always present; true on a rate saved as a late government notice.
- `reason`: left out when none was given; always present on a late notice.
- `replacesRateId`: only on a late notice that replaced a rate: the replaced rate's `id`.

**Preview, `POST /admin/masterdata/minimum-wage-rates/preview`** (new; `minimum_wage.create`; a late notice also needs a Super Admin)
- The create body, with the same checks in the same order and the same errors (400, 403, 409, 422). It saves nothing.
- Returns `{stateId, stateName, skillCategoryId, skillCategoryName, effectiveFrom, lateNotice, rateBefore, rateAfter, replacesRateId, changes[], warnings[], impact}`:
  - `rateBefore`: the rate in force on that date until now (for a late notice that replaces a rate, the replaced rate); left out when there was none. `rateAfter`: the new rate.
  - `replacesRateId`: the ACTIVE rate of the same date that this late notice would switch off; left out otherwise.
  - `changes[]`: one text, for example "Minimum wage, Rajasthan · Skilled: ₹650.00 → ₹700.00 a day, from 1 Apr 2027." ("none" in place of the old rate when there was none).
  - `warnings[]`: what to know before saving. They never block. Up to three texts (below): a late notice, a replaced rate, a later rate already saved.
  - `impact`: the block below, with `minimumWageMoney`, and `alreadyCredited` on a late notice. Never `statutoryMoney`.

```json
{"stateId": "3a000000-0000-0000-0000-000000000001", "stateName": "Rajasthan", "skillCategoryId": "3b000000-0000-0000-0000-000000000002", "skillCategoryName": "Skilled", "effectiveFrom": "2027-04-01", "lateNotice": false, "rateBefore": 650.00, "rateAfter": 700.00, "changes": ["Minimum wage, Rajasthan · Skilled: ₹650.00 → ₹700.00 a day, from 1 Apr 2027."], "warnings": [], "impact": {"countedOn": "2027-04-01", "scope": "Running vacancies whose designation is in this skill category, at a company address in this state", "vacancies": 12, "workers": 85, "companies": 4, "companiesNotified": true, "topCompanies": [{"companyId": "3c000000-0000-0000-0000-000000000003", "companyName": "Acme Packaging Pvt Ltd", "vacancies": 3, "workers": 40}], "minimumWageMoney": {"vacanciesBelow": 2, "workersBelow": 18, "companyBillChangePerDay": 1450.00, "workerWagesChangePerDay": 1260.00, "vacanciesQuoted": 12, "vacanciesNotQuoted": 0, "notes": ["Per day: each quoted vacancy's cost quote on 01-Apr-2027 with the new minimum wage minus the quote with the old one, times the workers assigned to it today (a Salary quote is for a month, so it is divided by the quote's days in the month). The company bill includes GST."]}, "notes": ["Counts are the vacancies published and running on or after 01-Apr-2027 and the workers assigned to them today.", "A vacancy counts by its designation's skill category and its company address's state as they are today."]}}
```

**Status, `POST /admin/masterdata/minimum-wage-rates/{id}/status`** (`minimum_wage.toggle_status`; body `{status}` as before)
- `INACTIVE` on an ACTIVE rate whose date is after today switches it off, and the companies told about it get a "withdrawn" email. On a rate whose date is today or earlier: 422.
- `ACTIVE` on an INACTIVE rate: 422 (it stays off).
- The status a rate already has: 200 with the rate as it is, and nothing is emailed.

**Bulk status, `POST /admin/masterdata/minimum-wage-rates/bulk-status`** (`minimum_wage.toggle_status`; body `{ids, status}` as before). Each id follows the rules above. `successCount` counts the ids that changed or already had that status. `failures[]` lists each refused id as `{id, reason}` with the refusal text, and an unknown id with "Not found". The others still change.

**The `impact` block** (A-23, A-45 and the minimum-wage preview, with the same field names in all three; a block that doesn't apply is left out): `{countedOn, scope, vacancies, workers, companies, companiesNotified, topCompanies[], statutoryMoney, minimumWageMoney, alreadyCredited, notes[]}`.
- `countedOn`: the change's start date; the counts are for that date. `scope`: which vacancies count, in words (texts in the rule above and below).
- `vacancies`, `workers`, `companies`: the running vacancies the change touches, their distinct workers assigned today, and their distinct companies.
- `companiesNotified`: whether saving the change emails those companies' owners. Always true for a statutory change and a minimum wage; false, with every count 0, for the 8 settings that reach no vacancy.
- `topCompanies[]`: up to 10 `{companyId, companyName, vacancies, workers}`, most workers first, then by name; empty when nothing is touched. `companyName` is "(company not found)" for a company that no longer exists.
- `statutoryMoney` (A-23 only): `{basedOn, from, to, credits, workerDeductionChange, companyCostChange, notEstimated[]}`.
  - `basedOn` is the last full month before today (`yyyy-MM`); `from` and `to` are its first and last days; `credits` counts that month's credits with a line of the category (forfeited ones left out).
  - `workerDeductionChange` and `companyCostChange`: how much the workers' statutory deductions and the companies' statutory cost change in a month like that one. 2 decimals; above 0 is more money, below 0 less.
  - How they are worked out: from that month's statutory lines of the category, grouped by row, payer and rate row (a late notice's ARREARS lines are left out). Each group is re-priced from the rate it was worked out at to the row's rate before the change and to its new rate; the side that pays the row before the change gives up the first amount, and the side that pays it after takes on the second (with the same Paid by, that side changes by the difference). A group worked out at 0% has nothing to scale: its own credits' base × the rate ÷ 100 stands in. A row that had no line that month (while the category had some) adds nothing when its rate or Paid by changes or it is switched off; a row switched on, or a new one, with no line is its new rate of the category base. A category switched off takes away every row active before, at its rate before.
  - `notEstimated[]`: what the two figures leave out (a wage ceiling, an age rule, rounding, the eligibility rules, the 50% rule, a category switched on from off, a row with no line last month), and each row worked out from the credits' base instead of last month's amounts.
- `minimumWageMoney` (the minimum-wage preview only): `{vacanciesBelow, workersBelow, companyBillChangePerDay, workerWagesChangePerDay, vacanciesQuoted, vacanciesNotQuoted, notes[]}`.
  - `vacanciesBelow` and `workersBelow`: the quoted vacancies whose quote with the new minimum wage fails the minimum wage check that publishing a vacancy runs, and their workers assigned today.
  - `companyBillChangePerDay` (with GST) and `workerWagesChangePerDay`: the change per day, all affected workers together, at 2 decimals. Both are left out when no change is worked out: no rate was in force before, or a later rate already starts by the quote date.
  - `vacanciesQuoted` and `vacanciesNotQuoted`: at most 200 vacancies are quoted, by vacancy code. A vacancy that ended before the quote date (only on a late notice, which is quoted on today) is not quoted: its cost per day doesn't change, and its workers aren't in `workersBelow`. Piece Rate is not quoted while its minimum-wage top-up is Off. `notes[]` says why.
- `alreadyCredited` (late notices only): `{from, to, credits, workers, companies, text}`: the credits already made from the notice's date up to today, or up to the day before the next change when that comes first. Original credits only (no corrections or month-end adjustments), forfeited ones left out. A statutory late notice's credits are settled as its late-notice warning says (§1.10); a minimum wage's by hand.
- `notes[]`: caveats in words.

A statutory preview's `impact` (trimmed):

```json
{"countedOn": "2027-04-01", "scope": "Running vacancies whose Pay Structure and designation have ESIC switched on", "vacancies": 9, "workers": 61, "companies": 3, "companiesNotified": true, "topCompanies": [{"companyId": "3c000000-0000-0000-0000-000000000003", "companyName": "Acme Packaging Pvt Ltd", "vacancies": 4, "workers": 30}], "statutoryMoney": {"basedOn": "2026-11", "from": "2026-11-01", "to": "2026-11-30", "credits": 1840, "workerDeductionChange": 0.00, "companyCostChange": -912.40, "notEstimated": []}, "notes": ["Counts are the vacancies published and running on or after 01-Apr-2027 and the workers assigned to them today.", "The money is a monthly estimate from the category's statutory lines on every credit of 01-Nov-2026 to 30-Nov-2026: each row's lines are scaled from the rate they were worked out at to the row's rate before this change and to its new rate; the side paying the row before the change gives up the first amount and the side paying it after takes on the second."]}
```

**The change-notices endpoints** (new; the list needs `payroll.setup_view`, the detail `payroll.setup_view` and `company.view`):

**`GET /admin/payroll/change-notices`**
- Query: `sourceKind` (STATUTORY_VERSION, PAYROLL_SETTING or MINIMUM_WAGE_RATE; since step 2e, on Azure dev since 27 Dec 2026, revision 0000089, also VACANCY_PAY_CHANGE: §1.13) and `noticeKind` (CHANGE, REMINDER or WITHDRAWN), both optional (a bad value gives 400 "Invalid value for parameter 'sourceKind'"), plus `page`, `size` and `sort`.
- Sort keys: `createdAt` (the default, newest first), `effectiveFrom`, `completedAt`, `title`. Another gives 400 "Cannot sort by 'x'. Allowed fields: completedAt, createdAt, effectiveFrom, title".
- A page of `{id, sourceKind, sourceId, noticeKind, title, effectiveFrom, lateNotice, status, companiesNotified, lastSummary, createdAt, completedAt}`:
  - `sourceKind` and `sourceId` name the change: a statutory category version (the `id` of a version in A-19 and A-20), a Payroll Settings change (the `id` of a change row in A-42 and A-43) or a minimum wage rate (its `id`). Only the minimum wage rate can be read by id (`GET /admin/masterdata/minimum-wage-rates/{id}`, `minimum_wage.view`). Since step 2e (§1.13), a VACANCY_PAY_CHANGE notice's `sourceId` is a pay terms change, which a Super Admin can read with `GET /admin/payroll/vacancies/pay-terms/changes/{changeId}`.
  - `title`: "Statutory change: <category>", "Payroll setting change: <setting label>" or "Minimum wage change: <state> · <skill category>"; since step 2e also "Pay terms change: <Type> Pay Structure version <n>" (a move) or "Pay terms change: <vacancy code>" (a lock break). The email's subject starts with it.
  - `effectiveFrom`: the date the change starts (or was due to start). `lateNotice`: true on the notice of a late government notice, never on a reminder.
  - `status`: PENDING while the notice is going out, DONE once every affected company was handled. A run that failed for a company stays PENDING and is tried again; a company already told is never emailed twice. A REMINDER left PENDING that no run can finish any more is closed: DONE once its change is withdrawn, or at the first daily run on or after the change's date, with the companies it had told (`lastSummary` says which).
  - `companiesNotified`: the companies emailed so far. `lastSummary`: what the last run did (texts below); left out before the first run ends. `completedAt`: left out while PENDING.

**`GET /admin/payroll/change-notices/{id}`**
- Needs `payroll.setup_view` **and** `company.view`: it shows the company owners' emails, which otherwise only the company screens show (under `company.view`). 403 `ACCESS_DENIED` when either is missing. The list needs only `payroll.setup_view` and shows no email.
- The same fields, plus `recipients[]` by company name: `{companyId, companyName, email, vacancyCount, queuedAt}`. That is the company (its name when it was told), the owner email the notice went to (as it was then), how many of its running vacancies the change touched, and when the email was put in the email outbox. Whether an email was delivered isn't shown: that is in the outbox and the mail provider.
- An unknown id gives 404 `RESOURCE_NOT_FOUND` "Payroll change notice not found".

```json
{"id": "3d000000-0000-0000-0000-000000000004", "sourceKind": "MINIMUM_WAGE_RATE", "sourceId": "3e000000-0000-0000-0000-000000000005", "noticeKind": "CHANGE", "title": "Minimum wage change: Rajasthan · Skilled", "effectiveFrom": "2027-04-01", "lateNotice": false, "status": "DONE", "companiesNotified": 3, "lastSummary": "Queued 3 emails; 1 affected company has no active owner to email.", "createdAt": "2026-12-26T10:15:02Z", "completedAt": "2026-12-26T10:15:04Z", "recipients": [{"companyId": "3c000000-0000-0000-0000-000000000003", "companyName": "Acme Packaging Pvt Ltd", "email": "owner@example.com", "vacancyCount": 3, "queuedAt": "2026-12-26T10:15:03Z"}]}
```

**The new server texts** (names, dates and amounts change):
- Minimum wage create and preview, 422 `BUSINESS_RULE_VIOLATION` unless noted:
  - A normal rate for today or earlier: "A minimum wage starts from tomorrow (27 Dec 2026) or later. A date that has already started is saved only as a late government notice (Super Admin, with a reason)."
  - A late notice for a future date: "A late government notice starts today or earlier. For a future date, leave the late-notice option off."
  - A late notice without a reason: "A late government notice needs a reason, for example the government notification's number and date."
  - The rate already in force on that date: "₹650.00 a day is already the minimum wage in force on 1 Apr 2027."
  - A normal rate on the date of an ACTIVE rate, 409 `CONFLICT`: "An active rate for this state and skill category already starts on 1 Apr 2027. Switch it off first (only a rate that hasn't started can be switched off), then create the new one."
  - A late notice from anyone who isn't a Super Admin, 403 `ACCESS_DENIED`: the usual "You do not have permission to perform this action" (the server's own reason isn't sent).
- Minimum wage status and bulk status (422, or a bulk failure's `reason`):
  - Switching off a rate that has started: "A minimum wage that has already started can't be switched off: it is history for the days it covered. To correct it, a Super Admin saves a late government notice for the same date."
  - Switching on a rate that was switched off: "A minimum wage that was switched off stays off. Create it again with a future date, or a Super Admin saves a late government notice."
- The minimum-wage preview's `warnings[]`:
  - "This is a late government notice: the new rate counts from 1 Dec 2026, a date that has already started. Credits already made from that date keep the old minimum wage; nothing is posted automatically, so staff settle them by hand."
  - "It replaces the rate of ₹650.00 a day saved for the same date."
  - "A later rate already starts on 1 Apr 2027: this one counts only until the day before." When that later rate (the next ACTIVE one) is the same amount as the new one, instead: "A later rate already starts on 1 Apr 2027 and is also ₹700.00 a day, so it would change nothing then: switch it off if it is no longer needed."
- `impact.scope`: a statutory change "Running vacancies whose Pay Structure and designation have ESIC switched on"; a minimum wage "Running vacancies whose designation is in this skill category, at a company address in this state"; a setting, the texts in the table above.
- `impact.notes[]` starts with "Counts are the vacancies published and running on or after 01-Apr-2027 and the workers assigned to them today.", then a note on the money or the reach. A setting that reaches no vacancy has one note: "No running vacancy is counted, and saving the change emails no company."
- `alreadyCredited.text`, for example "310 credits already made for 25 workers of 3 companies, from 01-Dec-2026 to 26-Dec-2026, were worked out with the old minimum wage. Nothing is posted automatically: staff settle them by hand." A statutory late notice's ends "… were worked out under the old rates; the late-notice warning says how they are settled."
- `statutoryMoney.notEstimated[]`, for example "Employee PF: a wage ceiling change isn't in this figure.", "Employer ESIC: no lines last month, so its change isn't in this figure.", "The category is off before this change, so last month has no lines to start from: what switching it on costs isn't in this figure." or "There is no earlier version to compare with, so no money is worked out."
- `minimumWageMoney.notes[]`, for example "No minimum wage was in force before on 01-Apr-2027, so no change per day is worked out; the vacancies below the new rate are still counted.", "2 Piece Rate vacancies are not quoted. Piece Rate gets no top-up while its switch is Off: such days go on the below-minimum-wage list instead.", "Only the first 200 vacancies by vacancy code are quoted; 3 more are not." or, on a late notice, "1 vacancy ended before 26-Dec-2026: no change per day."
- A change notice's `lastSummary`: "Queued 4 emails; 1 affected company has no active owner to email.", "No running vacancy is affected: no company to tell.", "The change was cancelled before its notice went out.", "No company had been told." (a withdrawn notice when nobody had been told), or while PENDING "Queued 3 emails; 1 failed and will be tried again." A run that failed for a company and then met the change's withdrawal ends DONE, without "will be tried again": "Queued 2 emails; 1 failed; the change was withdrawn meanwhile, so no other company was told." A reminder left unfinished is closed with "Closed: the change was withdrawn before the reminder finished." or "Closed: the change started before the reminder finished."

**What to build** (screens: [docs/payroll-ui-guide.md](payroll-ui-guide.md) P2 and P4, plus the minimum wage screen and the new change-notices screen; files: [docs/frontend-atw-admin-changes.md](frontend-atw-admin-changes.md) §1.8). **No mockup shows step 2d yet**: the setup mockup still marks the statutory counts and notices "Coming later (Phase 2)".
1. **Label maps (P0-4):** `sourceKind`, `noticeKind` and the notice `status` (PENDING, DONE).
2. **Minimum wage form (P1-17):** the date from tomorrow (India date); for a Super Admin only, a "Late government notice" option that allows today or earlier and makes the reason required; an optional reason otherwise (at most 500 characters). "Preview" shows `changes`, `rateBefore` → `rateAfter`, the `warnings` as yellow notices that never block, and the impact box; "Save" sends the same body. Say on the confirm step that saving emails the owners of the affected companies. Show the 400, 403, 409 and 422 texts as sent.
3. **Minimum wage list and history (P1-17):** a "Late notice" tag from `lateNotice`, the `reason`, and on a late notice the rate it replaced (`replacesRateId`). "Switch off" only on an ACTIVE rate whose date is after today, with a confirm (the companies told get a "withdrawn" email); no "Switch on" on an INACTIVE rate. Bulk status: show each `failures[].reason` next to its row.
4. **Statutory (P2) and Payroll Settings (P4) previews (P1-5):** an impact box from `impact`: the scope, the counts on `countedOn`, the top companies, `statutoryMoney` on a statutory change (with `notEstimated`), `alreadyCredited.text` on a late notice, and the notes. When `companiesNotified` is true, say on the confirm step that saving emails the owner of each company counted, and that cancelling a future change emails a "withdrawn" notice. Show the figures as sent: never add them up.
5. **Change notices (P1-18, new, read-only):** a list with the two filters, newest first: the title, the notice kind, "Late government notice" when `lateNotice` is true, the date, the status, `companiesNotified` and `lastSummary`. A row opens the detail with `recipients[]`, only for an admin who also has `company.view` (the detail shows the owners' emails; 403 otherwise). No action buttons: the server sends, reminds and retries by itself.

**On Azure dev (V87 and V88 deployed 27 Dec 2026, revision 0000087):**
- V87 adds three columns to the minimum wage rates, with three CHECKs: every existing rate reads `lateNotice: false`, with no `reason` and no `replacesRateId`. V88 adds the two change-notice tables and the email template `PAYROLL_CHANGE_NOTICE`. Neither changes an existing row.
- **The emails are real.** Every statutory save or cancel, every save or cancel of a setting that tells companies, and every minimum wage save or switch-off emails the owners of the test companies with running vacancies, through the real mail provider (ZeptoMail). Make such changes there only when that is meant, and check the change-notices list for who was told.
- The reminder job runs every day at 09:00 India time. Changes saved before the deploy told nobody, so they get no reminder, and cancelling one emails nobody.
- The notices need no new Azure setting: the switch `ATW_CHANGE_NOTICES_ENABLED` is on unless set to false (the change notices rule above).
- Since the deploy, the current minimum wage screen gets a 422 for a rate dated today or earlier, for switching a rate back on, and for switching off a rate that has started. Ship P1-17 soon.

### 1.13 Step 2e (V89): moving running vacancies to a newer Pay Structure version, and breaking a lock

Step 2e (Flyway V89) gives a Super Admin a tool for the locked pay terms of **running** vacancies (PUBLISHED, with an end date on or after the change's date). There are two kinds of change, each from a future date: a **move** puts one vacancy, or every running vacancy of a type, on a newer ACTIVE version of its Pay Structure; a **lock break** sets 1 to 20 company values of one vacancy, on its own version, inside that version's limits. Each has a preview that saves nothing, and a saved change can be cancelled before its date. **Built and tested 27 Dec 2026 (V89, V90); on Azure dev since 27 Dec 2026 (PR #51, revision 0000089).** Build against this section; the new endpoints and fields answer on Azure dev now. A server before V89 answers 404 `NOT_FOUND` "No such endpoint" to the 6 endpoints, and its pay terms answer has none of the new fields.

**It removes and renames nothing, adds no permission and breaks no current screen.** It adds 6 endpoints, all Super Admin only; new fields on the vacancy pay terms (A-10); a sentence at the end of the Activate message (A-40); and a fourth change notice `sourceKind`, VACANCY_PAY_CHANGE. Add the new codes to the label maps (atw-admin P0-4): the period `status` (ENDED, IN_FORCE, SCHEDULED), the `changeKind` values MOVE and LOCK_BREAK, the change's `scope` (VACANCY, TYPE) and `status` (SAVED, CANCELLED), the row `outcome` (CHANGE, SKIP), the 9 skip reasons, the 8 value change reasons, and VACANCY_PAY_CHANGE.

**The rule** (plan `docs/payroll-redesign-plan.md` D11 and §18 AW; AW-1 to AW-4 are the owner's answers):
- **From a future date, never back.** `effectiveFrom` is tomorrow or later (India date), any day of the month. The days before it keep the old terms, and nothing already credited changes: only one period pays on a given day, the latest one that has started.
- **Periods are only added after the last one.** `effectiveFrom` must be after the start of the vacancy's latest period. When a change from that date or later is already saved, pick a later date or cancel that change first.
- **Payroll terms only.** The Pay Structure version and the company values change. The vacancy's own fields (pay rate, shift, dates) and its `payValues` (what the company chose at publish) don't: read the values in force from the pay terms (A-10).
- **A move** goes to an ACTIVE version of the same Pay Structure, with a higher version number, that starts on or before `effectiveFrom`. Scope VACANCY moves one vacancy. Scope TYPE moves every running vacancy of the version's type, with or without workers; the ones that can't move are skipped, each with its reason.
- **Which company values a move keeps ("keep real choices", AW-1).** A value carries over when the company really chose it (it differs from the old version's default), the new version still lets the company set it (its lower limit is below its upper one), it is in the same unit (the same calculation method, and for an Other Extra Pay the same event), and it is inside the new limits. Otherwise the new version's default applies. Overtime Pay's "starts after" hours follow the same rule on their own. `valueChanges` lists each value that changes, and why.
- **A lock break** sets only company choices: a value whose lower limit is below its upper one, or Overtime Pay's "starts after" hours when their range is open, inside the version's limits. To go outside them, activate a new version and move the vacancy. Festival Pay is never set on a vacancy (since step 2f each festival sets its own multiplier, §1.15). Every value not sent stays as it is. The pay terms answer says which values are `breakable`, with their limits.
- **The checks (AW-2).** The new terms are quoted on `effectiveFrom`, as at publish. A legal limit (Bonus, EL), overtime allowed with no Overtime Pay, or overtime out of reach **blocks** the vacancy. A minimum wage failure blocks only when the change causes it: when the current terms fail it on that day too, it is a warning (the automatic top-up pays the difference). A Piece Rate quote has no minimum wage check, so this rule never applies to a Piece Rate vacancy. The gross pay cap works as at publish: over the cap is a block while `GROSS_PAY_CAP_ENFORCEMENT` is BLOCK and a warning while it is WARN; a designation that can't be found, or a vacancy over its cap while that setting has no value on the date, is a block; a designation with no cap isn't checked. A value that goes down, Overtime hours that go up, a component dropped (unless its value was 0) or a unit change only adds a warning: lowered pay is never refused.
- **Who is told (AW-3).** A save emails the owner of each company with a changed vacancy, through step 2d's change notices (§1.12): a `CHANGE` notice right after the save, a `REMINDER` 3 days before `effectiveFrom` (none when the change starts within those 3 days) and a `WITHDRAWN` notice when it is cancelled. The email lists the change, never its reason: the reason is internal, kept for the audit trail. Workers are not messaged (there is no worker app or SMS template yet): the save records the workers assigned today to each changed vacancy, to tell later.
- **Cancel (AW-4).** A saved change can be cancelled before its date, with a reason. Its periods are deleted (they never paid anything); the change stays, CANCELLED, with who cancelled it, when and why. A change whose date has come can't be cancelled: make a new change instead. When a later change is saved for one of its vacancies, cancel that one first.
- **A save runs every check again**, so a vacancy the preview showed as changing can be skipped at save. One save is one transaction (all of it or nothing), and saves and cancels run one at a time. In a type move, a vacancy whose pay terms changed meanwhile is skipped (`CHANGED_WHILE_SAVING`); when that leaves nothing, and for one vacancy, the save answers 409 (preview again).
- **Backfilled vacancies** (`quoteSnapshot: {"backfilled": true}`, V73) can be moved and broken like any other.

**Before and after:**

| What | Before (V88) | After (V89) |
|---|---|---|
| Vacancy pay terms (A-10), each period | `{id, effectiveFrom, changeKind, reason, changedBy, createdAt, payStructureVersionId, versionNo, values[], quoteSnapshot}`; `changeKind` always PUBLISH | Adds `effectiveTo`, `status` and `changeId`. MOVE and LOCK_BREAK periods appear after a Super Admin's change |
| Vacancy pay terms (A-10), each value | `{componentId, name, value, unitLabel, startsAfterHours}` | Adds `companyMin`, `companyMax`, `startsAfterMin`, `startsAfterMax` and `breakable` |
| Activate (A-40), `message` | "Daily v3 activated from 01-Feb-2027. Running vacancies keep their version." | "Daily v3 activated from 01-Feb-2027. Running vacancies keep their version. Use Move to a newer version on a vacancy's pay terms to move them." |
| Change notices (§1.12), `sourceKind` | STATUTORY_VERSION, PAYROLL_SETTING, MINIMUM_WAGE_RATE | Also VACANCY_PAY_CHANGE, in the filter and the rows |
| Move one running vacancy, or every running vacancy of a type | None | **New:** `POST /admin/payroll/vacancies/pay-terms/move/preview` and `POST /admin/payroll/vacancies/pay-terms/move` |
| Break a vacancy's lock | None | **New:** `POST /admin/payroll/vacancies/{vacancyId}/pay-terms/break-lock/preview` and `POST /admin/payroll/vacancies/{vacancyId}/pay-terms/break-lock` |
| Read or cancel a saved change | None | **New:** `GET /admin/payroll/vacancies/pay-terms/changes/{changeId}` and `POST /admin/payroll/vacancies/pay-terms/changes/{changeId}/cancel` |

**The six endpoints** (all Super Admin only: anyone else gets 403 `ACCESS_DENIED` "You do not have permission to perform this action". A body that fails its own validation gets its 400 first, even from a non-Super Admin):

**Move preview, `POST /admin/payroll/vacancies/pay-terms/move/preview`**
- Body (`MovePayTermsRequest`): `{scope, vacancyId, payStructureVersionId, effectiveFrom, reason}`.
  - `scope` (required): VACANCY or TYPE.
  - `vacancyId`: the vacancy, for VACANCY only. Leave it out for TYPE.
  - `payStructureVersionId` (required): the version to move to: the `versionId` of an ACTIVE version in A-27, or `draft.versionId` in the answer of A-40.
  - `effectiveFrom` (required): the first day of the new terms, `yyyy-MM-dd`.
  - `reason`: not needed for the preview (at most 500 characters).
- Saves nothing. Returns the preview (below).
- Checked in this order: the scope and `vacancyId` fit together (400); `effectiveFrom` is tomorrow or later (422); the version exists (404), is ACTIVE and starts on or before `effectiveFrom` (422); for VACANCY, the vacancy has pay terms (404) and runs on `effectiveFrom` (422). A vacancy that can't move (already on that version or a newer one, on another Pay Structure, a date not after its latest period, a block) is not an error in a preview: it is a SKIP row.

```json
{"scope": "VACANCY", "vacancyId": "b0000000-0000-0000-0000-000000000001", "payStructureVersionId": "f0000000-0000-0000-0000-000000000003", "effectiveFrom": "2027-02-01"}
```

**Move, `POST /admin/payroll/vacancies/pay-terms/move`**
- The same body, with `reason` required (at most 500 characters; trimmed, and blank counts as none).
- Runs every check of the preview again and saves, in one transaction: one new period per changed vacancy from `effectiveFrom` (`changeKind` MOVE, with the reason, the admin, the complete values and the new terms' quote), one change naming every changed and skipped vacancy, and the workers to tell. Returns the result (below).
- Refused, besides the preview's errors: no `reason`, or `effectiveFrom` not after today (422, both reported together); for VACANCY, the vacancy's skip, as a 422 on the field to fix; for TYPE, "Nothing to move" (422) when no vacancy can move; 409 when the pay terms changed while saving.

```json
{"scope": "TYPE", "payStructureVersionId": "f0000000-0000-0000-0000-000000000003", "effectiveFrom": "2027-02-01", "reason": "Moving to the new allowances of version 3"}
```

**Lock break preview, `POST /admin/payroll/vacancies/{vacancyId}/pay-terms/break-lock/preview`**
- Body (`BreakLockRequest`): `{effectiveFrom, reason, values[]}`.
  - `effectiveFrom` (required): the first day of the new values.
  - `reason`: not needed for the preview (at most 500 characters).
  - `values[]` (required, 1 to 20): `{componentId, value, startsAfterHours}`, one per value to change. `componentId` (required): the value's `componentId` in the pay terms. `value` (required; 0 or more, at most 4 decimals): the new value; to change only Overtime Pay's hours, send its current value. `startsAfterHours` (optional, 0 to 24): Overtime Pay's new "starts after" hours; leave it out to keep the current hours.
- Saves nothing. Returns the preview (below), with `kind` LOCK_BREAK, `scope` VACANCY, no `target`, and one row on the vacancy's own version.
- A value that can't be set is a 422 with `fieldErrors` on `values[i].componentId`, `values[i].value` or `values[i].startsAfterHours` (texts below). A date not after today, a vacancy not running on the date, and new terms that can't be quoted are 422s too. 404 when the vacancy has no pay terms. A date not after the vacancy's latest period's start, or a block, is a SKIP row in the preview, and a refusal at save.

```json
{"effectiveFrom": "2027-02-01", "values": [{"componentId": "e0000000-0000-0000-0000-000000000004", "value": 45.5}, {"componentId": "e0000000-0000-0000-0000-000000000003", "value": 2, "startsAfterHours": 2}]}
```

**Lock break, `POST /admin/payroll/vacancies/{vacancyId}/pay-terms/break-lock`**
- The same body, with `reason` required.
- Runs every check again and saves, in one transaction, one new period on the vacancy's version from `effectiveFrom` (`changeKind` LOCK_BREAK), one change and the workers to tell. The companies are told as for a move. Returns the result (below).
- Refused, besides the preview's errors: no `reason`, or `effectiveFrom` not after today (both reported together); `effectiveFrom` not after the vacancy's latest period's start, or a change already saved from that date or later (422 on `effectiveFrom`); a block (422, one field-less entry per block); 409 when its pay terms changed while saving.

```json
{"effectiveFrom": "2027-02-01", "reason": "Company agreed a higher night shift allowance", "values": [{"componentId": "e0000000-0000-0000-0000-000000000004", "value": 45.5}]}
```

**One saved change, `GET /admin/payroll/vacancies/pay-terms/changes/{changeId}`**
- Returns the change (below). An unknown id gives 404 "No pay terms change <changeId>."
- There is **no list of changes**. The `changeId` comes from a MOVE or LOCK_BREAK period of the pay terms (A-10), from the save's answer, or from a VACANCY_PAY_CHANGE change notice's `sourceId` (§1.12). A cancel deletes the change's periods, so after it only the change notices still name the change.

**Cancel, `POST /admin/payroll/vacancies/pay-terms/changes/{changeId}/cancel`**
- Body (`CancelPayChangeRequest`): `{reason}`: required (blank gives 422), at most 500 characters (longer gives 400).
- Only a SAVED change whose `effectiveFrom` is after today. Its periods are deleted, the change is kept with `status` CANCELLED, and the companies told about it get a "withdrawn" email. Returns the change.
- Checked in this order: the reason (422); the change exists (404); it isn't cancelled already, its date hasn't come, and no later change is saved for one of its vacancies (422).

```json
{"reason": "Saved with the wrong date"}
```

**The preview** (`PayChangePreviewResponse`, from both previews): `{kind, scope, effectiveFrom, target, impact, money, toChange, skipped, workersToNotify, skippedByReason[], vacancies[], vacanciesCut, notes[]}`.
- `kind`: MOVE or LOCK_BREAK. `scope`: VACANCY or TYPE (a lock break is always VACANCY).
- `target` (a move only; left out for a lock break): `{payStructureVersionId, vacancyType, versionNo, versionEffectiveFrom}`, the version moved to.
- `impact`: step 2d's block (§1.12), with only `{countedOn, scope, vacancies, workers, companies, companiesNotified, topCompanies[], notes[]}`. It counts the vacancies that would change (not the skipped ones), their workers assigned today and their companies, on `countedOn` (the change's `effectiveFrom`). `companiesNotified` is always true. `scope` is "The running vacancies whose pay terms this change moves or whose lock it breaks". It has no money block: the money is in `money`.
- `money`: `{companyBillChangePerDay, workerWagesChangePerDay, vacanciesQuoted, vacanciesNotQuoted, notes[]}`.
  - `companyBillChangePerDay` (with GST) and `workerWagesChangePerDay`: the change per day for all the changing vacancies together, at 2 decimals; above 0 is more money, below 0 less. Each quoted vacancy adds its quote on `effectiveFrom` with the new terms minus its quote with its current terms, times the workers assigned to it today (a Salary quote is for a month, so it is divided by the quote's days in the month). A vacancy with no worker today adds nothing. Both are left out when no vacancy was quoted.
  - `vacanciesQuoted` and `vacanciesNotQuoted`: only the first 200 changing vacancies by vacancy code are quoted; a Piece Rate vacancy (its quote is one shift making one piece) and a vacancy whose current terms can't be quoted are left out too. The two always add up to `toChange`.
  - Per day only: how many days each vacancy still runs is not worked out. `notes[]` says how the figures were made and what was left out.
- `toChange` and `skipped`: how many vacancies would change and how many are skipped, counting every vacancy, not only the listed rows. `workersToNotify`: the different workers assigned today to the vacancies that would change.
- `skippedByReason[]`: `{reason, count}` for each skip reason with at least one vacancy, in the order of the table below; empty when nothing is skipped.
- `vacancies[]`: the rows (below), at most 200: the changing ones first, then the skipped ones, each by vacancy code. `vacanciesCut` is true when rows were left out.
- `notes[]`: today always "Saving runs every check again and saves only the vacancies that still pass." and "Workers aren't messaged yet (no worker app or SMS template): saving records the workers to tell."

A move preview for one vacancy:

```json
{"kind": "MOVE", "scope": "VACANCY", "effectiveFrom": "2027-02-01", "target": {"payStructureVersionId": "f0000000-0000-0000-0000-000000000003", "vacancyType": "DAILY", "versionNo": 3, "versionEffectiveFrom": "2027-01-15"}, "impact": {"countedOn": "2027-02-01", "scope": "The running vacancies whose pay terms this change moves or whose lock it breaks", "vacancies": 1, "workers": 8, "companies": 1, "companiesNotified": true, "topCompanies": [{"companyId": "c0000000-0000-0000-0000-000000000001", "companyName": "Acme Packaging Pvt Ltd", "vacancies": 1, "workers": 8}], "notes": ["Counts are the vacancies published and running on or after 01-Feb-2027 and the workers assigned to them today."]}, "money": {"companyBillChangePerDay": 151.04, "workerWagesChangePerDay": 120.00, "vacanciesQuoted": 1, "vacanciesNotQuoted": 0, "notes": ["Per day: each quoted vacancy's cost quote on 01-Feb-2027 with the new terms minus the quote with its current terms, times the workers assigned to it today (a Salary quote is for a month, so it is divided by the quote's days in the month). A vacancy with no worker today adds nothing. The company bill includes GST. The workers' wages count only the pay lines the Pay Structure counts as wages: a change to any other line doesn't move them."]}, "toChange": 1, "skipped": 0, "workersToNotify": 8, "skippedByReason": [], "vacancies": [{"vacancyId": "b0000000-0000-0000-0000-000000000001", "vacancyCode": "VAC0000123", "companyId": "c0000000-0000-0000-0000-000000000001", "companyName": "Acme Packaging Pvt Ltd", "workers": 8, "fromVersionNo": 1, "toVersionNo": 3, "outcome": "CHANGE", "valueChanges": [{"componentId": "e0000000-0000-0000-0000-000000000005", "name": "Shift Allowance", "unitLabel": "(₹ per shift)", "before": 30, "after": 45, "reason": "NEW_DEFAULT"}], "blocks": [], "warnings": []}], "vacanciesCut": false, "notes": ["Saving runs every check again and saves only the vacancies that still pass.", "Workers aren't messaged yet (no worker app or SMS template): saving records the workers to tell."]}
```

**A vacancy row** (`PayChangeVacancyRow`, in both previews and both saves): `{vacancyId, vacancyCode, companyId, companyName, workers, fromVersionNo, toVersionNo, outcome, skipReason, skipText, valueChanges[], blocks[], warnings[]}`.
- `companyName`: "(company not found)" when the company can't be found. `workers`: the workers assigned to it today.
- `fromVersionNo`: the version of its latest period (left out when it has none). `toVersionNo`: the version of the new terms: the version moved to, or for a lock break its own.
- `outcome`: CHANGE (it gets a new period from `effectiveFrom`) or SKIP (it stays as it is). `skipReason` and `skipText` are sent on a SKIP only.
- `valueChanges[]`: the values that change (below); empty when the vacancy was skipped before its values were worked out.
- `blocks[]`: what refuses the new terms; filled only on a SKIP with `skipReason` BLOCKED.
- `warnings[]`: what the checks allow but the admin should know: the quote's warnings, the minimum wage and gross pay cap warnings, and one per value that lowers pay for the current workers. They never block.

**A value change** (`PayValueChange`): `{componentId, name, unitLabel, before, after, startsAfterBefore, startsAfterAfter, reason}`.
- `name` and `unitLabel` (for example "(×)" or "(₹ per night shift)") come from the version in force from `effectiveFrom` (for a dropped component, from the version before).
- `before`: the value before the change (left out for a new component). `after`: the value from `effectiveFrom` (left out for a dropped one).
- `startsAfterBefore` and `startsAfterAfter`: Overtime Pay's "starts after" hours before and after; left out for every other component.
- `reason` (NEW_DEFAULT, OUT_OF_LIMITS and NOW_FIXED also explain a change of Overtime Pay's hours; when the value and the hours both change, the value's reason is given):

| `reason` | Means |
|---|---|
| NEW_DEFAULT | The vacancy's value was not a real company choice (it was the old version's default, or a value the company couldn't set), so the new version's default applies |
| OUT_OF_LIMITS | A real company choice outside the new version's limits: the new default applies |
| UNIT_CHANGED | The component is now worked out in another unit (another calculation method, or an Other Extra Pay paid for another event): a value never crosses a unit change, so the new default applies |
| NOW_FIXED | The company could set it before; the new version fixes it, so its fixed value applies |
| FIXED_VALUE_CHANGED | A value the company can set in neither version has another fixed value in the new one |
| NEW_COMPONENT | The new version has a component the old one didn't have (or had switched off): its default applies |
| DROPPED | The new version no longer has the component (removed or switched off), so it is no longer paid |
| BROKEN | A Super Admin set it for this one vacancy (a lock break), inside the version's limits |

**The skip reasons** (`skipReason`, with its `skipText`; for one vacancy the save is refused with the same text instead):

| `skipReason` | Why | `skipText` |
|---|---|---|
| NOT_RUNNING | It no longer runs on the date, or its details can't be read | "It isn't running any more." |
| NO_PAY_TERMS | It has no pay terms (it was never published) | "It has no locked pay terms." |
| ALREADY_ON_VERSION | A move: its latest period is already on the target version, or a newer one | "Already on Daily version 3." or "On version 4, newer than 3." |
| OTHER_STRUCTURE | A move: its pay terms use another Pay Structure (another vacancy type) | "Its pay terms use another Pay Structure." |
| DATE_NOT_AFTER_CURRENT | Its latest period, the one saved at publish, starts on or after the date | "Its pay terms start on 01-Feb-2027: pick a later date." |
| CHANGE_ALREADY_SCHEDULED | Its latest period is a saved move or lock break that starts on or after the date | "A change from 15-Feb-2027 is already saved: pick a later date, or cancel that change first." |
| BLOCKED | The new terms fail a check (the rule above) | The `blocks`, joined with "; " |
| QUOTE_REFUSED | A move: the new terms can't be quoted (the values don't fit the version, or some setup is missing on that date) | The quote's problems, joined with "; " |
| CHANGED_WHILE_SAVING | A type move's save: its pay terms changed between the preview and the save | "Its pay terms changed while saving." |

**The result** (`PayChangeResultView`, from both saves): `{changeId, kind, scope, effectiveFrom, changed, skipped, skippedByReason[], vacancies[], vacanciesCut, companiesToNotify, workersToNotify, notes[]}`.
- `changeId`: the saved change; each new period names it as its `changeId`.
- `changed`, `skipped`, `skippedByReason[]`, `vacancies[]` and `vacanciesCut`: as in the preview, after the save's own checks.
- `companiesToNotify`: the companies of the changed vacancies. `workersToNotify`: the different workers recorded to tell.
- `notes[]`: two lines: "Company owners are emailed about the change and reminded 3 days before 01-Feb-2027." (or, when the change starts within those 3 days, "Company owners are emailed about the change. It starts within 3 days, so no reminder follows."; or, while the server's change-notice switch is off, "Company owners aren't emailed: change notices are switched off.") and "Workers aren't messaged yet: 85 workers are recorded to tell." ("1 worker is recorded to tell." for one).

A type move's result (trimmed: its 11 CHANGE rows, listed first, are left out):

```json
{"changeId": "9a000000-0000-0000-0000-000000000001", "kind": "MOVE", "scope": "TYPE", "effectiveFrom": "2027-02-01", "changed": 11, "skipped": 1, "skippedByReason": [{"reason": "ALREADY_ON_VERSION", "count": 1}], "vacancies": [{"vacancyId": "b0000000-0000-0000-0000-000000000002", "vacancyCode": "VAC0000124", "companyId": "c0000000-0000-0000-0000-000000000001", "companyName": "Acme Packaging Pvt Ltd", "workers": 6, "fromVersionNo": 3, "toVersionNo": 3, "outcome": "SKIP", "skipReason": "ALREADY_ON_VERSION", "skipText": "Already on Daily version 3.", "valueChanges": [], "blocks": [], "warnings": []}], "vacanciesCut": false, "companiesToNotify": 4, "workersToNotify": 85, "notes": ["Company owners are emailed about the change and reminded 3 days before 01-Feb-2027.", "Workers aren't messaged yet: 85 workers are recorded to tell."]}
```

**The change** (`PayChangeView`, from the GET and the cancel): `{id, kind, scope, vacancyType, vacancyId, payStructureVersionId, versionNo, effectiveFrom, reason, changedBy, createdAt, vacanciesChanged, vacanciesSkipped, workersToNotify, status, cancelledAt, cancelledBy, cancelReason, details}`.
- `vacancyType`: the pay type of the vacancies it changes. `vacancyId`: for scope VACANCY only. `payStructureVersionId` and `versionNo`: the version moved to; left out for a lock break.
- `reason`: as typed; internal, never emailed. `changedBy`: `{id, name, userType}` of the Super Admin who saved it ("System" when no admin is recorded). `createdAt`: when it was saved.
- `vacanciesChanged`, `vacanciesSkipped` and `workersToNotify`: the counts saved with it.
- `status`: SAVED or CANCELLED. `cancelledAt`, `cancelledBy` and `cancelReason` are sent only on a cancelled change.
- `details`: `{changed[], skipped[]}`, with every vacancy (not cut at 200):
  - `changed[]`: `{vacancyId, vacancyCode, companyId, fromVersionId, fromVersionNo, toVersionId, toVersionNo, workers, valueChanges[], warnings[]}`: the version before and the version from the date (the same one for a lock break), the workers assigned when it was saved, and the value changes and warnings, as saved.
  - `skipped[]`: `{vacancyId, vacancyCode, companyId, reason, text}`: the skip reason and its text, as the save showed them.

```json
{"id": "9a000000-0000-0000-0000-000000000002", "kind": "LOCK_BREAK", "scope": "VACANCY", "vacancyType": "DAILY", "vacancyId": "b0000000-0000-0000-0000-000000000001", "effectiveFrom": "2027-02-01", "reason": "Company agreed a higher night shift allowance", "changedBy": {"id": "a0000000-0000-0000-0000-000000000001", "name": "Demo Admin", "userType": "ADMIN"}, "createdAt": "2026-12-27T09:30:00Z", "vacanciesChanged": 1, "vacanciesSkipped": 0, "workersToNotify": 8, "status": "SAVED", "details": {"changed": [{"vacancyId": "b0000000-0000-0000-0000-000000000001", "vacancyCode": "VAC0000123", "companyId": "c0000000-0000-0000-0000-000000000001", "fromVersionId": "f0000000-0000-0000-0000-000000000002", "fromVersionNo": 2, "toVersionId": "f0000000-0000-0000-0000-000000000002", "toVersionNo": 2, "workers": 8, "valueChanges": [{"componentId": "e0000000-0000-0000-0000-000000000004", "name": "Night Allowance", "unitLabel": "(₹ per night shift)", "before": 30, "after": 45.5, "reason": "BROKEN"}], "warnings": []}], "skipped": []}}
```

**The errors to show.** Show `error.message` as sent. Put each `fieldErrors[]` entry next to its field, and the entries with no `field` at the top of the dialog (P0-1):
- **400 `VALIDATION_ERROR`** "Request validation failed", from the body's own checks, with `fieldErrors` on `scope`, `payStructureVersionId`, `effectiveFrom`, `values` (empty, or more than 20), `values[i].componentId`, `values[i].value` (missing, below 0, or more than 15 digits before the decimal point or 20 after it), `values[i].startsAfterHours` (outside 0 to 24) or `reason` (over 500 characters). Also the service's own 400, with no `fieldErrors`: "Send vacancyId for scope VACANCY, and none for scope TYPE." An unknown code in the body (for example `"scope": "ALL"`) gives 400 `MALFORMED_REQUEST` "Request body is missing or malformed" (§9.1).
- **422 `BUSINESS_RULE_VIOLATION`**. One problem is both the `message` and the only `fieldErrors` entry; several get a headline as the `message` and one entry each:
  - `reason`: "Enter a reason: it is saved with the change." (a save or a cancel without one). A save with no reason and a date not after today gets both, with the message "The change has 2 problems. Fix them and try again."
  - `effectiveFrom`: "Pick a date from tomorrow (28-Dec-2026) or later: a pay terms change never starts today or earlier."; on a save that crossed midnight, "It is now 28-Dec-2026: pick a date from tomorrow (29-Dec-2026) or later."; before the version's own date, "Daily version 3 starts on 15-Jan-2027: pick that date or later."; and, for one vacancy, the two date skips of the table above.
  - `payStructureVersionId`: "Daily version 4 is a draft: activate it first."; and, for one vacancy, "Already on Daily version 3.", "On version 4, newer than 3." or "Its pay terms use another Pay Structure."
  - No field: "This vacancy isn't running on 01-Feb-2027: it ends before then, or it is no longer published." A blocked vacancy, saved on its own, gets one entry per block, with the message "The change can't be saved: 2 problems. Fix them and try again." when there are several.
  - A type move with nothing to move: "Nothing to move: none of the 12 running Daily vacancies can move to version 3 from 01-Feb-2027." ("Nothing to move: no Daily vacancy is running on 01-Feb-2027." for none, "Nothing to move: the one running Daily vacancy can't move to version 3 from 01-Feb-2027." for one), with one field-less entry per skip reason, such as "11 vacancies already on version 3 or a newer one." or "1 vacancy with a change already saved from 01-Feb-2027 or later." The other endings are "no longer running", "with no pay terms", "on another Pay Structure", "with pay terms starting on or after 01-Feb-2027", "blocked by a check on the new terms", "that can't be quoted on the new terms" and "changed while saving".
  - A lock break's values, on `values[i].componentId`, `values[i].value` or `values[i].startsAfterHours` (the texts below), with the message "The lock break has 2 problems. Fix them and try again." when there are several.
  - Cancel, no field: "This change is already cancelled.", "This change started on 01-Feb-2027, so it can't be cancelled: make a new change instead." and "A later change is saved for VAC0000123, VAC0000124: cancel it first." (at most 10 codes, then "and N more").
- **409 `CONFLICT`**: "The vacancy's pay terms changed while you were saving. Preview again." (one vacancy, a move or a lock break) or "Every vacancy's pay terms changed while you were saving. Preview again." (a type move). Keep the dialog and what was typed, run the preview again, and let the admin save again.
- **404 `RESOURCE_NOT_FOUND`**: "This vacancy has no pay terms: it is not published, or it doesn't exist.", "No Pay Structure version f0000000-0000-0000-0000-000000000009." and "No pay terms change 9a000000-0000-0000-0000-000000000009."
- **403 `ACCESS_DENIED`** for anyone who isn't a Super Admin, and **401 `UNAUTHENTICATED`** when not signed in.

**The lock break's value texts** (422; component and limit names and amounts change):
- `values[i].componentId`: "e0000000-0000-0000-0000-000000000001 is not on this vacancy's Pay Structure." (no component of its version has that id); "Shift Allowance is switched off in this vacancy's Pay Structure version, so it can't be set."; "Basic Pay can't be set for one vacancy: only company choices outside the Pay Rate Breakup can (see "breakable" in the vacancy's pay terms)." (a Pay Rate Breakup line, or a component with no value); "Shift Allowance is sent twice."; "Festival Pay isn't set on a vacancy: each company festival sets its own multiplier (Payroll → Festivals)." (since step 2f); "Overtime Pay is fixed by the Pay Structure, so it can't be changed for one vacancy."
- `values[i].value`: "Night Allowance can have at most 4 decimals."; "Night Allowance must be between ₹30 and ₹60. To go outside them, activate a new Pay Structure version and move the vacancy."; "Overtime Pay is fixed at 2×." (a new value for a component whose only open choice is its hours); "That is the current value." (the value and the hours both unchanged).
- `values[i].startsAfterHours`: "Only Overtime Pay has “starts after” hours."; "Overtime starts after 1 h, fixed by the Pay Structure."; "Overtime must start after 1 to 3 hours."

**The other new server texts** (names, dates and amounts change):
- A row's `warnings[]`:
  - "Its current terms are already below the minimum wage on 01-Feb-2027, so this isn't refused: the automatic top-up pays its workers the difference. Raise the pay rate to clear it."
  - "Gross pay per day (1450.00) exceeds this designation's maximum daily gross pay cap (1400.00). Allowed because GROSS_PAY_CAP_ENFORCEMENT is WARN." (while it is BLOCK, the first sentence alone is a block).
  - "This lowers Night Allowance for the vacancy's current workers: 45 → 30 (₹ per night shift).", "This lowers pay for the vacancy's current workers: Overtime Pay starts after 2 h instead of 1 h." and, when its value wasn't 0, "This may lower pay for the vacancy's current workers: Shift Allowance is dropped." Every unit change warns too, whether the number goes up or down: "This may change Night Allowance for the vacancy's current workers: its unit changes, 30 (₹ per night shift) → 5 (%)." A lower value and a unit change add ", and it starts after 2 h instead of 1 h" before the full stop when Overtime's hours go up as well.
- A row's `blocks[]` that only step 2e adds: "This vacancy's designation can't be found, so its gross pay cap can't be checked." and "No value for “Gross pay cap enforcement” on 01-Feb-2027." The other blocks are the cost quote's, as at publish.
- `money.notes[]`: the "Per day: …" note (in the example above); "Not in these figures: Overtime Pay (per overtime hour), paid per event rather than per day (see each vacancy's value changes)." (the changed components paid per overtime hour, week-off day, festival day or cancelled worker-day); "1 Piece Rate vacancy is not in the figures: a Piece Rate quote is for one shift making one piece, so its change per day isn't worked out." ("3 Piece Rate vacancies are not in the figures: …"); "Only the first 200 changing vacancies by vacancy code are quoted; 12 more are not."; "1 vacancy could not be quoted on its current terms and is left out of the figures. VAC0000125: <the quote's problem>" (for several: "3 vacancies could not be quoted on their current terms and are left out of the figures. The first: …"); "No vacancy would change, so there is no money to work out."
- The change notice (§1.12) of a move: `title` "Pay terms change: Daily Pay Structure version 3", with the lines "Your vacancies move to the Daily Pay Structure version 3." and "Company values stay where version 3 still allows them; otherwise its defaults apply." Of a lock break: `title` "Pay terms change: VAC0000123", with one line per value, such as "Night Allowance: 30 → 45.5 (₹ per night shift)" and "Overtime Pay starts after: 1 h → 2 h". The email's subject is "Anytime Work: Pay terms change: Daily Pay Structure version 3 from 1 Feb 2027" ("Reminder: " or "Withdrawn: " in front). The email lists the company's changed vacancies, never the reason.

**What to build** (screens: [docs/payroll-ui-guide.md](payroll-ui-guide.md) P6 and P1; files: [docs/frontend-atw-admin-changes.md](frontend-atw-admin-changes.md) §1.9 and P1-19). **The setup mockup v3.5 shows "Move to a newer version" and "Break a lock" on the `terms` screen, with a blue "New in step 2e" badge** (`?shot=terms-move-preview`, `?shot=terms-change`). Where it differs from the server (UI guide P6, "Differs from the mockup"; atw-admin §1.9), follow this section.
1. **Label maps (P0-4):** the codes listed at the top of this section.
2. **Vacancy pay terms (P1-8):** each period's `status` and `effectiveTo`; MOVE and LOCK_BREAK periods with their `reason` and `changedBy`; for a Super Admin, a link from a period's `changeId` to the saved change.
3. **Move and Break a lock (P1-19, Super Admin only):** "Move to a newer version" on the pay terms, and "Break a lock" when a value of the last period is `breakable`. Each opens a dialog: the inputs, "Preview" (the impact box, `money`, the counts, the rows with their value changes, warnings, blocks and skip texts, and the notes), then "Save" with a required reason. Show every figure and text as sent; never work money out in the browser.
4. **The type move (P1-19):** from Pay Structures, after Activate (a recommendation for the place): move every running vacancy of the type to that version, with the same preview.
5. **The saved change and Cancel (P1-19):** the change's fields and `details`; "Cancel" only on a SAVED change whose `effectiveFrom` is after today, with a required reason.
6. **Change notices (P1-18):** VACANCY_PAY_CHANGE in the `sourceKind` map and filter.

**On Azure dev (V89 and V90 deployed 27 Dec 2026, revision 0000089):**
- V89 adds the tables `vacancy_pay_change` and `vacancy_pay_change_worker`, a column on the pay terms periods naming the change that added them, and VACANCY_PAY_CHANGE to the change notices' sources. It changes no existing row: every existing period stays a PUBLISH period with no `changeId`. V90 only adds two indexes.
- **The emails are real** (ZeptoMail). Every move or lock break saved there, and every cancel, emails the owners of the test companies whose vacancies it changes. Try them only on test data, and read the change notices list to see who was told. No worker is messaged.
- The reminders come from step 2d's daily job (09:00 India time). The notices need no new Azure setting (the switch `ATW_CHANGE_NOTICES_ENABLED`, §1.12).
- On a server before V89, the 6 endpoints answer 404 `NOT_FOUND` "No such endpoint", the pay terms answer has no `status`, `effectiveTo`, `changeId`, limits or `breakable`, and the Activate message ends at "Running vacancies keep their version." Treat a period with no `status` as a server before V89: show no status and no Move or Break buttons (a recommendation).

### 1.14 The deduction fix (V96): a deduction belongs to one vacancy assignment, with dates, preview and stop

Built and tested 29 Dec 2026 (V96), **on Azure dev since 29 Dec 2026, revision 0000093**. Plan §18 AX. Contract: [docs/payroll-api.md](payroll-api.md)
§6.2; screen guidance: [docs/payroll-ui-guide.md](payroll-ui-guide.md) §7 "Deductions".

Why: deductions used to be the worker's at a company, with no dates. A canteen charge made on one vacancy kept being
taken on the worker's next vacancy at the same company, a recurring one never ended, a one-time one the deduction
limits cut short lost its rest, and there was no way to stop one. Pay is credited at check-out and a Daily day goes to
the wallet at once, so a deduction can only come out of pay credited after it is made.

**Breaking (create, bulk, every response):**

| Where | Before | Now |
|---|---|---|
| C-43 `POST /admin/deductions` body | `companyId`, `workerId` required, `vacancyApplicationId` optional | `vacancyApplicationId` **required** (the worker's row on the vacancy, `id` in `GET /admin/vacancies/{vacancyId}/applications`); `companyId` and `workerId` are gone (ignored if sent). It must be an active row, else 422 |
| C-43 body, new | — | `deductFrom` (date, optional: today, or the vacancy's first day when it starts later; today or later, inside the vacancy's dates) and `deductUntil` (date, optional, recurring only; up to the vacancy's last day) |
| C-44 `POST /admin/deductions/bulk` | `companyId` + `targets: [{workerId, vacancyApplicationId?}]`; a failure's `id` = `workerId` | `targets: [{vacancyApplicationId}]` (no `companyId`); `deductFrom`/`deductUntil` shared; a failure's `id` = the target's **`vacancyApplicationId`** |
| Every `DeductionResponse` (C-42, C-43, C-45, C-46) | `appliedAt` | renamed **`fullyRecoveredAt`** |

**Added (nothing to remove):**
- Response fields: `vacancyId`, `vacancyCode`, `deductFrom`, `deductUntil`, `status` (`PENDING_APPROVAL`, `REJECTED`,
  `STOPPED`, `SCHEDULED`, `ACTIVE`, `RECOVERED`, `ENDED`, `NOT_RECOVERED`), `totalDeducted`, `amountRemaining`
  (one-time only; null for recurring), `stoppedAt`, `stoppedByAdminId`, `stopReason`.
- `POST /admin/deductions/preview` (`deduction.create`): the create body; answers `{vacancyApplicationId, vacancyCode,
  deductFrom, deductUntil, needsApproval, fromDayAlreadyCredited, notes[]}` without saving. Show `notes` as sent.
- `POST /admin/deductions/{id}/stop` (`deduction.create`): body `{reason}` (required, up to 500). Allowed while
  `PENDING_APPROVAL`, `SCHEDULED` or `ACTIVE`; what was already taken stays taken.
- List (C-42): filters `vacancyApplicationId` and `vacancyId`; sort key `deductFrom`; **default sort `createdAt,desc`**
  (there used to be none).
- New 422s: "The deduction's dates don't fit." with one `fieldErrors` entry per problem (`deductFrom`,
  `deductUntil`); "This worker's assignment to VAC… has ended, so there is no pay left to deduct from."; the four
  stop refusals; "This deduction was stopped on …, so it can't be approved or rejected." New 404: "Vacancy assignment
  not found".

**Behaviour changes the screen should explain:**
- A one-time deduction the limits cut short is carried to the next worked days until fully recovered (`status`
  `ACTIVE` with `amountRemaining` > 0 until then). If the worker leaves first, it shows `NOT_RECOVERED` with the
  amount never collected; it does not block the exit.
- A recurring deduction is taken on each worked day from `deductFrom` to `deductUntil` (or until the worker leaves);
  a day not worked isn't charged and a day cut short isn't made up.

**Existing deductions on Azure dev at the V96 deploy:** each is linked to an assignment and given `deductFrom` = the
day it was made. One no assignment could be found for, or a one-time one the old code had marked used although the
limits had cut it, is shown `STOPPED` with a `stopReason` saying why. On a server before V96 the two new endpoints
answer 404 "No such endpoint" and the response has `appliedAt` and no `status`.

It adds 2 admin operations (preview and stop) and removes none.

### 1.15 Step 2f (V97): company festivals and Festival Pay

Built and tested 29 Dec 2026 (V97), **on Azure dev since 30 Dec 2026, revision 0000094**. Plan §18 AY. Contract: [docs/payroll-api.md](payroll-api.md)
§6.16 (and "Changes in step 2f"); screen guidance: [docs/payroll-ui-guide.md](payroll-ui-guide.md) P9.

Why: Festival Pay used to be a pay option on each vacancy, but nothing knew which days were festivals, so it was never
paid, and a skipped festival was an absence. Now each company has a festival calendar, and each festival sets its own
multiplier.

**It removes and renames nothing.** It adds 5 endpoints and 2 permission codes, produces the `FESTIVAL_WORK` credit
type, and adds an anomaly type and a change-notice source. Add the new codes to every label map that looks a code up
(atw-admin P0-4): `FESTIVAL_OUTSIDE_LIMITS`, the change notice `sourceKind` FESTIVAL, the festival `scope` (ALL, SITE,
VACANCY), `status` (ACTIVE, DELETED) and history `action` (ADDED, CHANGED, DELETED).

**The five endpoints** (`/api/v1/admin/payroll/festivals`):

| Method and path | Permission | What it does |
|---|---|---|
| `GET /` | `payroll.view_festivals` or `payroll.manage_festivals` | The list: filters `companyId`, `from`, `to`, `status`; sort `festivalDate` (default, ascending), `name`, `multiplier`, `createdAt`, `updatedAt` |
| `GET /{id}` | the same | One festival: `{festival, coveredVacancies, history}` |
| `POST /` | `payroll.manage_festivals` | Add: `{companyId, date, name, multiplier, scope, siteIds, vacancyIds}`; answers `{festival, changed, coveredVacancies, warnings}` |
| `PUT /{id}` | `payroll.manage_festivals` | Change (the same body; the company can't change); `changed: false` when nothing differed |
| `DELETE /{id}` | `payroll.manage_festivals` | Delete (kept as `DELETED`, with its history) |

The rules (all 422 `BUSINESS_RULE_VIOLATION` with `fieldErrors`): dated tomorrow or later (India time); changed or
deleted only until the day before; multiplier at least 1 and inside the Festival Pay limits of every vacancy it covers
(the message names them, nothing is clamped); no vacancy covered by two active festivals on one date. A covered
vacancy whose Festival Pay is switched off only adds a `warnings` entry.

**Behaviour changes the screens should reflect:**
- **Credits (§7):** a worked festival gets its day credit plus a `FESTIVAL_WORK` credit of (multiplier − 1) × the
  day's pay. Show the type in the credits filter and list (label "Festival work"). On a festival that is also a
  week-off, only the higher of the two extras is credited.
- **Attendance (§3):** a festival is a day off. No absence is recorded and it never counts toward auto-exit; a Salary
  worker is paid it (`SALARY_DAY`) whether or not they come; leave on it draws no Earned Leave. With Manual week-off
  approval, a worked festival on a week-off opens the `WEEK_OFF_WORK` approval only when the week-off extra pays more.
  Such an approval can also appear after the check-in, when the festival of a day checked in before its date began is
  deleted or lowered: the approvals list just shows it as pending. No attendance endpoint or field changed.
- **Anomalies (§7):** `FESTIVAL_OUTSIDE_LIMITS`, "No Festival Pay for {name} on {date}: its multiplier {m}× is outside
  the Festival Pay limits of the vacancy's pay terms that day ({lower}× to {upper}×). Pay it by hand if it is owed."
- **Change notices (§1.12):** each add, change and delete emails the company owner; the list shows them with
  `sourceKind` FESTIVAL (no reminder, no WITHDRAWN).
- **Vacancy form (§4):** the pay options (A-8) answer Festival Pay with `editable: false` and a new `note` field
  (null on every other option): show the note read-only. A `payValues` entry for Festival Pay is refused on create,
  update and publish ("Festival Pay isn't set on a vacancy: each company festival sets its own multiplier (Payroll →
  Festivals)."), and so is a lock break that sends it. The cost preview shows it at the default with the range.
  `V97` deleted the Festival Pay picks already saved on vacancies.

On a server before V97 the five endpoints answer 404 "No such endpoint", the pay options have no `note` and still mark
Festival Pay editable.

It adds 5 admin operations and removes none.

### 1.16 Step 2c (V98): month-end rounding

Built and tested 30 Dec 2026 (V98), **on Azure dev since 30 Dec 2026, revision 0000096**. Plan §18 AZ. Contract: [docs/payroll-api.md](payroll-api.md) §3, §5, §6.4, §6.5
(and "Changes in step 2c"); screen guidance: [docs/payroll-ui-guide.md](payroll-ui-guide.md) P10.

Why: the reports rounded every month figure up to the paisa on its own, so a pay slip's rows could miss its gross by a
paisa and its net was never a whole rupee. Now each worker's month at each company is rounded once (plan rule P), the
net goes up to the next rupee as its own Round off line, and "Close fully" freezes the figures and posts a `ROUNDING`
credit so the month's credits add up to the net (ATW pays the paise).

**It removes and renames nothing, and no request changes.** Responses only gain fields; the month totals' amounts
change. Add the new codes to every label map (atw-admin P0-4): the credit type `ROUNDING` (label "Rounding"), the
figures status (`PROVISIONAL` "Provisional", `FINAL` "Final", `CLOSED_BEFORE_ROUNDING` "Closed before rounding") and
the setting's choices (`UP_TO_RUPEE`, `PAISA`).

**New fields:**

| Response | New fields |
|---|---|
| Pay slip (C-40) | `figuresStatus`, `netBeforeRounding`, `roundOff`, `companies[]` = `{companyId, companyName, figuresStatus, netRounding, gross, netBeforeRounding, roundOff, net}` |
| Salary sheet row (C-41) | `figuresStatus`, `netBeforeRounding`, `roundOff` |
| ECR / ESIC row (C-42) | `figuresStatus` |
| Month close view, every action's answer (§6.4) | `figuresStatus`, and once frozen `rounding` = `{workers, roundOff, roundingCredits, roundingTotal}` |
| Payroll Settings | the 28th key `MONTH_END_NET_ROUNDING` ("Month-end net rounding", group Billing, CHOICE `UP_TO_RUPEE` / `PAISA`, changes only from a 1st) |

`netBeforeRounding` and `roundOff` are left out (`null`) on a salary sheet row that is `CLOSED_BEFORE_ROUNDING` (a
month fully closed before step 2c, which keeps its old figures), and on a pay slip only when **every** company's month
closed before step 2c: a slip mixing such a company with a `FINAL` one is `CLOSED_BEFORE_ROUNDING` yet sends them.
Hide the rows when the fields are absent, not by reading `figuresStatus`.

**Behaviour changes the screens should reflect:**
- **Pay slip and salary sheet:** under the earnings and deductions, show "Net before rounding", then "Round off", then
  the net (`totalNet`), and a "Provisional" badge while `figuresStatus` is `PROVISIONAL` (the figures can still
  change until the month is fully closed). The earnings rows now add up to `totalGross` exactly. Plan Example 4's
  adjustment row shows −248.14 (it was −248.13).
- **Pending and Released stay the money credited:** until "Close fully" they don't hold the round off, so with each
  other they can differ from `totalNet` by up to a rupee. Show them as sent.
- **Month close:** "Close fully" now also freezes the figures and posts the `ROUNDING` credits, in one go. After it,
  show the `rounding` summary ("42 workers rounded, round off ₹21.37, paid by ATW") **(recommendation)**.
- **Credits list, pay slip `lineItems`, earning calendar:** `ROUNDING` credits appear (dated the month's last day,
  `RELEASED`, no lines; `jobType` `ROUNDING` in the calendar, after the day's other rows). A negative one is "to
  recover".
- **Statutory components:** every rate row's rounding now reads "No rounding (to the paisa)" (`NONE`).

On a server before V98 none of these fields come and `ROUNDING` never appears: treat a missing `figuresStatus` as the
old behaviour (no Round off line).

It adds no admin operation and removes none.

### 1.17 Wallet v1 (V99, V100): the worker wallet

Built in wallet slices 1 and 2 (V99) and slice 3 (V100). **On Azure dev since 30 Dec 2026** (PR #60).
Contract: [docs/wallet-api.md](wallet-api.md); screens: [docs/wallet-ui-guide.md](wallet-ui-guide.md); Postman:
[postman/ATW-Wallet.postman_collection.json](../postman/ATW-Wallet.postman_collection.json).

Why: since step 1i a credit can be Released, but nothing let the worker have that money. Wallet v1 shows each worker's
pay (Released, Pending, Trial pay) and lets an admin ask for a withdrawal **on the worker's behalf**; finance then pays
it **by hand** in the bank portal and records the bank's UTR. The wallet keeps no copy of pay: it reads payroll every
time. **Available = Released − withdrawals on their way (`REQUESTED`, `PROCESSING`) − withdrawals paid (`PAID`).**

**Nothing breaks.** No endpoint, field or code is removed or renamed. It adds:

| What | Details |
|---|---|
| 18 endpoints under `/api/v1/admin/wallet` | A worker's wallet, Earnings and withdrawals; the withdrawal quote and request; the finance queue, one withdrawal, and its six actions (processing, paid, failed, returned, reject, cancel); the settings list, history, schedule and cancel; the workers-below-zero list (wallet-api.md §4) |
| 3 permission codes, granted to no role | `wallet.view`, `wallet.withdraw`, `wallet.payout` (§10.1) |
| Super Admin only | Scheduling and cancelling a wallet setting change (§10.3) |
| Error codes | `WITHDRAWAL_ALREADY_OPEN` (409), `BELOW_MINIMUM_WITHDRAWAL` (422), `INSUFFICIENT_BALANCE` (422), `BANK_NOT_VERIFIED` (422), `AMOUNT_NOT_ENOUGH_FOR_CHARGE` (422), `SAME_ADMIN_NOT_ALLOWED` (422), `DUPLICATE_UTR` (409), `WALLET_SETTING_NOT_CONFIGURED` (500), `CORRECTION_MAKES_BALANCE_NEGATIVE` (422) (§9.1) |
| 3 wallet settings | Minimum withdrawal (starts at ₹1.00), Free withdrawals per month (4), Charge per extra withdrawal (₹0.00), dated like the Payroll Settings |

**Two existing attendance endpoints change, additively (slice 3):**
- Both correction previews (`POST .../corrections/preview` and `GET /approvals/{approvalId}/correction-preview`)
  gain **`balanceImpact`**: `{availableNow, change, availableAfter, blocked, message}`, rupees with 2 decimals. It is
  left out when the correction doesn't lower what the worker can withdraw (`docs/attendance-api.md` §3.9).
- Approving a correction (`POST /approvals/{approvalId}/approve`), and a correction submit that approves itself, can
  now answer **422 `CORRECTION_MAKES_BALANCE_NEGATIVE`** when posting it would take the worker's Available below zero
  (or further below it). Nothing is saved. Show the message as sent; it names the amounts. Only pay already Released
  counts: a correction of a Pending Salary month or of Held trial pay is never refused, nor one that raises pay.

**Rules the screens must reflect:**
- A worker has at most one open withdrawal. The charge applies after the month's free withdrawals (India calendar
  month) and is taken **out of** the amount: the bank sends amount − charge.
- **Two-person rule:** the admin who asked for a withdrawal can't take it further (take to bank, paid, failed,
  returned, reject), a Super Admin neither. They may cancel it while it is `REQUESTED`.
- Every action on a withdrawal sends its `version`; a stale one is 409 `CONFLICT`.
- The full bank details of a withdrawal need the existing `workers.view_bank_details`; otherwise they are masked.
- Automatic payroll postings (late-notice arrears, the month-end adjustment, a month or exit release) are never
  refused and may take a worker below zero. Such workers are on the workers-below-zero list, and every new
  withdrawal of theirs is refused until pay covers it.
- No SMS or email is sent; there is no worker app, payout provider or bulk bank file yet (wallet-api.md §11).

The uniform module's charges are still not taken from the wallet: v1 doesn't read them.

### 1.18 Steps 2g and 2h (V101): the minimum-wage report and Cancellation Compensation

Built and tested 30 Dec 2026 (plan §18 BA and BB), simple versions to grow later. Step 2g needs no migration; step 2h
is V101. Contracts: [docs/payroll-api.md](payroll-api.md) §6.1, §6.5 (`GET /min-wage`), §6.17 and
[docs/vacancy-api.md](vacancy-api.md) §5.4. Postman: the "Minimum-wage report" and "Cancellation Compensation"
folders of `ATW-Payroll` and the "Cancel or shorten" folder of `ATW-Vacancy`.

**Nothing breaks.** No endpoint, field or code is removed or renamed. Two messages change wording (an earlier
`endDate` on `PUT /vacancies/{id}` and deleting a published vacancy now point to the shorten and cancel), and
`PUT /vacancies/{id}` on a `CANCELLED` vacancy is now refused (422). It adds:

| What | Details |
|---|---|
| Step 2g: 1 endpoint | `GET /api/v1/admin/payroll/reports/min-wage?month=yyyy-MM[&companyId=]`: per company and vacancy, the workers, days topped up to the minimum wage, the top-up total and Piece Rate days below it (`payroll.view_reports`) |
| Step 2g: 2 credit-list filters | `toppedUp` and `belowMinimumWage` on `GET /api/v1/admin/payroll/credits` |
| Step 2g: a fixed description | `belowMinimumWage` means "a Piece Rate day below the minimum wage with no top-up (switch Off)"; it was described wrongly before |
| Step 2h: 2 vacancy endpoints | `POST /api/v1/admin/vacancies/{id}/cancellation/preview` and `POST /api/v1/admin/vacancies/{id}/cancellation` (`vacancy.cancel`) |
| Step 2h: 4 payroll endpoints | `GET /api/v1/admin/payroll/cancellation-compensations` (list), `GET .../{id}`, `GET .../awaiting-payment-by-company` (`payroll.view_reports`) and `POST .../{id}/void` (Super Admin only) |
| Permissions | No new code. `vacancy.cancel` (seeded by V47) is used for the first time and is granted to no role: give it in Roles |
| A status now written | `CANCELLED` on a vacancy, `VACANCY_CANCELLED` on a booking (cancel before the first day) |
| Pay Structures | Cancellation Compensation can't be made inactive any more (422 with the reason); the form rules send `canBeInactive: false` and `cannotBeInactiveTitle` "Cancellation Compensation is always charged" for it |

**Rules the screens must reflect:**
- **Preview, then confirm.** The confirm sends the preview's `fingerprint`, who at the company asked (`requestedBy`,
  required) and a `requestId` the screen makes once per dialog (a UUID). On **409 `CONFLICT`** the figures changed
  (a window's time passed, a worker joined or left): preview again and show the new figures. The same `requestId`
  again returns the first result with `alreadyConfirmed: true`.
- **A started day is kept** (its check-in has opened), so a shorten can't go before it and a cancel ends the vacancy
  after it. Show the preview's `notes` as they are.
- **Never compute money** in the browser: each share and the total come from the API. The amount never changes after
  the confirm; a Super Admin can void a charge awaiting payment, with a reason.
- **Nothing is emailed** (to the company or the workers) and nothing is paid yet: charges stay `AWAITING_PAYMENT`
  until billing and the wallet handle them.
- **The minimum-wage report has no drill-down yet.** The two credit-list filters list one worker's credits
  (`vacancyApplicationId`); they are per credit, so a corrected day shows more than once.

### 1.19 Vacancy hardening (V102, 2 Jan 2027): current and history lists, EXPIRED, one booking per day

Built and tested 2 Jan 2027 (plan §18 BC). Contract: [docs/vacancy-api.md](vacancy-api.md) (the note at the top, §3.1,
§5.1 `GET /` and `PUT /{id}` item 6, §5.2). Postman: "List Vacancies" in `ATW-Vacancy` has a (disabled) `scope`.

**One behaviour change can affect a current screen:** `GET /api/v1/admin/vacancies` with no `status` and no `scope`
now returns only `DRAFT` and `PUBLISHED` vacancies. A screen that must see every status sends `scope=ALL`. Nothing is
removed; the never-used status `COMPLETED` is renamed `EXPIRED`.

| What | Details |
|---|---|
| New list parameter | `scope`: `CURRENT` (DRAFT, PUBLISHED; the default when neither `scope` nor `status` is sent), `HISTORY` (EXPIRED, CANCELLED), `ALL`. Both `scope` and `status` sent: both apply |
| A status renamed and now written | `COMPLETED` → `EXPIRED`, set by the nightly job after the end date once the last check-out has closed and payroll has settled every booking |
| Booking end reasons now written | `VACANCY_ENDED` (the vacancy expired) and `VACANCY_CANCELLED` (a cancelled vacancy's kept day is over), both by the nightly job; neither raises a refill signal |
| New 422 refusals | `PUT /vacancies/{id}`: extending an end date that has passed, or any edit of an `EXPIRED` vacancy. `POST /vacancies/{id}/applications/assign`: a worker with another active booking that shares a day, or every working day left is a festival |
| Reworded messages | The trial-fit message says "(week-off and festival days not counted)" |
| Permissions | None new |

**Rules the screens must reflect:**
- **Two tabs on the vacancy list:** Current (default) and History (`scope=HISTORY`).
- **An `EXPIRED` vacancy is read-only,** like a cancelled one: hide Edit, Cancel and Shorten.
- **Don't offer a later end date once the end date has passed:** the server refuses it; create a new vacancy instead.
- **Show the assign refusal as it comes:** it names the other vacancy and the dates that clash.
- **Festivals are days off** in the trial fit, the "working day left" check and the Cancellation Compensation's first
  removed day. Nothing to compute in the browser.

---

## 2. Breaks at the deploy

What the current atw-admin (dev-test) hits on deploy day. Exact files and lines are in [docs/frontend-atw-admin-changes.md](frontend-atw-admin-changes.md).

| # | atw-admin screen | What happens after the deploy | Fix |
|---|---|---|---|
| 1 | Daily attendance: "Approve Day" and "Approve Units" | 404: both endpoints are removed | Decide each decision with A-3, A-4 or A-5 (§3.2) |
| 2 | Attendance approval badges and pending counters (daily, monthly register, modals) | Empty: `approvalStatus`, `approvalReason` and `unitsApprovalStatus` are gone | Read `approvals[]` (§3.3) |
| 3 | Daily report "approval status" filter | Ignored: the `approvalStatus` parameter is gone, so the list is unfiltered | Use the approvals queue, A-1 |
| 4 | Attendance settings: grace range | 404: it came from the removed payroll-rates API, behind the deleted `payroll_rate.view` | Read `GRACE_PERIOD_MIN_MINUTES` and `GRACE_PERIOD_MAX_MINUTES` from `GET /admin/payroll/settings` (§6.5) |
| 5 | Vacancy → Field Config | The GET now hits `GET /admin/vacancies/{id}` and gives 400 "Invalid value for parameter 'id'". The PUT gives 404. | Delete the screen, its route and its menu entry (§4.1) |
| 6 | Vacancy create and edit | Removed pay fields are dropped without an error. `payValues` is never sent, so every vacancy gets the Pay Structure defaults. `overtimeAllowed: true` on Piece Rate gives 422. A trial in the other type's unit gives 400. | Rebuild the pay section from the pay options (§4) |
| 7 | Vacancy view: cost preview and publish snapshot | "N/A" everywhere: every field it reads was removed | Show `quote` (C-17) and the locked pay terms (A-10) |
| 8 | Payroll → Configuration (4 tabs) | 404 on every call; its permission codes are deleted | Delete it and build the four Payroll Setup screens (§6) |
| 9 | Payroll credits list: Gross column | "N/A": `grossEarning` is now `grossAmount` | C-34 |
| 10 | Credit detail | Gross and every split show "N/A": `basic`, `hra`, `employeePf` and the rest are gone | `earnings[]`, `statutory[]` and `deductions[]` (C-35) |
| 11 | Credits type filter | `creditTypes=TRIAL` or `creditTypes=FESTIVAL` gives 400 "Invalid value for parameter 'creditTypes'" | Use the new types, and `trial=true` for trial credits (C-34) |
| 12 | Sweep result dialog | Prints "[object Object]": the result is now an object | Show the Retry now result (C-33) |
| 13 | Payslip, salary sheet and ECR/ESIC totals | "N/A": those totals were removed | Use the new totals and lists (§7.4) |
| 14 | Deductions: create, single and bulk | 400 `VALIDATION_ERROR`: `deductionTypeId` is required | Pick the type from A-15 (§8) |
| 15 | Deductions list sorted by type | 400 "Cannot sort by 'deductionType'. Allowed fields: amount, approvalStatus, createdAt, recurring" | Drop that sort (§8) |
| 16 | Deductions type filter | Ignored: `types` is gone, so the list is unfiltered | Use `deductionTypeIds` (§8) |
| 17 | Menu entries and buttons gated on deleted permission codes | Hidden for staff. The new codes are held by no role yet. | §10 |
| 18 | Credits, anomalies, reports, month close | Empty right after the deploy: all payroll rows are deleted by design | The nightly job re-credits them at 01:00; to see them sooner, one admin presses Retry now once (§12) |

Step 1i (V82) breaks the credits screen and month close once more: the list of its changes is in §1.8.

Step 2a-2 (V84) removes and renames nothing. Its new codes show blank, or throw in a filter, until the label maps have them: the subject `CORRECTION` and four anomaly types (§1.9).

Step 2d (V87, V88; built and tested 26 Dec 2026, on Azure dev since 27 Dec 2026, revision 0000087) removes and renames nothing either, but since its deploy the current minimum wage screen gets 422 for a rate dated today or earlier, for switching a rate back on and for switching off a rate that has started, and bulk status lists those ids in `failures` (§1.12).

Step 2e (V89; on Azure dev since 27 Dec 2026, revision 0000089) removes and renames nothing and breaks no current screen: the vacancy pay terms answer only gains fields, and the Activate message gains a sentence. Since the V89 deploy, a change-notices screen built for step 2d can get rows with the new `sourceKind` `VACANCY_PAY_CHANGE`: add it to the label map first (§1.13).

Step 2c (V98) removes and renames nothing and breaks no current screen: the reports' totals only change amount (nets are whole rupees now) and gain fields; add `ROUNDING` and the figures statuses to the label maps (§1.16).

Wallet v1 (V99, V100) removes and renames nothing and breaks no current screen. The correction previews gain `balanceImpact`, and approving a correction (or a submit that approves itself) can now answer 422 `CORRECTION_MAKES_BALANCE_NEGATIVE`: a screen that shows `error.message` for any 422 already handles it (§1.17).

The deduction fix (V96; on Azure dev since 29 Dec 2026, revision 0000093) **breaks the current deduction create and bulk calls**: without `vacancyApplicationId` they get 400 `VALIDATION_ERROR`, and a screen reading `appliedAt` shows nothing (it is `fullyRecoveredAt` now). Ship the §1.14 changes now.

---

## 3. Attendance and approvals

Screens:
- Existing: Daily attendance, Monthly register, Company settings and the attendance modals.
- New: the Approvals queue and the Attendance day.
- Mockup: [docs/payroll-operations-mockup.html](payroll-operations-mockup.html), screens `aq`, `day`, `daily`, `reg` and `entry`.

### 3.1 New values

| Enum | Values | Note |
|---|---|---|
| Decision `status` | PENDING, APPROVED, SELF_APPROVED, SYSTEM_APPROVED, REJECTED, CANCELLED | SYSTEM_APPROVED means approved by the system on billing day, by the nightly job since step 1h-4 (§1.7). CANCELLED means replaced by a newer request before anyone decided it. |
| Decision `subject` | MANUAL_ENTRY, FORGOTTEN_CHECKOUT, LATE_ARRIVAL, NORMAL_DAY, OVERTIME, WEEK_OFF_WORK, UNITS, CORRECTION | NORMAL_DAY and UNITS are new. CORRECTION is new in step 2a-2: a correction request for a day already credited to payroll (§1.9) |
| Day `status` | PRESENT, ON_LEAVE_PAID, ABSENT_EXCUSED, ABSENT_UNEXCUSED, WEEK_OFF | WEEK_OFF (an unworked week-off) is new |
| `entryMethod` | ONLINE_PUNCH, MANUAL, SYSTEM_DERIVED | unchanged |
| Company approval modes | AUTO, MANUAL | unchanged values; there is now a 4th mode, `normalDayApprovalMode` |

Old values to new:

| Old `approvalStatus` | New |
|---|---|
| NOT_REQUIRED | no decision of that subject in `approvals[]` |
| PENDING_APPROVAL | PENDING |
| APPROVED | APPROVED |
| SELF_APPROVED | SELF_APPROVED |

| Old `approvalReason` | New `subject` |
|---|---|
| MANUAL_ENTRY | MANUAL_ENTRY |
| FORGOTTEN_CHECKOUT | FORGOTTEN_CHECKOUT |
| LATE_ARRIVAL_MANUAL_MODE | LATE_ARRIVAL |
| OVERTIME_MANUAL_MODE | OVERTIME |
| WEEK_OFF_WORK_MANUAL_MODE | WEEK_OFF_WORK |

The old `unitsApprovalStatus` becomes the `approvals[]` entry with subject UNITS.

**The decision object.** `AttendanceApprovalResponse` appears in `approvals[]`, in `approvalHistory[]` and as the queue item's `approval`:

```json
{
  "id": "aa000000-0000-0000-0000-000000000001",
  "attendanceId": "ad000000-0000-0000-0000-000000000001",
  "subject": "OVERTIME",
  "status": "APPROVED",
  "requestedAt": "2026-12-22T13:45:00Z",
  "requestedMinutes": 75,
  "approvedMinutes": 60,
  "decidedBy": {"id": "ab000000-0000-0000-0000-000000000002", "name": "Ops Admin B", "userType": "ADMIN"},
  "decidedAt": "2026-12-23T05:10:00Z",
  "overdue": false
}
```

- All fields: `id, attendanceId, subject, status, requestedBy, requestedAt, requestedMinutes, approvedMinutes, requestedUnits, approvedUnits, enteredCheckInAt, enteredCheckOutAt, decidedBy, decidedAt, rejectReason, supersededAt, overdue`.
- `requestedBy` is left out when the worker's own punch or the system opened the decision.
- Which fields belong to which subject:
  - `requestedMinutes` and `approvedMinutes`: OVERTIME only.
  - `requestedUnits` and `approvedUnits`: UNITS only.
  - `enteredCheckInAt` and `enteredCheckOutAt`: MANUAL_ENTRY only.
  - CORRECTION (since step 2a-2): none of them. Its details are in the queue item's `correction` (A-1).
- `overdue` is true when the decision has been pending for 24 hours or more.
- `supersededAt` is set when a newer request replaced this one.
- **Actor objects** (`requestedBy`, `decidedBy` here; `changedBy`, `createdBy` and `activatedBy` elsewhere):
  - Shape: `{id, name, userType}`, where `userType` is ADMIN, SYSTEM or COMPANY.
  - The system is `{"name": "System", "userType": "SYSTEM"}`, with no `id`.

### 3.2 Removed

**R-1 `POST /admin/attendance/{attendanceId}/approve`** (body `{editedCheckOutAt}`)
- Replaced by:
  - A-3 `POST /admin/attendance/approvals/{approvalId}/approve`;
  - A-4 `.../reject`;
  - A-5 `POST /admin/attendance/approvals/bulk-approve`.
- How the flow changes:
  - Approval is no longer one status on the day. A day has `approvals[]`: one decision per subject, each with its own status.
  - Take the `id` of a PENDING decision from `approvals[]`, or from the queue (A-1). Then approve or reject that decision.
  - `editedCheckOutAt` is now `checkOutAt`. It is accepted only on a FORGOTTEN_CHECKOUT decision.
  - **Maker-checker:** the approver must be a different admin from the one who made the request.
    - Exception: the admin who flagged a forgotten check-out may approve it.
  - There is now a Reject, which always needs a reason.
  - The response is the queue item (the A-1 item shape), not the day. Fetch A-6 again to show the whole day.

**R-2 `POST /admin/attendance/{attendanceId}/units/approve`**
- Replaced by the same endpoints, used on the decision with subject UNITS.
- Approve can lower the count with `approvedUnits`. Reject pays 0 units.

### 3.3 Changed

**C-1 `GET /admin/attendance/settings/{companyId}`** (`attendance.view`)
- The response adds `normalDayApprovalMode` (AUTO or MANUAL).
- For a company with no settings of its own:
  - the overtime mode is now **MANUAL** (it was AUTO);
  - the other three modes are AUTO.

```json
{"companyId": "c0000000-0000-0000-0000-000000000001", "graceMinutes": 10, "lateArrivalApprovalMode": "AUTO", "overtimeApprovalMode": "MANUAL", "weekOffWorkApprovalMode": "AUTO", "normalDayApprovalMode": "MANUAL", "effectiveFrom": "2026-12-24", "companyOverride": true}
```

**C-2 `PUT /admin/attendance/settings/{companyId}`** (Super Admin only, unchanged)
- The body adds an optional `normalDayApprovalMode`. If you leave it out, the mode in force is kept.
- A change still takes effect from the next day.
- If `graceMinutes` is outside the platform range: 400 "graceMinutes must be between <min> and <max> minutes (platform-configured range)."
- Where to read the range:
  - from `GET /admin/payroll/settings`, keys `GRACE_PERIOD_MIN_MINUTES` and `GRACE_PERIOD_MAX_MINUTES` (permission `payroll.setup_view`);
  - not from the removed payroll-rates API.
- What normal-day MANUAL means: every on-time check-in opens a NORMAL_DAY decision, and the day is credited only after it is decided.

**C-3 `GET /admin/attendance/{id}`, C-4 `POST /admin/attendance/{vacancyApplicationId}/check-in`, C-5 `POST /admin/attendance/{vacancyApplicationId}/check-out`**
- Permissions: C-3 needs `attendance.view`; check-in and check-out need `attendance.record`.
- **Response `AttendanceResponse`:**
  - Removed: `approvalStatus`, `approvalReason`, `approvedByAdminId`, `approvedAt`.
  - Added:
    - `checkOutPrefilled`: true when `checkOutAt` is a system stand-in (the shift end, or the moment the assignment ended);
    - `approvals[]`.
  - `status` can be WEEK_OFF.
- Check-in and check-out stay multipart, with the fields `file`, `latitude`, `longitude`, `mockLocation` (default false) and `deviceId`.
- **Decisions opened by punches:**
  - Check-in, late, with the late-arrival mode MANUAL: LATE_ARRIVAL.
  - Otherwise, check-in with the normal-day mode MANUAL: NORMAL_DAY.
  - Check-in on a week-off with the week-off-work mode MANUAL: also WEEK_OFF_WORK.
  - Check-out that records overtime, with the overtime mode MANUAL: OVERTIME.
- **New errors:**

| Code | When | Message |
|---|---|---|
| 422 `CHECK_IN_CLOSED` | A check-in outside every shift's check-in window. Nothing is saved. | "Check-in is closed now: a shift's check-in opens <N hours before it starts, or: at its start> and closes when it ends. The next check-in opens at <HH:mm on d MMM yyyy>." |
| 422 `CHECK_OUT_CLOSED` | A check-out at or after the day's closing time. **The day is still flagged as a forgotten check-out**, although the call failed. The same answer comes when the hourly job has already flagged a running assignment's latest day and its FORGOTTEN_CHECKOUT decision is still pending. | "Check-out for the shift of <d MMM yyyy> closed at <time>. The day is flagged as a forgotten check-out with the check-out at the shift end (<time>); an approver may move it earlier." |
| 422 `CHECK_OUT_CLOSED` | A check-out after the assignment ended | "This assignment ended at <time>, so it takes no more check-outs. The shift of <date> is flagged as a forgotten check-out with the check-out at <time>; an approver may move it earlier." |
| 422 `BUSINESS_RULE_VIOLATION` | No open check-in to close, and the assignment has ended or its latest day has no forgotten check-out still waiting for a decision (for example, that flag was decided) | "No open check-in to check out of on this assignment." When the assignment ended, " (it ended at <time>)" comes before the full stop. |

- **What to do:**
  - Replace the status and reason badge with the list of the day's decisions.
  - Mark a pre-filled check-out.
  - Treat `CHECK_OUT_CLOSED` as "flagged for approval": reload the day, which now waits in the queue as FORGOTTEN_CHECKOUT.

**C-6 `POST /admin/attendance/manual-entry`, C-7 `POST /admin/attendance/{attendanceId}/forgotten-checkout`, C-8 `POST /admin/attendance/{attendanceId}/units`**
- Permissions: C-6 and C-8 need `attendance.manual_entry`; C-7 needs `attendance.mark_forgotten_checkout`.
- All three return `ManualAttendanceResponse`: `{row, recordedBy, approvalHistory[], adjustments[]}`.
  - `approvedBy` is removed.
  - `approvalHistory[]` is added: every decision ever opened on the day, replaced ones included, oldest first.
  - `adjustments[]` is unchanged: `{id, fieldName, oldValue, newValue, changedBy, reason, createdAt}`. When an approver moves a forgotten check-out earlier, it is logged here with `fieldName: "check_out_at"`.
  - `row` (`AttendanceReportRowResponse`):
    - Removed: `approvalStatus`, `approvalReason`, `unitsApprovalStatus`.
    - Added:
      - `credited`: true means the day is credited to payroll and locked;
      - `approvals[]`: the day's current decisions.
    - `status` can be WEEK_OFF.
    - All row fields now: `id, vacancyApplicationId, workerId, workerCode, workerName, attendanceDate, status, entryMethod, checkInAt, checkOutAt, checkOutPrefilled, overtimeMinutes, bulkEntry, unitsCompleted, credited, approvals`.

*C-6, manual entry.* The request is unchanged: `{vacancyApplicationId, attendanceDate, checkInAt, checkOutAt?}`.
- **What it opens:**
  - A MANUAL_ENTRY decision with the entered times.
  - It replaces the day's FORGOTTEN_CHECKOUT, LATE_ARRIVAL and NORMAL_DAY decisions.
  - It also opens OVERTIME when the entered times record overtime and the overtime mode is MANUAL.
  - On a week-off day, it also opens WEEK_OFF_WORK when that mode is MANUAL.
- The decision is SELF_APPROVED at once when no other active admin holds `attendance.approve`.
- **What it can correct:** an absence, an unworked week-off that isn't credited yet, an earlier manual entry, or a rejected entry entered again.
- **Refusals, in the order the server checks them:**
  1. 400, one of:
     - "Request validation failed", with a field error on the missing `vacancyApplicationId`, `attendanceDate` or `checkInAt`.
     - "checkOutAt cannot be before checkInAt."
     - "Attendance can't be recorded for a time still to come."
  2. 404: unknown `vacancyApplicationId`.
  3. 422, the assignment is settled: "This assignment's pay is settled, so attendance can't be entered or changed here any more. A day already credited to payroll can still be corrected with a correction request." (this text since step 2a-2)
  4. 422, not a working day of this assignment. One of:
     - "This application was never accepted, so it has no working days to record."
     - "This assignment ended as a day-1 no-show on <date>, so payroll pays none of its days; no day can be recorded for it."
     - "This assignment has no working days: ..."
     - "The shift of <date> is outside this assignment's working days (...)"
     - "The assignment ended on <date>, so the shift of <date> can't be recorded: payroll pays no day after the ending."
  5. 422 `DAY_CREDITED`: the ENTRY or ENTRY_PAID_DAY_OFF wording (§9.2).
  6. 422 "The assignment ended at <time>, so a check-in at <time> can't be recorded: attendance must start before the ending."
  7. 422 "The worker was accepted at <time>, so a check-in at <time> can't be recorded: attendance must start after the acceptance."
  8. 422 "The check-in must be inside the check-in window of the shift of <date> (<window>)."
  9. 422, the check-out is too late. One of:
     - "The check-out can be at most the shift end (<time>): ..."
     - "The check-out must be before the shift of <date> stops taking check-outs (<time>), the same limit a punch has."
  10. The face-verification and forgotten check-out rules. Examples:
      - 422 "This day has a face-verified check-in, which a manual entry can't replace. ..."
      - 422 "This day's forgotten check-out is waiting for a decision; decide it first."
      - 422: a face-verified check-out can't be changed.
      - 422: the limits on a forgotten check-out.
      - 422: the limit on an ended assignment.
      - 422 "The worker is still checked in on another day; record that day's check-out ..."
      - 400: the check-out already on file is before the new check-in.

*C-7, forgotten check-out.*
- The check-out is pre-filled with the scheduled shift end, or with the moment the assignment ended if that came first.
- `checkOutPrefilled` is true, and no overtime is recorded. A FORGOTTEN_CHECKOUT decision is opened.
- Refusals:
  - 404 "Attendance record not found".
  - 422, one of:
    - "Cannot mark a forgotten check-out for a day with no check-in recorded."
    - "This day is already flagged as a forgotten check-out."
    - "This day already has a check-out recorded."
    - "The shift of <date> hasn't ended yet (it ends at <time>); the worker can still check out."

*C-8, units.* The body is `{unitsCompleted}`.
- `unitsCompleted` takes at most 2 decimals, and a trailing zero counts as one: send `12.34`, not `12.340`. More decimals give 400.
- Recording units opens a UNITS decision. It is SELF_APPROVED when no other active admin holds `attendance.approve`.
- Refusals, in order:
  1. 400 "Request validation failed", with a field error on `unitsCompleted` when it is missing, negative or has more than 2 decimals.
  2. 404.
  3. 422 "Units-completed can only be recorded for a PRESENT day (current status: <status>)."
  4. 422 "Units-completed can only be recorded for a PIECE_RATE assignment."
  5. 422, the assignment is settled.
  6. 422 `DAY_CREDITED`, UNITS wording.

What to do for C-6 to C-8:
- Turn off a row's edit actions when `credited` is true, and show a lock badge. Since step 2a-2, offer "Correct this day" on such a row instead (§1.9).
- Show `approvalHistory` in the day view.
- Don't offer a manual entry ("Enter the day again", "Enter manually") on a day whose `entryMethod` is ONLINE_PUNCH: the server refuses to replace a face-verified check-in (decided 24 Dec). If the worker forgot to check out, offer the forgotten check-out flag (C-7) instead.

**C-9 `POST /admin/attendance/manual-entry/bulk`** (`attendance.manual_entry`)
- The request is unchanged: `{vacancyApplicationIds, attendanceDate, checkInAt, checkOutAt?}`.
- `vacancyApplicationIds` now takes 1 to 200 ids. Otherwise 400 "Request validation failed", with a field error on `vacancyApplicationIds`.
- A repeated id is entered once.
- Each id is entered on its own.
  - A settled assignment or a credited day fails only its own entry.
  - Failures are listed in `BulkActionResult`: `{successCount, failures[{id, reason}]}`.
  - An unexpected failure reads "Unexpected error; see the server logs."
- Cap the selection at 200.

**C-10 `GET /admin/attendance/reports/daily`** (`attendance.view`)
- Parameters:
  - `attendanceDate` (required);
  - `vacancyApplicationId`, `vacancyId`, `companyId`;
  - `status`, which now also accepts WEEK_OFF;
  - `page`, `size`, `sort`.
- The `approvalStatus` parameter is removed. If you still send it, it is ignored.
- Rows are the `row` shape above.
- Leaving out `attendanceDate` now gives 400 "Missing parameter 'attendanceDate'". It used to give 500.
- What to do: drop the approval-status filter, show the decisions, and show a lock badge when `credited` is true.

**C-11 `GET /admin/attendance/reports/monthly`** (`attendance.view`)
- The parameters are unchanged: `month` (`yyyy-MM`, required) plus exactly one of `vacancyApplicationId` or `workerId`.
- It returns a list, not a page, with the same row changes as C-10.

### 3.4 Added

**A-1 `GET /admin/attendance/approvals`**: the approvals queue.
- Screen: Approvals queue (mockup `aq`). Permission: `attendance.view`.
- **Query parameters:**
  - `status`: default PENDING.
  - `subject`.
  - `companyId`, `vacancyId`, `vacancyApplicationId`: the most specific one given wins.
  - `from` and `to`: attendance dates, inclusive.
  - `overdue`: true lists the decisions pending for 24 hours or more.
  - `page`, `size`, `sort`.
- **Order:** oldest request first by default. Sort keys: `requestedAt`, `decidedAt`, `subject`, `status`.
- **Response:** a page of queue items, each `{approval, vacancyApplicationId, vacancyId, companyId, workerId, workerCode, workerName, attendanceDate, attendanceStatus, entryMethod, checkInAt, checkOutAt, checkOutPrefilled, overtimeMinutes, unitsCompleted, correction}`.
  - **New in step 2a-2:** `correction`, on a CORRECTION item only (left out for every other subject). The day's fields above show the day as it stands now. Its shape is under "Correction requests" below (§3.4).
  - The `subject` parameter also takes CORRECTION.
- **Errors:**
  - 400 "from must be on or before to."
  - 400 "overdue applies to pending requests only."

```json
{
  "success": true,
  "data": {
    "content": [{
      "approval": {"id": "aa000000-0000-0000-0000-000000000007", "attendanceId": "ad000000-0000-0000-0000-000000000007", "subject": "MANUAL_ENTRY", "status": "PENDING", "requestedBy": {"id": "ab000000-0000-0000-0000-000000000001", "name": "Ops Admin A", "userType": "ADMIN"}, "requestedAt": "2026-12-21T09:00:00Z", "enteredCheckInAt": "2026-12-20T03:30:00Z", "enteredCheckOutAt": "2026-12-20T12:30:00Z", "overdue": true},
      "vacancyApplicationId": "a0000000-0000-0000-0000-000000000001",
      "vacancyId": "b0000000-0000-0000-0000-000000000001",
      "companyId": "c0000000-0000-0000-0000-000000000001",
      "workerId": "d0000000-0000-0000-0000-000000000001",
      "workerCode": "WRK-0042",
      "workerName": "Meena Sample",
      "attendanceDate": "2026-12-20",
      "attendanceStatus": "PRESENT",
      "entryMethod": "MANUAL",
      "checkInAt": "2026-12-20T03:30:00Z",
      "checkOutAt": "2026-12-20T12:30:00Z",
      "checkOutPrefilled": false
    }],
    "page": 0, "size": 100, "totalElements": 1, "totalPages": 1, "first": true, "last": true
  }
}
```

**A-2 `GET /admin/attendance/approvals/summary`**: badge counts and the queue's tabs.
- Permission: `attendance.view`.
- Query: `companyId`, `vacancyId`, `vacancyApplicationId`.
- Response: `{pending, overdue, bySubject[{subject, pending, overdue}]}`.
  - The counts cover PENDING decisions only.
  - `bySubject` always lists all 8 subjects in the enum order, zeros included. CORRECTION, the 8th, is new in step 2a-2 and comes last.

```json
{"pending": 7, "overdue": 2, "bySubject": [{"subject": "MANUAL_ENTRY", "pending": 3, "overdue": 1}, {"subject": "FORGOTTEN_CHECKOUT", "pending": 1, "overdue": 1}]}
```

**A-3 `POST /admin/attendance/approvals/{approvalId}/approve`**: approve one decision.
- Permission: `attendance.approve`.
- **The body is optional.** It may hold one of these, each for one subject only:

| Field | Subject | Rule |
|---|---|---|
| `approvedMinutes` | OVERTIME | 1 up to the minutes recorded |
| `approvedUnits` | UNITS | 0 up to the units recorded; at most 2 decimals, a trailing zero counting as one (send 38.5, not 38.500) |
| `checkOutAt` | FORGOTTEN_CHECKOUT | between the check-in and the pre-filled time: the approver may only move it earlier |
| `fingerprint` | CORRECTION | **New in step 2a-2.** Required: the `fingerprint` of the checker's correction preview (§3.4), 64 lower-case hexadecimal characters. A CORRECTION takes no other field |

  Every other subject is approved as it stands: send no body, or `{}`.
- Response: the queue item (the A-1 item shape) after the decision.
- **Checked first, for approve and reject alike, in this order:**
  1. 422 "Only a signed-in admin can decide attendance requests." (not expected from the admin app).
  2. 404 "Attendance request not found", or "Attendance record not found".
  3. 422 "This request is no longer waiting for a decision (it is <STATUS>)." Since step 2a-2, two checks on a CORRECTION come before it: bulk approve refuses it (A-5), and approving the day's current one when it is already APPROVED or SELF_APPROVED (a retry) answers 200 with the same item, including `correction.posted`, and writes nothing.
  4. 422 `DAY_CREDITED`, DECISION wording. This check is skipped for OVERTIME and WEEK_OFF_WORK, and since step 2a-2 for CORRECTION.
  5. 422 "You made this request, so a different admin must decide it." This check is skipped for FORGOTTEN_CHECKOUT.
- **Then, approve only:**
  - 400 "<field> doesn't apply to a/an <SUBJECT> request."
  - 400 "A <SUBJECT> request is approved as it is: approvedMinutes, approvedUnits and checkOutAt don't apply."
  - 400 "approvedMinutes must be between 1 and the <n> minutes recorded; reject the overtime to pay none."
  - 400 "approvedUnits must be between 0 and the <n> units recorded."
  - 422 "A forgotten check-out must be between the check-in (<time>) and <label> (<time>)."
- **Then, for a CORRECTION (new in step 2a-2):**
  - 400 "A CORRECTION request is approved as it is: approvedMinutes, approvedUnits and checkOutAt don't apply."
  - 400 "A correction is approved with the fingerprint of the preview you reviewed (fingerprint)." A malformed `fingerprint` gives 400 "Request validation failed", with a field error on `fingerprint`.
  - The request's checks again, against the day as it stands now: the shape, face-verified, overtime and waiting refusals of the submit (§3.4), then payroll's own refusals.
  - 409 `CONFLICT` "The amounts changed since they were reviewed (the month was released, or another change reached this day). Review the correction again." Nothing is written: load the checker's preview again.
  - On success, the facts are written to the day and payroll posts the correction credits in the same call. The answer's `correction.posted` shows what was posted.

```json
{"approvedMinutes": 60}
```

**A-4 `POST /admin/attendance/approvals/{approvalId}/reject`**: reject one decision.
- Permission: `attendance.approve`.
- Body: `{"reason": "Worker left at 16:00"}`. The reason must be 1 to 500 characters after trimming.
- **Errors, in order:**
  1. 400 for a blank reason. 400 "The reason can be at most 500 characters."
  2. The five shared checks of A-3.
  3. 422 "A forgotten check-out can't be rejected: approve it, moving the check-out earlier if the worker left before the shift end."
  4. 422 "This day has a face-verified check-out (<time>), so the worker was there and the manual entry can't be rejected. To correct its check-in, enter the day again without a check-out (the face check-out stays), then decide that entry."
- **What Reject does, by subject:**

| Subject | Effect of Reject |
|---|---|
| MANUAL_ENTRY | The day becomes an absence (excused when leave covers it). On one of the assignment's week-off days, it becomes an unworked WEEK_OFF instead, which a Salary worker is still paid as a day off. Its times, overtime and units are cleared. |
| LATE_ARRIVAL, NORMAL_DAY | The day is still paid for the time worked, and it is flagged |
| OVERTIME | No overtime is paid |
| WEEK_OFF_WORK | The hours are paid, without the week-off extra |
| UNITS | 0 units are paid |
| FORGOTTEN_CHECKOUT | Can't be rejected; approve it and move the time earlier |
| CORRECTION | **New in step 2a-2.** Nothing changes: the day keeps its credited facts and pay, and the request keeps the reason. It can be rejected on a credited day |

**A-5 `POST /admin/attendance/approvals/bulk-approve`**: approve the selected rows.
- Permission: `attendance.approve`.
- Body: `{"approvalIds": ["aa000000-0000-0000-0000-000000000001", "aa000000-0000-0000-0000-000000000002"]}`.
  - 1 to 200 ids. Otherwise 400 "Request validation failed", with a field error on `approvalIds`.
- A repeated id is approved once.
- Each decision is approved as it stands, in its own transaction. You can't lower minutes or units, or move a check-out, in bulk.
- Returns `BulkActionResult`: `{successCount, failures[{id, reason}]}`.
  - Partial success is normal.
  - Each `reason` is the refusal text, for example the own-request rule or `DAY_CREDITED`.
- **Since step 2a-2, a CORRECTION is never approved in bulk.** Each one fails with "A correction request is approved on its own, after reviewing its amounts: open it and approve it." The others still go through. Leave correction rows out of the selection.

**A-6 `GET /admin/attendance/{attendanceId}/history`**: the Attendance day view.
- Screen: Attendance day (mockup `day`). Permission: `attendance.view`.
- Returns `ManualAttendanceResponse`: `{row, recordedBy, approvalHistory[], adjustments[]}`.
- Unknown id: 404 "Attendance record not found".
- Since step 2a-2: a correction request shows in `row.approvals[]` and `approvalHistory[]` like any decision. An approved correction adds one `adjustments[]` entry per changed field (`check_in_at`, `check_out_at`, `status`, `units_completed`, `overtime_minutes`), by the approving admin, with the request's reason.

**Correction requests (new in step 2a-2).** Three endpoints under `/admin/attendance`, with no A-number. The rule and the screens are in §1.9. `{assignmentId}` is the assignment (vacancy application) id; `{date}` is the attendance date, `yyyy-MM-dd`.

**`POST /admin/attendance/assignments/{assignmentId}/days/{date}/corrections/preview`**: what correcting a credited day would do. It writes nothing.
- Permission: `attendance.manual_entry`.
- **Body:** `{checkInAt, checkOutAt, unitsCompleted, overtimeMinutes, absent, reason}`.
  - A worked day: send both `checkInAt` and `checkOutAt`, the check-out after the check-in.
  - `unitsCompleted`: Piece Rate only, 0 or more, at most 2 decimals. Leave it out to keep the day's approved units.
  - `overtimeMinutes`: only when the company's overtime mode on that date is Manual: the overtime minutes to pay (left out means 0). In Auto mode leave it out: the times decide it.
  - `absent: true`, with no times, units or minutes: an absence (excused when leave covers the day), or an unworked week-off on a week-off date. Left out means false.
  - `reason`: required, 1 to 500 characters once spaces at either end are removed.
  - A face-verified punch can't change. Send it as the app shows it (to the minute) to keep it.
- **Response** `AttendanceCorrectionPreviewResponse`: `{assignmentId, date, dayAgeDays, prior, corrected, corrections[], newCreditTypes[], notCorrected[], grossChange, netChange, fingerprint, paidInMonths[], selfApproval}`.
  - `prior` and `corrected`: `{status, checkInAt, checkOutAt, units, overtimeMinutes, absent}`. `corrected.status` is worked out: PRESENT, or for a day not worked ABSENT_EXCUSED, ABSENT_UNEXCUSED or WEEK_OFF. The times are left out for a day not worked, `units` for a vacancy that isn't Piece Rate, and `overtimeMinutes` (the minutes the day pays, 0 for none) for a day not worked or a vacancy without overtime.
  - `corrections[]`: one entry per credit of the day whose amounts change, `{originalCreditId, creditType, payrollMonth, status, releaseKind, grossChange, workerStatutoryChange, companyStatutoryChange, fundChange, minWageTopUpChange, netChange, earnings[], statutory[], warnings[]}`.
    - Every amount is a signed change, with 6 decimals. `netChange` = `grossChange` - `workerStatutoryChange` - `fundChange`.
    - `payrollMonth` is the month the correction is paid in: the credit's own month while it isn't released, else the first later month that isn't. `status` is how the correction starts: HELD, PENDING or RELEASED. `releaseKind` (AT_ONCE or EXIT) is there only when it starts RELEASED.
    - `earnings[]` is `{payComponentId, extraPayPart, amount}`. `statutory[]` is `{statutoryComponentId, paidBy, baseChange, amountChange, notDeducted}`: `notDeducted` is the part of an increase the row's monthly wage ceiling cut, never collected later.
    - `warnings[]`: texts for staff, for example a ceiling cut, or the day's deductions no longer fitting the wall.
  - `newCreditTypes`: credit types the corrected day needs and has none of yet (for example `OVERTIME`). The correction doesn't make them: normal crediting does after the approval, so they aren't in the amounts.
  - `notCorrected`: why a credit of the day is left as it is, in words (for example a day forfeited when an unpaid trial wasn't passed).
  - `dayAgeDays`: whole days from the date to today (India time). `paidInMonths`: the payroll months the corrections are paid in, earliest first.
  - `selfApproval`: `{willSelfApprove, waitsBecause}`. `waitsBecause` is left out when it self-approves.
  - `fingerprint`: 64 lower-case hexadecimal characters. Submit with it.
- **Refusals, in the order the server checks them:**
  1. 400 "Request validation failed", with a field error: a blank `reason` or one over 500 characters, negative units or minutes, more than 2 decimals of units.
  2. 404: unknown `assignmentId`.
  3. 422: the date isn't one of the assignment's working days (the manual entry's texts, C-6 refusal 4).
  4. 422 "<d MMM yyyy> has no credit for this assignment, so there is nothing to correct: enter the day normally."
  5. 422 "<d MMM yyyy> is a paid leave day; change it through the leave application, not a correction."
  6. 422, the facts' shape, one of:
     - "A day marked absent carries no times, units or overtime minutes."
     - "A worked day needs both the check-in and the check-out."
     - "The check-out must be after the check-in."
     - "Units apply only to Piece rate vacancies."
     - "The overtime mode is Auto, so the overtime minutes are worked out from the times: leave them out."
     - "A Piece Rate day needs its units: <d MMM yyyy> has none approved to keep, so send them."
  7. A first entry's checks, with the manual entry's texts (C-6 refusals 6 to 9, and the forgotten check-out limits): 400 "Attendance can't be recorded for a time still to come."; 422 for a check-in after the ending, before the acceptance or outside the shift's check-in window, and for a check-out too late.
  8. 422, a face-verified punch, one of:
     - "<d MMM yyyy> has a face-verified punch, which proves the worker was there, so it can't be corrected to absent."
     - "The check-in at <HH:mm on d MMM yyyy> was verified by face, so a correction can't change it." The same for the check-out.
  9. 422, overtime minutes above 0 in Manual mode, one of:
     - "This vacancy doesn't pay overtime; send 0 or leave the minutes out."
     - "The overtime can be at most <n> minutes: the time from the shift end to the check-out."
     - "Overtime counts only from <n> minutes after the shift end; send 0 for none."
  10. 422 "<d MMM yyyy> has an overtime request waiting for a decision. Decide it first, then correct the day." The words name the waiting request: a manual entry, a forgotten check-out, a late arrival, a normal day, an overtime, a week-off work or a units request. A pending correction doesn't count: a new one replaces it.
  11. 422 "These are the day's current facts, so there is nothing to correct."
  12. 422, payroll's own refusals. For example: "The vacancy's pay terms for <dd-MMM-yyyy> changed after the day was paid, so it can't be corrected." Since step 2a-3 (§1.10) a day whose statutory rules a late notice changed is no longer refused; only one where a category started or stopped applying is: "The statutory rules for <dd-MMM-yyyy> changed after the day was paid in a way a correction can't follow (a category started or stopped applying), so it can't be corrected." The old text ("… so it can't be corrected until arrears for that notice exist.") is gone.
  - Before the 404, the server also checks that an admin is signed in: 422 "Only a signed-in admin can correct attendance." (not expected from the admin app).

The preview of a Daily day whose check-in is corrected from 13:00 to 09:00 (trimmed):

```json
{"assignmentId": "a0000000-0000-0000-0000-000000000001", "date": "2026-12-01", "dayAgeDays": 24, "prior": {"status": "PRESENT", "checkInAt": "2026-12-01T07:30:00Z", "checkOutAt": "2026-12-01T12:30:00Z", "absent": false}, "corrected": {"status": "PRESENT", "checkInAt": "2026-12-01T03:30:00Z", "checkOutAt": "2026-12-01T12:30:00Z", "absent": false}, "corrections": [{"originalCreditId": "c7000000-0000-0000-0000-000000000009", "creditType": "DAY", "payrollMonth": "2026-12", "status": "RELEASED", "releaseKind": "AT_ONCE", "grossChange": 355.555556, "workerStatutoryChange": 42.666667, "netChange": 312.888889, "warnings": []}], "newCreditTypes": [], "notCorrected": [], "grossChange": 355.555556, "netChange": 312.888889, "fingerprint": "8356a877fccb858c9677cbbd8f877f2586be66cafe9533df64f9fdf1b381e927", "paidInMonths": ["2026-12"], "selfApproval": {"willSelfApprove": false, "waitsBecause": "Another admin with the approve permission will review it."}}
```

**`POST /admin/attendance/assignments/{assignmentId}/days/{date}/corrections`**: submit the correction request.
- Permission: `attendance.manual_entry`.
- **Body:** the preview's body plus `fingerprint`: the preview's `fingerprint`, required.
- The preview is worked out again. When the amounts changed since (the month was released, or another change reached the day), it answers **409** `CONFLICT` "The amounts changed since they were reviewed (the month was released, or another change reached this day). Review the correction again." Nothing is written: preview again.
- **Response:** the queue item (the A-1 item shape) with `correction`.
  - Usually it is PENDING, and waits for a different admin holding `attendance.approve` (A-3).
  - It is SELF_APPROVED at once only when no other active admin holds `attendance.approve`, the gross change is at most ₹5,000.00 either way (also with the day's earlier self-approved corrections added), and `newCreditTypes` is empty. The facts are then written, and payroll posts the correction credits in this same call: `correction.posted` is set.
- It replaces the day's current correction request: `supersededAt` is set on it, and a pending one becomes CANCELLED.
- A credited Salary week-off with no attendance row first gets the unworked WEEK_OFF row its paid day off stands for. That row stays if the request is rejected.
- While it waits, the day stays paid as it was. A pending correction holds nothing back.
- **Refusals:** as the preview (400, 404 and 422, in the same order), plus 400 "Request validation failed" with a field error on a missing or malformed `fingerprint`, and the 409 above.

**`GET /admin/attendance/approvals/{approvalId}/correction-preview`**: the checker's fresh preview of a pending correction request.
- Permission: `attendance.approve`. It writes nothing.
- **Response:** the preview shape above, worked out from the request's facts against the day as it stands now. `selfApproval.willSelfApprove` is false and `waitsBecause` is left out: you approve it.
- Approve the request (A-3) with **this** preview's `fingerprint`, not the maker's.
- **Refusals, in order:** 404 "Attendance request not found" (or "Attendance record not found"); 422 "Only a correction request has a correction preview."; 422 "This correction is no longer waiting for a decision."; 422 when the day changed since the submit, so the request no longer applies (a face-verified punch it would change, another request of the day waiting, overtime minutes outside the limits); payroll's own refusals.

**The queue item's `correction`** (`CorrectionRequestResponse`, CORRECTION items only): `{reason, corrected, prior, previewGrossChange, previewNetChange, previewFingerprint, dayAgeDays, posted}`.
- `corrected` and `prior`: `{status, checkInAt, checkOutAt, units, overtimeMinutes, absent}`.
  - `corrected.status` is left out: it is worked out on approval (an absence is excused when approved leave covers the day). In `corrected`, `units` is left out when the day's approved units are kept, and `overtimeMinutes` is the Manual-mode minutes asked for (left out in Auto mode).
  - In `prior`, `overtimeMinutes` is what the day paid.
- `previewGrossChange` and `previewNetChange`: the amounts of the maker's preview. `previewFingerprint`: that preview's fingerprint. The checker approves with the fingerprint of their own fresh preview, not this one.
- `dayAgeDays`: how old the corrected day is, in whole days (India time).
- `posted`, once approved: `{payrollCorrectionId, attendanceApprovalId, postedAt, selfApproved, changeSummary, credits[], grossChange, netChange}`.
  - `changeSummary`: what changed, for example "Check-out 17:00 → 18:00; overtime 0 → 60 min" (times in IST).
  - `credits[]`: `{creditId, correctsCreditId, correctedCreditType, payrollMonth, status, releaseKind, grossChange, netChange, toRecover}`, oldest payroll month first. An empty list when no pay changed.
  - Left out while the request waits, and for a rejected, cancelled or replaced one.

---

## 4. Vacancy form, type rules, pay options, cost preview and pay terms

Screens:
- The vacancy list, the add and edit form, and the view modal.
- Mockup: [docs/payroll-redesign-mockup.html](payroll-redesign-mockup.html), the vacancy form screen with the type rules.

### 4.1 Removed

**R-3 `GET /admin/vacancies/type-field-config`**
- Replaced by:
  - A-7 type rules, for the payout frequency;
  - A-8 pay options, for the pay fields.
- Lunch, trial and week-off days are now always on the form, for every type. Nothing is hidden per type.

**R-4 `PUT /admin/vacancies/type-field-config/{vacancyType}/{fieldKey}`**
- No replacement.
  - Type rules change only through a database migration.
  - A Super Admin sets the pay fields in Pay Structures (§6.3).
- Delete the Field Config screen, its route, its menu entry and the `vacancy.manage_field_config` checks. V76 deletes that code.

### 4.2 Changed

**C-12 `GET /admin/vacancies`, C-13 `GET /admin/vacancies/{id}`, C-14 `POST /admin/vacancies`, C-15 `PUT /admin/vacancies/{id}`, C-16 `POST /admin/vacancies/{id}/publish`**
- Permissions: `vacancy.view`, `vacancy.create`, `vacancy.edit`, `vacancy.publish`, unchanged.
- All five return `VacancyResponse`.

**Response changes**
- Removed: `overtimeRateMultiplier`, `overtimeMinimumHours`, `overtimeBase`, `bonusPercent`, `elAmount`, `nightAllowanceAmount`, `minimumWageRateSnapshot`, `costPfPercentUsed`, `costEsiPercentUsed`, `costGratuityPercentUsed`, `costBeforeFeePerWorkerSnapshot`, `hourlyEquivalentWageBase`.
- Added: `payValues[]`, each `{componentId, value, startsAfterHours}`, ordered by `componentId`.
  - A component that isn't listed uses its default.
  - Vacancies that existed before the deploy have an empty `payValues` (§12).
- `payoutFrequency` stays in the response.
  - It is now DAILY or MONTHLY only; WEEKLY is gone.
  - The server sets it from the type rule.
- `warnings` is filled only on the publish response.

**Request changes (C-14 POST and C-15 PUT)**
- Removed: `overtimeRateMultiplier`, `overtimeMinimumHours`, `overtimeBase`, `payoutFrequency`, `bonusPercent`, `elAmount`, `nightAllowanceAmount`. They are ignored if you still send them.
- Added: `payValues[]`, at most 50 entries. Each entry:
  - `componentId`: required; it comes from A-8.
  - `value`: required, at most 4 decimals.
  - `startsAfterHours`: 0 to 24, Overtime Pay only.
- How to send `payValues`:
  - Leave it out, or send `[]`, to use every default.
  - A PUT sends the full set every time.
  - The update body still has every create field except `companyId`.
- `overtimeAllowed: true` is allowed only when A-8 says `overtimeOffered: true`, which is never the case for Piece Rate. Otherwise you get 422 with a field error on `overtimeAllowed`: "Overtime can’t be allowed: the <Label> Pay Structure in force has no active Overtime Pay. Turn overtime off."
- **The trial depends on the type:**

| Type | Send | Cap (422 above it) | Leave out (400 if sent) |
|---|---|---|---|
| SALARY | `trialPeriodDays` | Payroll Setting `TRIAL_MAX_DAYS_SALARY` | `trialPeriodHours` |
| DAILY, HOURLY, PIECE_RATE | `trialPeriodHours` | Payroll Setting `TRIAL_MAX_HOURS_OTHER` | `trialPeriodDays` |

Trial messages:
- 400 "'trialPeriodHours' is not used by a SALARY vacancy: its trial is set in days (trialPeriodDays). Leave trialPeriodHours empty."
- 400 "'trialPeriodDays' is only for a SALARY vacancy: a <TYPE> vacancy's trial is set in hours (trialPeriodHours). Leave trialPeriodDays empty."
- 422 "'trialPeriodDays' (<n>) exceeds the maximum allowed for a SALARY vacancy (<max> days)."
- 422 "'trialPeriodHours' (<n>) exceeds the maximum allowed for a non-SALARY vacancy (<max> hours)."

The changed request fields:

```json
{
  "vacancyType": "DAILY",
  "overtimeAllowed": true,
  "trialPeriodHours": 4,
  "payValues": [
    {"componentId": "e0000000-0000-0000-0000-000000000003", "value": 2, "startsAfterHours": 1},
    {"componentId": "e0000000-0000-0000-0000-000000000005", "value": 50}
  ]
}
```

**`payValues` errors**
- The shape is checked first. An entry without `componentId` or `value`, a `startsAfterHours` outside 0 to 24, or a `value` with more than 4 decimals gives 400 "Request validation failed", with a field error such as `payValues[0].value`. Since 2 Jan 2027 A-9 checks decimals the same way as C-14 and C-15 (before, A-9 answered 422).
- The rules come back as 422 `BUSINESS_RULE_VIOLATION`, with one `fieldErrors` entry per problem.
- With several problems, the message is "The vacancy's pay has N problems. Fix them and try again."
- Map `payValues[i]` back to the i-th entry you sent.

| `field` | Messages |
|---|---|
| `payValues[i].componentId` | "<id> is not a company choice in the <Label> Pay Structure in force."; "<Name> is sent twice." |
| `payValues[i].value` | "<Name> must be between <min> and <max>."; "<Name> is fixed at <v>."; (more than 4 decimals never gets here: all three endpoints refuse it with the 400 above) |
| `payValues[i].startsAfterHours` | "Only Overtime Pay has “starts after” hours."; "Overtime starts after <n> h, fixed by the Pay Structure."; "Overtime must start after <a> to <b> hours." |

**Lock tiers on PUT (C-15)**
- **Tier 1: locked once PUBLISHED.**
  - Message: "'<field>' cannot be changed once a vacancy is published."
  - Covers `designationId`, `companyAddressId`, `vacancyType`, the shift times, the lunch terms, `foodProvided`, `weekOffDays` and `transportSafetyConfirmed`.
  - Now also covers `overtimeAllowed`, `payValues` (compared as a set) and the whole trial (`trialPeriodDays`, `trialPeriodHours`, `trialPeriodPaid`). The trial used to be Tier 2.
- **Tier 2: locked once published and a worker has joined** (`firstApplicantAt` is set).
  - Message: "'<field>' cannot be changed once a vacancy is published and a worker has already joined (firstApplicantAt is set)."
  - Covers `startDate`, `autoRefillEnabled` and `minimumRating`.
- **Once published:**
  - `payRate` and `headcountRequired` can only go up;
  - `endDate` can only be extended on this endpoint (to end earlier, shorten it with the cancellation endpoints, step 2h), and since 2 Jan 2027 not at all once it has passed: "This vacancy ended on <date>, so its end date can't be extended any more. Create a new vacancy for the new dates."
- If a published vacancy's `startDate` moves later, the trial must still fit. Otherwise 422 "The trial (<length>) doesn't fit this vacancy: ... Choose an earlier start date or extend the end date (the trial can't change once published)."

**Publish (C-16): what is checked, in order**
1. Only a DRAFT can be published (unchanged).
2. A night-shift vacancy needs `transportSafetyConfirmed` (unchanged).
3. **Payroll's pay checks.** They cover:
   - the type's Pay Structure version;
   - the values;
   - the minimum wage for the address's state and the designation's skill category;
   - every setting the engine needs;
   - the quote's blocks: bonus below its legal minimum, Salary EL below its floor, or overtime that can't be recorded ("No overtime can be recorded on this vacancy: ...").

   Every problem comes back in one 422 with `fieldErrors`. With several problems, the message is "The vacancy can't be published yet: N problems. Fix them and try again."
4. **The trial.**
   - It must be within its cap.
   - It must fit inside the working days a worker can still join for. Otherwise 422 "The trial (<length>) doesn't fit this vacancy: ... Shorten the trial or extend the vacancy." The message varies; another form ends "... so no worker can work it. Extend the vacancy."
5. **Gross pay cap** (SALARY and DAILY only). If gross pay per day is above the designation's cap: "Gross pay per day (<x>) exceeds this designation's maximum daily gross pay cap (<cap>)."
   - With `GROSS_PAY_CAP_ENFORCEMENT` = BLOCK, publishing is refused with 422.
   - With WARN, the text goes into `warnings`, followed by " Allowed to publish because GROSS_PAY_CAP_ENFORCEMENT is WARN."
6. **On success**, payroll locks the Pay Structure version, the complete values and the quote (see A-10). Payroll's own warnings, such as overtime below the legal multiplier, also come back in `warnings`.

**C-17 `GET /admin/vacancies/{id}/cost-preview`** (`vacancy.view`)
- The response is now `{vacancyId, headcountRequired, locked, quote, totalForHeadcount}`.
- Removed: `rate`, `bonus`, `el`, `employerPf`, `employerEsi`, `gratuity`, `perWorkerSubtotal`, `grandTotal`.
- What is quoted:
  - **A DRAFT** is quoted on today's Pay Structure version with its `payValues`: what publish would lock now.
  - **A published vacancy** (`locked: true`) is quoted on the version and values locked at publish, with today's law and settings and the current `payRate`.
- `quote` is a `VacancyPayQuote` (the shape is below).
  - `quote.totals.grandTotal` **includes** the service fee and GST. The old `grandTotal` was the cost before the fee, times the headcount.
- `totalForHeadcount` is the quote's `grandTotal` times the current `headcountRequired`. The server works it out; show it.
- `quote.blocks[]` lists what would stop a publish. `quote.warnings[]` don't stop it.

```json
{"vacancyId": "b0000000-0000-0000-0000-000000000001", "headcountRequired": 5, "locked": true, "quote": {"versionNo": 1, "grossPayPerDay": 834.0, "totals": {"grandTotal": 1290.25}, "blocks": [], "warnings": []}, "totalForHeadcount": 6451.25}
```

**`VacancyPayQuote`, the real shape** (A-9 returns it too):
- **Top level:** `{payStructureVersionId, versionNo, asOf, quotedFor, payRate, payableHours, nightShift, minimumDailyWage, minimumWage, grossPayPerDay, lines[], statutoryRows[], totals, overtime, paidPerEvent[], valuesUsed[], blocks[], warnings[], notes[], statutoryVersions[], assumptions}`.
  - `grossPayPerDay` is left out for Hourly and Piece Rate.
- **Parts:**
  - `minimumWage`: `{applies, passed, hourlyWageAfterBenefits, minimumHourlyWage, minimumPayRate, message}`.
  - `lines[]`: `{componentId, name, section, amount, how, extraPayPart}`.
  - `statutoryRows[]`: `{categoryCode, name, paidBy, base, ratePercent, amount, note}`.
  - `totals`: `{total, wages, addBack, workerStatutory, companyStatutory, fund, wallet, companyCost, fee, beforeGst, gst, grandTotal}`.
  - `overtime`: `{componentId, name, perHour, multiplier, baseNames, startsAfterHours}`, or left out. `startsAfterHours` is a whole number here.
  - `paidPerEvent[]`: `{componentId, name, event, amount, how, used, note}`.
  - `valuesUsed[]`: `{componentId, name, value, unitLabel, startsAfterHours, chosen}`.
  - `statutoryVersions[]`: `{categoryId, code, name, versionId, effectiveFrom}`.
  - `assumptions`: `{daysInMonth, workedShifts, units, workerAge, esicEligible, employeePfAlreadyThisMonth, normalHours, serviceFeePercent, gstPercent}`.

Where the removed vacancy fields went:

| Old field | Where it is now |
|---|---|
| `bonusPercent` | The `payValues` entry of the STATUTORY_BONUS component |
| `elAmount` | The `payValues` entry of the EARNED_LEAVE component (unit from `unitLabel`) |
| `nightAllowanceAmount` | The `payValues` entry of the NIGHT_ALLOWANCE component |
| `overtimeRateMultiplier`, `overtimeMinimumHours`, `overtimeBase` | The OVERTIME_PAY component: `value` is the multiplier and `startsAfterHours` the hours. The base is the read-only `baseText`, set in the Pay Structure. |
| `payoutFrequency` | Set by the server from the type rule (A-7) |
| The cost and minimum-wage snapshots | `quoteSnapshot` (A-10) and the live `quote` (C-17) |

### 4.3 Added

**A-7 `GET /admin/vacancies/type-rules`**: the read-only payout frequency on the vacancy form.
- Permission: `vacancy.view`.
- Returns the rules in the order SALARY, DAILY, HOURLY, PIECE_RATE:

```json
[{"vacancyType": "SALARY", "payoutFrequency": "MONTHLY"}, {"vacancyType": "DAILY", "payoutFrequency": "DAILY"}, {"vacancyType": "HOURLY", "payoutFrequency": "DAILY"}, {"vacancyType": "PIECE_RATE", "payoutFrequency": "DAILY"}]
```

**A-8 `GET /admin/payroll/pay-options?vacancyType=`**: builds the pay section of the vacancy form.
- Permission: `vacancy.view`.
- `vacancyType` is required. If it is missing: 400 "Missing parameter 'vacancyType'".
- Response: `{vacancyType, payStructureVersionId, versionNo, effectiveFrom, overtimeOffered, options[]}`.
  - The options are the active Benefit and Extra Pay components of the version in force today.
  - Each option is `{componentId, kind, section, name, method, unitLabel, paidWhen, baseText, defaultValue, lowerLimit, upperLimit, editable, startsAfter, legalMinimum}`.
  - `paidWhen` is a readable label, given for Extra Pay only.
  - `startsAfter` is given for Overtime Pay only: `{defaultHours, lowerLimit, upperLimit, editable}`.
- **What to build:**
  - One input per option where `editable` is true, with its `unitLabel` and limits.
  - **Except Festival Pay** (`kind` FESTIVAL_PAY). Each company festival sets its own multiplier. Hide the input and leave it out of `payValues` (decided 23 Dec). Since step 2f (§1.15) the API agrees: it answers Festival Pay with `editable: false` and a `note` (show the note read-only), and refuses it in `payValues`.
  - Show `baseText` read-only, and `legalMinimum` as a hint.
  - Show the overtime switch only when `overtimeOffered` is true.

```json
{"vacancyType": "DAILY", "payStructureVersionId": "f0000000-0000-0000-0000-000000000002", "versionNo": 1, "effectiveFrom": "2026-01-01", "overtimeOffered": true, "options": [{"componentId": "e0000000-0000-0000-0000-000000000003", "kind": "OVERTIME_PAY", "section": "EXTRA_PAY", "name": "Overtime Pay", "method": "MULTIPLE_OF_RATE", "paidWhen": "Approved overtime hours", "defaultValue": 2, "lowerLimit": 1, "upperLimit": 3, "editable": true, "startsAfter": {"defaultHours": 1, "lowerLimit": 0, "upperLimit": 4, "editable": true}, "legalMinimum": 2}]}
```

**A-9 `POST /admin/payroll/cost-preview`**: the live cost box while the admin types. It saves nothing.
- Permission: `vacancy.view`.
- **Body:**
  - Required: `vacancyType`, `companyId`, `companyAddressId` (it must belong to the company), `designationId`, `payRate`, `shiftStartTime`, `shiftEndTime`, `lunchDurationMinutes`, `lunchPaid`, `overtimeAllowed`.
  - Optional:
    - `weekOffDays`;
    - `payValues` (at most 50);
    - `expectedWorkedShifts`: Salary, 0 to 31, default 26;
    - `expectedUnits`: Piece Rate, default 1.
- Returns a `VacancyPayQuote` (see C-17).
- **Errors:**
  - 400 "Request validation failed", with `fieldErrors`, when the body breaks a field rule: a required field missing, a `payRate` below 0.01 or with more than 2 decimals, `expectedWorkedShifts` outside 0 to 31, a negative `expectedUnits`, more than 50 `payValues`, or an entry without `componentId` or `value`.
  - 422 with `fieldErrors` for the pay rules. With several problems, the message is "The vacancy's pay has N problems. Fix them and try again." Examples:
    - `shiftEndTime`: "The shift has no paid hours: check the shift times and the unpaid lunch."
    - `companyAddressId`: "Can't find the state of this company address: the address must belong to the company and have a state."
    - A setting with no value: "No value for “<label>” on <date>."
    - Every `payValues` rule error of C-14 (the table above).

```json
{"vacancyType": "DAILY", "companyId": "c0000000-0000-0000-0000-000000000001", "companyAddressId": "c1000000-0000-0000-0000-000000000001", "designationId": "de000000-0000-0000-0000-000000000001", "payRate": 800, "shiftStartTime": "09:00", "shiftEndTime": "18:00", "lunchDurationMinutes": 30, "lunchPaid": false, "weekOffDays": ["SUNDAY"], "overtimeAllowed": true, "payValues": []}
```

**A-10 `GET /admin/payroll/vacancies/{vacancyId}/pay-terms`**: the locked pay terms of a published vacancy, shown in the view modal.
- Permission: `vacancy.view`.
- **Response:** `{vacancyId, periods[]}`, oldest first.
  - Each period: `{id, effectiveFrom, effectiveTo, status, changeKind, changeId, reason, changedBy, createdAt, payStructureVersionId, versionNo, values[], quoteSnapshot}`.
  - `changeKind` is PUBLISH for the period saved at publish. Since step 2e (§1.13; on Azure dev since 27 Dec 2026, revision 0000089), a Super Admin's move adds MOVE periods and a lock break LOCK_BREAK periods, each from a future date, and `changeId` names the change that added the period (left out for PUBLISH). `effectiveTo` is the period's last day, the day before the next period starts (left out for the last period, which runs until the vacancy ends). `status` is ENDED, IN_FORCE (the terms that pay today) or SCHEDULED (starts after today), on today's India date.
  - Each value: `{componentId, name, value, unitLabel, startsAfterHours, companyMin, companyMax, startsAfterMin, startsAfterMax, breakable}`. The last five are new in step 2e: the version's limits for the company's value (`companyMax` equals `companyMin` when the value is fixed), Overtime Pay's "starts after" hours range (left out for every other component), and whether a Super Admin may break the lock on the value. Read `breakable` on the last period.
  - Periods made for existing vacancies at the deploy have `quoteSnapshot: {"backfilled": true}` (there is no stored quote for them) and `changedBy: {"name": "System", "userType": "SYSTEM"}`, and start on the vacancy's first day (V80).
- **Error:** 404 "This vacancy has no pay terms: it is not published, or it doesn't exist."

```json
{"vacancyId": "b0000000-0000-0000-0000-000000000001", "periods": [{"id": "f1000000-0000-0000-0000-000000000001", "effectiveFrom": "2026-12-01", "status": "IN_FORCE", "changeKind": "PUBLISH", "changedBy": {"name": "System", "userType": "SYSTEM"}, "createdAt": "2026-12-01T06:30:00Z", "payStructureVersionId": "f0000000-0000-0000-0000-000000000002", "versionNo": 1, "values": [{"componentId": "e0000000-0000-0000-0000-000000000003", "name": "Overtime Pay", "value": 2, "unitLabel": "(×)", "startsAfterHours": 1, "companyMin": 2, "companyMax": 3, "startsAfterMin": 1, "startsAfterMax": 3, "breakable": true}], "quoteSnapshot": {"backfilled": true}}]}
```

### 4.4 Same path, new behaviour

**`POST /admin/vacancies/{vacancyId}/applications/assign`**
- A worker assigned now must still have a working day left. Otherwise 422:
  - "This vacancy has no working day left: a worker assigned now could first work on <yyyy-MM-dd>, after its end date (<yyyy-MM-dd>). Extend the vacancy's end date first."
  - "This vacancy has no working day: every day of the week is a week-off."
- Day 1 is the first shift whose check-in window is still open when the worker is accepted (§11.6).

**`POST /admin/vacancies/{vacancyId}/applications/remove`**
- If the worker is checked in at that moment, the day is flagged moments later, in the background, as a forgotten check-out.
- Its check-out is pre-filled at the removal time, or at the shift end if that came first.
- It then waits in the approvals queue.

---

## 5. Masterdata designations: gross pay cap and statutory switches

Screens:
- Masterdata → Designations: a gross pay cap action and a new statutory switches panel.
- Mockup: [docs/payroll-operations-mockup.html](payroll-operations-mockup.html), screen `desig`.

### 5.1 Removed

**R-5 `PUT /admin/masterdata/designations/{id}/statutory-settings`** (body `{pfEnabled, esicEnabled, gratuityEnabled, maxDailyGrossPayCap}`)
- Replaced by:
  - A-11 `PUT /admin/masterdata/designations/{id}/gross-pay-cap`, for the cap alone;
  - A-12 to A-14, `/admin/payroll/designations/{designationId}/statutory`, for the switches.
- How the flow changes:
  - The switches are now per statutory category. EPF, ESIC and GRATUITY are seeded, and a Super Admin can add categories.
  - Each change is dated (a future date), has a reason, and stays in history.
  - A category with no change at all is On.
  - A category applies to a credit only when all three are true:
    - it is active in the law (Statutory, §6.2);
    - it is switched on in the vacancy's Pay Structure;
    - it is On for the designation.

### 5.2 Changed

- **C-18 to C-26, designations.** All return `DesignationResponse`:
  - `GET /admin/masterdata/designations`;
  - `POST /admin/masterdata/designations`;
  - `GET .../{id}`;
  - `PUT .../{id}`;
  - `DELETE .../{id}/image`;
  - `PUT .../{id}/image`;
  - `DELETE .../{id}/skill-category`;
  - `PUT .../{id}/skill-category`;
  - `POST .../{id}/status`.

  `pfEnabled`, `esicEnabled` and `gratuityEnabled` are removed. The response is now `{id, name, status, imageUrl, industries, skillCategoryId, skillCategoryName, maxDailyGrossPayCap}`.
- **C-27 to C-31, skill categories.** These are `GET /admin/masterdata/skill-categories`, `POST`, `GET .../{id}`, `PUT .../{id}` and `POST .../{id}/status`. Their `designations[]` loses the same three fields.
- **C-32 `GET /admin/workers/filter-options`.** Its `designations[]` loses the same three fields.
- What to do: remove the three flags wherever they are shown or typed. The permissions are unchanged (`designation.*`, `skill_category.*`, `workers.view`).

### 5.3 Added

**A-11 `PUT /admin/masterdata/designations/{id}/gross-pay-cap`**: set or remove the daily gross pay cap.
- **Super Admin only.** `designation.edit` is not enough.
- Body: `{"maxDailyGrossPayCap": 1500.00}`.
  - Send null, or leave the field out, to remove the cap.
  - Otherwise the value must be at least 0.01, with up to 8 digits before the point and 2 after.
- Response: the `DesignationResponse`, wrapped in the envelope like every other endpoint.
- **Errors:**
  - 400 for 0 or less.
  - 403 `ACCESS_DENIED` when the user is not a Super Admin.
  - 404 "Designation not found".
- Publish compares a vacancy's gross pay per day with this cap (§4.2, publish step 5).

**A-12 `GET /admin/payroll/designations/{designationId}/statutory?asOf=`**: the statutory switches panel.
- Permission: `payroll.setup_view`.
- `asOf` is optional; it defaults to today (IST).
- **Response:** `{designationId, designationName, asOf, categories[]}`.
  - Each category: `{statutoryCategoryId, code, name, enabled, current, upcoming[]}`.
  - `enabled` is the state on `asOf`.
  - `current` is the change in force (left out when there is none). `upcoming[]` are the scheduled changes.
  - A change row: `{id, enabled, effectiveFrom, reason, status, createdBy, createdAt}`, where `status` is ACTIVE or CANCELLED.

```json
{"designationId": "de000000-0000-0000-0000-000000000001", "designationName": "Apprentice", "asOf": "2026-12-23", "categories": [{"statutoryCategoryId": "5c000000-0000-0000-0000-000000000001", "code": "EPF", "name": "EPF", "enabled": true, "upcoming": [{"id": "5d000000-0000-0000-0000-000000000001", "enabled": false, "effectiveFrom": "2027-01-01", "reason": "Apprentices are exempt", "status": "ACTIVE", "createdBy": {"id": "ab000000-0000-0000-0000-000000000009", "name": "Super Admin One", "userType": "ADMIN"}, "createdAt": "2026-12-23T06:00:00Z"}]}]}
```

**A-13 `PUT /admin/payroll/designations/{designationId}/statutory`**: schedule On or Off changes from a date.
- **Super Admin only.**
- Body: `{effectiveFrom, reason (at most 500 characters), switches[{statutoryCategoryId, enabled}]}`. List each category once.

```json
{"effectiveFrom": "2027-01-01", "reason": "Apprentices are exempt", "switches": [{"statutoryCategoryId": "5c000000-0000-0000-0000-000000000001", "enabled": false}]}
```

- **Response:** `{designation, message, warnings[]}`.
  - `designation` is the A-12 shape.
  - Example `message`: "From 01-Jan-2027, Apprentice: EPF Off. Until then the current switches stay."
- **Errors:** 422 with `fieldErrors`:

| `field` | Messages |
|---|---|
| `reason` | "Reason is required." (a reason over 500 characters gives 400 "Request validation failed" first) |
| `effectiveFrom` | "Pick a future date." |
| `switches` | "Pick at least one category to switch." |
| `switches[i].statutoryCategoryId` | "Unknown statutory category."; "<Name> is listed twice."; "A change for <Name> from <date> is already scheduled. Cancel it first." |
| `switches[i].enabled` | "Choose On or Off for <Name>."; "<Name> is already On on <date>." (or "Off") |

**A-14 `DELETE /admin/payroll/designations/{designationId}/statutory/{switchId}`**: cancel a scheduled change.
- **Super Admin only.**
- The row is kept, as CANCELLED.
- Response: the same shape as A-13, with the message "Scheduled change cancelled."
- **Errors:**
  - 404 "Designation switch change not found".
  - 422 "This change was already cancelled."
  - 422 "This switch is in force since <date>. A switch in force can't be cancelled; schedule a new change instead."

---

## 6. Payroll Setup: Statutory, Pay Structures, Deduction Types, Payroll Settings

These four new screens replace Payroll → Configuration.
- Mockup: [docs/payroll-redesign-mockup.html](payroll-redesign-mockup.html), screens `ps`, `stat`, `ded` and `set`.
- **Reading** needs `payroll.setup_view`.
- **Every write is Super Admin only**, except Deduction Types, which use `payroll.deduction_type_manage`.

### 6.1 Removed (23)

**Pay components, R-6 to R-16.** They are replaced by Pay Structures (§6.3).
- Components now live inside a Pay Structure **version**.
- Every change is made in a **draft**, and takes effect when the draft is **activated** from a date.

| Id | Old endpoint | New endpoint |
|---|---|---|
| R-6 | `GET /admin/pay-components` | A-25 `GET /admin/payroll/pay-structures`, then A-28 `GET .../{id}/versions/{versionId}` (the components are in `sections[]`) |
| R-7 | `POST /admin/pay-components` | A-29 start a draft, then A-32 `POST .../{id}/draft/components` |
| R-8 | `POST /admin/pay-components/bulk-status` | A-35, one component at a time, then Activate (A-40) |
| R-9 | `GET /admin/pay-components/{id}` | A-28 |
| R-10 | `POST /admin/pay-components/{id}/status` | A-35 `PATCH .../draft/components/{componentId}/status` with `{active, expectedRevision}` |
| R-11 | `GET /admin/pay-components/statutory-mappings` | The ticks on each component: `statutoryCategoryIds` and `countsAsWages` (A-28) |
| R-12 | `POST /admin/pay-components/statutory-mappings` | The ticks in the component form (A-32, A-34) |
| R-13 | `POST /admin/pay-components/statutory-mappings/bulk-status` | None |
| R-14 | `GET /admin/pay-components/statutory-mappings/current` | The version in force (A-28) |
| R-15 | `GET /admin/pay-components/statutory-mappings/{id}` | A-28 |
| R-16 | `POST /admin/pay-components/statutory-mappings/{id}/status` | Untick in a draft (A-34), then Activate |

How the old statutory mapping is replaced:
- The old mapping meant "this component is excluded from WAGE_BASE_TEST".
- Now each component has:
  - the statutory ticks, `statutoryCategoryIds`;
  - the "Counts as wages" tick, `countsAsWages`, used by the 50% rule.
- Each structure has a statutory switch row, set with A-38.

**Payroll rates, R-17 to R-22.** These were `GET /admin/payroll-rates`, `POST /admin/payroll-rates`, `POST .../bulk-status`, `GET .../current`, `GET .../{id}` and `POST .../{id}/status`.
- The statutory percentages are now the **rows of the EPF, ESIC and GRATUITY categories**. Read them with A-19, and change them from a date with A-22 (preview first with A-23).
- Every other rate is now a **Payroll Setting**. Read them with A-42, and schedule a change with A-44.
- History: A-20 for statutory, A-43 for settings.
- There is no status toggle and no bulk action. The only undo is cancelling a **future** change (A-24 or A-46).

**Old payroll settings, R-23 to R-28.**

| Id | Old endpoint | New endpoint |
|---|---|---|
| R-23 | `GET /admin/payroll-settings` | A-42 `GET /admin/payroll/settings` |
| R-24 | `POST /admin/payroll-settings` | A-44 `POST /admin/payroll/settings` (preview first with A-45) |
| R-25 | `POST /admin/payroll-settings/bulk-status` | None. A-46 cancels a future change. |
| R-26 | `GET /admin/payroll-settings/current` | The `current` field of each A-42 row |
| R-27 | `GET /admin/payroll-settings/{id}` | A-43 `GET /admin/payroll/settings/{key}/history` (by key, not id) |
| R-28 | `POST /admin/payroll-settings/{id}/status` | A-46 `DELETE /admin/payroll/settings/{id}` (future changes only) |

### 6.2 Statutory (A-19 to A-24)

| Id | Endpoint | Permission |
|---|---|---|
| A-19 | `GET /admin/payroll/statutory-categories?asOf=` | `payroll.setup_view` |
| A-20 | `GET /admin/payroll/statutory-categories/{id}/versions` | `payroll.setup_view` |
| A-21 | `POST /admin/payroll/statutory-categories` | Super Admin |
| A-22 | `POST /admin/payroll/statutory-categories/{id}/versions` | Super Admin |
| A-23 | `POST /admin/payroll/statutory-categories/{id}/versions/preview?sampleMonthlyBase=` | Super Admin |
| A-24 | `DELETE /admin/payroll/statutory-categories/{id}/versions/{versionId}` | Super Admin |

**A-19, the list.**
- `asOf` is optional; it defaults to today (IST).
- Returns `[{id, code, name, displayOrder, inForce, upcoming[]}]`. `inForce` is the version in force on `asOf`, left out when there is none.
- **A version:** `{id, effectiveFrom, status, categoryActive, eligibilityRule, wageLimit, eligibilityPeriod, applyFiftyPercentRule, lateNotice, reason, createdAt, createdBy, rows[]}`.
  - `status`: ACTIVE or CANCELLED.
  - `eligibilityRule`: EVERYONE or WAGE_LIMIT.
  - `eligibilityPeriod`: MONTH or HALF_YEAR.
- **A row:** `{componentId, rateId, displayOrder, name, paidBy, reportField, active, ratePercent, wageCeiling, stopAtAge, moveToComponentId, moveToName, rounding}`.
  - `paidBy`: WORKER or COMPANY.
  - `rounding`: UP, NEAREST or NONE.

```json
[{"id": "5c000000-0000-0000-0000-000000000002", "code": "ESIC", "name": "ESIC", "displayOrder": 2, "inForce": {"id": "5e000000-0000-0000-0000-000000000002", "effectiveFrom": "2026-01-01", "status": "ACTIVE", "categoryActive": true, "eligibilityRule": "WAGE_LIMIT", "wageLimit": 21000.00, "eligibilityPeriod": "HALF_YEAR", "applyFiftyPercentRule": true, "lateNotice": false, "rows": [{"componentId": "5f000000-0000-0000-0000-000000000006", "name": "Employee ESIC", "paidBy": "WORKER", "reportField": "ESIC file: IP share", "active": true, "ratePercent": 0.7500, "rounding": "UP"}]}, "upcoming": []}]
```

**A-20, history.**
- Returns every version, newest first, CANCELLED ones included.
- Unknown category: 404.

**A-22, "Change from a date"**, which saves a new version.
- **Category fields:**
  - `effectiveFrom`: from tomorrow (IST). Today or a past date is allowed only with `lateNotice: true`.
  - `reason`: required, at most 500 characters.
  - `categoryActive`, `eligibilityRule`, `eligibilityPeriod`, `applyFiftyPercentRule`.
  - `wageLimit`: required with WAGE_LIMIT.
- **`rows[]`**, 1 to 50 rows:
  - List every existing row once, by `componentId`. A row without a `componentId` is a new row.
  - `name`: at most 100 characters, unique across all categories.
  - `paidBy`, `reportField` (at most 100 characters), `active`.
  - `ratePercent`: 0 to 100, up to 4 decimals. A new row must be above 0.
  - `wageCeiling`: optional, above 0.
  - `stopAtAge` and `moveToComponentId`: send both or neither.
  - `rounding`.
- Returns `{categoryId, categoryCode, categoryName, version, warnings[]}`.
- **Errors:** the field shape is checked first. A missing `reason`, `effectiveFrom` or row `name`, a text over its length, more than 50 rows, or a `ratePercent` with more than 4 decimals gives 400 "Request validation failed". The rules give 422 with `fieldErrors` (for example `rows[2].ratePercent`, or `wageLimit` missing with WAGE_LIMIT). Non-blocking warnings come back in `warnings`.
- **Since step 2d** (§1.12; built and tested 26 Dec 2026, on Azure dev since 27 Dec 2026, revision 0000087), a moment after the save the owner of each company with a running vacancy the change reaches is emailed, a late notice too. The email shows the version's `reason` (usually the government notification). The response doesn't change; the change-notices list shows who was told.
- **Since step 2a-3, a late notice** (`lateNotice: true`) gets one of three warnings saying what payroll does with the credits already made (texts in §1.10), the same on the preview (A-23). Saving one starts payroll's arrears pass right after it commits: show the warnings as sent, and offer a link to the late-notices list (§7.2).

```json
{"effectiveFrom": "2027-04-01", "reason": "New ESIC rates notified", "categoryActive": true, "eligibilityRule": "WAGE_LIMIT", "wageLimit": 21000, "eligibilityPeriod": "HALF_YEAR", "applyFiftyPercentRule": true, "rows": [{"componentId": "5f000000-0000-0000-0000-000000000006", "name": "Employee ESIC", "paidBy": "WORKER", "reportField": "ESIC file: IP share", "active": true, "ratePercent": 0.75, "rounding": "UP"}, {"componentId": "5f000000-0000-0000-0000-000000000007", "name": "Employer ESIC", "paidBy": "COMPANY", "reportField": "ESIC file: employer share", "active": true, "ratePercent": 3.25, "rounding": "UP"}]}
```

**A-21, create a category.**
- Body: `{code, name, firstVersion}`.
  - `code` matches `^[A-Z][A-Z0-9_]*$`, at most 30 characters.
  - `name` is at most 100 characters.
  - `firstVersion` has the A-22 body shape. It must be active, with a future date unless `lateNotice` is true.
- Returns the A-22 shape.
- The new category starts **OFF** in every Pay Structure. A late-notice first version changes no credit already made (its warning says so); since step 2a-3 the late-notices list shows it DONE after the next nightly run.

**A-23, preview.**
- The body is the same as A-22. `sampleMonthlyBase` defaults to 10000. It saves nothing.
- Returns `{changes[], warnings[], sample}`.
  - `changes[]` and `warnings[]` are texts.
  - `sample` is `{monthlyBase, rows[{componentId, name, paidByBefore, paidByAfter, amountBefore, amountAfter}], workerDeductionBefore, workerDeductionAfter, companyCostBefore, companyCostAfter, notes[]}`.
  - **Since step 2d** (§1.12; built and tested 26 Dec 2026, on Azure dev since 27 Dec 2026, revision 0000087), also `impact`: the running vacancies, workers and companies the change reaches, the top 10 companies, `statutoryMoney` (a monthly estimate from last full month's credits) and, for a late notice, `alreadyCredited`. `companiesNotified` is always true here.
- It gives the same 422s as A-22.

**A-24, cancel a future version.**
- The version is kept, as CANCELLED. Returns the A-22 shape.
- **Since step 2d** (§1.12; built and tested 26 Dec 2026, on Azure dev since 27 Dec 2026, revision 0000087), the companies emailed about the version get a "withdrawn" email a moment later.
- **Errors:**
  - 422 when the version is already in force, or is the category's only version.
  - 404 for an unknown version.

### 6.3 Pay Structures (A-25 to A-41)

There are four structures: Salary, Daily, Hourly and Piece Rate.

**Rules for every Pay Structure endpoint:**
- **The revision token.**
  - Every draft write sends `expectedRevision`. Take it from the list row's `revision` (A-25), from form-rules (A-26) or from the last draft response.
  - A stale revision gives 409 `CONFLICT` "Someone else changed this draft just now. Reload it and try again."
- **Draft errors:**
  - Starting a second draft: 409 "This Pay Structure already has a draft. Open it, or discard it first."
  - Working on a draft that doesn't exist: 404 "This Pay Structure has no draft. Start one first."
  - Unknown structure: 404 "Pay Structure not found."
- **The two DELETE endpoints take `expectedRevision` as a query parameter.** Leaving it out gives 400 "Missing parameter 'expectedRevision'".
- **Rule problems** give 422 `BUSINESS_RULE_VIOLATION`.
  - There is one `fieldErrors` entry per problem; `field` is the request property, or is left out.
  - With several problems, the message is "The change has N problems. Fix them and try again."
- **Draft writes return `{draft, componentId, message, warnings[]}`:**
  - `draft` is the full version (the A-28 shape) with its new `revision`;
  - `componentId` is the component the change added;
  - `message` is the toast text;
  - `warnings[]` are rule problems: `{code, severity, componentId, field, detailId, message}`, where `severity` is BLOCK or WARN.

| Id | Endpoint | Permission | What it does |
|---|---|---|---|
| A-25 | `GET /admin/payroll/pay-structures` | `payroll.setup_view` | The four structures |
| A-26 | `GET /admin/payroll/pay-structures/form-rules?vacancyType=` | `payroll.setup_view` | Everything the component dialog and Try it need |
| A-27 | `GET /admin/payroll/pay-structures/{id}/versions` | `payroll.setup_view` | Version history |
| A-28 | `GET /admin/payroll/pay-structures/{id}/versions/{versionId}` | `payroll.setup_view` | One version in full |
| A-29 | `POST /admin/payroll/pay-structures/{id}/draft` | Super Admin | Start a draft |
| A-30 | `DELETE /admin/payroll/pay-structures/{id}/draft?expectedRevision=` | Super Admin | Discard the draft |
| A-31 | `POST /admin/payroll/pay-structures/{id}/draft/copy-from/{sourceStructureId}` | Super Admin | Copy another type into the draft |
| A-32 | `POST /admin/payroll/pay-structures/{id}/draft/components` | Super Admin | Add a component |
| A-33 | `POST /admin/payroll/pay-structures/{id}/draft/components/validate` | Super Admin | Check the component form while typing |
| A-34 | `PUT /admin/payroll/pay-structures/{id}/draft/components/{componentId}` | Super Admin | Save an edited component |
| A-35 | `PATCH /admin/payroll/pay-structures/{id}/draft/components/{componentId}/status` | Super Admin | Make a component active or inactive |
| A-36 | `DELETE /admin/payroll/pay-structures/{id}/draft/components/{componentId}?expectedRevision=` | Super Admin | Delete a component added in this draft |
| A-37 | `PUT /admin/payroll/pay-structures/{id}/draft/order` | Super Admin | Reorder the allowances |
| A-38 | `PUT /admin/payroll/pay-structures/{id}/draft/statutory-categories` | Super Admin | Switch statutory categories on or off |
| A-39 | `POST /admin/payroll/pay-structures/{id}/draft/activation-check` | Super Admin | The Activate dialog's checklist |
| A-40 | `POST /admin/payroll/pay-structures/{id}/draft/activate` | Super Admin | Activate the draft from a date |
| A-41 | `POST /admin/payroll/pay-structures/versions/{versionId}/try` | `payroll.setup_view` | "Try it": one sample credit |

**A-25, the list.**
- Each row: `{id, vacancyType, label, name, rateUnit, revision, lastChangedAt, lastChangedBy, inForce, upcoming[], draft, message}`.
  - `inForce` and `upcoming[]` are `{versionId, versionNo, effectiveFrom}`.
  - `draft` is `{versionId, versionNo, createdAt, createdBy}`, left out when there is no draft.

```json
[{"id": "f2000000-0000-0000-0000-000000000002", "vacancyType": "DAILY", "label": "Daily", "name": "Daily", "rateUnit": "day", "revision": 3, "inForce": {"versionId": "f0000000-0000-0000-0000-000000000002", "versionNo": 1, "effectiveFrom": "2026-01-01"}, "upcoming": []}]
```

**A-26, form-rules.** Use it so the screen hardcodes no rule.
- Returns `{asOf, vacancyType, label, rateUnit, sections[], kinds[], methods[], events[], legalLimits[], fieldLimits, statutoryCategories[], tryIt, cancellation, structureId, revision, draft}`.
  - `legalLimits[]` include the next scheduled change.
  - `fieldLimits` has the lengths, value limits and "starts after" limits.
  - `tryIt` has the Try it fields and their defaults.
  - `draft` has the base candidates.
  - `cancellation` is always null. Read the cancellation windows from the Payroll Setting `CANCELLATION_WINDOWS`.

**A-27, version history.** Newest first: `[{versionId, versionNo, state, effectiveFrom, inForce, upcoming, activatedAt, activatedBy, note, createdAt, createdBy}]`. `state` is DRAFT or ACTIVE.

**A-28, one version.**
- Returns `{structureId, vacancyType, label, rateUnit, versionId, versionNo, state, effectiveFrom, inForce, upcoming, activatedAt, activatedBy, note, revision, checks, sections[], fixedValuesNote, statutoryCategories[], statutoryHeading, statutoryText[]}`.
- `checks` is for drafts only: `{blocks[], warnings[]}`.
- `sections[]` is `{code, title, pctUse, components[]}`. `code` is PAY_RATE_BREAKUP, BENEFITS or EXTRA_PAY; `pctUse` is the 100% check.
- **A component:** `{componentId, kind, builtIn, name, payslipName, active, displayOrder, calculationMethod, methodLabel, value, unitText, insidePayRate, companyMin, companyMax, countsAsWages, statutoryCategoryIds, baseComponents[{componentId, name}], applyBonusCeiling, paidWhen, event, startsAfterHours, formulaText, limitsText, ruleShort, rowNote, canBeInactive, canDelete, draftChange}`.
  - `draftChange` is NEW or CHANGED compared with the latest active version.
  - `startsAfterHours` holds whole numbers here: `{defaultHours, minHours, maxHours}`.
- `statutoryCategories[]` is the structure's switch row: `{statutoryCategoryId, code, name, enabled, activeInLaw}`.

**A-29, start a draft.**
- Body: `{"expectedRevision": 3}`.
- The draft starts as a copy of the highest activated version.

**A-30, discard the draft.** Returns the A-25 row, with the message "Draft discarded."

**A-31, copy from another type.**
- Copies another type's highest activated version into this draft. It creates the draft, or replaces it.
- Body: `{"expectedRevision": 3}`.
- It never refuses because of rule problems. Those show in `draft.checks`, and dropped base items show in `warnings`.

**A-32, add a component.**
- **Body fields:**
  - `section` (required): PAY_RATE_BREAKUP, BENEFITS or EXTRA_PAY. The section decides the kind: Allowance, Other Benefit or Other Extra Pay.
  - `expectedRevision`, `name`, `payslipName` (empty means the same as the name).
  - `calculationMethod`: PCT_OF_PAY_RATE, PCT_OF_COMPONENTS, FLAT_AMOUNT, DAYS_OF_PAY or MULTIPLE_OF_RATE.
  - `value`: at most 4 decimals.
  - `insidePayRate`: Benefits only.
  - `companyMin` and `companyMax`: not for the Pay Rate Breakup.
  - `countsAsWages`.
  - `statutoryCategoryIds[]` and `baseComponentIds[]`, each at most 100.
  - `applyBonusCeiling`: Statutory Bonus only.
  - `paidWhen`: Other Extra Pay only. EVERY_SHIFT, NIGHT_SHIFT, WEEK_OFF_WORKED or FESTIVAL_WORKED.
  - `startsAfterHours`: Overtime Pay only, `{defaultHours, minHours, maxHours}`.

```json
{"section": "PAY_RATE_BREAKUP", "expectedRevision": 4, "name": "Shift Allowance", "payslipName": "Shift", "calculationMethod": "PCT_OF_PAY_RATE", "value": 5, "countsAsWages": false, "statutoryCategoryIds": []}
```

**A-33, validate while typing.**
- The body is the A-32 form, plus an optional `componentId` (when editing) and a `requestId`, which is echoed back.
- Returns `{requestId, revision, ok, problems[], warnings[], checks, pctUse, methods[], effectiveMethod, unitLabel, baseCandidates[], droppedBaseItems[], formulaText, limitsText}`.
- Rule problems never make it a 422.
- **Errors:**
  - 404 for an unknown structure or component, or when there is no draft.
  - 400 for a new component without a section.

**A-34, save an edited component.**
- Send the whole form (the A-32 fields without `section`).
- 404 when the draft has no such component.

**A-35, active or inactive.**
- Body: `{"active": false, "expectedRevision": 5}`.
- Basic Pay, the balance, Statutory Bonus and Earned Leave can't be made inactive (422). Each component's `canBeInactive` (A-28) says whether the action is allowed.
- Making a component active again can be refused when the inside of the pay rate would go over 100%.

**A-36, delete a component.**
- Only a component added in this draft, and not used as a base anywhere else, can be deleted.
- Built-ins, and components that are in an activated version, are refused (422). Each component's `canDelete` (A-28) says whether the action is allowed.

**A-37, reorder the allowances.**
- Body: `{allowanceIds[], expectedRevision}`. List every allowance of the draft, inactive ones too; at most 100.
- **Errors:**
  - 422 "The order must list every allowance of this draft exactly once."
  - 422 when an allowance would use one that is worked out after it.

**A-38, statutory switch row.**
- Body: `{categories[{statutoryCategoryId, enabled}] (1 to 50), expectedRevision}`. Only the listed categories change.
- Switching on is refused for a category that is inactive in the law and has no scheduled change that activates it.
- An unknown category gives 422 "Unknown statutory category."

**A-39, activation check.**
- Body: `{"effectiveFrom": "2027-01-01"}`. It saves nothing.
- Returns `{items[{status, text, code, componentIds}], canActivate, blockCount, warnCount, revision}`. `status` is OK, WARN or BLOCK.

**A-40, activate.**
- Body: `{"effectiveFrom": "2027-01-01", "note": "Adds Shift Allowance", "expectedRevision": 6}`. The note is at most 500 characters.
- `effectiveFrom` must be today or later, and after every activated version's date.
- Any BLOCK line gives 422, with each block as a `fieldErrors` entry. WARN lines come back in `warnings`.
- **What happens on success:**
  - The draft becomes ACTIVE and read-only.
  - Vacancies published on or after the date get this version.
  - Running vacancies keep their locked version. Since step 2e (§1.13; on Azure dev since 27 Dec 2026, revision 0000089), a Super Admin can move them to the new version from a future date, and the answer's `message` says so: "Daily v3 activated from 01-Feb-2027. Running vacancies keep their version. Use Move to a newer version on a vacancy's pay terms to move them." (before V89 it ends at "keep their version.").

**A-41, Try it.**
- **Body:** `{payRate, minimumDailyWage, units, hours, daysInMonth, workedShifts, workerAge, esicEligible, nightShift, employeePfAlreadyThisMonth, companyValues, serviceFeePercent, asOf}`.
  - `payRate` and `minimumDailyWage` are required. `units` is also required on Piece Rate.
  - `companyValues` is a map from component id to a number.
- **Response:** `{structureId, vacancyType, versionId, versionNo, state, asOf, inputsUsed, assumptions[], serviceFeePercent, gstPercent, statutoryVersionsUsed[], earning, minimumWageFloor, minWageTopUp, lowDay, belowZero, benefitPayout, benefitPayoutLabel, lines[], statutoryRows[], totals, overtime, paidPerEvent[], notes[]}`.
  - Amounts have 6 decimals.
  - `benefitPayout` is WITH_EACH_CREDIT or INTO_FUND.
- **Errors:**
  - 422, for example "Overtime Pay must be between 1× and 3×." or "No value for “GST” on 01-Jan-2027."
  - 404 for an unknown version.
  - With several input problems, the message is "The Try it inputs have N problems. Fix them and try again."

Enum values used on these screens:

| Enum | Values |
|---|---|
| `kind` (ComponentKind) | BASIC_PAY, BALANCE_OF_PAY_RATE, ALLOWANCE, STATUTORY_BONUS, EARNED_LEAVE, OTHER_BENEFIT, OVERTIME_PAY, NIGHT_ALLOWANCE, WEEK_OFF_WORK_PAY, FESTIVAL_PAY, CANCELLATION_COMPENSATION, OTHER_EXTRA_PAY |
| `calculationMethod` | PCT_OF_PAY_RATE, PCT_OF_COMPONENTS, FLAT_AMOUNT, DAYS_OF_PAY, MULTIPLE_OF_RATE |
| `paidWhen` (PayEvent) | EVERY_SHIFT, NIGHT_SHIFT, WEEK_OFF_WORKED, FESTIVAL_WORKED, OVERTIME_HOURS, LATE_CANCELLATION |
| `section` | PAY_RATE_BREAKUP, BENEFITS, EXTRA_PAY |

### 6.4 Deduction Types (A-15 to A-18)

| Id | Endpoint | Permission |
|---|---|---|
| A-15 | `GET /admin/payroll/deduction-types?status=` | `payroll.deduction_type_manage` OR `deduction.view` OR `deduction.create` |
| A-16 | `POST /admin/payroll/deduction-types` | `payroll.deduction_type_manage` |
| A-17 | `PUT /admin/payroll/deduction-types/{id}` | `payroll.deduction_type_manage` |
| A-18 | `PATCH /admin/payroll/deduction-types/{id}/status` | `payroll.deduction_type_manage` |

**A-15, the list.** It feeds the Deduction Types screen, and the type picker and filter on the Deductions screens.
- `status` is optional: ACTIVE or INACTIVE.
- Returns `[{id, name, payslipName, needsApproval, displayOrder, status, createdAt, updatedAt}]`, in screen order.
- Seeded types:
  - Food, Accommodation and Travel, which need no approval;
  - Custom (payslip name "Other deduction"), which needs approval.

```json
[{"id": "7d000000-0000-0000-0000-000000000004", "name": "Custom", "payslipName": "Other deduction", "needsApproval": true, "displayOrder": 4, "status": "ACTIVE", "createdAt": "2026-12-23T06:00:00Z", "updatedAt": "2026-12-23T06:00:00Z"}]
```

**A-16, add a type, and A-17, edit a type.**
- Body: `{name, payslipName, needsApproval}`.
  - `name` is at most 100 characters, and unique ignoring capitals and spaces.
  - `payslipName` is at most 100 characters; blank means the same as the name.
  - `needsApproval` is required.
- Returns `{deductionType, message}`, for example the message "Added Uniform wash. No code change needed."
  - A new type goes last and starts Active.
  - A rename also shows on old credits.
- **A Super Admin is needed** to add a type with `needsApproval: false`, or to switch an existing type from true to false.
  - Anyone else gets 403 `ACCESS_DENIED` with the generic message "You do not have permission to perform this action".
  - So hide or disable that choice for anyone who is not a Super Admin.
- **Errors:**
  - 400 "Request validation failed" when `name` or `payslipName` is longer than 100 characters.
  - 422 with `fieldErrors`:
    - `name`: "Name is required."; "“<name>” already exists (names ignore capital letters and spaces)."
    - `needsApproval`: "Choose whether this type needs approval."
  - 404 "Deduction type not found".

```json
{"name": "Uniform wash", "payslipName": "", "needsApproval": true}
```

**A-18, Active or Inactive.**
- Body: `{"status": "INACTIVE"}`. It sets an explicit target; it is not a toggle.
- An Inactive type can't be used for new deductions; existing deductions keep applying.

### 6.5 Payroll Settings (A-42 to A-46)

| Id | Endpoint | Permission |
|---|---|---|
| A-42 | `GET /admin/payroll/settings?asOf=` | `payroll.setup_view` |
| A-43 | `GET /admin/payroll/settings/{key}/history` | `payroll.setup_view` |
| A-44 | `POST /admin/payroll/settings` | Super Admin |
| A-45 | `POST /admin/payroll/settings/preview` | Super Admin |
| A-46 | `DELETE /admin/payroll/settings/{id}` | Super Admin |

**A-42, the list.** Every setting, in screen order.
- **A setting row:** `{key, group, groupLabel, label, type, unit, changesOnlyFromFirstOfMonth, usedFor, choices[{value, label}], limits{min, minExclusive, max, wholeNumber}, current, upcoming[]}`.
  - `type` is NUMBER, CHOICE, MONTH_DAYS, TIME_WINDOW or CANCELLATION_WINDOWS.
  - `current` is the change in force; `upcoming[]` are the later changes.
- **A change row:** `{id, key, value, displayValue, effectiveFrom, reason, status, createdBy, createdAt}`, where `status` is ACTIVE or CANCELLED.
- Build the screen from this metadata. Don't hardcode the keys.

**A-43, history.**
- Change rows, newest first, CANCELLED ones included.
- An unknown key is a 400.

**A-44, schedule a change.**
- Body: `{key, value, effectiveFrom, reason}`.
  - `value` is raw JSON, shaped by the setting's `type` (table below).
  - `effectiveFrom` must be a future date. For MONTH_DAYS it must be the 1st of a month.
  - `reason` is required, at most 500 characters.
- Returns `{setting, message, warnings[]}`, for example the message "Normal working-day hours changes to 9 hours from 01-Jan-2027. Until then the current value stays."
  - Since step 1h-4, `warnings[]` can hold the overtime warning described under A-45. It never blocks: the change is saved.
- **Since step 2d** (§1.12; built and tested 26 Dec 2026, on Azure dev since 27 Dec 2026, revision 0000087), a moment after the save the owner of each company with a running vacancy the setting reaches is emailed. Not for the 8 settings that reach no vacancy: their preview says `companiesNotified: false`. The email doesn't show the change's `reason`: it is internal, kept for the audit trail. The response doesn't change.
- **Errors:** 422 with `fieldErrors`. The cases are:
  - a value outside its limits;
  - a second change on the same date;
  - the value already in force ("That is already the value on <date>.");
  - grace minimum, default and maximum out of order (minimum ≤ default ≤ maximum).

```json
{"key": "MONTH_DAYS", "value": {"mode": "FIXED", "days": 26}, "effectiveFrom": "2027-02-01", "reason": "Fixed 26-day month agreed"}
```

**A-45, preview.**
- The same body; `reason` is not needed. It saves nothing.
- Returns `{key, effectiveFrom, valueBefore, displayBefore, valueAfter, displayAfter, text, warnings[]}`. `text` includes a worked example for Month days and Cancellation.
  - **Since step 2b** (§1.11), when the new Month days value is Fixed, `text` ends with "Fixed adds a month-end adjustment line to each Salary worker's month. Until the CA confirms how statutory treats it, the line carries no PF, ESIC, Bonus or EL, so keep Calendar in production." It used to end with "Payroll pays calendar days until the Fixed month-end adjustment arrives (Phase 2)." A change back to Calendar has no note. Show `text` as sent.
- **Since step 2d** (§1.12; built and tested 26 Dec 2026, on Azure dev since 27 Dec 2026, revision 0000087), also `impact`: the running vacancies the setting reaches (`scope` says which), their workers and companies, the top 10 companies, and `companiesNotified` (whether saving emails those companies). No money: `text` keeps the worked examples.
- **`warnings[]`** (new in step 1h-4) is always present and usually empty. It lists what saving would warn about; A-44 returns the same texts after the save. Show them as yellow notices on the preview step and after the save, and never disable Save for them.
  - Today there is one warning. It appears when lowering the Forgotten check-out cut-off (`FORGOTTEN_CHECKOUT_CUTOFF_HOURS`), or raising the Earliest check-in (`EARLIEST_CHECK_IN_HOURS`: more hours before the shift start), would leave PUBLISHED vacancies that allow overtime, and still run then, unable to record it: their overtime "starts after" hours no longer fall inside the check-out window (§11.6).
  - It names only the vacancies whose overtime could be recorded before the change and can't after it: up to 10 codes, then "and K more". The company's grace and later scheduled changes of either setting are not counted.
  - Example: "From the 10-Jan-2027 shift, no overtime could be recorded on 1 published vacancy that allows it: a check-out would be taken only until before the overtime starts. VAC0000001 (starts after 1 h; check-out taken until 1 h after the shift end). This vacancy is already published, so its “starts after” hours are locked. Publishing checks overtime against the settings in force on the day of publishing, so a vacancy published before this change takes effect isn't checked against it."
  - With several vacancies it reads "... on 12 published vacancies that allow it: ..." and "These vacancies are already published, so their “starts after” hours are locked.", with the same last sentence. A window of zero reads "no check-out after the shift end" instead of "check-out taken until ...".

**A-46, cancel a future change.**
- The change is kept, as CANCELLED. Returns `{setting, message, warnings[]}`.
- **Since step 2d** (§1.12; built and tested 26 Dec 2026, on Azure dev since 27 Dec 2026, revision 0000087), the companies emailed about the change get a "withdrawn" email a moment later.
- **Errors:**
  - 404 "Payroll setting change not found".
  - 422 "This change was already cancelled."
  - 422 "This value is in force since <date>. A value in force can't be cancelled; schedule a new change instead."

**Value shapes by `type`:**

| `type` | `value` | Field errors |
|---|---|---|
| NUMBER | `9` | Outside `limits` |
| CHOICE | `"BLOCK"`: one of `choices[].value` | |
| MONTH_DAYS | `{"mode": "CALENDAR"}` or `{"mode": "FIXED", "days": 26}`; `days` is 20 to 31 | `value.mode`: "Pick Calendar (CALENDAR) or Fixed (FIXED)." |
| TIME_WINDOW | `{"start": "22:00", "end": "06:00"}` | "The start and end can't be the same time."; `value.start` and `value.end`: "Enter the time as HH:mm (24-hour), for example 22:00." |
| CANCELLATION_WINDOWS | `[{"withinHours": null, "percent": 0}, {"withinHours": 24, "percent": 25}, {"withinHours": 12, "percent": 50}, {"withinHours": 3, "percent": 100}]`. The first window has no hours. The hours go down and the percent never goes down. | "Send the windows as a list, the first one without hours."; "Add at least one window after the first."; `value[i].withinHours` and `value[i].percent` |

**The 27 keys, in screen order.** Groups (`groupLabel`):
- MONTH_AND_TIME ("Month & time");
- LEGAL_LIMITS ("Legal limits");
- DEDUCTIONS ("Deductions");
- PIECE_RATE ("Piece rate");
- CANCELLATION ("Cancellation");
- FUNDS ("Funds");
- ALERTS ("Alerts");
- ATTENDANCE_AND_VACANCY ("Attendance & vacancy");
- BILLING ("Billing").

| # | Key | Group | Label | Type, unit, limits | Value after the deploy |
|---|---|---|---|---|---|
| 1 | MONTH_DAYS | Month & time | Month days | MONTH_DAYS; changes only from the 1st of a month | New; seeded CALENDAR |
| 2 | NORMAL_WORKING_DAY_HOURS | Month & time | Normal working-day hours | NUMBER, hours, 1 to 24 | Copied from the old payroll rate |
| 3 | NIGHT_SHIFT_WINDOW | Month & time | Night shift window | TIME_WINDOW | New; seeded 22:00 to 06:00 |
| 4 | STATUTORY_MIN_BONUS_PERCENT | Legal limits | Bonus legal minimum | NUMBER, %, 0 to 100 | Copied |
| 5 | BONUS_BASE_CEILING | Legal limits | Bonus base ceiling | NUMBER, ₹, above 0 | Copied |
| 6 | STATUTORY_MIN_OVERTIME_MULTIPLIER | Legal limits | Overtime legal minimum multiplier | NUMBER, ×, 1 to 10 | New; seeded 2 |
| 7 | STATUTORY_MIN_EL_DAYS_SALARY | Legal limits | EL floor (Salary) | NUMBER, days / month, 0 to 31 | New; seeded 1.25 |
| 8 | SALARY_MIN_WAGE_CHECK_DAYS | Legal limits | Salary minimum-wage check: days | NUMBER, days, whole, 20 to 31 | The old STANDARD_MONTH_DAYS, renamed |
| 9 | MAX_TOTAL_DEDUCTION_PERCENT | Deductions | Maximum total deductions | NUMBER, % of gross, 0 to 100 | New; seeded 50 |
| 10 | MIN_WAGE_WALL | Deductions | Minimum-wage wall | CHOICE: ON, OFF | New; seeded ON |
| 11 | PIECE_RATE_MIN_WAGE_TOP_UP | Piece rate | Minimum-wage top-up for Piece Rate | CHOICE: ON, OFF | New; seeded OFF |
| 12 | CANCELLATION_WINDOWS | Cancellation | Cancellation Compensation windows | CANCELLATION_WINDOWS | New; seeded as in the table above |
| 13 | CANCELLATION_PIECE_RATE_DAY_WAGE | Cancellation | Piece Rate one-day wage (for cancellation) | NUMBER, ₹, 0 or more | New; seeded 300 |
| 14 | BONUS_EL_PAYOUT_OTHER | Funds | Bonus & EL payout: Daily / Hourly / Piece | CHOICE: WITH_EACH_CREDIT, INTO_FUND | New; seeded WITH_EACH_CREDIT |
| 15 | BONUS_EL_PAYOUT_SALARY | Funds | Bonus & EL payout: Salary | CHOICE: WITH_EACH_CREDIT, INTO_FUND | New; seeded INTO_FUND |
| 16 | GROSS_PAY_CAP_ENFORCEMENT | Alerts | Gross pay cap enforcement | CHOICE: WARN, BLOCK | Copied from the old payroll setting |
| 17 | GRACE_PERIOD_DEFAULT_MINUTES | Attendance & vacancy | Grace period: default | NUMBER, minutes, whole, 0 to 240 | Copied |
| 18 | GRACE_PERIOD_MIN_MINUTES | Attendance & vacancy | Grace period: minimum | NUMBER, minutes, whole, 0 to 240 | Copied |
| 19 | GRACE_PERIOD_MAX_MINUTES | Attendance & vacancy | Grace period: maximum | NUMBER, minutes, whole, 0 to 240 | Copied |
| 20 | EARLIEST_CHECK_IN_HOURS | Attendance & vacancy | Earliest check-in | NUMBER, hours, whole, 0 to 12 | New; seeded 2 |
| 21 | FORGOTTEN_CHECKOUT_CUTOFF_HOURS | Attendance & vacancy | Forgotten check-out cut-off | NUMBER, hours, whole, 1 to 12 | New; seeded 4 |
| 22 | AUTO_EXIT_ABSENCE_DAYS | Attendance & vacancy | Auto-exit absence days | NUMBER, days, whole, 1 to 31 | Copied |
| 23 | AUTO_REFILL_MIN_DAYS_REMAINING | Attendance & vacancy | Auto-refill minimum days remaining | NUMBER, days, whole, 1 to 365 | Copied |
| 24 | TRIAL_MAX_DAYS_SALARY | Attendance & vacancy | Trial max days (Salary) | NUMBER, days, whole, 1 to 31 | Copied |
| 25 | TRIAL_MAX_HOURS_OTHER | Attendance & vacancy | Trial max hours (others) | NUMBER, hours, 1 to 24 | Copied |
| 26 | GST_PERCENT | Billing | GST | NUMBER, %, 0 to 100 | Copied |
| 27 | BILLING_DAY | Billing | Billing day | NUMBER, of the month, whole, 2 to 7 (2 to 28 before step 1i) | New in step 1h-4 (V81); seeded 5. Step 1i (V82) narrows the range and adds the Salary release to its `usedFor` (§1.8) |

**Where the old rate and setting keys went** (the frontend's `RATE_TYPES` and `SETTING_KEYS`):

| Old key | Where it is now |
|---|---|
| EMPLOYEE_PF_PERCENT | EPF row "Employee PF" (WORKER, 12%, wage ceiling 15000) |
| EMPLOYER_EPF_PERCENT | EPF row "Employer EPF" (COMPANY, 3.67%) |
| EMPLOYER_EPS_PERCENT | EPF row "Employer EPS" (COMPANY, 8.33%; it stops at age 58 and its amount moves to Employer EPF) |
| EMPLOYER_EDLI_PERCENT | EPF row "EDLI" (COMPANY, 0.5%) |
| EMPLOYER_PF_ADMIN_PERCENT | EPF row "Admin Charges" (COMPANY, 0.5%) |
| PF_WAGE_CEILING | The `wageCeiling` of a statutory row (seeded on Employee PF only) |
| EMPLOYEE_ESIC_PERCENT | ESIC row "Employee ESIC" (WORKER, 0.75%) |
| EMPLOYER_ESIC_PERCENT | ESIC row "Employer ESIC" (COMPANY, 3.25%) |
| GRATUITY_PERCENT | GRATUITY row "Gratuity" (COMPANY, 4.81%) |
| STANDARD_MONTH_DAYS | Renamed to the setting **SALARY_MIN_WAGE_CHECK_DAYS**. (MONTH_DAYS is a new, separate setting.) |
| STATUTORY_MIN_BONUS_PERCENT, BONUS_BASE_CEILING, GST_PERCENT, NORMAL_WORKING_DAY_HOURS, TRIAL_MAX_DAYS_SALARY, TRIAL_MAX_HOURS_OTHER, AUTO_EXIT_ABSENCE_DAYS, GRACE_PERIOD_DEFAULT_MINUTES, GRACE_PERIOD_MIN_MINUTES, GRACE_PERIOD_MAX_MINUTES, AUTO_REFILL_MIN_DAYS_REMAINING | The setting with the same key |
| DEFAULT_BONUS_PERCENT, DEFAULT_EL_PERCENT | Deleted. The defaults and limits are now the Statutory Bonus and Earned Leave components of each Pay Structure, and a vacancy picks its values through `payValues`. |
| GROSS_PAY_CAP_ENFORCEMENT (old payroll settings) | The setting `GROSS_PAY_CAP_ENFORCEMENT` (CHOICE) |
| `STATUTORY_HEADS = ["WAGE_BASE_TEST"]` | Gone. Use each component's `countsAsWages` tick. |

The statutory figures above are the seeds from 01-Jan-2026, all rounded UP. The screen shows what A-19 returns.

---

## 7. Payroll credits, Retry now, anomalies, reports and month close

Mockup: [docs/payroll-operations-mockup.html](payroll-operations-mockup.html), screens `cred`, `corr`, `sweep`, `close` and `rep`.

### 7.1 Retry now

**C-33 `POST /admin/payroll/credits/sweep`** (`payroll.run_sweep`, no body)
- `data` used to be a number. It is now `PayrollSweepResponse`:
  - Counters: `absencesRecorded`, `assignmentsVisited`, `daysProcessed`, `creditsCreated`, `assignmentsSettled`.
  - `problemCount` and `problems[{vacancyApplicationId, message}]`: the first 100 only.
  - `waitingCount` and `waiting[{vacancyApplicationId, date, reason}]`: the first 100 only.
- **What it is:** the "Retry now" behind the background crediting.
  - It re-walks unsettled assignments up to yesterday and credits what is missing.
  - It records absences, and runs the day-1 no-show and auto-exit rules.
  - It is safe to run again at any time: it never credits a day twice.
- **Since step 1h-4, the nightly job runs this same walk every night at 01:00 India time** (§1.7): the absences close-out, Salary week-off paid days, failed-credit retries, trial release and forfeits, and settling. So nobody has to press it every day.
  - It stays for an admin who wants the credits sooner, for example right after fixing a missing setting.
  - The path, permission, request and response are unchanged. Swagger calls it "retry now" too.
- **What to show:**
  - Keep the button for `payroll.run_sweep` holders, as an optional action labelled "Retry now".
  - Show the counters and both lists, with "showing 100 of N" when a count is above 100.

| `waiting[].reason` | Meaning |
|---|---|
| ATTENDANCE_MISSING | A working day of an active assignment has no attendance row yet |
| APPROVAL_PENDING | A decision about the day is waiting for an admin. This also covers a day already paid whose overtime or week-off work still waits: only that extra is credited later. |
| CHECKOUT_MISSING | The worker checked in but there is no check-out yet; fix it with the forgotten check-out flow |
| UNITS_PENDING | A Piece Rate day whose units are not yet recorded and approved |
| FIRST_DAY_PENDING | A Salary week-off before the worker's first attendance. It is paid once the worker has attended; a day-1 no-show gets nothing. |

```json
{"absencesRecorded": 3, "assignmentsVisited": 41, "daysProcessed": 118, "creditsCreated": 96, "assignmentsSettled": 2, "problemCount": 0, "problems": [], "waitingCount": 1, "waiting": [{"vacancyApplicationId": "a0000000-0000-0000-0000-000000000001", "date": "2026-12-22", "reason": "APPROVAL_PENDING"}]}
```

### 7.2 Credits

**C-34 `GET /admin/payroll/credits`** (`payroll.view_credits`)
- **New parameters:**
  - `trial` (boolean): true lists only trial credits, false only the others.
  - `payrollMonth` (`yyyy-MM`): only the credits paid in that month.
- `creditTypes` is now DAY, SALARY_DAY, OVERTIME, WEEK_OFF_WORK, FESTIVAL_WORK, CORRECTION and, since step 2b, MONTH_END_ADJUSTMENT.
  - TRIAL and FESTIVAL are gone. Sending them gives 400 "Invalid value for parameter 'creditTypes'".
  - A trial day is now a normal credit with `trial: true`.
  - Produced today: DAY, SALARY_DAY, OVERTIME, WEEK_OFF_WORK, since step 2a-2 CORRECTION, since step 2b MONTH_END_ADJUSTMENT (only in Fixed Month days mode), and since step 2f FESTIVAL_WORK (a worked company festival, §1.15).
  - A CORRECTION credit is made by an approved correction request (§1.9). Its amounts are signed changes to the credit it corrects (`correctsCreditId`), so they can be below zero. It carries no deductions.
  - **New in step 2b** (§1.11, built and tested 26 Dec 2026, on Azure dev since 26 Dec 2026, revision 0000085): a MONTH_END_ADJUSTMENT credit is a Salary month's month-end adjustment, one per assignment and month plus a difference row per later change. It is dated on the month's last employed day, has no `attendanceId`, and is either sign. Its statutory, fund, deduction and top-up amounts are 0, so `netAmount` = `grossAmount`. `trial` is true when it was held with the month's undecided unpaid-trial days. Before V86 is deployed, sending this value gives the same 400.
- **Sort keys:** `creditDate` (the default, descending), `payrollMonth`, `creditType`, `status`, `netAmount`, `createdAt`.
- **Row** (`PayrollCreditResponse`): `{id, vacancyApplicationId, workerId, companyId, attendanceId, creditDate, payrollMonth, creditType, vacancyType, trial, status, grossAmount, workerStatutoryTotal, companyStatutoryTotal, fundTotal, totalDeductionsApplied, netAmount, minWageTopUp, belowMinimumWage, overtimeMinutes, releaseKind, releasedAt, correctsCreditId, createdAt}`.
  - Step 1i (§1.8) removed `payrollMonthCloseId` and added `vacancyType` (SALARY, DAILY, HOURLY, PIECE_RATE: the vacancy type the credit was paid under), `releaseKind` (AT_ONCE, MONTH_RELEASE, EXIT) and `releasedAt`. The last two are present only on a RELEASED credit.
  - Removed: `grossEarning`, `basic`, `hra`, `conveyance`, `bonus`, `el`, `employeePf`, `employeeEsic`, `employerPfTotal`, `employerEsic`, `gratuity`.
  - `netAmount`, which goes to the wallet, is gross minus worker statutory, minus the fund total, minus deductions. The server works it out.
- **The status is the money state since step 1i** (§1.8): HELD (an unpaid trial's pay, not payable yet), PENDING (Salary pay waiting for its month's release or the worker's exit), RELEASED and FORFEITED. Labels: Held (trial), Pending, Released, Forfeited. `statuses` takes these four; any other value gives 400 "Invalid value for parameter 'statuses'".
- **What to do:**
  - Show columns `grossAmount`, `workerStatutoryTotal`, `companyStatutoryTotal`, `fundTotal` and `netAmount`.
  - Add a `payrollMonth` column and filter.
  - Flag `belowMinimumWage`, and show `minWageTopUp`.
  - Show the status badge, the job type (`vacancyType`) and, on a Released credit, the release kind (At once, With the month, At exit) and `releasedAt`.
  - Resolve worker and company names once per page (§1.6).
  - Since step 2a-2, show a CORRECTION credit's amounts with their sign, and link `correctsCreditId` to the credit it corrects.
  - Since step 2b, show a MONTH_END_ADJUSTMENT credit's amounts with their sign too. It has no attendance row to link.

```json
{"id": "c7000000-0000-0000-0000-000000000001", "vacancyApplicationId": "a0000000-0000-0000-0000-000000000001", "workerId": "d0000000-0000-0000-0000-000000000001", "companyId": "c0000000-0000-0000-0000-000000000001", "attendanceId": "ad000000-0000-0000-0000-000000000001", "creditDate": "2026-12-22", "payrollMonth": "2026-12", "creditType": "DAY", "vacancyType": "DAILY", "trial": false, "status": "RELEASED", "grossAmount": 800.000000, "workerStatutoryTotal": 96.000000, "companyStatutoryTotal": 163.240000, "fundTotal": 0.000000, "totalDeductionsApplied": 0.000000, "netAmount": 704.000000, "minWageTopUp": 0.000000, "belowMinimumWage": false, "releaseKind": "AT_ONCE", "releasedAt": "2026-12-22T13:46:02Z", "createdAt": "2026-12-22T13:46:02Z"}
```

**C-35 `GET /admin/payroll/credits/{id}`** (`payroll.view_credits`)
- It returns the list fields, plus:
  - `versions`: `{vacancyPayStructureId, payStructureVersionId, payStructureVersionNo, minimumWageRateId}`.
  - `earnings[]`: `{payComponentId, name, payslipName, kind, section, lineKind, insidePayRate, extraPayPart, goesTo, amount}`.
    - `lineKind` is COMPONENT, MONTH_END_ADJUSTMENT or ARREARS. Since step 2a-2, a CORRECTION credit's lines are ARREARS: the change on one component, either sign. Since step 2b, a MONTH_END_ADJUSTMENT credit has exactly one line, `lineKind` MONTH_END_ADJUSTMENT: no `payComponentId`, `name`, `payslipName` or `kind`, section PAY_RATE_BREAKUP, `insidePayRate` true, `goesTo` WALLET, either sign. Label it "Month-end adjustment".
    - `goesTo` is WALLET or FUND.
  - `statutory[]`: `{statutoryComponentId, statutoryComponentRateId, categoryCode, name, lineKind, paidBy, reportField, ratePercent, baseAmount, amount, note}`.
    - **New in step 2a-2:** `lineKind` is CALCULATED (worked out by the engine: every line of an original credit, never negative) or CORRECTION (a correction's change on that row, either sign). Every line saved before V83 is CALCULATED.
    - **New in step 2a-3:** `lineKind` ARREARS, a late notice's rate change on that row (either sign): `baseAmount` is always 0, the rate row and `ratePercent` are the notice's, and `note` shows the working, e.g. "Arrears: ₹500.00 × (1.00% − 0.75%), late government notice of 20-May-2026". Label it "Arrears".
  - `deductions[]`: `{deductionId, deductionTypeId, deductionTypeName, amount, recurring, reason}`. The old `type` field is removed.
  - `snapshot`: the settings and facts the engine used (`settings`, `monthDays`, `facts`, `statutoryVersions`, `eligibility`, `structureNotes`). Show it as a collapsed, read-only JSON view for support, and build no logic on its inner keys. Its `facts` hold a part day's `minutesInShift` and `share` (§11.8).
- **New in step 2a-2, the correction chain** (after `createdAt`; a field that doesn't apply is left out):
  - `payrollCorrectionId`: on a CORRECTION credit, the correction it was posted under (the corrections list's `payrollCorrectionId`).
  - `toRecover`: true for a RELEASED correction whose net is below zero: pay already released that is owed back. It is already inside the released totals, and since wallet v1 it lowers what the worker can withdraw (§1.17). Always false for a credit that isn't a correction. *(Since step 2b also true for a RELEASED MONTH_END_ADJUSTMENT whose net is below zero, but only when some of its work month's Salary day pay was released before it, for example a leaver's adjustment posted after the exit; one released together with the month's Salary days is not to recover, §1.11.)*
  - `correction` (CORRECTION only): the approval record, `{id, source, attendanceApprovalId, statutoryCategoryVersionId, reason, changeSummary, requestedByAdminId, requestedBy, approvedByAdminId, approvedBy, selfApproved, postedAt}`. `requestedBy` (the maker) and `approvedBy` (the checker) are actor objects; an admin no longer found shows as "Unknown admin". **New in step 2a-3:** `source` is ATTENDANCE or LATE_NOTICE. A LATE_NOTICE record (a late notice's arrears, §1.10) has `statutoryCategoryVersionId` (the notice), the reason "Late government notice (<category> from <date>): <the notice's reason>" and the rate changes as `changeSummary`; it has no `attendanceApprovalId`, maker or checker, and `selfApproved` is false.
  - `original` (CORRECTION only): the credit it corrects, `{id, creditType, creditDate, payrollMonth, status, grossAmount, netAmount}`.
  - `corrections[]` (every other credit): the corrections posted against it, oldest first, each `{id, payrollCorrectionId, payrollMonth, status, grossAmount, netAmount, toRecover, createdAt}`. An empty list when none.
- **New in step 2b, the month-end adjustment block** (§1.11; built and tested 26 Dec 2026, on Azure dev since 26 Dec 2026, revision 0000085): `monthEndAdjustment`, between `deductions` and `snapshot`, on a MONTH_END_ADJUSTMENT credit only (left out on every other credit): `{workMonth, trigger, salary, daysInMonth, fixedDays, absenceDivisor, employedDays, unpaidAbsenceDates, paidLeaveDates, waitingDates, paidSalary, formulaAdjustment, floorApplied, target, postedBefore, difference}`.
  - `workMonth` (`yyyy-MM`): the month adjusted, whatever month the credit is paid in. `trigger`: what asked for the check, WALK (the payroll walk reached the month's last employed day), CHECK (the walk's check pass from the assignment's first day, before it settles the assignment), CORRECTION (an approved attendance correction of a day of the month), EL_DRAW (Earned Leave drawn for a past day of the month) or DAY_CREDITED (a day of the ended month credited later by its own event). It doesn't change the figure, and it is left out if the saved name is one the server doesn't know.
  - `salary` (S: the pay rate saved with the month's latest Salary day credit; a difference row keeps the salary of the month's first adjustment), `daysInMonth` (D), `fixedDays` (N; left out in Calendar mode), `absenceDivisor` (M: N in Fixed mode, else D) and `employedDays` (E).
  - `unpaidAbsenceDates` (U is how many), `paidLeaveDates` (days paid as Earned Leave; L is how many) and `waitingDates` (days still waiting, not counted yet): lists of `yyyy-MM-dd`, empty when none.
  - `paidSalary`: what the month's Salary day credits and their corrections (not FORFEITED) paid to the wallet in the Pay Rate Breakup; the adjustment never takes back more. `formulaAdjustment`: max(0, S × (E − L) ÷ D − U × S ÷ M) − S × (E − L − U) ÷ D, which above its floor is U × S × (1 ÷ D − 1 ÷ M). `floorApplied`: true when the floor at −`paidSalary` raised it. `target`: what the month's adjustments should add up to. `postedBefore`: what the month's earlier adjustments (not FORFEITED) had posted. `difference` = `target` − `postedBefore`: this credit's gross and net.
  - On an adjustment, `attendanceId` is left out, `creditDate` is the month's last employed day, `versions` are those of the month's latest Salary day credit, `statutory[]`, `deductions[]` and `corrections[]` are empty (a later change posts a new difference row, never a correction of this one), and `snapshot` holds the month's facts and every step of the arithmetic.
  - The block is read from the saved snapshot. If that can't be read, the block is left out (the server logs a warning) and the raw `snapshot` still shows.
- What to do: show the earnings, statutory rows and deductions as lists built from the data. Never recompute an amount. Since step 2a-2, show the chain: on a correction, its approval record and a link to `original`; on any other credit, its `corrections[]` with links, and "To recover" where `toRecover` is true. Since step 2b, show the `monthEndAdjustment` block on an adjustment as read-only figures (§1.11 "What to build").

Example 4's adjustment (trimmed):

```json
{"creditType": "MONTH_END_ADJUSTMENT", "creditDate": "2026-10-31", "payrollMonth": "2026-10", "vacancyType": "SALARY", "trial": false, "status": "PENDING", "grossAmount": -248.138958, "workerStatutoryTotal": 0.000000, "netAmount": -248.138958, "toRecover": false, "corrections": [], "earnings": [{"section": "PAY_RATE_BREAKUP", "lineKind": "MONTH_END_ADJUSTMENT", "insidePayRate": true, "extraPayPart": false, "goesTo": "WALLET", "amount": -248.138958}], "statutory": [], "deductions": [], "monthEndAdjustment": {"workMonth": "2026-10", "trigger": "WALK", "salary": 20000, "daysInMonth": 31, "fixedDays": 26, "absenceDivisor": 26, "employedDays": 31, "unpaidAbsenceDates": ["2026-10-12", "2026-10-13"], "paidLeaveDates": [], "waitingDates": [], "paidSalary": 18709.677410, "formulaAdjustment": -248.138958, "floorApplied": false, "target": -248.138958, "postedBefore": 0.000000, "difference": -248.138958}}
```

**New in step 2a-2: `GET /admin/payroll/corrections`** (`payroll.view_credits`): the posted corrections (§1.9).
- Parameters: `companyId` and `month` (a payroll month, `yyyy-MM`), both optional; since step 2a-3 also `source` (ATTENDANCE or LATE_NOTICE, optional: left out, both); `page` and `size` (default 100, at most 500).
- The order is fixed: newest `postedAt` first, then `payrollCorrectionId`, then `payrollMonth`. A `sort` is ignored. A bad `companyId`, `month` or `source` gives 400.
- **Row** (`PayrollCorrectionRowResponse`), one per posted correction and payroll month: `{payrollCorrectionId, source, statutoryCategoryVersionId, payrollMonth, companyId, vacancyApplicationId, workerId, workDate, reason, changeSummary, requestedByAdminId, requestedBy, approvedByAdminId, approvedBy, selfApproved, postedAt, status, creditCount, grossChange, netChange, toRecover}`.
  - `status` is the status the row's credits share (a correction's credits of one month move together): PENDING or RELEASED are payable and on the pay slip; HELD waits for an unpaid trial's release; FORFEITED is never paid. Left out if mixed (never expected).
  - `workDate` is the corrected day. `changeSummary` says what changed (times in IST).
  - `requestedBy` (the maker) and `approvedBy` (the checker) are actor objects; an admin no longer found shows as "Unknown admin".
  - **New in step 2a-3:** `source` is ATTENDANCE (an approved attendance correction) or LATE_NOTICE (a late notice's arrears, posted by payroll: one per notice, assignment and day). A LATE_NOTICE row has `statutoryCategoryVersionId` (the notice) and leaves the four admin fields out, with `selfApproved` false.
  - `creditCount`, `grossChange` and `netChange` sum the row's correction credits in any status (signed, 6 decimals).
  - `toRecover` is the net of the row's RELEASED credits that are below zero, as a positive amount (0 when none). It is already inside the released totals.
  - A correction whose credits are paid in two months has a row in each. A correction with no correction credits isn't listed: one that changed no money (for example of a forfeited day), or one that only made new pay payable (for example overtime the day had none of: it is paid as its own OVERTIME credit, on the credits list).
- To see a row's credits, list the credits (C-34) with its `vacancyApplicationId`, `creditTypes=CORRECTION` and `creditDateFrom` = `creditDateTo` = its `workDate`. Open one for the chain (C-35).

**New in step 2a-3: `GET /admin/payroll/late-notices`** (`payroll.view_credits`): every late government notice and what payroll did about it (§1.10). On Azure dev since 26 Dec 2026 (V85).
- No parameters; not paginated (a few a year). Newest saved first, then by id. An empty list when there is none. A cancelled notice isn't listed.
- **Row** (`LateNoticeArrearsResponse`): `{statutoryCategoryVersionId, categoryId, categoryCode, categoryName, effectiveFrom, effectiveTo, reason, savedAt, savedBy, status, notAutomaticReason, rateChanges[], daysPosted, creditsPosted, workerStatutoryTotal, companyStatutoryTotal, lastRunAt, completedAt, lastSummary}`.
  - `statutoryCategoryVersionId` is the notice (its statutory version, as on the history A-20); LATE_NOTICE corrections and ARREARS_NOT_AUTOMATIC anomalies carry the same id.
  - `effectiveTo` is the day before the category's next live version; left out while open. `savedBy` is an actor object.
  - `status`: NOT_STARTED (not picked up yet), PENDING (started, not finished: days to look at, the 10-minute settle time not over, or a failed day retried every night), DONE (every credit got its arrears, needed none, or was flagged for staff) or NOT_AUTOMATIC (it isn't only a rate change: settle by hand). `notAutomaticReason` (NOT_AUTOMATIC only): "Not only a rate change: <reasons>".
  - `rateChanges[]`: `{componentId, name, paidBy, oldRatePercent, newRatePercent}`, in display order; also on a NOT_AUTOMATIC notice; empty for a new category.
  - `daysPosted` (one correction per assignment and day) and `creditsPosted` (one per credit, FORFEITED not counted); `workerStatutoryTotal` and `companyStatutoryTotal` are the signed changes over those credits (6 decimals, 0.000000 when none).
  - `lastRunAt`, `completedAt` (DONE or NOT_AUTOMATIC) and `lastSummary` (what the **last** pass did) are left out before the first pass. The nightly pass that finishes a notice usually finds nothing left, so show `daysPosted` and `creditsPosted` as the totals.
- What to do: a read-only table (§1.10 "What to build"). A row links to the corrections list with `source=LATE_NOTICE`.

### 7.3 Anomalies

**C-36 `GET /admin/payroll/anomalies`, C-37 `POST /admin/payroll/anomalies/{id}/resolve`** (`payroll.manage_anomalies`)
- The `anomalyType` filter and the response add **MISSING_DOB**.
- Its text: "No date of birth on file for this worker, so the statutory age rules (e.g. EPS stops at 58) used age 0."
- All types: MISSING_UAN, MISSING_ESIC, MISSING_DOB, NEGATIVE_NET, DEDUCTION_CAPPED, CORRECTION_LIMITED, DEDUCTION_OVER_WALL, MONTH_NET_NEGATIVE, RELEASE_SHORTFALL, and since step 2a-3 ARREARS_NOT_AUTOMATIC.
- **New in steps 2a-1 and 2a-2** (§1.9). Each names its credit (`payrollCreditId`). Show `details` as sent; the texts are below, with the amounts, names and months the server fills in.
  - CORRECTION_LIMITED (step 2a-1): a correction's statutory increase was cut by the month's wage ceiling. Text: "A correction's statutory increase was cut by the month's wage ceiling: <amount> not deducted: the worker's <row> for <Month yyyy> is at its ceiling (<amount> a month)." (several notes are joined with "; ").
  - DEDUCTION_OVER_WALL (step 2a-1): after a correction lowered a day's pay, the deductions already taken that day no longer fit the wall. Nothing is refunded automatically. Text: "The day's deductions of <amount> no longer fit the <wall> after this correction (<amount> allowed). Refunds aren't automatic yet: settle the difference by hand."
  - MONTH_NET_NEGATIVE (step 2a-2): the worker's payable net for one payroll month (the PENDING and RELEASED credits, across companies) is below zero. One is open per worker and month. Text: "The worker's net pay for <Month yyyy> is <amount> below zero after this credit. It resolves by itself once the month's net is back at zero or more."
    - It resolves by itself, with no admin (`resolvedByAdminId` is left out), and the note "Resolved automatically: the month's net is back at <amount>."
    - Resolving it by hand (C-37) gives 422 "This anomaly resolves by itself once the worker's net for the month is back at zero or more, so it can't be resolved by hand."
  - RELEASE_SHORTFALL (step 2a-2): a trial's release couldn't take part of the released lines off a month's running totals. Text: "Releasing <n> trial credit(s) into <Month yyyy> couldn't take <component>: <amount>, … off the month's running totals; they stay at zero. Check that month's PF/ESIC figures." An admin checks that month's figures and resolves it by hand.
  - The response adds `periodMonth` (`yyyy-MM`): the payroll month of a MONTH_NET_NEGATIVE, left out for every other type. There is no `periodMonth` filter.
- **New in step 2a-3** (§1.10): ARREARS_NOT_AUTOMATIC names the credit whose late-notice arrears payroll couldn't work out by itself (a line capped at a ceiling, moved at an age or cut by an earlier correction, a notice that changes more than rates for that credit, or a saved calculation that can't be read; the credit then gets no arrears on any row). Staff settle that credit's arrears by hand, then resolve it (C-37). A notice raises it at most once per credit, even after it was resolved. Its texts are in §1.10. The response adds `statutoryCategoryVersionId`: the notice, on this type only.

### 7.4 Reports

All four reports need `payroll.view_reports`, and their parameters are required. A missing one now gives 400 "Missing parameter '<name>'" instead of 500.

| Report | What `month` means | Which credits count |
|---|---|---|
| Payslip | Payroll month | Payable only: PENDING and RELEASED (since step 1i) |
| Salary sheet | Payroll month | Payable only |
| ECR/ESIC file | Payroll month | Payable only |
| Earning calendar | **Work** month (the credit's `creditDate`) | Every credit of that work month, HELD and FORFEITED included, with `status` and `payrollMonth` |

Label the month pickers "Payroll month" or "Work month" to match.

**C-40 `GET /admin/payroll/reports/payslip`** (`workerId`, `month`)
- The response: `{workerId, workerCode, workerName, yearMonth, earnings[], workerStatutory[], companyStatutory[], deductions[], totalGross, totalWorkerStatutory, totalCompanyStatutory, totalDeductions, totalToFunds, totalNet, totalPendingNet, totalReleasedNet, toRecover, corrections[], lineItems[]}` (`toRecover` and `corrections[]` since step 2a-2).
- Step 1i added `totalPendingNet` (the net still Pending: Salary pay waiting for its month's release or the worker's exit) and `totalReleasedNet`. Each is its own month total rounded up to the paisa, so together they can differ from `totalNet` by a paisa. Show them as sent, as "of which Pending" and "of which Released" under the net.
- Added:
  - `earnings[]`: `{payComponentId, name, kind, section, goesTo, amount}`;
  - `workerStatutory[]` and `companyStatutory[]`, each `{statutoryComponentId, categoryCode, name, amount}`;
  - `deductions[]`: `{deductionId, deductionTypeId, payslipName, reason, amount}`;
  - `totalGross`, `totalWorkerStatutory`, `totalCompanyStatutory`, `totalToFunds`.
- Removed totals: `totalGrossEarning`, `totalBasic`, `totalHra`, `totalConveyance`, `totalBonus`, `totalEl`, `totalEmployeePf`, `totalEmployeeEsic`, `totalEmployerPf`, `totalEmployerEsic`, `totalGratuity`, `totalOvertimeGross`.
- `lineItems[]` have the new credit row shape (C-34).
- **New in step 2a-2:** `toRecover` and `corrections[]`, after `totalReleasedNet` (before `lineItems`).
  - `corrections[]`: this month's correction credits, one per credit, by work date: `{creditId, payrollCorrectionId, workDate, correctedCreditType, changeSummary, reason, grossChange, workerStatutoryChange, netChange, status, toRecover}`. `workDate` can be in an earlier month. The amounts are signed, with 6 decimals. Every total and list above already includes them: show them as their own "Corrections" block, and never add them again. An empty list when none.
  - `toRecover`: pay already released that is owed back: the net of this month's RELEASED corrections below zero, as a positive amount (0.00 when none). It is already inside `totalReleasedNet`, so since wallet v1 it lowers what the worker can withdraw (§1.17).
  - `lineItems[]` include the correction credits too.
- **New in step 2b** (§1.11; built and tested 26 Dec 2026, on Azure dev since 26 Dec 2026, revision 0000085): every `earnings[]` row gains `lineKind` and `workMonth`, so a row is `{payComponentId, name, kind, section, goesTo, amount, lineKind, workMonth}`.
  - The component rows are `lineKind` COMPONENT, with no `workMonth`.
  - After them comes one row per (month adjusted, destination) for the Fixed-mode month-end adjustments paid this month: `lineKind` MONTH_END_ADJUSTMENT, `workMonth` the month it adjusts (`yyyy-MM`; earlier than `yearMonth` when a difference was posted after its month's release), `name` like "Month-end adjustment (Oct 2026)", section PAY_RATE_BREAKUP, no `payComponentId` or `kind`, either sign, rounded like every month figure. Oldest work month first. Two assignments adjusted for the same month share one row. The UI guide (P7) recommends showing them after the last section's rows, just above the gross, not inside the Pay Rate Breakup group.
  - The totals and `lineItems[]` include the adjustments (`creditType` MONTH_END_ADJUSTMENT). The `corrections[]` block lists corrections only.
  - `toRecover` also counts a RELEASED adjustment below zero, but only one that is to recover (§1.11): released after some of its month's Salary day pay, for example a leaver's adjustment posted after the exit. One released in the same batch as its month's Salary days (the month's release, an exit or a trial's release) was netted there and isn't counted.
  - Example 4's row shows −248.14 since step 2c (rule P rounds each row half-up to the paisa; −248.13 before it). Show the row as sent.
- **Show `companyStatutory[]` and `totalCompanyStatutory` in a separate "Paid by the company, for information" block** (decided 24 Dec, as in the setup mockup v3.4). The company pays them, so they never reduce the worker's `totalNet`.

**C-41 `GET /admin/payroll/reports/salary-sheet`** (`companyId`, `month`)
- Row: `{workerId, workerCode, workerName, creditDaysCount, totalGross, earnings[], totalToFunds, totalWorkerStatutory, totalCompanyStatutory, statutory[], totalDeductions, totalNet, pendingNet, releasedNet}`.
  - `pendingNet` and `releasedNet` were added by step 1i: the worker's net split by money state, each rounded up to the paisa on its own.
  - `statutory[]` is `{statutoryComponentId, categoryCode, name, paidBy, amount}`.
- Removed: `totalGrossEarning`, `totalEmployeePf`, `totalEmployeeEsic`, `totalEmployerPf`, `totalEmployerEsic`, `totalGratuity`.
- `creditDaysCount` can be more than the days in the month, because late credits from earlier months are paid in this one.
- **New rule in step 2a-2 for `creditDaysCount`** (an interim rule, for the CA to confirm): a date counts only when the worker has a DAY or SALARY_DAY credit for it paid this month, and that credit plus its corrections paid this month nets above zero in gross. So a day corrected to Absent drops out; a date whose only credit paid this month is extra pay (for example overtime approved a month late) doesn't count; a worked week-off is one day. A correction paid in a later month never adds or removes a day here: the later month shows the money only. Show the number as sent.
- Since step 2a-2, every amount includes the correction credits paid this month (signed).
- **New in step 2b** (§1.11): `earnings[]` entries gain `lineKind` (COMPONENT or MONTH_END_ADJUSTMENT) and `workMonth` (always left out here). After the component entries, one "Month-end adjustment" entry per worker (`lineKind` MONTH_END_ADJUSTMENT, no `payComponentId` or `kind`) adds up every adjustment paid this month, whatever month it adjusts. Build its column from `lineKind`, not `payComponentId`. A month-end adjustment is never a day: `creditDaysCount` doesn't count it. Every amount includes the adjustments paid this month (signed).

**C-39 `GET /admin/payroll/reports/ecr-esic-file`** (`companyId`, `month`)
- Row: `{workerId, workerCode, workerName, uanNumber, esicNumber, fields[]}`.
  - `fields[]` is `{reportField, categoryCode, paidBy, wages, amount}`.
- Removed: `totalEmployeePf`, `totalEmployerPf`, `totalEmployeeEsic`, `totalEmployerEsic`.
- Show one column or line per `reportField`.
- Since step 2a-2, a correction's statutory lines count in the month the correction is paid: their signed base and amount differences are added to that month's fields.
- Since step 2b, nothing changes here: a month-end adjustment carries no statutory lines for now (interim, until the CA confirms), so it is never in the file.

**C-38 `GET /admin/payroll/reports/earning-calendar`** (`workerId`, `month`)
- Row: `{creditId, creditDate, payrollMonth, companyId, companyName, jobType, correction, correctsCreditId, trial, status, gross, workerStatutory[], workerStatutoryTotal, fundTotal, deductions[], totalDeductionsApplied, net}`.
  - **New in step 2a-2:** `correction` (true for a correction credit) and `correctsCreditId` (the credit it corrects; left out on every other row). A correction is a row of its own on the day it corrects, after that day's own rows, with `jobType` CORRECTION, signed amounts and its `payrollMonth` (the corrected day's month, or a later one when that month was already released).
  - **New in step 2b** (§1.11): a month-end adjustment is a row of its own (`jobType` MONTH_END_ADJUSTMENT, `correction` false) dated on the month's last employed day, after every other row of that date (a later difference row after the earlier ones). Signed amounts, no statutory lines and no deductions; `trial` when it was held with the month's undecided unpaid-trial days; its `payrollMonth` can be a later month, like a correction's. It is a month line, not a day worked.
  - `jobType` takes the new credit types.
  - `status` takes the money states of step 1i: HELD, PENDING, RELEASED, FORFEITED.
  - `deductions[]` now has `deductionTypeId` and `deductionTypeName`.
- Removed: `employeePf`, `employeeEsic`, and `deductions[].type`.

### 7.5 Month close: rebuilt in step 1i

All endpoints need `payroll.close_month`, the reads too. Base path `/admin/payroll/month-close`.

| Endpoint | What it does |
|---|---|
| `GET ?yearMonth=&state=&page=&size=` | **New in step 1i.** The month overview: a page of rows `{companyId, companyName, state, earningsClosedAt, earningsClosedBy, fullyClosedAt, pendingNet, releasedNet, pendingCredits}`, one per company with PENDING or RELEASED credits paid in the month. `yearMonth` is required. `state` (OPEN, EARNINGS_CLOSED, FULLY_CLOSED) filters; OPEN also matches a company with no close record. The order is fixed, highest `pendingNet` first, then `companyId`; a `sort` gives 400. `size` defaults to 100. A deleted company shows as "Unknown company" |
| `GET /{companyId}/{yearMonth}` | One company's month. **Always 200** for a known company: a month with no close record is an OPEN view without `id`. 404 "Company not found" for an unknown or deleted company |
| `POST /{companyId}/{yearMonth}/close-earnings` | **"Release last month"**: the month becomes EARNINGS_CLOSED, with the admin as `earningsClosedBy`, and every PENDING credit paid in it becomes RELEASED (`releaseKind` MONTH_RELEASE). HELD credits stay HELD. A repeat answers 200 with `changed: false` and `creditsReleased: 0`, keeping the first release's time and actor |
| `POST /all-companies/{yearMonth}/close-earnings` | **New in step 1i: "Release all".** Releases the month for every company with credits paid in it whose month isn't released yet, deleted companies included, each in its own transaction. Answers `{yearMonth, companiesReleased, companiesAlreadyReleased, creditsReleased, failures: [{id, reason}]}` (`id` is the company's id; `companiesAlreadyReleased` is counted before the run). One failure never undoes the others. Safe to repeat |
| `POST /{companyId}/{yearMonth}/close-fully` | The month becomes FULLY_CLOSED, with the admin as `fullyClosedBy`. **It touches no credit** (`creditsReleased: 0`). Never done automatically |
| `POST /{companyId}/{yearMonth}/challan-details` | Unchanged: `{trrn?, challanNumber?, challanFiledAt?}`, at least one, and every call replaces all three. Answers the month view |

**The month view** (every answer but the overview and Release all): `{id, companyId, yearMonth, state, earningsClosedAt, earningsClosedBy, fullyClosedAt, fullyClosedBy, trrn, challanNumber, challanFiledAt, pendingNet, releasedNet, pendingCredits, changed, creditsReleased}`.
- Empty fields are left out: an OPEN month has no `id`, no times and no actors.
- `earningsClosedBy` and `fullyClosedBy` are `{id, name, userType}`. System (`{"name": "System", "userType": "SYSTEM"}`, no `id`) means the nightly job released the month; a month released or fully closed before V82 also shows System.
- `pendingNet` and `releasedNet` are net amounts: each worker's month total rounded up to the paisa, then added up. `pendingCredits` counts the PENDING credits.
- `changed` is true when the call moved the month on; `creditsReleased` counts the credits it made RELEASED. On a read and on challan they are false and 0.
- `creditsAdvanced` is gone: it is now `creditsReleased`.

**Checks, in order:**
- Release (one company): 404 "Company not found"; then 422 if the month hasn't ended (IST): "December 2026 hasn't ended yet, so it can't be released or closed. It can be released from 1 Jan 2027." Release all gives the same 422.
- Close fully: 404 "Company not found"; the same 422 before the month has ended; then 200 with `changed: false` if it is already FULLY_CLOSED; then 422 before the month's billing day: "December 2026 can't be fully closed before its billing day, 5 Jan 2027: until then companies can still approve its attendance, and on billing day the system approves what is left."; then 422 if it isn't released yet: "December 2026 can't be fully closed yet: it hasn't been released. Release it first ("Release last month"): that closes its earnings and releases its Salary pay."
- The billing day is the month after, on the `BILLING_DAY` setting in force today (5 as seeded). Show the 422 as sent; don't work it out in the browser.
- **No month close call answers 500 for a wrong state any more.**

**What to do:**
- Build the screen from the overview: a payroll month picker, the overview table, "Release…" on each OPEN row, "Release all…" with a confirm, and a company card from the month view with "Release…", "Close fully…" and the challan form ([docs/payroll-ui-guide.md](payroll-ui-guide.md) S7, mockup screen `close`).
- Enable Release once the month has ended (IST) and the company's month is OPEN; enable Close fully when it is EARNINGS_CLOSED, and show the server's 422 before billing day.
- Show `failures[]` of Release all in a table, with each `reason` as sent.
- Drop the 404 "nothing has been closed" handling and the 500 workaround.

```json
{"id": "e1000000-0000-0000-0000-000000000001", "companyId": "c0000000-0000-0000-0000-000000000001", "yearMonth": "2026-11", "state": "EARNINGS_CLOSED", "earningsClosedAt": "2026-12-04T19:30:00Z", "earningsClosedBy": {"name": "System", "userType": "SYSTEM"}, "pendingNet": 0.00, "releasedNet": 46812.50, "pendingCredits": 0, "changed": false, "creditsReleased": 0}
```

---

## 8. Deductions

Screens: Deductions and the deduction modal. The type picker and filter come from A-15 (§6.4). The permissions are unchanged: `deduction.view`, `deduction.create`, `deduction.approve`.

> **Since the deduction fix (V96, §1.14)** C-42 to C-46 changed again: a deduction belongs to one vacancy assignment (`vacancyApplicationId` required; no `companyId`/`workerId`), has `deductFrom`/`deductUntil`, a `status`, `totalDeducted`, `amountRemaining`, and `fullyRecoveredAt` instead of `appliedAt`; the list has a default sort (`createdAt,desc`) and the sort key `deductFrom`; preview and stop are new. The notes below are the step 1c change (V71) and still hold for the type fields.

**C-42 `GET /admin/deductions`**
- The `types` query parameter is removed; it is ignored if sent. Use `deductionTypeIds` instead: UUIDs, as a repeated parameter.
- In each row, `deductionType` is replaced by `deductionTypeId` and `deductionTypeName` (the type's current name).
- Sort keys: `amount`, `recurring`, `approvalStatus`, `createdAt`. There is no default sort.
  - Sorting by `deductionType` gives 400 "Cannot sort by 'deductionType'. Allowed fields: amount, approvalStatus, createdAt, recurring".

**C-43 `POST /admin/deductions`**
- The body's `deductionType` enum (FOOD, ACCOMMODATION, TRAVEL, CUSTOM) is replaced by `deductionTypeId` (a UUID, required). Leaving it out gives 400.
- An unknown type gives 404 "Deduction type not found".
- An Inactive type gives 422, with a field error on `deductionTypeId`: "“<Name>” is Inactive. Pick an active deduction type."
- Whether the deduction needs approval comes from the type's `needsApproval`, fixed when the deduction is made.

```json
{"deductionTypeId": "7d000000-0000-0000-0000-000000000001", "amount": 120.00, "recurring": false, "reason": "Canteen, week 51"}
```

Only `deductionTypeId` is new in that example; the other fields are unchanged and shown for context.

**C-44 `POST /admin/deductions/bulk`**
- The same body change as C-43.
- An unknown or Inactive type fails the whole request (404 or 422).

**C-45 `GET /admin/deductions/{id}`**
- The same response change as C-42.

**C-46 `POST /admin/deductions/{id}/decide`**
- The same response change as C-42.
- A deduction needs a decision only if its type needed approval when the deduction was made. The old rule, "the type is CUSTOM", is gone.

What to do:
- Use A-15 with `status=ACTIVE` for the picker, and all types for the filter.
- Show `deductionTypeName`.

---

## 9. Errors

### 9.1 Codes

Every error uses the envelope from §1.4.

| Code | HTTP | When |
|---|---|---|
| `VALIDATION_ERROR` | 400 | Bean validation fails; the message is "Request validation failed" and the details are in `fieldErrors`. Also an invalid enum or UUID in a parameter ("Invalid value for parameter '<name>'"), an unknown sort key, an upload that is too large, and the service's own 400s. **New: a missing required query parameter is now 400 "Missing parameter '<name>'"; it used to be a 500.** |
| `MALFORMED_REQUEST` | 400 | The body is missing or can't be parsed: "Request body is missing or malformed". This includes an unknown enum value inside the JSON body, and a plain `boolean` or `integer` field left out of the body, which Swagger may not list as required (for example `lunchPaid` in the cost preview and the vacancy form): always send those fields. |
| `UNAUTHENTICATED` | 401 | Not signed in: "Authentication is required" |
| `UNAUTHORIZED` | 401 | Raised by the auth flows (unchanged) |
| `ACCESS_DENIED` | 403 | A missing permission; a non-Super Admin on a Super Admin endpoint; a deduction type with `needsApproval: false` without a Super Admin; or, since step 2d, a minimum wage create or preview with `lateNotice: true` without a Super Admin (§1.12). The message is always "You do not have permission to perform this action". |
| `MUST_CHANGE_PASSWORD` | 403 | A forced password change is pending (unchanged) |
| `RESOURCE_NOT_FOUND` | 404 | An unknown record, for example "Deduction type not found", "This Pay Structure has no draft. Start one first.", "Designation switch change not found", "Payroll setting change not found", or no pay terms (A-10). Since step 2e also "No pay terms change <id>." and "No Pay Structure version <id>." (§1.13) |
| `NOT_FOUND` | 404 | An unknown endpoint: "No such endpoint". This includes the removed ones (see the note below). |
| `METHOD_NOT_ALLOWED` | 405 | "HTTP method not supported for this endpoint" |
| `CONFLICT` | 409 | A duplicate ("This conflicts with an existing record ..."), an optimistic lock ("This record was changed by someone else just now - please refresh and try again"), or a stale Pay Structure `expectedRevision` or a second draft. **New in step 2a-2:** a correction submitted or approved after its amounts changed: "The amounts changed since they were reviewed (the month was released, or another change reached this day). Review the correction again." (§1.9) **Since step 2d:** a normal minimum wage on the date of an ACTIVE rate has a new text (§1.12). **Since step 2e:** a pay terms move or lock break whose vacancy's pay terms changed while it was being saved: "The vacancy's pay terms changed while you were saving. Preview again." (a type move: "Every vacancy's pay terms changed while you were saving. Preview again."; §1.13). |
| `UNSUPPORTED_MEDIA_TYPE` | 415 | "Content-Type must be application/json" |
| `BUSINESS_RULE_VIOLATION` | 422 | A business rule refused the request. **It can now carry `fieldErrors`**: one entry per problem, and `field` may be left out. Used by vacancy `payValues`, `overtimeAllowed` and publish; Statutory; Pay Structures; Settings; designation switches; and deduction types. Since step 2d, also the minimum wage date and status rules, without `fieldErrors` (§1.12). Since step 2e, also the pay terms moves, lock breaks and cancels, mostly with `fieldErrors` (§1.13). With several problems, the message is "The change has N problems. Fix them and try again." (or the vacancy wording in §4.2; a lock break says "The lock break has N problems. Fix them and try again.", and a blocked one-vacancy change "The change can't be saved: N problems. Fix them and try again."). |
| `DAY_CREDITED` | 422 | **New.** The day is credited to payroll, so its attendance is locked (§9.2) |
| `CHECK_IN_CLOSED` | 422 | **New.** A check-in outside every shift's check-in window. Nothing is saved. |
| `CHECK_OUT_CLOSED` | 422 | **New.** A check-out at or after the closing time (also once the hourly job has flagged the day, while that flag waits for a decision), or after the assignment ended. **The forgotten check-out flag is saved anyway.** |
| `PAYROLL_RATE_NOT_CONFIGURED` | 500 | A Payroll Setting has no value for a date. The old name is kept. |
| `CORRECTION_MAKES_BALANCE_NEGATIVE` | 422 | **New in wallet slice 3** (§1.17). Approving a correction, or a submit that approves itself, would take the worker's wallet Available below zero (or further below it). Nothing is saved; the message names the amounts. |
| `WITHDRAWAL_ALREADY_OPEN`, `DUPLICATE_UTR` | 409 | **New in wallet v1** (§1.17). The worker already has an open withdrawal; the UTR is already on another withdrawal. |
| `BELOW_MINIMUM_WITHDRAWAL`, `INSUFFICIENT_BALANCE`, `BANK_NOT_VERIFIED`, `AMOUNT_NOT_ENOUGH_FOR_CHARGE`, `SAME_ADMIN_NOT_ALLOWED` | 422 | **New in wallet v1** (§1.17): a withdrawal refused, or the two-person rule. Each message names the amounts. Details in [docs/wallet-api.md](wallet-api.md) §10. |
| `WALLET_SETTING_NOT_CONFIGURED` | 500 | **New in wallet v1** (§1.17). A wallet setting has no value for a date: broken data. |
| `INTERNAL_ERROR` | 500 | Anything unexpected: "An unexpected error occurred". Since step 1i, month close in the wrong state is a 200 (`changed: false`) or a 422, never a 500 (§7.5). |

Calling a removed endpoint is expected to give 404 `NOT_FOUND` "No such endpoint". The one exception is `GET /admin/vacancies/type-field-config`: it now matches `GET /admin/vacancies/{id}`, so it gives 400 "Invalid value for parameter 'id'". Both results were worked out from the mappings, not run.

### 9.2 Attendance lock messages

| Situation | Code | Message |
|---|---|---|
| Manual entry on a credited day | 422 `DAY_CREDITED` | "The shift of <d MMM yyyy> is already credited to payroll, so its attendance is locked and can't be entered again. Overtime or week-off work still waiting for a decision can be approved (overtime with fewer minutes) or rejected; to change anything else, send a correction request for the day." |
| Manual entry on a week-off paid as a day off | 422 `DAY_CREDITED` | "The week-off of <d MMM yyyy> is already credited to payroll as a paid day off, so attendance can't be entered for it. To record work on it, send a correction request for the day." |
| Units on a credited day | 422 `DAY_CREDITED` | "The shift of <d MMM yyyy> is already credited to payroll with its approved units, so units can't be recorded again. To change the count, send a correction request for the day." |
| Approve or reject on a credited day (not OVERTIME, WEEK_OFF_WORK or CORRECTION) | 422 `DAY_CREDITED` | "The shift of <d MMM yyyy> is already credited to payroll, so this request can't be decided any more: on a credited day only overtime, week-off work and correction requests can still be approved or rejected. To change anything else, send a correction request for the day." |
| Any attendance change on a settled assignment | 422 `BUSINESS_RULE_VIOLATION` | "This assignment's pay is settled, so attendance can't be entered or changed here any more. A day already credited to payroll can still be corrected with a correction request." |

Step 2a-2 changed these five texts: until then they ended "… needs a payroll correction, which isn't available yet." The codes are the same.

How to handle errors:
- Show `error.message` as it is.
- When `fieldErrors` is present, put each message next to its field. Show entries without a `field` at the top of the form.

---

## 10. Permissions

### 10.1 Codes deleted and added

| Migration | Deleted | Added |
|---|---|---|
| V67 | `vacancy.view_applicants`, `vacancy.assign_worker` (no endpoint ever checked them) | |
| V68 | | `payroll.setup_view` ("View payroll setup: statutory components, pay structures and payroll settings") |
| V69 | `pay_component.view`, `pay_component.create`, `pay_component.toggle_status`, `pay_component_statutory_mapping.view`, `pay_component_statutory_mapping.create`, `pay_component_statutory_mapping.toggle_status` | |
| V70 | `payroll_rate.view`, `payroll_rate.create`, `payroll_rate.toggle_status`, `payroll_setting.view`, `payroll_setting.create`, `payroll_setting.toggle_status` | |
| V71 | | `payroll.deduction_type_manage` |
| V76 | `vacancy.manage_field_config` | |
| V97 | | `payroll.view_festivals`, `payroll.manage_festivals` (step 2f, §1.15) |
| V99 | | `wallet.view`, `wallet.withdraw`, `wallet.payout` (wallet v1, §1.17) |

- No code was renamed.
- The deleted codes are **not** remapped. Roles that held them simply lose them, along with the menu entries they gated.
- **The two new codes are granted to no role.** Until a Super Admin grants them (§10.5), only a Super Admin can open Payroll Setup or the Deduction Types screen.
- Step 2a-2 adds no code: correction requests reuse `attendance.manual_entry` (the maker) and `attendance.approve` (the checker), and the corrections list reuses `payroll.view_credits` (§10.2).
- Step 2a-3 adds no code: the late-notices list reuses `payroll.view_credits` (§10.2).
- Step 2b adds no code: the month-end adjustments show on the credits screens (`payroll.view_credits`) and the reports (`payroll.view_reports`), and the Month days preview stays Super Admin only.
- Step 2d adds no code: the minimum-wage preview reuses `minimum_wage.create`, the change-notices list reuses `payroll.setup_view`, and a change notice's detail, which shows the owners' emails, needs `payroll.setup_view` and `company.view` (§10.2). A minimum wage late notice also needs a Super Admin (§10.3).
- Step 2e adds no code: its 6 endpoints are Super Admin only (§10.3), and the vacancy pay terms (A-10), with their new fields, stay under `vacancy.view`.
- Step 2f adds 2 codes, granted to no role: `payroll.view_festivals` (the festivals list and one festival) and `payroll.manage_festivals` (add, change, delete, and read). Grant them in Roles (§10.5).
- Wallet v1 adds 3 codes, granted to no role: `wallet.view` (every wallet read), `wallet.withdraw` (quote, request and cancel a withdrawal) and `wallet.payout` (take to bank, paid, failed, returned, reject). The last two don't include `wallet.view`: grant it with them. Slice 3 (V100) adds none.

### 10.2 Endpoint to permission

| Area | Endpoints | Permission |
|---|---|---|
| Attendance | Check-in, check-out | `attendance.record` |
| Attendance | Manual entry, bulk manual entry, units | `attendance.manual_entry` |
| Attendance | Forgotten check-out | `attendance.mark_forgotten_checkout` |
| Attendance | GET by id, settings GET, daily and monthly reports, history (A-6), approvals queue (A-1), summary (A-2) | `attendance.view` |
| Attendance | Approve, reject, bulk approve (A-3 to A-5) | `attendance.approve` |
| Attendance | Correction preview and submit (step 2a-2, §3.4) | `attendance.manual_entry` |
| Attendance | The checker's correction preview (step 2a-2, §3.4) | `attendance.approve` |
| Vacancy | List, GET by id, cost preview, type rules (A-7), pay options (A-8), cost preview POST (A-9), pay terms (A-10) | `vacancy.view` |
| Vacancy | Create; update; publish | `vacancy.create`; `vacancy.edit`; `vacancy.publish` |
| Vacancy | Assign; remove | `vacancy_application.assign`; `vacancy_application.remove` |
| Masterdata | Designations; skill categories; worker filter options | `designation.*`; `skill_category.*`; `workers.view` (unchanged) |
| Masterdata | Designation statutory switches GET (A-12) | `payroll.setup_view` |
| Masterdata | Minimum wage reads; create and the new preview (step 2d, §1.12); status and bulk status | `minimum_wage.view`; `minimum_wage.create`; `minimum_wage.toggle_status` (unchanged codes). A late notice also needs a Super Admin. |
| Payroll Setup | Statutory reads (A-19, A-20); Pay Structure reads (A-25 to A-28) and Try it (A-41); settings reads (A-42, A-43) | `payroll.setup_view` |
| Payroll Setup | Change-notices list (step 2d, §1.12) | `payroll.setup_view` |
| Payroll Setup | Change-notice detail (step 2d, §1.12; it shows the owners' emails) | `payroll.setup_view` AND `company.view` |
| Payroll Setup | Deduction types list (A-15) | `payroll.deduction_type_manage` OR `deduction.view` OR `deduction.create` |
| Payroll Setup | Deduction types add, edit, status (A-16 to A-18) | `payroll.deduction_type_manage`. Choosing `needsApproval: false` also needs a Super Admin. |
| Payroll | Retry now (C-33) | `payroll.run_sweep` |
| Payroll | Credits list and detail | `payroll.view_credits` |
| Payroll | Corrections list (step 2a-2, §7.2) | `payroll.view_credits` |
| Payroll | Late-notices list (step 2a-3, §7.2) | `payroll.view_credits` |
| Payroll | Anomalies list and resolve | `payroll.manage_anomalies` |
| Payroll | Festivals list and one festival (step 2f, §1.15) | `payroll.view_festivals` OR `payroll.manage_festivals` |
| Payroll | Festival add, change, delete (step 2f, §1.15) | `payroll.manage_festivals` |
| Payroll | Reports | `payroll.view_reports` |
| Payroll | Month close: the overview, one company's month, Release, Release all, close fully, challan | `payroll.close_month` |
| Deductions | List and GET; create and bulk; decide | `deduction.view`; `deduction.create`; `deduction.approve` |
| Wallet | A worker's wallet, Earnings and withdrawals; the finance queue and one withdrawal; the settings list and history; the workers-below-zero list (wallet v1, §1.17) | `wallet.view` |
| Wallet | Withdrawal quote, request and cancel (wallet v1, §1.17) | `wallet.withdraw` |
| Wallet | Take to bank, paid, failed, returned, reject (wallet v1, §1.17) | `wallet.payout`, and not the admin who asked for the withdrawal |
| Wallet | A withdrawal's full bank details | `workers.view_bank_details` (unchanged code); without it they are masked |

### 10.3 Super Admin only

These endpoints check for a Super Admin, not a permission code. A role can't grant them.
- `PUT /admin/attendance/settings/{companyId}` (unchanged).
- A-11: `PUT /admin/masterdata/designations/{id}/gross-pay-cap`.
- A-13 and A-14: designation statutory switches PUT and DELETE.
- A-21 to A-24: statutory create, new version, preview and cancel.
- A-29 to A-40: every Pay Structure draft write, validate, activation check and activate.
- A-44 to A-46: settings change, preview and cancel.
- `POST /admin/uniform/settings` and `POST /admin/uniform/settings/{id}/status` (unchanged).
- Since step 2d (§1.12): a minimum wage create or preview with `lateNotice: true`. The call itself needs `minimum_wage.create`; the late notice also needs a Super Admin.
- Since step 2e (§1.13; on Azure dev since 27 Dec 2026, revision 0000089): the 6 vacancy pay terms change endpoints: the move preview and save, the lock break preview and save, one saved change and its cancel.
- Since wallet v1 (§1.17): `POST /admin/wallet/settings` and `DELETE /admin/wallet/settings/{id}` (schedule and cancel a wallet setting change).

Everyone else gets 403 `ACCESS_DENIED`. Hide or disable these buttons for anyone who is not a Super Admin.

### 10.4 Detecting a Super Admin

- `GET /admin/account/me` returns `superAdmin: true` for a Super Admin. Its other fields are `id`, `username`, `email`, `fullName`, `roles`, `authorities` and `mustChangePassword`.
- `GET /admin/account/my-permissions` returns `["*"]` for a Super Admin.
  - It is refused with 403 `MUST_CHANGE_PASSWORD` while a forced password change is pending.
  - `me` keeps working in that state.
- Gate on either one, but treat `"*"` as "every permission". The server still checks every request.

### 10.5 Granting the new codes

- A Super Admin adds `payroll.setup_view` and `payroll.deduction_type_manage` to staff roles on the existing Roles screen.
  - `GET /admin/permissions` lists the codes.
  - `PUT /admin/roles/{id}` (`admin_roles.edit`) **replaces** the role's whole `permissionCodes` list, so send the complete list.
- An admin can't grant a permission they don't hold. They get 422 "You cannot grant a permission you do not hold yourself." So at first only a Super Admin can grant the two new codes.

### 10.6 Gates to change in atw-admin

- Remove the checks on every deleted code (menu entries, Field Config, Payroll Configuration, the vacancy form, attendance settings).
- Gate Statutory, Pay Structures and Payroll Settings on `payroll.setup_view`.
- Gate Deduction Types on `payroll.deduction_type_manage`.
- Gate the Super Admin-only buttons on the Super Admin check (§10.4).

The exact files and lines are in [docs/frontend-atw-admin-changes.md](frontend-atw-admin-changes.md).

---

## 11. Behaviours the UI must reflect

### 11.1 Credits happen in the background; the nightly job and Retry now catch up
- A day is credited **in the background, moments after it becomes final**. A day becomes final on:
  - a check-out;
  - an approval or a rejection;
  - a self-approved manual entry;
  - units being recorded.
- So right after the action, `credited` can still be false. Fetch the day again (A-6, or the report) before showing it as credited.
- The nightly job catches up on anything missed, every night at 01:00 India time (§1.7). Retry now (C-33) runs the same walk on demand and explains what is waiting.

### 11.2 Credited days are locked
- Once `credited` is true, the day's attendance can't change.
- Refused with 422 `DAY_CREDITED`:
  - manual entry and units;
  - approve or reject of MANUAL_ENTRY, FORGOTTEN_CHECKOUT, LATE_ARRIVAL, NORMAL_DAY and UNITS.
- Only the OVERTIME decision (with fewer minutes allowed), the WEEK_OFF_WORK decision and, since step 2a-2, a CORRECTION can still be decided.
- Any other change goes through a correction request for the day (since step 2a-2, §1.9). A maker previews and submits it, and a different admin approves it.
- In the UI: turn off the edit actions on a credited row, and show a lock badge. Since step 2a-2, offer "Correct this day" there (§1.9).
- The approvals queue item has no `credited` flag yet (§1.6). There, show the 422 text.

### 11.3 Settled assignments refuse changes
- An assignment is settled once all three are true:
  - it has ended (or its vacancy's end date has passed);
  - every employed day is credited or pays nothing;
  - no HELD credit is left.
- After that, manual entries and units get 422 "This assignment's pay is settled, so attendance can't be entered or changed here any more. A day already credited to payroll can still be corrected with a correction request." (this text since step 2a-2).
- A credited day of a settled assignment can still be corrected (§1.9).
- In bulk entry, this fails only that one entry.
- Nothing reopens a settled assignment: since 2 Jan 2027 a vacancy whose end date has passed can't be extended.

### 11.4 Approvals: one row per decision, Reject, bulk approve and the queue
- One day can have several decisions at once, for example MANUAL_ENTRY and OVERTIME.
- Each decision has its own status, requester, decider, minutes or units, and `overdue` flag.
- A request replaced by a newer one becomes CANCELLED, with `supersededAt` set. `approvalHistory` keeps all of them.
- **Maker-checker:** the maker of a request can't decide it; a different admin holding `attendance.approve` must. Two exceptions:
  - a decision is SELF_APPROVED at once when no other active admin holds `attendance.approve` (since step 2a-2, a correction also needs a gross change of at most ₹5,000.00, with the day's earlier self-approved corrections added, and nothing new becoming payable);
  - the admin who flagged a forgotten check-out may approve it.
- **Billing day:** at 01:00 on the Billing day, the system approves every decision still pending from an earlier month (§1.7), except correction requests (since step 2a-2: a correction always waits for an admin, and stays overdue until one decides it). It shows as SYSTEM_APPROVED, decided by the System actor, and it can't be decided again.
- Reject always needs a reason. Its effect depends on the subject (§3.4, A-4).
- Bulk approve takes up to 200 ids. Each is approved as it stands, and partial success is normal. A CORRECTION always fails there (since step 2a-2): it is approved on its own, with the fingerprint of the checker's preview.
- **The queue screen needs:**
  - tabs per subject, with the A-2 counts;
  - an overdue filter;
  - row checkboxes for bulk approve;
  - a reject dialog with a reason;
  - an approve dialog with minutes, units or a check-out time for the matching subjects;
  - for a CORRECTION (since step 2a-2), a review dialog: the checker's preview, then approve with its `fingerprint` (§1.9).

### 11.5 Manual entry and the normal-day mode
- Companies have a 4th approval mode, `normalDayApprovalMode`, AUTO by default. When it is MANUAL, every on-time check-in opens a NORMAL_DAY decision that must be decided before the day is credited.
- The overtime mode now defaults to **MANUAL** for companies with no settings of their own. Companies with their own settings keep their choice.
- A manual entry opens MANUAL_ENTRY, plus OVERTIME and WEEK_OFF_WORK when those modes are MANUAL. The refusal order is in §3.3 (C-6).

### 11.6 Check-in window and check-out closing time
- **The check-in window** opens `EARLIEST_CHECK_IN_HOURS` (default 2) before the shift starts, and closes at the shift end.
  - A night shift belongs to the date it starts on.
  - When two windows overlap, the next shift wins.
  - Outside every window: 422 `CHECK_IN_CLOSED`.
- **The closing time for check-out** is the earlier of:
  - the shift end plus `FORGOTTEN_CHECKOUT_CUTOFF_HOURS` (default 4);
  - the moment the next date's check-in window opens.

  It is never before the shift end itself.
- Examples with the defaults (4 and 2 hours):

| Shift | Check-out closes at |
|---|---|
| 09:00 to 18:00 | 22:00 |
| 22:00 to 06:00 | 10:00 the next day |
| 06:00 to 02:00 | 04:00 |
| 08:00 to 08:00 (24 hours) | 08:00 |

- At or after closing: 422 `CHECK_OUT_CLOSED`, and the day is flagged as a forgotten check-out.
- If the worker never checks out, the hourly job flags the day within about an hour after the closing time (§11.7). A check-out after that still gets 422 `CHECK_OUT_CLOSED` while the flag waits for a decision.
- **Day 1** is the first shift whose check-in window is still open when the worker is accepted.
- In the UI: show the window and the closing time on the punch screen. Treat `CHECK_OUT_CLOSED` as "flagged for approval", not as a plain failure.

### 11.7 Forgotten check-out
- A day can be flagged in five ways:
  - by hand (C-7), once the shift has ended;
  - automatically, by the hourly job (5 past every hour, India time; since step 1h-4), once the day's check-out has closed (§11.6). For example, a 09:00 to 18:00 shift closes at 22:00 with the defaults, and the 22:05 run flags it;
  - automatically, when a check-out comes too late;
  - automatically, when the worker checks in for a later shift;
  - automatically, when the assignment ends while the worker is checked in. This includes removing the worker (§4.4).
- The check-out is pre-filled at the scheduled shift end, or at the moment the assignment ended if that came first.
  - `checkOutPrefilled` is true, and no overtime is recorded.
- The approver may move the time **earlier** (`checkOutAt` on A-3). A forgotten check-out can't be rejected.

### 11.8 Part days are paid by their share of the shift
- The server pays day pay × the minutes present inside the shift ÷ the shift minutes, for Salary, Daily and Hourly. Example: present 13:00 to 18:00 on a 09:00 to 18:00 shift paid ₹800 gives 5/9 × ₹800 = ₹444.44.
- Piece Rate still pays units × rate. Only its minimum-wage floor shrinks by the share.
- An unpaid lunch is taken off in proportion. A check-in within the grace period counts from the shift start.
- The credit's `snapshot.facts` records `minutesInShift` and `share`. Show the snapshot only as read-only JSON (§7.2), and build no logic on its keys.
- In the UI: never assume a full day. Show the amount the server sends.

### 11.9 Trial clock and HELD, released and forfeited credits
- How the trial is counted:
  - a Salary trial counts days;
  - every other type's trial counts **paid hours inside the shift**, from final days only, never overtime.
- Trial days are normal credits with `trial: true`. The TRIAL credit type no longer exists.
- In an **unpaid** trial, the credits stay **HELD**:
  - when the worker passes the trial, they become payable in the first payroll month that isn't fully closed: Daily, Hourly and Piece Rate pay becomes RELEASED at once, Salary pay PENDING (or RELEASED when that month is already released, or the worker has left);
  - if the assignment finishes without a pass, they become **FORFEITED**.
- Month close leaves HELD credits alone, and the payslip doesn't count them.
- In the UI: show the `trial` flag and the money state: Held (trial), Pending, Released or Forfeited (§1.8).

### 11.10 Overtime is its own approval
- Overtime is recorded only from a check-out.
  - It is never more than the time from the scheduled shift end to the check-out.
  - It is paid only when the vacancy allows overtime.
- It is credited as its own OVERTIME credit, on top of the day's credit.
- A pending OVERTIME or WEEK_OFF_WORK decision **doesn't hold the day back**. The day is credited, and the extra credit follows once the decision is approved.
- The approver may allow fewer minutes. Rejecting pays no overtime.

### 11.11 Salary week-offs are paid by the walk
- A Salary assignment gets a `SALARY_DAY` credit for **every employed calendar day**, worked days and week-offs alike, so a full month pays the whole salary.
- Daily, Hourly and Piece Rate get a `DAY` credit only for the days worked.
- A week-off before the worker's first attendance waits, with the reason `FIRST_DAY_PENDING`.
- A rejected manual entry on a week-off becomes an unworked WEEK_OFF, and it is still paid as a day off.
- **The one exception to "a waiting day never holds back later days":** a Salary worker's paid week-off waits while an earlier working day is still open. "Open" means:
  - no attendance row yet;
  - a pending MANUAL_ENTRY, FORGOTTEN_CHECKOUT, LATE_ARRIVAL or NORMAL_DAY decision;
  - or no check-out.

  Example: Sunday's paid day off waits while Saturday's manual entry waits for approval. Rejecting that entry can auto-exit the worker on Saturday, and a paid day off can't be taken back until Phase 2. *(Step 2a-2's correction request doesn't take it back either: a day after the assignment ended is refused, as in a manual entry.)* Retry now lists the wait in `waiting[]`.

### 11.12 Late credits go into the next open month
- Each credit has two dates: `creditDate` (the work date) and `payrollMonth` (the month it is paid in).
- A credit made after its work month was fully closed keeps its work date, but is paid in the **next month that isn't fully closed**. Examples: a late approval, or an unpaid trial passed later. Salary pay is PENDING there until that month's release; in a month already released it starts RELEASED.
- In the UI: show both dates. Filter the credits list by `payrollMonth` for payout views.

### 11.13 Release and close only after the month has ended
- Release (one company or all) and close fully give 422 until the month has ended (IST).
- Release makes the month's PENDING credits RELEASED, by `payrollMonth`, and leaves HELD credits alone. Close fully touches no credit.
- Close fully also waits for the month's billing day (`BILLING_DAY`, 5 as seeded) and for the release. Until billing day, companies can still approve the month's attendance; a day approved in a released month still counts in that month and starts RELEASED.
- If nobody releases a month, the nightly job does on billing day. Nobody but an admin fully closes a month.
- In the UI: turn off Release for the current and future months; enable Close fully once the month is released, and show the server's 422 before billing day (§7.5).

### 11.14 Reports and the payslip use the payroll month
- The payslip, salary sheet and ECR/ESIC file use the **payroll month**, and count payable credits only: PENDING and RELEASED since step 1i.
- The earning calendar uses the **work month**, and shows every credit with its `status` and `payrollMonth` (§7.4).
- `creditDaysCount` on the salary sheet can be more than the days in the month. Since step 2a-2, a date counts only when its DAY or SALARY_DAY credit paid in the month, plus its corrections paid in the month, nets above zero in gross (§7.4, C-41).

### 11.15 Vacancy form rules
- There is no Field Config. Lunch, trial and week-off days show for every type.
- The payout frequency is fixed per type and read-only (A-7).
- **The trial unit depends on the type:**
  - Salary uses days, up to `TRIAL_MAX_DAYS_SALARY`.
  - The other types use hours, up to `TRIAL_MAX_HOURS_OTHER`.
  - The wrong unit gives 400; going over the cap gives 422.
  - A trial no worker could pass is refused at publish, and when a published vacancy's start moves later.
- **Overtime:**
  - The overtime switch shows only when `overtimeOffered` is true.
  - The multiplier, the base and the "starts after" hours come from the Pay Structure.
  - If "starts after" can't fit before the check-out closes, that is a quote **block**.
- **Pay options:** one field per `editable` option, with its limits and unit; Festival Pay is never editable (since step 2f it comes with `editable: false` and a `note`, A-8, §1.15). The fixed values show read-only in the cost preview.
- **Cost preview:**
  - Use A-9 while the form is being typed, and C-17 for a saved vacancy.
  - `blocks` would stop a publish; `warnings` don't.
  - `grandTotal` includes the fee and GST.
- **Pay terms are locked at publish** (A-10).
  - After publish, `payValues`, `overtimeAllowed` and the trial can't change (Tier 1).
  - A later Pay Structure change never affects a published vacancy by itself. Since step 2e (§1.13; on Azure dev since 27 Dec 2026, revision 0000089), a Super Admin can change its terms from a future date: move it to a newer ACTIVE version, or break the lock on some company values. That adds a pay terms period; the vacancy's own `payValues` stay what was chosen at publish, so read the values in force from the IN_FORCE period.

---

## 12. Data after the deploy

The user chose **keep and migrate**. The deploy is a normal one: migrations V66.1 and V67 to V80 run on Azure dev's existing data. V66.1 was added on 24 Dec, after the first deploy attempt stopped in V70 on a tester's Employee PF rate (20% from 13-Dec-2026, against the Statutory screen's 12%): it puts the old payroll rates and the old payroll setting back to their seed rows. The user confirmed that Azure dev's data is test data. Step 1h-4 added V81 the same day: the Billing day setting and two tables that the background jobs use. It changes no existing data. Step 1i adds V82: it maps the existing credits onto the money state, and deletes nothing (rows at the end of the table). Step 2a-1 adds V83 and step 2a-2 adds V84 (the last two rows): tables, columns, CHECKs and indexes for corrections. They change no existing value.

| What | After the deploy |
|---|---|
| Companies, workers (KYC, face), vacancies, applications, attendance days | Kept |
| Old attendance approvals (V78) | Copied into `approvals[]`. A pending one becomes PENDING. A decided forgotten check-out becomes APPROVED. The other decided ones keep their status. |
| Company attendance settings (V78) | Kept. Companies without settings of their own now get the overtime mode MANUAL. `normalDayApprovalMode` starts AUTO. |
| Vacancies that are not DRAFT (V73, V80) | They get pay terms (A-10) on their type's Pay Structure version 1, with the **default values** and `quoteSnapshot: {"backfilled": true}`, starting on the vacancy's first day (the earliest of its start date, first attendance day and publish day; V80), so all of its attendance can be credited. The old pay values (bonus %, EL, overtime terms, night allowance, cost snapshots) are dropped, not carried over. `payValues` is empty, which means the defaults. |
| Vacancy payout frequency (V76) | Reset from the type: SALARY becomes MONTHLY, every other type DAILY. WEEKLY is gone. |
| Vacancy trials (V77) | A trial saved in the unit the type doesn't use is cleared. Salary keeps days; the other types keep hours. |
| Designations (V72) | A designation whose old PF, ESIC or Gratuity flag was off gets an Off switch for that category from 01-Jan-2026 (A-12). The old flags are dropped. |
| Statutory (V68) | EPF, ESIC and GRATUITY, version 1 from 01-Jan-2026, with the rows in §6.5 |
| Pay Structures (V69) | Salary, Daily, Hourly and Piece Rate, version 1 ACTIVE from 01-Jan-2026, "activated by" System. Piece Rate has no Overtime Pay. |
| Payroll Settings (V66.1, V70, V78, V81) | V66.1 first deletes every rate and setting a tester added on the old Payroll Rates screen and switches the seed rows back on. V70 then copies those seed values (STANDARD_MONTH_DAYS becomes SALARY_MIN_WAGE_CHECK_DAYS), and the new keys are seeded (§6.5). V81 (step 1h-4) adds Billing day, seeded 5. So Azure dev starts with exactly the starting values: the same 27 rows as a fresh install |
| Deduction types and deductions (V71) | Food, Accommodation, Travel and Custom are seeded. Existing deductions point to the matching type. |
| **Payroll credits, credit deductions, anomalies, month-close rows (V74)** | **All deleted, by design.** Each deduction's "applied" mark is reset, so it is applied again to the new credits. |
| Permissions (V67 to V76) | §10.1 |
| Credit statuses (V82, step 1i) | HELD and FORFEITED stay. Every other Daily, Hourly or Piece Rate credit becomes RELEASED (AT_ONCE, released when it was made). A Salary credit already moved on by a close, or paid in a month whose earnings were closed, becomes RELEASED (MONTH_RELEASE). Every other Salary credit becomes PENDING. Each credit gets `vacancyType` from its vacancy. `payrollMonthCloseId` is dropped |
| Salary workers who have already left (V82) | Their assignments' PENDING credits become RELEASED (EXIT) at the deploy |
| Month-close rows (V82) | Kept. Who released and who fully closed them shows as System |
| Payroll corrections (V83, step 2a-1) | New: the correction headers (one per approved correction, written even when no pay changes) and each CORRECTION credit's link to its header. Every existing statutory line reads `lineKind` CALCULATED. No existing value changes |
| Attendance corrections (V84, step 2a-2) | New columns on attendance decisions (for the CORRECTION subject: the reason, the corrected and prior facts, the maker's preview), on correction headers (`changeSummary`) and on anomalies (`periodMonth`). They are empty on every existing row |
| Late-notice arrears (V85, step 2a-3) | New: the notice column on correction headers and on anomalies, the ARREARS line kind, and the late notices' progress table. They are empty on every existing row; no existing value changes |
| Month-end adjustment (V86, step 2b; on Azure dev since 26 Dec 2026, revision 0000085) | New: the MONTH_END_ADJUSTMENT credit type and its checks, and the adjustment number column (`adjustment_seq`, empty on every existing row). No existing value changes, and no month walked before V86 gets an adjustment (no backfill) |
| Minimum wage date rules and change notices (V87, V88, step 2d; on Azure dev since 27 Dec 2026, revision 0000087) | V87: three new columns on the minimum wage rates (`lateNotice` false, no `reason`, no `replacesRateId` on every existing rate), with their checks. V88: the two change-notice tables (empty) and the email template `PAYROLL_CHANGE_NOTICE`. No existing value changes |
| Vacancy pay terms changes (V89, step 2e; on Azure dev since 27 Dec 2026, revision 0000089) | New: the `vacancy_pay_change` table (one row per saved move or lock break, kept when cancelled) and `vacancy_pay_change_worker` (the workers to tell), a column on the pay terms periods naming the change that added them, and `VACANCY_PAY_CHANGE` allowed as a change notice source. The two tables start empty, and every existing period stays a PUBLISH period with no change. No existing value changes |

**Right after the deploy:**
1. One admin presses **Retry now** once (`POST /admin/payroll/credits/sweep`), or everyone waits for the first nightly run at 01:00 (step 1h-4), which runs the same walk. It re-credits the existing attendance on the new engine and records the missing absences. Those absences then end the assignments whose workers stopped coming (`AUTO_EXIT_ABSENCE` after `AUTO_EXIT_ABSENCE_DAYS` missed working days in a row, 3 as seeded; `DAY1_NO_SHOW`): on Azure dev, expect stale test assignments to end. Tested on a copy of real local data (470 attendance days): 473 credits, 0 problems, 22 absences, 10 assignments ended, 11 settled, 3 days waiting (2 for an approval, 1 for its Piece Rate units).
2. Check the result's `problems` and `waiting` lists. No endpoint shows a nightly run's result, so press Retry now (safe at any time) to see the lists.
3. No daily press is needed after that. Since step 1h-4, the nightly job runs the same walk every night at 01:00 India time. Press Retry now only to get the credits sooner.
4. The first nightly run after the step 1h-4 deploy also approves, as the system, every attendance request still pending from November 2026 or earlier (Billing day 5 has passed for December; `SYSTEM_APPROVED`, §1.7). It also silently approves every pending leave application dated up to the day before (`SILENTLY_APPROVED`). On Azure dev all of this is test data.
5. **The first nightly run after the V82 deploy releases November 2026 Salary pay** (and any older month still holding Pending pay) for every company that hasn't released it, with System as the actor (§1.8). December 2026 stays Pending until it is released. Since wallet v1 (§1.17), Released pay is what the worker can withdraw.
6. After the V84 deploy, nothing is corrected until an admin submits a correction request. From the first night, the nightly job's new "Month net" step checks the open MONTH_NET_NEGATIVE anomalies and the worker-months with a credit created or changed in the last 2 days (§1.9).
7. After the V85 deploy of 26 Dec 2026, nothing is posted until a Super Admin saves a late notice. From the first night, the nightly job's new "Arrears" step picks up any late notice saved before V85, and every notice not finished (§1.10).
8. Since the V86 deploy (26 Dec 2026, revision 0000085), nothing is posted while Month days is Calendar (as seeded). An adjustment appears only once a Super Admin has scheduled Fixed (from a coming 1st) and a Salary month under Fixed has ended and been walked (§1.11).
9. After the V87 and V88 deploy (27 Dec 2026, revision 0000087), nobody is emailed until a change is saved or cancelled. From then on, every statutory save or cancel, every save or cancel of a setting that tells companies, and every minimum wage save or switch-off emails the owners of the test companies with running vacancies, for real (§1.12), unless the change-notice switch is set off (`ATW_CHANGE_NOTICES_ENABLED=false`; it is on by default, so Azure dev needs no new setting). Changes saved before the deploy told nobody: they get no reminder, and cancelling one emails nobody.
10. After the V89 and V90 deploy of step 2e (27 Dec 2026, revision 0000089), nothing changes until a Super Admin saves a move or a lock break. Each one, and each cancel, emails the owners of the test companies whose vacancies it changes, for real, and a save records the workers to tell; no worker is messaged (§1.13).

Azure keeps 7 days of automatic database backups.

---

## 13. Final table: old endpoint to new endpoint

| # | Old endpoint | New endpoint(s) | What to do in the frontend |
|---|---|---|---|
| R-1 | `POST /admin/attendance/{attendanceId}/approve` | `POST /admin/attendance/approvals/{approvalId}/approve`, `.../reject`, `POST /admin/attendance/approvals/bulk-approve` | Decide each decision `id` from `approvals[]` or the queue. `editedCheckOutAt` becomes `checkOutAt` (FORGOTTEN_CHECKOUT only). Add Reject with a reason. Handle the own-request 422 and `DAY_CREDITED`. |
| R-2 | `POST /admin/attendance/{attendanceId}/units/approve` | The same, on the UNITS decision | Optional `approvedUnits` (0 up to the units recorded, 2 decimals). Reject pays 0 units. |
| R-3 | `GET /admin/vacancies/type-field-config` | `GET /admin/vacancies/type-rules`, `GET /admin/payroll/pay-options?vacancyType=` | Always show lunch, trial and week-off. Payout frequency is read-only. Build the pay fields from the options. |
| R-4 | `PUT /admin/vacancies/type-field-config/{vacancyType}/{fieldKey}` | None | Delete the Field Config screen, route, menu entry and `vacancy.manage_field_config` checks |
| R-5 | `PUT /admin/masterdata/designations/{id}/statutory-settings` | `PUT /admin/masterdata/designations/{id}/gross-pay-cap`; `GET` and `PUT /admin/payroll/designations/{designationId}/statutory`; `DELETE .../statutory/{switchId}` | The cap is its own Super Admin action. Add the dated switches panel. |
| R-6 | `GET /admin/pay-components` | `GET /admin/payroll/pay-structures`, `GET .../{id}/versions/{versionId}` | Build the Pay Structures screen from the mockup |
| R-7 | `POST /admin/pay-components` | `POST .../{id}/draft`, then `POST .../{id}/draft/components` | Edit through a draft with `expectedRevision`. Show `fieldErrors`. |
| R-8 | `POST /admin/pay-components/bulk-status` | `PATCH .../{id}/draft/components/{componentId}/status` | One component at a time, then Activate |
| R-9 | `GET /admin/pay-components/{id}` | `GET .../{id}/versions/{versionId}` | Read the component inside `sections[]` |
| R-10 | `POST /admin/pay-components/{id}/status` | `PATCH .../draft/components/{componentId}/status` | `{active, expectedRevision}`. Built-ins can't be made inactive. |
| R-11 | `GET /admin/pay-components/statutory-mappings` | The component's `statutoryCategoryIds` and `countsAsWages`; `PUT .../draft/statutory-categories` | Tick columns for the categories and "Counts as wages" |
| R-12 | `POST /admin/pay-components/statutory-mappings` | `POST .../draft/components`, `PUT .../draft/components/{componentId}` | Set the ticks in the component form |
| R-13 | `POST /admin/pay-components/statutory-mappings/bulk-status` | None | Remove |
| R-14 | `GET /admin/pay-components/statutory-mappings/current` | `GET .../{id}/versions/{versionId}` (the version in force) | Read the ticks from the version |
| R-15 | `GET /admin/pay-components/statutory-mappings/{id}` | `GET .../{id}/versions/{versionId}` | Read the ticks from the version |
| R-16 | `POST /admin/pay-components/statutory-mappings/{id}/status` | `PUT .../draft/components/{componentId}` | Untick in a draft, then Activate |
| R-17 | `GET /admin/payroll-rates` | `GET /admin/payroll/statutory-categories`, `GET /admin/payroll/settings` | Statutory rates are category rows; other rates are settings (§6.5) |
| R-18 | `POST /admin/payroll-rates` | `POST /admin/payroll/statutory-categories/{id}/versions` (+ `/preview`), `POST /admin/payroll/settings` (+ `/preview`) | Changes are dated, need a reason, and are previewed first |
| R-19 | `POST /admin/payroll-rates/bulk-status` | None | Remove. Only future changes can be cancelled. |
| R-20 | `GET /admin/payroll-rates/current` | `inForce` (statutory), `current` (settings) | Read the values in force from the list endpoints |
| R-21 | `GET /admin/payroll-rates/{id}` | `GET .../statutory-categories/{id}/versions`, `GET /admin/payroll/settings/{key}/history` | History views |
| R-22 | `POST /admin/payroll-rates/{id}/status` | `DELETE .../statutory-categories/{id}/versions/{versionId}`, `DELETE /admin/payroll/settings/{id}` | Cancel a future change only |
| R-23 | `GET /admin/payroll-settings` | `GET /admin/payroll/settings` | 27 keys with metadata, grouped by `group` |
| R-24 | `POST /admin/payroll-settings` | `POST /admin/payroll/settings` (+ `/preview`) | `value` is raw JSON by type. A reason and a future date are needed. |
| R-25 | `POST /admin/payroll-settings/bulk-status` | None | Remove |
| R-26 | `GET /admin/payroll-settings/current` | `GET /admin/payroll/settings` (`current`) | Read `current` |
| R-27 | `GET /admin/payroll-settings/{id}` | `GET /admin/payroll/settings/{key}/history` | Look up history by key, not id |
| R-28 | `POST /admin/payroll-settings/{id}/status` | `DELETE /admin/payroll/settings/{id}` | Cancel a future change only |
| C-1 | `GET /admin/attendance/settings/{companyId}` | Same | Show `normalDayApprovalMode` |
| C-2 | `PUT /admin/attendance/settings/{companyId}` | Same | Send `normalDayApprovalMode`. Read the grace range from `GET /admin/payroll/settings`. |
| C-3 | `GET /admin/attendance/{id}` | Same | Use `approvals[]` and `checkOutPrefilled`. Drop the `approval*` fields. Add WEEK_OFF. |
| C-4 | `POST /admin/attendance/{vacancyApplicationId}/check-in` | Same | As C-3, plus handle `CHECK_IN_CLOSED` |
| C-5 | `POST /admin/attendance/{vacancyApplicationId}/check-out` | Same | As C-3, plus handle `CHECK_OUT_CLOSED` (the day is flagged) |
| C-6 | `POST /admin/attendance/manual-entry` | Same | Read `row.credited`, `row.approvals[]` and `approvalHistory[]`. `approvedBy` is removed. Handle the new 422s, including `DAY_CREDITED`. |
| C-7 | `POST /admin/attendance/{attendanceId}/forgotten-checkout` | Same | As C-6. Show the pre-filled time. |
| C-8 | `POST /admin/attendance/{attendanceId}/units` | Same | As C-6. At most 2 decimals. Handle `DAY_CREDITED` and the settled 422. |
| C-9 | `POST /admin/attendance/manual-entry/bulk` | Same | 1 to 200 ids. Show the per-item failures. |
| C-10 | `GET /admin/attendance/reports/daily` | Same | Remove the `approvalStatus` filter. Show the decisions, `credited` and WEEK_OFF. |
| C-11 | `GET /admin/attendance/reports/monthly` | Same | The same row changes as C-10 |
| C-12 | `GET /admin/vacancies` | Same | Drop the removed pay and cost fields. Read `payValues`. Payout frequency is DAILY or MONTHLY. |
| C-13 | `GET /admin/vacancies/{id}` | Same, plus `GET /admin/payroll/vacancies/{vacancyId}/pay-terms` | As C-12. Show the locked terms of a published vacancy. |
| C-14 | `POST /admin/vacancies` | Same, plus pay options and `POST /admin/payroll/cost-preview` | Send `payValues`. Send the trial field for the type. Show the overtime switch only if offered. |
| C-15 | `PUT /admin/vacancies/{id}` | Same | As C-14, sending the full `payValues` set. The trial and `payValues` are Tier 1. |
| C-16 | `POST /admin/vacancies/{id}/publish` | Same | Show `fieldErrors` and the publish `warnings` |
| C-17 | `GET /admin/vacancies/{id}/cost-preview` | Same | Show `quote` (lines, statutory rows, totals, blocks), `locked` and `totalForHeadcount` |
| C-18 | `GET /admin/masterdata/designations` | Same | Drop `pfEnabled`, `esicEnabled`, `gratuityEnabled` |
| C-19 | `POST /admin/masterdata/designations` | Same | Drop the three flags |
| C-20 | `GET /admin/masterdata/designations/{id}` | Same | Drop the three flags |
| C-21 | `PUT /admin/masterdata/designations/{id}` | Same | Drop the three flags |
| C-22 | `DELETE /admin/masterdata/designations/{id}/image` | Same | Drop the three flags |
| C-23 | `PUT /admin/masterdata/designations/{id}/image` | Same | Drop the three flags |
| C-24 | `DELETE /admin/masterdata/designations/{id}/skill-category` | Same | Drop the three flags |
| C-25 | `PUT /admin/masterdata/designations/{id}/skill-category` | Same | Drop the three flags |
| C-26 | `POST /admin/masterdata/designations/{id}/status` | Same | Drop the three flags |
| C-27 | `GET /admin/masterdata/skill-categories` | Same | `designations[]` loses the three flags |
| C-28 | `POST /admin/masterdata/skill-categories` | Same | `designations[]` loses the three flags |
| C-29 | `GET /admin/masterdata/skill-categories/{id}` | Same | `designations[]` loses the three flags |
| C-30 | `PUT /admin/masterdata/skill-categories/{id}` | Same | `designations[]` loses the three flags |
| C-31 | `POST /admin/masterdata/skill-categories/{id}/status` | Same | `designations[]` loses the three flags |
| C-32 | `GET /admin/workers/filter-options` | Same | `designations[]` loses the three flags |
| C-33 | `POST /admin/payroll/credits/sweep` | Same | Optional since step 1h-4 (the nightly job runs it at 01:00): label it "Retry now". Show the result object (counters, problems, waiting). |
| C-34 | `GET /admin/payroll/credits` | Same | New types; the `trial` and `payrollMonth` filters; the new money columns; since step 1i the money-state statuses, `vacancyType`, `releaseKind` and `releasedAt`, and no `payrollMonthCloseId`; since step 2a-2, CORRECTION credits with signed amounts; since step 2b, MONTH_END_ADJUSTMENT credits with signed amounts |
| C-35 | `GET /admin/payroll/credits/{id}` | Same | Show `earnings[]`, `statutory[]`, `deductions[]` and `versions`; the step 1i fields as in C-34; since step 2a-2, the correction chain and the statutory `lineKind`; since step 2a-3, `correction.source` and `statutoryCategoryVersionId`, and the line kind ARREARS; since step 2b, the `monthEndAdjustment` block, the earning line kind MONTH_END_ADJUSTMENT and the narrower `toRecover` rule for adjustments |
| C-36 | `GET /admin/payroll/anomalies` | Same | Add MISSING_DOB; since step 2a-2, the four new types and `periodMonth`; since step 2a-3, ARREARS_NOT_AUTOMATIC and `statutoryCategoryVersionId` |
| C-37 | `POST /admin/payroll/anomalies/{id}/resolve` | Same | Add MISSING_DOB; since step 2a-2, a MONTH_NET_NEGATIVE can't be resolved by hand (422) |
| C-38 | `GET /admin/payroll/reports/earning-calendar` | Same | Work month. Statutory lines and deduction type names. Since step 2a-2, correction rows (`correction`, `correctsCreditId`). Since step 2b, month-end adjustment rows, last on their date. |
| C-39 | `GET /admin/payroll/reports/ecr-esic-file` | Same | Payroll month. One line per `fields[]` entry. Since step 2a-2, corrections count in the month they are paid. Step 2b changes nothing: an adjustment carries no statutory. |
| C-40 | `GET /admin/payroll/reports/payslip` | Same | Payroll month; payable credits only. Lists built from the data, and the new totals, with `totalPendingNet` and `totalReleasedNet` since step 1i. Since step 2a-2, the Corrections block (`corrections[]`) and `toRecover`; since step 2a-3 it also lists a late notice's arrears. Since step 2b, `earnings[]` rows have `lineKind` and `workMonth`, with the month-end adjustment rows after the components. |
| C-41 | `GET /admin/payroll/reports/salary-sheet` | Same | Payroll month. `earnings[]`, `statutory[]` and the new totals, with `pendingNet` and `releasedNet` since step 1i. Since step 2a-2, the new `creditDaysCount` rule. Since step 2b, `earnings[]` entries have `lineKind`, with one "Month-end adjustment" entry after the components. |
| C-42 | `GET /admin/deductions` | Same, plus `GET /admin/payroll/deduction-types` | The `deductionTypeIds` filter. Show `deductionTypeName`. The sort keys changed. |
| C-43 | `POST /admin/deductions` | Same | Send `deductionTypeId`, picked from the active types |
| C-44 | `POST /admin/deductions/bulk` | Same | Send `deductionTypeId` |
| C-45 | `GET /admin/deductions/{id}` | Same | Show `deductionTypeName` |
| C-46 | `POST /admin/deductions/{id}/decide` | Same | Show `deductionTypeName`. Approval now comes from the type. |

**New endpoints with no old counterpart.** Build these:
- **Attendance:**
  - `GET /admin/attendance/approvals` and `.../summary`: the queue and its badges.
  - `GET /admin/attendance/{attendanceId}/history`: the day view.
- **Vacancy:**
  - `GET /admin/vacancies/type-rules`.
  - `POST /admin/payroll/cost-preview`: the live cost box.
  - `GET /admin/payroll/vacancies/{vacancyId}/pay-terms`.
- **Payroll Setup:**
  - The 4 Deduction Types endpoints.
  - `POST /admin/payroll/statutory-categories`: create a category.
  - The Pay Structures form-rules, validate, Try it, copy-from, order and activation-check endpoints.
  - `POST /admin/payroll/settings/preview`.
- **Month close (step 1i):**
  - `GET /admin/payroll/month-close?yearMonth=`: the month overview.
  - `POST /admin/payroll/month-close/all-companies/{yearMonth}/close-earnings`: Release all.
  - The other month close endpoints keep their paths with new behaviour (§7.5).
- **Corrections (step 2a-2):**
  - `POST /admin/attendance/assignments/{assignmentId}/days/{date}/corrections/preview` and `.../corrections`: preview and submit a correction request (§3.4).
  - `GET /admin/attendance/approvals/{approvalId}/correction-preview`: the checker's preview, before approving with A-3.
  - `GET /admin/payroll/corrections`: the corrections list (§7.2).
- **Late-notice arrears (step 2a-3):**
  - `GET /admin/payroll/late-notices`: the late-notices list (§7.2).
- **Fixed-mode month-end adjustment (step 2b, on Azure dev since 26 Dec 2026, revision 0000085):** no new endpoint. It changes C-34, C-35, C-38, C-40, C-41 and the A-45 preview text (§1.11).
- **Impact previews, change notices and the minimum-wage date rules (step 2d; built and tested 26 Dec 2026, on Azure dev since 27 Dec 2026, revision 0000087):**
  - `POST /admin/masterdata/minimum-wage-rates/preview`: the minimum-wage preview (§1.12).
  - `GET /admin/payroll/change-notices` and `GET /admin/payroll/change-notices/{id}`: the change-notices list and detail; the detail also needs `company.view` (§1.12).
  - It also changes A-23 and A-45 (the `impact` block), and the minimum wage create, status and bulk status calls and the rate's fields (§1.12).
- **Moving running vacancies to a newer Pay Structure version and breaking a lock (step 2e; on Azure dev since 27 Dec 2026, revision 0000089), Super Admin only:**
  - `POST /admin/payroll/vacancies/pay-terms/move/preview` and `POST /admin/payroll/vacancies/pay-terms/move`: preview and save a move (§1.13).
  - `POST /admin/payroll/vacancies/{vacancyId}/pay-terms/break-lock/preview` and `POST /admin/payroll/vacancies/{vacancyId}/pay-terms/break-lock`: preview and save a lock break.
  - `GET /admin/payroll/vacancies/pay-terms/changes/{changeId}` and `POST /admin/payroll/vacancies/pay-terms/changes/{changeId}/cancel`: read a saved change, and cancel it before its date. There is no list of changes.
  - It also adds fields to A-10, a sentence to the A-40 message and the change notice `sourceKind` `VACANCY_PAY_CHANGE` (§1.13).
