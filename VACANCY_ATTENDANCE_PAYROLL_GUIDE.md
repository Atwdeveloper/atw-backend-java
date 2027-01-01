# Vacancy + Attendance + Payroll — Developer Learning Guide

This is a teacher-style walkthrough of the three modules you asked about, written for a backend developer
who knows the business (from the old Laravel app) but is still learning Spring Boot. It covers what each
module does, why it behaves the way it does, the full request→database flow, the complete database schema
(every table, every column, with example rows), and how the three modules talk to each other.

Everything here was read directly out of the real Flyway migrations (`V45`–`V86`) and the real service
classes (`VacancyService`, `VacancyApplicationService`, `AttendanceService`, `ManualAttendanceService`,
`AttendanceApprovalService`, `AttendanceCorrectionService`, `LeaveApplicationService`, `PayrollCreditSweepService`, `AttendanceDayCreditor`,
step 2b's `SalaryMonthPoster`, `AttendanceJobs`, the
new credit engine's `PayrollCreditService`, the correction engine's `PayrollCorrectionServiceImpl`, step 2a-3's
`LateNoticeArrearsServiceImpl` and step 2b's `MonthEndAdjuster` in `payroll/credit/application`, `PayrollMonthCloseService`,
`DeductionService`) — not guessed. Where the code
itself flags something as a judgment call, a known gap, or a question for you, that is called out explicitly.
(The old `PayrollSplitCalculator` and the old `payroll/application/PayrollCreditService` were deleted in payroll
redesign step 1f.)

**Companion references already in the repo** (API-contract level detail, endpoint-by-endpoint):
`docs/vacancy-api.md`, `docs/attendance-api.md`, `docs/payroll-api.md`, `FRONTEND_FEATURE_GUIDE.md`, and the
Postman collections under `postman/` (for these three modules: `ATW-Vacancy`, `ATW-Attendance` and
`ATW-Payroll`; the folder holds 12 collections plus a Local and an Azure dev environment). The frontend team's
entry point is `FRONTEND_HANDOVER.md`. This guide is the "why and how it fits together" layer underneath
those.

> **Payroll redesign step 1e (21 Dec 2026).** A vacancy no longer carries its own pay terms (bonus %, EL,
> overtime multiplier / minimum hours / base, night allowance) or a cost snapshot. Its pay comes from its type's
> **Pay Structure**; the company only picks the values the admin left open (`payValues`), and **publishing locks
> the pay terms in payroll** (`vacancy_pay_structure` + `vacancy_pay_component_value`). §2.3–§2.6 and the
> `vacancy` table below are updated. Full rules: `docs/payroll-api.md` §6.12 and
> `docs/payroll-redesign-plan.md` §18 AH.

> **Payroll redesign step 1f (21 Dec 2026) — credits on the new engine.** Every payroll credit is now worked
> out by the new engine from the vacancy's locked pay terms and saved as **lines**: one earning line per Pay
> Structure component and one statutory line per statutory row (no more fixed Basic/HRA/PF/ESIC columns).
> What changed for the business, in short:
> - **Salary month formula:** a Salary worker gets one `SALARY_DAY` credit for **every employed calendar day**
>   (salary ÷ days in the month), worked days and **week-offs alike**, so a full month pays exactly the
>   salary. Unpaid absences get nothing. (This fixes the old bug where Salary week-offs were never paid.)
> - **Worked week-off:** the normal day credit **plus** an extra `WEEK_OFF_WORK` credit.
> - **Overtime:** approved overtime becomes its own `OVERTIME` credit (only when the vacancy allows
>   overtime), never more than the time from the scheduled shift end (or the check-in, when later) to the
>   check-out (and nothing when that time is within the grace or below the "starts after" hours).
> - **Trial:** a trial day is a normal credit with `trial = true` (the `TRIAL` credit type is gone). An unpaid
>   trial keeps its credits `HELD`; **passed → released** (`OPEN`; since step 1i `PENDING` or `RELEASED`, §4.10),
>   **not passed when the assignment finishes → forfeited**.
> - **Settle:** the sweep runs the attendance close-out first, credits up to **yesterday**, reports failures
>   and waiting days, and keeps visiting an assignment until it is **settled** (finished, every day credited,
>   no `HELD` credit left).
>
> §4.2–§4.11, §5 and §6 below are updated. API changes: `docs/payroll-api.md` ("Breaking changes in step 1f")
> and `docs/attendance-api.md` §4.6. All build choices: `docs/payroll-redesign-plan.md` §18 AI.

> **Payroll redesign step 1g (22 Dec 2026) — fixed vacancy form rules.** What changed, in short:
> - **Field Config is gone.** `V76` drops the `vacancy_type_field_config` table and the
>   `vacancy.manage_field_config` permission; its two endpoints are deleted. Lunch, trial and week-off days are
>   on the form for every type, and the pay fields follow the type's Pay Structure (pay options).
> - **Payout frequency is fixed per type** in the new read-only table `vacancy_type_rule` (Salary `MONTHLY`;
>   Daily, Hourly and Piece Rate `DAILY`; `WEEKLY` is gone). The server copies it into the vacancy; the request
>   field is gone.
> - **Trial:** Salary in days, the other types in hours (the other unit is refused, and since `V77` a database
>   CHECK `chk_vacancy_trial_unit` enforces it too). The trial now locks at publish (Tier 1), and publish refuses a
>   trial no worker could pass.
> - **Overtime:** a vacancy may allow overtime only when its type's Pay Structure has an active Overtime Pay
>   (never Piece Rate).
> - **Bonus and Earned Leave** can't be made inactive in a Pay Structure any more.
>
> §2.3–§2.6, §2.9 (the `vacancy` table and the new `vacancy_type_rule` table), §3.6, §4.2, §4.9, §5 and §6 below
> are updated. All build choices: `docs/payroll-redesign-plan.md` §18 AJ-1 to AJ-6.

