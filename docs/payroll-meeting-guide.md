# Payroll meeting guide: how it works, how to test it, and what is left

For the payroll review meeting of the backend developer, the frontend developer and the PO. Written 27 Dec 2026, in simple words, with examples. Every fact comes from the repo's docs and code, and each half of the guide was fact-checked against them. Nobody ran a build or a test to write it.

## The short version (read this first)

**What payroll does.** A Super Admin sets the pay rules once: Pay Structures, the law (EPF, ESIC, Gratuity), minimum wages and Payroll Settings. An admin publishes a vacancy, and publishing locks its pay deal. Each finished work day turns into a **credit** (a saved pay line) by itself. Daily, Hourly and Piece Rate pay is released at once; Salary pay waits until the month is released. Payslips and reports read the credits. Wrong pay is never edited: a **correction** adds a new credit for the difference.

**One example.** Worker Ravi has a Daily vacancy at Rs 1,000 a day, shift 09:00 to 18:00. Ravi works 09:00 to 19:00.

- The day becomes a `DAY` credit of Rs 1,000. After Employee PF and ESIC (Rs 63.75) Ravi keeps Rs 936.25, or Rs 886.25 after a Rs 50 food deduction.
- The extra hour waits in the approvals queue as overtime. Once a second admin approves it, it becomes an `OVERTIME` credit of Rs 125.
- Ravi's payslip shows gross Rs 1,125.00 and net Rs 1,011.25, all Released. Released means officially credited: since wallet v1 (`docs/wallet-api.md`) it is what Ravi can withdraw, and money moves when a withdrawal is paid.

**Where we are.**

- **Done:** everything built so far is live on Azure dev, with the last steps added between 24 and 27 Dec 2026. That is Phase 1 (steps 1a to 1i) and Phase 2 steps 2a, 2b, 2d and 2e. It adds up to 104 payroll endpoints, and 4,049 automated tests pass.
- **Left:**
  - Step 2f, the company festival calendar and Festival Pay, is next.
  - Step 2c, month-end rounding, waits for the CA.
  - Step 2g (minimum-wage top-up alerts) and step 2h (Cancellation Compensation) come later.
  - Billing companies belongs to a separate module that is not built yet. The worker wallet is built as v1 (`docs/wallet-api.md`): withdrawals an admin asks for and finance pays by hand.

**The six points to raise in the meeting.**

1. **Ask for the newest frontend code first.** The frontend code on GitHub (branch `dev-test`, 23 Dec 2026) still calls the old payroll APIs: none of the 14 must-fix (P0) items are in it. The frontend developer's newer work is not pushed, so ask them to push it or share a preview link (section 9).
2. **The deployed admin panel has broken payroll screens** until that new code ships, for example credits, month close and the minimum wage screen (section 9).
3. **Some saves send real e-mails** to company owners on Azure dev:
   - statutory changes;
   - Payroll Settings changes;
   - minimum wages;
   - Move and Break a lock;
   - and the cancels of all of these.

   Use test companies with test mailboxes (section 0.1).
4. **Some actions can't be undone** on Azure dev. Agree first before you:
   - activate a Pay Structure draft;
   - release or fully close a month;
   - post a correction;
   - save a late government notice.

   See section 0.1.
5. **Decisions are waiting:**
   - the owner's review of build choices (for example AW-5 to AW-34 for step 2e), the three Earned Leave rules and point AT-13;
   - 45 questions for the CA and the lawyer.

   See section 10.
6. **Six small backend follow-ups are still open.** The frontend uses a workaround for each one (section 8).

**How to use this guide in the meeting.** Follow the agenda in section 11. Run the full test in section 3. Use section 4 for each screen. When something looks wrong, use section 0.2 to find out whether it is a frontend or a backend problem.

| Section | What is in it | Most useful for |
|---|---|---|
| 0 | Where to test, the logins, Azure dev facts, frontend bug or backend bug | Everyone |
| 1 and 2 | Payroll in 5 minutes; words we use | PO |
| 3 | One full test, from start to end | Frontend developer, PO |
| 4 | Each screen: how it should work, what to test, what must be refused | Frontend developer |
| 5 | All 104 payroll APIs and the rules every API follows | Developers |
| 6 and 7 | What is done; what is left | Everyone |
| 8 | Gaps and known limits | Everyone |
| 9 | What the frontend code on GitHub shows; the must-change checklist | Frontend developer |
| 10 | Decisions waiting | PO |
| 11 | Meeting agenda and questions | Everyone |

## 0. How to use this guide

This guide is for the payroll meeting. It has three readers:

- the PO, who decides how the product should behave;
- the frontend developer, who connected the admin panel (`atw-admin`) to the payroll APIs;
- the backend developer, who built those APIs.

It has two parts:

- **Part A** (sections 0 to 4): how payroll works, the words we use, one full test, and how each screen should work and how to test it.
- **Part B** (sections 5 to 11): the APIs (5), what is done (6), what is left (7), gaps and known limits (8), what the pushed frontend code shows (9), decisions waiting (10) and a meeting checklist (11).

How to read a test table: "What to do" is the step. "What should happen" is the right result. If the screen shows something else, follow 0.2.

Labels used in this guide:

- **Live**: works on Azure dev today.
- **Known limit**: works, with a limit we know about.
- **Not built yet**: don't build it and don't test it.
- **Waiting for a decision**: waits for the owner, the CA (chartered accountant) or the lawyer.

All facts come from the repo's docs and code, as of 27 Dec 2026. Nobody ran a build or a test to write this guide. Server messages are quoted exactly, so the screen should show the same words.

### 0.1 Where to test

**The backend: Azure dev**

Every screen in this guide is **Live** on Azure dev, up to step 2e (revision 0000089, 27 Dec 2026). The exceptions are marked **Not built yet** or **Waiting for a decision**.

