# Payroll and Attendance UI Guide (frontend)

**For:** frontend developers of the ATW admin panel (`atw-admin`, Next.js app router, React, Tailwind).

**Goal:** build every payroll and attendance screen so it looks and behaves like the two clickable mockups, while
every number, label and message comes from the API.

**Backend version:** Flyway V90 (payroll redesign Phase 1, steps 1a to 1i, and Phase 2 steps 2a-1 to 2a-3, 2b, 2d
and 2e; V80
starts each backfilled pay terms period on the vacancy's first day, V81 adds the background jobs of step 1h-4 and the
Billing day setting, V82 is step 1i: Salary money Pending and Released, V83 is step 2a-1: the correction engine, and
V84 is step 2a-2: attendance correction requests, the corrections list and the month-net anomaly; V85 to V90 are below). Azure dev runs
the redesign (V80) and step 1h-4 (V81) since 24 Dec 2026, and step 1i (V82) to step 2a-2 (V84) since 25 Dec 2026.
Build against Azure dev; a local backend on V90 works too. **Step 2a-3** (V85: late-notice arrears, the late-notices
view S5c, the corrections list's source) runs on Azure dev since 26 Dec 2026: build its parts against Azure dev too,
or a local backend on V85. **Step 2b** (V86: the Fixed-mode month-end adjustment, no new screen) is built and tested
(26 Dec 2026) and runs on Azure dev since 26 Dec 2026 (revision 0000085): build its parts against Azure dev too, or a
local backend on V86. **Step 2d** (V87 and V88: the impact box of the statutory, Payroll Settings and minimum wage
previews, the change notices to companies and their screen, and the minimum-wage date rules; P8) is built and tested
26 Dec 2026 (V87, V88) and runs on Azure dev since 27 Dec 2026 (revision 0000087): build its parts against Azure dev
too, or a local backend on V88. **Step 2e** (V89 and V90: Move to a newer version and Break a lock on the vacancy
pay terms, their previews, a saved change and its cancel; P6) is on Azure dev since 27 Dec 2026, revision 0000089:
build its parts against Azure dev too, or a local backend on V90. **Step 2f** (V97: each company's festival calendar,
`FESTIVAL_WORK` credits, Festival Pay leaves the vacancy form; P9) is built and tested 29 Dec 2026 and is **not yet on
Azure dev**: build its parts against a local backend on V97 until it is deployed.

**Start here:** [`FRONTEND_HANDOVER.md`](../FRONTEND_HANDOVER.md) is the entry point of the frontend handover. This
guide is the UI part of it.

| Document | What it gives you |
|---|---|
| [`FRONTEND_HANDOVER.md`](../FRONTEND_HANDOVER.md) | Entry point: environments, login, order of work |
| [`docs/frontend-api-changes.md`](frontend-api-changes.md) | Every API change from the old Azure API (V66) to V80, plus step 1h-4 (V81) in its §1.7, step 1i (V82) in its §1.8, step 2a-2 (V84) in its §1.9, step 2a-3 (V85) in its §1.10, step 2b (V86) in its §1.11, step 2d (V87, V88) in its §1.12, step 2e (V89) in its §1.13 and step 2f (V97) in its §1.15 |
| [`docs/frontend-atw-admin-changes.md`](frontend-atw-admin-changes.md) | File-by-file change list for the `atw-admin` code (dev-test branch) |
| [`docs/payroll-api.md`](payroll-api.md) | Payroll contract: credits and the corrections list, reports, month close, Pay Structures, Statutory, Settings, Deduction Types, pay terms, the change notices (step 2d), the pay terms changes of running vacancies (step 2e, §6.12.1 to §6.12.6) and the festivals (step 2f, §6.16) |
| [`docs/attendance-api.md`](attendance-api.md) | Attendance contract: approvals, manual entry, the credited lock, correction requests, reports, the sweep |
| [`docs/vacancy-api.md`](vacancy-api.md) | Vacancy contract: create, update, publish, type rules, `payValues` |
| [`docs/payroll-redesign-mockup.html`](payroll-redesign-mockup.html) | Setup mockup (Pay Structures and the other setup screens) |
| [`docs/payroll-operations-mockup.html`](payroll-operations-mockup.html) | Operations mockup (approvals, attendance, credits, month close, reports) |

**Tags used in this guide**

- Plain statements are facts taken from the backend code.
- **(recommendation)** marks a suggestion. You may choose differently.
- **(open question)** marks a point that waits for a decision. Build the stated workaround until then.

## Contents

- [0. The rules in one minute](#0-the-rules-in-one-minute)
- [1. The two mockups](#1-the-two-mockups)
- [2. The design kit](#2-the-design-kit)
- [3. Global UI rules](#3-global-ui-rules)
- [4. Labels and codes](#4-labels-and-codes)
- [5. Screen by screen](#5-screen-by-screen)
- [6. Not built yet: the "Coming later" list](#6-not-built-yet-the-coming-later-list)
- [7. Payroll screens without a mockup](#7-payroll-screens-without-a-mockup)
- [8. Open questions](#8-open-questions)
- [9. Checklist before a screen is done](#9-checklist-before-a-screen-is-done)

---

## 0. The rules in one minute

1. **The server is the only calculator.** Never add, subtract, split, re-round or re-derive money in the browser.
   Every total on screen comes from the API.
2. **Server texts are the UI copy.** Show labels, formula texts, bar texts, warnings and errors exactly as sent.
3. **Money:** ₹, Indian digit grouping, 2 decimals for display. Hourly quotes and Try it show 3 decimals.
   Never round a value you send.
4. **Dates and times are India time (IST, `Asia/Kolkata`)**, whatever the browser's time zone is.
5. **Errors:** each field error goes under its input. Errors without a field go in a red box above the dialog
   buttons.
6. **Permissions:** gate by permission codes. Gate Super-Admin-only actions with the `superAdmin` flag, never
   with `hasPermission`.
7. **Pay Structure drafts:** send `expectedRevision` with every write. On a 409, reload and tell the admin.
8. **Live checks** (validate, cost preview, previews): debounce them and ignore answers that arrive late.
9. **Not built means not built:** "Coming later" means no button, menu item or placeholder for it, not even a
   disabled one.
10. **Use the mockup design kit** (section 2) on every screen in this guide.

---

## 1. The two mockups

### 1.1 The files

| File | Title | Screens (ids) |
|---|---|---|
| `docs/payroll-redesign-mockup.html` | The setup mockup (v3.5) | `ps` Pay Structures, `stat` Statutory Components, `ded` Deduction Types, `set` Payroll Settings, `vac` Company vacancy form: pay part (S10 sits inside it), `terms` Vacancy pay terms, `slip` Payslip |
| `docs/payroll-operations-mockup.html` | "ATW Attendance and Payroll Operations: Clickable Mockup" (v1.2) | `aq` Approvals queue, `day` Attendance day, `daily` Daily attendance report, `reg` Monthly register, `entry` Manual entry, `cred` Payroll credits, `corr` Payroll corrections (step 2a-2), `sweep` Retry now, `close` Month close, `rep` Reports, `desig` Designation pay settings |

Both files use the same CSS (the operations mockup copies it from the setup mockup), and each links to the other.

**How to open them:** double-click the file, or drag it into Chrome or Edge.

- They are plain HTML files: no server, no login, no build step.
- They make no network calls. All data is invented demo data inside the file.
- Nothing is saved. A reload starts again from the demo data.

### 1.2 Opening one screen directly

Use the left navigation, or add the screen id after `#`:

```text
docs/payroll-redesign-mockup.html#set        (Payroll Settings)
docs/payroll-redesign-mockup.html#vac        (Company vacancy form)
docs/payroll-operations-mockup.html#aq       (Approvals queue)
```

Both mockups read the id when the page loads. The ids are the ones in the table above, which are also the
`data-screen` values of their navigation links. An unknown id opens the first screen.

### 1.3 The self-test: `?selftest`

Add `?selftest` to the address, for example `docs/payroll-redesign-mockup.html?selftest`.

- The page runs its built-in checks and prints a dark strip at the top:
  `SELFTEST ALL PASSED · N checks`, or `SELFTEST FAILED (k) · N checks`, then one line per check.
- A script error prints `JS ERROR: <message> (line <n>)` in the same strip.
- **What it proves:** the mockup's own demo logic works after an edit.
- **What it doesn't prove:** anything about the API. The checks run the mockup's demo engine. Never copy its
  expected numbers into frontend tests as the truth. To test the real app, reuse the scenarios and check the
  API's answers.

Both mockups have this self-test, with the same `?selftest` switch and the same output strip.

### 1.4 Dialog and state shortcuts: `?shot=<name>`

`?shot=<name>` opens one dialog or screen state straight away, which helps when you compare it with your build.

- Setup mockup: `add-allowance`, `edit-balance`, `edit-bonus`, `add-benefit`, `add-extra`, `edit-cancel`,
  `over-100`, `law-change`, `new-cat`, `month-days`, `cancel-windows`, `edit-ot`, `gap-warning`, `whats-new`,
  `ded-edit`, `terms-quote`, `vac-blocked`, `law-400`, `vac-400`. Step 2e: `terms-move-preview` (the Move dialog's
  preview of a TYPE move) and `terms-change` (the change view of a saved TYPE move, with its cancel).
- Operations mockup: its own names, for example `aq-approve-ot`, `aq-reject-error`, `aq-bulk-result`, `day-fco`,
  `entry-credited`, `entry-bulk`, `view-only`, `cred-detail`, `sweep-result`, `close-confirm-full`, `rep-ecr` and
  `desig-change`. Step 2a-2's corrections: `day-correct`, `day-correct-preview`, `aq-correction`,
  `aq-check-correction`, `corr`, `corr-posted`, `cred-detail-correction`, `rep-slip-correction` and
  `rep-cal-correction`.

The `SHOTS` list near the end of each file is the full, current list.

### 1.5 The badges: "Live on Azure dev" and "Coming later (step)"

Every mockup screen, and every element inside a screen that isn't built yet, carries one badge: a green
"Live on Azure dev" or an amber "Coming later (step)". The operations mockup v1.2 marks step 2a-2's parts with a
blue "New in step 2a-2" instead: they are live on Azure dev too. The setup mockup v3.5 marks step 2e's parts (Move
and Break a lock on Vacancy pay terms) with a blue "New in step 2e": built and tested 27 Dec 2026 (V89), on Azure dev
since 27 Dec 2026, revision 0000089.

| Badge | Meaning | What you do |
|---|---|---|
| **Live on Azure dev** | Built in the backend (V90) and running on Azure dev: the redesign (V80) and step 1h-4 (V81) since 24 Dec 2026, step 1i (V82) and step 2a-2 (V84) since 25 Dec 2026, step 2a-3 (V85) and step 2b (V86) since 26 Dec 2026, and step 2d (V87, V88) and step 2e (V89, V90) since 27 Dec 2026 | Build it now |
| **New in step 2a-2** (blue, operations mockup only) | Built in step 2a-2 (V84) and running on Azure dev since 25 Dec 2026, like "Live on Azure dev": the badge only marks what is new | Build it now |
| **New in step 2e** (blue, setup mockup only) | Built in step 2e (V89), on Azure dev since 27 Dec 2026, revision 0000089, like "Live on Azure dev": "Move to a newer version…", "Break a lock…", their previews, the change view and its cancel on Vacancy pay terms (P6). The badge only marks what is new | Build it now |
| **Coming later (wallet)** | Paying Released pay out from the payroll screens, and recovering "to recover" amounts there. Wallet v1 is built on its own screens ([docs/wallet-ui-guide.md](wallet-ui-guide.md)): Released pay is withdrawn through a withdrawal an admin asks for, and "to recover" amounts lower what the worker can withdraw | Don't build the badged parts; build the wallet screens from the wallet UI guide |
| **Coming later (Phase 2)** | Payslip rounding lines, festival calendar, Cancellation Compensation charges. (The statutory impact counts and notices carry this badge too, but are built in step 2d, on Azure dev since 27 Dec 2026, revision 0000087: P8) | Don't build it, except the step 2d parts (P8) |
| **Coming later (Phase 3)** | Government file templates and other later items (no mockup element carries this badge today) | Don't build it |
| **Coming later (company portal)**, **Coming later (worker app)** | Needs the company or worker login, which doesn't exist yet. This guide writes "(portal)" for both | Don't build it |

- The badges are notes for you. Don't copy them into the app.
- "Don't build it" means: no button, no menu item and no placeholder, not even a disabled one (decided 24 Dec:
  "Coming later" means "do not build").
- Step 1h-4 (the background jobs) is built, so the old "Coming later (1h-4)" badges are gone. What the jobs change
  on screen: the Billing day setting and the settings warnings (P4), `SYSTEM_APPROVED` requests (S1), forgotten
  check-outs flagged by themselves (S2), and "Retry now" no longer needed every day (S6).
- Step 1i (Salary money Pending and Released) is built, so the mockups no longer mark any part of it "Coming
  later". What it changes on screen: the credit statuses (2.6, S5), the month close screen (S7, rebuilt), the
  Pending and Released totals of the reports (P7, S8) and the Billing day range, 2 to 7 (P4).
- Step 2a-2 (attendance correction requests, 25 Dec 2026) is built, so corrections are no longer "Coming later"
  (plan `docs/payroll-redesign-plan.md` §18 AS-43 to AS-66). V84 runs on Azure dev since 25 Dec 2026. The
  operations mockup v1.2 has the correction screens (badge "New in step 2a-2"), the pay slip's Corrections block
  included; the setup mockup v3.5 doesn't. Where a mockup and this guide differ, this guide wins. What it changes on
  screen: the "Correct this day" dialog (S2), `CORRECTION` requests in the queue with their own review and approve
  flow (S1), the new credited-day texts
  (S1, S2, S4), `CORRECTION` credits and the correction chain (2.6, S5), the new corrections list (S5b), the
  Corrections block and "To recover" on the pay slip (P7), the correction rows of the earning calendar and the
  salary sheet's day rule (S8), and four more anomaly types (section 7). Arrears for a late notice stayed "Coming
  later" until step 2a-3 (next point).
- Step 2a-3 (late-notice arrears, 26 Dec 2026) is built (plan `docs/payroll-redesign-plan.md` §18 AT). V85 runs on
  Azure dev since 26 Dec 2026. **No mockup shows it yet**, so the mockups' "Coming later (step 2a-3)"
  marks for arrears are out of date: where they differ, this guide wins. What it changes on screen: the new
  late-notices view (S5c, no mockup yet), a Source column and filter on the corrections list (S5b), the correction's
  source and the `ARREARS` statutory lines on the credit detail (S5), the late-notice warnings of the statutory form
  (P2), one more anomaly type (section 7), and one attendance refusal gone (S2).
- Step 2b (the Fixed-mode month-end adjustment, 26 Dec 2026) is built and tested (plan
  `docs/payroll-redesign-plan.md` §18 AU). V86 runs on Azure dev since 26 Dec 2026 (revision 0000085). It adds no
  screen, and **no mockup shows it yet**, so the mockups' "Coming later (Phase 2)" marks for the Fixed month-end
  adjustment are out of date: where they differ, this guide wins. While Month days is Calendar (the default, and
  production's setting until the CA answers) payroll makes no adjustment, so only the Month days preview note
  changes (P4). For a month with Month days Fixed it adds: a new credit type and its working on the credit detail
  (S5), adjustment rows on the pay slip (P7), the salary sheet and the earning calendar (S8), "To recover" on an
  adjustment (2.6), one more Retry now problem (S6) and one more cause of `MONTH_NET_NEGATIVE` (section 7). Month-end
  rounding came with step 2c (P10).
- Step 2d (impact previews, change notices and the minimum-wage date rules, 26 Dec 2026) is built and tested 26 Dec
  2026 (V87, V88), on Azure dev since 27 Dec 2026, revision 0000087 (plan `docs/payroll-redesign-plan.md` §18 AV). **No mockup shows it yet**:
  the setup mockup's "Coming later (Phase 2)" marks for the statutory impact counts and notices are out of date, and
  no mockup has the minimum wage form or a change notices screen. Where they differ, this guide wins. What it changes
  on screen: an impact box in the statutory preview (P2), the Payroll Settings preview (P4) and the new minimum wage
  preview, the minimum wage form's late-notice option and its status rules, and a new read-only Change notices
  screen (all in P8). It adds no new permission code, but a change notice's detail needs `company.view` as well as
  `payroll.setup_view`, because it shows the company owners' emails (P8c).
- Step 2e (pay terms changes of running vacancies, 27 Dec 2026) is built and tested 27 Dec 2026 (V89), on Azure dev
  since 27 Dec 2026, revision 0000089 (plan `docs/payroll-redesign-plan.md` D11 and §18 AW). The setup mockup v3.5
  shows it on Vacancy pay terms with the blue "New in step 2e" badge: "Move to a newer version…", "Break a lock…",
  their previews, the change view and its cancel. So Move and Break a lock are no longer "Coming later". Where the
  mockup and this guide differ, this guide wins (P6, "Differs from the mockup"). What it changes on screen: the pay
  terms periods get To, Status and "View change", and the values get their company limits (P6); the two dialogs with
  their previews, which reuse the impact box (P8a); the change view with its cancel (P6); one more sentence in the
  Activate message (P1); and a fourth change notice source (P8c). It adds no permission code: the pay terms screen
  stays `vacancy.view`, and every step 2e action, the change view included, is Super Admin only.
- Step 2f (company festivals, 29 Dec 2026) is built and tested (V97, plan `docs/payroll-redesign-plan.md` §18 AY), **not
  yet on Azure dev**. **No mockup shows it**: the mockups' "Coming later (Phase 2: festival calendar)" marks are out of
  date, and the Festivals screen has no mockup. Where they differ, this guide wins. What it changes on screen: a new
  Festivals screen (P9) with two new permission codes, `FESTIVAL_WORK` credits in the credits list and detail (S5,
  2.6), one more anomaly type (section 7), a fifth change notice source (P8c), and the vacancy form's Festival Pay
  note (P5).

### 1.6 Mock-only: never copy these

**a) The money engines.** The mockups compute money in JavaScript so that the demo works. The app must never do
that. Each one is replaced by a server call:

| Mockup function | Use instead |
|---|---|
| `calc` (Try it and the vacancy cost box) | `POST /api/v1/admin/payroll/pay-structures/versions/{versionId}/try`; `POST /api/v1/admin/payroll/cost-preview`; `GET /api/v1/admin/vacancies/{id}/cost-preview` |
| `pctUse`, `pctBarHtml` (the 100% bar) | `sections[].pctUse` of the version; `pctUse` of the validate answer |
| `activationChecks` | `POST .../pay-structures/{id}/draft/activation-check` |
| `lawRowProblems` (statutory row checks) | `POST .../statutory-categories/{id}/versions/preview`, then the save's 422 `fieldErrors` |
| `publishChecks` (the vacancy publish popup) | The quote's `blocks` and `warnings`, then the publish 422 |
| `formulaText`, `limitsText`, `baseGapWarnings`, `eventPayRows`, `overtimePerHour` | `Component.formulaText`, `limitsText`, `rowNote`; Try it `paidPerEvent`; the quote's `overtime` |
| Month days and Cancellation calculators | `POST /api/v1/admin/payroll/settings/preview` (its `text` holds the worked example). The cancellation charge itself is Phase 2 |
| `payslipData` and its rounding | `GET /api/v1/admin/payroll/reports/payslip` totals. Month-end rounding lines are Phase 2 |
| `carryMove`, `moveRows`, `moveImpact`, `dayQuote`, `pcPreview`, `moveAnswer`, `breakAnswer`, `pcSave` (step 2e: which values a move keeps, the skips, the money and the answers) | `POST /api/v1/admin/payroll/vacancies/pay-terms/move/preview` and `POST /api/v1/admin/payroll/vacancies/{vacancyId}/pay-terms/break-lock/preview`; then the saves' answer or 422 `fieldErrors` (P6) |

**b) Demo content and notes for developers.** Copy none of it:

- the dark bar "MOCKUP Example numbers only...", with its "Mockup v…" line and its fixed date ("Today" in the setup
  mockup, "Now" in the operations mockup);
- the grey developer note under each title ("Read: {permission} · API: …" in the setup mockup, "Permission:
  {permission} · API: …" in the operations mockup) and the muted field names printed next to values (for example
  `totals.total` or "(workerName, workerCode, yearMonth)");
- the "Live on Azure dev", "New in step 2e" and "Coming later" badges (1.5);
- the operations mockup's "Mockup …" controls (for example "Mockup only: preview the screen's states", "Mockup:
  sample days", "Mockup: permissions of this admin", and the month close screen's "pretend today is" chips) and its
  "API: endpoints, permissions and a sample answer" panels;
- demo names and codes (for example "Demo Company…", "Demo Worker", "DW-0001", and the running Daily vacancies
  VAC0000043 to VAC0000045 that the pay terms screen's TYPE move reaches) and every demo number.

**c) Local checks.** The mockups refuse some input in the browser (duplicate names, activation checks, publish
checks, statutory row checks, "Enter a valid number.", and the step 2e move and lock break checks, which copy the
server's texts, "That is the current value." included). The app sends the request and shows the server's answer
instead. A mockup's copy of a rule can lag behind the server, so the server's answer wins.

**d) Mockup data shapes.** The setup mockup v3.5 uses the API's codes and value shapes for vacancy types, Payroll
Settings and the statutory category rules. Its Pay Structure components and statutory rows still store some labels
('Basic Pay', '% of Pay Rate', 'Worker', 'Active') and the section keys `breakup`, `benefits` and `extra`. Always
send the API's codes (section 4).

### 1.7 When the mockup and the API disagree

The API wins, and this guide follows the API. Known differences are listed per screen in section 5 under
"Differs from the mockup". If you find a new one, tell the backend team so the mockup gets fixed.

---

## 2. The design kit

### 2.1 Approach (recommendation)

- **Extend the existing engine kit, don't start a second one.** The Vacancy, Attendance and Payroll pages already
  share `src/modules/admin/components/engine/ui.jsx` and `src/modules/admin/utils/engineMeta.js`. Add the mockup
  look there as new components or variants: underline `Tabs`, mockup `Badge` tones, `Box`, `KV`, `VersionBar`
  with `Chip`, `PctBar`, `MoneyCell`, and a mockup `Toast`.
- **Use standard Tailwind palette classes.** `src/app/globals.css` already remaps them for dark mode
  (`.dark .bg-white`, `.dark .text-gray-500`, `.dark .bg-green-50`, `.dark .text-red-700`, `.dark .bg-indigo-50`,
  and so on). Hex classes such as `bg-[#2f5bea]` are **not** remapped, so avoid them, or add a `dark:` variant.
  Note that `emerald-*` is only remapped for gradients, so use `green-*` for success colours.
- Use the kit on every screen in this guide. Don't restyle unrelated modules.

### 2.2 Colours

Exact values are from the mockup's CSS. The Tailwind class is the nearest standard class; the dark layer in
`globals.css` already handles each one marked "yes".

| Mockup token | Hex | Used for | Tailwind class | Dark mode remap |
|---|---|---|---|---|
| `--bg` | `#f4f5f7` | Page background | `bg-gray-100` | yes |
| `--ink` | `#1d2433` | Main text | `text-gray-800` | yes |
| `--muted` | `#667085` | Secondary text, table headers, labels | `text-gray-500` | yes |
| `--line` | `#e3e6ea` | Card and table borders | `border-gray-200` | yes |
| (row divider) | `#f0f1f4` | Bottom border of body cells | `border-gray-100` | yes |
| `--brand` | `#2f5bea` | Primary button, active tab, active chip, bar fill | `bg-blue-600`, `text-blue-600`, `border-blue-600` | text yes; brand backgrounds stay as they are |
| (brand hover) | `#2549c9` | Primary button hover | `hover:bg-blue-700` | - |
| `--brand-soft` | `#eef2ff` | Active chip background, blue badge, note box | `bg-indigo-50` (exact match) | yes |
| (note text) | `#233f8f` | Text of the note box | `text-blue-900` | yes |
| `--ok` | `#12805c` | Green badge, tick mark, success box | `text-green-700` | yes |
| `--ok-soft` | `#e7f6ef` | Green badge and success box background | `bg-green-50` | yes |
| `--warn` | `#9a5b00` | Amber badge, warning box, gap note | `text-amber-800` | yes |
| `--warn-soft` | `#fff4df` | Amber badge and warning box background | `bg-amber-50` | yes |
| `--bad` | `#c0362c` | Red badge, error box, danger button text, bar over 100%, negative money | `text-red-700` | yes |
| `--bad-soft` | `#fdecea` | Red badge and error box background | `bg-red-50` | yes |
| (grey badge) | `#eef0f3` on `#4b5565` | Grey badge | `bg-gray-100 text-gray-600` | yes (`globals.css` has a rule for this exact pair) |
| (section row) | `#f8f9fb`, text `#3b4456` | `tr.sec` group rows | `bg-gray-50 text-gray-700` | yes |
| (button border) | `#d5dae1` | Default button border | `border-gray-300` | yes |
| (input border) | `#cdd3db` | Inputs and selects | `border-gray-300` | yes |
| (danger border) | `#efc4bf` | Danger button border | `border-red-200` | check in dark mode |
| (disabled input) | `#f1f3f5`, text `#98a2b3` | Disabled inputs | `bg-gray-100 text-gray-400` | yes |
| (chip) | `#fafbfc` | Version chip background | `bg-gray-50` | yes |
| (bar track) | `#eef0f3` | Percent bar track | `bg-gray-100` | yes |
| (total line) | `#d9dde3` | Top border of `tr.total` | `border-gray-300` | yes |
| (dialog backdrop) | `rgba(15,23,42,.45)` | Behind dialogs | `bg-slate-900/[.45]` | - |
| (toast) | `#1d2433`, white text | Toast | `bg-gray-800 text-white` | - |

If you need the exact hex values in light mode, add them as theme tokens and give each one a `dark:` variant,
because the dark layer only knows the standard classes:

```js
// tailwind.config.js (optional): exact mockup colours
theme: {
  extend: {
    screens: { '3xl': '1700px' },
    colors: {
      atw: {
        ink: '#1d2433', muted: '#667085', line: '#e3e6ea', canvas: '#f4f5f7',
        brand: { DEFAULT: '#2f5bea', hover: '#2549c9', soft: '#eef2ff', note: '#233f8f' },
        ok: { DEFAULT: '#12805c', soft: '#e7f6ef' },
        warn: { DEFAULT: '#9a5b00', soft: '#fff4df' },
        bad: { DEFAULT: '#c0362c', soft: '#fdecea' },
      },
    },
  },
},
// usage: className="bg-atw-ok-soft text-atw-ok dark:bg-green-500/10 dark:text-green-300"
```

**Badge tones and the existing `TOKENS`.** `engineMeta.js` names its tones `success`, `warning`, `danger`,
`info`, `progress` and `neutral` (with borders and different hex values). Keep the names, and give the mockup look
to the payroll and attendance screens **(recommendation)**:

```js
// mockup badge tones (no border, like the mockup's .badge)
export const MOCK_TONES = {
  success: 'bg-green-50 text-green-700',   // .b-green
  warning: 'bg-amber-50 text-amber-800',   // .b-amber
  danger:  'bg-red-50 text-red-700',       // .b-red
  info:    'bg-indigo-50 text-blue-600',   // .b-blue
  neutral: 'bg-gray-100 text-gray-600',    // .b-grey
};
// "progress" (purple) has no mockup colour: use info on these screens.
```

Keep the existing rule "never encode status by colour alone": every badge has a text label (an icon is optional).

### 2.3 Typography

The mockup uses a `system-ui` font stack (with Noto Sans Devanagari as a fallback). Tailwind's default `font-sans`
is also a `system-ui` stack, so keep it. The API sends no Hindi text today.

Tailwind has no 650 or 750 weight: use `font-semibold` for 650 and `font-bold` for 700 and 750.

| Element | Mockup CSS | Tailwind |
|---|---|---|
| Body text | 14px, line height 1.45 | `text-sm leading-[1.45]` |
| Page title `h1` | 21px, bold, margin-bottom 3px | `text-[21px] font-bold mb-[3px]` |
| Subtitle `.sub` | muted, margin-bottom 16px, max width 940px | `text-gray-500 mb-4 max-w-[940px]` |
| Card title `.card h3` | 15.5px, bold, margin-bottom 2px | `text-[15.5px] font-bold mb-0.5` |
| Card description `.desc` | 13px, muted, margin-bottom 10px | `text-[13px] text-gray-500 mb-2.5` |
| Table cells | 13px | `text-[13px]` |
| Table header `th` | 11.5px, 650, uppercase, letter spacing .03em, muted, no wrap | `text-[11.5px] font-semibold uppercase tracking-[.03em] text-gray-500 whitespace-nowrap` |
| Tab | 14px, 650 | `text-sm font-semibold` |
| Button | 13px, 650 (small button 12px) | `text-[13px] font-semibold` (`text-xs`) |
| Input, select, textarea | 13.5px | `text-[13.5px]` |
| Field label `label.f` | 12px, 650, muted, block, margin 10px 0 4px | `block text-xs font-semibold text-gray-500 mt-2.5 mb-1` |
| Badge | 11px, 650 | `text-[11px] font-semibold` |
| Small and formula text | 12px (formula is muted) | `text-xs` (`text-gray-500`) |
| Sub-heading `.minihead` | 12px, 750, uppercase, letter spacing .04em, `#3b4456`, margin 14px 0 2px | `text-xs font-bold uppercase tracking-[.04em] text-gray-700 mt-3.5 mb-0.5` |
| Group row `tr.sec` | 12px, 700, uppercase, letter spacing .03em, `#3b4456` on `#f8f9fb` | `text-xs font-bold uppercase tracking-[.03em] text-gray-700 bg-gray-50` |
| Total row `tr.total` | 750 with a top border | `font-bold border-t border-gray-300` |
| Legend `.legend` | 12.5px, `#3b4456`, margin-bottom 12px | `text-[12.5px] text-gray-700 mb-3` |
| Dialog title | 17px, bold, margin-bottom 6px | `text-[17px] font-bold mb-1.5` |
| Toast and box text | 13px | `text-[13px]` |
| Money cell `.money` | right aligned, no wrap, tabular figures | `text-right whitespace-nowrap tabular-nums` |

### 2.4 Layout, spacing, radius and shadows

| Element | Mockup CSS | Tailwind |
|---|---|---|
| Page body | padding 20px 26px 60px | `pt-5 px-[26px] pb-[60px]` (inside the app's existing shell and sidebar) |
| Card `.card` | white, 1px border, radius 12px, padding 14px 16px, margin-bottom 14px | `bg-white border border-gray-200 rounded-xl px-4 py-3.5 mb-3.5` |
| Toolbar `.row` | flex, gap 8px, wraps, centred items | `flex flex-wrap items-center gap-2` |
| Spacer `.spacer` | takes the free space | `flex-1` |
| Tabs `.tabs` | flex, gap 2px, bottom border, margin-bottom 14px, wraps | `flex flex-wrap gap-0.5 border-b border-gray-200 mb-3.5` |
| Tab `.tab` | padding 9px 14px, 2px transparent bottom border; on: brand text and border | `px-3.5 py-[9px] border-b-2 border-transparent text-gray-500`; on: `text-blue-600 border-blue-600` |
| Version bar `.vbar` | flex, gap 8px, white, border, radius 12px, padding 9px 12px, margin-bottom 12px | `flex flex-wrap items-center gap-2 bg-white border border-gray-200 rounded-xl px-3 py-[9px] mb-3` |
| Chip `.chip` | padding 5px 10px, radius 8px, border, `#fafbfc`, 650, 13px; on: brand border, brand-soft background, brand text | `px-2.5 py-[5px] rounded-lg border border-gray-200 bg-gray-50 font-semibold text-[13px]`; on: `border-blue-600 bg-indigo-50 text-blue-600` |
| Table | full width, collapsed borders; scroll wrapper | `w-full border-collapse`; wrapper `overflow-x-auto` |
| `th` | padding 7px 8px, bottom border | `px-2 py-[7px] border-b border-gray-200 text-left` |
| `td` | padding 8px, bottom border `#f0f1f4`, top aligned | `p-2 border-b border-gray-100 align-top` |
| Centred, right cells | `.c`, `.r` | `text-center`, `text-right` |
| Tick `.tick` | green, 800 weight | `text-green-700 font-extrabold` |
| Dimmed `.dim` | opacity .38 | `opacity-[.38]` |
| Badge `.badge` | padding 2px 8px, radius 999px, no wrap | `inline-block rounded-full px-2 py-0.5 whitespace-nowrap` |
| Button `.btn` | border `#d5dae1`, white, padding 7px 12px, radius 8px; hover `#f6f7f9` | `px-3 py-[7px] rounded-lg border border-gray-300 bg-white hover:bg-gray-50` |
| Primary `.btn.primary` | brand background and border, white text | `bg-blue-600 border-blue-600 text-white hover:bg-blue-700` |
| Danger `.btn.danger` | red text, border `#efc4bf` | `text-red-700 border-red-200` |
| Small `.btn.sm` | padding 3px 9px, 12px | `px-[9px] py-[3px] text-xs` |
| Disabled button | opacity .45, not-allowed cursor | `disabled:opacity-[.45] disabled:cursor-not-allowed` |
| Input | padding 6px 9px, border `#cdd3db`, radius 8px; number inputs 120px wide | `px-[9px] py-1.5 border border-gray-300 rounded-lg`; numbers `w-[120px]` |
| Textarea | full width, min height 56px | `w-full min-h-[56px]` |
| Checkbox or radio label `.inline` | inline flex, gap 4px, margin-right 14px, 13px | `inline-flex items-center gap-1 mr-3.5 text-[13px]` |
| Box `.box` | radius 9px, padding 9px 11px, 13px, margin 8px 0 | `rounded-[9px] px-[11px] py-[9px] text-[13px] my-2` |
| Key-value `.kv` | grid 200px + rest, gap 6px 12px, 13px; label column muted | `grid grid-cols-[200px_1fr] gap-x-3 gap-y-1.5 text-[13px]` |
| Two columns `.grid2` | two equal columns, gap 14px; one column at 1150px or less | `grid grid-cols-1 min-[1151px]:grid-cols-2 gap-3.5` |
| Try it grid `.grid-try` | 290px + rest, gap 16px; one column at 1150px or less | `grid grid-cols-1 min-[1151px]:grid-cols-[290px_1fr] gap-4` |
| Field grid `.fieldgrid` | 3 columns, gap 0 12px; one column at 760px or less | `grid grid-cols-1 min-[761px]:grid-cols-3 gap-x-3` |
| Percent bar `.pctbar` | 9px high, track `#eef0f3`, radius 99px, max 560px wide, margin 6px 0 4px | `h-[9px] bg-gray-100 rounded-full overflow-hidden max-w-[560px] mt-1.5 mb-1` |
| Bar fill `.pctfill` | brand; red when over | `h-full bg-blue-600`; over: `bg-red-700` |
| Dialog backdrop `.modal-back` | fixed, `rgba(15,23,42,.45)`, padding 36px 14px, top aligned, scrolls, z 50 | `fixed inset-0 z-50 flex items-start justify-center overflow-auto px-3.5 py-9 bg-slate-900/[.45]` |
| Dialog `.modal` | white, radius 14px, max 820px wide, padding 18px 20px, shadow `0 24px 60px rgba(0,0,0,.28)` | `w-full max-w-[820px] bg-white rounded-[14px] px-5 py-[18px] shadow-[0_24px_60px_rgba(0,0,0,.28)]` |
| Dialog footer `.foot` | flex, gap 8px, right aligned, margin-top 16px, wraps | `flex flex-wrap justify-end gap-2 mt-4` |
| Toast `.toast` | fixed bottom 18px right 18px, `#1d2433`, white, padding 10px 14px, radius 10px, max 460px wide, 13px, shadow `0 10px 30px rgba(0,0,0,.25)`, z 60, shown 5 seconds | see 2.5 (13) |

Breakpoints: at 1150px or less the two-column grids become one column; at 760px or less the field grid becomes one
column (the mockup also moves its navigation to the top; the app keeps its own sidebar behaviour).

### 2.5 Components

Each line names the mockup class, the look, and the existing frontend piece to reuse or extend.

1. **Page header.** `h1` plus `.sub`, then a toolbar `.row` whose buttons sit on the right after a `.spacer`.
   Reuse `PageShell` and `ListHeader` with the typography of 2.3.
2. **Card.** `.card` with an optional `h3` title and a `.desc` line. The existing `Card` is grey
   (`bg-slate-50 rounded-xl p-6`), so add a white mockup variant.
3. **Tabs.** Underlined tabs (`.tabs`, `.tab`, `.tab.on`). The existing `Tabs` draws pills (`bg-blue-600` when
   on), so add `variant="underline"`. Used for: vacancy types, statutory categories, approval subjects, report tabs.
4. **Version bar and chips.** `.vbar` with `.chip` and `.chip.on`. Used for: Pay Structure versions and the credit
   type and status filters (S5).
5. **Tables.** Dense tables inside a card (`th`/`td` values of 2.4), with `tr.sec` group rows, `tr.total` total
   rows, `.money` cells and `.dim` rows. The existing `TableCard` (rounded 22px, `px-6 py-4` cells) is much
   roomier, so use the denser table on these screens **(recommendation)**.
6. **Badges.** Five tones (2.2) and always a text label. The status map is in 2.6.
7. **Buttons.** Default, primary, danger, small, disabled. A disabled button gets a `title` that says why (for
   example "Only a Super Admin can change this.").
8. **Forms.** The label sits above the input (`label.f`). Checkboxes and radios sit inline with their text
   (`.inline`). Number inputs are 120px wide. Show the field's server error under it (existing `FieldError`) and give
   the input a red border.
9. **Boxes.** `.box` with four tones:
   - `.b-note` (blue): information and read-only notes, for example `fixedValuesNote` and server `notes[]` of kind
     `NOTE`;
   - `.b-warn` (amber): `warnings[]`, dropped base items, bulk failure lists;
   - `.b-err` (red): `blocks[]`, errors without a field, a page's load error;
   - `.b-ok` (green): an inline success line (rare; toasts are the default).
10. **Key-value list.** `.kv`: label left (muted), value right. Used for: facts of a day, a credit, a statutory
    category, the sweep result.
11. **Helper text.** `.formula`, `.small`, `.muted`, `.legend`, `.minihead` (sub-headings inside a card),
    `.statline` (one statutory sentence per line, 13px, margin 8px 0).
12. **Dialogs.** Title (`h3`), body, then the error box, then the footer buttons on the right: Cancel (default
    button) and the action (primary, or danger when it destroys something). Escape and a click on the backdrop close
    the dialog, as in the mockup. Field errors appear under their inputs; errors without a field appear in a
    `.box.b-err` just above the buttons (where the mockup's dialogs show them). A confirmation is a small dialog:
    title, one sentence, Cancel and a danger button. Reuse the existing `Modal` and `ModalFooter` with the values of
    2.4. Use them instead of SweetAlert on these screens, so confirmations look like the mockup **(recommendation)**.
13. **Toasts.** Dark box at the bottom right for 5 seconds. Show the server's `message` as it is. Server messages
    can be long, so allow 460px. `react-hot-toast` is already installed and accepts a per-toast position:

    ```js
    import toast from 'react-hot-toast';
    export const mockToast = (message) =>
      toast(message, {
        position: 'bottom-right',
        duration: 5000,
        style: { background: '#1d2433', color: '#fff', padding: '10px 14px', borderRadius: 10,
                 maxWidth: 460, fontSize: 13, boxShadow: '0 10px 30px rgba(0,0,0,.25)' },
      });
    ```

    Show `warnings[]` in a `.box.b-warn` on the page or in the dialog, not only in a toast.
14. **Percent bar.** `.pctbar` with a `.pctfill` whose width is `pctUse.used` capped at 100%, red when
    `pctUse.over`. The text under it is `pctUse.barText`, exactly as sent.
15. **States.**
    - Loading: keep the filters and toolbar; show "Loading..." (muted) in the table body, or the existing skeleton
      rows.
    - Empty: the text given in each screen spec, muted, in the table body.
    - Error: `error.message` in a `.box.b-err` above the table, with a Retry button.
    - 403 on load: the existing `AccessDenied` component.

### 2.6 Status colours and labels (one map for all screens)

Codes come from the API. Labels marked "server" come from the API; the others are recommended labels.

| Where | Code | Tone | Label |
|---|---|---|---|
| Approval status | `PENDING` | warning | Pending |
| | `APPROVED` | success | Approved |
| | `SELF_APPROVED` | success | Self-approved |
| | `SYSTEM_APPROVED` (approved by the system on Billing day; `decidedBy.name` "System", no `id`) | success | System-approved (title: "Approved by the system (billing day)") |
| | `REJECTED` | danger | Rejected |
| | `CANCELLED` (a pending request retired by a newer one, or no longer applying; `supersededAt` set) | neutral | Cancelled |
| Approval flag | `overdue: true` | warning on a row; danger for the overdue count on a tab | Overdue |
| | `supersededAt` set (any status: a decided row keeps its decision) | neutral | Replaced |
| Attendance status | `PRESENT` | success | Present |
| | `ON_LEAVE_PAID` | info | Paid leave |
| | `ABSENT_EXCUSED` | neutral | Absent (excused) |
| | `ABSENT_UNEXCUSED` | danger | Absent |
| | `WEEK_OFF` | neutral | Week-off |
| Attendance flags | `checkOutPrefilled` | warning | Pre-filled |
| | `bulkEntry` | neutral | Bulk |
| | `credited` | neutral, with a lock icon | Credited |
| Credit status (step 1i: the money state) | `HELD` | neutral | Held (trial) |
| | `PENDING` | warning | Pending |
| | `RELEASED` | success | Released |
| | `FORFEITED` | danger | Forfeited |
| Release kind (`releaseKind`, only on `RELEASED`) | `AT_ONCE`, `MONTH_RELEASE`, `EXIT` | - (small muted text under the status) | At once, With the month, At exit |
| Credit type | `DAY`, `SALARY_DAY`, `OVERTIME`, `WEEK_OFF_WORK` | neutral | Day, Salary day, Overtime, Week-off work |
| | `CORRECTION` (since step 2a-2: the signed change an approved attendance correction made to one of the day's credits) | info | Correction |
| | `MONTH_END_ADJUSTMENT` (since step 2b: a Salary month's Fixed-mode month-end adjustment, either sign; a month line, not a day) | info | Month-end adjustment |
| | `FESTIVAL_WORK` (since step 2f: Festival Pay for working on a company festival, on top of the day's own credit) | neutral | Festival work |
| Credit flags | `trial` | neutral | Trial |
| | `belowMinimumWage` | warning | Below minimum wage |
| | payroll month differs from the work date's month | warning | Paid later |
| | `toRecover: true` (a `RELEASED` correction whose net is below zero: pay already released that is owed back; since step 2b also a `RELEASED` month-end adjustment below zero, but only when some of its month's Salary day pay was released before it: S5 detail item 3). **New in step 2a-2.** | danger | To recover (title: "Already released, owed back. It lowers what the worker can withdraw.") |
| Waiting reason (sweep) | all five | warning | see S6 |
| Sweep problem | - | danger | - |
| Month close state | `OPEN` (also a month with no close record), `EARNINGS_CLOSED`, `FULLY_CLOSED` | neutral, info, success | Open, Released (earnings closed), Fully closed |
| Pay Structure version | `DRAFT` | warning | DRAFT |
| | `ACTIVE`, in force or upcoming | success | ACTIVE since / from {date} |
| | `ACTIVE`, replaced (neither in force nor upcoming) | neutral | ACTIVE {date} (replaced) |
| Component | `draftChange: NEW` | warning | New in draft |
| | `draftChange: CHANGED` | warning | Changed in draft |
| | `builtIn: true` | info (hover title = the kind's `rule`) | Built-in |
| | `kind: BALANCE_OF_PAY_RATE` | neutral | takes the balance |
| | `active` true or false | success or neutral | Active or Inactive |
| | `insidePayRate` true or false | info or neutral | Inside (Included) or On top (Not included) |
| Paid by | `WORKER`, `COMPANY` | info, neutral | Worker, Company |
| Statutory category | `activeInLaw: false` | neutral | inactive in law |
| Statutory version, setting row, switch row | `CANCELLED` | neutral | Cancelled |
| Scheduled change | upcoming value or version | warning | "{value} from {date}" |
| Deduction type | `ACTIVE`, `INACTIVE` | success, neutral | Active, Inactive |
| | `needsApproval: true` | warning | Yes, by a different admin |
| Change notice status (step 2d) | `PENDING` (going out; a run that failed for a company stays `PENDING` and is tried again) | warning | In progress |
| | `DONE` (every affected company handled, even when none was emailed; also a reminder that a failed run left unfinished, closed once its change starts or is withdrawn) | success | Done |
| Change notice kind (step 2d) | `CHANGE`, `REMINDER`, `WITHDRAWN` | info, neutral, neutral | Change, Reminder, Withdrawn |
| Late government notice (step 2d: a change notice or a minimum wage rate) | `lateNotice: true` | warning | Late notice |
| Minimum wage rate (step 2d) | `ACTIVE`, `INACTIVE` | success, neutral | Active, Switched off |
| Pay terms period (step 2e: `periods[].status`, by today's IST date) | `IN_FORCE` | success | In force |
| | `SCHEDULED` (starts after today: a saved move or lock break) | warning | Scheduled |
| | `ENDED` | neutral | Ended |
| Pay terms change (step 2e: the change's `status`) | `SAVED`, `CANCELLED` | success, neutral | Saved, Cancelled |
| Pay terms change row (step 2e: a preview or save row's `outcome`) | `CHANGE`, `SKIP` | success, neutral | Changes, Skipped (then the row's `skipText`) |
| ECR/ESIC | `uanNumber` or `esicNumber` missing | warning | missing |
| Money | a negative amount | red text (`text-red-700`), no badge | - |
| | a "to recover" amount (`toRecover` of the pay slip and of the corrections list: the net of `RELEASED` corrections below zero, sent as a positive amount; on the pay slip since step 2b also of such month-end adjustments). **New in step 2a-2.** | red text (`text-red-700`), no minus sign, no badge | To recover |

---

## 3. Global UI rules

### 3.1 Calling the API

- Every path starts with `/api/v1`. Every answer is `{success, data, error}`.
- **Null fields are left out of the JSON.** Treat a missing key as `null`.
- **Paging:** query `page` (0-based), `size` (default 100, at most 500) and `sort` (`field,asc` or `field,desc`).
  A page is `{content, page, size, totalElements, totalPages, first, last}`.
  - The existing `usePagedList` hook defaults to `pageSize = 10` and converts its 1-based page to the API's 0-based
    page. Pass the page size you want.
  - A sort field that isn't allowed gives 400 `Cannot sort by 'x'. Allowed fields: ...`. Exception: a few lists
    check no sort fields yet: the daily report (S3a), a vacancy's applications (the S4 picker), leave applications,
    refill signals, the status histories and worker notes. Sort them only by `createdAt` (S3a also by `checkInAt`):
    another field, such as `workerName`, can give 500 `INTERNAL_ERROR`. S3a and the S4 picker have no default
    order, so send a `sort`.
- **Id filters that match nothing** give an empty page, never an error.
- **Money values are JSON numbers** (for example `"netAmount": 812.345678`), not strings.
- **Swagger caveats:** Swagger shows some answers without the `{success, data, error}` envelope (it is always
  there), shows a `pageable` object that is really the `page`, `size` and `sort` query parameters, and shows
  multipart form fields (check-in, check-out, face enrolment) as query parameters.

### 3.2 Money

**Format for display only.**

| Value | Shown as |
|---|---|
| Any amount | ₹, Indian grouping, 2 decimals: `₹1,23,456.79` |
| Hourly quotes and Try it amounts | 3 decimals: `₹62.475` (the setup mockup's rule for the `HOURLY` type, in the vacancy cost card and in Try it) |
| Credits and credit lines (stored with 6 decimals) | 2 decimals; put the exact value in a `title` tooltip **(recommendation)** |
| Missing (`null` or absent) | `—`, never `₹0.00` |
| A real `0` from the API | `₹0.00` |
| Negative | minus sign and red text: `−₹45.00` (the mockup uses the minus sign U+2212) |
| A signed change (a `CORRECTION` credit's amounts; a correction's `grossChange`, `netChange` and the other `...Change` fields; since step 2b a `MONTH_END_ADJUSTMENT` credit's amounts and its report rows, either sign) | a plus sign for an increase (`+₹100.00`); a decrease like any negative **(recommendation)** |
| Percentages and other numbers | as sent, no forced decimals: `12%`, `0.75%`, `8.33%`; settings use `displayValue` |

```js
const INR = (d) => new Intl.NumberFormat('en-IN', {
  style: 'currency', currency: 'INR', minimumFractionDigits: d, maximumFractionDigits: d,
});
// display only: never feed the result back into a calculation or a request
export function fmtMoney(value, decimals = 2) {
  if (value === null || value === undefined || value === '') return '—';
  const n = Number(value);
  const text = INR(decimals).format(Math.abs(n));
  return n < 0 ? `\u2212${text}` : text;
}
```

The existing `money(v, {precise})` in `engineMeta.js` also formats with `en-IN`; extend it rather than adding a
second helper.

**Never in the browser:**

- add rows into a total, or compute a difference, a per-company sum or a per-section sum;
- re-split, re-round or re-derive any amount (including the minimum-wage top-up, which is already inside the
  lines);
- compute a statutory "(max ₹…)" from a ceiling and a rate;
- compare pay with a minimum wage or a gross pay cap;
- "fix" report totals. Since step 2c the rows add up to the gross and the net is net before rounding plus the round
  off; the Pending / Released parts (and every figure of a month fully closed before step 2c) are rounded up to the
  paisa on their own, so they may differ from the net by a paisa, or by the round off before "Close fully". That is
  correct.

**When sending money,** send what the admin typed as a number. Don't round it. The server checks the decimals and
answers with an exact text (for example `{name} can have at most 4 decimals.`).

### 3.3 Dates and times (IST)

| API format | Example | Meaning |
|---|---|---|
| Date `yyyy-MM-dd` | `2026-12-05` | A calendar date. Never shift it by a time zone |
| Month `yyyy-MM` | `2026-12` | A calendar month |
| Timestamp, UTC ISO with `Z` | `2026-12-05T03:35:00Z` | An instant; `09:05` in India |

**Display (recommendation, matching the mockups and the server's payroll messages):**

- dates `dd-MMM-yyyy`, for example `01-Jan-2027`;
- times 24-hour `HH:mm`, for example `09:05`;
- date and time `dd-MMM-yyyy HH:mm`;
- months `December 2026`.

**Rules:**

- Always format in `Asia/Kolkata`. The current `fmtDate`, `fmtDateTime` and `fmtTime` in `engineMeta.js` use the
  browser's time zone: right in India, wrong anywhere else. Switch them to IST **(recommendation)**.
- **"Today" is today in IST** (the backend's rule). It decides, for example, the earliest Activate date, the
  earliest date of a scheduled change, and when a month can be closed.
- A date-time input holds IST wall time. Convert it to a UTC ISO timestamp before sending.
- Dates inside server messages are already formatted. Payroll messages use `01-Jan-2027`; attendance messages use
  `5 Dec 2026` and `09:05 on 5 Dec 2026`. Show them as sent.

```js
const TZ = 'Asia/Kolkata';
// en-US gives "Sep" like the server (en-GB prints "Sept" in current browsers)
const partsOf = (date, opts) => Object.fromEntries(
  new Intl.DateTimeFormat('en-US', { timeZone: TZ, ...opts }).formatToParts(date).map((p) => [p.type, p.value]));

// '2027-01-01' or '2026-12-05T03:35:00Z' -> '01-Jan-2027' / '05-Dec-2026'
export function fmtDate(value) {
  if (!value) return '—';
  const d = /^\d{4}-\d{2}-\d{2}$/.test(value) ? new Date(`${value}T00:00:00+05:30`) : new Date(value);
  const p = partsOf(d, { day: '2-digit', month: 'short', year: 'numeric' });
  return `${p.day}-${p.month}-${p.year}`;
}
// '2026-12-05T03:35:00Z' -> '09:05'
export function fmtTime(value) {
  if (!value) return '—';
  const p = partsOf(new Date(value), { hour: '2-digit', minute: '2-digit', hourCycle: 'h23' });
  return `${p.hour}:${p.minute}`;
}
export const fmtDateTime = (value) => (value ? `${fmtDate(value)} ${fmtTime(value)}` : '—');
// '2026-12' -> 'December 2026'
export function fmtMonth(ym) {
  const [y, m] = ym.split('-').map(Number);
  return new Intl.DateTimeFormat('en-US', { month: 'long', year: 'numeric', timeZone: 'UTC' })
    .format(new Date(Date.UTC(y, m - 1, 1)));
}
// today in IST as 'yyyy-MM-dd'
export function todayIST() {
  const p = partsOf(new Date(), { year: 'numeric', month: '2-digit', day: '2-digit' });
  return `${p.year}-${p.month}-${p.day}`;
}
// <input type="datetime-local"> value (IST wall time) -> UTC ISO for the API
export const istInputToIso = (local) => new Date(`${local}:00+05:30`).toISOString();
// UTC ISO from the API -> <input type="datetime-local"> value in IST
export function isoToIstInput(iso) {
  const p = partsOf(new Date(iso), { year: 'numeric', month: '2-digit', day: '2-digit',
    hour: '2-digit', minute: '2-digit', hourCycle: 'h23' });
  return `${p.year}-${p.month}-${p.day}T${p.hour}:${p.minute}`;
}
```

### 3.4 Server texts are the UI copy

Show these exactly as sent. Never rebuild them from other fields, shorten them or translate them.

- **Labels:** `label`, `groupLabel`, `methodLabel`, the form rules' `label` texts, `choices[].label`,
  `displayValue`, `unitLabel`, `quotedFor`.
- **Sentences:** `formulaText`, `limitsText`, `rowNote`, `ruleShort`, `rule`, `barText`, `rowsText`,
  `statutoryHeading`, `statutoryText[].text`, `fixedValuesNote`, `usedFor`, `minimumWage.message`, `how`, `note`,
  `notes[].text`, `assumptions[]`, `text` (setting preview), `changes[]` (statutory preview). Since step 2d: the
  minimum wage preview's `changes[]`, and in the `impact` block `scope`, `notes[]`, `statutoryMoney.notEstimated[]`,
  `minimumWageMoney.notes[]` and `alreadyCredited.text`; a change notice's `title` and `lastSummary` (P8). Since
  step 2e: a pay terms change row's `skipText`, `money.notes[]`, and the `notes[]` of its previews and saves (P6).
- **Messages:** `message`, `warnings[]`, `blocks[]`, `problems[].message`, `items[].text`, `error.message`,
  `fieldErrors[].message`, `failures[].reason`, the sweep's `problems[].message`.

The frontend writes only: page titles, column headers, button names, empty-state texts, and the few toasts where
the API sends no `message` (each one is named in section 5).

### 3.5 Errors

`error` is `{code, message, fieldErrors[{field, message}], timestamp, traceId}`.

| HTTP | `code` | When | What to show |
|---|---|---|---|
| 400 | `VALIDATION_ERROR` | Bean Validation (`message` "Request validation failed" plus `fieldErrors`); `Missing parameter '{name}'`; `Invalid value for parameter '{name}'`; the service's own 400 texts | Field errors under their inputs; otherwise `message` |
| 400 | `MALFORMED_REQUEST` | "Request body is missing or malformed": unreadable JSON, an unknown enum code in the body, or a plain `boolean` or `integer` field left out of the body (Swagger may not list it as required; for example the cost preview's `lunchPaid`) | A frontend bug: fix the request |
| 401 | `UNAUTHENTICATED` | Missing or expired token | The existing refresh and login flow |
| 403 | `ACCESS_DENIED` | No permission | Always "You do not have permission to perform this action". The service's own reason never reaches the browser, so explain Super-Admin-only choices in the UI yourself |
| 404 | `RESOURCE_NOT_FOUND` | A record doesn't exist (the text names it) | `message`. Some 404s are a normal state (pay terms): see section 5. The month close read answers 200 since step 1i (S7) |
| 404 | `NOT_FOUND` | "No such endpoint" | A wrong path or method: a frontend bug. Azure dev has every endpoint of this guide: most since the deploy of 24 Dec 2026, the two of step 1i (S7) and the four of step 2a-2 since 25 Dec 2026, and the one of step 2a-3 (S5c) since 26 Dec 2026. The three of step 2d (P8) are on Azure dev since 27 Dec 2026, revision 0000087. The six of step 2e (P6) are on Azure dev since 27 Dec 2026, revision 0000089 |
| 409 | `CONFLICT` | A revision clash, a duplicate, a change made at the same time; since step 2a-2, a correction whose amounts changed after the preview its `fingerprint` came from; since step 2e, a pay terms change whose vacancy's pay terms changed while it was saving (`… Preview again.`) | `message`, then reload (3.7). For a correction: show `message` and preview again (S1, S2). For a pay terms change: show `message`, reload the pay terms and preview again (P6) |
| 422 | `BUSINESS_RULE_VIOLATION` | A business rule refused the request | `message` plus the field errors |
| 422 | `DAY_CREDITED`, `CHECK_IN_CLOSED`, `CHECK_OUT_CLOSED` | Attendance locks and windows | `message` as sent |
| 500 | `PAYROLL_RATE_NOT_CONFIGURED` | A Payroll Setting has no value for a date the request needs | `message`: a configuration gap that a Super Admin must fix in Payroll Settings |
| 500 | `INTERNAL_ERROR` | "An unexpected error occurred" | Show it with the `traceId` (small, muted) for support. Since step 1i a month close in the wrong state is a 200 or a 422 (S7), never a 500 |

**One problem or many.** With one problem, `message` is the problem itself. With several, `message` is a count
sentence and `fieldErrors` holds one entry per problem:

- Pay Structures, Statutory, Payroll Settings, Deduction Types: `The change has N problems. Fix them and try again.`
- Try it: `The Try it inputs have N problems. Fix them and try again.`
- Vacancy save: `The vacancy's pay has N problems. Fix them and try again.`
- Publish: `The vacancy can't be published yet: N problems. Fix them and try again.`
- Pay terms changes (step 2e, P6): `The change has N problems. Fix them and try again.` (a save's reason and date),
  `The lock break has N problems. Fix them and try again.` (the values) and `The change can't be saved: N problems.
  Fix them and try again.` (the blocks of a one-vacancy save). One exception: a TYPE move that has nothing to move
  always answers `Nothing to move: …` as the `message`, with one `fieldErrors` line per skip reason and no `field`,
  even when there is only one line.

```json
{
  "success": false,
  "error": {
    "code": "BUSINESS_RULE_VIOLATION",
    "message": "The vacancy's pay has 2 problems. Fix them and try again.",
    "fieldErrors": [
      { "field": "shiftEndTime", "message": "The shift has no paid hours: check the shift times and the unpaid lunch." },
      { "message": "No minimum wage rate is configured for this state and skill category on 23-Dec-2026. Configure one first." }
    ],
    "timestamp": "2026-12-23T10:15:00Z",
    "traceId": "4f1c0d2e9a7b"
  }
}
```

**Where each text goes:**

- `field` is the request property path, for example `name`, `value`, `reason`, `effectiveFrom`,
  `baseComponentIds`, `rows[2].ratePercent`, `payValues[0].value`, `switches[0].enabled`. Show the message under
  that input.
- An entry without `field` (or with one you don't render) goes in the `.box.b-err` list above the dialog buttons.
  `field` is left out of the JSON when it is null, as in the example.
- With several problems, use the count sentence as the heading of that list.
- Show every text exactly as sent.

```js
// Split server field errors into "under an input" and "list above the buttons".
export function splitFieldErrors(error, renderedFields) {
  const byField = {};
  const general = [];
  for (const fe of error?.fieldErrors ?? []) {
    if (fe.field && renderedFields.includes(fe.field) && !(fe.field in byField)) byField[fe.field] = fe.message;
    else general.push(fe.message);
  }
  return { byField, general };
}
```

**Fix `apiError` first.** `apiError` in `src/api/javaApi.js` turns `fieldErrors` into an object keyed by `field`.
Entries without a field all land on the key `undefined`, and only the last one survives. Keep the raw list as well
(for example `fieldErrorList: body.fieldErrors || []`) and use it on these screens.

### 3.6 Permissions and the Super Admin

- Load the admin's codes from `GET /api/v1/admin/account/my-permissions`. A Super Admin gets `["*"]`.
- The frontend's `hasPermission(module, action)` returns `true` for every code when the list holds `"*"`.
- **Super-Admin-only endpoints check the Super Admin role itself.** An admin whose roles hold every permission code
  is still refused (403).
- So gate Super-Admin-only actions with the `superAdmin` flag of the logged-in admin (from the login and profile
  answer; `useEntityNames()` already returns it as `isSuperAdmin`), never with `hasPermission`.
- Hide what the admin can't use. If you show a disabled control instead, give it a title, for example "Only a
  Super Admin can change this." Still handle a 403: roles can change while a page is open.
- **New codes:** `payroll.setup_view` and `payroll.deduction_type_manage` are given to **no role** by the
  migrations. A Super Admin grants them to roles in the Roles screens. Until then, only a Super Admin sees the
  Payroll Setup screens.

| Screen | Read | Write |
|---|---|---|
| Pay Structures (incl. Try it) | `payroll.setup_view` | Super Admin |
| Statutory Components, Payroll Settings | `payroll.setup_view` | Super Admin (previews too) |
| Designation statutory switches | `payroll.setup_view` | Super Admin |
| Designation gross pay cap | `designation.view` | Super Admin |
| Deduction Types | `payroll.deduction_type_manage`, `deduction.view` or `deduction.create` | `payroll.deduction_type_manage`; "needs no approval" also needs a Super Admin |
| Pay options, cost previews, pay terms, type rules | `vacancy.view` | vacancy `vacancy.create`, `vacancy.edit`, `vacancy.publish` |
| Pay terms changes (P6, step 2e: Move, Break a lock, their previews, a saved change and its cancel) | a saved change (`GET …/vacancies/pay-terms/changes/{changeId}`): Super Admin | Super Admin (the previews too) |
| Approvals queue and summary, day history, attendance reports, one attendance row | `attendance.view` | approve, reject, bulk approve, and the checker's correction preview: `attendance.approve`; manual entry, bulk, units, and the correction preview and submit (step 2a-2): `attendance.manual_entry`; flag a forgotten check-out: `attendance.mark_forgotten_checkout`; admin face check-in and check-out: `attendance.record` |
| Company attendance settings | `attendance.view` | Super Admin |
| Payroll credits and the corrections list (S5b) | `payroll.view_credits` | none (read-only) |
| Change notices (P8, step 2d) | the list: `payroll.setup_view`; a notice's detail (it shows the owners' emails): `payroll.setup_view` and `company.view` | none (read-only) |
| Minimum wage rates (P8, step 2d; a masterdata screen) | `minimum_wage.view` | create and the preview: `minimum_wage.create`, and a late notice also a Super Admin; switch off: `minimum_wage.toggle_status` |
| Retry now (the sweep) | - | `payroll.run_sweep` |
| Month close | `payroll.close_month` (the overview and the read too) | `payroll.close_month` (release, Release all, close fully, challan) |
| Payroll reports | `payroll.view_reports` | - |

### 3.7 Revisions and 409 conflicts (Pay Structure drafts)

- Each Pay Structure has a `revision` number. Every draft write sends `expectedRevision`; `DELETE` calls send it as
  the query parameter `?expectedRevision=`.
- Take the latest revision from: `GET /pay-structures` (`revision`), `GET /pay-structures/form-rules`
  (`revision`), the last draft answer (`draft.revision`), or the activation check (`revision`).
- 409 texts and what to do:
  - `Someone else changed this draft just now. Reload it and try again.` Reload `GET /pay-structures` and the open
    version, then show the message. Keep what the admin typed in an open dialog so they can try again
    **(recommendation)**.
  - `This Pay Structure already has a draft. Open it, or discard it first.` (Start a draft.) Reload.
- Other 409s anywhere: `This record was changed by someone else just now - please refresh and try again` and
  `This conflicts with an existing record (e.g. a duplicate email, username, or name)`. Show them and reload.

### 3.8 Live checks: debounce and drop late answers

| Call | When to call | How |
|---|---|---|
| `POST .../pay-structures/{id}/draft/components/validate` | While the admin edits the component dialog | Debounce (300-500 ms). Send a `requestId` (for example a counter) and ignore any answer whose `requestId` isn't the latest. Rule problems come back in `problems[]`, never as a 422 |
| `POST /api/v1/admin/payroll/cost-preview` | When a pay field of the vacancy form changes | Debounce and abort the previous request (`AbortController`). Call only when type, company, address, designation, pay rate and shift times are set |
| `POST /api/v1/admin/payroll/settings/preview` | "Preview impact" in the Schedule dialog, or after the value or date changes | Debounce or on click |
| `POST .../statutory-categories/{id}/versions/preview` | "Preview impact" in the Change dialog | On click (or debounce) |
| `POST /api/v1/admin/masterdata/minimum-wage-rates/preview` (step 2d) | "Preview impact" in the minimum wage form (P8), or after the rate, the date or the late-notice option changes | On click, or debounce and abort the previous request (`AbortController`). Each call counts vacancies and quotes up to 200 of them, so don't call it on every keystroke |
| `POST /api/v1/admin/payroll/vacancies/pay-terms/move/preview` and `POST /api/v1/admin/payroll/vacancies/{vacancyId}/pay-terms/break-lock/preview` (step 2e) | "Preview impact" in the Move and Break a lock dialogs (P6) | On click. Each call plans every vacancy it reaches (a TYPE move: every running vacancy of the type) and quotes the new terms of each, so never call it on every keystroke. Keep only the latest answer, and clear it when the form changes |
| `POST .../pay-structures/{id}/draft/activation-check` | When the Activate dialog opens, and on every date change | Debounce the date input |
| `POST .../pay-structures/versions/{versionId}/try` | The "Try it" button, or after inputs change | On click or debounce |
| `POST /api/v1/admin/attendance/assignments/{assignmentId}/days/{date}/corrections/preview` | The "Preview" button of the "Correct this day" dialog (S2), or after a field changes | On click, or debounce and abort the previous request (`AbortController`). Keep only the latest answer: its `fingerprint` is the one to submit |

The existing `useDebounce(value, 500)` hook in `src/common/hooks` fits.

### 3.9 After a write

- Re-fetch what the write changed (the list, and the summary counts).
- Show `message` in a toast and `warnings[]` in a `.box.b-warn`.
- **Attendance:** a day is credited in the background a moment after it becomes final. The answer to the request
  that made it final still says `credited: false`. Re-fetch after a short wait before you show the lock
  (2-3 seconds, **recommendation**).
- **Corrections (step 2a-2):** an approved correction posts its `CORRECTION` credits in the same call (the answer's
  `correction.posted`). Credit types the day newly needs (the preview's `newCreditTypes`, for example `OVERTIME`)
  come from normal crediting after the approval, in the background like a day that becomes final: re-fetch the
  credits after a short wait.
- **Change notices (step 2d):** saving or cancelling a statutory, Payroll Settings or minimum wage change answers
  before any email goes out. The notice is written in the background a moment later, and the Change notices list
  (P8) shows it then. Its `status` stays `PENDING` while it is going out. While the server's change-notice switch
  is off, no notice is written at all (P8).
- **Pay terms changes (step 2e):** a save answers `notes[]` (show them as sent, with no `message` to toast) and its
  change notice is written in the background, as in step 2d. Reload the pay terms: the new period comes back
  `SCHEDULED`, with the change's `changeId`. A cancel answers the change, with no `message`: its toast is frontend
  text (P6).

---

## 4. Labels and codes

### 4.1 Mockup labels and API codes

The setup mockup v3.5 uses the API codes for most concepts and still stores labels for a few. The API sends codes
plus server labels. Send codes; show the server's labels.

| Concept | Mockup | API code | Label to show |
|---|---|---|---|
| Vacancy type | `SALARY`, `DAILY`, `HOURLY`, `PIECE_RATE` | `SALARY`, `DAILY`, `HOURLY`, `PIECE_RATE` | Pay Structure `label` where you have it; otherwise `VACANCY_TYPE_LABELS` in `engineMeta.js` |
| Section | `breakup`, `benefits`, `extra` | `PAY_RATE_BREAKUP`, `BENEFITS`, `EXTRA_PAY` | `Section.title`; form rules `title`, `shortTitle`, `addLabel`, `description`, `valueLabel`, `namePlaceholder` |
| Component kind | 'Basic Pay', 'Balance of Pay Rate', 'Allowance', 'Statutory Bonus', 'Earned Leave', 'Other Benefit', 'Overtime Pay', 'Night Allowance', 'Week-off Work Pay', 'Festival Pay', 'Cancellation Compensation', 'Other Extra Pay' | `BASIC_PAY`, `BALANCE_OF_PAY_RATE`, `ALLOWANCE`, `STATUTORY_BONUS`, `EARNED_LEAVE`, `OTHER_BENEFIT`, `OVERTIME_PAY`, `NIGHT_ALLOWANCE`, `WEEK_OFF_WORK_PAY`, `FESTIVAL_PAY`, `CANCELLATION_COMPENSATION`, `OTHER_EXTRA_PAY` | Form rules `kinds[].label` |
| Method | '% of Pay Rate', '% of Other Components', 'Flat Amount', 'Days of Pay', 'Multiple of Rate' | `PCT_OF_PAY_RATE`, `PCT_OF_COMPONENTS`, `FLAT_AMOUNT`, `DAYS_OF_PAY`, `MULTIPLE_OF_RATE` | Form rules `methods[].label`; `Component.methodLabel` |
| Event ("paid when") | same keys | `EVERY_SHIFT`, `NIGHT_SHIFT`, `WEEK_OFF_WORKED`, `FESTIVAL_WORKED`, `OVERTIME_HOURS`, `LATE_CANCELLATION` | Form rules `events[].label`; `Component.event.label` |
| Paid by | 'Worker', 'Company' | `WORKER`, `COMPANY` | Worker, Company |
| Active or inactive | 'Active', 'Inactive' | `active` true or false (components, statutory rows); `status` `ACTIVE` or `INACTIVE` (deduction types) | Active, Inactive |
| Statutory rounding | `UP`, `NEAREST`, `NONE` | `UP`, `NEAREST`, `NONE` | Up, Nearest, None |
| Eligibility | `EVERYONE`, `WAGE_LIMIT` | `eligibilityRule` `EVERYONE` or `WAGE_LIMIT` (with `wageLimit`) | "Everyone", or "Wages up to ₹{wageLimit} a month" |
| Eligibility period | `MONTH`, `HALF_YEAR` | `eligibilityPeriod` `MONTH` or `HALF_YEAR` | "Month", or "Half-year (Apr-Sep, Oct-Mar)" |
| Setting choice | codes with labels (`{value, label}`) | `choices[].value`, e.g. `WITH_EACH_CREDIT`, `INTO_FUND`, `WARN`, `BLOCK`, `ON`, `OFF` | `choices[].label` |
| Week-off days | `MONDAY` to `SUNDAY` checkboxes | `weekOffDays`: `MONDAY` to `SUNDAY` | Mon to Sun |
| Payout frequency | `MONTHLY`, `DAILY` (a read-only line) | `DAILY`, `MONTHLY` (`WEEKLY` is gone) | Daily, Monthly |

### 4.2 Payroll Settings: the 27 keys

**Never hard-code this list.** Build the table from `GET /api/v1/admin/payroll/settings`: `key`, `group`,
`groupLabel`, `label`, `type`, `unit`, `limits`, `choices`, `usedFor`, `changesOnlyFromFirstOfMonth`, `current` and
`upcoming`. The setup mockup v3.5 uses the same keys, labels, groups, units and limits. The table is in the server's
order. Limits are inclusive unless noted; "whole" means a whole number.

| # | API `key` | `label` | Group | `type` and limits | Note |
|---|---|---|---|---|---|
| 1 | `MONTH_DAYS` | Month days | Month & time | `MONTH_DAYS`: `{mode: "CALENDAR"}` or `{mode: "FIXED", days: 20-31}` | Changes only from the 1st of a month. The Salary day credits always use calendar days; since step 2b (V86) Fixed moves each unpaid absence's cut to salary ÷ N through a month-end adjustment (P4, S5) |
| 2 | `NORMAL_WORKING_DAY_HOURS` | Normal working-day hours | Month & time | `NUMBER`, hours, 1-24 | |
| 3 | `NIGHT_SHIFT_WINDOW` | Night shift window | Month & time | `TIME_WINDOW`: `{start, end}` as `HH:mm`, may cross midnight | Two time inputs, not text |
| 4 | `STATUTORY_MIN_BONUS_PERCENT` | Bonus legal minimum | Legal limits | `NUMBER`, %, 0-100 | |
| 5 | `BONUS_BASE_CEILING` | Bonus base ceiling | Legal limits | `NUMBER`, ₹, above 0 | |
| 6 | `STATUTORY_MIN_OVERTIME_MULTIPLIER` | Overtime legal minimum multiplier | Legal limits | `NUMBER`, ×, 1-10 | |
| 7 | `STATUTORY_MIN_EL_DAYS_SALARY` | EL floor (Salary) | Legal limits | `NUMBER`, days / month, 0-31 | |
| 8 | `SALARY_MIN_WAGE_CHECK_DAYS` | Salary minimum-wage check: days | Legal limits | `NUMBER`, days, whole 20-31 | |
| 9 | `MAX_TOTAL_DEDUCTION_PERCENT` | Maximum total deductions | Deductions | `NUMBER`, % of gross, 0-100 | |
| 10 | `MIN_WAGE_WALL` | Minimum-wage wall | Deductions | `CHOICE`: `ON`, `OFF` | Send the code (`ON` or `OFF`) |
| 11 | `PIECE_RATE_MIN_WAGE_TOP_UP` | Minimum-wage top-up for Piece Rate | Piece rate | `CHOICE`: `ON`, `OFF` | |
| 12 | `CANCELLATION_WINDOWS` | Cancellation Compensation windows | Cancellation | `CANCELLATION_WINDOWS`: `[{withinHours, percent}]` | The first window has no `withinHours` (send `null`). The charge itself is Phase 2 |
| 13 | `CANCELLATION_PIECE_RATE_DAY_WAGE` | Piece Rate one-day wage (for cancellation) | Cancellation | `NUMBER`, ₹, 0 or more | |
| 14 | `BONUS_EL_PAYOUT_OTHER` | Bonus & EL payout: Daily / Hourly / Piece | Funds | `CHOICE`: `WITH_EACH_CREDIT`, `INTO_FUND` | |
| 15 | `BONUS_EL_PAYOUT_SALARY` | Bonus & EL payout: Salary | Funds | `CHOICE`: `WITH_EACH_CREDIT`, `INTO_FUND` | |
| 16 | `GROSS_PAY_CAP_ENFORCEMENT` | Gross pay cap enforcement | Alerts | `CHOICE`: `WARN`, `BLOCK` | |
| 17 | `GRACE_PERIOD_DEFAULT_MINUTES` | Grace period: default | Attendance & vacancy | `NUMBER`, minutes, whole 0-240 | Three separate rows, each with Schedule. Minimum ≤ default ≤ maximum on every date |
| 18 | `GRACE_PERIOD_MIN_MINUTES` | Grace period: minimum | Attendance & vacancy | `NUMBER`, minutes, whole 0-240 | |
| 19 | `GRACE_PERIOD_MAX_MINUTES` | Grace period: maximum | Attendance & vacancy | `NUMBER`, minutes, whole 0-240 | |
| 20 | `EARLIEST_CHECK_IN_HOURS` | Earliest check-in | Attendance & vacancy | `NUMBER`, hours, whole 0-12 | Sets each shift's check-in window |
| 21 | `FORGOTTEN_CHECKOUT_CUTOFF_HOURS` | Forgotten check-out cut-off | Attendance & vacancy | `NUMBER`, hours, whole 1-12 | Sets the check-out closing time and the vacancy overtime block |
| 22 | `AUTO_EXIT_ABSENCE_DAYS` | Auto-exit absence days | Attendance & vacancy | `NUMBER`, days, whole 1-31 | |
| 23 | `AUTO_REFILL_MIN_DAYS_REMAINING` | Auto-refill minimum days remaining | Attendance & vacancy | `NUMBER`, days, whole 1-365 | |
| 24 | `TRIAL_MAX_DAYS_SALARY` | Trial max days (Salary) | Attendance & vacancy | `NUMBER`, days, whole 1-31 | |
| 25 | `TRIAL_MAX_HOURS_OTHER` | Trial max hours (others) | Attendance & vacancy | `NUMBER`, hours, 1-24 (need not be whole) | |
| 26 | `GST_PERCENT` | GST | Billing | `NUMBER`, %, 0-100 | |
| 27 | `BILLING_DAY` | Billing day | Billing | `NUMBER`, of the month, whole 2-7 (step 1i; it was 2-28) | New in step 1h-4. Seeded 5, shown "5 of the month". `usedFor`: "On this day of each month (at 01:00) the system approves the attendance requests still pending from earlier months and releases last month's Salary pay if nobody did. A month can be fully closed from its billing day." (S1, S7). Any future date, not only the 1st |

### 4.3 Operations codes (labels are recommendations)

| Enum | Codes and recommended labels |
|---|---|
| Approval subject (8, in this order) | `MANUAL_ENTRY` Manual entry, `FORGOTTEN_CHECKOUT` Forgotten check-out, `LATE_ARRIVAL` Late arrival, `NORMAL_DAY` Normal day, `OVERTIME` Overtime, `WEEK_OFF_WORK` Week-off work, `UNITS` Units, `CORRECTION` Correction (a correction of a day already credited to payroll; new in step 2a-2) |
| Approval status | `PENDING`, `APPROVED`, `SELF_APPROVED`, `SYSTEM_APPROVED`, `REJECTED`, `CANCELLED` (2.6) |
| Attendance status | `PRESENT`, `ON_LEAVE_PAID`, `ABSENT_EXCUSED`, `ABSENT_UNEXCUSED`, `WEEK_OFF` (2.6) |
| Entry method | `ONLINE_PUNCH` Punch, `MANUAL` Manual, `SYSTEM_DERIVED` System |
| Credit type | `DAY` Day, `SALARY_DAY` Salary day, `OVERTIME` Overtime, `WEEK_OFF_WORK` Week-off work, `CORRECTION` Correction (made by an approved attendance correction since step 2a-2), `MONTH_END_ADJUSTMENT` Month-end adjustment (Month days Fixed only, since step 2b), `FESTIVAL_WORK` Festival work (since step 2f) (2.6) |
| Credit status | `HELD` Held (trial), `PENDING` Pending, `RELEASED` Released, `FORFEITED` Forfeited (2.6; step 1i) |
| Release kind | `AT_ONCE` At once, `MONTH_RELEASE` With the month, `EXIT` At exit (only on a `RELEASED` credit) |
| Vacancy type on a credit | `SALARY`, `DAILY`, `HOURLY`, `PIECE_RATE` (`vacancyType`: only Salary pay waits as Pending) |
| Waiting reason (sweep) | `ATTENDANCE_MISSING`, `APPROVAL_PENDING`, `CHECKOUT_MISSING`, `UNITS_PENDING`, `FIRST_DAY_PENDING` (S6) |
| Month close state | `OPEN` Open, `EARNINGS_CLOSED` Released (earnings closed), `FULLY_CLOSED` Fully closed |
| Approval mode (company attendance settings) | `AUTO`, `MANUAL` |
| Earning line kind (credit detail `earnings[].lineKind`; since step 2b also the pay slip's and salary sheet's `earnings[].lineKind`) | `COMPONENT` Component (every line of an original credit, and every component row of a report), `ARREARS` Arrears (a `CORRECTION` credit's lines: signed changes; credit detail only), `MONTH_END_ADJUSTMENT` Month-end adjustment (the one line of a `MONTH_END_ADJUSTMENT` credit, and its report rows: no component; new in step 2b) |
| Statutory line kind (credit detail `statutory[].lineKind`; new in step 2a-2) | `CALCULATED` Calculated (every line of an original credit), `CORRECTION` Correction (a correction's change on that row, either sign), `ARREARS` Arrears (a late notice's rate change on that row, base 0; new in step 2a-3) |
| Correction source (credit detail `correction.source`, corrections list `source`; new in step 2a-3) | `ATTENDANCE` Attendance (an approved correction request), `LATE_NOTICE` Late notice (arrears posted by payroll) |
| Late-notice status (S5c; new in step 2a-3) | `NOT_STARTED` Not started, `PENDING` In progress, `DONE` Done, `NOT_AUTOMATIC` Settle by hand |
| Month-end adjustment trigger (credit detail `monthEndAdjustment.trigger`; new in step 2b) | `WALK` Payroll walk at the month's end, `CHECK` Payroll walk, check before settling, `CORRECTION` Attendance correction approved, `EL_DRAW` Earned Leave drawn for a past day, `DAY_CREDITED` A day of the month credited late. Left out when the saved name is one the backend doesn't know: show nothing |
| Change source (change notice `sourceKind`, also a list filter; new in step 2d) | `STATUTORY_VERSION` Statutory, `PAYROLL_SETTING` Payroll setting, `MINIMUM_WAGE_RATE` Minimum wage (P8); since step 2e also `VACANCY_PAY_CHANGE` Vacancy pay terms (P6, P8c); since step 2f also `FESTIVAL` Festival (P9, P8c) |
| Notice kind (change notice `noticeKind`, also a list filter; new in step 2d) | `CHANGE` Change (sent when the change was saved), `REMINDER` Reminder (sent a few days before it starts), `WITHDRAWN` Withdrawn (the change was cancelled before its date) (P8) |
| Change notice status (change notice `status`; new in step 2d) | `PENDING` In progress, `DONE` Done (2.6, P8) |
| Pay terms period status (`periods[].status`; new in step 2e) | `IN_FORCE` In force, `SCHEDULED` Scheduled, `ENDED` Ended (2.6, P6) |
| Pay terms change kind (a period's `changeKind`; a change's `kind`; new in step 2e) | `PUBLISH` Published (a period only), `MOVE` Moved, `LOCK_BREAK` Lock break (P6) |
| Pay terms change scope (`scope`; new in step 2e) | `VACANCY` This vacancy, `TYPE` Every running vacancy of the type (a lock break is always `VACANCY`) |
| Pay terms change status (a change's `status`; new in step 2e) | `SAVED` Saved, `CANCELLED` Cancelled (2.6, P6) |
| Pay terms change row (`outcome`; new in step 2e) | `CHANGE` Changes, `SKIP` Skipped (2.6, P6) |
| Skip reason (a row's `skipReason`, `skippedByReason[].reason` and a saved change's `details.skipped[].reason`; new in step 2e; the API lists them in this order) | `NOT_RUNNING` Not running, `NO_PAY_TERMS` No pay terms, `ALREADY_ON_VERSION` Already on the version, `OTHER_STRUCTURE` Another Pay Structure, `DATE_NOT_AFTER_CURRENT` Terms start on or after the date, `CHANGE_ALREADY_SCHEDULED` Change already saved, `BLOCKED` Blocked by a check, `QUOTE_REFUSED` Can't be quoted, `CHANGED_WHILE_SAVING` Changed while saving. Always show the row's `skipText` (P6) |
| Value change reason (`valueChanges[].reason`; new in step 2e) | `NEW_DEFAULT` New default, `OUT_OF_LIMITS` Outside the new limits: new default, `UNIT_CHANGED` Unit changed: new default, `NOW_FIXED` Now fixed, `FIXED_VALUE_CHANGED` Fixed value changed, `NEW_COMPONENT` New component, `DROPPED` Dropped, `BROKEN` Lock break (P6) |
| Anomaly type (section 7) | `MISSING_UAN` Missing UAN, `MISSING_ESIC` Missing ESIC number, `MISSING_DOB` Missing date of birth, `NEGATIVE_NET` Negative net, `DEDUCTION_CAPPED` Deduction capped, `CORRECTION_LIMITED` Correction cut by the ceiling, `DEDUCTION_OVER_WALL` Deductions over the wall, `MONTH_NET_NEGATIVE` Month net below zero, `RELEASE_SHORTFALL` Release shortfall, `ARREARS_NOT_AUTOMATIC` Arrears to settle by hand, `FESTIVAL_OUTSIDE_LIMITS` Festival Pay outside the limits (`MONTH_NET_NEGATIVE` to `ARREARS_NOT_AUTOMATIC` are new since step 2a, the last but one in step 2a-3; the last one in step 2f) |
| Festival scope (`scope`; new in step 2f) | `ALL` All vacancies, `SITE` Vacancies at chosen addresses, `VACANCY` Chosen vacancies (P9) |
| Festival status (`status`; new in step 2f) | `ACTIVE` Active, `DELETED` Deleted (P9) |
| Festival history action (`history[].action`; new in step 2f) | `ADDED` Added, `CHANGED` Changed, `DELETED` Deleted (P9) |

`engineMeta.js` still has old lists: approval statuses `NOT_REQUIRED` and `PENDING_APPROVAL`, attendance statuses
without `WEEK_OFF`, credit types `TRIAL` and `FESTIVAL` (a 400 now), and anomaly types without `MISSING_DOB`. Replace
them with the lists above, which since step 2a-2 also hold the `CORRECTION` subject and credit type and the four new
anomaly types, since step 2a-3 the `ARREARS` statutory line kind, the correction source, the late-notice status
and `ARREARS_NOT_AUTOMATIC`, since step 2b the `MONTH_END_ADJUSTMENT` credit type and line kind and the
month-end adjustment trigger, since step 2d the change notice's source, kind and status, and since step 2e the
source `VACANCY_PAY_CHANGE` and the pay terms change codes (period status, change kind, scope and status, row
outcome, skip reason and value change reason).

---

## 5. Screen by screen

### 5.0 Route map

Page and component names are suggestions **(recommendation)**. If
[`docs/frontend-atw-admin-changes.md`](frontend-atw-admin-changes.md) names them differently, follow that file.

| Mockup id | Screen | Route | Page component |
|---|---|---|---|
| `ps` | P1 Pay Structures | `/admin/payroll-setup/pay-structures` (new) | `payrollSetupV1/PayStructures.jsx` (new) |
| `stat` | P2 Statutory Components | `/admin/payroll-setup/statutory` (new) | `payrollSetupV1/StatutoryComponents.jsx` (new) |
| `ded` | P3 Deduction Types | `/admin/payroll-setup/deduction-types` (new) | `payrollSetupV1/DeductionTypes.jsx` (new) |
| `set` | P4 Payroll Settings | `/admin/payroll-setup/settings` (new) | `payrollSetupV1/PayrollSettings.jsx` (new) |
| `vac` | P5 Vacancy form: pay part, with S10 | `/admin/vacancies/add`, `/admin/vacancies/edit/[id]` (existing) | `vacancyV1/VacancyFormPage.jsx` and `components/vacancyV1/VacancyForm.jsx` (existing) |
| `terms` | P6 Vacancy pay terms | `/admin/vacancies/[vacancyId]/pay-terms` (new, next to `workers`), opened from the vacancy view | `vacancyV1/VacancyPayTerms.jsx` (new) |
| `terms` | P6 "Move to a newer version…" and "Break a lock…" dialogs, and the change view with its cancel (step 2e; `?shot=terms-move-preview`, `?shot=terms-change`) | dialogs from P6, Super Admin only **(recommendation)** | `components/vacancyV1/MovePayTermsDialog.jsx`, `components/vacancyV1/BreakLockDialog.jsx` and `components/vacancyV1/PayChangeDialog.jsx` (new), with the shared `ImpactBox.jsx` of P8 **(recommendation)** |
| `slip` | P7 Payslip | `/admin/payroll/reports`, tab "Pay slip" (existing) | `payrollV1/PayrollReports.jsx` (existing) |
| no mockup yet | P8 Change notices (step 2d) | `/admin/payroll-setup/change-notices` (new) **(recommendation)** | `payrollSetupV1/ChangeNotices.jsx` (new) |
| no mockup yet | P8 Minimum wage form and list: late notice, preview, status rules (step 2d) | the existing masterdata minimum wage rates page (its route isn't in these docs) | the existing page, plus a shared `components/payrollSetupV1/ImpactBox.jsx` (new) for the impact box of P2, P4 and P8 **(recommendation)** |
| no mockup yet | P9 Festivals (step 2f) | `/admin/payroll/festivals` (new) **(recommendation)** | `payrollV1/Festivals.jsx` (new), with `components/payrollV1/FestivalDialog.jsx` (new) **(recommendation)** |
| `aq` | S1 Approvals queue | `/admin/attendance/approvals` (new) | `attendanceV1/AttendanceApprovals.jsx` (new) |
| `day` | S2 Attendance day | `/admin/attendance/day/[attendanceId]` (new), or a drawer over S1 and S3 | `attendanceV1/AttendanceDay.jsx` (new) |
| `day` | S2 "Correct this day" dialog (step 2a-2; `?shot=day-correct`) | a dialog from S2, also from S3a, S3b and the S5 detail **(recommendation)** | `components/attendanceV1/CorrectDayDialog.jsx` (new) |
| `daily` | S3a Daily attendance report | `/admin/attendance/daily` (existing) | `attendanceV1/DailyAttendance.jsx` (existing) |
| `reg` | S3b Monthly register | `/admin/attendance/monthly` (existing) | `attendanceV1/MonthlyRegister.jsx` (existing) |
| `entry` | S4 Manual entry | a dialog from S2 and S3, plus `/admin/attendance/manual-entry` (new) for bulk | `components/attendanceV1/ManualEntryDialog.jsx`, `attendanceV1/ManualEntryBulk.jsx` (new) |
| `cred` | S5 Payroll credits | `/admin/payroll/credits` (existing) | `payrollV1/PayrollCredits.jsx` (existing) |
| `corr` | S5b Payroll corrections (step 2a-2) | a "Corrections" tab on `/admin/payroll/credits` **(recommendation)**, or `/admin/payroll/corrections` (new) | in `PayrollCredits.jsx`, or `payrollV1/PayrollCorrections.jsx` (new) |
| no mockup yet | S5c Late notices (step 2a-3) | a "Late notices" tab next to "Corrections" on `/admin/payroll/credits` **(recommendation)**, or `/admin/payroll/late-notices` (new) | in `PayrollCredits.jsx`, or `payrollV1/PayrollLateNotices.jsx` (new) |
| `sweep` | S6 Retry now | a button on the S5 toolbar | in `PayrollCredits.jsx` |
| `close` | S7 Month close | `/admin/payroll/month-close` (existing) | `payrollV1/MonthClose.jsx` (existing) |
| `rep` | S8 Reports | `/admin/payroll/reports` (existing), 4 tabs | `payrollV1/PayrollReports.jsx` (existing) |
| `desig` | S9 Designation pay settings | a "Payroll" card on `/admin/designations/edit/[id]` and `/admin/industries/designations/[id]/edit/[designation_id]` (existing) | one shared `components/payrollV1/DesignationPayrollCard.jsx` (new) |

All page paths are under `src/modules/admin/pages/` and all routes under `src/app/admin/(panel)/`.

**Sidebar (recommendation, matching the mockup's navigation groups):**

- A new section **"Payroll Setup"** with Pay Structures, Statutory Components, Deduction Types and Payroll Settings.
  Pay Structures, Statutory Components and Payroll Settings need `payroll.setup_view`. Deduction Types shows with
  any of `payroll.deduction_type_manage`, `deduction.view` or `deduction.create` (the API's read rule). Add the
  section id to `ADMIN_V1_SECTIONS` and `PREFIX_SECTIONS` in `Sidebar.jsx`. Step 2d (on Azure dev since 27 Dec 2026, revision 0000087) adds
  **"Change notices"** at the end of this section, also with `payroll.setup_view` (its detail drawer also needs
  `company.view`: P8c).
- Payroll gets **"Festivals"** (step 2f), shown with `payroll.view_festivals` or `payroll.manage_festivals` (P9).
- Attendance gets **"Approvals"** (`attendance.view`) with a pending-count badge from
  `GET /api/v1/admin/attendance/approvals/summary` (`pending`).
- Remove Payroll → "Configuration" (`/admin/payroll/configuration`) and the vacancy "Field Config" page
  (`/admin/vacancies/field-config`): their endpoints were deleted.
- The mockup's grey "SA" badges in the navigation are optional. What is required is the read-only note on each
  setup page for admins who aren't a Super Admin.

Each screen below gives: route and permissions, layout in mockup order, field bindings, actions, states, exact
server texts, what differs from the mockup, and the "Coming later" parts.

---

### P1. Pay Structures (`ps`)

**Badge:** Live on Azure dev.
**Route:** `/admin/payroll-setup/pay-structures`.
**Permissions:** read and Try it `payroll.setup_view`; every draft write Super Admin.
**Base path:** `/api/v1/admin/payroll/pay-structures`.

#### Layout (mockup order)

1. **Header.** `h1` "Pay Structures" and the `.sub` line. For an admin who isn't a Super Admin, add a
   `.box.b-note`: "Read-only: only a Super Admin can change Pay Structures." (frontend text).
2. **Type tabs.** One tab per row of `GET /`, in the returned order (Salary, Daily, Hourly, Piece Rate). Tab text:
   `label`.
3. **Version bar (`.vbar`).** The word "Version", then one chip per entry of `GET /{id}/versions`:

   | Version | Chip text |
   |---|---|
   | `state == DRAFT` | `v{versionNo} · DRAFT` |
   | `inForce == true` | `v{versionNo} · ACTIVE since {effectiveFrom}` |
   | `upcoming == true` | `v{versionNo} · ACTIVE from {effectiveFrom}` |
   | neither (replaced) | `v{versionNo} · ACTIVE {effectiveFrom} (replaced)` **(recommendation)** |

   Pick the text from `inForce` and `upcoming`, never by comparing dates in the browser. Open the in-force version
   first **(recommendation)**. Then a spacer and the buttons: **History**, **Copy from another type**, and either
   **Discard draft** (danger) plus **Activate…** (primary) when a draft exists, or **Start a draft** (primary).
   All but History are Super Admin only.
4. **Mode note (`.box.b-note`).** Viewing an active version: it is read-only. Viewing the draft: changes stay in
   the draft until Activate. Show the version's `note` here too.
5. **Statutory switches card.** One checkbox per `version.statutoryCategories[]`: text `name`, checked when
   `enabled`. Grey badge "inactive in law" when `activeInLaw == false`. Editable only on the draft, for a Super
   Admin. Allow switching a category **on** only when form rules `statutoryCategories[].canBeSwitchedOn` is true.
   Note under it (frontend text from the mockup): "Category level. Locked per vacancy through the version. A new
   category starts OFF."
6. **Legend (`.legend`).** What "Built-in" means. Build any counts from form rules `kinds[]` (`builtIn`,
   `availableForType`); don't hard-code "9".
7. **Three section cards,** in `version.sections[]` order:
   - `h3` = `sections[].title`; `.desc` = form rules `sections[].description`;
   - on the right: a button "+ {addLabel}" (draft and Super Admin only), otherwise a small muted "read-only";
   - the percent bar where the section has `pctUse` (2.5, 14);
   - the component table (columns below).
8. **Fixed values note.** `version.fixedValuesNote` in a `.box.b-note`, when present.
9. **"Statutory in words" card.** `h3` = `version.statutoryHeading`; one `.statline` per
   `version.statutoryText[]` (`text`).
10. **Try it card** (`.grid-try`): the inputs on the left (290px), the result on the right.

#### Component table

| Column | Binds to |
|---|---|
| Component | **`name`** in bold; badge "Built-in" (info) when `builtIn`, hover title = form rules `kinds[kind].rule`; badge "takes the balance" (neutral) when `kind == BALANCE_OF_PAY_RATE`; badge "New in draft" or "Changed in draft" (warning) from `draftChange`; a small line "Payslip: {payslipName} · paid when: {event.label}"; then `ruleShort` |
| How it is worked out | `formulaText`; `rowNote` under it in the warning colour (`.gapnote`) when present |
| Inside / On top (Benefits only) | `insidePayRate`: "Inside (Included)" (info) or "On top (Not included)" (neutral) |
| Company can choose (Benefits, Extra Pay) | `limitsText` |
| One column per statutory category | Header = the category `name`, in `version.statutoryCategories` order. A tick (`.tick`) when `statutoryCategoryIds` contains the category id. Dim the column when that category's `enabled == false` |
| Counts as wages | `countsAsWages` |
| Status | `active`: "Active" (success) or "Inactive" (neutral) |
| Actions (draft only) | Edit; Make inactive / Make active; ↑ ↓ (allowances only); Delete |

#### Actions

| Action | Call | Notes |
|---|---|---|
| Start a draft | `POST /{id}/draft` `{expectedRevision}` | Toast `message`, e.g. `Draft v2 started as a copy of v1.` 409 when a draft exists or the revision is old |
| Discard draft | `DELETE /{id}/draft?expectedRevision=` | Confirm first (mockup text: "Discard the draft?" / "The draft and its changes are thrown away. Active versions are not touched."). Toast `message` `Draft discarded.` |
| Copy from another type | `POST /{id}/draft/copy-from/{sourceStructureId}` `{expectedRevision}` | A select of the other types, "{label} (v{N})", where N is the source's **highest activated version, even one that starts later** (the last of `upcoming`, else `inForce`). Note: it replaces the current draft. Toast `message` (e.g. `Copied Daily into the Hourly draft. Review it, then Activate.`); show `warnings[]` (dropped base items) in a `.box.b-warn` |
| Add a component | `POST /{id}/draft/components` `{section, expectedRevision, ...fields}` | The component dialog (below) |
| Edit a component | `PUT /{id}/draft/components/{componentId}` `{expectedRevision, ...fields}` | The component dialog |
| Delete a component | `DELETE /{id}/draft/components/{componentId}?expectedRevision=` | Show only when `canDelete`. Refusal reasons come in `fieldErrors` |
| Make inactive / active | `PATCH /{id}/draft/components/{componentId}/status` `{active, expectedRevision}` | Disabled when `canBeInactive == false`, with the title form rules `kinds[kind].cannotBeInactiveTitle`. Toast `message` (`{name} is now inactive in the draft.` / `{name} is now active in the draft.`); show `warnings[]` |
| ↑ ↓ (allowances) | `PUT /{id}/draft/order` `{allowanceIds, expectedRevision}` | `allowanceIds` lists **every** allowance once, inactive ones too, without Basic Pay and the balance. Toast `Saved the new allowance order in the draft.` |
| Statutory switches | `PUT /{id}/draft/statutory-categories` `{categories: [{statutoryCategoryId, enabled}], expectedRevision}` | Toast `message`: one sentence per changed category, `{name} switched on for {Type} in the draft.` / `... switched off ...` |
| History | `GET /{id}/versions` | Dialog table: Version, State (DRAFT warning, ACTIVE success), Effective from, By (`activatedBy.name`; `createdBy.name` for the draft), Note. Already newest first |
| Activate… | `POST /{id}/draft/activation-check`, then `POST /{id}/draft/activate` | The Activate dialog (below) |
| Try it | `POST /versions/{versionId}/try` | Works on any version (draft or active) |

#### The component dialog ("Add {x}" or "Edit {name}")

One generic form driven by `GET /form-rules?vacancyType=` (plan D25). Fields in the mockup's order:

| Field | Shown when | Binds to | Notes |
|---|---|---|---|
| Section note | always | form rules `sections[].description` | `.box.b-note` |
| "Built-in rule:" | the kind is built in | `kinds[kind].rule` | |
| Name | always | `name` | Max `fieldLimits.nameMaxLength`; placeholder `sections[].namePlaceholder`. Names must be unique, but don't check that in the browser |
| Payslip name | always | `payslipName` | Max `fieldLimits.payslipNameMaxLength` |
| Paid when | the kind has `fixedEvent` (read-only text) or `hasPaidWhen` (a select of `events[]` where `pickable`) | `paidWhen` | Label "Paid when (the system detects it)" for a fixed event |
| Where does it sit? | `sections[].hasInsideChoice` | `insidePayRate` | Included (inside the pay rate) or Not included (on top) |
| Method | `kinds[kind].hasMethod` | `calculationMethod` | Options: `methodsIncluded` or `methodsNotIncluded` (by `insidePayRate`); default `defaultMethodIncluded` or `defaultMethodNotIncluded`; labels from `methods[]`. The validate answer's `methods[]` and `effectiveMethod` win |
| Value (or Default) | the method has a value | `value` | Label `sections[].valueLabel`; unit from validate `unitLabel`; limits `fieldLimits.valueMin`, `valueMax`, `valueMaxDecimals` |
| Of which components? | the method `needsBase` | `baseComponentIds` | Checkboxes from validate `baseCandidates[]` (`label`); hint `kinds[kind].baseHint` |
| Company lower and upper limit | `sections[].hasCompanyLimits` and `kinds[kind].hasCompanyLimits` | `companyMin`, `companyMax` | Min `fieldLimits.companyLimitMin` |
| Starts after (h): default, lower, upper | `kinds[kind].hasStartsAfter` | `startsAfterHours {defaultHours, minHours, maxHours}` | `fieldLimits.startsAfterMinHours`, `startsAfterMaxHours`, `startsAfterWholeHours` |
| Statutory ticks | always | `statutoryCategoryIds` | One checkbox per category; disabled when `kinds[kind].ticksLocked` |
| Counts as wages (50% rule) | always | `countsAsWages` | |
| Apply the government ceiling to the base | `kinds[kind].hasCeilingTick` | `applyBonusCeiling` | Label `kinds[kind].ceilingLabel` |
| "Inside the pay rate after this change" | the section shows a bar | validate `pctUse` | The bar and `barText` |
| Formula preview | always | validate `formulaText`, `limitsText` | `.formula` |
| Dropped base items | validate `droppedBaseItems[]` not empty | - | `.box.b-warn`: "Not offered here..., so saving removes them" |
| Problems and warnings | validate `problems[]`, `warnings[]` | - | Each `message` under its `field`, or in the box list. `severity` `BLOCK` (red) or `WARN` (amber) |
| Buttons | | | Cancel, **Save to draft** (primary) |

- Live checking: `POST /{id}/draft/components/validate` with the form values plus `componentId` (edit) or
  `section` (add) and a `requestId`. It takes no revision. It answers `{ok, problems[], warnings[], ...}` and never
  a 422 for a rule problem. It answers 400 `Pick the section of the new component.` for a new component without a
  section.
- Save: a 422 holds one `fieldErrors` entry per problem; `field` is the request property (`name`, `value`,
  `baseComponentIds`, ...).
- Duplicate names: `“{name}” already exists in this Pay Structure (names ignore capital letters and spaces).`

#### The Activate dialog

- Title: "Activate {label} v{versionNo}".
- **Effective from** (date): default tomorrow (IST), earliest today (IST). It must also come after every
  activated version's date.
- **Note** (textarea).
- **The check list:** call `POST /{id}/draft/activation-check` `{effectiveFrom}` when the dialog opens and on every
  date change. Show each `items[]` line with its status: `OK` (tick, success), `WARN` (warning), `BLOCK` (danger),
  and its `text`. The API runs 9 sample rates; the mockup runs 3.
- **Activate** (primary): disabled while `canActivate == false`. Sends `POST /{id}/draft/activate`
  `{effectiveFrom, note, expectedRevision}`, with `expectedRevision` = the check's `revision`.
- On success: toast `message` and show `warnings[]`. Since step 2e (on Azure dev since 27 Dec 2026, revision 0000089)
  the `message` reads, for example, `Daily v2 activated from 01-Jan-2027. Running vacancies keep their version.
  Use Move to a newer version on a vacancy's pay terms to move them.` A server before V89 sends it without the last
  sentence. Show it as sent either way.
- After a successful Activate you may offer a Super Admin a link that opens P6's Move dialog with scope `TYPE` and
  the new version, to move every running vacancy of the type **(recommendation)**. The mockup only points to
  Vacancy pay terms.

Check texts you will see include `Effective date must be today or later` (an empty or past date),
`Effective date must be after {date}, when v{N} starts.`, `{category} is switched on, but it is inactive in the law
on {date}. ...`, `No value for “{label}” on {date}.` and `Needs its built-in {kind}`.

#### Try it

- **Inputs:** build them from form rules `tryIt.fields[]` (`key`, `label`, `inputType` `NUMBER` or `CHECKBOX`,
  `defaultValue`, `defaultChecked`). Each `key` is a request field: `payRate`, `units`, `minimumDailyWage`,
  `hours`, `daysInMonth`, `workedShifts`, `workerAge`, `esicEligible`, `nightShift`,
  `employeePfAlreadyThisMonth`. Then "Company's choices": one input per company choice, sent as
  `companyValues {componentId: value}`. `serviceFeePercent` and `asOf` are optional.
- **Assumptions:** show `tryIt.assumptions[]` (`label`, `value`, `note`) as a small `.kv` under the inputs.
- **Result, worker side** (a table grouped by section with `tr.sec` rows):
  - `lines[]`: `name`, the formula `formulaText` under it, `amount`; badge "inside" or "on top" for benefits
    (`insidePayRate`); "→ fund" when `goesTo == FUND`;
  - "of which Minimum-wage top-up (billed to the company)": `minWageTopUp`, when present;
  - "Gross for the worker": `totals.total` (`tr.total`);
  - one line per `statutoryRows[]` with `paidBy == WORKER`: "− {name} {ratePercent}% of {base}", `amount`, `note`;
  - "Benefits held in their funds": `totals.fund`;
  - "Net to wallet": `totals.wallet` (`tr.total`), with `benefitPayoutLabel` as a note.
- **Company bill:** worker earnings `totals.total`; one row per `statutoryRows[]` with `paidBy == COMPANY`;
  company payroll cost `totals.companyCost`; "Service fee {serviceFeePercent}% (billing, example slab)"
  `totals.fee`; "GST {gstPercent}%" `totals.gst`; total bill `totals.grandTotal` (`tr.total`). The fee and GST
  percentages come from the answer, never from a constant.
- **Paid per event (Extra Pay):** `paidPerEvent[]`: `name` and `how`; `eventLabel`; "in the sample above" when
  `inSample`, otherwise "own credit"; `amount` (null for Cancellation Compensation: show "see Settings").
- **Notes:** `notes[]` as `.box.b-warn` (`WARN`) or `.box.b-note` (`NOTE`).
- **Facts** (the mockup's "Behind this sample" `.kv`): `asOf`, `statutoryVersionsUsed[]`, `earning`,
  `minimumWageFloor`, `lowDay`, `belowZero`. `belowZero` means Activate will block.
- Errors: `The Try it inputs have N problems. Fix them and try again.` with field errors per input.
- Display 3 decimals for Hourly, 2 for the other types.

#### States and texts

- 403 on load: `AccessDenied` (no `payroll.setup_view`).
- 404 `This Pay Structure has no draft. Start one first.` (for example after someone discarded it): reload.
- 409 texts: 3.7.
- Reorder refusals (422): `Can’t use this order: {A} uses {B}, which is worked out after it.` and `The order must
  list every allowance of this draft exactly once.`
- Switch refusals (422): `Unknown statutory category.` and `{name} is inactive in the law, so it can’t be switched
  on.`

#### Differs from the mockup

No known difference with the setup mockup v3.5. Points that are easy to get wrong:

- The draft badges come only from `draftChange` (`NEW`, `CHANGED`). Show no other draft badge.
- Copy takes the other type's highest activated version, even one that starts later.
- Offer Delete only when `canDelete` is true.
- The Cancellation Compensation dialog reads its windows from Payroll Settings (`CANCELLATION_WINDOWS`), because
  form rules `cancellation` is always `null` (the key is left out of the JSON).
- Try it: "Days in this month" (`daysInMonth`, default 30) applies to every type, not only Salary.
- After Activate, the server's `message` says that running vacancies keep their version and, since step 2e, ends
  `Use Move to a newer version on a vacancy's pay terms to move them.`: Move is built (P6). The mockup's toast has
  the same text. Its Activate dialog also says, as static help text, that running vacancies keep their version
  until a Super Admin moves them on Vacancy pay terms ("Move to a newer version…").

---

### P2. Statutory Components (`stat`)

**Badge:** Live on Azure dev (impact counts and notices: Coming later (Phase 2) in the mockup, but built in step 2d,
on Azure dev since 27 Dec 2026, revision 0000087: P8).
**Route:** `/admin/payroll-setup/statutory`.
**Permissions:** read `payroll.setup_view`; every write and preview Super Admin.
**Base path:** `/api/v1/admin/payroll/statutory-categories`.

#### Layout

1. `h1` "Statutory Components" and `.sub`; the read-only note for non-Super-Admins.
2. **Category tabs** from `GET /?asOf=`, in `displayOrder`. Text: `name`, plus " (inactive)" when
   `inForce.categoryActive == false`. When `inForce` is missing, the category only starts later: show
   " (from {upcoming[0].effectiveFrom})" **(recommendation)**. Last tab: "+ New category" (Super Admin).
3. **Card "{name}: category rules".** Buttons on the right: History, "Make whole category inactive…",
   "Change from a date…" (primary). Then a `.kv`:

   | Row | Binds to |
   |---|---|
   | Who is eligible | `inForce.eligibilityRule`: "Everyone", or "Wages up to ₹{wageLimit} a month" |
   | Eligibility period | `eligibilityPeriod`: "Month", or "Half-year (Apr-Sep, Oct-Mar)" |
   | Apply the 50% wage rule | `applyFiftyPercentRule`: Yes or No |
   | Version in force | "Since {inForce.effectiveFrom}", plus " · category inactive" when `categoryActive == false` |
   | Upcoming changes | **every** `upcoming[]` (oldest first): a warning badge "from {effectiveFrom}", the `reason`, and Cancel (Super Admin) |

4. **Card "Rows"**, a table of `inForce.rows[]` (inactive rows dimmed):

   | Column | Binds to |
   |---|---|
   | Row | `name` (bold) |
   | Paid by | `paidBy` badge: Worker (info), Company (neutral) |
   | Rate | `ratePercent` + "%" |
   | Wage ceiling | "₹{wageCeiling} a month", or "—" |
   | Age rule | "From age {stopAtAge} (from the 1st of the next month): stop, move the amount to {moveToName}", or "—" |
   | Rounding | `rounding`: Up, Nearest, None |
   | Report field | `reportField` |
   | Status | `active`: Active or Inactive |

5. **Note** (`.box.b-note`, static text from the mockup): "When does {name} apply to a credit? All four must be
   true: (1) active in the law on that date, (2) switched on in the vacancy's Pay Structure version, (3) switched
   on for the vacancy's designation on that date, (4) the worker is eligible."

#### Actions

| Action | Call | Notes |
|---|---|---|
| Change from a date… | Preview: `POST /{id}/versions/preview?sampleMonthlyBase=`; save: `POST /{id}/versions` | Body `StatutoryVersionRequest` (below) |
| Make whole category inactive… | `POST /{id}/versions` with `categoryActive: false` and every row as it stands | Dialog: date, reason, "Schedule" (danger). Toast (frontend text): "{name} becomes inactive from {date}." |
| + New category | `POST /` `{code, name, firstVersion}` | `code`: up to 30 characters, capital letters, digits and `_`, starting with a letter. `name`: up to 100. `firstVersion`: a `StatutoryVersionRequest`. Toast (frontend text): "{name} created from {date}. It is OFF in every Pay Structure: switch it on in a new Pay Structure version." |
| History | `GET /{id}/versions` | Newest first, cancelled ones included. Columns: From (`effectiveFrom`), Status (`CANCELLED` badge), Late notice, Reason, By (`createdBy.name`), When (`createdAt`), and an expandable row list. There is no "what changed" text per version |
| Cancel a scheduled change | `DELETE /{id}/versions/{versionId}` | The answer has **no `message`**: toast (frontend text) "Scheduled change cancelled. It never took effect." Show `warnings[]`. Since step 2d (on Azure dev since 27 Dec 2026, revision 0000087) the companies told about the change get a withdrawn notice (P8) |

**The Change dialog sends a full snapshot** (`StatutoryVersionRequest`):

| Field | Notes |
|---|---|
| `effectiveFrom` | Default 1 April of the coming year in the mockup; earliest tomorrow (IST). An earlier date only with `lateNotice` |
| `lateNotice` | Tick for a late government notice (a date that has already started). Since step 2a-3, when the change only touches rates, payroll posts arrears for the credits already made right after the save (S5c) |
| `reason` | Required, up to 500 characters. Since step 2d the owners of the affected companies also see it in the change notice email (usually the government notification; P8c) |
| `categoryActive` | `true` here; `false` for "Make whole category inactive" |
| `eligibilityRule`, `wageLimit`, `eligibilityPeriod`, `applyFiftyPercentRule` | **Always send them.** Let the dialog edit them, or send the current values. `wageLimit` is required with `WAGE_LIMIT` and must be empty with `EVERYONE` |
| `rows[]` | **Every existing row exactly once**, by `componentId`, plus new rows without `componentId`. To stop a row, send it with `active: false`; never leave it out. Each row: `componentId`, `name`, `paidBy`, `reportField`, `active`, `ratePercent`, `wageCeiling` (any row may get or lose one), `stopAtAge`, `moveToComponentId`, `rounding` |

- **Preview impact:** it runs the same checks as Save, so it needs the whole body, `reason` and `effectiveFrom`
  included (unlike the Payroll Settings preview). Add a "Sample monthly base" input (`sampleMonthlyBase`, above 0,
  default 10000; otherwise 400 `sampleMonthlyBase must be above 0.`). Show
  `changes[]` as a list, `warnings[]` in a `.box.b-warn`, and the `sample` as a table: row `name`, Paid by before
  and after, amount before and after, then `workerDeductionBefore/After` and `companyCostBefore/After`, then
  `notes[]`. **New in step 2d** (on Azure dev since 27 Dec 2026, revision 0000087): the answer also has `impact`, always sent: show it in the
  impact box (P8) under the sample. For a statutory change it carries `statutoryMoney` (a monthly estimate from last
  month's credits, not the sample) and, for a late notice, `alreadyCredited`; `companiesNotified` is always true.
- **Save:** the answer `{categoryId, categoryCode, categoryName, version, warnings}` has **no `message`**. Toast
  (frontend text): "Saved. From {date} credits use the new {name} version; earlier credits keep the old one." Always
  show `warnings[]`. For a late notice (step 2a-3) say instead: "Saved. Payroll works out the arrears for credits
  already made in the background: see Late notices." with a link to S5c **(recommendation)**; the warning says what
  it will do. Since step 2d every save, future or late, also emails the owners of the companies the preview counted
  (P8): add "The owners of the affected companies are emailed: see Change notices." with a link to P8
  **(recommendation)**. Creating a new category emails nobody.

#### Server texts (422 unless noted)

- **400 first (Bean Validation).** Missing or too-long basics never reach the texts below. They give
  400 `Request validation failed` with Bean Validation's default text on the field, for example `effectiveFrom`
  "must not be null", `reason` or `rows[0].name` "must not be blank", `reason` "size must be between 0 and 500" and
  `rows` "must not be empty". A new category's `code` gives "must be capital letters, digits and _, starting with a
  letter" or "size must be between 0 and 30", and its `name` "size must be between 0 and 100"; its version fields
  sit under `firstVersion.` (for example `firstVersion.reason`). The preview answers the same.
- Dates: `Pick a future date (from {tomorrow}). A date that has already started is only for a late government
  notice.`, `A late government notice is for a date that has already started. For a future date, untick it.`
- Rows: `A new row needs a rate above 0%.`, `The rate must be between 0% and 100%.`, `The wage ceiling must be
  above ₹0, or empty for none.`, `Every row of the category must be listed. To stop a row, switch it off ...`,
  `This row is listed twice.`, `An age rule needs both the age and the row its amount moves to.`, `A row can't
  move its amount to itself.`, `Keep at least one row active. To stop the whole category, make the category ...`,
  `Leave the wage limit empty when everyone is eligible.`
- New category: `The code {CODE} is already used by {name}.`, `A category called "{name}" already exists (names
  ignore case and spaces).`, `A new category starts active.`
- Cancel: `This change was already cancelled.`, `This is the category's only version, so it can't be cancelled.`,
  `This version is in force since {date}...`
- Warnings (not errors): `Nothing changes compared with the version in force before {date}.`; for a back-dated new
  category: `Back-dated from {date} (late government notice). The new category starts OFF in every Pay Structure, so
  no credit already made changes.` Since step 2a-3 a late notice to an existing category gets one of three (the range
  is `from {date}`, plus ` to {date}` when a later version is saved; the preview gives the same one):
  - `Back-dated change (late government notice): credits already made from 01-Apr-2026 get arrears for the rate
    change (Employee ESIC 0.75% → 1.00%), one correction credit per credit, paid in the first month that isn't
    released. Payroll posts them right after you save and checks again every night.`
  - `Back-dated change (late government notice): only names or report fields change, so no credit already made
    changes.`
  - `Back-dated change (late government notice) that isn't only a rate change (the wage ceiling of Employee PF
    changed): payroll works out no arrears for credits already made from 01-Apr-2026. Settle what they owe by hand
    (CA list item 16).`
  - The old text (`… will be corrected with arrears lines, which arrive in Phase 2.`) is gone.

#### Differs from the mockup

No known difference with the setup mockup v3.5, except one from step 2a-3 (on Azure dev since 26 Dec 2026): the
mockup's late-notice warning is the old text (`… which arrive in Phase 2.`), and its late-notice box says the API
only warns. Show the server's warning as sent (above). Keep these as the mockup has them: several upcoming changes
per category, each cancelled by its own id; the wage-limit input in the "+ New category" dialog; a change that is the
same as the version in force only gives a warning and doesn't block the save. Since step 2d (on Azure dev since 27 Dec 2026, revision 0000087)
the mockup's "Coming later (Phase 2)" counts and notices are built: no mockup shows them, so build the impact box
from P8.

The counts of affected companies, vacancies and workers, and the notices to companies, are built in step 2d (V87,
V88), on Azure dev since 27 Dec 2026, revision 0000087: P8. Arrears for a late notice are built in step 2a-3, which runs on Azure dev since 26
Dec 2026 (V85): S5c.

---

### P3. Deduction Types (`ded`)

**Badge:** Live on Azure dev.
**Route:** `/admin/payroll-setup/deduction-types`.
**Permissions:** read `payroll.deduction_type_manage`, `deduction.view` or `deduction.create`; writes
`payroll.deduction_type_manage`. Adding a type with `needsApproval: false`, or changing `needsApproval` from true to
false, also needs a Super Admin (otherwise the generic 403).
**Base path:** `/api/v1/admin/payroll/deduction-types`.

#### Layout

1. `h1` "Deduction Types" and `.sub`.
2. A card with a toolbar: a status filter (All, Active, Inactive, sent as `?status=ACTIVE` or `INACTIVE`;
   **recommendation**) and "+ Add deduction type" (write permission).
3. Table from `GET /`:

   | Column | Binds to |
   |---|---|
   | Name | `name` |
   | Payslip name | `payslipName` |
   | Needs approval | `needsApproval`: "Yes, by a different admin" (warning) or "No" |
   | Status | `status`: Active or Inactive |
   | Actions | Edit; "Make inactive" or "Make active" |

4. Footnote (frontend text): "Never deleted, only made Inactive. Names ignore capital letters and spaces."

#### Actions

| Action | Call | Success text |
|---|---|---|
| Add | `POST /` `{name, payslipName, needsApproval}` | `message`: `Added {name}. No code change needed.` |
| Edit | `PUT /{id}` (same body) | `message`: `Saved {name}. Deductions already made keep the approval they started with.` |
| Make inactive or active | `PATCH /{id}/status` `{status: "ACTIVE" or "INACTIVE"}` (always the target state, never a toggle) | `message`: `{name} is now Inactive: new deductions can't use it; existing ones keep applying.` / `{name} is Active again.` / `{name} is already {Active or Inactive}.` |

**The Add and Edit dialog:**

- Name (up to 100), Payslip name (up to 100; left blank, the name is used).
- "Needs approval by a different admin (maker-checker)": a Yes / No choice **with no default**. `needsApproval` is
  required, and `false` needs a Super Admin. Disable "No" for other admins, with a title explaining why.
- A renamed type shows its new name on old credits too (names are not copied onto credits).

#### Server texts

`Name is required.`; `“{name}” already exists (names ignore capital letters and spaces).`; `Choose whether this
type needs approval.`; 404 `Deduction type not found`; several problems: `The change has N problems. Fix them and
try again.` A name or payslip name over 100 characters is refused first: 400 `Request validation failed` with the
field error "size must be between 0 and 100".

#### Differs from the mockup

No known difference with the setup mockup v3.5. It has Edit, the status toasts and a "Needs approval" choice with no
default.

---

### P4. Payroll Settings (`set`)

**Badge:** Live on Azure dev.
**Route:** `/admin/payroll-setup/settings`.
**Permissions:** read `payroll.setup_view`; Schedule, preview and cancel Super Admin.
**Base path:** `/api/v1/admin/payroll/settings`.

#### Layout

1. `h1` "Payroll Settings" and `.sub`; the read-only note for non-Super-Admins.
2. One card with one table from `GET /`. A `tr.sec` group row for each `groupLabel`, in the returned order.

   | Column | Binds to |
   |---|---|
   | Setting | `label`; under it a small muted "changes only from the 1st of a month" when `changesOnlyFromFirstOfMonth` |
   | Value now | `current.displayValue`. When `current` is missing: a warning badge "Not set" **(recommendation)**. Never format `value` yourself |
   | In force since | `current.effectiveFrom` |
   | Next change | **every** `upcoming[]` (nearest first): a warning badge "{displayValue} from {effectiveFrom}", and Cancel (Super Admin) |
   | Used for | `usedFor` (small) |
   | Actions | "Schedule change" (Super Admin) on **every** row; "History" |

3. **The Billing group** has two rows since step 1h-4: GST and **Billing day** (`BILLING_DAY`). Billing day shows
   `current.displayValue` "5 of the month" as seeded; its editor is a whole number from 2 to 7 (since step 1i; it
   was 2 to 28); a change may start on any future date (not only the 1st). On that day each month, at 01:00 (India
   time), the system approves the attendance requests still pending from earlier months (S1) and releases last
   month's Salary pay for every company that hasn't released it (S7); a month can be fully closed from its billing
   day. A value outside the range is refused in the server's words: "Billing day must be between 2 and 7 of the
   month." It needs no special code: it is one more `NUMBER` row of `GET /`.

#### The Schedule dialog

- Title: the setting's `label`; the current value (`current.displayValue`).
- **The value editor, by `type`:**

  | `type` | Editor | `value` sent |
  |---|---|---|
  | `NUMBER` | A number input with the `unit` after it. Use `limits` only for the input's own attributes (`min`, `max`, `step="1"` when `wholeNumber`); the server checks the rules | a number, e.g. `9` |
  | `CHOICE` | A select (or radios) of `choices[].label` | the chosen `choices[].value`, e.g. `"WARN"` |
  | `MONTH_DAYS` | Radios "Calendar" and "Fixed", and a days input (20-31) for Fixed | `{"mode": "CALENDAR"}` or `{"mode": "FIXED", "days": 26}` |
  | `TIME_WINDOW` | Two `type="time"` inputs, Start and End; the window may cross midnight | `{"start": "22:00", "end": "06:00"}` |
  | `CANCELLATION_WINDOWS` | A table: the first row "No applicant, or more than the next window" (no hours), then rows "Within {hours} h" with a %, plus add and remove row buttons | `[{"withinHours": null, "percent": 0}, {"withinHours": 24, "percent": 25}, ...]` |

- **Effective from:** default the 1st of next month when `changesOnlyFromFirstOfMonth`, otherwise tomorrow; it
  must be after today (IST).
- **Reason:** required to save (up to 500 characters); not needed for the preview. It stays internal (History and
  the audit trail): a Payroll Settings change's reason is never in the change notice email (step 2d, P8c).
- **Preview impact:** `POST /preview` with `{key, value, effectiveFrom}` (reason optional). Show
  "{displayBefore} → {displayAfter}" and `text` in a `.box.b-note`. For Month days, the cancellation windows and the
  Piece Rate one-day wage, `text` includes a worked example. Under it, show each of `warnings[]` (always sent,
  usually empty) in a yellow `.box.b-warn`; show nothing when it is empty. **New in step 2d** (on Azure dev since 27 Dec 2026, revision 0000087):
  the answer also has `impact`, always sent: show it in the impact box (P8) under the warnings. A setting's `impact`
  has counts only, no money (the worked example stays in `text`). For the eight settings that reach no running
  vacancy, `companiesNotified` is false, every count is 0 and `scope` says that no notice is sent (P8).
- **Save:** `POST /` `{key, value, effectiveFrom, reason}`. Toast `message`, e.g. `Normal working-day hours changes
  to 9 hours from 01-Jan-2027. Until then the current value stays.`; show `warnings[]` in a yellow `.box.b-warn` on
  the page too, not only in the toast. Since step 2d, when the preview's `companiesNotified` was true, the save also
  emails the owners of the companies counted (P8). The `message` doesn't say so: add "The owners of the affected
  companies are emailed: see Change notices." with a link to P8 **(recommendation)**.
- **Warnings never block.** Keep Preview impact and Schedule enabled whatever `warnings[]` holds: the change may be
  right.

#### The overtime warning

One rule fills `warnings[]` today, with the same text on the preview and after saving. Lowering the **Forgotten
check-out cut-off**, or raising the **Earliest check-in** (more hours before the shift start), shortens the time a
check-out is still taken after a shift. Vacancy publish refuses overtime that starts after that window, but it checks
the settings in force on the day of publishing, so vacancies published before the change takes effect keep their
locked "starts after" hours. So the server names the published vacancies that allow overtime, still run on that
date, and could record overtime before the change but not after it (at most 10 codes, then "and K more"). It
ignores the company's grace and later scheduled changes. The date is the first shift that loses its window (for the
Earliest check-in, the day before the change date). Example, the cut-off lowered to 1 hour from 10-Jan-2027:

`From the 10-Jan-2027 shift, no overtime could be recorded on 1 published vacancy that allows it: a check-out would
be taken only until before the overtime starts. VAC0000042 (starts after 1 h; check-out taken until 1 h after the
shift end). This vacancy is already published, so its “starts after” hours are locked. Publishing checks overtime
against the settings in force on the day of publishing, so a vacancy published before this change takes effect
isn't checked against it.`

With several vacancies it reads "... on 12 published vacancies that allow it: ... These vacancies are already
published, so their “starts after” hours are locked. Publishing checks overtime ..." (the same last sentence). A
window of zero reads "no check-out after the shift end" instead of "check-out taken until ...". Show it as sent.

#### Month days: Fixed and the month-end adjustment (step 2b)

Since step 2b (V86, built, on Azure dev since 26 Dec 2026, revision 0000085) Fixed changes pay. The Salary day credits still use the calendar
days; at the month's end payroll adds a month-end adjustment credit to a Salary worker's month, which moves the cut
for each unpaid absence from salary ÷ days in month to salary ÷ N (S5). A month with no unpaid absence needs none,
and Calendar makes none.

When the new value is Fixed, the preview's `text` ends with this note (a change back to Calendar has none):

`Fixed adds a month-end adjustment line to each Salary worker's month. Until the CA confirms how statutory treats it,
the line carries no PF, ESIC, Bonus or EL, so keep Calendar in production.`

It replaces `Payroll pays calendar days until the Fixed month-end adjustment arrives (Phase 2).` For Calendar → Fixed
26 the `text` ends `… Example (salary ₹20,000, 31-day month, 2 unpaid absences): ₹18,709.68 now → ₹18,461.54.`, then
the note. The note is part of `text`, not a warning (`warnings[]` stays empty): show it as sent in the `.box.b-note`.

**Keep Month days on Calendar in production** until the CA answers. It is a process rule, not a setting: the server
accepts Fixed with no refusal or warning, and the app adds no block or confirm of its own **(recommendation)**. Try
Fixed on a dev backend only.

#### Other actions

| Action | Call | Notes |
|---|---|---|
| History | `GET /{key}/history` | Dialog table, newest date first, cancelled rows included: From (`effectiveFrom`), Value (`displayValue`), Reason, Status, By (`createdBy.name`), When (`createdAt`) |
| Cancel a scheduled change | `DELETE /{id}` (the `upcoming[].id`) | Toast `message` `Scheduled change cancelled.`; show `warnings[]` (e.g. `The later change from … was scheduled while this one was, so check that it still makes sense.`). Since step 2d (on Azure dev since 27 Dec 2026, revision 0000087), for a setting that tells companies, the companies told about the change get a withdrawn notice (P8) |

#### Server texts (422 unless noted)

- `Reason is required.`, `Pick a future date.`, `This setting can change only from the 1st of a month.`
- Limits, for example: `Normal working-day hours must be between 1 and 24 hours.`, `GST must be between 0% and
  100%.`, `Bonus base ceiling must be above ₹0.`, `Earliest check-in must be between 0 and 12 hours.`,
  `Forgotten check-out cut-off must be a whole number.`, `Billing day must be between 2 and 7 of the month.`
- Month days: `N must be between 20 and 31.`, `Pick Calendar (CALENDAR) or Fixed (FIXED).`
- Choices: `Pick one of: ...`
- Time window: `Enter the time as HH:mm (24-hour), for example 22:00.`, `The start and end can't be the same time.`
- Cancellation windows: `Send the windows as a list, the first one without hours.`, `Add at least one window after
  the first.`, `Every window needs its hours (above 0).`, `Hours must go down from window to window (for example 24
  → 12 → 3).`, `The % must never go down from one window to the next: a later cancel never costs less.`, `Each %
  must be between 0 and 100.`
- `A change from {date} is already scheduled. Cancel it first.`, `That is already the value on {date}.`
- Grace period: `On {date} the grace period would be minimum 10, default 5 and maximum 60 minutes: the default must
  be between the minimum and the maximum.` (also checked when cancelling).
- Cancel: 404 `Payroll setting change not found`; `This change was already cancelled.`; `This value is in force
  since {date}. A value in force can't be cancelled; schedule a new change instead.`

#### Differs from the mockup

- The two calculator cards ("See how the Month days setting works" and "See how Cancellation Compensation works")
  carry a Coming later badge in the mockup: don't build them. They compute money in the browser. The preview `text`
  gives the Month days worked example; the cancellation charge is Phase 2.
- The setup mockup v3.5 still treats Fixed as "Coming later (Phase 2)": its Month days notes say payroll pays
  calendar days until the adjustment arrives, and its preview text ends with that old sentence. Out of date since
  step 2b: show the server's `text` (above).
- The preview's impact box (step 2d, on Azure dev since 27 Dec 2026, revision 0000087) isn't in the mockup: build it from P8.

Everything else matches the setup mockup v3.5: the 27 keys of 4.2 (Billing day included) with their group labels
and value shapes, the three grace rows, the two time inputs of the night window, Schedule and History on every row,
and the yellow warning box of the preview (lower the cut-off to 1 hour in the mockup to see it).

**Coming later:** the Cancellation Compensation charge (Phase 2). The Fixed month-end adjustment is built in step 2b
(V86, on Azure dev since 26 Dec 2026, revision 0000085): see above.

---

### P5. Company vacancy form: the pay part (`vac`), with S10 type rules

**Badge:** Live on Azure dev (the company-facing form: Coming later (portal)).
**Route:** the existing `/admin/vacancies/add` and `/admin/vacancies/edit/[id]`. An admin fills the form on the
company's behalf (no company portal exists yet).
**Permissions:** create `vacancy.create`; update `vacancy.edit`; publish `vacancy.publish`; pay options, cost
previews and type rules `vacancy.view`.

The rest of the vacancy form (company, address, designation, dates, shift, headcount and so on) stays as it is,
with the changes listed in [`docs/frontend-atw-admin-changes.md`](frontend-atw-admin-changes.md). The pay part
follows the mockup: a `.grid2` with the **"Vacancy"** card on the left and **"Cost (live)"** on the right.

#### The "Vacancy" card (left), in order

| # | Field | Binds to | Notes |
|---|---|---|---|
| 1 | Vacancy type (select) | `vacancyType`: `SALARY`, `DAILY`, `HOURLY`, `PIECE_RATE` | A small muted line under it: "uses {Type} v{versionNo}, in force since {effectiveFrom}", from `GET /api/v1/admin/payroll/pay-options?vacancyType=` |
| 2 | **S10: Payout** (read-only line) | `GET /api/v1/admin/vacancies/type-rules` → `[{vacancyType, payoutFrequency}]` | "Payout: Monthly" (Salary) or "Payout: Daily" (Daily, Hourly, Piece Rate). Read it from the endpoint (cache it per session); don't hard-code the map. **Never send `payoutFrequency`** (removed from the request) |
| 3 | Pay rate | `payRate` | Mockup labels: "Monthly salary (₹)", "Day rate (₹)", "Hourly rate (₹)", "Rate per piece (₹)" |
| 4 | Expected worked shifts a month (Salary; preview only) | `expectedWorkedShifts` (0-31, server default 26) | Used only by per-shift Extra Pay in the preview. Not saved |
| 5 | Expected pieces in one shift (Piece Rate; preview only) | `expectedUnits` (0 or more, server default 1) | Not saved |
| 6 | Shift start, shift end, lunch minutes, lunch paid | the form's own `shiftStartTime`, `shiftEndTime`, `lunchDurationMinutes`, `lunchPaid` | No "Shift hours" input: the quote returns `payableHours` |
| 7 | Overtime allowed (checkbox) | `overtimeAllowed` | Show only when pay options `overtimeOffered`; otherwise send `false` |
| 8 | One input per company choice | `payValues[] {componentId, value}` | From `options[]` where `editable == true`. Label: `name`, the range "{lowerLimit} – {upperLimit}" and `unitLabel`, which already has its brackets (for example "(×)"); default `defaultValue`; help text `paidWhen` and `baseText`; hint `legalMinimum` when present. A choice left out of `payValues` gets its Pay Structure default |
| 9 | Overtime base (read-only) | the Overtime Pay option's `baseText` | "Overtime base (set by admin): …" |
| 10 | Overtime starts after (hours past the shift end) | `startsAfterHours` on the Overtime Pay option's `payValues[]` entry `{componentId, value, startsAfterHours}`, the same entry as row 8 (a second one gives `{name} is sent twice.`): `value` is required, so when only the hours are editable send the option's `defaultValue` | An input only when `startsAfter.editable` (limits `startsAfter.lowerLimit`-`upperLimit`, default `defaultHours`); otherwise read-only text |
| 11 | Transport and safety arranged (checkbox) | `transportSafetyConfirmed` | Show only when the quote says `nightShift == true` (the server works it out from the shift times and the night window). Publish refuses a night shift without it |
| 12 | Week-off days | `weekOffDays[]` (`MONDAY` to `SUNDAY`) | A weekday multi-select for **every** type, Salary included. With none, Week-off Work Pay is marked not used |
| 13 | Fixed by admin (read-only) | `options[]` where `editable == false` | Small muted list: "{name}: {defaultValue} {unitLabel}" |
| 14 | Trial | Salary: `trialPeriodDays`; other types: `trialPeriodHours`; `trialPeriodPaid` | The maximums come from Payroll Settings; the server checks them |
| 15 | Save, Publish | `POST /api/v1/admin/vacancies`, `PUT /{id}`; then `POST /{id}/publish` | Publish answers `warnings` (the locked quote's warnings and a gross pay cap warning): show them after success |

**Festival Pay (decided 23 Dec: hide it; since step 2f the API agrees):** each company festival sets its own
multiplier (P9). Since step 2f the pay options answer Festival Pay with `editable: false` and a `note` ("Set per
festival: each company festival sets its own multiplier, 1× to 3×; shown at the default 2×."): show no input, only
that note as read-only text, and never send it in `payValues` (the server refuses it: "Festival Pay isn't set on a
vacancy: each company festival sets its own multiplier (Payroll → Festivals)."). The setup mockup v3.5 shows the
note with a "Coming later (Phase 2: festival calendar)" badge: drop the badge, show the server's note. Cancellation
Compensation has no value, so the API never lists it.

#### The "Cost (live)" card (right)

- **Call** `POST /api/v1/admin/payroll/cost-preview` with the form as typed so far (`vacancyType`, `companyId`,
  `companyAddressId`, `designationId`, `payRate`, `shiftStartTime`, `shiftEndTime`, `lunchDurationMinutes`,
  `lunchPaid`, `weekOffDays`, `overtimeAllowed`, `payValues`, `expectedWorkedShifts`, `expectedUnits`). Always send
  `lunchDurationMinutes`, `lunchPaid` and `overtimeAllowed`, 0 and `false` included: without one of them the server
  answers 400 `MALFORMED_REQUEST` with no field named. Debounce it (3.8). A saved vacancy can also use `GET /api/v1/admin/vacancies/{id}/cost-preview` →
  `{vacancyId, headcountRequired, locked, quote, totalForHeadcount}`.
- **Before** type, company, address, designation, pay rate and shift times are all set, show a muted line instead:
  "Pick the company, address and designation to see the cost." **(recommendation)**.
- **Headline:** "{payRate} rate ≈ {totals.grandTotal} total cost" in 18px bold, and `quotedFor` under it (e.g.
  "One day: a shift of 8 h", "One month (30 days, 26 worked shifts)"). The quote covers **one month for Salary and
  one shift for Daily, Hourly and Piece Rate**.
- **Table:**

  | Row | Binds to |
  |---|---|
  | Worker's pay (gross) | `totals.total` |
  | Worker in hand (after PF/ESIC) | `totals.wallet`, plus "+ {totals.fund} into Bonus/EL funds" when the fund amount isn't zero |
  | Employer PF, ESIC, Gratuity (one row, as in the mockup) | `totals.companyStatutory`; or one row per line from `statutoryRows[]` with `paidBy == COMPANY` (`name`, `amount`) |
  | Your payroll cost | `totals.companyCost` |
  | Service fee {assumptions.serviceFeePercent}% (example) | `totals.fee` |
  | Before GST | `totals.beforeGst` |
  | GST {assumptions.gstPercent}% | `totals.gst` |
  | Total (`tr.total`) | `totals.grandTotal` |
  | For {headcountRequired} workers (saved vacancy) | `totalForHeadcount` |

- **Minimum wage:** `minimumWage.message` (and `minimumDailyWage`). Piece Rate has `minimumWage.applies == false`.
- **Overtime:** a line from `overtime`: "Overtime: {perHour} per hour after {startsAfterHours} h · {multiplier}× on
  {baseNames}" (frontend wording of server numbers). The mockup's Hindi line is for the worker app (portal).
- **"Paid per event, on top (own credits)"** (`.minihead`) and a table of `paidPerEvent[]`: `name`, `how`,
  `amount`. When `used == false`, add `note` as a grey badge after the row, as the mockup does (no week-off days,
  overtime not allowed, not a night shift).
- **Blocks:** each `blocks[]` text in a `.box.b-err`. Publish refuses while any is listed.
- **Warnings:** `warnings[]` in `.box.b-warn`; notes in `.box.b-note`.
- **Assumptions** (small muted `.kv`): `assumptions.daysInMonth`, `workedShifts`, `units`, `workerAge`,
  `esicEligible`, `employeePfAlreadyThisMonth`, `normalHours`.
- A locked quote (`locked == true`, published vacancy) is the saved one: label it "Locked at publish".
- Display 3 decimals for Hourly, 2 for the other types.

#### Server texts

- Cost preview, 400: missing or invalid basics come as field errors first, with Bean Validation's default texts:
  `payRate`, the shift times, the ids, a missing `payValues[i].value` ("must not be null"), `expectedWorkedShifts`
  outside 0-31 and a negative `expectedUnits`.
- Cost preview, 422 (`fieldErrors` with these fields):
  - `payValues[i].componentId`: `... is not a company choice in the {Type} Pay Structure in force.`,
    `{name} is sent twice.`
  - `payValues[i].value`: `{name} must be between {min} and {max}.`, `{name} is fixed at {value}.`,
    `{name} can have at most 4 decimals.` (on Save, more than 4 decimals is a 400 field error instead)
  - `payValues[i].startsAfterHours`: `Only Overtime Pay has “starts after” hours.`, `Overtime must start after
    {a} to {b} hours.`, `Overtime starts after {n} h, fixed by the Pay Structure.`
  - `shiftEndTime`: `The shift has no paid hours: check the shift times and the unpaid lunch.`
  - `designationId`: `Unknown designation.`, `This designation has no skill category, so its minimum wage can't
    be found.`; `companyAddressId`: `Can't find the state of this company address: ...`
  - `No minimum wage rate is configured for this state and skill category on {date}. Configure one first.`
- Save: `Overtime can’t be allowed: the {Type} Pay Structure in force has no active Overtime Pay. Turn overtime
  off.`; several problems: `The vacancy's pay has N problems. Fix them and try again.`
- Trial: a wrong unit is a 400 (e.g. `'trialPeriodHours' is not used by a SALARY vacancy: its trial is set in days
  (trialPeriodDays). Leave trialPeriodHours empty.`); over the cap is a 422 (e.g. `'trialPeriodHours' (5) exceeds
  the maximum allowed for a non-SALARY vacancy (4 hours).`); at publish, a trial no worker could pass is refused
  (`The trial (2 days) doesn't fit this vacancy: ...`).
- Publish 422: the message is the block itself, or `The vacancy can't be published yet: N problems. Fix them and
  try again.` with each block as a field-less entry. Examples: `The pay rate after the Benefits inside it is ₹62.50
  an hour, below minimum wage ₹70.00 an hour (§6.3). Raise the pay rate to at least ₹634.65 a day.`; `No overtime
  can be recorded on this vacancy: it starts after 4 h, but a check-out is taken only until 4 h after the shift end
  (the “Forgotten check-out cut-off” in Payroll Settings). Lower “starts after” to 3 h or ask a Super Admin to raise
  the cut-off.`

#### Differs from the mockup

- None: the mockup hides Festival Pay too (see above), and its cost card shows Hourly amounts with 3 decimals.

Keep the rest as the setup mockup v3.5 has it: company, address and designation before the preview; the read-only
payout line (S10); shift times and lunch instead of a "Shift hours" input; no night-shift checkbox (the server
decides `nightShift`). Never compute the publish checks in the browser: show `blocks[]` before publishing and the
publish 422 after. The gross pay cap is checked only at publish (Warn or Block by the setting). Don't compare in the
browser.

**Coming later:** the company-facing form and the worker app's overtime line (portal); the festival calendar
(Phase 2).

---

### P6. Vacancy pay terms (`terms`)

**Badge:** Live on Azure dev (reading the pay terms). **New in step 2e** (blue in the setup mockup v3.5): "Move to a
newer version…", "Break a lock…", their previews, a saved change and its cancel are built and tested 27 Dec 2026
(V89), on Azure dev since 27 Dec 2026, revision 0000089: build them against Azure dev too.
**Route:** `/admin/vacancies/[vacancyId]/pay-terms` (new), opened from a "Pay terms" button in the vacancy view
(`VacancyViewModal`) **(recommendation)**.
**Permissions:** reading `vacancy.view`. Every step 2e call (both previews, both saves, a saved change and its
cancel) is Super Admin only, with no permission code: show the "Change the pay terms" card, "View change" and
Cancel only to a Super Admin (3.6).
**Contract:** [`docs/payroll-api.md`](payroll-api.md) §6.12, and §6.12.1 to §6.12.6 for step 2e (plan
`docs/payroll-redesign-plan.md` D11 and §18 AW).

**How step 2e works, in short.** Publishing locks a vacancy's pay terms. A Super Admin can then change the lock of a
running vacancy (published, and not ending before the change's date) from a date: tomorrow (IST) or later, any day of
the month, and after the start of the vacancy's latest period. **Move** puts one vacancy (`scope` `VACANCY`), or every
running vacancy of a type (`TYPE`), on a newer `ACTIVE` version of the same Pay Structure. **Break a lock** sets 1 to
20 company values of one vacancy on the version it is already on, inside that version's company limits. Saving adds a
period from the date to each changed vacancy; the days before keep the old terms, so nothing already credited
changes. Only payroll's terms change (the version and the company values): the vacancy's own fields (pay rate, shift,
dates) stay as they are. Each tool has a
preview that saves nothing and never blocks the save. The owners of the companies concerned get step 2d's change
notice emails (P8c); workers are recorded, not messaged yet. A saved change can be cancelled before its date.

#### Layout

1. `h1` "Vacancy pay terms" and `.sub`.
2. **Header card** from `GET /api/v1/admin/vacancies/{id}`: title "{vacancyCode} · {designation} ({type})"; a
   muted line "{company} · {payRate} · {headcountRequired} workers · published {publishedAt}".
3. **Card "Periods"**, from `GET /api/v1/admin/payroll/vacancies/{vacancyId}/pay-terms` →
   `{vacancyId, periods[]}`, oldest first. Show them in that order, as the mockup does:

   | Column | Binds to |
   |---|---|
   | From | `effectiveFrom`. A backfilled period starts on the vacancy's first day (V80: the earliest of its start date, its first attendance day and its publish day), so it can be earlier than `publishedAt` |
   | To | `effectiveTo` (step 2e): the period's last day, the day before the next period starts. Left out on the last period: show "—" |
   | Status | `status` badge (step 2e; 2.6): `IN_FORCE` In force, `SCHEDULED` Scheduled, `ENDED` Ended, worked out by the server on today's IST date |
   | Version | "{type label} v{versionNo}" |
   | Why | `changeKind` (4.3): `PUBLISH` "Published", `MOVE` "Moved", `LOCK_BREAK` "Lock break". A `MOVE` or `LOCK_BREAK` period has `changeId` (step 2e): add a "View change" button for a Super Admin (below) |
   | Reason | `reason` |
   | By | `changedBy.name`. A period backfilled by the migration has `changedBy: {"name": "System", "userType": "SYSTEM"}` and `quoteSnapshot: {"backfilled": true}`: show "System" here; the mockup's "Saved quote" column (item 5) says "Backfilled at migration: no quote" **(recommendation)** |

4. **Card "Values in the latest period":** `values[]`: Component (`name`), Value (`value` + `unitLabel`) and
   "Overtime starts after" (`startsAfterHours` + " h", on the Overtime Pay row only). The list is complete: every
   active Benefit and Extra Pay component with a value, the fixed ones too. The rows come in no set order (the
   mockup says so too): sort them for display, for example by `name` **(recommendation)**. Since step 2e each value
   also has its version's limits and `breakable`; the mockup shows them in two more columns:
   - **Company limits:** `companyMin` to `companyMax`, the same number when the Pay Structure fixes the value
     (the mockup prints "Fixed at 8.33%" and "1× – 3×"); on Overtime Pay also `startsAfterMin` to
     `startsAfterMax` hours (the mockup adds " · starts after 0–4 h"), which no other value has. The limits are
     left out only when the component isn't found in the period's version (then `breakable` is `false`): show "—".
   - **Lock break:** "Can be broken" when `breakable` is `true`: a company choice of the version, never Festival
     Pay. A lock break starts from the last period, so read `breakable` there.
5. Optional: the saved quote (`quoteSnapshot`, a saved cost-preview quote) shown read-only like the cost card.
   Never recompute it. A `MOVE` or `LOCK_BREAK` period saves the quote of its new terms too (the mockup titles it
   "Quote saved with this change").
6. **Card "Change the pay terms"** (step 2e; Super Admin only, hidden for other admins): the buttons "Break a lock…"
   and "Move to a newer version…", with a short description. The mockup's description is suggested copy.

#### Move to a newer version (step 2e)

Preview: `POST /api/v1/admin/payroll/vacancies/pay-terms/move/preview`. Save:
`POST /api/v1/admin/payroll/vacancies/pay-terms/move`. Both take `MovePayTermsRequest`:

| Field in the dialog | Sends | Notes |
|---|---|---|
| Which vacancies? | `scope`: `VACANCY` ("Only this vacancy") or `TYPE` ("Every running {Type} vacancy, with or without workers") | `VACANCY` also sends `vacancyId`; `TYPE` leaves it out. Anything else gives 400 `Send vacancyId for scope VACANCY, and none for scope TYPE.` |
| Move to | `payStructureVersionId` | Offer the `ACTIVE` versions of the vacancy's type whose `versionNo` is higher than the last period's, from the Pay Structure's version list (`GET /api/v1/admin/payroll/pay-structures/{id}/versions`, with the `id` of the vacancy's type from `GET /api/v1/admin/payroll/pay-structures`) **(recommendation)**. With none, say so and point to Pay Structures, as the mockup does |
| From (the first day of the new terms) | `effectiveFrom` | Tomorrow (IST) or later, after the start of the vacancy's latest period, and not before the version's own `effectiveFrom`. Set the date input's minimum to the latest of the three **(recommendation)**; the server checks them all |
| Reason (needed to save, not to preview; never emailed) | `reason` | Up to 500 characters. Saved with the change and shown on the new period, never sent to companies |

Buttons: Cancel, "Preview impact" (the preview) and "Move" (primary: the save). The save doesn't need a preview
first.

**Which values the vacancy keeps** (AW-1, "keep real choices"): a value the company really chose (it differs from
the old version's default) stays when the new version still lets the company set it, in the same unit and inside the
new limits. Otherwise the new version's default applies. Overtime Pay's "starts after" hours follow the same rule on
their own. The preview lists every value that changes, with its reason (`valueChanges[]`, 4.3).

#### Break a lock (step 2e)

Preview: `POST /api/v1/admin/payroll/vacancies/{vacancyId}/pay-terms/break-lock/preview`. Save:
`POST /api/v1/admin/payroll/vacancies/{vacancyId}/pay-terms/break-lock`. Both take `BreakLockRequest`:

| Field in the dialog | Sends | Notes |
|---|---|---|
| Value | `values[i].componentId` | Offer only the values with `breakable: true` on the last period. One lock break sets 1 to 20 values (one new period). Send only the values that change: every other value stays as it is |
| New value | `values[i].value` | 0 or more, at most 4 decimals, from `companyMin` to `companyMax`. For an Overtime Pay whose multiplier is fixed but whose hours the company may set, send the current value |
| Overtime starts after | `values[i].startsAfterHours` | Overtime Pay only, optional: a whole number from `startsAfterMin` to `startsAfterMax`. Leave it out to keep the current hours |
| From (the first day of the new values) | `effectiveFrom` | Tomorrow (IST) or later, and after the start of the vacancy's latest period |
| Reason (needed to save, not to preview; never emailed) | `reason` | As for Move |

Buttons: Cancel, "Preview impact" and "Break the lock" (danger). The vacancy stays on its version: to go outside
its limits, activate a new Pay Structure version and move the vacancy.

#### The preview (both dialogs)

The answer (`PayChangePreviewResponse`) saves nothing and never blocks the save. Show it under the form, in this order
(the mockup's layout):

1. A heading such as "Impact preview · move to Daily v2 (scope TYPE) from 06-Jan-2027", or "Impact preview · lock
   break from …" (frontend text from `target` and `effectiveFrom`) **(recommendation)**.
2. **The impact box** (P8a) from `impact`, counted over the vacancies that would change: "Counted for {countedOn}",
   `vacancies`, `workers`, `companies`, `scope` as sent, the "who is told" line (`companiesNotified` is always
   `true` here), `topCompanies[]` and `notes[]`. It has no money block of its own and no `alreadyCredited`.
3. **Money per day** from `money`: "Companies' bills change by (GST included)" `companyBillChangePerDay` and
   "Workers' wages change by" `workerWagesChangePerDay`, signed, 2 decimals (3.2), "—" when left out (no vacancy
   was quoted); "Worked out for {vacanciesQuoted} vacancies" and, when it isn't 0, "{vacanciesNotQuoted} left out";
   then `money.notes[]` as sent. The wages figure counts only the pay lines the Pay Structure counts as wages, not
   in-hand pay, and a per-event pay such as Overtime Pay isn't in either figure (a note says so).
4. **Vacancies:** "{toChange} to change · {skipped} skipped · {workersToNotify} workers to tell", then each
   `skippedByReason[]` as "{label}: {count}" (4.3). Then the rows of `vacancies[]` (the changing ones first, then the
   skipped ones, each by vacancy code; at most 200): Vacancy `vacancyCode`, Company `companyName`, Workers
   `workers`, Version "v{fromVersionNo} → v{toVersionNo}", and Outcome: the `outcome` badge (2.6), with the
   `skipText` after "Skipped"; under it each `valueChanges[]` entry as "{name}: {before} → {after} {unitLabel}
   ({reason label})" ("none" for a missing `before` or `after`; with a new unit, `unitLabelBefore` after `before`),
   then `blocks[]` in red boxes and `warnings[]` in yellow boxes. When `vacanciesCut` is `true`, add a muted line
   that only the first 200 are listed **(recommendation)**: the counts still cover every vacancy.
5. **Notes:** `notes[]` as sent: `Saving runs every check again and saves only the vacancies that still pass.` and
   `Workers aren't messaged yet (no worker app or SMS template): saving records the workers to tell.`

Preview again after any change to the form: the rows follow the date and the version.

#### Saving (step 2e)

- The save sends the same body, with `reason`. It runs every check again and saves only the vacancies that still
  pass, so its answer can differ from the preview's. One save is one transaction.
- The answer (`PayChangeResultView`) has no `message`, `impact` or `money`: `changeId`, `kind`, `scope`,
  `effectiveFrom`, `changed`, `skipped`, `skippedByReason[]`, `vacancies[]`, `vacanciesCut`, `companiesToNotify`,
  `workersToNotify` and `notes[]`. Close the dialog, reload the pay terms, and show a frontend line followed by the
  `notes[]` as sent, for example the mockup's toast "Moved 3 vacancies to Daily v2 from 06-Jan-2027 (1 skipped). …"
  **(recommendation)**.
- `notes[]`, as sent: first `Company owners are emailed about the change and reminded 3 days before 06-Jan-2027.`,
  or for a date within the reminder window `Company owners are emailed about the change. It starts within 3 days, so
  no reminder follows.`, or while the server's change-notice switch is off `Company owners aren't emailed: change
  notices are switched off.`; then `Workers aren't messaged yet: 8 workers are recorded to tell.` (`1 worker is`).

#### A saved change, and its cancel (step 2e)

- **"View change"** opens `GET /api/v1/admin/payroll/vacancies/pay-terms/changes/{changeId}` (`PayChangeView`,
  Super Admin only) in a dialog: What (`kind` and `scope`, and for a move "{vacancyType label} v{versionNo}"), From
  `effectiveFrom`, Reason `reason`, By `changedBy.name`, When `createdAt` (IST), "{vacanciesChanged} changed,
  {vacanciesSkipped} skipped, {workersToNotify} workers to tell", and Status: the `status` badge (2.6), plus
  `cancelledAt`, `cancelledBy.name` and `cancelReason` on a `CANCELLED` change. Then `details.changed[]`
  (`vacancyCode`, "v{fromVersionNo} → v{toVersionNo}", `workers`, `valueChanges`, `warnings`) and
  `details.skipped[]` (`vacancyCode` and its `text`). `details` lists every vacancy, even past the 200 a preview
  lists.
- There is no list of changes. A `changeId` comes from a period, from a save's answer, or from a change notice's
  `sourceId` (P8c). A cancel deletes the change's periods, so afterwards only the change notices name it.
- **"Cancel this change"** (danger), only while `status` is `SAVED` and `effectiveFrom` is after today
  **(recommendation)**: a required textarea "Why cancel it?" (up to 500 characters), then
  `POST /api/v1/admin/payroll/vacancies/pay-terms/changes/{changeId}/cancel` `{reason}`. The answer is the change,
  now `CANCELLED`, with no `message`: toast (frontend text) "Pay terms change cancelled. It never took effect; the
  companies told about it are emailed that it is withdrawn." and reload the pay terms. The change's periods are
  deleted (they never paid anything), so each vacancy's earlier period runs on; the companies told about it get a
  `WITHDRAWN` notice.
- Once the date has come, show "It has started, so it can't be cancelled: make a new change instead." instead of
  the button **(recommendation)**.

#### States and texts

Each text as sent: a field error under its input, one without a field in the red box (3.5). 422
`BUSINESS_RULE_VIOLATION` unless noted.

- 404 `This vacancy has no pay terms: it is not published, or it doesn't exist.`: show it as a state ("No pay terms
  yet: the vacancy isn't published.") **(recommendation)**. The move (`VACANCY`) and the lock break answer it too.
- **400 first (Bean Validation, `Request validation failed`):** `scope`, `payStructureVersionId`, `effectiveFrom`,
  `values[i].componentId` or `values[i].value` missing: `must not be null`; `values` missing or empty: `must not be
  empty`; more than 20 values: `size must be between 0 and 20`; a value below 0: `must be greater than or equal to
  0`; a value with more than 15 digits before the decimal point or 20 after it: `Must have at most 15 digits before
  the decimal point and 20 after it.`; hours outside 0 to 24: `must be greater than or equal to 0` or `must be less than or equal to 24`; `reason`
  over 500 characters: `size must be between 0 and 500`.
- **The date** (`effectiveFrom`, previews too): `Pick a date from tomorrow (28-Dec-2026) or later: a pay terms change
  never starts today or earlier.` A save that runs past midnight: `It is now 28-Dec-2026: pick a date from tomorrow
  (29-Dec-2026) or later.`
- **The save's reason** (`reason`): `Enter a reason: it is saved with the change.` With the date problem as well,
  the message is `The change has 2 problems. Fix them and try again.`
- **The version** (Move): 404 `No Pay Structure version {id}.`; on `payStructureVersionId` `Daily version 3 is a
  draft: activate it first.`; on `effectiveFrom` `Daily version 2 starts on 01-Apr-2027: pick that date or later.`
- **The vacancy** (Move `VACANCY`, Break a lock): `This vacancy isn't running on 01-Apr-2027: it ends before then, or
  it is no longer published.` (no field).
- **Skips** (a preview's `SKIP` row, with its `skipText`): `It has no locked pay terms.`, `It isn't running any
  more.`, `Its pay terms use another Pay Structure.`, `Its pay terms start on 05-Apr-2027: pick a later date.`, `A
  change from 01-Apr-2027 is already saved: pick a later date, or cancel that change first.`, `Already on Daily
  version 2.`, `On version 3, newer than 2.` and, at save, `Its pay terms changed while saving.` A `BLOCKED` row's
  text is its blocks joined with `; `, a `QUOTE_REFUSED` row's the quote's refusal. A one-vacancy save (Move
  `VACANCY`, Break a lock) refuses with the skip's text instead: on `effectiveFrom` for the two date skips, on
  `payStructureVersionId` for the two version texts and `Its pay terms use another Pay Structure.`; for blocks, one
  entry per block without a field, and with two or more the message `The change can't be saved: 2 problems. Fix them
  and try again.`; any other skip as the message alone.
- **A TYPE save with nothing to move:** `Nothing to move: no Daily vacancy is running on 01-Apr-2027.`, `Nothing to
  move: the one running Daily vacancy can't move to version 2 from 01-Apr-2027.` or `Nothing to move: none of the 3
  running Daily vacancies can move to version 2 from 01-Apr-2027.`, then one line per skip reason, without a field,
  such as `3 vacancies with a change already saved from 01-Apr-2027 or later.` The other endings: `no longer
  running`, `with no pay terms`, `already on version 2 or a newer one`, `on another Pay Structure`, `with pay terms
  starting on or after 01-Apr-2027`, `blocked by a check on the new terms`, `that can't be quoted on the new terms`
  and `changed while saving`.
- **409 `CONFLICT`** (a save): `The vacancy's pay terms changed while you were saving. Preview again.`, or for a TYPE
  move with no vacancy left, `Every vacancy's pay terms changed while you were saving. Preview again.` Reload the pay
  terms and preview again.
- **The lock break's values** (on `values[i].componentId`, `values[i].value` or `values[i].startsAfterHours`, the
  preview too; several give `The lock break has 2 problems. Fix them and try again.`):
  - component: `{componentId} is not on this vacancy's Pay Structure.`, `{name} can't be set for one vacancy: only
    company choices outside the Pay Rate Breakup can (see "breakable" in the vacancy's pay terms).`, `{name} is
    switched off in this vacancy's Pay Structure version, so it can't be set.`, `{name} is sent twice.`, `Festival
    Pay isn't set on a vacancy: each company festival sets its own multiplier (Payroll → Festivals).` (since step 2f)
    and `{name} is fixed by the Pay Structure,
    so it can't be changed for one vacancy.`
  - value: `{name} can have at most 4 decimals.`, `{name} is fixed at {value}.` (for example `Overtime Pay is fixed
    at 2×.`), `{name} must be between {min} and {max}. To go outside them, activate a new Pay Structure version and
    move the vacancy.` (for example `Overtime Pay must be between 1× and 3×. To go outside them, …`) and `That is the
    current value.`
  - hours: `Only Overtime Pay has “starts after” hours.`, `Overtime must start after 0 to 4 hours.` and `Overtime
    starts after 1 h, fixed by the Pay Structure.`
  - New terms that can't be quoted: the quote's own refusal, as for the cost preview (P5).
- **Blocks** (red; a TYPE move skips the vacancy, a one-vacancy save is refused): the quote's own (a legal limit,
  overtime allowed without an Overtime Pay, overtime out of reach); a minimum-wage failure that the change causes;
  the gross pay cap while `GROSS_PAY_CAP_ENFORCEMENT` is `BLOCK`: `Gross pay per day ({x}) exceeds this designation's
  maximum daily gross pay cap ({cap}).`; with no value for that setting, the same text and `No value for “Gross pay
  cap enforcement” on 01-Apr-2027.`; and `This vacancy's designation can't be found, so its gross pay cap can't be
  checked.`
- **Warnings** (yellow, never block): the quote's own; `Its current terms are already below the minimum wage on
  01-Apr-2027, so this isn't refused: the automatic top-up pays its workers the difference. Raise the pay rate to
  clear it.`; the gross pay cap text followed by ` Allowed because GROSS_PAY_CAP_ENFORCEMENT is WARN.`; then one per
  value that may lower pay for the vacancy's current workers: `This lowers {name} for the vacancy's current workers:
  2.5 → 2 (×).`, `This lowers pay for the vacancy's current workers: {name} starts after 2 h instead of 1 h.`, `This
  may lower pay for the vacancy's current workers: {name} is dropped.` and `This may change {name} for the vacancy's
  current workers: its unit changes, {before} {unitLabelBefore} → {after} {unitLabel}.` The first and the last end
  with `, and it starts after 2 h instead of 1 h` before the full stop when Overtime's hours go up too.
- **Cancel**, in this order: `Enter a reason: it is saved with the change.` (checked before the change is looked
  up); 404 `No pay terms change {changeId}.`; `This change is already cancelled.`; `This change started on
  01-Apr-2027, so it can't be cancelled: make a new change instead.`; `A later change is saved for VAC0000123:
  cancel it first.` (up to 10 vacancy codes, then ` and N more`).

#### Differs from the mockup

- The mockup's "Break a lock…" sets one value; the API takes 1 to 20 in one lock break, each with an optional
  `startsAfterHours`. The mockup keeps no per-vacancy Overtime hours: it never sends them, and its "Overtime starts
  after" column shows the version's default.
- The mockup works out its previews, skips and money in the browser (1.6), and its other running Daily vacancies
  (VAC0000043 to VAC0000045) are demo data. In the app every preview, refusal and figure comes from the API.
- The toasts after "Move", "Break the lock" and "Cancel this change" are suggested frontend texts; only the save's
  `notes[]` come from the API.
- The mockup works out each period's To and Status from its own dates; the app shows `effectiveTo` and `status` as
  sent.
- A server before V89 leaves out `effectiveTo`, `status`, `changeId`, the limits and `breakable`: show "—" for a
  missing field rather than an error **(recommendation)**. The old way to show the limits (reading the version's
  `limitsText`, which needs `payroll.setup_view`) is no longer needed from V89.

#### Known limits (step 2e)

- Workers are recorded, not messaged (there is no worker app or SMS template yet), and no endpoint lists the workers
  recorded to tell: show only the counts (`workersToNotify`, and `workers` per vacancy).
- Pay that goes down for a vacancy's current workers is only warned about (plan §17 item 45 waits for the lawyer).
- Festival Pay is never set per vacancy: each company festival sets its own multiplier (step 2f, P9). It is never
  `breakable`.
- A vacancy shortened or cancelled after a change keeps its future period, unused.
- The money is per day only (how many days each vacancy still runs isn't worked out), for at most 200 vacancies.
  A per-event pay (Overtime Pay, Week-off Work Pay, Festival Pay, Cancellation Compensation, or an Other Extra Pay
  paid for one of those events) and a Piece Rate vacancy are not in the figures, and `money.notes[]` says so.

---

### P7. Payslip (`slip`)

**Badge:** Live on Azure dev as an admin screen (the worker's own payslip: Coming later (portal)).
**Route:** `/admin/payroll/reports`, tab "Pay slip" (see S8).
**Permission:** `payroll.view_reports`.
**Call:** `GET /api/v1/admin/payroll/reports/payslip?workerId=&month=` (both required; `month` is the
**payroll month**, `yyyy-MM`).

#### Layout (one card, max 880px wide like the mockup)

1. **Header:** "ATW pay slip · Payroll month {month as 'December 2026'}"; the month picker's label is "Payroll
   month (credits paid in it)" (S8); a
   muted line "{workerName} · Worker code {workerCode}".
2. **"Earnings"** (`.minihead`): `earnings[]` grouped by `section` (`tr.sec` rows; already in Pay Structure order;
   `name` is the payslip name). A line with `goesTo == FUND` gets "(into the fund)"; the other Benefits lines get
   "(paid with each credit)". Then "Gross earnings" = `totalGross` (`tr.total`).
   - **Month-end adjustment rows (new in step 2b; Month days Fixed only):** after every component row (`lineKind`
     `COMPONENT`), `earnings[]` can end with rows whose `lineKind` is `MONTH_END_ADJUSTMENT`: one per month adjusted,
     oldest first, named by the server after that month, e.g. `Month-end adjustment (Oct 2026)`. `workMonth` holds
     the month too: it is earlier than the slip's month for a difference posted after that month was released. No
     `payComponentId` or `kind`; two assignments adjusting the same month share one row. Their `section` is
     `PAY_RATE_BREAKUP` (`goesTo` `WALLET`), but show them as sent, after the last section's rows and just above
     "Gross earnings", not inside that group **(recommendation)**.
     The amount is signed, either way (3.2), and rounded half-up to the paisa (rule P, step 2c): Example 4 (₹20,000,
     a 31-day month, 2 unpaid absences, Fixed 26) shows −₹248.14 here, as its credit does (S5: 2 decimals of
     −248.138958; −₹248.13 before step 2c). `totalGross` and every total already include these rows.
3. **"Deductions"** (`.minihead`): `deductions[]` (`payslipName`, `reason` as `.formula`, `amount` shown as a
   negative), then `workerStatutory[]` (`name`, `amount` as a negative). Then "Total deductions" =
   `totalDeductions`, "Total worker statutory" = `totalWorkerStatutory`, "Into the Bonus and EL funds" =
   `totalToFunds` (only when it isn't 0), and **"Net to wallet"** = `totalNet` (`tr.total`). Under it, two small
   rows (step 1i): "of which Pending" = `totalPendingNet` (Salary pay waiting for its month's release) and "of which
   Released" = `totalReleasedNet`. Each is its own month figure rounded up to the paisa, so together they can differ
   from `totalNet` by a paisa, and until "Close fully" by the round off too (step 2c, P10): show them as sent. "Released" moves no money by itself: since wallet v1 it is what the worker can withdraw. When
   `toRecover` isn't `0.00`, a third small row in red: "To recover" = `toRecover` (sent as a positive amount; show
   it without a minus sign), with the note "Pay already released that is owed back. It is already counted in
   Released, so it lowers what the worker can withdraw." **(recommendation for the note)**. **New in step 2a-2.** Since
   step 2b it also holds a month-end adjustment that is to recover (2.6, S5 detail item 3).
4. **"Paid by the company, for information"** (`.minihead`; decided 24 Dec: show it): `companyStatutory[]` (`name`,
   `amount`), Gratuity included, with the `.formula` note "accrued for the worker, paid only on exit after
   eligibility" on the Gratuity line (`categoryCode == GRATUITY`). Then "Total" = `totalCompanyStatutory`
   (`tr.total`). The company pays it; it is never taken from the worker and never part of the worker's totals. The
   mockup's note says the same.
5. **"Corrections"** (`.minihead`; **new in step 2a-2**, plan `docs/payroll-redesign-plan.md` §18 AS-23): only when
   `corrections[]` isn't empty. One row per correction credit paid this month, in the order sent (by work date):
   "Corrected day" `workDate` (it can be in an earlier month), the credit corrected (`correctedCreditType`, labels
   in 4.3), "What changed" `changeSummary` (times already in IST; it can be empty), "Reason" `reason`, the signed
   changes `grossChange`, `workerStatutoryChange` and `netChange` (6 decimals: 2 on screen, the exact value in the
   tooltip, 3.2), the `status` badge, and "To recover" (2.6) when `toRecover`. Like the slip, the block spans every
   company. A muted note under it: "Already included in the totals above." **(recommendation)**. Never add these
   rows to the totals again. Month-end adjustments aren't corrections: they are never in this block.
6. **"Credits in this payslip"** (collapsed): `lineItems[]` with the S5 columns (correction credits included, with
   the type Correction, and since step 2b month-end adjustments, with the type Month-end adjustment). Never re-add
   them into the totals.

#### States

- Payable credits are `PENDING` and `RELEASED` (step 1i); `HELD` and `FORFEITED` are left out.
- No payable credits: 200 with every total `0` and empty lists. Show "No pay in this payroll month." instead of the
  empty payslip (the setup mockup's text) **(recommendation)**.
- Unknown worker: 404. Missing inputs: 400 `Missing parameter 'workerId'` / `Missing parameter 'month'`.
- No correction this month: `corrections` is an empty list: hide the block. Hide the "To recover" row whenever
  `toRecover` is `0.00` (since step 2b it can be above 0 with no correction: a month-end adjustment).

#### Differs from the mockup

The setup mockup v3.5 has no "Corrections" block and no "To recover" row (step 2a-2): add them as above. The
operations mockup v1.2 has both on its pay slip tab, the same screen (`?shot=rep-slip-correction`). Neither mockup
has a month-end adjustment row (step 2b): add it as above. Keep these as the setup mockup has them:

- No UAN, vacancy type or Pay Structure version: a payslip spans every company and type the worker had credits under.
- No "Days at each company" block: the API has no per-company summary, and summing in the browser is not allowed
  (open question 9). The salary sheet (S8) gives per-company totals.
- One "Net to wallet" line, with "Net before rounding" and "Round off" above it since step 2c (P10). Each worker
  statutory row is rounded by its own rule (all to the paisa, half-up, for now), not to the rupee.

---

### P8. Impact previews, the minimum wage form and change notices (no mockup yet; new in step 2d)

**Badge:** Live on Azure dev since 27 Dec 2026 (V87, V88; revision 0000087). **No mockup yet**: build it with the
design kit (section 2). Azure dev serves all of it: build against Azure dev, or a local backend on V88.
**Parts:** P8a the impact box, shown by the statutory preview (P2), the Payroll Settings preview (P4) and the minimum
wage preview; P8b the minimum wage form and list (a masterdata screen); P8c the Change notices screen (new). Since
step 2e (on Azure dev since 27 Dec 2026, revision 0000089) the Move and Break a lock previews of the vacancy pay
terms show the impact box too, and their saves and cancels send change notices (P6).
**Permissions:** the impact box follows its preview (P2 and P4: Super Admin; the minimum wage preview:
`minimum_wage.create`, and a Super Admin for a late notice). Change notices: the list `payroll.setup_view`; a notice's
detail `payroll.setup_view` and `company.view` (it shows the owners' emails); read-only.
**Purpose:** before a statutory, Payroll Settings or minimum wage change is saved, show who it touches; after it is
saved, show which companies were emailed (plan `docs/payroll-redesign-plan.md` §18 AV; contract
[`docs/payroll-api.md`](payroll-api.md) "Changes in step 2d" and [`FRONTEND_HANDOVER.md`](../FRONTEND_HANDOVER.md)
1.6 and 10.3).

**How it works, in short.** A preview counts the running vacancies the change touches (published, ending on or after
the change's date), their workers assigned today and their companies, and estimates the money where that is cheap.
Saving the change emails the owner of each of those companies, a moment later in the background: a `CHANGE` notice
when it is saved, a `REMINDER` 3 days before it starts (a daily job at 09:00 IST; never for a late notice, nor for a
change saved inside those 3 days), and a `WITHDRAWN` notice when it is cancelled before its date. The Change notices
screen lists each round of emails and who got one. Nobody presses anything to send them, and nothing can resend
them. A server switch turns the notices off (the previews still work): `atw.payroll.change-notices.enabled` (env
var `ATW_CHANGE_NOTICES_ENABLED`), on by default, so Azure dev needs no setting for it. While it is off, no notice of
any kind is recorded or emailed and no reminder runs, and a change saved then is never told later. No API answer
shows the switch (Known limits).

#### P8a. The impact box

**Where:** inside the preview, under its own parts: P2 after the sample table, P4 after the `text` box and the
warnings, P8b after `changes[]` and the warnings. Since step 2e also the Move and Break a lock previews (P6), right
after the preview's heading, before its money and its rows. One shared component for all of them
**(recommendation)**.

**Data:** the preview's `impact`. The statutory and Payroll Settings previews always send it. The minimum wage
preview leaves it out only when the server's impact service is missing (not in a normal server): then hide the box.
The step 2e previews always send it, counted over the vacancies that would change, with `companiesNotified` always
`true`, no money block (their money is the preview's own `money`, P6) and no `alreadyCredited`; its `scope` reads
`The running vacancies whose pay terms this change moves or whose lock it breaks`. The previews send the same
fields:

| Field | What it is | Show |
|---|---|---|
| `countedOn` | The change's date: the counts are for that date | "Counted for {date}" |
| `scope` | Which vacancies count, in words, e.g. "Running Salary vacancies" | Muted, under the counts, as sent |
| `vacancies`, `workers`, `companies` | The running vacancies the change touches, their workers assigned today, their companies | Three figures in a row |
| `companiesNotified` | Whether saving emails the owners of those companies | One line (below) |
| `topCompanies[]` | Up to 10 companies, most workers first, then by name: `companyId`, `companyName`, `vacancies`, `workers` | A small table, in the order sent; hide it when empty |
| `statutoryMoney` | Statutory previews only, always sent there (left out elsewhere) | The money block (below) |
| `minimumWageMoney` | Minimum wage previews only, always sent there (left out elsewhere) | The money block (below) |
| `alreadyCredited` | Late government notices only (left out otherwise): the credits already made from the notice's date | A `.box.b-warn` with its `text` |
| `notes[]` | Caveats about the figures | A muted list at the end, as sent |

**Layout (recommendation):**

1. Title "Expected impact": the counts are a forecast from today's data, not a promise. Then the three figures and
   `scope`.
2. **Who is told** (`companiesNotified`):
   - `true`: "Saving emails the owner of each of these {companies} companies." With `companies` 0: "No company is
     emailed now." (A future change saved more than 3 days ahead still gets its reminder 3 days before its date, to
     any company affected by then.)
   - `false` (only the eight Payroll Settings that reach no running vacancy): "Saving emails no company." Every count
     is 0, `topCompanies` is empty, and `scope` already says that no notice is sent.
3. **Top companies:** Company (`companyName`; "(company not found)" comes as sent for a company that is gone),
   Vacancies, Workers. When `companies` is above 10, a muted line "The 10 with the most workers, of {companies}".
4. **Money, statutory** (`statutoryMoney`): "A month like {basedOn as 'November 2026'}: {credits} credits"
   (`basedOn` is the last full month; `from` and `to` are its first and last days), "Workers' statutory deductions
   change by" `workerDeductionChange`, and "Companies' statutory cost changes by" `companyCostChange`: signed
   amounts, 2 decimals (3.2). The server re-prices each row's statutory lines of that month (a late notice's
   `ARREARS` lines left out) from the rate they were worked out at to the row's rate before the change and to its
   new rate: the side that paid the row before gives up the first amount, and the side that pays it after takes on
   the second. Then "Not in these figures:" with `notEstimated[]` (hide when empty), for example `EDLI: no lines
   last month, so its change isn't in this figure.` for a row whose rate or payer changes (or that is switched off)
   but that had no line in that month. With no earlier version both figures are `0.00` and `notEstimated` says why.
5. **Money, minimum wage** (`minimumWageMoney`): "Vacancies below the new minimum wage" `vacanciesBelow` (with
   `workersBelow` workers), "Companies' bills change by, per day" `companyBillChangePerDay` (GST included), and
   "Workers' wages change by, per day" `workerWagesChangePerDay`, then "Worked out for {vacanciesQuoted} vacancies"
   and, when it isn't 0, "{vacanciesNotQuoted} left out". The two money figures are left out when they aren't worked
   out (no rate was in force before, or a later rate already starts by the quote date): show "—", and `notes[]` (its
   own list, shown under the block) says why. At most 200 vacancies are quoted, in vacancy code order. The quote
   date is the later of the change's date and today. Left out (counted in `vacanciesNotQuoted`, each reason in
   `notes[]`): a vacancy that ended before the quote date (a late notice can reach one; it isn't in `vacanciesBelow`
   and its workers aren't in `workersBelow`; note `1 vacancy ended before 26-Dec-2026: no change per day.`), Piece
   Rate while its minimum-wage top-up switch is Off, any vacancy after the first 200, and a vacancy whose quote is
   refused.
6. **Credits already made** (`alreadyCredited`): show `text` as sent, for example `310 credits already made for 25
   workers of 3 companies, from 01-Dec-2026 to 26-Dec-2026, were worked out with the old minimum wage. Nothing is
   posted automatically: staff settle them by hand.` A statutory late notice's text says instead that they `were
   worked out under the old rates; the late-notice warning says how they are settled.` (its arrears: S5c).
7. **Notes** (`notes[]`): as sent. The counts note reads `Counts are the vacancies published and running on or after
   01-Apr-2027 and the workers assigned to them today.`; the other says what the scope leaves out, for example `Only
   Salary vacancies use this setting, so only they are counted.` In the statutory preview the other says how the
   money is worked out: `The money is a monthly estimate from the category's statutory lines on every credit of
   01-Nov-2026 to 30-Nov-2026: each row's lines are scaled from the rate they were worked out at to the row's rate
   before this change and to its new rate; the side paying the row before the change gives up the first amount and
   the side paying it after takes on the second.`

Example, a Payroll Setting that reaches no vacancy (Trial max days, Salary):

```json
"impact": {
  "countedOn": "2027-01-01",
  "scope": "This setting is used only for new Pay Structures, new vacancies or internal checks: no running vacancy changes, and no notice is sent.",
  "vacancies": 0,
  "workers": 0,
  "companies": 0,
  "companiesNotified": false,
  "topCompanies": [],
  "notes": ["No running vacancy is counted, and saving the change emails no company."]
}
```

The minimum wage preview's full example is in [`FRONTEND_HANDOVER.md`](../FRONTEND_HANDOVER.md) 10.3.

**Rules:**

- Show every figure as sent. Never add up the top companies, turn a per-day figure into a month, or recompute a
  count from another field.
- Money: ₹ with the sign, 2 decimals (3.2). The dates inside `notes[]` and `alreadyCredited.text` read
  `01-Apr-2027`; the minimum wage texts (`changes[]`, `warnings[]`) read `1 Apr 2027`. Show both as sent.
- The box never blocks Save. Preview again after any change of the form: the counts follow the date.

#### P8b. The minimum wage form and list

**Where:** the existing masterdata minimum wage rates page of `atw-admin` (its route isn't in these docs). Base path
`/api/v1/admin/masterdata/minimum-wage-rates`. Read `minimum_wage.view`; create and preview `minimum_wage.create`
(a late notice also needs a Super Admin); switch off `minimum_wage.toggle_status`. The full contract, with every
error text: [`FRONTEND_HANDOVER.md`](../FRONTEND_HANDOVER.md) 10.3.

**The form** ("Add rate"):

| Field | Sent as | Notes |
|---|---|---|
| State | `stateId` | Required |
| Skill category | `skillCategoryId` | Required |
| Daily rate | `minDailyRate` | Required, above 0, at most 2 decimals |
| Effective from | `effectiveFrom` | Required. The date picker starts at tomorrow (IST). With "Late government notice" on: today or an earlier date only |
| Late government notice | `lateNotice` | A switch shown **only to a Super Admin** (the `superAdmin` flag, 3.6), off by default. Leave it out, or send `false`, otherwise. Anyone else who sends `true` gets the generic 403 (3.5) |
| Reason | `reason` | A textarea. Required with the late notice ("the government notification's number and date"); optional otherwise; at most 500 characters. The owners of the affected companies also see it in the change notice email (P8c) |

**Flow:**

1. "Preview impact" calls `POST /preview` with the same body (3.8). It runs every check of Save, so a refusal comes
   back here first (show it in the red box; 3.5).
2. Show `changes[0]` as the headline, for example `Minimum wage, Rajasthan · Skilled: ₹650.00 → ₹700.00 a day, from
   1 Apr 2027.` ("none" in place of the old rate when no rate was in force), then `warnings[]` in a `.box.b-warn`
   (they never block), then the impact box (P8a).
3. **The replaced rate (late notices only).** When a late notice's date already has an active rate, the preview has
   `replacesRateId`: saving switches that rate off and saves the new one in its place, and `warnings[]` says so: `It
   replaces the rate of ₹680.00 a day saved for the same date.` Keep the warnings in the order sent, and while
   `replacesRateId` is present name the button "Save and replace" **(recommendation)**. (A future date that already has
   an active rate is refused with 409 instead: switch the old rate off first.) Every late notice also has its own
   warning: `This is a late government notice: the new rate counts from 1 Dec 2026, a date that has already started.
   Credits already made from that date keep the old minimum wage; nothing is posted automatically, so staff settle them
   by hand.` When a later rate is already saved, a warning names the next one:
   `A later rate already starts on 1 Jun 2027: this one counts only until the day before.`, or, when that later rate
   is the same amount as the new one,
   `A later rate already starts on 1 Jun 2027 and is also ₹700.00 a day, so it would change nothing then: switch it
   off if it is no longer needed.`
4. "Save" calls `POST /` with the same body. Keep Save disabled until the current values were previewed, and preview
   again after any change **(recommendation)**.
5. The answer is the new rate, with **no `message`**. Toast (frontend text): "Minimum wage saved from {date}. The
   owners of the affected companies are emailed: see Change notices." (the second sentence only when the preview
   counted at least one company) **(recommendation)**. Re-fetch the list.

**The list** (`GET /`, paged; filters `stateIds`, `skillCategoryIds`, `statuses`; sort `effectiveFrom` (default,
newest first), `minDailyRate`, `status`, `createdAt`):

| Column | Binds to |
|---|---|
| State, Skill category | `stateName`, `skillCategoryName` |
| Daily rate | `minDailyRate` |
| From | `effectiveFrom` |
| Status | `status` badge: Active (success), Switched off (neutral) (2.6) |
| Late notice | a "Late notice" badge when `lateNotice` (2.6), with `reason` in its tooltip; for a late notice with `replacesRateId`, "Replaces an earlier rate of the same date" in the tooltip too **(recommendation)** |
| Reason | `reason` (left out when none) |

**Actions:**

| Action | When to offer it | Call |
|---|---|---|
| Switch off | Only on an `ACTIVE` rate whose `effectiveFrom` is after today (IST) | `POST /{id}/status` `{"status": "INACTIVE"}`. Confirm first: "Switch off this rate? It never takes effect, and the companies told about it get an email that it is withdrawn. A rate switched off stays off." **(recommendation)**. The answer is the rate, with no `message`: toast (frontend text) "Rate switched off." |
| Correct a rate that has started | Super Admin only, on an `ACTIVE` rate dated today or earlier | Open the form with the same state, category and date and the late-notice switch on **(recommendation)** |
| Switch off selected (bulk) | Rates that haven't started | `POST /bulk-status` `{"ids": [...], "status": "INACTIVE"}`. Show `successCount`, and each `failures[]` entry next to its row: `reason` is the refusal text or "Not found" |

- **Never offer "Switch on" or "Activate"** on a switched-off rate, single or bulk: the server refuses it with `A
  minimum wage that was switched off stays off. Create it again with a future date, or a Super Admin saves a late
  government notice.`
- A rate that has started can't be switched off: `A minimum wage that has already started can't be switched off: it
  is history for the days it covered. To correct it, a Super Admin saves a late government notice for the same
  date.`
- There is no edit and no delete.

#### P8c. Change notices (new)

**Route:** `/admin/payroll-setup/change-notices` (new), the last item of the "Payroll Setup" sidebar section
**(recommendation)**.
**Permission:** the list `payroll.setup_view`; the detail `payroll.setup_view` and `company.view` (it shows the
company owners' emails, which otherwise only the company screens show; 403 when either is missing). Read-only.
**Purpose:** see each round of emails about a statutory, Payroll Settings or minimum wage change (since step 2e
also a pay terms change of running vacancies, P6), and which companies were told, at which email and when.

**Layout:**

1. `h1` "Change notices" and `.sub` "Emails to company owners about payroll changes that touch their vacancies"
   **(recommendation)**.
2. **Filters:** Change (`sourceKind`) and Kind (`noticeKind`), each one value or all (each takes a single value, not
   a list; labels in 4.3).
3. **The table** in a card, paged (3.1; default newest first).

**Data:** `GET /api/v1/admin/payroll/change-notices?sourceKind=&noticeKind=&page=&size=&sort=` → a page. Sort by
`createdAt` (default, newest first), `effectiveFrom`, `completedAt` or `title`; any other field gives 400 `Cannot
sort by 'x'. Allowed fields: completedAt, createdAt, effectiveFrom, title`.

**Columns** (`ChangeNoticeResponse`; fields that don't apply are left out):

| Column | Binds to |
|---|---|
| Created | `createdAt` (IST) |
| Change | `title`, as sent: `Statutory change: ESIC`, `Payroll setting change: Month days` or `Minimum wage change: Rajasthan · Skilled`; since step 2e also `Pay terms change: Daily Pay Structure version 2` (a move) or `Pay terms change: VAC0000042` (a lock break); the `sourceKind` label (4.3) as a small muted tag |
| Kind | `noticeKind` badge (2.6, 4.3), plus a "Late notice" badge when `lateNotice` |
| From | `effectiveFrom`: the date the change starts (or was due to start) |
| Status | `status` badge: `PENDING` In progress (warning), `DONE` Done (success) (2.6) |
| Companies told | `companiesNotified`: the companies emailed |
| Summary | `lastSummary`, as sent ("—" while it is left out, before the first run ends) |
| Sent | `completedAt` (IST); left out while `PENDING` |

The row also carries `id` (for the detail) and `sourceId`, the changed row: a minimum wage rate's id
(`GET /api/v1/admin/masterdata/minimum-wage-rates/{id}`), a statutory category version's id or a Payroll Settings
row's id. No screen opens the last two by id, so don't link them **(recommendation)**. Since step 2e a
`VACANCY_PAY_CHANGE` notice's `sourceId` is a pay terms change: for a Super Admin, link it to the change view of P6
(`GET /api/v1/admin/payroll/vacancies/pay-terms/changes/{changeId}`, Super Admin only) **(recommendation)**.

**The detail** (a drawer from a row): `GET /api/v1/admin/payroll/change-notices/{id}` → the row's fields plus
`recipients[]`, by company name: Company `companyName` (its name when it was told), Email `email` (the owner's email
as it was then), Vacancies `vacancyCount` (its running vacancies the change touched), Queued `queuedAt` (IST). The
email is queued at that moment and sent right after: label the column "Queued", never "Delivered". An empty
`recipients` means nobody was emailed: `lastSummary` says why. The detail needs `company.view` too (the list shows
no email): offer the drawer only when the admin has both codes, and otherwise let the rows not open, with a title
such as "Who was told needs the company view permission" **(recommendation)**. Still handle a 403 (3.6).

**States and texts:**

- A notice is `PENDING` while it is going out; most finish in seconds. A run that failed for a company stays
  `PENDING`, and the server runs it again by itself: nothing to do on screen. A company is never emailed twice for
  one notice. A `REMINDER` left `PENDING` this way is finished by the next day's run while its change is still
  ahead; once the change starts, or is withdrawn, it is closed `DONE` with the companies it had told (the two
  `Closed: …` summaries below).
- `lastSummary` texts (as sent): `Queued 2 emails.`; `Queued 3 emails; 1 affected company has no active owner to
  email.`; parts `1 company was already told`, `1 failed and will be tried again` and `the change was withdrawn
  meanwhile, so no other company was told` join the same way (when the change was withdrawn meanwhile, a failure
  reads `1 failed`, without "and will be tried again": the notice is then `DONE`); `No running vacancy is affected:
  no company to tell.`; `No company had been told.` (a withdrawal of a change nobody was told about); `The change was
  cancelled before its notice went out.`; `The change was cancelled while its notice was going out; 2 companies had
  been told.`; and on a `REMINDER` closed unfinished, `Closed: the change was withdrawn before the reminder
  finished.` or `Closed: the change started before the reminder finished.`
- Who is emailed: the owner login of each affected company (an active company with an active owner). Staff logins
  are not emailed. A company with no such owner is counted in `lastSummary`, not in `recipients`.
- A `REMINDER` row appears on the day of the reminder (3 days before the change, at 09:00 IST) and goes to the
  companies the change touches that day. A `WITHDRAWN` row goes to the companies told before, at the emails they
  were told at, so its `recipients[].email` can be an older address.
- The email says (for support): the subject `Anytime Work: {title} from {date}` (the date like `1 Apr 2027`), with
  ` (late government notice)` after it for a late notice and `Reminder: ` or `Withdrawn: ` in front; then the change
  in words, the reason of a statutory or minimum wage change when one was saved (usually the government
  notification; a Payroll Settings change's reason is internal and never in the email), and the company's affected
  vacancy codes (the first 20, then "and N more"). A withdrawn email lists no vacancies and no reason: it opens `The
  change below, due from 1 Apr 2027, has been withdrawn. If a corrected change replaces it, you get a separate
  notice.` and closes `No action is needed.`
- A pay terms change's email (step 2e, P6) puts the change in these words. A move: `Your vacancies move to the Daily
  Pay Structure version 2.` and `Company values stay where version 2 still allows them; otherwise its defaults
  apply.` A lock break: one line per value, such as `Night Allowance: 30 → 45.5 (₹ per night shift)`, and for
  Overtime's hours a line such as `Overtime Pay starts after: 1 h → 2 h` (`none` for a missing value; `The company
  values of this vacancy change.` when there is no line). Its reason is never in the email.
- Empty: "No change notices yet." **(recommendation)**.
- Detail of an unknown id: 404 `Payroll change notice not found`.
- 403 without `payroll.setup_view`: hide the menu item. The detail also answers 403 without `company.view`: offer
  the drawer only with both codes (above).

#### Do not

- Offer "Resend", "Send now", "Run" or "Mark done": the server sends and retries by itself.
- Show an email as delivered, or total the figures across notices.
- Offer to edit the owner email here: it comes from the company's owner login, which can't be edited yet.

#### Known limits (step 2d)

- A designation's statutory switch and a new statutory category send no notice and have no impact box.
- A late minimum wage posts nothing: staff settle the credits already made by hand (automatic minimum-wage arrears
  are a later step, after the CA answers).
- A late statutory notice's preview shows the count of credits already made, not the arrears total: the arrears
  appear after the save (S5c).
- The counts are a forecast from today's vacancies and assignments, and a minimum wage reaches vacancies by today's
  skill category and address state.
- The money figures are estimates: the statutory one from last month's lines, each re-priced from the rate it was
  worked out at (a row whose rate or payer changes but that had no line last month isn't in it, and `notEstimated`
  names it), the minimum wage one from the vacancy cost quotes and their standard assumptions (a worker aged 30, ESIC
  eligible, a 30-day month), for at most 200 vacancies (plan §18 AV).
- The change-notice switch (`ATW_CHANGE_NOTICES_ENABLED`, P8 above) is server configuration and in no API answer. On
  a server where it is off, the previews' `companiesNotified` doesn't follow it (it can still say `true`) and the
  toasts' "are emailed" sentence would be wrong, but the Change notices list gets no row. It is on by default (Azure
  dev needs no setting for it). Step 2e's saves (P6) do follow it: their first note then reads `Company owners aren't
  emailed: change notices are switched off.`, while their previews still say `companiesNotified: true`.

---

### P9. Festivals (no mockup yet; new in step 2f)

**Badge:** New in step 2f, built and tested 29 Dec 2026 (V97), **on Azure dev since 30 Dec 2026, revision 0000094**.
**No mockup**: build it with the design kit (section 2).
**Route:** `/admin/payroll/festivals` **(recommendation)**.
**Permissions:** `payroll.view_festivals` to see the list and a festival; `payroll.manage_festivals` to add, change
and delete (it reads too). Neither is given to any role by the migration: a Super Admin grants them in Roles. Without
`payroll.manage_festivals`, hide Add, Change and Delete.
**Purpose:** each company's festival days. A worked festival pays the day plus Festival Pay; a Salary worker is paid
it whether or not they come; other workers have a day off (no absence). The company owner is emailed on every add,
change and delete (contract [`docs/payroll-api.md`](payroll-api.md) §6.16; plan §18 AY).

#### Layout

1. **Company picker** at the top (required: a calendar is per company), then filters: From and To dates, Status
   (Active by default **(recommendation)**, Deleted, All).
2. **Table** (`GET /api/v1/admin/payroll/festivals?companyId=&from=&to=&status=&page=&size=&sort=festivalDate,asc`):

| Column | Field |
|---|---|
| Date | `date`, `dd-MMM-yyyy` with the weekday (3.3) |
| Festival | `name` |
| Festival Pay | `multiplier` + "×" (up to 4 decimals, trailing zeros dropped: `2×`, `2.5×`) |
| Covers | `scope`: "All vacancies"; "{n} addresses" (`siteIds.length`); "{n} vacancies" (`vacancyIds.length`) |
| Status | `status` (Deleted in the danger colour, with `deletedBy.name` and `deletedAt` in the tooltip) |
| Added by | `createdBy.name`, `createdAt` |
| Actions | Change and Delete, only when `editable` is `true` and the admin has `payroll.manage_festivals` |

3. **Row click** opens the detail drawer (`GET /{id}`): the festival, **Covered vacancies** (`coveredVacancies`: code,
   dates, `activeWorkers`, the Festival Pay limits "1× to 2×", or "No Festival Pay" when `festivalPayActive` is
   `false`) and **History** (`history`, oldest first: action, date, `title`, each of `lines` as a bullet, who and
   when; this is what the owner's email said).

#### The Add / Change dialog

| Field | Request field | Notes |
|---|---|---|
| Company | `companyId` | Preset from the picker; read-only on Change (a festival can't move to another company) |
| Date | `date` | A date picker that starts tomorrow (India time); earlier dates disabled |
| Name | `name` | 1 to 80 characters |
| Festival Pay | `multiplier` | A number, at least 1, up to 4 decimals, suffix "×". Help text: "Work that day pays the day × this. 1× means no extra." **(recommendation)** |
| Covers | `scope` | Radio: All vacancies (`ALL`), Vacancies at chosen addresses (`SITE`), Chosen vacancies (`VACANCY`) |
| Addresses | `siteIds` | `SITE` only: multi-select of the company's addresses (the company's address list). Send `[]` otherwise |
| Vacancies | `vacancyIds` | `VACANCY` only: multi-select of the company's published vacancies that run on the date. Send `[]` otherwise |

- **Save:** `POST /` (Add) or `PUT /{id}` (Change). On success show a toast, then the answer's `coveredVacancies`
  (how many vacancies and active workers it covers) and each of `warnings` as a warning line (for example a covered
  vacancy whose Festival Pay is switched off: Salary workers are still paid the day, but nobody gets the extra).
  `changed: false` on a Change means nothing differed: toast "No change" **(recommendation)**, no email went out.
- **Refusals** (422): put each `fieldErrors[]` entry on its field (`multiplier`, `date`, `scope`, `siteIds[0]`,
  `vacancyIds[1]`, …) and show `message` at the top. Show the server's text as it is (3.4): it names the vacancies
  whose limits the multiplier is outside, or the festival it overlaps.
- **Delete:** a confirm dialog "Delete {name} on {date}? That day becomes an ordinary working day, and the company
  owner is emailed." **(recommendation)**, then `DELETE /{id}`.

#### States

- A festival dated today or earlier is locked: no Change or Delete (`editable` is `false`). A 422 "… is locked from its
  date (India time)." can still come if the date passed while the dialog was open: show it and reload.
- The email goes out a moment later in the background; the Change notices screen (P8c) lists it with source
  `FESTIVAL`. On a server where change notices are switched off, no email or notice is made.
- Empty list: "No festivals for this company yet." **(recommendation)**.

#### Do not

- Compute Festival Pay amounts on the screen: payroll works them out per day (S5).
- Let the admin set a multiplier "for a vacancy": the festival is the only place.
- Offer festivals for a past date or edit a deleted one.

---

### P10. Month-end rounding on the reports and month close (no new mockup; new in step 2c)

Plan §18 AZ; contract `docs/payroll-api.md` §3, §6.4, §6.5. Built and tested 30 Dec 2026 (V98), **on Azure dev since 30 Dec 2026, revision 0000096**.

**What the admin sees, in plain words.** Each worker's month at each company is rounded once. The earnings rows are
each rounded to the paisa, and one row (Balance of Pay Rate, else Basic) takes the leftover paisa so they add up to the
gross. The net goes up to the next rupee, and the difference is its own line, "Round off". ATW pays that difference.
Until the month is fully closed the figures are "Provisional" (worked out live); "Close fully" freezes them.

*Example:* Basic 1,250.00, HRA 625.00, Conveyance 458.37, Bonus 104.13, EL 62.50 → Gross 2,500.00; Employee PF 150.00,
Employee ESIC 9.38; **Net before rounding 2,340.62, Round off +0.38, Net to wallet 2,341.00**.

#### Pay slip and salary sheet

- Under the deductions block: "Net before rounding" = `netBeforeRounding`, "Round off" = `roundOff` (with its sign),
  then "Net to wallet" = `totalNet` (`tr.total`). Leave both rows out only when the fields are absent (on a pay slip
  that happens only when every company's month closed before step 2c; a slip mixing such a company with a `FINAL`
  one is badged "Closed before rounding" yet still sends them). Never decide it from `figuresStatus`.
- A badge by the title: "Provisional" while `figuresStatus` is `PROVISIONAL`, nothing (or "Final") when `FINAL`,
  "Closed before rounding" when `CLOSED_BEFORE_ROUNDING` **(recommendation)**.
- The pay slip covers every company: when `companies[]` has two or more entries, show a small "By company" table:
  company, gross, net before rounding, round off, net, badge. The slip's totals are their sums.
- "of which Pending" and "of which Released" are the money credited. Until "Close fully" they leave out the round off,
  so they don't add up to the net: show them as sent, with no warning.

#### ECR / ESIC file

- A "Provisional" badge per row while `figuresStatus` is `PROVISIONAL`. The amounts add up the salary sheet's
  rounded statutory rows; the wages are rounded half-up to the paisa.

#### Month close

- "Close fully" does more now (same button, same rules): it freezes every worker's figures and posts the rounding
  credits. Its confirm text: "Close fully freezes this month's pay slips, salary sheet and ECR file and pays each
  worker's round off. It can't be undone." **(recommendation)**.
- After it, and on a `FINAL` month, show the `rounding` summary: "42 workers' months frozen · round off ₹21.37 · 41
  rounding credits (₹21.368125), paid by ATW". A month fully closed before step 2c shows no summary.

#### Credits and earning calendar

- A `ROUNDING` credit ("Rounding") is dated the month's last day, `RELEASED`, with no lines; it can be negative (a
  few thousandths) and then counts as "to recover". In the calendar it sits after the day's other rows.

#### Payroll Settings

- "Month-end net rounding" (Billing group): Up to the rupee (default) or Paisa, from a 1st only. Its change notice
  reaches every running vacancy, like Billing day.

#### Do not

- Recompute the round off, the net or the rows on the screen: show the server's figures.
- Show a Round off line for a month fully closed before step 2c.

---

### S1. Attendance approvals queue (`aq`)

**Badge:** Live on Azure dev.
**Route:** `/admin/attendance/approvals` (new). Sidebar: Attendance → "Approvals" with the pending count.
**Purpose:** decide everything a day waits for, in one place: manual entries, forgotten check-outs, late arrivals,
normal days in Manual mode, overtime, week-off work, Piece Rate units and, since step 2a-2, corrections of days
already credited to payroll.

#### Layout

1. `h1` "Attendance approvals" and `.sub`.
2. **Tabs:** "All", then one tab per subject (8 since step 2a-2, with `CORRECTION` "Corrections" last). Each tab
   shows a warning badge with its `pending` count and a danger badge with its `overdue` count.
3. **Filters (`.row` of `label.f` inputs):** Status (default `PENDING`), Company, Vacancy, Assignment, From and To
   (attendance dates), and "Overdue only" (enabled only while Status is `PENDING`).
4. **The table** in a card, with a selection column.
5. **A sticky bar** "Approve selected (N)" (primary).

#### Data

| UI | Call | Permission |
|---|---|---|
| Tab counts | `GET /api/v1/admin/attendance/approvals/summary?companyId&vacancyId&vacancyApplicationId` → `{pending, overdue, bySubject[{subject, pending, overdue}]}` (all 8 subjects, fixed order, `CORRECTION` last, zeros included) | `attendance.view` |
| List | `GET /api/v1/admin/attendance/approvals?status&subject&companyId&vacancyId&vacancyApplicationId&from&to&overdue&page&size&sort` | `attendance.view` |

- Default status `PENDING`; default sort oldest request first. Sort fields: `requestedAt`, `decidedAt`, `subject`,
  `status`.
- When several ids are sent, the most specific wins: assignment, then vacancy, then company.

#### Columns (`AttendanceApprovalQueueItemResponse`)

| Column | Binds to |
|---|---|
| Select | Only when `approval.status == PENDING` and `approval.subject` isn't `CORRECTION` (bulk approve refuses corrections) |
| Worker | `workerName`, with `workerCode` small and muted under it |
| Date | `attendanceDate` |
| Subject | `approval.subject` (labels in 4.3) |
| What was asked | `OVERTIME`: "{requestedMinutes} min recorded" (plus "{approvedMinutes} approved" once decided). `UNITS`: `requestedUnits` (plus `approvedUnits`). `MANUAL_ENTRY`: `enteredCheckInAt` – `enteredCheckOutAt`. `FORGOTTEN_CHECKOUT`: `checkInAt` → `checkOutAt`, with a "Pre-filled" badge when `checkOutPrefilled`. `CORRECTION`: see "Correction rows" below |
| The day now | `attendanceStatus` badge; `entryMethod`; `checkInAt`, `checkOutAt`, `overtimeMinutes`, `unitsCompleted` |
| Asked by, when | `approval.requestedBy.name` and `approval.requestedAt`. `requestedBy` is left out when the worker's punch or the system asked: show "System" for `FORGOTTEN_CHECKOUT` and "Worker's punch" for the others **(recommendation)** |
| Status | `approval.status` badge with the label and tone of 2.6 (`SYSTEM_APPROVED`: a success badge "System-approved"); "Overdue" when `approval.overdue`; "Replaced" when `approval.supersededAt` is set |
| Decided | `decidedBy.name`, `decidedAt`, `rejectReason`. For `SYSTEM_APPROVED`, `decidedBy` is `{"name": "System", "userType": "SYSTEM"}` with no `id` |
| Actions | Approve, Reject, Open day (S2). For a `CORRECTION`: "Review and approve" (the review dialog below), Reject, Open day |

#### Actions (permission `attendance.approve`)

| Action | Call | UI rule |
|---|---|---|
| Approve | `POST /api/v1/admin/attendance/approvals/{approvalId}/approve` | `OVERTIME`, `UNITS` and `FORGOTTEN_CHECKOUT` open a small dialog pre-filled with the recorded figure: `{approvedMinutes}` (1 to `requestedMinutes`), `{approvedUnits}` (0 to `requestedUnits`, at most 2 decimals; send `38.5`, not `38.500`), `{checkOutAt}` (between the check-in and the pre-filled check-out, which is the shift end or the moment the assignment ended; an IST date-time input). Other subjects send no body: ask for a confirmation. A `CORRECTION` is approved only through the review dialog below, with `{fingerprint}` |
| Reject | `POST .../approvals/{approvalId}/reject` `{reason}` | **Hide for `FORGOTTEN_CHECKOUT`** (it can never be rejected). Reason required, 1-500 characters after trimming |
| Bulk approve | `POST .../approvals/bulk-approve` `{approvalIds}` (1-200; each approved as it stands) | Never send a `CORRECTION`: each one fails with `A correction request is approved on its own, after reviewing its amounts: open it and approve it.` while the others still go through. Partial success is a normal 200 answer. Show "Approved {successCount}" and a `.box.b-warn` list of `failures[{id, reason}]`, mapped back to worker and date |
| Maker-checker | - | When `approval.requestedBy.id` equals the logged-in admin's id (`useEntityNames().meId`), hide Approve and Reject, except for `FORGOTTEN_CHECKOUT` (the admin who flagged it may approve it). For a `CORRECTION` this hides "Review and approve" and Reject from its maker. The server refuses anyway |

After every decision, re-fetch the list and the summary. The day's credit lands a moment later; the queue item has
no `credited` field.

#### Correction rows (`CORRECTION`, new in step 2a-2)

A correction request asks to change a day already credited to payroll (plan `docs/payroll-redesign-plan.md` §18
AS-44 to AS-58). Its maker sends it from S2 ("Correct this day"); a different admin decides it here. It holds
nothing: while it waits, the day stays paid as it was. The item's day fields (`attendanceStatus`, `checkInAt`,
`checkOutAt` and the rest) show the day as it stands now. The request itself is in `correction`, which every other
subject leaves out.

| UI | Binds to |
|---|---|
| What changes | `correction.prior` → `correction.corrected`: check-in and check-out (IST, to the minute), `units`, `overtimeMinutes`, and "Absent" when `absent`. Show only what differs, the old value struck through **(recommendation)**. `corrected.status` is left out (it is worked out at approval); `corrected.units` left out means the approved units are kept; `corrected.overtimeMinutes` is left out in Auto overtime mode (the times decide it) |
| Reason | `correction.reason` |
| Previewed amounts | `correction.previewGrossChange` and `correction.previewNetChange` (signed, 6 decimals; 3.2), labelled "Gross change (maker's preview)" and "Net change (maker's preview)" **(recommendation)**. The checker approves the amounts of a fresh preview, not these |
| Age | `correction.dayAgeDays` (whole days from the date to today, IST): "{n} days ago" **(recommendation)** |
| Paid in | Not on the item: it has no paid-in months and no `newCreditTypes`. The review dialog shows them from the checker's preview (open question 12) |
| Posted (once approved) | `correction.posted`: `changeSummary`, `grossChange`, `netChange`, "Self-approved" when `selfApproved`, `postedAt`, and per credit (`credits[]`): `correctedCreditType`, `payrollMonth`, `status`, `grossChange`, `netChange`, "To recover" (2.6) when `toRecover`. Left out while the request waits, and for a rejected, cancelled or replaced one |

- A pending correction counts in `pending` and `overdue` like any other request. Billing day never approves it (see
  below), so it stays until an admin decides it.
- A newer correction of the same day replaces a pending one: the old one becomes `CANCELLED`.

#### Approve a correction: the review dialog

1. "Review and approve" opens a dialog and calls
   `GET /api/v1/admin/attendance/approvals/{approvalId}/correction-preview` (`attendance.approve`; it writes
   nothing). It answers the same preview as the S2 dialog, worked out against the day as it stands now: `prior` →
   `corrected` (with `corrected.status`), `corrections[]`, `grossChange`, `netChange`, `paidInMonths`,
   `newCreditTypes`, `notCorrected`, `dayAgeDays` and a fresh `fingerprint`. `selfApproval.willSelfApprove` is
   always `false` here, with no `waitsBecause`: leave that part out.
2. Show it with the S2 preview layout, plus the request's `reason` and its maker (`approval.requestedBy.name`).
3. "Approve" sends `POST /api/v1/admin/attendance/approvals/{approvalId}/approve` `{fingerprint}` with this
   preview's `fingerprint`. Never send `correction.previewFingerprint` (the maker's), and send no `approvedMinutes`,
   `approvedUnits` or `checkOutAt` (400).
4. 200: the queue item, with `approval.status` `APPROVED` and `correction.posted`. The facts are written and the
   `CORRECTION` credits posted in that one call. Toast "Correction approved and posted." **(recommendation)**, then
   re-fetch the list and the summary (and the credits after a short wait, 3.9).
5. 409 `The amounts changed since they were reviewed (the month was released, or another change reached this day).
   Review the correction again.`: nothing was written. Show it in the dialog, fetch the preview again and let the
   checker approve the new amounts.
6. Reject stays the usual Reject (a reason, 1-500 characters). A rejected correction changes nothing else: the day
   keeps its credited facts and pay, and the request keeps your reason (`approval.rejectReason`).

- **A retry is safe** (plan `docs/payroll-redesign-plan.md` §18 AS-58): approving the day's current correction when
  it is already `APPROVED` or `SELF_APPROVED` answers 200 with the same item and its `correction.posted`, and writes
  nothing. After a network error, send the approve again. A rejected, cancelled or replaced one still gets the 422.
- An approved correction can add decided rows to the day: `UNITS` for changed units, and `OVERTIME` with the
  approved minutes in Manual overtime mode. On a newly worked week-off in Manual week-off mode it opens a
  `WEEK_OFF_WORK` request, which waits for a decision like any other (unless it is self-approved).

#### What the system opens and decides by itself (step 1h-4)

- **Billing day.** On the first night on or after Billing day (a Payroll Setting, seeded 5; the run is at 01:00
  India time), every request still `PENDING` on a day before the 1st of the current month is approved by the system,
  except correction requests: `status` `SYSTEM_APPROVED`, `decidedBy` System (no `id`), `decidedAt` that moment.
  Every other subject is approved as it stands: overtime with `approvedMinutes` = `requestedMinutes`, units with
  `approvedUnits` = `requestedUnits`, a forgotten check-out as pre-filled. No admin and no maker-checker is
  involved, and the decision is final like `APPROVED`. Example, Billing day 5: at 01:00 on 5 Jan everything still
  pending from 31 Dec or earlier is approved; a request about 3 Jan waits for 5 Feb. A request for an earlier month
  entered after that night also waits for the next Billing day. On a day already credited to payroll only overtime
  and week-off work are approved this way; anything else there stays pending. If a request fails unexpectedly, the
  month isn't marked done: the next night tries the ones still pending again (if they keep failing all month, the
  next month's Billing day does). A correction request is never approved by the system (plan
  `docs/payroll-redesign-plan.md` §18 AS-17, AS-57): it stays pending, and overdue after 24 hours, until an admin
  decides it.
- **Forgotten check-outs.** A job at 5 past every hour flags an open day once its check-out has closed. So within
  about an hour the day shows the pre-filled check-out and a pending `FORGOTTEN_CHECKOUT` request with no
  `requestedBy` ("System" in Asked by), without waiting for the worker's next check-in.
- Nothing to build for either: the rows arrive in the list with these values, and there is no endpoint to run the
  billing-day approvals by hand.
- **Azure dev:** the first nightly run after the 1h-4 deploy approves everything still pending from November 2026
  and earlier (all test data there), so expect many "System-approved" rows.

#### Server texts

- 404 `Attendance request not found`.
- 422 `This request is no longer waiting for a decision (it is APPROVED).` (the status varies).
- 422 `DAY_CREDITED` (new text in step 2a-2): `The shift of 5 Dec 2026 is already credited to payroll, so this
  request can't be decided any more: on a credited day only overtime, week-off work and correction requests can
  still be approved or rejected. To change anything else, send a correction request for the day.`
- 422 `You made this request, so a different admin must decide it.`
- 400 `approvedUnits doesn't apply to an OVERTIME request.` (the field and the subject vary) and `A MANUAL_ENTRY
  request is approved as it is: approvedMinutes, approvedUnits and checkOutAt don't apply.`
- 400 `approvedMinutes must be between 1 and the 120 minutes recorded; reject the overtime to pay none.` and
  `approvedUnits must be between 0 and the 40 units recorded.`
- 422 `A forgotten check-out must be between the check-in (09:05 on 5 Dec 2026) and the shift end (18:00 on 5 Dec
  2026).` (or `... and the moment the assignment ended (...)`).
- 422 `A forgotten check-out can't be rejected: approve it, moving the check-out earlier if the worker left before
  the shift end.`
- 422 `This day has a face-verified check-out (18:07 on 5 Dec 2026), so the worker was there and the manual entry
  can't be rejected. To correct its check-in, enter the day again without a check-out (the face check-out stays),
  then decide that entry.`
- Reject without a reason: 400 `Request validation failed` with a field error on `reason` (Bean Validation's
  default text, for example "must not be blank"). Too long: 400 `The reason can be at most 500 characters.`
- List filters, 400: `from must be on or before to.`, `overdue applies to pending requests only.`, `Cannot sort by
  'workerName'. Allowed fields: decidedAt, requestedAt, status, subject`, `Invalid value for parameter 'status'`.
- Bulk failures: the single-approve text, or `Unexpected error; see the server logs.` A `CORRECTION` fails with `A
  correction request is approved on its own, after reviewing its amounts: open it and approve it.`
- Correction approve (step 2a-2): 400 `A correction is approved with the fingerprint of the preview you reviewed
  (fingerprint).` (none sent; a malformed one is a 400 `Request validation failed` with a field error on
  `fingerprint`); 400 `A CORRECTION request is approved as it is: approvedMinutes, approvedUnits and checkOutAt
  don't apply.`; 400 `fingerprint doesn't apply to a MANUAL_ENTRY request.` (`fingerprint` is for corrections only;
  the subject varies); 409 `The amounts changed since they were reviewed (the month was released, or another change
  reached this day). Review the correction again.`
- Correction review dialog (`correction-preview`): 404 `Attendance request not found`; 422 `Only a correction request
  has a correction preview.` and `This correction is no longer waiting for a decision.`; a day that changed since
  the submit, so the request no longer applies (a face-verified punch it would change, another request of the day
  waiting, overtime minutes outside the limits: the S2 dialog's texts); payroll's own refusals (S2).
- 409 (rare): show "Someone changed this at the same time. Reload and try again." (frontend text) and reload.

#### States

- Empty with `PENDING`: "Nothing is waiting for a decision." **(recommendation)**.
- A correction once approved carries `correction.posted`; a rejected, cancelled or replaced one has none.

#### Differs from the mockup

- The operations mockup v1.2 has the `CORRECTION` tab, rows and review dialog (`?shot=aq-correction`,
  `?shot=aq-check-correction`) and the new credited-day texts. Where it and this section differ, follow this
  section.

#### Do not

- Compute "overdue": use `approval.overdue` (a pending request asked 24 hours ago or more).
- Hide Approve or Reject for a credited day or a face-verified check-out: the item has no such flags; show the
  422 text **(open question: backend follow-up)**.
- Show pay amounts here, except a correction's previewed and posted changes (`correction`).
- Approve a correction without the review dialog, or with `correction.previewFingerprint`: approve only with the
  fingerprint of a fresh checker's preview.

**Coming later:** reminder e-mails and company decisions (portal).

---

### S2. Attendance day: history and the credited lock (`day`)

**Badge:** Live on Azure dev.
**Route:** `/admin/attendance/day/[attendanceId]`, or a right-side drawer over S1 and S3 **(recommendation)**.
**Permission:** `attendance.view`.

#### Data

| UI | Call |
|---|---|
| Row, decisions, history, edits | `GET /api/v1/admin/attendance/{attendanceId}/history` → `{row, recordedBy, approvalHistory[], adjustments[]}` |
| Punch details (face, location, device) | `GET /api/v1/admin/attendance/{id}` → `checkInFaceVerified`, `checkInFaceScore`, location, `checkInMockLocation`, `checkInDeviceId`, the same for check-out, `checkOutPrefilled`, `recordedByAdminId` |

#### Layout

1. **Header card:** `row.workerName` (`workerCode`) and `row.attendanceDate`; the `row.status` badge and
   `row.entryMethod`; "Bulk" when `row.bulkEntry`; "Forgotten check-out (pre-filled)" when `row.checkOutPrefilled`;
   when `row.credited`, a lock badge "Credited to payroll: attendance locked".
2. **`.kv` facts:** Check-in (with "face verified" from `checkInFaceVerified`), Check-out (with
   `checkOutFaceVerified`), Overtime minutes (`row.overtimeMinutes`), Units (`row.unitsCompleted`), Entered by
   (`recordedBy.name`; missing for punches and system absences).
3. **`.minihead` "Waiting and current decisions":** `row.approvals[]` with the S1 actions.
4. **`.minihead` "Decision history":** `approvalHistory[]`, oldest first: subject, status, requested by and at, the
   figures (requested and approved minutes or units, entered times), decided by and at, reject reason; "Replaced
   {supersededAt}" when set. A `CORRECTION` entry carries only the decision: its facts and reason are on its S1
   item and, once approved, in "Changes" (open question 18).
5. **`.minihead` "Changes":** `adjustments[]`: `fieldName`, `oldValue` → `newValue`,
   `changedBy.name`, `createdAt` and `reason`. A moved forgotten check-out writes `check_out_at` with no reason.
   Since step 2a-2 an approved correction writes one row per changed field (`check_in_at`, `check_out_at`, `status`,
   `units_completed`, `overtime_minutes`), by the admin who approved it, with the correction's reason. Times are ISO
   instants (show them in IST); a cleared value is the text `none`.

#### Actions on this day

| Action | Call | Show when |
|---|---|---|
| Enter the day again | The S4 dialog, pre-filled | `row.credited == false`, `entryMethod != ONLINE_PUNCH` (the server refuses to replace a face-verified check-in) and `attendance.manual_entry` |
| Record units | `POST /api/v1/admin/attendance/{attendanceId}/units` `{unitsCompleted}` | Not credited, `row.status == PRESENT`, a Piece Rate assignment, and `attendance.manual_entry`. The row has no vacancy type: read it from the assignment, or rely on the 422 text **(open question)** |
| Flag forgotten check-out | `POST /api/v1/admin/attendance/{attendanceId}/forgotten-checkout` (no body) | `checkInAt` set, `checkOutAt` missing, and `attendance.mark_forgotten_checkout` |
| Correct this day (step 2a-2) | The "Correct this day" dialog below | `row.credited == true` and `attendance.manual_entry`. Hide it on a paid leave day (`row.status == ON_LEAVE_PAID`: the leave application changes it) **(recommendation)** |

Since step 1h-4 an open day is also flagged by itself: a job at 5 past every hour (India time) flags it once its
check-out has closed (the shift end plus the Forgotten check-out cut-off, or sooner when the next date's check-in
opens first). Example: a 09:00-18:00 shift with the seeded 4-hour cut-off is flagged by the 22:05 run. The button is
for flagging sooner, any time after the shift end. A check-out tried after the job has flagged the day still gets
422 `CHECK_OUT_CLOSED` (the same text as before the flag) while the flag waits for an approver.

#### "Correct this day" dialog (new in step 2a-2)

A credited day's attendance is locked. A correction request is the one way to change it (plan
`docs/payroll-redesign-plan.md` §18 AS-44 to AS-61): the maker previews the pay difference, submits with the
preview's fingerprint, and a different admin approves it in S1. While it waits, the day stays paid as it was.

| Step | Call (both `attendance.manual_entry`) |
|---|---|
| Preview | `POST /api/v1/admin/attendance/assignments/{assignmentId}/days/{date}/corrections/preview` `{checkInAt, checkOutAt, unitsCompleted, overtimeMinutes, absent, reason}` → the preview. Writes nothing |
| Submit | `POST /api/v1/admin/attendance/assignments/{assignmentId}/days/{date}/corrections` with the same body plus `fingerprint` (the latest preview's) → the request as the S1 queue shows it |

`{assignmentId}` is `row.vacancyApplicationId` and `{date}` is `row.attendanceDate` (`yyyy-MM-dd`).

**Fields** (pre-filled from the day as it stands):

- **Absent** (a switch, `absent: true`): the day wasn't worked. When on, hide the times, units and minutes and send
  none of them. The server decides what the day becomes: an absence (excused when leave covers the day) or, on a
  week-off date, an unworked week-off. Show `corrected.status` from the preview. Pre-fill it on when the day has no
  times (an absence or an unworked week-off) **(recommendation)**.
- **Check-in** and **Check-out** (date and time, IST; both required for a worked day, the check-out after the
  check-in). Pre-fill `row.checkInAt` and `row.checkOutAt`, shown to the minute. A time sent in the same minute as
  the time on file keeps the stored time to the second, so an untouched input changes nothing. A face-verified punch
  never changes: show it read-only with "face verified" (`checkInFaceVerified`, `checkOutFaceVerified`) and send it
  as shown **(recommendation)**.
- **Units** (Piece Rate only; `unitsCompleted`, 0 or more, at most 2 decimals: send `38.5`, not `38.500`). Leave it
  empty to keep the day's approved units. The row has no vacancy type: read it from the assignment, or rely on the
  422 (open question 6).
- **Overtime minutes** (`overtimeMinutes`, 0 or more): only in Manual overtime mode, as the approved minutes of the
  corrected day; left out means 0. In Auto mode leave it out: the times decide the overtime. The mode is the one in
  force on the work date (open question 17).
- **Reason** (required, 1-500 characters once spaces at either end are removed). The request, the day's history and
  the pay slip keep it.

**The preview** (show it before Submit is enabled; preview again after any change, 3.8):

| UI | Binds to |
|---|---|
| Before → after | `prior` → `corrected`: `status`, `checkInAt`, `checkOutAt`, `units`, `overtimeMinutes`, `absent`. Units and minutes are the ones the day pays (and would pay) |
| Age | `dayAgeDays`: "{n} days ago" **(recommendation)** |
| Paid in | `paidInMonths` (earliest first): "Paid in December 2026" **(recommendation)** |
| Each credit that changes | `corrections[]`: `creditType` (labels in 4.3), `payrollMonth`, `status` (`HELD`, `PENDING` or `RELEASED`: the 2.6 badge, with `releaseKind` under a `RELEASED` one), `grossChange`, `workerStatutoryChange`, `companyStatutoryChange`, `fundChange`, `minWageTopUpChange`, `netChange`, and `warnings[]` in a `.box.b-warn`. Its `earnings[]` and `statutory[]` carry only ids (`payComponentId`, `statutoryComponentId`), no names: leave them out, or show them collapsed for support **(recommendation)** |
| Totals | `grossChange` and `netChange` (signed, 6 decimals; 3.2) |
| To recover | A `RELEASED` change with a negative `netChange` takes back pay already released: show "To recover" (2.6) next to it. Since wallet v1 it lowers what the worker can withdraw |
| New pay | `newCreditTypes` (for example `OVERTIME`): "Also payable after approval: Overtime" **(recommendation)**. Normal crediting works them out after the approval, so they aren't in the amounts |
| Not corrected | `notCorrected[]`, as sent, in a `.box.b-warn` (for example a day forfeited when an unpaid trial wasn't passed) |
| Who approves | `selfApproval.willSelfApprove` true: "No other admin can approve it, so it is approved and posted when you submit." **(recommendation)**. False: `selfApproval.waitsBecause`, exactly as sent |

With Month days Fixed (step 2b), correcting a Salary day can also move its month's month-end adjustment. Payroll
posts that difference by itself after the approval (for a month still running, at its end), as a new
`MONTH_END_ADJUSTMENT` credit (S5), so it isn't in the preview's amounts.

`waitsBecause` texts: `Another admin with the approve permission will review it.`; `The change in gross pay is
₹6,200.00, above ₹5,000, so another admin with the approve permission must approve it, and there is none yet: add
one.`; `The correction makes new pay payable (overtime), which is worked out only after approval, so another admin
with the approve permission must approve it, and there is none yet: add one.`; `The change in gross pay is
−₹1,311.11, and with the −₹3,933.33 already self-approved on this day the day's self-approved change comes to
−₹5,244.44, above ₹5,000, so another admin with the approve permission must approve it, and there is none yet: add
one.` The maker approves it at once
(`SELF_APPROVED`) only when no other active admin can approve (one holding `attendance.approve`, or a Super Admin),
the gross change is at most ₹5,000.00 either way (and so is the day's self-approved change in all: its earlier
self-approved corrections are added, with their signs), and `newCreditTypes` is empty (plan
`docs/payroll-redesign-plan.md` §18 AS-55).

**Submit:**

- Send the `fingerprint` of the latest preview with the same fields. The submit works the preview out again and
  decides self-approval again: show the answer's `approval.status`, not the preview's forecast.
- 200 with `approval.status` `PENDING`: toast "Correction sent. Another admin must approve it in Attendance
  approvals." **(recommendation)**.
- 200 with `approval.status` `SELF_APPROVED`: the facts are written and the `CORRECTION` credits posted in this call
  (`correction.posted`). Toast "Correction approved and posted (no other admin could approve it)."
  **(recommendation)**. Re-fetch the day, and the credits after a short wait (3.9).
- A submit replaces the day's pending correction (that one becomes `CANCELLED`). When `row.approvals[]` holds a
  pending `CORRECTION`, say so in the dialog: "This replaces the correction already waiting." **(recommendation)**.
- 409 `The amounts changed since they were reviewed (the month was released, or another change reached this day).
  Review the correction again.`: nothing was written. Show it, preview again and let the admin submit the new
  amounts.
- A credited Salary week-off with no attendance row: its submit first creates the unworked `WEEK_OFF` row that
  stands for the paid day off (the row stays if the request is rejected). Such a day has no S2 page yet: see open
  question 13.

**Server texts** (preview and submit, checked in this order; 422 unless noted):

- 400 `Request validation failed` with field errors (Bean Validation's default texts): a blank reason or one over
  500 characters, negative units or minutes, units with more than 8 digits before the point or 2 after it, and on
  submit a missing or malformed `fingerprint`.
- 404 `Vacancy application not found` (an unknown assignment).
- The manual entry's working-day texts (S4: never accepted, outside the working days, after the ending).
- `5 Dec 2026 has no credit for this assignment, so there is nothing to correct: enter the day normally.`
- `5 Dec 2026 is a paid leave day; change it through the leave application, not a correction.`
- `A day marked absent carries no times, units or overtime minutes.`; `A worked day needs both the check-in and the
  check-out.`; `The check-out must be after the check-in.`; `Units apply only to Piece rate vacancies.`; `The
  overtime mode is Auto, so the overtime minutes are worked out from the times: leave them out.`; `A Piece Rate day
  needs its units: 5 Dec 2026 has none approved to keep, so send them.`
- A first entry's checks, with the manual entry's texts (S4): 400 `Attendance can't be recorded for a time still to
  come.`; the check-in window, the acceptance, the ending, the check-out limits and a forgotten check-out's limit.
- `5 Dec 2026 has a face-verified punch, which proves the worker was there, so it can't be corrected to absent.`;
  `The check-in at 09:05 on 5 Dec 2026 was verified by face, so a correction can't change it.` (the check-out has
  the same text).
- Manual overtime: `This vacancy doesn't pay overtime; send 0 or leave the minutes out.`; `The overtime can be at
  most 120 minutes: the time from the shift end to the check-out.`; `Overtime counts only from 30 minutes after the
  shift end; send 0 for none.`
- `5 Dec 2026 has an overtime request waiting for a decision. Decide it first, then correct the day.` (the request
  varies: a manual entry, a forgotten check-out, a late arrival, a normal day, a week-off work, a units). Offer
  "Open in Approvals" (S1) next to it **(recommendation)**.
- `These are the day's current facts, so there is nothing to correct.`
- Payroll's own refusals (payroll writes dates as `05-Dec-2026`), for example: `The vacancy's pay terms for
  05-Dec-2026 changed after the day was paid, so it can't be corrected.`; `The statutory rules for 05-Dec-2026
  changed after the day was paid in a way a correction can't follow (a category started or stopped applying), so it
  can't be corrected.` (since step 2a-3; it replaces `… until arrears for that notice exist.`: a day whose rates a
  late notice changed is now corrected under the law it was last priced under); `The festival work credit of 05-Dec-2026 can't be corrected yet: payroll doesn't work out
  festival pay, so correcting the day would reverse it. Nothing was changed.`
- 409 (submit): the amounts text above.

#### Server texts

- 404 `Attendance record not found`.
- Units (checked in this order: not `PRESENT`, not `PIECE_RATE`, settled, credited):
  `Units-completed can only be recorded for a PRESENT day (current status: {status}).`,
  `Units-completed can only be recorded for a PIECE_RATE assignment.`,
  `This assignment's pay is settled, so attendance can't be entered or changed here any more. A day already
  credited to payroll can still be corrected with a correction request.`, `DAY_CREDITED` `The shift of 4 Dec 2026
  is already credited to payroll with its approved units, so units can't be recorded again. To change the count,
  send a correction request for the day.` (both texts new in step 2a-2; offer "Correct this day" next to them
  **(recommendation)**)
- Units input: 400 with a field error on `unitsCompleted` when it is empty, negative, or has more than 8 digits
  before the point or 2 after it (a trailing zero counts: `12.340` is refused). The text is Bean Validation's
  default.
- Flag: `Cannot mark a forgotten check-out for a day with no check-in recorded.`, `This day is already flagged as a
  forgotten check-out.`, `This day already has a check-out recorded.`, `The shift of 5 Dec 2026 hasn't ended yet (it
  ends at 18:00 on 5 Dec 2026); the worker can still check out.`

#### Differs from the mockup

- The operations mockup v1.2 has the "Correct this day" action and dialog (`?shot=day-correct`,
  `?shot=day-correct-preview`) and the new server texts. Where it and this section differ, follow this section.

#### Do not

- Decide the lock from anything but `row.credited`.
- Show the lock from the answer of the request that made the day final: it still says `credited: false`. Re-fetch
  after a short wait (3.9).
- Unlock a credited day: it never unlocks. A change goes through "Correct this day", never through "Enter the day
  again".
- Show pay figures on the page itself: they live in S5. The correction dialog shows only its preview's changes.
- Submit a fingerprint from an older preview, or work out the corrected status, overtime or pay in the browser: the
  preview answers all of them.

---

### S3a. Daily attendance report (`daily`)

**Badge:** Live on Azure dev.
**Route:** the existing `/admin/attendance/daily`.
**Call:** `GET /api/v1/admin/attendance/reports/daily?attendanceDate=(required)&vacancyApplicationId|vacancyId|companyId&status&page&size&sort`
(`attendance.view`).

- Filters: date (default today, IST), company, vacancy, assignment, status (`PRESENT`, `ON_LEAVE_PAID`,
  `ABSENT_EXCUSED`, `ABSENT_UNEXCUSED`, `WEEK_OFF`). The old `approvalStatus` filter is gone; use S1 to find waiting
  days.

| Column | Binds to |
|---|---|
| Worker | `workerName`, `workerCode` |
| Status | `status` badge |
| Entry | `entryMethod`, plus "Bulk" when `bulkEntry` |
| In / Out | `checkInAt`, `checkOutAt`, plus "Pre-filled" when `checkOutPrefilled` |
| Overtime | `overtimeMinutes` |
| Units | `unitsCompleted` |
| Decisions | `approvals[]` as small badges "{subject}: {status}" (warning for pending, danger for rejected, success for approved) |
| Payroll | a lock icon and "Credited" when `credited` |
| Actions | Open day (S2); "Enter manually" and "Record units", hidden or disabled when `credited`; "Enter manually" also disabled when `entryMethod` is `ONLINE_PUNCH` (a face-verified check-in can't be replaced: flag a forgotten check-out instead); "Correct this day" (the S2 dialog) only when `credited`, with `attendance.manual_entry` (step 2a-2) **(recommendation)** |

- Texts: 400 `Missing parameter 'attendanceDate'`; 400 `Invalid value for parameter 'status'`.
- Empty: "No attendance recorded for this date." **(recommendation)**.

### S3b. Monthly register (`reg`)

**Badge:** Live on Azure dev.
**Route:** the existing `/admin/attendance/monthly`.
**Call:** `GET /api/v1/admin/attendance/reports/monthly?vacancyApplicationId|workerId&month=yyyy-MM`
(`attendance.view`). Send exactly one of the two ids. The answer is a plain list (31 rows at most), oldest first. A
`workerId` register spans every assignment the worker held that month.

- Layout: a calendar grid (7 columns) in a card. Each cell: the status badge, in and out times, an overtime or
  units hint, dots for pending decisions, and the lock icon when `credited`. A day without a row shows "—".
- To show pay next to attendance, join with the earning calendar (S8) by work date. Don't compute pay.
- A credited cell may offer "Correct this day" (the S2 dialog), with `attendance.manual_entry` (step 2a-2)
  **(recommendation)**.
- Texts: 400 `Exactly one of vacancyApplicationId or workerId must be given.`; 400 `Missing parameter 'month'`; an
  unknown assignment gives a 404; an unknown worker gives an empty list.
- Empty: "No attendance in this month." **(recommendation)**.

**Do not** (both reports): re-derive status, overtime, units or the lock. The current pages read `approvalStatus`
and `unitsApprovalStatus`, which were removed: use `approvals[]` and `credited`.

---

### S4. Manual entry: single, bulk, units and forgotten check-out (`entry`)

**Badge:** Live on Azure dev.
**Route:** a dialog opened from S2 and S3 ("Enter manually"), plus a bulk page `/admin/attendance/manual-entry`
**(recommendation)**.
**Permission:** `attendance.manual_entry`.
Each manual entry opens a `MANUAL_ENTRY` decision that **another** admin approves. When no other admin could, it is
`SELF_APPROVED` at once.

#### Single entry

- Call `POST /api/v1/admin/attendance/manual-entry` `{vacancyApplicationId, attendanceDate, checkInAt, checkOutAt?}`
  → `{row, recordedBy, approvalHistory, adjustments}`.
- Fields:
  - Assignment: pick a vacancy, then a worker, through `GET /api/v1/admin/vacancies/{vacancyId}/applications`
    (`vacancy_application.view`).
  - Date.
  - Check-in (date and time, IST).
  - Check-out (date and time, IST; optional). Help text: "Leave check-out empty only while the shift still takes
    check-outs; an ended assignment always needs one." **(recommendation)**.
  - Only past times: set the inputs' `max` to now.

#### Bulk entry

- Call `POST /api/v1/admin/attendance/manual-entry/bulk`
  `{vacancyApplicationIds (1-200; a repeated id is entered once), attendanceDate, checkInAt, checkOutAt?}` →
  `{successCount, failures[{id, reason}]}`.
- Partial success is a normal 200 answer. Show "Entered {successCount}" and a `.box.b-warn` list of the failures.
- An empty list, more than 200 ids (counted as sent, repeats included) or a null id: 400 `Request validation failed`
  with a field error on `vacancyApplicationIds` (Bean Validation's default text, for example "must not be empty" or
  "size must be between 0 and 200").

#### After saving

- Every new decision in `row.approvals` is `SELF_APPROVED`: toast "Recorded and self-approved (no other admin could
  approve it)."
- Otherwise: "Recorded. Another admin must approve it in Attendance approvals."
- Both are frontend texts **(recommendation)**. Then re-fetch the day.

#### Server texts (single; bulk gives the same texts per item)

- 400: `checkOutAt cannot be before checkInAt.`, `Attendance can't be recorded for a time still to come.`, `The
  check-out on file (12:00 on 4 Dec 2026) is before this check-in; enter the check-out time too.`, `This day's
  face-verified check-out (12:00 on 4 Dec 2026) is before this check-in; enter a check-in before it.`
- 404 for an unknown assignment.
- 422 settled (new text in step 2a-2): `This assignment's pay is settled, so attendance can't be entered or changed
  here any more. A day already credited to payroll can still be corrected with a correction request.`
- 422 working days and acceptance: `This application was never accepted, so it has no working days to record.`;
  `This assignment ended as a day-1 no-show on 1 Dec 2026, so payroll pays none of its days; no day can be recorded
  for it.`; `This assignment has no working days: the worker was accepted at 19:00 on 4 Dec 2026, too late for the
  vacancy's last shift (4 Dec 2026).`; `The shift of 4 Dec 2026 is outside this assignment's working days (1 Dec
  2026 to 31 Dec 2026).`; `The assignment ended on 3 Dec 2026, so the shift of 4 Dec 2026 can't be recorded: payroll
  pays no day after the ending.`; `The assignment ended at 00:15 on 5 Dec 2026, so a check-in at 09:00 on 5 Dec 2026
  can't be recorded: attendance must start before the ending.`; `The worker was accepted at 17:30 on 30 Nov 2026, so
  a check-in at 09:00 on 30 Nov 2026 can't be recorded: attendance must start after the acceptance.`
- 422 `DAY_CREDITED` (new texts in step 2a-2): `The shift of 4 Dec 2026 is already credited to payroll, so its
  attendance is locked and can't be entered again. Overtime or week-off work still waiting for a decision can be
  approved (overtime with fewer minutes) or rejected; to change anything else, send a correction request for the
  day.`; `The week-off of 6 Dec 2026 is already credited to payroll as a paid day off, so attendance can't be
  entered for it. To record work on it, send a correction request for the day.` Offer "Correct this day" (S2) next
  to them **(recommendation)**.
- 422 windows: `The check-in must be inside the check-in window of the shift of 4 Dec 2026 (07:00 on 4 Dec 2026 to
  18:00 on 4 Dec 2026).`; `The check-out must be before the shift of 4 Dec 2026 stops taking check-outs (22:00 on 4
  Dec 2026), the same limit a punch has.`; `The check-out can be at most the shift end (08:00 on 2 Dec 2026): the
  shift of 1 Dec 2026 stops taking check-outs at its end, the same limit a punch has.`
- 422 the existing row: `This day has a face-verified check-in, which a manual entry can't replace. If the worker
  forgot to check out, flag a forgotten check-out instead.`; `This day's forgotten check-out is waiting for a
  decision; decide it first.`; `This day's check-out (18:07 on 4 Dec 2026) was face-verified, which a manual entry
  can't replace; leave the check-out out to keep it.`; `This day was a forgotten check-out, so it can't be left open
  again; enter its check-out time too (no later than the shift end, 18:00 on 4 Dec 2026).`; `This day was a forgotten
  check-out, so its check-out can't be later than the shift end (18:00 on 4 Dec 2026).`
- 422 ended assignments: `The assignment ended at 14:00 on 30 Nov 2026, so a check-out at 15:00 on 30 Nov 2026 can't
  be recorded: attendance must end by the ending.`; `The assignment ended at 10:00 on 1 Dec 2026, so this day can't be
  left open; enter its check-out time too.`
- 422 open days: `The worker is still checked in on another day; record that day's check-out first, or enter this
  day's check-out time.`; `The shift of 4 Dec 2026 no longer takes a check-out (it closed at 22:00 on 4 Dec 2026);
  enter the check-out time too.`
- 409 (rare, two saves at once): reload and try again.

**Units and the forgotten check-out flag** are the S2 actions (same calls, same texts).

**Corrections (step 2a-2)** use the S2 "Correct this day" dialog, not this one. Its preview and submit run this
entry's working-day, window, acceptance and ending checks, with the same texts.

#### Do not

- Pre-check check-in windows, closing times, working days, acceptance or endings in the browser. They depend on the
  settings in force on each date and on the shift; the server answers with exact texts.
- Compute overtime: the server records it from the entered times.

---

### S5. Payroll credits: list and detail (`cred`)

**Badge:** Live on Azure dev.
**Route:** the existing `/admin/payroll/credits`.
**Permission:** `payroll.view_credits` (read-only screen: no create, edit or delete).
Each credit is one paid fact: a day, a Salary day, overtime or week-off work. Since step 2a-2 a `CORRECTION` credit
is the signed change an approved attendance correction made to one of those credits. Since step 2b (V86, on Azure dev
since 26 Dec 2026) a `MONTH_END_ADJUSTMENT` credit is a Salary month's Fixed-mode month-end adjustment: a month line,
not a day (only with Month days Fixed, P4).

#### List

`GET /api/v1/admin/payroll/credits`. All filters optional, combined with AND:

| Filter | Query |
|---|---|
| Company | `companyId` |
| Worker | `workerId` |
| Assignment | `vacancyApplicationId` |
| Type (multi-select) | `creditTypes`: `DAY`, `SALARY_DAY`, `OVERTIME`, `WEEK_OFF_WORK`, `CORRECTION` (step 2a-2), `MONTH_END_ADJUSTMENT` (step 2b; label "Month-end adjustment"), `FESTIVAL_WORK` (step 2f; label "Festival work") |
| Status (multi-select) | `statuses`: `HELD`, `PENDING`, `RELEASED`, `FORFEITED` (step 1i; any other value is a 400) |
| Trial | `trial`: any, yes, no |
| Work date | `creditDateFrom`, `creditDateTo` (each works on its own) |
| Payroll month | `payrollMonth` (`yyyy-MM`) |

Sort: default `creditDate,desc`; allowed `creditDate`, `payrollMonth`, `creditType`, `status`, `netAmount`,
`createdAt`.

| Column | Binds to |
|---|---|
| Worker, Company | Names are **not** in the row (only `workerId`, `companyId`). Resolve each distinct id once per page with the existing `useEntityNames` hook; never call the detail once per row **(open question: backend follow-up)** |
| Work date | `creditDate` |
| Payroll month | `payrollMonth`; a "Paid later" badge when its month differs from `creditDate`'s month (a date comparison, not money) |
| Type | `creditType` badge. A `CORRECTION` row's amounts are signed changes (3.2), and its `correctsCreditId` names the credit it corrects. A `MONTH_END_ADJUSTMENT` row (step 2b): the badge "Month-end adjustment" with the month it adjusts under it, e.g. "for October 2026" (the month of `creditDate`, which is that month's last employed day) **(recommendation)**. Its amounts are signed (3.2) and its net equals its gross (no statutory, fund, deduction or top-up for now). It has no `attendanceId`, so no link to S2. Its `trial` flag (the Trial badge) means it was saved `HELD` with the month's undecided unpaid-trial days, to be released or forfeited with them (the flag stays after that; `status` shows where it is now). A month can have several rows: the first, then one difference row per later change. Never add them up: the latest row's detail gives the month's figure (`target`) |
| Trial | "Trial" badge when `trial` |
| Status | `status` badge (2.6) |
| Job type | `vacancyType` (`SALARY`, `DAILY`, `HOURLY`, `PIECE_RATE`; only Salary pay waits as Pending) |
| Released | `releaseKind` label (At once, With the month, At exit) and `releasedAt`; "—" unless `RELEASED` |
| Gross | `grossAmount` |
| Worker statutory | `workerStatutoryTotal` |
| Company statutory | `companyStatutoryTotal` |
| To funds | `fundTotal` |
| Deductions | `totalDeductionsApplied` |
| Net | `netAmount` (red when negative). The row has no `toRecover`: the "To recover" badge is on the detail |
| Min-wage top-up | `minWageTopUp`, with the note "already inside the lines" |
| Below minimum wage | "Below minimum wage" badge when `belowMinimumWage` |
| OT minutes | `overtimeMinutes` |

#### Detail (dialog or drawer on click)

`GET /api/v1/admin/payroll/credits/{id}`:

1. A `.kv` header: every list field (with `vacancyType`, `releaseKind` and `releasedAt`), plus `attendanceId` (link
   to S2), `correctsCreditId`, `createdAt`, and since step 2a-2 `payrollCorrectionId` and the "To recover" badge
   when `toRecover`. A `PENDING` credit gets a warning note: "Pending: Salary pay waits for
   its month's release ("Release last month" on the Month close screen, from the 1st; if nobody does it, the
   nightly job releases it on billing day). If the worker leaves first, it is released at exit. The pay slip, the
   salary sheet and the ECR count it already." **(recommendation; the mockup's)**.
2. **The correction chain (new in step 2a-2):**
   - On a `CORRECTION` credit: "Corrects" = `original` (`creditType`, `creditDate`, `payrollMonth`, `status`,
     `grossAmount`, `netAmount`; its `id` opens that credit), then the approval record `correction`: `reason`,
     `changeSummary` (times already in IST), the maker `requestedBy.name`, the checker `approvedBy.name`
     ("Self-approved" when `selfApproved`) and `postedAt`. Its own amounts are signed changes. `corrections` is left
     out.
   - **Since step 2a-3,** `correction.source` says what made it: `ATTENDANCE` (the approval record above) or
     `LATE_NOTICE` (a late notice's arrears). On `LATE_NOTICE` show "Late-notice arrears", the `reason` (it names the
     notice), the `changeSummary` (the rate change, e.g. `Arrears: Employee ESIC 0.75% → 1.00% from 01-Apr-2026`),
     "Posted by payroll" instead of the maker and checker (those fields are left out, `selfApproved` is false) and
     a link to S5c (`correction.statutoryCategoryVersionId`) **(recommendation)**. Its gross is 0: only statutory
     changes.
   - On every other credit: "Corrections" = `corrections[]`, oldest first (an empty list when none: hide the part):
     `payrollMonth`, `status` badge, `grossAmount` and `netAmount` (signed changes), "To recover" when `toRecover`,
     and `createdAt`; each `id` opens that correction. `correction` and `original` are left out.
   - With `attendance.manual_entry`, an original credit may offer "Correct this day" (the S2 dialog, with
     `vacancyApplicationId` and `creditDate`) **(recommendation)**, never a `MONTH_END_ADJUSTMENT` (item 3).
3. **Month-end adjustment (new in step 2b):** only on a `MONTH_END_ADJUSTMENT` credit, from `monthEndAdjustment`
   (left out on every other credit, and also when its saved working can't be read: then skip this part). A small
   formula breakdown, a `.kv` **(recommendation)**:
   - "Month adjusted" `workMonth` ("October 2026"); "Checked because" `trigger` in plain words (4.3; nothing when
     left out).
   - The facts: salary S `salary`; days in the month D `daysInMonth`; Fixed N `fixedDays` ("Calendar" when left
     out); one absence cut at salary ÷ M `absenceDivisor`; employed days E `employedDays`; unpaid absences U and paid
     leave L, each as its count and its dates (`unpaidAbsenceDates`, `paidLeaveDates`); "Still waiting, not counted
     yet" `waitingDates` (hide when empty).
   - The working: "Paid for the month's Salary days" `paidSalary`; "Formula: U × S × (1 ÷ D − 1 ÷ M), never below a
     month total of ₹0" `formulaAdjustment`; when `floorApplied`, the note "Limited to what the month's Salary days
     paid: an adjustment never takes back more."; then "Month's figure" `target` − "Posted before" `postedBefore` =
     "This row" `difference` (the credit's gross and net).
   - Every amount as sent (3.2): work none of them out. Example 4: S ₹20,000.00, D 31, N and M 26, E 31, U 2, L 0,
     paid ₹18,709.68, formula, figure and this row −₹248.14 (−248.138958 in the tooltip), posted before ₹0.00.
   - "To recover" (item 1) shows only when `toRecover` is true: a `RELEASED` adjustment below zero is to recover only
     when some of its month's Salary day pay was released before it (a leaver's adjustment posted after the exit, or
     a difference posted after its month's release and paid in a later month). One released in the same release as
     the month's Salary days (the month's release, the exit or a trial release) was netted there. Never work it out
     from the status and the sign.
   - No `attendanceId` (no link to S2), no statutory lines and no deductions (interim, until the CA answers): hide
     those parts. `corrections` is always empty: when a day of the month changes, payroll posts a new difference row.
   - **No action on it:** never offer "Correct this day" or any edit. It isn't a day: correcting its date corrects
     that day's own credits, never the adjustment.
4. "Versions used": `versions {vacancyPayStructureId, payStructureVersionId, payStructureVersionNo,
   minimumWageRateId}` (a month-end adjustment shows those of its month's latest Salary day credit).
5. **Earnings** (`lineKind` is `COMPONENT` on an original credit, `ARREARS`, a signed change, on a correction, and
   since step 2b `MONTH_END_ADJUSTMENT` on a month-end adjustment, whose one line has no component: no `name`,
   `payslipName` or `kind`, so label it "Month-end adjustment" **(recommendation)**): a table grouped by `section`
   (`tr.sec`): `name`, `payslipName`, `kind`, `lineKind`, `amount`, with badges "inside the pay rate"
   (`insidePayRate`), "extra pay part" (`extraPayPart`) and "→ fund" (`goesTo == FUND`).
6. **Statutory** (`lineKind`, new in step 2a-2, is `CALCULATED` on an original credit and `CORRECTION`, a signed
   change, on a correction; when a monthly wage ceiling cut part of an increase, that line's `note` says how much
   and why; since step 2a-3 `ARREARS` on a late notice's arrears: label it "Arrears", `baseAmount` is 0 and the
   `note` shows the working, e.g. `Arrears: ₹500.00 × (1.00% − 0.75%), late government notice of 20-May-2026`):
   `statutory[]`: `name`, `lineKind`, `categoryCode`, `paidBy` (Worker info, Company neutral),
   `reportField`, `ratePercent`, `baseAmount`, `amount`, `note`. A ₹0 line with a `note` is kept on purpose: show it.
7. **Deductions:** `deductions[]`: `deductionTypeName`, `amount`, `recurring`, `reason`.
8. **"Engine snapshot (for support)":** a collapsed, read-only JSON view of `snapshot` (a JSON object). Don't build
   logic on its inner keys.

#### States and texts

- 404 `Payroll credit not found`. 400 for a bad filter (for example the removed type `TRIAL`, a bad sort field, or a
  `payrollMonth` not in `yyyy-MM`).
- Empty: "No credits match these filters." Replace the old hint "Credits are created only by the payroll sweep…"
  with "Worked days are credited automatically a moment after they become final. Salary week-offs are paid by the
  nightly run at 01:00." **(recommendation)**.

#### Differs from the mockup

- The mockup's table is narrower: it puts the worker and the company in one cell, shows `overtimeMinutes` and the
  trial badge inside the Type cell, the job type under the type and the release kind and time under the status
  badge, and leaves out Company statutory, Min-wage top-up and Below minimum wage. Follow the column table above.
- Since v1.2 the mockup offers the `CORRECTION` type in the filter and shows the detail's correction chain
  (`?shot=cred-detail-correction`). Where it and detail item 2 differ, follow detail item 2.
- No mockup shows a `MONTH_END_ADJUSTMENT` credit yet (step 2b): follow the Type column above and detail item 3.

#### Do not

- Add, subtract or re-round amounts; re-add `minWageTopUp` (it is inside the lines already).
- Round the value in the tooltip: the table shows 2 decimals, the tooltip the exact value (3.2).
- Offer "Correct this day" or any edit on a `MONTH_END_ADJUSTMENT`, link it to S2, or count it as a day.
- Work out "To recover" from the status and the sign: show `toRecover` as sent.

**Since step 2f:** `FESTIVAL_WORK` credits (label "Festival work") come from a worked company festival. Show them
like a `WEEK_OFF_WORK` credit: their own row, `creditDate` the festival. Their saved calculation has a `festival`
block (the festival's name and multiplier): show "Festival: {name}, {multiplier}×" on the detail **(recommendation)**.

---

### S5b. Payroll corrections (`corr`; new in step 2a-2)

**Badge:** Live on Azure dev since 25 Dec 2026 (the operations mockup v1.2 marks it "New in step 2a-2"). The mockup
shows it as its own screen (`corr`, `?shot=corr-posted`).
**Route:** a "Corrections" tab on `/admin/payroll/credits` (S5) **(recommendation)**, or its own page
`/admin/payroll/corrections` under Payroll.
**Permission:** `payroll.view_credits` (read-only, like S5).
**Purpose:** see what each approved attendance correction, and since step 2a-3 each late notice's arrears, changed in
pay, per payroll month (plan `docs/payroll-redesign-plan.md` §18 AS-65, AT-28).

#### Layout

1. The tab, or `h1` "Payroll corrections" and `.sub`.
2. **Filters (`.row` of `label.f` inputs):** Company and Payroll month (label "Payroll month (credits paid in it)"),
   and since step 2a-3 Source (All, Attendance, Late notice; send `source=ATTENDANCE` or `LATE_NOTICE`, nothing for
   All). All optional.
3. **The table** in a card, with paging.

#### Data

`GET /api/v1/admin/payroll/corrections?companyId&month&source&page&size` (`month` is `yyyy-MM`; `source`, since step
2a-3, is `ATTENDANCE` or `LATE_NOTICE`) → a page of rows.

- One row per posted correction and payroll month: a correction whose credits are paid in two months has a row in
  each.
- The order is fixed: newest `postedAt` first, then `payrollCorrectionId`, then `payrollMonth`. A `sort` parameter
  is ignored, so offer no sorting.
- Default size 100, at most 500.
- A correction with no correction credits isn't listed: one that changed no money (for example of a forfeited day),
  or one that only made new pay payable (for example overtime the day had none of: it is paid as its own `OVERTIME`
  credit, on S5).
- Month-end adjustments (step 2b) aren't corrections and are never listed here: use S5 with
  `creditTypes=MONTH_END_ADJUSTMENT`.

#### Columns (`PayrollCorrectionRowResponse`)

| Column | Binds to |
|---|---|
| Posted | `postedAt` (IST) |
| Source (step 2a-3) | `source`: "Attendance" or "Late notice" (4.3) |
| Corrected day | `workDate` |
| Payroll month | `payrollMonth` |
| Worker, Company | `workerId`, `companyId`: no names in the row. Resolve each distinct id once per page with `useEntityNames`, as in S5 |
| What changed | `changeSummary` (times already in IST; it can be empty) |
| Reason | `reason` |
| Maker | `requestedBy.name` ("Unknown admin" when that admin is no longer found). Left out on a `LATE_NOTICE` row: show "Payroll (late notice)" **(recommendation)** |
| Checker | `approvedBy.name`, with a "Self-approved" badge when `selfApproved`. Left out on a `LATE_NOTICE` row (`selfApproved` false) |
| Status | `status`, with the credit status badge of S5 (2.6). `HELD` (waits for an unpaid trial's release) and `FORFEITED` (never paid) rows' amounts are not on that month's pay slip or salary sheet; say so in the tooltip **(recommendation)**. It can be left out (never expected): show nothing |
| Credits | `creditCount` (the correction's credits paid in this month, any status) |
| Gross change | `grossChange` (signed, 6 decimals; 3.2) |
| Net change | `netChange` (signed, 6 decimals; 3.2) |
| To recover | `toRecover` (sent as a positive amount: red when above 0, no minus sign; 2.6) |

The row also carries `payrollCorrectionId`, `vacancyApplicationId`, `requestedByAdminId` and `approvedByAdminId`
for links: they aren't columns. Since step 2a-3 it also carries `statutoryCategoryVersionId` on a `LATE_NOTICE` row:
the notice, to link to S5c.

#### Actions

| Action | How |
|---|---|
| See the row's credits | Open S5 with `vacancyApplicationId`, `creditTypes=CORRECTION` and `creditDateFrom` = `creditDateTo` = `workDate`. A credit there opens the full chain |

#### Server texts

- 400 `Invalid value for parameter 'companyId'`, `Invalid value for parameter 'month'` or, since step 2a-3,
  `Invalid value for parameter 'source'` (a bad id, a month not in `yyyy-MM`, or a source that isn't `ATTENDANCE` or
  `LATE_NOTICE`).

#### States

- Empty: "No corrections match these filters." **(recommendation)**.

#### Do not

- Total `grossChange`, `netChange` or `toRecover` across rows or months: no such total is sent.
- Show "To recover" as money moved: it only lowers what the worker can withdraw (wallet v1).

---

### S5c. Late notices: arrears (no mockup yet; new in step 2a-3)

**Badge:** Live on Azure dev since 26 Dec 2026 (V85). **No mockup yet**: build it with the design kit (section
2), like S5b.
**Route:** a "Late notices" tab next to "Corrections" (S5b) on `/admin/payroll/credits` **(recommendation)**, or its
own page `/admin/payroll/late-notices` under Payroll.
**Permission:** `payroll.view_credits` (read-only, like S5 and S5b).
**Purpose:** see each late government notice (a statutory change saved with "late notice" for a date that had already
started, P2) and what payroll did about the credits already made for its dates: arrears posted, nothing needed, or
"settle by hand" (plan `docs/payroll-redesign-plan.md` §18 AT; contract [`docs/payroll-api.md`](payroll-api.md)
§6.14).

**How it works, in short.** When a notice only changes rates, payroll gives every credit already made for its dates
one arrears correction (a `CORRECTION` credit with `ARREARS` statutory lines: the saved base × the rate difference),
paid in the first month that isn't released. It does it in the background right after the save, and checks again
every night; nobody presses anything. A notice that changes more than rates gets none: staff settle it by hand.

#### Layout

1. The tab, or `h1` "Late notices" and `.sub` "Back-dated statutory changes and the arrears payroll posted for them"
   **(recommendation)**.
2. **The table** in a card. No filters and no paging: the list is short (a few a year).

#### Data

`GET /api/v1/admin/payroll/late-notices` (no parameters) → a plain list (not a page), newest saved first.

#### Columns (`LateNoticeArrearsResponse`)

| Column | Binds to |
|---|---|
| Category | `categoryName` (`categoryCode` in the tooltip) |
| In force | "from `effectiveFrom`", plus "to `effectiveTo`" when it is there (left out while open) |
| Reason | `reason` |
| Saved | `savedBy.name` and `savedAt` (IST) |
| Status | `status` badge: `NOT_STARTED` "Not started" neutral, `PENDING` "In progress" warning, `DONE` "Done" success, `NOT_AUTOMATIC` "Settle by hand" danger **(recommendation)**. On `NOT_AUTOMATIC`, show `notAutomaticReason` under it ("Not only a rate change: …") |
| Rate changes | one line per `rateChanges[]` entry: "`name` `oldRatePercent`% → `newRatePercent`%" (rates as sent; trailing zeros may be trimmed for display). Empty for a new category |
| Days posted | `daysPosted` |
| Credits posted | `creditsPosted` |
| Worker statutory | `workerStatutoryTotal` (signed, 6 decimals; 3.2): what workers' pay went down by (up by, for a rate decrease) |
| Company statutory | `companyStatutoryTotal` (signed, 6 decimals; 3.2) |
| Last run | `lastRunAt` (IST) and `lastSummary` in the tooltip; `completedAt` when finished |

The row also carries `statutoryCategoryVersionId` and `categoryId` for links: they aren't columns.

#### Actions

| Action | How |
|---|---|
| See the notice's arrears | Open S5b with `source=LATE_NOTICE`; its rows name the notice by `statutoryCategoryVersionId`. A row there opens the credits (S5) and the chain |
| See the credits to settle by hand | Open the anomalies list (section 7) with `anomalyType=ARREARS_NOT_AUTOMATIC`; each row's `statutoryCategoryVersionId` names the notice |

There is no "Run", "Retry" or "Mark done" button: payroll runs every pass itself.

#### States and texts

- A rate notice is `PENDING` right after the save even when its arrears are already posted: payroll looks once more
  at the next nightly run (01:00 India time) and marks it `DONE` then. Its `lastSummary` says so: `42 day(s) posted
  (42 credit(s)), 0 line(s) not automatic, 0 failed. The next nightly run checks once more for days credited while
  the notice was being saved.`
- `lastSummary` describes the **last** pass only: the nightly pass that finishes a notice usually says `0 day(s)
  posted (0 credit(s)), 0 line(s) not automatic, 0 failed.` Show `daysPosted` and `creditsPosted` as the totals.
- A `DONE` notice that needed no arrears says `New category: no credit already made changes.` or `Only names or
  report fields changed: no credit already made changes.`
- A pass with a failed day leaves the notice `PENDING`, and the next night runs it again: nothing to do on screen.
- Empty: "No late government notices yet." **(recommendation)**.
- 403 without `payroll.view_credits`: hide the tab.

#### Do not

- Total the amounts across notices, or recompute them from the rate changes.
- Show the arrears as money moved: Released arrears that lower pay are "to recover" (S5), and they only lower what
  the worker can withdraw (wallet v1).

---

### S6. Retry now: the payroll sweep (`sweep`)

**Badge:** Live on Azure dev. Optional since step 1h-4: the nightly job runs the same walk every night.
**Route:** a secondary button "Retry now" on the S5 toolbar (rename the current "Run Sweep Now").
**Permission:** `payroll.run_sweep`.
**Call:** `POST /api/v1/admin/payroll/credits/sweep` (no body, no parameters) → `PayrollSweepResponse`.

Since step 1h-3, days are credited in the background as soon as they become final. The sweep is the retry behind
that, and it credits up to **yesterday**. Since step 1h-4, the nightly job runs exactly this walk every night at
01:00 (India time), so these happen without anyone pressing a button:

- the absence close-out (absence rows, day-1 no-show and auto-exit endings);
- the Salary week-offs' paid days off;
- the retry of a background credit that failed;
- forfeiting a failed unpaid trial;
- settling assignments.

Before the walk, the same nightly run turns every leave application nobody answered (leave date yesterday or
earlier) into `SILENTLY_APPROVED`, and on Billing day approves the attendance requests still pending from earlier
months (S1). After the walk (step 1i), once billing day has come, it releases last month's Salary pay for every
company that hasn't released it, and any older month still holding Pending pay (S7). It never fully closes a month.

So "Retry now" is no longer a daily duty. Keep the button visible to `payroll.run_sweep` holders as the way to run
the walk sooner, for example right after fixing a missing Payroll Setting or minimum wage that a problem named. The
path, permission, request and answer are unchanged.

**The first run on Azure dev ends stale test assignments.** That run (an admin's press after the deploy, or else the
first nightly run) records the missed past working days as absences. Those absences end the assignments whose
workers stopped coming: `AUTO_EXIT_ABSENCE` after `AUTO_EXIT_ABSENCE_DAYS` missed working days in a row (Payroll
Settings, 3 as seeded), and `DAY1_NO_SHOW` when the worker never came on day 1. That is the business rule working,
not an error. On a copy of real local data (470 attendance days) the first press made 473 credits with no problems,
recorded 22 absences, ended 10 assignments, settled 11 and left 3 days waiting.

#### Layout

1. A confirmation dialog: "Retry crediting now? Days are normally credited automatically; this retries any that
   failed, records past absences and pays Salary week-offs." **(recommendation)**.
2. While it runs, disable the button. The call is synchronous and may take a while: no job id, no polling.
3. A result card:
   - `.kv`: `absencesRecorded`, `assignmentsVisited`, `daysProcessed`, `creditsCreated`, `assignmentsSettled`;
   - "Problems ({problemCount})": a table of `problems[] {vacancyApplicationId, message}`;
   - "Waiting ({waitingCount})": a table of `waiting[] {vacancyApplicationId, date, reason}` with a "What to do"
     column;
   - when a count is above 100: "Showing the first 100 of {count}."
   - `absencesRecorded`, `creditsCreated`, `assignmentsSettled`, `problemCount` and `waitingCount` all 0 (the
     visited and processed counts usually aren't): "Nothing new to credit." **(recommendation)**.

| `reason` | What to do |
|---|---|
| `ATTENDANCE_MISSING` | "Record the day (manual entry)." Link to S4 |
| `APPROVAL_PENDING` | "Decide it in the approvals queue." Link to S1, filtered to the assignment |
| `CHECKOUT_MISSING` | "The worker checks out, or flag a forgotten check-out." |
| `UNITS_PENDING` | "Record the units, or decide them in the queue." |
| `FIRST_DAY_PENDING` | "Nothing: the next run after day 1 pays it." |

A Salary worker's paid week-off also waits while an earlier working day of the same run is still open (no row, a
pending manual entry, forgotten check-out, late arrival or normal day, or no check-out). It then shows that day's
reason.

**Problem texts** are shown as sent, for example: `No locked pay terms for this vacancy on 05-Oct-2026: its pay
terms start on the day it was published.`, `Payroll Settings are incomplete on 05-Oct-2026: set {labels}.`, `The
night shift window isn't set in Payroll Settings on 05-Oct-2026.`, `The units for 05-Oct-2026 aren't approved yet.`,
`The vacancy's shift has no paid hours (its lunch break is as long as the shift).`, `Can't work out the day credit
for 05-Oct-2026: ...`, `Unexpected error; see the server logs.` A 500 `INTERNAL_ERROR` means the run itself couldn't
start or finish.

**The month-end adjustment's safety check (step 2b, built, on Azure dev since 26 Dec 2026, revision 0000085).** In a month with Month days Fixed,
payroll refuses to post a month-end adjustment when attendance and payroll disagree about a day. That assignment's
walk then stops at the month's last employed day, and Retry now lists it under Problems, for example: `The month-end
adjustment for October 2026 can't be worked out: attendance says 20 Oct 2026 was an unpaid absence, but payroll still
pays a Salary day for it. Correct the day first.` (several days: `… attendance says 20 Oct 2026, 21 Oct 2026 were
unpaid absences, but payroll still pays a Salary day for them. Correct the day first.`). Nothing was posted (the
adjustment would cut a day that payroll still pays), the assignment isn't settled, and every walk (the nightly run,
or Retry now) tries again until the day is fixed. It should never appear, because the credited-day lock (S2) keeps
attendance and payroll in step, so pass it to the backend team with the assignment **(recommendation)**. It never
appears in Calendar mode. When the same check runs after a correction's approval, a refusal shows nowhere on screen:
the system retries it.

#### Differs from the mockup

- The mockup gives Retry now its own screen, opened from a "Retry now…" button on the S5 toolbar. Here it is the
  S5 toolbar button itself (Route above); either works.
- The mockup's result lists all seven counts in one table (`problemCount` and `waitingCount` too) and titles the
  waiting list "Still waiting". The fields are the same as above.

#### Do not

- Present the sweep as the normal way to credit days.
- Run it on page load or on a timer: the nightly job already runs it every night.
- Treat the counts as money.

---

### S7. Month close (`close`)

**Badge:** Live on Azure dev (rebuilt in step 1i, V82).
**Route:** the existing `/admin/payroll/month-close`.
**Permission:** `payroll.close_month` (the overview and the read too).
**Base path:** `/api/v1/admin/payroll/month-close`.

Since step 1i a credit's status is its money state. Salary pay waits as **Pending** until its payroll month is
released; Daily, Hourly and Piece Rate pay is **Released** the moment it is credited. "Release last month" closes a
company's month earnings and makes its Pending pay Released. If nobody releases a month, the nightly job (01:00,
India time) releases it on billing day (the `BILLING_DAY` Payroll Setting, 5 as seeded). From billing day a
released month can be fully closed. "Released" moves no money by itself: since wallet v1 it is what the worker can
withdraw, through the wallet screens ([docs/wallet-ui-guide.md](wallet-ui-guide.md)).

| Purpose | Call |
|---|---|
| Month overview (new) | `GET ?yearMonth=&state=&page=&size=` → a page of `{companyId, companyName, state, earningsClosedAt?, earningsClosedBy?, fullyClosedAt?, pendingNet, releasedNet, pendingCredits}` |
| One company's month | `GET /{companyId}/{yearMonth}` → `{id?, companyId, yearMonth, state, earningsClosedAt?, earningsClosedBy?, fullyClosedAt?, fullyClosedBy?, trrn?, challanNumber?, challanFiledAt?, pendingNet, releasedNet, pendingCredits, changed, creditsReleased}`. Always 200 for a known company |
| Release one company ("Release last month") | `POST /{companyId}/{yearMonth}/close-earnings` (no body) → the month view |
| Release all (new) | `POST /all-companies/{yearMonth}/close-earnings` (no body) → `{yearMonth, companiesReleased, companiesAlreadyReleased, creditsReleased, failures[{id, reason}]}` (`id` is the company's id) |
| Close fully | `POST /{companyId}/{yearMonth}/close-fully` (no body) → the month view |
| Challan details | `POST /{companyId}/{yearMonth}/challan-details` `{trrn?, challanNumber?, challanFiledAt?}` (each up to 50 characters; the date as `yyyy-MM-dd`). At least one is required, and **every call replaces all three**. Answers the month view |

- The state codes are unchanged: `OPEN`, `EARNINGS_CLOSED`, `FULLY_CLOSED`. Labels: Open, Released (earnings
  closed), Fully closed (2.6). A month with no close record is `OPEN` (the read answers an Open view without `id`).
- The overview lists every company with Pending or Released pay in the month. `state=OPEN` also matches a company
  with no close record. The order is fixed: highest `pendingNet` first, then `companyId`. 100 a page by default.
- `earningsClosedBy` and `fullyClosedBy` are `{id, name, userType}`. "System" (no `id`, `userType` `SYSTEM`) means
  the nightly job released the month; a month released or closed before step 1i also shows System. A field with no
  value is left out (for example `earningsClosedBy` on an Open month).
- `pendingNet` and `releasedNet` are net (after worker statutory, funds and deductions): the sum over workers of each
  worker's month total, rounded up to the paisa. `pendingCredits` counts the Pending credits.
- `changed` is `true` when the call moved the state; `creditsReleased` counts the credits it made Released. On the
  reads and on challan they are `false` and `0`.

#### Layout

1. A `.row`: the **Payroll month** picker (`yyyy-MM`; default last month **(recommendation)**), a **State** filter
   (All, Open, Released (earnings closed), Fully closed) and **"Release all…"** (primary), enabled once the month
   has ended in IST.
2. **Overview table** (`GET ?yearMonth=`): Company (`companyName`), State (badge), Pending (`pendingNet`, with
   "{pendingCredits} credits" under it), Released (`releasedNet`), Released by · at (`earningsClosedBy.name` and
   `earningsClosedAt`; "—" while Open), Fully closed (`fullyClosedAt`), and **"Release…"** on each Open row
   (enabled once the month has ended). A row click opens the company card. No sortable headers. A row whose
   `companyName` is "Unknown company" (a deleted company) has no Release and no card: its own calls answer 404
   `Company not found`, so point to "Release all…" instead (it includes deleted companies); its month can't be fully
   closed.
3. **Company card** "{company} · {month}" (`GET /{companyId}/{yearMonth}`): a `.kv` with State, Pending
   (`pendingNet` · `pendingCredits`), Released (`releasedNet`), Released (earnings closed) at · by, Fully closed at
   · by, TRRN, challan number, challan filed on. A company picker on the card opens a company that isn't in the
   overview (no pay in that month).
4. **"Release and close"** card: "1. Release last month" (primary "Release…") and "2. Close fully" (danger "Close
   fully…"), each with a muted line on what it does (the mockup's texts).
5. **PF challan details** card: TRRN, challan number, filed on, and Save. Send all three each time.
6. "Paying Released pay into the wallet" is Coming later (wallet): build nothing for it on this screen. Withdrawals
   have their own screens (wallet v1, [docs/wallet-ui-guide.md](wallet-ui-guide.md)).

Confirm texts **(recommendation; the mockup's)**:

- Release: "Release {Month yyyy} for {company}?"
- Release all: "Release {Month yyyy} for every company that hasn't released it? Each company's Salary pay becomes
  Released."
- Close fully: "Fully closing is final: no reopen exists."

After a call, show a short result and reload the overview and the card **(recommendation)**: Release → "Released.
{n} Pending credits are now Released." (or "Released. No Pending pay to release."); a repeat → "Already released:
nothing changed."; Close fully → "Fully closed."; Release all → for example "1 company released. 9 Pending credits
are now Released. 2 companies had already released it." When `failures` isn't empty, add a table of the failed
companies (resolve `id` to a name once) with each `reason` as sent; the other companies are released.

#### Button rules

| Button | Enabled when |
|---|---|
| Release (row and card) | `state == OPEN` **and** the month has ended in IST (from the 1st of the next month), and the company isn't deleted ("Unknown company") |
| Release all | The month has ended in IST |
| Close fully | `state == EARNINGS_CLOSED`. Before the month's billing day the server refuses with a 422 that names the date: show it. Don't work out the billing day in the browser |
| Challan Save | The month view has an `id` (a close record exists) |

Release is safe to repeat: a repeat answers 200 with `changed: false` and `creditsReleased: 0`, keeping the first
release's time and actor (a released month never holds Pending pay: a late Salary day there starts Released). Close
fully on a fully closed month answers 200 with `changed: false`. No call of this screen answers 500 for a wrong state
any more.

#### Server texts

- 404 `Company not found`: an unknown or deleted company, on the read too (new in step 1i).
- 422 `December 2026 hasn't ended yet, so it can't be released or closed. It can be released from 1 Jan 2027.`
  (release, Release all and close fully; the month and date change).
- 422 `December 2026 can't be fully closed before its billing day, 5 Jan 2027: until then companies can still approve its attendance, and on billing day the system approves what is left.`
  (close fully; the billing day is the setting in force today).
- 422 `December 2026 can't be fully closed yet: it hasn't been released. Release it first ("Release last month"): that closes its earnings and releases its Salary pay.`
  (close fully on an Open month).
- 400 `The month overview has a fixed order (most Pending first) and can't be sorted.` (the overview with a `sort`).
- Release all, `failures[].reason`: the server's message, or `Unexpected error; see the server log.`
- Challan: 400 `At least one of trrn/challanNumber/challanFiledAt must be given.`; 404 `No month-close record yet for this company and month.`

#### Notes

- A release touches only Pending credits: Held (trial) and Forfeited credits never move. Close fully touches no
  credit.
- A day credited after its month was fully closed is paid in the next month that isn't fully closed
  (`payrollMonth`). Salary pay is Pending there until that month's release; a late day in a released (not fully
  closed) month starts Released (With the month).
- A Salary worker who leaves (the assignment ends, or its vacancy reaches its end date) gets that assignment's Pending
  pay released at exit (release kind At exit).
- Known limit: fully closing a month on its billing day **before** that night's 01:00 run makes the requests the
  night approves count in the next month (Pending there).
- Known limit (step 2b, Month days Fixed only): a month released before the walk has covered its last employed day
  (for example "Release last month" just after midnight on the 1st, before the 01:00 run) gets its month-end
  adjustments in the next month: the money is right, a month late. Before releasing on the 1st or 2nd, press Retry
  now (S6) so they are posted first.
- Known limit: "company suspended" ends no assignment today, so its workers' Pending pay waits for the monthly
  release (Phase 2).
- Azure dev: the first nightly run after the V82 deploy releases November 2026 (and any older month still holding
  Pending pay) for every company with pay in it.
- Closing checks no anomalies.

#### Differs from the mockup

- The mockup's "pretend today is" chips and its "Server answers" chips are mock-only (1.6).

#### Do not

- Work out Pending, Released or the billing day in the browser: every total and every refusal comes from the API.
- Call the company read once per company to build a list: use the overview.
- Show "Released" as paid out: it moves no money by itself (a paid withdrawal does, wallet v1).

**Coming later (wallet):** paying Released pay out from this screen. (Wallet v1 pays it through its own screens:
[docs/wallet-ui-guide.md](wallet-ui-guide.md).)

---

### S8. Reports: pay slip, earning calendar, salary sheet, ECR/ESIC (`rep`)

**Badge:** Live on Azure dev.
**Route:** the existing `/admin/payroll/reports`, with tabs "Pay slip", "Earning calendar", "Salary sheet",
"ECR/ESIC data".
**Permission:** `payroll.view_reports`. All four are read-only, one month at a time, every parameter required.

**Say which month it is:**

- Pay slip, salary sheet and ECR/ESIC take the **payroll month**: label the picker "Payroll month (credits paid in
  it)".
- The earning calendar takes the **work month**: label it "Work month (days worked)".

| Tab | Call | Inputs |
|---|---|---|
| Pay slip | `GET /api/v1/admin/payroll/reports/payslip?workerId&month` | worker, payroll month. Layout: P7 |
| Earning calendar | `GET /api/v1/admin/payroll/reports/earning-calendar?workerId&month` → rows | worker, work month |
| Salary sheet | `GET /api/v1/admin/payroll/reports/salary-sheet?companyId&month` → rows | company, payroll month |
| ECR/ESIC data | `GET /api/v1/admin/payroll/reports/ecr-esic-file?companyId&month` → rows | company, payroll month |

**Earning calendar** (one row per **credit**, every status, sorted by date then type; a day with a DAY and an
OVERTIME credit gives two rows):

- Columns: `creditDate`; `payrollMonth`; `companyName` ("Unknown company" when the company is missing); `jobType`
  (the credit type); `trial`; `status`; `gross`; `workerStatutory[]` (`name` and `amount`);
  `workerStatutoryTotal`; `fundTotal`; `deductions[]` (`deductionTypeName`, `amount`, `reason`);
  `totalDeductionsApplied`; `net`.
- **Correction rows (new in step 2a-2):** a correction credit is a row of its own on the day it corrects, after that
  day's own rows: `jobType` `CORRECTION`, `correction: true`, `correctsCreditId` (the credit it corrects), signed
  amounts (3.2) and its own `payrollMonth` (the corrected day's month, or a later one when that month was already
  released). Show a "Correction" badge and indent it under the day **(recommendation)**.
- **Month-end adjustment rows (new in step 2b):** a `MONTH_END_ADJUSTMENT` credit is a row of its own dated on the
  month's last employed day and listed last on that date, after the day's own rows and corrections (a later
  difference row after the earlier ones): `jobType` `MONTH_END_ADJUSTMENT`, `correction: false`, signed amounts
  (3.2), no statutory lines or deductions, and its own `payrollMonth` (a later one for a difference posted after its
  month's release). Show a "Month-end adjustment" badge and set it apart from the day: it isn't a day worked
  **(recommendation)**.
- `creditId` opens the S5 detail. Check-in and check-out are not here on purpose: join S3b by date.
- An unknown worker gives an empty list.
- Empty: "No credits in this work month." **(recommendation)**.

Payable credits (pay slip, salary sheet, ECR/ESIC) are `PENDING` and `RELEASED` since step 1i; `HELD` and
`FORFEITED` are left out. The earning calendar lists every status.

**Salary sheet** (one row per worker with a payable credit at the company that month, sorted by `workerCode`):

- Columns: `workerCode`, `workerName`, `creditDaysCount` (the days counted by the day rule below; it can exceed the
  month's days), `totalGross`; then one column per distinct earning (`earnings[]` `name` plus `goesTo`);
  `totalToFunds`; then one column per distinct statutory line (`statutory[]` `name` plus `paidBy`);
  `totalWorkerStatutory`, `totalCompanyStatutory`, `totalDeductions`, `totalNet`; then `pendingNet` and `releasedNet`
  (step 1i: the net split by money state, each rounded up per worker on its own).
- Build the column set from the union of the rows' entries (that is layout, not money). A row without an entry for a
  column shows "—".
- The operations mockup splits these columns into three cards on the tab: "Salary sheet" (the totals per worker),
  "Earnings per worker" and "Statutory per worker". Either layout is fine; the bindings are the same.
- Unknown company: 404. No credits: an empty list.
- **The day rule (`creditDaysCount`, new in step 2a-2):** a date counts only when the worker has a `DAY` or
  `SALARY_DAY` credit for it paid in this month, and that credit plus its corrections paid in this month nets above
  zero in gross. So a day corrected to Absent drops out, a date whose only credit paid this month is extra pay (for
  example overtime approved a month late) doesn't count, and a worked week-off is one day. A correction paid in a
  later month never adds or removes a day here: a closed month never changes, and the later month shows the money
  only. Days of an earlier month paid this month count too. It is an interim rule, for the CA to confirm (plan
  `docs/payroll-redesign-plan.md` §18 AS-64). Show the number as sent.
- Correction credits paid in the month are in every amount of the sheet, signed.
- **Month-end adjustment (new in step 2b):** a row with adjustments paid this month has one more `earnings[]` entry
  after the component entries: `Month-end adjustment` (`lineKind` `MONTH_END_ADJUSTMENT`, no `payComponentId`,
  `kind` or `workMonth`), adding up every adjustment paid this month whatever month it adjusts (the pay slip shows
  them per month). Put its column after the component columns **(recommendation)**. It is signed and rounded like
  every month figure, and `creditDaysCount` never counts it.

**ECR/ESIC data** (one row per worker with EPF or ESIC lines):

- Columns: `workerCode`, `workerName`, `uanNumber`, `esicNumber` (a "missing" warning badge when absent; it is also
  a `MISSING_UAN` or `MISSING_ESIC` anomaly), then `fields[] {reportField, categoryCode, paidBy, wages, amount}`
  (EPF first, then ESIC). Since step 2a-2 a correction's statutory lines count in the month the correction is paid:
  their signed base and amount differences are added to that month's `wages` and `amount`. A month-end adjustment
  (step 2b) carries no statutory lines for now (interim, until the CA answers), so it is never in this data.
- **Sensitive:** UAN and ESIC numbers come unmasked, because the files need them. Keep them masked on screen by
  default (all but the last 4 characters), as the operations mockup does **(recommendation)**. Show the full numbers
  only on this tab, never log them, and never put them in URLs.
- This is the filing **data**, not an upload-ready government file.

**All tabs:** 400 `Missing parameter '{name}'` and `Invalid value for parameter '{name}'`; 404 for an unknown worker
(pay slip) or company (salary sheet, ECR/ESIC); an empty month is a 200 with zeros or an empty list.

#### Differs from the mockup

- The mockup names the fourth tab "ECR and ESIC"; the app's existing name ("ECR / ESIC Data") is fine. Its salary
  sheet comes in three cards (see "Salary sheet" above).
- No mockup shows the month-end adjustment rows of the earning calendar or the salary sheet yet (step 2b): add them
  as above.

#### Do not

- Cross-foot or "fix" totals: every month figure is rounded up on its own.
- Sum lines per company or per section, or derive a total from `lineItems`.

**Coming later (Phase 3):** government file templates.

---

### S9. Designation pay settings: statutory switches and the gross pay cap (`desig`)

**Badge:** Live on Azure dev.
**Route:** one shared "Payroll" card on both designation edit pages: `/admin/designations/edit/[id]` and
`/admin/industries/designations/[id]/edit/[designation_id]`.
These replace the old `PUT /admin/masterdata/designations/{id}/statutory-settings` and the `pfEnabled`,
`esicEnabled` and `gratuityEnabled` fields (removed).

#### Statutory switches (section of the card)

| UI | Call | Permission |
|---|---|---|
| Table | `GET /api/v1/admin/payroll/designations/{designationId}/statutory?asOf=` → `{designationId, designationName, asOf, categories[{statutoryCategoryId, code, name, enabled, current, upcoming[]}]}`; `current` and each `upcoming[]` entry: `{id, enabled, effectiveFrom, reason, status, createdBy, createdAt}` | `payroll.setup_view` (hide the section without it) |
| "Change from a date…" | `PUT /api/v1/admin/payroll/designations/{designationId}/statutory` `{effectiveFrom, reason, switches[{statutoryCategoryId, enabled}]}` → `{designation, message, warnings}` | Super Admin |
| Cancel a scheduled change | `DELETE /api/v1/admin/payroll/designations/{designationId}/statutory/{switchId}` (the `upcoming[].id`) → `message` `Scheduled change cancelled.`, `warnings` | Super Admin |

- Columns, as in the operations mockup: Category (`name`); "On {asOf}" (an On or Off badge from `enabled`); Since
  (`current.effectiveFrom` with its reason and who made it, or "On by default (no change on record)" when `current`
  is missing); Scheduled changes (each `upcoming[]` as "From {date}:" and an On or Off badge, its reason, and
  Cancel; "None" when there is none).
- Dialog: date (from tomorrow, IST), reason (required, up to 500 characters), and an On/Off choice per category.
  Send only the categories that change.
- Toast: the server's `message`, for example `From 01-Jan-2027, Apprentice: EPF Off, ESIC Off. Until then the
  current switches stay.`
- Note (reuse the P2 note): a category applies to a credit only if it is active in the law, switched on in the
  Pay Structure, switched on for the designation, and the worker is eligible.
- Texts: 404 `Designation not found`; 422 `Reason is required.`, `Pick a future date.`, `Pick at least one category
  to switch.`, `Unknown statutory category.`, `EPF is listed twice.`, `Choose On or Off for EPF.`, `A change for EPF
  from 01-Jan-2027 is already scheduled. Cancel it first.`, `EPF is already Off on 01-Jan-2027.`; a reason over 500
  characters is a 400 field error ("size must be between 0 and 500"); cancel: 404 `Designation switch change not
  found`, `This change was already cancelled.`, `This switch is in force since 01-Jan-2026. A switch in force can't be
  cancelled; schedule a new change instead.`

#### Gross pay cap (section of the card)

- Read: `GET /api/v1/admin/masterdata/designations/{id}` → `maxDailyGrossPayCap` (missing means no cap)
  (`designation.view`).
- Edit (Super Admin): `PUT /api/v1/admin/masterdata/designations/{id}/gross-pay-cap`
  `{maxDailyGrossPayCap: number or null}` (null removes the cap; above 0; at most 8 digits before the point and 2
  after). The answer is the usual envelope with the designation, although Swagger shows a bare object.
- Error: 400 `Request validation failed` with a field error on `maxDailyGrossPayCap` (`must be greater than or equal
  to 0.01`).
- Help text (frontend): "Checked at publish for Salary and Daily vacancies against the quote's daily gross pay; the
  Payroll Setting “Gross pay cap enforcement” decides Warn or Block."

#### Do not

- Work out which switch applies on a date: use the server's `enabled` for `asOf`.
- Compare pay against the cap in the browser.

---

### S10. Vacancy type rules (inside `vac`)

**Badge:** Live on Azure dev.
**Placement:** no page of its own. A read-only line under the Vacancy type select in P5 (row 2 of the "Vacancy" card).
**Call:** `GET /api/v1/admin/vacancies/type-rules` (`vacancy.view`) → `[{vacancyType, payoutFrequency}]`, a plain
list in type order. Cache it per session.

- "Payout: Monthly" for `SALARY`, "Payout: Daily" for `DAILY`, `HOURLY` and `PIECE_RATE`, read from the endpoint.
- Never send `payoutFrequency`: it was removed from the request (ignored if sent).
- Remove `PAYOUT_FREQUENCIES` (with `WEEKLY`), `FIELD_KEYS`, `getFieldConfigAPI`, the Field Config page and its route.
- The vacancy form always shows lunch, trial and week-off days.

---

## 6. Not built yet: the "Coming later" list

Don't build any of these: no menu item, button or placeholder (decided 24 Dec: "Coming later" means "do not
build").

| Item | Where it would appear | Step |
|---|---|---|
| Paying Released pay out from month close (wallet v1 pays it through its own screens: [docs/wallet-ui-guide.md](wallet-ui-guide.md)) | S7 | wallet |
| Recovering "to recover" amounts from these screens (released pay owed back after a correction or a month-end adjustment; since wallet v1 it lowers what the worker can withdraw) | P7, S5, S5b | wallet |
| Automatic arrears for a late minimum wage (today staff settle the credits already made by hand) | P8 | a later step, after the CA answers |
| Cancellation Compensation calculator and charge | P1, P4 | Phase 2 |
| Minimum-wage top-up billing and alerts; invoice data | S5 | Phase 2 |
| Government file templates | S8 | Phase 3 |
| Company decisions, owner approval of a forgotten check-out, reminder e-mails, the company vacancy form, the worker payslip and overtime line | S1, P5, P7 | portal |

The statutory impact counts and notices to companies (P2) left this list: they are built in step 2d, on Azure dev since
27 Dec 2026, revision 0000087 (P8).

Pay terms "Move to a newer version…" and "Break a lock…" (P6) left this list too: they are built and tested in step
2e on 27 Dec 2026 (V89), on Azure dev since 27 Dec 2026, revision 0000089.

The festival calendar and `FESTIVAL_WORK` credits left this list: they are built and tested in step 2f on 29 Dec 2026
(V97, P9). Festival Pay is never set per vacancy: each festival sets its own multiplier.

---

## 7. Payroll screens without a mockup

Use the design kit for these too.

- **Deductions** (`/admin/payroll/deductions`, existing; reworked by the deduction fix, 29 Dec 2026, `V96`, plan §18
  AX). Contract: [`docs/payroll-api.md`](payroll-api.md) §6.2. **Breaking:** create and bulk no longer take
  `companyId`/`workerId` but a required `vacancyApplicationId` (the worker's row on the vacancy); bulk `targets` are
  `[{vacancyApplicationId}]` and a failure's `id` is that `vacancyApplicationId`; the response's `appliedAt` is now
  `fullyRecoveredAt`. The type is still `deductionTypeId` from `GET /api/v1/admin/payroll/deduction-types?status=ACTIVE`
  (show `name`).
  - **Two ways in.** (1) The vacancy worker row menu "Add deduction" (the easy one): the row's `id` *is* the
    `vacancyApplicationId`; show the worker's name and the vacancy code as fixed text. Offer it only on an active row
    (`status` `ACCEPTED`, no `assignmentEndedAt`). (2) "+ Add deduction" on the Deductions page: pick the company, then
    one of its vacancies, then a worker row from `GET /api/v1/admin/vacancies/{vacancyId}/applications` (active rows
    only). "Whole vacancy" = bulk with every active row.
  - **The dialog fields:** Deduction type; One-time / Recurring (always send `recurring`); Amount, labelled "Amount to
    recover" for one-time and "Amount per worked day" for recurring; **"Cut from (date)"** (`deductFrom`, a date
    picker with no day before today, pre-filled with today or the vacancy's first day when it starts later, none
    after the vacancy's last day); **"Until (optional)"** (`deductUntil`, recurring only: hide it for one-time;
    empty = until the worker leaves; none after the vacancy's last day); Reason, with the hint "Name what it is for,
    e.g. Canteen, December or Advance of 20 Dec". The date can't be in the past because pay already credited can't be
    cut: for money owed for an earlier day, start today and name the day in the reason.
  - **Preview before Save** **(recommendation)**: when the type, amount, kind and dates are filled, call
    `POST /api/v1/admin/deductions/preview` with the same body (debounced, drop late answers, 3.8) and show its
    `notes` as sent in an info box above Save. Its notes say, for example, that today's pay is already credited (the
    worker checked out), so the deduction starts with the next worked day, or that a different admin must approve it.
    A preview answers with the same errors as Save would.
  - **Date errors:** 422 "The deduction's dates don't fit." carries one `fieldErrors` entry per problem, field
    `deductFrom` or `deductUntil`: show each message under its field (3.5). An ended assignment answers 422 "This
    worker's assignment to VAC… has ended, so there is no pay left to deduct from."
  - **The list columns** **(recommendation)**: Worker, Vacancy (`vacancyCode`), Type (`deductionTypeName`), Amount
    (one-time: `amount`; recurring: "`amount` / worked day"), Dates (`deductFrom` – `deductUntil`, or "until the
    worker leaves"), Deducted (`totalDeducted`), Remaining (`amountRemaining`, one-time only; "—" for recurring),
    Status (`status`, below), Approval (`approvalStatus`), Actions. Filters: company, worker, vacancy (`vacancyId`),
    type, approval status, created dates. A vacancy worker row can link to the list with `vacancyApplicationId`.
  - **Status labels** **(recommendation)**: `PENDING_APPROVAL` "Waiting for approval" (warning), `SCHEDULED`
    "Starts {deductFrom}" (info), `ACTIVE` "Active" (success), `RECOVERED` "Fully recovered" (neutral), `ENDED`
    "Ended" (neutral), `NOT_RECOVERED` "Not recovered: {amountRemaining}" (danger; the worker left first; it never
    blocks their exit), `STOPPED` "Stopped" (neutral, `stopReason` in a tooltip), `REJECTED` "Rejected" (neutral).
  - **Stop button**: show it for `PENDING_APPROVAL`, `SCHEDULED` and `ACTIVE`, to admins with `deduction.create`. It
    opens a dialog with a required Reason (up to 500) and the text "Nothing more will be cut. What was already cut
    stays cut." Call `POST /api/v1/admin/deductions/{id}/stop` `{reason}`; on 422 show the message as sent.
  - **Approve / Reject** (`deduction.approve`): unchanged, only on `PENDING_APPROVAL`; a stopped deduction can't be
    decided.
- **Anomalies** (`/admin/payroll/anomalies`, existing, `payroll.manage_anomalies`). Types: `MISSING_UAN`,
  `MISSING_ESIC`, `MISSING_DOB` (new), `NEGATIVE_NET`, `DEDUCTION_CAPPED`, and five types new in step 2a (labels in
  4.3). Show each row's `details` as sent. Contract: §6.3.
  - `CORRECTION_LIMITED` (step 2a-1): a correction's statutory increase was cut by the month's wage ceiling, so less
    was deducted than the corrected day alone would take.
  - `DEDUCTION_OVER_WALL` (step 2a-1): after a correction lowered a day's pay, the deductions already taken on it no
    longer fit the minimum-wage wall or the 50%-of-wages wall. Nothing is refunded automatically: an admin settles
    it by hand.
  - `MONTH_NET_NEGATIVE` (step 2a-2): a worker's payable net for one payroll month (Pending and Released credits, at
    every company) is below zero. One is open per worker and month, and `periodMonth` (`yyyy-MM`; **new in step
    2a-2**, left out for every other type) names the month: show it as "October 2026" next to the type. It resolves
    by itself, with no admin, once the month's net is back at zero or more; its `resolutionNote` then reads
    `Resolved automatically: the month's net is back at ₹0.00.` (the amount varies). **No Resolve button on it:** a
    resolve answers 422 `This anomaly resolves by itself once the worker's net for the month is back at zero or
    more, so it can't be resolved by hand.` Its `details` read, for example, `The worker's net pay for October 2026
    is ₹120.00 below zero after this credit. It resolves by itself once the month's net is back at zero or more.`
    Since step 2b a month-end adjustment can raise it too: in a Fixed month where every working day was an unpaid
    absence, the adjustment can take back all of the month's salary while the statutory already withheld on its paid
    days stays (interim, until the CA answers). An adjustment never raises `NEGATIVE_NET`.
  - `RELEASE_SHORTFALL` (step 2a-2): a trial release couldn't take part of its lines off a month's running totals,
    which stay at zero. Its `details` name the components and amounts and end `Check that month's PF/ESIC
    figures.` Resolve it by hand once checked.
  - `ARREARS_NOT_AUTOMATIC` (step 2a-3): a late notice changes rates, but payroll
    couldn't work out this credit's arrears by itself (a statutory line capped at a ceiling, moved at an age or cut by
    an earlier correction, a notice that changes more than rates for that credit, or a saved calculation that can't
    be read). None of its rows got arrears. `statutoryCategoryVersionId` (new in step 2a-3, on this type only) names the notice: link it to S5c.
    Staff settle that credit's arrears by hand, then resolve it as usual; a notice raises it at most once per credit,
    even after it was resolved. Its `details` read, for example, `The late government notice of 20-May-2026 for EPF
    (from 01-Apr-2026) changes rates, but this credit's Employee PF was capped at a ceiling, moved at an age or cut by
    an earlier correction, so no arrears were worked out automatically for any of this credit's rows: settle them
    by hand.`
  - The list has no `periodMonth` filter: filter by type and worker.
- **Company attendance settings** (`/admin/attendance/settings`, existing). `GET` and `PUT
  /api/v1/admin/attendance/settings/{companyId}` (read `attendance.view`, write Super Admin), now with
  `normalDayApprovalMode` (`AUTO` or `MANUAL`) next to the late-arrival, overtime and week-off-work modes. The grace
  range hint reads `GRACE_PERIOD_MIN_MINUTES` and `GRACE_PERIOD_MAX_MINUTES` (`current.value`) from
  `GET /api/v1/admin/payroll/settings`, which needs
  `payroll.setup_view` **(open question)**. Contract: [`docs/attendance-api.md`](attendance-api.md) §4.1.
- **Legacy money pages** (`salaryCalculationUtils.js`, `salary/config`, `salary-structure`, `deductionsettings`, the
  legacy Payroll menu): delete them; never port them.
- **Step 2d parts** (built and tested 26 Dec 2026 (V87, V88), on Azure dev since 27 Dec 2026, revision 0000087): the impact box of the statutory,
  Payroll Settings and minimum wage previews, the minimum wage form and list, and the Change notices screen have no
  mockup. Everything is in P8.

---

## 8. Open questions

Build the workaround until each one is decided.

| # | Question | Workaround now |
|---|---|---|
| 1 | Festival Pay is an editable pay option in the API, but its festival days come only with the festival calendar (Phase 2). Show it or hide it on the vacancy form? | **Decided 23 Dec: hide it.** The plan sets the festival multiplier per festival in the company's festival calendar (plan §16 Phase 2), so leave it out of `payValues` (the server uses the default). **Since step 2f** the API answers it `editable: false` with a `note` and refuses it in `payValues` (P5) |
| 2 | The Activate toast told admins to use "Vacancy pay terms → Move", but Move is Phase 2 | **Resolved 23 Dec:** the message ended "Running vacancies keep their version." Since step 2e (on Azure dev since 27 Dec 2026, revision 0000089) Move is built, and the message ends "Running vacancies keep their version. Use Move to a newer version on a vacancy's pay terms to move them." (P1, P6). Show it as sent |
| 3 | Show `companyStatutory` on the admin payslip? | **Decided 24 Dec: show it** in a separate "for information" block, as the setup mockup v3.5 does (it is never part of the worker's totals) |
| 4 | Worker and company names on the credits list | Resolve each distinct id once per page (`useEntityNames`) |
| 5 | `credited` and a face-verified check-out flag on the approvals queue item | Keep Approve and Reject; show the 422 text |
| 6 | `vacancyType` on the attendance report row (for "Record units") | Read it from the assignment, or rely on the 422 text |
| 7 | Month close in the wrong state answers 500, not 422 | **Resolved in step 1i:** a repeat release or close fully answers 200 with `changed: false`; close fully on an unreleased month answers a 422 with the server's text (S7) |
| 8 | The grace range hint on Company attendance settings needs `payroll.setup_view` | Hide the hint without that code |
| 9 | A per-company block and UAN on the payslip | Leave them out |
| 10 | Should the cost preview carry the gross pay cap result? | Show the publish warning or 422 |
| 11 | Neither mockup has the step 2a-2 screens: the "Correct this day" dialog (S2), the correction rows and review dialog (S1), the corrections list (S5b), the pay slip's Corrections block (P7) | **Done 25 Dec:** the operations mockup v1.2 has them all, the Corrections block on its pay slip tab (the same screen as P7). The setup mockup v3.5's payslip still has none |
| 12 | The queue item has no paid-in months and no `newCreditTypes` for a correction | Show them from the checker's preview in the review dialog (S1) |
| 13 | A credited Salary week-off with no attendance row has no S2 page and no S3b cell | Offer "Correct this day" on the S5 detail of its credit, with `vacancyApplicationId` and `creditDate` **(recommendation)** |
| 14 | The corrections list (S5b) has no worker or assignment filter, and its order is fixed | Filter by company and month; for one worker, use S5 with `workerId` and `creditTypes=CORRECTION` |
| 15 | The salary sheet's day rule is an interim rule, for the CA to confirm (plan `docs/payroll-redesign-plan.md` §18 AS-64) | Show `creditDaysCount` as sent |
| 16 | A correction paid in a later month is limited by the wage ceilings of both months: an interim rule until the CA answers (plan `docs/payroll-redesign-plan.md` §18 AS-43) | Show the preview's `warnings[]`, the statutory line notes and the `CORRECTION_LIMITED` anomaly as sent |
| 17 | The overtime mode in force on the work date isn't in any answer (`GET /api/v1/admin/attendance/settings/{companyId}` gives today's) | Show the Overtime minutes field with the help text "Manual overtime mode only"; on the Auto-mode 422, clear and hide it, then preview again |
| 18 | The day history's decisions (S2) carry no correction details (reason, facts) | Show a pending correction from S1 (`subject=CORRECTION`, `vacancyApplicationId`, `from` = `to` = the date); once approved, "Changes" carries its reason |
| 19 | The late-notices view (S5c, step 2a-3) has no mockup yet | Build it from S5c with the design kit (section 2), as a tab next to the corrections list **(recommendation)** |
| 20 | The corrections list (S5b) has no notice filter: `source=LATE_NOTICE` lists the arrears of every notice | Filter by `source` and month, and match rows to the notice by `statutoryCategoryVersionId` |
| 21 | No mockup shows step 2b yet: the `MONTH_END_ADJUSTMENT` credit and its detail block (S5), the adjustment rows of the pay slip (P7), the salary sheet and the earning calendar (S8), and the new Month days note (P4) | Build them from those sections with the design kit (section 2) |
| 22 | The month-end adjustment carries no PF, ESIC, Bonus or EL and isn't in the ECR/ESIC data: an interim rule until the CA answers (plan `docs/payroll-redesign-plan.md` §18 AU), so production keeps Month days on Calendar | Show the amounts as sent; build no switch or block for Fixed (P4) |
| 23 | No mockup shows step 2d yet: the impact box of the statutory, Payroll Settings and minimum wage previews, the minimum wage form's late-notice option and status rules, and the Change notices screen | Build them from P8 with the design kit (section 2) |
| 24 | The Change notices screen shows each email as queued, not delivered: delivery is tracked in the email outbox and by the mail provider, which no admin API shows | Label `queuedAt` "Queued"; never say "Delivered" (P8c) |
| 25 | The reminder's timing (3 days before, at 09:00 IST) is server configuration and in no API answer (since step 2e, a pay terms change's save `notes[]` names the days, as sent: P6) | Write "a few days before the change" in screen texts, not "3 days" **(recommendation)**; show the step 2e save notes as sent |
| 26 | Step 2d's build choices, approved by the owner on 27 Dec 2026 (plan `docs/payroll-redesign-plan.md` §18 AV-6 to AV-21: the reminder, who is emailed, which vacancies count, which settings tell companies, the money estimates, the email) | Build to P8 and show every count, text and figure as sent, so a later change needs no frontend work |
| 27 | A company owner's email can't be edited yet, so a company whose owner email is wrong isn't told until it is fixed in the database | Nothing to build: `lastSummary` counts the companies without an active owner, and `recipients[].email` shows the address used (P8c) |
| 28 | Step 2e's build choices wait for the owner's review (plan `docs/payroll-redesign-plan.md` §18 AW-5 to AW-34: the dates, the target of a move, the lock break's limits, the type move, the checks' texts, the money, the notes, the new pay terms fields, the activation message). AW-1 to AW-4 are the owner's answers of 27 Dec | Build to P6 and show every count, text and figure as sent, so a later change needs no frontend work |
| 29 | Workers aren't messaged about a pay terms change yet (no worker app or SMS template), and no endpoint lists the workers recorded to tell | Show only the counts (`workersToNotify`, and `workers` per vacancy); build no worker list (P6) |
| 30 | Pay that goes down for a vacancy's current workers is only warned about: plan §17 item 45 waits for the lawyer | Show the warnings as sent, in yellow; they never block Save (P6) |

---

## 9. Checklist before a screen is done

- [ ] The layout follows the mockup screen (cards, tabs, tables, dialogs) and the design kit of section 2, in
      light and dark mode.
- [ ] Every number and total on screen comes from the API; nothing is summed or re-rounded in the browser.
- [ ] Every label and message is the server's text, shown exactly.
- [ ] Money is ₹, Indian grouping, 2 decimals (3 for Hourly quotes and Try it); missing values show "—".
- [ ] Dates and times are shown in IST and sent as the API expects.
- [ ] Field errors sit under their inputs; field-less errors sit in the red box above the buttons; 403 and 409 are
      handled.
- [ ] Read and write actions follow the permission table; Super-Admin-only actions use `superAdmin`.
- [ ] Loading, empty and error states exist, with the texts of section 5.
- [ ] Nothing from the "Coming later" list is built.
- [ ] Live checks are debounced and late answers are ignored.
- [ ] Corrections (step 2a-2): Submit and Approve send the `fingerprint` of the latest preview, a 409 leads to a
      new preview, and bulk approve never includes a `CORRECTION`.
- [ ] Late notices (step 2a-3): nothing offers to run, retry or finish a pass, and a `LATE_NOTICE` correction shows
      "Posted by payroll", never an empty maker or checker.
- [ ] Month-end adjustments (step 2b): no "Correct this day" or edit on one, no link to S2, never counted as a day,
      and its amounts and "To recover" shown exactly as sent.
- [ ] Impact previews and change notices (step 2d): the impact box shows every count, figure and text as sent (no
      total of the top companies, no per-day figure turned into a month); the late-notice switch shows only for a
      Super Admin; a minimum wage offers "Switch off" only before its date and never "Switch on"; the Change notices
      screen has no resend button, never says "Delivered", and opens a notice's detail only for an admin who also
      has `company.view`.
- [ ] Pay terms changes (step 2e): only a Super Admin sees "Change the pay terms", "View change" and Cancel; Break a
      lock offers only `breakable` values, inside `companyMin` to `companyMax`; the preview's impact, money, rows
      and notes are shown as sent and never block Save; a save shows its `notes[]` as sent and reloads the pay
      terms; a 409 leads to a new preview; a cancel asks for a reason and is offered only before the change's date.