> **Payroll redesign step 1h-2 (22 Dec 2026) — attendance approvals as separate decisions.** What changed, in
> short:
> - **One row per decision.** `V78` adds the table `attendance_approval`: anything about a day that needs a
>   person's decision (a manual entry, a forgotten check-out, a late arrival, a normal day, overtime, week-off
>   work, Piece Rate units) is its own row, so a day can wait for several decisions at once and each is decided
>   on its own. The old one-approval columns on `attendance` (`approval_status`, `approval_reason`,
>   `approved_by_admin_id`, `approved_at`, `units_approval_status`, `units_approved_by_admin_id`,
>   `units_approved_at`) are copied over and dropped. This fixes the 22 Dec bug where an approved late arrival let
>   that day's overtime through without approval (plan §18 AL-2).
> - **One approvals queue** (`/api/v1/admin/attendance/approvals`): list with filters, summary counts, approve
>   (with an edit for overtime minutes, units and a forgotten check-out's time), **reject with a reason** (new),
>   bulk approve. The old `/{id}/approve` and `/{id}/units/approve` endpoints are gone. A read-only
>   `GET /api/v1/admin/attendance/{attendanceId}/history` shows one day with every decision and every edit.
> - **Time limits:** a check-in only inside its shift's check-in window (`EARLIEST_CHECK_IN_HOURS`, 2 hours
>   before the start, up to the shift end); a check-out only until the cut-off (`FORGOTTEN_CHECKOUT_CUTOFF_HOURS`,
>   4 hours after the shift end) — after that the day is flagged as a forgotten check-out. Two new Payroll
>   Settings: **26 keys** then (27 since step 1h-4 added `BILLING_DAY`). (Since the AO follow-up below the
>   check-out limit is the day's **closing time**.)
> - **Manual entry follows the punch rules** (same window, no future times, a check-out before the cut-off —
>   now the closing time — can't replace a face-verified check-in, records overtime); the forgotten check-out
>   flag waits for the shift end (since the AO follow-up, not once the assignment has ended) and flags a day
>   once.
> - **Company settings:** a new normal-day mode; overtime is `MANUAL` by default.
> - **Payroll** pays the approved overtime minutes and units, no week-off extra after a rejected week-off
>   decision, and waits while anything on a day is pending.
> - **Review fixes (AO-17 to AO-20):** a face-verified check-out is protected (its manual entry can't be
>   rejected, and a new entry can't change it: sending it back in the same minute counts as unchanged, and a
>   check-in after it gets a message that names the face check-out); a forgotten-check-out day can't be left
>   open again; no manual entry for a day payroll never pays (after the ending, a day-1 no-show, an application
>   never accepted), and the check-in must come before the moment the assignment ended; bulk entry enters a
>   repeated worker once, and the service re-checks the 200 limit and the units limits, counted the same way as
>   the request (a trailing zero is a decimal: `12.340` is refused); the queue's sort always ends with the id;
>   the reject reason is counted after trimming; the sweep walks a day only once its shift has ended and reads
>   each walk's days and decisions from one snapshot.
>
> §3.2–§3.7, §4.2, §4.4, §4.9, §5 and §6 below are updated. API: `docs/attendance-api.md` (§2.1–§2.3, §4.7). All
> build choices: `docs/payroll-redesign-plan.md` §18 AL, AN and AO-1 to AO-20.

> **AO follow-up to step 1h-2 (23 Dec 2026) — the review's questions AO-Q1 to AO-Q5, as decided on 22 Dec.** No
> new table, column, endpoint or migration. What changed, in short:
> - **The check-out closing time (AO-Q1).** A day takes its check-out until the **earlier** of its shift end plus
>   the cut-off (`FORGOTTEN_CHECKOUT_CUTOFF_HOURS` on that day) and the moment the next date's check-in opens (its
>   start minus `EARLIEST_CHECK_IN_HOURS` on that next date) — never before its own shift end. A 09:00–18:00 shift
>   still closes at 22:00; a very long shift closes sooner (a 24-hour shift at its own end), so a forgotten
>   check-out can no longer turn into overtime nobody worked. One formula,
>   `PayrollIngestionRequest.Shift.checkOutWindow`, serves attendance and publish (§3.2).
> - **Publish refuses overtime that could never be recorded (AO-Q2).** When Overtime Pay's "starts after" hours
>   don't fit inside that window, the vacancy pay quote has a block: the cost preview shows it and publish
>   refuses it (§2.5, §2.6).
> - **An ending flags the open day (AO-Q3).** Every ending (removal, auto-exit, day-1 no-show, extension clash)
>   publishes a `VacancyAssignmentEndedEvent`; after it commits, attendance flags the worker's open day as a
>   forgotten check-out (§3.3). An ended assignment takes no check-out, and a manual entry on it can't end after
>   the ending or stay open.
> - **Day 1 (AO-Q4).** An assignment's first working day is the first shift that hadn't ended when the worker was
>   accepted, never dated before the acceptance date (`ShiftCalendar`, §3.5). Check-in, manual entry, the
>   close-out, the payroll sweep, the extension-clash check, publish's trial fit and direct assign all use it.
> - **AO-Q5 decided:** an entry for an assignment that ended as a day-1 no-show stays refused.
>
> §2.4–§2.7, §2.9, §3.2, §3.3, §3.5, §3.7, §4.2, §4.4, §4.8, §5 and §6 below are updated. API:
> `docs/attendance-api.md` §2.1. The decisions: `docs/payroll-redesign-plan.md` §18 AO.

> **Payroll redesign step 1h-3 (23 Dec 2026) — credits on events, the credited-day lock and the payroll month**
> (plan §18 AP-1 to AP-10; migration `V79`). What changed, in short:
> - **Credits on events (AP-4).** When a request makes a day final — a check-out, an approval or rejection that
>   decides it, or a self-approved manual entry or units — attendance publishes an `AttendanceDayFinalizedEvent`
>   in the same transaction (kept in the `event_publication` outbox). After the commit,
>   `AttendanceDayFinalizedListener` credits the day in the background through `AttendanceDayCreditor`, the one
>   crediting routine the sweep's walk uses too. `DayPayStatus` is the one "is this day final?" rule. A pending
>   overtime or week-off decision now holds only its own extra credit, not the whole day (§4.4).
> - **The sweep becomes "retry now" (AP-5, AP-8).** It still runs the close-out, pays Salary week-offs (only it
>   does), settles finished assignments and credits any final day not credited yet. It walks each assignment from
>   the day after its **settled mark** (new table `attendance_pay_progress`, §3.7), no longer stops at a day that
>   waits (it reports the first), and walks the whole window again from day 1 before settling.
> - **The credited-day lock (AP-6).** A day payroll has credited is locked: a manual entry, units, or a decision
>   other than overtime or week-off work is refused with `422 DAY_CREDITED` (`CreditedDayLock`, four messages),
>   and attendance report rows carry a new `credited` flag. Every path that edits or credits a day takes its locks
>   in one global order. `V79` checks that no request that could no longer be decided is pending on a credited
>   day, and stops if one is (re-seed that database; §3.3, §3.7).
> - **Settled assignments (AP-1).** A manual entry or units on an assignment whose pay is settled is refused
>   (`422 BUSINESS_RULE_VIOLATION`, §3.3).
> - **`WEEK_OFF` (AP-3).** A manual entry rejected on one of the vacancy's week-off days makes the day `WEEK_OFF`
>   (an unworked week-off: never an absence; on Salary a paid day off, made by the sweep), §3.3, §3.5.
> - **The payroll month (AP-2, AP-7).** Every credit has a `payroll_month` next to its `credit_date`: the work
>   month, or — when the company had already fully closed it — the first later month that isn't. Held credits are
>   released into such a month too; the PF running totals, the closes, the pay slip, salary sheet and ECR/ESIC file
>   go by it (the earning calendar stays by work date); and a month can be closed only once it has ended (§4.8,
>   §4.10, §4.11). `V79` gave every existing credit its work month; an `OPEN` credit made the old way in an
>   already fully closed month stays there (re-seed development data to clear it).
>
> §3.1, §3.3, §3.5–§3.7, §4.4, §4.8, §4.10, §4.11, §5 and §6 below are updated. API: `docs/attendance-api.md`
> §2.4 and `docs/payroll-api.md` ("Changes in step 1h-3"). The decisions: `docs/payroll-redesign-plan.md` §18 AP.

> **Payroll redesign step 1h-4 (24 Dec 2026) — the background jobs** (plan §18 AJ-13, AJ-15, AJ-18, AJ-20, AL-5,
> AL-7; migration `V81`). What changed, in short:
> - **Three timers run inside the backend**, at India times whatever the server's zone, each on **one app copy at
>   a time** however many copies Azure starts (the new lease table `scheduled_job`). The daily rhythm is in §1:
>   - **every hour, at 5 past — forgotten check-outs:** every open day whose check-out has closed is flagged, and
>     every open day of an ended assignment (§3.3); a check-out after the flag, on a running assignment, still gets
>     `CHECK_OUT_CLOSED` while the flag waits for an approver (§3.2);
>   - **every night, at 01:00 — the nightly job:** the leave applications nobody answered become
>     `SILENTLY_APPROVED` (§3.4); on billing day the attendance requests still pending from earlier months are
>     approved by the system, `SYSTEM_APPROVED` (§3.3); then the payroll walk, exactly what "retry now" does (§4.4);
>   - **every 15 minutes — the outbox:** after-commit events whose listener failed are retried with a back-off,
>     the hopeless ones move to the new table `event_publication_dead_letter`, and finished ones are deleted after
>     7 days (§4.4). A restart no longer resends events.
> - **Billing day:** a new Payroll Setting `BILLING_DAY`, default the 5th (AJ-20; the spec says the 3rd): **27
>   keys** now (§4.2).
> - **"Retry now" is optional:** `POST /api/v1/admin/payroll/credits/sweep` is unchanged, but nobody has to press
>   it every day any more.
> - **Payroll Settings warn:** lowering the forgotten check-out cut-off, or raising the earliest check-in, warns
>   (never blocks) when published vacancies that allow overtime could no longer record it, in the preview's new
>   `warnings` and on saving (AO-Q2's reverse case, §4.2).
> - **Earned Leave on a leave approval** (explicit or silent): drawn only for one of the assignment's working days
>   (not a week-off) that the worker didn't work, with a whole EL day left; otherwise the leave is approved unpaid (§3.4). These
>   rules aren't in the spec and wait for your confirmation (§6).
> - **No job closes a month:** both closes stay admin actions (§4.10); AJ-20's release on billing day is step 1i.
>   *(Since step 1i the nightly job releases last month on billing day when nobody did; it still never fully
>   closes a month.)*
>
> §1, §3.2–§3.5, §3.7, §4.2, §4.4, §4.8, §4.10, §4.11, §5 and §6 below are updated. Operations (the optional
> settings, reading `scheduled_job`, the dead letters): `HANDOVER.md`, "Background jobs". The decisions:
> `docs/payroll-redesign-plan.md` §18.

> **Payroll redesign step 1i (24 Dec 2026) — Salary money: Pending and Released** (plan §18 AJ-19 to AJ-22 and
> AR; migration `V82`). What changed, in short:
> - **A credit's `status` is its money state:** `HELD` (an unpaid trial's pay, not payable yet), `PENDING` (Salary
>   pay waiting), `RELEASED` (officially credited; the wallet reads these, since wallet v1) or `FORFEITED`. `OPEN`,
>   `EARNINGS_CLOSED` and `PENDING_WALLET_CREDIT` are gone, and so is the credit's `payroll_month_close_id`; new
>   columns `vacancy_type`, `released_at` and `release_kind` (`AT_ONCE`, `MONTH_RELEASE`, `EXIT`) (§4.8, §4.11).
> - **Daily, Hourly and Piece Rate pay is Released at once; Salary pay waits** (every credit of a Salary
>   assignment, its overtime and week-off work too) until its month is released or the worker leaves (§4.10).
> - **"Release last month"** is the existing close-earnings action, now safe to press twice (`200`,
>   `changed: false`), for one company or, new, for all companies at once; a new month overview lists one month's
>   companies with their Pending and Released pay (§4.10).
> - **The nightly job gets a fourth step, the Salary release:** on billing day at 01:00, last month is released for
>   every company nobody released. Each nightly step now runs even when an earlier one fails (§1).
> - **Release at exit:** when a Salary assignment ends, or its vacancy's end date passes, its Pending pay is
>   released at once, by a new listener (`attendance.release-pay-at-exit`) and by the nightly walk; only that
>   assignment's pay (§4.10).
> - **Close fully** needs a released month and its billing day, and moves no credit; a month in the wrong state now
>   gets a clear `422` instead of a `500` (§4.10).
> - **Billing day** takes 2 to 7 (it was 2 to 28) until the lawyer answers on the payment deadlines (§4.2).
> - **"Released" is not "paid out":** no wallet exists yet, so no money moves. *(Since wallet v1,
>   `docs/wallet-api.md`: Released pay is what the worker can withdraw, and money moves when a withdrawal is paid.)*
>
> §1, §4.2, §4.8, §4.10, §4.11, §5 and §6 below are updated. API: `docs/payroll-api.md` ("Breaking changes in step
> 1i"). Operations: `HANDOVER.md`, "Background jobs". The decisions, your six answers and the known limits:
> `docs/payroll-redesign-plan.md` §18 AR.

> **Payroll redesign step 2a-2 (25 Dec 2026) — correction requests**, with step 2a-1's correction engine (plan §18
> AS; migrations `V83` and `V84`). What changed, in short:
> - **Step 2a-1 (`V83`), the correction engine:** a credited day's fix is a **new** credit of type `CORRECTION`,
>   positive or negative, worth what the day should pay minus what is already posted for it, line by line; a new
>   header table `payroll_correction` records why, who asked, who approved and the fingerprint of the amounts
>   reviewed (§4.10, §4.11). It had no endpoint of its own.
> - **Step 2a-2 (`V84`), correction requests:** an admin previews and sends a correction of a credited day with a
>   reason; a second admin approves it with the fingerprint of a fresh preview, and the approval writes the facts
>   and posts the `CORRECTION` credits in one transaction. A new approvals queue subject `CORRECTION`, new columns
>   on `attendance_approval`, a stricter self-approval (at most ₹5,000.00 of gross change, also for the day's
>   self-approved changes in all, nothing newly payable),
>   and billing day never approves one (§3.3, §3.7).
> - **The credited-day texts** now point to a correction request instead of "a payroll correction, which isn't
>   available yet" (§3.3).
> - **Money:** a correction is paid in its credit's month while that month isn't released, otherwise in the next one
>   that isn't, and starts by the credit's rule; a negative Released correction is "to recover" (§4.10).
> - **Anomalies:** four new types, `CORRECTION_LIMITED` and `DEDUCTION_OVER_WALL` (step 2a-1), `MONTH_NET_NEGATIVE`
>   (a worker's month net below zero; it resolves by itself) and `RELEASE_SHORTFALL` (step 2a-2), and a fifth
>   nightly step, the month-net re-check (§1, §4.9).
> - **Reports:** the pay slip's Corrections block and `toRecover`, the corrections list
>   (`GET /api/v1/admin/payroll/corrections`), and the salary sheet's day count (an interim rule, §4.10).
> - **Deploy:** `V84` only adds, so the version still serving keeps working; it runs on Azure dev since 25 Dec 2026.
>
> §1, §3.3, §3.7, §4.5, §4.9, §4.10, §4.11 and §6 below are updated. API: `docs/attendance-api.md` §4.8 and
> `docs/payroll-api.md` ("Changes in step 2a-2"). Operations: `HANDOVER.md`, "Background jobs". The decisions:
> `docs/payroll-redesign-plan.md` §18 AS.

> **Payroll redesign step 2a-3 (26 Dec 2026) — late-notice arrears** (plan §18 AT; migration `V85`). **On Azure dev
> since 26 Dec 2026 (V85).** What changed, in short:
> - **Arrears instead of a refusal:** when a Super Admin saves a late government notice (a statutory change for a date
>   that has already started) that only changes rates, payroll posts, for every credit already made for its dates,
>   one `CORRECTION` credit with a statutory line of the new kind `ARREARS` (base 0; the amount is the saved base ×
>   (new rate − old rate) ÷ 100), under a `payroll_correction` header with the source `LATE_NOTICE` and no maker or
>   checker. It is paid in the first month that isn't released and starts by the correction's rule (§4.10).
> - **When:** right after the save (an after-commit listener, `LateNoticeArrearsListener`) and every night (a sixth
>   nightly step, `Arrears`, §1). A 10-minute settle time keeps a rate notice `PENDING` until the nightly pass has
>   looked once more (§4.10).
> - **Settled by hand:** a notice that changes more than rates (`NOT_AUTOMATIC`) gets no arrears, and a credit whose
>   line isn't plain base × rate raises the new anomaly `ARREARS_NOT_AUTOMATIC` (§4.9).
> - **Corrections of fact** (§4.10): a day whose rates a late notice changed is no longer refused; it is worked out
>   under the statutory versions it was last priced under.
> - **New:** the table `payroll_late_notice_arrears` (one row per notice: `PENDING`, `DONE` or `NOT_AUTOMATIC`, §4.11)
>   and `GET /api/v1/admin/payroll/late-notices` for admins.
> - **Deploy:** `V85` only adds, so the version still serving keeps working; rolling back is safe only until the first
>   arrears or `ARREARS_NOT_AUTOMATIC` (`HANDOVER.md`).
>
> §1, §4.6, §4.9, §4.10, §4.11 and §6 below are updated. API: `docs/payroll-api.md` ("Changes in step 2a-3", §6.14)
> and `docs/attendance-api.md` §4.8. Operations: `HANDOVER.md`, "Late-notice arrears". The decisions:
> `docs/payroll-redesign-plan.md` §18 AT.

> **Payroll redesign step 2b (26 Dec 2026) — the Fixed month-end adjustment** (plan §18 AU; migration `V86`).
> **Built and tested 26 Dec 2026 (V86), on Azure dev since 26 Dec 2026, revision 0000085.** What changed, in short:
> - **Fixed Month days now changes pay:** in Fixed mode (Payroll Setting `MONTH_DAYS` = Fixed N) an unpaid absence
>   costs salary ÷ N instead of salary ÷ days in the month (the Salary day credit it doesn't get). At the month's
>   end payroll posts the difference as one new credit, `MONTH_END_ADJUSTMENT`, per Salary assignment and work month:
>   either sign, one earning line with no component, a month line that is never a day (§4.10). Example 4: ₹20,000, a
>   31-day month, 2 unpaid absences, Fixed 26 → −248.138958.
> - **Calendar mode (the default) changes nothing:** with nothing posted for the month, payroll answers "no change"
>   before it reads anything, so step 2b can never refuse or block anything in Calendar mode.
> - **No statutory on it yet:** no PF, ESIC, Bonus, EL, deductions or top-up until the CA confirms (its net is its
>   gross), so **keep Calendar in production**; the Payroll Settings preview of a change to Fixed now says so (§4.2).
> - **When:** the payroll walk checks each Salary month at its last employed day (§1, §4.4); an approved correction
>   or an Earned Leave draw for a past day sends a new event, `SalaryMonthChangedEvent` (listener
>   `attendance.salary-month-changed`); and a late-credited day of an ended month checks too. Each check posts only
>   the difference from what is already posted, as a new row.
> - **Reports:** a "Month-end adjustment (Oct 2026)" row on the pay slip and one "Month-end adjustment" row per
>   worker on the salary sheet, after the component rows; the earning calendar lists it last on its date; the
>   ECR/ESIC file never sees it; a negative one released after its month's Salary day pay is "to recover" (§4.10).
> - **No rounding change:** all of rule P's month-end rounding moved to step 2c (owner decision, 26 Dec), so today's
>   pay slip shows Example 4's adjustment as −₹248.13 (the interim rule rounds a negative figure toward zero).
> - **Deploy:** `V86` only adds, so the version still serving keeps working; rolling back is safe only until the first
>   adjustment (`HANDOVER.md`).
>
> §1, §3.3, §3.4, §4.2, §4.4, §4.5, §4.6, §4.9, §4.10, §4.11 and §6 below are updated. API: `docs/payroll-api.md`
> (the credits, the credit detail and the reports) and `docs/attendance-api.md`. Operations: `HANDOVER.md`, "The
> Fixed month-end adjustment". The decisions: `docs/payroll-redesign-plan.md` §18 AU (its CA questions: §17 items
> 38 to 44).

---

## Table of contents

1. [The big picture — how the three modules connect](#1-the-big-picture)
2. [Vacancy module](#2-vacancy-module)
3. [Attendance module](#3-attendance-module)
4. [Payroll module](#4-payroll-module)
5. [One worker's story across all three modules](#5-one-workers-story-across-all-three-modules)
6. [Known gaps and decisions still waiting on you](#6-known-gaps-and-decisions-still-waiting-on-you)

---

## 1. The big picture

Think of the three modules as a pipeline, left to right:

```
VACANCY                 ATTENDANCE                  PAYROLL
--------                 ----------                  -------
A company posts a   →    A worker checks in/out  →   Every settled attendance day
job opening              each day. The system        is converted into money:
("vacancy"), an           turns raw punches into      gross pay, PF/ESIC/gratuity,
admin assigns a           a day-level FACT:           deductions, net pay. Grouped
worker to it.             PRESENT / ABSENT /          into a monthly close per
                          ON_LEAVE, with approval      company so it can eventually
                          routing for anything          be paid out.
                          unusual.
```

* **Vacancy** answers: *what is the job, what does it pay, who is allowed to do it, is a worker currently
  assigned to it?*
* **Attendance** answers: *did the worker actually show up today, and what are the raw facts about that
  day (check-in/out time, late, overtime, on leave, absent)?*
* **Payroll** answers: *given those facts, how much money does the worker earn for that day, and how much
  of it is PF/ESIC/tax/deductions?*

Each module **only reaches into the module before it through a narrow, named interface** — never by
touching another module's database tables directly. This is a deliberate architecture rule (Spring
Modulith enforces it at build/test time — `ModularityTests`) so that, for example, the Payroll module can
never accidentally query `vacancy_application` directly; it can only ask Vacancy's own
`VacancyAssignmentLookupService` for a read-only summary. You'll see this pattern named explicitly
throughout: *"depends on the vacancy module ONLY through `VacancyAssignmentLookupService`, never a direct
repository/entity reference."*

One consequence worth knowing: **Payroll is not allowed to depend on Attendance, and Attendance is not
allowed to depend on Payroll "backwards"** (that would create a dependency cycle, which Spring Modulith
forbids and the build literally fails on). So the class that bridges attendance-facts → payroll-money,
`PayrollCreditSweepService`, deliberately **lives inside the Attendance module**, not the Payroll module —
because Attendance is the one module that is already allowed to depend on *both* Vacancy and Payroll at
once. This is probably the single most important architectural fact to remember when you're trying to find
"where does X happen" in the codebase.

**The daily rhythm — what runs by itself (since payroll step 1h-4, `V81`).** Besides the requests admins make,
three timers run inside the backend: Spring's `@Scheduled`, at India times whatever the server's zone. Think of
Laravel's task scheduler, but with no cron entry to add on the server. The attendance timers are
`AttendanceJobTimers` → `AttendanceJobs` (in the Attendance module, for the same reason as the sweep above); the
outbox timer is `OutboxMaintenanceJob` → `OutboxMaintenance` (in `shared/outbox`).

| When (India time) | Job (its `scheduled_job` name) | What it does |
|---|---|---|
| Every hour, at 5 past | Forgotten check-outs (`attendance.forgotten-checkouts`) | Flags as a forgotten check-out every open day (checked in, never checked out) whose check-out has closed, pre-filled for an approver, and every open day of an ended assignment (§3.3). A 09:00–18:00 shift with the 4-hour cut-off is flagged by the 22:05 run. |
| Every night, at 01:00 | Nightly (`attendance.nightly`) | Seven steps, in this order: (1) every leave application still `PENDING` whose leave date is yesterday or earlier becomes `SILENTLY_APPROVED` (§3.4); (2) once a month, on the first night on or after the **Billing day** (Payroll Setting `BILLING_DAY`, default the 5th), every attendance request still pending on a day before the 1st of this month, except correction requests (since step 2a-2), is approved by the system, `SYSTEM_APPROVED` (§3.3; its own row `attendance.billing-day-approvals`); (3) the payroll walk, exactly what "retry now" does: the close-out, Salary week-offs, a leaver's Salary pay released at exit, trial release and forfeit, crediting what the events left behind, settling (§4.4), and *(since step 2b; built and tested 26 Dec 2026, on Azure dev since 26 Dec 2026, revision 0000085)* each Salary month's Fixed month-end adjustment, checked when the walk reaches the month's last employed day (§4.10); (4) *(since 2 Jan 2027, plan §18 BC-5)* the **expiry**: every published vacancy past its end date whose last check-out has closed and whose bookings the walk has settled becomes `EXPIRED`, and its bookings end with `VACANCY_ENDED` (a cancelled vacancy's, once its kept day is over, with `VACANCY_CANCELLED`); (5) *(since step 1i)* the **Salary release**: from billing day on, last month is released for every company that hasn't released it, and so is any older month still holding Pending pay, with the System as who released it; never a full close (§4.10); (6) *(since step 2a-2)* the **month-net re-check**: every open `MONTH_NET_NEGATIVE` anomaly and every worker-month with a credit created or changed (a trial's release) in the last 2 days is checked again, so a month that two postings at the same moment left out of date is raised or resolved (§4.9); (7) *(since step 2a-3; on Azure dev since 26 Dec 2026)* the **late-notice arrears**: a pass for every live late government notice payroll hasn't finished with posts the arrears of the credits already made for its dates; last, so a long run never delays the Salary release, and a day that fails is counted and tried again the next night without failing this one (§4.10). Since step 1i each step runs even when an earlier one fails; the night is then saved as failed, and the 02:00–06:00 timers run all six again. |
| Every 15 minutes | Outbox (`outbox.maintenance`) | Retries the after-commit events whose listener failed (a day's credit, an ending's forgotten check-outs, an email, a KYC result) with a back-off, moves the hopeless ones to `event_publication_dead_letter`, and deletes finished ones after 7 days (§4.4). |

**One app copy at a time.** Azure can run several copies of the app, and every copy's timer fires.
`ScheduledJobRunner` lets only one of them do the work: it first claims the job's row in `scheduled_job` (a lease
that ends at `locked_until`: the method the ShedLock library uses, without the library, AL-5) and, when the run
succeeds, records the period it finished (the hour, the date, the month for the billing-day approvals, the minute
for the outbox). A second copy whose timer fires a moment later finds the lease taken or the period done, and
skips. A failed run leaves its period open, so the next timer tries it again; that is what the 02:00–06:00 timers
are for: they re-run a night that failed or found no copy running, and otherwise skip. Every job is safe to repeat
(each item has its own lock and check), so an overlap costs time, never money. No job closes a month (§4.10). The
optional settings (turning the timers off on a copy, changing their times, the outbox limits) and how to read the
jobs' state are in `HANDOVER.md`, "Background jobs".

---

## 2. Vacancy module

### 2.1 What it's for

A **vacancy** is one job posting: "Security Guard, Pune Plant 1, ₹700/day, 2 openings, Jan–Jun 2026." A
company doesn't hire workers directly — they post a vacancy, and an admin assigns real workers into its
open slots. The vacancy record is also where every pay term lives (the pay rate, the company's pay picks within its
type's Pay Structure, the overtime switch, the trial) — this is why it's the single most "locked down" entity in the whole backend:
once workers are relying on these terms, they can't be silently changed.

### 2.2 Lifecycle: DRAFT → PUBLISHED → (CANCELLED / EXPIRED)

```
         create()                    publish()                  cancel (admin, §5.4 of the API doc)
DRAFT ──────────────→  DRAFT  ─────────────────→  PUBLISHED  ───────────────────────────→  CANCELLED
                                                        │  nightly job, after the end date
                                                        ├──────────────────────────────────→  EXPIRED
                                                        └─ workers can be assigned once here
```

All three moves exist (2 Jan 2027). **Cancel** (step 2h) is an admin action for the company, with the Cancellation
Compensation shown first. **Expire** is the nightly job's "Expire" step, right after the payroll walk: once the end
date has passed, the last shift's check-out has closed and the payroll walk has settled every booking, the vacancy
becomes `EXPIRED` and every booking still active ends with `VACANCY_ENDED` (plan §18 BC-5). `EXPIRED` replaced the never-written `COMPLETED` (V102, which also
added the database check on the four values). The admin list shows `DRAFT` and `PUBLISHED` by default; `scope=HISTORY`
shows `EXPIRED` and `CANCELLED`.

* **DRAFT** — an admin is still configuring the posting. Almost everything can be freely edited.
* **PUBLISHED** — the vacancy is "live": workers can be assigned to it. From this point on, most of the
  commercial terms are frozen (see §2.4).
* A **DRAFT vacancy can be hard-deleted** (nothing points to it yet). A **PUBLISHED vacancy can never be
  deleted** — only cancelled. **CANCELLED** and **EXPIRED** vacancies can't be edited at all.

### 2.3 Vacancy types — the four shapes of "how this job pays"

| `vacancy_type` | `pay_rate` means... | Pay Structure (seed) | Has trial in... |
|---|---|---|---|
| `SALARY` | ₹ per **month** | Bonus and EL **on top** of the rate; the company may pick Bonus 8.33–20% and EL 1.25–3 days | **days** |
| `DAILY` | ₹ per **day** | Bonus 8.33% and EL 5% **inside** the rate, fixed | hours |
| `HOURLY` | ₹ per **hour** | as Daily | hours |
| `PIECE_RATE` | ₹ per **piece/unit completed** | as Daily, no Overtime Pay | hours |

The admin can change a Pay Structure (Payroll Setup); the company sees which values it may change from
`GET /api/v1/admin/payroll/pay-options?vacancyType=`. Since step 1g the form shows only the values the company
may change (`editable`); a fixed value is used silently and shown read-only in the cost preview.

**Overtime switch (step 1g).** The pay options' `overtimeOffered` is `true` when the type's Pay Structure in
force has an active Overtime Pay with a value (seeded: Salary, Daily and Hourly — not Piece Rate). Only then does
the form offer the vacancy's "Overtime allowed" switch, and only then may `overtime_allowed` be true. Otherwise
saving a draft is refused with a 422 and a `fieldErrors` entry on `overtimeAllowed` (*"Overtime can’t be allowed:
the Piece Rate Pay Structure in force has no active Overtime Pay. Turn overtime off."*, naming the vacancy's
type), and the same text blocks publish (§2.5). The check is payroll's (`VacancyPayTermsService.checkDraftPayTerms`,
which used to be `checkPayValues`), so it comes back together with any problems in the pay picks.

This single field quietly changes dozens of downstream formulas — minimum-wage comparisons, bonus-base
ceilings, the component split, the trial-pass calculation — and, since step 1g, three fixed rules: the trial's
unit (days for `SALARY`, hours for the rest, §2.4), whether overtime can be allowed (above), and the **payout
frequency** (`SALARY` monthly, every other type daily; the read-only `vacancy_type_rule` table, §2.9). It is a
**Tier 1 locked field** — can never change after publish.

### 2.4 Field locking — the single most important rule in this module

Once a vacancy is published, a company cannot quietly change the deal a worker already joined under. The
rules come in two tiers plus a few "directional" ones, enforced in `VacancyService.update()` against a
freshly row-locked copy of the vacancy (so two concurrent edits can never both "win"):

**Tier 1 — locked the instant status becomes `PUBLISHED`** (never editable again, for the life of the
posting):
`vacancy_type`, `designation_id`, `company_address_id`, `shift_start_time`, `shift_end_time`,
`lunch_duration_minutes`, `lunch_paid`, `food_provided`, `week_off_days`, `overtime_allowed`,
`payout_frequency` (set by the server, never by the request — see below), the pay picks (`vacancy_pay_value`,
compared as a set), `transport_safety_confirmed`, and since step 1g the trial: `trial_period_days`,
`trial_period_hours`, `trial_period_paid`.

**Tier 2 — locked only once PUBLISHED *and* at least one worker has ever joined** (`first_applicant_at` is
set): `start_date`, `auto_refill_enabled`, `minimum_rating`. (The trial was here too until step 1g.)

*Why the two-step Tier 2 gate?* Before anyone has joined, there's no one to protect from a changed deal, so
these fields can still move. The moment the first worker is actually placed, freezing them too. One catch since
step 1g: the trial is Tier 1 but `start_date` is Tier 2, so a published vacancy's start moved **later** (past the
old start and today) re-runs publish's trial-fit check on the new dates (`VacancyService.update`); a start that
leaves the trial no room is refused, since the trial itself can no longer shrink.

*Why is the trial Tier 1 now?* Step 1g follows the spec (§6.4): the trial locks the moment the vacancy is
published, whether or not a worker has joined — like the pay terms.

**The trial's rules (step 1g, `VacancyService.validateTrial`).** A `SALARY` vacancy's trial is in days
(`trial_period_days`), every other type's in paid hours (`trial_period_hours`). Sending the other unit is refused
with `400 VALIDATION_ERROR`: *"'trialPeriodHours' is not used by a SALARY vacancy: its trial is set in days
(trialPeriodDays). Leave trialPeriodHours empty."* or *"'trialPeriodDays' is only for a SALARY vacancy: a DAILY
vacancy's trial is set in hours (trialPeriodHours). Leave trialPeriodDays empty."* (the text names the vacancy's
own type). The value must stay within its Payroll Settings cap (`TRIAL_MAX_DAYS_SALARY` /
`TRIAL_MAX_HOURS_OTHER`, §4.2), else 422. These checks run on create, on every update while DRAFT, and once more
at publish against the cap in force that day (§2.5). Once the vacancy is published the trial can't change, so they
don't run again: resubmitting the same trial is a no-op, even if a cap was lowered since. Publish also checks that
the trial fits inside the vacancy (§2.5).

**Payout frequency (step 1g)** is no longer a request field. `VacancyService` copies it from the type's row in
`vacancy_type_rule` (§2.9) on create and on every update while DRAFT, so changing `vacancy_type` on a draft
changes it too. From publish on it stays as it was, even if the rule changes later.

**Directional only (can move one way forever, once published):**
* `pay_rate` — can only go **up**.
* `headcount_required` — can only go **up**, and can never drop below `headcount_filled` (workers already
  placed), in any status.
* `end_date` — can only be **extended** here, and only while it hasn't passed (plan §18 BC-1); moving it earlier is a
  **shorten**, done through the cancellation preview and confirm, which may charge Cancellation Compensation.

A submitted value that's *identical* to what's already there is always accepted as a no-op — it's only a
genuine *change* to a locked field that's rejected.

**A subtle extension rule**: if you extend `end_date` and a worker currently on this vacancy also happens
to have *another* active assignment elsewhere that would now overlap the newly-added days, that worker's
assignment on **this** vacancy is ended immediately (reason `EXTENSION_CONFLICT`) rather than silently
double-booking them. This also raises an auto-refill signal for the now-reopened slot (§2.8). The other
assignment's booked days count from its own day 1 (§3.5); one accepted after its vacancy's last shift books no
day, so it never clashes (AO follow-up). If the worker is checked in at that moment, attendance flags the open
day as a forgotten check-out pre-filled at the shift end: they finish the shift they were on (§3.3).

### 2.5 Publishing — the compliance gate that locks the pay terms

`publish()` is a **fail-closed gate**: every check below runs in order, and the very first failure throws —
nothing is silently skipped just because a value happens to be missing. It is one transaction, so a refusal
anywhere leaves the vacancy `DRAFT` with nothing locked.

1. Must currently be `DRAFT`.
2. If the shift overlaps the **night window** (Payroll Setting `NIGHT_SHIFT_WINDOW`, 22:00–06:00 from
   01-Jan-2026), `transport_safety_confirmed` must be true.
3. **Payroll quotes the vacancy and locks its pay terms** (`VacancyPayTermsService.lockAtPublish`). It takes the
   Pay Structure version in force today and the company's picks, finds the minimum wage (company address's state
   + designation's skill category; missing → rejected), and runs the same engine Try it uses. It refuses if a
   pick is no longer valid, or the quote has a **block**:
   * **minimum wage** — the engine's own check (spec §6.3): the rate must carry Basic at the minimum wage with
     the Included Benefits on top. Daily and Hourly are checked on the shift's paid hours, Salary on 26 days
     ("salary minimum-wage check: days") × 8 hours; Piece Rate is not checked. Example: a 4-hour ₹200 day is
     ₹45.28 an hour after its Benefits, above a ₹35.38 minimum, so it passes. A failure names the lowest
     passing rate;
   * Bonus % below the legal minimum, or Salary EL days below the floor (Overtime below the legal multiplier only
     **warns**).
   * `overtime_allowed` = true while the version has no active Overtime Pay (step 1g, §2.3).
   * overtime that could never be recorded (AO follow-up, plan §18 AO-Q2): overtime is recorded only from a
     check-out, and a day takes its check-out only until its closing time (§3.2). When Overtime Pay's "starts
     after" hours are at or beyond that window (counted in whole minutes), the block says so and names only the
     fixes that each help on their own, e.g. for the seeded 09:00–18:00 Daily vacancy with "starts after" 4 h:
     *"No overtime can be recorded on this vacancy: it starts after 4 h, but a check-out is taken only until 4 h
     after the shift end (the “Forgotten check-out cut-off” in Payroll Settings). Lower “starts after” to 3 h or
     ask a Super Admin to raise the cut-off."* (3 h publishes). It is checked on today's two settings
     (`PayStructureSettingsReader.checkOutLimits`), only when the vacancy allows overtime and its version offers
     it, and without the company's grace (the company may change its grace after publish).
   Otherwise it saves `vacancy_pay_structure` (the version, effective today) and `vacancy_pay_component_value`
   (**every** value in force, the fixed ones too), with the quote as JSON.
4. **The trial** (step 1g). First the cap in force **today** (`validateTrial` again: a draft saved under a higher
   cap is refused, because the trial can't change after publish). Then it **must fit**
   (`VacancyService.checkTrialFits`) inside the **working days** a worker can still join for: from day 1 of a
   worker joining now (§3.5: the later of `start_date` and today, or the next day when that day's shift has
   already ended; nobody can join before publish) to `end_date`, both included, minus the week-off days (an
   overnight shift counts on the day it starts). A worker passes a trial only by working **longer** than it (§3.6),
   so the vacancy must offer more than the trial: a `SALARY` trial needs more working days than its days; any other
   type needs more paid time (working days × the shift's paid time — the quote's `payableHours`, the shift minus an
   unpaid lunch) than its trial hours, compared in whole minutes. No trial (empty or 0) means nothing to check.
   Otherwise it rejects, e.g. *"The trial (4 hours) doesn't fit this vacancy: on 2026-12-01 it has 3 h of paid work
   (1 working day x 3 h), and a worker passes a trial only by working longer than it. Shorten the trial or extend
   the vacancy."* A 2-day Salary trial is refused on a vacancy with 2 working days and accepted on one with 3. A
   vacancy where a worker joining now would start after its end date gets *"The trial (1 day) doesn't fit this
   vacancy: a worker joining now would start on 2026-11-27, after its end date (2026-11-26), so no worker can work
   it. Extend the vacancy."*; a shift with no paid hours *"The trial (4 hours) can't be passed: this vacancy's shift
   has no paid hours."* The refusal rolls back step 3's lock too. The fit is checked again by `update` when a
   published vacancy's start date moves later (§2.4), with the paid minutes from payroll's lookup
   (`VacancyPayTermsService.paidMinutesPerShift`, the same formula the quote uses).
5. **Only for `SALARY`/`DAILY`**: if the designation has a `max_daily_gross_pay_cap` and the quote's gross pay
   per day (the rate plus the Benefits paid on top) exceeds it, resolve the `GROSS_PAY_CAP_ENFORCEMENT` setting
   — `WARN` publishes anyway with a warning on the response; `BLOCK` rejects outright (and the lock is rolled
   back).
6. Stamp `status = PUBLISHED`, `published_at`, and write a status-history row. The answer to "what was this
   vacancy's pay at the moment it went live?" is now the lock: `GET /api/v1/admin/payroll/vacancies/{id}/pay-terms`.

### 2.6 Cost preview — "what will this actually cost the company?"

A live, on-demand quote from payroll's engine (`GET` cost preview): one worker for one shift (Salary: one
month), with the platform fee and GST, plus `totalForHeadcount` = the grand total × the **current**
`headcount_required` (headcount can increase after publish). A DRAFT is quoted on today's Pay Structure version
with its picks (exactly what publish would do, blocks included — the overtime block of §2.5 step 3 among them);
a PUBLISHED vacancy on its **locked** version and values, with today's law, settings and minimum wage and its
current `pay_rate` (so the overtime block can show on a published vacancy too, after a settings change; there it
stops nothing). The trial-fit check (§2.5
step 4) is the vacancy's own check, not a block of the quote, so the preview doesn't show it.

### 2.7 Assigning and removing workers

This is `VacancyApplicationService` — the thing that turns an open slot into a real person doing the job.

**Direct-assign** (`directAssign`) — an admin places a worker straight into a `PUBLISHED` vacancy (there is
**no "worker applies, admin approves" flow in production use** — see §6). Checks, in order: vacancy is
`PUBLISHED`; there's an open slot (`headcount_filled < headcount_required`); the worker exists and is
active; the worker isn't *already* actively assigned to this same vacancy; and (AO follow-up,
`requireWorkingDayLeft`) a worker assigned now has a working day before `end_date`, counted from their day 1
(§3.5) — else `422` *"This vacancy has no working day left: a worker assigned now could first work on 2026-11-28,
after its end date (2026-11-27). Extend the vacancy's end date first."*, or *"This vacancy has no working day:
every day of the week is a week-off."* It is checked against the same moment that is saved as `responded_at`.
On success: increments
`headcount_filled`, and — only the very first time this vacancy ever gets an assignment — stamps
`first_applicant_at` (which is what flips on Tier 2 locking, §2.4).

**Remove worker** (`removeWorker`) — ends a worker's *currently active* assignment. Requires a
`removal_reason` (`PERFORMANCE`/`MISCONDUCT`/`ROLE_ENDED`/`OTHER`) and a 1–5 `exit_rating` — **unless** the
removal is `company_caused` (e.g. the company itself is suspended), in which case both are optional ("no
rating impact" when it isn't the worker's fault). Decrements `headcount_filled` and raises an auto-refill
signal if eligible. Like every ending, it publishes a `VacancyAssignmentEndedEvent` inside its transaction; once
that commits, attendance flags the worker's open day, if any, as a forgotten check-out (§3.3).

Both methods lock the **parent vacancy row** first and hold that lock for the whole transaction — this is
what makes it impossible for two concurrent assignments to ever overfill a vacancy, even under a genuine
race.

Note: one `vacancy_application` row represents **both** the historical decision (`status`: mostly always
`ACCEPTED` in practice) **and**, independently, whether that acceptance is still an active assignment today
(`assignment_ended_at`/`assignment_ended_reason`). `status` never moves away from `ACCEPTED` once an
assignment starts — "did it end" is a completely separate pair of columns. This lets a worker be
re-assigned to the same vacancy a second time later (after their first stint ends) without the database
thinking that's a contradiction.

### 2.8 Auto-refill signals — "this slot needs a replacement"

When a worker's assignment ends for any reason (removed, auto-exited by Attendance, an extension conflict),
`VacancyRefillSignalService` checks whether this vacancy still has an open slot, `auto_refill_enabled` is
true, and there's still enough runway left before `end_date` (≥ `AUTO_REFILL_MIN_DAYS_REMAINING`, 7 days by
default) — not worth chasing a replacement for a vacancy about to end anyway. If so, it raises an `OPEN`
signal row. **This is a signal only** — there is no worker-matching/outreach engine in this codebase at all
yet (that needs a worker-portal and a matching system that don't exist). An admin can see the open-signal
list and manually direct-assign a replacement, which automatically closes the signal.

### 2.9 Database tables — Vacancy module

#### `vacancy` — the job posting itself

| Column | Type | Notes |
|---|---|---|
| `id` | UUID PK | |
| `vacancy_code` | VARCHAR(20) UNIQUE | server-generated, `VAC` + 7-digit sequence, e.g. `VAC0000001` |
| `company_id` | UUID NOT NULL | FK → `company`, `RESTRICT` |
| `company_address_id` | UUID NOT NULL | FK → `company_address` — **composite** FK `(company_address_id, company_id)` so a mismatched pair is structurally impossible |
| `designation_id` | UUID NOT NULL | FK → `designation`, `RESTRICT` |
| `vacancy_type` | VARCHAR(20) | `SALARY` / `DAILY` / `HOURLY` / `PIECE_RATE` — Tier 1 |
| `status` | VARCHAR(20) default `DRAFT` | `DRAFT` / `PUBLISHED` / `CANCELLED` / `EXPIRED` (check `chk_vacancy_status`, V102) |
| `headcount_required` | INT | > 0; increase-only once published |
| `headcount_filled` | INT default 0 | system-maintained only, 0 ≤ x ≤ `headcount_required` |
| `pay_rate` | NUMERIC(10,2) | > 0; increase-only once published |
| `start_date` / `end_date` | DATE | end ≥ start; end extend-only once published — Tier 2 / directional |
| `shift_start_time` / `shift_end_time` | TIME | Tier 1 |
| `lunch_duration_minutes` | INT default 0 | Tier 1 |
| `lunch_paid` / `food_provided` | BOOLEAN default false | Tier 1 |
| `week_off_days` | VARCHAR(10)[] default `{}` | native Postgres text array of day names, e.g. `{SUNDAY}` — Tier 1 |
| `overtime_allowed` | BOOLEAN default false | true only when the type's Pay Structure has an active Overtime Pay (step 1g, §2.3) — Tier 1 |
| `payout_frequency` | VARCHAR(20) NOT NULL | `DAILY`/`MONTHLY` (CHECK; `V76` dropped `WEEKLY`, reset every existing row from its type's rule and made the column NOT NULL). Never sent by the client: copied from `vacancy_type_rule` on every save while DRAFT, fixed from publish on — Tier 1 |
| `transport_safety_confirmed` | BOOLEAN default false | Tier 1 |
| `trial_period_days` | INT nullable | SALARY trials only (refused on the other types; CHECK `chk_vacancy_trial_unit`, `V77`) — Tier 1 since step 1g (was Tier 2) |
| `trial_period_hours` | INT nullable | DAILY/HOURLY/PIECE_RATE trials only (refused on SALARY; same CHECK) — Tier 1 since step 1g (added V51) |
| `trial_period_paid` | BOOLEAN default false | Tier 1 since step 1g |
| `auto_refill_enabled` | BOOLEAN default true | Tier 2 (added V51) |
| `minimum_rating` | NUMERIC(2,1) nullable | Tier 2 |
| `first_applicant_at` | TIMESTAMPTZ nullable | set on first ever assignment; gates Tier 2 |
| `published_at` | TIMESTAMPTZ nullable | |
| `created_at`/`updated_at`/`created_by`/`updated_by`/`version` | audit columns | standard on every table in this schema |

`V73` (step 1e) dropped `overtime_rate_multiplier`, `overtime_minimum_hours`, `overtime_base`, `bonus_percent`,
`el_amount`, `night_allowance_amount`, `minimum_wage_rate_snapshot` and the four `cost_*` columns. Their
replacements:

| Table (owner) | What it holds |
|---|---|
| `vacancy_pay_value` (vacancy) | The company's picks: PK (`vacancy_id`, `pay_component_id`), `value` NUMERIC(14,4) ≥ 0, `starts_after_hours` 0–24 (Overtime Pay only). Free while DRAFT, Tier 1 once published. |
| `vacancy_pay_structure` (payroll) | One row per period of a vacancy's pay terms: `vacancy_id`, `pay_structure_version_id`, `effective_from` (UNIQUE per vacancy), `change_kind` (`PUBLISH` now; `MOVE` / `LOCK_BREAK` later), `reason`, `changed_by_admin_id`, `quote_snapshot` JSONB. |
| `vacancy_pay_component_value` (payroll) | The complete values of one period: every active Benefit and Extra Pay component with a value, UNIQUE (period, component). |

Already-published vacancies were backfilled with a `PUBLISH` period on the version in force on their publish date,
with that version's **default** values (`quote_snapshot = {"backfilled": true}`); their old values were not kept.
V80 then moved each backfilled period's start back to the vacancy's first day (the earliest of its start date, its
first attendance day and its publish date), so attendance from before the publish date can be credited.

**Example row** (what we'll follow through the rest of this guide):

| id | vacancy_code | company | designation | type | status | headcount req/filled | pay_rate | dates | shift |
|---|---|---|---|---|---|---|---|---|---|
| `vac-0001` | `VAC0000001` | BlueOak Facilities Pvt Ltd | Security Guard | `DAILY` | `PUBLISHED` | 2 / 1 | 700.00 | 2026-01-01 → 2026-06-30 | 09:00–18:00 |

#### `vacancy_status_history` — append-only audit trail

| Column | Type | Notes |
|---|---|---|
| `id` | UUID PK | |
| `vacancy_id` | UUID NOT NULL | FK → `vacancy`, `CASCADE` (a deleted DRAFT takes its own history with it) |
| `from_status` | VARCHAR(20) nullable | null on the very first row |
| `to_status` | VARCHAR(20) NOT NULL | |
| `reason` | VARCHAR(500) nullable | |
| `changed_by_admin_id` | UUID nullable | FK → `admin_user`, `SET NULL` |
| `changed_by_admin_email` | VARCHAR(320) nullable | snapshotted so history survives the admin's account later changing/leaving |
| audit columns | | |

**Example rows** for `vac-0001`: `(null → DRAFT)` on creation, `(DRAFT → PUBLISHED)` on publish.

#### `vacancy_type_rule` — each vacancy type's fixed rules (read-only, `V76`)

| Column | Type | Notes |
|---|---|---|
| `vacancy_type` | VARCHAR(20) PK | `SALARY` / `DAILY` / `HOURLY` / `PIECE_RATE` (CHECK) |
| `payout_frequency` | VARCHAR(20) NOT NULL | `DAILY` / `MONTHLY` (CHECK) — every vacancy of this type is paid out at this frequency |

Exactly 4 rows, seeded by `V76`:

| vacancy_type | payout_frequency |
|---|---|
| `SALARY` | `MONTHLY` |
| `DAILY` | `DAILY` |
| `HOURLY` | `DAILY` |
| `PIECE_RATE` | `DAILY` |

It is **read-only on purpose**: the rules are part of the product, not an admin setting. The entity
(`VacancyTypeRule`) is `@Immutable`, its repository only reads, and there is no API to change it — a new rule is a
new Flyway migration. The table has no audit columns. `VacancyTypeRuleService` gives `VacancyService` the
type's payout frequency on every save while DRAFT (one primary-key read, no cache); a missing row is a broken
migration, so the save fails loudly (500) instead of saving a vacancy without one. A published vacancy keeps the
value it had at publish, so a later rule change never touches it.

`GET /api/v1/admin/vacancies/type-rules` (permission `vacancy.view`) returns the rows as
`ApiResponse<List<VacancyTypeRuleResponse>>` — `{vacancyType, payoutFrequency}`, a plain list (not paged) in the
order `SALARY`, `DAILY`, `HOURLY`, `PIECE_RATE`. The vacancy form shows the payout frequency read-only from it.

This table replaced `vacancy_type_field_config` (V45, V51, V73: 20 rows saying, per type, whether five form
fields were shown and what to pre-fill when hidden — never enforced by the backend). `V76` dropped it together
with the `vacancy.manage_field_config` permission (its role grants went with it: `admin_role_permission`
cascades on delete), and the `GET /type-field-config` and `PUT /type-field-config/{vacancyType}/{fieldKey}`
endpoints were deleted. Now lunch, trial and week-off days are on the form for every type, the pay fields come
from the type's Pay Structure (pay options, §2.3), and the payout frequency comes from this table.

#### `vacancy_application` — one worker's application-or-assignment against one vacancy

This is the busiest table in the module — it doubles as both "the decision" and "is the assignment still
active," as explained in §2.7.

| Column | Type | Notes |
|---|---|---|
| `id` | UUID PK | |
| `vacancy_id` | UUID NOT NULL | FK → `vacancy`, `RESTRICT` |
| `worker_id` | UUID NOT NULL | FK → `worker`, `RESTRICT` |
| `status` | VARCHAR(20) default `PENDING` | `PENDING`/`ACCEPTED`/`REJECTED`/`WITHDRAWN` — only `ACCEPTED` is actually produced today |
| `assigned_by_admin_id` | UUID nullable | FK → `admin_user`, `SET NULL` |
| `responded_at` | TIMESTAMPTZ nullable | when the worker was accepted (direct assign stamps it at once); the assignment's day 1 is counted from it (§3.5) |
| `assignment_ended_at` | TIMESTAMPTZ nullable | **both null or both set** with `assignment_ended_reason` |
| `assignment_ended_reason` | VARCHAR(30) nullable | `AUTO_EXIT_ABSENCE`/`DAY1_NO_SHOW`/`COMPANY_REMOVAL`/`VACANCY_ENDED`/`VACANCY_CANCELLED`/`EXTENSION_CONFLICT` |
| `assignment_ended_by_admin_id` | UUID nullable | FK → `admin_user`, `SET NULL` |
| `exit_rating` | INT nullable | 1–5, required for `COMPANY_REMOVAL` unless `company_caused` |
| `removal_reason` | VARCHAR(20) nullable | `PERFORMANCE`/`MISCONDUCT`/`ROLE_ENDED`/`OTHER` — only meaningful for `COMPANY_REMOVAL` |
| `company_caused` | BOOLEAN default false | true = no rating/reason required |
| `source` | VARCHAR(20), no default since V103 | `WORKER_APPLIED` (unused scaffolding) / `ADMIN_ASSIGNED` (the real flow) |
| `payroll_settled_at` | TIMESTAMPTZ nullable | **`V75`, payroll step 1f:** stamped by the payroll sweep once the assignment is finished for payroll (every employed day credited, no `HELD` trial credit left); the sweep then stops visiting it (§4.4). It stays set: a vacancy whose end date has passed can't be extended any more (plan §18 BC-1), so nothing reopens it. Index `idx_vacancy_application_to_sweep` serves the sweep's "still to settle" list |
| UNIQUE (`vacancy_id`, `worker_id`) WHERE `status='ACCEPTED' AND assignment_ended_at IS NULL` | | at most one *currently active* assignment per worker per vacancy — but a worker CAN be reassigned after a prior stint ends |
| audit columns | | |

**Example row**: Ramesh Kumar assigned to `vac-0001` on 2026-01-05, `status=ACCEPTED`,
`source=ADMIN_ASSIGNED`, assignment still active (`assignment_ended_at = NULL`).

#### `vacancy_refill_signal` — "this slot needs a replacement"

| Column | Type | Notes |
|---|---|---|
| `id` | UUID PK | |
| `vacancy_id` | UUID NOT NULL | FK → `vacancy`, `CASCADE` |
| `triggered_at` | TIMESTAMPTZ NOT NULL | |
| `triggered_reason` | VARCHAR(30) | reuses `AssignmentEndedReason` values |
| `status` | VARCHAR(10) default `OPEN` | `OPEN`/`CLOSED` |
| `closed_at` | TIMESTAMPTZ nullable | |
| UNIQUE (`vacancy_id`) WHERE `status='OPEN'` | | at most one open signal per vacancy at a time |
| audit columns | | |

#### `vacancy_lock_override_log` — dropped by V103

This V45 placeholder for an admin "override a locked field, with a reason" log never had any code behind it.
`V103__vacancy_cleanup.sql` (2 Jan 2027, plan §18 BC-9) dropped it, refusing to if it held any row. Payroll's
lock break (step 2e, V89) is the real way to change a locked vacancy's pay terms.

(`vacancy_cancellation_tier` and `vacancy_cancellation`, the two other V45 placeholders, were dropped by
`V67__cleanup_unused_placeholders.sql` before the payroll redesign started. No code ever used them; the
redesign's Phase 2 Cancellation Compensation replaces them, with the windows kept in the Payroll Setting
`CANCELLATION_WINDOWS`.)

#### A small but important cross-module addition: `company_address`

V45 adds one constraint to the pre-existing `company_address` table: `UNIQUE (id, company_id)`. This exists
purely so `vacancy.company_address_id` can declare a **composite** foreign key against
`(company_address_id, company_id)` together — making it *structurally impossible in the database* for a
vacancy's address and its company to silently disagree, not just a service-layer check that could have a
bug.

---

## 3. Attendance module

### 3.1 What it's for

Attendance turns "did the worker show up" into a precise, auditable daily fact that Payroll can trust
without re-deriving anything itself. **This module never computes or stores money** — only raw time facts
(check-in/out instants, overtime minutes, units, status) and the decisions people made about them (since step
1h-2 one `attendance_approval` row per decision, §3.7). The payroll engine re-derives wages from these facts
later. Since payroll step 1h-3 attendance tells payroll the moment a day becomes final (an event, §4.4), and a
day payroll has credited is locked (§3.3).

### 3.2 Online check-in / check-out

A worker (via a device) calls check-in with a selfie photo + GPS. The flow (`AttendanceService.checkIn`, in
this order since step 1h-2):

1. The assignment must be currently active.
2. The assignment's **open days** (checked in, never checked out) are locked. One that still takes its
   check-out (before its closing time, below) refuses the check-in — "check out first". One **past** its closing
   time is flagged as a forgotten check-out (§3.3) and the check-in goes on (if the check-in is refused further down,
   the flag is rolled back with it and made again at the next punch).
3. **Which shift is it for?** The one whose **check-in window** holds the time: from `EARLIEST_CHECK_IN_HOURS`
   (a Payroll Setting, 2 hours) before the shift start **up to the shift end**. Outside every window the
   check-in is refused with `422 CHECK_IN_CLOSED` ("…The next check-in opens at 07:00 on 6 Dec 2026."), and
   nothing is saved. (Before step 1h-2 a check-in was accepted at any time.)
4. That shift's date must be one of the assignment's working days: from **day 1** (§3.5) to the vacancy's end
   date (`requireEmployedOn`). A date before day 1 because the worker was accepted after that shift gets a
   message that says so ("... the worker was accepted at 20:00 on 1 Dec 2026, too late for that shift."), and a
   worker accepted after the vacancy's last shift has no working days at all ("This assignment has no working
   days: ...").
5. No attendance row may already exist for that date.
6. **Face verification**, after every check above (so a request refused above never costs a call to the face
   service) — the photo must match the assigned worker (`FaceAuthService`, the separate Python face-auth
   microservice).
7. The assignment is read once more, fresh from the database (`VacancyAssignmentLookupService.isActive`, AO
   follow-up): the face call can take seconds, and an ending committed meanwhile has already flagged the open days
   it saw, so a day saved now would never be flagged. If it ended, the check-in is refused and nothing is saved.

**Which calendar date does a late-night check-in belong to?** A shift belongs to the date it **starts**: a
check-in at 01:15 for a 22:00–06:00 shift belongs to yesterday's shift. Since step 1h-2 this comes straight from
the window (`ShiftWindow`): the shift of date D takes check-ins from 2 hours before its start to its end, so a
check-in at 23:50 for a 00:00–08:00 shift belongs to **tomorrow's** shift (it used to be dated today, plan §18
AM-12). When two days' windows overlap (very long shifts), the next shift wins.

**Grace window, late arrival and the decisions a check-in opens.** Each company has a configurable grace period
(`attendance_setting`, default 30 minutes, 0–60 minute range). If the check-in is later than
`shift_start + grace`, it's a late arrival. Depending on the company's modes (`AUTO` = nothing to decide), the
check-in opens decisions in `attendance_approval` (§3.7): a `LATE_ARRIVAL` decision for a late arrival when
`late_arrival_approval_mode` is `MANUAL`, otherwise a `NORMAL_DAY` decision when the new
`normal_day_approval_mode` is `MANUAL` ("approve every day"); and a `WEEK_OFF_WORK` decision on a week-off day
when that mode is `MANUAL` — next to the other one. (Before step 1h-2 one `approval_reason` column held one
reason, so a late arrival on a week-off hid the week-off work.)

GPS/mock-location flags are stored **as raw facts only** — there is no real geofencing yet (no map data to
compare against), so nothing is ever blocked based on location.

**Check-out** (`AttendanceService.checkOut`) first locks the open days, then reads the assignment (so an ending
committed before that read is always seen). **An ended assignment takes no check-out** (AO follow-up, plan §18
AO-Q3): every open day is flagged as a forgotten check-out at its limit (§3.3) and the call is refused with
`422 CHECK_OUT_CLOSED`, naming the ending — no face check. Otherwise it checks **the closing time** (since step
1h-2, plan §18 AL-10; changed by AO-Q1): a shift takes its check-out until the **earlier** of its end plus
`FORGOTTEN_CHECKOUT_CUTOFF_HOURS` (a Payroll Setting, 4 hours; the value on that day) and the moment the next
date's check-in opens (its start minus `EARLIEST_CHECK_IN_HOURS`, the value on that next date) — never before its
own end (`AttendanceService.checkOutClosesAt`, built on `ShiftWindow.checkOutClosesAt`). So 22:00 for a
09:00–18:00 shift and 10:00 the next morning for 22:00–06:00, as before, but 04:00 for a 20-hour 06:00–02:00
shift, and 08:00 — its own end — for a 24-hour 08:00–08:00 shift, whose next check-in opens at 06:00 (from 06:00
to 07:59 a check-in is told to check out first; at 08:00 the open day is flagged and the check-in goes ahead).
The next date counts even when the worker can't work it (a week-off, or after the vacancy's end): the closing
time depends only on the vacancy's shift and the two settings. After the closing time the check-out is refused
with `422 CHECK_OUT_CLOSED`, **but the day is flagged as a forgotten check-out and that is saved** (the method
runs its work in its own transaction that commits, then throws — like a Laravel `DB::transaction()` that has
finished before the exception is thrown). Before this rule a next-morning check-out recorded every hour since
the shift end as overtime; before AO-Q1 a very long shift kept taking its check-out after the next shift's
check-in had opened, so a worker who forgot it was told to check out first, and that check-out recorded overtime
nobody worked. Otherwise it re-verifies the face, then computes four distinct outcomes exactly per the business spec's
worked example:

| Situation | Paid-to time | Decision opened? |
|---|---|---|
| Leaves **before** scheduled shift end | actual time (no grace applied) | none |
| Leaves **within grace** after shift end | scheduled shift end | none |
| Leaves **beyond grace**, but not enough extra time to count as overtime | still only scheduled shift end | none |
| Leaves beyond grace **and** meets the configured overtime minimum | full actual time past shift end is recorded as `overtime_minutes` (since step 1h counted from the check-in when the worker came after the shift end: in 19:00, out 21:00 after an 18:00 end = 120 minutes) | an `OVERTIME` decision when the company's overtime mode is `MANUAL` — the default since step 1h-2 (AJ-11) — **always**, whatever else the day waits for |

**A late check-out after the hourly job** (since step 1h-4, `AttendanceService.closedAndFlagged`). The hourly job
(§3.3) often flags a day before the worker tries to check out, so nothing is open any more. A check-out on a
running assignment then still gets the same `422 CHECK_OUT_CLOSED` (the same message, naming the closing time and
the pre-filled check-out), as long as the assignment's latest day is that flagged day and its `FORGOTTEN_CHECKOUT`
request is still pending. A day an admin flagged early (the flag action, after the shift end but before the
closing time) gets that answer only once its closing time has passed. Before that, once the request is decided, or
when the latest day isn't such a day, a check-out with nothing open gets `422 BUSINESS_RULE_VIOLATION` "No open
check-in to check out of on this assignment." An ended assignment with nothing open gets that refusal too, naming
when it ended.

### 3.3 Manual entry, bulk entry, "forgotten checkout", and the approvals queue

Sometimes a worker can't punch online (device issue, etc.) — an admin records it on their behalf
(`ManualAttendanceService`).

* **Single or bulk manual entry** — `checkInAt` is required (a manual entry always asserts "present," never
  "absent" — absence is a *derived* fact, not something manually asserted). `checkOutAt` is optional (shift
  may still be ongoing). Bulk applies the same date/time across **1 to 200** workers in one action (the limit is
  new in step 1h-2 and, since plan §18 AO-20, checked by the service too; a worker listed twice is entered once);
  each worker succeeds or fails independently in its own transaction (partial success is expected, not
  all-or-nothing) — every rule below, the assignment's ending included, is checked per worker — and since step
  1h-2 even an unexpected error is reported for its own item only.
* **Manual entry follows the punch rules** (since step 1h-2, plan §18 AO-5): the check-in must be inside the
  shift's check-in window (§3.2), no time may be in the future, the check-out must be before the shift's
  check-out closing time (§3.2) — the same limit a punch has, so no more overtime can be recorded by hand than
  by face and a mistyped next-morning check-out isn't saved as a night of overtime (AO-15); the shift end itself
  is always allowed, so a day that closes at its shift end (a 24-hour shift) can still be entered as the full
  shift — and **overtime is
  recorded from the entered times** (before, a manual entry never recorded overtime). It can't replace a face-verified
  check-in (flag a forgotten check-out instead), can't be made while that day's forgotten check-out waits for its
  decision, and on a day that was a forgotten check-out the check-out can't go past its limit (the shift end,
  or the moment the assignment ended when that came earlier). Since the
  review (plan §18 AO-17, AO-18): a **face-verified check-out** (the worker checked out by face on a day entered
  without one) can't be changed by an entry — leave the check-out out, or send it back in the same minute (the
  app shows times to the minute), and the exact punch stays, to the second; a different minute is refused, and a
  check-in after the face check-out is refused with a message asking for an earlier check-in (the face check-out
  can't change); a forgotten-check-out day that lost its check-out to a rejected entry must be given one again
  (no later than that limit); and the date must be a day payroll pays — nothing after the assignment ended,
  nothing for a day-1 no-show, nothing for an application never accepted (`AttendanceService.requireEmployedOn`,
  which check-in calls too). The ending day itself is fine, but the check-in must come before the moment the
  assignment ended, as a punch needs an active assignment: an auto-exit recorded at 00:15 leaves that date's
  09:00 shift unworkable, while a worker removed at 17:00 after working from 09:00 can still have that day
  entered (`ManualAttendanceService` checks this right after `requireEmployedOn`, before the check-in window).
  Since the AO follow-up the check-in also can't be before the worker was accepted (read to the minute, AO-Q4:
  day 1 can be the acceptance date itself, so the date check alone would let in a check-in from earlier that
  day); and on an ended assignment the check-out can't be after the ending — after an extension clash, after the
  later of the ending and that day's shift end (`AttendanceService.endingCap`) — nor left out (AO-Q3).
  Without a check-out it is refused when the assignment has ended, when the worker is checked in on another day,
  or once the day's closing time has passed (nobody could close it). It opens a `MANUAL_ENTRY` decision (plus
  `OVERTIME` / `WEEK_OFF_WORK` when they apply in Manual mode), with the recording admin as the maker. To correct
  an entry, enter the day again: the new request replaces the old one. A `WEEK_OFF` day (an entry rejected on a
  week-off day, since step 1h-3) that payroll hasn't credited can be entered again too, and becomes `PRESENT`.