| What | Where |
|---|---|
| Backend base URL | `https://ca-atw-be-dev-si-01.mangocliff-a44a4caf.southindia.azurecontainerapps.io` |
| Swagger UI (live API docs; the page needs no login) | base URL + `/swagger-ui/index.html` |
| OpenAPI JSON | base URL + `/v3/api-docs` |
| Health check | base URL + `/actuator/health` |
| Local backend (a developer's PC) | `http://localhost:8080` |

Every API path starts with `/api/v1`, for example `/api/v1/admin/payroll/credits`. Login and token rules are in 5.1. Swagger and Postman details are in 5.3.

**The admin panel (`atw-admin`)**

- Browsers may call Azure dev from five sites only: `https://atw-admin-atw14.vercel.app`, `https://atw-admin-pearl.vercel.app`, `https://atw-admin-git-dev-test-atw14.vercel.app`, `https://admin-dev.anytimework.in` and `http://localhost:3000`. Any other site gets 403.
- Test the frontend developer's newest build. The deployed `atw-admin` has broken payroll screens until the new frontend ships (section 9).
- By default the pushed frontend calls `https://api-dev.anytimework.in/api/v1`. That is the same Azure dev backend under a friendlier name: checked on 27 Dec 2026, the name points (DNS CNAME) to the container-app address above, and its health check answers `UP`. So results from either address come from the same server and the same data.

**Postman**

- Import every file in the repo's `postman/` folder: 12 collections and 2 environments. Pick the environment "ATW Backend - Azure Dev".
- For payroll, use ATW-Payroll, ATW-Attendance, ATW-Vacancy, ATW-Masterdata (Minimum Wage Rates) and ATW-Auth-Account.
- Type your user name and password as the **Current value** only. The Initial value is saved into the file.
- Run Auth › Login (step 1 - password). Type the e-mailed code into `testOtp`. Run Auth › Verify OTP (step 2 - 2FA). After 15 minutes, run Auth › Refresh Token.
- Never put a password, login code or token in a document, a Postman file, a commit or a bug report.

**Who logs in as what**

Ask the backend developer for the logins. You need at least two admin accounts. Three is easiest:

| Login | What it is for |
|---|---|
| Admin A: a Super Admin | Sees every screen and every Super Admin button. Makes requests (the "maker"). |
| Admin B: another admin with `attendance.approve`, or a second Super Admin | Decides Admin A's requests (the "checker"). Nobody can approve their own request (two exceptions, see 4.9). |
| Admin C: an admin with view codes only (for example `payroll.setup_view`, `payroll.view_credits`, `attendance.view`) | Checks that read-only screens show no change buttons, and that a direct call gets 403. |

- Login has two steps: the password, then a 6-digit code sent by e-mail. The code lasts 10 minutes, so the tester needs that mailbox.
- A Super Admin passes every permission check. Some actions are Super Admin only: no permission code opens them.
- No role gets the payroll, attendance or deduction codes automatically: the migrations give them to no role. A Super Admin gives them on the Roles screens before testing with Admin B or C. Until then, only a Super Admin sees the Payroll Setup screens.

**Azure dev facts every tester must know**

- Everyone shares the same data. It is all test data, but other people use it too.
- These actions can't be undone. Agree with the team first, and use only data you created:
  - activating a Pay Structure draft;
  - creating a statutory category;
  - releasing a month ("Release all" does it for every company) or closing it fully;
  - posting an attendance correction (approving one, or sending one that approves itself);
  - saving a late government notice (it posts arrears).
- These saves send **real e-mails** to company owners: statutory saves and cancels; Payroll Settings changes that reach companies; minimum wage saves and switch-offs; pay terms moves, lock breaks and their cancels. Preview first to see who would be told. Use companies whose owner e-mail is a safe test mailbox.
- Background jobs run on India time (IST): at 5 past every hour (forgotten check-outs), at 01:00 every night (the nightly job, see 4.15) and at 09:00 every day (reminder e-mails).
- Billing day is 5 (the seeded value). At 01:00 on 5 Jan 2027 the system approves requests still pending from December 2026 or earlier, except corrections. It also releases December Salary pay that nobody released.
- November 2026 is already released, by the first nightly run after the 25 Dec deploy. December 2026 can't be released before 1 Jan 2027.
- Month days is Calendar (the default), so no month-end adjustment is posted.
- Old test assignments may have ended by rule: after 3 missed working days in a row, or when the worker never came on day 1. This is the rule working. Start new assignments to keep testing.

### 0.2 Is it a frontend bug or a backend bug?

Do the same thing two ways, and compare:

1. Do it on the screen. Open the browser's developer tools, Network tab. Look at the request and the answer.
2. Do the same call in Swagger or Postman, with the same login and the same values.

| What you see | Most likely |
|---|---|
| Swagger or Postman gives the right answer, but the screen shows something else | Frontend bug |
| The screen sends a different request (a missing field, a wrong value, an extra field) | Frontend bug |
| The screen's text differs from the server's message | Frontend bug |
| The screen shows one error, but the answer lists several | Known frontend bug: `apiError` keeps only the last error that has no field (fix P0-1) |
| Swagger or Postman also gives an answer this guide calls wrong | Backend bug, or a rule to discuss with the PO |
| 500 `INTERNAL_ERROR` | Backend bug. Send the `traceId`. |
| 403 "You do not have permission to perform this action" | Check the login's codes and Super Admin flag first. Often not a bug. |
| A report total is off by a paisa | Expected: each total is rounded on its own. |
| A credit is Released but no money moved | Expected: Released pay only becomes withdrawable; money moves when a wallet withdrawal is paid (wallet v1, `docs/wallet-api.md`). |

Swagger tips:

- Every real answer is wrapped: `{success, data}` or `{success, error}`, even where Swagger shows a bare type.
- In "Try it out", delete the placeholder `sort` value. Otherwise you get 400 "Cannot sort by ...".
- Empty (null) fields are left out of real answers.

Put this in a bug report:

- the screen and its address in the admin panel;
- the login used: Super Admin or not, and which codes (never the password);
- the date and time, in IST;
- the request: method, path, query and body (remove the token);
- the answer: HTTP status, error code, message, `fieldErrors` and `traceId`;
- what should have happened, with the row of this guide (for example "4.9, Test it, row 3");
- a screenshot.

## 1. Payroll in 5 minutes

One story, from setup to payslip. Company A needs packers. Worker Ravi works one day.

1. **Setup, done once.** A Super Admin keeps one Pay Structure (a pay recipe) for each vacancy type: Salary, Daily, Hourly and Piece Rate. It says how a pay rate splits into parts, such as Basic Pay and House Rent Allowance. The law (EPF, ESIC, Gratuity), the minimum wage and 27 Payroll Settings are set up too, each from a date.
2. **Vacancy.** An admin fills the vacancy form for Company A (there is no company portal yet): Daily, ₹1,000 a day, 09:00-18:00 with a 1-hour unpaid lunch, overtime allowed. The live cost box shows about ₹1,398.65 for one shift: the pay, the company's statutory share, an 8% service fee and 18% GST. Ravi's wallet share is ₹936.25.
3. **Publish locks the deal.** Publish checks the rules, for example the minimum wage. Then it locks three things: the version in force that day (Daily v1), every company value (overtime 2×, the seed value) and the cost quote. This is the vacancy's first pay terms period.
4. **Assign.** An admin assigns Ravi to the vacancy. Workers can't apply by themselves yet.
5. **Work.** On 4 Jan 2027 Ravi checks in at 09:05. That is inside the grace period, so the day counts from 09:00. They check out at 19:00, 60 minutes after the shift end. (There is no worker app yet. In tests, an admin types these times in as a manual entry, and the day waits for a second admin's approval.)
6. **Approval.** The 60 minutes open an OVERTIME request in the approvals queue, because overtime mode is Manual by default. It holds only the overtime pay, not the day.
7. **Credit.** Nothing holds the day, so it is final at check-out. A moment later payroll makes a DAY credit: gross ₹1,000.00, Ravi's PF and ESIC ₹63.75, a ₹50 Food deduction, net ₹886.25. Company A also pays ₹105.30 statutory, which is not taken from Ravi. Daily pay is Released "At once". The day is now locked.
8. **Overtime paid.** Admin B approves the overtime. They may cut the minutes, never raise them. A second credit appears: OVERTIME, 60 minutes, ₹125.00 (Basic ₹500 ÷ 8 hours × 2). No deduction is taken from overtime.
9. **Safety net.** If a credit fails, nothing is lost. Background retries, the 01:00 nightly run and the Retry now button pay it later. Had Ravi forgotten to check out, the 22:05 run would flag the day, with the check-out pre-filled at 18:00.
10. **Month end.** Daily pay is already Released, so there is nothing to release. (Salary pay would wait as Pending until "Release last month", from 1 Feb 2027, or until billing day, 5 Feb 2027.) From billing day the month can be closed fully.
11. **Payslip.** Ravi's payslip for payroll month January 2027: gross ₹1,125.00, worker statutory ₹63.75, deductions ₹50.00, net to wallet ₹1,011.25, all Released. Company A's ₹105.30 shows "for information" only. Released means officially credited: since wallet v1 (`docs/wallet-api.md`) it is what Ravi can withdraw, and money moves when a withdrawal is paid.
12. **Fixing a paid day.** A credited day can't be edited. One admin sends a correction and a second admin approves it. Payroll adds a CORRECTION credit for only the difference.

The flow in one line:

Setup -> Vacancy publish -> Attendance -> Approval -> Credit -> Month end -> Payslip and reports

**Locked or follows the date**

| Locked at publish (changes only by Move or Break a lock) | Follows the date (each day uses the rule in force that day) |
|---|---|
| The Pay Structure version | Statutory rates and rules (EPF, ESIC, Gratuity) |
| The company values (for example overtime 2×) | The minimum wage |
| The cost quote | Payroll Settings and designation switches |

Example: Ravi's vacancy is on Daily v1. A Super Admin activates Daily v2 from 1 Apr 2027. The vacancy stays on v1, because its version is locked. Only Move puts it on v2. But if Employee ESIC goes from 0.75% to 1% from 1 Apr 2027, every day from 1 Apr uses 1% by itself, because the law follows the date. Days before 1 Apr keep 0.75%. Past credits never change: a fix is always a new credit.

## 2. Words we use

| Word | What it means |
|---|---|
| Pay Structure | The pay recipe for one vacancy type: Salary, Daily, Hourly or Piece Rate. It says how the pay rate splits into parts and what is paid on top. |
| Version | One edition of a Pay Structure: v1, v2 and so on. Changes go into one DRAFT. Once activated from a date, a version is never edited again. |
| Component | One pay part of a Pay Structure, for example Basic Pay, House Rent Allowance, Overtime Pay or Night Allowance. |
| Company values | What a company picks for its vacancy, inside the Pay Structure's limits. Example: Overtime 2.5× when 1× to 3× is allowed. A value not picked gets the default. |
| Lock | At publish, the vacancy's version, company values and cost quote are fixed. Only a Super Admin can change them later, from a future date. |
| Period | A stretch of dates with one set of locked pay terms. Publish makes the first period. Each Move or lock break adds a new period from its date. |
| Statutory | Government items: EPF (provident fund), ESIC (state health insurance) and Gratuity. There is one shared copy of the law. A rate change starts from a date. |
| Minimum wage | The lowest legal pay per day for a state and skill category, for example Rajasthan · Skilled. A new rate starts from a date. |
| Payroll Settings | 27 platform numbers and switches, for example normal working-day hours, the grace period or the billing day. Each change starts from a future date. |
| Credit | One saved pay line: one worker, one day, one kind of pay. It is worked out once and never edited. A day that has a credit is locked ("credited"). |
| Credit types | `DAY` (a Daily, Hourly or Piece Rate day), `SALARY_DAY`, `OVERTIME`, `WEEK_OFF_WORK` (extra pay for working a week-off), `CORRECTION`, `MONTH_END_ADJUSTMENT`. `FESTIVAL_WORK` is not built yet. |
| HELD | "Held (trial)": the pay of an unpaid trial the worker hasn't passed yet. Not payable yet. |
| PENDING | Salary pay waiting for its month to be released, or for the worker to leave. The payslip already counts it. |
| RELEASED | Officially credited. Daily, Hourly and Piece Rate pay is Released at once. It is what the worker can withdraw (wallet v1); money moves when a withdrawal is paid. |
| FORFEITED | The unpaid trial failed, so this pay is never paid. The row stays for the record. |
| Trial | A first stretch of work: in days for Salary, in hours for the other types. In an unpaid trial, the pay is Held until the worker passes. |
| Approvals queue | One list of every decision a work day is waiting for. A different admin from the one who asked must decide ("maker-checker"). |
| Manual entry | An admin types in a worker's check-in and check-out. Until the worker app exists, testers create attendance this way. |
| Billing day | A day from the 2nd to the 7th of the month (seeded 5). At 01:00 that day the system approves leftover requests from earlier months (never corrections) and releases last month's Salary pay. |
| Release last month | The Month close action, from the 1st (IST). The month's Pending Salary pay becomes Released. |
| Close fully | The final Month close action, from billing day. It moves no money and can't be undone. Late days then go to the next month. |
| Correction | The only way to change a credited day. One admin previews and sends it; a second admin approves. Payroll adds a credit for the difference. The "fingerprint" is a code that ties the approval to the amounts previewed. |
| Arrears | The money difference for past days. A late notice is a government change saved for a date that has already started. If it only changes rates, payroll posts the arrears by itself. |
| Anomaly | A warning for a person to check, for example a missing UAN. It never stops pay. |
| Move | A Super Admin moves a running vacancy, or every running vacancy of a type, to a newer Pay Structure version, from tomorrow or later. |
| Break a lock | A Super Admin changes 1 to 20 locked company values of one vacancy, inside the version's limits, from tomorrow or later. |
| Change notice | An e-mail to company owners about a change: CHANGE when saved, REMINDER 3 days before, WITHDRAWN if cancelled. The impact preview shows who will be told, before you save. |
| IST | India time. Every date, "today" and "tomorrow" in payroll is in IST. |
| Payroll month and work month | The work month is when the day was worked. The payroll month is when it is paid. They differ for late approvals and corrections ("Paid later"). |
| Retry now | A button that runs, right now, the same day-by-day walk as the 01:00 nightly job. It shows what is stuck and why. |
| To recover | Pay that was already Released and then reduced, so the worker owes it back. Since wallet v1 it lowers what the worker can withdraw; an admin's correction that would take that below zero is refused. |
| Month-end adjustment | One extra line per Salary assignment and month that has an unpaid absence, made only when the setting Month days is "Fixed". Production stays on "Calendar". |
| 400, 403, 404, 409, 422 | Answer numbers. 400: the request is wrong. 403: not allowed. 404: not found. 409: someone changed it first, so reload or preview again. 422: a business rule refused it, and the screen shows the server's message exactly. Full list in 5.1. |

## 3. One full test from start to end

This script follows Ravi's story from section 1 on Azure dev. It uses only the admin panel. Manual entries stand in for the worker app.

**Before you start**

- Two logins: Admin A (a Super Admin, the maker) and Admin B (with `attendance.approve`, the checker). See 0.1.
- Test data you created: a company ("Company A") whose owner e-mail is a safe test mailbox, its address, a designation and a worker ("Ravi").
- Pick the work day with care:
  - no time can be in the future, so enter the day only after its check-out time has passed;
  - for a new assignment, enter day 1 on the same day: the 01:00 run ends an assignment whose worker never came on day 1;
  - a deduction is taken only from credits dated on or after the day it was made, so step 10 works only for a work day of today or later;
  - so, with the 20:00 check-out below, do step 11 that evening, before midnight. Steps 1 to 10 come before it; the rest can wait for the next day.
- Times below are IST. The screen sends them as UTC (09:00 IST is `03:30Z`).

| # | Screen | What to do | What should happen |
|---|---|---|---|
| 1 | Payroll Settings (P4) | As Admin A, open Payroll Setup → Settings. | 27 rows, each with a "Value now". Billing day shows "5 of the month". Month days is Calendar. |
| 2 | Pay Structures (P1) | Open the Daily tab. Change nothing. | A chip like "v1 · ACTIVE since 01-Jan-2026" (or a later active version). |
| 3 | Statutory (P2) | Open the EPF and ESIC tabs. Change nothing. | Rules cards and rows, for example Employee PF 12% and Employee ESIC 0.75%. |
| 4 | Designation (S9) | Open the designation you will use. Look at the Payroll card. | EPF, ESIC and Gratuity are On (or "On by default (no change on record)"). |
| 5 | Attendance settings | Open Company A's attendance settings (`/admin/attendance/settings`). | Overtime mode is Manual (the default). If it is Auto, no overtime request opens: skip steps 15 and 16. |
| 6 | Vacancy form (P5) | Create a Daily vacancy for Company A: pay rate 1000, shift 09:00-18:00 with a 1-hour unpaid lunch, overtime allowed with "starts after" under 2 hours, Overtime Pay left at its default. | "uses Daily v1, in force since 01-Jan-2026" and "Payout: Daily" under the type. The "Cost (live)" card shows about ₹1,398.65 in all and ₹936.25 for the wallet. Exact figures depend on the designation's switches and the state's minimum wage. |
| 7 | Vacancy form (P5) | Save the draft, then Publish. | Publish succeeds, maybe with warnings. The cost card reads "Locked at publish". |
| 8 | Pay terms (P6) | Open `/admin/vacancies/{id}/pay-terms`. | One period: Daily v1, Why "Published". Only a Super Admin sees "Change the pay terms". Don't Move or Break a lock here. |
| 9 | Vacancy | Assign Ravi to the vacancy. | Ravi shows in the manual entry worker picker. |
| 10 | Deductions | Create a one-time Food deduction of ₹50.00 for Ravi at Company A (recurring: false). | `approvalStatus` `NOT_REQUIRED`, because Food needs no approval. `appliedAt` is empty for now. |
| 11 | Manual entry (S4) | As Admin A, enter Ravi's work day: check-in 09:00, check-out 20:00. | A toast like "Recorded. Another admin must approve it in Attendance approvals." The row is Manual / Present. A MANUAL_ENTRY and an OVERTIME request (120 minutes) open. |
| 12 | Daily report (S3a) | Open the report for the work day, sorted by `createdAt`. | Ravi's row: Entry "Manual", Status "Present", decision badges, no "Credited" lock yet. |
| 13 | Approvals queue (S1) | As Admin A, open the queue. Then, as Admin B, approve the MANUAL_ENTRY. | Admin A sees no Approve or Reject on their own rows. After Admin B approves, the status is "Approved". |
| 14 | Credits (S5) | Wait 2-3 seconds. Filter by Ravi's assignment and the work day. | One DAY credit: "Released", "At once", `creditDate` = the work day. |
| 15 | Approvals queue (S1) | As Admin B, approve the OVERTIME for 60 minutes (fewer than the 120 recorded). | "Approved", with 60 minutes. |
| 16 | Credits (S5) | Reload. | A second credit: OVERTIME, 60 minutes, ₹125.00. The DAY credit hasn't changed. |
| 17 | Day page (S2) | Open the day. | "Credited to payroll: attendance locked". "Enter the day again" and "Record units" are hidden. "Correct this day" shows. The decision history lists the entry and both approvals. |
| 18 | Manual entry (S4) | In Swagger or Postman, enter the same day again (the button is hidden). | 422 `DAY_CREDITED` "The shift of … is already credited to payroll, so its attendance is locked and can't be entered again. …" |
| 19 | Retry now (S6) | Press Retry now and confirm. | A card with 5 counts, Problems and Waiting. Ravi's day is not paid twice. |
| 20 | Anomalies | Filter the Anomalies list by Ravi. | If Ravi has no UAN, ESIC number or date of birth on file: MISSING_UAN, MISSING_ESIC or MISSING_DOB rows. The pay was made anyway. |
| 21 | Payslip (P7) | Reports → Pay slip: Ravi, payroll month = the work day's month. | The totals in "What to check in the money" below. |
| 22 | Earning calendar (S8) | Ravi, work month = the work day's month. | Two rows on the work day (DAY and OVERTIME), with 6 decimals. |
| 23 | Salary sheet, ECR/ESIC (S8) | Company A, payroll month = the work day's month. | Ravi's row on both tabs. On ECR/ESIC only: UAN and ESIC numbers masked except the last 4 (recommended), or a "missing" badge. |
| 24 | Month close (S7) | Open Month close for that month. If the month hasn't ended, try "Release last month". | Refused, for example "December 2026 hasn't ended yet, so it can't be released or closed. It can be released from 1 Jan 2027." Ravi's Daily pay needs no release: it is already Released. |

**What to check in the money**

DAY credit detail (S5):

| Line | Should be |
|---|---|
| Gross | ₹1,000.00 |
| Worker statutory (Employee PF + Employee ESIC) | ₹63.75 |
| Company statutory (paid by Company A, not taken from Ravi) | ₹105.30 |
| Fund | ₹0.00 |
| Deductions (Food) | ₹50.00, and the deduction's `appliedAt` is now set |
| Net | ₹886.25 (it would be ₹936.25 without the deduction) |
| Money state | Released, "At once" |

OVERTIME credit: 60 minutes, gross ₹125.00, statutory ₹0.00, deductions ₹0.00, net ₹125.00, Released "At once".

Payslip (P7):

| Line | Should be |
|---|---|
| Gross earnings | ₹1,125.00 |
| Total deductions | ₹50.00 |
| Total worker statutory | ₹63.75 |
| Net to wallet | ₹1,011.25 |
| of which Pending / of which Released | ₹0.00 / ₹1,011.25 |
| To recover | Hidden (it is 0.00) |
| Paid by the company, for information | ₹105.30 in all |

How to judge the numbers:

- These figures assume EPF and ESIC apply to Ravi and the designation, as in the seed set-up. If not, the statutory lines differ.
- Net = gross − worker statutory − fund − deductions: ₹1,000.00 − ₹63.75 − ₹0.00 − ₹50.00 = ₹886.25.
- Screens show 2 decimals. Credit lines keep 6 decimals (show them in a tooltip).
- A report total may differ by a paisa from your own sum. That is correct. Never recompute money in the browser.

## 4. Screen by screen: how it should work and how to test it

Each screen has the same seven parts. "Admin A", "Admin B" and "Admin C" are the logins from 0.1. A path shortened with "…" starts like the full path given earlier in the same screen. "Agree first" means the step can't be undone or sends real e-mails. Codes like P0-7 or P1-1 are items of the frontend change list; section 9 has the checklist.

### 4.1 Pay Structures (P1)

**What it is for**

The pay recipe for each vacancy type (Payroll Setup → Pay Structures). It says how one pay rate splits into parts (Basic Pay, House Rent Allowance, a balance line) and what is paid on top (Overtime Pay, Night Allowance and so on). Status: **Live**.

**Who can use it**

- See the screen and use Try it: `payroll.setup_view`.
- Every change (drafts, parts, order, statutory switches, copy, live validate, activation check, Activate): Super Admin only. The screen checks the `superAdmin` flag, never a permission code.
- **Known limit:** the migrations give `payroll.setup_view` to no role, so only a Super Admin sees this screen until a Super Admin gives the code to a role. Other admins with the code see "Read-only: only a Super Admin can change Pay Structures."

**How it should work**

- One Pay Structure per type: Salary, Daily, Hourly and Piece Rate. Each started as version 1, ACTIVE from 01-Jan-2026, with its built-in parts. Piece Rate has no Overtime Pay.
- All changes go into one DRAFT version. Only one draft can exist at a time.
- "Start a draft" copies the highest activated version, even one that starts later. Toast: "Draft v2 started as a copy of v1."
- An activated version is read-only forever. To change pay, start a new draft and activate it.
- Three sections. Pay Rate Breakup: parts inside the rate, in % only. Benefits: inside the rate ("Included") or on top ("Not included"). Extra Pay: paid on top for an event, such as an overtime hour or a night shift.
- The 100% check: the parts inside the rate must add up to 100% or less. Each Included benefit counts at its upper limit. Over 100% blocks Save, switching a part back on, and Activate. The bar text comes from the server (`pctUse.barText`).
- Basic Pay, the balance line (seeded name "Conveyance Allowance"), Bonus and Earned Leave are always active.
- Statutory switches (EPF, ESIC, Gratuity) live on each version. A category can be switched on only when form-rules says `canBeSwitchedOn`. A new statutory category starts OFF.
- Activate: the date defaults to tomorrow. The earliest is today (IST), and it must come after every activated version's date. The check list (OK, WARN, BLOCK) runs when the dialog opens and on every date change. Activate stays disabled while `canActivate` is false. The server tries 9 sample rates.
- Activating does NOT change running vacancies. The server says: "{Type} v{N} activated from {date}. Running vacancies keep their version. Use Move to a newer version on a vacancy's pay terms to move them."
- "Copy from another type" replaces the whole draft with the other type's highest activated version. Overtime never goes into Piece Rate.
- Every draft change sends `expectedRevision`, a counter that stops two admins overwriting each other. An old number gets 409.
- Try it works on any version, draft or active. Only the server calculates. The fee % and GST % come from the answer (the 8% fee is an "example slab").

**Example**

Try it on Hourly v1, pay rate ₹100, minimum daily wage ₹283:

- Basic Pay ₹50 (50%) and House Rent Allowance ₹25. Bonus ₹4.165 and Earned Leave ₹2.50 sit inside the rate, so the balance line (Conveyance Allowance) gets ₹18.335.
- The worker pays Employee PF ₹6 and Employee ESIC ₹0.375, so the wallet gets ₹93.625.
- The company pays ₹100 + ₹10.53 statutory = ₹110.53, plus the 8% fee ₹8 and 18% GST on ₹118.53 = ₹21.3354. Total ₹139.8654, shown with 3 decimals: 139.865.
- The 100% bar: Basic 50% × (1 + 8.33% + 5%) + HRA 25% = 81.665% used, so the balance gets 18.335%. A new 30% allowance would make 111.665% and is refused. 15% fits (96.665%, balance 3.335%).

**Test it**

| # | What to do | What should happen |
|---|---|---|
| 1 | As Admin A, open Payroll Setup → Pay Structures (`GET /api/v1/admin/payroll/pay-structures`, then `GET /api/v1/admin/payroll/pay-structures/{id}/versions`). | Four tabs: Salary, Daily, Hourly, Piece Rate. A chip such as "v1 · ACTIVE since 01-Jan-2026". |
| 2 | Run Try it on Hourly v1: pay rate 100, minimum daily wage 283 (`POST /api/v1/admin/payroll/pay-structures/versions/{versionId}/try`). | The example's numbers: wallet 93.625, total bill 139.865, with 3 decimals. |
| 3 | On the Hourly tab, click Start a draft (`POST …/pay-structures/{id}/draft` with `{expectedRevision}`). | Toast "Draft v2 started as a copy of v1." A "v2 · DRAFT" chip, with Discard draft and Activate… buttons. |
| 4 | In the Hourly draft, add an Allowance of 15% (`POST …/{id}/draft/components`). | While you type, the live check (`POST …/draft/components/validate`) moves the bar. After Save: 96.665% used, balance 3.335%. The new row has the badge "New in draft". |
| 5 | Open Activate… (`POST …/{id}/draft/activation-check`). Agree first before pressing Activate. | The date defaults to tomorrow. Lines show OK, WARN or BLOCK. Activate is disabled while any line is BLOCK. |
| 6 | Copy Daily into the Hourly draft (`POST …/{id}/draft/copy-from/{sourceStructureId}`). | Toast "Copied Daily into the Hourly draft. Review it, then Activate." Dropped items show as yellow warnings. |
| 7 | Click History. | Newest first: Version, State, Effective from, By, Note. |
| 8 | Click Discard draft and confirm (`DELETE …/{id}/draft?expectedRevision=`). | Toast "Draft discarded." Active versions are untouched. |

**Must be refused or warned**

| # | What to do | What should happen |
|---|---|---|
| 1 | In the seed draft, add a new allowance of 30%. | 422 `BUSINESS_RULE_VIOLATION`, under the value: "This save would make the inside of the pay rate 111.665%, so nothing would be left for the balance. It must be 100% or less: lower a %, or set a benefit to Not included." |
| 2 | Two admins open the same draft. The second saves with the old revision. | 409 `CONFLICT` "Someone else changed this draft just now. Reload it and try again." The screen reloads the draft. |
| 3 | Click Start a draft when a draft already exists (for example, from a second tab). | 409 `CONFLICT` "This Pay Structure already has a draft. Open it, or discard it first." |
| 4 | Try to make Basic Pay or Bonus inactive. | The button is disabled, with a title. A direct call gets 422 "Basic Pay is always needed, so it can’t be made inactive." or "Bonus is always paid, so it can’t be made inactive." |
| 5 | In the Activate dialog, pick a past date. | A BLOCK line "Effective date must be today or later". Activate stays disabled. |
| 6 | As Admin C (`payroll.setup_view`, not a Super Admin), try any draft change. | The read-only note and no change buttons. A direct call gets 403 `ACCESS_DENIED` "You do not have permission to perform this action". |

**Watch out (frontend)**

- Take the chip text from `inForce` and `upcoming`. Never compare dates in the browser.
- Show "New in draft" and "Changed in draft" only from `draftChange`. Show Delete only when `canDelete` is true.
- Reorder sends `allowanceIds` with every allowance once, inactive ones too, without Basic Pay and the balance line.
- DELETE calls send `expectedRevision` as a query value (`?expectedRevision=`).
- Build the part dialog only from `GET /api/v1/admin/payroll/pay-structures/form-rules?vacancyType=`. Hard-code no method, unit or limit, and don't hard-code "9" built-ins.
- Never copy the mockup's `calc()`: Try it is a server call. "Days in this month" applies to every type. Hourly shows 3 decimals.
- Debounce the live validate call (wait 300-500 ms after typing), send a `requestId`, and drop late answers.
- Names are unique, ignoring capital letters and spaces. Don't check this in the browser: show the server text "“{name}” already exists in this Pay Structure (names ignore capital letters and spaces)."
- The Cancellation Compensation dialog reads its windows from Payroll Settings. Form-rules `cancellation` is always empty.
- **Known limit:** Activate is permanent on Azure dev. No endpoint cancels an activated version that starts later.

### 4.2 Statutory Components (P2)

**What it is for**

One shared copy of the law (EPF, ESIC, Gratuity) for the whole platform (Payroll Setup → Statutory). A change to a rate or rule starts from a date, so earlier days keep the old law. Status: **Live**.

**Who can use it**

- See: `payroll.setup_view`.
- Every change and every preview (change from a date, make a whole category inactive, new category, cancel a scheduled change): Super Admin only.

**How it should work**

- Tabs EPF, ESIC and Gratuity, plus "+ New category". The seeds start 01-Jan-2026, for example: Employee PF 12% with a ₹15,000 ceiling (at most ₹1,800 a month); ESIC for wages up to ₹21,000 a month (half-year), Employee 0.75% and Employer 3.25%; Gratuity 4.81%, paid by the company.
- A change makes a new version of the whole category from a date. It sends a full "snapshot": every existing row once, by `componentId`. To stop a row, send it with `active` false. Never leave a row out.
- The date is tomorrow (IST) or later. Today or a past date is allowed only as a "late government notice": a government change announced after its start date.
- A reason is required (up to 500 characters). Company owners see it in the change notice e-mail, so it is usually the government notification.
- Preview impact runs the same checks as Save, so it needs the reason and the date too. It shows the changes, warnings, a sample on a monthly base (default ₹10,000) and the impact box (counts, top companies, a monthly money estimate).
- Save answers with no message, so the frontend writes its own toast. Always show `warnings[]`. Warnings never block, for example "Nothing changes compared with the version in force before {date}."
- A late notice that only changes rates makes payroll post arrears for credits already made, in the background, right after the save (4.17). If it changes only names or report fields, no credit changes. For any other late change, the warning says to settle by hand.
- Cancel works only for a version that hasn't started. The companies told get a "withdrawn" e-mail. A category's only version can't be cancelled.
- A new category starts OFF in every Pay Structure and e-mails nobody. It is permanent on Azure dev.
- A category applies to a credit only if all four are true on that date: active in the law; switched on in the vacancy's Pay Structure version; switched on for the designation; the worker is eligible.

**Example**

Employee ESIC 0.75% → 1% from 01-Apr-2027, previewed with a sample base of ₹10,000:

- The worker's deduction goes ₹75.00 → ₹100.00. Employer ESIC stays ₹325.00.
- The changes line reads "Rate of Employee ESIC: 0.75% → 1%."
- Impact for 01-Apr-2027: 12 vacancies, 85 workers, 4 companies (top: Company A, 3 vacancies, 40 workers).
- Money estimate from November 2026: 1,840 credits; workers' statutory deductions +₹1,150.00 a month; company cost 0.00. These are made-up doc figures.

**Test it**

| # | What to do | What should happen |
|---|---|---|
| 1 | Open Payroll Setup → Statutory (`GET /api/v1/admin/payroll/statutory-categories?asOf=`). | Tabs EPF, ESIC and Gratuity in display order. A rules card (who is eligible, eligibility period, 50% wage rule, "Since 01-Jan-2026"). Rows: Paid by, Rate, Wage ceiling, Age rule, Rounding, Report field, Status. |
| 2 | As Admin A: Employee ESIC 0.75 → 1 from 01-Apr-2027, with a reason. Click Preview impact (`POST …/statutory-categories/{id}/versions/preview?sampleMonthlyBase=10000`). | "Rate of Employee ESIC: 0.75% → 1%."; sample ₹75.00 → ₹100.00; an impact box with counts for 01-Apr-2027 and the monthly money. Nothing is saved. |
| 3 | Change the sample base to 21000 and preview again. | The sample amounts change. The counts and money stay the same: the money comes from last month's credits. |
| 4 | Agree first (real e-mails). Click Save (`POST …/statutory-categories/{id}/versions`). | A frontend toast such as "Saved. From {date} credits use the new ESIC version; earlier credits keep the old one." The upcoming change shows "from 01-Apr-2027" with its own Cancel. A CHANGE row appears on Change notices. |
| 5 | Cancel that upcoming change (`DELETE …/{id}/versions/{versionId}`). | Frontend toast "Scheduled change cancelled. It never took effect." A WITHDRAWN notice is recorded. |
| 6 | Open History (`GET …/{id}/versions`). | Newest first, cancelled versions with a CANCELLED badge, plus Late notice, Reason, By and When. |

**Must be refused or warned**

| # | What to do | What should happen |
|---|---|---|
| 1 | Save a change dated today, with "late notice" unticked. | 422 on `effectiveFrom`: "Pick a future date (from {tomorrow}). A date that has already started is only for a late government notice." |
| 2 | Tick "late notice" but pick a future date. | 422 on `lateNotice`: "A late government notice is for a date that has already started. For a future date, untick it." |
| 3 | Send a snapshot that leaves one row out; switch every row off. | 422 on `rows`: "Every row of the category must be listed. To stop a row, switch it off …"; 422 "Keep at least one row active. To stop the whole category, make the category …" |
| 4 | Cancel a version already in force, or a category's only version. | 422 "This version is in force since {date}…" or "This is the category's only version, so it can't be cancelled." |
| 5 | Preview with no reason; preview with `sampleMonthlyBase=0`. | 400 `VALIDATION_ERROR` "must not be blank" on `reason`; 400 "sampleMonthlyBase must be above 0." |
| 6 | Any change or preview as Admin C. | 403 `ACCESS_DENIED` "You do not have permission to perform this action". |

**Watch out (frontend)**

- Always send `eligibilityRule`, `wageLimit`, `eligibilityPeriod` and `applyFiftyPercentRule`. `wageLimit` is required with `WAGE_LIMIT` and must be empty with `EVERYONE`.
- Show every upcoming change, not just the first, each with its own Cancel.
- Show the server's late-notice warning as sent. The mockup's text ("… which arrive in Phase 2.") is old.
- The impact box is not in the mockup: build it from P8a (4.6). Never add up its figures.
- On the confirm step, say that saving e-mails the owner of each counted company, with the reason. On Cancel, say they get a "withdrawn" e-mail.
- After a late notice, offer a link to Late notices (4.17), where the arrears appear (recommendation).

### 4.3 Deduction Types (P3), with the Deductions page

**What it is for**

- Deduction Types (Payroll Setup → Deduction Types): the reasons money can be taken from a worker's pay, such as Food or Accommodation. A new type needs no code change.
- The Deductions page (`/admin/payroll/deductions`): an admin records an amount to take from one worker's pay **on one vacancy** (since the deduction fix of 29 Dec 2026, V96, plan §18 AX). Payroll takes it automatically from the day credit of a worked day on that vacancy.

Status: **Live**.

**Who can use it**

- Deduction Types: see with `payroll.deduction_type_manage`, `deduction.view` or `deduction.create`. Add, edit, make active or inactive: `payroll.deduction_type_manage`. A type that needs NO approval (on add, or when switching "needs approval" from Yes to No) also needs a Super Admin.
- **Known limit:** the migrations give `payroll.deduction_type_manage` to no role, so only a Super Admin has it until a Super Admin gives it to a role.
- Deductions: create (single and bulk), preview and stop with `deduction.create`; see with `deduction.view`; approve or reject with `deduction.approve`, by an admin other than the maker.

**How it should work**

For deduction types:

- Seeded types: Food, Accommodation and Travel (no approval) and Custom (needs approval).
- A type is never deleted, only made Inactive. New deductions can't use an inactive type; deductions already made keep applying.
- Names are unique, ignoring capital letters and all spaces, up to 100 characters. The payslip name is optional (up to 100); blank means the name is used.
- "Needs approval by a different admin" (maker-checker) must be chosen. There is no default choice.
- A status change always sends the target state (`ACTIVE` or `INACTIVE`), never a toggle.
- A rename shows on old credits too. Deductions already made keep the approval rule they started with.

For deductions:

- Create: `POST /api/v1/admin/deductions` with `{vacancyApplicationId (required: the worker's row on the vacancy; company and worker come from it), deductionTypeId, amount (0.01 or more, 2 decimals), recurring (always true or false), deductFrom (optional; today or later, inside the vacancy's dates), deductUntil (optional, recurring only), reason (optional, up to 500)}`. **Since V96** `companyId`/`workerId` are no longer sent and `appliedAt` is `fullyRecoveredAt`. Bulk: `POST /api/v1/admin/deductions/bulk` with `targets: [{vacancyApplicationId}]`; a partial success is normal. Preview before Save: `POST /api/v1/admin/deductions/preview` (same body, saves nothing, answers ready-made `notes`). Stop: `POST /api/v1/admin/deductions/{id}/stop` with a reason; what was taken stays taken.
- The type picker uses `GET /api/v1/admin/payroll/deduction-types?status=ACTIVE`. Uniform is not a deduction type, and there is no TDS.
- A type that needs approval (seeded: Custom) starts `PENDING_APPROVAL`. Others start `NOT_REQUIRED` and apply at once.
- Payroll takes only `NOT_REQUIRED` or `APPROVED`, not stopped deductions, only from credits of **their own vacancy assignment**, and only on days from `deductFrom` (and up to `deductUntil` when recurring). Why the date can't be in the past: a Daily day goes to the wallet at check-out, so pay already credited can't be cut; for money owed for an earlier day, start today and name that day in the reason.
- It is taken only from the day credit of a worked day (DAY, or SALARY_DAY on a worked day). Never from OVERTIME, WEEK_OFF_WORK or a Salary week-off.
- One-time: each worked day takes what is still owed; when the walls let only part through, the rest comes out of the next worked days (carry forward) until `fullyRecoveredAt` is set. If the worker leaves first it shows `NOT_RECOVERED` (it never blocks the exit). Recurring: taken on every worked day in its dates, at most once per date; a day cut short is not made up.
- Two walls (limits) per credit, measured on the wallet pay: at most `MAX_TOTAL_DEDUCTION_PERCENT` (seeded 50%), and while `MIN_WAGE_WALL` is On, never below the day's minimum-wage floor. When a wall bites, the deductions are scaled down and a DEDUCTION_CAPPED anomaly is raised.
- What each deduction took shows in the credit detail (S5), the payslip and the earning calendar.

**Example**

- Add the type "Uniform wash", payslip name blank, needs approval = Yes. The server answers "Added Uniform wash. No code change needed." Then try "f O o D": it is refused, because "Food" exists.
- Ravi's Daily ₹1,000 day with a ₹50 Food deduction (no approval needed): deductions ₹50.00, net ₹886.25 instead of ₹936.25. The same day's ₹125.00 overtime credit takes nothing.

**Test it**

| # | What to do | What should happen |
|---|---|---|
| 1 | Open Payroll Setup → Deduction Types (`GET /api/v1/admin/payroll/deduction-types`). | Name, Payslip name, Needs approval ("Yes, by a different admin" or "No"), Status, Actions. Footnote: "Never deleted, only made Inactive. Names ignore capital letters and spaces." |
| 2 | Add "Uniform wash", needs approval = Yes (`POST …/deduction-types`). | Toast "Added Uniform wash. No code change needed." The new row is Active. |
| 3 | Rename it "Uniform cleaning" (`PUT …/deduction-types/{id}`). | Toast "Saved Uniform cleaning. Deductions already made keep the approval they started with." |
| 4 | Make it inactive (`PATCH …/deduction-types/{id}/status` with `{status: "INACTIVE"}`), then active again. | "Uniform cleaning is now Inactive: new deductions can't use it; existing ones keep applying." It leaves the Deductions picker. Then "Uniform cleaning is Active again." |
| 5 | As Admin A, add a type with needs approval = No. | It is saved (only a Super Admin may do this). |
| 6 | Deductions page: create a one-time Food deduction of ₹50.00 (recurring false). | `approvalStatus` `NOT_REQUIRED`, `appliedAt` empty. After the worker's next worked day is credited, that DAY credit shows deductions ₹50.00 and `appliedAt` is set. |
| 7 | Create a recurring Food deduction. | Taken from every worked day's day credit, at most once per date. Never from OVERTIME or WEEK_OFF_WORK credits, or from a Salary week-off. |
| 8 | Admin A creates a Custom deduction. Admin B decides it (`POST /api/v1/admin/deductions/{id}/decide` with `{"approved": true}`). | First `PENDING_APPROVAL`, and nothing is taken. Then `APPROVED`, and it is taken from the next worked day. |
| 9 | Bulk-create for 3 workers (`POST /api/v1/admin/deductions/bulk`). | 200 `{successCount: 3, failures: []}`. A failure's id is the worker's id. |
| 10 | Create a deduction bigger than 50% of the day's wallet pay. | It is cut down, and a DEDUCTION_CAPPED anomaly is raised. |

**Must be refused or warned**

| # | What to do | What should happen |
|---|---|---|
| 1 | Add the type "f O o D". | 422 `BUSINESS_RULE_VIOLATION` "“f O o D” already exists (names ignore capital letters and spaces)." |
| 2 | Save a type without choosing "needs approval". | 422 "Choose whether this type needs approval." |
| 3 | Save a blank name; then a 101-character name. | 422 "Name is required."; 400 `VALIDATION_ERROR` "size must be between 0 and 100". |
| 4 | Without Super Admin, add a type with needs approval = No, or switch Yes → No. | 403 `ACCESS_DENIED`. In the UI, "No" should already be disabled, with a title. |
| 5 | Edit a type id that doesn't exist. | 404 `RESOURCE_NOT_FOUND` "Deduction type not found". |
| 6 | Create a deduction without `recurring`. | 400 `MALFORMED_REQUEST` "Request body is missing or malformed", with no field named. |
| 7 | Create a deduction with an inactive type. | 422 "“Travel” is Inactive. Pick an active deduction type." on `deductionTypeId`. |
| 8 | The maker decides their own deduction; anyone decides a `NOT_REQUIRED` one. | 422 "The admin who requested this deduction cannot also decide it; a different admin must approve or reject."; 422 "This deduction needs no approval: its type needed none when it was made." |
| 9 | List deductions with `sort=deductionType`. | 400 "Cannot sort by 'deductionType'. Allowed fields: amount, approvalStatus, createdAt, recurring" |

**Watch out (frontend)**

- Check fix P0-7: the old modal sent `deductionType` "FOOD" instead of `deductionTypeId`, so every create got 400.
- Check fix P0-8: the old list sent a types filter the server ignores (it is `deductionTypeIds` now), and its Type sort gives 400. An old "CUSTOM" check meant pending deductions could never be approved.
- Give "needs approval" no default choice. Disable "No" for admins who aren't Super Admins, with a title that says why.
- Send the type status as the target state. Show the "already" text as sent, for example "{name} is already Active."
- Several problems at once: "The change has N problems. Fix them and try again." Show each under its field, and the ones with no field in the red box.
- Always send `recurring` as true or false.
- **Known limit:** the server doesn't check that the worker works for that company (an open question).

### 4.4 Payroll Settings (P4)

**What it is for**

The platform's numbers and switches that payroll and attendance read (Payroll Setup → Settings): 27 settings, such as normal working-day hours, GST or the grace period. Each change starts from a future date, so earlier days keep the old value. Status: **Live**.

**Who can use it**

- See: `payroll.setup_view`.
- Schedule a change, preview, cancel: Super Admin only.

**How it should work**

- One table from `GET /api/v1/admin/payroll/settings`, grouped by `groupLabel`: Month & time, Legal limits, Deductions, Piece rate, Cancellation, Funds, Alerts, Attendance & vacancy, Billing. There are 27 keys today.
- A change is a new value from a future date (from tomorrow, IST). Month days can change only from the 1st of a month. The date defaults to the 1st of next month for Month days, and to tomorrow for the rest.
- A reason is required to save (up to 500), not to preview. It stays internal: it is never in the e-mail.
- Only one scheduled change per setting per date. A value equal to the one in force on that date is refused.
- The grace minutes must stay minimum ≤ default ≤ maximum on every date. This is also checked when cancelling.
- Preview shows "before → after", a text (with a worked example for Month days, the cancellation windows and the Piece Rate one-day wage), warnings (they never block) and an impact box with counts only (no money).
- Eight settings reach no running vacancy, so saving tells nobody: Bonus legal minimum, Overtime legal minimum multiplier, EL floor (Salary), Salary minimum-wage check: days, Gross pay cap enforcement, Auto-refill minimum days remaining, Trial max days (Salary), Trial max hours (others). The others e-mail the owners of the counted companies.
- Cancel a scheduled change: toast "Scheduled change cancelled." The companies told get a "withdrawn" e-mail. A value already in force can't be cancelled.
- Billing day: a whole number from 2 to 7 (seeded 5, shown "5 of the month"). At 01:00 (IST) that day the system approves attendance requests still pending from earlier months and releases last month's Salary pay. A month can be fully closed from that day.
- Month days "Fixed" adds a month-end adjustment line for Salary workers (4.16). **Waiting for a decision:** keep Calendar in production until the CA answers. The server does not block Fixed: this is a process rule.
- If a setting has no value on a date, payroll can't work that day out (500 `PAYROLL_RATE_NOT_CONFIGURED`). Show a "Not set" badge when `current` is missing (recommendation).

**Example**

- Normal working-day hours 8 → 9 hours from 01-Jan-2027. Preview: "8 hours → 9 hours"; impact for 01-Jan-2027: 5 vacancies, 37 workers, 3 companies, scope "Every running vacancy". Saved with a reason: "Normal working-day hours changes to 9 hours from 01-Jan-2027. Until then the current value stays."
- Month days Calendar → Fixed 26: the preview text ends with "Example (salary ₹20,000, 31-day month, 2 unpaid absences): ₹18,709.68 now → ₹18,461.54." and then the note to keep Calendar in production.

**Test it**

| # | What to do | What should happen |
|---|---|---|
| 1 | Open Payroll Setup → Settings (`GET /api/v1/admin/payroll/settings`). | 27 rows in group order. "Value now" shows `current.displayValue` (for example Billing day "5 of the month"). Month days has the line "changes only from the 1st of a month". Every upcoming change has its own Cancel. |
| 2 | As Admin A: Normal working-day hours = 9 from 01-Jan-2027. Click Preview impact (`POST …/settings/preview` with `{key, value, effectiveFrom}`). | "8 hours → 9 hours", the text, no warnings, and an impact box with counts and the line that saving e-mails each company's owner. |
| 3 | Agree first (real e-mails). Save with a reason (`POST /api/v1/admin/payroll/settings`). | Toast "Normal working-day hours changes to 9 hours from 01-Jan-2027. Until then the current value stays." "Next change" shows "9 hours from 01-Jan-2027". |
| 4 | Cancel that change (`DELETE /api/v1/admin/payroll/settings/{id}`). | Toast "Scheduled change cancelled." |
| 5 | Preview Trial max days (Salary) = 3 from tomorrow. | Every impact count is 0, `companiesNotified` is false, and the scope says "…no running vacancy changes, and no notice is sent." |
| 6 | Preview Forgotten check-out cut-off = 1 hour, when a published vacancy allows overtime that starts after 1 hour or more. | A yellow warning naming the vacancy codes, for example "From the 10-Jan-2027 shift, no overtime could be recorded on 1 published vacancy that allows it: …". Save stays enabled. |
| 7 | Open History for a setting (`GET …/settings/{key}/history`). | Newest date first, cancelled rows included: From, Value, Reason, Status, By, When. |

**Must be refused or warned**

| # | What to do | What should happen |
|---|---|---|
| 1 | Change Month days from the 15th of a month. | 422 "This setting can change only from the 1st of a month." |
| 2 | Save a change dated today; save without a reason. | 422 "Pick a future date."; 422 "Reason is required." |
| 3 | Set Billing day to 8. | 422 "Billing day must be between 2 and 7 of the month." |
| 4 | Schedule a second change for the same setting and date; schedule the value already in force. | 422 "A change from {date} is already scheduled. Cancel it first."; 422 "That is already the value on {date}." |
| 5 | Set the grace default below the grace minimum. | 422 like "On {date} the grace period would be minimum 10, default 5 and maximum 60 minutes: the default must be between the minimum and the maximum." |
| 6 | Cancel a value already in force. | 422 "This value is in force since {date}. A value in force can't be cancelled; schedule a new change instead." |

**Watch out (frontend)**

- Never hard-code the 27 keys, and never format a value yourself: use `displayValue`.
- Pick the editor by type: `NUMBER`; `CHOICE` (send the code, such as `WARN`, not the label); `MONTH_DAYS` (`{mode: "CALENDAR"}` or `{mode: "FIXED", days: 26}`); `TIME_WINDOW` (two time inputs; it may cross midnight); `CANCELLATION_WINDOWS` (the first row has `withinHours` null).
- Don't build the mockup's two calculator cards: they compute money in the browser. The mockup's Month days "Fixed" notes are out of date since step 2b: show the server text.
- The impact box isn't in the mockup: build it from P8a (4.6).
- Warnings never block: keep Preview impact and Schedule enabled. Show the save's warnings on the page too, not only in the toast.

### 4.5 Designation pay settings (S9)

**What it is for**

A "Payroll" card on the designation edit page. It turns EPF, ESIC or Gratuity on or off for one designation from a date. It also sets the gross pay cap: the most gross pay one day may have. Status: **Live**.

**Who can use it**

- Switches: see with `payroll.setup_view` (hide the section without it). Change and cancel: Super Admin only.
- Gross pay cap: see with `designation.view`. Edit: Super Admin only.

**How it should work**

- No switch row means the category is On ("On by default (no change on record)").
- A switch change is On or Off from a future date (from tomorrow, IST), with a reason (required, up to 500). Send only the categories that change.
- A scheduled switch change can be cancelled before its date. A switch already in force can't be cancelled.
- A category applies to a credit only if all four are true: active in the law, on in the Pay Structure version, on for the designation, and the worker is eligible.
- **Known limit:** switch changes send no notice and have no impact preview.
- The gross pay cap is per day. `null` removes it. A value must be at least 0.01, with up to 8 digits before the point and 2 after.
- The cap is checked only at publish and in step 2e changes (Move, Break a lock), only for Salary and Daily vacancies, against the quote's gross pay per day. The setting "Gross pay cap enforcement" decides Warn or Block (seeded Warn).
- These replace the old statutory-settings endpoint and the removed fields `pfEnabled`, `esicEnabled` and `gratuityEnabled`.

**Example**

- Designation "Apprentice": EPF and ESIC off from 01-Jan-2027, with a reason. Toast: "From 01-Jan-2027, Apprentice: EPF Off, ESIC Off. Until then the current switches stay."
- Cap 1400.00, and a Daily vacancy whose gross pay per day is 1450.00. Publish says "Gross pay per day (1450.00) exceeds this designation's maximum daily gross pay cap (1400.00)." Under Warn it publishes and adds " Allowed to publish because GROSS_PAY_CAP_ENFORCEMENT is WARN." Under Block it is refused with 422.

**Test it**

| # | What to do | What should happen |
|---|---|---|
| 1 | As Admin A, open a designation edit page (either route) (`GET /api/v1/admin/payroll/designations/{designationId}/statutory?asOf=`). | A "Payroll" card: Category, an "On {asOf}" badge, Since (or "On by default (no change on record)") and Scheduled changes ("None" when empty). |
| 2 | EPF Off and ESIC Off from 01-Jan-2027, reason filled (`PUT …/designations/{designationId}/statutory`). | Toast "From 01-Jan-2027, Apprentice: EPF Off, ESIC Off. Until then the current switches stay." Two scheduled changes, each with Cancel. |
| 3 | Cancel one (`DELETE …/statutory/{switchId}`). | Toast "Scheduled change cancelled." |
| 4 | Set the cap to 1400 (`PUT /api/v1/admin/masterdata/designations/{id}/gross-pay-cap` with `{maxDailyGrossPayCap: 1400}`). Then send `null`. | The cap shows 1400.00. After `null`, there is no cap. |
| 5 | Publish a Daily vacancy with this designation and gross pay per day above the cap, while enforcement is Warn. | Publish succeeds, with the warning "…exceeds this designation's maximum daily gross pay cap (…). Allowed to publish because GROSS_PAY_CAP_ENFORCEMENT is WARN." |
| 6 | Log in as an admin with `designation.view` but not `payroll.setup_view`. | The cap is visible. The switches section is hidden. |

**Must be refused or warned**

| # | What to do | What should happen |
|---|---|---|
| 1 | Save a switch change dated today; with no reason; with no category. | 422 "Pick a future date."; "Reason is required."; "Pick at least one category to switch." |
| 2 | List EPF twice; switch EPF Off on a date when it is already Off. | 422 "EPF is listed twice."; "EPF is already Off on 01-Jan-2027." |
| 3 | Schedule a second EPF change for the same date. | 422 "A change for EPF from 01-Jan-2027 is already scheduled. Cancel it first." |
| 4 | Cancel a switch already in force. | 422 "This switch is in force since 01-Jan-2026. A switch in force can't be cancelled; schedule a new change instead." |
| 5 | Set the cap to 0. | 400 `VALIDATION_ERROR` on `maxDailyGrossPayCap`: "must be greater than or equal to 0.01". |
| 6 | Save the cap or a switch as a non-Super Admin; use an unknown designation id. | 403 `ACCESS_DENIED`; 404 "Designation not found". |

**Watch out (frontend)**

- Use the server's `enabled` for `asOf`. Never work out in the browser which switch applies on a date.
- Never compare pay with the cap in the browser. The cap is checked at publish.
- The cap answer uses the usual envelope (`{success, data, error}`), even though Swagger shows a bare object.
- Use one shared card for both designation edit pages, so they don't drift apart (recommendation).
- An OpenAPI file generated before the handover may show `categories[]` with the wrong shape. Trust the documented shape.

### 4.6 Impact previews, the minimum wage form and Change notices (P8)

**What it is for**

Before a law, setting or minimum wage change is saved, a preview shows who it touches: vacancies, workers, companies and a money estimate. After saving, company owners are e-mailed automatically. The Change notices screen shows who was told. Status: **Live** since 27 Dec 2026 (step 2d).

**Who can use it**

- Impact box: the same as its preview. Statutory and settings: Super Admin. Minimum wage: `minimum_wage.create`, plus Super Admin for a late notice. Move and Break a lock: Super Admin.
- Minimum wage list: `minimum_wage.view`. Create and preview: `minimum_wage.create`. Switch off: `minimum_wage.toggle_status`.
- Change notices list: `payroll.setup_view`. One notice's detail: `payroll.setup_view` and `company.view` (it shows owner e-mails). The notices screen is read-only.

**How it should work**

- The impact box counts running vacancies (published, ending on or after the change date), their workers assigned today, and their companies. It lists up to 10 top companies, most workers first. Counts are a forecast from today's data.
- Money: statutory = a monthly estimate from last month's credits; minimum wage = the change per day in bills and wages, from cost quotes (at most 200 vacancies); settings = counts only.
- The impact box never blocks Save. Preview again after any change in the form.
- Minimum wage: a new rate starts tomorrow (IST) or later. Today or earlier only as a "late government notice": Super Admin only, with a reason. A late notice for a date that already has an active rate replaces it (`replacesRateId`).
- A rate equal to the one in force on that date is refused. A future date that already has an active rate gets 409: switch the old rate off first.
- Only a rate that hasn't started can be switched off; the companies told get a "withdrawn" e-mail. A switched-off rate stays off. There is no edit and no delete.
- **Known limit:** a late minimum wage posts nothing for credits already made. Staff settle them by hand.
- E-mails: CHANGE when saved; REMINDER 3 days before the start (a daily job at 09:00 IST; never for a late notice or a change saved inside those 3 days); WITHDRAWN when cancelled. One e-mail per company per notice, to the company's owner login only.
- The Change notices list is read-only: no send, retry or resend. Status `PENDING` shows "In progress" and `DONE` shows "Done". The detail shows the "Queued" time, never "Delivered".
- A server switch (`ATW_CHANGE_NOTICES_ENABLED`, on by default) can turn notices off. No API answer shows it.
- **Known limit:** designation switches and new statutory categories send no notice and have no impact box.

**Example**

Minimum wage Rajasthan · Skilled, ₹650 → ₹700 from 01-Apr-2027 (made-up doc figures):

- Headline: "Minimum wage, Rajasthan · Skilled: ₹650.00 → ₹700.00 a day, from 1 Apr 2027."
- Impact: 5 vacancies, 52 workers, 2 companies (Company A: 3 vacancies, 40 workers; Company B: 2 and 12). 2 vacancies (18 workers) are below the new minimum.
- Companies' bills +₹1,450.00 a day; workers' wages +₹1,260.00 a day; 5 vacancies quoted, 0 left out.
- Saving e-mails the owners of the 2 companies: CHANGE now, REMINDER 3 days before.

**Test it**

| # | What to do | What should happen |
|---|---|---|
| 1 | Minimum wage page: Rajasthan · Skilled, ₹700, a future date. Click Preview impact (`POST /api/v1/admin/masterdata/minimum-wage-rates/preview`). | The headline from `changes[0]`, any warnings in yellow, then the impact box: counts, top companies, vacancies below the new minimum, per-day money, notes. Nothing is saved. |
| 2 | Agree first (real e-mails). Click Save (`POST /api/v1/admin/masterdata/minimum-wage-rates`, same body). | A frontend toast such as "Minimum wage saved from {date}. The owners of the affected companies are emailed: see Change notices." The list refreshes. Change notices gets "Minimum wage change: Rajasthan · Skilled", kind Change, In progress and then Done. |
| 3 | Switch off that future rate (`POST …/minimum-wage-rates/{id}/status` with `{status: "INACTIVE"}`). | "Switched off". A WITHDRAWN notice row appears. There is no "Switch on" button. |
| 4 | As Admin A, turn on "Late government notice", pick a past date, add a reason, and preview. | A yellow box: "This is a late government notice: the new rate counts from {date}, a date that has already started. … staff settle them by hand." If that date has a rate: "It replaces the rate of ₹… a day saved for the same date." |
| 5 | Open Payroll Setup → Change notices (`GET /api/v1/admin/payroll/change-notices`). | A paged list, newest first: Created, Change title with a source tag, Kind badge (plus "Late notice"), From, Status, Companies told, Summary (for example "Queued 2 emails."), Sent. Filters by Change and by Kind. |
| 6 | With `company.view`, open one notice (`GET …/change-notices/{id}`). | A drawer with recipients: company name, owner e-mail, vacancies, and a "Queued" time (never "Delivered"). |
| 7 | Preview a setting that reaches no vacancy, such as Trial max days (Salary). | Every count is 0, and the box says "Saving emails no company." |

**Must be refused or warned**

| # | What to do | What should happen |
|---|---|---|
| 1 | Save a minimum wage dated today without the late-notice option. | 422 "A minimum wage starts from tomorrow ({date}) or later. A date that has already started is saved only as a late government notice (Super Admin, with a reason)." |
| 2 | Send `lateNotice` true as a non-Super Admin; as a Super Admin, with no reason; with a future date. | 403 `ACCESS_DENIED`; 422 "A late government notice needs a reason, for example the government notification's number and date."; 422 "A late government notice starts today or earlier. For a future date, leave the late-notice option off." |
| 3 | Save ₹650 when ₹650 is already in force on that date. | 422 "₹650.00 a day is already the minimum wage in force on 1 Apr 2027." |
| 4 | Save a future date that already has an active rate. | 409 "An active rate for this state and skill category already starts on 1 Apr 2027. Switch it off first (only a rate that hasn't started can be switched off), then create the new one." |
| 5 | Switch off a rate that has started; switch a switched-off rate back on. | 422 "A minimum wage that has already started can't be switched off: it is history for the days it covered. …"; 422 "A minimum wage that was switched off stays off. Create it again with a future date, or a Super Admin saves a late government notice." |
| 6 | Open a notice detail without `company.view`; an unknown notice id; sort the list by status. | 403 `ACCESS_DENIED`; 404 "Payroll change notice not found"; 400 "Cannot sort by 'status'. Allowed fields: completedAt, createdAt, effectiveFrom, title". |

**Watch out (frontend)**

- Show every figure as sent. Never add up the top companies, turn a per-day figure into a month, or recompute a count.
- Two date formats are both correct: notes and the "credits already made" text read "01-Apr-2027"; minimum wage texts read "1 Apr 2027".
- Show the late-notice switch only to a Super Admin (the `superAdmin` flag). While `replacesRateId` is present, name the button "Save and replace" (recommendation).
- Keep Save disabled until the current values were previewed, and preview again after any change (recommendation).
- Never offer "Switch on" or "Activate" on a switched-off rate, single or bulk. Offer "Switch off" only on an ACTIVE rate dated after today.
- No Resend, Send now, Run or Mark done buttons. Never show "Delivered". The owner e-mail can't be edited here.
- The 3 reminder days and the notices switch are server settings. Write "a few days before" in UI copy (open question #25).
- There is no mockup for P8: build it with the design kit.
- **Known limit:** the minimum wage page's route isn't in the docs. Find it by its calls to `/admin/masterdata/minimum-wage-rates`.
- **Known limit:** with the notices switch off, previews may still say `companiesNotified` true.

### 4.7 Company vacancy form: the pay part (P5, with S10)

**What it is for**

Where an admin, for the company, picks the vacancy type, the pay rate and the company's allowed pay choices, and sees the live cost (`/admin/vacancies/add` and `/edit/[id]`). Publishing locks the pay terms. Status: **Live**.

**Who can use it**

- Create: `vacancy.create`. Edit: `vacancy.edit`. Publish: `vacancy.publish`.
- Pay options, cost preview and type rules: `vacancy.view`.
- An admin fills the form for the company: there is no company portal yet.

**How it should work**

- Under the type select, a muted line shows the version in force: "uses {Type} v{versionNo}, in force since {effectiveFrom}" (`GET /api/v1/admin/payroll/pay-options?vacancyType=`).
- S10: the payout line is read-only: "Payout: Monthly" for Salary, "Payout: Daily" for Daily, Hourly and Piece Rate (`GET /api/v1/admin/vacancies/type-rules`). Never send `payoutFrequency`.
- One input for each company choice whose `editable` is true, inside its limits. Fixed values are listed read-only. A choice left out gets the Pay Structure default. Festival Pay is hidden (decided 23 Dec).
- "Overtime allowed" shows only when `overtimeOffered` is true (Piece Rate has no Overtime Pay); otherwise send false. The "starts after" hours go on the same Overtime Pay entry.
- "Transport and safety arranged" shows only when the quote says `nightShift` is true. Week-off days are offered for every type.
- Trial: Salary in days (cap "Trial max days (Salary)", seeded 2); other types in hours (cap "Trial max hours (others)", seeded 4). Checked on save and again at publish.
- The live cost (`POST /api/v1/admin/payroll/cost-preview`) starts only when type, company, address, designation, pay rate and shift times are set. It covers one month for Salary and one shift for the other types. Always send `lunchDurationMinutes`, `lunchPaid` and `overtimeAllowed`.
- Save checks the trial (unit, then cap), the pay choices and overtime, never the minimum wage or the legal limits. Publish checks, in this order: must be DRAFT; a night shift needs transport safety; payroll quotes and locks (blocks: below minimum wage, Bonus below the legal minimum, Salary EL below the floor, overtime not offered or never recordable); the trial cap and fit; the gross pay cap (Salary and Daily).
- Publish is one transaction: any refusal leaves the vacancy DRAFT with nothing locked.
- On success, publish locks the version in force today (IST), every value in force (defaults too) and the quote. Publish answers warnings, such as Overtime below the legal multiplier, or the gross pay cap under Warn.
- After publish (the "Tier 1" lock), pay values, overtime, trial, lunch, week-off days and similar fields can't change. Pay rate and headcount can only go up; the end date can only move later.

**Example**

- Daily, pay rate ₹1,000, 8-hour shift, seed values: worker gross ₹1,000, wallet ₹936.25, total cost with fee and GST ₹1,398.65 for one shift. Overtime is ₹125.00 an hour (Basic 500 ÷ 8 hours × 2).
- With headcount 5, the saved vacancy shows `totalForHeadcount` ₹6,993.27.
- Minimum wage check at ₹283.04 a day: Daily ₹200 for a 4-hour shift gives ₹45.28 an hour after benefits, which passes (minimum ₹35.38). Daily ₹150 on the same shift fails, and the quote names the lowest passing rate, ₹160.39.

**Test it**

| # | What to do | What should happen |
|---|---|---|
| 1 | Open `/admin/vacancies/add` and pick type Daily. | "uses Daily v1, in force since 01-Jan-2026"; "Payout: Daily" read-only; inputs only for editable choices, with ranges such as "1 – 3 (×)"; fixed values read-only; no Festival Pay input. |
| 2 | Fill company, address, designation, pay rate 1000 and an 8-hour shift with no unpaid lunch. | After the last required field, the "Cost (live)" card appears: total about ₹1,398.65, wallet ₹936.25, "One day: a shift of 8 h", the overtime line, the minimum wage message and the assumptions. Exact figures depend on the designation's switches and the state's minimum wage. |
| 3 | Change the type to Piece Rate. | Pay options reload. The Overtime checkbox disappears and `overtimeAllowed` is sent as false. The rate label reads "Rate per piece (₹)". |
| 4 | Pick a night shift (for example 22:00-06:00). | The quote says `nightShift` is true, and "Transport and safety arranged" appears. |
| 5 | Save the draft (`POST /api/v1/admin/vacancies`), then publish (`POST /api/v1/admin/vacancies/{id}/publish`). | Publish succeeds and shows any warnings. The cost card reads "Locked at publish". Pay terms now exist (4.8). |
| 6 | Edit the published vacancy and raise the pay rate (`PUT /api/v1/admin/vacancies/{id}`, full body). | Saved: the pay rate can go up. |
| 7 | Open the saved vacancy's cost (`GET /api/v1/admin/vacancies/{id}/cost-preview`) with headcount 5. | The quote plus `totalForHeadcount`, for example 6,993.27 for the Daily ₹1,000 example. |

**Must be refused or warned**

| # | What to do | What should happen |
|---|---|---|
| 1 | Call the cost preview without `lunchPaid` (or `lunchDurationMinutes`, or `overtimeAllowed`). | 400 `MALFORMED_REQUEST` "Request body is missing or malformed", with no field named. |
| 2 | Enter Overtime Pay 3.5× when its limits are 1× to 3×. | 422 on `payValues[i].value`: "Overtime Pay must be between 1× and 3×." |
| 3 | Send `overtimeAllowed` true on a Piece Rate vacancy. | 422 "Overtime can’t be allowed: the Piece Rate Pay Structure in force has no active Overtime Pay. Turn overtime off." |
| 4 | Send `trialPeriodHours` on a Salary vacancy; send `trialPeriodHours` 5 on a Daily vacancy (cap 4). | 400 "'trialPeriodHours' is not used by a SALARY vacancy: its trial is set in days (trialPeriodDays). Leave trialPeriodHours empty."; 422 "'trialPeriodHours' (5) exceeds the maximum allowed for a non-SALARY vacancy (4 hours)." |
| 5 | Publish a night-shift vacancy without transport safety. | 422 "This is a night-shift vacancy (shift overlaps …) - transport safety must be confirmed before publishing." |
| 6 | Publish one below the minimum wage. | 422 such as "The pay rate after the Benefits inside it is ₹62.50 an hour, below minimum wage ₹70.00 an hour (§6.3). Raise the pay rate to at least ₹634.65 a day." |
| 7 | After publish, change a pay value; lower the pay rate. | 422 "'payValues' cannot be changed once a vacancy is published."; 422 "'payRate' can only be increased once a vacancy is published (current: …, requested: …)." |

**Watch out (frontend)**

- Never compute the publish checks or the gross pay cap in the browser. Show `blocks[]` before publish and the 422 after.
- Always send the booleans, false included (`lunchPaid`, `overtimeAllowed`, `transportSafetyConfirmed`, `trialPeriodPaid`, `autoRefillEnabled` and the rest). PUT is a full replacement: send every field.
- Hourly amounts show 3 decimals; other types show 2.
- Delete the old browser night-shift check (`overlapsNightWindow`, hard-coded 22:00-06:00). Use `quote.nightShift`.
- Remove Field Config: lunch, trial and week-off days are always shown.
- **Known limit:** the cost preview carries no gross pay cap result (open question #10). The cap warning or 422 appears only at publish.
- A publish 422 can carry several problems with no field ("The vacancy can't be published yet: N problems. Fix them and try again."). Showing them all needs fix P0-1.
- `payValues` are compared as a set for the Tier 1 lock, with at most 50 entries.

### 4.8 Vacancy pay terms (P6), with Move, Break a lock and Cancel

**What it is for**

Shows the pay terms locked for a published vacancy, as dated periods (`/admin/vacancies/{id}/pay-terms`). A Super Admin can change them from a future date: Move the vacancy to a newer Pay Structure version, or Break a lock to change some company values. Status: **Live** since 27 Dec 2026 (step 2e).

**Who can use it**

- Read: `vacancy.view`.
- Every step 2e call (Move preview and save, Break a lock preview and save, View change, Cancel): Super Admin only, with no permission code. Everyone else sees the pay terms read-only.

**How it should work**

- Periods come oldest first (`GET /api/v1/admin/payroll/vacancies/{vacancyId}/pay-terms`). Each has From, To (left out on the last), Status (`IN_FORCE` "In force", `SCHEDULED` "Scheduled", `ENDED` "Ended"), Version, Why (`PUBLISH` "Published", `MOVE` "Moved", `LOCK_BREAK` "Lock break"), Reason and By. Only one period pays on a day: the latest that has started.
- A draft vacancy has no pay terms: 404 "This vacancy has no pay terms: it is not published, or it doesn't exist."
- A change starts tomorrow (IST) or later, on any day of the month, and after the start of the vacancy's latest period. It reaches only running vacancies (published, not ending before the date).
- Move: one vacancy (scope `VACANCY`) or every running vacancy of a type (scope `TYPE`), to a newer ACTIVE version of the same Pay Structure, on or after that version's start date. Never to an older version or another type.
- Move keeps real choices: a value the company really chose stays if the new version still allows it (same unit, inside the new limits). Otherwise the new default applies.
- Break a lock: change 1 to 20 values marked breakable on the last period, inside the version's company limits. The vacancy stays on its version. Festival Pay is never breakable. To go outside the limits, activate a new version and move.
- The preview saves nothing and never blocks Save. Save needs a reason (up to 500, never e-mailed), runs every check again and saves only the vacancies that still pass, in one transaction. A clash gives 409 "… Preview again."
- Blocks (refuse, or skip in a TYPE move): the quote's legal blocks, a minimum wage failure the change causes, the gross pay cap under Block. Warnings (never block): lower pay for current workers, terms already below the minimum wage, the gross pay cap under Warn.
- Saving adds a new period from the date. Earlier days keep the old terms, so nothing already credited changes. The vacancy's own fields (pay rate, shift, dates) don't change.
- Company owners get a CHANGE e-mail and a REMINDER 3 days before. Workers are only recorded (no worker app or SMS yet), and no endpoint lists them.
- Cancel works only on a SAVED change whose date is after today, with a reason, and not when a later change is saved for one of its vacancies. Its periods are deleted; the companies told get a WITHDRAWN e-mail.
- There is no list of changes. Open one from a period's `changeId`, a save's `changeId`, or a VACANCY_PAY_CHANGE notice's `sourceId`.
- **Waiting for a decision:** lower pay for current workers is only warned about, not blocked (lawyer, plan §17 item 45). The step 2e build choices AW-5 to AW-34 still wait for owner review.

**Example**

VAC0000123 is a night-shift Daily vacancy with 3 workers. Its company chose Overtime Pay 2.5× (v1 allows 1× to 3×). Daily v2 allows only 1× to 2× (default 2×) and fixes Night Allowance at ₹50 a night shift (it was ₹0). Move it to v2 from 01-Apr-2027, previewed on 27-Dec-2026:

- Overtime Pay 2.5 → 2 (`OUT_OF_LIMITS`), with the warning "This lowers Overtime Pay for the vacancy's current workers: 2.5 → 2 (×)."
- Night Allowance 0 → 50 (`FIXED_VALUE_CHANGED`).
- Companies' bills +₹204.36 a day (illustrative). Workers' wages 0.00 a day (Night Allowance isn't wages, and overtime isn't in the figure). 1 to change, 3 workers to tell.
- After the save, the notes say "Company owners are emailed about the change and reminded 3 days before 01-Apr-2027." and "Workers aren't messaged yet: 3 workers are recorded to tell." The pay terms show v1 IN_FORCE 21-Dec-2026 → 31-Mar-2027 and v2 SCHEDULED from 01-Apr-2027.

**Test it**

| # | What to do | What should happen |
|---|---|---|
| 1 | Open `/admin/vacancies/{id}/pay-terms` for a published vacancy. | A header card; a Periods table, oldest first, with status badges; "Values in the latest period" with company limits and "Can be broken" marks. A Super Admin sees the "Change the pay terms" card; other admins don't. |
| 2 | Needs a newer ACTIVE version. Move… → "Only this vacancy" → that version → a date → Preview impact (`POST /api/v1/admin/payroll/vacancies/pay-terms/move/preview`). | The impact box, money per day (with sign), "{toChange} to change · {skipped} skipped · {workersToNotify} workers to tell", rows with value changes and reason labels, and the two notes. Nothing is saved. |
| 3 | Agree first (real e-mails). Click Move, with a reason (`POST …/pay-terms/move`). | The dialog closes; a frontend toast plus the two `notes[]`. The pay terms reload with a new SCHEDULED period that has a `changeId`. A VACANCY_PAY_CHANGE row appears on Change notices. |
| 4 | Break a lock… → Overtime Pay 2.5 (inside its limits) and starts after 2 h → a date → Preview → Break the lock (`POST …/vacancies/{vacancyId}/pay-terms/break-lock`). | The preview row keeps the same version (from = to) with reason `BROKEN`. The save adds a LOCK_BREAK period from the date. |
| 5 | Click View change on a Moved or Lock break period (`GET …/pay-terms/changes/{changeId}`). | Kind, scope, version, From, Reason, By, When, counts, status `SAVED`, then the changed and skipped vacancies. |
| 6 | Cancel this change, with a reason (`POST …/pay-terms/changes/{changeId}/cancel`). | Status `CANCELLED` with `cancelledAt`, `cancelledBy` and `cancelReason`; a frontend toast; the pay terms reload without that period; a WITHDRAWN notice. |
| 7 | After Activate on Pay Structures, preview a move of every running vacancy of the type (scope `TYPE`). | Skipped rows such as "Already on Daily version 2." or a later-start skip. With more than 200 rows, only the first 200 are listed, with a note. |
| 8 | Open the pay terms of a draft vacancy. | The 404 shown as a state, such as "No pay terms yet: the vacancy isn't published." (recommendation). |

**Must be refused or warned**

| # | What to do | What should happen |
|---|---|---|
| 1 | Preview or save with today's date. | 422 on `effectiveFrom`: "Pick a date from tomorrow (28-Dec-2026) or later: a pay terms change never starts today or earlier." (the date shown is tomorrow). |
| 2 | Save with no reason and today's date. | 422 "The change has 2 problems. Fix them and try again." with "Enter a reason: it is saved with the change." and the date text. |
| 3 | Move to a draft version; move to a date before the version starts. | 422 "Daily version 3 is a draft: activate it first."; 422 "Daily version 2 starts on 01-Apr-2027: pick that date or later." |
| 4 | Break a lock with Overtime 3.5 (limits 1-3); with Festival Pay; with the value it has now. | 422 "Overtime Pay must be between 1× and 3×. To go outside them, activate a new Pay Structure version and move the vacancy."; "Festival Pay isn't set per vacancy yet: it comes with the festival calendar."; "That is the current value." |
| 5 | Save the same TYPE move a second time (same version and date). | 422 "Nothing to move: none of the 3 running Daily vacancies can move to version 2 from 01-Apr-2027." with the line "3 vacancies with a change already saved from 01-Apr-2027 or later." |
| 6 | Cancel a change whose date has come; one already cancelled; one with a later change saved. | 422 "This change started on 01-Apr-2027, so it can't be cancelled: make a new change instead."; "This change is already cancelled."; "A later change is saved for VAC0000123: cancel it first." |
| 7 | Call any step 2e endpoint as a non-Super Admin. | 403 `ACCESS_DENIED`. |

**Watch out (frontend)**

- Only a Super Admin sees the tools, View change and Cancel.
- Offer only the breakable values of the last period, inside their limits. When `companyMin` equals `companyMax`, only the hours can move. `value` is always required: for an hours-only change, send the current value.
- Run previews on click only. Keep only the latest answer, and clear it when the form changes.
- Keep Save enabled whatever the preview shows, `toChange` 0 included: the server checks again.
- On a 409 ("… Preview again."), keep the dialog and what was typed, preview again, and let the admin save again.
- Never add up the money or multiply it by days. It is per day only, for at most 200 vacancies. Per-event pay and Piece Rate are not in the figures.
- Show `effectiveTo` and `status` as sent (the mockup computes them in the browser).
- The mockup's Break a lock sets one value; the API takes 1 to 20, each with an optional `startsAfterHours`.
- The toasts after Move, Break the lock and Cancel are frontend text. Only `notes[]` come from the API.
- Not provided, so don't build: a list or search of changes, editing a saved change, a change from today or earlier, changing the vacancy's own fields, worker messages, a move to an older version or another type, a lock break outside the limits, Festival Pay.
- **Known limit:** a vacancy shortened or cancelled after a change keeps its future period, unused.

### 4.9 Attendance approvals queue (S1)

**What it is for**

One list of every decision a work day is waiting for (new page `/admin/attendance/approvals`; Sidebar: Attendance → Approvals, with a badge for the pending count). An admin approves or rejects here. As soon as nothing holds the day back, payroll pays it in the background a moment later. Status: **Live** (the page itself is new).

**Who can use it**

- See the list and the counts: `attendance.view`. Approve, reject and bulk approve: `attendance.approve`. A Super Admin has every permission.
- Maker-checker: the admin who made a request can't decide it. One exception: the admin who flagged a forgotten check-out may approve it.
- The other exception: when no other admin could approve, the request is self-approved when it is made. A forgotten check-out never is, and a correction only within the limits in 4.12.
- On billing day the system decides what is left, shown as "System".

**How it should work**

- There are 8 subjects. MANUAL_ENTRY, FORGOTTEN_CHECKOUT, LATE_ARRIVAL and NORMAL_DAY hold the whole day: no day pay until they are decided. OVERTIME and WEEK_OFF_WORK hold only their own extra pay. UNITS holds a Piece Rate day's pay. CORRECTION changes a day already paid and holds nothing.
- Approving can only lower a figure or move a time earlier. OVERTIME minutes: from 1 up to the recorded minutes. UNITS: from 0 up to the recorded units, at most 2 decimals. FORGOTTEN_CHECKOUT time: only earlier, between the check-in and the pre-filled check-out. Every other subject is approved as it is, with no body.
- A rejection always needs a reason of 1-500 characters.
- What a rejection does: a manual entry makes the day Absent ("Absent (excused)" when a leave covers it), or "Week-off" on a week-off day, clears its times and cancels the day's other requests. A late arrival or normal day is still paid for the time worked and stays flagged. Overtime: none is paid. Week-off work: the hours are paid, but not the week-off extra. Units: 0 units are paid. A correction: nothing changes.
- A forgotten check-out can't be rejected. Approve it instead, moving the time earlier if the worker left early.
- Statuses: Pending, Approved, Self-approved, System-approved, Rejected, Cancelled. The three "approved" ones all count for pay. A decided request never changes again.
- "Overdue" means pending for 24 hours or more. Read it from `approval.overdue`. "Replaced" shows when `supersededAt` is set.
- Billing day (seeded 5): at 01:00 every request still pending about a day of an earlier month becomes System-approved, except corrections. Overtime and units are approved in full; a forgotten check-out keeps its pre-filled time. On a day that is already paid, only overtime and week-off work are approved this way.
- Once the day is paid, a request that holds the day can't be decided (422 `DAY_CREDITED`). Overtime, week-off work and corrections still can be.
- Bulk approve takes 1-200 ids and never a correction. A partial success is a normal 200 with `{successCount, failures[]}`.
- A correction is approved only through its review dialog, with a fresh preview's fingerprint (4.12).
- Calls: `GET /api/v1/admin/attendance/approvals/summary` gives `{pending, overdue, bySubject}`. `GET /api/v1/admin/attendance/approvals` filters by `status`, `subject`, `companyId`, `vacancyId`, `vacancyApplicationId`, `from`, `to` and `overdue` (the most specific id wins; default sort oldest request first; sort fields `requestedAt`, `decidedAt`, `subject`, `status`). Decide with `POST …/{approvalId}/approve`, `…/{approvalId}/reject` and `…/bulk-approve`.

**Example**

- A Daily ₹800 worker on a 09:00-18:00 shift checks out at 20:00. The day pays ₹800 at once. The 2 hours of overtime open an OVERTIME request, because overtime mode is Manual by default.
- An admin approves it: a separate overtime credit pays ₹200 (2× on Basic ₹400). If 3 hours had been recorded, the approver could cut them to 2, which pays ₹200.
- Billing day: at 01:00 on 5 Jan, every request still pending about 31 Dec or earlier is system-approved. A request about 3 Jan waits for 5 Feb.

**Test it**

| # | What to do | What should happen |
|---|---|---|
| 1 | Open the page (`GET …/approvals?status=PENDING&page=0&size=100&sort=requestedAt,asc` and `GET …/approvals/summary`). | Only Pending rows, oldest first. Tabs: "All", then the 8 subjects in a fixed order, with "Corrections" last. Each tab shows pending and overdue counts, zeros included. |
| 2 | Admin A records a manual entry (4.10). Admin B approves it (`POST …/{approvalId}/approve`, no body). | Admin A sees no Approve or Reject on their own row. After Admin B approves: "Approved". 2-3 seconds later the day shows "Credited" (S2, S3a) and a DAY credit appears (S5). |
| 3 | Approve an OVERTIME for fewer minutes: `{"approvedMinutes": 90}` when 120 were recorded. | 200, Approved with 90 minutes. An OVERTIME credit for 90 minutes appears. The day credit doesn't change. |
| 4 | Reject a MANUAL_ENTRY with the reason "The worker was not on site that day." | Rejected, with the reason. The day becomes Absent (or Week-off), its times are cleared, its other requests become Cancelled. No day pay. |
| 5 | Approve a FORGOTTEN_CHECKOUT and move it from 18:00 to 17:15 IST: `{"checkOutAt": "2026-12-05T11:45:00Z"}`. | Approved. S2 "Changes" shows `check_out_at` 2026-12-05T12:30:00Z → 2026-12-05T11:45:00Z. The day is paid by its share of the shift, up to 17:15. |
| 6 | Select 3 Pending rows (no corrections) and press "Approve selected (3)" (`POST …/bulk-approve` with `{"approvalIds": [...]}`). | 200 with `{successCount, failures[]}`. Show "Approved {successCount}", and each failure with its reason. |
| 7 | Turn on "Overdue only", with Status Pending. | Only requests pending 24 hours or more, each with the "Overdue" badge from `approval.overdue`. |
| 8 | On Azure dev, set Status to System-approved. | Many rows from November 2026 and earlier, decided by "System", with no actions. |

**Must be refused or warned**

| # | What to do | What should happen |
|---|---|---|
| 1 | As the maker of a request (not a forgotten check-out), approve it. | 422 `BUSINESS_RULE_VIOLATION` "You made this request, so a different admin must decide it." |
| 2 | Approve a request that is already approved. | 422 "This request is no longer waiting for a decision (it is APPROVED)." |
| 3 | Approve OVERTIME with `approvedMinutes` 150 when 120 were recorded. | 400 `VALIDATION_ERROR` "approvedMinutes must be between 1 and the 120 minutes recorded; reject the overtime to pay none." |
| 4 | Reject a FORGOTTEN_CHECKOUT. | 422 "A forgotten check-out can't be rejected: approve it, moving the check-out earlier if the worker left before the shift end." |
| 5 | Reject with an empty reason; with 501 characters. | 400 "Request validation failed" with a field error on `reason`; 400 "The reason can be at most 500 characters." |
| 6 | Filter `overdue=true` with `status=APPROVED`; sort by `workerName`. | 400 "overdue applies to pending requests only."; 400 "Cannot sort by 'workerName'. Allowed fields: decidedAt, requestedAt, status, subject" |

**Watch out (frontend)**

- The queue item has no "credited" flag. Keep the buttons, and show the server's 422 `DAY_CREDITED` text when it comes.
- Until this page is live, nobody can approve anything: the old approve endpoints were removed (P0-2). Overtime now defaults to Manual, so overtime requests pile up.
- Never bulk-approve a correction. Never approve one with the stored `previewFingerprint`.
- Re-fetch the list and the summary after every decision. Show no pay amounts on this page.
- Send times as UTC ISO: 09:05 IST is `03:35Z`.
- **Known limit:** no reminder e-mails, only the Overdue flag. Company owners can't decide yet (no portal). No endpoint runs the billing-day approvals by hand.
- Billing day also approves manual entries: a test entry left pending from last month is System-approved on the 5th.

### 4.10 Manual entry: single, bulk, units and forgotten check-out (S4)

**What it is for**

Lets an admin type in a worker's check-in and check-out when there was no face punch (a dialog, plus `/admin/attendance/manual-entry` for bulk). There is no worker app yet, so this is the main way testers create attendance. Status: **Live**.

**Who can use it**

- Single and bulk entry: `attendance.manual_entry`. The worker picker (`GET /api/v1/admin/vacancies/{vacancyId}/applications`) needs `vacancy_application.view`.
- Another admin with `attendance.approve`, or a Super Admin, approves the entry in the queue (4.9). If no other admin could approve, it is self-approved at once.

**How it should work**

- Single: `POST /api/v1/admin/attendance/manual-entry` with `{vacancyApplicationId, attendanceDate, checkInAt, checkOutAt (optional)}`. The form shows IST, but sends UTC ISO (09:05 IST = `03:35Z`).
- The same limits as a punch. The check-in must be inside the check-in window: from the seeded 2 hours before the start up to the shift end (07:00-18:00 for a 09:00-18:00 shift). The check-out must come before check-outs close: the shift end plus the seeded 4 hours (22:00). No time can be in the future.
- The date must be one of the assignment's working days, from its day 1 to the vacancy's end. There is no entry for an assignment whose pay is settled, or one that ended as a day-1 no-show.
- Leave the check-out empty only while the shift still takes check-outs. An ended assignment always needs one (recommended help text).
- An entry saves: a Manual / Present row; overtime worked out from the times; a MANUAL_ENTRY request (it holds the day); an OVERTIME request too, when overtime was recorded and the overtime mode is Manual; a WEEK_OFF_WORK request too, on a week-off day in Manual mode. The day's forgotten check-out, late arrival and normal day requests are retired.
- Part days are paid by share of the shift: pay = day pay × minutes present inside the shift ÷ shift minutes. Shift minutes include the lunch (540 for 09:00-18:00). A check-in within the grace counts from the shift start. Time after the shift end counts only as overtime.
- Times are read to the minute. With a 15-minute grace, 09:15:00 counts from 09:00, but 09:15:30 is late and counts from 09:15.
- Overtime is recorded only when the vacancy allows overtime, and only past the grace and the pay terms' "starts after" hours. It is then the full minutes past the shift end.
- Entering a day that isn't credited yet again replaces it; the old request shows "Replaced". A credited day can't be entered again: use "Correct this day" (4.12).
- An entry on a day the nightly job marked absent (the worker did come) is allowed. The day becomes Present.
- Bulk: `POST /api/v1/admin/attendance/manual-entry/bulk` with 1-200 assignment ids, one date and one set of times. A repeated id is entered once. The answer is `{successCount, failures[]}`; a partial success is 200.
- Units and the forgotten check-out flag are buttons on the day page (4.11).
- **Waiting for a decision:** paying part days by share of the shift (plan §17 item 30) and shifts longer than 8 paid hours (item 31) wait for the CA and lawyer.

**Example**

Daily ₹800 on a 09:00-18:00 shift (540 minutes, a 1-hour unpaid lunch, a 15-minute grace):

- An entry of 13:00-18:00 pays ₹444.44 (300 ÷ 540 × ₹800).
- 09:16-18:00 pays ₹776.30 (it is late, so it counts from 09:16).
- 09:00-17:00 pays ₹711.11.
- A Salary day of 13:00-18:00 pays ₹555.56, on a ₹30,000 salary in a 30-day month.

**Test it**

| # | What to do | What should happen |
|---|---|---|
| 1 | Get ready: a published vacancy with an assigned worker, and complete Payroll Settings. | The worker shows in the picker. |
| 2 | Admin A enters a past working day, 09:05-18:00 IST: `{"attendanceDate": "2026-12-04", "checkInAt": "2026-12-04T03:35:00Z", "checkOutAt": "2026-12-04T12:30:00Z"}`. | 200 with `{row, recordedBy, approvalHistory, adjustments}`. `entryMethod` MANUAL, status PRESENT, a MANUAL_ENTRY decision Pending (or Self-approved). `row.credited` is false. Toast "Recorded. Another admin must approve it in Attendance approvals." or "Recorded and self-approved (no other admin could approve it)." |
| 3 | Admin B approves it. Wait 2-3 seconds. Open S3a and S5 (`GET /api/v1/admin/payroll/credits?vacancyApplicationId=…&creditDateFrom=2026-12-04&creditDateTo=2026-12-04`). | S3a shows "Credited". S5 shows one DAY credit, "Released" "At once" (Daily, Hourly, Piece Rate), or a SALARY_DAY "Pending" (Salary). |
| 4 | Enter 09:00-20:00 on a vacancy that allows overtime, with overtime mode Manual. | `overtimeMinutes` 120 (when it passes the grace and the "starts after" hours). An OVERTIME decision opens next to the manual entry. The DAY credit comes when the entry is approved; the OVERTIME credit only when the overtime is approved. |
| 5 | Enter 13:00-18:00 on a Daily ₹800 vacancy (09:00-18:00 shift), then approve it. | The DAY credit's gross is ₹444.44. |
| 6 | Bulk-enter the same date for 3 workers of one vacancy. | 200 `{successCount: 3, failures: []}`. Each row shows the "Bulk" badge. |
| 7 | Enter a day the nightly job marked "Absent" (System). | The row becomes Manual / Present. Once approved, the day is paid. |
| 8 | If no credit appears after the approval, press Retry now (4.15). | The reason shows under Problems or Waiting, for example `APPROVAL_PENDING`. |

**Must be refused or warned**

| # | What to do | What should happen |
|---|---|---|
| 1 | Check-in at 06:30 for the 09:00-18:00 shift of 4 Dec. | 422 `BUSINESS_RULE_VIOLATION` "The check-in must be inside the check-in window of the shift of 4 Dec 2026 (07:00 on 4 Dec 2026 to 18:00 on 4 Dec 2026)." |
| 2 | Check-out at 23:00 on 4 Dec. | 422 "The check-out must be before the shift of 4 Dec 2026 stops taking check-outs (22:00 on 4 Dec 2026), the same limit a punch has." |
| 3 | A time in the future; a check-out before the check-in. | 400 `VALIDATION_ERROR` "Attendance can't be recorded for a time still to come." or "checkOutAt cannot be before checkInAt." |
| 4 | Enter a day that is already credited. | 422 `DAY_CREDITED` "The shift of 4 Dec 2026 is already credited to payroll, so its attendance is locked and can't be entered again. Overtime or week-off work still waiting for a decision can be approved (overtime with fewer minutes) or rejected; to change anything else, send a correction request for the day." |
| 5 | Enter a day with a face-verified check-in. | 422 "This day has a face-verified check-in, which a manual entry can't replace. If the worker forgot to check out, flag a forgotten check-out instead." |
| 6 | Bulk with 201 ids, an empty list or a null id. | 400 `VALIDATION_ERROR`. |
| 7 | Enter a day on an assignment whose pay is settled. | 422 "This assignment's pay is settled, so attendance can't be entered or changed here any more. A day already credited to payroll can still be corrected with a correction request." |

**Watch out (frontend)**

- Check fix P0-5: the old modal read `res.row.approvalStatus`, which was removed. Check fix P1-4: the old bulk path had no 200 cap.
- Don't pre-check the windows or work out overtime in the browser. Show the server's text.
- If the tester is the only admin who could approve, every entry is self-approved. Use two admin accounts to test the queue.
- Set the date-time inputs' max to now.
- The worker picker has no default order: send `sort=createdAt`.
- The admin face punch (`POST /api/v1/admin/attendance/{vacancyApplicationId}/check-in` and `/check-out`, multipart, `attendance.record`) needs a live photo that matches the worker. Manual entry needs none.

### 4.11 Attendance day: history and the credited lock (S2)

**What it is for**

Shows one work day in full (a drawer, or the page `/admin/attendance/day/[attendanceId]`): its times and status, what it still waits for, every decision ever made and every change. It also shows the payroll lock: once the day is paid, only a correction can change it. Status: **Live**.

**Who can use it**

- See: `attendance.view`.
- "Enter the day again", "Record units" and "Correct this day": `attendance.manual_entry`.
- "Flag forgotten check-out": `attendance.mark_forgotten_checkout`.

**How it should work**

- Calls: `GET /api/v1/admin/attendance/{attendanceId}/history` gives `{row, recordedBy, approvalHistory[], adjustments[]}`. `GET /api/v1/admin/attendance/{id}` adds the face, GPS and device details.
- The lock "Credited to payroll: attendance locked" shows only when `row.credited` is true. A day is credited when it has any credit, of any type and status (Held and Forfeited too). It never unlocks.
- The answer that made the day final still says `credited: false`, because the credit is made a moment later. Re-fetch after 2-3 seconds (recommendation).
- "Enter the day again": only when the day isn't credited and its entry method isn't Punch (a face-verified check-in can't be replaced).
- "Record units" (`POST /api/v1/admin/attendance/{attendanceId}/units` with `{unitsCompleted}`): only when the day isn't credited, is Present, and is Piece Rate. Units take at most 2 decimals. It opens a UNITS request for a second admin.
- "Flag forgotten check-out" (`POST /api/v1/admin/attendance/{attendanceId}/forgotten-checkout`, no body): only after the shift has ended, on a day with a check-in and no check-out. The check-out is pre-filled at the shift end, no overtime is paid, and a FORGOTTEN_CHECKOUT request opens.
- The hourly job (5 past every hour) flags the day by itself once check-outs have closed. For a 09:00-18:00 shift with the seeded 4-hour cut-off, that is the 22:05 run.
- "Correct this day": only when the day is credited (4.12).
- "Decision history" is oldest first, with "Replaced" when `supersededAt` is set. "Changes" lists edits, for example a moved forgotten check-out (field `check_out_at`, old → new, with no reason).
- Show no pay figures here, except inside the correction preview.

**Example**

- The worker punched in late at 09:26 and never checked out. The day was flagged, with the check-out pre-filled at 18:00. The approver moved it to 17:15, so "Changes" shows `check_out_at` 2026-12-05T12:30:00Z → 2026-12-05T11:45:00Z (18:00 → 17:15 IST).
- The pay effect, on Daily ₹800 and a 09:00-18:00 shift: approved at 18:00 pays ₹800; moved to 17:00 pays ₹711.11 (480 of the shift's 540 minutes).

**Test it**

| # | What to do | What should happen |
|---|---|---|
| 1 | Approve a day in S1. Open it at once, then again after 2-3 seconds. | The first answer may show `credited: false`. After the re-fetch: the lock badge; "Enter the day again" and "Record units" hidden; "Correct this day" shown. |
| 2 | On a day with a check-in, no check-out and a finished shift, press "Flag forgotten check-out". | 200. The check-out is pre-filled at the shift end, with a "Pre-filled" badge. A pending forgotten check-out shows here and in S1. |
| 3 | Approve that request in S1 with an earlier time, then reopen the day. | "Decision history" shows the flag and the approval. "Changes" shows `check_out_at` old → new. |
| 4 | On a Present Piece Rate day that isn't credited, record 40 units (`{"unitsCompleted": 40}`). | 200, and a pending UNITS decision. The day isn't paid until the units are decided. |
| 5 | Enter a day that isn't credited yet again, with new times (4.10), then open it. | The older manual-entry decision shows "Replaced". The new one is Pending. |

**Must be refused or warned**

| # | What to do | What should happen |
|---|---|---|
| 1 | Flag a forgotten check-out before the shift ends. | 422 "The shift of 5 Dec 2026 hasn't ended yet (it ends at 18:00 on 5 Dec 2026); the worker can still check out." |
| 2 | Flag a day that has a check-out; that is already flagged; that has no check-in. | 422 "This day already has a check-out recorded." / "This day is already flagged as a forgotten check-out." / "Cannot mark a forgotten check-out for a day with no check-in recorded." |
| 3 | Record units on a credited day. | 422 `DAY_CREDITED` "The shift of 4 Dec 2026 is already credited to payroll with its approved units, so units can't be recorded again. To change the count, send a correction request for the day." |
| 4 | Record units on a Daily day; send 12.340 units. | 422 "Units-completed can only be recorded for a PIECE_RATE assignment."; 400 `VALIDATION_ERROR` on `unitsCompleted`. |
| 5 | Open an attendance id that doesn't exist. | 404 `RESOURCE_NOT_FOUND` "Attendance record not found". |

**Watch out (frontend)**

- Decide the lock only from `row.credited`. Never guess it from the status, or from the answer that made the day final.
- **Known limit:** the row has no vacancy type, so "Record units" may show on a Daily day. Rely on the server's 422.
- **Known limit:** a paid Salary week-off with no attendance row has no day page. The day history carries no correction details.

### 4.12 Payroll corrections (S5b)

**What it is for**

Fixes a day that is already paid. One admin asks for a correction; a second admin approves it. Payroll then adds a CORRECTION credit for only the difference. The old credit never changes. The Corrections list shows every posted correction for each payroll month. Status: **Live** (step 2a-2).

**Who can use it**

- Corrections list: `payroll.view_credits` (read-only).
- Maker (previews and sends from the day page, 4.11): `attendance.manual_entry`.
- Checker (opens a fresh preview, then approves or rejects in the queue, 4.9): `attendance.approve`. Seeing the queue needs `attendance.view`.
- The maker never decides their own request. The only exception is self-approval (below).

**How it should work**

- A credited day is locked. The only way to change it is a correction request with a reason (1 to 500 characters).
- Two steps. First Preview: it shows the money and saves nothing. Then Send, with the preview's fingerprint. If the amounts changed since the preview, the server answers 409 and saves nothing. Then preview again.
- Maker and checker must be different admins. The checker opens a fresh preview and approves with that preview's fingerprint. Corrections are approved one at a time: bulk approve refuses them.
- Self-approval (`SELF_APPROVED`, approved at once) needs all three: (1) no other active admin can approve; (2) the gross change is at most ₹5,000.00 up or down, counting that day's earlier self-approved corrections; (3) no new kind of pay becomes payable (`newCreditTypes` is empty). Otherwise the request waits, and `selfApproval.waitsBecause` says why.
- While a correction waits, the day stays paid as it was. A newer correction for the same day replaces the waiting one, which becomes CANCELLED. Billing day never approves a correction. After 24 hours it shows as overdue.
- On approval, payroll posts the CORRECTION credits in the same call: one for each credit of that day whose pay changes. Each is the target minus what was already posted, so it can be positive or negative. It points to the credit it corrects (`correctsCreditId`). Approval is final.
- It is paid in the corrected credit's payroll month, if that month isn't released yet. Otherwise in the first later month that isn't released.
- Its money state starts like any credit: Daily, Hourly and Piece Rate Released at once; Salary Pending (Released if the worker already left); a day of an unpaid trial Held. A forfeited day gets no correction credit; only its attendance changes.
- A rejected correction changes nothing. Deductions already taken are never paid back. If a correction leaves them over the limit, the DEDUCTION_OVER_WALL anomaly opens for a person to settle.
- New pay types (for example overtime) are not in the preview's money. Normal crediting makes them after approval, so reload after a short wait.
- To recover: a Released CORRECTION credit with a negative net means the worker owes that money back. It shows as a positive red amount with a red "To recover" tag. A negative Pending correction is not "to recover": it only lowers Pending.
- **Since wallet v1:** it lowers what the worker can withdraw, and an admin's correction that would take that below zero is refused (`docs/wallet-api.md` §9). **Waiting for a decision:** legal limits on taking it back (lawyer, plan §17 item 35).
- The Corrections list (`GET /api/v1/admin/payroll/corrections`): one row per correction and payroll month, newest first, in a fixed order (a `sort` is ignored). Filters: company, payroll month, and source (Attendance or Late notice). It leaves out corrections with no correction credit, and all month-end adjustments.
- Nobody gets an e-mail about corrections.

**Example**

- A Daily ₹800 day was credited for 09:00-17:00 = ₹711.11. Correction 1 moves the check-out to 18:00: +₹88.89. Correction 2 changes the day to 13:00-18:00: −₹355.56 (target ₹444.44). Correction 3 marks the day Absent: −₹444.44, so the day adds up to ₹0. The first credit never changes.
- The ₹5,000 rule: an ₹8,000 change split into two ₹4,000 corrections still can't self-approve, because the day's self-approved total goes over ₹5,000.
- To recover: on 10 Dec 2026, a released Daily day of 5 Oct 2026 was marked absent. October was released, so the correction is paid in December 2026, Released "At once": gross −1000, worker statutory −63.75, net −936.25, `toRecover` true. The day's OVERTIME credit gets −125. The Corrections row shows `grossChange` −1125, `netChange` −1061.25, `toRecover` 1061.25.

**Test it**

| # | What to do | What should happen |
|---|---|---|
| 1 | Admin A opens a credited day, clicks "Correct this day", changes the check-out, types a reason and clicks Preview (`POST /api/v1/admin/attendance/assignments/{assignmentId}/days/{date}/corrections/preview`). | 200, nothing saved. Prior → corrected; each credit's change (gross, statutory, net, payroll month, starting status); totals; `paidInMonths` (for example "Paid in December 2026"); `dayAgeDays`; `selfApproval`. With another approver: `waitsBecause` "Another admin with the approve permission will review it." |
| 2 | Admin A clicks Send (`POST …/days/{date}/corrections`, same body plus the latest fingerprint). | 200, status `PENDING`. Toast "Correction sent. Another admin must approve it in Attendance approvals." It shows in the queue's Correction tab with prior → corrected, the reason, "Gross change (maker's preview)" and its age. |
| 3 | Admin B opens it (`GET /api/v1/admin/attendance/approvals/{approvalId}/correction-preview`), then approves with `{"fingerprint": …}` from this fresh preview. | 200, `APPROVED`, and `correction.posted` is filled in. Toast "Correction approved and posted." (recommended). In credits (`creditTypes=CORRECTION`) the new credit points to the old one, and the old one is unchanged. |
| 4 | Open the Corrections list (`GET /api/v1/admin/payroll/corrections?month=yyyy-MM&source=ATTENDANCE`). | One row per correction and payroll month: Posted, Source "Attendance", Corrected day, Payroll month, What changed (for example "Check-out 17:00 → 18:00; overtime 0 → 60 min"), Reason, Maker, Checker, Status, Credits, signed Gross and Net change, To recover. A row opens that day's CORRECTION credits. |
| 5 | Admin B rejects another waiting correction, with a reason (`POST …/approvals/{approvalId}/reject`). | 200. The day keeps its facts and its pay. No CORRECTION credit. |
| 6 | Correct a day in a released month (for example a November 2026 day on Azure dev). | `paidInMonths` names the first month not released (today December 2026). On a Daily day the correction starts Released; a negative one shows "To recover". |
| 7 | Self-approval works only where Admin A is the only approver, so not on Azure dev while a second approver exists. There: send a correction under ₹5,000 with no new pay type. | Status `SELF_APPROVED`. Toast "Correction approved and posted (no other admin could approve it)." The list shows a "Self-approved" badge. |
| 8 | Send the same approve call again (a retry). | 200 with the same item. Nothing new is written. |
| 9 | Open the payslip for the month a negative Released correction is paid in. | A red "To recover" row, positive, with no minus sign. |

**Must be refused or warned**

| # | What to do | What should happen |
|---|---|---|
| 1 | Admin A approves their own correction. | 422 `BUSINESS_RULE_VIOLATION` "You made this request, so a different admin must decide it." The UI should already hide Approve and Reject when `requestedBy.id` is the logged-in admin. |
| 2 | Approve with a fingerprint that no longer matches (in Postman, change one character to another 0-9 or a-f). | 409 `CONFLICT` "The amounts changed since they were reviewed (the month was released, or another change reached this day). Review the correction again." Nothing is written. The UI loads a new preview. |
| 3 | Approve with no fingerprint; with a badly formed one (it must be 64 lowercase hex characters). | 400 "A correction is approved with the fingerprint of the preview you reviewed (fingerprint)."; a 400 validation error. |
| 4 | Approve a correction and send `approvedMinutes`, `approvedUnits` or `checkOutAt`. | 400 "A CORRECTION request is approved as it is: approvedMinutes, approvedUnits and checkOutAt don't apply." |
| 5 | Bulk approve a list that includes a correction. | 200. The correction is in `failures[]` with "A correction request is approved on its own, after reviewing its amounts: open it and approve it." The others go through. |
| 6 | Preview a day with no credit; send the day's current facts; mark a face-verified day absent. | 422 "5 Dec 2026 has no credit for this assignment, so there is nothing to correct: enter the day normally." / "These are the day's current facts, so there is nothing to correct." / "5 Dec 2026 has a face-verified punch, which proves the worker was there, so it can't be corrected to absent." |
| 7 | Reject with a blank reason; with 501 characters; list with `source=FOO`. | 400 `VALIDATION_ERROR` "Request validation failed" / 400 "The reason can be at most 500 characters." / 400 "Invalid value for parameter 'source'". |

**Watch out (frontend)**

- Keep only the latest preview answer, and send its fingerprint. The checker sends the fingerprint from their own fresh preview, never `correction.previewFingerprint` from the queue item.
- Any change in the form clears the preview: preview again before Send. On a 409, show the server's text, keep the form, and preview again.
- After Send, show the status in the answer (`PENDING` or `SELF_APPROVED`), not the preview's forecast.
- Overtime minutes are sent only in Manual overtime mode; in Auto mode leave them out, or the server answers 422. Units are only for Piece Rate. Keep face-verified times as they are.
- Never add up the amounts in the Corrections list. Never show To recover as money that moved. Show it positive and red, with no minus sign.
- The credits list row has no `toRecover` field. It is only in the credit detail, the Corrections list and the payslip.
- **Known limit:** the Corrections list has no worker filter. Use the credits screen with `workerId` and `creditTypes=CORRECTION`.
- With Fixed Month days, correcting a Salary day can change the month-end adjustment. That comes later as its own MONTH_END_ADJUSTMENT credit and is not in the preview.

### 4.13 Daily report and monthly register (S3a, S3b)

**What it is for**

- Daily report (`/admin/attendance/daily`): every attendance row for one date, with the status, times, overtime, units, open decisions and the payroll lock. Testers use it to check that an entry was saved, and later paid.
- Monthly register (`/admin/attendance/monthly`): a calendar of one assignment's or one worker's month, one cell per day. Use it to check that every working day has a row, that absences were recorded, and that paid days are locked.

Status: **Live**.

**Who can use it**

- See both: `attendance.view`.
- The row actions ("Enter manually", "Record units", "Correct this day"): `attendance.manual_entry`.

**How it should work**

For the daily report:

- `GET /api/v1/admin/attendance/reports/daily?attendanceDate=yyyy-MM-dd` (required). Optional: `vacancyApplicationId`, `vacancyId` or `companyId`, `status`, `page`, `size`, `sort`.
- The date defaults to today (IST). The Status filter has 5 statuses: Present, Paid leave, Absent (excused), Absent, Week-off. The old `approvalStatus` filter is gone.
- **Known limit:** the report has no default order, so always send a `sort`, using only `createdAt` or `checkInAt`. Another field, such as `workerName`, can give 500.
- Columns: Worker; Status; Entry (Punch, Manual or System, plus "Bulk"); In/Out (plus "Pre-filled"); Overtime; Units; Decisions (one "{subject}: {status}" badge each); Payroll lock "Credited"; Actions.
- On a credited row, hide "Enter manually" and "Record units", and offer "Correct this day". On a Punch row, disable "Enter manually".
- A "System" row is an absence the nightly close-out wrote: "Absent", or "Absent (excused)" when a leave covers the day.

For the monthly register:

- `GET /api/v1/admin/attendance/reports/monthly?vacancyApplicationId=…` or `?workerId=…`, plus `month=yyyy-MM`. Send exactly one of the two ids.
- The answer is a plain list, not a page: at most 31 rows, oldest first. Draw 7 columns. A day with no row shows "—", for example an unworked week-off.
- Show pending-decision dots and the lock icon for each day. The register has no money: to show pay per day, join it with the earning calendar (4.18).
- An unknown assignment gives 404. An unknown worker gives an empty list.

For both: show what the server sends. Never work out overtime, the lock or pay in the browser.

**Example**

- For a 09:00-18:00 shift, check-in is open from 07:00 to 18:00, and check-out stays open until 22:00. A worker checked in at 09:05 and never checked out. After the 22:05 run, their row shows In 09:05 and Out 18:00 "Pre-filled", with a pending forgotten check-out badge.
- Register: a Salary of ₹20,000 in a 31-day month with 4 week-offs. The register shows the worked days, and "—" on the 4 unworked week-offs. The month still pays ₹20,000.00, because Salary pays every employed day (salary ÷ days in the month). The nightly walk makes a SALARY_DAY credit for each week-off.

**Test it**

| # | What to do | What should happen |
|---|---|---|
| 1 | Record a manual entry for 4 Dec 2026. Open the daily report for 2026-12-04 with `sort=createdAt,desc`. | Entry "Manual", Status "Present", and a manual-entry badge (pending or self-approved). |
| 2 | Approve it in S1, wait 2-3 seconds, and refresh. | The "Credited" lock. "Enter manually" and "Record units" are hidden; "Correct this day" is offered. |
| 3 | After the 01:00 run, open a past working day on which an active worker had no punch. | A "System" row with "Absent" ("Absent (excused)" if a leave covers it). |
| 4 | Filter `status=WEEK_OFF` on a week-off day where a manual entry was rejected. | The row shows "Week-off". |
| 5 | Open the register for one assignment and the current month. | One cell per day: the status where there is a row, "—" where not, and the lock on paid days. |
| 6 | Look at a day with a pending manual entry in the register. | A pending-decision dot, and no lock. |
| 7 | Open a register month with no attendance. | 200, empty list. "No attendance in this month." |

**Must be refused or warned**

| # | What to do | What should happen |
|---|---|---|
| 1 | Daily report without `attendanceDate`. | 400 "Missing parameter 'attendanceDate'" |
| 2 | Daily report with `status=APPROVED` (an old value). | 400 "Invalid value for parameter 'status'" |
| 3 | Daily report with `sort=workerName`. | It can give 500 `INTERNAL_ERROR`: a known gap. Show it with the `traceId`. |
| 4 | Daily report for a date with no rows. | 200 with an empty page. "No attendance recorded for this date." |
| 5 | Register with both ids, or neither. | 400 "Exactly one of vacancyApplicationId or workerId must be given." |
| 6 | Register without `month`. | 400 "Missing parameter 'month'" |
| 7 | Register with an unknown `vacancyApplicationId`; with an unknown `workerId`. | 404 `RESOURCE_NOT_FOUND`; 200 with an empty list. |

**Watch out (frontend)**

- Check fix P0-3: both old pages read the removed fields `approvalStatus` and `unitsApprovalStatus`, and the old approval filter silently returned every row.
- Check fix P0-4: WEEK_OFF needs the label "Week-off". The old page showed the raw code.
- `usePagedList` defaults to 10 rows. The server default is 100, and the maximum 500.
- The approvals summary has no date filter. For one date's counts, call the queue with `from` = `to` = that date and `size=1`, and read `totalElements`.
- **Known limit:** the report row has no `vacancyType`.

### 4.14 Payroll credits (S5), with trial pay and anomalies

**What it is for**

- Credits (`/admin/payroll/credits`): every pay entry payroll made from attendance, with its amounts and money state. A detail view explains each amount. It is read-only: nobody edits a credit.
- Trial pay: in an unpaid trial, credits are made but Held. They are released if the worker passes, and forfeited if the assignment ends first.
- Anomalies (`/admin/payroll/anomalies`): warnings payroll raises, such as a missing UAN or a month's net below zero. They never block pay.

Status: **Live**.

**Who can use it**

- Credits: `payroll.view_credits`, read-only. Names aren't in the row: resolve the ids once per page with `GET /api/v1/admin/workers/{id}` (`workers.view`) and `GET /api/v1/admin/companies/{id}` (`company.view`).
- Trial pay: nobody acts on it. The walk (01:00, or Retry now) releases or forfeits it.
- Anomalies: see and resolve with `payroll.manage_anomalies`.

**How it should work**

For credits:

- `GET /api/v1/admin/payroll/credits` and `GET /api/v1/admin/payroll/credits/{id}`. The detail shows the versions used, the earnings lines, the statutory lines, the deductions, the correction chain, the month-end adjustment block and a read-only engine snapshot.
- Filters: `companyId`, `workerId`, `vacancyApplicationId`, `creditTypes`, `statuses`, `trial`, `creditDateFrom` and `creditDateTo` (each works on its own), and `payrollMonth=yyyy-MM`. Default sort `creditDate,desc`. Sort fields: `createdAt`, `creditDate`, `creditType`, `netAmount`, `payrollMonth`, `status`.
- A worked day is paid the moment it becomes final: at check-out when nothing holds it; otherwise when its last holding request is approved; on Piece Rate, once its units are decided. Salary week-offs, failed days and absences are handled only by the walk (01:00, or Retry now).
- One day can make up to 3 credits: the day (DAY, or SALARY_DAY on Salary), OVERTIME and WEEK_OFF_WORK. A ₹0 extra-pay credit isn't saved. Each credit is worked out once and never recomputed; a fix is a new CORRECTION credit.
- Money state: Daily, Hourly and Piece Rate are `RELEASED` "At once". Salary is `PENDING` until "Release last month", the nightly job on billing day, or the worker's exit (all its credits, overtime and week-off work too). An unpaid trial's credits are `HELD`, then `RELEASED` or `FORFEITED`.
- Salary week-offs: every employed day, week-offs included, is worth salary ÷ days in the month. An unworked week-off becomes a SALARY_DAY credit that only the walk makes, usually the morning after, never before the worker's first attendance. On Daily, Hourly and Piece Rate an unworked week-off pays nothing; working on one pays the day plus a WEEK_OFF_WORK credit (unless that request is pending or rejected: then only the hours).
- Late approvals: `creditDate` is always the work date. `payrollMonth` is the work month, unless that month is fully closed; then it is the first later month that isn't. Show "Paid later" when the two differ. An approval made between the 1st and billing day still counts in last month.
- Deductions come only from the day credit, never from overtime. Net = gross − worker statutory − fund total − deductions. Company statutory is paid by the company, not taken from the worker.
- Show money with 2 decimals (it is stored with 6), with the exact value in a tooltip. A missing value is "—". A negative value uses the minus sign U+2212, in red. Don't add `minWageTopUp` again: it is already inside the lines.
- Reports count only `PENDING` and `RELEASED`. `HELD` and `FORFEITED` are left out.

For trial pay:

- `trial: true` is only a label: the day falls inside the trial window. Whether the money is payable is the status, which stays Held while an unpaid trial isn't passed.
- Salary sets the trial in days; the other types in hours. It locks at publish. Publish refuses a trial no worker could pass.
- The trial clock counts paid time inside the shift, on final days only. A day still waiting counts nothing yet. Overtime never counts. A paid-leave day counts one shift's paid minutes.
- Passing needs strictly more than the trial: for a 4-hour trial, 4h00m is not passed; 4h01m is.
- When passed, the held credits are released into a month still open, then follow the normal rule (Daily at once, Salary with its month).
- When the assignment finishes first, the held credits become Forfeited. The worker never gets that money; the rows stay for audit.
- Held credits don't count toward the monthly PF ceiling (Employee PF, ₹1,800 a month) until released. A correction of a held credit is held too. A one-time deduction taken by a forfeited credit stays used up.

For anomalies:

- Payroll raises them by itself: when it makes a credit, posts a correction, releases a trial, or posts arrears or a month-end adjustment. The nightly job re-checks month net. The page only lists and resolves.
- An anomaly never blocks, delays or rolls back a credit, and never blocks a month close.
- `GET /api/v1/admin/payroll/anomalies` filters by `companyId`, `workerId`, `anomalyType` (one value, not a list) and `resolved`. Default sort `detectedAt,desc`; sort fields `anomalyType`, `detectedAt`, `resolved`. Resolve with `POST /api/v1/admin/payroll/anomalies/{id}/resolve` and `{resolutionNote}` (up to 500).
- 10 types: MISSING_UAN, MISSING_ESIC, MISSING_DOB, NEGATIVE_NET, DEDUCTION_CAPPED, CORRECTION_LIMITED, DEDUCTION_OVER_WALL, MONTH_NET_NEGATIVE, RELEASE_SHORTFALL, ARREARS_NOT_AUTOMATIC.
- MISSING_UAN, MISSING_ESIC and MISSING_DOB are about the worker and have no credit link. Each is raised once while unresolved; UAN and ESIC only when the credit has EPF or ESIC lines. Resolve them after fixing the worker's profile; the next credit raises them again if the gap remains.
- MONTH_NET_NEGATIVE: a worker's Pending plus Released net for one payroll month, across all companies, is below zero. At most one is open per worker and month. It has `periodMonth`. It has no Resolve button: it resolves by itself, with the note "Resolved automatically: the month's net is back at ₹0.00." (the amount varies)
- Show details as sent, with the labels in UI guide §4.3 (for example MISSING_DOB "Missing date of birth"). There is no `periodMonth` filter.

**Example**

- A Daily ₹1,000 day with a ₹50 Food deduction (work date 2026-10-05): gross 1000.000000, worker statutory 63.750000, company statutory 105.300000, fund 0, deductions 50.000000, net 886.250000, RELEASED "At once". On screen: ₹1,000.00 / ₹63.75 / ₹105.30 / ₹50.00 / ₹886.25. The same day's OVERTIME credit: 60 minutes, gross ₹125.00, net ₹125.00.
- A Daily ₹1,000 worker who works a Sunday week-off gets the ₹1,000 day plus Week-off Work Pay of ₹933.35.
- Trial: a 2-day Salary trial needs a vacancy with at least 3 working days. A 5-hour trial needs more than 5 paid hours.
- Anomaly details: "The worker's net pay for December 2026 is ₹1,061.25 below zero after this credit. It resolves by itself once the month's net is back at zero or more." and "No UAN number on file for this worker."

**Test it**

| # | What to do | What should happen |
|---|---|---|
| 1 | Wait 2-3 seconds after a Daily day becomes final, then list `?vacancyApplicationId=…&creditDateFrom=2026-12-04`. | One DAY credit, RELEASED, "At once", `creditDate` = the work date. |
| 2 | Approve that day's overtime in S1, then list again. | A second credit, OVERTIME, for the approved minutes. The DAY credit is unchanged. |
| 3 | Filter `statuses=PENDING` on a Salary assignment, before and after "Release last month" (or billing day). | Before: SALARY_DAY credits (unworked week-offs too, after the nightly run) are PENDING. After: RELEASED "With the month". |
| 4 | Open one credit's detail. | The versions used, earnings lines, statutory lines, deductions, and the snapshot (collapsed). `attendanceId` links to S2. |
| 5 | Approve a day of a fully closed month. | `creditDate` = the work date; `payrollMonth` = the next open month; a "Paid later" badge. |
| 6 | Use `payrollMonth=2026-12` alone, then `creditDateFrom` alone. | Each filter works on its own. |
| 7 | Trial: on an unpaid-trial vacancy, approve a first day shorter than the trial. | A DAY credit with the "Trial" flag and the status "Held (trial)". |
| 8 | Approve more days until the paid time inside the shift is more than the trial. Wait for 01:00, or press Retry now. | The held credits become Released (Daily: "At once"). Later days aren't held. |
| 9 | On another trial assignment, end it before the trial is passed. Press Retry now. | Its held credits become "Forfeited", and the assignment is settled. |
| 10 | Filter `trial=true`, then `trial=false`. | First only the credits inside a trial window, then only the others. |
| 11 | Anomalies: credit a day for a worker with no UAN, on a vacancy whose credit has EPF lines. Credit a second day. | One MISSING_UAN ("Missing UAN") with no credit link; the credit is made as normal. No second one while the first is open. |
| 12 | Fix the UAN, then resolve (`POST …/anomalies/{id}/resolve` with `{"resolutionNote": "UAN added"}`). | 200. Resolved, with the note and the admin who resolved it. |
| 13 | Filter `anomalyType=MONTH_NET_NEGATIVE`. | "Month net below zero", `periodMonth` (for example "October 2026"), details as sent, a link to the credit, and no Resolve button. |

**Must be refused or warned**

| # | What to do | What should happen |
|---|---|---|
| 1 | Credits with `statuses=OPEN`; with `creditTypes=TRIAL` (or FESTIVAL). | 400 `VALIDATION_ERROR` "Invalid value for parameter 'statuses'"; 400 "Invalid value for parameter 'creditTypes'" (use `trial=true` instead). |
| 2 | Credits with `sort=grossAmount,desc`; with `payrollMonth=2026-13`. | 400 "Cannot sort by 'grossAmount'. Allowed fields: createdAt, creditDate, creditType, netAmount, payrollMonth, status"; 400 "Invalid value for parameter 'payrollMonth'" |
| 3 | Open a credit id that doesn't exist. | 404 `RESOURCE_NOT_FOUND` "Payroll credit not found" |
| 4 | Open the credits page without `payroll.view_credits`. | 403 `ACCESS_DENIED` "You do not have permission to perform this action" |
| 5 | Publish a 1-day, 3-hour vacancy with a 4-hour unpaid trial. | 422 `BUSINESS_RULE_VIOLATION`, because the trial can never be passed, for example "The trial (4 hours) doesn't fit this vacancy: on 2026-12-01 it has 3 h of paid work (1 working day x 3 h), and a worker passes a trial only by working longer than it. Shorten the trial or extend the vacancy." |
| 6 | Resolve a MONTH_NET_NEGATIVE. | 422 "This anomaly resolves by itself once the worker's net for the month is back at zero or more, so it can't be resolved by hand." |
| 7 | Resolve the same anomaly twice; resolve an id that doesn't exist. | 422 "This anomaly is already resolved."; 404 `RESOURCE_NOT_FOUND` "Payroll anomaly not found" |
| 8 | Anomalies with `sort=workerId`; with `anomalyType=FOO`; a 501-character note. | 400 "Cannot sort by 'workerId'. Allowed fields: anomalyType, detectedAt, resolved"; 400 "Invalid value for parameter 'anomalyType'"; 400 `VALIDATION_ERROR`. |

**Watch out (frontend)**

- Check fix P0-9: the old page showed Gross as "N/A", because `grossEarning` was renamed `grossAmount`.
- Check fix P0-4: the old label map showed SALARY_DAY and MISSING_DOB blank (with a "Resolve undefined" dialog title), and the old filter sent TRIAL.
- Empty hint: "Worked days are credited automatically a moment after they become final. Salary week-offs are paid by the nightly run at 01:00."
- Never call the detail once per row to get names.
- "Released" moves no money by itself (since wallet v1 it is what the worker can withdraw). Show "To recover" only from the server's `toRecover`.
- Rounding to whole rupees (step 2c) isn't built, so values show 2 decimals of 6-decimal amounts.
- Don't offer "Correct this day" on a MONTH_END_ADJUSTMENT. Hide FESTIVAL_WORK in the type filter (not built).
- An anomaly is a warning, not an error. A trial release can raise a RELEASE_SHORTFALL anomaly.
- **Known limit:** the month-net check takes no lock, so it can be out of date until the next posting or the nightly run.

### 4.15 Retry now (S6), with the background jobs

**What it is for**

A button on the credits toolbar. It runs, right now, the same walk the nightly job runs at 01:00: it records past absences, pays Salary week-offs, retries any day whose credit failed, releases or forfeits trial pay, and settles finished assignments. It also shows what is stuck and why. Behind it, the server runs jobs by itself, so pay never depends on someone pressing a button. Status: **Live**.

**Who can use it**

- Retry now: `payroll.run_sweep`. Show the button only to holders of that code.
- Nobody starts the jobs: the server does, on IST. The billing-day approvals and the silent leave approval can't be run by hand.

**How it should work**

- `POST /api/v1/admin/payroll/credits/sweep`, with no body. Pressing it is optional: events and the nightly job already make the credits.
- Step 1, the close-out: for every active assignment, a System absence row for each past working day (not a week-off) with no punch, up to yesterday (or the day before, while yesterday's shift is still going on). It is "Absent (excused)" when a leave covers the day. The close-out can end an assignment: a day-1 no-show, or auto-exit after 3 unexcused absences in a row (seeded `AUTO_EXIT_ABSENCE_DAYS`).
- Step 2, the walk: for each unsettled assignment, from the day after its settled mark (a bookmark) up to yesterday. It never credits today; today's worked day is still credited by its event. Running it twice is safe: payroll makes only the credits a day doesn't have yet.
- A waiting day doesn't stop later days from being paid.
- The answer: 5 counts (`absencesRecorded`, `assignmentsVisited`, `daysProcessed`, `creditsCreated`, `assignmentsSettled`), `problemCount` with `problems[]`, and `waitingCount` with `waiting[]`. Each list shows at most 100.
- Waiting reasons and what to do: `ATTENDANCE_MISSING` (record the day); `APPROVAL_PENDING` (decide it in the approvals queue); `CHECKOUT_MISSING` (the worker checks out, or flag a forgotten check-out); `UNITS_PENDING` (record the units, or decide them); `FIRST_DAY_PENDING` (nothing: the next run after day 1 pays it).
- It gives 500 only when the whole run fails. If one assignment fails, it goes into `problems[]` and the rest go on.
- The nightly run shows its problems and waiting lists nowhere (each problem goes to the server log). Pressing Retry now is the way to see them.

For the background jobs (IST):

- Hourly at 5 past: every open day whose check-out has closed is flagged as a forgotten check-out (pre-filled at the shift end, no overtime, a FORGOTTEN_CHECKOUT request with no asker).
- Nightly at 01:00, six steps in this order, each running even when an earlier one fails: 1. silent leave approval; 2. billing-day approvals; 3. the walk; 4. Salary release; 5. month-net re-check; 6. late-notice arrears. The 02:00-06:00 ticks run again only a night that failed or that no copy of the server ran. A missed night is caught up.
- Billing day: the system approves every request still pending about a day of an earlier month, except corrections. A database rule forbids system-approving a correction.
- Salary release: on billing day, last month's Salary pay is released for every company nobody released, plus any older month still holding Pending pay. A leaver's Pending pay is released a few seconds after the assignment ends.
- The outbox: if crediting fails, it is retried after 15 min, 30 min, 1 h and 2 h, then every 4 h (8 tries in about 16 hours), then set aside as failed. The nightly walk still catches the day.
- When an assignment ends, its open day is flagged shortly after, in the background, pre-filled at the shift end or the moment it ended, whichever came first (an extension clash: always the shift end).
- The nightly job never fully closes a month. `JOBS_ENABLED` can switch the jobs off; then only events and Retry now make credits.

**Example**

- An answer: `absencesRecorded` 3, `assignmentsVisited` 42, `daysProcessed` 118, `creditsCreated` 9, `assignmentsSettled` 2, `waitingCount` 2, and `problemCount` 1 with "Payroll Settings are incomplete on 05-Oct-2026: set Normal working-day hours."
- Jobs: a 09:00-18:00 shift stops taking check-outs at 22:00, and the 22:05 run flags it. A Salary worker's June pay is Pending through June. If nobody presses "Release last month", the nightly job releases June at 01:00 on 5 July.

**Test it**

| # | What to do | What should happen |
|---|---|---|
| 1 | Press "Retry now" and confirm (`POST /api/v1/admin/payroll/credits/sweep`). | 200. A card with the 5 counts, "Problems ({problemCount})" and "Waiting ({waitingCount})". "Nothing new to credit." (recommended) when absences, credits, settled, problems and waiting are all 0. |
| 2 | Press it again right away. | `creditsCreated` 0, unless something changed in between. Nothing is ever paid twice. |
| 3 | Leave a manual entry pending in S1, then press Retry now. | Under Waiting: the date, `APPROVAL_PENDING` and "Decide it in the approvals queue." |
| 4 | Retry now never walks today, so use a night shift (for example 22:00-06:00). Leave a worker checked in with no check-out. The next morning, after 06:00 but before 10:00 (the shift end plus the seeded 4 hours), press Retry now. | Waiting shows `CHECKOUT_MISSING` with "The worker checks out, or flag a forgotten check-out." |
| 5 | Take a Salary assignment where the worker has attended and yesterday was a week-off. Press Retry now. | A Pending SALARY_DAY credit for the week-off appears in S5. |
| 6 | When Problems shows a message, fix what it names (for example "set Normal working-day hours"), then press again. | The problem is gone, and the day's credit appears. |
| 7 | Leave a check-in open past 22:00 on a 09:00-18:00 shift. | After the 22:05 run: check-out 18:00 "Pre-filled", no overtime, a pending forgotten check-out. "Asked by" shows "System" (a recommended label). |
| 8 | The next morning after 01:00, open S3a for yesterday, and S5 for a Salary assignment that had a week-off yesterday. | System absence rows for active workers who didn't come. A Pending SALARY_DAY for the week-off. |
| 9 | On the morning of billing day (5 Jan 2027), open S1 with Status System-approved, and S5 for December Salary credits. | December requests are System-approved. December Salary credits are RELEASED "With the month" if nobody released them. |
| 10 | End an assignment that has an open day (no check-out). | Shortly after (in the background), the open day is flagged as a forgotten check-out. |

**Must be refused or warned**

| # | What to do | What should happen |
|---|---|---|
| 1 | Call it without `payroll.run_sweep`. | 403 `ACCESS_DENIED` "You do not have permission to perform this action". Hide the button for that admin. |
| 2 | Expect Retry now to pay today's Salary week-off. | 200, but no credit for today: the walk stops at yesterday. |
| 3 | Expect it to pay a day whose manual entry is still pending. | 200. The day stays under Waiting (`APPROVAL_PENDING`) until it is decided. Later final days are still paid. |
| 4 | One assignment fails with an unexpected error. | 200, with the problem "Unexpected error; see the server logs." The rest of the run goes on. |
| 5 | The whole run fails. | 500 `INTERNAL_ERROR`. Show it with the `traceId`. |
| 6 | The worker face-checks-out after the 22:00 closing time. | 422 `CHECK_OUT_CLOSED` "Check-out for the shift of 1 Dec 2026 closed at 22:00 on 1 Dec 2026. The day is flagged as a forgotten check-out with the check-out at the shift end (18:00 on 1 Dec 2026); an approver may move it earlier." The flag is saved. |
| 7 | Wait for billing day to approve a pending correction. | It never does. Corrections stay Pending for an admin. |

**Watch out (frontend)**

- Check fix P1-10: rename "Run Sweep Now" to "Retry now", and replace the old confirmation text. "There's no scheduler yet" is false now.
- Check fix P0-10: the old page showed the result as "[object Object]".
- Don't run it on page load or on a timer. The counts are numbers of rows, never money.
- On Azure dev, the first run ended stale assignments, so expect many "ended" and "settled".
- The month-end safety-check text should never appear. If it does, pass it to the backend team.
- **Known limit:** a Piece Rate day whose units are never recorded keeps waiting (`UNITS_PENDING`).
- **Known limit:** no e-mail reminders for overdue requests, only the flag. A shift still going at 01:00 is walked the next night.

### 4.16 Month close (S7), with Salary release and the month-end adjustment

**What it is for**

- Month close: when a month ends, the admin releases it for each company, so the company's waiting Salary pay becomes officially Released. From billing day, the admin can close the month fully, which is final. The screen also stores the challan details (`trrn`, challan number, filed date).
- Salary release: how Salary pay moves from Pending to Released.
- Month-end adjustment (step 2b): an extra Salary line that appears only when Month days is Fixed.

Status: **Live**. Month days is seeded Calendar on Azure dev, and while it is Calendar no adjustment is posted.

**Who can use it**

- Month close (overview, company card, Release, Release all, Close fully, challan details): `payroll.close_month`. The nightly job can also release a month ("System"), but it never closes a month fully.
- Credits: `payroll.view_credits`. Nobody can change a credit's status by hand.
- Month days: read with `payroll.setup_view`; preview, schedule and cancel are Super Admin only. The adjustment credit shows in S5 and in the reports (`payroll.view_reports`). Nobody can edit or correct an adjustment.

**How it should work**

For month close:

- Three states: Open (`OPEN`, also a month with no record yet); Released (earnings closed) (`EARNINGS_CLOSED`); Fully closed (`FULLY_CLOSED`), which is final, with no reopen.
- "Release last month" works only after the month has ended in IST, so from 00:00 IST on the 1st. The month becomes `EARNINGS_CLOSED`. Every Pending credit paid in that month becomes Released, with release kind "With the month" (`MONTH_RELEASE`). A repeat answers 200 with `changed=false`.
- Release touches only Pending credits. Held and Forfeited credits stay as they are. Daily, Hourly and Piece Rate pay is already Released.
- "Release all" releases the month for every company that hasn't, each company on its own, so one failure doesn't stop the others. It includes deleted companies.
- If nobody releases a month, the nightly job releases it at 01:00 IST on billing day, as "System". Billing day is the setting `BILLING_DAY`: seeded 5, allowed 2 to 7.
- "Close fully" works only when the state is `EARNINGS_CLOSED` and today is the month's billing day or later. It moves no credit. A repeat answers 200 with `changed=false`.
- After a release, a late day of that month starts Released. After a full close, a late day goes to the next month that isn't fully closed (Salary pay is Pending there). A correction goes to the first later month that isn't released.
- The overview lists the companies with Pending or Released pay that month, most Pending first. It can't be sorted.
- Pending and Released are net amounts. Each worker's month total is rounded up to the paisa, then the totals are added.
- Challan details: saving replaces all three fields (`trrn`, `challanNumber`, `challanFiledAt`), with no history. At least one field is needed; `trrn` and `challanNumber` take at most 50 characters. The month must already have a record (the company card has an id). The month's state isn't checked.
- Closing a month checks no anomalies. "Released" moves no money by itself: since wallet v1 it is what the worker can withdraw (`docs/wallet-api.md`). No e-mail is sent.

For Salary release:

- Salary pay starts `PENDING`, overtime and week-off work too. It becomes `RELEASED` with release kind `MONTH_RELEASE` ("With the month") when its month is released. In a month already released, it starts Released.
- When a Salary worker leaves, that assignment's Pending pay is released with release kind `EXIT` ("At exit"): a few seconds after the assignment ends (the nightly walk catches any it missed), or in the next nightly walk when the vacancy's end date passes.
- **Known limit:** a suspended company doesn't count as an exit yet.
- Pending and Released both count on the payslip, the salary sheet and the ECR/ESIC report. Held and Forfeited don't.

For the month-end adjustment:

- `MONTH_DAYS` is `{mode: CALENDAR}` (seeded, the default) or `{mode: FIXED, days: N}` with N from 20 to 31. It can change only from the 1st of a future month, with a reason.
- Calendar posts nothing. **Waiting for a decision:** keep Calendar in production until the CA answers. The server does not refuse Fixed; try Fixed on dev only.
- Formula: U × S × (1 ÷ D − 1 ÷ M), never below a month total of ₹0. U = unpaid absences, S = salary, D = days in the month, M = N. It is negative when N is less than the days in the month, and positive when N is more (for example Fixed 30 in February).
- One line per Salary assignment and month. It has no attendance row, is dated on the month's last employed day, and never counts as a day.
- For now it carries no PF, ESIC, Bonus or EL and takes no deductions, so net = gross (temporary, until CA item 38). It never takes back more than the month's Salary day credits paid ("floor applied").
- It is never changed. If the month's figure moves later, payroll posts another adjustment for the difference, numbered 2, 3 and so on.
- The walk (or Retry now) makes it when it reaches the month's last employed day, so the 01:00 walk on the 1st posts last month's. For a leaver, the month's last employed day is the leaving day.
- It is paid in its own month if that month isn't released; otherwise in the first later month that isn't. It starts Pending (Released at exit for a leaver; Held with the month's undecided unpaid-trial days).
- It is never in the ECR/ESIC report and never raises NEGATIVE_NET. A Fixed month where every working day was an unpaid absence can raise MONTH_NET_NEGATIVE.
- There is no new endpoint, permission or button for it.

**Example**

- Billing day 5. An admin can release December 2026 from 00:00 IST on 1 Jan 2027. At 01:00 on 5 Jan 2027 the nightly job releases December, as "System", for every company nobody released. Close fully for December works from 5 Jan 2027.
- Release all result (recommended wording): "1 company released. 9 Pending credits are now Released. 2 companies had already released it."
- Salary: a worker on ₹1,000 a day works June with 2 unpaid absences and earns ₹28,000, Pending through June. On 2 July an admin presses Release, so every June credit becomes RELEASED "With the month". A June day approved on 3 July starts Released.
- Fixed 26: salary ₹20,000, a 31-day month, 2 unpaid absences. The 29 paid days pay 18,709.677410. The adjustment is 2 × 20,000 × (1 ÷ 31 − 1 ÷ 26) = −248.138958, so the month comes to ₹18,461.54 (Calendar stays at ₹18,709.68). The credit and, since step 2c, the payslip both show −₹248.14 (the payslip showed −₹248.13 before step 2c).

**Test it**

| # | What to do | What should happen |
|---|---|---|
| 1 | Open Month close for November 2026 (`GET /api/v1/admin/payroll/month-close?yearMonth=2026-11`). | Company rows, most Pending first: Company, State, Pending (`pendingNet`, `pendingCredits`), Released (`releasedNet`), released by and at. On Azure dev November is "Released (earnings closed)", by "System" unless an admin released it first. |
| 2 | Open one company card (`GET …/month-close/{companyId}/2026-11`). | `state`, `pendingNet`, `releasedNet`, `earningsClosedBy` (`{name, userType}`; "System" with `userType` SYSTEM for the nightly job), `earningsClosedAt`, the challan fields. A month never closed answers 200 with state OPEN and no id (not a 404). |
| 3 | Agree first (final). Close fully November for one test company (`POST …/{companyId}/2026-11/close-fully`), confirming "Fully closing is final: no reopen exists." | 200, `FULLY_CLOSED`, `fullyClosedBy` set, `changed` true. Toast "Fully closed." No credit changes. Again: 200, `changed` false. |
| 4 | Save challan details on a month whose card has an id (`POST …/{companyId}/2026-11/challan-details` with `{trrn, challanNumber, challanFiledAt}`). | 200, and the card shows the three values. Saving again replaces all three. |
| 5 | From 1 Jan 2027: release December 2026 for one company (`POST …/{companyId}/2026-12/close-earnings`). | 200, `EARNINGS_CLOSED`, `creditsReleased` n. Toast "Released. {n} Pending credits are now Released." (or "Released. No Pending pay to release."). Again: 200, `changed` false, "Already released: nothing changed." |
| 6 | From 1 Jan 2027: Release all for December 2026 (`POST …/month-close/all-companies/2026-12/close-earnings`). | 200 with `{yearMonth, companiesReleased, companiesAlreadyReleased, creditsReleased, failures[{id, reason}]}`. A table of failures, each reason as sent. |
| 7 | If nobody released December, check on 5 Jan 2027 after 01:00. | December is `EARNINGS_CLOSED` for every company with credits, released by "System". |
| 8 | List a Salary worker's December credits (`statuses=PENDING&payrollMonth=2026-12`) and open one. | Amber "Pending" badges, with no `releaseKind` or `releasedAt`. The detail note begins "Pending: Salary pay waits for its month's release". |
| 9 | After December is released, approve a late December day for a Salary worker. | Its credit starts Released ("With the month"), not Pending. |
| 10 | On test data, end a Salary worker's assignment. Wait a few seconds, then reload their credits. | Their Pending credits are now Released, with release kind "At exit". |
| 11 | As Admin A, preview Month days Calendar → Fixed 26 from 01-Feb-2027 (`POST …/settings/preview` with `{"key": "MONTH_DAYS", "value": {"mode": "FIXED", "days": 26}, "effectiveFrom": "2027-02-01"}`). | 200. The text ends: "... Example (salary ₹20,000, 31-day month, 2 unpaid absences): ₹18,709.68 now → ₹18,461.54. Fixed adds a month-end adjustment line to each Salary worker's month. Until the CA confirms how statutory treats it, the line carries no PF, ESIC, Bonus or EL, so keep Calendar in production." The note is part of the text, not a warning. |
| 12 | Dev only, agree first: schedule Fixed 26 from 1 Jan 2027, with a reason. After January, wait for the 01:00 walk on 1 Feb 2027, or press Retry now. | Each Salary worker with unpaid absences in January gets a Pending MONTH_END_ADJUSTMENT credit, dated on January's last employed day. |
| 13 | Credits: filter `creditTypes=MONTH_END_ADJUSTMENT` and open one. | No `attendanceId`, a signed amount, net = gross. A "Month-end adjustment" block: `workMonth`, trigger (for example "Payroll walk at the month's end"), S, D, N, M, E, U and L, `paidSalary`, "Formula: U × S × (1 ÷ D − 1 ÷ M), never below a month total of ₹0", and target − postedBefore = difference. No "Correct this day". |
| 14 | Cancel a scheduled Fixed change before its date (`DELETE …/settings/{id}`). | 200. The change is kept with status CANCELLED, and its date is free again. |

**Must be refused or warned**

| # | What to do | What should happen |
|---|---|---|
| 1 | Today (27 Dec 2026), Release December 2026. | 422 `BUSINESS_RULE_VIOLATION` "December 2026 hasn't ended yet, so it can't be released or closed. It can be released from 1 Jan 2027." The UI should disable the button and show this reason. |
| 2 | Between 1 and 4 Jan 2027, Close fully December. | 422 "December 2026 can't be fully closed before its billing day, 5 Jan 2027: until then companies can still approve its attendance, and on billing day the system approves what is left." |
| 3 | After its billing day, Close fully a month that is still Open (for example, a company with no November record). | 422 "November 2026 can't be fully closed yet: it hasn't been released. Release it first ("Release last month"): that closes its earnings and releases its Salary pay." |
| 4 | Call the overview with a `sort` parameter. | 400 "The month overview has a fixed order (most Pending first) and can't be sorted." |
| 5 | Challan details with none of the three fields; a 51-character `trrn`; a month with no record, or a random `companyId`. | 400 `VALIDATION_ERROR` "At least one of trrn/challanNumber/challanFiledAt must be given." / 400 `VALIDATION_ERROR` / 404 "No month-close record yet for this company and month." (the challan call doesn't check the company on its own). |
| 6 | Open Month close without `payroll.close_month`. | 403 `ACCESS_DENIED`. |
| 7 | Schedule Fixed with days 19 or 32; from 15 Jan 2027; with today's date; with a wrong mode; with no reason. | 422 "N must be between 20 and 31." / "This setting can change only from the 1st of a month." / "Pick a future date." / "Pick Calendar (CALENDAR) or Fixed (FIXED)." / "Reason is required." |
| 8 | Look for a button that pays Released credits into the wallet. | None on the payroll screens: wallet v1 pays through its own withdrawal screens (`docs/wallet-ui-guide.md`). Don't build a placeholder here. |

**Watch out (frontend)**

- Don't work out the billing day in the browser. Show the server's 422 as sent.
- Release: only when the state is OPEN, the month has ended in IST, and the company isn't deleted. Release all: only when the month has ended. Close fully: only when `EARNINGS_CLOSED`. Challan Save: only when the card has an id. Rows with an unknown company have no Release button: use Release all.
- A 404 now means "Company not found", not Open. Remove the old "404 means Open" code and the old 500 workaround.
- Rename "Close earnings" to "Release last month". Read `creditsReleased` (`creditsAdvanced` is gone). The old credit statuses (OPEN, EARNINGS_CLOSED, PENDING_WALLET_CREDIT) and `payrollMonthCloseId` are gone.
- With Fixed Month days only: press Retry now before releasing a month by hand on the 1st or 2nd. Otherwise the adjustment lands in the next month.
- **Known limit:** closing fully on billing day before that night's 01:00 run pushes the requests approved that night into the next month.
- One overview call per page, never one call per company. Never add up totals in the browser.
- Don't call Released pay "paid". Say "officially credited": it is what the worker can withdraw (wallet v1), and only a paid withdrawal is "paid".
- Show −248.14 on the payslip and on the credit, each as sent (a month fully closed before step 2c keeps −248.13). One month can have several adjustment rows: never add them up; the latest detail's target is the month's figure.
- Don't build the mockup's Month days calculator card. There is no mockup for step 2b.

### 4.17 Late notices (S5c)

**What it is for**

Sometimes the government announces a statutory rate change late, for a date that has already passed. A Super Admin saves it as a late notice. Payroll then works out arrears by itself on every credit already made for those dates. This read-only screen (Payroll → Late notices) shows each late notice and what payroll posted for it. Status: **Live** (step 2a-3).

**Who can use it**

- See it: `payroll.view_credits`. Hide the tab without it.
- Create a late notice: only a Super Admin, by saving a statutory change with the late-notice option (`POST /api/v1/admin/payroll/statutory-categories/{id}/versions` with `lateNotice: true`).
- Nobody runs, retries or finishes arrears by hand; there is no button for it. The ARREARS_NOT_AUTOMATIC anomaly needs `payroll.manage_anomalies`.

**How it should work**

- Automatic arrears happen only when the notice changes rates and nothing else. Each affected credit gets one arrears correction: a CORRECTION credit with an ARREARS statutory line. Its base is 0, and its amount is the saved base × the rate difference. It has no earning lines, so gross is 0 and net is minus the worker's statutory change.
- It is paid in the first month that isn't released. Its money state starts like any correction: Daily, Hourly and Piece Rate Released at once; Salary Pending (Released if the worker already left); Held with an unpaid trial. A Released one that lowers pay is "to recover".
- It runs by itself right after the save, and again every night (step 6 of the nightly job).
- Status labels: Not started (`NOT_STARTED`), In progress (`PENDING`), Done (`DONE`), Settle by hand (`NOT_AUTOMATIC`).
- A rate notice stays In progress after the first run. A nightly run at least 10 minutes after the save checks once more for days credited during the save. Then the notice is Done.
- A notice that changes more than rates gets no arrears (for example a wage ceiling, an age rule, who is eligible, or a row added or removed). It shows Settle by hand, with `notAutomaticReason`.
- Some credits have a line payroll can't work out exactly: capped at a ceiling, moved at an age, or cut by an earlier correction. Such a credit gets no arrears on any row. Instead the ARREARS_NOT_AUTOMATIC anomaly opens, once per notice and credit. Staff settle it by hand, then resolve the anomaly.
- Two notices add up. Running it again posts nothing new, because days already posted are skipped. A day that fails stays In progress and is tried again the next night.
- Arrears take no deductions. In the Corrections list their source is LATE_NOTICE, with no maker or checker: show "Payroll (late notice)".
- **Not built yet:** automatic arrears for a late minimum wage (after the CA). Staff settle those by hand.

**Example**

- On 20 May, Employee ESIC goes from 0.75% to 1% from 1 April. Every April credit gets its own arrears correction. April's credits have ₹10,000 of base in all, so they get ₹25 in all, paid in May (the first month not released). Running it again posts nothing new.
- One credit: a Daily credit of 10 Apr 2026 with an ESIC base of ₹500 gets a correction paid in 2026-05: gross 0, worker statutory +1.25, net −1.25, `toRecover` true. Its line note: "Arrears: ₹500.00 × (1.00% − 0.75%), late government notice of 20-May-2026".
- List: the ESIC notice is DONE with `daysPosted` 42, `creditsPosted` 42, `workerStatutoryTotal` 105.000000. An EPF notice is NOT_AUTOMATIC with "Not only a rate change: the wage ceiling of Employee PF changed".

**Test it**

| # | What to do | What should happen |
|---|---|---|
| 1 | Open Payroll → Late notices (`GET /api/v1/admin/payroll/late-notices`, no parameters). | 200 with a plain list (not a page), newest first: Category, In force from/to, Reason, Saved by and at, Status, Rate changes ("Employee ESIC 0.75% → 1.00%"), Days posted, Credits posted, Worker and Company statutory (signed), Last run. When empty: "No late government notices yet." |
| 2 | Test data only, agree first: a Super Admin saves a rate-only statutory change with the late-notice option, for a past date that has credits. Reload Late notices. | The save warning reads like "Back-dated change (late government notice): credits already made from 01-Apr-2026 get arrears for the rate change (Employee ESIC 0.75% → 1.00%), one correction credit per credit, paid in the first month that isn't released. ...". The notice shows In progress, with a `lastSummary` like "42 day(s) posted (42 credit(s)), 0 line(s) not automatic, 0 failed. The next nightly run checks once more for days credited while the notice was being saved." |
| 3 | Check again the next morning, after the 01:00 run. | Done, and `completedAt` is set. `lastSummary` may say "0 day(s) posted ...": that is normal, because Days posted and Credits posted are the totals. |
| 4 | Click the notice row: it opens Corrections with `source=LATE_NOTICE`. | Source "Late notice", Maker and Checker "Payroll (late notice)", Gross change 0, a negative Net change when the worker's rate went up. A Released one shows To recover. The reason starts "Late government notice (ESIC from 01-Apr-2026): ...". |
| 5 | Open one arrears credit in the credit detail (S5). | "Late-notice arrears" and "Posted by payroll", gross 0, and a statutory line "Arrears" with base 0 and its note. |
| 6 | Test data only: save a notice that changes more than rates, for example the Employee PF wage ceiling. | Settle by hand, with `notAutomaticReason`. No arrears credits are posted. |

**Must be refused or warned**

| # | What to do | What should happen |
|---|---|---|
| 1 | Call the list without `payroll.view_credits`. | 403 `ACCESS_DENIED`, shown as "You do not have permission to perform this action". The UI hides the tab. |
| 2 | Look for a Run, Retry or Mark done button, or an API to run arrears by hand. | None exists. This is by design. |
| 3 | Correct a day where a statutory category started or stopped applying after the day was paid. | 422 "The statutory rules for 05-Dec-2026 changed after the day was paid in a way a correction can't follow (a category started or stopped applying), so it can't be corrected." |
| 4 | `GET /api/v1/admin/payroll/corrections?source=LATE` (a wrong value). | 400 "Invalid value for parameter 'source'". |
| 5 | Resolve the same ARREARS_NOT_AUTOMATIC anomaly twice. | The second call is a 422: resolving is one-way, as for any anomaly (4.14). |

**Watch out (frontend)**

- There is no mockup for S5c (open question 19). Build it from the UI guide's S5c.
- Show `daysPosted` and `creditsPosted` as the totals. `lastSummary` describes only the last run.
- `PENDING` right after the save is normal. The next nightly run finishes it.
- Show amounts exactly as sent, with their sign. Never work them out again.
- **Known limit:** `rateChanges` are worked out against the live version just before the notice as it is now, not against what each pass compared, so they can differ from the rates behind the posted amounts.
- On Azure dev, saving a late notice posts arrears that can't be undone, and e-mails the owners of the companies it touches. Use test data, and check the preview's impact first.
- Show statutory save warnings as the server sends them. The setup mockup v3.5 still shows an old warning.

### 4.18 Payslip and reports (P7, S8)

**What it is for**

- Payslip (P7): what one worker earns in one payroll month, across all companies. Earnings, deductions, statutory, net to wallet, how much is still Pending or already Released, any corrections, and anything to recover.
- Reports (S8), four read-only tabs: Pay slip, Earning calendar (day by day), Salary sheet (one company) and ECR/ESIC data (for PF and ESIC filing). The same credits in four shapes.

Status: **Live**.

**Who can use it**

- All four tabs: `payroll.view_reports`, read-only.
- Opening a credit from the earning calendar also needs `payroll.view_credits`.
- Challan details are saved on the Month close screen (`payroll.close_month`).

**How it should work**

- The pay slip, salary sheet and ECR/ESIC use the payroll month ("Payroll month (credits paid in it)"). The earning calendar uses the work month ("Work month (days worked)").
- APIs: `GET /api/v1/admin/payroll/reports/payslip?workerId&month`; `/earning-calendar?workerId&month`; `/salary-sheet?companyId&month`; `/ecr-esic-file?companyId&month`. `month` is yyyy-MM.
- The pay slip, salary sheet and ECR/ESIC count only Pending and Released credits. A month with no data is still a 200 (an empty list or zeros).
- Each figure is rounded up to the paisa on its own. Never add up, round again or cross-check totals in the browser.

For the payslip:

- One payslip covers all companies. It has no per-company block, no UAN, no vacancy type and no Pay Structure version (open question 9).
- Earnings are grouped by section. A fund line shows "(into the fund)"; other Benefits show "(paid with each credit)". "Gross earnings" is `totalGross`, which includes the Bonus and EL that go into funds.
- Then deductions (shown negative) and worker statutory, then "Total deductions", "Total worker statutory", "Into the Bonus and EL funds" (only when it isn't 0) and "Net to wallet" (`totalNet`).
- Under the net: "of which Pending" (`totalPendingNet`) and "of which Released" (`totalReleasedNet`). Together they may differ from the net by a paisa.
- A red "To recover" row, with no minus sign, appears only when `toRecover` isn't 0.00. It is already inside Released.
- "Paid by the company, for information" lists `companyStatutory` with `totalCompanyStatutory`, including Gratuity ("accrued for the worker, paid only on exit after eligibility"). It is never part of the worker's totals.
- The "Corrections" block appears only when `corrections[]` isn't empty, with the note "Already included in the totals above." Never add these rows again.
- Month-end adjustment rows (`lineKind` MONTH_END_ADJUSTMENT) come after the component rows, never in the Corrections block. Show them just above Gross earnings (recommendation).
- **Not built yet:** step 2c rounding lines and rupee rounding.

For the other reports:

- Earning calendar: one row per credit, in every status, with 6 decimals. Correction rows come after the day's own rows. An adjustment row comes last, on the month's last employed day. An unknown worker gives an empty list, not a 404.
- Salary sheet: one row per worker, sorted by `workerCode`. The columns come from all the entries in the rows. It shows `pendingNet` and `releasedNet`. `creditDaysCount` uses a temporary day rule. It has one "Month-end adjustment" entry. An unknown company gives 404.
- ECR/ESIC: one row per worker with EPF or ESIC lines, each with `fields[]` `{reportField, categoryCode, paidBy, wages, amount}`. Corrections count in the month they are paid. ARREARS lines add no wages. Month-end adjustments are never in it. It is filing data, not a file to upload: government file templates are **not built yet** (Phase 3).
- UAN and ESIC numbers arrive unmasked. On screen, hide all but the last 4 characters (recommended). Never log them and never put them in a URL. Show "missing" when a number is absent.

**Example**

- Ravi's payslip (one Daily day, one approved overtime hour, a ₹50 Food deduction): `totalGross` 1125.00, `totalWorkerStatutory` 63.75, `totalCompanyStatutory` 105.30, `totalDeductions` 50.00, `totalToFunds` 0.00, `totalNet` 1011.25, `totalPendingNet` 0.00, `totalReleasedNet` 1011.25, `toRecover` 0.00.
- Later, a released October day of the same worker was corrected to Absent. Their December slip then shows `toRecover` 1061.25, with two correction entries.
- A Salary worker on ₹20,000 who works all of a 30-day June: total pay 21,666.33 (20,000.00 salary + 833.00 Bonus + 833.33 EL); Employee PF −1,299.98 and Employee ESIC −81.25; into the Bonus and EL funds 1,666.33; net to wallet 18,618.77, all "of which Released" after the release. **Waiting for a decision:** the PF and ESIC base of 10,833.17 (the "50% rule" adds back 833.17) needs the CA's confirmation. Without the add-back, Employee PF would be ₹1,200.00.
- Salary sheet: one month-end adjustment entry of −226.63, which is −124.069479 + −102.564103, rounded once.

**Test it**

| # | What to do | What should happen |
|---|---|---|
| 1 | Reports → Pay slip: a Daily worker and a payroll month that has credits. | A header like "ATW pay slip · Payroll month December 2026". Earnings, deductions as negative amounts, worker statutory, the totals and "Net to wallet". For Daily pay, of which Pending is 0.00 and of which Released equals the net. |
| 2 | A Salary worker for December 2026 (not released yet on Azure dev). | Of which Pending is about the net, and of which Released about 0; a paisa of difference is fine. Bonus and EL lines show "(into the fund)", and "Into the Bonus and EL funds" appears. |
| 3 | A worker who has a correction paid in this month. | The Corrections block lists work date, type corrected, what changed, reason, gross, statutory and net changes, status and To recover, with "Already included in the totals above." The totals are not raised twice. |
| 4 | A worker whose Released pay was corrected down. | A red "To recover" row, positive, with no minus sign. |
| 5 | Check "Paid by the company, for information". | Employer EPF, EPS, EDLI, Admin Charges, Employer ESIC and Gratuity, with `totalCompanyStatutory`. None of it is in the worker's net. |
| 6 | A worker with no pay in that month; then expand "Credits in this payslip" on a worker with pay. | 200 with zeros, and "No pay in this payroll month." (recommended). Then `lineItems`: each credit with work date, `payrollMonth`, status, `vacancyType` and `releaseKind`, in 6 decimals. |
| 7 | Earning calendar: a worker and work month December 2026. | One row per credit (every status), in 6 decimals. A correction row comes after the day's own row. Clicking `creditId` opens the credit (needs `payroll.view_credits`). |
| 8 | Salary sheet: a company and a payroll month. | Rows sorted by `workerCode`, component columns from all the entries, then Net, Pending and Released. `creditDaysCount` as sent. |
| 9 | ECR/ESIC: a company and a payroll month. | One row per worker with EPF or ESIC lines. UAN and ESIC masked (all but the last 4, recommended), with a "missing" badge when absent. Wages and amounts as sent. |
| 10 | Each tab with a month that has no credits. | 200 and an empty state. The calendar says "No credits in this work month." |

**Must be refused or warned**

| # | What to do | What should happen |
|---|---|---|
| 1 | Payslip without `workerId`, or without `month`. | 400 "Missing parameter 'workerId'" / "Missing parameter 'month'" |
| 2 | Payslip with `month=2026-13`, or a `workerId` that isn't a UUID; any tab with `month=2026/12`. | 400 "Invalid value for parameter 'month'" / "Invalid value for parameter 'workerId'" |
| 3 | Payslip with an unknown or soft-deleted worker. | 404 `RESOURCE_NOT_FOUND`. |
| 4 | Salary sheet without `companyId`; with an unknown `companyId`. | 400 "Missing parameter 'companyId'"; 404. |
| 5 | Earning calendar with an unknown `workerId`. | 200 with an empty list (not a 404). |
| 6 | Any tab without `payroll.view_reports`. | 403 `ACCESS_DENIED`. |
| 7 | Work out Gross − worker statutory − funds − deductions by hand and compare it with Net. | It may differ by a paisa. That is correct, not a bug. |

**Watch out (frontend)**

- Label each month picker: payroll month or work month.
- Hide "To recover" when it is 0.00. Show it without a minus sign.
- Never add Corrections rows or adjustment rows to the totals: the server's totals already include them.
- Key earnings and salary-sheet rows by `lineKind` + `workMonth` + `goesTo`: adjustment rows have no `payComponentId`. Treat a row with no `lineKind` as COMPONENT.
- Mask UAN and ESIC on screen. Never log them or put them in a URL.
- Never "fix" totals. Example: "of which Released" leaves out the Round off until Close fully, so it doesn't add up to the net yet; that is correct.
- ECR/ESIC is filing data, not a file to upload. Don't build government file templates (Phase 3).

## 5. The APIs

This section is mostly for the two developers. The PO can skip 5.2. Every endpoint here is **Live** on Azure dev, up to step 2e (revision 0000089, 27 Dec 2026).

An API is how the screens talk to the backend. An **endpoint** is one API call: a method plus a path. GET only reads. POST, PUT, PATCH and DELETE change something. For payroll words (such as credit, lock and version), see section 2, "Words we use".

### 5.1 Rules every API follows

**Where the backend runs**

| Where | Base URL |
|---|---|
| Azure dev (the shared test server) | `https://ca-atw-be-dev-si-01.mangocliff-a44a4caf.southindia.azurecontainerapps.io` |
| A developer's own PC | `http://localhost:8080` |

- Every path starts with `/api/v1`. Example: `/api/v1/admin/payroll/credits`.
- A browser may call Azure dev only from five websites (this allow-list is called CORS): `https://atw-admin-atw14.vercel.app`, `https://atw-admin-pearl.vercel.app`, `https://atw-admin-git-dev-test-atw14.vercel.app`, `https://admin-dev.anytimework.in` and `http://localhost:3000`. Any other site gets 403.
- `https://api-dev.anytimework.in` is a second name for the same Azure dev backend (checked on 27 Dec 2026: a DNS alias of the address above, and its health check answers `UP`). The pushed frontend uses this name by default.

**Logging in (the token).** A token is a long code the server gives after login. The frontend sends it with every call. It proves who is calling.

1. `POST /api/v1/admin/auth/login` with `{usernameOrEmail, password}`. The answer is `{otpRequired, challengeId}`.
2. A 6-digit code (the OTP, a one-time password) comes by e-mail. It lasts 10 minutes. Azure dev never shows it in an API answer.
3. `POST /api/v1/admin/auth/verify-otp` with `{challengeId, otp}`. The answer holds the tokens.

- Send `Authorization: Bearer <accessToken>` on every call.
- The access token lasts 15 minutes. On 401 `UNAUTHENTICATED`, call `POST /api/v1/admin/auth/refresh` once, then retry.
- Each refresh gives a new refresh token. A refresh token lasts 7 days. Using an old one again ends the whole session.
- 401 `SESSION_REVOKED` means: log out. 403 `MUST_CHANGE_PASSWORD` means: change the password first.
- The login endpoints allow 10 requests a minute from one IP address. Then they answer 429 `RATE_LIMITED`.

**Permissions (who may call what)**

- Each endpoint needs one permission code, for example `payroll.view_credits`. The server checks it.
- A Super Admin passes every check. 29 of the 104 payroll endpoints are **Super Admin only**: no permission code unlocks them. (With 2 Uniform endpoints, the backend has 31.)
- `GET /api/v1/admin/account/my-permissions` answers the admin's codes, or `["*"]` for a Super Admin. Treat `*` as "everything", not as a code.
- Show Super-Admin-only buttons from the admin's `superAdmin` flag.
- The payroll codes are not given to any role automatically. Give them on the Roles screen before testing with a normal admin.
- There is no company-level limit. An admin with a code sees every company's data.

**The answer shape (the "envelope").** Every answer comes wrapped in the same outer shape.

- Success: `{"success": true, "data": ...}`
- Failure: `{"success": false, "error": {code, message, fieldErrors, timestamp, traceId}}`
- Null fields are left out.
- `fieldErrors` is a list of problems. Each has a `field` (a path such as `rows[2].ratePercent`, or null for a general problem) and a `message`.
- Show field problems under their inputs. Show problems with no field in a red box above the buttons.
- Bulk actions answer `{successCount, failures}`. Partial success is normal.

**What the error numbers mean.** Each answer has a status number. 200 means OK. A 4xx number means the request has a problem. A 5xx number means the server has a problem.

| Status | What it means | Example |
|---|---|---|
| 400 | The request is wrong. `VALIDATION_ERROR`: a field, id, date, list value or sort is bad, or a required parameter is missing. `MALFORMED_REQUEST`: the body is missing or is not valid JSON. | `GET /api/v1/admin/payroll/credits?statuses=OPEN` gives `VALIDATION_ERROR`. `OPEN` is an old value. |
| 401 | Not logged in. `UNAUTHENTICATED`: no token, or an expired one. `SESSION_REVOKED`: the session has ended. | A call 16 minutes after login gives `UNAUTHENTICATED`. Refresh once, then retry. |
| 403 | Not allowed. `ACCESS_DENIED`: the permission code is missing, or a Super Admin is needed. | A normal admin saves a Payroll Settings change (`POST /api/v1/admin/payroll/settings`). |
| 404 | Not found. `RESOURCE_NOT_FOUND`: nothing exists with that id. `NOT_FOUND`: no such URL, for example a removed endpoint. | A credit id that doesn't exist: "Payroll credit not found". |
| 409 | `CONFLICT`: someone changed it first, or it would be a duplicate. Reload and try again. | Two Super Admins edit one Pay Structure draft. The second save sends an old `expectedRevision`. |
| 422 | `BUSINESS_RULE_VIOLATION`: the input is valid, but it breaks a business rule. Show the server's message exactly. | "Close fully" before the month's billing day (the 5th of the next month on Azure dev). |

- More 409 cases: a correction whose amounts changed since its preview; pay terms that changed while a move was saving; a new minimum wage on a date that already has an ACTIVE rate for the same state and skill category.
- Special 422 codes: `DAY_CREDITED` (the day is already paid, so use a correction); `CHECK_IN_CLOSED` (nothing was saved); `CHECK_OUT_CLOSED` (the day was flagged as a forgotten check-out).
- Pay Structures and Statutory problems come back in `fieldErrors`.
- Other codes: 405 `METHOD_NOT_ALLOWED` (wrong method); 415 `UNSUPPORTED_MEDIA_TYPE` (wrong Content-Type); 429 `RATE_LIMITED` (the sign-in endpoints: login, verify-otp, resend-otp, forgot-password, reset-password and accept-invite); 500 `PAYROLL_RATE_NOT_CONFIGURED` (a payroll value is missing on ATW's side); 500 `INTERNAL_ERROR` (a bug: report it with the `traceId`).

**Saving safely: revisions and fingerprints**

- Pay Structure draft writes send `expectedRevision`, the draft's current revision number. A DELETE sends it as `?expectedRevision=`. If someone else saved first, the answer is 409: reload and try again.
- Corrections work the same way, with a fingerprint (a code the preview gives). Submit and Approve send the fingerprint of the latest preview. A 409 means the amounts changed: preview again.
- Bulk approve never approves a CORRECTION: each one comes back in `failures`.

**Lists and paging.** Long lists come back one page at a time.

- `page` starts at 0. `size` is 100 by default and 500 at most. `sort` looks like `sort=creditDate,desc`.
- Default sorts: credits `creditDate,desc`; anomalies `detectedAt,desc`; minimum wage `effectiveFrom,desc`. Deductions have no default sort.
- The month-close overview has a fixed order. A `sort` parameter gives 400.
- Late notices are not paged.
- A few lists check no sort fields. Sort them only by `createdAt` (the daily report also by `checkInAt`). See section 8, follow-up 6.

**Dates and times (IST)**

- All business dates use India time (IST). "From tomorrow" means tomorrow in IST. This covers settings changes, minimum wage dates and pay terms moves.
- Show every time in IST. Months look like `2026-10` (yyyy-MM).
- Two months matter. The **work month** is when the work happened; the earning calendar uses it. The **payroll month** is when the work is paid; the payslip uses it.
- Example: worker Ravi worked on 30 Nov 2026. The day was approved only after November was fully closed. Work month: `2026-11`. Payroll month: `2026-12`, the next open month. Screens show "Paid later".

**Money**

- Show ₹ with Indian grouping and 2 decimals, for example ₹1,23,456.00. Hourly quotes and "Try it" use 3 decimals. A missing value shows "—".
- Never calculate or re-round money in the browser. Show the server's numbers.
- Credit lines keep 6 decimals. Report month totals are first rounded to 3 decimals, then rounded UP to 2, each field on its own.
- So a total can differ by a paisa or two. That is expected: don't "fix" it.
- Example: a ₹15,000 Salary over 31 days adds up to 15000.000008. It shows as 15000.00.
- Deduction amounts have 2 decimals. A payroll setting's number has 4 decimals: 8.3300 means 8.33%.

**Screen rules.** Show the server's labels and messages exactly. Live checks (cost preview, validate) wait until typing stops, and ignore late answers. After a save, reload what changed. Show nothing from the "Coming later" list (section 7.4).

### 5.2 Every payroll API, by screen

There are **104 payroll endpoints**. 62 are for setup and vacancy pay (group 1). 42 are for daily operations (group 2). At the end are 5 leave endpoints. They are not in the 104, but the frontend calls them.

How to read the tables:

- Screen codes (P1, S1 and so on) are the ones in `docs/payroll-ui-guide.md`.
- "Who can call" shows the permission code. A Super Admin can call every endpoint. "Super Admin only" means no permission code unlocks it.
- Parts like `{id}` are filled in with real ids. `?x=` shows a query parameter.

**Group 1. Payroll Setup and vacancy pay (62 endpoints)**

**P1. Pay Structures: 17 endpoints, 12 Super Admin only.** A Pay Structure is the list of pay parts for one vacancy type. Every draft write sends `expectedRevision`. An old one gives 409.

| Method | Path | Who can call | What it does |
|---|---|---|---|
| GET | `/api/v1/admin/payroll/pay-structures` | `payroll.setup_view` | List the 4 pay structures, one per vacancy type. |
| GET | `/api/v1/admin/payroll/pay-structures/form-rules?vacancyType=` | `payroll.setup_view` | What the editor allows for one vacancy type. |
| GET | `/api/v1/admin/payroll/pay-structures/{id}/versions` | `payroll.setup_view` | Version history of one structure. |
| GET | `/api/v1/admin/payroll/pay-structures/{id}/versions/{versionId}` | `payroll.setup_view` | One version in full. Its components are in `sections[]`. |
| POST | `/api/v1/admin/payroll/pay-structures/versions/{versionId}/try` | `payroll.setup_view` | "Try it": work out one sample credit with this version. Saves nothing. |
| POST | `/api/v1/admin/payroll/pay-structures/{id}/draft` | Super Admin only | Start a draft (the next version, to edit). |
| POST | `/api/v1/admin/payroll/pay-structures/{id}/draft/copy-from/{sourceStructureId}` | Super Admin only | Copy another vacancy type's structure into the draft. |
| POST | `/api/v1/admin/payroll/pay-structures/{id}/draft/activation-check` | Super Admin only | Run the checks that must pass before Activate. |
| POST | `/api/v1/admin/payroll/pay-structures/{id}/draft/activate` | Super Admin only | Activate the draft. Running vacancies keep their version. Move them with Move on P6. |
| DELETE | `/api/v1/admin/payroll/pay-structures/{id}/draft?expectedRevision=` | Super Admin only | Throw the draft away. |
| POST | `/api/v1/admin/payroll/pay-structures/{id}/draft/components` | Super Admin only | Add a component (one pay line, for example an allowance). |
| PUT | `/api/v1/admin/payroll/pay-structures/{id}/draft/components/{componentId}` | Super Admin only | Save a component, with its statutory ticks. |
| POST | `/api/v1/admin/payroll/pay-structures/{id}/draft/components/validate` | Super Admin only | Check a component while typing. Problems come back as a list, never as a 422. |
| DELETE | `/api/v1/admin/payroll/pay-structures/{id}/draft/components/{componentId}?expectedRevision=` | Super Admin only | Delete a component. |
| PUT | `/api/v1/admin/payroll/pay-structures/{id}/draft/order` | Super Admin only | Change the order of the allowances. Basic Pay stays first and the balance line last. |
| PUT | `/api/v1/admin/payroll/pay-structures/{id}/draft/statutory-categories` | Super Admin only | Switch statutory categories (such as ESIC) on or off for this vacancy type, in the draft. |
| PATCH | `/api/v1/admin/payroll/pay-structures/{id}/draft/components/{componentId}/status` | Super Admin only | Make a component active or inactive. Basic Pay, the balance line, Statutory Bonus and EL can't be made inactive. |

**P2. Statutory categories: 6 endpoints, 4 Super Admin only.** Government items such as EPF and ESIC.

| Method | Path | Who can call | What it does |
|---|---|---|---|
| GET | `/api/v1/admin/payroll/statutory-categories?asOf=` | `payroll.setup_view` | List the categories with the rates in force on a date. |
| GET | `/api/v1/admin/payroll/statutory-categories/{id}/versions` | `payroll.setup_view` | Version history of one category. |
| POST | `/api/v1/admin/payroll/statutory-categories` | Super Admin only | Create a new category. It starts switched OFF everywhere. |
| POST | `/api/v1/admin/payroll/statutory-categories/{id}/versions/preview?sampleMonthlyBase=` | Super Admin only | Preview a change: sample figures (the sample base is 10000 by default) and the impact box. Saves nothing. |
| POST | `/api/v1/admin/payroll/statutory-categories/{id}/versions` | Super Admin only | Schedule a change from a future date. With `lateNotice`, a past date is allowed. If it only changes rates, arrears (the difference for days already paid) are worked out; other changes are settled by hand. E-mails the companies. |
| DELETE | `/api/v1/admin/payroll/statutory-categories/{id}/versions/{versionId}` | Super Admin only | Cancel a future version. E-mails the companies. |

**P3. Deduction types: 4 endpoints.**

| Method | Path | Who can call | What it does |
|---|---|---|---|
| GET | `/api/v1/admin/payroll/deduction-types?status=` | `payroll.deduction_type_manage`, `deduction.view` or `deduction.create` | List deduction types. The Deductions page picks from the ACTIVE ones. |
| POST | `/api/v1/admin/payroll/deduction-types` | `payroll.deduction_type_manage`. A type with `needsApproval` false also needs a Super Admin (else 403). | Create a type. |
| PUT | `/api/v1/admin/payroll/deduction-types/{id}` | `payroll.deduction_type_manage`. Turning approval off also needs a Super Admin. | Edit a type. |
| PATCH | `/api/v1/admin/payroll/deduction-types/{id}/status` | `payroll.deduction_type_manage` | Switch a type active or inactive. |

**P4. Payroll settings: 5 endpoints, 3 Super Admin only.** 27 platform-wide values.

| Method | Path | Who can call | What it does |
|---|---|---|---|
| GET | `/api/v1/admin/payroll/settings?asOf=` | `payroll.setup_view` | The 27 settings, each with the value in force (`current`). |
| GET | `/api/v1/admin/payroll/settings/{key}/history` | `payroll.setup_view` | History of one setting. |
| POST | `/api/v1/admin/payroll/settings/preview` | Super Admin only | Preview a change: the impact and `companiesNotified`. Saves nothing. |
| POST | `/api/v1/admin/payroll/settings` | Super Admin only | Schedule a change. A reason is required. The date must be tomorrow (IST) or later. Month days can change only from the 1st of a month. E-mails the affected companies. |
| DELETE | `/api/v1/admin/payroll/settings/{id}` | Super Admin only | Cancel a future change. |

**P5. Vacancy form: pay options, live cost, type rules, save and publish: 7 endpoints.** Type rules are also on S10.

| Method | Path | Who can call | What it does |
|---|---|---|---|
| GET | `/api/v1/admin/payroll/pay-options?vacancyType=` | `vacancy.view` | The Benefits and Extra Pay a vacancy of this type can choose, with their limits, `overtimeOffered` and `legalMinimum`. |
| POST | `/api/v1/admin/payroll/cost-preview` | `vacancy.view` | The live cost box while the form is filled in. Saves nothing. |
| GET | `/api/v1/admin/vacancies/type-rules` | `vacancy.view` | Rules per vacancy type. `payoutFrequency` is fixed: Salary MONTHLY, the others DAILY. |
| POST | `/api/v1/admin/vacancies` | `vacancy.create` | Create a vacancy with `payValues`, `overtimeAllowed` and the trial unit. |
| PUT | `/api/v1/admin/vacancies/{id}` | `vacancy.edit` | Edit a vacancy. Pay (`payValues`, trial) locks at publish. More fields lock once a worker joins. `payRate` and headcount can only go up. `endDate` can only move later. |
| POST | `/api/v1/admin/vacancies/{id}/publish` | `vacancy.publish` | Publish. A strict pay check refuses anything wrong or unclear. Then it locks the pay terms. |
| GET | `/api/v1/admin/vacancies/{id}/cost-preview` | `vacancy.view` | Cost of a saved vacancy: `quote` and `totalForHeadcount`. |

**P6. Vacancy view: pay terms, Move, Break a lock: 8 endpoints, 6 Super Admin only.** Added in step 2e.

| Method | Path | Who can call | What it does |
|---|---|---|---|
| GET | `/api/v1/admin/vacancies/{id}` | `vacancy.view` | One vacancy, with its `payValues`. |
| GET | `/api/v1/admin/payroll/vacancies/{vacancyId}/pay-terms` | `vacancy.view` | The locked pay terms periods. `changeKind` is PUBLISH, MOVE or LOCK_BREAK. `status` is ENDED, IN_FORCE or SCHEDULED. Also the breakable values and the `changeId`. 404 if the vacancy isn't published. |
| POST | `/api/v1/admin/payroll/vacancies/pay-terms/move/preview` | Super Admin only | Preview moving one vacancy (scope VACANCY) or one vacancy type (scope TYPE) to a newer version. At most 200 rows. Saves nothing. |
| POST | `/api/v1/admin/payroll/vacancies/pay-terms/move` | Super Admin only | Save the move. A reason is required. The date must be tomorrow (IST) or later. 409 if the pay terms changed while saving. E-mails the company owners. |
| POST | `/api/v1/admin/payroll/vacancies/{vacancyId}/pay-terms/break-lock/preview` | Super Admin only | Preview changing 1 to 20 locked values (breakable ones only). Saves nothing. |
| POST | `/api/v1/admin/payroll/vacancies/{vacancyId}/pay-terms/break-lock` | Super Admin only | Save the lock break. E-mails the company owners. |
| GET | `/api/v1/admin/payroll/vacancies/pay-terms/changes/{changeId}` | Super Admin only | One saved change. There is no list of changes. |
| POST | `/api/v1/admin/payroll/vacancies/pay-terms/changes/{changeId}/cancel` | Super Admin only | Cancel a change before its date, with a reason. E-mails the company owners. |

**P8. Minimum wage rates and change notices: 11 endpoints.** Step 2d added the preview, the date rules and the change notices (the e-mails sent to companies about a change).

| Method | Path | Who can call | What it does |
|---|---|---|---|
| GET | `/api/v1/admin/masterdata/minimum-wage-rates` | `minimum_wage.view` | Paged list, newest effective date first. |
| GET | `/api/v1/admin/masterdata/minimum-wage-rates/current` | `minimum_wage.view` | The rates in force now. |
| GET | `/api/v1/admin/masterdata/minimum-wage-rates/filter-options` | `minimum_wage.view` | The values for the list filters. |
| GET | `/api/v1/admin/masterdata/minimum-wage-rates/{id}` | `minimum_wage.view` | One rate. |
| GET | `/api/v1/admin/masterdata/minimum-wage-rates/effective` | `minimum_wage.view` | The rate in force for a state and skill category on a date. 404 when none is in force. |
| POST | `/api/v1/admin/masterdata/minimum-wage-rates` | `minimum_wage.create`. A late notice also needs a Super Admin. | Add a rate. The date must be tomorrow (IST) or later. Today or earlier only as a late notice, with a reason. The same rate as the one in force: 422. A future date that already has an ACTIVE rate for the same state and skill category: 409. E-mails the company owners. |
| POST | `/api/v1/admin/masterdata/minimum-wage-rates/preview` | `minimum_wage.create` | Same body and checks as create, plus the impact box. Saves nothing. |
| POST | `/api/v1/admin/masterdata/minimum-wage-rates/{id}/status` | `minimum_wage.toggle_status` | Switch a rate off (INACTIVE), but only before its start date. Switching a rate back on (ACTIVE) gives 422. A switch-off e-mails the company owners. |
| POST | `/api/v1/admin/masterdata/minimum-wage-rates/bulk-status` | `minimum_wage.toggle_status` | The same rule, for many rates at once. |
| GET | `/api/v1/admin/payroll/change-notices` | `payroll.setup_view` | List of notices. Filters: `sourceKind` and `noticeKind`. |
| GET | `/api/v1/admin/payroll/change-notices/{id}` | Both `payroll.setup_view` and `company.view` (it shows owner e-mails) | One notice with its recipients. Show "Queued", never "Delivered". |

**S9. Designation statutory switches and the gross pay cap: 4 endpoints, 3 Super Admin only.**

| Method | Path | Who can call | What it does |
|---|---|---|---|
| GET | `/api/v1/admin/payroll/designations/{designationId}/statutory?asOf=` | `payroll.setup_view` | Which statutory categories are On or Off for a designation on a date. |
| PUT | `/api/v1/admin/payroll/designations/{designationId}/statutory` | Super Admin only | Switch categories On or Off from a future date, with a reason. |
| DELETE | `/api/v1/admin/payroll/designations/{designationId}/statutory/{switchId}` | Super Admin only | Cancel a scheduled switch change. |
| PUT | `/api/v1/admin/masterdata/designations/{id}/gross-pay-cap` | Super Admin only | Set the daily gross pay cap (above 0), or send null to remove it. |

**Group 2. Daily operations (42 endpoints)**

**S1. Attendance approvals queue: 6 endpoints.**

| Method | Path | Who can call | What it does |
|---|---|---|---|
| GET | `/api/v1/admin/attendance/approvals` | `attendance.view` | The queue of decisions waiting. Filters: status, subject, companyId, vacancyId, vacancyApplicationId, from, to, overdue. |
| GET | `/api/v1/admin/attendance/approvals/summary` | `attendance.view` | Counts for the queue. No date filter. |
| POST | `/api/v1/admin/attendance/approvals/{approvalId}/approve` | `attendance.approve` | Approve one decision. A CORRECTION must send the fingerprint of the latest preview. |
| POST | `/api/v1/admin/attendance/approvals/{approvalId}/reject` | `attendance.approve` | Reject one, with a reason of 1 to 500 characters. |
| POST | `/api/v1/admin/attendance/approvals/bulk-approve` | `attendance.approve` | Approve up to 200 at once. It never approves a CORRECTION. |
| GET | `/api/v1/admin/attendance/approvals/{approvalId}/correction-preview` | `attendance.approve` | The checker's view of a correction's money effect, before deciding. |

**S2. Attendance day: history, the credited lock and corrections: 4 endpoints.** Corrections came in step 2a-2.

| Method | Path | Who can call | What it does |
|---|---|---|---|
| GET | `/api/v1/admin/attendance/{id}` | `attendance.view` | One attendance row, with face, GPS and device details. |
| GET | `/api/v1/admin/attendance/{attendanceId}/history` | `attendance.view` | The day's decisions, decision history and changes. |
| POST | `/api/v1/admin/attendance/assignments/{assignmentId}/days/{date}/corrections/preview` | `attendance.manual_entry` | Preview correcting a credited (already paid) day: the money effect and a fingerprint. Saves nothing. |
| POST | `/api/v1/admin/attendance/assignments/{assignmentId}/days/{date}/corrections` | `attendance.manual_entry` | Send the correction with the fingerprint. 409 if the amounts changed since the preview. It approves itself only when no other admin can approve, the gross change is at most ₹5,000.00 and no new credit types appear. |

**S3a, S3b and S4. Reports, manual entry, units, forgotten check-out and the admin face punch: 8 endpoints.**

| Method | Path | Who can call | What it does |
|---|---|---|---|
| GET | `/api/v1/admin/attendance/reports/daily` | `attendance.view` | All attendance for one date (`attendanceDate` is required). |
| GET | `/api/v1/admin/attendance/reports/monthly` | `attendance.view` | The month register (`month` is required) for one assignment (`vacancyApplicationId`) or one worker (`workerId`). Send exactly one of the two. |
| POST | `/api/v1/admin/attendance/manual-entry` | `attendance.manual_entry` | Enter one day by hand. Refused on a credited day (422 `DAY_CREDITED`). It won't replace a face-verified check-in. |
| POST | `/api/v1/admin/attendance/manual-entry/bulk` | `attendance.manual_entry` | Enter many days at once. At most 200; more gives 400. |
| POST | `/api/v1/admin/attendance/{attendanceId}/forgotten-checkout` | `attendance.mark_forgotten_checkout` | Flag a forgotten check-out. An hourly job also does this once the check-out window has closed. |
| POST | `/api/v1/admin/attendance/{attendanceId}/units` | `attendance.manual_entry` | Record units done. Piece Rate only; other types get 422. |
| POST | `/api/v1/admin/attendance/{vacancyApplicationId}/check-in` | `attendance.record` | Face check-in done by an admin (photo upload, multipart form). 422 `CHECK_IN_CLOSED`: the window is closed and nothing was saved. |
| POST | `/api/v1/admin/attendance/{vacancyApplicationId}/check-out` | `attendance.record` | Face check-out done by an admin. 422 `CHECK_OUT_CLOSED`: the day was flagged as a forgotten check-out instead. |

**Company attendance settings: 2 endpoints, 1 Super Admin only.** The existing page `/admin/attendance/settings`. It has no screen code.

| Method | Path | Who can call | What it does |
|---|---|---|---|
| GET | `/api/v1/admin/attendance/settings/{companyId}` | `attendance.view` | A company's grace minutes and approval modes (late arrival, overtime, week-off work, normal day). |
| PUT | `/api/v1/admin/attendance/settings/{companyId}` | Super Admin only | Change them, from the next day. `graceMinutes` must be inside the allowed range (400 otherwise). `normalDayApprovalMode` (AUTO or MANUAL) is optional. |

**S5, S5b, S5c and S6. Credits, corrections list, late notices and Retry now: 5 endpoints.** A credit is the pay worked out for one day or item.

| Method | Path | Who can call | What it does |
|---|---|---|---|
| GET | `/api/v1/admin/payroll/credits` | `payroll.view_credits` | Paged list, newest `creditDate` first. `creditTypes`: DAY, SALARY_DAY, OVERTIME, WEEK_OFF_WORK, FESTIVAL_WORK, CORRECTION, MONTH_END_ADJUSTMENT. `statuses`: HELD, PENDING, RELEASED, FORFEITED. Any other value gives 400. |
| GET | `/api/v1/admin/payroll/credits/{id}` | `payroll.view_credits` | One credit with its earnings, statutory and deduction lines. |
| GET | `/api/v1/admin/payroll/corrections` | `payroll.view_credits` | List of corrections, filtered by `companyId`, month and source. |
| GET | `/api/v1/admin/payroll/late-notices` | `payroll.view_credits` | Late government notices and the arrears they caused. Not paged. |
| POST | `/api/v1/admin/payroll/credits/sweep` | `payroll.run_sweep` | "Retry now": run the same work as the 01:00 IST nightly job, right now. It answers an object with counts, `problems[]` and `waiting[]`, not a number. |

**S7. Month close: 6 endpoints.**

| Method | Path | Who can call | What it does |
|---|---|---|---|
| GET | `/api/v1/admin/payroll/month-close?yearMonth=&state=` | `payroll.close_month` | The month overview for all companies. Fixed order: a `sort` parameter gives 400. |
| GET | `/api/v1/admin/payroll/month-close/{companyId}/{yearMonth}` | `payroll.close_month` | One company's month. Answers 200 with OPEN when nothing was closed yet. |
| POST | `/api/v1/admin/payroll/month-close/all-companies/{yearMonth}/close-earnings` | `payroll.close_month` | "Release all": release the month for every company. |
| POST | `/api/v1/admin/payroll/month-close/{companyId}/{yearMonth}/close-earnings` | `payroll.close_month` | "Release last month" for one company: its PENDING Salary pay becomes RELEASED. Safe to press again (200, `changed` false). |
| POST | `/api/v1/admin/payroll/month-close/{companyId}/{yearMonth}/close-fully` | `payroll.close_month` | "Close fully". Needs the month released and its billing day reached; otherwise 422. |
| POST | `/api/v1/admin/payroll/month-close/{companyId}/{yearMonth}/challan-details` | `payroll.close_month` | Save the month's challan details (a challan is the government payment slip). |

**S8. Reports and payslip: 4 endpoints.** The payslip is also on P7.

| Method | Path | Who can call | What it does |
|---|---|---|---|
| GET | `/api/v1/admin/payroll/reports/payslip?workerId=&month=` | `payroll.view_reports` | A worker's payslip for a payroll month. |
| GET | `/api/v1/admin/payroll/reports/earning-calendar?workerId=&month=` | `payroll.view_reports` | A worker's day-by-day earnings for a work month. |
| GET | `/api/v1/admin/payroll/reports/salary-sheet?companyId=&month=` | `payroll.view_reports` | A company's salary sheet for a month, one row per worker. |
| GET | `/api/v1/admin/payroll/reports/ecr-esic-file?companyId=&month=` | `payroll.view_reports` | The data for the EPF ECR and ESIC files. |

**Deductions: 5 endpoints.** The existing page `/admin/payroll/deductions`. It has no screen code.

| Method | Path | Who can call | What it does |
|---|---|---|---|
| POST | `/api/v1/admin/deductions` | `deduction.create` | Create a deduction. `deductionTypeId` is required. |
| POST | `/api/v1/admin/deductions/bulk` | `deduction.create` | Create the same deduction for many targets. Partial success is normal. |
| POST | `/api/v1/admin/deductions/{id}/decide` | `deduction.approve` | Approve or reject. Maker-checker: a different admin decides. |
| GET | `/api/v1/admin/deductions/{id}` | `deduction.view` | One deduction. |
| GET | `/api/v1/admin/deductions` | `deduction.view` | List. Filters: companyId, workerId, deductionTypeIds, approvalStatuses, createdFrom, createdTo. Sort by amount, recurring, approvalStatus or createdAt. |

**Payroll anomalies: 2 endpoints.** Problems that payroll found. It has no screen code.

| Method | Path | Who can call | What it does |
|---|---|---|---|
| GET | `/api/v1/admin/payroll/anomalies` | `payroll.manage_anomalies` | List, newest first. 10 types: MISSING_UAN, MISSING_ESIC, MISSING_DOB, NEGATIVE_NET, DEDUCTION_CAPPED, CORRECTION_LIMITED, DEDUCTION_OVER_WALL, MONTH_NET_NEGATIVE, RELEASE_SHORTFALL, ARREARS_NOT_AUTOMATIC. |
| POST | `/api/v1/admin/payroll/anomalies/{id}/resolve` | `payroll.manage_anomalies` | Mark one resolved, with a note. MONTH_NET_NEGATIVE is always refused (422), because it resolves by itself. |

**Extra, not in the 104: leave applications and EL balance (5 endpoints).** The existing Leave and EL Balance pages.

| Method | Path | Who can call | What it does |
|---|---|---|---|
| POST | `/api/v1/admin/leave-applications` | `leave_application.apply` | Apply for leave for a worker. |
| POST | `/api/v1/admin/leave-applications/{leaveApplicationId}/decide` | `leave_application.approve` | Approve or reject a leave application. |
| GET | `/api/v1/admin/leave-applications?vacancyApplicationId=` | `leave_application.view` | List an assignment's leave applications. |
| GET | `/api/v1/admin/leave-applications/el-balance` | `leave_application.el_balance_manage` | A worker's EL (earned leave) balance. |
| PUT | `/api/v1/admin/leave-applications/el-balance` | `leave_application.el_balance_manage` | Set a worker's EL balance. |

### 5.3 Quick API tests

Two tools call the API without the frontend: Swagger and Postman. `<base>` below means the base URL from 5.1.

**Swagger (in the browser)**

- Swagger UI: `<base>/swagger-ui/index.html`. It lists every endpoint. "Try it out" sends a real call.
- The raw list (OpenAPI JSON): `<base>/v3/api-docs`. On Azure dev it lists 282 operations for the whole backend.
- Health check: `<base>/actuator/health`.
- These three pages need no login. The calls you try still need the access token.

Where Swagger is misleading:

1. Every real answer is wrapped in `{success, data}`, even where Swagger shows a bare type.
2. Lists show a `pageable` object. It is really three query parameters: `page`, `size` and `sort`. In "Try it out", delete the placeholder `sort` value, or you get 400 "Cannot sort by ...".
3. Check-in and check-out show `latitude`, `longitude`, `mockLocation` and `deviceId` as query parameters. Send them as form fields next to `file`.
4. Null fields are left out of real answers. Some plain true/false or number fields are required, but Swagger doesn't say so (section 8, follow-up 7).
5. Some payroll redesign schemas are typed loosely. Trust the module docs and the real answer. Don't generate types from those schemas without checking them.

**Postman.** The `postman/` folder has 12 collections and 2 environments (`ATW-Local` and `ATW-Azure-Dev`). No passwords or tokens are stored in them. For payroll, use five collections:

| Collection | What is in it |
|---|---|
| ATW-Payroll | 67 requests. Folders: Payroll Credits, Corrections, Late Notices, Change Notices, Payroll Setup (Pay Structures 17, Statutory 6), Payroll Settings, Deduction Types, Designation Statutory Switches, Vacancy Pay Terms 9, Deductions, Anomalies, Month Close 6, Reports. The two setup actions that can't be undone sit apart in "Permanent actions (run by hand only)". |
| ATW-Attendance | 26 requests: Attendance 5, Attendance Approval 7, Attendance Approvals Queue 5, Attendance Corrections 3, Leave Applications 5, Payroll Sweep 1. |
| ATW-Vacancy | 13 requests, including Vacancy Type Rules. |
| ATW-Masterdata | The Minimum Wage Rates folder (10 requests). Designations, with the gross pay cap. |
| ATW-Auth-Account | Login (password, then OTP), refresh, my permissions, and more. |

To log in to Azure dev from Postman:

1. Pick the **ATW Backend - Azure Dev** environment.
2. Type `adminUsernameOrEmail` and `adminPassword` as the **Current value** only. The Initial value is saved into the file and can end up in git.
3. Run **Auth › Login (step 1 - password)**.
4. Type the e-mailed code into `testOtp` (Current value).
5. Run **Auth › Verify OTP (step 2 - 2FA)**.

After 15 minutes, run **Auth › Refresh Token**. Requests save the ids they get (for example `payStructureId`, `approvalId`, `correctionFingerprint`) for the next request.

**Before you change anything on Azure dev**

- Azure dev is shared by everyone. Agree who tests what before you start.
- Some actions can't be undone: activating a Pay Structure draft, creating a statutory category, releasing or fully closing a month ("Release all" releases every company), and posting an attendance correction. Use only data you created for the test.
- Some saves send **real e-mails** to company owners: a statutory save or cancel, a Payroll Settings save or cancel that tells companies, a minimum wage save or switch-off, and a pay terms move or lock break (save or cancel). Run the preview first. Check that those owners' e-mails are test mailboxes.
- Maker-checker tests need two admin accounts: one asks, the other decides.
- Old test assignments may have ended by rule: 3 missed working days in a row, or a day-1 no-show. That is not a bug. Start new assignments.
- Leave tests: apply for a date after today. Today or earlier gives 400.

**A 10-step smoke test**

A smoke test is a quick check that the main parts answer. Only step 8 changes anything: it runs early the work the 01:00 job would do anyway.

| # | What to do | What should happen |
|---|---|---|
| 1 | Open `<base>/actuator/health` in a browser. | It answers without a login. |
| 2 | Postman: run Auth › Login (step 1 - password). | The answer has `otpRequired` and `challengeId`. A 6-digit code arrives by e-mail. |
| 3 | Type the code into `testOtp`. Run Auth › Verify OTP (step 2 - 2FA). | The answer has the tokens. Postman saves them. |
| 4 | `GET /api/v1/admin/account/my-permissions` | Your permission codes, or `["*"]` for a Super Admin. |
| 5 | `GET /api/v1/admin/payroll/pay-structures` | 4 pay structures, one per vacancy type. |
| 6 | `GET /api/v1/admin/payroll/settings` | 27 settings, each with a `current` value. Look at Month days: Calendar is the default. |
| 7 | `GET /api/v1/admin/payroll/credits?statuses=RELEASED` | A page of credits, newest `creditDate` first. Then try `statuses=OPEN`: 400 `VALIDATION_ERROR`. |
| 8 | `POST /api/v1/admin/payroll/credits/sweep` (Retry now) | An object with counts, `problems[]` and `waiting[]`. A waiting day is normal. |
| 9 | `GET /api/v1/admin/payroll/month-close?yearMonth=2026-12` | The December overview for all companies. Add a `sort` parameter: 400. |
| 10 | `GET /api/v1/admin/payroll/reports/payslip?workerId=...&month=2026-12` (a `workerId` from step 7) | A payslip with `totalGross`, `earnings[]`, `totalNet` and the other totals. |

If any step gives a 500, note the `traceId` and send it to the backend developer.

## 6. What is done (live on Azure dev)

Every step below is **Live** on Azure dev. "Live since" is the day it reached Azure dev.

| Step | Live since | What it gives you |
|---|---|---|
| 1a Statutory Components | 24 Dec 2026 | A Super Admin keeps PF, ESIC and the other government deductions as dated versions. A new rate starts on its own date. |
| 1b Pay Structures | 24 Dec 2026 | One Pay Structure (the list of pay parts) per vacancy type: Salary, Daily, Hourly and Piece Rate. It has the 100% check, Draft then Activate, Copy, and "Try it" to see sample pay. |
| 1c Settings, Deduction Types, designation switches | 24 Dec 2026 | Dated Payroll Settings (such as grace minutes, the night window and deduction limits), Deduction Types, and statutory on/off switches per designation. They replace the old payroll rates and settings screens. |
| 1d The pay engine | 24 Dec 2026 | It works out a real day's pay (a Salary day, overtime, week-off work, festival work) with the statutory caps. It matches the spec's worked examples. |
| 1e Vacancy pay terms | 24 Dec 2026 | The vacancy form takes its pay values from the Pay Structure and shows a cost preview. Publish refuses pay below the minimum wage, or outside the Bonus or EL limits. Publish locks the pay terms. |
| 1f Credits on the new engine | 24 Dec 2026 | Each credit has one line per pay part and one per statutory row. Salary pays every employed day, week-offs too. Overtime and week-off work get their own credits. Unpaid trial pay is held, then released or forfeited. The payslip, salary sheet and ECR/ESIC file come from these lines. |
| 1g Vacancy form rules | 24 Dec 2026 | Field Config is gone. Each type fixes its payout frequency: Salary monthly, the others daily. Overtime needs an active Overtime Pay. Bonus and EL are always on. A trial must use the right unit and fit inside the vacancy. |
| 1h-1 Part days paid by time | 24 Dec 2026 | A part day pays its share of the shift. Example: present 13:00 to 18:00 on a 09:00 to 18:00 shift at ₹800 a day pays 5/9 × ₹800 = ₹444.44. |
| 1h-2 The approvals queue | 24 Dec 2026 | One approvals queue with maker-checker: one admin asks, a second admin decides. Approve, reject with a reason, or bulk approve up to 200. A company setting to approve normal days. Overtime is Manual by default. A check-in window and a check-out cut-off. |
| 1h-3 Credits on events | 24 Dec 2026 | A day is credited the moment it is final (at check-out or at approval). Then it is locked. A day credited after its month was fully closed counts in the next open month. |
| 1h-4 Background jobs | 24 Dec 2026 | Timers do the routine work. Forgotten check-outs are flagged at 5 past every hour. A nightly run at 01:00 IST approves unanswered leave, does the billing-day approvals and runs the payroll walk (its nightly pass over the assignments). Failed work is retried every 15 minutes. So "Retry now" is optional. |
| 1i Salary money: Pending and Released | 25 Dec 2026 | Daily, Hourly and Piece Rate pay is Released at once. Salary pay stays Pending until "Release last month", the nightly job on billing day, or the worker's exit. Month close is rebuilt around this. |
| 2a-1 The correction engine | 25 Dec 2026 | Behind the scenes, it reworks a credited day exactly and posts only the difference. Users see nothing from it on its own. |
| 2a-2 Attendance correction requests | 25 Dec 2026 | An admin can fix a day that is already credited: preview, submit with a reason, and a second admin approves. The payslip gets a Corrections block. There is a corrections list. A worker whose month net goes below zero is flagged. |
| 2a-3 Late-notice arrears | 26 Dec 2026 | A late notice is a government change saved after its start date. Payroll posts the arrears for credits already made, by itself. A late-notices list shows what was posted. |
| 2b Fixed-mode month-end adjustment | 26 Dec 2026 | With Month days on Fixed (for example 26), an unpaid absence of a Salary worker costs salary ÷ 26. It is posted as one month-end line. On Calendar (the default) nothing changes. |
| 2d Impact previews, change notices, minimum-wage dates | 27 Dec 2026 | Before a statutory, Payroll Settings or minimum-wage change is saved, a preview shows the vacancies, workers and companies it touches, with money estimates. Saving e-mails each affected company owner, again 3 days before the change, and again if it is withdrawn. A new minimum wage starts tomorrow or later, unless a Super Admin saves it as a late notice. |
| 2e Move tool and break-lock | 27 Dec 2026 | A Super Admin can move running vacancies (one, or every one of a type) to a newer Pay Structure version. They can also change 1 to 20 company values of one vacancy, inside its limits. Changes start tomorrow or later. Each has a preview, and can be cancelled before its date. |

**Quality facts (as written in the docs)**

- Automated tests: on 27 Dec, the full suite has 4,049 tests passing and 1 skipped (the same skip as before). Payroll has 2,002 of them, in 137 classes. The rest of the backend has 2,047, in 122 classes.
- The suite grew with every step: 1,746 tests at step 1b, 3,157 at step 1i, 3,542 at step 2a-2 and 4,049 at step 2e. Step 2e alone added 9 test classes (96 tests).
- Clickable mockups: the setup mockup v3.5 passes its 139 built-in checks (27 Dec). The operations mockup v1.2 has 154 built-in checks.
- Latest deploy: PR #51 was merged on 27 Dec 2026 at 17:04 IST, and the deploy run was green. Revision 0000089 is Healthy and Running, with 100% of the traffic.
- The database moved to version 90 in under a second. The app started in 21.243 seconds. The log shows no ERROR or Exception line.
- The live API list has 282 operations for the whole backend (276 before step 2e).
- The server size is 0.5 vCPU and 1 GiB since revision 0000089. The revision before it (0000088) ran out of memory on 27 Dec at the old, smaller size.
- Earlier deploys: revision 0000083 (step 2a-3, 26 Dec), 0000085 (step 2b, 26 Dec) and 0000087 (step 2d, 27 Dec). The next free database migration number is V91.
- These numbers come from the docs. No build or test was run to write this guide.

## 7. What is left

### 7.1 Phase 2 steps not built yet

| Step | What it will do | What it waits for |
|---|---|---|
| 2c Month-end rounding (rule P) | At month end, it rounds each worker's month. Each pay line goes to the paisa; the leftover paisa goes to the Balance of Pay Rate line. Each statutory row follows its own rule. The net rounds up to the rupee, as its own line. The payslip, earning calendar, salary sheet and ECR/ESIC file then show these lines. | **Waiting for a decision**: the CA's answer to plan §17 item 7 (the questions are in item 40). |
| 2f Company festival calendar and Festival Pay | Each company gets its own festival calendar. Festival work is paid as Festival Pay (`FESTIVAL_WORK` credits). | Nothing. It is the next step, and it does not wait for the CA. |
| 2g Minimum-wage top-up alerts | Alerts about top-ups. A top-up is the extra pay that lifts pay up to the minimum wage. | It comes after 2f in the Phase 2 order. Billing the top-up to companies waits for the billing module. |
| 2h Cancellation Compensation | When a company cancels or shortens a booking, payroll quotes and confirms the charge. Only the first removed day is charged. The hours left before its shift pick the window. Admins get a pending list. Workers are paid only after the company pays. | The Phase 2 order. The payout part needs the billing module. Cancelling or completing a vacancy is not built yet either. GST on these charges is CA question §17 item 26. |

Until step 2f is built, Festival Pay is hidden on the vacancy form, and a lock break can't set it. A skipped festival counts as an absence. A day with a festival work credit can't be corrected.

Also still to come in Phase 2 (no step number):

- ~~**Cancelling or completing a vacancy.**~~ Done: cancel and shorten in step 2h; since 2 Jan 2027 the nightly job sets EXPIRED (it replaced COMPLETED) and ends the bookings.
- **Orderly worker release when a company is suspended.** It should end the assignments and release Pending Salary at exit. Today suspending a company ends none.

Step 2e follow-ups (not scheduled). Backend tests still to write: the QUOTE_REFUSED, OTHER_STRUCTURE and NOT_RUNNING skips; AW-2's "no Overtime Pay" and "out of reach" blocks; a type move; a lock-break save and the 409 through HTTP; and an ENDED period in the pay terms view.

### 7.2 Waiting for the billing module and the wallet

Neither module is built yet.

| Part | What it will do | Waits for |
|---|---|---|
| Invoice data | Data for company invoices. A correction made after an invoice goes on the next month's invoice (interim answer). | The billing module. |
| Minimum-wage top-up billing | Bill the top-up to the company. | The billing module. |
| Cancellation Compensation payout | Pay the charge out to workers, after the company pays. | The billing module and step 2h. |
| Wallet payout | Pay Released pay into each worker's wallet. | Built as wallet v1 (`docs/wallet-api.md`): withdrawals an admin asks for, paid by hand. Automatic payouts and a worker app come later. |
| Recovering "to recover" amounts | Take back pay already released that a correction or month-end adjustment reduced. | Since wallet v1 they lower what the worker can withdraw; any further recovery needs the lawyer's answer (§17 item 35). |

Example: on 2 Jan 2027 an admin releases Company A's December Salary. The credits now say RELEASED. No money has moved. Never show Released as "paid out".

### 7.3 Phase 3 (later)

There is no date for these yet.

- **Pay Structures per company and per vacancy**, instead of only one per vacancy type.
- **PT and LWF** (Professional Tax and Labour Welfare Fund), with a slab calculation method.
- **Government file templates**: ready templates for the government files (plan §15.8).
- **Zoho-style pro-rata and taxable flags** on pay parts.
- **The funds payout module**: join payroll up with it (plan §11).
- **Several overtime base options**, only if ever needed. Today there is one tick-list base.

Scale work is separate. It happens only when needed: monthly partitions, lean rows, batch inserts, background jobs, a connection budget, a version cache and a load test with 50,000 fake workers. Review the list by mid-March 2027.

### 7.4 Not built yet: the frontend must not build these

These are **Not built yet** in the backend. Don't build screens or buttons for them. Don't test them.

The "Coming later" list from the UI guide:

1. Paying Released pay into a wallet.
2. Recovering "to recover" amounts.
3. Payslip month-end rounding lines (step 2c, waits for the CA).
4. Automatic arrears for a late minimum wage. Today staff settle them by hand. This waits for CA §17 item 15.
5. The Cancellation Compensation calculator and charge.
6. The festival calendar and `FESTIVAL_WORK` credits. Festival Pay stays hidden on the vacancy form (decided 23 Dec).
7. Minimum-wage top-up billing.
8. Government file templates.
9. Company and worker portal features: company decisions, owner approval of a forgotten check-out, reminder e-mails, the company's own vacancy form, and the worker payslip.

Also not built:

- A list of all pay terms changes (find a change from the pay terms page or a change notice), and editing a saved change (cancel it and save a new one instead).
- Moving to an older version or to another Pay Structure. Values outside the version's company limits. A change from today or a past date.
- A list of the workers recorded for a pay terms change. Show the counts only.
- Messages to workers and notifications, such as "Salary pending released" or correction notices. They need a worker app or an approved SMS template.
- Leave cancellation, and a worker applying to a vacancy (admins assign workers directly).
- Admin documents, "resend invite" and an audit-log read API.

## 8. Gaps and known limits

Each row below is a **Known limit**: the feature works, with a limit we know about. Most are accepted for now. Some wait for the CA or the lawyer. "CA §17 item 4" means question 4 in section 17 of the plan (`docs/payroll-redesign-plan.md`).

**Payroll Setup**

| Limit | What users will see | Workaround |
|---|---|---|
| Production must stay on Calendar month days until the CA answers §17 items 38 and 39. Nothing in the code stops Fixed; the settings preview only shows a warning. | If Fixed is scheduled in production, each Salary worker's month-end adjustment carries no PF, ESIC, Bonus or EL. | Keep Calendar in production. Test Fixed only on dev. |
| Changing a designation's statutory switch, or creating a statutory category, sends no notice and has no impact preview. | Companies are not told. Admins can't see who is touched. | None in the docs. |
| The employer EPF, EPS and EDLI rows have no wage ceiling yet (CA §17 item 4). | EPS is 8.33% of the full wage, so it can be higher than with a ceiling. | Ceilings are data on the Statutory screen. Add them after the CA answers. |
| With a ₹900 a day minimum wage, a ₹26,000 salary passes the 26-day publish check, but gets a top-up every month (₹27,000 paid in a 30-day month). CA §17 item 18 decides the day counts. | A top-up on a Salary vacancy that passed publish. | The dev seed uses ₹28,000. |
| Publish checks overtime only against the settings in force on the publish day. The settings warning ignores the company's grace and later scheduled changes. | A vacancy published before a scheduled cut-off change can lose recordable overtime. That change's warning doesn't name it. | None. The owner confirmed on 24 Dec that it stays a known limit. |
| The Billing day setting's help text leaves out "except correction requests". | The text is a little wrong. The job itself never approves a correction (this is tested). | The text changes with the next step that touches settings. |
| Risks: CA answers may change seeds and ticks. The Overtime base differs from spec §2.5 (the owner's decision). An allowance left out of the overtime, week-off or festival base lowers that pay. | Setup values may change after the CA answers. | The values are data on the screens, not code. A missing allowance shows a warning on its row. |

**Vacancy and pay terms**

| Limit | What users will see | Workaround |
|---|---|---|
| Workers are recorded, not messaged, about a pay terms change. No endpoint lists the recorded workers. | Only counts (`workersToNotify`, and workers per vacancy). | Show the counts. Build no worker list. |
| Lower pay for a vacancy's current workers is only warned about. Nothing blocks it (lawyer §17 item 45). | A Super Admin can lower pay from tomorrow on. | Read the yellow warnings before saving. |
| There is no list of all pay terms changes. | A change is found only from a period's `changeId`, the save answer, or a change notice's `sourceId`. | Use the pay terms page or the change notices list. |
| Festival Pay can't be changed for one vacancy until step 2f. A vacancy shortened or cancelled after a change keeps its future period, unused. | A lock break refuses Festival Pay. An unused future period may show. | Wait for step 2f. |
| A Piece Rate vacancy gets no minimum-wage check in a move or lock break. The preview money leaves Piece Rate out. | Never a minimum-wage refusal or warning for Piece Rate, even with the Piece Rate top-up setting on. | None. |
| The preview money is a per-day forecast for at most 200 vacancies. A vacancy with no worker today counts as 0. Overtime hours, week-off days and festival days are not in it. | The figure is an estimate, not a bill. | Show it as sent, with its notes. |
| While change notices are switched off, the save says owners aren't e-mailed, but the preview's `impact.companiesNotified` still says true. | The preview can mislead. | Trust the save's notes. |
| The admin's IP address is not recorded for payroll changes. A type move keeps its whole plan in memory until it writes. | The audit shows who and when, but not from where. | Watch memory on large type moves (thousands of vacancies). |

**Attendance**

| Limit | What users will see | Workaround |
|---|---|---|
| Piece Rate days with no units recorded stay waiting. A request about an earlier month, entered after that month's billing-day run, waits for the next billing day. | Those days are not credited until someone acts. A late request can be paid a month late. | Record the units. |
| An Earned Leave day drawn by a leave approved in advance stays drawn, even if the worker then works that day. There is no leave cancellation yet. | The worker uses up that EL day. | None yet. A future cancel action should give the day back. |
| A leaver's last days that wait for approval are released only when approved (lawyer §17 item 32). | They can be paid later than two working days after the exit. | The billing-day system approval is the only backstop. |
| Suspending a company ends no assignment. | Its workers get no exit release. Their Pending Salary waits for the monthly release (billing day at the latest). | The monthly release still pays them. Phase 2's orderly worker release will fix this. |
| Approving a correction checks the request again, but not a first entry's checks or "nothing changes". A corrected day still shows its older decisions. The paid-leave refusal (AS-45) has no test yet. | If the assignment ended between submit and approval, the stored times still apply. Old decisions show on the day (they don't change pay). A week-off work request that a correction opens can be approved by the system on billing day, with no second person seeing the amount. | None in the docs. |

**Credits and corrections**

| Limit | What users will see | Workaround |
|---|---|---|
| When a correction lowers a day's pay, deductions that no longer fit the walls (the minimum-wage wall and the 50% wall) are not refunded (interim, CA §17 item 8). | A DEDUCTION_OVER_WALL anomaly, raised again by each correction while the day stays too small. | An admin settles it by hand. |
| "Released" moves no money by itself; since wallet v1 it is what the worker can withdraw, and negative Released credits ("to recover") lower that. | A worker can go below zero after an automatic posting (wallet v1 lists them). | Show "to recover" as sent. Never show Released as paid out. |
| Some credited days can't be corrected: locked pay terms changed after payment; a statutory category started or stopped applying (including a back-dated new one, AT-13); a festival work credit. | No correction request can fix those days. | None built. AT-13 is an open point for the owner. |
| A later engine change that gives different results for old inputs (step 2c's rounding, Festival Pay) would make old credits fail the replay check. | Those credits could no longer be corrected. A risk for steps 2c and 2f. | The replay test and the ERROR log would show it at once. |
| Late-notice arrears are all or nothing per credit. A credit with a capped, age-moved or earlier-corrected row gets no arrears on any row. The list works out rate changes against the version in force now. | An ARREARS_NOT_AUTOMATIC anomaly. The list may show different rates from what was posted. | Settle flagged credits by hand, then resolve the anomaly. |
| The month-net check takes no lock. The payslip's `toRecover` rounds toward zero. The corrections list leaves out a correction that only made new pay payable (for example new overtime). | Small display gaps, such as "₹0.00 below zero". MONTH_NET_NEGATIVE can be out of date until the next posting or the nightly step. | The credit detail and the credits list show the missing corrections. |
| Two rare races from step 1h-3: an entry racing the settling, and a manual entry racing the walk. | Very rare edge cases. | None needed. |
| Credit lines grow fast: about 20 million line rows a month at 50,000 workers. | Nothing yet. A scale risk later. | Scale ideas wait in plan §8.3, with a review by mid-March 2027. |

**Month end**

| Limit | What users will see | Workaround |
|---|---|---|
| The Fixed month-end adjustment carries no PF, ESIC, Bonus or EL, and is not in the ECR/ESIC wages (interim, CA §17 items 38 and 39). | If every working day is unpaid (Fixed mode), the month net can go below zero. MONTH_NET_NEGATIVE can be raised. | Keep Calendar in production. |
| If a month is released before the walk covers its last day, the adjustment lands in the next month. | The money is right, but a month late. | Press "Retry now" before a manual "Release last month" on the 1st or 2nd. |
| No backfill for months walked before step 2b. A month with no Salary day credit posts nothing. A missing Month days setting silently means Calendar. A refused month-end check blocks the walk at that day. | Some months get no adjustment. Until step 2f, a skipped festival counts as an absence, so Fixed mode cuts it at ÷ N. | Fix the day the refusal names. |
| An admin fully closes a month on billing day before that night's 01:00 run. | Requests approved that night count in the next month (Pending there). | Close fully only after that night's 01:00 run. |
| After an outage of more than a month, a company-month with only Daily, Hourly or Piece Rate credits can stay OPEN. A release holds that month's lock during one big update. | Close fully then needs a manual Release first. In very large company-months, other writes wait for seconds. | Press Release, then Close fully. Watch release times in the logs. |
| Month close and big files are normal requests. | They may get slow as the number of workers grows. | They become background jobs when one takes more than about a minute. |

**Reports**

| Limit | What users will see | Workaround |
|---|---|---|
| Month-end rounding is built on interim answers (step 2c, 30 Dec 2026). | Each worker's month is rounded once: rows to the paisa, net up to the rupee with a Round off line, ATW pays the paise; all statutory rows round to the paisa until the CA answers. Figures are "Provisional" until Close fully. | Show every figure exactly as sent. Never re-add in the browser. Change the rule later through the setting or the statutory rows, not code. |
| The salary sheet's day count is an interim rule (CA §17 item 28). | Late extra pay alone, or a ₹0 day credit, no longer counts as a day. Counts may change after the CA answers. | Show `creditDaysCount` as sent. |
| ECR/ESIC: arrears count in the month they are paid, with a base of 0. The file's wages are the uncapped sum of the line bases (CA §17 items 28 and 37). | No arrear wages in the file. The government file may need changes. | None until the CA answers. |
| The late-notices view and the step 2b and 2d screens have no mockup. | The frontend designs them from the UI guide. | Follow `docs/payroll-ui-guide.md` S5c, S5, P7, S8 and P8, with the design kit. |

**Change notices and previews**

| Limit | What users will see | Workaround |
|---|---|---|
| Impact counts are a forecast from today's vacancies and assignments. Money figures are estimates: statutory from last full month's lines; minimum wage from the engine's assumptions (worker age 30, ESIC eligible, a 30-day month), for at most 200 vacancies. | The preview is a forecast, not a promise. | Show every count and figure as sent. |
| The notices list shows each e-mail as queued, not delivered. A company owner's e-mail can't be edited yet. | No screen shows delivery. A company with a wrong owner e-mail can't be told until the database is fixed. | Label the time "Queued". Never say "Delivered". |
| A change saved while notices are switched off is never told later. A reminder that keeps failing until the change's date never reaches the companies it missed. | Some companies may never get the e-mail. | None in the docs. |
| A late minimum wage posts nothing (automatic arrears for it wait for CA §17 item 15). A late statutory notice's preview shows how many credits are affected, not the arrears total. | Staff must settle the credits already made by hand. | Settle by hand (owner's answer AV-3). |
| Risk: "follow the date" changes can surprise companies. | A company may be caught out by a change that starts on a set date. | The impact preview, a notice before the date, and a contract clause. |

**Azure dev (for the backend team)**

| Limit | What users will see | Workaround |
|---|---|---|
| Rolling back has limits. No rollback to before V82 without a database restore or re-seed. After V85, V86 and V89, a rollback is safe only until the first new rows exist. | A bad deploy is fixed by deploying again, not by going back. | Roll forward. All Azure dev data is test data. |
| The deploy workflow sets the container size. An older revision switched on in the Portal runs at its old size (0.25 vCPU, 0.5 GiB), which ran out of memory. | Size changes made by hand in the Portal are overwritten, or crash. | Change the size only in `deploy-backend.yml`, through a PR. |
| Failed background events (dead letters) are never cleaned up automatically. They can hold personal data, e-mail content or one-time codes. | Sensitive data can sit there. | A person deletes the handled rows. |
| The database stop/start schedule is not active, because GitHub runs schedules only from main. The database runs all the time. | Nothing today. If the schedule is turned on, the nightly catch-up after 03:00 finds no database. | Move the stop to after 07:00 IST, or set `JOB_NIGHTLY_CRON` to `0 0 1-2 * * *` on dev. |
| A job run's trace id is not printed in the logs. Connection pool sizing is deferred. | Job runs are found by job name and time. Too many connections could happen if Azure adds app copies. | Set a pool size and a copy limit before allowing more than one or two copies. |

**Backend follow-ups for the frontend**

FRONTEND_HANDOVER.md §7 lists 7 backend follow-ups. 1 is fixed and 6 are still open. Until they are built, the frontend uses the workarounds.

| # | Follow-up | Status | What the frontend does meanwhile |
|---|---|---|---|
| 1 | The approvals queue item has no "credited" flag and no "check-out was face-verified" flag. | still open | Offer the actions. Show the 422 text as sent (`DAY_CREDITED`, or the face-verified refusal). Refresh the row. Offer "Correct this day". |
| 2 | The payroll credits list has `workerId` and `companyId`, but no names. | still open | Collect the distinct ids on the page. Look each up once (`GET /api/v1/admin/workers/{id}`, `GET /api/v1/admin/companies/{id}`) and cache it. Never once per row. |
| 3 | The attendance report row has no `vacancyType`, which "Record units" needs (Piece Rate only). | still open | Read `vacancyType` from `GET /api/v1/admin/vacancies/{id}`, or show the server's 422 as sent. |
| 4 | The company attendance settings need the grace range, a Payroll Setting that needs `payroll.setup_view`. | still open | Load the range only for a Super Admin, in the editor. The server checks the range anyway (400). |
| 5 | A month-close action in the wrong state answered 500. | fixed (step 1i) | Nothing. A repeat answers 200 with `changed: false`. Close fully too early answers 422 with a reason. |
| 6 | Some lists check no sort fields: the daily report, a vacancy's applications, leave applications, refill signals, the status histories and worker notes. | still open | Sort them only by `createdAt` (the daily report also by `checkInAt`). An unknown sort field gives 500 `INTERNAL_ERROR`, not 400. |
| 7 | Some plain true/false or number body fields are required, but Swagger doesn't mark them. | still open | Always send them, `0` and `false` included. Leaving one out gives 400 `MALFORMED_REQUEST` with no field named. The list is in FRONTEND_HANDOVER.md §7 item 7. |

## 9. Frontend status (what GitHub shows)

**Important: we could only check code that is pushed to GitHub.**

- The newest frontend code on GitHub is the `atw-admin` branch `dev-test`, last commit `8a28662`, from 23 Dec 2026.
- The frontend developer says they connected the payroll APIs after that. That newer work is not pushed, so it could not be checked.
- Ask them to push it, or to show a preview, before or in the meeting.
- Everything below describes the pushed code of 23 Dec. Their newer code may already fix much of it.

**Which server does the frontend call?**

- The pushed frontend calls `https://api-dev.anytimework.in/api/v1` by default (`src/api/adminApiUrl.js`). `NEXT_PUBLIC_ADMIN_API_URL` can override it.
- That name is the same Azure dev backend that the backend docs and Postman call by its container-app address (section 5.1). Checked on 27 Dec 2026: the name is a DNS alias (CNAME) of the container app, and `https://api-dev.anytimework.in/actuator/health` answers `UP`. So a frontend build on the default setting tests this backend.
- Only a build that sets `NEXT_PUBLIC_ADMIN_API_URL` to something else would call another server. Ask which value the build shown in the meeting uses.

**What the pushed code shows (23 Dec)**

| Fact | Number |
|---|---|
| Payroll endpoints it calls (of 104) | 42, plus the 5 leave endpoints |
| Of those 42: still work by path and meaning | 18 (some have new codes or fields to show) |
| Of those 42: same path, but what they take or answer changed | 24 (screens show N/A or blanks, get 400 or 422 errors, or show "[object Object]") |
| Wrappers for removed endpoints still in the code | 27 of 28 (they now fail: 404 `NOT_FOUND`, but the Field Config read gets 400, see below) |
| Payroll endpoints not called at all | 62 (every screen the redesign added) |
| P0 items done | 0 of 14 |
| P1 items done | 0 of 19 |

- Every call to this backend is in `src/api/adminV1/*.js`, except the token refresh in `src/api/javaApi.js`. The older `src/api/admin/*.js` files call the old Laravel API, not this backend.
- `GET /admin/vacancies/type-field-config` answers 400 `VALIDATION_ERROR` ("Invalid value for parameter 'id'"), not 404, because it matches `GET /admin/vacancies/{id}`.

**The deployed atw-admin today**

- The step 1i deploy (25 Dec) broke the credits and month close screens, on Vercel too, until the frontend changes are released.
- Since step 2a-2, the deployed atw-admin shows the new codes blank until its P0-4 change ships.
- The step 2d deploy (27 Dec) broke the current minimum wage screen until its new version (P1-17) ships.

**Payroll calls in the pushed code that no longer work: removed endpoints (old -> new)**

| Old call in the pushed code | Used by | Use instead |
|---|---|---|
| `POST /api/v1/admin/attendance/{attendanceId}/approve` (R-1) | Daily Attendance "Approve Day" | `POST /api/v1/admin/attendance/approvals/{approvalId}/approve`, `.../reject` and `POST /api/v1/admin/attendance/approvals/bulk-approve`. Add Reject with a reason. |
| `POST /api/v1/admin/attendance/{attendanceId}/units/approve` (R-2) | Daily Attendance "Approve Units" | The approvals queue, on the UNITS decision, with an optional `approvedUnits` (0 up to the units recorded). Reject pays 0 units. |
| `GET /api/v1/admin/vacancies/type-field-config` (R-3) | Vacancy form, Field Config | `GET /api/v1/admin/vacancies/type-rules` plus `GET /api/v1/admin/payroll/pay-options?vacancyType=`. Payout frequency is read-only. |
| `PUT /api/v1/admin/vacancies/type-field-config/{vacancyType}/{fieldKey}` (R-4) | Field Config screen | None. Delete the screen, its route, its menu entry and the `vacancy.manage_field_config` checks. |
| `/api/v1/admin/pay-components`, `/{id}`, `/{id}/status`, `/bulk-status` (R-6 to R-10) | Payroll → Configuration | Pay Structures (P1): read a version; edit in a draft with `expectedRevision`; then Activate. |
| `/api/v1/admin/pay-components/statutory-mappings`, `/current`, `/{id}`, `/{id}/status`, `/bulk-status` (R-11 to R-16) | Payroll → Configuration | The ticks in a Pay Structure version. Edit them in a draft (`PUT .../draft/statutory-categories` and the component form), then Activate. |
| `/api/v1/admin/payroll-rates`, `/current`, `/{id}`, `/{id}/status`, `/bulk-status` (R-17 to R-22) | Payroll → Configuration; the grace hint on Company Settings | Statutory categories (P2) and payroll settings (P4). Grace range: `GRACE_PERIOD_MIN_MINUTES` and `GRACE_PERIOD_MAX_MINUTES` from `GET /api/v1/admin/payroll/settings`. |
| `/api/v1/admin/payroll-settings`, `/current`, `/{id}`, `/{id}/status`, `/bulk-status` (R-23 to R-28) | Payroll → Configuration | `/api/v1/admin/payroll/settings`: read `current`; history by key, not id; preview; save with a reason and a future date; cancel future changes only. |

The old bulk status calls for rates, settings and statutory mappings have no replacement.

**Payroll calls in the pushed code that break or need changes: same path, new rules or fields**

| Call in the pushed code | What goes wrong today | What to change |
|---|---|---|
| `GET /api/v1/admin/payroll/credits` | Old filter values (TRIAL, FESTIVAL, OPEN, EARNINGS_CLOSED, PENDING_WALLET_CREDIT) give 400. It reads `grossEarning`. | Send only the new `statuses` and `creditTypes` (5.2, S5). Read `grossAmount`. |
| `GET /api/v1/admin/payroll/credits/{id}` | Shows N/A (reads `grossEarning`). | Read `grossAmount`, `workerStatutoryTotal`, `companyStatutoryTotal`, `fundTotal`, `totalDeductionsApplied`, `netAmount`, `minWageTopUp` and the `earnings[]`, `statutory[]` and `deductions[]` lines. |
| `POST /api/v1/admin/payroll/credits/sweep` | Shows "[object Object]". | Show the object: `daysProcessed`, `creditsCreated`, `problems[]`, `waiting[]` and the other counts. |
| `GET /api/v1/admin/deductions` | Hard-codes FOOD, ACCOMMODATION, TRAVEL and CUSTOM. | Filter with `deductionTypeIds` and `approvalStatuses`. Sort only by amount, recurring, approvalStatus or createdAt. |
| `POST /api/v1/admin/deductions` and `POST /api/v1/admin/deductions/bulk` | Every create gets 400 (it sends `deductionType`). | Send `deductionTypeId`: an ACTIVE type from `GET /api/v1/admin/payroll/deduction-types`. |
| `GET /api/v1/admin/payroll/anomalies` | Knows only 4 types. | Add MISSING_DOB, CORRECTION_LIMITED, DEDUCTION_OVER_WALL, MONTH_NET_NEGATIVE, RELEASE_SHORTFALL and ARREARS_NOT_AUTOMATIC. Hide Resolve on MONTH_NET_NEGATIVE. |
| `GET /api/v1/admin/payroll/month-close/{companyId}/{yearMonth}` | Misses the new fields. | Show `pendingNet` and `releasedNet`. |
| `POST /api/v1/admin/payroll/month-close/{companyId}/{yearMonth}/close-earnings` | Reads `creditsAdvanced`, which is gone. | Read `creditsReleased` and `changed`. Add "Release all". |
| `POST /api/v1/admin/payroll/month-close/{companyId}/{yearMonth}/close-fully` | New rules. | It needs the month released and its billing day reached. Otherwise show the 422 text. |
| `GET /api/v1/admin/payroll/reports/payslip` | Shows N/A (reads `totalGrossEarning`, `totalOvertimeGross`, `totalEmployeePf`). | Read `totalGross`, `earnings[]`, `workerStatutory[]`, `companyStatutory[]` (in a separate "for information" block), the new totals and `lineItems[]`. |
| `GET /api/v1/admin/payroll/reports/earning-calendar` | The rows changed. | One row per credit (not per line), with 6-decimal amounts. |
| `GET /api/v1/admin/payroll/reports/salary-sheet` | Shows N/A. | Each row has `totalGross`, `earnings[]`, `totalToFunds`, `totalWorkerStatutory`, `totalCompanyStatutory`, `totalDeductions`, `totalNet`, `pendingNet` and `releasedNet`. |
| `GET /api/v1/admin/payroll/reports/ecr-esic-file` | Now built from credit lines. | Check the fields against `docs/payroll-api.md` §6.5. |
| `GET /api/v1/admin/attendance/{id}`, `GET /api/v1/admin/attendance/reports/daily`, `GET /api/v1/admin/attendance/reports/monthly` | They read `approvalStatus`, `unitsApprovalStatus` and `approvalReason`. | Read `approvals[]`, and `credited` on the daily and monthly rows. |
| `GET /api/v1/admin/vacancies/{id}` | The old per-field pay settings are gone. | Read `payValues`. |
| `POST /api/v1/admin/vacancies`, `PUT /api/v1/admin/vacancies/{id}` | They send dead pay fields (`overtimeRateMultiplier`, `bonusPercent`, `elAmount`, `nightAllowanceAmount`, `payoutFrequency` and others). | Send `payValues` (from pay options), `overtimeAllowed` and the trial unit. Leave Festival Pay out. |
| `POST /api/v1/admin/vacancies/{id}/publish` | New strict pay checks. | Show the server's 422 text. |
| `GET /api/v1/admin/vacancies/{id}/cost-preview` | Reads `perWorkerSubtotal`, `employerPf`, `minimumWageRateSnapshot` and `hourlyEquivalentWageBase`, which are gone. | Build the cost card from `quote` and `totalForHeadcount`. |
| `POST /api/v1/admin/masterdata/minimum-wage-rates` | Allows today. Sends no `lateNotice` or reason. | The date must be tomorrow or later. Today or earlier only as a late notice (`lateNotice` true plus a reason, Super Admin only). Call `.../preview` first. |
| `POST /api/v1/admin/masterdata/minimum-wage-rates/{id}/status` and `.../bulk-status` | Shows Deactivate or Activate on every row. | Offer "Switch off" only before the start date. Never offer "Switch on". |
| `PUT /api/v1/admin/attendance/settings/{companyId}` | Still saves, but can't set the normal-day mode. | Add `normalDayApprovalMode` (AUTO or MANUAL). |

Still working, but with new answers to handle: manual entry (`DAY_CREDITED`), bulk manual entry (cap it at 200), check-in (`CHECK_IN_CLOSED`: nothing saved), check-out (`CHECK_OUT_CLOSED`: show it as information and refresh), and units (Piece Rate only; disable on a credited day).

**Must-change checklist**

The items come from `docs/frontend-atw-admin-changes.md`. P0 items fix what is broken or dead. P1 items add the new screens and rules. None was done in the pushed code of 23 Dec. Tick each one the frontend developer shows working.

| Item | What must change | Check in the meeting |
|---|---|---|
| P0-1 | Show every problem of a 422: field problems under inputs, the rest in a red box. | [ ] A 422 with several problems shows all of them. |
| P0-2 | Remove the old "Approve Day" and "Approve Units" calls. Use the approvals queue. | [ ] Approving gives no 404. |
| P0-3 | Daily and monthly pages read `approvals[]` and `credited`. | [ ] Approval badges and the credited lock show. |
| P0-4 | New labels: WEEK_OFF, SALARY_DAY, MISSING_DOB, RELEASED and the newer codes of steps 2a-2 to 2e. Remove TRIAL, FESTIVAL, OPEN, EARNINGS_CLOSED and PENDING_WALLET_CREDIT. | [ ] No blank status or type anywhere. |
| P0-5 | Attendance modals use the new texts, not the old approval fields. | [ ] The modals show no N/A. |
| P0-6 | Company Settings: grace range from payroll settings, and the normal-day mode. | [ ] The range hint shows. AUTO or MANUAL can be set. |
| P0-7 | Deduction create sends `deductionTypeId`. | [ ] Creating a deduction gives no 400. |
| P0-8 | The deductions list filters by deduction type. | [ ] The type filter works. |
| P0-9 | The credits list and detail read `grossAmount`. | [ ] Gross shows a number, not N/A. |
| P0-10 | Retry now shows the result object. | [ ] No "[object Object]". |
| P0-11 | The payslip, salary sheet and ECR read the new fields. | [ ] No N/A on the reports. |
| P0-12 | Vacancy form: `payValues`, no dead fields, the overtime 422, the trial lock, no Field Config call. | [ ] Create and publish a test vacancy. |
| P0-13 | The vacancy view cost card uses `quote` and `totalForHeadcount`. | [ ] The cost card shows numbers. |
| P0-14 | Hide the 2 dead menu entries (Payroll → Configuration and Field Config). | [ ] Both are gone from the menu. |
| P1-1 | The approvals queue screen. | [ ] Approve, reject with a reason, bulk approve. |
| P1-2 | The day view and "Correct this day". | [ ] The day's history opens. |
| P1-3 | Daily and monthly: decisions, the credited lock, counts. | [ ] Credited days look locked. |
| P1-4 | Manual entry, units, forgotten check-out, face punch: handle `DAY_CREDITED`, `CHECK_IN_CLOSED` and `CHECK_OUT_CLOSED`; cap bulk at 200. | [ ] Each 422 shows its message. |
| P1-5 | Payroll Setup: the 4 screens, the impact box, the type move. | [ ] P1 to P4 open and load. |
| P1-6 | Designation switches and the gross pay cap. | [ ] |
| P1-7 | Vacancy form: pay options, live cost, type rules, trial unit. | [ ] The live cost updates while typing. |
| P1-8 | Vacancy view: pay terms, quote, publish. | [ ] The pay terms periods show. |
| P1-9 | Credits: columns, filters, detail, the correction chain. | [ ] The new status filters work. |
| P1-10 | Retry now: the `problems[]` and `waiting[]` lists. | [ ] Waiting days show with their reasons. |
| P1-11 | Month close: Release, Release all, the month overview. | [ ] The overview loads. Release shows `creditsReleased`. |
| P1-12 | Reports and payslip: the Corrections block, and `companyStatutory[]` in a separate block. | [ ] |
| P1-13 | The correction dialog: preview, then submit with the fingerprint. | [ ] A 409 asks for a new preview. |
| P1-14 | The corrections list. | [ ] |
| P1-15 | Anomalies: the 5 newer types (4 from step 2a-2, and ARREARS_NOT_AUTOMATIC). MISSING_DOB is in P0-4. | [ ] |
| P1-16 | Late notices. | [ ] |
| P1-17 | Minimum wage: date rules, late notice, preview, status rules. | [ ] Today's date is refused unless it is a late notice. |
| P1-18 | Change notices. | [ ] It shows "Queued", never "Delivered". |
| P1-19 | Move, break lock, saved change, cancel. | [ ] |
| UI decisions | Hide Festival Pay on the vacancy form. Show the payslip's `companyStatutory[]` in a separate "for information" block. No "Enter manually" on an ONLINE_PUNCH day. | [ ] |

**Newer APIs to check one by one (steps 2a-2 to 2e)**

These went live from 25 to 27 Dec, after the pushed code. Ask the frontend developer to show each one.

| Step | API | What to check |
|---|---|---|
| 2a-2 | `POST /api/v1/admin/attendance/assignments/{assignmentId}/days/{date}/corrections/preview` | It shows the money effect, saves nothing and keeps the fingerprint. |
| 2a-2 | `POST /api/v1/admin/attendance/assignments/{assignmentId}/days/{date}/corrections` | It sends the reason and the fingerprint. On 409, it asks for a new preview. |
| 2a-2 | `GET /api/v1/admin/attendance/approvals/{approvalId}/correction-preview` | The checker sees the money effect before deciding. |
| 2a-2 | `POST /api/v1/admin/attendance/approvals/{approvalId}/approve` (on a CORRECTION) | It sends the latest fingerprint. Bulk approve refuses corrections (they come back in `failures`). |
| 2a-2 | `GET /api/v1/admin/payroll/corrections` | Filters by company, payroll month and `source` (`ATTENDANCE` or `LATE_NOTICE`). |
| 2a-2 | The payslip's Corrections block; the MONTH_NET_NEGATIVE anomaly | The block shows. There is no Resolve button on MONTH_NET_NEGATIVE. |
| 2a-3 | `POST /api/v1/admin/payroll/statutory-categories/{id}/versions` with `lateNotice` | A past date is allowed. If it only changes rates, arrears post within moments and the notice stays PENDING until the next night. |
| 2a-3 | `GET /api/v1/admin/payroll/late-notices` | Not paged. It shows the arrears. |
| 2b | No new endpoint: the Month days setting and `MONTH_END_ADJUSTMENT` credits | Calendar by default, so nothing is posted. On Fixed, a "Month-end adjustment (Dec 2026)" row on the December payslips of Salary workers with an unpaid absence, after the 01:00 walk on 1 Jan. |
| 2d | `POST /api/v1/admin/payroll/statutory-categories/{id}/versions/preview` and `POST /api/v1/admin/payroll/settings/preview` | The impact box: vacancies, workers, companies, money estimates. |
| 2d | `POST /api/v1/admin/masterdata/minimum-wage-rates/preview` | The same checks as create, plus the impact box. |
| 2d | `POST /api/v1/admin/masterdata/minimum-wage-rates` | Today or earlier: 422 unless a late notice. The same rate: 422. A future date that already has an ACTIVE rate for the same state and skill category: 409. |
| 2d | `POST /api/v1/admin/masterdata/minimum-wage-rates/{id}/status` and `.../bulk-status` | Switch off only before the start date. Switch on: 422. |
| 2d | `GET /api/v1/admin/payroll/change-notices` and `GET /api/v1/admin/payroll/change-notices/{id}` | "Queued", never "Delivered". The detail also needs `company.view`. |
| 2e | `GET /api/v1/admin/payroll/vacancies/{vacancyId}/pay-terms` | Periods with `changeKind` and `status`. 404 for an unpublished vacancy. |
| 2e | `POST /api/v1/admin/payroll/vacancies/pay-terms/move/preview` and `.../move` | Scope VACANCY or TYPE. At most 200 rows. A reason and a date from tomorrow. 409 if the terms changed while saving. |
| 2e | `POST /api/v1/admin/payroll/vacancies/{vacancyId}/pay-terms/break-lock/preview` and `.../break-lock` | 1 to 20 breakable values. Festival Pay is refused. |
| 2e | `GET /api/v1/admin/payroll/vacancies/pay-terms/changes/{changeId}` and `.../cancel` | One saved change (there is no list). Cancel works before its date, with a reason. |

The step 2d and 2e saves send real e-mails to company owners. Use test companies only.

## 10. Decisions waiting

Everything here is **Waiting for a decision**. Until each is answered, the backend keeps the interim behaviour described in sections 7 and 8.

### 10.1 Owner and PO

| Id | The question, simply | Why it matters |
|---|---|---|
| AW-16 (with lawyer §17 item 45) | When a move or lock break lowers pay for workers already on a vacancy, is a warning enough? Or must it be blocked, need the workers' consent, or need notice in advance? | Today nothing stops a pay cut from tomorrow. Only a yellow warning shows. Workers get no message. |
| AW-5, AW-6 | Confirm: a pay terms change starts only tomorrow (India date) or later, on any day of the month, and only after the vacancy's latest period. | No same-day or back-dated fix is possible. To use an earlier date, cancel the later change first. |
| AW-10, AW-11, AW-21 | Confirm: a type move takes every running vacancy of the type (with or without workers), skips blocked ones with a reason, and saves all in one go. | It decides how far one mass change reaches. |
| AW-13, AW-24 | Confirm: the preview money is per day only, exact for up to 200 vacancies, and leaves out Piece Rate and pay per event. | The preview money is a forecast, not a bill. |
| AW-8, AW-26 | Confirm: a lock break sets only the company's own choices inside the version's limits, and not Festival Pay until step 2f. | It decides what support staff can change for one vacancy. |
| AW-15, AW-27, AW-32 | Confirm: the change's reason never goes in the company e-mail. Confirm the e-mail titles and the save notes. | Companies read these texts. They get no explanation in the e-mail. |
| AQ-11 | Confirm the three Earned Leave rules. A leave draws 1 EL day only on a working day the worker is employed (not a week-off), if they did not work, and if a whole EL day is left. | It decides if a Salary worker's leave day is paid or unpaid. The rules are not in the spec. |
| AT-13 | A day inside a back-dated new statutory category can't be corrected later. Should it be replayed without the new category (not built)? | Those days are stuck. No correction request can fix them. |
| AS-45 to AS-66 (17 open) | Confirm the correction rules: what a correction may change; refusing a request that changes nothing, or while another waits on the day; how a day becomes absent; who approves; the audit; the change summary. | Testers check these rules on the correction screens. |
| AT-2, AT-16 to AT-31 | Confirm the late-notice choices: a credit with any capped or age-moved row gets no automatic arrears; a notice is DONE only after a pass that starts 10 minutes after the save, normally the next night. | All or nothing means more hand work. A notice finishes only the next night. |
| AG (two step 1d questions) | (1) Days of Pay and Flat Amount benefits pay nothing on overtime and week-off work credits. (2) A Salary Flat Amount benefit is spread over the days, so an absence cuts it. Are both right? | They change what workers get on extra pay and in months with absences. |
| Older build choices | Review the routine choices of steps 1b to 2a-1 (AE, AF, AG, AH, AI, AK, AP-4 to AP-10, AQ-1 to AQ-12, AS-35 to AS-42). | They define how pay is worked out. None has a recorded sign-off. |
| UI guide §8 (25 of 30 open) | With the backend lead and the frontend developer. Main ones: names on the credits list (#4); credited and face flags on the queue item (#5); `vacancyType` on the report row (#6); the grace-range permission (#8); a per-company block and UAN on the payslip (#9); the gross pay cap in the cost preview (#10); the work date's overtime mode (#17); where the late-notices view goes (#19). | Each one decides if the frontend keeps a workaround or the backend adds a field. |
| FRONTEND_HANDOVER §7 (6 open) | With the backend lead. Build the 6 open follow-ups (section 8), or keep the workarounds? | Until then the frontend does extra lookups, and some sorts can return 500. |

The rest, in numbers:

- 47 build choices are marked "owner to confirm": 17 for step 2a-2 (AS-45 to AS-66, less the 5 confirmed on 26 Dec) and 30 for step 2e (AW-5 to AW-34).
- 43 more numbered choices "wait for your review": AP-4 to AP-10 (7), AQ-1 to AQ-12 (12), AS-35 to AS-42 (8) and AT-16 to AT-31 (16).
- The lists of steps 1b to 1g (AE, AF, AG, AH, AI, AK) also wait, and so does 1 open point (AT-13).
- The UI guide has 25 of its 30 questions open (5 are marked decided, resolved or done). FRONTEND_HANDOVER §7 has 6 of 7 follow-ups open (1 fixed).

### 10.2 CA and lawyer

All 45 questions in plan §17 are still open: 30 for the CA, 12 for the lawyer and 3 for both. Several already have an interim answer built in. The main ones:

| Who | Question (plan §17) | Why it matters |
|---|---|---|
| CA | Items 7 and 40: month-end rounding. To the rupee or to the paisa? Which figure is rounded? Per worker or per establishment? Which way does a line round? | Step 2c is built on your interim answers (C1 to C9, plan §18 AZ). The CA's answers can change the setting "Month-end net rounding" and each statutory row's rounding; item 40 also asks about the EPF/EPS ₹1,801 split. |
| CA | Items 38 and 39: in Fixed month-days mode, should PF, ESIC, Bonus, EL and the ECR wages follow the adjusted month pay? Is Fixed N lawful when it takes a worked month to ₹0, or when N is above the month's days? | Production must stay on Calendar until this is answered. |
| CA | Item 15: the minimum-wage top-up formula (how Basic and Benefits are recalculated). | Automatic arrears for a late minimum wage wait for it. Today staff settle them by hand. |
| CA | Item 8: the 50% deduction rule. Per credit (as today) or per month? Which pay parts count? | It decides when deductions are cut. Corrections already raise DEDUCTION_OVER_WALL for hand settling. |
| CA | Items 16 and 37: are late-notice arrears right as built (paid in the first month not yet released)? How must the EPFO ECR and ESIC files show them? | The government files may be wrong until this is answered. |
| CA | Item 28: must the ECR "EPF wages" and "EPS wages" be capped at ₹15,000? Which base goes in each column? | Today the file sums uncapped bases. A seed run showed ₹17,726.48 EPF wages against a ₹1,800 contribution. |
| CA | Item 4: which wage ceilings apply to the employer rows (EPS, EDLI, admin charges)? | None are seeded, so EPS is 8.33% of the full wage. |
| CA | Items 1 to 3: are the tick defaults right (HRA and Conveyance left out of ESIC)? Is ESIC worked out on Basic only? Which wage decides ESIC eligibility for daily and hourly workers? | These seeds drive every PF and ESIC figure. |
| Lawyer | Item 32: payment deadlines (daily wages at the end of the shift, monthly by the 7th, leavers within two working days). How do they fit approval waits, billing day and the Salary release? | Billing day is limited to 2 to 7 until the answer. A leaver's waiting days can be paid late. |
| Lawyer | Item 22: are unpaid trials allowed on every vacancy type? | Trial pay is held and can be forfeited. |
| Lawyer | Item 35: within which legal limits may the wallet recover "to recover" amounts from later pay? | The wallet step needs this answer. |
| Lawyer | Item 45 (with AW-16): may pay go down for current workers, and on what terms? | Today a pay cut is only warned about. |

Two more come up in this guide: CA item 18 (day counts for the Salary publish check, section 8) and CA item 26 (GST on cancellation charges, step 2h).

## 11. Meeting checklist

### 11.1 Suggested agenda (about 60 minutes)

| Time | Topic | Who leads |
|---|---|---|
| 0 to 5 min | Which code? Confirm the branch and commit being shown, and that the build calls Azure dev (section 9). | Frontend developer |
| 5 to 10 min | Test set-up: two admin accounts, a Super Admin, payroll codes given on the Roles screen, test companies with test mailboxes. | Backend developer |
| 10 to 20 min | The broken screens: walk the P0 list (section 9). | Frontend developer |
| 20 to 35 min | Daily operations: approvals queue, attendance day, credits, Retry now, month close, reports. | Frontend developer |
| 35 to 45 min | Setup and vacancy pay: Payroll Setup, vacancy form, pay terms with Move and Break a lock, minimum wage, change notices. | Frontend developer |
| 45 to 55 min | Gaps and decisions: sections 8 and 10. | Backend developer and PO |
| 55 to 60 min | Agree next steps, owners and dates (11.4). | PO |

### 11.2 Questions for the frontend developer

1. Which branch and commit are you showing? Can you push it today, or share a preview link?
2. Does your build call Azure dev? Both `api-dev.anytimework.in` (the default) and the container-app address are the same server; only a different `NEXT_PUBLIC_ADMIN_API_URL` would change that.
3. Which of the 14 P0 items and the 19 P1 items are done?
4. Did you connect the step 2a-2 to 2e APIs (the last table in section 9)?
5. Does a 422 show every problem: field problems under inputs, others in a red box?
6. Do Super-Admin-only buttons use the `superAdmin` flag, not the `*` code?
7. On 401, do you refresh once and retry? On `SESSION_REVOKED`, do you log out?
8. Do you show money exactly as sent, with no maths in the browser? On the credits list, do you look up names once per distinct id, never once per row?
9. After a check-out, do you fetch the day again 2 to 3 seconds later to show "Credited"?
10. Do you sort only on supported fields, and always send the required true/false and number fields?
11. Is everything on the "Coming later" list hidden (section 7.4)?
12. Which test accounts and companies do you use? Are the owners' e-mails test mailboxes?

### 11.3 Questions for the PO

1. Pay cuts for current workers (AW-16): is a warning enough for now? Who asks the lawyer?
2. Pay terms changes only from tomorrow (AW-5, AW-6): agreed?
3. The preview money is a forecast, not a bill (AW-13, AW-24): agreed?
4. The three Earned Leave rules (AQ-11): agreed?
5. The two money questions from step 1d (AG): are both right?
6. The 6 open backend follow-ups: build them, or keep the frontend workarounds?
7. Who sends the CA and lawyer questions, and by when? Step 2c waits for CA items 7 and 40.
8. Is step 2f (company festival calendar and Festival Pay) still the next backend step?
9. Who may do the actions that can't be undone on Azure dev, and when?
10. When can the PO review the 47 "owner to confirm" choices, and which come first?

### 11.4 After the meeting

- Write down every decision with its id (for example AW-16 or AQ-11).
- Frontend developer: push the newer code to GitHub, or share the preview link.
- Backend developer: check the pushed code against the P0 and P1 lists. Tick the boxes in section 9.
- Backend developer: plan the follow-ups the PO approved, and update FRONTEND_HANDOVER.md §7.
- PO: send the open CA and lawyer questions. Start with CA items 1 to 4, 7, 8, 15, 16, 28 and 37 to 40, and lawyer items 22, 32, 35 and 45.
- Keep production on Calendar month days until CA items 38 and 39 are answered.
- Dates to know: from 00:00 IST on 1 Jan 2027, December can be released. At 01:00 on 5 Jan 2027 (billing day), the system approves attendance requests still pending from December or earlier (never corrections). It also releases December Salary for every company nobody released.
- Book the next meeting for after the frontend changes ship.