* **Credited days and settled assignments** (since payroll step 1h-3, plan §18 AP-1, AP-6; `CreditedDayLock`): a
  manual entry is refused for any day of an assignment whose pay is settled (`payroll_settled_at` set, §4.4:
  `422 BUSINESS_RULE_VIOLATION`, checked right after the assignment is read), and for a day payroll has already
  credited (`422 DAY_CREDITED`, a new error code, checked after the employment checks and under the day's locks,
  before every time rule; on a week-off date with no row, or only a `WEEK_OFF` row, the message says it was
  credited as a paid day off). "Credited" means payroll holds any credit for that assignment and date, of any type
  or status (`HELD` and `FORFEITED` too); credits are never deleted, so a credited day never unlocks — since
  step 2a-2 changing one needs a correction request ("Correction requests" below), which posts new `CORRECTION`
  credits. The check is race-free because it runs while holding a lock every
  crediting path also takes: the attendance row (`FOR UPDATE`), or the assignment's **day lock** (a
  transaction-level advisory lock, `CreditedDayLock.lockDays`) when the day may have no row yet; every path takes
  its locks in one global order (day lock → attendance row → its decisions → payroll's locks), so two of them
  never wait for each other in a circle. A day whose month is already fully closed can still be entered: its
  credit is paid in the next month that isn't (§4.10). A saved entry moves the assignment's settled mark back to
  the day before it (§3.7), so the sweep walks that day again.
* **Maker-checker and self-approval** (plan §18 AO-3): the admin who entered a day (or its units) never decides
  it — a *different* admin with `attendance.approve` approves or rejects it in the queue. But if no **other,
  active** admin could approve it (another active super-admin, or another active admin holding the permission;
  since step 1h-2 a disabled admin no longer counts), demanding a second approver would deadlock the record
  forever — so the system stamps the maker's decisions `SELF_APPROVED` immediately instead of `PENDING`. A
  decision opened by the worker's own punch (late arrival, normal day, overtime, week-off) has no maker: any
  approver decides it. A correction request (since step 2a-2) self-approves only within stricter limits
  ("Correction requests" below).
* **Forgotten checkout** — the missing check-out is pre-filled with the day's **limit**
  (`AttendanceService.forgottenCheckoutLimit`): the **scheduled** shift-end time, or the moment the assignment
  ended when that came earlier (after an extension clash always the shift end) — never a guessed actual time, and
  never before the check-in. `check_out_prefilled` becomes true, no overtime is recorded, and a
  `FORGOTTEN_CHECKOUT` decision waits for a person. Since step 1h-2 a day is flagged by a check-out after the
  closing time, by the next check-in while it is still open past the closing time, or by the admin's explicit
  action — which waits until the shift has ended (since the AO follow-up, not once the assignment has ended) and
  flags a day only once (re-flagging used to reopen an already-approved day). **Since step 1h-4 the hourly job
  flags it too** (§1; `AttendanceJobs.flagClosedCheckOuts`): at 5 past every hour it takes every assignment with
  an open day (`AttendanceRepository.findAssignmentIdsWithOpenDay`) and calls
  `AttendanceService.flagForgottenCheckouts` for each, in its own transaction. That flags a running assignment's
  open day once its check-out has closed (`checkOutClosesAt`, §3.2), so a 09:00–18:00 shift with the 4-hour
  cut-off is flagged by the 22:05 run, and an ended assignment's open days at once; the decision has no maker
  (`requested_by_admin_id` NULL); on a running assignment, a late check-out for a day it flagged still gets
  `CHECK_OUT_CLOSED` while that request is pending (§3.2). One assignment that fails (a missing Payroll Setting,
  say) is logged and the others go on. Before step 1h-4 such a day stayed open until a punch or an admin
  flagged it (the punches still do). Since the AO follow-up an
  **ending** flags it too (plan §18 AO-Q3): every ending publishes a `VacancyAssignmentEndedEvent` inside its
  own transaction (Spring Modulith keeps it in the `event_publication` table, an "outbox"), and after that
  commits `VacancyAssignmentEndedListener` calls `AttendanceService.flagForgottenCheckouts` — think of a Laravel
  queued listener that runs after the commit. It runs asynchronously, at least once, and is safe to repeat (a
  flagged day is no longer open). An extension clash in the middle of a shift is pre-filled at a shift end still
  to come; approving it before then pays the same. An entry or check-in saved just after the listener ran can
  still leave a day open; the hourly job is the backstop (it flags an ended assignment's open days at its next
  run). The decision is never self-approved, but the admin who flagged it **may approve it** (the time comes from
  the shift or the ending, not from them); one still pending from an earlier month on billing day is approved by
  the system at its pre-filled time (below). It **can't be rejected**: it can only be *corrected downward* —
  approved with an edited time between the check-in and the limit, never later — and the edit is logged in
  `attendance_adjustment`. (The business spec also wants
  the *company owner specifically* to approve this — there's no company-portal login yet to enforce that
  distinction, so today any admin with the approve permission can do it; a known, documented limitation, plan
  §18 AO-14.)
* **PIECE_RATE units-completed** — `units_completed` (at most 8 digits and 2 decimals since step 1h-2, the
  column's size, checked by the request and, since AO-20, by the service too, both counting the digits as sent:
  a trailing zero is a decimal, so `12.340` is refused and `12.34` is taken) and its recorder stay on the
  attendance row; each figure opens a `UNITS` decision, always maker-checker. Recording again replaces the
  decision. The approver may approve the count **or fewer**, or reject it (0 units paid; the minimum-wage
  top-up still applies when `PIECE_RATE_MIN_WAGE_TOP_UP` is On, plan §18 AN-4). Only valid for a `PRESENT` day
  on a `PIECE_RATE` assignment. Since step 1h-3 units can't be recorded on a settled assignment or a credited day
  either (`422`, as above); since step 2a-2 a credited day's count is changed by a correction request (below).

**The approvals queue** (`AttendanceApprovalService`, `/api/v1/admin/attendance/approvals`, since step 1h-2,
plan §18 AO-12) is where every decision is made:

* **List** with filters (status, `PENDING` by default; subject; company / vacancy / assignment; attendance
  dates; overdue), paged, oldest request first (a requested sort always ends with the id, so paging is stable,
  AO-20); a **summary** with the pending and overdue counts per subject. A decision pending for 24 hours or more
  is **overdue** — only a flag and a count; reminder emails wait for the company portal (AL-6).
* **Approve** — as it stands, or with an edit for three subjects only: fewer overtime minutes, fewer units, an
  earlier forgotten check-out (AO-6). A `CORRECTION` (since step 2a-2) is approved only with the fingerprint of the
  approver's fresh preview ("Correction requests" below).
* **Reject** — always with a reason (1 to 500 characters, counted after trimming, AO-20). What it does depends
  on the subject: a rejected **manual entry makes the day an absence** (`ABSENT_EXCUSED` when a leave
  application that isn't rejected —
  pending, approved or silently approved, the close-out's rule — covers it, else `ABSENT_UNEXCUSED`, which counts
  toward the auto-exit; on one of the vacancy's week-off days `WEEK_OFF` instead, since step 1h-3, plan §18 AP-3:
  an unworked week-off, never an absence, on Salary a paid day off made by the next sweep), clears its times,
  overtime and units and retires its other decisions (AN-2, AO-7); a
  rejected late arrival or normal day is still paid for the time worked and stays as a flag (AJ-14, AN-3);
  rejected overtime isn't paid; rejected week-off work pays the hours but not the week-off extra; rejected units
  pay 0. A forgotten check-out can't be rejected. Nor can a manual entry whose day has a **face-verified
  check-out**: the punch proves the worker was there, and the rejection would erase it for good
  (`Attendance.rejectManualEntry` refuses it too) — correct the check-in by entering the day again without a
  check-out, then decide that entry (AO-17). A rejected correction (since step 2a-2) changes nothing: the day keeps
  its facts and pay.
* **Bulk approve** — 1 to 200 decisions, each approved as it stands in its own transaction; failures are
  listed per id. A `CORRECTION` always fails there (since step 2a-2): it is approved on its own, after its amounts
  are reviewed.
* **Billing day: the system decides what is left** (since step 1h-4, plan §18 AJ-15, AL-7;
  `AttendanceApprovalService.systemApprovePending`, called by the nightly job, §1). Once a month, on the first
  night on or after the **Billing day** (the Payroll Setting `BILLING_DAY` in force that day, default the 5th,
  §4.2), every request still `PENDING` on a day **before the 1st of the current month**, except a correction
  request (since step 2a-2), is approved by the system: `SYSTEM_APPROVED`, no admin (`decided_by_admin_id` NULL; the API shows the System actor as
  `{ "name": "System", "userType": "SYSTEM" }`, with no `id` key, because the API leaves out null fields),
  `decided_at` = then. Every subject but `CORRECTION`, as recorded: overtime for all the recorded minutes,
  units as recorded, a forgotten check-out at its pre-filled time (never reset to the shift end: an ended
  assignment's pre-fill can be earlier), late arrivals, normal days, week-off work and manual entries. Each goes
  the way an admin's approval goes (`lockForDecision`, with the system as the decider): the day and then the
  request are locked, it must still be pending, and on a credited day only overtime and week-off work pass (a correction
  request is never on the list: the query leaves it out, and the entity and `V84`'s CHECK refuse a system approval
  of one); only the two checks about a person don't apply (it needs no signed-in admin, and it is nobody's maker). Never a bulk
  `UPDATE`: each request has its own transaction, so one that can't be approved any more (decided after the list
  was read, or on a credited day) is skipped and logged, one that fails unexpectedly is logged with its error, and
  the others go on. A day left final publishes the day-final event, so payroll credits it moments later (§4.4).
  The run has its own `scheduled_job` row (`attendance.billing-day-approvals`, its period the month), so a missed
  night is caught up the next night, and a request about an earlier month entered after this month's run waits for
  the next billing day. A skipped request is not a failure, but if any request fails unexpectedly, that row is
  saved as FAILED and the month is not marked done (`AttendanceJobs.billingDayApprovals`; the rest of the nightly
  job goes on): the next night approves the ones still pending (the approved ones no longer are), until none
  fails. Requests that keep failing until the month ends are approved on the next month's billing day: a month
  late, not lost. With no Billing day in force the step is skipped and logged. *Example:* with Billing day
  5, the 01:00 run on 5 January approves everything still pending about 31 December or earlier; a request about
  3 January waits for 5 February.
* **Open the day** — `GET /api/v1/admin/attendance/{attendanceId}/history` (`attendance.view`, plan §18 AO-16;
  `ManualAttendanceService.getDetail`), read-only: the day with its current decisions, who entered it by hand,
  every decision ever made about it (oldest first, replaced and cancelled ones included) and every edit — the only
  way to read back the `attendance_adjustment` row an approver writes when moving a forgotten check-out's time.

Approve and reject lock the attendance row first, then the decision, so two admins deciding the same day queue
up; the second one is told the request is no longer waiting. A decided row never changes again (AO-2). Since
payroll step 1h-3 that is part of the global lock order above, and on a day payroll has credited only overtime,
week-off work and (since step 2a-2) correction requests can still be decided (overtime and week-off work each add or
skip only their own extra credit); any other request is refused with `422 DAY_CREDITED` (plan §18 AP-6). A decision that makes its day final publishes the day-final event, so
payroll credits the day moments after the commit (§4.4).

**Correction requests** (since payroll step 2a-2, plan §18 AS-43 to AS-66; `AttendanceCorrectionService`,
`AdminAttendanceCorrectionController`, migration `V84`). A credited day never unlocks for entries, units or ordinary
decisions, but since step 2a-2 it can be **corrected**: the day's facts change and payroll posts the difference as new
`CORRECTION` credits (§4.10), so nothing saved before is edited (the spec's "ledgers are append-only; corrections are
new rows"). Think of it as a maker-checker form whose submit carries a price tag:

* **Preview** (`POST /api/v1/admin/attendance/assignments/{assignmentId}/days/{date}/corrections/preview`,
  `attendance.manual_entry`): the maker sends the corrected facts (both times, or `absent: true`; Piece Rate units,
  left out to keep the approved ones; Manual-mode overtime minutes, left out for 0) and a reason (1 to 500
  characters). The service checks them in a fixed order (the refusals and their texts are in
  `docs/attendance-api.md` §4.8): a face-verified punch never changes, and any time sent in the same minute as the
  one on file is kept to the second (AS-46). It builds the corrected day without saving it and asks payroll what it
  would post (`PayrollCorrectionService.previewCorrection`): one change per credit of the day whose pay changes, the
  credit types the corrected day newly needs (`newCreditTypes`, made by normal crediting after the approval, AS-33),
  what is left as it is (`notCorrected`), the totals, and a **fingerprint** (a SHA-256 of what would be posted).
  Writes nothing.
* **Submit** (`POST .../corrections`), with that fingerprint, in one transaction: the assignment's day lock, then
  the row `FOR UPDATE` (a credited Salary week-off with no row first gets the `WEEK_OFF` row its paid day off stands
  for, AS-53; it moves no money and stays if the request is rejected), every check again, the preview again — a
  different fingerprint is `409` "The amounts changed since they were reviewed (the month was released, or another
  change reached this day). Review the correction again." — then a `CORRECTION` row in `attendance_approval` with
  the corrected facts, the prior facts, the reason and the previewed amounts (§3.7). It replaces any pending
  correction of the day.
* **Self-approval, stricter than for other requests** (AS-55): only when no other active admin holds
  `attendance.approve`, the absolute gross change is at most `SELF_APPROVAL_LIMIT` (₹5,000.00), the day's
  self-approved change in all is too (the stored `preview_gross_change` of the day's earlier `SELF_APPROVED`
  corrections, read from the whole history, added with their signs: a change can't be split into small
  self-approved ones), and `newCreditTypes` is empty (new types are priced only after approval, so their cost can't
  be measured before).
  Then the request is applied in the same transaction. Otherwise it waits, and the preview's `waitsBecause` says
  why. Billing day never approves one (`ApprovalSubject.systemApprovable()` is false for it, and `V84`'s
  `chk_attendance_approval_correction_not_system` refuses it too), so a request above the limit waits until a
  second approver exists.
* **Approve** (the queue's approve, with the `fingerprint` of the checker's own fresh preview,
  `GET /api/v1/admin/attendance/approvals/{approvalId}/correction-preview`): `AttendanceApprovalService.approveLocked`
  hands a pending `CORRECTION` to `AttendanceCorrectionService.approveLocked`, which, in the same transaction and
  holding the row and request locks, checks the stored facts again (the day may have changed since the submit);
  writes the facts to the day with the decisions they bring (a decided `UNITS` row for changed units, a decided
  `OVERTIME` row in Manual mode, a `WEEK_OFF_WORK` request on a newly worked week-off in Manual mode; a correction
  to absent ends the day's other decisions except week-off work); marks the request approved; has payroll post with
  the fingerprint (`PayrollCorrectionService.correctDay`: a `409` or `422` there rolls everything back); writes one
  `attendance_adjustment` row per changed field, by the checker, with the request's reason (AS-59); sends the
  day-final event, so new credit types are credited after the commit (not when payroll left a credit as it was,
  such as a forfeited trial day, AS-54); on a Salary assignment (since step 2b), publishes `SalaryMonthChangedEvent`,
  so the day's month gets its Fixed month-end adjustment checked again after the commit (§4.10); moves the settled
  mark back before the day; and, for a day corrected to an
  unexcused absence, runs the auto-exit check (AS-52). A retry of an approved correction answers `200` with the same
  item. Bulk approve refuses a correction ("A correction request is approved on its own, after reviewing its
  amounts: open it and approve it."), and the maker never approves their own.
* **Reject** records `REJECTED` with the reason; the day keeps its facts and pay.
* **While it waits it holds nothing** (`ApprovalSubject.holdsDay()` is false for `CORRECTION`, AS-57): the walk,
  settling and Salary paid days off ignore it, and the day stays paid as it was. The other way round, another
  request of the day still waiting blocks a correction ("4 Dec 2026 has an overtime request waiting for a decision.
  Decide it first, then correct the day.", AS-49), because a correction posted while overtime waits could pay twice.

### 3.4 Leave applications and EL (Earned Leave)

A worker's leave request, recorded by an admin on their behalf (again, no worker-portal self-service yet).

* **Must be applied strictly in the future** relative to today (before the shift it concerns).
* At most **one** leave application ever exists per (assignment, date) pair — even a rejected one blocks a
  second attempt for the same date.
* **Explicit decision** (`decide`) — approve or reject.
* **Silent approval** — the spec's own rule (§7.6, "no response = approved leave"): since step 1h-4 the nightly
  job (01:00, §1) calls `LeaveApplicationService.resolveSilentApprovals` with yesterday's date, so every
  application still `PENDING` whose leave date is yesterday or earlier is flipped to `SILENTLY_APPROVED` (same EL
  consequence as an explicit approval, `applyElIfEligible`). So a company can still answer during the leave day
  itself (`decide` has no date check); from 01:00 after it, silence means approved and `decide` refuses the
  application as already resolved. Each application is locked and re-checked in its own transaction, so one an
  admin decided meanwhile is left alone. Nothing in pay waits for it: the close-out already treats a pending
  leave like an approved one (§3.5). There is no HTTP endpoint for it.
* **EL consumption** (`applyElIfEligible`) — only for a **`SALARY`**-type vacancy. Approving (explicitly or
  silently) consumes exactly 1 EL day and marks the application `el_applied` (paid leave) only if all three hold
  (since step 1h-4's review): (1) the leave date is one of the assignment's working days (`EmployedDays`, the
  rule check-in and manual entry use: not for an application never accepted or a day-1 no-show, not before day
  1, after the vacancy's end date or after the assignment ended) and not a week-off (Salary already pays a
  week-off as a day off); (2) the worker's attendance that day isn't
  `PRESENT` (they didn't come to work after all); (3) at least one whole EL day remains at that company
  (`worker_el_balance`; a part-day balance such as 0.5 draws nothing, where before `WorkerElBalance.consume`
  threw and the approval failed). Otherwise the application is still approved (or silently approved),
  `el_applied` stays false and the day is unpaid: still "leave, not absence" for attendance purposes, never an
  unannounced absence. The spec (§7.6) only says an applied leave with EL balance is filled from EL and paid;
  these three rules aren't in it and wait for your confirmation (§6). Known limit: an EL day drawn by an
  approval made in advance stays drawn even if the worker then works that day. Since step 2b a draw for a day
  before today (normally the nightly silent approval) also publishes `SalaryMonthChangedEvent`, so that Salary
  month's Fixed month-end adjustment is checked again: the day turns from an unpaid absence into paid leave (§4.10).

### 3.5 Deriving absence, and the 3-day auto-exit rule

For every active assignment, a daily process (`closeOutMissedDays` — since payroll step 1f it runs as the
**first step of the payroll sweep**, §4.4, which since step 1h-4 the nightly job runs at 01:00, §1) walks
forward from the day after the assignment's **settled mark** (since step 1h-3, §3.7; before, the day after the
latest payroll credit) through yesterday (not from the newest attendance row: a day missed before a later
check-in is still found), and for every non-week-off day with **no punch at all**, creates a `SYSTEM_DERIVED`
row. Since step 1h-3 it takes the assignment's day lock first (§3.3), the lock a manual entry and the paying of a
row-less week-off take too. Since step 1h-2 it waits until a shift has ended (plan §18 AO-9): a night shift
ending this morning still takes its check-in until it ends, so it isn't marked absent before then (the payroll
sweep's walk stops at the same day: one shared rule, `AttendanceService.lastEndedShiftDate`, AO-19). It
never starts before the assignment's **day 1** (AO follow-up, plan §18 AO-Q4; `ShiftCalendar.firstEmployedDay`):
the shift of the date the worker was accepted — or of the vacancy's start date when that is later — unless that
shift had already ended at the acceptance; then the next date. Day 1 never goes back before the acceptance date:
a worker accepted at 01:00 on 2 Dec onto a 22:00–06:00 vacancy starts with the shift of 2 Dec at 22:00, not the
shift of 1 Dec still running. So a worker assigned a week before the vacancy starts is not absent, or a day-1
no-show, before it starts (step 1f), and one accepted at 20:00, after that day's 09:00–18:00 shift, starts the
next day (before AO-Q4 that day counted as missed); a worker accepted after the vacancy's last shift has no day
to close. Each missed day becomes:

* Covered by a leave application that isn't rejected (pending, approved or silently approved) →
  `ABSENT_EXCUSED` (never counts toward auto-exit).
* Otherwise → `ABSENT_UNEXCUSED`.

Since step 1h-2 there is a second way a day becomes an absence: an approver **rejects a manual entry** (§3.3).
The same leave rule picks excused or unexcused (plan §18 AO-7), and an unexcused one is checked against the
auto-exit below. On one of the vacancy's week-off days the rejection makes `WEEK_OFF` instead (since step 1h-3,
plan §18 AP-3): never an absence.

**Day-1 no-show**: if the first working day (not a week-off) from day 1 of a brand-new assignment has no punch
at all, the assignment is ended immediately with reason `DAY1_NO_SHOW` — this doesn't wait for 3 days. Only
while the worker has no attendance row at all (an unworked `WEEK_OFF` row doesn't count, step 1h-3): if the
worker came on a later day (the close-out ran after that check-in), the missed first day is an ordinary
`ABSENT_UNEXCUSED` day and the assignment goes on (step 1f review). When every day of the week is a week-off
there is no working day, so it never happens (`VacancyAssignmentSummary.firstWorkingDay` is null; the old code
looped for ever there). A day-1 no-show stays
final: a manual entry for it is refused (decided 22 Dec, plan §18 AO-Q5).

**3-consecutive-absence auto-exit**: otherwise, after each new `ABSENT_UNEXCUSED` day, the system checks the
last `AUTO_EXIT_ABSENCE_DAYS` (3, by default) attendance rows — if **all** of them are `ABSENT_UNEXCUSED`,
the assignment ends automatically with reason `AUTO_EXIT_ABSENCE`. Since step 1h-3 `WEEK_OFF` rows are left out
of those rows, exactly like a week-off with no row (plan §18 AP-3). Both of these endings flow through the
same `VacancyAssignmentEndingService` entry point the Vacancy module itself uses, so they also correctly
decrement `headcount_filled` and raise an auto-refill signal.

### 3.6 Trial pass/fail

`isTrialPassed` — purely about **cumulative paid worked time**, never wall-clock calendar time. A `SALARY`
vacancy's trial is expressed in **days** (that many of the shift's paid minutes: start to end minus an unpaid
lunch); every other type expresses it directly in **hours**. Since step 1h (plan §18 AL-8, a 22 Dec bug fix) each
day counts its share of the shift's paid minutes — the same measure payroll pays by and the publish fit check
uses — so time before or after the shift and an unpaid lunch never count, overtime never counts, and a day still
waiting for a decision about the day itself (a manual entry, forgotten check-out, late arrival or normal day) —
or, for Piece Rate, for its units — counts nothing yet; a pending overtime or week-off decision doesn't hold it
back, because it never changes the time inside the shift (step 1h-2, plan §18 AO-1). Since step 1h-3 one rule,
`DayPayStatus`, decides this for the trial clock, the background credit and the sweep (AP-4). A paid-leave day
counts one shift's paid minutes. *Example:* an 8-hour trial on a 9:00–18:00 shift with a 1-hour unpaid lunch is
not passed by one full day (480 paid minutes, not more than 8 hours); it used to be (540 minutes counted). The
trial is "passed" only once worked time is *strictly greater* than the threshold (per the business spec's own
worked example: exactly 4h00m is "not yet passed," only 4h01m+ is). This is re-evaluated fresh every time it's asked
— it never gets written down as a one-time flag. Since step 1g the unit is enforced when the vacancy is saved (the
other unit is refused, §2.4), and publish uses this same "strictly greater" rule to refuse a trial no worker could
pass inside the vacancy's working days (§2.5 step 4).

### 3.7 Database tables — Attendance module

#### `attendance` — one calendar day's fact for one assignment

| Column | Type | Notes |
|---|---|---|
| `id` | UUID PK | |
| `vacancy_application_id` | UUID NOT NULL | FK → `vacancy_application`, `RESTRICT` |
| `attendance_date` | DATE NOT NULL | UNIQUE with `vacancy_application_id` — one row per calendar day |
| `status` | VARCHAR(20) | `PRESENT`/`ON_LEAVE_PAID`/`ABSENT_EXCUSED`/`ABSENT_UNEXCUSED`/`WEEK_OFF` — `WEEK_OFF` since step 1h-3 with no DDL (the column has no CHECK): an unworked week-off, today only a manual entry rejected on a week-off day |
| `entry_method` | VARCHAR(20) | `ONLINE_PUNCH`/`MANUAL`/`SYSTEM_DERIVED` |
| `check_in_at` / `check_in_latitude` / `check_in_longitude` | TIMESTAMPTZ / DOUBLE | raw facts, never validated against a geofence |
| `check_in_mock_location` | BOOLEAN default false | device-reported "fake GPS" flag |
| `check_in_device_id` | VARCHAR(255) nullable | |
| `check_in_face_verified` / `check_in_face_score` | BOOLEAN / DOUBLE (-1..1) | |
| `check_out_at` / `check_out_latitude` / `check_out_longitude` / `check_out_mock_location` / `check_out_device_id` / `check_out_face_verified` / `check_out_face_score` | mirror of the check-in columns | |
| `check_out_prefilled` | BOOLEAN default false | true once the day is flagged as a forgotten check-out (the admin action, a late check-out, the next check-in, the assignment's ending or, since step 1h-4, the hourly job, §3.3) — stays true for good |
| `is_bulk_entry` | BOOLEAN default false | true only for a bulk manual-entry row |
| `overtime_minutes` | INT nullable | ≥ 0 — the overtime **recorded**; what payroll pays is decided on the `OVERTIME` decision (§4.9) |
| `recorded_by_admin_id` | UUID nullable | FK → `admin_user`, `SET NULL` — who entered the day by hand |
| `units_completed` | NUMERIC(10,2) nullable | **PIECE_RATE only** — added V63; the units **recorded** (its decision is a `UNITS` row in `attendance_approval`) |
| `units_recorded_by_admin_id` | UUID nullable | who recorded the units; since `V78` set exactly when `units_completed` is (`chk_attendance_units_recorded_pair`) |
| audit columns | | |

The approval columns (`approval_status`, `approval_reason`, `approved_by_admin_id`, `approved_at`,
`units_approval_status`, `units_approved_by_admin_id`, `units_approved_at`) were **dropped in `V78`** (step
1h-2), after their decisions were copied into `attendance_approval` (below). `V78` also adds the partial index
`idx_attendance_open_check_in` (`vacancy_application_id` where checked in and not checked out), which every punch
uses to find the open day.

**Example row**: Ramesh Kumar, `attendance_date = 2026-01-05`, `status=PRESENT`, `entry_method=ONLINE_PUNCH`,
checked in 09:08 (8 min late — within the 30-min grace, so no `LATE_ARRIVAL` decision), checked out 18:02
(within grace, no overtime).

#### `attendance_approval` — one row per decision about a day (since `V78`, step 1h-2)

Anything about a day that needs a person's decision is its own row (plan §18 AL-2, AO-2). A day has **at most one
current row per subject** ("current" = `superseded_at IS NULL`); older ones stay as history.

| Column | Type | Notes |
|---|---|---|
| `id` | UUID PK | the `{approvalId}` of the queue's approve/reject |
| `attendance_id` | UUID NOT NULL | FK → `attendance`, `CASCADE` |
| `subject` | VARCHAR(30) NOT NULL | `MANUAL_ENTRY`/`FORGOTTEN_CHECKOUT`/`LATE_ARRIVAL`/`NORMAL_DAY`/`OVERTIME`/`WEEK_OFF_WORK`/`UNITS`/`CORRECTION` (CHECK; `CORRECTION` since `V84`, step 2a-2) |
| `status` | VARCHAR(20) NOT NULL | `PENDING`/`APPROVED`/`SELF_APPROVED`/`SYSTEM_APPROVED`/`REJECTED`/`CANCELLED` (CHECK). `SYSTEM_APPROVED` is written by the billing-day approvals (since step 1h-4, AL-7, §3.3), never on a `CORRECTION` (`V84`'s `chk_attendance_approval_correction_not_system`) |
| `requested_by_admin_id` | UUID nullable | FK → `admin_user`, `SET NULL` — the **maker**: who entered the day or the units, flagged the forgotten check-out, or asked for the correction; NULL when the worker's punch or the system asked |
| `requested_at` | TIMESTAMPTZ NOT NULL | when it was asked; pending for 24 hours or more = overdue |
| `requested_minutes` / `approved_minutes` | INT nullable | `OVERTIME` only: the minutes recorded / the minutes approved (1 up to the recorded ones, set once approved) |
| `requested_units` / `approved_units` | NUMERIC(10,2) nullable | `UNITS` only: the units recorded / the units approved (0 up to the recorded ones, set once approved) |
| `entered_check_in_at` / `entered_check_out_at` | TIMESTAMPTZ nullable | `MANUAL_ENTRY` only: the times the admin entered — kept even after a rejection clears them from the day (AN-2) |
| `decided_by_admin_id` / `decided_at` | UUID / TIMESTAMPTZ nullable | who decided and when; `decided_at` is set exactly when the row is no longer `PENDING` (a cancelled row: when it was cancelled, no admin; a `SYSTEM_APPROVED` row: when the system approved it, no admin); an admin only on `APPROVED`/`SELF_APPROVED`/`REJECTED` |
| `reject_reason` | VARCHAR(500) nullable | set exactly when `REJECTED`, never blank |
| `superseded_at` | TIMESTAMPTZ nullable | when it stopped being current: a newer request of the same subject replaced it, or it no longer applied (below); NULL = current. A `PENDING` row is always current; a `CANCELLED` one never is |
| `request_reason`; `corrected_check_in_at` / `corrected_check_out_at`, `corrected_units` NUMERIC(10,2), `corrected_overtime_minutes`, `marks_absent` BOOLEAN NOT NULL default false; `prior_status`, `prior_check_in_at` / `prior_check_out_at`, `prior_units`, `prior_overtime_minutes`; `preview_fingerprint` VARCHAR(64), `preview_gross_change` / `preview_net_change` NUMERIC(14,6) | nullable (but `marks_absent`) | **`V84`, step 2a-2**, a `CORRECTION` row only (`chk_attendance_approval_correction_columns` keeps them empty, `marks_absent` false, on every other subject): the maker's reason; the corrected facts (both times, units, overtime minutes, or `marks_absent`); the day's facts when the correction was asked for, kept for the audit; and the preview the maker reviewed (its fingerprint and its gross and net change, so the queue shows the amounts without running the payroll engine per row). Other CHECKs: `_required` (the reason, the prior status and the preview), `_facts` (absent with no times, units or minutes, or both times with the check-out after the check-in), `_numbers` (no negative number) and `_not_system` (never `SYSTEM_APPROVED`) |
| audit columns + `version` | | optimistic locking |

Other CHECKs: a `FORGOTTEN_CHECKOUT` row is never `REJECTED` or `SELF_APPROVED` (a person approves it — the
business spec's §0.4 and §7.5, as the migration notes — or, still pending from an earlier month on billing day,
the system: `SYSTEM_APPROVED` is allowed); the minutes, units and entered times appear only on their own subject.
Indexes: the unique partial index `uq_attendance_approval_current` on (`attendance_id`, `subject`) where
`superseded_at IS NULL` (the backstop for two requests racing on the same day),
`idx_attendance_approval_attendance_id` (a day's history, oldest first) and
`idx_attendance_approval_status_requested_at` (the queue: by status, oldest request first).

**A decided row never changes.** A new request of the same subject on the same day (the day entered again, units
recorded again, a correction asked for again) replaces the current one: a pending one becomes `CANCELLED`, a decided one keeps its decision, and
both get `superseded_at`. A row that no longer applies is retired the same way: a manual entry retires the day's
forgotten check-out, late arrival and normal day rows (and its overtime row when the new times record none or
overtime needs no approval), and rejecting a manual entry retires the day's other current rows (AO-7). So
`CANCELLED` means "retired before anyone decided it", for either reason.

**Example rows** (one day, 2026-01-06, a late check-in at a company with late arrival and overtime in Manual mode):
`LATE_ARRIVAL`, `APPROVED` by Admin B at 10:15, `requested_by_admin_id` NULL (the punch asked); `OVERTIME`,
`PENDING`, `requested_minutes = 90`. Payroll waits for the overtime decision, then pays the minutes Admin B (or
another approver) allows.

`V78` copied every decision that was on `attendance` (local and Azure dev data): `LATE_ARRIVAL_MANUAL_MODE` →
`LATE_ARRIVAL`, `OVERTIME_MANUAL_MODE` → `OVERTIME`, `WEEK_OFF_WORK_MANUAL_MODE` → `WEEK_OFF_WORK`,
`PENDING_APPROVAL` → `PENDING`, and the units track → `UNITS` rows.

`V79` (step 1h-3) checks that no request that could no longer be decided is pending: a `PENDING` row other than
`OVERTIME` and `WEEK_OFF_WORK` on a day payroll has already credited stops the migration with "V79: an attendance
request is pending on a day that already has a payroll credit, so it can never be decided (plan §18 AP-6).
Re-seed this database." None is expected: `V74`'s clean start removed every credit, so only a database where the
code of steps 1f to 1h-2 entered a credited day again, or recorded its units again, can have one. The fix is to
re-seed it. `V79` doesn't cancel such a row, because the edit that opened it wrote facts the credit wasn't paid
from: a cancelled manual entry would leave its unapproved times in force (their overtime or week-off work would
then be paid), and a units request had replaced the decision the credit was paid from (the day would wait
`UNITS_PENDING` for ever).

#### `attendance_pay_progress` — the sweep's settled mark per assignment (since `V79`, step 1h-3)

One row per assignment (plan §18 AP-5). Every employed day up to and including `settled_through` is **settled**:
credited in full (the day credit and every extra), or a day that pays nothing (an absence, leave, a non-Salary
week-off, an ended assignment's missed day). The close-out and the sweep's walk resume after it instead of walking
from day 1 every time.

| Column | Type | Notes |
|---|---|---|
| `id` | UUID PK | |
| `vacancy_application_id` | UUID NOT NULL | FK → `vacancy_application`, `ON DELETE CASCADE` (derived progress, not financial history); UNIQUE `uq_attendance_pay_progress_vacancy_application` |
| `settled_through` | DATE NOT NULL | the last day of the unbroken settled run; it never passes a row-less working day of an active assignment |
| audit columns + `version` | | |

The sweep moves it forward over each walk's unbroken run of settled days (also when a day fails, before the failure
is reported); a manual entry on or before it moves it back to the day before the entry
(`AttendanceService.reopenPayProgress`), so the next walk visits that day again (since step 2a-2 an approved
correction does the same). No row = start at day 1. `V79`
adds no rows: the first sweep after it walks every unsettled assignment from day 1 once.

#### `attendance_setting` — one company's grace window + approval-routing modes

| Column | Type | Notes |
|---|---|---|
| `id` | UUID PK | |
| `company_id` | UUID NOT NULL | FK → `company`, `RESTRICT` |
| `grace_minutes` | INT | ≥ 0 |
| `late_arrival_approval_mode` / `week_off_work_approval_mode` | VARCHAR(10) default `AUTO` | `AUTO`/`MANUAL` only |
| `overtime_approval_mode` | VARCHAR(10) default `MANUAL` | `AUTO`/`MANUAL`; the default was `AUTO` until `V78` (plan §18 AJ-11) — existing company rows kept what they chose |
| `normal_day_approval_mode` | VARCHAR(10) NOT NULL default `AUTO` | added in `V78` (AJ-12): `MANUAL` opens a `NORMAL_DAY` decision for every punched day that didn't open `LATE_ARRIVAL` |
| `effective_from` | DATE | a change always schedules for **tomorrow** — never backdated |
| UNIQUE (`company_id`, `effective_from`) | | lighter-weight effective-dated shape than `payroll_setting` (no `status` column — see §4.2) since there's no "undo a past entry" workflow here |
| audit columns | | |

#### `attendance_adjustment` — append-only edit log

| Column | Type | Notes |
|---|---|---|
| `id` | UUID PK | |
| `attendance_id` | UUID NOT NULL | FK → `attendance`, `CASCADE` |
| `field_name` | VARCHAR(50) | `check_out_at` when an approver moves a forgotten check-out's time earlier (§3.3); since step 2a-2 also one row per field an approved correction changes: `check_in_at`, `check_out_at`, `status`, `units_completed` or `overtime_minutes` (a missing value written as `none`). Read back through the day history endpoint (§3.3, "Open the day") |
| `old_value` / `new_value` | VARCHAR(255) | stringified, generic |
| `changed_by_admin_id` | UUID NOT NULL | FK → `admin_user`, `RESTRICT` (never null — always a real actor) |
| `reason` | VARCHAR(500) nullable | NULL for a forgotten check-out's moved time (no endpoint takes a reason for it); since step 2a-2 a correction's rows carry the request's reason |
| `created_at` | TIMESTAMPTZ | no `updated_at`/`version` — this row is never edited once written |

#### `leave_application`

| Column | Type | Notes |
|---|---|---|
| `id` | UUID PK | |
| `vacancy_application_id` | UUID NOT NULL | FK → `vacancy_application`, `RESTRICT` |
| `leave_date` | DATE NOT NULL | UNIQUE with `vacancy_application_id` |
| `applied_at` | TIMESTAMPTZ | |
| `status` | VARCHAR(20) default `PENDING` | `PENDING`/`APPROVED`/`REJECTED`/`SILENTLY_APPROVED` |
| `decided_by_admin_id` / `decided_at` | UUID / TIMESTAMPTZ nullable | both-null or both-set, only for `APPROVED`/`REJECTED` |
| `el_applied` | BOOLEAN default false | only possible when `status` is `APPROVED` or `SILENTLY_APPROVED` |
| audit columns | | |

#### `worker_el_balance` — EL **days**, per (worker, company)

| Column | Type | Notes |
|---|---|---|
| `id` | UUID PK | |
| `worker_id` | UUID NOT NULL | FK → `worker`, `RESTRICT` |
| `company_id` | UUID NOT NULL | FK → `company`, `RESTRICT` |
| `el_days_accrued` | NUMERIC(6,2) default 0 | ≥ 0 |
| `el_days_used` | NUMERIC(6,2) default 0 | ≥ 0, and never > `el_days_accrued` (DB-enforced) |
| UNIQUE (`worker_id`, `company_id`) | | |
| audit columns | | |

Note: this tracks **days**, not money — EL *money* travels with the worker and is computed by Payroll at
credit time from the vacancy's Pay Structure (since step 1f), never stored here. An EL-covered leave day itself
gets **no credit** in step 1f: it is paid later from the EL fund (Phase 2).

---

## 4. Payroll module

### 4.1 What it's for — the engine

Payroll is where attendance facts become rupees. It is deliberately the module with the **most reference
data and the most guard rails**, because getting it wrong means either underpaying a worker or breaking a
statutory rule. Priority order, straight from the project charter: **correctness and security first, always
— never invent payroll/statutory numbers.**

### 4.2 Reference data — the constants everything else is computed from

Since payroll redesign step 1c (`V70`) there are two sources, both versioned by date (a change is a *new* row
from a future date, never an edit of an existing one) and both read "as of" the date being computed:

**Statutory law → the Statutory screen** (`statutory_category` / `statutory_version` / `statutory_row`,
`docs/payroll-api.md` §6.9). The credit engine and the vacancy cost read these rows from it (seeded values,
from 01-Jan-2026): Employee PF 12%; Employer EPF 3.67%, EPS 8.33%, EDLI 0.50%, PF Admin 0.50% (together "employer PF",
13%); PF wage ceiling ₹15,000/month; Employee ESIC 0.75%; Employer ESIC 3.25%; Gratuity 4.81% (flat, uncapped).
A row or category Inactive on the date counts as 0; no version in force is an error.

**Everything else → Payroll Settings** (`payroll_setting`, `docs/payroll-api.md` §6.6 and §7, 27 keys since
step 1h-4). The ones this guide's flows read:

| `setting_key` | Value from 01-Jan-2026 | What it's for |
|---|---|---|
| `STATUTORY_MIN_BONUS_PERCENT` | 8.33% | the legal floor a vacancy's Bonus % must meet (checked by the quote at publish) |
| `BONUS_BASE_CEILING` | ₹7,000 | government ceiling the bonus is calculated against |
| `GST_PERCENT` | 18% | read by the engine for its billing figures; nothing is billed per credit yet (billing is Phase 2) |
| `SALARY_MIN_WAGE_CHECK_DAYS` | 26 | days used in the SALARY minimum-wage check and SALARY↔hourly conversions (was `STANDARD_MONTH_DAYS`) |
| `NORMAL_WORKING_DAY_HOURS` | 8 | used in SALARY/DAILY↔hourly conversions |
| `NIGHT_SHIFT_WINDOW` | 22:00–06:00 | the night window for transport safety (§2.5) — no longer hardcoded |
| `MONTH_DAYS` | Calendar | Salary month days. The Salary day credits always use calendar days; since step 2b (`V86`; built and tested 26 Dec 2026, on Azure dev since 26 Dec 2026, revision 0000085) Fixed N adds a month-end adjustment per Salary assignment and month that cuts each unpaid absence at salary ÷ N (§4.10). It carries no statutory yet, so keep Calendar in production: the impact preview of a change to Fixed ends with "Fixed adds a month-end adjustment line to each Salary worker's month. Until the CA confirms how statutory treats it, the line carries no PF, ESIC, Bonus or EL, so keep Calendar in production." (it said "Payroll pays calendar days until the Fixed month-end adjustment arrives (Phase 2)." before) |
| `MAX_TOTAL_DEDUCTION_PERCENT` / `MIN_WAGE_WALL` | 50% / On | the deduction walls (§4.7) |
| `BONUS_EL_PAYOUT_OTHER` / `BONUS_EL_PAYOUT_SALARY` | With each credit / Into the fund | where Bonus and EL go: the wallet (Daily/Hourly/Piece Rate) or their fund (Salary), §4.5 |
| `PIECE_RATE_MIN_WAGE_TOP_UP` | Off | whether a Piece Rate day is topped up to the minimum wage (§4.5) |
| `TRIAL_MAX_DAYS_SALARY` | 2 days | hard cap a SALARY vacancy's own trial can't exceed |
| `TRIAL_MAX_HOURS_OTHER` | 4 hours | hard cap for DAILY/HOURLY/PIECE_RATE trials |
| `AUTO_EXIT_ABSENCE_DAYS` | 3 | the auto-exit threshold (§3.5) |
| `GRACE_PERIOD_DEFAULT_MINUTES` / `MIN` / `MAX` | 30 / 0 / 60 | attendance grace-window bounds |
| `EARLIEST_CHECK_IN_HOURS` | 2 hours (whole hours, 0–12; `V78`, step 1h-2) | how long before a shift starts its check-in window opens; a check-in (or manual entry) outside every shift's window is refused (§3.2). Since the AO follow-up the day before stops taking its check-out then (never before its own shift end), and publish refuses overtime that could never be recorded before that (§2.5) |
| `FORGOTTEN_CHECKOUT_CUTOFF_HOURS` | 4 hours (whole hours, 1–12; `V78`, step 1h-2) | how long after a shift ends a check-out is still taken (since the AO follow-up, less when the next day's check-in opens sooner); after that the day is flagged as a forgotten check-out (§3.2, §3.3; since step 1h-4 also by the hourly job), and publish refuses overtime that could never be recorded before it (§2.5) |
| `AUTO_REFILL_MIN_DAYS_REMAINING` | 7 | the auto-refill eligibility threshold (§2.8) |
| `GROSS_PAY_CAP_ENFORCEMENT` | Warn | whether exceeding a designation's daily gross pay cap warns or blocks publish |
| `STATUTORY_MIN_OVERTIME_MULTIPLIER` / `STATUTORY_MIN_EL_DAYS_SALARY` | 2× / 1.25 days a month | Pay Structure Activate checks (§6.10 of the payroll API doc) |
| `BILLING_DAY` | the 5th ("5 of the month"; whole number, 2–7 since step 1i (2–28 before, plan §18 AR-24, until the lawyer answers on the Code on Wages deadlines); `V81`, step 1h-4) | the billing-day approvals: on the first night on or after this day (01:00) the system approves the attendance requests still pending from earlier months (§1, §3.3); since step 1i the same night releases last month's Salary pay for every company nobody released, and a month can be fully closed only from this day (§4.10). Its "used for" text: "On this day of each month (at 01:00) the system approves the attendance requests still pending from earlier months and releases last month's Salary pay if nobody did. A month can be fully closed from its billing day." Plan §18 AJ-20 chose the 5th (the spec says the 3rd) |

**The overtime warning (since step 1h-4, plan §18 AO-Q2's reverse case).** Lowering
`FORGOTTEN_CHECKOUT_CUTOFF_HOURS`, or raising `EARLIEST_CHECK_IN_HOURS`, shrinks the check-out window, so a
published vacancy's overtime may no longer be recordable. Publish refuses such overtime (§2.5), but a vacancy
already published keeps its locked "starts after" hours. So the Payroll Settings preview (its new `warnings`
list) and the saved change (`warnings`, which it already had) warn: they name each PUBLISHED vacancy that allows
overtime and still runs from the first shift the change affects (the change's date for the cut-off; the day
before for the earliest check-in, because the next date's check-in opens sooner), whose overtime was reachable
with the old value and isn't with the new one (up to 10 vacancy codes, then "and K more"), e.g. *"From the
10-Jan-2027 shift, no overtime could be recorded on 1 published vacancy that allows it: a check-out would be taken
only until before the overtime starts. VAC0000001 (starts after 1 h; check-out taken until 1 h after the shift
end). ..."* It never blocks: the change may be right. Like the publish check, it counts neither the company's
grace nor later scheduled changes of either setting (`OvertimeReachWarnings`).

The old `payroll_rate` table and its admin API were dropped in step 1c. The two keys only the old engine read,
`DEFAULT_BONUS_PERCENT` and `DEFAULT_EL_PERCENT`, were deleted in step 1f (`V74`): Bonus and EL now come from
each vacancy's Pay Structure.

**Pay Structures** (`docs/payroll-api.md` §6.10) are the third source since step 1f: one per vacancy type, they
say how a pay rate splits into Basic, allowances, benefits and Extra Pay, and which lines count for the statutory
base. Publishing a vacancy locks its version and values (§2.5); every credit reads that lock. The old
`legacy_pay_component` / `legacy_pay_component_statutory_mapping` tables (the fixed "wage base" exclusions) were
dropped in step 1f. Since step 1g **Bonus and Earned Leave are always active**, like Basic Pay and the balance:
making either inactive is refused (*"Bonus is always paid, so it can’t be made inactive."*, with the component's
name), and Activate blocks a version in which either is inactive (`BONUS_INACTIVE` / `EL_INACTIVE`, which only
warned before). Every vacancy pays Bonus and EL (CA to confirm, plan §17 item 29).

### 4.3 Designation-level statutory switches

Since payroll redesign step 1c (`V72`), a statutory category (EPF, ESIC, Gratuity, or one added later) can be
switched **Off for one designation from a date** — table `designation_statutory_setting`, owned by Payroll,
screen `docs/payroll-api.md` §6.11. No row means On. `V72` copied the old `pf_enabled`/`esic_enabled`/
`gratuity_enabled` columns on `designation` as Off rows from 01-Jan-2026, then dropped those columns. Both
`VacancyService.publish()` and `PayrollCreditService` ask for the switches in force on their date — if a
designation has, say, ESIC Off, that contribution is **zeroed out and never even resolved** for every
vacancy/credit under that designation, not just "shown as zero." The optional `max_daily_gross_pay_cap` stays
on `designation` (Masterdata).

### 4.4 Crediting a day — the day-final event, and the sweep as "retry now"

**Since step 1h-3 a day is credited as soon as it is final** (plan §18 AP-4), without waiting for the sweep:

1. A request that can make a day final — a check-out, an approval or rejection (single or bulk), or a manual entry
   or units whose decisions were self-approved — calls `AttendanceService.publishIfFinal` inside its own
   transaction. When `DayPayStatus` (the one "is this day final?" rule, shared with the trial clock and the sweep)
   says the day can be credited, it publishes an `AttendanceDayFinalizedEvent`; Spring Modulith saves it in the
   `event_publication` table (the outbox) in the same transaction. A check-in, a forgotten check-out flag or the
   close-out never publishes one.
2. After the commit, `AttendanceDayFinalizedListener` (`@ApplicationModuleListener`: asynchronous, on the shared
   pool of 4 background threads, AP-9) hands the event to `AttendanceDayCreditor`. It works out the assignment's
   pay context; when that already says an unpaid trial is passed, it releases the trial's `HELD` credits first,
   as the walk does, so the day's Employee PF is capped against totals that hold them (§4.8). Then it locks the
   attendance row, reads it again, credits what the day says then — the same routine the sweep's walk calls —
   and then releases the `HELD` credits if the trial is passed now (the day it just credited may have passed
   it). Think of a Laravel queued listener with a database queue table. The request's own answer comes back
   before this runs.
3. Payroll makes only the credits the day doesn't have yet, so an event delivered twice, or a day reached by both
   an event and the sweep, is still paid once. A pending overtime or week-off decision holds only its own extra:
   the day's credit is made, and the `OVERTIME` / `WEEK_OFF_WORK` credit follows when that decision is approved
   (none when it is rejected). A Salary week-off nobody worked (no row, or a `WEEK_OFF` row) is never paid by an
   event — only by the sweep below, with its waits.
4. If crediting fails (e.g. a Payroll Setting isn't set for that date), nothing is saved for the day, and the
   listener logs the error (WARN for a business refusal, ERROR otherwise) and throws it again, so Spring Modulith
   marks the event's outbox row FAILED (swallowing it would mark the row completed and lose the retry). Since
   step 1h-4 the **outbox job** (`OutboxMaintenance`, every 15 minutes, §1) sends a failed event to its listener
   again: 15 minutes after the first try, then 30 minutes, 1 hour, 2 hours, then every 4 hours (each on the
   job's next run after it is due). After 8 tries (about 16 hours) it moves the event to
   `event_publication_dead_letter` and logs an ERROR, for a person to look at (`HANDOVER.md`, "Background
   jobs"); for a day's credit the nightly walk is the backstop anyway. An event still unfinished an hour after it
   was sent or last retried (its app copy stopped, in a deploy say) is marked FAILED and retried the same way; it
   may only be slow, so its listener can then get a second, overlapping delivery (accepted: every listener is safe
   to run twice, also at the same time). At most 100 events are retried per run (fewer while earlier retries are
   still running), the due ones looked for among the 1,000 oldest failed events. The nightly sweep retries the day too, and lists the reason in
   `problems` if it still fails. Finished events are deleted after 7 days. A restart no longer resends events:
   `EVENTS_REPUBLISH_ON_RESTART` is off by default, because with several copies every starting copy would resend
   every unfinished event at once, even ones another copy is still handling. Every listener is safe to run twice,
   also at the same time (a day is never credited twice, a flagged day is no longer open), so a retry never pays twice.

`PayrollCreditSweepService` (lives in the Attendance module — see §1 for why) runs **every night at 01:00** as
the last step of the nightly job (since step 1h-4, §1), and on demand from
`POST /api/v1/admin/payroll/credits/sweep` (permission `payroll.run_sweep`). Since step 1h-3 it is the **"retry
now"** behind the events (AP-8): it still runs the close-out, pays Salary week-offs, settles finished assignments
and credits any final day not credited yet (after a failed event, say). Since step 1h-4 nobody has to press it:
the button stays for an admin who wants the credits sooner, e.g. right after fixing a missing Payroll Setting.
One run does this (full API: `docs/attendance-api.md` §4.6):

1. **Close-out first** (§3.5): absences are recorded for every active assignment up to yesterday (since step 1h-2
   only up to the day before while yesterday's night shift is still going on; since step 1h-3 from the day after
   the settled mark). This can end an assignment (day-1 no-show, auto-exit).
2. **Then every accepted assignment whose payroll isn't settled yet** (`vacancy_application.payroll_settled_at`
   is empty, `V75`) — also ended ones, until they are settled:
   * **Employed window:** from day 1 (§3.5; since the AO follow-up the first shift that hadn't ended when the
     worker was accepted) to the vacancy's end date, or earlier to the **leaving day** of an ended assignment:
     a day-1 no-show has no employed day at all; an auto-exit ends on the absence that triggered it; any other
     ending ends on the day it happened when the worker has an attendance row that day, else on the day before.
     A worker accepted after the vacancy's last shift has an empty window: nothing is credited and the
     assignment settles.
   * **Days walked:** since step 1h-3 from the day after the assignment's **settled mark**
     (`attendance_pay_progress`, §3.7; day 1 while it has none — before, the day after the last credit) up to the
     **last day whose shift has ended** or the end of the window — the close-out's boundary (step 1h-2, plan §18
     AO-19): yesterday, or the day before while yesterday's night shift is still going on (today may still be
     going on). Before that fix a run between midnight and the end of a night shift walked yesterday, so a Salary
     week-off with no row could be paid as a day off before the worker's late check-in for it arrived. The days
     and their decisions are read **31 days at a time, each page from one database snapshot** (below).
   * **Each day** (classified with `DayPayStatus`, the events' rule):
     * `PRESENT`, checked out, **nothing pending that holds the day** (a manual entry, forgotten check-out, late
       arrival or normal day decision) and, for `PIECE_RATE`, its units decided → `AttendanceDayCreditor`, which
       locks the row, reads it again and hands it to payroll (`PayrollCreditIngestionService`) as a plain data
       request — never an `Attendance` or `Vacancy` entity; the row as read then counts, not the snapshot. Since
       step 1h-2 the request carries what the decisions allow: the **paid overtime minutes** (the approved
       minutes; none when rejected; the recorded minutes when the day has no `OVERTIME` decision because the
       company's mode is Auto), the **paid units** (the approved units; 0 when rejected) and whether the
       **week-off work was rejected** (then no `WEEK_OFF_WORK` credit; the day's own credit still pays the
       hours). A day an event already credited adds nothing.
     * A **week-off with no row**, or (since step 1h-3) a `WEEK_OFF` row → a paid day off on a **Salary** vacancy
       (the Salary month formula, §4.5; a `WEEK_OFF` row's credit keeps its `attendance_id`); nothing on other
       types. While the worker has no attendance row at all (a `WEEK_OFF` row doesn't count), a Salary week-off
       waits for day 1 (`FIRST_DAY_PENDING`): a day-1 no-show gets nothing. (Only when the assignment has a
       working day: with every day a week-off, or none before the vacancy's end, there is no no-show to wait
       for.) Since step 1h-3 it also waits while an earlier working day of the walk is still open as a whole: no
       row (`ATTENDANCE_MISSING`), or a row still waiting on something that holds the day — a pending manual
       entry, forgotten check-out, late arrival or normal day (`APPROVAL_PENDING`), or no check-out
       (`CHECKOUT_MISSING`); the week-off waits with that day's reason. Such a day may still become an absence (a
       rejected manual entry makes a working day absent, plan §18 AN-2) that ends the assignment before the
       week-off (an auto-exit, AI-4), and a paid day off is never taken back. A day credited while only its
       overtime or week-off work waits holds nothing (it is locked, §3.3), and neither does a pending entry on a
       week-off date (rejected, it is an unworked week-off). A row-less one is paid under the assignment's day
       lock (§3.3).
     * `ABSENT_EXCUSED` / `ABSENT_UNEXCUSED` / `ON_LEAVE_PAID` → no credit, the walk goes on (an EL leave day is
       paid later from the EL fund, Phase 2). In Fixed Month days mode the month-end adjustment (since step 2b,
       below) then changes each unpaid absence's cut to salary ÷ N (§4.10).
     * A working day with **no row at all** → on an active assignment it waits (`ATTENDANCE_MISSING`); on an
       ended one it is an unpaid absence and the walk goes on (the close-out never visits ended assignments).
     * A day that **isn't final yet** is reported as *waiting*: `APPROVAL_PENDING` (a decision that holds the
       day still pending; since step 1h-3 also a credited day whose overtime or week-off work still waits for its
       decision — in step 1h-2 such a decision held the whole day, plan §18 AO-1), `CHECKOUT_MISSING` (`PRESENT`
       with no check-out), `UNITS_PENDING` (`PIECE_RATE` units not recorded yet, or their `UNITS` decision still
       pending), `FIRST_DAY_PENDING` (above). The checks run in that order: a pending decision first, then the
       day's status, the check-out, the units. **Since step 1h-3 a waiting day no longer stops the walk**
       (AP-8): a day's own credit never depends on another day (only a Salary week-off waits, above), so the final
       days after it are still credited;
       the first waiting day of each assignment is reported, and the settled mark stops before it, so the next
       run walks it again.
   * **The settled mark** (since step 1h-3, AP-5) moves forward over the unbroken run of settled days the walk
     began with and stops before the first day that isn't; it is moved also when a day fails, before the failure
     is reported.
   * **The month-end adjustment** (since step 2b, `V86`; built and tested 26 Dec 2026, on Azure dev since 26 Dec 2026, revision 0000085;
     §4.10): on a Salary assignment, right after a pass walks a month's last employed day (the month's end, or the
     leaving day or the vacancy's end date when that comes first), the month's Fixed month-end adjustment is checked
     (`SalaryMonthPoster`), in both passes, even while that day or an earlier one still waits. It runs before that
     day can count as settled: when payroll refuses (its safety check, §4.10), the assignment fails like a failing
     day (listed in `problems`), and the mark stays before the month's last employed day, so the next walk checks
     again. A waiting day decided later is counted when the walk passes the month's end again, or by the day's own
     event. In Calendar mode it posts nothing.
   * **Release at exit** (since step 1i, §4.10): a Salary assignment that ended, or whose vacancy's end date has
     passed, first gets its exit marker and its covered `PENDING` credits released (`EXIT`), before the trial
     release and before settling, so a settled Salary assignment always has its marker. A failure here counts as
     the assignment's problem for the run, and it isn't settled that run.
   * **Trial** (§4.8): an unpaid trial that has been passed gets its `HELD` credits released before the walk, and
     (since step 1h-3) again after a walk that made credits.
   * **Settle:** once every day of the window was walked — its last day only after that day's shift has ended,
     so a night shift's last day settles the next morning — and, since step 1h-3, a walk that began after the mark
     has walked the whole window again from day 1 (the check before settling: a day changed behind the mark is
     found there, credited when it can be, otherwise reported with the mark moved back), the trial is checked one
     last time (passed → release, not passed → forfeit). With no `HELD` credit left, `payroll_settled_at` is
     stamped and later runs skip the assignment; from then on a manual entry or units for any of its days is
     refused (§3.3). A vacancy reaching its end date finishes its assignments **for payroll only** (they are not
     ended, so no headcount or refill side effects). **Extending the vacancy's end date** clears the stamp on its
     not-ended assignments, so the sweep visits them again.
3. **The answer is a result object** — counts (`absencesRecorded`, `assignmentsVisited`, `daysProcessed`,
   `creditsCreated`, `assignmentsSettled`), the `problems` (an assignment that failed, with a message the admin
   can act on, e.g. a missing Payroll Setting) and the `waiting` days, the first 100 of each. `creditsCreated`
   counts day credits only, never a month-end adjustment (since step 2b).

**Transactions:** the sweep writes nothing in a transaction of its own. Since step 1h-3 each day is credited in its
own READ COMMITTED transaction by `AttendanceDayCreditor` (payroll refuses to pick a payroll month inside an older
snapshot, §4.10), payroll's release and forfeit and the settle mark are written by the modules that own them, and
each move of the settled mark is one statement in its own transaction — so a failing day keeps the days before it,
and one assignment's failure never touches another's. Its own transactions only read: each page of up to 31 days
and their decisions in one read-only `REPEATABLE READ` snapshot (a `TransactionTemplate` named `snapshotRead`),
finished before any day of the page is credited — approve and reject change a day and its decision in one go, and
two separate reads could see the old day with the new decision (plan §18 AO-19). `isTrialPassed` reads its days
and decisions the same way (`@Transactional(readOnly = true, isolation = REPEATABLE_READ)`). Running the sweep
again is always safe, even when an admin's run overlaps the nightly one: `payroll_credit` is unique per
(assignment, date, credit type), so a day is never paid twice. Since step 2b each month-end adjustment check runs
in a READ COMMITTED transaction of its own too (`SalaryMonthPoster`), and a month's adjustment is never posted
twice: each check posts only the difference from what is already posted, and `adjustment_seq` is unique per
assignment and month (§4.10).

### 4.5 How one credit is worked out — the engine

Since step 1f every credit is worked out by the redesign's engine (`payroll/engine`, the same arithmetic Try it
uses), called by the credit writer `payroll/credit/application/PayrollCreditService`. The old fixed formulas
(`PayrollSplitCalculator`) are deleted. The steps, in short (full table: `docs/payroll-redesign-plan.md` §5):

1. **Find the rules on the credit date:** the vacancy's locked Pay Structure version and values
   (`vacancy_pay_structure`), the statutory versions, the minimum wage and the Payroll Settings. If one is
   missing, the day stops with a message saying what to set up — nothing is guessed.
2. **Earning:** Daily = the day rate; Hourly = rate × the shift's paid hours (the shift minus an unpaid lunch);
   Piece Rate = approved units × rate; Salary = salary ÷ days in the month (always calendar days; since step 2b a
   Fixed Month days month gets a month-end adjustment for its unpaid absences, §4.10).
   Since step 1h a **part day** earns its **share of the shift** (plan §18 AJ-8): the minutes present inside the
   shift ÷ the shift's minutes start to end, so an unpaid lunch comes off in proportion; Piece Rate still earns
   per unit, and the minimum-wage floor shrinks by the same share. Attendance works the minutes out
   (`ShiftPresence`): a check-in before the shift or within the grace counts from the shift start, a later one
   from its own minute; leaving early counts to the check-out; nothing after the shift end counts (that is
   overtime). *Example:* Daily ₹800, 9:00–18:00 with a 1-hour unpaid lunch (540 minutes), 15-minute grace:
   13:00–18:00 → ₹444.44; 9:16–18:00 → ₹776.30; 9:00–17:00 → ₹711.11; a Salary day of ₹1,000 worked 13:00–18:00 →
   ₹555.56. A % or multiple-of-rate Week-off Work Pay is worked out on the part day's pay too, and an Hourly flat
   amount per hour is paid per paid hour worked; a flat amount per day, per shift or per week-off is paid whole
   (plan §18 AM-6, for review). Overtime's hourly rate is always the whole day's. A worked day with no minute
   inside the shift earns no day credit, except Piece Rate (its approved units are paid, with no minimum-wage
   floor) and a Salary week-off (paid whole as a week-off, like one not worked; working part of it adds Week-off
   Work Pay on that part).
3. **Split the pay rate** (Pay Rate Breakup): Basic Pay's % (never below the minimum-wage floor), then the
   allowances, the benefits **Included** inside the rate, and the Balance of Pay Rate (whatever is left).
4. **Extra Pay:** night allowance on a night shift is a line of the day credit; week-off work, overtime and
   festival work are **their own credits**.
5. **Benefits on top** (e.g. Salary Bonus and EL), then the **minimum-wage top-up** if needed (not for Piece Rate
   while `PIECE_RATE_MIN_WAGE_TOP_UP` is Off).
6. **Deductions** (§4.7), **statutory** (§4.6), then **net** = gross − worker statutory − the part sent to funds
   − deductions.
7. **Save** the credit, one earning line per component (`payroll_credit_earning`), one statutory line per row
   (`payroll_credit_statutory`), the versions it used and a JSON snapshot of the settings and facts.

**Credit types** (`credit_type`): `DAY` (a worked Daily/Hourly/Piece Rate day), `SALARY_DAY` (one employed day of
a Salary month), `OVERTIME`, `WEEK_OFF_WORK`, `CORRECTION` (since step 2a-2: a correction's signed difference,
§4.10), `MONTH_END_ADJUSTMENT` (since step 2b, `V86`: in Fixed Month days mode, what Fixed changes in a Salary
month's cut for its unpaid absences, either sign; one per Salary assignment and month, plus a difference row per
later change; a month line, never a day, §4.10) and later `FESTIVAL_WORK`. One worked day can make up to three credits (plus its corrections); an Extra Pay credit that comes to ₹0 is not saved. A trial day is not a type any more: it is
`trial = true` on the credit.

**Worked example — Daily ₹1,000, 8 paid hours** (plan Example 1 × 10, the seeded Daily Pay Structure, Bonus and
EL paid with each credit):

| Line | Amount |
|---|---|
| Basic Pay (50%) | ₹500.00 |
| HRA (50% of Basic) | ₹250.00 |
| Conveyance (the balance) | ₹183.35 |
| Advance bonus (8.33% of Basic, Included) | ₹41.65 |
| EL (5% of Basic, Included) | ₹25.00 |
| **Gross** | **₹1,000.00** |
| − Employee PF (12% of the ₹500 base) | −₹60.00 |
| − Employee ESIC (0.75% of ₹500) | −₹3.75 |
| **Net to wallet** | **₹936.25** |

The company's statutory on top (billed, never taken from the worker): Employer EPF ₹18.35 + EPS ₹41.65 + EDLI
₹2.50 + Admin Charges ₹2.50 + Employer ESIC ₹16.25 + Gratuity ₹24.05 = ₹105.30.

**Same vacancy, more events** (plan Example 13): working on its week-off Sunday pays that day's ₹1,000 `DAY`
credit **plus** a `WEEK_OFF_WORK` credit of ₹933.35 (1 × the day pay: Basic + HRA + Conveyance). One approved
overtime hour is an `OVERTIME` credit of ₹125.00 (2 × hourly Basic: ₹500 ÷ 8 h × 2).

**Salary month formula** (plan §5 and Example 4, salary ₹20,000): one `SALARY_DAY` credit for **every employed
calendar day** — worked days and week-offs alike — each worth salary ÷ days in the month; an unpaid absence gets
none.

| Situation (31-day month) | Pays |
|---|---|
| Full month with 4 week-offs | **₹20,000.00** (the old engine paid worked days only: ₹17,419.35 — the week-off bug) |
| 2 unpaid absences | 20,000 − 2 × 20,000 ÷ 31 = **₹18,709.68** |
| Joins on the 15th | 20,000 × 17 ÷ 31 = **₹10,967.74** |

That is Calendar Month days, the default. In **Fixed** mode (N days) an unpaid absence costs salary ÷ N instead:
with Fixed 26 the "2 unpaid absences" month pays ₹18,461.54, and the −248.138958 between the two is the month's
`MONTH_END_ADJUSTMENT` credit (since step 2b, §4.10).

On a Salary vacancy Bonus and EL are paid **on top** and go **into their funds** (`BONUS_EL_PAYOUT_SALARY` = Into
the fund): they are part of the gross but not of the wallet pay — the credit's `fund_total`. Plan Example 2
(₹20,000, full 30-day month): Bonus ₹833.00 and EL ₹833.33 go to the funds; net to wallet ₹18,618.77.

**Piece Rate, low-earning day** (plan Example 3): ₹210 earned, minimum wage ₹283, no top-up → Basic ₹185.30,
Bonus ₹15.44, EL ₹9.26 (all fit inside the ₹210); net ₹186.37; the credit is flagged `below_minimum_wage`.

**Precision:** every line keeps **6 decimal places**, and a credit's totals are the sums of its saved lines, so
`net_amount = gross_amount − worker_statutory_total − fund_total − total_deductions_applied` holds exactly (a
database CHECK). Rounding happens once, at month end per worker, upward (CEILING) on the reports — don't "fix"
`payroll_credit`'s `NUMERIC(14,6)` columns to 2 dp. (Upward on a negative figure means toward zero: the
month-end adjustment's −248.138958 shows as −₹248.13, §4.10. Rule P's month-end rounding, which replaces this
interim rule, is step 2c.)

### 4.6 Statutory — PF, ESIC, gratuity (and any row added later)

For each statutory category that applies (the designation's switch is On, §4.3), every row of the version in
force (Employee PF, Employer EPF, EPS, EDLI, Admin Charges, Employee/Employer ESIC, Gratuity, or a row added
later) is **rate × base**, saved as one `payroll_credit_statutory` line with the rate row it used, the base and,
when needed, a note. A row that comes out ₹0 because of a cap or the age-58 move is kept with its note.

* **The base** is the lines the Pay Structure ticks for that category (seeded: Basic Pay), plus Sec 2.4's
  **50% add-back**: if the non-wage part is more than half of the total pay, the excess is added back. In the
  Daily example the non-wage part is exactly 50%, so the base is Basic ₹500. With Salary Bonus and EL on top it
  always triggers (plan Example 2: base ₹10,833.17 instead of ₹10,000).
* **Employee PF cap:** at most ₹1,800 a month (12% × the ₹15,000 wage ceiling) **across all companies**. The
  worker's running total per month and capped row (`payroll_running_total`) is locked while a credit is worked
  out, so two credits at the same moment can't both use the same headroom (plan Example 5: ₹1,750 already
  deducted → a ₹200 deduction becomes ₹50).
* **Age 58:** from the 1st of the month after the 58th birthday Employer EPS moves to Employer EPF (plan
  Example 6; CA to confirm, plan §17 item 6). No date of birth on file → the age rules use 0 and a `MISSING_DOB` anomaly is raised.
* **ESIC eligibility** is decided once per worker, category and half-year and kept for the period
  (`statutory_eligibility`). Until the CA says which wage decides it (plan §17 item 3) everyone is eligible and
  the decision is saved as provisional.
* **A late government notice** (since step 2a-3; on Azure dev since 26 Dec 2026; plan §18 AT): a version saved for a
  date that has already started never re-prices a saved credit. When it only changes rates, the credits already made
  for its dates get arrears: one `CORRECTION` credit each, with an `ARREARS` line per changed row worth the saved
  base × the rate difference (base 0, so the ECR/ESIC wages don't change; §4.10).
* **The Fixed month-end adjustment** (since step 2b; built and tested 26 Dec 2026, on Azure dev since 26 Dec 2026, revision 0000085; §4.10)
  carries no statutory line for now: PF, ESIC and the other rows stay worked out on the Salary day credits (the
  calendar-day pay), a late notice gives it no arrears, and the ECR/ESIC wages don't include it. Whether
  statutory, the ceilings, Bonus and EL should follow the adjusted month pay is a CA question (plan §17 item 38,
  linked to items 7, 9, 11, 28 and 33; in Example 4 Employee PF would be about ₹14.89 lower if the salary rows
  followed the cut). Until it is answered, keep Month days on Calendar in production.

> ⚠️ **Still waiting on a chartered accountant:** the seeded statutory base ticks (ESIC on Basic only, HRA and
> Conveyance excluded) and the 50% rule come from the spec, whose own matrix for this rule was illegible in the
> source document. They are marked "CA to confirm" (plan §17 items 1, 2 and 8). Changing them is now a **data**
> change on the Pay Structure screen, not a code change. See §6.

### 4.7 Company deductions — one row per deduction type

`worker_deduction` — a company charges a worker under a **deduction type** from the `deduction_type` list
(redesign step 1c, `V71`; seeded Food, Accommodation, Travel — no approval needed, usable immediately — and
Custom, which needs a *different* admin's maker-checker approval first). Admins add types without a code
change (`docs/payroll-api.md` §6.7); whether a deduction needs approval is fixed from its type when it is made. Each
deduction is either **one-time** (taken once, marked `applied_at`) or **recurring** (taken on every eligible
worked day, with no separate "still active" flag — it naturally stops mattering once the worker has no more
assignment to attach credits to).

Since step 1f a deduction is taken **only from the day credit of a worked day** — never from an Extra Pay credit
(overtime, week-off work) and never from a Salary week-off. A one-time deduction is **claimed atomically** (two
sweeps at once can't both take it); a recurring one is taken at most once per date. What each deduction took is
stored per credit (`payroll_credit_deduction`) and shown on the payslip with its reason.

**Two walls cap how much can actually be deducted from one credit**, whichever is smaller. Both are measured on
the pay that goes to the wallet (gross minus the part sent to funds), and both are Payroll Settings read for the
credit date:
1. The wallet pay minus the day's minimum-wage floor (never push someone below minimum wage) — only while
   `MIN_WAGE_WALL` is On (seeded On). For Daily the floor is pro-rated to the paid hours (a deliberate step-1f
   change that matches the publish check), and since step 1h a part day's floor shrinks by its share of the shift.
2. `MAX_TOTAL_DEDUCTION_PERCENT` of the wallet pay (seeded 50%: never take more than half a day's pay).

If the requested deductions exceed what's allowed, each is scaled down (the last takes the rounding remainder)
and a `DEDUCTION_CAPPED` anomaly is raised automatically (§4.9) — nothing fails silently.

### 4.8 Trial hold / release / forfeit

Every credit inside the vacancy's trial window gets `trial = true` (Salary: the first trial days from day 1,
§3.5; other types: as many days as the trial hours need at the shift's length). If the trial is
**unpaid** (`trial_period_paid = false`), those credits are computed **in full** but saved `HELD` — not yet
payable, and not yet added to the PF running totals. `isTrialPassed` (§3.6) is checked by the sweep (every night
since step 1h-4) and, since step 1h-3, by each day-final event (release only): once when the event works out its
pay context (a trial already passed has its `HELD` credits released before the day is credited) and again after
the day is credited:

* **Passed** → every `HELD` credit for that assignment is released (now payable), oldest month first, and
  their capped statutory lines are added to the running totals then. Since step 1h-3 (plan §18 AP-2) a `HELD`
  credit's `payroll_month` is provisional: on release each moves into the first month, from its own payroll
  month on, that isn't fully closed, and its running totals are added in that month. Since step 1i its new
  money state follows the start rule (§4.10): Daily, Hourly or Piece Rate pay becomes `RELEASED` (`AT_ONCE`);
  Salary pay becomes `RELEASED` (`MONTH_RELEASE`) when that month is already released, `RELEASED` (`EXIT`) when
  the worker's exit covers the day, and `PENDING` otherwise.
* **Not passed when the assignment finishes** (it ended, or the vacancy's end date passed) → every `HELD` credit
  is `FORFEITED` — the worker loses that pay permanently (**a deliberate business rule you confirmed**, not a
  default I chose). One-time deductions taken by those credits stay used up.

If the trial is **paid** (`trial_period_paid = true`), nothing is ever held — the worker is paid normally
throughout; `trial = true` is just a label for reporting.

### 4.9 Overtime, and the anomaly worklist

**Overtime** is always a **separate credit** (`credit_type = OVERTIME`), made only when the vacancy allows
overtime (since step 1g a vacancy may allow it only when its type's Pay Structure has an active Overtime Pay,
§2.3). Attendance records the overtime minutes at check-out (overtime starts after the locked Overtime Pay
"starts after" hours in force on that date) and, since step 1h-2, from a manual entry's times too. **Which
minutes are paid** follows the day's `OVERTIME` decision (step 1h-2, plan §18 AJ-11, AL-2): in Manual mode (the
default) the minutes an approver allowed — perhaps fewer than recorded — and **no `OVERTIME` credit** when the
overtime was rejected; in Auto mode there is no decision and the recorded minutes are paid. In every case never
more than the time from the **scheduled shift end** to the check-out. An overtime credit is never split into
Basic/HRA/... and gets no 50% add-back; with the seeded Pay Structures it has no statutory lines (example: one
hour = ₹125.00, §4.5).

**Worked week-off:** the day's own credit (`DAY` / `SALARY_DAY`) **plus** a `WEEK_OFF_WORK` credit paying the
Week-off Work Pay items (seeded 1 × the day pay). Since step 1h-2, when the company's week-off mode is Manual the
day waits for its `WEEK_OFF_WORK` decision; if it is **rejected**, no `WEEK_OFF_WORK` credit is made, but the
day's own credit still pays the hours (plan §18 AJ-14, AL-3).

**Anomalies** (`payroll_anomaly`) are a live worklist, never something that stops payroll from running:

| Type | Raised when |
|---|---|
| `MISSING_UAN` / `MISSING_ESIC` | the worker has no UAN/ESIC number on file and the credit has EPF/ESIC lines (worker-level, not tied to one credit) |
| `MISSING_DOB` | the worker has no date of birth on file, so the age rules used 0 (worker-level, new in step 1f) |
| `NEGATIVE_NET` | a credit's own net amount computed below zero |
| `DEDUCTION_CAPPED` | requested deductions exceeded one of the two walls above |
| `CORRECTION_LIMITED` | *(since step 2a-1)* a correction's statutory increase was cut because the worker's month had already reached the row's monthly wage ceiling; the correction's statutory line says how much |
| `DEDUCTION_OVER_WALL` | *(since step 2a-1)* after a correction lowered a day's pay, the deductions already taken that day no longer fit the walls; nothing is refunded automatically, an admin settles it by hand |
| `MONTH_NET_NEGATIVE` | *(since step 2a-2)* the worker's payable net for one payroll month is below zero (below); resolves by itself |
| `RELEASE_SHORTFALL` | *(since step 2a-2)* a trial release couldn't take part of its lines' amounts off a month's running totals, which stay at zero (a shortfall on the wages alone is only logged: `base_used` feeds no figure); an admin checks that month's PF/ESIC figures and resolves it by hand |
| `ARREARS_NOT_AUTOMATIC` | *(since step 2a-3; on Azure dev since 26 Dec 2026)* a late notice changes rates, but payroll couldn't work out this credit's arrears by itself (a line capped at a ceiling, moved at an age or cut by an earlier correction, the law the credit was last priced under differs from the notice in more than rates, or its saved calculation can't be read); raised on the original credit, naming the notice (`statutory_category_version_id`), at most once per notice and credit, resolved or not (`uq_payroll_anomaly_late_notice_credit`); the credit then gets no arrears on any row (all or none); staff settle it by hand and resolve it (§4.10) |

A worker-level anomaly is raised **once while unresolved**; a unique partial index makes this safe even when two
sweeps run at the same time.

**The month-net check** (since step 2a-2, plan §18 AS-62; `MonthNetCheck`). A worker's **payable net** for a
payroll month is the exact sum of `net_amount` over their `PENDING` and `RELEASED` credits paid in that month, across
companies. A correction that takes pay back can push it below zero. Each posting checks the months it changes
(crediting, a trial release, a correction): below zero raises one `MONTH_NET_NEGATIVE` for that worker and month,
naming the credit whose posting took it below zero, with `period_month` set (the partial unique index
`uq_payroll_anomaly_open_month_net` keeps one open; the raise uses `ON CONFLICT`); back at zero or more resolves it
by itself, with no admin ("Resolved automatically: the month's net is back at ₹0.00."). An admin can't resolve it
by hand (`422` "This anomaly resolves by itself once the worker's net for the month is back at zero or more, so it
can't be resolved by hand."). Two postings at the same moment can each miss the other's change, so the nightly
job's fifth step (§1) re-checks every open one and every worker-month with a credit created or changed in the last 2
days (by `updated_at`: a trial's release changes a month's net without creating a credit).

A **month-end adjustment** (since step 2b, §4.10) never raises `NEGATIVE_NET`, even when negative (it is a change to
the month's pay, like a correction); the month-net check runs right after it is posted. In a **floor month** (Fixed
mode, every working day an unpaid absence) it can take back all the wallet pay of the month's Salary days, while the
statutory already withheld on them isn't given back, so the month's net goes below zero and raises
`MONTH_NET_NEGATIVE` (a known limit of step 2b, §6).

### 4.10 Month close — the release and the full close

`payroll_month_close`, one row per (company, calendar month), per Sec 9.2. Since step 1i (plan §18 AR) its first
step is the **release** ("Release last month"), and the full close moves no credit:

```
OPEN  ──release (closeEarnings)──→  EARNINGS_CLOSED, shown "Released"  ──closeFully()──→  FULLY_CLOSED (terminal)
Salary pay PENDING                   Salary pay RELEASED                                   nothing more counts
                                     from the 1st (an admin), or at 01:00                  from billing day (an admin)
                                     on billing day (the nightly job)
```

**The money states (since step 1i, plan §18 AR-1 to AR-3).** Every credit's `status` is its money state, decided
when the credit is written, under the locks the writer already takes:

* `HELD`: an unpaid trial's pay, not decided yet (§4.8);
* Daily, Hourly or Piece Rate pay: `RELEASED` at once (`release_kind = AT_ONCE`);
* Salary pay (every credit of a Salary assignment: `SALARY_DAY`, `OVERTIME`, `WEEK_OFF_WORK`): `RELEASED`
  (`MONTH_RELEASE`) when its payroll month is already released; else `RELEASED` (`EXIT`) when the worker's exit
  marker covers the day; else `PENDING`;
* `FORFEITED`: the unpaid trial failed (§4.8).

The key is the credit's own `vacancy_type`, copied from the vacancy when the credit is written. `released_at` and
`release_kind` are filled exactly when a credit is `RELEASED`. A `PENDING` credit only ever sits in a payroll
month that is still `OPEN` (or has no close row yet). Pending and Released amounts are **net** pay (after PF, ESIC,
the funds and deductions); the month view, the overview, the payslip and the salary sheet add each worker's month
total rounded up to the paisa. **"Released" means officially credited, not paid out:** since wallet v1 the
wallet reads the `RELEASED` credits live (`docs/wallet-api.md`), and money moves only when an admin's withdrawal is
paid.

**The release ("Release last month"; `PayrollMonthCloseService.closeEarnings` → `MonthReleaser`).** An admin can
release a month from 00:00 India time on the 1st of the next month (an earlier call is `422
BUSINESS_RULE_VIOLATION` "December 2026 hasn't ended yet, so it can't be released or closed. It can be released
from 1 Jan 2027."), for one company, or for all companies at once (`closeEarningsForAllCompanies`: each company in
its own transaction; failures are listed, not fatal). It takes the month's exclusive lock, finds or creates the
close row, moves it to `EARNINGS_CLOSED` (recording who: `earnings_closed_by_admin_id`, empty for the System), and
turns every `PENDING` credit of the company **paid in the month** (its `payroll_month`) into `RELEASED`
(`MONTH_RELEASE`) with **one bulk UPDATE**. Pressing it again is harmless (`200`, `changed: false`). If nobody
releases a month by billing day, the nightly job does, at 01:00 that day (its Salary release step, §1), with the
System as the actor. *Example:* with billing day 5, nothing happens for December on 4 Jan; at 01:00 on 5 Jan
December is released for every company nobody released. A release always runs its bulk UPDATE, even on a month
already released, and logs a WARN if it finds Pending credits there (it never should).

**The full close (`closeFully`).** Allowed only once the month is released, and only from its billing day (the
`BILLING_DAY` in force today, in the month after):

* before billing day: `422` "December 2026 can't be fully closed before its billing day, 5 Jan 2027: until then
  companies can still approve its attendance, and on billing day the system approves what is left.";
* not released yet: `422` "December 2026 can't be fully closed yet: it hasn't been released. Release it first
  ("Release last month"): that closes its earnings and releases its Salary pay.";
* already fully closed: `200` with `changed: false` (checked before the billing-day rule).

It moves **no** credit (none is Pending after the release, and later credits of a released month start
Released) and records `fully_closed_by_admin_id`. It is always an admin action; the nightly job never does it.
TRRN/challan filing details (government portal reconciliation) are recorded manually afterward — never computed,
since this codebase can't see a government portal.

**Release at exit (since step 1i, plan §18 AR-10, AR-11, AR-22).** When a Salary worker leaves, that assignment's
Pending pay is released at once (`RELEASED`, `EXIT`). `payroll_exit_release` holds one marker per assignment:
`ENDED` (every day) when the assignment ends, or `VACANCY_END_DATE` (through the vacancy's end date) when that
date passes. Two triggers: the listener `ReleasePayAtExitListener` (id `attendance.release-pay-at-exit`, in the
Attendance module because payroll can't listen to vacancy events) on `VacancyAssignmentEndedEvent`, Salary
assignments only; and the nightly walk, before the trial release and settling. The marker is only ever widened,
under payroll's assignment lock, and credits written later for covered days start `RELEASED` (`EXIT`). A vacancy
extension makes the days after the marker's date `PENDING` again, until the new end date passes or the assignment
ends. Only that assignment's pay is released, not the worker's other assignments'. Suspending a company ends no
assignment, so its workers' Pending waits for the monthly release until Phase 2 (plan §18 AR-25).

**Billing day since step 1h-4.** The diagram's "remaining items system-approved" happens by itself: on the first
night on or after the **Billing day** (Payroll Setting `BILLING_DAY`, default the 5th; the spec's §9.4 says the
3rd, plan §18 AJ-20), the nightly job approves every attendance request still pending about an earlier month, except correction
requests (since step 2a-2), as `SYSTEM_APPROVED` (§3.3), and a day it makes final is credited like any other late day (in a released month it
starts Released). Since step 1i the same night then releases last month (above).

Once `FULLY_CLOSED`, a month can never be reopened — any correction becomes a **new** credit in a **later**
month (since step 2a-2, below).

**Corrections and the month** (steps 2a-1 and 2a-2, plan §18 AS; `PayrollCorrectionServiceImpl.correctDay`, called
inside the attendance approval's transaction, §3.3). A credit is never updated or worked out again. When an approved
correction request changes a credited day, payroll works the day out again from the corrected facts, under the pay
terms the day was paid under and the statutory law it was last priced under (the law it was paid under; since step
2a-3, a late notice's once that notice's arrears are posted for it), and posts one `CORRECTION` credit for each credit of the day whose
amounts change, worth the difference line by line (earning lines of kind `ARREARS`, statutory lines of kind
`CORRECTION`), with `corrects_credit_id` (the credit corrected) and `payroll_correction_id` (its header, §4.11).
Before that, each original is worked out again from what it saved and must give back exactly the saved amounts (the
reproduce guard), and the preview's fingerprint must still match (else `409`).
* **Its month** (AS-6): the corrected credit's payroll month while that month isn't released, otherwise the first
  later month that isn't, so a released month's Released pay is never changed in place.
* **Its start** (AS-7): a `HELD` original gives a `HELD` correction (released or forfeited with the trial); Daily,
  Hourly and Piece Rate pay is `RELEASED` (`AT_ONCE`) at once, a negative change too; Salary pay is `PENDING`, or
  `RELEASED` (`EXIT`) when the release-at-exit marker covers the day. `MONTH_RELEASE` never happens at write time. A
  `FORFEITED` original gets no correction (AS-15): only the attendance changes.
* **Negative Released pay** (AS-10): a correction that lowers pay already released is `RELEASED` with a negative
  net, shown as **"to recover"**. Since wallet v1 it lowers what the worker can withdraw (`docs/wallet-api.md`),
  and since wallet slice 3 an admin's correction that would take that below zero is refused.
* **Statutory and deductions:** the statutory difference goes through the month's running totals (the code floors
  them at zero); a later-month increase is limited by both months' wage ceilings, an interim rule for the CA (AS-43),
  and a cut raises `CORRECTION_LIMITED`. Deductions are neither claimed nor refunded (AS-21): when the lower pay no
  longer fits the deductions already taken, `DEDUCTION_OVER_WALL` asks an admin to settle it by hand. A correction
  never raises `NEGATIVE_NET` (AS-28).
* **Refused for now:** a day whose pay terms changed after it was paid (AS-29), a day for which a statutory category
  started or stopped applying since (AT-7), and festival work (AS-37). Since step 2a-3 a day whose statutory rates a
  late notice changed is no longer refused.
* **Reports:** corrections count, signed, in the month they are paid in: the pay slip (with a Corrections block, the
  worker's corrections from every company on the slip, and `toRecover`, the month's negative Released correction net
  shown as a positive amount), the salary sheet, and the ECR/ESIC file (a correction's statutory differences). The
  salary sheet's `creditDaysCount` (AS-64, interim, for the CA) counts a date only when the worker has a `DAY` or
  `SALARY_DAY` credit for it paid in this month and that credit plus its corrections paid in this month nets above
  zero in gross; a correction paid in a later month never adds or removes a day there. The earning calendar shows
  each correction as a row of its own, after the day's own rows. The corrections list
  (`GET /api/v1/admin/payroll/corrections`) has one row per correction and payroll month.

**Late-notice arrears** (step 2a-3, plan §18 AT; `V85` runs on Azure dev since 26 Dec 2026;
`LateNoticeArrearsServiceImpl`, `LateNoticeArrearsListener`, `PayrollCorrectionServiceImpl.postArrearsDay`,
`ArrearsCalculator`). A late government notice is a statutory category version saved with `late_notice` for a date
that has already started. A saved credit is never worked out again, so when such a notice only changes rates,
payroll posts the difference as arrears:
* **Which credits:** every original credit (not a correction, not forfeited) with a line of the notice's category in
  the notice's range (from its date to the next live version's, or open), whose last-priced versions (those of its
  latest correction that isn't forfeited, else its own snapshot's) still have that category at an older version.
  `LateNoticeCandidateDays` reads the days in pages of 200 in (assignment, day) order, along
  `idx_payroll_credit_app_date`. Festival work credits get arrears too.
* **What is posted:** per day, one `payroll_correction` header (`source = 'LATE_NOTICE'`, the notice in
  `statutory_category_version_id`, no maker or checker; unique per notice, assignment and day, so a re-run posts
  nothing twice), and per original credit one `CORRECTION` credit with one `ARREARS` statutory line per changed row:
  the saved base × (new rate − old rate) ÷ 100 at 6 decimals, with base 0 (CHECK
  `chk_payroll_credit_statutory_arrears_base`: arrears pay no new wages), on the notice's rate row, with a note such
  as `Arrears: ₹500.00 × (1.00% − 0.75%), late government notice of 20-May-2026`. No earning lines: gross 0, net =
  minus the worker's change.
* **Its month and start:** as any correction (above): the first month that isn't released; `HELD` with a held
  original, Daily, Hourly and Piece Rate `RELEASED` at once, Salary `PENDING` (or `RELEASED` at exit). A Released
  one that lowers pay is "to recover". The running totals and wage ceilings apply as for a correction (a cut raises
  `CORRECTION_LIMITED`), deductions aren't touched, and the month-net check runs last.
* **Not automatic:** a credit with a row whose lines aren't plain base × rate (capped at a ceiling, moved at an age or
  cut by an earlier correction: |Σ amount − Σ base × rate ÷ 100| > 0.0001), or whose saved calculation can't be read,
  gets no arrears on any row and raises `ARREARS_NOT_AUTOMATIC` on it (§4.9), once per notice. A notice that changes more than rates (who is
  eligible, a ceiling, an age rule, the rounding, Paid by, a row added or removed, the 50% rule, …) gets none at all
  and is marked `NOT_AUTOMATIC` with the reasons. One that changes only names or report fields changes no money
  (`DONE`).
* **When:** right after the save (`StatutoryLateNoticeSavedEvent` → `LateNoticeArrearsListener`, after the commit,
  through the outbox), and every night for each notice not finished (the nightly job's sixth step, §1). Each day is
  its own transaction under the assignment's lock, so a failed day undoes only itself and leaves the notice `PENDING`
  for the next night. Only a pass that starts at least 10 minutes after the save
  (`atw.payroll.late-notice-arrears.settle-time`) may mark the notice `DONE`, so a day credited at the moment of the
  save is still found.
* **Reports:** arrears count in the month they are paid in, like any correction: the pay slip's Corrections block
  (with the header's change summary, e.g. `Arrears: Employee ESIC 0.75% → 1.00% from 01-Apr-2026`), the salary sheet,
  and the ECR/ESIC file (the amounts add; base 0 adds no wages; whether EPFO's arrear columns are needed is a CA
  question, plan §17 item 37).

**The Fixed month-end adjustment** (step 2b, plan §18 AU; `V86`, built and tested 26 Dec 2026, on Azure dev since 26 Dec 2026, revision 0000085;
payroll's `MonthEndAdjuster` and `MonthEndAdjustmentCalculator`, attendance's `SalaryMonthPoster` and
`SalaryMonthDays`). The Payroll Setting **Month days** (`MONTH_DAYS`, §4.2) is Calendar (the default) or Fixed with N
days. A Salary month is paid as one `SALARY_DAY` credit per employed day except an unpaid absence, each worth salary ÷
days in the month (§4.5), so an unpaid absence costs salary ÷ days in the month: that is the Calendar answer. In Fixed
mode an unpaid absence must cost salary ÷ N instead. A saved credit is never edited, so at the month's end payroll
posts the difference as one new credit, `MONTH_END_ADJUSTMENT`, per Salary assignment and work month. The approved
formula (plan §6 Example 4 and §18 AG, AU-3; the engine's `SalaryMonth`, unchanged):

```
month total = salary × (employed days − paid leave days) ÷ days in month − unpaid absences × salary ÷ N   (never below 0)
adjustment  = month total − what the Salary day credits pay (salary × the days they pay ÷ days in month)
```

As long as the month stays above ₹0 this is simply unpaid absences × salary × (1 ÷ days in month − 1 ÷ N): negative
when N is below the month's days, positive when it is above (Fixed 30 in a 28-day February, ₹28,000, 1 unpaid
absence: +66.666667; the formula stands, there is no cap, AU-7). Paid leave days are on neither side: no Salary day
credit pays them (an EL day is paid from the EL fund, Phase 2), and they are never cut.

*Example 4* (plan §6; salary ₹20,000, October 2026 has 31 days, employed all month, 2 unpaid absences, Fixed 26):

| Step | Amount |
|---|---|
| The 29 `SALARY_DAY` credits (31 days − 2 absences), 20,000 ÷ 31 each | ₹18,709.68 |
| What the month should pay in Fixed 26: 20,000 × 31 ÷ 31 − 2 × 20,000 ÷ 26 | ₹18,461.54 |
| **The adjustment**, one credit, saved to 6 decimals | **−248.138958** |
| On today's pay slip, the row "Month-end adjustment (Oct 2026)" | −₹248.13 |

The plan's Example 4 (§6) says −₹248.14. Today's pay slip shows −₹248.13 because every month figure is still rounded
by the interim rule (3 decimals half up, then up to the paisa), and "up" on a negative figure is toward zero; the pay
slip's rows can also miss the gross by a paisa. Rule P's month-end rounding (the lines to the paisa with the leftover
on the Balance of Pay Rate line, the statutory rows by their own rule, the net up to the rupee) moved from step 2b to
step 2c by the owner's decision of 26 Dec (AU-16), and is built once the CA answers plan §17 item 7 (its questions are
item 40). If a correction later turns a third day into an unpaid absence, the month's next check posts a second row
of −124.069479 (number 2): the new target, −372.208437, minus the −248.138958 already posted.

* **When it is checked** (AU-8, AU-14). Only a month whose last employed day's shift has ended, and each time from
  scratch: payroll works out the month's target again and posts only its difference from what the month's earlier
  adjustments (not forfeited) posted, so a repeat posts nothing.
  * (a) **The payroll walk** (§4.4), right after it walks the month's last employed day (the month's end, or the
    leaving day or the vacancy's end date when that comes first), in both passes (trigger `WALK`, or `CHECK` before
    settling). That is the usual moment: the nightly run at 01:00 on the 1st, for a day shift.
  * (b) **An approved correction** of a day of the month (§3.3): `SalaryMonthChangedEvent` with cause `CORRECTION`,
    handled after the commit by `SalaryMonthChangedListener` (id `attendance.salary-month-changed`, through the
    outbox). A settled assignment is never walked again, so for its months only the events, (b) to (d), check.
  * (c) **An Earned Leave draw for a past day** (§3.4): the same event, cause `EL_DRAW`. A draw made in advance sends
    nothing (the walk checks later).
  * (d) **A day of an ended month credited late by its own event** (a late approval, or a day a correction newly made
    payable): the day's routine checks the month after crediting (trigger `DAY_CREDITED`), also on a resend.
* **How each day of the month counts** (`SalaryMonthDays`, AU-4), within the assignment's employed days of the
  month, first match wins: a `PRESENT` row is **worked** (even when EL was drawn for it in advance, and even while its
  check-out or a decision is still pending); an Earned Leave draw for the date (`el_applied`) is **paid leave**; with
  no row, a week-off is a **paid day off** and any other day is **unpaid** on an ended assignment but **waiting** on a
  running one; an `ON_LEAVE_PAID` row is **paid leave**; a row whose day still waits for a decision is **waiting**;
  `ABSENT_UNEXCUSED` and `ABSENT_EXCUSED` (a pending leave, or one approved without EL, included) are **unpaid**;
  anything else (an unworked `WEEK_OFF` row) counts as neither. A waiting day counts as nothing until it is decided:
  the walk's settled mark stays before it, so the next walk checks the month again (or the day's own event does).
* **Salary and N** (AU-5): the salary is the pay rate saved with the month's latest Salary day credit; once the
  month has an adjustment, later rows keep the first row's salary (corrections fix facts, never prices). N is the
  Month days that credit saved: Fixed N, or for Calendar the days in the month, where the formula gives 0, so any
  earlier rows are reversed. A month with no Salary day credit that isn't forfeited has nothing to adjust
  (`NOT_APPLICABLE`).
* **The floor** (AU-6): the adjustment never takes back more than the month's Salary day credits and their corrections
  (not forfeited) paid to the wallet in the Pay Rate Breakup (`paidSalary`), so a floor month ends at exactly ₹0; the
  credit detail's `floorApplied` says when it applied. It never limits a positive adjustment.
* **Calendar mode is inert** (AU-17). With nothing posted for the month, payroll answers `NO_CHANGE` before it reads
  any fact or runs any check, so in Calendar mode step 2b can never refuse or block anything (the walk crosses every
  Salary month end). Only a month that already holds an adjustment goes on and reverses it. That needs the month's own
  Month days to read Calendar after the adjustment was posted, which only a missing setting can cause (Month days
  changes only from a coming 1st, and earlier dates keep their value), so scheduling Calendar again later reverses
  nothing.
* **The credit** (AU-1, AU-11, AU-12): exactly one earning line, kind `MONTH_END_ADJUSTMENT`: no component, Pay Rate
  Breakup, inside the pay rate, to the wallet, either sign, never zero. No statutory, fund, deduction or minimum-wage
  top-up for now (interim, until the CA answers), so its net is its gross. It is dated on the month's last employed
  day with no attendance row, and it is never edited: a later change posts a new row for the difference, numbered 2,
  3, … (`adjustment_seq`). It is a month line, never a day, so every day-level read leaves it out: the credited-day
  lock (the date's attendance stays open until that day itself is credited), the walk's own planning, a day's
  correction chain, the late-notice candidates and the salary sheet's day count.
* **Its month and start** (AU-9, AU-10): the correction rule. It is paid in its work month while that isn't released,
  else in the first later month that isn't. It starts `HELD` when one of the month's Salary day credits is `HELD` (an
  undecided unpaid trial; it is released or forfeited with them, and its `trial` label follows), else `PENDING`, or
  `RELEASED` (`EXIT`) when the worker's exit marker covers its date. It never starts as part of a month release: the
  month it is paid in is never one already released.
* **"To recover"** (AU-15, AU-18: AS-10's rule, made precise for the adjustment): a `RELEASED` adjustment below zero
  is to recover only when some of its work month's Salary day pay was released **before** it was. That happens to a
  leaver's adjustment posted after the exit released the month's days (for example ₹30,000, April, 1 unpaid absence,
  Fixed 26: −153.846154, posted `RELEASED` at the exit), and to a difference posted after its month's release and paid
  in a later month. One released in the same batch as the month's Salary days (the month's release, an exit that
  releases a `PENDING` month, a trial's release: each stamps one time on all it releases) was taken off in that
  release, so it is not to recover. `PayrollCreditView.isToRecover` asks `findFirstSalaryDayRelease` for that one
  case. Corrections keep their rule: a negative `RELEASED` correction is always to recover.
* **The safety check** (AU-13, AU-19): payroll refuses to post (a plain business error, with no anomaly; nothing is
  saved) when a date attendance counts as an unpaid absence still has a Salary day that pays: "The month-end
  adjustment for October 2026 can't be worked out: attendance says 14 Oct 2026 was an unpaid absence, but payroll
  still pays a Salary day for it. Correct the day first." It should never fire (the credited-day lock, and
  corrections posted in the approval's own transaction, keep the two in step); it stops a bug from compounding. It
  also refuses when the credit it reads the salary and Month days from (the latest Salary day credit, or the month's
  first adjustment) saved no usable values ("… the Salary day credit of 31-Oct-2026 didn't save a usable salary or
  Month days. Nothing was posted."). On the walk the refusal is the assignment's problem: it is listed in the walk's
  `problems` every night and blocks that day until it is fixed. On an event the outbox retries it, then
  dead-letters it, so for a settled assignment it shows only in the logs and the dead letters.
* **Reports** (AU-22): the pay slip lists, after the component rows, one row per month adjusted and destination,
  "Month-end adjustment (Oct 2026)" (`lineKind` `MONTH_END_ADJUSTMENT`, the month in `workMonth`, which is earlier
  than the slip's month when the difference was paid after that month's release), rounded like every month figure;
  the totals and line items include it. The salary sheet has one "Month-end adjustment" row per worker adding up
  every adjustment paid that month, and its day count never counts one. The earning calendar lists it last on its
  date (several by number). It carries no statutory line, so the ECR/ESIC file never sees it. The credits list
  filters it with `creditTypes=MONTH_END_ADJUSTMENT`, and the credit detail's `monthEndAdjustment` block shows every
  step of the arithmetic (`docs/payroll-api.md`).
* **Keep Calendar in production** (AU-20, AU-21) until the CA answers how statutory treats the line and whether
  Fixed N is lawful at its edges (plan §17 items 38 and 39). Nothing in the code enforces it (there is no switch);
  the Payroll Settings preview of a change to Fixed says so (§4.2). Test Fixed on dev.
* **How the code is wired:** attendance's `SalaryMonthPoster` works out the month's window, checks its last shift has
  ended, opens one READ COMMITTED transaction and calls payroll's
  `PayrollCreditIngestionService.postMonthEndAdjustment` with the month, the trigger and a callback that reads the
  facts (`SalaryMonthFactsSource`). Payroll (`PayrollCreditService` → `MonthEndAdjuster`) takes the assignment's
  lock, reads the month's credits, answers at once in Calendar mode, then calls the callback (so the facts are read
  after every earlier writer committed), runs the safety check, works the figure out
  (`MonthEndAdjustmentCalculator`), saves the credit and its line, and runs the month-net check (§4.9). The callback
  is how payroll reads attendance facts without depending on the Attendance module, which Spring Modulith forbids
  (§1).

**Late credits and the payroll month** (since step 1h-3, plan §18 AP-2; it replaces step 1f's AI-24 rule, which
created a late credit inside the closed month for good). Every credit keeps its work date (`credit_date`, which
picks the rates and settings) and gets a **payroll month** (`payroll_month`), picked by `PayrollMonths` when it is
written: the work month, unless the company has already fully closed it — then the first later month that isn't.
A credit made while its month is released (after the release, before the full close) still counts in that month
and, since step 1i, starts `RELEASED`. A Salary credit paid in a later month because its own month was fully
closed is `PENDING` there until that month's release (plan §18 AR-20). So a month the company has fully closed
never gets a new credit of that company, and its salary sheet and ECR/ESIC file never change; a worker's pay slip
spans every company the worker had credits under, so it can still change while another of them hasn't fully
closed the month. The closes, those three reports and the PF running totals go by `payroll_month`; the earning
calendar stays by work date.

**Locking.** `PayrollMonths` locks each month it looks at in **shared** mode (`lockMonthForCredit`, a
transaction-level advisory lock, `pg_advisory_xact_lock_shared`) before reading its state, and a release or full
close takes the same lock **exclusively**: a credit and the release of its month never overlap, so a credit either
commits `PENDING` before the release (which then releases it) or sees the released month and starts `RELEASED`. A
credit that waited for a close reads the state the close committed (so it must run in READ COMMITTED —
`PayrollMonths` refuses an older snapshot, and so does the release). The release at exit takes payroll's
assignment lock, then the months' locks in shared mode, oldest first (the global order: the day lock → the
attendance row → its requests → payroll's assignment lock → the payroll month locks).

### 4.11 Database tables — Payroll module

#### `payroll_setting` — dated Payroll Settings (reshaped by `V70`; `payroll_rate` was dropped)

| Column | Type | Notes |
|---|---|---|
| `id` | UUID PK | |
| `setting_key` | VARCHAR(40) | one of the 27 `PayrollSettingKey` values (keys, types and limits live in the Java enum; `V74` deleted the rows of the two removed keys; `V78` seeded the two new attendance keys; `V81` seeded `BILLING_DAY`) |
| `value_number` / `value_text` / `value_json` | NUMERIC(14,4) / VARCHAR(40) / JSONB | one is set, by the key's type: a number; a choice token; a time window or cancellation windows (JSON). Month days keeps its mode in `value_text` (plus the days in `value_number` when Fixed); a CHECK enforces this |
| `effective_from` | DATE | scheduled for a future date only, via the API |
| `reason` | VARCHAR(500) | why it changed |
| `status` | VARCHAR(20) default `ACTIVE` | `ACTIVE`/`CANCELLED` (a scheduled change cancelled before its date) |
| UNIQUE (`setting_key`, `effective_from`) WHERE `status='ACTIVE'` | | |
| audit columns | | |

#### `deduction_type` — the deduction types list (`V71`)

| Column | Type | Notes |
|---|---|---|
| `id` | UUID PK | |
| `name` / `payslip_name` | VARCHAR(100) | not blank; name unique ignoring case and all spaces |
| `needs_approval` | BOOLEAN | copied onto each deduction's approval status when it is made |
| `display_order` | INT | > 0, screen order |
| `status` | VARCHAR(20) default `ACTIVE` | `ACTIVE`/`INACTIVE` — never deleted |
| audit columns | | |

#### `designation_statutory_setting` — designation switches (`V72`)

| Column | Type | Notes |
|---|---|---|
| `id` | UUID PK | |
| `designation_id` | UUID NOT NULL | FK → `designation`, `CASCADE` |
| `statutory_category_id` | UUID NOT NULL | FK → `statutory_category`, `RESTRICT` |
| `enabled` | BOOLEAN | On/Off from `effective_from` |
| `effective_from` / `reason` / `status` | DATE / VARCHAR(500) / `ACTIVE`\|`CANCELLED` | |
| UNIQUE (`designation_id`, `statutory_category_id`, `effective_from`) WHERE `status='ACTIVE'` | | |
| audit columns | | |

#### `legacy_pay_component` / `legacy_pay_component_statutory_mapping` — dropped in step 1f (`V74`)

The old fixed pay-piece catalog (`BONUS`/`EL`/`NIGHT_ALLOWANCE`/`HRA`/`CONVEYANCE`/`OVERTIME`) and its "excluded
from the wage base" flags were read-only since step 1b and are gone since step 1f. Pay Structures replace them
(`docs/payroll-api.md` §6.10): each component's own ticks say what counts for the statutory base.

#### `payroll_credit` — one row per (assignment, day, credit type) — the heart of the engine

Reshaped by `V74` (step 1f). `V74` started clean: it deleted every old credit, credit deduction line, anomaly and
month close, and reset `worker_deduction.applied_at` (dev/test data only; the next sweep credits the days again
on the new engine).

| Column | Type | Notes |
|---|---|---|
| `id` | UUID PK | |
| `vacancy_application_id` | UUID NOT NULL | FK → `vacancy_application`, `RESTRICT` |
| `worker_id` / `company_id` | UUID NOT NULL | FK, `RESTRICT` |
| `attendance_id` | UUID nullable | FK → `attendance`, `SET NULL`; empty for a Salary week-off with no row (nobody checked in); a `WEEK_OFF` row's paid day off keeps the row's id (step 1h-3); always empty on a `MONTH_END_ADJUSTMENT` (since `V86`: a month line, not a day) |
| `credit_date` | DATE | the day worked (the work date): it picks the rates, minimum wage and settings |
| `payroll_month` | DATE NOT NULL | **`V79`, step 1h-3:** the 1st of the month the credit is paid in (its pay slip, salary sheet, ECR/ESIC file and month close): the work month, or the first later month that wasn't fully closed when the credit was made or released (§4.10). CHECKs `chk_payroll_credit_payroll_month_is_month_start` and `chk_payroll_credit_payroll_month_not_before_work_month`; `V79` set every existing row to its work month |
| `credit_type` | VARCHAR(20) | `DAY`/`SALARY_DAY`/`OVERTIME`/`WEEK_OFF_WORK`/`FESTIVAL_WORK`(not produced yet)/`CORRECTION` (since step 2a-2: an approved correction's signed difference, §4.10)/`MONTH_END_ADJUSTMENT` (since step 2b, `V86`: the Fixed-mode month-end adjustment of a Salary month, dated on its last employed day, §4.10) — `TRIAL` and `FESTIVAL` are gone |
| `vacancy_type` | VARCHAR(20) NOT NULL | **`V82`, step 1i:** the vacancy type the credit was paid under (`SALARY`/`DAILY`/`HOURLY`/`PIECE_RATE`), copied from the vacancy when the credit is written and never changed. The key of the money state (§4.10). CHECKs: `SALARY_DAY` only on `SALARY`, `DAY` only on the other types; `PENDING` only on `SALARY`; `AT_ONCE` only on the other types |
| `trial` | BOOLEAN NOT NULL | the day is inside the vacancy's trial window (a label; payability is `status`) |
| `vacancy_pay_structure_id` + `pay_structure_version_id` | UUID NOT NULL | the vacancy lock period and its Pay Structure version (one composite FK → `vacancy_pay_structure`, `RESTRICT`) |
| `minimum_wage_rate_id` | UUID NOT NULL | FK → `minimum_wage_rate`, `RESTRICT` — the minimum wage in force |
| `gross_amount` | NUMERIC(14,6) NOT NULL | ≥ 0 (any sign on a `CORRECTION`, since `V83`, and on a `MONTH_END_ADJUSTMENT`, since `V86`, where it is never 0) — the sum of the earning lines (was `gross_earning`) — **6 decimal places, not 2!** |
| `worker_statutory_total` / `company_statutory_total` | NUMERIC(14,6) NOT NULL | ≥ 0 (any sign on a `CORRECTION`, `V83`; always 0 on a `MONTH_END_ADJUSTMENT`, `V86`) — sums of the statutory lines paid by the worker / the company |
| `fund_total` | NUMERIC(14,6) NOT NULL | between 0 and `gross_amount` (not checked on a `CORRECTION`, `V83`, or a `MONTH_END_ADJUSTMENT`, `V86`, where it is always 0) — the part of the gross paid into funds, not the wallet |
| `total_deductions_applied` | NUMERIC(14,6) default 0 | ≥ 0 |
| `net_amount` | NUMERIC(14,6) NOT NULL | = gross − worker statutory − fund total − deductions, **exactly** (CHECK `chk_payroll_credit_net_adds_up`); can be negative (→ a `NEGATIVE_NET` anomaly, never blocked; never raised for a `CORRECTION`, whose negative net is pay taken back, or a `MONTH_END_ADJUSTMENT`, whose net equals its gross) |
| `min_wage_top_up` / `below_minimum_wage` | NUMERIC(14,6) / BOOLEAN NOT NULL | what the engine added to reach the minimum wage (already inside the lines) / whether the day earned less before it |
| `overtime_minutes` | INT nullable | set (> 0) on every `OVERTIME` credit and on no other (CHECK) |
| `settings_snapshot` | JSONB NOT NULL | the settings and facts the engine used (for "explain this credit later") |
| `corrects_credit_id` | UUID nullable | FK → `payroll_credit`, `RESTRICT` — on a `CORRECTION` (since step 2a-1, `V83`), the credit it corrects; empty on every other credit (CHECK `chk_payroll_credit_correction_links`) |
| `payroll_correction_id` | UUID nullable | **`V83`, step 2a-1:** FK → `payroll_correction`, `RESTRICT` — the header a `CORRECTION` credit was posted under; set exactly on a `CORRECTION` (the same CHECK) |
| `adjustment_seq` | INTEGER nullable | **`V86`, step 2b:** a `MONTH_END_ADJUSTMENT`'s number within its assignment and work month (1 for the month's first, then 2, 3, … for each difference row); set exactly on that type and at least 1 (CHECK `chk_payroll_credit_adjustment_seq`); unique per (assignment, work month, number) (`uq_payroll_credit_adjustment_seq`), the database's stop against posting the same difference twice |
| `status` | VARCHAR(20) NOT NULL, no default | **the money state since `V82` (step 1i):** `HELD`/`PENDING`/`RELEASED`/`FORFEITED` (§4.10). The old `OPEN`, `EARNINGS_CLOSED` and `PENDING_WALLET_CREDIT` were mapped by `V82` (plan §18 AR-18) and the `'OPEN'` default dropped |
| `released_at` / `release_kind` | TIMESTAMPTZ / VARCHAR(20), nullable | **`V82`, step 1i:** when and why the credit was released: `AT_ONCE` (Daily, Hourly, Piece Rate), `MONTH_RELEASE` (Salary, with its month) or `EXIT` (Salary, at the worker's exit). Set exactly when `status = RELEASED` (CHECK) |
| UNIQUE (`vacancy_application_id`, `credit_date`, `credit_type`) WHERE `credit_type NOT IN ('CORRECTION', 'MONTH_END_ADJUSTMENT')` | | partial since `V83` (a day can be corrected more than once; since `V86` month-end adjustments are left out too, as several rows of one month share its date); the crediting's idempotency key (events and the sweep alike) — never double-credits the same day. Since step 1h-3 it also answered the credited-day lock's "does this assignment have a credit on this date?", which since `V83` the plain index `idx_payroll_credit_app_date` serves |
| audit columns | | |

Dropped by `V74`: `basic`, `hra`, `conveyance`, `bonus`, `el`, `employee_pf`, `employee_esic`,
`employer_pf_total`, `employer_esic`, `gratuity` — the lines below replace them.

Added by `V79` (step 1h-3): the indexes `idx_payroll_credit_worker_payroll_month` (`worker_id`, `payroll_month`,
`credit_date`: a pay slip, oldest work date first) and `idx_payroll_credit_company_payroll_month` (`company_id`,
`payroll_month`: the month close, salary sheet and ECR/ESIC file).

Changed by `V82` (step 1i, plan §18 AR-16): `payroll_month_close_id` and its foreign key are dropped (a credit's
company and payroll month already name its month's close row). `idx_payroll_credit_company_payroll_month` is
replaced by `idx_payroll_credit_payroll_month_company` (`payroll_month`, `company_id`: every company-and-month
lookup, and one month's companies for the overview and the releases), and the partial index
`idx_payroll_credit_pending` (`payroll_month`, `company_id`) `WHERE status = 'PENDING'` finds the months still
holding Pending pay. The exit release used the unique (assignment, date, type) key (since `V83` the plain
`idx_payroll_credit_app_date`).

Changed by `V83` (step 2a-1, plan §18 AS): `payroll_correction_id` and the CHECK tying both correction links to the
`CORRECTION` type; the unique (assignment, date, type) index made partial (every type but `CORRECTION`); the new
indexes `idx_payroll_credit_app_date` (`vacancy_application_id`, `credit_date`: every read by assignment the full
unique index used to serve), `uq_payroll_credit_correction_original` (`payroll_correction_id`,
`corrects_credit_id`) `WHERE credit_type = 'CORRECTION'` (one correction per header and original) and
`idx_payroll_credit_corrects_credit` (`corrects_credit_id`, partial: the corrections of a credit); and the four sign
CHECKs (gross, statutory totals, fund total, minimum-wage top-up) exempt `CORRECTION`. Added by `V84` (step 2a-2):
`idx_payroll_credit_correction_company_month` (`company_id`, `payroll_month`) `WHERE credit_type = 'CORRECTION'`, for
the corrections list, and `idx_payroll_credit_updated_at` (`updated_at`), for the nightly month-net step's credits
created or changed since its start. The month-net sum reads one worker's payroll month through `V79`'s
`idx_payroll_credit_worker_payroll_month`, so it has no index of its own.

Changed by `V86` (step 2b, plan §18 AU; built and tested 26 Dec 2026, on Azure dev since 26 Dec 2026, revision 0000085): the type
`MONTH_END_ADJUSTMENT` (`chk_payroll_credit_credit_type` re-created); the gross and fund-range CHECKs exempt it like
`CORRECTION` (`chk_payroll_credit_gross_amount_non_negative`, `chk_payroll_credit_fund_total_range`, same names); the
new `chk_payroll_credit_month_end_adjustment_shape` (a `SALARY` credit with no attendance row and a gross that isn't
0, whose statutory totals, fund total, deductions and top-up are all 0 and which is never below the minimum wage, so
its net equals its gross); the column `adjustment_seq` with its CHECK and unique index (above); and the unique
(assignment, date, type) index re-created to leave adjustments out. It changed no data. The month-end adjustment reads
one assignment's month through `idx_payroll_credit_app_date`, so it has no new index besides the unique one.

**Example row** for the Daily ₹1,000 example in §4.5 (a worked day, outside the trial, ₹50 Food deduction):
`credit_type=DAY`, `trial=false`, `gross_amount=1000.000000`, `worker_statutory_total=63.750000`,
`company_statutory_total=105.300000`, `fund_total=0.000000`, `total_deductions_applied=50.000000`,
`net_amount=886.250000`, `min_wage_top_up=0.000000`, `below_minimum_wage=false`, `vacancy_type=DAILY`,
`status=RELEASED`, `release_kind=AT_ONCE`, `released_at` = when it was credited. (The same day on a Salary
vacancy: `credit_type=SALARY_DAY`, `vacancy_type=SALARY`, `status=PENDING`, no release time or kind, until its
month is released or the worker leaves.) The month-end adjustment of Example 4 (§4.10, since `V86`):
`credit_type=MONTH_END_ADJUSTMENT`, `credit_date` = the month's last employed day, `attendance_id` empty,
`gross_amount=-248.138958`, `net_amount=-248.138958`, every statutory, fund, deduction and top-up amount
`0.000000`, `adjustment_seq=1`, `vacancy_type=SALARY`, `status=PENDING`.

#### `payroll_credit_earning` — one earning line per component (`V74`)

| Column | Type | Notes |
|---|---|---|
| `id` | UUID PK | |
| `payroll_credit_id` | UUID NOT NULL | FK → `payroll_credit`, `CASCADE` |
| `pay_component_id` | UUID nullable | FK → `pay_component`, `RESTRICT`; set on every `COMPONENT` line and, since `V83`, every `ARREARS` line (empty only on a `MONTH_END_ADJUSTMENT` line, since `V86`). Indexed |
| `line_kind` | VARCHAR(30) | `COMPONENT` (the engine's lines) / `MONTH_END_ADJUSTMENT` (since step 2b, `V86`: a month-end adjustment credit's one line: no component, `PAY_RATE_BREAKUP`, inside the pay rate, not extra pay, to the `WALLET`, either sign, never 0; CHECK `chk_payroll_credit_earning_adjustment_shape`) / `ARREARS` (since step 2a-1: a correction's difference on one component, either sign) |
| `section` | VARCHAR(30) | `PAY_RATE_BREAKUP` / `BENEFITS` / `EXTRA_PAY` |
| `inside_pay_rate` / `extra_pay_part` | BOOLEAN | inside the pay rate (e.g. an Included bonus) or on top / the Extra Pay part of a component |
| `goes_to` | VARCHAR(20) | `WALLET` / `FUND` |
| `amount` | NUMERIC(14,6) | ≥ 0 on a `COMPONENT` line; either sign on an `ARREARS` or `MONTH_END_ADJUSTMENT` line |
| UNIQUE (`payroll_credit_id`, `pay_component_id`, `extra_pay_part`, `line_kind`) | | a line can't be saved twice |
| UNIQUE (`payroll_credit_id`) WHERE `line_kind = 'MONTH_END_ADJUSTMENT'` | | **`V86`:** `uq_payroll_credit_earning_one_adjustment`, exactly one adjustment line per credit (the key above can't hold it: its component is empty, and empty values never collide) |

Example: the Daily ₹1,000 credit has five lines — Basic 500, HRA 250, Conveyance 183.35, Advance bonus 41.65,
EL 25 — all `COMPONENT`, `goes_to=WALLET`. The Example 4 month-end adjustment (§4.10) has one line:
`line_kind=MONTH_END_ADJUSTMENT`, no component, `section=PAY_RATE_BREAKUP`, `goes_to=WALLET`, `amount=-248.138958`.

#### `payroll_credit_statutory` — one statutory line per row (`V74`)

| Column | Type | Notes |
|---|---|---|
| `id` | UUID PK | |
| `payroll_credit_id` | UUID NOT NULL | FK → `payroll_credit`, `CASCADE` |
| `statutory_component_id` + `statutory_component_rate_id` | UUID NOT NULL | the row and the exact rate row used (composite FK → `statutory_component_rate`, `RESTRICT`) |
| `paid_by` | VARCHAR(20) | `WORKER` / `COMPANY` |
| `base_amount` / `amount` | NUMERIC(14,6) | ≥ 0 on a `CALCULATED` line (either sign on a `CORRECTION` line, `V83`; an `ARREARS` line's base is always 0 and its amount either sign, `V85`) — the wages the rate was applied to / the result |
| `note` | VARCHAR(300) nullable | why it is what it is, e.g. "capped: ₹1,800 already this month (all companies), max ₹1,800 a month" |
| `line_kind` | VARCHAR(20) NOT NULL default `CALCULATED` | **`V83`, step 2a-1:** `CALCULATED` (worked out by the engine, never negative) or `CORRECTION` (a correction's difference on one statutory row, either sign); every line from before `V83` is `CALCULATED`. **`V85`, step 2a-3:** `ARREARS` (a late notice's rate change on one row, with `base_amount` 0: CHECK `chk_payroll_credit_statutory_arrears_base`). The credit detail shows it as `lineKind` |
| UNIQUE (`payroll_credit_id`, `statutory_component_id`) | | |

#### `payroll_running_total` — what a worker already paid this month on a capped row (`V74`)

One row per (worker, month, statutory row with a wage ceiling — Employee PF today): `base_used`, `amount_used`
(NUMERIC(14,6)). Created on first use and locked (`SELECT … FOR UPDATE`) by every credit that reads it, so two
credits of one worker can't both use the same headroom. `HELD` credits are added only when released. Since step
1h-3 its `period_month` is the credit's **payroll month** (no DDL change), and a released credit is added in the
month it is released into, as saved (no new cap). The money state doesn't change it: a `PENDING` credit counts as
soon as it is saved, like a `RELEASED` one (step 1i). A payable credit of an unpaid trial whose `HELD` credits are
still in its payroll month (the trial was passed a moment ago, and their release follows) is therefore worked
out against them too, so the release can't pass the cap (plan §18 AP-2).

#### `statutory_eligibility` — eligibility decided once per period (`V74`)

One row per (worker, statutory category, period start): `period_start`, `period_end`, `eligible`, `decided_on`,
`basis_amount` (the wage that decided it — empty until the CA confirms which wage decides ESIC eligibility, plan
§17 item 3; until then everyone is eligible and the decision is provisional).

#### `payroll_credit_deduction` — what each deduction took from one credit (`V66`)

`payroll_credit_id` + `worker_deduction_id` + `amount` NUMERIC(14,6) ≥ 0 (after the walls). Written with the
credit, never worked out again; the payslip and the earning calendar read it.

#### `payroll_correction` — one header per posted correction (`V83`, step 2a-1; `change_summary` since `V84`; late-notice arrears since `V85`)

The audit record and the idempotency key of a correction (plan §18 AS): why, who asked, who approved, whether that
was the same admin, and the fingerprint of the amounts the approver reviewed. It is written even when no credit
changes, so every approved correction leaves its trail. Since `V85` it also heads a late notice's arrears for one
day (`source = 'LATE_NOTICE'`), written only for a day with arrears to post.

| Column | Type | Notes |
|---|---|---|
| `id` | UUID PK | `payroll_credit.payroll_correction_id` points here (`RESTRICT`) |
| `source` | VARCHAR(20) NOT NULL | `ATTENDANCE` (an approved change of a credited day's attendance facts) or, since `V85`, `LATE_NOTICE` (a late notice's arrears, posted by payroll) (CHECK) |
| `attendance_approval_id` | UUID | FK → `attendance_approval`, `RESTRICT`; UNIQUE (`uq_payroll_correction_attendance_approval`): one header per approval, so an approval posted twice writes nothing the second time; required for `ATTENDANCE`, empty for `LATE_NOTICE` (CHECKs `chk_payroll_correction_attendance_shape`, `chk_payroll_correction_late_notice_shape`) |
| `statutory_category_version_id` | UUID nullable | **`V85`, step 2a-3:** the late notice whose arrears the header posted (FK → `statutory_category_version`, `RESTRICT`); set exactly on `LATE_NOTICE`. UNIQUE (`statutory_category_version_id`, `vacancy_application_id`, `credit_date`) (`uq_payroll_correction_late_notice_day`): one arrears header per notice, assignment and day |
| `vacancy_application_id` / `credit_date` | UUID NOT NULL / DATE NOT NULL | the assignment (FK, `RESTRICT`) and the day corrected; index `idx_payroll_correction_assignment_date` |
| `reason` | VARCHAR(500) NOT NULL | the maker's reason, never blank (CHECK); on `LATE_NOTICE`, e.g. "Late government notice (ESIC from 01-Apr-2026): ESIC notice of 18 May" |
| `requested_by_admin_id` / `approved_by_admin_id` | UUID nullable | FK → `admin_user`, `SET NULL`: the maker and the checker; empty on `LATE_NOTICE` |
| `self_approved` | BOOLEAN NOT NULL | the maker approved it themselves; then both admin columns name the same admin (CHECK `chk_payroll_correction_self_approved`); always false on `LATE_NOTICE` |
| `fingerprint` | VARCHAR(64) NOT NULL | a SHA-256 of what the approver reviewed, as 64 lower-case hex digits (CHECK) |
| `change_summary` | VARCHAR(500) nullable | **`V84`, step 2a-2:** what changed, in words (AS-61), e.g. "Check-out 17:00 → 18:00; overtime 0 → 60 min"; NULL on the headers step 2a-1 posted; on `LATE_NOTICE`, e.g. "Arrears: Employee ESIC 0.75% → 1.00% from 01-Apr-2026". The pay slip and the corrections list show it |
| audit columns + `version` | | |

#### `payroll_anomaly`

| Column | Type | Notes |
|---|---|---|
| `id` | UUID PK | |
| `worker_id` / `company_id` | UUID NOT NULL | FK, `RESTRICT` |
| `payroll_credit_id` | UUID nullable | FK → `payroll_credit`, `RESTRICT` (since `V74`) — null only for `MISSING_UAN`/`MISSING_ESIC`/`MISSING_DOB` (worker-level facts) |
| `anomaly_type` | VARCHAR(30) (VARCHAR(20) before `V85`) | `MISSING_UAN`/`MISSING_ESIC`/`MISSING_DOB`/`NEGATIVE_NET`/`DEDUCTION_CAPPED`; since `V83` `CORRECTION_LIMITED`/`DEDUCTION_OVER_WALL`; since `V84` `MONTH_NET_NEGATIVE`/`RELEASE_SHORTFALL`; since `V85` `ARREARS_NOT_AUTOMATIC` (21 characters, hence the wider column; no list of values in the database: a name fits the 30 characters) |
| `detected_at` | TIMESTAMPTZ | |
| `details` | VARCHAR(500) nullable | |
| `period_month` | DATE nullable | **`V84`, step 2a-2:** the 1st of the payroll month a `MONTH_NET_NEGATIVE` is about; set on that type only (CHECK `chk_payroll_anomaly_period_month`) |
| `statutory_category_version_id` | UUID nullable | **`V85`, step 2a-3:** the late notice an `ARREARS_NOT_AUTOMATIC` is about (FK → `statutory_category_version`, `RESTRICT`); set on that type only (CHECK `chk_payroll_anomaly_late_notice`) |
| `resolved` | BOOLEAN default false | |
| `resolved_at` / `resolved_by_admin_id` / `resolution_note` | nullable, both-set-or-both-null with `resolved` | since `V84` a resolved `MONTH_NET_NEGATIVE` names no admin: it resolves by itself (the relaxed CHECK `chk_payroll_anomaly_resolution_consistency`) |
| UNIQUE (`worker_id`, `anomaly_type`) WHERE unresolved and worker-level | | `uq_payroll_anomaly_open_worker_level` (`V74`): a worker-level anomaly is raised once while open |
| UNIQUE (`worker_id`, `period_month`) WHERE unresolved and `MONTH_NET_NEGATIVE` | | `uq_payroll_anomaly_open_month_net` (`V84`): one open month-net anomaly per worker and month, the key of the raise's `ON CONFLICT` |
| UNIQUE (`statutory_category_version_id`, `payroll_credit_id`) WHERE the notice is set | | `uq_payroll_anomaly_late_notice_credit` (`V85`): a notice raises `ARREARS_NOT_AUTOMATIC` at most once per credit, resolved or not, so the nightly pass never raises again what staff already settled |
| audit columns | | |

#### `payroll_late_notice_arrears` — where payroll stands with each late notice (`V85`, step 2a-3)

One row per late notice payroll has looked at (added the first time a pass runs for it). A notice saved but not yet
looked at has no row; the admin list shows it as `NOT_STARTED`.

| Column | Type | Notes |
|---|---|---|
| `statutory_category_version_id` | UUID PK | the late notice; FK → `statutory_category_version`, `RESTRICT` |
| `status` | VARCHAR(20) NOT NULL | `PENDING` (being worked through; a pass with a failed day, or one within the settle time, leaves it here), `DONE` (every credit already made for its dates was looked at) or `NOT_AUTOMATIC` (it changes more than rates); `DONE` and `NOT_AUTOMATIC` never run again (CHECK) |
| `not_automatic_reason` | VARCHAR(1000) nullable | why: `Not only a rate change: ` and the reasons; set exactly on `NOT_AUTOMATIC`, never blank (CHECKs) |
| `last_run_at` / `completed_at` | TIMESTAMPTZ nullable | the last pass, and when payroll finished with the notice (set on `DONE`, empty on `PENDING`: CHECKs) |
| `last_summary` | VARCHAR(1000) nullable | what the last pass did, e.g. "12 day(s) posted (14 credit(s)), 1 line(s) not automatic, 0 failed." |
| audit columns + `version` | | |

#### `payroll_month_close`

| Column | Type | Notes |
|---|---|---|
| `id` | UUID PK | |
| `company_id` | UUID NOT NULL | FK → `company`, `RESTRICT` |
| `period_month` | DATE | always the 1st of the month |
| `state` | VARCHAR(20) default `OPEN` | `OPEN`/`EARNINGS_CLOSED`/`FULLY_CLOSED`; the screens show `EARNINGS_CLOSED` as "Released" (since step 1i) |
| `earnings_closed_at` / `fully_closed_at` | TIMESTAMPTZ nullable | match `state` exactly |
| `earnings_closed_by_admin_id` / `fully_closed_by_admin_id` | UUID nullable | **`V82`, step 1i:** who released / fully closed the month, FK → `admin_user`, `SET NULL`. Empty on a step that happened = the System (the nightly job's release on billing day); months closed before `V82` show System (plan §18 AR-7) |
| `trrn` / `challan_number` / `challan_filed_at` | nullable | manually admin-entered, never computed |
| UNIQUE (`company_id`, `period_month`) | | |
| audit columns | | |

#### `payroll_exit_release` — the release-at-exit marker (`V82`, step 1i)

One row per Salary assignment whose worker has left (plan §18 AR-10, AR-11). Read and written only under payroll's
assignment lock; only ever widened (a later date, or `ENDED`), never narrowed.

| Column | Type | Notes |
|---|---|---|
| `id` | UUID PK | |
| `vacancy_application_id` | UUID NOT NULL | FK → `vacancy_application`, `RESTRICT`; UNIQUE (one marker per assignment, also the lookup index) |
| `exit_kind` | VARCHAR(20) NOT NULL | `ENDED` (the assignment ended: every day is released) or `VACANCY_END_DATE` (the vacancy's end date passed: the days up to `released_through`) |
| `released_through` | DATE nullable | the last day released for `VACANCY_END_DATE`; empty exactly when `ENDED` (CHECK) |
| audit columns | | |

`V82` wrote a marker for every Salary assignment whose worker had already left (ended, or the vacancy's end date
before the migration day) and released their covered Pending credits.

#### `worker_deduction`

| Column | Type | Notes |
|---|---|---|
| `id` | UUID PK | |
| `company_id` / `worker_id` | UUID NOT NULL | FK, `RESTRICT` |
| `vacancy_application_id` | UUID nullable | FK, `SET NULL` — audit/display only, **never read by the payroll engine itself** |
| `deduction_type_id` | UUID NOT NULL | FK → `deduction_type`, `RESTRICT` (replaced the old `deduction_type` enum column in `V71`) |
| `amount` | NUMERIC(10,2) | > 0, per-occurrence |
| `recurring` | BOOLEAN | |
| `approval_status` | VARCHAR(20) default `NOT_REQUIRED` | `NOT_REQUIRED`/`PENDING_APPROVAL`/`APPROVED`/`REJECTED` — starts `PENDING_APPROVAL` only when its type needed approval when it was made |
| `requested_by_admin_id` | UUID NOT NULL | FK, `RESTRICT` |
| `decided_by_admin_id` / `decided_at` | nullable, paired | |
| `applied_at` | TIMESTAMPTZ nullable | one-time deductions only — set atomically by the first credit that takes it; a recurring one never gets "used up". `V74` reset it to empty (clean start) |
| `reason` | VARCHAR(500) nullable | |
| audit columns | | |

---

## 5. One worker's story across all three modules

Let's trace **Ramesh Kumar** through all three modules with consistent IDs, so you can see exactly how a
row in one table creates a row in the next.

**1. Vacancy posted (Vacancy module)**

```
vacancy:
  id = vac-0001, vacancy_code = VAC0000001
  company = BlueOak Facilities Pvt Ltd, designation = Security Guard
  vacancy_type = DAILY, status = DRAFT → PUBLISHED (2026-01-02)
  pay_rate = 700.00/day, headcount_required = 2, headcount_filled = 0
  trial_period_hours = 4, trial_period_paid = true
  payout_frequency = DAILY     ← copied by the server from the DAILY row of vacancy_type_rule
```

Admin publishes it on 2026-01-02 — night shift (09:00–18:00, not a night shift, no transport-safety needed),
then payroll quotes it on the Daily Pay Structure: minimum wage (passes), legal limits (pass), statutory for
Security Guard (all switched on). Payroll locks the pay terms (version, every value, the quote) from 2026-01-02.
The 4-hour trial fits easily (step 1g check): the vacancy offers months of 9-hour paid shifts.

**2. Worker assigned (Vacancy module)**

```
vacancy_application:
  id = app-0001, vacancy_id = vac-0001, worker_id = worker-ramesh
  status = ACCEPTED, source = ADMIN_ASSIGNED
  assignment_ended_at = NULL   ← still active
```

`vacancy.headcount_filled` goes 0 → 1. Since this is the vacancy's first-ever assignment, `first_applicant_at`
is stamped — Tier 2 fields on `vac-0001` are now locked.

**3. Worker attends (Attendance module)**

```
attendance:
  id = att-0001, vacancy_application_id = app-0001, attendance_date = 2026-01-05
  status = PRESENT, entry_method = ONLINE_PUNCH
  check_in_at = 09:08 (8 min late, within 30-min grace → not a late arrival, no LATE_ARRIVAL decision;
                       BlueOak's normal-day mode is Auto → no NORMAL_DAY decision either)
  check_out_at = 18:02 (within grace → no overtime, so no OVERTIME decision)
attendance_approval: no rows for att-0001 (nothing to decide)
```

(Had the vacancy allowed overtime, with Overtime Pay starting after 1 hour, and Ramesh checked out at 19:30, 90
minutes of overtime would be recorded and, with BlueOak's overtime mode `MANUAL` — the default since step 1h-2 —
an `OVERTIME` row would wait in the approvals queue. Since step 1h-3 the day's own `DAY` credit is still made at
the check-out; the `OVERTIME` credit follows once an admin approves, say, 60 of the 90 minutes, and pays 60. In
step 1h-2 the sweep held the whole day as `APPROVAL_PENDING` until then.)

**4. Payroll credits the day (Payroll module)**

Since step 1h-3 this happens at the check-out itself. Ramesh's check-out at 18:02 makes the day final
(`att-0001` is `PRESENT`, checked out and has no pending decision), so `AttendanceService.publishIfFinal`
publishes an `AttendanceDayFinalizedEvent` with the check-out. Moments after it commits,
`AttendanceDayFinalizedListener` hands the day to `AttendanceDayCreditor` (in the Attendance module), which calls
`PayrollCreditIngestionService` (in the Payroll module) with a plain data request — never a direct reference to
the `Attendance` or `Vacancy` entities themselves. Payroll works the day
out with the engine (§4.5) from the Daily Pay Structure version `vac-0001` locked when it was published:

```
payroll_credit:
  id = credit-0001, vacancy_application_id = app-0001, worker_id = worker-ramesh
  attendance_id = att-0001, credit_date = 2026-01-05, credit_type = DAY
  payroll_month = 2026-01-01   ← paid in January, the work month (January isn't fully closed)
  trial = true                 ← 5 Jan is inside the 4-hour trial window (one shift's paid hours pass 4 h)
  gross_amount = 700.000000    ← the sum of the earning lines below
  worker_statutory_total = the Employee PF + Employee ESIC lines
  fund_total = 0               ← Daily: Bonus and EL are paid with each credit (to the wallet)
  net_amount = gross − worker statutory − fund − deductions (exactly)
  vacancy_type = DAILY         ← since step 1i: the money state's key
  status = RELEASED            ← Daily pay is released at once (paid trial, nothing held)
  release_kind = AT_ONCE, released_at = the moment it was credited
payroll_credit_earning (one line each): Basic Pay, HRA, Conveyance, Advance bonus, EL
payroll_credit_statutory (one line each): Employee PF, Employee ESIC (worker);
  Employer EPF, EPS, EDLI, Admin Charges, Employer ESIC, Gratuity (company)
```

The exact amounts are the engine's: see the Daily ₹1,000 worked example in §4.5 for a line-by-line result. No
overtime credit is made (the check-out was within grace, so no overtime was recorded), and no `WEEK_OFF_WORK`
credit (5 January is a working day, not one of the vacancy's week-offs). When the nightly job runs the sweep at
01:00 on 6 January (since step 1h-4; an admin's "Retry now", `POST /api/v1/admin/payroll/credits/sweep`, does the
same), it first runs the attendance close-out (nothing to record: Ramesh punched in), then walks `app-0001` from
its day 1: 5 January already has its credit, so the walk adds nothing (`daysProcessed = 1`, `creditsCreated = 0`)
and moves the settled mark to 5 January. Before step 1h-3 this sweep was what made `credit-0001`, and before step
1h-4 an admin had to run it.

**5. If the trial had been unpaid instead**: credits inside the trial window are saved `status = HELD` while the
trial isn't passed yet. After each day credited by an event (since step 1h-3) and on each sweep run (every night
since step 1h-4), `isTrialPassed` is checked again for `app-0001`: once Ramesh's worked time exceeds 4 hours,
every `HELD` credit is released in one step, into the first month that isn't fully closed, and becomes `RELEASED`
(Daily pay; a Salary worker's would become `PENDING` until the month is released, §4.10). (In this story Ramesh
worked almost 9 hours on 5 January, so by the time payroll credits that day the trial is already passed and the
credit is `RELEASED` straight away.) Had the assignment finished before Ramesh passed, the `HELD` credits
would have been `FORFEITED` when a nightly sweep settled it.

**6. End of month (Payroll module)**

On 1 February (January has ended; an earlier call is refused with `422`) an admin presses "Release last month"
(`closeEarnings`) for BlueOak, January 2026 → January becomes `EARNINGS_CLOSED` ("Released"), and every `PENDING`
credit of that company paid in January (`payroll_month = 2026-01-01`) becomes `RELEASED` (`MONTH_RELEASE`): the pay
of BlueOak's Salary workers. Ramesh is a Daily worker, so `credit-0001` has been `RELEASED` since his check-out and
the release doesn't touch it. "Released" means officially credited: Ramesh can withdraw it through the wallet (v1,
`docs/wallet-api.md`), and money moves when that withdrawal is paid. A January day approved on 2 February still counts in January (its credit starts `RELEASED`). Had nobody
pressed the button, the nightly job would have released January at 01:00 on 5 February (Billing day, default the
5th; since step 1i). At 01:00 on 5 February the nightly job also approves, as `SYSTEM_APPROVED`, every attendance
request still pending about January or earlier (§3.3); those days still count in January and start `RELEASED`.
From 5 February (billing day; before it the full close is refused) the admin can `closeFully` January, which moves
no credit. A January day approved after that keeps `credit_date` in January but gets `payroll_month = 2026-02-01`
(a Salary worker's credit is `PENDING` there until February is released). No job fully closes a month: that is
always the admin's action.

**7. If Ramesh later quits or is removed** (Vacancy module, `removeWorker`): `app-0001.assignment_ended_at`
gets set, `vacancy.headcount_filled` drops back to 0, and — since `vac-0001.auto_refill_enabled = true` and
there's still plenty of runway before `end_date` — a `vacancy_refill_signal` row opens for `vac-0001`,
visible to an admin to manually assign a replacement. If Ramesh is checked in at that moment, attendance flags
that open day as a forgotten check-out once the removal commits, pre-filled at the removal time (or the shift end,
if that came first), for an approver to confirm (§3.3). Payroll keeps going for the days Ramesh was employed: each
final day is still credited by its event, and the nightly sweeps credit whatever is left of `app-0001` up to the
leaving day (the removal day if Ramesh has an attendance row that day, else the day before), then stamp
`app-0001.payroll_settled_at` and stop visiting it; from then on a manual entry for any of its days is refused
(step 1h-3). The same happens at the
vacancy's end date (30 June) if Ramesh stays to the end. Had Ramesh been a Salary worker, his `PENDING` pay of
`app-0001` would be released at once when the removal commits (the `attendance.release-pay-at-exit` listener;
`release_kind = EXIT`), the nightly walk does the same if that was missed, and the days credited after it start
`RELEASED` too; at the vacancy's end date the walk releases the pay up to that date (since step 1i, §4.10). As a
Daily worker his pay was already `RELEASED`.

This is the whole loop: **Vacancy decides the deal → Attendance records the facts → Payroll turns facts into
money**, and endings/removals in either Vacancy or Attendance always flow back through the same
`VacancyAssignmentEndingService`/`VacancyRefillSignalService` seam so the vacancy's own headcount and
refill-signal state never drifts out of sync.

---

## 6. Known gaps and decisions still waiting on you

These are flagged **in the code itself** (not my own invention) as things built conservatively, pending your
confirmation — collected here in one place since you asked to be told about anything like this:

1. **The statutory base still needs a chartered accountant's sign-off.** Since payroll step 1f it is no longer
   hardcoded: each Pay Structure's ticks decide which lines count (seeded: Basic Pay, plus the Sec 2.4 50%
   add-back), and every statutory line saves the base it used. But the seeded choice comes from the governing
   spec, whose own checkbox matrix for this was corrupted/illegible in the source document — *"CA to confirm:
   ESIC on basic assumes HRA and conveyance are excluded components"* (plan §17 items 1, 2 and 8). It underlies
   every PF/ESIC/gratuity figure platform-wide; per the project charter it needs explicit CA/business sign-off
   before it's trusted in production. Fixing it, once answered, is a data change on the Pay Structure screen.
   Step 1f also made build choices that wait for your review; its open questions were answered on 22 Dec
   (`docs/payroll-redesign-plan.md` §18 AJ: e.g. no "sandwich" rule for week-offs inside absences; a vacancy
   shorter than its unpaid trial forfeits all trial pay — since step 1g publish refuses a vacancy whose working
   time can't fit its trial, §2.5; which wage decides ESIC eligibility stays with the CA). The choices are in
   §18 AI.
2. **No worker/company self-service portal exists anywhere yet.** Every "application," "leave request," and
   "direct assign" is recorded by an **admin acting on the worker/company's behalf** — there is no worker
   login, no company-owner login. The `WORKER_APPLIED` application source and the "company owner must
   approve a forgotten checkout" rule are both scaffolded for a self-service flow that doesn't exist yet (ATW
   admins approve forgotten check-outs in the approvals queue for now, plan §18 AO-14; overdue decisions are only
   flagged and counted — the reminder emails also wait for the company portal, AL-6).
3. **No tenant/company-level data isolation (row-level security) exists in the payroll module.** Any admin
   holding a bare permission code can currently read/act on *any* company's payroll data — there's no
   per-company scoping check yet.
4. **No worker-discovery/matching/notification engine** — `vacancy_refill_signal` only *detects and exposes*
   the need for a replacement; nothing searches for or contacts candidate workers automatically.
5. **Background jobs: built in step 1h-4; month close stays manual.** The hourly forgotten check-outs, the
   nightly job (silent leave approval, billing-day system approvals, the payroll sweep with its close-out) and
   the outbox retries every 15 minutes run by themselves (§1; `docs/payroll-redesign-plan.md` §18 AJ-13, AJ-15,
   AJ-18, AL-5, AL-7). They run inside the backend, on one app copy at a time, so Azure needs no scheduler or
   extra service for them; their optional settings (turning the timers off, changing their times, the outbox
   limits) are in `HANDOVER.md`, "Background jobs". Still on demand only: **month close**, both stages (§4.10):
   a full close can't be undone, and when to close is an operational decision. AJ-20's salary release on billing
   day is step 1i. `POST /api/v1/admin/payroll/credits/sweep` stays as an optional "Retry now". *(Since step 1i
   the nightly job also releases last month on billing day when nobody did, and each nightly step runs even when
   an earlier one fails; the full close stays an admin action, allowed from billing day.)* *(Since step 2a-2 a
   fifth nightly step re-checks the month-net anomalies, §4.9.)* *(Since step 2a-3, which runs on Azure dev
   since 26 Dec 2026, a sixth posts late-notice arrears, §4.10.)* *(Since step 2b, built and tested 26 Dec 2026 and
   on Azure dev since 26 Dec 2026, revision 0000085, the nightly walk also checks each Salary month's Fixed month-end adjustment, §4.4.)* *(Since 2 Jan 2027, V102, plan §18 BC-5, a new step right after the walk expires
   the vacancies that ran to their end date, §2.2: seven steps in all.)*
6. **Cancellation: built in step 2h (30 Dec 2026, V101).** An admin cancels or shortens a vacancy for the
   company (`docs/vacancy-api.md` §5.4), with Cancellation Compensation from the Payroll Setting
   `CANCELLATION_WINDOWS`; the shares stop at `AWAITING_PAYMENT`, because nothing bills the company yet (item 8).
   Since 2 Jan 2027 (plan §18 BC-1) an end date that has already passed can't be extended any more.
7. **The `FESTIVAL_WORK` credit type** has been credited since step 2f (the company festival calendar,
   `docs/payroll-api.md` §6.16); EL-leave payouts from the EL fund are still Phase 2. *(Through step 2a-1
   this item also listed `CORRECTION`: since step 2a-2 an approved correction request posts `CORRECTION` credits,
   §3.3 and §4.10. Arrears for a late statutory notice run on Azure dev since 26 Dec 2026 (step 2a-3, V85), §4.10.
   The Fixed month-end adjustment, also listed here as Phase 2 before, is step 2b's `MONTH_END_ADJUSTMENT` credit
   (V86, built and tested 26 Dec 2026, on Azure dev since 26 Dec 2026, revision 0000085), §4.10.)*
8. **Billing/invoicing modules don't exist yet, and the wallet is v1 only.** Since step 1i `RELEASED` is
   payroll's terminal money state (it replaced `PENDING_WALLET_CREDIT`). Since wallet v1 (V99, V100,
   `docs/wallet-api.md`) the wallet reads the `RELEASED` credits live and keeps no copy, so nothing is posted twice;
   money moves when an admin's withdrawal is paid by hand. Nothing yet bills the company, and payouts are not
   automatic.
9. **A small step 1h-2 question** (also in `docs/attendance-api.md` §7): the approvals queue has no "current
   only" filter (a decided status also lists decisions that are no longer current). Two others are settled: a
   rejected manual entry is excused by any leave application that isn't rejected, pending ones included — the
   close-out's rule (plan §18 AO-7); and a day's full decision history and edits are read with
   `GET /api/v1/admin/attendance/{attendanceId}/history` (AO-16). The 22 Dec review's five questions (plan §18
   AO-Q1 to AO-Q5) were answered on 22 Dec and built in the AO follow-up (the box at the top); for AO-Q5, an
   entry for an assignment that ended as a day-1 no-show stays refused. The warning when a Payroll Settings
   change makes live vacancies' overtime unreachable was built in step 1h-4 (§4.2); a day-1 field on the
   application response was deferred.
10. **Assignments with no working day keep their slot.** An assignment accepted after its vacancy's last shift
    (possible before the AO follow-up's direct-assign refusal, §2.7) has no day to close (the close-out still
    visits it until the vacancy expires). Since 2 Jan 2027 the nightly expiry ends it with `VACANCY_ENDED` once the
    vacancy's last check-out has closed and payroll has settled it, which frees its slot. Payroll credits nothing for it and settles it. Direct
    assign refuses new ones.
11. **Step 1h-3's known limits** (accepted for now, `docs/payroll-redesign-plan.md` §18 AP; step 1h-4 closed the
    last three): an entry racing the settling by milliseconds is still saved (its event credits the day; on an
    unpaid trial that credit stays `HELD`); a manual entry committing just after a walk read its page can be
    passed by that walk's move of the settled mark (its own event credits it, and the check before settling finds
    it); Salary week-offs nobody worked are paid only by the sweep (since step 1h-4 it runs every night); a day
    whose background credit failed waited for the sweep or a restart (since step 1h-4 the outbox job retries it
    every 15 minutes with a back-off, and the nightly sweep is the backstop; a restart no longer resends); and
    every day credited by an event leaves a completed row in `event_publication` (since step 1h-4 the outbox job
    deletes completed rows after 7 days). Also: the `credited` flag is only on attendance report rows (not on the
    approvals queue item or the check-in/check-out answer), and a request that itself makes its day final still
    answers `credited: false` (the credit lands moments later).
12. **Step 1h-4's known limits** (accepted for now, `docs/payroll-redesign-plan.md` §18):
    * A Piece Rate day whose units were never recorded stays waiting: there is no request, so billing day has
      nothing to approve (the sweep keeps listing it in `waiting`).
    * A request about an earlier month that is created after the current month's billing-day run waits for the
      next billing day (with Billing day 5: a request made on 10 February about a January day is approved on 5
      March, unless an admin decides it first).
    * The Payroll Settings overtime warning counts neither the company's grace nor later scheduled changes of
      either setting.
    * Earned Leave on a leave approval (§3.4): the three conditions (one of the assignment's working days, not a
      week-off; the worker not present that day; a whole EL day left) aren't in the spec and wait for your confirmation; and an
      EL day drawn by an approval made in advance stays drawn even if the worker then works that day. *Your
      answer, 24 Dec:* that is right; it stays taken unless the leave is cancelled. No leave cancellation exists
      yet, so it always stays for now; a future cancel action should give the EL day back.
    * An app copy killed during the nightly run holds its lease for up to 2 hours; the 02:00–06:00 timers then
      catch the night up.
    * A due failed event waits behind others only when more than 1,000 failed events are waiting at once: each
      outbox run (every 15 minutes) looks for the due ones among the 1,000 oldest failed events and sends at most
      100 (fewer while earlier retries are still running).
    * Database pool sizing and extra `event_publication` indexes for very large volumes are deferred.
    * A future worker "reliability score" must not count the forgotten check-outs the system flags at an
      assignment's ending: they are the system's, not the worker's.
    * Publishing checks overtime only against the settings in force on the day of publishing, so a vacancy
      published after a cut-off or earliest check-in change is scheduled, but before it applies, isn't checked
      against it. You confirmed on 24 Dec that this stays a known limit (open).
13. **Step 1i's known limits** (accepted for now, `docs/payroll-redesign-plan.md` §18 AR, with your six answers of
    24 Dec):
    * A Salary day credited after its month was fully closed goes into the next month that isn't fully closed and
      is Pending there until that month's release (your answer to question 1).
    * An admin who fully closes a month on billing day before that night's 01:00 run makes the requests the night
      approves count in the next month (Pending there).
    * Suspending a company ends no assignment, so its workers get no release at exit; their Pending waits for the
      monthly release until Phase 2's orderly worker release (your answer to question 6).
    * A leaver's last days still waiting for approval are released when approved, which can be later than the Code
      on Wages' two working days; this is on the lawyer's list with the payment deadlines (your answer to question
      3). Billing day is limited to 2 to 7 until the lawyer answers (question 4).
    * After an outage of more than a month, a company-month with only Daily, Hourly or Piece Rate credits can stay
      `OPEN` (its money is already released); close fully then needs a manual Release first.
    * Deploying `V82` breaks the V81 app version still serving during the switch (its credit and month-close
      calls fail until the new version takes the traffic; failed day credits are retried); rolling back past `V82`
      needs a database restore or a re-seed (`HANDOVER.md`, "Background jobs"). On Azure dev the first nightly run
      after the deploy releases November 2026 and any older month still holding Pending pay.
    * For credits released from `HELD` before `V82`, `released_at` is approximate (the credit's creation time);
      months closed before `V82` show the System as who released and fully closed them.
    * Phase 2's corrections must follow the same start rule (before the release a correction changes the Pending;
      after it, the correction goes into the next month). *(Built this way in step 2a-1: plan §18 AS-6, AS-7;
      §4.10.)*
    * Month totals add per-worker amounts rounded up to the paisa, so they can differ by paise from the unrounded
      sum of the credits.
    * "Released" moves no money by itself (since wallet v1 it is what the worker can withdraw; a paid withdrawal
      moves the money): the screens must not show it as paid out.
14. **Steps 2a-1 and 2a-2's known limits** (accepted for now, `docs/payroll-redesign-plan.md` §18 AS):
    * Deductions that no longer fit after a correction lowered a day's pay are settled by hand (nothing is refunded
      automatically), and each further correction of that day raises `DEDUCTION_OVER_WALL` again (AS-21).
    * A day whose pay terms changed after it was paid can't be corrected (AS-29), and festival work can't be
      corrected yet (AS-37). *(A day whose statutory rates a late notice changed can be since step 2a-3: AT-7.)*
    * A change to the pay engine itself makes the reproduce guard refuse to correct the credits worked out before it
      (they can't be worked out again exactly, AS-5).
    * Negative `RELEASED` corrections ("to recover", AS-10) lower what the worker can withdraw since wallet v1;
      nothing else takes the money back, and an automatic posting can leave a worker below zero
      (`docs/wallet-api.md` §9).
    * A held original and its correction can be released into different months (AS-27).
    * A correction paid in a later month is limited by the wage ceilings of both months: an interim rule until the CA
      answers (AS-43; plan §17 item 36).
    * No notification tells anyone that a correction waits, and a correction has no time limit (AS-18, AS-19); one
      nobody decides stays pending and overdue, since billing day never approves it (AS-17).
    * The salary sheet's day count and the ECR wages with corrections are interim rules for the CA (AS-23, AS-64).
    * Two postings at the same moment can leave a month-net anomaly out of date until the nightly re-check (AS-62).
    * With no other approver, a correction above ₹5,000.00 of gross change (alone, or with the day's earlier
      self-approved corrections), or one that makes new pay payable, waits until a second approver is added (AS-55).
    * Deploying `V84` is safe for the version still serving (it only adds), but rolling back to the `V83` image works
      only while no correction request and no anomaly of the two new types exists (`HANDOVER.md`, "Background
      jobs").
15. **Step 2a-3's known limits** (`V85` runs on Azure dev since 26 Dec 2026; accepted for now,
    `docs/payroll-redesign-plan.md` §18 AT, "Known limits of step 2a-3"):
    * Only rate changes get arrears automatically: anything else a notice changes is settled by hand
      (`NOT_AUTOMATIC`; plan §17 item 16), and so is every row of a credit with a row whose lines aren't plain
      base × rate (`ARREARS_NOT_AUTOMATIC`).
    * A rate notice stays `PENDING` until a nightly pass at least 10 minutes after its save (the settle time).
    * A credit whose saved snapshot can't be read is flagged `ARREARS_NOT_AUTOMATIC` (logged at ERROR) and settled
      by hand; the notice still finishes.
    * For a `NOT_AUTOMATIC` notice or a flagged credit, later fact corrections keep pricing under the old law, so the
      hand settlement must allow for them.
    * A pass running longer than an hour can be started a second time by the outbox job: money stays right, the work
      is done twice. A day in the range of a back-dated new category still can't be corrected (open point, plan §18
      AT).
    * Whether EPFO's ECR needs arrears in its arrear columns, and how the ESIC return shows them, is a CA question
      (plan §17 item 37); until it is answered they count in the month they are paid.
    * Deploying `V85` is safe for the version still serving (it only adds), but rolling back to the `V84` image works
      only until the first arrears or `ARREARS_NOT_AUTOMATIC` exists (`HANDOVER.md`, "Deploying V85 and rolling back
      past it").
16. **Step 2b's known limits** (`V86`, built and tested 26 Dec 2026, on Azure dev since 26 Dec 2026, revision 0000085; accepted for now,
    `docs/payroll-redesign-plan.md` §18 AU):
    * The adjustment carries no PF, ESIC, Bonus or EL and isn't in the ECR/ESIC wages: an interim rule until the CA
      answers (plan §17 item 38; a "yes, statutory applies" answer is a code step). That is why production stays on
      Calendar, a process rule with no switch behind it; the Payroll Settings preview says so.
    * A floor month (every working day an unpaid absence in Fixed mode) can take back all the wallet pay of the
      month's Salary days while the statutory already withheld on them isn't given back, so the month's net goes
      below zero and raises `MONTH_NET_NEGATIVE` (never `NEGATIVE_NET`). The detail's `floorApplied` can also say
      true by a few millionths when the formula's own "never below 0" was the real cause.
    * No rounding change in step 2b: all of rule P's month-end rounding is step 2c (the owner's decision of 26 Dec,
      AU-16), so today's pay slip shows Example 4's adjustment as −₹248.13 where the plan's §6 says −₹248.14, and
      the slip's rows can miss the gross by a paisa.
    * A month released before the walk covers its end gets its line in the next month (the money is right, a month
      late): a manual release between 00:00 and the walk on the 1st, a night shift ending after the walk, or a walk
      that fails or is refused on billing day. Press "Retry now" before a manual release on the 1st or 2nd.
    * Until step 2f a skipped festival counts as an unpaid absence, so Fixed mode cuts it at salary ÷ N.
    * No backfill: months the walk passed before step 2b get no line unless a later check covers them (with the
      default Calendar, none is expected).
    * A refusal (the safety check) blocks that month's last day on the walk until it is fixed; on an event it is
      retried by the outbox, then dead-lettered.
    * Two assignments in one work month give two rows; on the worker's pay slip they share the month's row when they
      share a destination.
    * A month with no Salary day credit that isn't forfeited (a vacancy with no week-off and every day unpaid) posts
      nothing, where the formula with N above the month's days would pay something (a CA question, plan §17 item 39).
    * A missing Month days setting silently counts as Calendar, as before.
    * The month's facts are read by two READ COMMITTED statements (the days, then their decisions), not one
      snapshot: a decision written between them is caught by the next check.
    * Stored contracts: the event's class name (`SalaryMonthChangedEvent`) and the listener id
      `attendance.salary-month-changed` are saved in `event_publication`, so renaming either later needs a migration
      of the stored rows.
    * Deploying `V86` is safe for the version still serving (it only adds), but rolling back to the `V85` image works
      only until the first adjustment exists (`HANDOVER.md`, "Deploying V86 and rolling back past it").
