# ATW Admin API — Payroll

Reference for the admin frontend. Covers the Payroll module: the per-credit computation engine, worker
deductions, the anomaly worklist, two-step month close, the four Sec 9.4 reports, and the payroll redesign's
Payroll Setup screens: Statutory Components (§6.9), Pay Structures (§6.10), Payroll Settings (§6.6), Deduction
Types (§6.7) and Designation statutory switches (§6.11). The old payroll rates / payroll settings screens were
deleted in step 1c. Since **step 1f (21 Dec 2026)** every credit is worked out by the new engine and saved as
**lines** (one earning line per Pay Structure component, one statutory line per statutory row); the old fixed
split is gone. **Step 1g (22 Dec 2026)** adds vacancy form rules: a vacancy may allow overtime only when its type's
Pay Structure has an active Overtime Pay, and Bonus and Earned Leave can no longer be made inactive. **Step 1h-2
(22 Dec 2026)** moves attendance approvals onto separate decisions (`docs/attendance-api.md` §2.2): what payroll
pays for overtime, Piece Rate units and week-off work now follows them, and Payroll Settings has two new keys.
**The follow-up to step 1h-2 (23 Dec 2026)** makes those two keys set one check-out closing time, and the vacancy
pay quote now blocks overtime that could never be recorded. **Step 1h-3 (23 Dec 2026)** credits each attendance
day in the background as soon as it becomes final, and gives every credit a **payroll month** (`payrollMonth`, the
month it is paid in) next to its work date (`creditDate`): a late credit for an already fully closed month is paid
in the next month that isn't, and a month can be closed only once it has ended. **Step 1h-4 (24 Dec 2026)** adds
the background jobs: every night at 01:00 (India time) the payroll sweep runs on its own, so "retry now" is no longer
a daily duty, and Payroll Settings has a new key, Billing day. **Step 1i (24 Dec 2026)** gives every credit a
**money state**: Daily, Hourly and Piece Rate pay is Released as soon as it is credited, and Salary pay stays
Pending until its month is released ("Release last month", for one company or all, or the nightly job on billing
day) or the worker leaves. **Step 2a-1 (25 Dec 2026)** builds the engine that corrects a day already credited
(`V83`); nothing called it until step 2a-2. **Step 2a-2 (25 Dec 2026)** lets an admin correct such a day: a
correction request is previewed, submitted and approved by a second admin (or, within limits, by the maker) in
attendance (`docs/attendance-api.md`), and payroll posts the pay difference as new `CORRECTION` credits, shown on
the credit detail, a new corrections list (§6.13), the pay slip, the earning calendar, the salary sheet and the
ECR/ESIC file; a worker's month whose net falls below zero is flagged (`V84`). **Step 2a-3 (26 Dec 2026)** posts
arrears for a late government notice: when a Super Admin saves a statutory change for a date that has already
started and it only changes rates, payroll gives each credit already made for its dates an arrears correction
(`V85`, on Azure dev since 26 Dec 2026), and a new late-notices list (§6.14) shows each notice's
progress. **Step 2b (26 Dec 2026)** adds the Fixed-mode month-end adjustment: when Month days is set to Fixed, each
Salary worker's month gets a `MONTH_END_ADJUSTMENT` credit that makes each unpaid absence cost salary ÷ N instead
of salary ÷ days in month, shown on the credit detail, the pay slip, the salary sheet and the earning calendar
(`V86`; built and tested 26 Dec 2026, on Azure dev since 26 Dec 2026, revision 0000085). **Step 2d (26 Dec 2026)**
tells companies about payroll changes: the statutory, Payroll Settings and minimum wage previews gain `impact` (the
running vacancies, workers and companies a change touches, with money where it is cheap to work out), the owner of
each affected company is emailed when a change is saved, a few days before it starts and when it is withdrawn, a
new change-notices list (§6.15) shows who was told, and a minimum wage now starts tomorrow or later, or is saved as a
late government notice (built and tested 26 Dec 2026 (V87, V88), on Azure dev since 27 Dec 2026, revision 0000087).
**Step 2e (27 Dec 2026)** gives Super Admins two tools for the locked pay terms of running vacancies: move one
vacancy, or every running vacancy of a type, to a newer Pay Structure version, or break one vacancy's lock to set some
of its company values, from a date tomorrow or later, each with a preview, and cancel a saved change before its date;
the owners of the affected companies get the change-notice emails (§6.12.1; `V89`; built and tested 27 Dec 2026, on
Azure dev since 27 Dec 2026, revision 0000089). **Step 2f (29 Dec 2026)** adds each company's festival calendar: an
admin adds a festival (a date tomorrow or later, a name, a Festival Pay multiplier and what it covers), a worker who
works it is paid the day plus (multiplier − 1) × the day's pay (`FESTIVAL_WORK`, now produced), a Salary worker is paid
it whether or not they come, the other workers have a day off, and the company owner is emailed on every add, change
and delete (§6.16; `V97`; built and tested 29 Dec 2026, on Azure dev since 30 Dec 2026, revision 0000094). **The
deduction fix (29 Dec 2026)** ties each worker deduction to one vacancy assignment, with the pay day it starts from, a
preview, a Stop button and carry-forward; it **breaks the deduction create and bulk calls** (§6.2; `V96`; on Azure dev
since 29 Dec 2026, revision 0000093). **Step 2c (30 Dec 2026)** rounds each worker's month at each company once, at
month end (plan rule P): every earnings row to the paisa so the rows add up to the gross, every statutory row by its own
rule (all "to the paisa" for now), and the net up to the next rupee, shown as its own Round off line; "Close fully"
freezes those figures and posts one `ROUNDING` credit per worker so the month's credits add up to the net, which ATW
pays (§3, §5, §6.4, §6.5; `V98`; built and tested 30 Dec 2026, on Azure dev since 30 Dec 2026, revision 0000096).
**Step 2g (30 Dec 2026)** adds the minimum-wage report (§6.5, `GET /min-wage`): per company and vacancy, the days
topped up to the minimum wage, the top-up total and the Piece Rate days below it; and two credit-list filters,
`toppedUp` and `belowMinimumWage` (§6.1); no migration. **Step 2h (30 Dec 2026)** adds Cancellation Compensation:
an admin cancels or shortens a published vacancy for the company (`docs/vacancy-api.md`, "Cancel or shorten"), and
each charge is kept here, awaiting the company's payment, with a list, what each company owes and a Super Admin's
void (§6.17; `V101`). Read the "Changes in step 2c", "Changes in step 2f",
"Changes in the deduction fix",
"Changes in step 2e", "Changes in step
2d", "Changes in step 2b", "Changes in step 2a-3", "Changes in step 2a-2", "Breaking changes in step 1i", "Changes in
step 1h-4", "Changes in step 1h-3", "Changes in the follow-up to step 1h-2", "Changes in step 1h-2", "Breaking changes
in step 1g" and "Breaking changes in step 1f" boxes below first.

- **Base URL (local):** `http://localhost:8080`
- **Base URL (Azure dev):** `https://ca-atw-be-dev-si-01.mangocliff-a44a4caf.southindia.azurecontainerapps.io`
  (it runs the payroll redesign, migration `V80`, since 24 Dec 2026, and step 1h-4, migration `V81`, since the
  same day; step 1i, migration `V82`, step 2a-1's correction engine, migration `V83`, and step 2a-2, migration
  `V84`, since 25 Dec 2026; step 2a-3, migration `V85`, since 26 Dec 2026; step 2b, migration `V86`, is built
  and tested 26 Dec 2026, on Azure dev since 26 Dec 2026, revision 0000085; step 2d is
  built and tested 26 Dec 2026 (V87, V88), on Azure dev since 27 Dec 2026, revision 0000087; step 2e, migrations
  `V89` and `V90`, is on Azure dev since 27 Dec 2026, revision 0000089; the deduction fix, migration `V96`, since 29
  Dec 2026, revision 0000093; step 2f, migration `V97`, since 30 Dec 2026, revision 0000094; step 2c, migration
  `V98`, since 30 Dec 2026, revision 0000096).
  Start at [FRONTEND_HANDOVER.md](../FRONTEND_HANDOVER.md).
- **API version:** every path below is under `/api/v1` (e.g. `/api/v1/admin/payroll/credits`).
- **Live, interactive docs:** Swagger UI at `/swagger-ui.html`, OpenAPI JSON at `/v3/api-docs`
- **Content type:** `application/json` for all requests/responses
- **Admin-console only:** there is currently **no worker-facing or company-facing portal auth** anywhere in
  this codebase. Every endpoint below is reachable only by an authenticated admin — never directly by a
  worker or a company user. If a future worker/company portal needs any of this data, it will go through a
  new, separately-designed read surface, not these endpoints.

> ## Changes in step 2c (30 Dec 2026)
>
> Month-end rounding, all of plan rule P (plan `docs/payroll-redesign-plan.md` §18 AZ; migration `V98`). **Built and
> tested 30 Dec 2026, on Azure dev since 30 Dec 2026, revision 0000096.** No endpoint was added, removed or renamed, and no request body changed. Responses only gain
> fields; the amounts of the month totals change (they are rounded by rule P now).
>
> 1. **The figures of a worker's month at a company** (AZ-10): each earnings row (component and destination, or the
>    month-end adjustment of one work month) is rounded half-up to the paisa, and one wallet row (Balance of Pay Rate,
>    else Basic Pay, else the largest wallet row; never a fund row or an adjustment) takes the leftover paisa, so the
>    rows add up to the gross; each statutory row is rounded by its own rule (`V98` set every row to `NONE`, "to the
>    paisa", until the CA answers); each deduction is rounded half-up; **net before rounding** = gross − worker
>    statutory − to funds − deductions; the **net** is rounded by the new setting "Month-end net rounding" (up to the
>    rupee by default, so a negative net moves toward zero); **round off** = net − net before rounding. A worker paid by
>    two companies gets each company's month rounded on its own. *Example:* Basic 1,250, HRA 625, Conveyance (Balance)
>    458.375, Bonus 104.125, EL 62.50 → rows 1,250.00 + 625.00 + 458.37 + 104.13 + 62.50 = gross 2,500.00 (Conveyance
>    took the leftover paisa); PF 150.00, ESIC 9.375 → 9.38; net before rounding 2,340.62, round off 0.38, net 2,341.00.
>    Plan Example 4's adjustment `-248.138958` now shows `-248.14`, as the plan says.
> 2. **New in every report row: `figuresStatus`** (AZ-13): `PROVISIONAL` (the month isn't fully closed: worked out
>    live from the credits), `FINAL` (frozen at "Close fully") or `CLOSED_BEFORE_ROUNDING` (fully closed before step 2c:
>    shown exactly as before, no round off). The pay slip and the salary sheet also gain `netBeforeRounding` and
>    `roundOff` (the ECR / ESIC rows gain only `figuresStatus`), and the pay slip gains `companies[]`, each company's
>    own rounded month (§6.5). A salary sheet row leaves the two out when it is `CLOSED_BEFORE_ROUNDING`; a pay slip
>    leaves them out only when **every** company's month closed before step 2c (a slip mixing such a company with a
>    `FINAL` one is `CLOSED_BEFORE_ROUNDING` yet sends them, with the `FINAL` company's round off). Hide the rows when
>    the fields are absent, never by reading `figuresStatus`.
> 3. **"Close fully" freezes the month** (AZ-12): in the same transaction it saves every worker's figures and rows (the
>    company's statutory rows too, for billing), posts the `ROUNDING` credits and marks the month `FULLY_CLOSED`. A
>    repeat changes nothing. The month view gains `figuresStatus` and, once frozen, `rounding` (how many workers, the
>    total round off, how many `ROUNDING` credits and their total) (§6.4). A month fully closed before step 2c is never
>    frozen later.
> 4. **A new credit type `ROUNDING`** (AZ-11, §5): the net minus the exact net of the month's credits (6 decimals), so
>    the month's credits add up to the net exactly; `RELEASED` at "Close fully" (`releaseKind` `MONTH_RELEASE` under
>    Salary, `AT_ONCE` under Daily, Hourly and Piece Rate), dated the month's last day, no lines. One below zero is
>    "to recover". It shows in the credits list, the pay slip's `lineItems` and the earning calendar (`jobType`
>    `ROUNDING`, after the day's other rows); add the code to every label map (label "Rounding").
> 5. **Pending and Released stay the money credited** (AZ-13), rounded as before (§3). Before "Close fully" they don't
>    hold the round off yet, so `totalPendingNet` + `totalReleasedNet` can differ from `totalNet` by up to a rupee;
>    after it the `ROUNDING` credit is in Released and they add up to the net. Show the round off as its own line;
>    never recompute one figure from the others.
> 6. **The ECR / ESIC file** (AZ-14): each field's `amount` adds up the rounded statutory rows with that report field;
>    `wages` (the bases) round half-up to the paisa. Each row gains `figuresStatus`.
> 7. **Payroll Settings: 28 keys.** New `MONTH_END_NET_ROUNDING` ("Month-end net rounding", group `BILLING`, CHOICE
>    `UP_TO_RUPEE` "Up to the rupee" / `PAISA` "Paisa", from 1 Jan 2026 `UP_TO_RUPEE`); it changes only from a 1st
>    and its change notice reaches every running vacancy (AZ-4, AZ-16; §6.6, §7).
> 8. **Statutory rows:** `V98` set `rounding` to `NONE` on every statutory rate row of every version (AZ-5, AZ-15); a
>    later change goes through "Change from a date" as usual (§6.9).
> 9. **Stored contracts:** the credit type `ROUNDING`, the setting key `MONTH_END_NET_ROUNDING` and its values, the
>    figures statuses and the `rule: "MONTH_END_ROUNDING"` snapshot of a `ROUNDING` credit are saved in the database:
>    never rename them.
> 10. **Roll forward only:** an image from before `V98` can't read `ROUNDING` credits or the new setting; fix forward
>     instead of rolling back.
>
> ## Changes in step 2f (29 Dec 2026)
>
> The company festival calendar and Festival Pay (plan `docs/payroll-redesign-plan.md` §18 AY; migration `V97`).
> **Built and tested 29 Dec 2026, on Azure dev since 30 Dec 2026, revision 0000094.** Five endpoints are new: `GET`, `POST
> /api/v1/admin/payroll/festivals` and `GET`, `PUT`, `DELETE /api/v1/admin/payroll/festivals/{id}` (§6.16). Two permission codes are new: `payroll.view_festivals` and
> `payroll.manage_festivals` (§8). No endpoint was removed or renamed and no request body of another endpoint changed.
>
> 1. **A festival** (AY-1 to AY-4): a company, a date tomorrow or later (India time), a name (1 to 80 characters), a
>    Festival Pay multiplier (at least 1, at most 4 decimals) and what it covers: `ALL` the company's vacancies,
>    `SITE` the vacancies at some of its addresses (also those published there later) or `VACANCY` chosen published
>    vacancies that run on the date. No vacancy may be covered by two active festivals on one date. It can be changed
>    or deleted until the day before its date; from its date it is locked. Every add, change and delete keeps who and
>    when, and a history row with the lines its email sent. (§6.16)
> 2. **The multiplier is the only source of Festival Pay** (AY-3): the save is refused when the multiplier is outside
>    the Festival Pay limits of any vacancy it covers (from that vacancy's pay terms on the date), naming them, e.g.
>    `2.5× is outside the Festival Pay limits of VAC0000012 (1× to 2×)`. Nothing is clamped. A covered vacancy whose
>    pay terms have Festival Pay switched off only adds a warning.
> 3. **`FESTIVAL_WORK` credits are produced** (AY-3, AY-9): a worked festival gets its day credit plus a
>    `FESTIVAL_WORK` credit of (multiplier − 1) × the day's pay (by the share of the shift worked; Hourly by hours,
>    Piece Rate by approved units). Overtime on a festival is paid as on any day. The credit's saved calculation keeps
>    the festival's multiplier, so a correction works it out at what it was paid at (the AS-37 refusal is lifted).
>    (§5)
> 4. **A festival is a day off** (AY-5, AY-7): a Salary worker is paid it as a `SALARY_DAY` whether or not they come
>    (like a week-off; a part day still pays the whole day, plus Festival Pay for the share worked); no absence is
>    recorded, it never counts toward auto-exit, it is never cut in Fixed Month days mode and no Earned Leave is drawn.
>    A Daily, Hourly or Piece Rate worker who skips it is paid nothing and is not absent. Day 1 on a festival moves the
>    day-1 check to the next working day. (`docs/attendance-api.md`)
> 5. **A festival on a week-off** (AY-8, AY-20, AY-21): worked, only the higher of the two extras is credited (a tie
>    goes to Festival Pay). With Manual week-off approval, the week-off approval is asked only when the week-off extra
>    pays more (on a whole shift); otherwise only Festival Pay is credited, whatever share is worked, and nothing is
>    asked (AY-26). Rejected, the day still gets Festival Pay. A day checked in before its date began whose festival
>    is then deleted or lowered gets its week-off approval asked then (AY-27).
> 6. **Earned Leave** (AY-6, AY-23, AY-26): Earned Leave a Salary worker drew for a date that becomes a festival is
>    given back, and leave approved on a festival draws none; when the day stops being a festival, only that leave
>    draws it again (unpaid when none is left). Leave left unpaid for want of balance is never touched. Checked in the
>    background after each save.
> 7. **A new anomaly type `FESTIVAL_OUTSIDE_LIMITS`** (AY-19): a day credited without Festival Pay because the
>    multiplier was outside the vacancy's limits on the day (a vacancy published after the festival was saved, or
>    terms changed since). Raised once on the day's credit. (§6.3)
> 8. **Change notices** (AY-11, AY-14): the company owner is emailed on every add, change and delete (no reminder);
>    the change-notices list shows them with `sourceKind` `FESTIVAL`. The subject reads `Anytime Work: Festival
>    added: Diwali on 8 Nov 2027`. (§6.15)
> 9. **The vacancy form stops taking Festival Pay** (AY-24): the pay options mark it not editable, with a `note`; a
>    `payValues` entry for it is refused; the lock break refuses it with new wording; `V97` deletes the Festival Pay
>    values saved on vacancies. (`docs/vacancy-api.md`, §6.12)
> 10. **Stored contracts:** the enum names of `FestivalScope` (`ALL`, `SITE`, `VACANCY`), `FestivalStatus` (`ACTIVE`,
>     `DELETED`), `FestivalChangeAction` (`ADDED`, `CHANGED`, `DELETED`), the anomaly type `FESTIVAL_OUTSIDE_LIMITS`,
>     the change-notice source kind `FESTIVAL`, the `festival` block of a credit's saved calculation and the event
>     listener id `attendance.festival-calendar-changed` are saved in the database: never rename them.
> 11. **Roll forward only:** an image from before `V97` still starts, but it can't read `FESTIVAL` change notices or
>     deliver festival calendar events, and its vacancy form takes Festival Pay again; fix forward instead of rolling
>     back.
>
> ## Changes in the deduction fix (29 Dec 2026) — breaking
>
> Worker deductions (plan `docs/payroll-redesign-plan.md` §18 AX; migration `V96`). **Built and tested 29 Dec 2026, on
> Azure dev since 29 Dec 2026, revision 0000093.** Two endpoints are new: `POST /api/v1/admin/deductions/preview` and
> `POST /api/v1/admin/deductions/{id}/stop` (§6.2). No endpoint was removed. **The current create and bulk calls
> break**; the screen changes are in `docs/frontend-api-changes.md` §1.14 and `docs/payroll-ui-guide.md` §7.
>
> 1. **One vacancy assignment.** Create and bulk send `vacancyApplicationId` (the worker's row on the vacancy;
>    required) instead of `companyId` and `workerId`, which are gone from the requests. Without it: 400
>    `VALIDATION_ERROR`; an assignment that has ended: 422. Payroll takes the deduction only from that assignment's pay.
> 2. **Dates.** `deductFrom`: the pay day it is cut from, today or later and inside the vacancy's dates; left out, it
>    is today (or the vacancy's first day when that is later). `deductUntil` (recurring only, optional): the last day
>    charged.
> 3. **Preview.** `POST /deductions/preview` takes the create body, saves nothing, and returns what will happen, as
>    sentences ready to show (`notes`); a problem gives the same error, with the same field errors, that Save would.
> 4. **Stop.** `POST /deductions/{id}/stop` with a `reason`; what was already taken stays taken.
> 5. **Response.** `appliedAt` is renamed **`fullyRecoveredAt`**. New fields: `vacancyId`, `vacancyCode`,
>    `deductFrom`, `deductUntil`, `status` (`DeductionStatus`, §6.2 and §7), `totalDeducted`, `amountRemaining`, `stoppedAt`,
>    `stoppedByAdminId`, `stopReason`.
> 6. **Carry forward.** A one-time deduction the 50% / minimum-wage walls cut short is taken on the next worked days
>    until it is paid off. If the worker leaves first, it shows `NOT_RECOVERED`; the exit is never blocked.
> 7. **Existing rows** were linked to their assignment by `V96`; a row it couldn't link, and an old one-time row that
>    was "used up" although the walls cut it, are `STOPPED` with a `stopReason` saying why (§6.2).
>
> ## Changes in step 2e (27 Dec 2026)
>
> Pay terms changes of running vacancies: the move tool and the lock break (plan `docs/payroll-redesign-plan.md` D11
> and §18 AW; migration `V89`). **On Azure dev since 27 Dec 2026, revision 0000089.** Six endpoints are new, all
> Super Admin only, so the admin API grows from 276 to 282 operations: the move and its preview,
> `POST /api/v1/admin/payroll/vacancies/pay-terms/move` and `POST /api/v1/admin/payroll/vacancies/pay-terms/move/preview`;
> the lock break and its preview, `POST /api/v1/admin/payroll/vacancies/{vacancyId}/pay-terms/break-lock` and
> `POST /api/v1/admin/payroll/vacancies/{vacancyId}/pay-terms/break-lock/preview`; and a saved change and its cancel,
> `GET /api/v1/admin/payroll/vacancies/pay-terms/changes/{changeId}` and
> `POST /api/v1/admin/payroll/vacancies/pay-terms/changes/{changeId}/cancel`. No endpoint was removed or renamed, no
> request body changed and no permission code is new. One response gains fields (item 6), the change notices gain a
> source kind (item 7) and the Pay Structure activation message gains a sentence (item 8). The setup mockup v3.5
> shows the screens (Vacancy pay terms, badge "New in step 2e"). **Since 27 Dec 2026 the emails on Azure dev are
> real** (ZeptoMail): saving or cancelling a change there emails the owners of the test companies whose vacancies it
> changes, like step 2d's notices (unless the change-notice switch is off, §6.15 item 8).
>
> 1. **Move to a newer version** (D11, AW-1): one running vacancy (`scope: VACANCY`), or every running vacancy of a
>    type (`scope: TYPE`), moves to a newer `ACTIVE` version of its type's Pay Structure from a date. The company's
>    real choices stay where the new version still lets the company set them, in the same unit and inside the new
>    limits; otherwise the new version's defaults apply. Each value that changes is listed with its reason
>    (`NEW_DEFAULT`, `OUT_OF_LIMITS`, `UNIT_CHANGED`, `NOW_FIXED`, `FIXED_VALUE_CHANGED`, `NEW_COMPONENT`, `DROPPED`).
>    A type move skips each vacancy that can't move, with its reason. (§6.12.2)
> 2. **Lock break** (D11): 1 to 20 company values of one running vacancy are set from a date, inside the company
>    limits of its own version (only the values marked `breakable`; Festival Pay can't be set until the festival
>    calendar comes). (§6.12.3)
> 3. **From tomorrow, as a new period.** A change starts tomorrow (India date) or later, any day of the month, and
>    after the vacancy's latest pay terms period. Saving adds a new period from that date to each changed vacancy;
>    the days before it keep the old terms, so no credit already made changes. Only payroll's terms change: the
>    vacancy's own fields and its `payValues` stay as they are. (§6.12.1)
> 4. **Preview, checks and money** (AW-2): each tool has a preview that saves nothing and never blocks the save (the
>    save runs every check again). The new terms are quoted on the date: the quote's blocks refuse a vacancy; a
>    minimum-wage failure refuses it only when the change causes it (when its current terms fail on that day too, it
>    is a warning); the gross pay cap works as at publish; a change that may lower pay only adds a warning. The
>    preview has step 2d's `impact` block and a `money` block (the change per day of the bills and of the wages).
>    (§6.12.4, §6.12.5)
> 5. **One save at a time:** every save and cancel takes one lock; a vacancy whose pay terms changed between the plan
>    and the save answers `409 CONFLICT` "… Preview again." (a type move skips it instead). (§6.12.1)
> 6. **`GET /api/v1/admin/payroll/vacancies/{vacancyId}/pay-terms` gains fields:** each period `effectiveTo`, `status`
>    (`ENDED`, `IN_FORCE` or `SCHEDULED` on today's India date) and `changeId` (the change that added a `MOVE` or
>    `LOCK_BREAK` period); each value `companyMin`, `companyMax`, `startsAfterMin`, `startsAfterMax` and `breakable`.
>    Nothing was removed, and its permission stays `vacancy.view`. (§6.12)
> 7. **Notices** (AW-3): company owners get step 2d's emails (`CHANGE` on save, `REMINDER` a few days before the
>    date, `WITHDRAWN` on cancel); the change-notices list shows them with `sourceKind` `VACANCY_PAY_CHANGE`. A move's
>    title is "Pay terms change: {Type} Pay Structure version {n}", a lock break's "Pay terms change: {vacancy code}".
>    The reason is never emailed. Workers are only recorded (table `vacancy_pay_change_worker`), not messaged: there is
>    no worker channel yet. (§6.15)
> 8. **The activation message** of a Pay Structure version now reads `{Type} v{N} activated from {dd-MMM-yyyy}.
>    Running vacancies keep their version. Use Move to a newer version on a vacancy's pay terms to move them.`
>    (§6.10 #14)
> 9. **Cancel before the date** (AW-4): its periods are deleted and the change stays, `CANCELLED`, with who, when and
>    why. A change whose date has come can't be cancelled, and a later change of one of its vacancies must be
>    cancelled first. (§6.12.6)
> 10. **Stored contracts:** the `details` JSON of `vacancy_pay_change` (`changed[]` and `skipped[]`, with their
>     `valueChanges`), the enum names of `PayValueChangeReason`, `PayChangeSkipReason`, the kinds `MOVE` and
>     `LOCK_BREAK`, the scopes `VACANCY` and `TYPE` and the statuses `SAVED` and `CANCELLED`, and the source kind
>     `VACANCY_PAY_CHANGE` (in `payroll_change_notice.source_kind` and in the change-notice events saved in
>     `event_publication`). Renaming any of them later needs a migration of the stored rows. Nothing for the frontend
>     to do.
> 11. **Permissions unchanged:** no new code. The six endpoints are Super Admin only (`403 ACCESS_DENIED` for anyone
>     else). (§8)
> 12. **`V89` changes no existing data:** it adds two tables (`vacancy_pay_change`, `vacancy_pay_change_worker`), the
>     column `vacancy_pay_structure.vacancy_pay_change_id` (empty for every existing period, which is a `PUBLISH`
>     one) with a CHECK, and lets `payroll_change_notice.source_kind` hold `VACANCY_PAY_CHANGE`. The running revision
>     keeps working while the new one starts. Rolling back to an image from before `V89` leaves the data safe, and
>     that image reads a `MOVE` or `LOCK_BREAK` period by its date like any other, but it can't read a notice, or
>     deliver a change-notice event, about a step 2e change: roll forward instead (see `HANDOVER.md`, "Deploying V89
>     and rolling back past it"). `V90` (a review follow-up) adds two indexes and changes no data:
>     `payroll_credit (vacancy_pay_structure_id)` and `vacancy_pay_change_worker (vacancy_id)`. The next free
>     migration is `V91`.

> ## Changes in step 2d (26 Dec 2026)
>
> Impact previews and notices to companies, with the minimum wage date rules first (plan
> `docs/payroll-redesign-plan.md` §18 AV; migrations `V87` and `V88`).
> **Built and tested 26 Dec 2026 (V87, V88), on Azure dev since 27 Dec 2026, revision 0000087.** Three endpoints are new, so the admin API grows
> from 273 to 276 operations: the minimum wage preview, `POST /api/v1/admin/masterdata/minimum-wage-rates/preview`,
> and the change-notices list and detail, `GET /api/v1/admin/payroll/change-notices` and
> `GET /api/v1/admin/payroll/change-notices/{id}`. No endpoint was removed or renamed and no permission code is new.
> No payroll request body changed and the payroll responses only gain one field, `impact`; **the minimum wage
> endpoints change in ways the frontend must follow** (item 8). The change-notices screen has no mockup yet. **Since
> 27 Dec 2026 the emails on Azure dev are real** (ZeptoMail): every statutory save or cancel, every save or
> cancel of a setting that tells companies, and every minimum wage save or switch-off emails the owners of the test
> companies whose running vacancies the change touches (unless the change-notice switch is off, item 5).
>
> 1. **`impact` on three previews** (AV-4, AV-8, AV-17): the statutory preview (§6.9), the Payroll Settings preview
>    (§6.6) and the new minimum wage preview answer one block of the same shape, saying who and what the change
>    touches. Nothing is saved. A block that doesn't apply is left out of the JSON; the lists are always there, maybe
>    empty. For the ESIC rate change of §6.9's example:
>
>    ```jsonc
>    "impact": {
>      "countedOn": "2027-04-01",          // the change's start date
>      "scope": "Running vacancies whose Pay Structure and designation have ESIC switched on",
>      "vacancies": 12,                    // running vacancies the change reaches
>      "workers": 85,                      // their different workers assigned today
>      "companies": 4,                     // their different companies
>      "companiesNotified": true,          // saving the change emails each of those companies' owner
>      "topCompanies": [                   // up to 10, most workers first, then by name
>        { "companyId": "1d2e3f4a-5b6c-4d7e-8f90-a1b2c3d4e5f6", "companyName": "Acme Packaging Pvt Ltd", "vacancies": 3, "workers": 40 }
>        // … the other three companies
>      ],
>      "statutoryMoney": {                 // statutory previews only
>        "basedOn": "2026-11", "from": "2026-11-01", "to": "2026-11-30", "credits": 1840,
>        "workerDeductionChange": 1150.00, "companyCostChange": 0.00, "notEstimated": []
>      },
>      // "minimumWageMoney": { … }       // minimum wage previews only
>      // "alreadyCredited": { … }        // late government notices only
>      "notes": [
>        "Counts are the vacancies published and running on or after 01-Apr-2027 and the workers assigned to them today.",
>        "The money is a monthly estimate from the category's statutory lines on every credit of 01-Nov-2026 to 30-Nov-2026: each row's lines are scaled from the rate they were worked out at to the row's rate before this change and to its new rate; the side paying the row before the change gives up the first amount and the side paying it after takes on the second."
>      ]
>    }
>    ```
>
>    A minimum wage preview has `minimumWageMoney` in place of `statutoryMoney`, and a late government notice adds
>    `alreadyCredited`:
>
>    ```json
>    "minimumWageMoney": { "vacanciesBelow": 2, "workersBelow": 18, "companyBillChangePerDay": 1450.00, "workerWagesChangePerDay": 1260.00, "vacanciesQuoted": 12, "vacanciesNotQuoted": 0, "notes": ["Per day: each quoted vacancy's cost quote on 01-Apr-2027 with the new minimum wage minus the quote with the old one, times the workers assigned to it today (a Salary quote is for a month, so it is divided by the quote's days in the month). The company bill includes GST."] },
>    "alreadyCredited": { "from": "2026-12-01", "to": "2026-12-26", "credits": 310, "workers": 25, "companies": 3, "text": "310 credits already made for 25 workers of 3 companies, from 01-Dec-2026 to 26-Dec-2026, were worked out with the old minimum wage. Nothing is posted automatically: staff settle them by hand." }
>    ```
>
>    Every field is explained in §6.9 ("`impact`: who and what the change touches"). (§6.6, §6.9)
> 2. **What is counted** (AV-8 to AV-10): the PUBLISHED vacancies whose end date is on or after the change's start
>    date and that the change applies to, with the workers assigned to them today (accepted, not ended). A statutory
>    change: the vacancies whose locked Pay Structure version on that date has the category switched on and whose
>    designation has it switched on then. A Payroll Setting: by its reach (every running vacancy, the Salary ones, the
>    other types, the Piece Rate ones, or those whose shift touches the night shift window); eight settings reach no
>    running vacancy, so nothing is counted and `companiesNotified` is `false` (§6.6 lists them). A minimum wage: the
>    vacancies whose designation is in the skill category and whose company address is in the state, both as they
>    are today. The counts are a forecast, not a promise: a vacancy published or a worker assigned later isn't in
>    them. (§6.6, §6.9)
> 3. **Money where it is cheap to work out** (AV-4, AV-11, AV-12): `statutoryMoney` is the change for a month like
>    last month, from the category's statutory lines on the last full month's credits: each row's lines are
>    re-priced from the rate they were worked out at to the row's rate before the change and to its new rate, and the
>    side paying the row before gives up the first amount while the side paying it after takes on the second (a late
>    notice's `ARREARS` lines are left out); what it can't work out is listed in `notEstimated`.
>    `minimumWageMoney` quotes each affected vacancy twice with the pay engine (its locked terms, with the old and the
>    new minimum wage, on the later of the start date and today; at most 200 vacancies, by vacancy code; a vacancy
>    that ended before that date isn't quoted): how many fall below the new minimum, and the change per day of the
>    companies' bills (with GST) and of the workers' wages, times the workers assigned today. A Payroll Setting has
>    no money block: its `text` keeps the worked examples.
>    Amounts are rupees at 2 decimals (HALF_UP): show them as they come. (§6.9)
> 4. **`alreadyCredited`, late government notices only** (AV-3, AV-18): the credits already made under the old values
>    from the notice's date to today, or to the day before the next version or rate when that starts sooner.
>    Originals only (no correction, no month-end adjustment), `FORFEITED` ones left out. A statutory notice's credits
>    are settled by its arrears (§6.14); a minimum wage notice's by hand, because nothing is posted automatically.
>    (§6.9)
> 5. **The affected companies are emailed** (AV-1, AV-2, AV-7, AV-13 to AV-15): right after a change commits, the owner
>    of each company with a running vacancy the change touches gets one email through the email outbox (template
>    `PAYROLL_CHANGE_NOTICE`), and every notice is recorded per company. Three kinds: `CHANGE` when the change is
>    saved (a late government notice too, after the fact, with its own wording), `REMINDER` a few days before it
>    starts (item 6) and `WITHDRAWN` when a change the companies were told about is cancelled before its date (to the
>    companies told, at the email they were told at). What sends one: every statutory save, future or late, and every
>    statutory cancel (§6.9); scheduling or cancelling a change of a Payroll Setting that reaches running vacancies
>    (§6.6); saving a minimum wage, future or late, and switching off one that hasn't started. What sends none:
>    creating a statutory category (it starts OFF everywhere), a designation switch (§6.11), the eight settings that
>    reach no running vacancy, and a minimum wage replaced by a late notice (the late notice's own notice tells the
>    companies). Who is told: the ACTIVE `OWNER` login of an ACTIVE company (the earliest created, if there are
>    several); `STAFF` logins never. A company that isn't ACTIVE or has no such login is skipped and counted in the
>    notice's summary. Each company gets one email per notice, however often a run is retried. A failed run never
>    undoes the change and is run again: a saved or cancelled change's notice by the event outbox (up to 8 tries,
>    about 16 hours, then `event_publication_dead_letter`), a reminder by the next day's job while the change is
>    still ahead (a reminder still unfinished when its change starts, or is withdrawn, is closed). Each email is sent
>    by the email outbox like every other email. The email gives the reason a statutory or minimum wage change was
>    saved with (usually the government notification); a Payroll Settings change's reason is internal, kept for the
>    audit trail, and never emailed (the three `reason` fields' Swagger texts say so). The save and cancel responses
>    don't change, and no endpoint sends, repeats or stops a notice. **A switch turns it all off:**
>    `ATW_CHANGE_NOTICES_ENABLED` (`atw.payroll.change-notices.enabled`, default `true`, so Azure needs no new
>    setting); with `false` no change notice is recorded or emailed and no reminder runs, and a change saved while it
>    is off is never told later. (§6.15)
> 6. **The reminder job** (AV-6): every day at 09:00 India time (job `payroll.change-notice-reminders`, one app copy
>    at a time), a change that starts in the next 3 days gets its `REMINDER`, once, sent to the companies it touches
>    that day (worked out again). None for a late government notice, a change saved inside those 3 days (it was just
>    told), or a change cancelled before its date; a missed day is caught up while the change is still ahead. Two
>    keys, both configuration (environment variables), not Payroll Settings: `ATW_CHANGE_NOTICE_REMINDER_DAYS`
>    (`atw.payroll.change-notices.reminder-days-before`, default `3`, at least 1) and
>    `JOB_CHANGE_NOTICE_REMINDERS_CRON` (`atw.jobs.change-notice-reminders-cron`, default `0 0 9 * * *`, India time).
>    The job runs only while both `JOBS_ENABLED` and the change-notice switch (item 5) are on: `JOBS_ENABLED=false`
>    stops its timer, as for the other jobs. Each run first closes the reminders a failed run left unfinished whose
>    change has started. (§6.15)
> 7. **New: the change-notices list** (AV-19): `GET /api/v1/admin/payroll/change-notices` (filters `sourceKind` and
>    `noticeKind`; paged, newest first; permission `payroll.setup_view`; it shows no email) and
>    `GET /api/v1/admin/payroll/change-notices/{id}` (with `recipients`: each company told, the email it went to, the
>    company's vacancy count and when the email was queued). Because it shows the owners' emails, the detail needs
>    `payroll.setup_view` **and** `company.view` (403 when either is missing). (§6.15)
> 8. **The minimum wage date rules change (breaking for the frontend)** (AS-34, AV-5, AV-16; the masterdata
>    endpoints under `/api/v1/admin/masterdata/minimum-wage-rates`, listed in `FRONTEND_HANDOVER.md` §10.3,
>    "Masterdata"):
>    - A new rate starts tomorrow or later (India date). Creating one dated today or earlier answers `422` "A minimum
>      wage starts from tomorrow ({tomorrow, d MMM yyyy}) or later. A date that has already started is saved only as
>      a late government notice (Super Admin, with a reason)."
>    - A date that has already started is saved with `lateNotice: true`: Super Admin only (anyone else gets
>      `403 ACCESS_DENIED`), for today or earlier (`422` "A late government notice starts today or earlier. For a
>      future date, leave the late-notice option off."), with a `reason` (`422` "A late government notice needs a
>      reason, for example the government notification's number and date."). A late notice for a date that already
>      has an `ACTIVE` rate replaces it: that rate is switched off and the new one names it in `replacesRateId`.
>    - Without the option, a date that already has an `ACTIVE` rate answers `409` "An active rate for this state and
>      skill category already starts on {d MMM yyyy}. Switch it off first (only a rate that hasn't started can be
>      switched off), then create the new one." (a new text). A rate equal to the one in force on that date (for a
>      replacement, the replaced rate's) answers `422` "₹{rate} a day is already the minimum wage in force on
>      {d MMM yyyy}."
>    - `POST /{id}/status`: switching a rate back on answers `422` "A minimum wage that was switched off stays off.
>      Create it again with a future date, or a Super Admin saves a late government notice."; switching off a rate
>      that has started answers `422` "A minimum wage that has already started can't be switched off: it is history
>      for the days it covered. To correct it, a Super Admin saves a late government notice for the same date.";
>      asking for the status a rate already has changes nothing. `POST /bulk-status` changes the others and lists
>      each refused id in `failures` with that text (or "Not found").
>    - The create body gains `lateNotice` and `reason` (both optional; `reason` at most 500 characters); every rate
>      response gains `lateNotice`, `reason` and `replacesRateId` (the last two left out when empty). The new
>      `POST /preview` (`minimum_wage.create`) takes the create body, runs the same checks with the same errors,
>      saves nothing and answers `{stateId, stateName, skillCategoryId, skillCategoryName, effectiveFrom, lateNotice,
>      rateBefore, rateAfter, replacesRateId, changes, warnings, impact}`.
>    - Credits already made keep the minimum wage they were worked out with: nothing is posted automatically for a
>      late notice, so staff settle them by hand (item 4). (§7)
> 9. **Stored contracts** (AV-20): the events `PayrollChangeSavedEvent` and `PayrollChangeWithdrawnEvent` (package
>    `payroll.changenotice.application`) and `MinimumWageRateChangedEvent` (package `masterdata.application.lookup`,
>    kind `SAVED` or `WITHDRAWN`), and the listener ids `payroll.change-notice.saved`, `payroll.change-notice.withdrawn`
>    and `payroll.change-notice.minimum-wage`, are saved in `event_publication` (the outbox), and so are the
>    `ChangeSourceKind` names, which `payroll_change_notice.source_kind` stores too. Renaming or moving any of them
>    later needs a migration of the stored rows. Nothing for the frontend to do.
> 10. **Permissions unchanged:** no new code. The change-notices list uses `payroll.setup_view`, and a notice's detail
>     `payroll.setup_view` and `company.view` (it shows the owners' emails); the statutory and Payroll Settings
>     previews stay Super Admin only; the minimum wage preview uses `minimum_wage.create`, plus Super Admin for a late
>     notice. (§8)
> 11. **`V87` and `V88` change no existing data**: `V87` adds three columns to `minimum_wage_rate` (`late_notice`,
>     default false; `reason`; `replaces_rate_id`) and three CHECKs, which every existing row passes; `V88` adds two
>     tables (`payroll_change_notice`, `payroll_change_notice_recipient`) and the `PAYROLL_CHANGE_NOTICE` email
>     template. The running revision keeps working while the new one starts. Rolling back to an image from before
>     `V88` leaves the data safe, but that image can't send the change-notice events still in the outbox (roll
>     forward to send them); an image from before `V87` reads a late notice as an ordinary rate from its date (see
>     `HANDOVER.md` for deploying and rolling back).

> ## Changes in step 2b (26 Dec 2026)
>
> The Fixed-mode month-end adjustment (plan `docs/payroll-redesign-plan.md` §18 AU; migration `V86`). **Built and
> tested 26 Dec 2026 (V86), on Azure dev since 26 Dec 2026, revision 0000085.** With Month days set to Fixed (Payroll Setting `MONTH_DAYS`,
> §6.6) an unpaid absence must cost salary ÷ N, but every Salary day credit is worth salary ÷ days in month, so a
> missing Salary day cuts less. Once a month's employed days have ended, payroll now posts the difference as one
> `MONTH_END_ADJUSTMENT` credit per Salary assignment and work month, either sign. Calendar mode (the default, and
> the production setting until the CA answers) works out to 0, so it posts nothing. No endpoint is new, removed or
> renamed (the admin API still has 273 operations), no request body changed and no permission is new; the responses
> only gain fields and values. Rounding doesn't change: all of the month-end rounding of plan §18 P moved to step 2c
> (owner, 26 Dec 2026, plan §18 AU-16), so every month figure keeps today's rule (§3).
>
> 1. **A new credit type, `MONTH_END_ADJUSTMENT`** (§5): month total = salary × employed days ÷ days in month −
>    unpaid absences × salary ÷ N, never below 0, and the adjustment is that total minus what the month's Salary day
>    credits pay: unpaid absences × salary × (1 ÷ days in month − 1 ÷ N). It never takes back more than those credits
>    paid to the wallet. Plan Example 4 (₹20,000, a 31-day month, two unpaid absences, Fixed 26) gives
>    `-248.138958`. It has one earning line (`lineKind` `MONTH_END_ADJUSTMENT`: no component, Pay Rate Breakup, to
>    the wallet) and, for now, no PF, ESIC, Bonus, EL, deduction or minimum-wage top-up, so its net is its gross
>    (until the CA confirms how statutory treats it, Open Questions item 20). It is dated on the month's last employed
>    day with no `attendanceId`: a month line, never a day. It is never corrected or edited: when a later change moves
>    the month's figure (an approved attendance correction, an Earned Leave draw for a past day, a day of the month
>    credited late), payroll posts a new row for the difference. (§5)
> 2. **Its money state** (§4): it is paid in its work month while that isn't released, else in the first later month
>    that isn't. It is `HELD` while one of the month's Salary day credits is held for an unpaid trial (and is released
>    or forfeited with them), else `PENDING`, or `RELEASED` (`EXIT`) when the worker's exit covers its date. A
>    `RELEASED` one below zero is "to recover" only when some of its month's Salary day pay was released before it
>    was; one released together with the month's Salary days was netted in that release. (§4)
> 3. **The credits list** (§6.1): `creditTypes` accepts `MONTH_END_ADJUSTMENT`. An adjustment row has no
>    `attendanceId`, `0` statutory, fund, deduction and top-up amounts, and `netAmount` = `grossAmount`. (§6.1)
> 4. **The credit detail** (§6.1): a new block, `monthEndAdjustment`, shows the month's facts and every step of the
>    arithmetic (`workMonth`, `trigger`, `salary`, `daysInMonth`, `fixedDays`, `absenceDivisor`, `employedDays`,
>    `unpaidAbsenceDates`, `paidLeaveDates`, `waitingDates`, `paidSalary`, `formulaAdjustment`, `floorApplied`,
>    `target`, `postedBefore`, `difference`); it is left out on every other credit. An earning line's `lineKind` can
>    be `MONTH_END_ADJUSTMENT`, and `toRecover` follows item 2. (§6.1)
> 5. **The pay slip** (§6.5): every `earnings` entry gains `lineKind` (`COMPONENT` or `MONTH_END_ADJUSTMENT`) and
>    `workMonth` (on adjustment entries only). After the component entries come the adjustments paid this month, one
>    entry per month adjusted, named after that month (e.g. "Month-end adjustment (Oct 2026)"), with no
>    `payComponentId` or `kind`. Every total and `lineItems` include them; `toRecover` counts them under item 2's
>    rule. (§6.5)
> 6. **The salary sheet** (§6.5): one "Month-end adjustment" earnings entry per worker, after the component entries,
>    adds up every adjustment paid this month; it never adds a day to `creditDaysCount`. (§6.5)
> 7. **The earning calendar** (§6.5): an adjustment is a row of its own (`jobType` `MONTH_END_ADJUSTMENT`), after
>    everything else on its date, several by their number. (§6.5)
> 8. **ECR/ESIC file:** no change. An adjustment carries no statutory line, so it is never in the file. (§6.5)
> 9. **Anomalies:** no new type. An adjustment never raises `NEGATIVE_NET`; the worker's month net is checked after
>    it is posted (`MONTH_NET_NEGATIVE`). (§6.3)
> 10. **Payroll Settings** (§6.6): when Month days changes to Fixed, the impact preview now ends with "Fixed adds a
>     month-end adjustment line to each Salary worker's month. Until the CA confirms how statutory treats it, the
>     line carries no PF, ESIC, Bonus or EL, so keep Calendar in production." (§6.6)
> 11. **The safety check** (§5): payroll refuses to post, and saves nothing, when a date attendance counts as an
>     unpaid absence still has a paying Salary day: "The month-end adjustment for {MMMM yyyy} can't be worked out:
>     attendance says {d MMM yyyy, …} {was an unpaid absence|were unpaid absences}, but payroll still pays a Salary
>     day for {it|them}. Correct the day first." The check runs in the background, so this is never an error response
>     of these endpoints: it shows as the payroll walk's failure for that assignment ("retry now"'s `problems[]`,
>     `docs/attendance-api.md` §4.6), or as a background check that fails and is resent by the outbox. It never runs
>     in Calendar mode while nothing is posted for the month. (§5)
> 12. **Permissions unchanged:** no new code; the credits keep `payroll.view_credits` and the reports
>     `payroll.view_reports`. (§8)
> 13. **`V86` changes no data**: it adds the credit type, CHECKs, a nullable column (`adjustment_seq`, an adjustment's
>     number within its assignment and work month) and unique indexes, and relaxes the two CHECKs that keep a
>     credit's gross at 0 or more and its fund total between 0 and the gross (they now skip an adjustment, as they
>     skip a correction). The running revision keeps working while the new one starts. Rolling back to an image
>     from before `V86` is safe only until the first adjustment is posted (`HANDOVER.md`, "Deploying V86 and rolling
>     back past it").

> ## Changes in step 2a-3 (26 Dec 2026)
>
> Arrears for a late government notice (plan `docs/payroll-redesign-plan.md` §18 AT-1 to AT-31 and AS-22; migration
> `V85`). **On Azure dev since 26 Dec 2026 (V85).** A late notice is a statutory change saved with
> `lateNotice: true` for a date that has already started (§6.9). One endpoint is new, the late-notices list, so the
> admin API has 273 operations (it had 272). No endpoint was removed or renamed and no request body changed; the
> responses only gain fields and values. The late-notices screen has no mockup yet.
>
> 1. **Arrears credits are produced** (AT-1 to AT-6): when a late notice only changes rates, every credit already
>    made for its dates (from its date to the day before the category's next version) that was priced under an
>    older rate gets **one arrears correction**: a `CORRECTION` credit pointing at it (`correctsCreditId`), with one
>    statutory line per changed row: `lineKind` `ARREARS`, `baseAmount` 0 and `amount` = the credit's saved base
>    for that row (with its corrections) × (new rate − old rate) ÷ 100, of either sign. No earning lines and no
>    deductions, so its gross is 0 and its net is minus its worker statutory change. It is paid in the first month
>    that isn't released, with any correction's money state: `HELD` with a held credit (and it moves with the
>    trial), Daily, Hourly and Piece Rate `RELEASED` at once, Salary `PENDING` (or `RELEASED` after the exit); a
>    `RELEASED` one below zero is "to recover". A `FORFEITED` credit gets none. Payroll posts them right after the
>    save and checks again every night (the nightly job's new last step, "Arrears"); a re-run posts nothing new.
>    (§5, §6.1, §6.14)
> 2. **The credit detail** (AT-6, AT-28): the `correction` object gains `source` (`ATTENDANCE` or `LATE_NOTICE`)
>    and `statutoryCategoryVersionId` (the notice; `LATE_NOTICE` only). A `LATE_NOTICE` correction has no
>    approval, maker or checker: `attendanceApprovalId`, `requestedByAdminId`, `requestedBy`, `approvedByAdminId`
>    and `approvedBy` are left out, and `selfApproved` is false. A statutory line's `lineKind` can be `ARREARS`.
>    (§6.1)
> 3. **The corrections list** (AT-28): a new optional filter, `source` (`ATTENDANCE` or `LATE_NOTICE`; left out,
>    both; a bad value is a `400`), and each row gains `source` and `statutoryCategoryVersionId`. A `LATE_NOTICE`
>    row leaves the maker and checker out. (§6.13)
> 4. **New: the late-notices list** (AT-10, AT-27): `GET /api/v1/admin/payroll/late-notices`, every late notice
>    with what payroll did about it (`status`: `NOT_STARTED`, `PENDING`, `DONE` or `NOT_AUTOMATIC`), the rate
>    changes, what was posted and the last run; permission `payroll.view_credits`. (§6.14)
> 5. **Anomalies: one new type** (AT-2, AT-24): `ARREARS_NOT_AUTOMATIC`, a credit whose arrears payroll couldn't
>    work out by itself (a statutory line capped at a ceiling, moved at an age or cut by an earlier correction, a
>    notice that changes more than rates for that credit, or a saved calculation that can't be read; the credit then
>    gets no arrears on any row). The response gains `statutoryCategoryVersionId` (the
>    notice; only on that type). Staff settle that credit's arrears by hand, then resolve it; a notice raises it
>    at most once per credit. (§6.3)
> 6. **Statutory: the late-notice warning says what payroll does** (AT-9): three new texts on the preview and the
>    save, for a rate change, a change of names or report fields only, and a change of more than rates. (§6.9)
> 7. **Pay slip, ECR/ESIC and the other reports** (AT-3, AT-14, AT-28): no new field. An arrears credit appears
>    wherever corrections do (the pay slip's `corrections` block shows the header's change summary as
>    `changeSummary`); its amounts count in the month it is paid in, and its base of 0 leaves the wages
>    unchanged. (§6.5)
> 8. **Attendance corrections** (AT-7): a correction of a day whose statutory rules a late notice changed is no
>    longer refused; it replays under the law the day was last priced under (`docs/attendance-api.md` §4.8).
> 9. **Permissions unchanged:** no new code; `payroll.view_credits` also covers the late-notices list. (§8)
> 10. **`V85` changes no data** (AT-17): it adds columns, CHECKs, a unique key, a unique index and a table, and
>     widens `payroll_anomaly.anomaly_type` to 30 characters. The running revision keeps working while the new one
>     starts. Rolling back to an image from before `V85` is safe only while no arrears header, `ARREARS` line or
>     `ARREARS_NOT_AUTOMATIC` anomaly exists (`HANDOVER.md`, "Deploying V85 and rolling back past it").

> ## Changes in step 2a-2 (25 Dec 2026)
>
> Corrections of a day already credited (plan `docs/payroll-redesign-plan.md` §18 AS-1 to AS-66; migrations `V83`,
> step 2a-1's engine, and `V84`, both on Azure dev since 25 Dec 2026). **Ship the atw-admin changes soon:** until
> then the deployed atw-admin shows the new codes blank. One
> payroll endpoint is new, the corrections list. The other three new endpoints are attendance's correction request
> (`docs/attendance-api.md`): `POST /api/v1/admin/attendance/assignments/{assignmentId}/days/{date}/corrections/preview`
> and `POST .../corrections` (`attendance.manual_entry`), and the approver's fresh preview,
> `GET /api/v1/admin/attendance/approvals/{approvalId}/correction-preview` (`attendance.approve`). The admin API has
> 272 operations (it had 268). No endpoint was removed or renamed and no payroll request body changed. The payroll
> responses only gain fields and values (the `CORRECTION` credit type is now produced, four anomaly types are new);
> one count follows a new rule (item 7) and one resolve is refused (item 9).
>
> 1. **`CORRECTION` credits are produced** (AS-2, AS-3, AS-28): an approved correction posts the pay difference of
>    the corrected day as new `CORRECTION` credits, one per credit of the day whose pay changes, each pointing at it
>    (`correctsCreditId`). A saved credit never changes. A correction's amounts are **signed changes**, so its gross
>    and net can be negative; it has `ARREARS` earning lines, `CORRECTION` statutory lines and no deductions, and it
>    never raises `NEGATIVE_NET`. (§5, §6.1)
> 2. **The month it is paid in** (AS-6): the payroll month of the credit it corrects while that month isn't
>    released, else the company's first later month that isn't. So a correction is never written into a released
>    or fully closed month; a held one moves at its trial's release like any held credit (AS-27). (§4, §6.4)
> 3. **Its money state** (AS-7, AS-10, AS-27): the start rule, when it is written. The correction of a `HELD` credit
>    is `HELD` and moves with the trial's release; a Daily, Hourly or Piece Rate correction is `RELEASED`
>    (`AT_ONCE`) at once, a negative one too; a Salary correction is `RELEASED` (`EXIT`) when the worker's exit
>    already released the day, else `PENDING`. A `RELEASED` correction with a net below zero is **to recover**: pay
>    already released that is owed back. Since wallet v1 it lowers what the worker can withdraw
>    (`docs/wallet-api.md`). (§4)
> 4. **The credit detail shows the chain** (AS-65): a `CORRECTION` credit gains `payrollCorrectionId`, `correction`
>    (the approval record, with the maker's and the checker's names) and `original` (the credit it corrects); every
>    other credit gains `corrections` (those posted against it, oldest first); every credit gains `toRecover`. Each
>    statutory line gains `lineKind` (`CALCULATED` or `CORRECTION`). (§6.1)
> 5. **New: the corrections list** (AS-65): `GET /api/v1/admin/payroll/corrections?companyId=&month=`, one row per
>    correction and payroll month, newest first, permission `payroll.view_credits`. (§6.13)
> 6. **Pay slip and earning calendar** (AS-23, AS-65): the pay slip gains `corrections` (one entry per correction
>    credit of the month: the corrected day, what changed, the signed changes) and `toRecover`; every total already
>    includes the corrections. Each earning calendar row gains `correction` and `correctsCreditId`; a correction is
>    a row of its own on the day it corrects, after that day's own rows. (§6.5)
> 7. **Salary sheet: `creditDaysCount` follows a new rule** (AS-64): a date counts only when its `DAY` or
>    `SALARY_DAY` credit paid this month, with its corrections paid this month, nets above zero in gross. A day
>    corrected to Absent drops out, and a date paid only extra pay this month no longer counts. Interim, for the CA
>    to confirm. (§6.5)
> 8. **ECR/ESIC file:** a correction's statutory lines count in the month it is paid in: their signed base and
>    amount differences are added to that month's `wages` and `amount`. (§6.5)
> 9. **Anomalies: four new types and `periodMonth`** (AS-20, AS-21, AS-62, AS-63): `CORRECTION_LIMITED`,
>    `DEDUCTION_OVER_WALL`, `MONTH_NET_NEGATIVE` and `RELEASE_SHORTFALL`. A `MONTH_NET_NEGATIVE` is about one
>    worker's payroll month (`periodMonth`, new on the response, only on that type) and resolves by itself;
>    resolving it by hand answers `422`. (§6.3)
> 10. **Billing day never approves a correction request** (AS-17, AS-57): a person reviews its amounts, so the
>     nightly billing-day approvals leave it waiting. (§6.4; `docs/attendance-api.md`)
> 11. **Permissions unchanged:** no new code; `payroll.view_credits` also covers the corrections list. (§8)
> 12. **`V84` changes no data** (AS-66): it adds columns, CHECKs and indexes, lets an attendance request be a
>     `CORRECTION` and lets a `MONTH_NET_NEGATIVE` be resolved with no admin. The running revision keeps working
>     while the new one starts (its anomaly list doesn't know the new types until it stops). Rolling back to an
>     image from before `V84` is safe only while no correction request and no anomaly of the two new types exists:
>     that image can't read them (`HANDOVER.md`, "Deploying V84 and rolling back past it").

> ## Breaking changes in step 1i (24 Dec 2026)
>
> Salary money: Pending and Released (plan `docs/payroll-redesign-plan.md` §18 AJ-19 to AJ-22 and AR; migration
> `V82`, on Azure dev since 25 Dec 2026). **The atw-admin frontend must follow it:** the credit status values, the month-close
> responses and one response field name change. Two endpoints are new; none was removed or renamed, and no request
> body changed.
>
> 1. **A credit's `status` is its money state** (AR-1 to AR-3): `HELD` (an unpaid trial's pay, not payable yet),
>    `PENDING` (Salary pay waiting for its month's release or the worker's exit), `RELEASED` (officially credited;
>    the wallet reads these, since wallet v1) or `FORFEITED` (the unpaid trial failed). `OPEN`, `EARNINGS_CLOSED` and
>    `PENDING_WALLET_CREDIT` are gone, also from the `statuses` filter (an old value is refused with
>    `400 VALIDATION_ERROR`). Daily, Hourly and Piece Rate pay is `RELEASED` as soon as it is credited; every credit
>    of a Salary assignment (its `SALARY_DAY`, `OVERTIME` and `WEEK_OFF_WORK` credits) is `PENDING` until released.
>    **"Released" is not "paid out":** never show it as money paid. Since wallet v1 (`docs/wallet-api.md`) it is
>    what the worker can withdraw; money moves when a withdrawal is paid. (§4, §6.1)
> 2. **New credit fields, one removed** (AR-1, AR-2): `vacancyType` (`SALARY`, `DAILY`, `HOURLY`, `PIECE_RATE`),
>    `releaseKind` (`AT_ONCE`, `MONTH_RELEASE` or `EXIT`) and `releasedAt` on `PayrollCreditResponse` (the credit
>    list, the detail and the pay slip's `lineItems`); the last two are there only on a `RELEASED` credit.
>    `payrollMonthCloseId` is removed. (§6.1)
> 3. **"Release last month" is `close-earnings`, and it is safe to repeat** (AR-4): same path, same permission. It
>    closes the month's earnings and releases the company-month's `PENDING` credits. Pressing it again answers
>    `200` with `changed: false` (before: `500`). It works for any month that has ended, not only last month. (§6.4)
> 4. **New: release one month for all companies** (AR-5):
>    `POST /api/v1/admin/payroll/month-close/all-companies/{yearMonth}/close-earnings`, answering
>    `{yearMonth, companiesReleased, companiesAlreadyReleased, creditsReleased, failures[]}`. (§6.4)
> 5. **New: the month overview** (AR-13): `GET /api/v1/admin/payroll/month-close?yearMonth=&state=`, one row per
>    company with credits paid in that month, paged, most Pending first. (§6.4)
> 6. **The month view always answers `200`** (AR-13): with no close row it is an `OPEN` view without an `id`
>    (before: `404`). The month-close response gains `pendingNet`, `releasedNet`, `pendingCredits`,
>    `earningsClosedBy`, `fullyClosedBy` and `changed`; **`creditsAdvanced` is renamed `creditsReleased`**. (§6.4)
> 7. **Close fully needs a released month and its billing day** (AR-6, AR-21): it answers `422` before the month's
>    billing day, and `422` while the month isn't released (before: `500`); a repeat answers `200` with
>    `changed: false`. It moves no credit. Enable "Close fully" once the month is `EARNINGS_CLOSED` (shown as
>    "Released") and show the server's text when it refuses. (§6.4)
> 8. **New texts for a month that hasn't ended** (AR-15): "December 2026 hasn't ended yet, so it can't be released
>    or closed. It can be released from 1 Jan 2027." (release, release for all companies and close fully). (§6.4)
> 9. **The nightly job releases last month on billing day** (AR-8): at 01:00 on billing day (the 5th by default)
>    every company's last month that nobody released is released, with the System as `earningsClosedBy`. It never
>    fully closes a month. **A leaver's Pending is released at once** (AR-10, AR-11): when a Salary assignment
>    ends, or its vacancy's end date passes, that assignment's `PENDING` credits become `RELEASED` with
>    `releaseKind` `EXIT`. (§4)
> 10. **Reports** (AR-12, AR-13): the pay slip adds `totalPendingNet` and `totalReleasedNet`; each salary-sheet row
>     adds `pendingNet` and `releasedNet`. The payable credits are now the `PENDING` and `RELEASED` ones. (§6.5)
> 11. **Payroll Settings: Billing day takes 2 to 7** (it was 2 to 28; AR-24) and its "used for" text changes. The
>     seeded 5 stays valid. (§6.6, §7)
> 12. **Permission label** (AR-14): `payroll.close_month` now reads "Release a company's month (close its earnings)
>     and fully close it; record challan details", and it covers the two new endpoints. (§8)
> 13. **Existing data (`V82`)** is mapped, not deleted (AR-18): `HELD` and `FORFEITED` stay; other Daily, Hourly and
>     Piece Rate credits become `RELEASED` (`AT_ONCE`); a Salary credit in a month that was already earnings-closed
>     or fully closed becomes `RELEASED` (`MONTH_RELEASE`); the other Salary credits become `PENDING`, except those
>     of a worker who has already left, which are released at exit (`EXIT`). Months closed before `V82` show the
>     System as who released and fully closed them. On Azure dev the first nightly run after the deploy releases
>     November 2026 and any older month still holding Pending pay.

> ## Changes in step 1h-4 (24 Dec 2026)
>
> The background jobs (plan `docs/payroll-redesign-plan.md` §18 AJ-13, AJ-15, AJ-18, AJ-20, AL-5, AL-7; migration
> `V81`). No endpoint was added, removed or renamed, and no request body changed: one new response field
> (`warnings` on the settings preview) and one new Payroll Setting. Times are India time. The attendance side (the
> hourly forgotten check-out job, the billing-day approvals, silent leave approval) is in `docs/attendance-api.md`.
>
> 1. **The payroll sweep runs every night at 01:00** (AJ-18). The nightly job runs exactly what
>    `POST /api/v1/admin/payroll/credits/sweep` ("retry now", permission `payroll.run_sweep`) does: the close-out
>    (absences up to yesterday, day-1 no-show, auto-exit), Salary week-offs, trial release and forfeit, crediting
>    what the events left behind, and settling. So pressing "retry now" is no longer a daily duty. The endpoint is
>    unchanged (same path, permission, request and response): keep its button as an optional "Retry now" for an
>    admin who wants the credits sooner, e.g. right after fixing a missing setting. (§5, §6.1;
>    `docs/attendance-api.md` §4.6)
> 2. **A failed background credit is retried on its own.** The outbox job (every 15 minutes) sends a failed day
>    credit again about 15 minutes after the first try, then after 30 minutes, 1 hour, 2 hours and every 4 hours
>    after that: 8 tries over about 16 hours (before, only an app restart retried it). The nightly walk picks the
>    day up too, also after those 8 tries. (§6.6)
> 3. **No month is closed automatically.** The nightly job never runs close-earnings or close-fully: both stay
>    admin actions (§6.4). The automatic release on billing day (AJ-20) is step 1i. *(Since step 1i the nightly job
>    releases (closes the earnings of) last month on billing day when nobody did; it still never fully closes a
>    month.)*
> 4. **Payroll Settings: 27 keys.** New `BILLING_DAY` ("Billing day", group `BILLING`, a whole number from 2 to 28
>    *(2 to 7 since step 1i)*,
>    shown as `5 of the month`; seeded 5 from 01-Jan-2026 by `V81`). Once a month, on the first night on or after
>    that day, the system approves every attendance request still pending on a day before the 1st of that month
>    *(since step 2a-2 except a correction request, which a person always decides, plan §18 AS-17)*
>    (status `SYSTEM_APPROVED`, badge "System-approved"; `decidedBy` `{"name": "System", "userType": "SYSTEM"}`
>    with no `id`: overtime for the full minutes requested, Piece Rate units as recorded, a forgotten check-out at
>    its pre-filled time), and a day each approval leaves final is credited at once, as after an admin's approval.
>    *Example:* Billing day 5 → at 01:00 on 5 Jan everything still pending from 31 Dec or earlier is approved; a
>    request about 3 Jan waits for 5 Feb. If a request fails unexpectedly, the month isn't marked done: the next
>    night approves the ones still pending, until none fails (a request that can no longer be approved, say one
>    decided meanwhile, is skipped, not failed; `docs/attendance-api.md` §2.2). (§6.6, §7)
> 5. **The settings preview has `warnings`** (`string[]`, always present, usually empty), and scheduling a change
>    now returns the same warning in its `warnings`: lowering the "Forgotten check-out cut-off" or raising the
>    "Earliest check-in" so that published vacancies' overtime could no longer be recorded names those vacancies.
>    It never blocks: show it as a yellow notice and never disable Save for it. (§6.6, §6.12)
> 6. **Forgotten check-outs are flagged on their own** (AJ-13): within about an hour after a running assignment's
>    check-out closes, the day gets its pre-filled check-out and a pending `FORGOTTEN_CHECKOUT` request, without
>    waiting for the worker's next check-in. Until it is decided, the day waits as `APPROVAL_PENDING`.

> ## Changes in step 1h-3 (23 Dec 2026)
>
> Credits on events, the payroll month and the month close (plan `docs/payroll-redesign-plan.md` §18 AP-2 to AP-4,
> AP-7; migration `V79`). One new response field (`payrollMonth`), one new query parameter and `sort` value on the
> credit list, and one new `422` on the month close; no endpoint was added or removed.
>
> 1. **Every credit has a payroll month** (AP-2). `payrollMonth` (`yyyy-MM`) is the month a credit is paid in: its
>    pay slip, salary sheet, ECR/ESIC file and month close. `creditDate` stays the day worked, which picks the
>    rates, minimum wage and settings. They are the same month unless the company's work month was already
>    **fully closed** when the credit was made (a day approved late) or released from `HELD` (a trial passed
>    late): then it is paid in the first later month that isn't fully closed. A credit made while its month is
>    only earnings-closed (from the 1st to billing day) still counts in that month and starts `EARNINGS_CLOSED`
>    *(since step 1i: `RELEASED`)*.
>    It is on `PayrollCreditResponse` (the credit list, the detail and the pay slip's `lineItems`) and on every
>    earning calendar row. (§4, §6.1)
> 2. **The credit list filters and sorts by it** (AP-7): new query parameter `payrollMonth` (`yyyy-MM`,
>    combinable with the `creditDateFrom` / `creditDateTo` work-date bounds) and new `sort` value
>    `payrollMonth`. (§6.1)
> 3. **Reports by payroll month, the calendar by work date** (AP-7). The pay slip, salary sheet and ECR/ESIC file
>    take `month` as the payroll month (a late day of an earlier month is on the month it is paid in); the earning
>    calendar takes `month` as the work month and shows each row's `payrollMonth`. Once a company fully closes a
>    month, its salary sheet and ECR/ESIC file for it never change; a worker's pay slip spans every company the
>    worker had credits under, so it can still change while another of them hasn't fully closed the month. A
>    salary sheet's `creditDaysCount` can now exceed the days in the month. (§6.5)
> 4. **Held credits are released into a month that is still open** (AP-2). A trial passed after its month was
>    fully closed no longer leaves `OPEN` credits stranded in a closed month: each released credit moves into the
>    first month, from its own payroll month on, that isn't fully closed, and its running totals (the PF wage
>    ceiling) are added there. (§4)
> 5. **A month can be closed only once it has ended** (AP-7). Both close actions answer
>    `422 BUSINESS_RULE_VIOLATION` for a month that hasn't ended yet (India time): "December 2026 hasn't ended
>    yet, so it can't be closed. Its earnings can be closed from 1 Jan 2027." (`close-fully` gives the same
>    message). The `500` for a month in the wrong state is unchanged. (§6.4) *(Step 1i rewords the text and
>    replaces the `500`s: see its box.)*
> 6. **Credits on events** (AP-4). Attendance days are credited in the background as soon as they become final
>    (a check-out, an approval or a rejection, a self-approved entry or units), not by the sweep; the sweep
>    (`POST /api/v1/admin/payroll/credits/sweep`) is the "retry now" behind that. On the attendance side a
>    credited day is locked (`422 DAY_CREDITED`, AP-6). *(Since step 2a-2 a credited day is changed only with a
>    correction request, which payroll posts as `CORRECTION` credits, §5; the other changes still answer
>    `DAY_CREDITED`.)* A `SALARY_DAY` paid day off for a rejected manual entry's `WEEK_OFF` row carries that row's
>    `attendanceId` (AP-3, §5). (`docs/attendance-api.md` §2.4, §4.6)
> 7. **Existing data (`V79`):** every existing credit got its work month as payroll month. An `OPEN` credit made
>    in an already fully closed month before this change (plan §18 AI-24) stays in that month; re-seed to clear
>    it. The AI-24 note in §6.4 is superseded.

> ## Changes in the follow-up to step 1h-2 (23 Dec 2026)
>
> The answers to the step 1h-2 review's questions AO-Q1 to AO-Q4 (plan `docs/payroll-redesign-plan.md` §18 AO). No payroll
> endpoint or response field changed: two settings texts changed, and the vacancy pay quote has one new block. The
> attendance side is in `docs/attendance-api.md`, the vacancy side in `docs/vacancy-api.md`.
>
> 1. **The two check-out settings set one closing time** (plan §18 AO-Q1). A day stops taking its check-out at the
>    **earlier** of its shift end + `FORGOTTEN_CHECKOUT_CUTOFF_HOURS` (the value in force on that day) and the
>    moment the **next** date's check-in opens (its shift start − `EARLIEST_CHECK_IN_HOURS`, the value in force on
>    that next date), never before its own shift end. With the seeds (4 h and 2 h) nothing changes for shifts of up
>    to 18 hours: 09:00–18:00 closes at 22:00, 22:00–06:00 at 10:00 the next morning. A 20-hour shift 06:00–02:00
>    closes at 04:00, when the next check-in opens, and a 24-hour shift 08:00–08:00 closes at its end. Both keys'
>    `usedFor` texts say so now (§6.6, §7). A new "Earliest check-in" value from a date also moves the closing time
>    of the day before that date.
> 2. **A new quote block: overtime that can never be recorded** (plan §18 AO-Q2). Overtime is recorded only at a
>    check-out, so when Overtime Pay's "starts after" hours don't fit before the closing time, the quote has a
>    block: shown in the cost previews, refused at publish, and shown in a published vacancy's preview. With the
>    seeds it blocks only the company's highest pick, 4 h, on shifts of up to 18 hours: *"No overtime can be
>    recorded on this vacancy: it starts after 4 h, but a check-out is taken only until 4 h after the shift end
>    (the “Forgotten check-out cut-off” in Payroll Settings). Lower “starts after” to 3 h or ask a Super Admin to
>    raise the cut-off."* (§6.12)
> 3. **An ended assignment's open day no longer waits for ever** (plan §18 AO-Q3). When an assignment ends while
>    the worker is checked in, the open day is flagged as a forgotten check-out, pre-filled at the shift end or at
>    the moment the assignment ended when that came earlier (after an extension clash always the shift end). The
>    sweep then lists the day as `APPROVAL_PENDING` until an approver settles it, and credits it after that.
>    (`docs/attendance-api.md`)
> 4. **Day 1 for a late acceptance** (plan §18 AO-Q4). The sweep and the close-out start an assignment on its
>    day 1: the first shift whose check-in was still open when the worker was accepted, never dated before the
>    acceptance date. A worker accepted at 20:00 onto a 09:00–18:00 vacancy starts the next day, so the day of the
>    acceptance is neither an absence nor a day-1 no-show. (`docs/attendance-api.md` §4.6)

> ## Changes in step 1h-2 (22 Dec 2026)
>
> Attendance approvals (plan `docs/payroll-redesign-plan.md` §18 AL-2, AN, AO). No payroll endpoint or response
> field changed; the attendance side (the approvals queue, the check-in window, the check-out cut-off) is in
> `docs/attendance-api.md`.
>
> 1. **Payroll Settings: 26 keys** (27 since step 1h-4). New `EARLIEST_CHECK_IN_HOURS` (how long before a shift
>    starts its check-in opens; 2 hours, whole 0 to 12) and `FORGOTTEN_CHECKOUT_CUTOFF_HOURS` (how long after a
>    shift ends a check-out is still taken; since the follow-up above, less when the next day's check-in opens
>    sooner; 4 hours, whole 1 to 12), group "Attendance & vacancy", both from 01-Jan-2026 (`V78`). (§6.6, §7)
> 2. **What payroll pays follows the attendance decisions.** An `OVERTIME` credit pays the minutes an approver
>    allowed (perhaps fewer than recorded; no `OVERTIME` credit when the overtime was rejected; the recorded minutes
>    when the company's overtime mode is Auto). A Piece Rate day pays the units an approver allowed (0 when they
>    were rejected). A **rejected week-off-work decision → no `WEEK_OFF_WORK` credit**, while the day's own `DAY` /
>    `SALARY_DAY` credit still pays its time. (§5)
> 3. **The sweep waits on every pending attendance decision.** A day with any decision still pending (manual
>    entry, forgotten check-out, late arrival, normal day, overtime or week-off work) waits as `APPROVAL_PENDING`;
>    a Piece Rate day whose units are not recorded yet or not decided yet waits as `UNITS_PENDING`. Each day is
>    still credited once, complete (plan §18 AO-1); crediting on events came with step 1h-3, which superseded
>    this item (see "Changes in step 1h-3" above). (`docs/attendance-api.md` §4.6)
> 4. **The sweep walks a day only once its shift has ended** — the attendance close-out's boundary, one shared
>    rule (plan §18 AO-19). Day shifts are walked up to yesterday as before; on a night shift (22:00–06:00) a run
>    before 06:00 stops at the day before yesterday, so a Salary week-off yesterday is paid, and an assignment
>    whose last day was yesterday is settled, only from 06:00. Each walk reads its days and their attendance
>    decisions from one database snapshot, so a day approved or rejected during the run is never read
>    half-changed; the trial clock reads the same way. (`docs/attendance-api.md` §4.6)

> ## Breaking changes in step 1g (22 Dec 2026)
>
> Vacancy form rules (plan `docs/payroll-redesign-plan.md` §18 AJ-1 to AJ-6). If your screen reads pay options,
> saves vacancies or edits Pay Structures, change it as follows:
>
> 1. **Pay options: new `overtimeOffered`.** `GET /api/v1/admin/payroll/pay-options` now answers a boolean
>    `overtimeOffered`: show the vacancy form's "Overtime allowed" switch only when it is `true` (the type's Pay
>    Structure in force has an active Overtime Pay with a value). Seeds: `true` for Salary, Daily and Hourly,
>    `false` for Piece Rate, which has no Overtime Pay. (§6.12)
> 2. **Overtime only where the type offers it.** `overtimeAllowed: true` without an active Overtime Pay is refused
>    when a vacancy is created or updated while DRAFT (422, a `fieldErrors` entry on `overtimeAllowed`, in the same
>    response as any `payValues` problems). The cost preview lists the same text in `blocks`, so publish refuses it
>    too (422). (§6.12)
> 3. **Bonus and Earned Leave can't be made inactive**, like Basic Pay and the balance: `canBeInactive` is `false`
>    and `cannotBeInactiveTitle` is set, the status change (#17) answers 422 when they are switched off, and the
>    activation check's `BONUS_INACTIVE` and `EL_INACTIVE` lines are now ⛔ `BLOCK` (they were ⚠️ `WARN`). (§6.10)
> 4. **The vacancy side is in `docs/vacancy-api.md`:** Field Config is deleted; the server sets each vacancy's
>    payout frequency from its type's rule (`GET /api/v1/admin/vacancies/type-rules`), and the request field is
>    gone; a Salary trial is set in days only and the other types' in hours only; the trial is locked at publish,
>    and publish refuses a trial no worker could pass inside the vacancy's working days.

> ## Breaking changes in step 1f (21 Dec 2026)
>
> Credits now come from the new engine (plan `docs/payroll-redesign-plan.md` §5, §18 AI). If your screen used
> the old credit or report fields, change it as follows:
>
> 1. **Credit types:** `TRIAL` and `FESTIVAL` are gone. A trial day is now a normal credit with **`trial: true`**
>    (new list filter `?trial=true`); `FESTIVAL` is renamed **`FESTIVAL_WORK`** (not produced until the festival
>    calendar exists, Phase 2). New: **`SALARY_DAY`**, one credit for every employed day of a Salary month,
>    week-offs included. `creditTypes=TRIAL` or `creditTypes=FESTIVAL` is now a 400 `VALIDATION_ERROR`. (§5)
> 2. **Fixed pay and statutory fields are gone → lines.** `basic`, `hra`, `conveyance`, `bonus`, `el`,
>    `employeePf`, `employeeEsic`, `employerPfTotal`, `employerEsic` and `gratuity` no longer exist. The credit
>    detail has **`earnings[]`** (one line per Pay Structure component paid) and **`statutory[]`** (one line per
>    statutory row: Employee PF, Employer EPF, EPS, EDLI, Admin Charges, Employee/Employer ESIC, Gratuity, or any
>    row added later). (§6.1)
> 3. **`grossEarning` → `grossAmount`.** New on every credit: `workerStatutoryTotal`, `companyStatutoryTotal`,
>    **`fundTotal`** (the part of the gross paid into a fund instead of the wallet, e.g. Salary Bonus and EL),
>    `minWageTopUp`, `belowMinimumWage`, `trial` and `correctsCreditId` (Phase 2). The detail also has
>    `versions` and `snapshot`. *(`correctsCreditId` is filled since step 2a-2, on `CORRECTION` credits, §6.1.)*
> 4. **`netAmount` = `grossAmount − workerStatutoryTotal − fundTotal − totalDeductionsApplied`**, exactly (a
>    database rule checks it). It used to be gross − PF − ESIC − deductions.
> 5. **`OVERTIME` credits are no longer "all nulls":** like every credit they have totals and earning lines;
>    `overtimeMinutes` is the minutes actually paid.
> 6. **Reports are rebuilt from the lines** (§6.5). Payslip: the 14 fixed totals → `earnings[]`,
>    `workerStatutory[]`, `companyStatutory[]`, `deductions[]` and `totalGross`, `totalWorkerStatutory`,
>    `totalCompanyStatutory`, `totalDeductions`, `totalToFunds`, `totalNet` (`totalOvertimeGross` is gone:
>    overtime is an `earnings[]` line). Earning calendar: **`employeePf` / `employeeEsic` → `workerStatutory[]`**
>    lines + `workerStatutoryTotal`; new `creditId`, `trial`, `status`, `fundTotal`. Salary sheet: the fixed
>    totals → `earnings[]`, `statutory[]`, `totalGross`, `totalToFunds`, `totalWorkerStatutory`,
>    `totalCompanyStatutory`; `creditDaysCount` now counts **distinct dates** *(since step 2a-2 only the dates whose
>    day pay paid that month nets above zero, plan §18 AS-64, §6.5)*. ECR/ESIC: the four fixed PF/ESIC
>    totals → `fields[]` (one per report field and payer, EPF and ESIC only).
> 7. **Payslip, salary sheet and ECR/ESIC leave out `HELD` and `FORFEITED` credits** (they used to sum every
>    status). The earning calendar still lists every credit, now with its `status`.
> 8. **The sweep returns an object, not an integer.** `POST /api/v1/admin/payroll/credits/sweep` answers
>    `{absencesRecorded, assignmentsVisited, daysProcessed, creditsCreated, assignmentsSettled, problemCount,
>    problems[], waitingCount, waiting[]}` — see `docs/attendance-api.md` §4.6.
> 9. **Payroll Settings:** `DEFAULT_BONUS_PERCENT` and `DEFAULT_EL_PERCENT` (read only by the old engine) are
>    deleted; 24 keys remained (26 since step 1h-2, 27 since step 1h-4, §7). **Anomalies:** new type
>    `MISSING_DOB` (§6.3).
> 10. **Clean start:** `V74` deleted every old credit, credit deduction line, anomaly and month close (dev and
>     test data only). The next sweep credits the past days again on the new engine, at each vacancy's current
>     pay rate.

> ## NEVER recompute a payroll amount on the frontend
>
> Every monetary field in every response below (`grossAmount`, `workerStatutoryTotal`, `companyStatutoryTotal`,
> `fundTotal`, `totalDeductionsApplied`, `netAmount`, `minWageTopUp`, every earning/statutory line `amount` and
> `baseAmount`, every `totalXxx` field on a report, every deduction `amount`) **must be rendered exactly as the
> backend returns it** — never added, subtracted, re-split, re-rounded, or re-derived in JavaScript. The
> backend's rounding rules are deliberately inconsistent across endpoints (see §3 below): a credit row is
> 6-decimal-place raw arithmetic, a report's month figures are rounded once by rule P since step 2c (the Pending /
> Released parts, and every figure of a month fully closed before step 2c, independently CEILING-rounded to 2dp), and
> the credits will not always cross-foot to the report's figures to the paisa. That is accepted, documented backend behavior, not a bug for the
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
rule problems (the Statutory screen, §6.9, and Pay Structures, §6.10: one entry per problem, `field` being a
request path such as `rows[2].ratePercent` or `startsAfterHours.defaultHours`, or `null`); otherwise it is
omitted (`null`).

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
| `RESOURCE_NOT_FOUND` | 404 | `GlobalExceptionHandler` | A business entity (credit, deduction, anomaly, rate, setting, pay structure, pay structure version or component, company, month-close row) doesn't exist |
| `NOT_FOUND` | 404 | `GlobalExceptionHandler` | No controller mapping for this URL at all (typo'd path) — distinct from `RESOURCE_NOT_FOUND` |
| `METHOD_NOT_ALLOWED` | 405 | `GlobalExceptionHandler` | Wrong HTTP verb for an otherwise-real path |
| `CONFLICT` | 409 | `GlobalExceptionHandler` | A uniqueness rule was violated — either caught explicitly in Java (`ConflictException`) or only at the database (`DataIntegrityViolationException`/`ObjectOptimisticLockingFailureException`) |
| `UNSUPPORTED_MEDIA_TYPE` | 415 | `GlobalExceptionHandler` | Wrong `Content-Type` on a body-carrying request |
| `BUSINESS_RULE_VIOLATION` | 422 | `GlobalExceptionHandler` | Input is syntactically valid but violates a business rule (`BusinessRuleException`) |
| `INTERNAL_ERROR` | 500 | `GlobalExceptionHandler` | Generic catch-all. Since step 1i the month close no longer answers it on purpose: its state-machine 500s (a close repeated or out of order) became `200` with `changed: false` or a `422` (§6.4). A **missing** required query parameter is a `400 VALIDATION_ERROR` (`Missing parameter '{name}'`) since step 1b, no longer a 500 |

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
- None of this module's 10 permission codes (see §8's catalog table) are auto-granted to any role by their
  migrations — every one must be explicitly assigned to a staff role via the Roles screen before a
  non-super-admin can use it.
- **Exception — Super Admin only:** every statutory change (§6.9: create a category, preview, change from a
  date, cancel), every Pay Structure draft action (§6.10: start, copy, add, save, validate, delete, order,
  switch row, status, activation check, activate, discard), every Payroll Settings change and preview (§6.6)
  and every designation switch change (§6.11) is checked with `@authz.isSuperAdmin()`. No permission code grants
  it; `payroll.setup_view` only allows reading (and Pay Structures' Try it). Deduction types (§6.7) need
  `payroll.deduction_type_manage`, plus Super Admin for a type without approval.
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
| `PayrollCreditResponse` — every money field (`grossAmount`, `workerStatutoryTotal`, `companyStatutoryTotal`, `fundTotal`, `totalDeductionsApplied`, `netAmount`, `minWageTopUp`), and every credit line (`earnings[].amount`, `statutory[].baseAmount` / `.amount`, `deductions[].amount` on the detail) | `NUMERIC(14,6)` — 6dp | Each line is kept to 6dp; each credit total is the **sum of its saved 6dp lines** (step 1f, plan §18 AI-26), so `netAmount = grossAmount − workerStatutoryTotal − fundTotal − totalDeductionsApplied` holds exactly on every credit (a database CHECK). **Never** collapsed to 2dp per credit | Sec 9.1: "Daily figures are kept to the paisa and rounded once at month end, per worker, upward." Collapsing per-credit would reintroduce drift the spec forbids. |
| `PayslipResponse.lineItems[]` (= `PayrollCreditResponse`) and every `EarningCalendarRowResponse` row; since step 2a-2 also the pay slip's `corrections[]` and the corrections list's `grossChange`, `netChange` and `toRecover` (§6.13) | Same 6dp, unrounded | Same as above | A single day is never "month end". |
| `PayslipResponse` top-level totals, every `SalarySheetRowResponse` month total and earnings / statutory / deduction row, every `EcrEsicRowResponse` field amount, **since step 2c** (plan rule P, §18 AZ-10) | 2dp | **Rule P**, per worker per company per payroll month: each earnings row `HALF_UP` to the paisa, with one wallet row (Balance of Pay Rate, else Basic Pay, else the largest wallet row) taking the leftover paisa so the rows add up to the gross (= the exact gross `HALF_UP`); each statutory row by its rate row's `rounding` (`UP` = up to the rupee, `NEAREST` = nearest rupee, `NONE` = `HALF_UP` to the paisa; `V98` set every row to `NONE`); each deduction `HALF_UP`; `netBeforeRounding` = gross − worker statutory − to funds − deductions; `totalNet` = `netBeforeRounding` rounded by the setting `MONTH_END_NET_ROUNDING` (`UP_TO_RUPEE`, the default: `CEILING` to the rupee, so `-10.40` → `-10.00`; `PAISA`: unchanged); `roundOff` = `totalNet` − `netBeforeRounding`. Worked out live while the month is `PROVISIONAL`, frozen at "Close fully" (`FINAL`). A month fully closed before step 2c (`CLOSED_BEFORE_ROUNDING`) keeps the rule below. Plan Example 4's `-248.138958` shows `-248.14` | Owner's answers C1 to C9 (29 Dec 2026, plan §18 AZ-1 to AZ-9), built before the CA answers plan §17 items 7 and 40 |
| `PayslipResponse.totalPendingNet` / `totalReleasedNet` and `toRecover`, `SalarySheetRowResponse.pendingNet` / `releasedNet`, the month close's and the month overview's `pendingNet` / `releasedNet` (§6.4: the sum over workers of each worker's month total, rounded like the salary sheet); and, for a month fully closed before step 2c, every figure of the row above | 2dp | **`CEILING`**, never `HALF_UP`, applied **independently to each field**, after first rounding the month figure to 3dp (`HALF_UP`) so the tiny leftovers of the 6dp day lines never round a whole paisa up (a ₹15,000 Salary over 31 days sums to 15000.000008 and shows `15000.00`; step 1f). These are the money credited, so until "Close fully" posts the `ROUNDING` credit they don't hold the round off (step 2c, plan §18 AZ-13) | Sec 9.1: "...rounded once at month end, per worker, **upward**." `CEILING` rounds a negative net (e.g. `-10.004`) to `-10.00` (less negative — still "upward"), the same direction as the ordinary positive case. |
| `DeductionResponse.amount` | `NUMERIC(10,2)` — this codebase's ordinary 2dp money convention | Admin-entered directly, not computed | A deduction is a flat, admin-entered rupee figure, not a derived payroll output. |
| A Payroll Setting's number (`value` of a `NUMBER` key, §6.6) | `NUMERIC(14,4)` — 4dp, **not** 2dp | Admin-entered directly | One column serves percentages (e.g. `8.3300`), rupee amounts (e.g. `7000.0000`), and plain counts (e.g. `26.0000`) — see §7. `displayValue` prints it without trailing zeros. |

Since step 2c the month figures cross-foot: the earnings rows add up to `totalGross`, `netBeforeRounding` =
`totalGross − totalWorkerStatutory − totalToFunds − totalDeductions` and `totalNet` = `netBeforeRounding + roundOff`,
exactly. The Pending / Released parts are rounded **independently** (row two), so with each other they can differ from
`totalNet` by a paisa, and before "Close fully" by the round off too. A `CLOSED_BEFORE_ROUNDING` month keeps the old
behaviour: its totals are rounded independently and can differ by a paisa or two. Never "fix" either in the UI by
recomputing one field from the others.

---

## 4. The payroll credit money state — `PayrollCreditStatus`

Since **step 1i** (`V82`) every `PayrollCreditResponse.status` is the credit's **money state**, one of four
values. It decides what a credit list shows, what a report sums and what a release moves, so it is worth
understanding before reading the endpoint tables below. A payroll month's own stage (open, released, fully closed)
is not on the credit: it lives on the month close (§6.4), and a credit no longer links to it.

```
  saved for an unpaid trial the worker hasn't passed yet ──► HELD ── assignment finished first ──► FORFEITED
                                                               │
                                                               └── trial passed: the start rule below
  The start rule (when a credit is saved, or released from HELD):
    Daily, Hourly or Piece Rate pay .................................► RELEASED  (releaseKind AT_ONCE)
    Salary pay whose payroll month is already released ..............► RELEASED  (releaseKind MONTH_RELEASE)
    Salary pay of a day the worker's exit covers ....................► RELEASED  (releaseKind EXIT)
    any other Salary pay ............................................► PENDING

  PENDING ── its payroll month is released ────────────────────────────► RELEASED  (releaseKind MONTH_RELEASE)
  PENDING ── the worker leaves (assignment ended, vacancy end date) ───► RELEASED  (releaseKind EXIT)
```

| Status | Meaning | Entered from | Moves on by |
|---|---|---|---|
| **`HELD`** | Computed and saved with its real, final amount, but **not yet payable**. Only ever applies to a credit that belongs to an **unpaid** trial (`Vacancy.trialPeriodPaid == false`) the worker has not passed yet. | Set when the credit is saved, whenever `!trialPeriodPaid && !trialPassed` when it is made (by the background credit or the sweep), applied uniformly to every credit the day produces (`DAY`/`SALARY_DAY`/`WEEK_OFF_WORK`/`OVERTIME`), never to just one. The credit's `trial` flag is a separate label (the day is inside the trial window). Its `payrollMonth` is provisional until it is released (since step 1h-3). | `release()` once the trial is passed (by the background credit of the day that passes it, or the sweep): the credit moves into the first month, from its own payroll month on, that isn't fully closed, and the start rule decides `PENDING` or `RELEASED`. Or `forfeit()` → `FORFEITED` when the assignment finishes first (the sweep) |
| **`PENDING`** | **Salary pay waiting** for its payroll month's release or the worker's exit (spec §9.1 step 5: "to wallet (or pending, for salary workers)"). Only a Salary credit (`vacancyType` `SALARY`) can be `PENDING`, and every credit of a Salary assignment waits: its `SALARY_DAY`, `OVERTIME` and `WEEK_OFF_WORK` credits alike. A `PENDING` credit only ever sits in a payroll month that is still `OPEN` (or has no close row yet). | The start rule: Salary pay in a month that isn't released yet, of a worker who hasn't left | The month's release → `RELEASED` (`MONTH_RELEASE`); the worker's exit → `RELEASED` (`EXIT`) |
| **`RELEASED`** | **Officially credited**: since wallet v1 the wallet reads these: they are what the worker can withdraw (`docs/wallet-api.md`). Being Released moves no money; a paid withdrawal does: **never show it as paid out**. `releaseKind` says why it was released and `releasedAt` when (both are there only on a `RELEASED` credit). | The start rule (`AT_ONCE`, `MONTH_RELEASE` or `EXIT`, below), or a release from `PENDING` | Terminal: nothing in this codebase moves it further |
| **`FORFEITED`** | This credit's unpaid trial **failed**: the assignment finished (it ended, or its vacancy's end date passed) before the trial was passed. The worker never receives this amount. Kept only for audit/traceability. | `forfeit()`, called by the sweep when it settles a finished assignment (every night at 01:00 since step 1h-4, or "retry now"; `docs/attendance-api.md` §4.6) | Terminal |

| `releaseKind` | When |
|---|---|
| `AT_ONCE` | Daily, Hourly or Piece Rate pay: released the moment it is credited. |
| `MONTH_RELEASE` | Salary pay released with its payroll month: by "Release last month" (`POST .../close-earnings`), the release for all companies, or the nightly job on billing day (§6.4). Also a Salary credit saved while its payroll month is already released (a day approved from the 1st to billing day, a trial passed late): it starts `RELEASED` at once. |
| `EXIT` | Salary pay released at the worker's exit: their assignment ended (every day), or their vacancy's end date passed (the days up to that date; an extension makes the later days `PENDING` again, until the new end date passes or the assignment ends). Only that assignment's pay is released, not the worker's other assignments' (plan §18 AR-22). |

**A correction's money state, and "to recover"** (since step 2a-2, plan `docs/payroll-redesign-plan.md` §18 AS-7,
AS-10, AS-27, AS-65): a `CORRECTION` credit (§5) gets its state from the same start rule, once, when it is
written. The correction of a `HELD` credit is `HELD`: it is released or forfeited with the trial, and at the
release it moves like any held credit, into the first month from its own payroll month that isn't fully closed,
with the start rule there (so a Salary one released into a released month starts `RELEASED` with `MONTH_RELEASE`,
plan §18 AS-27). A Daily, Hourly or Piece Rate correction is
`RELEASED` (`AT_ONCE`) at once, a negative one too. A Salary correction is `RELEASED` (`EXIT`) when the worker's
exit already released the day, else `PENDING` until its month's release or the exit. When it is written, a
correction is never `MONTH_RELEASE`: it is only paid in a month that isn't released (§6.4). A forfeited credit is
never corrected.

- **"To recover"**: a `RELEASED` correction whose net is below zero is pay already released that is owed back
  (`toRecover: true` on the credit detail, §6.1; summed on the pay slip, §6.5, and on the corrections list, §6.13).
  It is already inside the released totals (`totalReleasedNet`, `releasedNet`), so since wallet v1 it lowers what
  the worker can withdraw (`docs/wallet-api.md` §9), and since wallet slice 3 an admin's correction that would take
  that below zero is refused. How it may be recovered from later pay is still a question for the lawyer (plan §17
  item 35). Show it as "to recover", never as money taken back.
- A negative `PENDING` correction (Salary pay) just lowers the month's Pending pay; it isn't "to recover".

**A month-end adjustment's money state, and "to recover"** (since step 2b, plan §18 AU): a `MONTH_END_ADJUSTMENT`
credit (§5) is Salary pay, so it waits like the month's Salary days: `PENDING` until its payroll month's release
or the worker's exit. It is written `HELD` while one of its month's Salary day credits is `HELD` (an unpaid trial
not decided yet; its `trial` flag is then `true`), and is released or forfeited with them. It is written
`RELEASED` (`EXIT`) when the worker's exit already covers its date. Like a correction, it is only paid in a month
that isn't released (its work month, else the first later month that isn't), so it is never written
`MONTH_RELEASE`.

- **"To recover" is narrower than for a correction**: a `RELEASED` adjustment whose net is below zero is "to
  recover" only when some of its work month's Salary day pay was released **before** it was. That is a leaver's
  adjustment posted after the exit released the month's days, or a difference posted after its month's release and
  paid in a later month. An adjustment released **in the same batch** as its month's Salary days (the month's
  release, an exit that releases a `PENDING` month, or a trial's release: each stamps one release time on
  everything it releases) was netted in that release, so it isn't "to recover". *Example:* a ₹30,000 Salary worker
  on Fixed 26 leaves after working on 10 Oct 2026, with one unpaid absence on 7 Oct. Their days were released at
  the exit; the adjustment, `-186.104218`, is dated 10 Oct and starts `RELEASED` (`EXIT`) after them, so it is to
  recover, and October's pay slip shows `toRecover` 186.10.
- A negative `PENDING` adjustment just lowers the month's Pending pay, like a negative `PENDING` correction.

**When the Salary pay is released** (plan §18 AR-4, AR-5, AR-8, AR-10, AR-11):
- **"Release last month"**: from 00:00 India time on the 1st, an admin with `payroll.close_month` can release a
  month that has ended, for one company (`POST .../month-close/{companyId}/{yearMonth}/close-earnings`) or for
  all (`POST .../month-close/all-companies/{yearMonth}/close-earnings`). Pressing it again is harmless.
- **On billing day** (Payroll Setting `BILLING_DAY`, the 5th by default) at 01:00, the nightly job releases last
  month for every company that nobody released, and any older month still holding `PENDING` pay. The month close
  then shows the System as who released it.
- **At the worker's exit**: a few seconds after a Salary assignment ends (in the background), and again in the
  nightly walk; when the vacancy's end date passes, in the next nightly walk.
- *Example* (plan §18 AJ-20): a Salary worker on ₹1,000 a day works June with 2 unpaid absences and earns
  ₹28,000. Each day's net (after PF, ESIC and the funds) is `PENDING` through June; on 2 July an admin presses
  "Release last month" and every June credit becomes `RELEASED` (`MONTH_RELEASE`). A June day approved on 3 July
  is then saved `RELEASED` at once. Had nobody pressed it, the nightly job would have released June at 01:00 on
  5 July.

**Where this matters elsewhere in this document:**
- `GET /payroll/credits` and `GET /payroll/credits/{id}` return every status unfiltered unless you pass the
  `statuses` query filter yourself — including `HELD` and `FORFEITED` rows.
- **Running totals** (`payroll_running_total`: what a worker already paid in a month on a statutory row with a
  wage ceiling, Employee PF today, across all companies — it caps that row at ₹1,800 a month): since step 1h-3
  they belong to the credit's **payroll month** (the ceiling, rate and rounding still come from the work date's
  rate row). The money state doesn't change them: a `PENDING` credit counts as soon as it is saved, like a
  `RELEASED` one. A `HELD` credit is worked out against the totals plus the same trial's earlier `HELD` credits
  of that month, but is **not added** to them until it is released, and then it is added in the month it is
  released into, as saved; a `FORFEITED` credit is never added (plan §18 N, AI-14). Since step 1h-3 a payable
  credit of an assignment whose unpaid trial still has `HELD` credits in its payroll month (the trial was passed
  a moment ago, and their release follows) is worked out against those too, so the release still fits under the
  cap (plan §18 AP-2). Known limit: a release can push a month over the cap if another assignment's credits used
  the headroom in the meantime (Phase 2 corrections can fix it). *(Step 2a-2 doesn't change this: a correction
  posts the pay difference of a day whose attendance facts changed.)* *(Since step 2a-2 a correction's statutory
  change counts in the month it is paid in: an increase is cut by the wage ceiling (the cut in that month is
  flagged `CORRECTION_LIMITED`; Open Questions item 18), a decrease lowers that month's total, never below zero,
  and a held correction's lines are netted per row when its trial is released, which raises `RELEASE_SHORTFALL`
  when a total can't take them, §6.3; plan §18 AS-20, AS-26, AS-35, AS-63.)*
- **The month close** (§6.4): "Release last month" (`close-earnings`) turns the company-month's `PENDING`
  credits into `RELEASED`; `close-fully` moves no credit (since step 1i). Both go by the credit's **payroll
  month**. **`HELD` credits are left alone by both**: a month can be released and fully closed while credits for
  that same company and month still sit `HELD`, pending a trial outcome. That doesn't strand them: a credit
  released after its month was fully closed moves into the first later month that isn't (Open Questions item 2),
  where the start rule applies.
- **Reports:** payslip, salary sheet and ECR/ESIC sum **payable** credits only (`PENDING` and `RELEASED` since
  step 1i) — `HELD` and `FORFEITED` are left out. The payslip and each salary-sheet row also split the net into
  Pending and Released (§6.5). The earning calendar still lists every credit, each with its `status`, so a screen
  can show "pending trial" and "forfeited" days. The three go by payroll month and the earning calendar by work
  date (§6.5).

---

## 5. `CreditType` — what kind of earning a credit represents

*(Reworked in step 1f, plan §18 AI-1 to AI-3.)* `PayrollCreditResponse.creditType` (and
`EarningCalendarRowResponse.jobType`, the same values under a different field name) is one of:

| Value | Meaning | Produced today? |
|---|---|---|
| `DAY` | A worked day of a **Daily, Hourly or Piece Rate** assignment. Since step 1h a part day is paid by its **share of the shift** (plan §18 AJ-8): the minutes present inside the shift ÷ the shift's minutes start to end, so an unpaid lunch comes off in proportion. A check-in within the grace counts from the shift start; time before the shift or after its end is never paid here (after the end only overtime pays). Daily = day rate × share; Hourly = rate × the shift's paid hours × share; Piece Rate = units × rate (only its minimum-wage floor shrinks by the share). Since step 1h-2 the Piece Rate units are the **approved** units: the count an approver allowed on the day's `UNITS` decision (perhaps fewer than recorded), or 0 when the units were rejected — the minimum-wage top-up still applies then when `PIECE_RATE_MIN_WAGE_TOP_UP` is On (plan §18 AN-4). *Example:* Daily ₹800, 9:00–18:00 with a 1-hour unpaid lunch, present 13:00–18:00 → 300/540 × ₹800 = ₹444.44. A worked day with no minute inside the shift gets no day credit, only its overtime (counted from the check-in), except a Piece Rate day, whose approved units are still paid (with no minimum-wage floor). | Yes |
| `SALARY_DAY` | One calendar day of a **Salary** month, worth salary ÷ days in the month. **Every employed day gets one**: a worked day and a week-off alike, so a full month pays exactly the salary (the "Salary month" formula, plan §5 — this fixes the old week-off bug). An unpaid absence gets none. A week-off Salary day has no `attendanceId` (nobody checked in) — except the paid day off of a `WEEK_OFF` row (a manual entry rejected on a week-off day, since step 1h-3, plan §18 AP-3), which carries that row's id. A week-off nobody worked is paid only by the payroll sweep (every night at 01:00 since step 1h-4, or "retry now"), never by the background credit. | Yes |
| `OVERTIME` | Extra Pay for approved overtime on a worked day, only when the vacancy allows overtime. `overtimeMinutes` = the minutes paid. Since step 1h-2 that is what the day's `OVERTIME` decision allows: the minutes an approver approved (perhaps fewer than recorded, plan §18 AJ-11), and **no `OVERTIME` credit** when the overtime was rejected; when the company's overtime mode is Auto there is no decision and the minutes attendance recorded are used. In every case never more than the time from the scheduled shift end (or the check-in, when that is later: since step 1h, plan §18 AM-4) to the check-out, and nothing when that time doesn't pass the check-out rule (beyond the grace, at least the "starts after" hours; plan §18 AI-29). Overtime is recorded only at a check-out, and a day takes its check-out only until its closing time (the earlier of the shift end + the cut-off and the next date's check-in opening, `docs/attendance-api.md` §2.1); a forgotten check-out records none. Since the follow-up to step 1h-2, publish refuses a vacancy whose overtime could never be recorded before that time (§6.12). | Yes |
| `WEEK_OFF_WORK` | Extra Pay for working on one of the vacancy's week-off days, paid **on top of** that day's own `DAY` / `SALARY_DAY` credit (plan Example 13). Since step 1h-2, when the company's week-off mode is Manual the day waits for its `WEEK_OFF_WORK` decision, and a **rejected** decision means **no `WEEK_OFF_WORK` credit**: the day's own credit still pays the time worked (plan §18 AJ-14, AL-3). | Yes |
| `FESTIVAL_WORK` | **Produced since step 2f** (plan §18 AY-3, AY-9; was `FESTIVAL`): Extra Pay for working on a company festival (§6.16), paid **on top of** that day's own `DAY` / `SALARY_DAY` credit. Festival Pay = (the festival's multiplier − 1) × the day's pay (its Pay Rate Breakup lines; Hourly by the shift's paid hours, Piece Rate by approved units), by the share of the shift worked. The multiplier is the festival's own: the pay terms' Festival Pay value is never used, only its limits (outside them, no `FESTIVAL_WORK` credit and a `FESTIVAL_OUTSIDE_LIMITS` anomaly, §6.3). The multiplier is kept in the credit's saved calculation, so a correction works it out at that multiplier. On a worked festival that is also a week-off, only the higher of `WEEK_OFF_WORK` and `FESTIVAL_WORK` is credited (a tie goes to `FESTIVAL_WORK`), never both. *Example:* Daily ₹1,000 with Basic, HRA and Balance making up the day, multiplier 2.5 → ₹1,500 of Festival Pay. | Yes, since step 2f |
| `CORRECTION` | **Produced since step 2a-2** (plan §18 AS-2 to AS-4, AS-12): the pay difference of an approved attendance correction of a day already credited (the correction request, `docs/attendance-api.md`). One `CORRECTION` credit per credit of the day whose pay changes: `correctsCreditId` = that credit (always an original, never another correction) and `payrollCorrectionId` = the correction it was posted under (§6.1, §6.13). Its amounts are **signed changes**: what the corrected day should pay for that credit's type (worked out with the credit's own saved inputs and pay rate; only the corrected facts differ) minus what is already posted for it (the credit plus its earlier corrections), so they can be negative; `ARREARS` earning lines, `CORRECTION` statutory lines, no deductions. It keeps the corrected credit's `creditDate` and is paid in that credit's payroll month while that month isn't released, else in the first later month that isn't (§6.4; a held one moves at its trial's release, §4). A credit type the corrected day newly needs (say overtime it didn't have) is made afterwards by the normal crediting, as an ordinary credit. A forfeited credit is never corrected, and a day whose locked pay terms changed after it was paid can't be corrected (AS-29); since step 2a-3 a day whose statutory rules a late notice changed replays under the law it was last priced under (AT-7). **Since step 2a-3** a `CORRECTION` credit is also posted for a late government notice's arrears (`correction.source` = `LATE_NOTICE`, plan §18 AT-3): no earning lines, one `ARREARS` statutory line per changed row (base 0), so its gross is 0 (§6.14). | Yes, since step 2a-2 |
| `MONTH_END_ADJUSTMENT` | **Produced since step 2b** (plan §18 AU), only when Month days is set to Fixed (§6.6): the month-end adjustment of a **Salary** assignment's work month. With Fixed N an unpaid absence must cost salary ÷ N, but a `SALARY_DAY` credit is worth salary ÷ days in month, so a missing Salary day cuts less. Once the month's employed days have ended, payroll works the month out with the Salary month formula: month total = salary × employed days ÷ days in month − unpaid absences × salary ÷ N, never below 0 (days paid as Earned Leave are left out of it: they are paid from EL and never cut). The adjustment is the month total minus what the month's Salary day credits (with their corrections) pay, so it comes to unpaid absences × salary × (1 ÷ days in month − 1 ÷ N): negative when N is below the month's days, positive when it is above. It never takes back more than the month's Salary days paid to the wallet in the Pay Rate Breakup. Days still waiting (a decision pending, or no attendance yet on a running assignment) aren't counted until they turn into something. The salary is the pay rate saved with the month's latest Salary day credit, and N its saved Month days. One earning line (`lineKind` `MONTH_END_ADJUSTMENT`: no component, `PAY_RATE_BREAKUP`, inside the pay rate, to the `WALLET`), either sign, never 0; for now no statutory lines, fund part, deductions or minimum-wage top-up (until the CA confirms, Open Questions item 20), so net = gross. Dated on the month's last employed day (the month's last day, or the leaving day), with no `attendanceId`: a month line, never a day, so every day-level read leaves it out (the credited-day lock, the salary sheet's day count, a late notice's arrears). Never corrected or edited: one per assignment and work month, plus a **difference row** each time a later change moves the month's figure (below); a difference row keeps the salary of the month's first adjustment (corrections fix facts, never prices). Money state as in §4. *Example* (plan Example 4, §6.1): ₹20,000, October 2026 (31 days), Fixed 26, two unpaid absences: 2 × 20,000 × (1 ÷ 31 − 1 ÷ 26) = `-248.138958`. With Calendar Month days the formula gives 0, so nothing is posted (a month that already holds an adjustment, possible only if Month days went from Fixed back to Calendar for that month itself, which only a missing setting can do as Month days changes only from a coming 1st, gets a row that reverses it). | Yes, since step 2b (Fixed Month days only) |
| `ROUNDING` | **New in step 2c** (plan §18 AZ-11): a worker's month-end rounding at one company, posted by "Close fully" (§6.4). Its amount is the month's rounded net minus the exact net of the month's credits (6 decimals), so the month's credits add up to the pay slip's net exactly; it can differ from the Round off line by less than a paisa a row, and it can be below zero (a few thousandths when the net is already a whole rupee). None is posted when it is zero. `RELEASED` at once (`releaseKind` `MONTH_RELEASE` under Salary, `AT_ONCE` under Daily, Hourly and Piece Rate), dated the payroll month's last day, on the assignment of the worker's latest payable credit there, with its versions; gross = net, no earning, statutory or deduction lines, no `attendanceId`: a month line, never a day, so every day-level read leaves it out like `MONTH_END_ADJUSTMENT`. One below zero is "to recover". One per worker, company and month (a unique index). Its saved calculation (`rule` `MONTH_END_ROUNDING`) keeps the figures it came from. ATW pays it; it isn't billed (AZ-2). *Example:* net before rounding 2,340.62, net 2,341.00, exact net of the credits 2,340.625 → `0.375`. | Yes, since step 2c |

**Rules that hold for every credit type:**
- **One day can make up to three credits:** the day's own (`DAY` or `SALARY_DAY`), `WEEK_OFF_WORK` on a worked
  week-off, and `OVERTIME`. An Extra Pay credit whose total comes to ₹0 is not saved. *(Since step 2a-2 a corrected
  day also has its `CORRECTION` credits: one per correction and credit whose pay it changed. Since step 2b a
  `MONTH_END_ADJUSTMENT` dated on a month's last employed day belongs to the month, not to that day.)*
- **A worked day is credited as soon as it is final** (since step 1h-3, plan §18 AP-4): in the background,
  moments after the check-out, approval, rejection, or self-approved entry or units that makes it final — once
  nothing that holds the day is pending (a manual entry, forgotten check-out, late arrival or normal day
  decision) and, on Piece Rate, its units are decided. A pending overtime or week-off decision holds only its
  own credit: the `OVERTIME` / `WEEK_OFF_WORK` credit is added once that decision is approved (none when it is
  rejected). The payroll sweep is the retry behind it: since step 1h-4 the nightly job runs it every night at
  01:00 (India time), and an admin can run it sooner with "retry now". It walks a day only once the day's shift
  has ended (a night shift's day: the next morning, plan §18 AO-19; so the nightly run first walks a 22:00–06:00
  shift of 10 Jan at 01:00 on 12 Jan). In step 1h-2 the sweep held the whole day while any of its decisions was
  pending. See `docs/attendance-api.md` §2.2, §2.4, §4.6.
- **`trial` is a label, not a type.** `trial: true` means the day falls inside the vacancy's trial window.
  Whether the money is payable is the `status` (§4): `HELD` while an unpaid trial is not yet passed.
- **Deductions only on the day credit of a worked day** — never on an Extra Pay credit and never on a Salary
  week-off (plan §18 AI-9). So an `OVERTIME` or `WEEK_OFF_WORK` credit always has `totalDeductionsApplied: 0`.
  A `CORRECTION` credit takes and refunds no deductions either (since step 2a-2, plan §18 AS-21): when a correction
  leaves the day's deductions over the walls, `DEDUCTION_OVER_WALL` asks for a settlement by hand (§6.3). Nor does a
  `MONTH_END_ADJUSTMENT` (since step 2b).
- **Extra Pay credits are never split** into Basic/HRA/...: their earning lines are the event's own Extra Pay
  items, plus the Extra Pay part of any Included benefit whose base holds that Extra Pay. An overtime credit gets
  no 50% add-back (plan §18 N, AG).
- **`overtimeMinutes`** is set on every `OVERTIME` credit and on no other (a database CHECK; null fields are left
  out of the JSON).
- **No new credit types are invented by the frontend:** filter and badge only the values above.

`vacancyApplicationId` + `creditDate` + `creditType` together form this row's idempotency/uniqueness key (DB
unique index `uq_payroll_credit_app_date_type`) — a day credit, its `WEEK_OFF_WORK` and its `OVERTIME` sibling
for the same date are separate rows, each unique, so neither running the sweep again nor a day reaching payroll
from both the background credit and the sweep ever pays a day twice. **Since `V83`** that index is partial
(`WHERE credit_type <> 'CORRECTION'`): every original still has one credit per type and date, and a day can have
any number of `CORRECTION` credits (plan §18 AS-25). Theirs is `payrollCorrectionId` + `correctsCreditId`
(`uq_payroll_credit_correction_original`): one correction corrects each credit of its day at most once. One
approved request makes at most one correction (`payroll_correction.attendance_approval_id` is unique), so an
approval repeated or retried never posts twice (AS-8). **Since `V85`** a late notice's arrears header is unique per
notice, assignment and day (`uq_payroll_correction_late_notice_day`), so a re-run, or two runs at once, post a day
once (AT-6). **Since `V86`** the index also leaves out `MONTH_END_ADJUSTMENT` (`WHERE credit_type NOT IN
('CORRECTION', 'MONTH_END_ADJUSTMENT')`, same name), as a month's adjustment and its difference rows share one date.
Theirs is the adjustment's number within its assignment and work month (`adjustment_seq`: 1, then 2, 3, … for the
difference rows; not shown in the API), unique per assignment, month and number
(`uq_payroll_credit_adjustment_seq`), so two checks of one month that miss each other can't both post a difference.

**When payroll checks a month's adjustment** (since step 2b, plan §18 AU): only once the month's employed days have
ended (the shift of its last employed day is over), at each of these moments. The `trigger` on the credit detail
(§6.1) says which one posted a row.
- **The payroll walk** (every night at 01:00, or "retry now", `docs/attendance-api.md` §4.6), right after it walks
  the month's last employed day and before that day can count as settled (`WALK`; `CHECK` in the walk's check pass
  before it settles an assignment).
- **An approved attendance correction** of a day of the month (`CORRECTION`), **an Earned Leave draw** for a past
  day of it (`EL_DRAW`), and **a day of the ended month credited late** by its own background credit
  (`DAY_CREDITED`): each in the background, moments after the change commits.

Each check works the month out from scratch and posts only the difference from what the month's earlier
adjustments (not forfeited) posted, so running it again posts nothing. With Calendar Month days and nothing posted
for the month, payroll stops before reading anything, so step 2b can never refuse or block anything in Calendar mode.

**The safety check.** Before posting, payroll makes sure no date that attendance counts as an unpaid absence still
has a paying Salary day. If one does, it refuses and saves nothing, with the message `The month-end adjustment for
{MMMM yyyy} can't be worked out: attendance says {d MMM yyyy, …} {was an unpaid absence|were unpaid absences}, but
payroll still pays a Salary day for {it|them}. Correct the day first.`, e.g. "The month-end adjustment for October
2026 can't be worked out: attendance says 30 Oct 2026 was an unpaid absence, but payroll still pays a Salary day
for it. Correct the day first." It is **never an error response** of the endpoints in this document, nor of the
attendance correction and leave endpoints, which have already answered:
- On the walk, that assignment's walk stops at the month's last employed day: the message is in "retry now"'s
  `problems[]` (`{vacancyApplicationId, message}`, `docs/attendance-api.md` §4.6) and in the server log, and the
  next walk tries again (the day stays unsettled until then).
- On a background check, the check fails (logged as a warning) and the outbox resends it 15 to 30 minutes later,
  then less and less often (about 8 tries), after which it is dead-lettered.

In practice it should never happen, as attendance and payroll are kept in step; it is there so a bug can't
compound. A refusal of the same kind, for a saved credit whose salary or Month days can't be read, says `The
month-end adjustment for {MMMM yyyy} can't be worked out: the {credit type} credit of {dd-MMM-yyyy} didn't save a
usable salary or Month days. Nothing was posted.` and shows the same way.

**Worth knowing** (the limits of step 2b):
- A month released before the walk has checked its end gets its adjustment in the next month (the money is right,
  a month late): after "Release last month" pressed between 00:00 and the walk on the 1st, a night shift that ends
  after the walk, or a walk that fails (or a refused posting) on billing day. Run "retry now" before a manual
  release on the 1st or 2nd.
- Two assignments of one worker in the same work month each get their own adjustment; on the worker's pay slip
  they share the month's entry (§6.5).
- A month with no Salary day credit at all (every day unpaid, on a vacancy with no week-off) has no saved salary,
  so nothing is posted, even where N above the month's days would pay something (Open Questions item 20).
- Since step 2f a company festival is a paid day off for a Salary worker (§6.16): it is never an absence, so it is
  never cut, in Fixed mode or otherwise.
- Months walked before step 2b get no adjustment unless a later check covers them (with the default Calendar, none
  is expected).

---

## 6. Endpoints

### 6.1 Credits (read-only) — `/api/v1/admin/payroll/credits`

`AdminPayrollCreditController` is deliberately **read-only**: there is no create/update/delete endpoint
here. A credit is only ever produced by payroll's credit writer — in the background as each attendance day
becomes final (since step 1h-3), and by the attendance module's sweep, which the nightly job runs every night at
01:00 (since step 1h-4) and an admin can run sooner with "retry now" (a different controller,
`AdminPayrollSweepController.sweep`) — and only moved on by the trial's release or forfeit, the month's release
(§6.4) and the release at the worker's exit (§4). Since step 2a-2 an approved attendance correction also adds
credits: new `CORRECTION` credits that carry the pay difference of a day already credited (§5); a saved credit's
amounts never change. Since step 2b payroll also adds a `MONTH_END_ADJUSTMENT` credit at the end of a Salary month
when Month days is set to Fixed (§5). This is the per-credit
audit trail behind every report in §6.5 — this table "grows without bound over time (one row per worked day
per assignment)", per the service's own comment, so pagination here is a genuine scalability control.

**List and detail use two DTOs** (changed in step 1f): the list returns `PayrollCreditResponse` — the credit's
header only, no extra query per row (the table grows by several rows per worker per day). `GET /{id}` returns
`PayrollCreditDetailResponse` — the same header plus the lines that explain it, read with one query per line
table. Never call the detail once per list row; open it when the admin clicks a credit.

#### `GET /`
**Permission:** `payroll.view_credits`

Request — all query params optional except pagination:

| Param | Type | Notes |
|---|---|---|
| `companyId` | UUID | |
| `workerId` | UUID | |
| `vacancyApplicationId` | UUID | |
| `creditTypes` | `Set<CreditType>` | repeatable, multiselect (§5). `TRIAL` / `FESTIVAL` no longer exist → 400 `VALIDATION_ERROR`. `CORRECTION` lists the correction credits (since step 2a-2); the corrections list (§6.13) shows them per correction. `MONTH_END_ADJUSTMENT` (since step 2b) lists the Fixed-mode month-end adjustments: one per Salary assignment and month, plus a difference row per later change |
| `statuses` | `Set<PayrollCreditStatus>` | repeatable, multiselect (§4): `HELD`, `PENDING`, `RELEASED`, `FORFEITED` since step 1i. The old `OPEN`, `EARNINGS_CLOSED` and `PENDING_WALLET_CREDIT` → 400 `VALIDATION_ERROR` |
| `trial` | boolean | **New in step 1f.** `true` = only credits inside a trial window, `false` = only the others, absent = both. (Replaces filtering on the old `TRIAL` type.) |
| `creditDateFrom` | ISO-8601 date | first work date to include |
| `creditDateTo` | ISO-8601 date | last work date to include |
| `payrollMonth` | `yyyy-MM` | **New in step 1h-3.** Only the credits paid in that month (their `payrollMonth`), whatever their work date. Combinable with `creditDateFrom` / `creditDateTo`, which filter the work date |
| `toppedUp` | boolean | **New in step 2g.** `true` = only credits with a minimum-wage top-up above zero (`minWageTopUp` > 0), `false` = only the others, absent = both. With `payrollMonth` and `vacancyApplicationId` it lists one worker's topped-up credits; the list is per credit (a corrected day shows each credit), so it won't match a minimum-wage report row's counts (§6.5) |
| `belowMinimumWage` | boolean | **New in step 2g.** `true` = only Piece Rate days below the minimum wage with no top-up (the Piece Rate top-up switch was Off), `false` = only the others, absent = both |
| `page`, `size`, `sort` | standard Pageable | default sort `creditDate,DESC`. Allowed `sort` values: `creditDate`, `payrollMonth` (since step 1h-3), `creditType`, `status`, `netAmount`, `createdAt`. Default page size 100, max 500. |

Every filter is independently optional and AND-combined — an absent filter is simply never applied (not
"match nothing"); with every filter absent, the query is genuinely unfiltered.

> **Date range (fixed in step 1f):** `creditDateFrom` and `creditDateTo` now work on their own too — only
> `creditDateFrom` = from that date on, only `creditDateTo` = up to that date, both = between them (inclusive).
> Before step 1f a lone date was silently ignored. They filter the work date (`creditDate`); to list what is paid
> in a month, use `payrollMonth` (since step 1h-3).

> **Two dates per credit (since step 1h-3, plan §18 AP-2):** `creditDate` is the day worked and `payrollMonth`
> the month it is paid in (its pay slip, salary sheet, ECR/ESIC file and month close). They are the same month
> unless the company's work month was already fully closed when the credit was made (e.g. a day approved late)
> or released from `HELD` (a trial that passed late): then it is paid in the first later month that isn't fully
> closed. A credit made while its month is only earnings-closed, that is released (from the 1st to billing day),
> still counts in that month; since step 1i a Salary credit made then starts `RELEASED` (`MONTH_RELEASE`).

Response: `ApiResponse<PageResponse<PayrollCreditResponse>>`. Each row (`PayrollCreditResponse`, also used for
the payslip's `lineItems`):

| Field | Type | Notes |
|---|---|---|
| `id`, `vacancyApplicationId`, `workerId`, `companyId` | UUID | |
| `attendanceId` | UUID, omitted when empty | the attendance row the credit came from; **left out for a Salary week-off** (nobody checked in) — except the paid day off of a `WEEK_OFF` row (since step 1h-3, §5), which keeps that row's id — and, since step 2b, for a `MONTH_END_ADJUSTMENT` (a month line, not a day) |
| `creditDate` | date | the day worked (the work date): it picks the rates, minimum wage and settings; the earning calendar lists the credit on this date. A `MONTH_END_ADJUSTMENT` (since step 2b) is dated on the last employed day of the month it adjusts |
| `payrollMonth` | `yyyy-MM` | **New in step 1h-3.** The month the credit is paid in: its pay slip, salary sheet, ECR/ESIC file and month close. Normally the work month; a credit made, or released from `HELD`, after the company's work month was fully closed is paid in the first later month that isn't fully closed |
| `creditType` | `CreditType` | §5 |
| `vacancyType` | `SALARY` / `DAILY` / `HOURLY` / `PIECE_RATE` | **New in step 1i.** The vacancy type the credit was paid under, fixed when the credit is written. Only Salary pay waits (`PENDING`) for its month's release or the worker's exit; the other types are `RELEASED` at once |
| `trial` | boolean | the day is inside the vacancy's trial window (a label — payability is `status`). A `MONTH_END_ADJUSTMENT` (since step 2b) is marked when it is held with the month's undecided unpaid-trial days (released or forfeited with them) |
| `status` | `PayrollCreditStatus` | the money state (§4): `HELD`, `PENDING`, `RELEASED` or `FORFEITED` since step 1i |
| `grossAmount` | decimal, 6dp | every earning line added up (was `grossEarning`) |
| `workerStatutoryTotal` | decimal, 6dp | the worker's statutory lines (Employee PF, Employee ESIC) |
| `companyStatutoryTotal` | decimal, 6dp | the company's statutory lines (Employer EPF, EPS, EDLI, Admin Charges, Employer ESIC, Gratuity) — billed on top of the wage, never taken from the worker |
| `fundTotal` | decimal, 6dp | the part of the gross paid into a fund instead of the wallet (a Benefit set to "Into the fund": by default Salary Bonus and EL; Daily/Hourly/Piece Rate Bonus and EL are paid with each credit, so `0` there) |
| `totalDeductionsApplied` | decimal, 6dp | what the deduction walls let through (§6.2); `0` on every credit except the day credit of a worked day |
| `netAmount` | decimal, 6dp | to the wallet: `grossAmount − workerStatutoryTotal − fundTotal − totalDeductionsApplied` (exact; can be negative → `NEGATIVE_NET` anomaly; a `CORRECTION` credit's net is a signed change and never raises it, §6.3, and neither does a `MONTH_END_ADJUSTMENT`'s, since step 2b) |
| `minWageTopUp` | decimal, 6dp | what the engine added to reach the minimum wage — **already inside the earning lines**, never add it again |
| `belowMinimumWage` | boolean | a Piece Rate day below the minimum wage with no top-up (the Piece Rate top-up switch was Off). Always `false` on a topped-up day: see `minWageTopUp` *(described wrongly as "earned less than the minimum wage before the top-up" until step 2g)* |
| `overtimeMinutes` | int, omitted when empty | only on `OVERTIME` credits: the minutes paid |
| `releaseKind` | `AT_ONCE` / `MONTH_RELEASE` / `EXIT`, omitted when empty | **New in step 1i.** Why a `RELEASED` credit was released (§4): `AT_ONCE` (Daily, Hourly or Piece Rate pay, released when credited), `MONTH_RELEASE` (Salary pay, released with its payroll month) or `EXIT` (Salary pay, released at the worker's exit). Only on a `RELEASED` credit |
| `releasedAt` | timestamp, omitted when empty | **New in step 1i.** When the credit was released. Only on a `RELEASED` credit. (For credits released from `HELD` before `V82` it is approximate: the credit's creation time) |
| `correctsCreditId` | UUID, omitted when empty | **Filled since step 2a-2.** Only on a `CORRECTION` credit: the credit it corrects (always an original credit, never another correction); left out on every other type |
| `createdAt` | timestamp | |

`payrollMonthCloseId` was removed in step 1i: a credit's company and `payrollMonth` name its month close (§6.4).

**A `CORRECTION` row** (since step 2a-2, §5): `grossAmount`, `workerStatutoryTotal`, `companyStatutoryTotal`,
`fundTotal`, `netAmount` and `minWageTopUp` are signed changes to the credit it corrects; `totalDeductionsApplied`
is always `0`; `attendanceId`, `creditDate`, `trial` and `vacancyType` are the corrected credit's;
`belowMinimumWage` says whether the corrected day is a Piece Rate day below the minimum wage with no top-up;
`overtimeMinutes` is left out, also on the correction of an `OVERTIME` credit. Its `payrollMonth` can be later than
the corrected credit's (§6.4) and its `status` follows §4. The detail below shows the chain.

**A `MONTH_END_ADJUSTMENT` row** (since step 2b, §5): `creditDate` is the last employed day of the month it adjusts
(the month's last day, or the leaving day) and `attendanceId` is left out; `vacancyType` is `SALARY`;
`grossAmount` = `netAmount`, either sign, never 0; `workerStatutoryTotal`, `companyStatutoryTotal`, `fundTotal`,
`totalDeductionsApplied` and `minWageTopUp` are `0` and `belowMinimumWage` is `false`; `overtimeMinutes` and
`correctsCreditId` are left out. Its `payrollMonth` is the month it adjusts unless that month was already released
(then the first later month that isn't), and its `status` follows §4. A month can have several rows: the first, then
a difference row per later change. The detail example below shows one in full.

Example list row — plan Example 1, a Daily ₹1,000 vacancy (8 paid hours), one worked day with a ₹50 Food
deduction, released when it was credited. Empty fields are left out of the JSON (the API omits nulls everywhere):

```json
{
  "id": "6dcc7439-6fe3-5457-8579-ac53ef8c03fd",
  "vacancyApplicationId": "a1111111-1111-4111-8111-111111111111",
  "workerId": "2f3e4d5c-6b7a-4c8d-9e0f-1a2b3c4d5e6f",
  "companyId": "3c4d5e6f-7a8b-4c9d-8e0f-1a2b3c4d5e6f",
  "attendanceId": "b2222222-2222-4222-8222-222222222222",
  "creditDate": "2026-10-05",
  "payrollMonth": "2026-10",
  "creditType": "DAY",
  "vacancyType": "DAILY",
  "trial": false,
  "status": "RELEASED",
  "grossAmount": 1000.000000,
  "workerStatutoryTotal": 63.750000,
  "companyStatutoryTotal": 105.300000,
  "fundTotal": 0.000000,
  "totalDeductionsApplied": 50.000000,
  "netAmount": 886.250000,
  "minWageTopUp": 0.000000,
  "belowMinimumWage": false,
  "releaseKind": "AT_ONCE",
  "releasedAt": "2026-10-06T04:30:00Z",
  "createdAt": "2026-10-06T04:30:00Z"
}
```

The same day's approved overtime hour is a second row: `"creditType": "OVERTIME"`, `"overtimeMinutes": 60`,
`"grossAmount": 125.000000` (Basic ₹500 ÷ 8 h × 2), every statutory total `0.000000` (overtime is outside the
statutory base), `"totalDeductionsApplied": 0.000000`, `"netAmount": 125.000000`, also `RELEASED` (`AT_ONCE`).

On a Salary vacancy the same kind of row reads `"creditType": "SALARY_DAY"`, `"vacancyType": "SALARY"` and
`"status": "PENDING"`, with no `releaseKind` or `releasedAt`, until its month is released (then `RELEASED`,
`"releaseKind": "MONTH_RELEASE"`) or the worker leaves (`"releaseKind": "EXIT"`).

Errors (beyond the cross-cutting set in §1): none beyond `VALIDATION_ERROR` (bad sort field, or a query
param that fails type conversion — a malformed UUID, an unrecognized `CreditType`/`PayrollCreditStatus`
token such as the removed `TRIAL` or `OPEN`, a `trial` value that is not `true`/`false`, a non-ISO-8601 date, or a
`payrollMonth` that isn't `yyyy-MM`).

#### `GET /{id}`
**Permission:** `payroll.view_credits` — the **identical** code as list; there is no separate, finer-grained
permission for "get one" vs "list".

Request: path variable `id` (UUID).

Response: `ApiResponse<PayrollCreditDetailResponse>` — every list-row field above, plus (the five step 2a-2 fields
come right after `createdAt`, in this order):

| Field | Shape | Notes |
|---|---|---|
| `payrollCorrectionId` | UUID, omitted when empty | **New in step 2a-2.** Only on a `CORRECTION` credit: the correction it was posted under (its row on the corrections list, §6.13) |
| `toRecover` | boolean, always present | **New in step 2a-2.** `true` for a `RELEASED` correction whose net is below zero: pay already released that is owed back (§4). **Since step 2b** also for a `RELEASED` `MONTH_END_ADJUSTMENT` whose net is below zero, but only when some of its month's Salary day pay was released before it was (a leaver's adjustment posted after the exit, or a difference paid after its month's release); one released together with the month's Salary days was netted there, so it is `false` (§4). It is already inside the released totals, so since wallet v1 it lowers what the worker can withdraw (`docs/wallet-api.md`). Always `false` for every other credit |
| `correction` | `{id, source, attendanceApprovalId, statutoryCategoryVersionId, reason, changeSummary, requestedByAdminId, requestedBy, approvedByAdminId, approvedBy, selfApproved, postedAt}`, omitted when empty | **New in step 2a-2; `source` and `statutoryCategoryVersionId` new in step 2a-3.** `source` = `ATTENDANCE` (an approved attendance correction) or `LATE_NOTICE` (a late government notice's arrears, posted by payroll itself, §6.14). A `LATE_NOTICE` record has `statutoryCategoryVersionId` (the notice), `reason` = "Late government notice ({category} from {dd-MMM-yyyy}): {the notice's reason}" and `changeSummary` = the rate changes, e.g. "Arrears: Employee ESIC 0.75% → 1.00% from 01-Apr-2026"; it has no approval, maker or checker, so `attendanceApprovalId` and the four admin fields are left out and `selfApproved` is false. An `ATTENDANCE` record is the approval record, as follows. `id` = `payrollCorrectionId`; `attendanceApprovalId` = the attendance correction request that was approved (`docs/attendance-api.md`); `reason` as the maker wrote it; `changeSummary` = what changed, times in India time (e.g. "Marked absent (was 09:00–18:00)" or "Check-out 17:00 → 18:00; overtime 0 → 60 min"), left out when empty; the maker (`requestedByAdminId`, `requestedBy`) and the checker (`approvedByAdminId`, `approvedBy`; the maker again for a self-approval), each name as `{id, name, userType}` ("Unknown admin" when that admin is no longer found); `selfApproved` = the maker approved it when submitting; `postedAt` = when payroll posted it |
| `original` | `{id, creditType, creditDate, payrollMonth, status, grossAmount, netAmount}`, omitted when empty | **New in step 2a-2.** Only on a `CORRECTION` credit: the credit it corrects, with its own status and amounts |
| `corrections[]` | `{id, payrollCorrectionId, payrollMonth, status, grossAmount, netAmount, toRecover, createdAt}` | **New in step 2a-2.** On every credit except a `CORRECTION` (left out there): the corrections posted against it, in any status, oldest first; an empty list when none. Each amount is a signed change (6dp); the credit's own amounts never change. Open one with `GET /{id}` for its lines. Always an empty list on a `MONTH_END_ADJUSTMENT` (since step 2b: a later change to the month posts a new difference row instead) |
| `versions` | `{vacancyPayStructureId, payStructureVersionId, payStructureVersionNo, minimumWageRateId}` | the rule versions this credit used (spec §0.2: every amount can be explained later); a `CORRECTION` credit's are the corrected credit's; a `MONTH_END_ADJUSTMENT`'s (since step 2b) are those of the month's latest Salary day credit |
| `earnings[]` | `{payComponentId, name, payslipName, kind, section, lineKind, insidePayRate, extraPayPart, goesTo, amount}` | one line per Pay Structure component paid, in screen order (section, then the version's order). Names are the credit's own Pay Structure version's. `section` = `PAY_RATE_BREAKUP` / `BENEFITS` / `EXTRA_PAY`; `lineKind` = `COMPONENT` (a component the engine paid) or, on a `CORRECTION` credit, `ARREARS` (since step 2a-2: the change on that component, either sign), or, since step 2b, `MONTH_END_ADJUSTMENT`: the one line of a `MONTH_END_ADJUSTMENT` credit, with no component (`payComponentId`, `name`, `payslipName` and `kind` are left out), `section` `PAY_RATE_BREAKUP`, `insidePayRate` `true`, `extraPayPart` `false`, to the `WALLET`, either sign; `insidePayRate` = part of the pay rate (e.g. Included Bonus) vs paid on top; `extraPayPart` = the Extra Pay part of a component, on an Extra Pay credit; `goesTo` = `WALLET`, or `FUND` for a Benefit paid into its fund (which fund = the component `kind`) |
| `statutory[]` | `{statutoryComponentId, statutoryComponentRateId, categoryCode, name, lineKind, paidBy, reportField, ratePercent, baseAmount, amount, note}` | one line per statutory row worked out, sorted by category, worker before company, then name. `name`, `reportField` and `ratePercent` come from the rate row used (it never changes once in force). `baseAmount` = the wages the rate was applied to. A ₹0 line is kept when its `note` explains it (e.g. "capped: ₹1,800 already this month (all companies), max ₹1,800 a month", "worker is 58+: moved to Employer EPF"); rows with no base, no amount and no note are not saved. `note` is left out when empty. **`lineKind` is new in step 2a-2:** `CALCULATED` (worked out by the engine: every line of an original credit, never negative) or `CORRECTION` (a correction's change on that statutory row, either sign; its `baseAmount` is the change in the base; when the wage ceiling cut part of an increase, its `note` says how much wasn't deducted and why, e.g. "₹20.00 not deducted: the worker's Employee PF for December 2026 is at its ceiling (₹1,800.00 a month)"). **Since step 2a-3** also `ARREARS`: a late government notice's rate change on that row (plan §18 AT-3), either sign; `baseAmount` is always 0 (arrears pay no new wages), `amount` = the saved base × (new rate − old rate) ÷ 100, the rate row and `ratePercent` are the notice's, and the `note` shows the working, e.g. "Arrears: ₹500.00 × (1.00% − 0.75%), late government notice of 20-May-2026" (a ceiling cut's note follows after "; "). Always empty on a `MONTH_END_ADJUSTMENT` (since step 2b, for now: Open Questions item 20) |
| `deductions[]` | `{deductionId, deductionTypeId, deductionTypeName, amount, recurring, reason}` | what each worker deduction actually took from this credit after the walls (stored per credit since `V66`); `reason` is left out when empty. Always empty on a `CORRECTION` credit and on a `MONTH_END_ADJUSTMENT` |
| `monthEndAdjustment` | `{workMonth, trigger, salary, daysInMonth, fixedDays, absenceDivisor, employedDays, unpaidAbsenceDates, paidLeaveDates, waitingDates, paidSalary, formulaAdjustment, floorApplied, target, postedBefore, difference}`, omitted when empty | **New in step 2b.** Only on a `MONTH_END_ADJUSTMENT` credit: how its amount was worked out, from the month's facts to the formula's figure, the floor at what was paid, the target, what earlier adjustments posted and this credit's difference (field by field after the example below). Read from the credit's saved snapshot, so it costs no query. Left out on every other credit; also left out (with a warning in the server log) if the snapshot can't be read as an adjustment's, while the raw `snapshot` is still shown |
| `snapshot` | JSON object | the settings and facts the engine used, saved with the credit: `settings`, `monthDays`, `facts` (pay rate, hours of one whole shift, units, days in month, night shift, minimum daily wage, worker age, date of birth missing, overtime hours, already this month, trial flags; since step 1h `minutesInShift`, the worked day's minutes present inside the shift, and `share`, the share of the shift the credit paid: 1 for a whole day, a paid day off and every overtime credit), `statutoryVersions`, `eligibility`, `structureNotes`. For support/audit screens; show it as read-only JSON, don't build business logic on its inner keys. A `CORRECTION` credit's snapshot (since step 2a-2) has its own shape: `originalCreditId`, the corrected day (`dayKind`, `checkInAt`, `checkOutAt`, `minutesInShift`, `overtimeMinutes`, `unitsCompleted`, `weekOffWorkPayable`), `targetFacts` (empty when the corrected day no longer pays that type), `statutoryVersions`, `limitedChange` and `runningTotalShortfall`. An arrears correction's (since step 2a-3) has no day facts and no `targetFacts`: `originalCreditId`, `statutoryVersions` (the versions the day is now priced under, the notice's in place of the one it replaced), `limitedChange` and `runningTotalShortfall`. A `MONTH_END_ADJUSTMENT`'s (since step 2b) holds the month's facts and every step of its arithmetic instead, which `monthEndAdjustment` shows: `kind` (`MONTH_END_ADJUSTMENT`), `workMonth`, `trigger`, `salary`, `salarySource` (`LATEST_SALARY_DAY`, or `FIRST_ADJUSTMENT` on a difference row, which keeps the month's first salary), `salaryCreditId` (the credit the salary was read from), `daysInMonth`, `fixedDays`, `absenceDivisor`, `firstDay` and `lastDay` (the month's employed window), `employedDays`, `unpaidAbsenceDates`, `paidLeaveDates`, `waitingDates`, `paidSalary`, `formulaAdjustment`, `floorApplied`, `target`, `postedBefore` and `difference` |

Example `GET /{id}` for the Example 1 day credit above (the list-row fields are shortened to `...`;
fictional ids):

```json
{
  "success": true,
  "data": {
    "id": "6dcc7439-6fe3-5457-8579-ac53ef8c03fd",
    "...": "every list-row field, as in the example above",
    "toRecover": false,
    "corrections": [],
    "versions": {
      "vacancyPayStructureId": "5a6b7c8d-1e2f-4a3b-9c4d-5e6f7a8b9c0d",
      "payStructureVersionId": "6b7c8d9e-2f3a-4b4c-8d5e-6f7a8b9c0d1e",
      "payStructureVersionNo": 1,
      "minimumWageRateId": "7c8d9e0f-3a4b-4c5d-9e6f-7a8b9c0d1e2f"
    },
    "earnings": [
      {"payComponentId": "c0000001-0000-4000-8000-000000000001", "name": "Basic Pay", "payslipName": "Basic", "kind": "BASIC_PAY", "section": "PAY_RATE_BREAKUP", "lineKind": "COMPONENT", "insidePayRate": true, "extraPayPart": false, "goesTo": "WALLET", "amount": 500.000000},
      {"payComponentId": "c0000001-0000-4000-8000-000000000002", "name": "House Rent Allowance", "payslipName": "HRA", "kind": "ALLOWANCE", "section": "PAY_RATE_BREAKUP", "lineKind": "COMPONENT", "insidePayRate": true, "extraPayPart": false, "goesTo": "WALLET", "amount": 250.000000},
      {"payComponentId": "c0000001-0000-4000-8000-000000000003", "name": "Conveyance Allowance", "payslipName": "Conveyance", "kind": "BALANCE_OF_PAY_RATE", "section": "PAY_RATE_BREAKUP", "lineKind": "COMPONENT", "insidePayRate": true, "extraPayPart": false, "goesTo": "WALLET", "amount": 183.350000},
      {"payComponentId": "c0000001-0000-4000-8000-000000000004", "name": "Bonus", "payslipName": "Advance bonus", "kind": "STATUTORY_BONUS", "section": "BENEFITS", "lineKind": "COMPONENT", "insidePayRate": true, "extraPayPart": false, "goesTo": "WALLET", "amount": 41.650000},
      {"payComponentId": "c0000001-0000-4000-8000-000000000005", "name": "Earned Leave", "payslipName": "EL", "kind": "EARNED_LEAVE", "section": "BENEFITS", "lineKind": "COMPONENT", "insidePayRate": true, "extraPayPart": false, "goesTo": "WALLET", "amount": 25.000000}
    ],
    "statutory": [
      {"statutoryComponentId": "d0000001-0000-4000-8000-000000000001", "statutoryComponentRateId": "e0000001-0000-4000-8000-000000000001", "categoryCode": "EPF", "name": "Employee PF", "lineKind": "CALCULATED", "paidBy": "WORKER", "reportField": "ECR: employee share", "ratePercent": 12.0000, "baseAmount": 500.000000, "amount": 60.000000},
      {"statutoryComponentId": "d0000001-0000-4000-8000-000000000005", "statutoryComponentRateId": "e0000001-0000-4000-8000-000000000005", "categoryCode": "EPF", "name": "Admin Charges", "lineKind": "CALCULATED", "paidBy": "COMPANY", "reportField": "ECR: admin charges", "ratePercent": 0.5000, "baseAmount": 500.000000, "amount": 2.500000},
      {"statutoryComponentId": "d0000001-0000-4000-8000-000000000004", "statutoryComponentRateId": "e0000001-0000-4000-8000-000000000004", "categoryCode": "EPF", "name": "EDLI", "lineKind": "CALCULATED", "paidBy": "COMPANY", "reportField": "ECR: EDLI", "ratePercent": 0.5000, "baseAmount": 500.000000, "amount": 2.500000},
      {"statutoryComponentId": "d0000001-0000-4000-8000-000000000002", "statutoryComponentRateId": "e0000001-0000-4000-8000-000000000002", "categoryCode": "EPF", "name": "Employer EPF", "lineKind": "CALCULATED", "paidBy": "COMPANY", "reportField": "ECR: employer EPF", "ratePercent": 3.6700, "baseAmount": 500.000000, "amount": 18.350000},
      {"statutoryComponentId": "d0000001-0000-4000-8000-000000000003", "statutoryComponentRateId": "e0000001-0000-4000-8000-000000000003", "categoryCode": "EPF", "name": "Employer EPS", "lineKind": "CALCULATED", "paidBy": "COMPANY", "reportField": "ECR: EPS", "ratePercent": 8.3300, "baseAmount": 500.000000, "amount": 41.650000},
      {"statutoryComponentId": "d0000001-0000-4000-8000-000000000006", "statutoryComponentRateId": "e0000001-0000-4000-8000-000000000006", "categoryCode": "ESIC", "name": "Employee ESIC", "lineKind": "CALCULATED", "paidBy": "WORKER", "reportField": "ESIC file: IP share", "ratePercent": 0.7500, "baseAmount": 500.000000, "amount": 3.750000},
      {"statutoryComponentId": "d0000001-0000-4000-8000-000000000007", "statutoryComponentRateId": "e0000001-0000-4000-8000-000000000007", "categoryCode": "ESIC", "name": "Employer ESIC", "lineKind": "CALCULATED", "paidBy": "COMPANY", "reportField": "ESIC file: employer share", "ratePercent": 3.2500, "baseAmount": 500.000000, "amount": 16.250000},
      {"statutoryComponentId": "d0000001-0000-4000-8000-000000000008", "statutoryComponentRateId": "e0000001-0000-4000-8000-000000000008", "categoryCode": "GRATUITY", "name": "Gratuity", "lineKind": "CALCULATED", "paidBy": "COMPANY", "reportField": "Gratuity pool", "ratePercent": 4.8100, "baseAmount": 500.000000, "amount": 24.050000}
    ],
    "deductions": [
      {"deductionId": "91be1373-7e04-5446-9763-40bb55a8e2d3", "deductionTypeId": "83126812-9aa0-4c77-b80e-9551e49cd45f", "deductionTypeName": "Food", "amount": 50.000000, "recurring": true, "reason": "Site canteen"}
    ],
    "snapshot": {
      "settings": {"salaryPayout": "INTO_FUND", "otherPayout": "WITH_EACH_CREDIT", "...": "..."},
      "monthDays": {"mode": "CALENDAR"},
      "facts": {"daysInMonth": 31, "workedShifts": 1, "nightShift": false, "dateOfBirthMissing": false, "inTrialWindow": false, "...": "..."},
      "statutoryVersions": ["..."],
      "eligibility": ["..."],
      "structureNotes": []
    }
  }
}
```

Reading it: worker statutory `60.00 + 3.75 = 63.75`, company statutory `105.30`, wallet `1,000 − 63.75 = 936.25`,
minus the ₹50 Food deduction = net `886.25` — the backend sends all of these; the frontend only displays them.
The `snapshot` contents above are abbreviated (`"..."`); the real object holds every value listed in the table.

**Example: a `CORRECTION` credit** (since step 2a-2). On 10 Dec 2026 an admin marked the Example 1 day (5 Oct
2026, a manual entry: a day with a face-verified punch can't be marked absent) absent, and a second admin approved
it. October was already released, so the correction is paid in December 2026 (§6.4). Daily pay is released at
once, so it starts `RELEASED`, and with a net below zero it is "to recover" (§4). It takes back the whole day:
every line is the negative of the original's. The ₹50 Food deduction isn't refunded, so this credit also raised
`DEDUCTION_OVER_WALL` (§6.3). The day's overtime credit got a second `CORRECTION` credit under the same correction
(−₹125.00). Fictional ids and names:

```json
{
  "success": true,
  "data": {
    "id": "1f0e9d8c-7b6a-4c5d-8e4f-3a2b1c0d9e8f",
    "vacancyApplicationId": "a1111111-1111-4111-8111-111111111111",
    "workerId": "2f3e4d5c-6b7a-4c8d-9e0f-1a2b3c4d5e6f",
    "companyId": "3c4d5e6f-7a8b-4c9d-8e0f-1a2b3c4d5e6f",
    "attendanceId": "b2222222-2222-4222-8222-222222222222",
    "creditDate": "2026-10-05",
    "payrollMonth": "2026-12",
    "creditType": "CORRECTION",
    "vacancyType": "DAILY",
    "trial": false,
    "status": "RELEASED",
    "grossAmount": -1000.000000,
    "workerStatutoryTotal": -63.750000,
    "companyStatutoryTotal": -105.300000,
    "fundTotal": 0.000000,
    "totalDeductionsApplied": 0.000000,
    "netAmount": -936.250000,
    "minWageTopUp": 0.000000,
    "belowMinimumWage": false,
    "releaseKind": "AT_ONCE",
    "releasedAt": "2026-12-10T06:15:00Z",
    "correctsCreditId": "6dcc7439-6fe3-5457-8579-ac53ef8c03fd",
    "createdAt": "2026-12-10T06:15:00Z",
    "payrollCorrectionId": "8f1e2d3c-4b5a-4c6d-9e7f-0a1b2c3d4e5f",
    "toRecover": true,
    "correction": {
      "id": "8f1e2d3c-4b5a-4c6d-9e7f-0a1b2c3d4e5f",
      "source": "ATTENDANCE",
      "attendanceApprovalId": "4d5e6f7a-8b9c-4d0e-9f1a-2b3c4d5e6f7a",
      "reason": "Manual entry made for the wrong day; the worker didn't work on 5 Oct",
      "changeSummary": "Marked absent (was 09:00–18:00)",
      "requestedByAdminId": "5e6f7a8b-9c0d-4e1f-8a2b-3c4d5e6f7a8b",
      "requestedBy": {"id": "5e6f7a8b-9c0d-4e1f-8a2b-3c4d5e6f7a8b", "name": "Asha Verma", "userType": "ADMIN"},
      "approvedByAdminId": "6f7a8b9c-0d1e-4f2a-9b3c-4d5e6f7a8b9c",
      "approvedBy": {"id": "6f7a8b9c-0d1e-4f2a-9b3c-4d5e6f7a8b9c", "name": "Ravi Menon", "userType": "ADMIN"},
      "selfApproved": false,
      "postedAt": "2026-12-10T06:15:00Z"
    },
    "original": {
      "id": "6dcc7439-6fe3-5457-8579-ac53ef8c03fd",
      "creditType": "DAY",
      "creditDate": "2026-10-05",
      "payrollMonth": "2026-10",
      "status": "RELEASED",
      "grossAmount": 1000.000000,
      "netAmount": 886.250000
    },
    "versions": {
      "vacancyPayStructureId": "5a6b7c8d-1e2f-4a3b-9c4d-5e6f7a8b9c0d",
      "payStructureVersionId": "6b7c8d9e-2f3a-4b4c-8d5e-6f7a8b9c0d1e",
      "payStructureVersionNo": 1,
      "minimumWageRateId": "7c8d9e0f-3a4b-4c5d-9e6f-7a8b9c0d1e2f"
    },
    "earnings": [
      {"payComponentId": "c0000001-0000-4000-8000-000000000001", "name": "Basic Pay", "payslipName": "Basic", "kind": "BASIC_PAY", "section": "PAY_RATE_BREAKUP", "lineKind": "ARREARS", "insidePayRate": true, "extraPayPart": false, "goesTo": "WALLET", "amount": -500.000000},
      {"payComponentId": "c0000001-0000-4000-8000-000000000002", "name": "House Rent Allowance", "payslipName": "HRA", "kind": "ALLOWANCE", "section": "PAY_RATE_BREAKUP", "lineKind": "ARREARS", "insidePayRate": true, "extraPayPart": false, "goesTo": "WALLET", "amount": -250.000000},
      {"payComponentId": "c0000001-0000-4000-8000-000000000003", "name": "Conveyance Allowance", "payslipName": "Conveyance", "kind": "BALANCE_OF_PAY_RATE", "section": "PAY_RATE_BREAKUP", "lineKind": "ARREARS", "insidePayRate": true, "extraPayPart": false, "goesTo": "WALLET", "amount": -183.350000},
      {"payComponentId": "c0000001-0000-4000-8000-000000000004", "name": "Bonus", "payslipName": "Advance bonus", "kind": "STATUTORY_BONUS", "section": "BENEFITS", "lineKind": "ARREARS", "insidePayRate": true, "extraPayPart": false, "goesTo": "WALLET", "amount": -41.650000},
      {"payComponentId": "c0000001-0000-4000-8000-000000000005", "name": "Earned Leave", "payslipName": "EL", "kind": "EARNED_LEAVE", "section": "BENEFITS", "lineKind": "ARREARS", "insidePayRate": true, "extraPayPart": false, "goesTo": "WALLET", "amount": -25.000000}
    ],
    "statutory": [
      {"statutoryComponentId": "d0000001-0000-4000-8000-000000000001", "statutoryComponentRateId": "e0000001-0000-4000-8000-000000000001", "categoryCode": "EPF", "name": "Employee PF", "lineKind": "CORRECTION", "paidBy": "WORKER", "reportField": "ECR: employee share", "ratePercent": 12.0000, "baseAmount": -500.000000, "amount": -60.000000},
      {"statutoryComponentId": "d0000001-0000-4000-8000-000000000005", "statutoryComponentRateId": "e0000001-0000-4000-8000-000000000005", "categoryCode": "EPF", "name": "Admin Charges", "lineKind": "CORRECTION", "paidBy": "COMPANY", "reportField": "ECR: admin charges", "ratePercent": 0.5000, "baseAmount": -500.000000, "amount": -2.500000},
      {"statutoryComponentId": "d0000001-0000-4000-8000-000000000004", "statutoryComponentRateId": "e0000001-0000-4000-8000-000000000004", "categoryCode": "EPF", "name": "EDLI", "lineKind": "CORRECTION", "paidBy": "COMPANY", "reportField": "ECR: EDLI", "ratePercent": 0.5000, "baseAmount": -500.000000, "amount": -2.500000},
      {"statutoryComponentId": "d0000001-0000-4000-8000-000000000002", "statutoryComponentRateId": "e0000001-0000-4000-8000-000000000002", "categoryCode": "EPF", "name": "Employer EPF", "lineKind": "CORRECTION", "paidBy": "COMPANY", "reportField": "ECR: employer EPF", "ratePercent": 3.6700, "baseAmount": -500.000000, "amount": -18.350000},
      {"statutoryComponentId": "d0000001-0000-4000-8000-000000000003", "statutoryComponentRateId": "e0000001-0000-4000-8000-000000000003", "categoryCode": "EPF", "name": "Employer EPS", "lineKind": "CORRECTION", "paidBy": "COMPANY", "reportField": "ECR: EPS", "ratePercent": 8.3300, "baseAmount": -500.000000, "amount": -41.650000},
      {"statutoryComponentId": "d0000001-0000-4000-8000-000000000006", "statutoryComponentRateId": "e0000001-0000-4000-8000-000000000006", "categoryCode": "ESIC", "name": "Employee ESIC", "lineKind": "CORRECTION", "paidBy": "WORKER", "reportField": "ESIC file: IP share", "ratePercent": 0.7500, "baseAmount": -500.000000, "amount": -3.750000},
      {"statutoryComponentId": "d0000001-0000-4000-8000-000000000007", "statutoryComponentRateId": "e0000001-0000-4000-8000-000000000007", "categoryCode": "ESIC", "name": "Employer ESIC", "lineKind": "CORRECTION", "paidBy": "COMPANY", "reportField": "ESIC file: employer share", "ratePercent": 3.2500, "baseAmount": -500.000000, "amount": -16.250000},
      {"statutoryComponentId": "d0000001-0000-4000-8000-000000000008", "statutoryComponentRateId": "e0000001-0000-4000-8000-000000000008", "categoryCode": "GRATUITY", "name": "Gratuity", "lineKind": "CORRECTION", "paidBy": "COMPANY", "reportField": "Gratuity pool", "ratePercent": 4.8100, "baseAmount": -500.000000, "amount": -24.050000}
    ],
    "deductions": [],
    "snapshot": {"originalCreditId": "6dcc7439-6fe3-5457-8579-ac53ef8c03fd", "dayKind": "ABSENT", "...": "..."}
  }
}
```

Reading it: net = gross − worker statutory − fund total = −1,000 + 63.75 − 0 = −936.25 (a correction takes and
refunds no deductions, so the ₹50 stays taken). The backend sends all of these; the frontend only displays them.

The Example 1 day credit itself never changes; its detail now lists the correction:

```jsonc
{
  // ...every field as in the first example, then:
  "toRecover": false,
  "corrections": [
    {"id": "1f0e9d8c-7b6a-4c5d-8e4f-3a2b1c0d9e8f", "payrollCorrectionId": "8f1e2d3c-4b5a-4c6d-9e7f-0a1b2c3d4e5f", "payrollMonth": "2026-12", "status": "RELEASED", "grossAmount": -1000.000000, "netAmount": -936.250000, "toRecover": true, "createdAt": "2026-12-10T06:15:00Z"}
  ]
  // ...then versions, earnings, statutory, deductions and snapshot, unchanged
}
```

**An arrears credit** (since step 2a-3, plan Example 9, §6.14): a late notice saved on 20 May 2026 moves Employee
ESIC from 0.75% to 1.00% from 1 April 2026. A Daily credit of 10 Apr 2026 had an Employee ESIC base of ₹500.00.
April was already released, so its arrears go into May 2026, the first month that isn't, `RELEASED` at once like
any Daily correction; the employer rate didn't change, so there is no Employer ESIC line (fictional ids):

```json
{
  "success": true,
  "data": {
    "id": "0b1c2d3e-4f5a-4b6c-8d7e-9f0a1b2c3d4e",
    "vacancyApplicationId": "a1111111-1111-4111-8111-111111111111",
    "workerId": "2f3e4d5c-6b7a-4c8d-9e0f-1a2b3c4d5e6f",
    "companyId": "3c4d5e6f-7a8b-4c9d-8e0f-1a2b3c4d5e6f",
    "attendanceId": "c3333333-3333-4333-8333-333333333333",
    "creditDate": "2026-04-10",
    "payrollMonth": "2026-05",
    "creditType": "CORRECTION",
    "vacancyType": "DAILY",
    "trial": false,
    "status": "RELEASED",
    "grossAmount": 0.000000,
    "workerStatutoryTotal": 1.250000,
    "companyStatutoryTotal": 0.000000,
    "fundTotal": 0.000000,
    "totalDeductionsApplied": 0.000000,
    "netAmount": -1.250000,
    "minWageTopUp": 0.000000,
    "belowMinimumWage": false,
    "releaseKind": "AT_ONCE",
    "releasedAt": "2026-05-20T09:41:07Z",
    "correctsCreditId": "9e8d7c6b-5a4f-4e3d-8c2b-1a0f9e8d7c6b",
    "createdAt": "2026-05-20T09:41:07Z",
    "payrollCorrectionId": "4a5b6c7d-8e9f-4a0b-9c1d-2e3f4a5b6c7d",
    "toRecover": true,
    "correction": {
      "id": "4a5b6c7d-8e9f-4a0b-9c1d-2e3f4a5b6c7d",
      "source": "LATE_NOTICE",
      "statutoryCategoryVersionId": "5b6c7d8e-9f0a-4b1c-8d2e-3f4a5b6c7d8e",
      "reason": "Late government notice (ESIC from 01-Apr-2026): ESIC notification 4/2026: employee rate revised",
      "changeSummary": "Arrears: Employee ESIC 0.75% → 1.00% from 01-Apr-2026",
      "selfApproved": false,
      "postedAt": "2026-05-20T09:41:07Z"
    },
    "original": {
      "id": "9e8d7c6b-5a4f-4e3d-8c2b-1a0f9e8d7c6b",
      "creditType": "DAY",
      "creditDate": "2026-04-10",
      "payrollMonth": "2026-04",
      "status": "RELEASED",
      "grossAmount": 800.000000,
      "netAmount": 726.250000
    },
    "versions": {
      "vacancyPayStructureId": "5a6b7c8d-1e2f-4a3b-9c4d-5e6f7a8b9c0d",
      "payStructureVersionId": "6b7c8d9e-2f3a-4b4c-8d5e-6f7a8b9c0d1e",
      "payStructureVersionNo": 1,
      "minimumWageRateId": "7c8d9e0f-3a4b-4c5d-9e6f-7a8b9c0d1e2f"
    },
    "earnings": [],
    "statutory": [
      {"statutoryComponentId": "d0000001-0000-4000-8000-000000000006", "statutoryComponentRateId": "e0000002-0000-4000-8000-000000000006", "categoryCode": "ESIC", "name": "Employee ESIC", "lineKind": "ARREARS", "paidBy": "WORKER", "reportField": "ESIC file: IP share", "ratePercent": 1.0000, "baseAmount": 0.000000, "amount": 1.250000, "note": "Arrears: ₹500.00 × (1.00% − 0.75%), late government notice of 20-May-2026"}
    ],
    "deductions": [],
    "snapshot": {"originalCreditId": "9e8d7c6b-5a4f-4e3d-8c2b-1a0f9e8d7c6b", "statutoryVersions": ["..."], "...": "..."}
  }
}
```

Reading it: ₹500.00 × (1.00% − 0.75%) ÷ 100 = ₹1.25 more Employee ESIC, so the net is −₹1.25 and, being
`RELEASED`, it is to recover. The original's own lines (and its `ratePercent` 0.7500) never change.

**A month-end adjustment** (since step 2b, plan Example 4, §5): a Salary worker on ₹20,000 a month, with Month days
set to Fixed 26, works October 2026 (31 days) with two unpaid absences, on 30 and 31 Oct. Each of the other 29 days
(worked days and week-offs alike) got a Salary day credit of salary ÷ 31 = 645.161290, 18,709.677410 in all. The
nightly walk at 01:00 on 1 Nov 2026 walks 31 Oct, the month's last employed day, and then posts the month's
adjustment. October isn't released yet, so it is paid in October and is `PENDING` (fictional ids):

```json
{
  "success": true,
  "data": {
    "id": "3e4f5a6b-7c8d-4e9f-8a0b-1c2d3e4f5a6b",
    "vacancyApplicationId": "b4444444-4444-4444-8444-444444444444",
    "workerId": "4a5b6c7d-8e9f-4a0b-9c1d-2e3f4a5b6c7d",
    "companyId": "3c4d5e6f-7a8b-4c9d-8e0f-1a2b3c4d5e6f",
    "creditDate": "2026-10-31",
    "payrollMonth": "2026-10",
    "creditType": "MONTH_END_ADJUSTMENT",
    "vacancyType": "SALARY",
    "trial": false,
    "status": "PENDING",
    "grossAmount": -248.138958,
    "workerStatutoryTotal": 0.000000,
    "companyStatutoryTotal": 0.000000,
    "fundTotal": 0.000000,
    "totalDeductionsApplied": 0.000000,
    "netAmount": -248.138958,
    "minWageTopUp": 0.000000,
    "belowMinimumWage": false,
    "createdAt": "2026-10-31T19:31:05Z",
    "toRecover": false,
    "corrections": [],
    "versions": {
      "vacancyPayStructureId": "8d9e0f1a-4b5c-4d6e-8f7a-8b9c0d1e2f3a",
      "payStructureVersionId": "9e0f1a2b-5c6d-4e7f-9a8b-9c0d1e2f3a4b",
      "payStructureVersionNo": 1,
      "minimumWageRateId": "0f1a2b3c-6d7e-4f8a-8b9c-0d1e2f3a4b5c"
    },
    "earnings": [
      {"section": "PAY_RATE_BREAKUP", "lineKind": "MONTH_END_ADJUSTMENT", "insidePayRate": true, "extraPayPart": false, "goesTo": "WALLET", "amount": -248.138958}
    ],
    "statutory": [],
    "deductions": [],
    "monthEndAdjustment": {
      "workMonth": "2026-10",
      "trigger": "WALK",
      "salary": 20000.00,
      "daysInMonth": 31,
      "fixedDays": 26,
      "absenceDivisor": 26,
      "employedDays": 31,
      "unpaidAbsenceDates": ["2026-10-30", "2026-10-31"],
      "paidLeaveDates": [],
      "waitingDates": [],
      "paidSalary": 18709.677410,
      "formulaAdjustment": -248.138958,
      "floorApplied": false,
      "target": -248.138958,
      "postedBefore": 0.000000,
      "difference": -248.138958
    },
    "snapshot": {"kind": "MONTH_END_ADJUSTMENT", "workMonth": "2026-10", "salarySource": "LATEST_SALARY_DAY", "salaryCreditId": "5c6d7e8f-9a0b-4c1d-8e2f-3a4b5c6d7e8f", "firstDay": "2026-10-01", "lastDay": "2026-10-31", "...": "the same facts and steps as monthEndAdjustment"}
  }
}
```

Reading it: each unpaid absence already cost ₹645.16 (salary ÷ 31) through its missing Salary day, and Fixed 26
makes it cost ₹769.23 (salary ÷ 26), so the adjustment is 2 × 20,000 × (1 ÷ 31 − 1 ÷ 26) = `-248.138958`
(`formulaAdjustment`). The floor, −`paidSalary`, is far below it, so `target` is the same, and nothing was posted
for October before (`postedBefore` 0), so this credit carries all of it (`difference`). October's Pay Rate Breakup
then comes to 18,709.677410 − 248.138958 = 18,461.538452: ₹18,461.54 as a month figure, the Fixed figure of the
Payroll Settings preview (§6.6). The pay slip shows the adjustment as −248.14 (rule P since step 2c: half-up to the
paisa; −248.13 before it; §3, §6.5).

The `monthEndAdjustment` block, field by field (S = salary, D = days in the month, N = Fixed Month days, M =
absence divisor, E = employed days, U = unpaid absences, L = paid leave days):

| Field | Type | Notes |
|---|---|---|
| `workMonth` | `yyyy-MM` | the month adjusted: the month of the days counted, whatever month the credit is paid in (`payrollMonth`) |
| `trigger` | `WALK` / `CHECK` / `CORRECTION` / `EL_DRAW` / `DAY_CREDITED`, omitted when empty | what asked for the check (§5): `WALK` (the payroll walk reached the month's last employed day), `CHECK` (the walk's check pass from the assignment's first day, before it settles the assignment), `CORRECTION` (an approved attendance correction of a day of the month), `EL_DRAW` (Earned Leave drawn for a past day of the month) or `DAY_CREDITED` (a day of the ended month credited later by its own event). It doesn't change the figure. Left out when the saved name is one this version doesn't know |
| `salary` | decimal | S, the monthly salary used: the pay rate saved with the month's latest Salary day credit; a later difference row keeps the salary of the month's first adjustment (corrections fix facts, never prices) |
| `daysInMonth` | int | D, the calendar days of the work month |
| `fixedDays` | int, omitted when empty | N, the Fixed Month days saved with the month's latest Salary day credit; left out in Calendar mode |
| `absenceDivisor` | int | M, what one unpaid absence is cut at (salary ÷ M): N in Fixed mode, else D (so Calendar mode always works out to 0) |
| `employedDays` | int | E, the assignment's employed days in the month |
| `unpaidAbsenceDates` | date[] | the month's unpaid absences (U is how many): absent days, excused or not (a leave not paid from Earned Leave included), and, once the assignment has ended, working days with no attendance |
| `paidLeaveDates` | date[] | the days paid as Earned Leave (L is how many): never cut, and left out of the salary days |
| `waitingDates` | date[] | the days still waiting when the figure was worked out (a decision pending, or attendance missing on an active assignment), not counted yet: when one later turns into an unpaid absence, the next adjustment posts the difference |
| `paidSalary` | decimal, 6dp | what the month's Salary day credits and their corrections (not forfeited) paid to the wallet in the Pay Rate Breakup: the adjustment never takes back more than this |
| `formulaAdjustment` | decimal, 6dp | the Salary month formula's adjustment: max(0, S × (E − L) ÷ D − U × S ÷ M) − S × (E − L − U) ÷ D, which above its floor is U × S × (1 ÷ D − 1 ÷ M) |
| `floorApplied` | boolean | `true` when the "never take back more than was paid" floor raised the formula's figure to −`paidSalary` |
| `target` | decimal, 6dp | what the month's adjustments should add up to: `formulaAdjustment`, or −`paidSalary` when that is higher |
| `postedBefore` | decimal, 6dp | what the month's earlier adjustments (not forfeited) had posted when this one was worked out |
| `difference` | decimal, 6dp | this credit's amount (its `grossAmount` and its `netAmount`): `target − postedBefore` |

The three date lists are always present (an empty list when none). When the formula's own "never below 0" is what
limits the figure (a month whose working days are all unpaid), `floorApplied` can still be `true`, by a few
millionths, because the day credits keep 6 decimals.

**A later change posts a difference row.** Say a third October day turns out to be an unpaid absence after
October was released (an approved correction, whose own credit takes back that day's Salary day). October's
`target` becomes 3 × 20,000 × (1 ÷ 31 − 1 ÷ 26) = −372.208437, so payroll posts a second `MONTH_END_ADJUSTMENT` of
−124.069479 (`postedBefore` −248.138958, `trigger` `CORRECTION`; its snapshot's `salarySource` is
`FIRST_ADJUSTMENT`). It is also dated 31 Oct, but paid in November, the first month that isn't released
(`payrollMonth` `2026-11`). The first credit never changes.

**No ownership check of any kind** — `PayrollCreditQueryService.get()` is a plain lookup by id; any admin
holding `payroll.view_credits` (or super-admin) can fetch any credit, for any company or worker, by id.

**Queries** (since step 2a-2): a `CORRECTION` credit's chain costs at most three more queries (its correction, its
original, one batch of admin names); any other credit's `corrections` costs one. A `LATE_NOTICE` correction names no
admin, so it needs no names. Since step 2b a `MONTH_END_ADJUSTMENT`'s `monthEndAdjustment` block is read from its
snapshot (no query), and its `toRecover` costs one more query only when it is `RELEASED` with a net below zero (when
its month's Salary days were first released).

Errors: `RESOURCE_NOT_FOUND` ("Payroll credit not found" — no credit with this id), `VALIDATION_ERROR` (id
not a parseable UUID).

---

### 6.2 Deductions — `/api/v1/admin/deductions`

Company-side worker deductions, each of one **deduction type** from the Deduction Types list (§6.7; seeded
Food, Accommodation, Travel, Custom). **Uniform is explicitly not a deduction type** — it is a separate module.
Statutory values (PF/ESIC/gratuity) are **not** represented here at all — the credit engine (§6.1) computes
them from the Statutory screen (§6.9), never as a `WorkerDeduction` row. TDS/income tax is explicitly out of
scope and not implemented anywhere in this codebase.

> **Changed by the deduction fix (29 Dec 2026, `V96`, plan §18 AX) — breaking for the frontend.**
> - A deduction now belongs to **one vacancy assignment** (`vacancyApplicationId`, required). `companyId` and
>   `workerId` are **no longer request fields** (create and bulk): they come from the assignment. Payroll takes the
>   deduction only from that assignment's pay, never from the worker's other vacancies at the same company.
> - New request fields `deductFrom` / `deductUntil` (dates); new endpoints `POST /preview` and `POST /{id}/stop`.
> - Response: `appliedAt` is renamed **`fullyRecoveredAt`**; new fields `vacancyId`, `vacancyCode`, `deductFrom`,
>   `deductUntil`, `status`, `totalDeducted`, `amountRemaining`, `stoppedAt`, `stoppedByAdminId`, `stopReason`.
> - Bulk: `targets` items are `{vacancyApplicationId}` only; a failure's `id` is now the **`vacancyApplicationId`**.
> - List: new filters `vacancyApplicationId`, `vacancyId`; new sort field `deductFrom`; default sort `createdAt,desc`.
> - A one-time deduction the walls cut short is now **carried forward** to the next worked days (it used to be
>   "used up" by the first day, losing the rest).
>
> **Existing rows (`V96`):** each one was linked to its assignment (the one already named on it if it is the same
> worker's at the same company, else the assignment of the latest credit that took it, else the worker's latest
> assignment at that company) and given `deductFrom` = the India date it was made. A row no assignment could be
> found for, and a one-time row the old code marked used although the walls had cut it (its rest is **not**
> collected now), were **stopped** with a `stopReason` saying so.

> **Changed in step 1c (`V71`).** The old `deductionType` enum (`FOOD`/`ACCOMMODATION`/`TRAVEL`/`CUSTOM`) is
> gone: requests send `deductionTypeId`, responses return `deductionTypeId` + `deductionTypeName`, the list
> filter `types` became `deductionTypeIds`, and `deductionType` is no longer a sort field.

**List, get, create, stop and decide all share one DTO** (`DeductionResponse`). The page's type names,
assignments and amounts taken are read in one query each, never one per row.

**Why the dates matter.** Pay is credited at check-out (or when the day is approved): a Daily, Hourly or Piece
Rate day goes to the wallet at once, so a deduction can only come out of pay that is credited **after** it is
made. That is why `deductFrom` can't be in the past: to recover money for an earlier day (a meal on 20 Dec, an
advance), start today and name that day in the `reason`.

#### `POST /`
**Permission:** `deduction.create`

Request (`CreateDeductionRequest`):

| Field | Type | Validation |
|---|---|---|
| `vacancyApplicationId` | UUID | required — the worker's row on the vacancy (the assignment). It must still be active (accepted, not ended) |
| `deductionTypeId` | UUID | required; an **Active** deduction type (`GET /api/v1/admin/payroll/deduction-types?status=ACTIVE`) |
| `amount` | BigDecimal | required, `>= 0.01`, up to 8 integer + 2 fraction digits. One-time: the whole amount to recover. Recurring: the amount taken on each worked day |
| `recurring` | boolean | **always send it**, `false` included: a plain (primitive) `boolean`, so leaving it out gives `400 MALFORMED_REQUEST` "Request body is missing or malformed", naming no field |
| `deductFrom` | date (`yyyy-MM-dd`) | optional. Left out: today, or the vacancy's first day when it starts later. Must be today or later, on or after the vacancy's first day and on or before its last day |
| `deductUntil` | date | optional, **recurring only**: on or after `deductFrom`, on or before the vacancy's last day. Left out: until the worker leaves the vacancy |
| `reason` | string | optional, max 500 chars. Name what the deduction is for (e.g. "Canteen, December", "Advance of 20 Dec") |

`requestedByAdminId` is **not** a request field — the controller fills it server-side from the caller's own
JWT subject (`CurrentAdmin.id()`). Dates are India dates.

Response: `ApiResponse<DeductionResponse>`:

| Field | Meaning |
|---|---|
| `id`, `companyId`, `workerId`, `vacancyApplicationId` | the deduction and its assignment (company and worker come from the assignment) |
| `vacancyId`, `vacancyCode` | the assignment's vacancy, e.g. `VAC0000009` (null only if the assignment can no longer be read) |
| `deductionTypeId`, `deductionTypeName` | the type; the name is the type's **current** name |
| `amount`, `recurring` | as sent |
| `deductFrom`, `deductUntil` | the dates the deduction got (`deductUntil` null = until the worker leaves; always null on a one-time deduction) |
| `status` | where it stands today — see the table below |
| `totalDeducted` | what credits have taken so far (forfeited trial credits don't count); 6 decimals |
| `amountRemaining` | one-time: `amount − totalDeducted`, never below 0; **null** for recurring |
| `approvalStatus` | `NOT_REQUIRED`, `PENDING_APPROVAL`, `APPROVED`, `REJECTED` |
| `requestedByAdminId`, `decidedByAdminId`, `decidedAt` | maker-checker trail |
| `fullyRecoveredAt` | one-time: when the credit that took the last of it was saved (was `appliedAt`) |
| `stoppedAt`, `stoppedByAdminId`, `stopReason` | set when it was stopped |
| `reason`, `createdAt` | as sent; when it was made |

`status` (`DeductionStatus`, worked out on each read, never stored):

| Status | When | Show the Stop button? |
|---|---|---|
| `PENDING_APPROVAL` | waiting for a different admin's approval; nothing is taken | yes (withdraws it) |
| `REJECTED` | rejected; never taken | no |
| `STOPPED` | stopped by an admin; never taken again | no |
| `SCHEDULED` | `deductFrom` is after today | yes |
| `ACTIVE` | being taken (one-time: still owed; recurring: inside its dates) | yes |
| `RECOVERED` | one-time, fully recovered | no |
| `ENDED` | recurring, past `deductUntil`, or the assignment ended | no |
| `NOT_RECOVERED` | one-time, the assignment ended before it was fully recovered: `amountRemaining` was never collected (it does **not** block the worker's exit) | no |

Business rules:
- A type with `needsApproval: true` (seeded: Custom) starts `PENDING_APPROVAL`; a type with `needsApproval: false`
  (seeded: Food, Accommodation, Travel) starts `NOT_REQUIRED` and is usable at once. The approval need is
  **fixed when the deduction is made**.
- An Inactive type can't be used for new deductions (existing ones keep applying).
- The assignment must exist (404) and be active (422 "This worker's assignment to VAC0000009 has ended, so there is
  no pay left to deduct from.").
- The date checks are all reported together: `422 BUSINESS_RULE_VIOLATION` "The deduction's dates don't fit." with
  one `fieldErrors` entry per problem (field `deductFrom` or `deductUntil`), e.g. "Pick today (29-Dec-2026) or later:
  pay for an earlier day may already be credited. To recover money for an earlier day, start today and name that
  day in the reason." Show each message under its date field.

**How payroll takes a deduction (step 1f, plan §18 AI-9, AI-32, AX):**
- Only a `NOT_REQUIRED` or `APPROVED`, not stopped deduction is taken, only by credits of **its own assignment**
  (and the same worker), and only on days from `deductFrom` (and, when recurring, up to `deductUntil`).
- It is taken **only from the day credit of a worked day** (`DAY`, or `SALARY_DAY` on a worked day) — never from
  an Extra Pay credit (`OVERTIME`, `WEEK_OFF_WORK`), never from a Salary week-off, and never by a correction.
- A **one-time** deduction asks each worked day for what it **still owes**. When the walls let only part through,
  the rest comes out of the next worked days (*carry forward*); the credit that takes the last of it sets
  `fullyRecoveredAt`. *Example:* ₹1,200 on a ₹1,000-a-day Daily vacancy (50% wall = ₹500 a day): ₹500, ₹500, ₹200
  over three days, then nothing.
- A **recurring** deduction is taken on each worked day in its dates, at most once per date. A day not worked is
  not charged, and a day the walls cut short is **not** made up later.
- **Two walls** cap the total taken from one credit, both measured on the pay that goes to the wallet (gross
  minus the part sent to funds): at most `MAX_TOTAL_DEDUCTION_PERCENT` (seeded 50%) of it, and, while
  `MIN_WAGE_WALL` is On, never so much that it falls below the day's minimum-wage floor. When a wall bites, each
  deduction is cut in proportion (no line more than its deduction asked for; the last takes the rounding
  remainder) and a `DEDUCTION_CAPPED` anomaly is raised (§6.3).
- A deduction is taken while the credit is written, under the deduction's row lock, so a stop or a decision waits
  for a credit that is taking it right now, and two credits can't both take the last of a one-time deduction.
- What each deduction took is stored per credit and shown in the credit detail (§6.1), the payslip and the
  earning calendar (§6.5).
- A **forfeited** trial credit (an unpaid trial that failed) is never paid, so what it took no longer counts: a
  one-time deduction it had fully recovered is owed again (`fullyRecoveredAt` cleared). The assignment has ended by
  then, so the deduction shows `NOT_RECOVERED`.

Errors: `VALIDATION_ERROR` (missing/invalid fields per the table above), `MALFORMED_REQUEST` (`recurring`
left out, or a body that isn't valid JSON), `RESOURCE_NOT_FOUND` ("Deduction type not found", "Vacancy assignment
not found"), `BUSINESS_RULE_VIOLATION` (`“Travel” is Inactive. Pick an active deduction type.`; the assignment
has ended; "The deduction's dates don't fit." with `fieldErrors`).

#### `POST /preview`
**Permission:** `deduction.create`

Same body as `POST /`. Runs the same checks (and gives the same errors) **without saving**, and returns what the
deduction would get, so the dialog can show it before the admin presses Save.

Response: `ApiResponse<DeductionPreviewResponse>` — `{vacancyApplicationId, vacancyCode, deductFrom, deductUntil,
needsApproval, fromDayAlreadyCredited, notes: [string]}`. `notes` are ready-to-show sentences, e.g.:
- one-time: "₹800.00 comes out of the worker's pay on VAC0000009, starting with the first worked day on or after
  29-Dec-2026. If the deduction limits let only part of it through on a day, the rest comes out of the next worked
  days."
- recurring: "₹50.00 comes out of each worked day's pay on VAC0000009 from 29-Dec-2026 until the worker leaves this
  vacancy. Days not worked are not charged, and a day the deduction limits cut short is not made up later."
- when `fromDayAlreadyCredited` (the worker already checked out on `deductFrom`): "Pay for 29-Dec-2026 is already
  credited, so this comes out of the next worked day's pay." (recurring: "…so that day isn't charged: charging
  starts with the next worked day.")
- when `needsApproval`: "Custom needs approval by a different admin. Nothing is taken until it is approved."

#### `POST /bulk`
**Permission:** `deduction.create`

Request (`CreateBulkDeductionRequest`): one shared `deductionTypeId`/`amount`/`recurring`/`deductFrom`/
`deductUntil`/`reason` fanned out across `targets: [{vacancyApplicationId}]` (`@NotEmpty`) — one deduction per
assignment. For "the whole vacancy", send its active assignments (the vacancy's worker rows). `recurring` is a
plain `boolean` here too: always send it.

Response: `ApiResponse<BulkActionResult>` — `{successCount: int, failures: [{id: UUID, reason: string}]}`
(`id` is the **failing target's `vacancyApplicationId`**). A failure's `reason` is the message followed by each
date problem, e.g. "The deduction's dates don't fit. VAC0000009 ends on 31-Dec-2026. Pick that day or earlier."

Business rules:
- The type is checked **once for the whole request**, before any row is made: an unknown (404) or Inactive
  (422) type fails the whole request.
- Each target is checked like `POST /` (its own assignment's dates) and runs in its **own `REQUIRES_NEW`
  transaction**, so one bad target never rolls back the others: a genuine partial-success endpoint.

Errors: `VALIDATION_ERROR` (request-level only — null `deductionTypeId`/`amount`, empty `targets`, or a target
missing its `vacancyApplicationId`), `MALFORMED_REQUEST`, `RESOURCE_NOT_FOUND`/`BUSINESS_RULE_VIOLATION` for the
type, as above.

#### `POST /{id}/stop`
**Permission:** `deduction.create` (the admins who make deductions also stop them; an approver alone can't)

Body (`StopDeductionRequest`): `{reason: string}` — required, not blank, max 500 chars.

Stops the deduction: no credit takes it again. What it already took **stays taken** (nothing is given back), and
a one-time deduction's rest is not collected. Allowed while it is `PENDING_APPROVAL` (the request is withdrawn; it
can then no longer be approved), `SCHEDULED` or `ACTIVE`.

Response: `ApiResponse<DeductionResponse>` with `status: STOPPED`, `stoppedAt`, `stoppedByAdminId`, `stopReason`.

Errors: `VALIDATION_ERROR` (`reason` missing/blank), `RESOURCE_NOT_FOUND` ("Worker deduction not found"),
`BUSINESS_RULE_VIOLATION` — "This deduction was already stopped on 28-Dec-2026."; "A rejected deduction is never
taken, so there is nothing to stop."; "This one-time deduction was fully recovered on 29-Dec-2026, so there is
nothing left to stop."; "This recurring deduction already ended on 28-Dec-2026."

#### `POST /{id}/decide`
**Permission:** `deduction.approve`

Request: path `id` (UUID). Body (`DecideDeductionRequest`): `{approved: Boolean}` — a **boxed** `Boolean`
with `@NotNull`, so an omitted or null value is refused with `400 VALIDATION_ERROR` naming `approved`.

Response: `ApiResponse<DeductionResponse>` — same shape as create.

Business rules (maker-checker, all enforced in `DeductionService.decide`):
- A **stopped** deduction can't be decided: "This deduction was stopped on 29-Dec-2026, so it can't be approved or
  rejected."
- Only the deduction's **own** `approvalStatus` counts, never its type's current "needs approval": "This deduction
  needs no approval: its type needed none when it was made."
- The deduction must currently be `PENDING_APPROVAL`, and the deciding admin must **differ** from
  `requestedByAdminId`.
- The row is fetched with a pessimistic write lock, serializing two concurrent decide calls on the same row.
- `approved: true` → `APPROVED`; `approved: false` → `REJECTED` (terminal). A recurring deduction approved late
  charges only days credited after the approval.

Errors: `VALIDATION_ERROR` (`approved` missing/null), `RESOURCE_NOT_FOUND` ("Worker deduction not found"),
`BUSINESS_RULE_VIOLATION` (stopped; needs no approval; not `PENDING_APPROVAL`; same admin — the message names
which).

#### `GET /{id}`
**Permission:** `deduction.view`

Response: `ApiResponse<DeductionResponse>`.

Errors: `RESOURCE_NOT_FOUND` ("Worker deduction not found"), `VALIDATION_ERROR` (bad UUID).

#### `GET /`
**Permission:** `deduction.view`

Request — all optional: `companyId`, `workerId`, `vacancyApplicationId` (one assignment's deductions, e.g. from
the vacancy worker row), `vacancyId` (the deductions of every assignment of one vacancy), `deductionTypeIds:
Set<UUID>`, `approvalStatuses: Set<DeductionApprovalStatus>`, `createdFrom`/`createdTo` (ISO date, filters on
`createdAt` — when the row was made, not `deductFrom`), plus standard Pageable. Allowed `sort` values: `amount`,
`recurring`, `approvalStatus`, `deductFrom`, `createdAt`. Default sort: `createdAt,desc` (newest first). There is
no `status` filter (status is worked out on read).

Response: `ApiResponse<PageResponse<DeductionResponse>>`.

Errors: `VALIDATION_ERROR` (bad sort field, or a query param that fails type conversion).

---

### 6.3 Anomalies — `/api/v1/admin/payroll/anomalies`

The Sec 9.5 live worklist: *"Anomalies (missing UAN, ESIC breach, negative net) go to a live worklist with
inline fixes and ageing; payroll never stops."* Every row here is raised **automatically** by the credit
engine (§6.1) at the moment it computes a credit (since step 2a-2 also when it posts a correction or releases a
trial, and the nightly job re-checks `MONTH_NET_NEGATIVE`; since step 2a-3 also when it posts a late notice's
arrears; since step 2b also when it posts a month-end adjustment, which can raise only `MONTH_NET_NEGATIVE`; since
step 2c also when "Close fully" posts its `ROUNDING` credits, which can raise or resolve only `MONTH_NET_NEGATIVE`) — this
controller only **lists** and **resolves**; it
never creates or deletes a row. A single permission, `payroll.manage_anomalies`, gates both actions.

**An anomaly never blocks, delays, or rolls back anything.** The credit engine
(`payroll/credit/application/PayrollCreditService`, step 1f) saves the credit and raises its anomalies in the
same step; an anomaly is a note for the admin, never a reason to stop. Confirmed by reading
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
resolutionNote, periodMonth, statutoryCategoryVersionId}`. **`statutoryCategoryVersionId` is new in step 2a-3:**
the late notice an `ARREARS_NOT_AUTOMATIC` is about (its statutory version, as on the late-notices list, §6.14);
left out on every other type. **`periodMonth` is new in step 2a-2:** `yyyy-MM`, the payroll month a
`MONTH_NET_NEGATIVE` is about; left out on every other type. There is no `periodMonth` filter: list with
`anomalyType=MONTH_NET_NEGATIVE` and read it from each row. Empty fields are left out (e.g. `resolvedByAdminId` on
a `MONTH_NET_NEGATIVE` that resolved by itself).

Example — the `MONTH_NET_NEGATIVE` raised by §6.1's correction example when the worker had no other pay in
December 2026 (fictional ids):

```json
{
  "id": "7a8b9c0d-1e2f-4a3b-8c4d-5e6f7a8b9c0d",
  "workerId": "2f3e4d5c-6b7a-4c8d-9e0f-1a2b3c4d5e6f",
  "companyId": "3c4d5e6f-7a8b-4c9d-8e0f-1a2b3c4d5e6f",
  "payrollCreditId": "1f0e9d8c-7b6a-4c5d-8e4f-3a2b1c0d9e8f",
  "anomalyType": "MONTH_NET_NEGATIVE",
  "detectedAt": "2026-12-10T06:15:00Z",
  "details": "The worker's net pay for December 2026 is ₹1,061.25 below zero after this credit. It resolves by itself once the month's net is back at zero or more.",
  "resolved": false,
  "periodMonth": "2026-12"
}
```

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
- **Except that a `MONTH_NET_NEGATIVE` resolves by itself** (since step 2a-2, plan §18 AS-62): once the worker's
  net for that month is back at zero or more (at the posting that brings it back, or at the nightly re-check), it
  becomes resolved with `resolvedAt` set, no `resolvedByAdminId`, and the `resolutionNote` "Resolved automatically:
  the month's net is back at ₹X." (e.g. "Resolved automatically: the month's net is back at ₹120.00."). Resolving
  one by hand is refused with `422` (below), even one already resolved: offer no Resolve button on this type.
- The row is pessimistic-write-locked for the duration, serializing two concurrent resolve attempts.
- `resolvedAt` comes from the server clock (never client-supplied); `resolvedByAdminId` comes from the
  caller's own JWT subject.
- Resolving is a pure **admin attestation** — nothing re-checks the underlying condition (e.g. whether the
  worker's UAN is actually on file now) at resolve time.

Errors: `RESOURCE_NOT_FOUND` ("Payroll anomaly not found"), `BUSINESS_RULE_VIOLATION` (already resolved —
"This anomaly is already resolved."; since step 2a-2 also a `MONTH_NET_NEGATIVE`, checked first — "This anomaly
resolves by itself once the worker's net for the month is back at zero or more, so it can't be resolved by
hand."), `VALIDATION_ERROR` (`resolutionNote` over 500 chars, or `id` not a parseable UUID).

#### `PayrollAnomalyType` reference

| Value | Meaning | Tied to one credit? |
|---|---|---|
| `MISSING_UAN` | The worker has no UAN number on file. Since step 1f raised only when the credit actually has EPF lines. `details`: "No UAN number on file for this worker." | No — worker-level fact; `payrollCreditId` is left out (DB-enforced) |
| `MISSING_ESIC` | The worker has no ESIC number on file. Since step 1f raised only when the credit actually has ESIC lines. A stand-in for the spec's "ESIC breach" example. `details`: "No ESIC number on file for this worker." | No — worker-level fact |
| `MISSING_DOB` | **New in step 1f.** The worker has no date of birth on file, so the statutory age rules (e.g. Employer EPS stops at 58) used age 0. `details`: "No date of birth on file for this worker, so the statutory age rules (e.g. EPS stops at 58) used age 0." | No — worker-level fact |
| `NEGATIVE_NET` | One specific credit's own `netAmount` computed below zero. `details`: "Net amount for this credit is negative: ₹…". Never raised for a `CORRECTION` credit (since step 2a-2, plan §18 AS-28): a correction that takes money back shows in its month's net instead (`MONTH_NET_NEGATIVE`). Nor for a `MONTH_END_ADJUSTMENT` (since step 2b), which can be negative too. | Yes — always set |
| `DEDUCTION_CAPPED` | This credit's requested deduction total was more than a deduction wall lets through (§6.2), so less than the full amount was taken. `details`: "Requested deductions of ₹X capped to ₹Y by the minimum-wage/50%-of-wages wall." (only "the 50%-of-wages wall" while `MIN_WAGE_WALL` is Off). | Yes — always set |
| `CORRECTION_LIMITED` | **New in step 2a-2** (the type came with step 2a-1's engine, `V83`, and is first raised now that corrections are posted; plan §18 AS-20, AS-26). A correction's statutory increase was cut by the wage ceiling of the month it is paid in (Employee PF's ₹1,800 a month today): the part cut is not deducted, and never collected later. `details`: "A correction's statutory increase was cut by the month's wage ceiling: {notes}." with one note per row cut, joined by "; ", e.g. "A correction's statutory increase was cut by the month's wage ceiling: ₹20.00 not deducted: the worker's Employee PF for December 2026 is at its ceiling (₹1,800.00 a month)." | Yes — the correction credit |
| `DEDUCTION_OVER_WALL` | **New in step 2a-2** (the type came with step 2a-1's engine, `V83`, and is first raised now; plan §18 AS-21). After a correction, the deductions the day credit took (a `DAY` or `SALARY_DAY` credit) no longer fit the deduction walls of the corrected day (§6.2). A correction takes and refunds no deductions, so the difference is settled by hand. Raised again by each later correction of the day while it still doesn't fit. `details`: "The day's deductions of ₹50.00 no longer fit the minimum-wage/50%-of-wages wall after this correction (₹0.00 allowed). Refunds aren't automatic yet: settle the difference by hand." (only "the 50%-of-wages wall" while `MIN_WAGE_WALL` is Off; the percent is `MAX_TOTAL_DEDUCTION_PERCENT`) | Yes — the correction credit |
| `MONTH_NET_NEGATIVE` | **New in step 2a-2** (plan §18 AS-62). A worker's payable net for one payroll month (`periodMonth`) is below zero: the exact sum of the `netAmount` of their `PENDING` and `RELEASED` credits paid in that month, at every company (`HELD` and `FORFEITED` left out, nothing rounded). Checked after every posting that changes it (a day's new credits, a trial's release, a correction, and since step 2b a month-end adjustment; each month it touches) and every night (the nightly job's fifth step, "Month net", after the Salary release and, since step 2a-3, before the "Arrears" step: every open one, and every worker-month that got a credit, or had one changed (a trial's release), in the last 2 days). `details`: "The worker's net pay for December 2026 is ₹1,061.25 below zero after this credit. It resolves by itself once the month's net is back at zero or more." It resolves by itself and can't be resolved by hand (above). Since step 2b a Fixed month whose adjustment takes back all its wallet pay (every working day unpaid) can go below zero this way, as the statutory already withheld on its paid days isn't given back. | Yes — the credit whose posting took the month below zero (the first one below zero in that posting, else its last) and that credit's company; when the nightly re-check raises it, the month's newest `PENDING` or `RELEASED` credit |
| `ARREARS_NOT_AUTOMATIC` | **New in step 2a-3** (plan §18 AT-2, AT-20, AT-24; `V85` widened `anomaly_type` to 30 characters for it). A late government notice changes rates, but payroll couldn't work out this credit's arrears by itself: a statutory row whose saved amount isn't exactly its base × rate (capped at a ceiling, moved at an age or cut by an earlier correction), a credit last priced under an older version that the notice changes by more than rates, or a credit whose saved calculation can't be read or doesn't match its statutory lines. The credit then gets no arrears on any row: all of a credit or none (§6.14). `statutoryCategoryVersionId` names the notice. Staff settle that credit's arrears by hand, then resolve it. `details`: "The late government notice of 20-May-2026 for EPF (from 01-Apr-2026) changes rates, but this credit's Employee PF was capped at a ceiling, moved at an age or cut by an earlier correction, so no arrears were worked out automatically for any of this credit's rows: settle them by hand." (several rows: "Employee PF and Employer EPS were"), "The late government notice of {date} for {category} (from {date}) changes more than rates for this credit ({reasons}), so its arrears weren't worked out automatically: settle them by hand.", or "The late government notice of {date} for {category} (from {date}) can't be applied to this credit automatically: its saved calculation can't be read or doesn't match its statutory lines, so its arrears weren't worked out: settle them by hand." | Yes — the original credit (the one the arrears were for) and its company |
| `FESTIVAL_OUTSIDE_LIMITS` | **New in step 2f** (plan §18 AY-19). A worked festival got no Festival Pay because the festival's multiplier is outside the Festival Pay limits of the vacancy's pay terms on that day: a vacancy published after an `ALL` or `SITE` festival was saved, or pay terms a Super Admin changed since (the save checks the vacancies that run on the date). The day's own credit is made as usual; nothing is clamped. Raised once per day. `details`: "No Festival Pay for Diwali on 08-Nov-2027: its multiplier 2.5× is outside the Festival Pay limits of the vacancy's pay terms that day (1× to 2×). Pay it by hand if it is owed." Resolve it by hand once settled. | Yes — the day's `DAY` or `SALARY_DAY` credit and its company |
| `RELEASE_SHORTFALL` | **New in step 2a-2** (plan §18 AS-63). Releasing an unpaid trial's held credits couldn't take part of their statutory lines' amounts off a month's running totals, which stay at zero (§4; possible only when a held correction's negative lines are among them). Raised only when an amount fell short: a row that fell short only on its wages (a capped line's refund carries wages and no amount) is only logged, as the running total's wages feed no figure. `details`: "Releasing 3 trial credit(s) into December 2026 couldn't take Employee PF: ₹12.00 off the month's running totals; they stay at zero. Check that month's PF/ESIC figures." (one "name: amount" per row, joined by ", "). A WARN log is written too. Resolve it by hand after checking. | Yes — the first credit released into that month |

`MISSING_UAN`/`MISSING_ESIC`/`MISSING_DOB` are raised **once while unresolved** — a new row is only raised if no
unresolved row of that exact type exists for that worker. Since step 1f this is race-safe: a unique partial
index (`uq_payroll_anomaly_open_worker_level`) makes two sweeps running together raise it only once. Resolve
it after fixing the worker's profile; the next credit raises it again if the gap is still there.
`NEGATIVE_NET`/`DEDUCTION_CAPPED` are never de-duplicated; every qualifying credit raises its own row. The same
holds for `CORRECTION_LIMITED`, `DEDUCTION_OVER_WALL` and `RELEASE_SHORTFALL` (since step 2a-2).
`ARREARS_NOT_AUTOMATIC` (since step 2a-3) is raised **at most once per notice and credit, resolved or not**: a
partial unique index, `uq_payroll_anomaly_late_notice_credit` on `(statutory_category_version_id, payroll_credit_id)`
(`V85`), so the nightly pass that looks at a notice's days again never raises again what staff already settled;
another notice may flag the same credit. `V85`'s CHECK: `statutory_category_version_id` is set exactly on an
`ARREARS_NOT_AUTOMATIC`.
`MONTH_NET_NEGATIVE` (since step 2a-2) is open **at most once per worker and payroll month**, across companies: a
partial unique index, `uq_payroll_anomaly_open_month_net` on `(worker_id, period_month) WHERE resolved = FALSE AND
anomaly_type = 'MONTH_NET_NEGATIVE'` (`V84`), lets two postings that raise it together add only one, and the open
row keeps the credit it first named. Once it has resolved, a later drop below zero raises a new row. Two postings
of the same worker and month at the same moment can leave it out of date until the next posting or the nightly
re-check puts it right (accepted, plan §18 AS-62). `V84`'s CHECKs: `period_month` is set exactly on a
`MONTH_NET_NEGATIVE` (the 1st of the month), and a resolved row names its admin except a `MONTH_NET_NEGATIVE`.
An anomaly's credit can't be deleted while the anomaly exists (the link is `RESTRICT` since `V74`).

---

### 6.4 Month close — `/api/v1/admin/payroll/month-close`

Sec 9.2's "two-step month close", per company per payroll month. **Since step 1i (plan §18 AR) the first step is
the release** ("Release last month"): it closes the month's earnings and releases its Salary pay (`PENDING` →
`RELEASED`, §4). Daily, Hourly and Piece Rate pay was already released when it was credited. **The second step,
the full close, moves no credit**: it ends the month for good, so nothing more of that company counts in it.

- **Who and when:** an admin can release a month from 00:00 India time on the 1st of the next month, for one
  company or for all. If nobody has by billing day (Payroll Setting `BILLING_DAY`, the 5th by default, §6.6), the
  nightly job releases it at 01:00 that day, with the System as `earningsClosedBy` (plan §18 AR-8). The full
  close is always an admin action, allowed only once the month is released and from its billing day.
- **Permission:** all six endpoints require `payroll.close_month`, **including the two reads**: seeing a month's
  state and its Pending pay is part of deciding whether to release it, not a separate reporting concern (that is
  §6.5's `payroll.view_reports`).
- **"Released" is not "paid out":** a release moves no money by itself; since wallet v1 it makes the pay
  withdrawable (`docs/wallet-api.md`). Never show a released month as paid.

| # | Endpoint | Screen action |
|---|---|---|
| 1 | `GET /month-close?yearMonth=&state=` | The month overview: one month, every company (**new in step 1i**) |
| 2 | `GET /month-close/{companyId}/{yearMonth}` | One company's month (always `200` since step 1i) |
| 3 | `POST /month-close/{companyId}/{yearMonth}/close-earnings` | "Release last month" / "Release" (safe to repeat since step 1i) |
| 4 | `POST /month-close/all-companies/{yearMonth}/close-earnings` | "Release for all companies" (**new in step 1i**) |
| 5 | `POST /month-close/{companyId}/{yearMonth}/close-fully` | "Close fully" |
| 6 | `POST /month-close/{companyId}/{yearMonth}/challan-details` | Record challan details |

> **Late credits (since step 1h-3, plan §18 AP-2; supersedes the AI-24 note of step 1f):** a credit always keeps
> its work date (`creditDate`) but counts in its **payroll month** (`payrollMonth`, §6.1). A credit made while its
> work month is released (`EARNINGS_CLOSED`; e.g. a day approved from the 1st to billing day) counts in that month
> and starts `RELEASED` at once (since step 1i). A credit made, or released from `HELD`, after its work month was
> **fully** closed is paid in the first later month that isn't fully closed; a Salary credit is `PENDING` there
> until that month is released (plan §18 AR-20). So a month the company has fully closed never gets a new credit
> of that company, and its salary sheet and ECR/ESIC file never change; a worker's pay slip spans every company
> the worker had credits under, so it can still change while another of them hasn't fully closed the month.
> (Before step 1h-3 such a credit was created inside the closed month and stayed there; `V79` left those old rows
> where they were — re-seed development data to clear them.)
>
> **Only a month that has ended can be released or closed** (since step 1h-3, plan §18 AP-7; the text since step
> 1i, AR-15): the release (one company or all) and the full close check it in India time, right after the company
> check — `422 BUSINESS_RULE_VIOLATION` "December 2026 hasn't ended yet, so it can't be released or closed. It can
> be released from 1 Jan 2027." Disable "Release" and "Close fully" until then.

#### The month-close response (`PayrollMonthCloseResponse`)

Endpoints 2, 3, 5 and 6 answer `ApiResponse<PayrollMonthCloseResponse>`. Empty fields are left out of the JSON
(the API omits nulls everywhere):

| Field | Type | Notes |
|---|---|---|
| `id` | UUID, omitted when empty | the close row's id; **left out while the month has no close row yet** (an `OPEN` view, since step 1i) |
| `companyId` | UUID | |
| `yearMonth` | `yyyy-MM` | the payroll month |
| `state` | `PayrollMonthCloseState` | `OPEN`, `EARNINGS_CLOSED` (show it as "Released") or `FULLY_CLOSED`; `OPEN` also when there is no close row (reference at the end of this section) |
| `earningsClosedAt` | timestamp, omitted when empty | when the month was released |
| `earningsClosedBy` | ActorRef, omitted when empty | **New in step 1i.** Who released it: an admin, `{"id": "...", "name": "Priya Sharma", "userType": "ADMIN"}`, or the nightly job on billing day, `{"name": "System", "userType": "SYSTEM"}` (no `id`). Months released before step 1i show System |
| `fullyClosedAt` | timestamp, omitted when empty | when the month was fully closed |
| `fullyClosedBy` | ActorRef, omitted when empty | **New in step 1i.** Who fully closed it, the same shape (months fully closed before step 1i, and by the dev seeder, show System) |
| `trrn`, `challanNumber`, `challanFiledAt` | string, string, date; omitted when empty | the challan details (endpoint 6) |
| `pendingNet` | decimal, 2dp | **New in step 1i.** The company's Salary pay of this month still `PENDING`, as net pay: the sum over workers of each worker's month total, rounded up to the paisa (§3). `0.00` once the month is released |
| `releasedNet` | decimal, 2dp | **New in step 1i.** The month's `RELEASED` net pay, rounded the same way: its Daily, Hourly and Piece Rate pay, and its Salary pay once released (with the month, or at a worker's exit). `HELD` and `FORFEITED` credits are in neither total |
| `pendingCredits` | int | **New in step 1i.** How many `PENDING` credits the month holds: what "Release" would release now |
| `changed` | boolean | **New in step 1i.** On an action: `true` when this call moved the month's state, `false` on a repeat. Always `false` on the read and on challan details |
| `creditsReleased` | int | On the release: the credits this call turned from `PENDING` into `RELEASED`; `0` on every other call. **Renamed from `creditsAdvanced` in step 1i** |
| `figuresStatus` | `MonthFiguresStatus` | **New in step 2c.** Where the month's report figures come from: `PROVISIONAL` (not fully closed: worked out live; also when there is no close row), `FINAL` (frozen at "Close fully"), `CLOSED_BEFORE_ROUNDING` (fully closed before step 2c: the old figures) |
| `rounding` | `{workers, roundOff, roundingCredits, roundingTotal}`, omitted unless `FINAL` | **New in step 2c.** What "Close fully" froze: how many workers' months, the total of their Round off lines (2dp), how many `ROUNDING` credits were posted (none for a worker whose credits already added up to the net) and their total (6dp, what ATW paid) |

#### 1. `GET /?yearMonth=&state=` — the month overview (new in step 1i)
**Permission:** `payroll.close_month`

One row per company with `PENDING` or `RELEASED` credits paid in the month, so an admin sees at a glance which
companies still hold Salary pay and who released what.

| Param | Type | Notes |
|---|---|---|
| `yearMonth` | `yyyy-MM`, **required** | the payroll month. Any month works: the current month shows the Pending so far |
| `state` | `OPEN` / `EARNINGS_CLOSED` / `FULLY_CLOSED`, optional | only the companies whose month is in that state; `OPEN` also matches companies with no close row |
| `page`, `size` | standard paging | default size 100, max 500. **No `sort`:** the order is fixed, the highest `pendingNet` first, then the company id |

Response: `ApiResponse<PageResponse<PayrollMonthOverviewRowResponse>>`. Each row: `companyId`, `companyName`
("Unknown company" when the company was deleted), `state` (`OPEN` when there is no close row),
`earningsClosedAt` and `earningsClosedBy` (omitted when empty; as in the month-close response), `fullyClosedAt`
(omitted when empty), `pendingNet`, `releasedNet`, `pendingCredits` (as in the month-close response). A company
whose month holds only `HELD` or `FORFEITED` credits isn't listed.

A row of a **deleted company** ("Unknown company") is listed so its money stays visible, but that company's own calls
(the month view, its release and its full close) answer `404 Company not found`: release its month with "Release for
all companies" (endpoint 4), which, like the nightly release on billing day, starts from the credits and includes
deleted companies. Such a month can't be fully closed.

```json
{
  "success": true,
  "data": {
    "content": [
      {
        "companyId": "3c4d5e6f-7a8b-4c9d-8e0f-1a2b3c4d5e6f",
        "companyName": "Acme Builders Pvt Ltd",
        "state": "OPEN",
        "pendingNet": 152400.50,
        "releasedNet": 18240.00,
        "pendingCredits": 186
      },
      {
        "companyId": "7e8f9a0b-1c2d-4e3f-8a4b-5c6d7e8f9a0b",
        "companyName": "Shree Textiles",
        "state": "EARNINGS_CLOSED",
        "earningsClosedAt": "2027-01-02T05:00:00Z",
        "earningsClosedBy": {"id": "5e6f7a8b-9c0d-4e1f-8a2b-3c4d5e6f7a8b", "name": "Priya Sharma", "userType": "ADMIN"},
        "pendingNet": 0.00,
        "releasedNet": 96512.25,
        "pendingCredits": 0
      }
    ],
    "page": 0,
    "size": 100,
    "totalElements": 2,
    "totalPages": 1,
    "first": true,
    "last": true
  }
}
```

Errors: `VALIDATION_ERROR` (400): `yearMonth` missing ("Missing parameter 'yearMonth'") or not `yyyy-MM`, an
unknown `state`, or any `sort`: "The month overview has a fixed order (most Pending first) and can't be sorted."

#### 2. `GET /{companyId}/{yearMonth}`
**Permission:** `payroll.close_month`

Request: path `companyId` (UUID), `yearMonth` (`yyyy-MM`).

Response: the month-close response above, **always `200` since step 1i**: a month with no close row yet is an
`OPEN` view without an `id` (before step 1i it was a `404`). `changed` is `false` and `creditsReleased` `0`. Never
creates the row. Since step 1i it checks the company first.

```json
{
  "success": true,
  "data": {
    "companyId": "3c4d5e6f-7a8b-4c9d-8e0f-1a2b3c4d5e6f",
    "yearMonth": "2026-12",
    "state": "OPEN",
    "pendingNet": 152400.50,
    "releasedNet": 18240.00,
    "pendingCredits": 186,
    "changed": false,
    "creditsReleased": 0
  }
}
```

Errors: `RESOURCE_NOT_FOUND` ("Company not found": an unknown or deleted company), `VALIDATION_ERROR` (bad
`companyId`/`yearMonth`).

#### 3. `POST /{companyId}/{yearMonth}/close-earnings` — "Release last month"
**Permission:** `payroll.close_month`

Sec 9.2 stage 1 — *"1st, 10:00: Earnings close — no new attendance for the month. Salary workers' approved
pending earnings become withdrawable."* The path is unchanged; the screens call it **"Release last month"** (or
"Release" on a month's row). It works for any month that has ended, not only last month (ATW opens the window at
00:00 on the 1st, not the spec's 10:00: plan §18 AR-15).

Request: path params only, no body.

Business rules, in this order:
- The company must exist (`RESOURCE_NOT_FOUND` "Company not found").
- The month must have ended (India time): otherwise `422` "December 2026 hasn't ended yet, so it can't be
  released or closed. It can be released from 1 Jan 2027."
- Takes the month's exclusive lock (a Postgres advisory lock on company and month, which every credit writer for
  that month takes in shared mode), then finds or creates the `payroll_month_close` row and locks it.
- If the month is `OPEN` (or has no row): it becomes `EARNINGS_CLOSED`, with `earningsClosedAt` now and
  `earningsClosedBy` you; then **one bulk update** turns every `PENDING` credit of this company **paid in this
  month** (its `payrollMonth`: the month's own days, and any earlier month's day paid in it) into `RELEASED`
  (`releaseKind` `MONTH_RELEASE`, `releasedAt` now). `HELD`, `FORFEITED` and already `RELEASED` credits are left
  alone. The answer: `changed: true` and `creditsReleased` = the credits moved.
- **A repeat is safe:** on a month already released or fully closed it answers `200` with `changed: false`,
  `creditsReleased: 0` and the original time and actor (before step 1i: `500`). So two admins, the
  all-companies release and the nightly job can meet without an error.
- After the release, a credit of this month made later (a day approved from the 1st to billing day, a trial
  passed late) still counts in this month and starts `RELEASED` at once.
- **No anomaly check exists anywhere in this path.**

```json
{
  "success": true,
  "data": {
    "id": "96980944-ef84-5f66-937a-cf4f5c5ef57b",
    "companyId": "3c4d5e6f-7a8b-4c9d-8e0f-1a2b3c4d5e6f",
    "yearMonth": "2026-12",
    "state": "EARNINGS_CLOSED",
    "earningsClosedAt": "2027-01-02T05:00:00Z",
    "earningsClosedBy": {"id": "5e6f7a8b-9c0d-4e1f-8a2b-3c4d5e6f7a8b", "name": "Priya Sharma", "userType": "ADMIN"},
    "pendingNet": 0.00,
    "releasedNet": 170640.50,
    "pendingCredits": 0,
    "changed": true,
    "creditsReleased": 186
  }
}
```

Pressing it again returns the same body with `"changed": false` and `"creditsReleased": 0`.

Errors, in this order: `RESOURCE_NOT_FOUND` ("Company not found"), `BUSINESS_RULE_VIOLATION` (422: the month
hasn't ended, the message above), `VALIDATION_ERROR` (bad `companyId`/`yearMonth`).

#### 4. `POST /all-companies/{yearMonth}/close-earnings` — "Release for all companies" (new in step 1i)
**Permission:** `payroll.close_month`

Releases one month for every company that hasn't released it: each company with credits paid in that month whose
month is still `OPEN` (or has no close row), deleted companies included (the work starts from the credits). Each
company is released in its own transaction, exactly as endpoint 3 does, with you as `earningsClosedBy`, so one
failure doesn't undo the others. The literal `all-companies` segment never clashes with a company id.

Request: path `yearMonth` only, no body.

Response: `ApiResponse<MonthReleaseAllResponse>`:

| Field | Type | Notes |
|---|---|---|
| `yearMonth` | `yyyy-MM` | |
| `companiesReleased` | int | companies released by this call |
| `companiesAlreadyReleased` | int | companies whose month was already released or fully closed (counted before the run) |
| `creditsReleased` | int | `PENDING` credits turned `RELEASED` by this call, all companies together |
| `failures` | `[{id, reason}]` | one entry per company that couldn't be released: `id` is the company id, `reason` the server's text for a business rule, or "Unexpected error; see the server log." for anything else. Always present, often empty |

A repeat, or a month with no company left to release, releases nothing: `companiesReleased` and `creditsReleased`
are 0, `companiesAlreadyReleased` counts the companies already released, and `failures` is empty. The month must have
ended: otherwise `422` with endpoint 3's text, and nothing is released.

```json
{
  "success": true,
  "data": {
    "yearMonth": "2026-12",
    "companiesReleased": 11,
    "companiesAlreadyReleased": 3,
    "creditsReleased": 1240,
    "failures": [
      {"id": "8f9a0b1c-2d3e-4f4a-9b5c-6d7e8f9a0b1c", "reason": "Unexpected error; see the server log."}
    ]
  }
}
```

Errors: `BUSINESS_RULE_VIOLATION` (422: the month hasn't ended), `VALIDATION_ERROR` (bad `yearMonth`). Show
`failures` to the admin; pressing the button again retries only the companies still not released.

#### 5. `POST /{companyId}/{yearMonth}/close-fully` — "Close fully"
**Permission:** `payroll.close_month`

Sec 9.2 stage 2 — *"3rd, billing: Full close — remaining items system-approved at billing."* Since step 1h-4 the
"system-approved at billing" half runs on its own: on billing day the nightly job approves the attendance requests
still pending from earlier months (never a correction request, since step 2a-2: a person always decides one, plan
§18 AS-17), and each day this leaves final is credited. The full close itself stays this
admin action, and **since step 1i it moves no credit**: after the release no `PENDING` credit is left, and later
credits of the month start `RELEASED`.

Request: path params only, no body.

Business rules, in this order (since step 1i; plan §18 AR-6, AR-21):
1. The company must exist (`RESOURCE_NOT_FOUND` "Company not found").
2. The month must have ended (India time): otherwise `422` "December 2026 hasn't ended yet, so it can't be
   released or closed. It can be released from 1 Jan 2027."
3. Takes the month's exclusive lock, then reads the close row and locks it (never creates it).
4. Already `FULLY_CLOSED`: `200` with `changed: false`, nothing touched (a safe repeat, checked before the
   billing-day rule).
5. **Before the month's billing day** (India time): `422` "December 2026 can't be fully closed before its billing
   day, 5 Jan 2027: until then companies can still approve its attendance, and on billing day the system
   approves what is left." The billing date of a month is the billing day (the `BILLING_DAY` value in force today)
   of the month after it. If no Billing day value is in force (a configuration gap; it is seeded, so it shouldn't
   happen), the call answers `500` with code `PAYROLL_RATE_NOT_CONFIGURED`, e.g. "No value for the payroll setting
   BILLING_DAY (Billing day) on 2027-01-03.": fix it on the Payroll Settings screen (§6.6).
6. **Not released yet** (no close row, or `OPEN`): `422` "December 2026 can't be fully closed yet: it hasn't been
   released. Release it first ("Release last month"): that closes its earnings and releases its Salary pay."
   (Before step 1i: `500`.)
7. Released (`EARNINGS_CLOSED`): **since step 2c** it first works out every worker's month figures (rule P, §3)
   and saves them with their rows, and posts each worker's `ROUNDING` credit (§5), then it becomes `FULLY_CLOSED`,
   with `fullyClosedAt` now and `fullyClosedBy` you; `changed: true`, `creditsReleased: 0`, `figuresStatus: FINAL`
   and the `rounding` summary. All of it is one transaction under the month's lock: it all happens or none of it.

- **After the full close nothing more of this company counts in this month** (since step 1h-3, plan §18 AP-2),
  so its salary sheet and ECR/ESIC file never change (since step 2c they read the frozen figures) (a worker's pay slip spans every company, so it can still
  change while another of the worker's companies hasn't fully closed the month). A credit made later for one of
  its days (a late approval, or an unpaid trial that passes later) keeps its work date (`creditDate`) but is paid
  in the next month that isn't fully closed (its `payrollMonth`); a Salary credit is `PENDING` there until that
  month is released (plan §18 AR-20). A credit being written for this month while the close runs either
  finishes first or waits for the close and then goes to that next month.
- `FULLY_CLOSED` is **terminal** for this company and month: no code path reverts it. Since step 2a-2 a correction
  of one of its days posts a brand-new `CORRECTION` credit in the company's first later month that isn't released
  (plan §18 AS-6, §5), so the month's figures never change. When it is written, a correction never goes into a
  month that is only released (`EARNINGS_CLOSED`) either, unlike a late approval: there too it goes into the first
  later month that isn't released. A held correction moves at its trial's release like any held credit (§4).
- **Screen rule:** enable "Close fully" when the month is `EARNINGS_CLOSED` (shown as "Released"); before billing
  day the server answers the `422` of rule 5, so show its text. Known limit: an admin who fully closes on billing
  day before that night's 01:00 run makes the requests the night approves count in the next month (Pending
  there).

```json
{
  "success": true,
  "data": {
    "id": "96980944-ef84-5f66-937a-cf4f5c5ef57b",
    "companyId": "3c4d5e6f-7a8b-4c9d-8e0f-1a2b3c4d5e6f",
    "yearMonth": "2026-12",
    "state": "FULLY_CLOSED",
    "earningsClosedAt": "2027-01-02T05:00:00Z",
    "earningsClosedBy": {"id": "5e6f7a8b-9c0d-4e1f-8a2b-3c4d5e6f7a8b", "name": "Priya Sharma", "userType": "ADMIN"},
    "fullyClosedAt": "2027-01-05T06:30:00Z",
    "fullyClosedBy": {"id": "5e6f7a8b-9c0d-4e1f-8a2b-3c4d5e6f7a8b", "name": "Priya Sharma", "userType": "ADMIN"},
    "pendingNet": 0.00,
    "releasedNet": 171550.00,
    "pendingCredits": 0,
    "changed": true,
    "creditsReleased": 0,
    "figuresStatus": "FINAL",
    "rounding": {"workers": 42, "roundOff": 21.37, "roundingCredits": 41, "roundingTotal": 21.368125}
  }
}
```

(Its `releasedNet` grew after the release: days approved from 3 to 5 Jan still counted in December and started
`RELEASED`.) A refusal, for example on 3 Jan:

```json
{
  "success": false,
  "error": {
    "code": "BUSINESS_RULE_VIOLATION",
    "message": "December 2026 can't be fully closed before its billing day, 5 Jan 2027: until then companies can still approve its attendance, and on billing day the system approves what is left.",
    "timestamp": "2027-01-03T05:30:00Z",
    "traceId": "3b4c5d6e7f8091a2"
  }
}
```

Errors, in this order: `RESOURCE_NOT_FOUND` ("Company not found"); `BUSINESS_RULE_VIOLATION` (422): the month
hasn't ended, then (unless already fully closed) before billing day, then not released; `PAYROLL_RATE_NOT_CONFIGURED`
(500, no Billing day in force, rule 5); `VALIDATION_ERROR` (bad `companyId`/`yearMonth`).

#### 6. `POST /{companyId}/{yearMonth}/challan-details`
**Permission:** `payroll.close_month`

Sec 9.4 — *"last page carries TRRN and challan details"* — a manual admin entry reflecting an external
government-portal filing step this codebase cannot automate or compute.

Request (`RecordChallanDetailsRequest`): `{trrn?: string (max 50), challanNumber?: string (max 50),
challanFiledAt?: LocalDate}` — all three individually optional, but **at least one must be given**
(enforced in the service, not via a cross-field Bean Validation annotation).

Response: the month-close response above (since step 1i with the actors and totals); `changed` is `false` and
`creditsReleased` `0` (this action never touches a credit).

Business rules:
- Requires a **pre-existing** `payroll_month_close` row — unlike the release, this one never creates it; the
  month must have been released at least once first.
- **Deliberately not validated against the month's current state** — callable while `EARNINGS_CLOSED` or
  `FULLY_CLOSED` alike, since a real-world challan filing may need recording either side of the full close. (A
  close row is only ever created already on its way to `EARNINGS_CLOSED`, so this endpoint never finds one still
  `OPEN`.)
- A full-replace "dumb setter" — every call overwrites all three fields together; no partial-update/merge,
  no history of previous values kept.
- Does **not** check the company separately — a pre-existing month-close row already implies a real company.

Errors: `VALIDATION_ERROR` ("At least one of trrn/challanNumber/challanFiledAt must be given.", or
`trrn`/`challanNumber` over 50 chars), `RESOURCE_NOT_FOUND` ("No month-close record yet for this company and
month."), `MALFORMED_REQUEST`, `UNSUPPORTED_MEDIA_TYPE`.

#### `PayrollMonthCloseState` reference

| Value | Screen label | Meaning |
|---|---|---|
| `OPEN` | Open | Ongoing: new credits keep being paid in this company's month (made as attendance days become final, or by the sweep), and its Salary pay is `PENDING`. Also what a month with no close row reads as. |
| `EARNINGS_CLOSED` | **Released** | Reached by the release (endpoint 3 or 4, or the nightly job on billing day), only once the month has ended. Its Salary pay is `RELEASED`. Still takes credits (a day approved from the 1st to billing day, a trial passed late): since step 1i they start `RELEASED`. |
| `FULLY_CLOSED` | Fully closed | Reached by close-fully, from billing day. **Terminal** — no reopen operation exists anywhere in this codebase. Takes no new credit: a later credit for one of its days is paid in the next month that isn't fully closed. |

---

### 6.5 Reports — `/api/v1/admin/payroll/reports`

The four Sec 9.4 outputs — read-only, one calendar month at a time, all gated by the single permission
`payroll.view_reports`. None of the four paginate: each returns either a single object (payslip) or a plain
JSON array (the other three) — this is safe only because each query is naturally bounded to one worker's or
one company's one month of credits.

> **Rebuilt in step 1f (plan §18 AI-18).** The reports are now built from each credit's saved **lines**, so
> they show whatever components and statutory rows the Pay Structures and the Statutory screen define — no
> more fixed Basic/HRA/PF/ESIC columns. **Which credits count:** payslip, salary sheet and ECR/ESIC sum
> **payable** credits only (`PENDING` and `RELEASED` since step 1i; before, `OPEN`, `EARNINGS_CLOSED` and
> `PENDING_WALLET_CREDIT`); `HELD` (trial not passed yet) and `FORFEITED` credits are left out. The earning
> calendar lists **every** credit with its `status`. *(Since step 1i the payslip and the salary sheet also split
> the net into Pending and Released: `totalPendingNet` / `totalReleasedNet` and `pendingNet` / `releasedNet`.)*
> **Rounding:** month figures are CEILING-rounded to 2dp, each one on its own (§3), so a group list need not
> add up to its total to the paisa; the earning calendar and `lineItems` keep the credits' 6dp values.

> **By payroll month (since step 1h-3, plan §18 AP-7):** the pay slip, salary sheet and ECR/ESIC file take `month`
> as the **payroll month** — the credits paid in that month (`payrollMonth`, §6.1): normally the days worked in
> it, plus any day of an earlier month credited after that month was fully closed. Once a company fully closes a
> month, its salary sheet and ECR/ESIC file never change; a worker's pay slip spans every company the worker had
> credits under, so it can still change while another of them hasn't fully closed the month. The **earning
> calendar** takes `month` as the **work month** — the days worked in it, whatever month they are paid in —
> and shows each row's `payrollMonth`.

> **Missing or malformed parameters, common to all four:** `workerId`/`month`/`companyId` are all
> **required** query params with no `required = false`. Omitting one gives `VALIDATION_ERROR` (400)
> `Missing parameter '{name}'` (`GlobalExceptionHandler` handles Spring's
> `MissingServletRequestParameterException` since step 1b; before that it fell through to a 500). A
> **malformed** value (bad UUID, bad `yyyy-MM`) gives 400 `Invalid value for parameter '{name}'` via
> `MethodArgumentTypeMismatchException`.

#### `GET /payslip`
**Permission:** `payroll.view_reports`

Request: `workerId` (UUID, required), `month` (`yyyy-MM`, required) — the **payroll month** (since step 1h-3):
the credits paid in that month.

Response: `ApiResponse<PayslipResponse>` — a **single object**, not a list:

| Field | Shape | Notes |
|---|---|---|
| `workerId`, `workerCode`, `workerName`, `yearMonth` | | header; `yearMonth` is the payroll month (since step 1h-3) |
| `earnings[]` | `{payComponentId, name, kind, section, goesTo, amount, lineKind, workMonth}` | the month's earning lines summed per component and destination (`goesTo` = `WALLET` / `FUND`), sorted by section, then the component's place in the Pay Structure, then wallet before fund. `name` is the **payslip name** (the component's name when the payslip name is blank) and `kind` the component kind, both from the newest Pay Structure version the month's credits used. Overtime, night allowance and week-off work are lines here too (`section: EXTRA_PAY`). **`lineKind` and `workMonth` are new in step 2b:** every component entry has `lineKind` `COMPONENT` (a correction's change on the component is totalled into it) and no `workMonth`. After the component entries come the Fixed-mode month-end adjustments paid this month: one entry per (month adjusted, `goesTo`), oldest month first, with `lineKind` `MONTH_END_ADJUSTMENT`, named after the month it adjusts (e.g. "Month-end adjustment (Oct 2026)"), that month in `workMonth` (earlier than `yearMonth` when the difference was posted after that month was released), no `payComponentId` or `kind`, `section` `PAY_RATE_BREAKUP`, to the `WALLET`, either sign. So don't key the entries by `payComponentId` alone |
| `workerStatutory[]` | `{statutoryComponentId, categoryCode, name, amount}` | the worker's statutory rows summed per row (e.g. Employee PF, Employee ESIC), sorted by category, then name |
| `companyStatutory[]` | same shape | the company's statutory rows (Employer EPF, EPS, EDLI, Admin Charges, Employer ESIC, Gratuity) — shown for information, never taken from the worker |
| `deductions[]` | `{deductionId, deductionTypeId, payslipName, reason, amount}` | one per worker deduction that took money this month (its total for the month); `payslipName` is the deduction type's payslip name (its name when blank); `reason` is left out when empty |
| `totalGross` | 2dp | was `totalGrossEarning` |
| `totalWorkerStatutory` | 2dp | was `totalEmployeePf + totalEmployeeEsic` |
| `totalCompanyStatutory` | 2dp | was `totalEmployerPf + totalEmployerEsic + totalGratuity` |
| `totalDeductions` | 2dp | |
| `totalToFunds` | 2dp | **new**: the part of the gross paid into funds (e.g. Salary Bonus and EL), not to the wallet |
| `totalNet` | 2dp | to the wallet |
| `totalPendingNet` | 2dp | **New in step 1i.** The part of the net still `PENDING` (Salary pay waiting for its month's release or the worker's exit), a month total rounded up on its own |
| `totalReleasedNet` | 2dp | **New in step 1i.** The part of the net `RELEASED`, rounded up on its own. With `totalPendingNet` it can differ from `totalNet` by a paisa (§3), and until "Close fully" by the round off too (step 2c) |
| `figuresStatus` | `MonthFiguresStatus` | **New in step 2c.** `PROVISIONAL` while any of the worker's companies hasn't fully closed the month, else `CLOSED_BEFORE_ROUNDING` while any closed before step 2c, else `FINAL`; `PROVISIONAL` for an empty month |
| `netBeforeRounding` | 2dp, omitted only when every company's month closed before step 2c | **New in step 2c.** `totalGross − totalWorkerStatutory − totalToFunds − totalDeductions`, before the net is rounded |
| `roundOff` | 2dp, omitted only when every company's month closed before step 2c | **New in step 2c.** The Round off line: `totalNet − netBeforeRounding` (the sum of each company's; a company closed before step 2c adds 0). A slip that mixes such a company with a `FINAL` one is `CLOSED_BEFORE_ROUNDING` and still sends both fields: hide the rows only when the fields are absent |
| `companies[]` | `{companyId, companyName, figuresStatus, netRounding, gross, netBeforeRounding, roundOff, net}` | **New in step 2c.** Each company's own rounded month, by company id; the slip's totals add them up. `netRounding` (`UP_TO_RUPEE` / `PAISA`), `netBeforeRounding` and `roundOff` are left out for a `CLOSED_BEFORE_ROUNDING` company. Empty when every company closed before step 2c |
| `toRecover` | 2dp | **New in step 2a-2.** Pay already released that is owed back: the net of this month's `RELEASED` correction credits that are below zero, rounded like the negative net it is (toward zero, §3) and shown as a positive amount; `0.00` when none. **Since step 2b** it also counts this month's `RELEASED` month-end adjustments below zero, but only those released after some of their month's Salary day pay (a leaver's adjustment posted after the exit, or a difference paid after its month's release); one released together with the month's Salary days was netted in that release and doesn't count (§4). It is already inside `totalReleasedNet`, so since wallet v1 it lowers what the worker can withdraw (§4) |
| `corrections[]` | `{creditId, payrollCorrectionId, workDate, correctedCreditType, changeSummary, reason, grossChange, workerStatutoryChange, netChange, status, toRecover}` | **New in step 2a-2.** One entry per correction credit paid this month (`PENDING` or `RELEASED`, from every company on the slip), by work date, then when it was posted: the corrected day (`workDate`, which can be in an earlier month), the type of the credit corrected (`correctedCreditType`, e.g. `DAY`, `OVERTIME`), what changed (`changeSummary`, times in India time; left out when empty), the `reason`, the signed changes in gross, worker statutory and net (6dp, unrounded), `status` and `toRecover` (`true` for a `RELEASED` one below zero). Every total and list above already includes them, and they are line items too; this block only shows them on their own. An empty list when none. Month-end adjustments (step 2b) are not in this block |
| `lineItems[]` | `PayrollCreditResponse[]` (§6.1) | the month's payable credits, oldest work date first, 6dp, unrounded; each keeps its work date (`creditDate`), shows its `payrollMonth` and, since step 1i, its `status`, `vacancyType`, `releaseKind` and `releasedAt`. Since step 2a-2 the month's `CORRECTION` credits are line items too, and since step 2b its month-end adjustments (`creditType` `MONTH_END_ADJUSTMENT`) |

Removed in step 1f: `totalGrossEarning`, `totalBasic`, `totalHra`, `totalConveyance`, `totalBonus`, `totalEl`,
`totalEmployeePf`, `totalEmployeeEsic`, `totalEmployerPf`, `totalEmployerEsic`, `totalGratuity`,
`totalOvertimeGross` (overtime is now an `earnings[]` line).

Example — the Example 1 worker's month with one worked day (₹50 Food deduction) and one approved overtime
hour (fictional ids; amounts are illustrative of the shape):

```jsonc
{
  "success": true,
  "data": {
    "workerId": "2f3e4d5c-6b7a-4c8d-9e0f-1a2b3c4d5e6f",
    "workerCode": "WRK0001234",
    "workerName": "Suresh Kumar",
    "yearMonth": "2026-10",
    "earnings": [
      {"payComponentId": "c0000001-0000-4000-8000-000000000001", "name": "Basic", "kind": "BASIC_PAY", "section": "PAY_RATE_BREAKUP", "goesTo": "WALLET", "amount": 500.00, "lineKind": "COMPONENT"},
      {"payComponentId": "c0000001-0000-4000-8000-000000000002", "name": "HRA", "kind": "ALLOWANCE", "section": "PAY_RATE_BREAKUP", "goesTo": "WALLET", "amount": 250.00, "lineKind": "COMPONENT"},
      {"payComponentId": "c0000001-0000-4000-8000-000000000003", "name": "Conveyance", "kind": "BALANCE_OF_PAY_RATE", "section": "PAY_RATE_BREAKUP", "goesTo": "WALLET", "amount": 183.35, "lineKind": "COMPONENT"},
      {"payComponentId": "c0000001-0000-4000-8000-000000000004", "name": "Advance bonus", "kind": "STATUTORY_BONUS", "section": "BENEFITS", "goesTo": "WALLET", "amount": 41.65, "lineKind": "COMPONENT"},
      {"payComponentId": "c0000001-0000-4000-8000-000000000005", "name": "EL", "kind": "EARNED_LEAVE", "section": "BENEFITS", "goesTo": "WALLET", "amount": 25.00, "lineKind": "COMPONENT"},
      {"payComponentId": "c0000001-0000-4000-8000-000000000006", "name": "Overtime", "kind": "OVERTIME_PAY", "section": "EXTRA_PAY", "goesTo": "WALLET", "amount": 125.00, "lineKind": "COMPONENT"}
    ],
    "workerStatutory": [
      {"statutoryComponentId": "d0000001-0000-4000-8000-000000000001", "categoryCode": "EPF", "name": "Employee PF", "amount": 60.00},
      {"statutoryComponentId": "d0000001-0000-4000-8000-000000000006", "categoryCode": "ESIC", "name": "Employee ESIC", "amount": 3.75}
    ],
    "companyStatutory": [
      {"statutoryComponentId": "d0000001-0000-4000-8000-000000000005", "categoryCode": "EPF", "name": "Admin Charges", "amount": 2.50},
      {"statutoryComponentId": "d0000001-0000-4000-8000-000000000004", "categoryCode": "EPF", "name": "EDLI", "amount": 2.50},
      {"statutoryComponentId": "d0000001-0000-4000-8000-000000000002", "categoryCode": "EPF", "name": "Employer EPF", "amount": 18.35},
      {"statutoryComponentId": "d0000001-0000-4000-8000-000000000003", "categoryCode": "EPF", "name": "Employer EPS", "amount": 41.65},
      {"statutoryComponentId": "d0000001-0000-4000-8000-000000000007", "categoryCode": "ESIC", "name": "Employer ESIC", "amount": 16.25},
      {"statutoryComponentId": "d0000001-0000-4000-8000-000000000008", "categoryCode": "GRATUITY", "name": "Gratuity", "amount": 24.05}
    ],
    "deductions": [
      {"deductionId": "91be1373-7e04-5446-9763-40bb55a8e2d3", "deductionTypeId": "83126812-9aa0-4c77-b80e-9551e49cd45f", "payslipName": "Food", "reason": "Site canteen", "amount": 50.00}
    ],
    "totalGross": 1125.00,
    "totalWorkerStatutory": 63.75,
    "totalCompanyStatutory": 105.30,
    "totalDeductions": 50.00,
    "totalToFunds": 0.00,
    "totalNet": 1011.25,
    "totalPendingNet": 0.00,
    "totalReleasedNet": 1011.25,
    "toRecover": 0.00,
    "corrections": [],
    "lineItems": [
      // the DAY credit and the OVERTIME credit, each a PayrollCreditResponse exactly as in §6.1 (both RELEASED, AT_ONCE)
    ]
  }
}
```

The same worker's December 2026 slip after §6.1's correction example (5 Oct marked absent on 10 Dec; October was
already released, so both correction credits are paid in December). Every total and list includes them; the block
shows them on their own:

```jsonc
{
  // ...header, earnings, statutory, deductions and totals for December, the corrections included
  "toRecover": 1061.25,
  "corrections": [
    {"creditId": "1f0e9d8c-7b6a-4c5d-8e4f-3a2b1c0d9e8f", "payrollCorrectionId": "8f1e2d3c-4b5a-4c6d-9e7f-0a1b2c3d4e5f", "workDate": "2026-10-05", "correctedCreditType": "DAY", "changeSummary": "Marked absent (was 09:00–18:00)", "reason": "Manual entry made for the wrong day; the worker didn't work on 5 Oct", "grossChange": -1000.000000, "workerStatutoryChange": -63.750000, "netChange": -936.250000, "status": "RELEASED", "toRecover": true},
    {"creditId": "2a1b0c9d-8e7f-4a6b-9c5d-4e3f2a1b0c9d", "payrollCorrectionId": "8f1e2d3c-4b5a-4c6d-9e7f-0a1b2c3d4e5f", "workDate": "2026-10-05", "correctedCreditType": "OVERTIME", "changeSummary": "Marked absent (was 09:00–18:00)", "reason": "Manual entry made for the wrong day; the worker didn't work on 5 Oct", "grossChange": -125.000000, "workerStatutoryChange": 0.000000, "netChange": -125.000000, "status": "RELEASED", "toRecover": true}
  ],
  "lineItems": [
    // December's payable credits, the two CORRECTION credits among them (work date 2026-10-05)
  ]
}
```

The October 2026 slip of §6.1's month-end adjustment example (since step 2b): the 29 Salary day credits are summed
into the component entries as before, and the adjustment follows them, rounded half-up to the paisa by rule P
(`-248.138958` shows as `-248.14` since step 2c; `-248.13` before it, §3):

```jsonc
{
  // ...header for October 2026, then:
  "earnings": [
    // ...the month's component entries, each with "lineKind": "COMPONENT", then:
    {"name": "Month-end adjustment (Oct 2026)", "section": "PAY_RATE_BREAKUP", "goesTo": "WALLET", "amount": -248.14, "lineKind": "MONTH_END_ADJUSTMENT", "workMonth": "2026-10"}
  ],
  // ...statutory, deductions and totals: every total includes the adjustment (PENDING, so in totalPendingNet)
  "toRecover": 0.00,
  "corrections": [],
  "lineItems": [
    // the 29 SALARY_DAY credits, then the MONTH_END_ADJUSTMENT credit (creditDate 2026-10-31), all PENDING
  ]
}
```

If October's difference row from §6.1 (−124.069479, posted after October was released) is paid in November,
November's slip lists "Month-end adjustment (Oct 2026)" (`workMonth` `2026-10`, −124.07) after the component
entries, then November's own adjustment, if it has one ("Month-end adjustment (Nov 2026)").

Business rules:
- **One ATW slip per worker per month, aggregated across every company/assignment** that worker had a
  credit under that month — never scoped to one company.
- Payable credits only (see the box above): a day still `HELD` in an unpaid trial appears once it is released.
- **Pending and Released** (since step 1i): a Daily, Hourly or Piece Rate worker's net is all Released; a Salary
  worker's month is Pending until it is released (from the 1st, or on billing day at the latest) or the worker
  leaves. Show "Released" as officially credited, not as paid out (since wallet v1 it is what the worker can withdraw).
- **By payroll month** (since step 1h-3): a day of an earlier month credited after that month was fully closed
  (approved late, or an unpaid trial released) is on this month's slip, with its own `creditDate`. Once a
  company fully closes a month, its credits in it never change; the slip spans every company the worker had
  credits under, so it can still change while another of them hasn't fully closed the month.
- **Corrections** (since step 2a-2, plan §18 AS-23): the month's correction credits are in `corrections` and in
  every total. A correction is paid in the month of the credit it corrects while that month isn't released, else
  the first later month that isn't (§6.4), so a slip can show corrections of an earlier month's days. A correction
  is never written into a released month; a held one moves at its trial's release like any held credit (§4). Show
  `toRecover` as "to recover", never as money taken back (since wallet v1 it lowers what the worker can withdraw). Since step 2a-3 a late notice's arrears
  credits are in `corrections` too (§6.14): their `changeSummary` is the rate change (e.g. "Arrears: Employee ESIC
  0.75% → 1.00% from 01-Apr-2026"), their `reason` names the notice, `grossChange` is 0 and only the statutory
  changes.
- **Month-end adjustments** (since step 2b, plan §18 AU): the month's `MONTH_END_ADJUSTMENT` credits are in every
  total, in `lineItems`, and in `earnings` as entries of their own after the component entries, one per month
  adjusted (§5, §6.1). A difference posted after its month was released is paid in a later month, so a slip can
  show an earlier month's entry (its `workMonth`) next to this month's own. Two assignments of one worker in the
  same work month share that month's entry. They are not in `corrections`, and `toRecover` counts a released one
  below zero only under the rule in §4.
- Every month figure is CEILING-rounded to 2dp on its own (§3); `lineItems` stays at full 6dp precision.
- `workerId` existence **is** checked — an unknown or soft-deleted worker fails the whole request with a 404,
  rather than returning an empty payslip.
- No payable credits for this worker+month is **not** an error — `200` with every total `0.00` and empty
  lists.

Errors: `RESOURCE_NOT_FOUND` (unknown/soft-deleted `workerId`), `VALIDATION_ERROR` (malformed or
missing `workerId`/`month`, see the note above).

#### `GET /earning-calendar`
**Permission:** `payroll.view_reports`

Request: `workerId` (UUID, required), `month` (`yyyy-MM`, required) — the **work month** (the days worked;
since step 1h-3 the other three reports take the payroll month).

Response: `ApiResponse<List<EarningCalendarRowResponse>>` — one row per credit (**not** deduplicated per
calendar date — a day with a `DAY` and an `OVERTIME` credit produces two rows for that date), **every status**,
sorted by date, then credit type (since step 2a-2 a `CORRECTION` row comes after the day's own rows, several
corrections of one day by when they were posted; since step 2b a `MONTH_END_ADJUSTMENT` row comes after everything
else on its date, the month's last employed day, several adjustments by their number):

| Field | Notes |
|---|---|
| `creditId` | **new**: the credit's id (open its detail with `GET /payroll/credits/{id}`) |
| `creditDate` | the day worked; the calendar is by work date (name kept on purpose). A `MONTH_END_ADJUSTMENT` (since step 2b) is dated on the last employed day of the month it adjusts (a month line, not a day worked) |
| `payrollMonth` | **new in step 1h-3**: the month the credit is paid in (`yyyy-MM`), so its pay slip, salary sheet and ECR/ESIC file. Normally the same month; a day credited after its month was fully closed is paid in the next month that isn't |
| `companyId`, `companyName` | |
| `jobType` | the credit's `creditType` (name kept on purpose); since step 2b also `MONTH_END_ADJUSTMENT` |
| `correction` | **New in step 2a-2.** `true` on a correction credit's row (`jobType` `CORRECTION`), else `false` |
| `correctsCreditId` | **New in step 2a-2.** On a correction row only: the credit it corrects; left out otherwise |
| `trial` | **new**. On a `MONTH_END_ADJUSTMENT` row (since step 2b) `true` when it was written `HELD` with the month's undecided unpaid-trial days (it is released or forfeited with them) |
| `status` | **new**: the credit's money state (§4; since step 1i `HELD`, `PENDING`, `RELEASED` or `FORFEITED`): show `HELD` as "pending trial", `FORFEITED` as "not paid (trial failed)", `PENDING` as "Pending" and `RELEASED` as "Released" |
| `gross` | the credit's `grossAmount`, 6dp |
| `workerStatutory[]` | **new**: `{statutoryComponentId, categoryCode, name, amount}`, the worker's statutory lines of this credit (replaces `employeePf` / `employeeEsic`) |
| `workerStatutoryTotal` | **new**, 6dp |
| `fundTotal` | **new**, 6dp |
| `deductions[]` | `{deductionId, deductionTypeId, deductionTypeName, amount, recurring, reason}` — what each deduction actually took from this credit |
| `totalDeductionsApplied` | 6dp |
| `net` | the credit's `netAmount`, 6dp |

Example row (the overtime hour of the Example 1 day):

```json
{
  "creditId": "9e4d6ccb-eec7-559f-841e-dfefab25faa3",
  "creditDate": "2026-10-05",
  "payrollMonth": "2026-10",
  "companyId": "3c4d5e6f-7a8b-4c9d-8e0f-1a2b3c4d5e6f",
  "companyName": "Acme Builders Pvt Ltd",
  "jobType": "OVERTIME",
  "correction": false,
  "trial": false,
  "status": "RELEASED",
  "gross": 125.000000,
  "workerStatutory": [],
  "workerStatutoryTotal": 0.000000,
  "fundTotal": 0.000000,
  "deductions": [],
  "totalDeductionsApplied": 0.000000,
  "net": 125.000000
}
```

The same date's correction row of that overtime credit, after §6.1's correction example (paid in December 2026,
because October was already released):

```json
{
  "creditId": "2a1b0c9d-8e7f-4a6b-9c5d-4e3f2a1b0c9d",
  "creditDate": "2026-10-05",
  "payrollMonth": "2026-12",
  "companyId": "3c4d5e6f-7a8b-4c9d-8e0f-1a2b3c4d5e6f",
  "companyName": "Acme Builders Pvt Ltd",
  "jobType": "CORRECTION",
  "correction": true,
  "correctsCreditId": "9e4d6ccb-eec7-559f-841e-dfefab25faa3",
  "trial": false,
  "status": "RELEASED",
  "gross": -125.000000,
  "workerStatutory": [],
  "workerStatutoryTotal": 0.000000,
  "fundTotal": 0.000000,
  "deductions": [],
  "totalDeductionsApplied": 0.000000,
  "net": -125.000000
}
```

The month-end adjustment row of §6.1's example (since step 2b): the last row of 31 Oct 2026, a day with no
credit of its own here because it was an unpaid absence:

```json
{
  "creditId": "3e4f5a6b-7c8d-4e9f-8a0b-1c2d3e4f5a6b",
  "creditDate": "2026-10-31",
  "payrollMonth": "2026-10",
  "companyId": "3c4d5e6f-7a8b-4c9d-8e0f-1a2b3c4d5e6f",
  "companyName": "Acme Builders Pvt Ltd",
  "jobType": "MONTH_END_ADJUSTMENT",
  "correction": false,
  "trial": false,
  "status": "PENDING",
  "gross": -248.138958,
  "workerStatutory": [],
  "workerStatutoryTotal": 0.000000,
  "fundTotal": 0.000000,
  "deductions": [],
  "totalDeductionsApplied": 0.000000,
  "net": -248.138958
}
```

Business rules:
- Day-wise, full 6dp precision throughout — this is the one report **never** CEILING-rounded.
- **Check-in/check-out are deliberately absent** — this module cannot depend on the attendance module's
  lookup layer without recreating a Spring Modulith cycle. Join with
  `GET /api/v1/admin/attendance/reports/monthly` by date for the full in/out picture.
- `companyName` is batch-resolved once per distinct `companyId` across the whole result set, falling back to
  `"Unknown company"` if that lookup fails.
- The statutory lines and the deductions are read from each credit's saved lines in batched queries over the
  month's credits (no query per row, no recomputing).
- **Unlike payslip, there is no `workerId` existence check** on this identical parameter — an unknown/mistyped
  worker simply yields an empty array, `200`, never a 404.
- **Correction rows** (since step 2a-2, plan §18 AS-23): a correction credit is a row of its own on the day it
  corrects (its `creditDate`), with signed amounts and its own `payrollMonth`, which is later than the corrected
  day's month when that month was already released. `HELD` corrections are listed too, like every status.
- **Month-end adjustment rows** (since step 2b, plan §18 AU): a month line, not a day worked. Each adjustment is a
  row of its own dated on the month's last employed day, after everything else on that date: `jobType`
  `MONTH_END_ADJUSTMENT`, `correction` `false`, signed amounts, no statutory lines and no deductions. A later
  difference row of the same month has the same date and comes after the earlier ones, with its own
  `payrollMonth` (later when the month was already released). It never adds a day to any day count.

Errors: `VALIDATION_ERROR` (malformed or missing `workerId`/`month`, see the note above). No `RESOURCE_NOT_FOUND` case exists on this endpoint.

#### `GET /salary-sheet`
**Permission:** `payroll.view_reports`

Request: `companyId` (UUID, required), `month` (`yyyy-MM`, required) — the **payroll month** (since step
1h-3): the credits paid in that month.

Response: `ApiResponse<List<SalarySheetRowResponse>>` — one row per worker who had ≥1 payable credit at this
company this month:

| Field | Notes |
|---|---|
| `workerId`, `workerCode`, `workerName` | |
| `creditDaysCount` | **Changed in step 2a-2** (plan §18 AS-64): a date counts only when the worker has a `DAY` or `SALARY_DAY` credit for it paid this month and that credit plus its corrections paid this month nets above zero in gross. A day corrected to Absent drops out; a date whose only credit paid this month is extra pay (e.g. overtime approved a month late) doesn't count; a worked week-off is one day. A correction paid in a later month never adds or removes a day here (a closed month never changes; the later month shows the money only). Days of an earlier month paid this month (credited after that month's full close) count too, so it can exceed the days in the month. A worker whose month has money but no such date shows `0`. A month-end adjustment is never a day (since step 2b), so its date never counts on its own. Interim rule, for the CA to confirm (Open Questions item 17). *(From step 1f to step 2a-1: the distinct work dates among the month's payable credits.)* |
| `totalGross` | was `totalGrossEarning` |
| `earnings[]` | **new**: `{payComponentId, name, kind, section, goesTo, amount, lineKind}` — the earnings breakdown per component and destination (e.g. Bonus and EL, and whether they went to the wallet or a fund), in the payslip's order. Here `name` is the component's **name** (e.g. "Basic Pay"), not its payslip name. **`lineKind` is new in step 2b:** `COMPONENT` on every component entry; then, when the worker has month-end adjustments paid this month, one "Month-end adjustment" entry after the component entries (`lineKind` `MONTH_END_ADJUSTMENT`, no `payComponentId`, `kind` or `workMonth`, either sign), adding them all up whatever months they adjust (the pay slip shows them per month). `workMonth` is never set here |
| `totalToFunds` | **new** |
| `totalWorkerStatutory` | replaces `totalEmployeePf` + `totalEmployeeEsic` |
| `totalCompanyStatutory` | replaces `totalEmployerPf` + `totalEmployerEsic` + `totalGratuity` |
| `statutory[]` | **new**: `{statutoryComponentId, categoryCode, name, paidBy, amount}` — every statutory row, worker (`paidBy: WORKER`) and company (`paidBy: COMPANY`), sorted by category, worker before company, then name |
| `totalDeductions`, `totalNet` | |
| `pendingNet` | **New in step 1i.** The part of the worker's net at this company still `PENDING`, rounded up on its own |
| `releasedNet` | **New in step 1i.** The part `RELEASED`, rounded up on its own (with `pendingNet` it can differ from `totalNet` by a paisa, and until "Close fully" by the round off too) |
| `figuresStatus` | **New in step 2c.** `PROVISIONAL`, `FINAL` or `CLOSED_BEFORE_ROUNDING` (§3) |
| `netBeforeRounding`, `roundOff` | **New in step 2c.** As on the pay slip, for this company; left out for `CLOSED_BEFORE_ROUNDING` |

Example row (same worker and month as the payslip example; lists shortened):

```jsonc
{
  "workerId": "2f3e4d5c-6b7a-4c8d-9e0f-1a2b3c4d5e6f",
  "workerCode": "WRK0001234",
  "workerName": "Suresh Kumar",
  "creditDaysCount": 1,
  "totalGross": 1125.00,
  "earnings": [
    {"payComponentId": "c0000001-0000-4000-8000-000000000001", "name": "Basic Pay", "kind": "BASIC_PAY", "section": "PAY_RATE_BREAKUP", "goesTo": "WALLET", "amount": 500.00, "lineKind": "COMPONENT"}
    // ... one entry per component and destination, as on the payslip (but with the component names)
    // since step 2b, last, for a worker with month-end adjustments paid this month (e.g. §6.1's October example):
    // {"name": "Month-end adjustment", "section": "PAY_RATE_BREAKUP", "goesTo": "WALLET", "amount": -248.14, "lineKind": "MONTH_END_ADJUSTMENT"}
  ],
  "totalToFunds": 0.00,
  "totalWorkerStatutory": 63.75,
  "totalCompanyStatutory": 105.30,
  "statutory": [
    {"statutoryComponentId": "d0000001-0000-4000-8000-000000000001", "categoryCode": "EPF", "name": "Employee PF", "paidBy": "WORKER", "amount": 60.00}
    // ... one entry per statutory row, worker and company
  ],
  "totalDeductions": 50.00,
  "totalNet": 1011.25,
  "pendingNet": 0.00,
  "releasedNet": 1011.25
}
```

Business rules:
- **Per-company, that company's days only** — totaled across only that worker's credits for this one
  company+month. A worker who also worked for a second company that month gets an entirely separate row,
  visible only by calling this report again with that other `companyId`.
- Payable credits only. Built with SQL aggregates (no per-worker loops), so it stays fast for large companies.
- **Corrections** (since step 2a-2): the correction credits paid this month are in every amount, signed, so a
  month that holds little more than a reversal can show negative figures for a worker (Open Questions item 16).
- **Month-end adjustments** (since step 2b, plan §18 AU): the adjustments paid this month are in every amount,
  signed, and in the one "Month-end adjustment" earnings entry, whatever month they adjust; they never add a day
  to `creditDaysCount`. *Example:* a November sheet that pays October's late difference (−124.069479) and
  November's own adjustment (−102.564103) shows one entry of −226.63 (the sum, rounded once).
- Every money figure is a month figure rounded by rule P since step 2c, the Pending / Released parts CEILING-rounded
  on their own (§3). After "Close fully" the row reads the frozen figures (`figuresStatus` `FINAL`).
- `companyId` must exist (`CompanyLookupService.exists`) — checked unconditionally; 404 if not.
- Rows are sorted ascending by `workerCode` — `GET /ecr-esic-file` applies the identical sort.
- A worker who no longer resolves (soft-deleted/deleted) does **not** fail the request — falls back to
  `workerCode: "Unknown"`, `workerName: "Unknown worker"`.

Errors: `RESOURCE_NOT_FOUND` (`companyId` doesn't exist), `VALIDATION_ERROR` (malformed or
missing params). Zero payable credits this month is `200` with an empty array, not an error.

#### `GET /ecr-esic-file`
**Permission:** `payroll.view_reports`

Request: `companyId` (UUID, required), `month` (`yyyy-MM`, required) — the **payroll month** (since step
1h-3): the EPF/ESIC lines of the credits paid in that month; a fully closed month's file never changes.

Response: `ApiResponse<List<EcrEsicRowResponse>>` — one row per worker with EPF or ESIC lines on this
company's payable credits of the month:

| Field | Notes |
|---|---|
| `workerId`, `workerCode`, `workerName` | |
| `uanNumber`, `esicNumber` | left out when missing on file (see below) |
| `fields[]` | **new**: `{reportField, categoryCode, paidBy, wages, amount}` — one entry per report field and payer, **EPF and ESIC categories only** (Gratuity is not filed here); EPF first, then ESIC, the worker's entry before the company's, then by report field. `reportField` is the statutory row's "report field" (e.g. `ECR: employee share`, `ECR: EPS`, `ESIC file: IP share`); `wages` = the sum of the base amounts the rate was applied to, rounded half-up to the paisa; `amount` = the sum of the month's rounded statutory rows with that report field (rule P, §3; the same rows as the salary sheet's `statutory[]`) — **since step 2c**; before it, and still for a month fully closed before step 2c, both were rounded up to the paisa (CEILING, 2dp). Since step 2a-2 both include the signed base and amount differences of the month's correction credits |
| `figuresStatus` | **New in step 2c.** `PROVISIONAL`, `FINAL` or `CLOSED_BEFORE_ROUNDING` (§3) |

Removed in step 1f: `totalEmployeePf`, `totalEmployerPf`, `totalEmployeeEsic`, `totalEmployerEsic`.

Example row (the payslip example's month; fictional UAN/ESIC numbers):

```json
{
  "workerId": "2f3e4d5c-6b7a-4c8d-9e0f-1a2b3c4d5e6f",
  "workerCode": "WRK0001234",
  "workerName": "Suresh Kumar",
  "uanNumber": "100234567890",
  "esicNumber": "3412345678000111",
  "fields": [
    {"reportField": "ECR: employee share", "categoryCode": "EPF", "paidBy": "WORKER", "wages": 500.00, "amount": 60.00},
    {"reportField": "ECR: EDLI", "categoryCode": "EPF", "paidBy": "COMPANY", "wages": 500.00, "amount": 2.50},
    {"reportField": "ECR: EPS", "categoryCode": "EPF", "paidBy": "COMPANY", "wages": 500.00, "amount": 41.65},
    {"reportField": "ECR: admin charges", "categoryCode": "EPF", "paidBy": "COMPANY", "wages": 500.00, "amount": 2.50},
    {"reportField": "ECR: employer EPF", "categoryCode": "EPF", "paidBy": "COMPANY", "wages": 500.00, "amount": 18.35},
    {"reportField": "ESIC file: IP share", "categoryCode": "ESIC", "paidBy": "WORKER", "wages": 500.00, "amount": 3.75},
    {"reportField": "ESIC file: employer share", "categoryCode": "ESIC", "paidBy": "COMPANY", "wages": 500.00, "amount": 16.25}
  ]
}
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
- A missing `uanNumber`/`esicNumber` means that number is missing on file — already separately surfaced as a
  `payroll.manage_anomalies` worklist entry (`MISSING_UAN`/`MISSING_ESIC`, §6.3) by the credit engine itself,
  not generated by this endpoint.
- Same `companyId`-must-exist precondition, same ascending-`workerCode` sort, same `"Unknown"` fallback and the
  same payable-credits-only rule as salary-sheet.
- **Corrections** (since step 2a-2, plan §18 AS-23): a correction's statutory lines count in the month the
  correction is paid in, not the month of the day it corrects: their signed base and amount differences are added
  to that month's fields. What the file should show when a worker's month comes out negative is open for the CA
  (Open Questions item 16). Since step 2a-3 a late notice's `ARREARS` lines count the same way: their amounts are
  added to the month they are paid in, and their base of 0 adds no `wages`; whether the EPFO file's arrear columns
  should show them instead is open for the CA (Open Questions item 19).
- **Month-end adjustments** (since step 2b): an adjustment carries no statutory lines for now, so it is never in
  the file and adds no `wages`; whether its pay should count is open for the CA (Open Questions item 20).

Errors: identical shape to salary-sheet — `RESOURCE_NOT_FOUND` (`companyId` doesn't exist),
`VALIDATION_ERROR` (malformed or missing params).

#### `GET /min-wage`

**New in step 2g** (plan §18 BA). The minimum-wage report: where pay was topped up to the minimum wage, and where
Piece Rate workers earned below it, so an RM can ask the company to raise the rate. **Permission:**
`payroll.view_reports`.

| Query param | Type | Notes |
|---|---|---|
| `month` | `yyyy-MM` | **required**: the payroll month (§6.1 `payrollMonth`) |
| `companyId` | UUID | optional: one company; absent = every company. An unknown id → 404 `RESOURCE_NOT_FOUND` |

Returns a plain JSON array (not paginated), one row per company and vacancy with at least one day to report,
sorted by company name, then vacancy code. Worked out live from the credits: corrections count, `FORFEITED` credits
and month lines (month-end adjustment, rounding) don't.

| Field | Type | Notes |
|---|---|---|
| `companyId`, `companyName` | UUID, string | "Unknown company" if it can't be found |
| `vacancyId`, `vacancyCode` | UUID, string | "Unknown vacancy" (and a null id) if an assignment can't be found |
| `vacancyType` | string | `DAILY`, `HOURLY`, `SALARY` or `PIECE_RATE`: the type the credits were paid under |
| `workers` | int | workers with a day on this row |
| `toppedUpDays` | int | worker-days topped up to the minimum (each day once, however often corrected) |
| `topUpTotal` | decimal, 2dp | the top-up paid, corrections included, half-up to the paisa |
| `belowMinimumDays` | int | Piece Rate worker-days below the minimum with no top-up (switch Off), by each day's latest figures: a day corrected above the minimum drops off |

```json
[
  { "companyId": "…", "companyName": "Acme Foods", "vacancyId": "…", "vacancyCode": "VAC-101",
    "vacancyType": "DAILY", "workers": 10, "toppedUpDays": 200, "topUpTotal": 6000.00, "belowMinimumDays": 0 },
  { "companyId": "…", "companyName": "Acme Foods", "vacancyId": "…", "vacancyCode": "VAC-117",
    "vacancyType": "PIECE_RATE", "workers": 3, "toppedUpDays": 0, "topUpTotal": 0.00, "belowMinimumDays": 15 }
]
```

There is no drill-down endpoint yet: the credit list (§6.1) with `payrollMonth`, one assignment
(`vacancyApplicationId`) and `toppedUp=true` or `belowMinimumWage=true` lists that worker's credits, one call per
worker. It is a per-credit view (a corrected day shows each of its credits), so its count won't match the row's.
Nothing is emailed and no worklist entry is made yet (plan §18 BA-3).

---

### 6.6 Payroll Settings (payroll redesign, step 1c) — `/api/v1/admin/payroll/settings`

> **Replaces** the old `/api/v1/admin/payroll-rates` and `/api/v1/admin/payroll-settings` APIs and their six
> permission codes (`payroll_rate.view` / `.create` / `.toggle_status`, `payroll_setting.view` / `.create` /
> `.toggle_status`), deleted in step 1c. `V70` copied every non-statutory rate into Payroll Settings, then
> **dropped the `payroll_rate` table**; role grants of the old codes went with them (not remapped). Statutory
> rates (PF, ESIC, Gratuity) now come only from the Statutory screen (§6.9), which the credit engine reads too.
> Plan: `docs/payroll-redesign-plan.md` §4.4, §10, §11.
>
> **Step 1f:** the two keys only the old engine read, `DEFAULT_BONUS_PERCENT` and `DEFAULT_EL_PERCENT` (group
> "Today's engine (until step 1f)"), are deleted together with their rows (`V74`): 24 keys remained.
> Bonus and EL now come from each Pay Structure.
>
> **Step 1h-2:** two attendance keys are added in the "Attendance & vacancy" group, both in force from
> 01-Jan-2026 (`V78`): **`EARLIEST_CHECK_IN_HOURS`** ("Earliest check-in", 2 hours, whole 0 to 12) and
> **`FORGOTTEN_CHECKOUT_CUTOFF_HOURS`** ("Forgotten check-out cut-off", 4 hours, whole 1 to 12). **26 keys**
> after it (§7). What they do: `docs/attendance-api.md` §2.1.
>
> **Follow-up to step 1h-2 (23 Dec, plan §18 AO-Q1, AO-Q2):** together the two keys set a day's check-out
> **closing time**: the earlier of the shift end + the cut-off and the next date's check-in opening, never before
> the shift end. Vacancy publish refuses overtime that could never be recorded before it (§6.12). Both `usedFor`
> texts say so (§7).
>
> **Step 1h-4 (24 Dec, plan §18 AJ-20, AL-7):** one key is added in the "Billing" group, in force from
> 01-Jan-2026 (`V81`): **`BILLING_DAY`** ("Billing day", 5 of the month, whole 2 to 28 (2 to 7 since step 1i); the spec says the 3rd,
> AJ-20 chose the 5th, and a Super Admin can change it like any key). **27 keys** now (§7). On that day of each
> month, at 01:00 India time, the nightly job approves the attendance requests still pending from earlier months
> *(since step 2a-2 never a correction request, plan §18 AS-17)* (`docs/attendance-api.md`). The preview now
> returns `warnings`, and scheduling a lower cut-off or a higher Earliest check-in (more hours before the shift
> start) can warn (below).
>
> **Step 1i (24 Dec, plan §18 AR-8, AR-21, AR-24):** `BILLING_DAY` takes a whole number from **2 to 7** (it was 2
> to 28) until the lawyer answers on the Code on Wages deadlines; a value outside is refused like any other range
> error. The seeded 5 stays valid. Billing day now also ends the Salary release window: at 01:00 that day the
> nightly job releases last month's Salary pay for every company nobody released (§6.4), and a month can be fully
> closed only from its billing day. Its `usedFor` text: "On this day of each month (at 01:00) the system approves
> the attendance requests still pending from earlier months and releases last month's Salary pay if nobody did. A
> month can be fully closed from its billing day." A schedule moving billing day later than a month's release
> doesn't undo it.
>
> **Step 2d (26 Dec, plan §18 AV-4, AV-9, AV-17):** the preview gains `impact`: the running vacancies, workers and
> companies the change reaches, by the setting's reach (below). Scheduling or cancelling a change of a setting that
> reaches running vacancies now emails the owners of their companies (§6.15); the eight settings that reach none
> email nobody.

**One list of dated settings** for everything that isn't statutory law: month & time, legal limits,
deductions, piece rate, cancellation, funds, alerts, the attendance & vacancy keys (moved, unchanged) and
billing (§7). A key's value is in force from its
`effectiveFrom` until the next one. Changing one is **"Schedule a change"**: a new value from a **future**
date, with a reason. It applies to all companies from that date; earlier dates keep the old value, and closed
months never change. A scheduled change can be cancelled before its date; a value in force can't (schedule a
new one). All values seeded by `V70` are in force from 01-Jan-2026, and so are the keys added later (`V78`,
`V81`).

| Method & path | Permission | Notes |
|---|---|---|
| `GET /` | `payroll.setup_view` | query `asOf` (default today). Every key in screen order with its `current` value on `asOf` and its `upcoming` changes. |
| `GET /{key}/history` | `payroll.setup_view` | One key's rows, newest date first, cancelled ones included. |
| `POST /preview` | Super Admin | Same body as `POST /`; the same checks except the reason; saves nothing; returns the impact text, since step 1h-4 the `warnings` saving would give, and since step 2d `impact` (who the change touches). |
| `POST /` | Super Admin | Schedule a change. Since step 2d it emails the affected companies (below). |
| `DELETE /{id}` | Super Admin | Cancel a scheduled change. Since step 2d it tells the companies that were emailed about it (below). |

A setting (`PayrollSettingResponse`): `key`, `group`, `groupLabel`, `label`, `type` (`NUMBER`, `CHOICE`,
`MONTH_DAYS`, `TIME_WINDOW`, `CANCELLATION_WINDOWS`), `unit` (e.g. `hours`, `%`, `₹`, `×`), `changesOnlyFromFirstOfMonth`,
`usedFor`, `choices` (`[{value, label}]`, `CHOICE` only), `limits` (`{min, minExclusive, max, wholeNumber}`,
`NUMBER` only), `current` and `upcoming`. Each row: `{id, key, value, displayValue, effectiveFrom, reason,
status (ACTIVE|CANCELLED), createdBy {id, name, userType}, createdAt}`; `displayValue` is how the screen prints
it (e.g. `8 hours`, `₹7,000`, `8.33%`, `22:00–06:00`, `Calendar (28–31)`, `Warn`).

Body of `POST /` and `POST /preview` (`ScheduleSettingChangeRequest`): `{key, value, effectiveFrom, reason}`;
`value` is JSON in the key's shape:

| `type` | `value` | Example |
|---|---|---|
| `NUMBER` | a number | `8` |
| `CHOICE` | one of `choices[].value` | `"WARN"`, `"ON"`, `"WITH_EACH_CREDIT"` |
| `MONTH_DAYS` | `{mode: "CALENDAR"}` or `{mode: "FIXED", days: 20–31}` | `{"mode": "FIXED", "days": 26}` |
| `TIME_WINDOW` | `{start, end}` as `HH:mm`; may cross midnight | `{"start": "22:00", "end": "06:00"}` |
| `CANCELLATION_WINDOWS` | `[{withinHours, percent}]`: the first has `withinHours: null` (no applicant, or more time left than the next window), then "within X h" windows with fewer hours each and a % that never goes down; each % is 0–100 | `[{"withinHours": null, "percent": 0}, {"withinHours": 24, "percent": 25}, {"withinHours": 12, "percent": 50}, {"withinHours": 3, "percent": 100}]` |

Rules — 422 `BUSINESS_RULE_VIOLATION`, one `fieldErrors` entry per problem; one problem gives its own message,
several give `The change has N problems. Fix them and try again.`:
- `Reason is required.` (not checked by preview); max 500 characters.
- `Pick a future date.`; Month days changes only from the 1st of a month.
- The value fits its type and the key's limits, e.g. `Normal working-day hours must be between 1 and 24
  hours.`, `GST must be between 0% and 100%.`, `Bonus base ceiling must be above ₹0.`, `Earliest check-in must be
  between 0 and 12 hours.`, `Forgotten check-out cut-off must be a whole number.`, `Billing day must be between 2
  and 7 of the month.`
- `A change from 01-Jan-2027 is already scheduled. Cancel it first.`
- `That is already the value on 01-Jan-2027.`
- Grace period minimum ≤ default ≤ maximum, on the date and on every later date one of the three changes:
  `On 01-Jan-2027 the grace period would be minimum 10, default 5 and maximum 60 minutes: the default must be
  between the minimum and the maximum.` (also checked when cancelling).

`POST /` and `DELETE /{id}` return `PayrollSettingChangeResponse` `{setting, message, warnings}`, e.g.
`Normal working-day hours changes to 9 hours from 01-Jan-2027. Until then the current value stays.` and
`Scheduled change cancelled.` Cancel errors: 404 `Payroll setting change not found`; `This change was already
cancelled.`; `This value is in force since 01-Jan-2026. A value in force can't be cancelled; schedule a new
change instead.` Cancelling warns about each later change of the same key (`The later change from … was
scheduled while this one was, so check that it still makes sense.`). Since step 1h-4 scheduling a change can warn
too (before, its `warnings` was always empty): the overtime warning below, the same text the preview gives.

**Since step 2d scheduling or cancelling a change emails the affected companies** (plan §18 AV-1, AV-9, AV-13): right
after it commits, the owner of each company with a running vacancy the setting reaches (the companies `impact`
counts, below) is emailed, and a cancel tells the companies that were emailed about the change. The eight settings
of reach "none" (`companiesNotified: false` in the preview) email nobody: `STATUTORY_MIN_BONUS_PERCENT`,
`STATUTORY_MIN_OVERTIME_MULTIPLIER`, `STATUTORY_MIN_EL_DAYS_SALARY`, `SALARY_MIN_WAGE_CHECK_DAYS`,
`GROSS_PAY_CAP_ENFORCEMENT`, `AUTO_REFILL_MIN_DAYS_REMAINING`, `TRIAL_MAX_DAYS_SALARY` and `TRIAL_MAX_HOURS_OTHER`.
The responses don't change; the change-notices list (§6.15) shows who was told. The email doesn't give the change's
`reason`: a Payroll Settings reason is internal, kept for the audit trail only (the field's Swagger text says "Kept
for the audit trail; not sent to companies."), while statutory and minimum wage reasons are emailed.

`POST /preview` returns `{key, effectiveFrom, valueBefore, displayBefore, valueAfter, displayAfter, text,
warnings, impact}` (`warnings` since step 1h-4 and `impact` since step 2d, see below). `text` reads:
`Impact preview (example): 8 hours → 9 hours. Applies from 01-Jan-2027 for all companies (it follows the
date): earlier dates keep the old value, and closed months never change.`, plus a worked example for Month days
(salary ₹20,000, 31-day month, 2 unpaid absences), the cancellation windows (Daily ₹1,000, 5 booked workers,
cancelled 10 h before the shift) and the Piece Rate one-day wage (4 booked workers, cancelled within 3 h).
**Month days set to Fixed (step 1f, plan §18 AI-8; step 2b, plan §18 AU):** saved and shown, never refused. The
Salary day credits still use the calendar days; since step 2b a month-end adjustment credit at the end of each
Salary month applies Fixed (§5). The preview text then ends with `Fixed adds a month-end adjustment line to each
Salary worker's month. Until the CA confirms how statutory treats it, the line carries no PF, ESIC, Bonus or EL, so
keep Calendar in production.` (until step 2b it ended with `Payroll pays calendar days until the Fixed month-end
adjustment arrives (Phase 2).`). For example: `Impact preview (example): Calendar (28–31) → Fixed: 26 days.
Applies from 01-Jan-2027 for all companies (it follows the date): earlier dates keep the old value, and closed
months never change. Example (salary ₹20,000, 31-day month, 2 unpaid absences): ₹18,709.68 now → ₹18,461.54.
Fixed adds a month-end adjustment line to each Salary worker's month. Until the CA confirms how statutory treats
it, the line carries no PF, ESIC, Bonus or EL, so keep Calendar in production.` A change back to Calendar adds no
note.

**`warnings`: the overtime warning (since step 1h-4, plan §18 AO-Q2's reverse case).** The preview's `warnings`
(`string[]`, always present, usually empty) lists what saving would warn about; `POST /` returns the same text in
its `warnings`. Today there is one warning, and it never blocks: lowering the "Forgotten check-out cut-off", or
raising the "Earliest check-in", so that overtime could no longer be recorded on **published** vacancies that allow
overtime and still run then. Their locked Overtime Pay "starts after" hours no longer fit before the day stops
taking its check-out (the reverse of the publish block, §6.12 "The overtime block"). The rules:

- Only vacancies whose overtime could be recorded with the old value and no longer can with the new one are
  named: at most 10 by code, then `and K more`.
- The day checked is the change's date for the cut-off, and the day before it for the earliest check-in (that
  day's check-out stops when the changed date's check-in opens); the warning names that day's shift.
- Not counted, as at publish: the company's grace, and later scheduled changes of either setting.

Example (the cut-off lowered from 4 to 1 hour from 10-Jan-2027; VAC0000001 runs 09:00–18:00 and its overtime
starts after 1 h):

`From the 10-Jan-2027 shift, no overtime could be recorded on 1 published vacancy that allows it: a check-out would be taken only until before the overtime starts. VAC0000001 (starts after 1 h; check-out taken until 1 h after the shift end). This vacancy is already published, so its “starts after” hours are locked. Publishing checks overtime against the settings in force on the day of publishing, so a vacancy published before this change takes effect isn't checked against it.`

With two or more vacancies it reads `… on 12 published vacancies that allow it: …` and, after the list,
`These vacancies are already published, so their “starts after” hours are locked. Publishing checks overtime …`
(the same last sentence); a vacancy left with no check-out time after its shift end at all reads
`VAC0000100 (starts after 1 h; no check-out after the shift end)`. Show each warning as a yellow notice on the
preview step and on the saved change's toast or banner; never disable Save for it.

**`impact`: who the change touches (since step 2d, plan §18 AV-8, AV-9, AV-17).** The block of §6.9 ("`impact`: who
and what the change touches", every field explained there), counted on the change's date by the setting's reach:
the running vacancies (published, ending on or after `effectiveFrom`) it reaches, their workers assigned today and
their companies, with the top 10 by workers. There is **no money block** for a setting (`statutoryMoney`,
`minimumWageMoney` and `alreadyCredited` are always left out): `text` keeps the worked examples. `companiesNotified`
says whether scheduling (and later cancelling) the change emails those companies' owners. Each key's reach:

| Reach | Keys | `scope` | Its line in `notes` |
|---|---|---|---|
| Every running vacancy | `NORMAL_WORKING_DAY_HOURS`, `BONUS_BASE_CEILING`, `MAX_TOTAL_DEDUCTION_PERCENT`, `MIN_WAGE_WALL`, `CANCELLATION_WINDOWS`, `GRACE_PERIOD_DEFAULT_MINUTES`, `GRACE_PERIOD_MIN_MINUTES`, `GRACE_PERIOD_MAX_MINUTES`, `EARLIEST_CHECK_IN_HOURS`, `FORGOTTEN_CHECKOUT_CUTOFF_HOURS`, `AUTO_EXIT_ABSENCE_DAYS`, `GST_PERCENT`, `BILLING_DAY`, `MONTH_END_NET_ROUNDING` (step 2c) | `Every running vacancy` (for `BONUS_BASE_CEILING`: `Every running vacancy (the bonus base ceiling counts only where Statutory Bonus uses the government ceiling)`) | `Every running vacancy is counted: the setting applies to all of them from its date, and changes a day's pay or cost only where its rule comes into play.` |
| Salary | `MONTH_DAYS`, `BONUS_EL_PAYOUT_SALARY` | `Running Salary vacancies` | `Only Salary vacancies use this setting, so only they are counted.` |
| Daily, Hourly and Piece Rate | `BONUS_EL_PAYOUT_OTHER` | `Running Daily, Hourly and Piece Rate vacancies` | `Only Daily, Hourly and Piece Rate vacancies use this setting, so only they are counted.` |
| Piece Rate | `PIECE_RATE_MIN_WAGE_TOP_UP`, `CANCELLATION_PIECE_RATE_DAY_WAGE` | `Running Piece Rate vacancies` | `Only Piece Rate vacancies use this setting, so only they are counted.` |
| The night shift window's | `NIGHT_SHIFT_WINDOW` | `Running vacancies whose shift overlaps the night shift window, before or after the change` | `A vacancy is counted when any part of its shift falls in the old or the new night shift window.` (a vacancy without shift times counts too) |
| None (`companiesNotified: false`) | `STATUTORY_MIN_BONUS_PERCENT`, `STATUTORY_MIN_OVERTIME_MULTIPLIER`, `STATUTORY_MIN_EL_DAYS_SALARY`, `SALARY_MIN_WAGE_CHECK_DAYS`, `GROSS_PAY_CAP_ENFORCEMENT`, `AUTO_REFILL_MIN_DAYS_REMAINING`, `TRIAL_MAX_DAYS_SALARY`, `TRIAL_MAX_HOURS_OTHER`: only new Pay Structures, new vacancies or internal checks read them | `This setting is used only for new Pay Structures, new vacancies or internal checks: no running vacancy changes, and no notice is sent.` | `No running vacancy is counted, and saving the change emails no company.` (the only note; nothing is counted) |

For every reach but "none", `notes` starts with `Counts are the vacancies published and running on or after
{dd-MMM-yyyy} and the workers assigned to them today.`, then the reach's line. The counts are a forecast from today's
vacancies and assignments: a vacancy published or a worker assigned later isn't in them.

Example: Normal working-day hours 8 → 9 hours from 01-Jan-2027 (fictional ids):

```json
{
  "success": true,
  "data": {
    "key": "NORMAL_WORKING_DAY_HOURS",
    "effectiveFrom": "2027-01-01",
    "valueBefore": 8,
    "displayBefore": "8 hours",
    "valueAfter": 9,
    "displayAfter": "9 hours",
    "text": "Impact preview (example): 8 hours → 9 hours. Applies from 01-Jan-2027 for all companies (it follows the date): earlier dates keep the old value, and closed months never change.",
    "warnings": [],
    "impact": {
      "countedOn": "2027-01-01",
      "scope": "Every running vacancy",
      "vacancies": 5,
      "workers": 37,
      "companies": 3,
      "companiesNotified": true,
      "topCompanies": [
        {"companyId": "1d2e3f4a-5b6c-4d7e-8f90-a1b2c3d4e5f6", "companyName": "Acme Packaging Pvt Ltd", "vacancies": 2, "workers": 20},
        {"companyId": "2e3f4a5b-6c7d-4e8f-9a0b-b2c3d4e5f6a7", "companyName": "Sunrise Logistics", "vacancies": 2, "workers": 12},
        {"companyId": "3f4a5b6c-7d8e-4f9a-8b1c-c3d4e5f6a7b8", "companyName": "Green Valley Foods", "vacancies": 1, "workers": 5}
      ],
      "notes": [
        "Counts are the vacancies published and running on or after 01-Jan-2027 and the workers assigned to them today.",
        "Every running vacancy is counted: the setting applies to all of them from its date, and changes a day's pay or cost only where its rule comes into play."
      ]
    }
  }
}
```

A setting of reach "none" (e.g. `TRIAL_MAX_DAYS_SALARY`) answers, whatever is running:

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

Who reads them: attendance (grace period, auto-exit, and since step 1h-2 the **earliest check-in** — check-ins and
manual entries outside a shift's window are refused, read as in force on the shift's date — and the **forgotten
check-out cut-off**; since the follow-up to step 1h-2 the two set a day's check-out **closing time**: the earlier of
the shift end + the cut-off in force on the shift's date and the next date's check-in opening, with the earliest
check-in in force on that next date, never before the shift end; a check-out after it is refused and the day is
flagged), vacancy (auto-refill, trial caps, salary minimum-wage check days, normal hours, bonus legal minimum, gross
pay cap enforcement, **night shift window** — no longer hardcoded; since the follow-up to step 1h-2 also the earliest
check-in and the cut-off in force today, for the publish quote's overtime block, §6.12), the **credit engine** since step 1f (normal working-day hours, bonus base ceiling, GST, the Piece
Rate minimum-wage top-up, the two Bonus/EL payout choices — "with each credit" or "into the fund" — the night
shift window, Month days (saved in each credit's snapshot), **maximum total deductions** and the
**minimum-wage wall**), Pay Structures (legal limits, Try it assumptions) and, since step 1h-4, attendance's
nightly job (**Billing day**, for the billing-day approvals; with no value in force they are skipped and logged).
A missing value for a key a caller needs is an error, never a silent default: for the credit engine the day isn't
credited and the sweep reports `Payroll Settings are incomplete on {date}: set {labels}.` (`docs/attendance-api.md`
§4.6; since step 1h-3 the background credit fails the same way, §2.4 there). Since step 1h-4 such a day is retried
on its own: the outbox job sends its credit again (about 15 minutes later, then less and less often: 8 tries over
about 16 hours), and the nightly walk at 01:00 tries it every night, logging the same message on the server. Once
the cause is fixed, "retry now" credits the day at once and lists any problem left in its `problems[]`.

---

### 6.7 Deduction Types (payroll redesign, step 1c) — `/api/v1/admin/payroll/deduction-types`

The list behind every worker deduction (§6.2), grown **without a code change** (`V71`). Seeded: Food,
Accommodation, Travel (no approval) and Custom (needs approval, payslip name `Other deduction`). Types are
**never deleted**: an Inactive type can't be used for new deductions, and existing ones keep applying.

| Method & path | Permission | Notes |
|---|---|---|
| `GET /` | `payroll.deduction_type_manage`, `deduction.view` or `deduction.create` | query `status` (`ACTIVE`/`INACTIVE`, optional). In screen order (`displayOrder`, then name). The deduction screens use it for their picker and filter. |
| `POST /` | `payroll.deduction_type_manage`; **Super Admin** when `needsApproval` is `false` | Add a type; it goes last and is Active. |
| `PUT /{id}` | `payroll.deduction_type_manage`; **Super Admin** to switch `needsApproval` from `true` to `false` | Edit name, payslip name, needs approval. |
| `PATCH /{id}/status` | `payroll.deduction_type_manage` | `{status: ACTIVE\|INACTIVE}` — an explicit target, never a toggle. |

Why the Super Admin rule (step 1c decision U1): otherwise one admin could switch Custom's approval off, add an
unchecked deduction and switch it back. It is a 403 `ACCESS_DENIED`, like every permission refusal.

A type (`DeductionTypeResponse`): `{id, name, payslipName, needsApproval, displayOrder, status, createdAt,
updatedAt}`. Add/edit/status return `{deductionType, message}`, e.g. `Added Uniform wash. No code change
needed.`, `Saved Meals. Deductions already made keep the approval they started with.`, `Travel is now
Inactive: new deductions can't use it; existing ones keep applying.`, `Travel is already Inactive.`

Body of add/edit (`DeductionTypeRequest`): `{name, payslipName, needsApproval}`. Rules (422, one `fieldErrors`
entry per problem, same message style as §6.6): `Name is required.`; a name is unique **ignoring capital
letters and all spaces** (`“f O o D” already exists (names ignore capital letters and spaces).`, backed by a
unique index); names and payslip names at most 100 characters; a blank payslip name means the name;
`Choose whether this type needs approval.` Spaces are tidied (runs collapsed, ends trimmed). 404 `Deduction
type not found`.

---

### 6.8 Pay components & statutory mappings (removed in redesign step 1b)

The old `/api/v1/admin/pay-components` API (the pay component catalog and its statutory mappings) and its six
permission codes (`pay_component.view` / `.create` / `.toggle_status` and
`pay_component_statutory_mapping.view` / `.create` / `.toggle_status`) were deleted in step 1b (`V69`); any
role grants went with them. **Pay Structures (§6.10) replace them.**

The old rows were kept read-only (no API) in `legacy_pay_component` and
`legacy_pay_component_statutory_mapping` while two old calculations still read them. Steps 1e and 1f moved
both onto the new engine, and **step 1f dropped both legacy tables (`V74`)**. Which components count for the
statutory base and the 50% add-back is now each Pay Structure's own setting.

---

### 6.9 Statutory components (payroll redesign, step 1a) — `/api/v1/admin/payroll/statutory-categories`

> **Screen:** build it to look like the clickable mockup [payroll-redesign-mockup.html](payroll-redesign-mockup.html)
> (v3.5); [payroll-ui-guide.md](payroll-ui-guide.md) maps the screen to these endpoints.
>
> **Read by the credit engine.** The old payroll rates are gone (`V70`). Since step 1f every credit saves one
> statutory line per row worked out, with the rate row it used (`statutoryComponentRateId`, §6.1), version in
> force on the credit date (a category or row Inactive on the date counts as 0; no version in force is an
> error). A row added here later shows up on new credits without a code change. Plan:
> `docs/payroll-redesign-plan.md` §4.2, §9.1, §10, §11.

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
   since step 2a-3 payroll posts arrears for the credits already made when it only changes rates, §6.14), and
   never before the category's first version.
   `lateNotice` with a future date is refused. One live version per category per date.
2. `reason` always required. Since step 2d it is also shown to the owners of the affected companies in the change
   notice email (§6.15).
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
("made from the older values, check it"); a back-dated change (a late notice, below); nothing changes
compared with the version before. Cancelling warns about any later change made while it was scheduled.

**The late-notice warning** (since step 2a-3, plan §18 AT-9) says what payroll will do with the credits already
made for the notice's dates, from the comparison with the live version it replaces. `{range}` is "from
{dd-MMM-yyyy}", plus " to {the day before the next live version}" when a later version is saved:

- Only rates change: "Back-dated change (late government notice): credits already made {range} get arrears for the
  rate change (Employee ESIC 0.75% → 1.00%), one correction credit per credit, paid in the first month that isn't
  released. Payroll posts them right after you save and checks again every night." (each rate change written like
  that, joined by "; "; rates with at least two decimals).
- Only names or report fields change: "Back-dated change (late government notice): only names or report fields
  change, so no credit already made changes." (when nothing at all changes, the "nothing changes" warning comes as
  well).
- More than rates: "Back-dated change (late government notice) that isn't only a rate change (the wage ceiling of
  Employee PF changed): payroll works out no arrears for credits already made {range}. Settle what they owe by hand
  (CA list item 16)." (every reason, joined by "; ").
- A new category's back-dated first version keeps its text: "Back-dated from {date} (late government notice). The
  new category starts OFF in every Pay Structure, so no credit already made changes."

The preview and the save give the same warning. Saving a late notice with a dated change also starts payroll's
arrears pass right after the save commits (§6.14); creating a category whose first version is a late notice
doesn't, and the nightly run marks it done as a new category.

**Since step 2d every save and every cancel emails the affected companies** (plan §18 AV-1, AV-2, AV-10, AV-13):
right after a change from a date commits (a future one or a late notice), the owner of each company the change
reaches (the companies `impact` counts, below) is emailed, and cancelling a future version tells the companies that
were emailed about it. Creating a category emails nobody (it starts OFF in every Pay Structure), and neither does a
designation switch (§6.11). The responses don't change; the change-notices list (§6.15) shows who was told.

**Impact preview** (`StatutoryPreviewResponse`): `changes` (what changes in plain words, e.g. `"Rate of EDLI:
0.5% → 0.75%."`), `warnings`, `sample` and, since step 2d, `impact`. `sample` is every row worked out on
`sampleMonthlyBase` before and after — `min(base, wageCeiling) × rate`, then the row's rounding (`UP` = next rupee,
`NEAREST` = nearest rupee, `NONE` = paisa) — with `workerDeductionBefore/After` (WORKER rows, deducted from the
payout) and `companyCostBefore/After` (COMPANY rows, added to the bill). On ₹10,000, switching off Admin Charges
takes the company cost from ₹1,300 to ₹1,250. The sample is deliberately simple (no age rules, no 50% add-back, no
caps across companies — `notes` says so). `impact` says who and what the change touches (below).

**`impact`: who and what the change touches** (since step 2d, plan §18 AV-4, AV-8, AV-10, AV-11, AV-17, AV-18). The
same block, with the same field names, is on the Payroll Settings preview (§6.6) and on masterdata's minimum wage
preview (`POST /api/v1/admin/masterdata/minimum-wage-rates/preview`, `FRONTEND_HANDOVER.md` §10.3). Nothing is
saved. The counts are today's: the running vacancies, which are PUBLISHED and end on or after the change's date, that
the change applies to, and the workers assigned to them today (accepted, not ended). They are a forecast, not a
promise: a vacancy published or a worker assigned later isn't in them. A block that doesn't apply is left out of the
JSON; the lists are always there, maybe empty.

| Field | Type | Notes |
|---|---|---|
| `countedOn` | date | the change's start date: the vacancies counted are published and end on or after it |
| `scope` | string | which running vacancies count, in plain words. Statutory: `Running vacancies whose Pay Structure and designation have {category name} switched on`; Payroll Settings: by the setting's reach (§6.6); minimum wage: `Running vacancies whose designation is in this skill category, at a company address in this state` |
| `vacancies` | int | the running vacancies the change reaches; one with nobody assigned counts too |
| `workers` | int | their different workers assigned today (a worker on two of them counts once) |
| `companies` | int | their different companies |
| `companiesNotified` | boolean | whether saving the change emails each of those companies' owner (§6.15): always `true` for a statutory or a minimum wage change; `false` only for the eight Payroll Settings that reach no running vacancy (§6.6) |
| `topCompanies[]` | `{companyId, companyName, vacancies, workers}` | up to 10 of those companies, most workers first, then by name: each one's running vacancies the change reaches and their different workers. `companyName` is `(company not found)` for a company that no longer exists |
| `statutoryMoney` | object, statutory previews only | the money for a month like last month (below) |
| `minimumWageMoney` | object, minimum wage previews only | the money per day (below) |
| `alreadyCredited` | object, late government notices only | the credits already made from the notice's date under the old values (below) |
| `notes[]` | string[] | caveats about the figures, in plain words; the first is always `Counts are the vacancies published and running on or after {dd-MMM-yyyy} and the workers assigned to them today.` (except for a setting that reaches no running vacancy) |

`statutoryMoney` (statutory previews only, always there; plan §18 AV-11): the change worked out from the category's
statutory lines on the credits of the last full calendar month before today (India time), `FORFEITED` ones left out
(a correction's lines count with its day's; a late notice's `ARREARS` lines are left out, since each only lifts the
rate of a base the day's own lines already carry). Rupees at 2 decimals (HALF_UP), each side rounded once at the end;
above 0 = more money, below 0 = less.

| Field | Type | Notes |
|---|---|---|
| `basedOn` | `yyyy-MM` | the month the credits are from |
| `from`, `to` | date | its first and last day |
| `credits` | int | that month's credits with a line of the category |
| `workerDeductionChange` | decimal, 2dp | how much the workers' statutory deductions change in a month like that one |
| `companyCostChange` | decimal, 2dp | how much the companies' statutory cost changes in a month like that one |
| `notEstimated[]` | string[] | what the two figures leave out, one line each (below) |

How a row's money is worked out (rows matched by `componentId`). Last month's lines are added up per row, payer and
rate row (the row's settings in the law version in force on the lines' days, so a month that crosses a law change
gives a row two groups). Each group is re-priced from the rate it was worked out at: at a rate, it is worth its
amount × that rate ÷ the rate it was worked out at. A group worked out at 0% (or with no rate) has nothing to scale,
so its own credits' base (the bases of its calculated lines) × the rate ÷ 100 stands in, without the row's own wage
ceiling or age limit, and `notEstimated` says so (the `{row} has no amount from last month …` line below). The row's
amount at its rate before the change leaves the side that paid it then, and its amount at its new rate lands on the
side the proposal names: with the same Paid by, that side changes by the difference; with Paid by changed, the old
side gives up the first amount and the new side takes on the second.

- **Active before and after:** as above; nothing moves when neither the rate nor Paid by changes (or both rates are
  0). A row whose rate or Paid by changes but that has no line last month adds nothing, and `notEstimated` says
  `{row name}: no lines last month, so its change isn't in this figure.`
- **Switched off, or left out:** its amount at the rate before leaves the side that paid it (nothing at 0%; with no
  line last month: nothing, and the same "no lines last month" line).
- **Switched on, or new:** with lines last month (an older version had it on), its amount at the new rate; with
  none, its new rate of the category base (each credit's largest calculated base of the category, added up),
  without its own wage ceiling or age limit: `notEstimated` says `{row} has no amount from last month to start
  from, so it is worked out as {rate}% of each credit's base in this category, without the row's own wage ceiling
  or age limit.`
- **The category switched off:** every row active before loses its amount at its rate before, as if switched off.
  Switched on from off, nothing is worked out (`The category is off before this change, so last month has no lines
  to start from: what switching it on costs isn't in this figure.`).
- **Rules:** a change of a wage ceiling, a stop-at-age, the row it moves to, the rounding, the eligibility rule, the
  wage limit, the eligibility period or the 50% rule isn't worked out: one line each, e.g. `Employee PF: a wage
  ceiling change isn't in this figure.` or `A wage limit change isn't in this figure.`

When the category has no line at all last month, every row's amount is 0 and no row gets the "no lines last month"
line: a month like last month changes by nothing.

`minimumWageMoney` (minimum wage previews only; plan §18 AV-12): each affected vacancy is quoted twice by the pay
engine with its locked terms (the cost preview's quote and assumptions, §6.12), once with the old and once with the
new minimum wage, on the later of the change's date and today; at most 200 vacancies, by vacancy code. A vacancy that
ended before that quote date isn't quoted (a late notice reaches every vacancy running on its own date, and one that
has ended since has no day left to change): it counts in `vacanciesNotQuoted`, its workers aren't in `workersBelow`,
and `notes` says `1 vacancy ended before {dd-MMM-yyyy}: no change per day.` (`{n} vacancies ended before …` for
several). `vacanciesQuoted` + `vacanciesNotQuoted` is always `impact.vacancies`. Rupees at 2 decimals (HALF_UP).

| Field | Type | Notes |
|---|---|---|
| `vacanciesBelow` | int | quoted vacancies whose pay falls below the new minimum wage (the quote's minimum-wage check fails, §6.12) |
| `workersBelow` | int | the workers assigned today to those vacancies |
| `companyBillChangePerDay` | decimal, 2dp, omitted when not worked out | the change of the companies' bills (the quote's grand total, with GST) per day, all affected workers together: each vacancy's new quote minus its old one, per day (a Salary quote is a month: ÷ its days in the month), times its workers assigned today |
| `workerWagesChangePerDay` | decimal, 2dp, omitted when not worked out | the same for the workers' wages |
| `vacanciesQuoted` | int | the vacancies the figures were worked out for |
| `vacanciesNotQuoted` | int | the affected vacancies left out (`notes` says why) |
| `notes[]` | string[] | e.g. the vacancies that ended before the quote date (`2 vacancies ended before 26-Dec-2026: no change per day.`); Piece Rate vacancies aren't quoted while the Piece Rate minimum-wage top-up is Off (they get no top-up); the vacancies after the first 200; a vacancy whose quote is refused |

No money per day is worked out, and both amounts are left out, in two cases. When no minimum wage was in force
before on that date, the vacancies below the new rate are still counted (`notes`: `No minimum wage was in force
before on {dd-MMM-yyyy}, so no change per day is worked out; the vacancies below the new rate are still counted.`).
When a later `ACTIVE` rate already starts by the quote date, nothing is quoted: every count is 0 and
`vacanciesNotQuoted` holds them all (`notes`: `A later minimum wage already starts on {dd-MMM-yyyy}: this rate counts
only for the days before it, so it changes no running vacancy's cost from {dd-MMM-yyyy} and no money is worked
out.`).

`alreadyCredited` (late government notices only; plan §18 AV-3, AV-18): the credits already made from the notice's
date to today, or to the day before the category's next live version (a minimum wage: the pair's next `ACTIVE` rate)
when that starts sooner. Originals only (no `CORRECTION`, no `MONTH_END_ADJUSTMENT`), `FORFEITED` ones left out. A
statutory notice counts the credits with a calculated line of the category; a minimum wage notice those worked out
with one of the state and skill category's rates.

| Field | Type | Notes |
|---|---|---|
| `from` | date | the notice's date |
| `to` | date | the last day counted |
| `credits`, `workers`, `companies` | int | how many credits, for how many different workers, of how many different companies |
| `text` | string | the same in one sentence. Statutory: `310 credits already made for 25 workers of 3 companies, from 01-Dec-2026 to 26-Dec-2026, were worked out under the old rates; the late-notice warning says how they are settled.` (the arrears of §6.14, or by hand when payroll can't work them out). Minimum wage: `… were worked out with the old minimum wage. Nothing is posted automatically: staff settle them by hand.` |

Example: Employee ESIC 0.75% → 1% from 01-Apr-2027, previewed on 26 Dec 2026 with the default sample base (fictional
ids):

```json
{
  "success": true,
  "data": {
    "changes": ["Rate of Employee ESIC: 0.75% → 1%."],
    "warnings": [],
    "sample": {
      "monthlyBase": 10000.00,
      "rows": [
        {"componentId": "d0000001-0000-4000-8000-000000000006", "name": "Employee ESIC", "paidByBefore": "WORKER", "paidByAfter": "WORKER", "amountBefore": 75.00, "amountAfter": 100.00},
        {"componentId": "d0000001-0000-4000-8000-000000000007", "name": "Employer ESIC", "paidByBefore": "COMPANY", "paidByAfter": "COMPANY", "amountBefore": 325.00, "amountAfter": 325.00}
      ],
      "workerDeductionBefore": 75.00,
      "workerDeductionAfter": 100.00,
      "companyCostBefore": 325.00,
      "companyCostAfter": 325.00,
      "notes": ["The base is used as given: the 50% wage rule's add-back and the caps across companies are not applied here."]
    },
    "impact": {
      "countedOn": "2027-04-01",
      "scope": "Running vacancies whose Pay Structure and designation have ESIC switched on",
      "vacancies": 12,
      "workers": 85,
      "companies": 4,
      "companiesNotified": true,
      "topCompanies": [
        {"companyId": "1d2e3f4a-5b6c-4d7e-8f90-a1b2c3d4e5f6", "companyName": "Acme Packaging Pvt Ltd", "vacancies": 3, "workers": 40},
        {"companyId": "2e3f4a5b-6c7d-4e8f-9a0b-b2c3d4e5f6a7", "companyName": "Sunrise Logistics", "vacancies": 5, "workers": 25},
        {"companyId": "4a5b6c7d-8e9f-4a0b-9c1d-d4e5f6a7b8c9", "companyName": "Metro Facility Services", "vacancies": 2, "workers": 12},
        {"companyId": "3f4a5b6c-7d8e-4f9a-8b1c-c3d4e5f6a7b8", "companyName": "Green Valley Foods", "vacancies": 2, "workers": 8}
      ],
      "statutoryMoney": {
        "basedOn": "2026-11",
        "from": "2026-11-01",
        "to": "2026-11-30",
        "credits": 1840,
        "workerDeductionChange": 1150.00,
        "companyCostChange": 0.00,
        "notEstimated": []
      },
      "notes": [
        "Counts are the vacancies published and running on or after 01-Apr-2027 and the workers assigned to them today.",
        "The money is a monthly estimate from the category's statutory lines on every credit of 01-Nov-2026 to 30-Nov-2026: each row's lines are scaled from the rate they were worked out at to the row's rate before this change and to its new rate; the side paying the row before the change gives up the first amount and the side paying it after takes on the second."
      ]
    }
  }
}
```

Last month's Employee ESIC lines, all worked out at 0.75%, came to ₹3,450.00. At the rate before (0.75%) they stay
₹3,450.00, and at 1% they would be ₹3,450.00 × 1 ÷ 0.75 = ₹4,600.00; the workers pay the row before and after, so
their deductions go up by ₹1,150.00 a month, and the company side doesn't change. Saving this change emails the
owners of the four companies (§6.15). The same change saved as a late notice from 01-Dec-2026 counts on that date
(`countedOn`) and adds `alreadyCredited`:

```json
"alreadyCredited": {"from": "2026-12-01", "to": "2026-12-26", "credits": 310, "workers": 25, "companies": 3, "text": "310 credits already made for 25 workers of 3 companies, from 01-Dec-2026 to 26-Dec-2026, were worked out under the old rates; the late-notice warning says how they are settled."}
```

Not counted, and not told (known limits): a designation switch (§6.11) has no impact preview and sends no notice; a
new category starts OFF everywhere, so it reaches no vacancy. A vacancy with no locked pay terms is left out.

Errors (beyond the cross-cutting set): `VALIDATION_ERROR` (missing/oversized fields, too many digits, a bad
`code` format, more than 50 rows, `sampleMonthlyBase` not above 0, a bad `asOf`), `RESOURCE_NOT_FOUND`
(unknown category, or a `versionId` that isn't this category's), `BUSINESS_RULE_VIOLATION` (any rule above;
`fieldErrors` holds one entry per problem — `effectiveFrom`, `lateNotice`, `reason`, `wageLimit`, `rows`,
`rows[3].ratePercent`, `rows[0].name`, `code`, `name`, … — and `message` is the problem itself when there is
one, otherwise "The change has N problems. Fix them and try again."). Every write takes one statutory lock, so
two Super Admins saving at once are checked one after the other; `CONFLICT` is only a database backstop.

---

### 6.10 Pay Structures (payroll redesign, step 1b) — `/api/v1/admin/payroll/pay-structures`

> **Screen:** build it to look like the clickable mockup [payroll-redesign-mockup.html](payroll-redesign-mockup.html)
> (v3.5); [payroll-ui-guide.md](payroll-ui-guide.md) maps the screen to these endpoints.
>
> **Now used for real pay.** Since redesign step 1e a vacancy locks its Pay Structure version and values at
> publish (§6.12), and since **step 1f every payroll credit is worked out from those locked terms** (one earning
> line per component, §6.1). Activating a new version changes the pay of vacancies published after it; a
> published vacancy keeps its locked version until a Super Admin moves it (since step 2e, §6.12.2). Try it (#16) and
> Activate's sample run (#13,
> #14) run the same engine. Plan: `docs/payroll-redesign-plan.md` §4.1, §6, §9.2, §10, §11.

**ONE global Pay Structure per vacancy type** (`SALARY`, `DAILY`, `HOURLY`, `PIECE_RATE`). It splits the pay
rate into the **Pay Rate Breakup** (Basic Pay, allowances, and the Balance of Pay Rate, which takes whatever is
left), adds **Benefits** (Statutory Bonus, Earned Leave, other benefits; each one Included inside the rate or on
top), and pays **Extra Pay** per event (Overtime, Night Allowance, Week-off Work, Festival, Cancellation
Compensation, other extra pay). Each structure is seeded with **v1, `ACTIVE` from 01-Jan-2026** (note `Seeded
from the spec (§2.1, §2.3, §3.1)`): 9 built-ins (Piece Rate 8: it has no Overtime Pay, so a Piece Rate vacancy
can't allow overtime, §6.12) plus House Rent Allowance. Basic Pay, the balance, since step 1g Statutory Bonus and
Earned Leave, and since step 2h Cancellation Compensation can't be made inactive (#17). Every component has a stable identity, **`componentId`**,
the same in every version (the plan's `{rowId}`), so a rename never breaks a base list, a company value or a
report.

Every change goes through the structure's **one `DRAFT`**: start it (a copy of the latest activated version),
edit it, then activate it from a date. An activated version is **read-only forever**. Reads and Try it need
`payroll.setup_view`; every draft action, validate and the activation check included, is **Super Admin only**.

| # | Method & path | Who | Request | Response `data` |
|---|---|---|---|---|
| 1 | `GET /` | `payroll.setup_view` | — | `PayStructureSummaryResponse[]` in type order: Salary, Daily, Hourly, Piece Rate |
| 2 | `GET /form-rules` | `payroll.setup_view` | query `vacancyType` (required: `SALARY`, `DAILY`, `HOURLY` or `PIECE_RATE`) | `PayStructureFormRulesResponse` |
| 3 | `GET /{id}/versions` | `payroll.setup_view` | — | `PayStructureVersionSummaryResponse[]`, newest first (the draft too; discarded drafts are not kept) |
| 4 | `GET /{id}/versions/{versionId}` | `payroll.setup_view` | — | `PayStructureVersionResponse` |
| 5 | `POST /{id}/draft` | **Super Admin** | `{expectedRevision}` | `PayStructureDraftResponse` |
| 6 | `POST /{id}/draft/copy-from/{sourceStructureId}` | **Super Admin** | `{expectedRevision}` | `PayStructureDraftResponse` |
| 7 | `POST /{id}/draft/components` | **Super Admin** | `AddPayComponentRequest` | `PayStructureDraftResponse`; `componentId` = the new component |
| 8 | `PUT /{id}/draft/components/{componentId}` | **Super Admin** | `UpdatePayComponentRequest` | `PayStructureDraftResponse` |
| 9 | `POST /{id}/draft/components/validate` | **Super Admin** | `ValidatePayComponentRequest` | `PayComponentValidationResponse`, **saves nothing** |
| 10 | `DELETE /{id}/draft/components/{componentId}` | **Super Admin** | query `expectedRevision` (required) | `PayStructureDraftResponse` |
| 11 | `PUT /{id}/draft/order` | **Super Admin** | `{allowanceIds, expectedRevision}` | `PayStructureDraftResponse` |
| 12 | `PUT /{id}/draft/statutory-categories` | **Super Admin** | `{categories: [{statutoryCategoryId, enabled}], expectedRevision}` | `PayStructureDraftResponse` |
| 13 | `POST /{id}/draft/activation-check` | **Super Admin** | `{effectiveFrom}` (a body is required; the date may be null) | `PayStructureActivationCheckResponse`, **saves nothing** |
| 14 | `POST /{id}/draft/activate` | **Super Admin** | `{effectiveFrom, note, expectedRevision}` | `PayStructureDraftResponse` (the version, now `ACTIVE`) |
| 15 | `DELETE /{id}/draft` | **Super Admin** | query `expectedRevision` (required) | `PayStructureSummaryResponse` with `message` `Draft discarded.` |
| 16 | `POST /versions/{versionId}/try` | `payroll.setup_view` | `TryPayStructureRequest` | `PayStructureTryResponse`, **saves nothing** |
| 17 | `PATCH /{id}/draft/components/{componentId}/status` | **Super Admin** | `{active, expectedRevision}` | `PayStructureDraftResponse` |

`{id}` is the Pay Structure id from #1. Every draft write (#5-#8, #10-#12, #14, #17) answers
`PayStructureDraftResponse`: `draft` (the draft after the change as a `PayStructureVersionResponse`, with the new
`revision`; after #14, the version just activated), `componentId` (#7 only), `message` (the toast) and
`warnings` (rule problems that never refuse the change).

**Null fields are left out of the JSON** (`spring.jackson.default-property-inclusion=non_null`), so a missing
field means `null`: for example `checks` on an activated version, `draft` when a structure has none, the
balance's `calculationMethod`, or the form rules' `cancellation` (always null in 1b). `false` and empty lists
are still sent.

#### 6.10.1 The revision rule (409)

Each structure has a **`revision`**, a lock token (the seeds start at `0`). Every draft write sends it back as
**`expectedRevision`** (a body field; on the two `DELETE`s a required query parameter), and every successful
draft write moves it by one: start, copy, add, save, delete, order, switch row, status, activate and discard.
The write first locks the structure row, so two Super Admins changing the same structure are handled one after
the other. A stale `expectedRevision` gives **409 `CONFLICT`** `Someone else changed this draft just now.
Reload it and try again.`, and nothing changes. A refused write (any 4xx) leaves `revision` where it was. The
bump also sets the list row's `lastChangedAt` and `lastChangedBy`.

Where to read it: each row of #1, the form rules (#2), every version response (`data.draft.revision` after a
write), the discard response, and validate (#9) and the activation check (#13), which return the current value
and never move it. **On a 409 the screen reloads** the list (or the form rules) and the open version, shows what
the other admin changed, and lets the admin redo the change with the new `revision`. It never retries blindly.

#### 6.10.2 Errors, and the shape of a 422

| HTTP | `code` | When, with the exact `message` |
|---|---|---|
| 400 | `VALIDATION_ERROR` | A missing required body field (`expectedRevision`, #7's `section`, #14's `effectiveFrom`, #11's `allowanceIds`, #12's `categories`, #17's `active`) or an oversized list or text: `Request validation failed`, with `fieldErrors`. A bad UUID, enum or number in the path or query: `Invalid value for parameter '{name}'`. A **missing** required query parameter (`expectedRevision` on #10 and #15, `vacancyType` on #2): `Missing parameter '{name}'`. A number with more than 15 digits before the decimal point or more than 20 after it, in any body field (the component form's `value`, `companyMin`, `companyMax`, `startsAfterHours.*`; every Try it number, `companyValues` included): `Request validation failed`, with the field error `Must have at most 15 digits before the decimal point and 20 after it.` This is only a size guard against numbers like `1E+10000000` that would tie up the server; the business limits (4 decimals, the method's maximum, …) are far inside it and stay 422s. #9 for a new component without `section`: `Pick the section of the new component.` |
| 400 | `MALFORMED_REQUEST` | No body, invalid JSON, or an unknown enum token in the body: `Request body is missing or malformed` |
| 404 | `RESOURCE_NOT_FOUND` | `Pay Structure not found.` · `Pay Structure version not found.` (also a version of another structure) · `This Pay Structure has no draft. Start one first.` · `Pay Structure component not found.` (the draft has no such component) |
| 409 | `CONFLICT` | `Someone else changed this draft just now. Reload it and try again.` (stale `expectedRevision`) · `This Pay Structure already has a draft. Open it, or discard it first.` (#5) |
| 422 | `BUSINESS_RULE_VIOLATION` | A rule refuses the change; the texts are listed with each endpoint below |

**A 422 lists every problem in `fieldErrors`**, one `{field, message}` entry each. `field` is the request
property to highlight (`name`, `value`, `companyMin`, `baseComponentIds`, `startsAfterHours.defaultHours`,
`allowanceIds`, `categories`, Try it's `payRate` or `companyValues[<componentId>]`), or `null` when the problem
has no field (every Activate line). The top-level `message` is the problem's own text when there is **one**
problem; with **several** it is the headline `The change has N problems. Fix them and try again.` (Try it:
`The Try it inputs have N problems. Fix them and try again.`). Show the texts verbatim. A 422 carries no rule
code; call validate (#9) when the screen needs codes.

**Rule problems** (the draft's `checks`, every `warnings` list, validate's `problems`) are `RuleProblemResponse`:

| Field | Meaning |
|---|---|
| `code` | Stable code the screen may key on, never renamed, e.g. `BASE_MISSING`, `GAP`, `OT_BELOW_MIN`. The full list is `RuleCodes` (`payroll/paystructure/application/RuleCodes.java`) |
| `severity` | `BLOCK` (Activate refuses until it is fixed) or `WARN` (allowed) |
| `componentId` | The component it is about, if any. Absent for a component that is not added yet (validate) |
| `field` | The request property it concerns, if any |
| `detailId` | A second id it names, if any: the base item, the other component with the same name, the statutory category |
| `message` | The text to show, verbatim |

#### 6.10.3 Reads (#1-#4)

**#1 `PayStructureSummaryResponse`**: `id`, `vacancyType`, `label` (`Salary`, `Daily`, `Hourly`, `Piece Rate`),
`name`, `rateUnit` (`month`, `day`, `hour` or `piece`), `revision`, `lastChangedAt`, `lastChangedBy` (an
`ActorRef`; "System" for the starting data), `inForce` (`{versionId, versionNo, effectiveFrom}` of the version
in force today), `upcoming` (activated versions that start later, earliest first), `draft` (`{versionId,
versionNo, createdAt, createdBy}`, if there is one) and `message` (only on the discard response).

**#2 Form rules** (`?vacancyType=DAILY`): everything the component dialog and Try it need, so the screen
hardcodes no rule.

- `asOf` (today), `vacancyType`, `label`, `rateUnit`, `structureId` and `revision` (for #5 and #6).
- `sections`: `code`, `title`, `shortTitle`, `addLabel`, `description`, `plainKind`, `valueLabel`,
  `hasCompanyLimits`, `hasInsideChoice`, `showsPctBar`, `namePlaceholder`.
- `kinds`: `kind`, `label`, `section`, `builtIn`, `availableForType`, `hasMethod`, `methodsNotIncluded` /
  `methodsIncluded` with `defaultMethodNotIncluded` / `defaultMethodIncluded`, `fixedEvent`, `canBeInactive` and
  `cannotBeInactiveTitle`, `hasCompanyLimits`, `hasCeilingTick` and `ceilingLabel`, `hasPaidWhen`,
  `hasStartsAfter`, `ticksLocked`, `rule`, `ruleShort`, `baseHint`. `canBeInactive` is `false` for five kinds,
  which then carry `cannotBeInactiveTitle`, the status button's title while the row is active (it can't be
  switched off; an inactive row can still be made active, as #17 allows): Basic Pay (`Basic Pay is
  always needed`), the balance (`The balance is always needed, so the parts add up to the rate`) and, since step
  1g, Statutory Bonus (`Bonus is always paid`) and Earned Leave (`Earned Leave is always paid`), and since step 2h
  Cancellation Compensation (`Cancellation Compensation is always charged`). The `rule` of
  Bonus and Earned Leave now ends with `It is always paid, so it can’t be made inactive.` (it used to say that
  Activate warns).
- `methods`: `code`, `label`, `unit`, `unitWords`, `needsBase`, `percent`, `valueMin`, `valueMax`.
- `events`: `code`, `label`, `unit`, `pickable`, `owningKind`, `twinExample`.
- `legalLimits` (table below) and `fieldLimits`: `nameMaxLength` and `payslipNameMaxLength` 100, `valueMin` 0,
  `valueMaxDecimals` 4, `valueMax` per method (`PCT_OF_PAY_RATE` 100, `PCT_OF_COMPONENTS` 1000,
  `MULTIPLE_OF_RATE` 10, `FLAT_AMOUNT` 1000000, `DAYS_OF_PAY` 31), `companyLimitMin` 0, `startsAfterMinHours` 0,
  `startsAfterMaxHours` 24, `startsAfterWholeHours` true, `startsAfterDefaults` `{defaultHours: 1, minHours: 0,
  maxHours: 4}` (the dialog's reset values).
- `statutoryCategories` (the tick columns and the switch row): `statutoryCategoryId`, `code`, `name`,
  `displayOrder`, `activeInLawToday`, `activeFrom`, `canBeSwitchedOn`.
- `tryIt`: `fields` and `assumptions` (§6.10.6).
- `draft`, when there is one: `versionId`, `versionNo`, and the "Of which components?" tick boxes per
  component (`components[]`) and per section for a new component (`newComponents[]`, no `componentId`). Each set
  has `candidates` (Pay Rate Breakup and Extra Pay) or `included` and `notIncluded` (Benefits, by the Included
  choice); each box is `{componentId, name, extraPay, label}`.

`legalLimits`, read as of today, each `{key, label, unit, value, effectiveFrom, nextValue, nextEffectiveFrom}`
(`next…` = the next scheduled change, if any). They are Payroll Settings (§6.6, §7), read for the date.

| `key` | `label` | `unit` | Seed (from 01-Jan-2026) | Used for |
|---|---|---|---|---|
| `STATUTORY_MIN_BONUS_PERCENT` | Bonus legal minimum | `%` | 8.33 | Activate blocks a Statutory Bonus whose lower limit is below it |
| `BONUS_BASE_CEILING` | Bonus base ceiling | `₹` | 7,000 | The bonus government ceiling, used by the engine (Try it, Activate's sample) and in the Bonus rule text |
| `STATUTORY_MIN_OVERTIME_MULTIPLIER` | Overtime legal minimum multiplier | `×` | 2 | Activate warns (never blocks) when Overtime's lower limit is below it |
| `STATUTORY_MIN_EL_DAYS_SALARY` | EL floor (Salary) | `days a month` | 1.25 | Activate blocks a Salary Earned Leave on Days of Pay whose lower limit is below it |

**#3 History**, newest first: `versionId`, `versionNo`, `state` (`DRAFT` or `ACTIVE`), `effectiveFrom`,
`inForce`, `upcoming`, `activatedAt`, `activatedBy` ("System" for the seeds; absent on the draft), `note`,
`createdAt`, `createdBy`.

**#4 One version** (`PayStructureVersionResponse`, also the `draft` of every write response):

- header: `structureId`, `vacancyType`, `label`, `rateUnit`, `versionId`, `versionNo`, `state`,
  `effectiveFrom`, `inForce`, `upcoming`, `activatedAt`, `activatedBy`, `note`, `revision`;
- `checks`, drafts only: `{blocks, warnings}`, both lists of rule problems, the full rule check. Activate refuses
  while `blocks` is not empty;
- `sections[]`, in the order Pay Rate Breakup, Benefits, Extra Pay: `code`, `title` (e.g. `1) Pay Rate
  Breakup`), `pctUse` (Breakup and Benefits only) and `components[]`;
- `fixedValuesNote` (values hidden from companies because the lower limit equals the upper one, if any),
  `statutoryCategories[]` (the switch row: `statutoryCategoryId`, `code`, `name`, `enabled`, `activeInLaw`),
  `statutoryHeading` (e.g. `Statutory in words, for Daily`) and `statutoryText[]` (`statutoryCategoryId`,
  `text`, `allOn`).

Each component: `componentId`, `kind`, `builtIn`, `name`, `payslipName`, `active`, `displayOrder`,
`calculationMethod` and `methodLabel`, `value` and `unitText` (e.g. `(%)`, `(×)`, `(₹ per night shift)`),
`insidePayRate`, `companyMin`, `companyMax`, `countsAsWages`, `statutoryCategoryIds` (in tab order),
`baseComponents[]` (`{componentId, name}` in calculation order; a dangling id shows `(missing component)`),
`applyBonusCeiling`, `paidWhen`, `event` (`{code, label, unit}`, Extra Pay), `startsAfterHours`
(`{defaultHours, minHours, maxHours}`, Overtime Pay), `formulaText` (e.g. `50% of Pay Rate, never below minimum
wage`), `limitsText` ("Company can choose", e.g. `1× – 3× · default 2× · starts after 0–4 h (default 1)`),
`ruleShort`, `rowNote` (the gap note of an allowance missing from a base that holds the balance),
`canBeInactive` (`false` for Basic Pay, the balance, Statutory Bonus, Earned Leave and Cancellation Compensation), and on drafts `canDelete`
and `draftChange`.

**`draftChange`** (drafts only) compares the row with the **latest activated version** (the one with the highest
number). It is `NEW` when that version does not have the component; `CHANGED` when a setting other than the
display order differs, or when the row's position among the components of its section that both versions have
has changed (a real reorder); otherwise it is absent. So adding or deleting a row, which renumbers the others,
never marks them.

**`pctUse`** (the 100% check): `used` and `balance` (exact percentages of the pay rate; `balance` = 100 −
`used`), `over` (`used` above 100, never saveable), `balanceComponentId`, `balanceName`, `rows[]` (`componentId`,
`name`, `pct`, `load`, `insideShare`: each Breakup row's share and the Included benefits loaded on it), `barText`
(e.g. `Used 81.665% · balance gets 18.335% (Conveyance Allowance)` on the Hourly seed) and `rowsText`.

#### 6.10.4 Draft lifecycle (#5, #6, #13, #14, #15)

**#5 Start a draft.** A copy of the activated version with the highest number, even one that starts in the
future: the same components, settings, base lists, ticks and statutory switches, numbered one above the highest
version. Message `Draft v{N} started as a copy of v{M}.` 409 when a draft already exists; 422 `This Pay
Structure has no active version to copy.` (not possible with the seeds).

**#6 Copy another vacancy type into the draft.** `{id}` is the target, `{sourceStructureId}` the type to copy
from. Copies every component and its settings from the source's activated version with the highest number (even
a future one). It creates the draft when there is none, otherwise it replaces the draft's content, and the draft
note becomes `Copied from {source label}`.

- Matching components keep the target's own identity (built-ins by kind, the others by name in the same
  section, ignoring case and spaces), so company values and reports stay linked. The target's other plain
  components are dropped from the draft.
- Overtime Pay is never copied into Piece Rate. A built-in the target has but the source lacks is kept, with the
  target's settings. The statutory switch row becomes the source's.
- A base item that has no place in the target (in practice Overtime Pay into Piece Rate) is removed and reported
  in `warnings`: `WARN` `BASE_OTHER_STRUCTURE`, `field` `baseComponentIds`, `detailId` = the source item, text
  `{name}: {item} is not copied into {Type}, so it was removed from its base.`
- **Copy never refuses on rule problems.** The draft's `checks` lists them, and Activate blocks until they are
  fixed.

Message: `Copied {Source} into the {Target} draft. Review it, then Activate.`, plus ` The rule checker found {n}
thing(s) to fix first: Activate… lists them.` when `checks` has blocks ("thing" when n is 1). Errors: 422 `Pick
another vacancy type to copy from.` (source = target; checked before the lock, so `revision` does not move), 422
`This Pay Structure has no active version to copy.` (a source with no activated version; not possible with the
seeds), 404 `Pay Structure not found.` for an unknown target or source.

**#13 Activation check** `{effectiveFrom}`: the Activate dialog's list, ✅ lines included, read-only and without
the lock. Legal limits, the law and the settings are read as of the date. With no date ("not chosen yet") they
are read as of today, the dated texts below name today (e.g. `No value for “GST” on 21-Dec-2026.`), and the
date line blocks. Response: `items[]` (`status` `OK` / `WARN` / `BLOCK`, `text`,
`code` (absent on OK lines), `componentIds[]`), `canActivate` (no BLOCK line), `blockCount`, `warnCount` and
`revision` (send it with #14). 404 for an unknown structure, or when there is no draft. The lines, in order:

1. `Basic Pay is there (built in, always active)` or ⛔ `Needs its built-in Basic Pay`.
2. `Balance of Pay Rate is there ({name}): last, active, no method` or ⛔ `Needs its built-in Balance of Pay
   Rate`; then ⛔ `Needs its built-in {kind}` for any other missing built-in.
3. `Each built-in appears once` or ⛔ `A built-in can appear only once: {kinds}`.
4. Every other problem of the rule check (methods, base lists, the 100% check, gap and twin warnings, names used
   in other versions, field rules), with its own severity and text.
5. `Every method is allowed where it sits (inside the rate: % only)`, only when no method problem blocks.
6. `Every “Of which components?” list uses only components worked out before it`, only when no base problem
   blocks.
7. `Inside the pay rate uses {used}% (100% or less); the balance gets {balance}%`, only when the 100% check
   passes.
8. The engine sample: 9 runs (company values at the defaults, at every lower limit and at every upper limit),
   each at ₹283 × 1, × 1.5 and × 3: `No line below 0 at sample pay rates (minimum wage, 1.5×, 3×)` or ⛔ `Some
   line goes below 0 at sample pay rates`. A setting with no value on the date gives ⛔ `No value for “{label}”
   on {dd-MMM-yyyy}.` instead (`Normal working-day hours`, `Bonus base ceiling`, `GST`). The line is left out
   when the engine can't run (line 1 or 2 already blocks).
9. Bonus: ⛔ `Bonus is inactive. Make it active: every vacancy pays Bonus.` (`BONUS_INACTIVE`, a block since step
   1g; it was a warning), ⛔ `Bonus lower limit {x}% is below the legal minimum {y}%`, or `Bonus limits respect
   the legal minimum ({y}%)`.
10. Earned Leave: ⛔ `Earned Leave is inactive. Make it active: every vacancy pays Earned Leave.` (`EL_INACTIVE`,
    a block since step 1g; it was a warning), or, for a Salary Earned Leave on Days of Pay only, ⛔ `EL lower
    limit {x} days is below the EL floor {y} days`.
11. Overtime: ⚠️ `Overtime lower limit {x}× is below the legal minimum {y}×. Allowed, but companies will see a
    warning (§2.5).`
12. ⛔ `Default outside the company limits: {names}`.
13. `Names are unique` or ⛔ `Duplicate names: {names}`.
14. `Effective date {dd-MMM-yyyy} is not in the past` or ⛔ `Effective date must be today or later`; ⛔
    `Effective date must be after {dd-MMM-yyyy}, when v{N} starts.` (the date must be after every activated
    version's date); ⛔ `{category} is switched on, but it is inactive in the law on {date}. Switch it off in
    this draft, or pick a date when it is active.`

In lines 9-11 a legal limit with no value on the date gives ⛔ `The legal limit “{label}” has no value on
{dd-MMM-yyyy}.`, only where that line compares with it (so a missing EL floor never blocks a Daily draft).

From step 1g on, #17 refuses to switch Bonus or Earned Leave off, so the "is inactive" lines of 9 and 10 only show
for a draft that still has one of them inactive from before step 1g (started or copied from a version that was
activated with it inactive). Make it active with #17.

**#14 Activate** `{effectiveFrom (required), note (optional, at most 500), expectedRevision}`. Runs #13 again
under the lock. Any ⛔ line gives 422: every block line is a `fieldErrors` entry with `field` null, and
`message` is the line's text when there is one, else `The change has N problems. Fix them and try again.`
Otherwise the draft becomes `ACTIVE` from that date, read-only forever: `activatedAt` now, `activatedBy` the
caller, `note` the typed note (trimmed) or, when it is blank, the draft's note. The ⚠️ lines come back in
`warnings` (`severity` `WARN`, `componentId` = the line's first component). Message: `{Type} v{N} activated from
{dd-MMM-yyyy}. Running vacancies keep their version. Use Move to a newer version on a vacancy's pay terms to move
them.` (the last sentence since step 2e: a Super Admin moves running vacancies with
`POST /api/v1/admin/payroll/vacancies/pay-terms/move`, §6.12.2; plan §10 "Vacancy pay terms").

**#15 Discard** `?expectedRevision=`. Deletes the draft, its rows and every component created only in it;
activated versions are not touched. The next draft reuses the number, and names used only in the discarded
draft are free again. Returns the structure's list row with `message` `Draft discarded.` and the new
`revision`.

#### 6.10.5 Editing the draft (#7-#12, #17)

**The component form.** Add (#7), save (#8) and validate (#9) take the same properties, flat in the request, so
a 422 `field` is exactly the property to highlight. Apart from #7's `section` and the `expectedRevision`, Bean
Validation only checks sizes: numbers are decimals and no form field is required by the JSON shape, so "5
decimals", "1.5 hours" or an empty box reach the rule checker and get its own text (a 422 on save, a `problems`
entry on validate) instead of a generic 400.

| Field | Type | Rules |
|---|---|---|
| `section` | `PAY_RATE_BREAKUP`, `BENEFITS` or `EXTRA_PAY` | #7: required. #9: required for a new component. Not on #8. It decides the kind: Allowance, Other Benefit, Other Extra Pay (built-ins can't be added) |
| `expectedRevision` | long | #7 and #8: required. Not on #9 |
| `componentId` | UUID | #9 only: the component being edited; absent = a new one |
| `requestId` | string, at most 100 | #9 only: echoed back, so the screen can ignore answers to older keystrokes |
| `name` | string (at most 1000 accepted) | Trimmed, inner spaces collapsed to one; 1-100 characters after that; unique in the structure ignoring case and spaces, and never the name another component had in an activated version |
| `payslipName` | string | Empty = the name; at most 100 characters after cleaning |
| `calculationMethod` | `PCT_OF_PAY_RATE`, `PCT_OF_COMPONENTS`, `FLAT_AMOUNT`, `DAYS_OF_PAY` or `MULTIPLE_OF_RATE` | One the kind allows (form rules `methodsNotIncluded` / `methodsIncluded`; an Included benefit: % only). Not for the balance or Cancellation Compensation |
| `value` | number | 0 or more, at most 4 decimals, at most the method's `valueMax` (100, 1000, 10,00,000, 31 or 10) |
| `insidePayRate` | boolean | Benefits only: Included or not (absent = Not included). Ignored elsewhere: the Breakup is always inside, Extra Pay never |
| `companyMin`, `companyMax` | number | Benefits and Extra Pay only (dropped in the Breakup). Empty = the value. 0 or more, the value's bound and decimals, lower ≤ default ≤ upper |
| `countsAsWages` | boolean | |
| `statutoryCategoryIds` | UUID[], at most 100 | The statutory ticks; an unknown id is refused |
| `baseComponentIds` | UUID[], at most 100 | "Of which components?", only for a method that needs a base, and only from the offered boxes (form rules `draft`, or validate's `baseCandidates`) |
| `applyBonusCeiling` | boolean | Statutory Bonus only |
| `paidWhen` | `EVERY_SHIFT`, `NIGHT_SHIFT`, `WEEK_OFF_WORKED` or `FESTIVAL_WORKED` | Other Extra Pay only, and required there |
| `startsAfterHours` | `{defaultHours, minHours, maxHours}` | Overtime Pay only: all three required, whole hours 0-24, lower ≤ default ≤ upper |

**Saved exactly as the checker cleaned it:** an empty payslip name becomes the name and an empty company limit
the value; company limits are dropped in the Breakup; "Included" follows the section; fields a kind does not use
are ignored (the ceiling tick except on Statutory Bonus, `paidWhen` except on Other Extra Pay, `startsAfterHours`
except on Overtime Pay, the base when the method needs none). The balance and Cancellation Compensation take
only the name, payslip name, ticks and "counts as wages".

**#7 Add.** The new component is Active and goes at the end of its section; an allowance goes last before the
balance, and the Breakup is renumbered 1..n, so the balance's `displayOrder` moves up by one. Message `Added
{name} in the draft.`

**#8 Save** (send the whole form, as the dialog shows it). Message `Saved changes to {name} in the draft.` When
the saved allowance is missing from a base that holds the balance, both toasts add ` ⚠️ It is not in the base of
{names}, so that pay goes down (it takes its share from the balance). Tick it there if it should count.` 404
`Pay Structure component not found.`

**What a save refuses: "had vs added".** A save is judged on what it changes, not on what the draft already
had wrong. It is refused with:

- every problem of **the component being saved**: its name, method, value, limits, "starts after" hours,
  ticks, and each item of its own "Of which components?" list, even an old one; plus the 100% check of the draft
  after the save;
- every **new block it causes on another component**: one that the draft's check did not have before the save.
  Problems are compared by rule code, component and named item, never by their text, so a rename can't hide one.

Problems that other components **already had** never refuse a save. A draft that Copy left with several problems
can be fixed one save at a time, and Activate still blocks until all are fixed. The 100% check and duplicate
names are reported once, on the saved component, the only one whose numbers and name a save changes. Validate
(#9) returns exactly this refusal set as `problems`.

The saved component's own problems, in the order they are reported (code, `field`, text):

| Code | `field` | Text |
|---|---|---|
| `NAME_REQUIRED` | `name` | `Name is required.` |
| `NAME_TOO_LONG` | `name` | `Name can be at most 100 characters.` |
| `NAME_TAKEN_HERE` | `name` | `“{name}” already exists in this Pay Structure (names ignore capital letters and spaces).` |
| `NAME_TAKEN_OTHER_VERSION` | `name` | `“{name}” was the name of another component in v{N}. A name belongs to one component for good, so reports never mix two components. Pick another name.` |
| `PAYSLIP_NAME_TOO_LONG` | `payslipName` | `Payslip name can be at most 100 characters.` |
| `NOT_APPLICABLE` | the property sent | `{name} has no method or value.` (a method, value, limit or base sent for the balance or Cancellation Compensation) |
| `NOT_WAGES` | `statutoryCategoryIds` or `countsAsWages` | `Cancellation Compensation is not wages, so it can’t be ticked or count as wages.` |
| `METHOD_REQUIRED` | `calculationMethod` | `Pick a method.` |
| `METHOD_NOT_ALLOWED` | `calculationMethod` | `“{method}” is not allowed here.`, plus ` An Included benefit sits inside the pay rate, so it may use % only.` for an Included benefit |
| `VALUE_INVALID` | `value` | `Enter a value of 0 or more.` |
| `VALUE_OUT_OF_RANGE` | `value` | `Value must be between 0 and {max} for “{method}”.` (e.g. `Value must be between 0 and 10,00,000 for “Flat Amount”.`) or `Value can have at most 4 decimals.` |
| `BASE_EMPTY` | `baseComponentIds` | `Tick at least one component under “Of which components?”.`, plus ` Without a base, overtime would pay ₹0 an hour.` on Overtime Pay |
| `BASE_INACTIVE` | `baseComponentIds` | `{name} uses {item}, which is inactive. Make {item} active first, or untick it.` |
| `BASE_MISSING`, `BASE_NOT_WAGES`, `BASE_NOT_BREAKUP`, `BASE_IS_BALANCE`, `BASE_LATER`, `BASE_OTHER_BENEFIT`, `BASE_NOT_OFFERED` | `baseComponentIds` (`detailId` = the item) | `{name}: a component in its base no longer exists.` · `{name} uses {item}, which is not wages.` · `… which is not in the Pay Rate Breakup.` · `… which is the balance, so it is worked out last.` (an Included benefit: `… which is the balance: an Included benefit sits inside the rate, so it can’t use the balance (that would go round in a circle).`) · `… which is worked out after it.` · `… which is another benefit.` · `… which is not offered here.` |
| `COMPANY_MIN_NEGATIVE` | `companyMin` or `companyMax` | `Company limits must be 0 or more.` |
| `LIMITS_OUT_OF_RANGE` | `companyMin` or `companyMax` | `Company limits must be between 0 and {max} for “{method}”.` or `Company limits can have at most 4 decimals.` |
| `LIMITS_ORDER` | `companyMin` | `Company limits must be: lower ≤ default ≤ upper (all in the same unit).` |
| `PAID_WHEN_INVALID` | `paidWhen` | `Pick when it is paid.` |
| `STARTS_AFTER_REQUIRED` | `startsAfterHours.defaultHours`, `.minHours` or `.maxHours` | `Enter the “Starts after” hours: default, lower and upper.` |
| `STARTS_AFTER_NOT_WHOLE` | the same | `“Starts after” hours must be whole hours from 0 to 24.` |
| `STARTS_AFTER_ORDER` | `startsAfterHours.defaultHours` | `“Starts after” hours must be: lower ≤ default ≤ upper.` |
| `CATEGORY_UNKNOWN` | `statutoryCategoryIds` | `Unknown statutory category.` |
| `PCT_OVER_100` | `value` | `This save would make the inside of the pay rate {used}%, so nothing would be left for the balance. It must be 100% or less: lower a %, or set a benefit to Not included.` |

A new block on another component keeps the rule check's own text (the same text `checks` shows). The save's
`warnings` hold every new gap warning (`GAP`, for any allowance), an inactive base item of the saved component
(a `WARN` `BASE_INACTIVE`), the twin hint (`TWIN`: `{item} already pays on “{event}”. Use this item only for a
second, separate amount, for example {example}.`) and the `BASE_NOT_OFFERED` notice `Not offered here (not
allowed, or inactive), so saving removes them: {names}.`

**#9 Validate**: "what would Save say?" for the form as typed. Read-only: no lock, nothing written, `revision`
unchanged. It runs the same evaluation as Save (one shared method), against today's law, names and legal limits,
and rule problems never make it a 422. Response:

- `requestId` (echoed), `revision` (current), `ok` (Save would accept: `problems` is empty);
- `problems`: exactly what Save would refuse with, the same texts and fields. For a new component,
  `componentId` (and a `detailId` that would name it) is absent;
- `warnings`: allowed, but worth knowing (the list above);
- `checks`: the full rule check of the draft as it would be after the save (`{blocks, warnings}`);
- `pctUse` after the save; `methods` (the ones the form may offer; empty for the balance and Cancellation
  Compensation); `effectiveMethod` (the typed one when allowed, else the first of `methods`); `unitLabel` (e.g.
  `(%)`); `baseCandidates` (the tick boxes for this form) and `droppedBaseItems` (saved base items this form no
  longer offers, which saving removes), both `{componentId, name, extraPay, label}`;
- `formulaText` and `limitsText` for the form as it would be saved; absent when the form can't be saved as typed
  (Overtime Pay without its "starts after" hours).

Errors: 404 (unknown structure or component, no draft), 400 `Pick the section of the new component.`

**#10 Delete** `?expectedRevision=`: only a plain component that is in no activated version and in no other
component's base (the approved screen makes rows inactive instead; `canDelete` says in advance). Its identity
goes too. Refusals (422), every reason that applies: `{name} is a built-in, so it can’t be deleted.` (alone;
since step 1g it adds ` Make it inactive instead.` only for a built-in that can be made inactive, so never for
Basic Pay, the balance, Statutory Bonus or Earned Leave), `{name} is in an activated version, so it can’t be
deleted. Make it inactive instead.`, `{name} is in the base of {names}. Untick it there first.` Message `Deleted
{name} from the draft.`

**#11 Order** `{allowanceIds (at most 100), expectedRevision}`: every allowance of the draft exactly once,
inactive ones included, top to bottom. Basic Pay stays first, the balance last, and the Breakup is renumbered
1..n. Refusals (422): `The order must list every allowance of this draft exactly once.` (`allowanceIds`); an order
that adds a block, in practice an allowance that uses one now worked out after it, is refused with every such
block, each prefixed `Can’t use this order: `, e.g. `Can’t use this order: Shift Allowance uses House Rent
Allowance, which is worked out after it.` (`baseComponentIds`). Message `Saved the new allowance order in the
draft.`

**#12 Switch row** `{categories (1-50 entries, each {statutoryCategoryId, enabled}, both required),
expectedRevision}`. Changes only the listed categories; the others keep their value, and a category listed twice
keeps its last value. Switching on is refused for a category that is inactive in the law with no scheduled change
that makes it active: `{name} is inactive in the law, so it can’t be switched on.` A category whose first version
starts later can be switched on, to prepare the draft. Switching off is always allowed. An unknown id: `Unknown
statutory category.` (both refusals: `field` `categories`, `detailId` = the category). Message: one sentence per
listed category, joined by a space, e.g. `EPF switched off for Daily in the draft.` A new statutory category
starts OFF in every Pay Structure (§6.9).

**#17 Status** `{active, expectedRevision}`: status is saved per version, in the draft. Refused (422, `field`
null) only for:

- Basic Pay made inactive: `Basic Pay is always needed, so it can’t be made inactive.`
- the balance made inactive: `{name} is the Balance of Pay Rate. It is always needed, so the parts add up to the
  rate.`
- Statutory Bonus or Earned Leave made inactive (since step 1g: every vacancy pays them): `{name} is always paid,
  so it can’t be made inactive.`, e.g. `Bonus is always paid, so it can’t be made inactive.` or `Earned Leave is
  always paid, so it can’t be made inactive.`
- Cancellation Compensation made inactive (since step 2h, plan §18 BB-11): `{name} is charged whenever a company
  cancels or shortens a vacancy late, so it can’t be made inactive.`
- a Pay Rate Breakup or Benefits row made active again when the inside of the rate would go over 100%:
  `Switching {name} back on would make the inside of the pay rate {used}%. Lower a % first: it must be 100% or
  less.`

Anything else the change causes (for example a base item that now counts as ₹0, or a new gap) comes back in
`warnings` with its own severity. A `BLOCK` there does not refuse the change, but Activate blocks on it until it
is fixed. Message `{name} is now active in the draft.` or `{name} is now inactive in the draft.`

#### 6.10.6 Try it (#16)

`POST /versions/{versionId}/try`: one sample credit for a draft or an activated version, worked out by the new
engine (`payroll/engine`). Saves nothing. Amounts are exact, with 6 decimals; show them as they come (the "never
recompute" rule at the top applies).

| Field | Type | Used by | Default | Range, and its 422 text |
|---|---|---|---|---|
| `payRate` | number | every type (Piece Rate: the rate per piece) | **required** | 0 or more: `Enter a pay rate of 0 or more.` |
| `units` | number | Piece Rate | **required** there | 0 or more: `Enter the pieces made: 0 or more.` |
| `minimumDailyWage` | number | every type (an example value) | **required** | 0 or more: `Enter a daily minimum wage of 0 or more.` |
| `hours` | number | Daily, Hourly, Piece Rate | 8 (Daily, Piece Rate), 1 (Hourly) | above 0, at most 24: `Hours must be above 0 and at most 24.` |
| `daysInMonth` | integer | every type | 30 | 28-31: `Days in this month must be from 28 to 31.` |
| `workedShifts` | integer | Salary | 26 | 0-31: `Worked shifts must be from 0 to 31.` |
| `workerAge` | integer | every type | 30 | 0-120: `Worker age must be from 0 to 120.` |
| `esicEligible` | boolean | every type | true | |
| `nightShift` | boolean | every type | false | |
| `employeePfAlreadyThisMonth` | number | every type | 0 | 0 or more: `Employee PF already deducted must be 0 or more.` |
| `companyValues` | object, `componentId` → number (at most 100) | every type | each choice's default | below |
| `serviceFeePercent` | number | every type | 8 | 0-100, at most 4 decimals: `Service fee must be between 0 and 100, with at most 4 decimals.` |
| `asOf` | date | every type | below | |

A field a type does not use is ignored, even when out of range. **`companyValues`** may name only the version's
**company choices**: Active Benefits and Extra Pay items whose lower limit is below the upper one, each within
its limits, with at most 4 decimals. A missing entry, or a null value, uses the default. Field
`companyValues[<componentId>]`; texts `{componentId} is not a company choice in this version.`, `{name} can
have at most 4 decimals.`, `{name} must be between {min} and {max}.` (e.g. `Overtime Pay must be between 1× and
3×.`).

**`asOf`** is the date the law (statutory versions) and the settings are read for. Default: today (IST) for a
draft; for an activated version, its own date when that is after today (a version that starts next month is
tried with next month's law and settings), otherwise today. A value sent wins.

**Checks, in order.** Each step answers 422 on its own, with every problem it finds:

1. the sample fields, the company values and the fee (the table above);
2. every setting the engine needs on `asOf`: `No value for “{label}” on {dd-MMM-yyyy}.` (`Normal working-day
   hours`, `Bonus base ceiling`, `GST`; working-day hours of 0 or less count as missing), `field` null;
3. the engine: `This version needs its built-in Basic Pay.` or `This version needs its built-in Balance of Pay
   Rate (it takes whatever is left of the rate).`, `field` null.

One problem is the `message` itself; several give `The Try it inputs have N problems. Fix them and try again.`
404 `Pay Structure version not found.` A base item that the rule check blocks counts as ₹0, and `notes` says so
(`{problem} That part counts as ₹0 here, and Activate will block it.`), so a draft with problems can still be
tried.

**Assumptions** (the same four in the form rules' `tryIt.assumptions` and in the response), each `{label,
value, note}`: `Minimum-wage top-up for Piece Rate` = `Off`; `Bonus & EL payout, Daily / Hourly / Piece` =
`With each credit`; `Bonus & EL payout: Salary` = `Into the fund` — each the Payroll Setting (§6.6) in force on
the date, labelled with the setting's own label (`Minimum-wage top-up for Piece Rate`, `Bonus & EL payout: Daily /
Hourly / Piece`, `Bonus & EL payout: Salary`), with the note `Payroll Settings on 21-Dec-2026` (`Not set` when a
setting has no value then); then `Service fee {fee}% (billing, example slab)` = `{fee}%`, no note. A missing
normal-hours, bonus base ceiling, GST, top-up or payout setting is a problem Try it reports by label.

**The form's fields** (`tryIt.fields` in the form rules, in screen order, each `{key, label, inputType
(NUMBER or CHECKBOX), defaultValue, defaultChecked}`). Their defaults are sample values for the screen; the
API's own defaults (the table above) apply only to fields left out of the request.

| Type | Fields, label: sample default |
|---|---|
| Salary | `payRate` "Monthly salary (₹)": 20000 · `daysInMonth` "Days in this month": 30 · `workedShifts` "Worked shifts in this month (for per-shift Extra Pay)": 26 |
| Daily | `payRate` "Day rate (₹)": 1000 · `hours` "Shift hours": 8 · `daysInMonth` "Days in this month": 30 |
| Hourly | `payRate` "Hourly rate (₹)": 100 · `hours` "Hours worked": 1 · `daysInMonth` "Days in this month": 30 |
| Piece Rate | `units` "Pieces made": 70 · `payRate` "Rate per piece (₹)": 3 · `hours` "Hours worked": 8 · `daysInMonth` "Days in this month": 30 |
| then every type | `minimumDailyWage` "Daily minimum wage (₹, example)": 283 · `workerAge` "Worker age": 30 · `employeePfAlreadyThisMonth` "Employee PF already deducted this month, all companies (₹)": 0 · checkbox `esicEligible` "ESIC eligible this half-year": on · checkbox `nightShift` "Night shift (adds Night Allowance)" (Salary: "Night shifts (every worked shift touches the night window)"): off |

**The response** (`PayStructureTryResponse`, flat):

| Part | Fields |
|---|---|
| What was tried | `structureId`, `vacancyType`, `versionId`, `versionNo`, `state`, `asOf` |
| `inputsUsed` | The sample after the defaults: `payRate`, `hours` (absent on Salary), `units` (Piece Rate only), `daysInMonth`, `workedShifts` (Salary only), `minimumDailyWage`, `workerAge`, `esicEligible`, `nightShift`, `employeePfAlreadyThisMonth`, `companyValues` (every company choice with the value used) |
| Assumptions | `assumptions[]`, `serviceFeePercent`, `gstPercent` |
| `statutoryVersionsUsed[]` | The statutory versions applied (categories active in the law on `asOf` **and** switched on in this version): `statutoryCategoryId`, `code`, `name`, `versionId`, `effectiveFrom` |
| The day | `earning` (the pay rate; × hours on Hourly, × units on Piece Rate), `minimumWageFloor`, `minWageTopUp` (billed to the company; 0 when none), `lowDay` (Basic was squeezed so Basic and the Included benefits fit the earning), `belowZero` (some line is below 0; Activate blocks such a version), `benefitPayout` (`WITH_EACH_CREDIT` or `INTO_FUND`) and `benefitPayoutLabel` |
| `lines[]` | The earning lines (Breakup, then Benefits, then the Extra Pay in the sample): `componentId`, `name`, `payslipName`, `section`, `kind`, `amount`, `formulaText`, `insidePayRate`, `countsAsWages`, `goesTo` (`WALLET`, or `FUND` for a Benefit held in its fund), `extraPayPart` (the on-top Bonus part on Extra Pay in an Included benefit's base) |
| `statutoryRows[]` | Every applied row, worker and company: `statutoryCategoryId`, `categoryCode`, `categoryName`, `statutoryComponentId` (the row's `componentId` in §6.9), `name`, `paidBy`, `base`, `ratePercent`, `amount`, `note` |
| `totals` | `total` (gross for the worker), `wages`, `addBack` (the 50% rule's add-back to every statutory base), `workerStatutory`, `companyStatutory`, `fund`, `wallet` (net to wallet), `companyCost`, `fee`, `beforeGst` (company cost + fee), `gst`, `grandTotal` (the bill) |
| `overtime` | `componentId`, `perHour`, `multiplier`, `baseNames`, `startsAfterHours`; absent when the version has no active Overtime Pay |
| `paidPerEvent[]` | Each Extra Pay item: `componentId`, `name`, `event`, `eventLabel`, `unit`, `inSample` (already in the sample above rather than its own credit), `amount` per event (absent for Cancellation Compensation, which comes from Payroll Settings), `how` |
| `notes[]` | `{kind, text}` (`WARN` or `NOTE`), verbatim |

#### 6.10.7 Worked example: plan Example 1 (Hourly seed, ₹100)

```http
POST /api/v1/admin/payroll/pay-structures/versions/{Hourly v1 versionId}/try

{ "payRate": 100, "minimumDailyWage": 283 }
```

Response `data`. Ids are shortened, and `…` stands for fields left out here. The values are the ones
`PayStructureTryIntegrationTest.example1_hourly100_oneHour_withEveryDefaultEchoed` asserts; the first three
`assumptions` and `belowZero` come straight from the code. Numbers that are not money may carry trailing zeros
in the JSON (e.g. `2.0000`).

```jsonc
{
  "structureId": "…", "vacancyType": "HOURLY", "versionId": "…", "versionNo": 1, "state": "ACTIVE",
  "asOf": "2026-12-21",                            // today: v1 started on 01-Jan-2026
  "inputsUsed": {
    "payRate": 100, "hours": 1, "daysInMonth": 30, "minimumDailyWage": 283, "workerAge": 30,
    "esicEligible": true, "nightShift": false, "employeePfAlreadyThisMonth": 0,
    "companyValues": { "<Overtime Pay id>": 2, "<Festival Pay id>": 2 }   // the two company choices, at their defaults
  },                                               // units and workedShifts are null, so left out
  "assumptions": [
    { "label": "Minimum-wage top-up for Piece Rate", "value": "Off", "note": "Payroll Settings on 21-Dec-2026" },
    { "label": "Bonus & EL payout: Daily / Hourly / Piece", "value": "With each credit", "note": "…" },
    { "label": "Bonus & EL payout: Salary", "value": "Into the fund", "note": "…" },
    { "label": "Service fee 8% (billing, example slab)", "value": "8%" }
  ],
  "serviceFeePercent": 8, "gstPercent": 18,
  "statutoryVersionsUsed": [
    { "code": "EPF", "effectiveFrom": "2026-01-01", … },
    { "code": "ESIC", "effectiveFrom": "2026-01-01", … },
    { "code": "GRATUITY", "effectiveFrom": "2026-01-01", … }
  ],
  "earning": 100.000000, "minimumWageFloor": 35.375000, "minWageTopUp": 0.000000,
  "lowDay": false, "belowZero": false,
  "benefitPayout": "WITH_EACH_CREDIT", "benefitPayoutLabel": "With each credit",
  "lines": [                                       // every line: "extraPayPart": false
    { "name": "Basic Pay", "section": "PAY_RATE_BREAKUP", "amount": 50.000000,
      "formulaText": "50% of Pay Rate, never below minimum wage", … },
    { "name": "House Rent Allowance", "section": "PAY_RATE_BREAKUP", "amount": 25.000000,
      "formulaText": "50% of Basic Pay, limited to what is left", … },
    { "name": "Conveyance Allowance", "section": "PAY_RATE_BREAKUP", "amount": 18.335000,
      "formulaText": "Whatever is left of the Pay Rate (always last)", … },
    { "name": "Bonus", "section": "BENEFITS", "insidePayRate": true, "amount": 4.165000,
      "formulaText": "8.33% of Basic Pay (inside the rate) + 8.33% of Week-off Work Pay + Festival Pay (on top, when paid)", … },
    { "name": "Earned Leave", "section": "BENEFITS", "insidePayRate": true, "amount": 2.500000,
      "formulaText": "5% of Basic Pay", … }
  ],
  "statutoryRows": [                               // every "base": 50.000000
    { "categoryCode": "EPF", "name": "Employee PF", "amount": 6.000000, … },
    { "categoryCode": "EPF", "name": "Employer EPF", "amount": 1.835000, … },
    { "categoryCode": "EPF", "name": "Employer EPS", "amount": 4.165000, … },
    { "categoryCode": "EPF", "name": "EDLI", "amount": 0.250000, … },
    { "categoryCode": "EPF", "name": "Admin Charges", "amount": 0.250000, … },
    { "categoryCode": "ESIC", "name": "Employee ESIC", "amount": 0.375000, … },
    { "categoryCode": "ESIC", "name": "Employer ESIC", "amount": 1.625000, … },
    { "categoryCode": "GRATUITY", "name": "Gratuity", "amount": 2.405000, … }
  ],
  "totals": {
    "total": 100.000000, "wages": 50.000000, "addBack": 0.000000,
    "workerStatutory": 6.375000, "companyStatutory": 10.530000, "fund": 0.000000, "wallet": 93.625000,
    "companyCost": 110.530000, "fee": 8.000000, "beforeGst": 118.530000, "gst": 21.335400,
    "grandTotal": 139.865400
  },
  "overtime": { "componentId": "<Overtime Pay id>", "perHour": 100.000000, "multiplier": 2,
                "baseNames": "Basic Pay", "startsAfterHours": 1 },
  "paidPerEvent": [
    { "name": "Overtime Pay", "event": "OVERTIME_HOURS", "eventLabel": "Approved overtime hours",
      "unit": "overtime hour", "inSample": false, "amount": 100.000000,
      "how": "2 × hourly rate of Basic Pay, after 1 h", … },
    { "name": "Night Allowance", "event": "NIGHT_SHIFT", "eventLabel": "Night shift", "unit": "night shift",
      "inSample": true, "amount": 0.000000, "how": "₹0 per night shift", … },
    { "name": "Week-off Work Pay", "event": "WEEK_OFF_WORKED", "eventLabel": "Week-off worked",
      "unit": "week-off day", "inSample": false, "amount": 93.335000,
      "how": "1 × day pay (Basic Pay + House Rent Allowance + Conveyance Allowance), per week-off day", … },
    { "name": "Festival Pay", "inSample": false, "amount": 93.335000,
      "how": "(multiplier 2 − 1) × day pay, on top of that day’s pay", … },
    { "name": "Cancellation Compensation", "inSample": false,
      "how": "from Payroll Settings → Cancellation", … }                  // no amount
  ],
  "notes": []
}
```

How it adds up: Basic Pay ₹50 (50% of ₹100), House Rent Allowance ₹25, and the Included Bonus ₹4.165 and Earned
Leave ₹2.50 leave ₹18.335 for the balance (Conveyance Allowance), so the lines total the ₹100 earned. Only Basic
Pay counts as wages, so every statutory base is ₹50 and no 50% add-back applies. The worker's wallet gets ₹100 −
₹6.375 (Employee PF ₹6 + Employee ESIC ₹0.375) = ₹93.625. The company pays ₹100 + ₹10.53 of statutory = ₹110.53,
plus the 8% service fee on the ₹100 gross (₹8) and 18% GST on ₹118.53 (₹21.3354): ₹139.8654 in all. The
minimum-wage floor, ₹283 ÷ 8 normal hours × 1 hour = ₹35.375, is below the earning, so there is no top-up.
Daily ₹1,000 (8 hours) gives ten times the lines, statutory rows and totals (wallet ₹936.25, bill ₹1,398.654),
with a floor of ₹283, overtime at ₹125 an hour, and Week-off and Festival Pay at ₹933.35 (Example 13). The same
test class also covers Examples 2, 3 and 12.

**Not in 1b:** an activated version that starts in the future can't be cancelled (there is no endpoint; the
statutory screen has one).

**Postman (added 23 Dec 2026):** the Payroll Setup folder of `postman/ATW-Payroll.postman_collection.json` has
requests for the 17 Pay Structure endpoints (this section) and the 6 Statutory endpoints (§6.9). Activating a
draft and creating a statutory category can't be undone, so those two sit apart in "Permanent actions (run by
hand only)" sub-folders: never run them on shared Azure dev data.

---

### 6.11 Designation statutory switches (payroll redesign, step 1c) — `/api/v1/admin/payroll/designations/{designationId}/statutory`

> **Replaces** masterdata's `PUT /api/v1/admin/masterdata/designations/{id}/statutory-settings` and the
> designation's `pfEnabled` / `esicEnabled` / `gratuityEnabled` fields (`V72` copied every OFF switch as a row
> from 01-Jan-2026, then **dropped the three columns**). The daily gross pay cap stays on the designation, now
> set with `PUT /api/v1/admin/masterdata/designations/{id}/gross-pay-cap` (Super Admin, `{maxDailyGrossPayCap}`,
> `null` removes it).

A statutory category (EPF, ESIC, Gratuity, or one added later) can be switched **Off for one designation from a
date** (plan §4.2 condition 3). With no change, every category is **On** ("no row = On"), so a new designation
or a new category needs nothing. A category applies to a credit only if it is also active in the law (§6.9)
and switched on in the vacancy's Pay Structure. The vacancy quote and its lock at publish (§6.12) and the old
engine (employee and employer shares) read the switches in force on their date.

| Method & path | Permission | Notes |
|---|---|---|
| `GET /` | `payroll.setup_view` | query `asOf` (default today). 404 `Designation not found`. |
| `PUT /` | Super Admin | Schedule a change for one or more categories from a future date. |
| `DELETE /{switchId}` | Super Admin | Cancel a scheduled change. |

Response (`DesignationStatutoryResponse`): `{designationId, designationName, asOf, categories: [{statutoryCategoryId,
code, name, enabled, current, upcoming}]}` in tab order. `enabled` is the switch on `asOf`; `current` is the row in
force (`null` = On by default); `upcoming` are scheduled rows after `asOf`. Each row: `{id, enabled,
effectiveFrom, reason, status, createdBy, createdAt}`.

Body of `PUT /` (`ScheduleDesignationSwitchRequest`): `{effectiveFrom, reason, switches: [{statutoryCategoryId,
enabled}]}`. Rules (422, one `fieldErrors` entry per problem; same style as §6.6): `Reason is required.`;
`Pick a future date.`; `Pick at least one category to switch.`; `Unknown statutory category.`; `EPF is listed
twice.`; `Choose On or Off for EPF.`; `A change for EPF from 01-Jan-2027 is already scheduled. Cancel it
first.`; `EPF is already Off on 01-Jan-2027.` Message: `From 01-Jan-2027, Apprentice: EPF Off, ESIC Off. Until
then the current switches stay.`

`DELETE /{switchId}`: 404 `Designation switch change not found` (also when the row belongs to another
designation); `This change was already cancelled.`; `This switch is in force since 01-Jan-2026. A switch in
force can't be cancelled; schedule a new change instead.`; warns about a later change of the same category.
The cancelled row stays (status `CANCELLED`) for the audit trail.

### 6.12 Vacancy pay terms (payroll redesign, step 1e) — `/api/v1/admin/payroll`

> **Replaces** the vacancy's own pay columns (`bonusPercent`, `elAmount`, `overtimeRateMultiplier`,
> `overtimeMinimumHours`, `overtimeBase`, `nightAllowanceAmount`), its cost snapshot (`minimumWageRateSnapshot`,
> `cost*PercentUsed`, `costBeforeFeePerWorkerSnapshot`) and the old cost calculator. `V73` dropped those columns;
> already-published vacancies got pay terms on the version in force on their publish date **with that version's
> default values** (the old values were not copied, plan §18 AH).

A vacancy's pay comes from its type's **Pay Structure** (§6.10). The company may change only the values the admin
left open (a component whose company lower limit is below its upper limit, and Overtime Pay's "starts after"
hours when its range allows). Those picks go in the vacancy's `payValues` (see `docs/vacancy-api.md`): free while
the vacancy is DRAFT, frozen once it is published. **Publishing locks the pay terms in payroll**: the version, the
complete values (every active Benefit and Extra Pay component with a value, the fixed ones too) and the quote. From
then on the lock is what payroll and attendance use. **Since step 2e** a Super Admin can change the lock of a running
vacancy from a future date, by moving it to a newer Pay Structure version or by breaking the lock on some of its
values (§6.12.1): each change adds a later period, and the days before its date keep the old terms. When the vacancy
module refuses the publish after the lock
(step 1g's trial checks: today's trial cap, then the fit; or a gross pay cap set to `BLOCK`; see
`docs/vacancy-api.md`), the whole publish is rolled back, the lock included.

**Saving a vacancy** (create, or update while DRAFT) runs payroll's draft check on the version in force today:
every `payValues` pick (the same pick problems as the cost preview's refusals below) and, **since step 1g**,
`overtimeAllowed`. `overtimeAllowed: true` needs an active Overtime Pay with a value in that version (pay options'
`overtimeOffered`); the seeded Piece Rate has none. Every problem comes back in one 422 `BUSINESS_RULE_VIOLATION`,
one `fieldErrors` entry each; the message is the problem itself when there is one, else `The vacancy's pay has N
problems. Fix them and try again.` The overtime entry names the vacancy type's label (`Salary`, `Daily`, `Hourly`
or `Piece Rate`):

```json
{ "field": "overtimeAllowed", "message": "Overtime can’t be allowed: the Piece Rate Pay Structure in force has no active Overtime Pay. Turn overtime off." }
```

The minimum wage, the legal limits and (since the follow-up to step 1h-2) whether overtime can be recorded are not
checked on save; they wait for publish (the quote's `blocks`).

As in §6.10, **null fields are left out of the JSON**: where a table below says a field is `null`, the key is
missing from the real response (the examples show it for completeness).

| Method & path | Permission | Notes |
|---|---|---|
| `GET /pay-options?vacancyType=` | `vacancy.view` | The vacancy form's pay fields for a type, from the version in force today. |
| `POST /cost-preview` | `vacancy.view` | A quote from form values, before the vacancy is saved. Nothing is written. |
| `GET /vacancies/{vacancyId}/pay-terms` | `vacancy.view` | A published vacancy's locked pay terms: every period, with its end, status and (since step 2e) the change that added it. 404 when it has none. |
| `POST /vacancies/pay-terms/move/preview` | **Super Admin** | Step 2e: what a move to a newer Pay Structure version would do. Nothing is written (§6.12.2). |
| `POST /vacancies/pay-terms/move` | **Super Admin** | Step 2e: save the move (§6.12.2). |
| `POST /vacancies/{vacancyId}/pay-terms/break-lock/preview` | **Super Admin** | Step 2e: what a lock break would do. Nothing is written (§6.12.3). |
| `POST /vacancies/{vacancyId}/pay-terms/break-lock` | **Super Admin** | Step 2e: save the lock break (§6.12.3). |
| `GET /vacancies/pay-terms/changes/{changeId}` | **Super Admin** | Step 2e: one saved change (§6.12.6). |
| `POST /vacancies/pay-terms/changes/{changeId}/cancel` | **Super Admin** | Step 2e: cancel a saved change before its date (§6.12.6). |

The vacancy's own `GET /api/v1/admin/vacancies/{id}/cost-preview` returns the same quote for a saved vacancy (DRAFT:
today's version and its picks; published: the locked version and values of its pay terms period in force today) plus
`totalForHeadcount`.

#### `GET /pay-options?vacancyType=DAILY`

`VacancyPayOptionsView`: `{vacancyType, payStructureVersionId, versionNo, effectiveFrom, overtimeOffered,
options: [...]}`.

**`overtimeOffered`** (boolean, new in step 1g) is `true` when the version has an active Overtime Pay with a
value, which is exactly when `options` lists Overtime Pay. Show the vacancy form's "Overtime allowed" switch only
when it is `true`; when it is `false`, send `overtimeAllowed: false`, because saving a vacancy that allows overtime
is then refused (see above). It is `true` even when Overtime Pay's values are all fixed (no editable field). With
the seeds: `true` for Salary, Daily and Hourly, `false` for Piece Rate (its Pay Structure has no Overtime Pay).

`options` has one entry per active Benefit and Extra Pay component that has a value, in calculation order (an
inactive component is not listed and not paid):

| Field | Meaning |
|---|---|
| `componentId`, `kind`, `section`, `name`, `method` | The component (`section` is `BENEFITS` or `EXTRA_PAY`). |
| `unitLabel` | How the value reads, e.g. `% of Basic Pay`, `× the hourly rate`, `days of pay`. |
| `paidWhen` | Extra Pay only: the event, e.g. `Approved overtime hours`. |
| `baseText` | The base, e.g. `Basic Pay`; `null` when none. |
| `defaultValue`, `lowerLimit`, `upperLimit` | The default and the company limits. |
| `editable` | `true` when the company may pick a value (lower < upper): show the field only then. A fixed one (`false`) is not shown on the form; its value is used as it is, and the cost preview lists it read-only in `valuesUsed`. **Since step 2f Festival Pay is always `false`**, even with a range: each company festival sets its own multiplier (§6.16). |
| `startsAfter` | Overtime Pay only: `{defaultHours, lowerLimit, upperLimit, editable}`. Show the hours field only when its own `editable` is `true`. |
| `legalMinimum` | Bonus %, Salary EL days and Overtime multiplier: the legal minimum today, else `null`. |
| `note` | **New in step 2f.** Festival Pay only, else `null`: "Set per festival: each company festival sets its own multiplier, 1× to 3×; shown at the default 2×." Show it as read-only text where the field would be. |

422 `No Daily Pay Structure version is in force on 21-Dec-2026.` (or `There is no Daily Pay Structure.`) should never happen after V69.

#### `POST /cost-preview`

Body (`VacancyCostPreviewRequest`): `{vacancyType, companyId, companyAddressId, designationId, payRate,
shiftStartTime, shiftEndTime, lunchDurationMinutes, lunchPaid, weekOffDays, overtimeAllowed, payValues,
expectedWorkedShifts, expectedUnits}`. `payValues` is a list of `{componentId, value, startsAfterHours}` (only the
company's picks; anything left out gets its default). `expectedWorkedShifts` (Salary, default 26) and
`expectedUnits` (Piece Rate, default 1) only shape the quote.

Always send `lunchDurationMinutes`, `lunchPaid` and `overtimeAllowed`, 0 and `false` included. Swagger doesn't list
them as required, but a body without one of them is refused with 400 `MALFORMED_REQUEST` "Request body is missing
or malformed", which names no field.

Refusals (422 `BUSINESS_RULE_VIOLATION`, one `fieldErrors` entry per problem; the message is the problem itself when
there is one, else a count):

- a pick: `payValues[0].componentId` *"… is not a company choice in the Daily Pay Structure in force."*, *"Festival
  Pay is sent twice."*; `payValues[0].value` *"Festival Pay must be between 1× and 3×."*, *"… is fixed at …"*,
  (a value with more than 4 decimals is refused earlier, by 400 `VALIDATION_ERROR`, like the vacancy save; until
  2 Jan 2027 this endpoint answered 422 *"… can have at most 4 decimals."*); `payValues[0].startsAfterHours` *"Only Overtime Pay has “starts after”
  hours."*, *"Overtime must start after 0 to 4 hours."*;
- the shift: `shiftEndTime` *"The shift has no paid hours: check the shift times and the unpaid lunch."* (a `payRate`
  below 0.01, an `expectedWorkedShifts` outside 0 to 31 or a negative `expectedUnits` is refused earlier, by 400
  `VALIDATION_ERROR` with `fieldErrors`, because the request's own field rules run first);
- the minimum wage: `designationId` *"Unknown designation."* or *"This designation has no skill category, so its
  minimum wage can't be found."*; `companyAddressId` *"Can't find the state of this company address …"*; *"No
  minimum wage rate is configured for this state and skill category on 21-Dec-2026. Configure one first."*;
- a missing Payroll Setting the quote needs (normal hours, service fee, GST, the Salary check days, the night
  window). For a vacancy that allows overtime, a missing cut-off or earliest check-in is not a refusal but a block
  (see "The overtime block" below).

The **blocks** a publish would refuse (minimum wage, a legal limit, since step 1g `overtimeAllowed: true` without
an active Overtime Pay and, since the follow-up to step 1h-2, overtime that can never be recorded) are **not**
refusals here: the quote returns them in `blocks`, so the form can
show them next to the numbers. (Saving the vacancy does refuse `overtimeAllowed`, see above.)

**Response: `VacancyPayQuote`** (also inside the vacancy cost preview and saved as the lock's `quoteSnapshot`):

| Field | Meaning |
|---|---|
| `payStructureVersionId`, `versionNo`, `asOf` | The version and the day the quote is for. |
| `quotedFor` | e.g. `One day: a shift of 8 h`, `One month (30 days, 26 worked shifts)`. |
| `payRate`, `payableHours` | The rate and the shift's paid hours (start to end, overnight wraps, minus an unpaid lunch). `payableHours` is `null` for Salary. |
| `nightShift` | The Payroll Settings night window overlaps the shift. |
| `minimumDailyWage` | The state × skill category rate on `asOf`. |
| `minimumWage` | `{applies, passed, hourlyWageAfterBenefits, minimumHourlyWage, minimumPayRate, message}`. The engine's own check (spec §6.3): the rate must carry Basic at the minimum wage with the Included Benefits on top. Daily and Hourly are checked on the shift; Salary on 26 days ("salary minimum-wage check: days") × normal hours; Piece Rate is not checked (`applies: false`). On a failure `minimumPayRate` is the lowest passing rate, rounded up to the paisa. |
| `grossPayPerDay` | Salary: the check month's pay and on-top Benefits ÷ 26; Daily: the shift's; Hourly and Piece Rate: `null`. The vacancy compares it with the designation's gross pay cap. |
| `lines` | The pay lines: `{componentId, name, section, amount, how, extraPayPart}`. |
| `statutoryRows` | `{categoryCode, name, paidBy, base, ratePercent, amount, note}`. |
| `totals` | `{total, wages, addBack, workerStatutory, companyStatutory, fund, wallet, companyCost, fee, beforeGst, gst, grandTotal}`: the same numbers as Try it (§6.10.6). Amounts are exact (up to 6 decimals); round for display. |
| `overtime` | When overtime is allowed and the version has an active Overtime Pay: `{componentId, name, perHour, multiplier, baseNames, startsAfterHours}`. |
| `paidPerEvent` | Try it's "Paid per event" rows, `{componentId, name, event, amount, how, used, note}`. `used: false` with a note when the vacancy can't have the event (no week-off days, overtime not allowed, not a night shift). Since step 2f the Festival Pay row is worked out at the default multiplier and its `note` says it is set per festival, with the range. |
| `valuesUsed` | Every value in force: `{componentId, name, value, unitLabel, startsAfterHours, chosen}` (`chosen` = the company's pick). Since step 2f Festival Pay always shows the version's default with `chosen: false`, even when an old period saved a value for it. |
| `blocks` | What stops a publish: the minimum wage, Bonus % below the legal minimum, Salary EL days below the floor, a missing legal-limit setting, since step 1g `overtimeAllowed: true` without an active Overtime Pay (the save check's text: `Overtime can’t be allowed: the Piece Rate Pay Structure in force has no active Overtime Pay. Turn overtime off.`) and, since the follow-up to step 1h-2, overtime that can never be recorded (see "The overtime block" below). Publish refuses with every block in one 422: one `fieldErrors` entry each, `field` null; the message is the block itself when there is one, else `The vacancy can't be published yet: N problems. Fix them and try again.` |
| `warnings` | Allowed but worth showing: Overtime below the legal multiplier. |
| `notes` | The engine's notes, as in Try it. |
| `statutoryVersions` | `{categoryId, code, name, versionId, effectiveFrom}` of each statutory category applied. |
| `assumptions` | `{daysInMonth, workedShifts, units, workerAge, esicEligible, employeePfAlreadyThisMonth, normalHours, serviceFeePercent, gstPercent}`: the quote's worker is Try it's (age 30, ESIC eligible, no PF so far). |

Worked check (plan §6.3, `VacancyPayQuoterTest`): Daily ₹200, a 4-hour shift, minimum wage ₹283.04 a day →
`minimumWage.hourlyWageAfterBenefits` **₹45.28**, passed (minimum ₹35.38). Daily ₹150 on the same shift fails with
`minimumPayRate` **160.39**. Daily ₹1,000, 8 hours → `totals.wallet` 936.25, `grandTotal` 1,398.65 (plan Example 1).

**The overtime block** (follow-up to step 1h-2, plan §18 AO-Q2). Overtime is recorded only at a check-out, and a day
takes its check-out only until its **closing time**: the earlier of the shift end + the "Forgotten check-out cut-off"
and the moment the next shift's check-in opens (its start − the "Earliest check-in"), never before the shift end
(`docs/attendance-api.md` §2.1). So a check-out can come at most this long after the shift end: the cut-off, or
24 h − the shift's length − the earliest check-in when that is shorter, and never less than 0. Overtime Pay's
"starts after" hours must be **less** than that; equal is too late, because the check-out must come before the
closing time. Otherwise the quote has a block. The rules:

- Checked only when the vacancy allows overtime and the version has an active Overtime Pay (without one, the
  step 1g block above applies instead). A vacancy without overtime reads neither setting.
- Checked on the two settings in force on the quote's date (today), never on changes scheduled later. The
  company's grace is not counted: it is the company's own choice and may change after publish.
- With the seeds (cut-off 4 h, earliest check-in 2 h) a check-out is taken until 4 h after the end of any shift of
  up to 18 hours, so only "starts after" 4 h, the company's highest pick, is blocked.
- Not checked when a vacancy is saved. Shown in the cost previews (`POST /cost-preview` and the vacancy's own),
  refused at publish (422, one `fieldErrors` entry with `field` null, like every block), and shown in a published
  vacancy's preview, which uses today's settings: if a Super Admin later lowers the cut-off or raises the earliest
  check-in, a published vacancy's preview can show the block. The vacancy stays published and its locked "starts
  after" doesn't change. Since step 1h-4 the Payroll Settings preview and the saved change warn about it first,
  naming the published vacancies whose overtime could no longer be recorded (`warnings`, §6.6); the warning
  never blocks the change.

The text is the fact, then only the fixes that each make the overtime reachable on their own: lower "starts after"
(when the company may pick that low), else turn overtime off; raise the cut-off (when the cut-off limits the time
and its 12-hour maximum would help); shorten the shift or lower the earliest check-in (when the next shift's
check-in limits it). Examples:

- `No overtime can be recorded on this vacancy: it starts after 4 h, but a check-out is taken only until 4 h after the shift end (the “Forgotten check-out cut-off” in Payroll Settings). Lower “starts after” to 3 h or ask a Super Admin to raise the cut-off.` (the seeded settings, a 09:00–18:00 shift)
- `No overtime can be recorded on this vacancy: it starts after 2 h, but a check-out is taken only until 1 h 30 min after the shift end, when the next shift’s check-in opens 2 hours before it starts (the “Earliest check-in” in Payroll Settings). Lower “starts after” to 1 h, shorten the shift or ask a Super Admin to lower the earliest check-in.` (a 06:00–02:30 shift)
- `No overtime can be recorded on this vacancy: this 08:00-08:00 shift takes no check-out after its end, because the next shift’s check-in opens 2 hours before it starts (the “Earliest check-in” in Payroll Settings). Turn overtime off or shorten the shift.` (a 24-hour shift)
- A setting with no value on the quote's date: `No value for “Forgotten check-out cut-off” on 21-Dec-2026.` (or
  `“Earliest check-in”`); the overtime is not checked further until both have a value.

#### `GET /vacancies/{vacancyId}/pay-terms`

`VacancyPayTermsView`: `{vacancyId, periods: [...]}`, oldest first. Each period: `{id, effectiveFrom, effectiveTo,
status, changeKind, changeId, reason, changedBy: {id, name, userType}, createdAt, payStructureVersionId, versionNo,
values: [{componentId, name, value, unitLabel, startsAfterHours, companyMin, companyMax, startsAfterMin,
startsAfterMax, breakable}], quoteSnapshot}`. Publishing writes the first period (`changeKind: PUBLISH`, effective the
publish day, IST); since step 2e a Super Admin's move or lock break adds a later `MOVE` or `LOCK_BREAK` period from a
future date (§6.12.1), and the earlier periods stay as history. Only one period pays on a given day: the latest one
that has started. A backfilled period (V73) has
`quoteSnapshot: {"backfilled": true}` and `changedBy: {"name": "System", "userType": "SYSTEM"}` (no `id`), and starts
on the vacancy's first day: the earliest of its start date, its first attendance day and its publish day (V80). 404 `This vacancy has no pay terms: it is not
published, or it doesn't exist.`

The fields step 2e adds (the others are as before):

| Field | Meaning |
|---|---|
| `effectiveTo` | The period's last day: the day before the next period starts. Left out for the last period, which runs until the vacancy ends. |
| `status` | Where the period stands on today's date (IST): `ENDED` (a later period has started), `IN_FORCE` (it pays today) or `SCHEDULED` (it starts after today: a saved move or lock break, whose change can still be cancelled, or a first period that starts on the vacancy's first day, still to come). |
| `changeId` | The step 2e change that added a `MOVE` or `LOCK_BREAK` period: `GET /vacancies/pay-terms/changes/{changeId}` shows it and, while the period is `SCHEDULED`, `POST /vacancies/pay-terms/changes/{changeId}/cancel` cancels it (both Super Admin only, §6.12.6). Left out for the `PUBLISH` period. |
| `reason`, `changedBy` | For a `MOVE` or `LOCK_BREAK` period: the change's reason and the Super Admin who saved it (for `PUBLISH`: who published, no reason). |
| `values[].companyMin`, `values[].companyMax` | The company limits of the value in the period's version; equal when the value is fixed. |
| `values[].startsAfterMin`, `values[].startsAfterMax` | Overtime Pay's "starts after" range in that version; left out for every other component. |
| `values[].breakable` | Whether a Super Admin may break the lock on this value (§6.12.3): a company choice of the version (its value, or Overtime Pay's hours, can move), except Festival Pay, which is never set per vacancy: each company festival sets its own multiplier (step 2f, §6.16). A lock break starts from the vacancy's last period, so read `breakable` and the limits on the **last** period. |

When a value's component isn't found in the period's version, `name`, `unitLabel` and the limits are left out and
`breakable` is `false`.

Example (fictional ids): a night-shift Daily vacancy published on 21-Dec-2026 with Overtime Pay at 2.5×, then moved on
27-Dec-2026 to Daily version 2 from 01-Apr-2027 (the move of §6.12.5), read on 27-Dec-2026:

```jsonc
{
  "success": true,
  "data": {
    "vacancyId": "7d6c5b4a-3f2e-4d1c-9b8a-7e6f5d4c3b2a",
    "periods": [
      {
        "id": "8e7d6c5b-4a3f-4e2d-9c1b-0a9f8e7d6c5b",
        "effectiveFrom": "2026-12-21",
        "effectiveTo": "2027-03-31",            // the day before the next period starts
        "status": "IN_FORCE",
        "changeKind": "PUBLISH",                 // no changeId and no reason
        "changedBy": { "id": "1f2e3d4c-5b6a-4978-8695-a4b3c2d1e0f9", "name": "Super Admin", "userType": "ADMIN" },
        "createdAt": "2026-12-21T05:30:00Z",
        "payStructureVersionId": "5b1f0c3e-2a4d-4e8f-9c7b-1d2e3f4a5b6c",
        "versionNo": 1,
        "values": [
          { "componentId": "97e1221a-63b5-3243-a149-752cffbba036", "name": "Bonus", "value": 8.33, "unitLabel": "(%)", "companyMin": 8.33, "companyMax": 8.33, "breakable": false },
          { "componentId": "0f2c9687-409a-3720-809d-39f46be93a6f", "name": "Overtime Pay", "value": 2.5, "unitLabel": "(×)", "startsAfterHours": 1, "companyMin": 1, "companyMax": 3, "startsAfterMin": 0, "startsAfterMax": 4, "breakable": true },
          { "componentId": "4145bf7d-9b7a-3596-a303-ff717b69c9fb", "name": "Night Allowance", "value": 0, "unitLabel": "(₹ per night shift)", "companyMin": 0, "companyMax": 0, "breakable": false },
          { "componentId": "fa2a3868-3d3b-36ab-aa1f-c192398ffe3d", "name": "Festival Pay", "value": 2, "unitLabel": "(×)", "companyMin": 1, "companyMax": 3, "breakable": false }
          // … Earned Leave and Week-off Work Pay
        ],
        "quoteSnapshot": { /* the quote saved at publish */ }
      },
      {
        "id": "4d5e6f7a-8b9c-4d0e-9f1a-3b4c5d6e7f8a",
        "effectiveFrom": "2027-04-01",           // the last period: no effectiveTo
        "status": "SCHEDULED",
        "changeKind": "MOVE",
        "changeId": "9a8b7c6d-5e4f-4a3b-8c2d-1e0f9a8b7c6d",
        "reason": "Moving to the night allowance of Daily version 2",
        "changedBy": { "id": "1f2e3d4c-5b6a-4978-8695-a4b3c2d1e0f9", "name": "Super Admin", "userType": "ADMIN" },
        "createdAt": "2026-12-27T06:30:00Z",
        "payStructureVersionId": "6c2a1d4f-3b5e-4f9a-8d7c-2e3f4a5b6c7d",
        "versionNo": 2,
        "values": [
          { "componentId": "0f2c9687-409a-3720-809d-39f46be93a6f", "name": "Overtime Pay", "value": 2, "unitLabel": "(×)", "startsAfterHours": 1, "companyMin": 1, "companyMax": 2, "startsAfterMin": 0, "startsAfterMax": 4, "breakable": true },
          { "componentId": "4145bf7d-9b7a-3596-a303-ff717b69c9fb", "name": "Night Allowance", "value": 50, "unitLabel": "(₹ per night shift)", "companyMin": 50, "companyMax": 50, "breakable": false }
          // … the other values of version 2
        ],
        "quoteSnapshot": { /* the quote of the new terms on 01-Apr-2027 */ }
      }
    ]
  }
}
```

**What reads the lock:** attendance check-out takes Overtime Pay's "starts after" hours from the period in force on
the attendance date (no period = no overtime). The vacancy cost preview of a published vacancy uses the version and
values of the period in force today (so a scheduled move or lock break shows there only from its date), with today's
law, settings and minimum wage, and the current pay rate. **Payroll credits
(step 1f)** read the period in force on each credit date: no period on that date stops the day with `No locked
pay terms for this vacancy on {date}: its pay terms start on the day it was published.` The credit saves the
period it used (`versions.vacancyPayStructureId`, §6.1).

#### 6.12.1 Pay terms changes of running vacancies (step 2e)

> **New in step 2e** (plan `docs/payroll-redesign-plan.md` D11 and §18 AW-1 to AW-4; migration `V89`). **Built and
> tested 27 Dec 2026, on Azure dev since 27 Dec 2026, revision 0000089.** The setup mockup v3.5 shows it on Vacancy
> pay terms (badge "New in step 2e"; `?shot=terms-move-preview`, `?shot=terms-change`), and `payroll-ui-guide.md` P6
> maps it to these endpoints.

Publishing locks a vacancy's pay terms (above). A **Super Admin** can then change the lock of a **running** vacancy
(published, and not ending before the change's date), from a date tomorrow or later, in two ways:

- **Move to a newer version** (§6.12.2): one vacancy (`scope: VACANCY`), or every running vacancy of a type
  (`scope: TYPE`), moves to a newer `ACTIVE` version of its type's Pay Structure. This is how a version activated
  later reaches the vacancies published before it: activating a version never changes them (§6.10 #14).
- **Lock break** (§6.12.3): 1 to 20 company values of one vacancy change, inside the company limits of the version it
  is already on, for example when the company agrees a higher allowance for that vacancy.

All six endpoints are **Super Admin only** (no permission code grants them, §8): anyone else gets
`403 ACCESS_DENIED` `You do not have permission to perform this action`, and a call without a sign-in gets
`401 UNAUTHENTICATED` `Authentication is required`. The body is checked before the role, so a bad body is a 400 for
any signed-in admin.

| Endpoint | Body | Response `data` | What it does |
|---|---|---|---|
| `POST /vacancies/pay-terms/move/preview` | `MovePayTermsRequest` | `PayChangePreviewResponse` | What the move would do. Nothing is written. |
| `POST /vacancies/pay-terms/move` | `MovePayTermsRequest`, with `reason` | `PayChangeResultView` | Saves the move. |
| `POST /vacancies/{vacancyId}/pay-terms/break-lock/preview` | `BreakLockRequest` | `PayChangePreviewResponse` | What the lock break would do. Nothing is written. |
| `POST /vacancies/{vacancyId}/pay-terms/break-lock` | `BreakLockRequest`, with `reason` | `PayChangeResultView` | Saves the lock break. |
| `GET /vacancies/pay-terms/changes/{changeId}` | none | `PayChangeView` | One saved change, cancelled or not. |
| `POST /vacancies/pay-terms/changes/{changeId}/cancel` | `CancelPayChangeRequest` | `PayChangeView` | Cancels a saved change before its date. |

**The rules of both tools:**

1. **From tomorrow, after the latest period.** `effectiveFrom` must be after today (the India date): any day of the
   month, for every type. It must also be after the start of the vacancy's latest pay terms period, because periods
   are only added after the last one. To use an earlier date than a change already saved, cancel that change first.
2. **A new period; the past stays.** Saving adds a period from the date to each changed vacancy (`changeKind` `MOVE`
   or `LOCK_BREAK`, with the change's `changeId`, reason and Super Admin; see the GET above). It holds every value of
   the vacancy, the fixed ones too, like the publish period. Its `quoteSnapshot` is the new terms' quote on the date
   with the checks it was judged by: no `blocks`, and the minimum-wage and gross pay cap warnings of §6.12.4 (the
   warnings about lower pay stay in the change's `details`, §6.12.6). The days before the date keep the earlier
   period, so no credit already made changes. From the date on, the credits and attendance's Overtime "starts after"
   hours read the new period.
3. **Only payroll's terms change.** The vacancy's own fields stay as they are: its pay rate, its shift and its
   `payValues` (the picks it was published with, `docs/vacancy-api.md`). The period is what pays.
4. **The preview never blocks the save.** Each tool has a preview that makes the same plan and runs the same checks,
   writes nothing and needs no reason. The save doesn't need a preview first: it runs every check again and saves the
   vacancies that still pass, so its answer can differ from the preview's.
5. **One save at a time.** Every save and cancel waits for one database lock, so two Super Admins can't add periods
   at the same moment. Under the lock the save reads each vacancy's latest period again. When it is no longer the
   period the plan started from (a change was saved or cancelled in the meantime), a `VACANCY` move or a lock break
   answers `409 CONFLICT` `The vacancy's pay terms changed while you were saving. Preview again.`, and a `TYPE` move
   skips that vacancy (`CHANGED_WHILE_SAVING`) and saves the others, or answers `409 CONFLICT` `Every vacancy's pay
   terms changed while you were saving. Preview again.` when none is left. The screen previews again, then saves
   again.
6. **Who is told** (AW-3). A save sends step 2d's change notice (§6.15) to the owners of each company with a changed
   vacancy: an email now, and a reminder a few days before the date; a cancel sends a withdrawal. The reason is saved
   with the change and shown in the pay terms, but never emailed. Workers are not messaged yet (there is no worker
   app or SMS template): the save records each worker assigned to a changed vacancy that day (table
   `vacancy_pay_change_worker`), so they can be told later.
7. **Cancel before the date** (AW-4, §6.12.6), with a reason: the change's periods are deleted, and the change itself
   stays, marked `CANCELLED`.

**On the screen** (a suggestion; the setup mockup v3.5 shows it, and `payroll-ui-guide.md` P6 has the details):

- The vacancy's pay terms (`GET /vacancies/{vacancyId}/pay-terms`) list the periods with their `status`. A
  period with a `changeId` gets "View change", which offers Cancel while the change is `SAVED` and its
  `effectiveFrom` is after today (§6.12.6).
- **Move to a newer version:** offer the versions of the vacancy's type that are `ACTIVE` and newer than the last
  period's `versionNo` (the Pay Structure's version list, §6.10 #3), and a date from tomorrow, on or after the
  version's own `effectiveFrom`. Call the preview and show its rows (`valueChanges`, `blocks`, `warnings`), `impact`,
  `money` and `notes`; then ask for the reason and save. The same dialog can offer "every running {Type} vacancy"
  (`scope: TYPE`), which fits right after a version is activated.
- **Lock break:** on the **last** period, show each value with `breakable: true` as a field limited to `companyMin`
  to `companyMax` (Overtime Pay's hours: `startsAfterMin` to `startsAfterMax`). Call the preview with the changed
  values only, then save with a reason.
- After a save, show its `notes` as they come and reload the pay terms.

#### 6.12.2 Move to a newer version

`POST /vacancies/pay-terms/move/preview` and `POST /vacancies/pay-terms/move` take the same body,
`MovePayTermsRequest`:

| Field | Type | Rule |
|---|---|---|
| `scope` | `VACANCY` or `TYPE` | Required. `VACANCY`: one vacancy. `TYPE`: every running vacancy of the version's type. |
| `vacancyId` | UUID | Required for `VACANCY`; leave it out for `TYPE`. |
| `payStructureVersionId` | UUID | Required. The version to move to: `ACTIVE` (not a draft), starting on or before `effectiveFrom`. |
| `effectiveFrom` | date, `yyyy-MM-dd` | Required. The first day of the new terms (rule 1). |
| `reason` | text, at most 500 characters | Required to save; the preview doesn't need it. Saved tidied (trimmed, each run of spaces made one). Never sent to companies. |

```json
{
  "scope": "VACANCY",
  "vacancyId": "7d6c5b4a-3f2e-4d1c-9b8a-7e6f5d4c3b2a",
  "payStructureVersionId": "6c2a1d4f-3b5e-4f9a-8d7c-2e3f4a5b6c7d",
  "effectiveFrom": "2027-04-01",
  "reason": "Moving to the night allowance of Daily version 2"
}
```

For a type, send `"scope": "TYPE"` and no `vacancyId`.

**Which vacancies.** `VACANCY`: that vacancy, which must be running on the date. `TYPE`: every vacancy that is
published and running on the date and whose type is the version's type, by vacancy code. Each vacancy is planned on
its own: the values of its latest period are carried to the new version (below), and the new terms are quoted on the
date and checked (§6.12.4). A vacancy that can't move is **skipped**, with a reason; a `TYPE` move saves the others.

**Skip reasons** (`skipReason` and `skipText` on the vacancy's row; enum `PayChangeSkipReason`). A move checks, in
this order: no pay terms, not running, another Pay Structure, the date, the version, the quote, the checks; a vacancy
gets the first reason that applies. The date is checked before the version on purpose: a vacancy with a change
already saved from that date or later is told so, even when that change is to the same version. `skippedByReason` and
"Nothing to move" list the reasons in the table's order.

| `skipReason` | When | `skipText` |
|---|---|---|
| `NOT_RUNNING` | Its facts can't be read (it stopped running while the plan was made). | `It isn't running any more.` |
| `NO_PAY_TERMS` | It has no pay terms period. | `It has no locked pay terms.` |
| `ALREADY_ON_VERSION` | Its latest period is on the target version or a newer one: a move only goes forward. | `Already on Daily version 2.` · `On version 3, newer than 2.` |
| `OTHER_STRUCTURE` | Its latest period uses another Pay Structure than the target version's. | `Its pay terms use another Pay Structure.` |
| `DATE_NOT_AFTER_CURRENT` | Its latest period is the one saved at publish, and it starts on or after the date. | `Its pay terms start on 05-Apr-2027: pick a later date.` |
| `CHANGE_ALREADY_SCHEDULED` | Its latest period is a saved change (a move or a lock break) from the date or later. | `A change from 01-Apr-2027 is already saved: pick a later date, or cancel that change first.` |
| `BLOCKED` | A check on the new terms blocks it (§6.12.4). The row keeps its `valueChanges`, `blocks` and `warnings`. | The blocks, joined with `; ` |
| `QUOTE_REFUSED` | The new terms can't be quoted: a value doesn't fit the version, or a setting or rate the quote needs is missing on the date. The row keeps its `valueChanges`. | The quote's problems, joined with `; ` |
| `CHANGED_WHILE_SAVING` | Save only: its pay terms changed between the plan and the write (rule 5). | `Its pay terms changed while saving.` |

**What happens to the values** (AW-1, "keep real choices"). Each value of the vacancy's latest period goes to the new
version like this:

- A **real choice** (the company could set the value in the old version, and it differs from the old default)
  **stays** when the new version still lets the company set it, in the same unit (the same method; for an Other Extra
  Pay, paid for the same event) and inside the new limits.
- Anything else takes the **new version's default**: a value that was not a real choice, a choice outside the new
  limits, a value whose unit changes, and a value the new version fixes.
- Overtime Pay's "starts after" hours follow the same rule on their own.
- A component the new version adds or switches on gets its default; one it removes or switches off is no longer paid.

Each value that changes is listed in the row's `valueChanges` (`PayValueChange`):

| Field | Meaning |
|---|---|
| `componentId`, `name` | The component. |
| `unitLabel` | How the value reads: `(%)`, `(×)`, `(days a month)`, or `(₹ per {event})` such as `(₹ per night shift)`. |
| `unitLabelBefore` | Only for `UNIT_CHANGED`: the unit of `before`, from the old version, e.g. `(₹ per night shift)` when `unitLabel` is `(%)`. When the two units read alike (the two "%" methods), both name their method instead, e.g. `(% of Pay Rate)`. Left out otherwise. |
| `before`, `after` | The value before and after. `before` is left out for `NEW_COMPONENT`, `after` for `DROPPED`. |
| `startsAfterBefore`, `startsAfterAfter` | Overtime Pay's "starts after" hours before and after; left out for every other component. |
| `reason` | Why it changes (`PayValueChangeReason`, below). When the value and the hours both change, the value's reason is given. |

| `reason` | Meaning |
|---|---|
| `NEW_DEFAULT` | The value was not a real choice (the old default, or a value the company couldn't set), so it takes the new default. |
| `OUT_OF_LIMITS` | A real choice outside the new limits: it takes the new default. |
| `UNIT_CHANGED` | The value is worked out another way in the new version (another method, or an Other Extra Pay paid for another event): it takes the new default. Listed even when the number stays the same, because a number means something else in another unit; `unitLabelBefore` gives the old unit. |
| `NOW_FIXED` | The company could set it before; the new version fixes it. |
| `FIXED_VALUE_CHANGED` | The company could set it in neither version; the new version has another fixed value. |
| `NEW_COMPONENT` | A component the new version adds or switches on: its default. |
| `DROPPED` | A component the new version removes or switches off: no longer paid. Listed last. |
| `BROKEN` | A lock break (§6.12.3). |

`NEW_DEFAULT`, `OUT_OF_LIMITS` and `NOW_FIXED` apply to Overtime Pay's hours too. A change that may lower pay for
the vacancy's current workers (a lower value, later "starts after" hours, a dropped component whose value wasn't 0, or
a unit change) adds a warning to the row (§6.12.4); nothing refuses it.

**Errors of the move and its preview:**

| HTTP | `code` | When, with the exact `message` |
|---|---|---|
| 400 | `VALIDATION_ERROR` | `Request validation failed`, with `fieldErrors`: `scope`, `payStructureVersionId` or `effectiveFrom` missing (`must not be null`); `reason` over 500 characters (`size must be between 0 and 500`). `scope` and `vacancyId` that don't fit together: `Send vacancyId for scope VACANCY, and none for scope TYPE.` (no `fieldErrors`). |
| 400 | `MALFORMED_REQUEST` | No body, invalid JSON, an unknown `scope`, or a date not in `yyyy-MM-dd`: `Request body is missing or malformed` |
| 401 | `UNAUTHENTICATED` | No sign-in: `Authentication is required` |
| 403 | `ACCESS_DENIED` | Not a Super Admin: `You do not have permission to perform this action` |
| 404 | `RESOURCE_NOT_FOUND` | `No Pay Structure version {id}.` · for `VACANCY`, a vacancy with no pay terms period: `This vacancy has no pay terms: it is not published, or it doesn't exist.` |
| 409 | `CONFLICT` | Save only (rule 5): `The vacancy's pay terms changed while you were saving. Preview again.` (`VACANCY`) · `Every vacancy's pay terms changed while you were saving. Preview again.` (`TYPE`) |
| 422 | `BUSINESS_RULE_VIOLATION` | The texts below, in the order they are checked. |

1. **Save only, the reason and the date together:** `reason` `Enter a reason: it is saved with the change.` (missing
   or blank) and `effectiveFrom` `Pick a date from tomorrow (28-Dec-2026) or later: a pay terms change never starts
   today or earlier.` (today or earlier). With both, the message is `The change has 2 problems. Fix them and try
   again.`
2. **The date** (the preview too): the same `effectiveFrom` text.
3. **The version:** `payStructureVersionId` `Daily version 3 is a draft: activate it first.` · `effectiveFrom`
   `Daily version 2 starts on 01-Apr-2027: pick that date or later.`
4. **`VACANCY`, a vacancy that doesn't run on the date** (no `field`): `This vacancy isn't running on 01-Apr-2027: it
   ends before then, or it is no longer published.`
5. **Save only, `VACANCY`, the vacancy is skipped** (the preview shows it as a `SKIP` row instead): its `skipText`, on
   the field to fix: `effectiveFrom` for `DATE_NOT_AFTER_CURRENT` and `CHANGE_ALREADY_SCHEDULED`,
   `payStructureVersionId` for `ALREADY_ON_VERSION` and `OTHER_STRUCTURE`. `BLOCKED`: one `fieldErrors` entry per
   block, with no `field`; the message is the block itself when there is one, else `The change can't be saved: N
   problems. Fix them and try again.` Any other skip: its `skipText` as the message, without `fieldErrors`.
6. **Save only, `TYPE`, no vacancy can move:** `Nothing to move: no Daily vacancy is running on 01-Apr-2027.` ·
   `Nothing to move: the one running Daily vacancy can't move to version 2 from 01-Apr-2027.` · `Nothing to move:
   none of the 3 running Daily vacancies can move to version 2 from 01-Apr-2027.` Then one `fieldErrors` entry per
   skip reason, with no `field`: `{1 vacancy | N vacancies} {what}.`, where `{what}` is `no longer running`
   (`NOT_RUNNING`), `with no pay terms`, `already on version 2 or a newer one`, `on another Pay Structure`, `with pay
   terms starting on or after 01-Apr-2027`, `with a change already saved from 01-Apr-2027 or later`, `blocked by a
   check on the new terms`, `that can't be quoted on the new terms` or `changed while saving`.
7. **Save only, the day turned while saving** (a save started just before midnight): `effectiveFrom` `It is now
   01-Apr-2027: pick a date from tomorrow (02-Apr-2027) or later.`

Example: the same `TYPE` move saved a second time (every vacancy now has a change from that date):

```json
{ "success": false, "error": {
    "code": "BUSINESS_RULE_VIOLATION",
    "message": "Nothing to move: none of the 3 running Daily vacancies can move to version 2 from 01-Apr-2027.",
    "fieldErrors": [ { "message": "3 vacancies with a change already saved from 01-Apr-2027 or later." } ],
    "timestamp": "2026-12-27T06:40:00Z",
    "traceId": "0f8c...-correlation-id"
} }
```

#### 6.12.3 Lock break

`POST /vacancies/{vacancyId}/pay-terms/break-lock/preview` and `POST /vacancies/{vacancyId}/pay-terms/break-lock`
take the same body, `BreakLockRequest`; the vacancy is in the path:

| Field | Type | Rule |
|---|---|---|
| `effectiveFrom` | date, `yyyy-MM-dd` | Required. The first day of the new values (rule 1). |
| `reason` | text, at most 500 characters | Required to save; the preview doesn't need it. Never sent to companies. |
| `values` | list, 1 to 20 entries | Required. Only the values to change; every other value stays as it is. |
| `values[].componentId` | UUID | Required. A value marked `breakable` on the vacancy's last pay terms period (GET above). |
| `values[].value` | number, 0 or more, at most 4 decimals | Required. The new value, inside the company limits of the vacancy's version (`companyMin` to `companyMax`). For an Overtime Pay whose multiplier is fixed but whose hours the company may set, send the current value. |
| `values[].startsAfterHours` | whole number, 0 to 24 | Overtime Pay only, optional: the new "starts after" hours, inside `startsAfterMin` to `startsAfterMax`. Leave it out to keep the current hours. |

```json
{
  "effectiveFrom": "2027-04-01",
  "reason": "The company agreed overtime at 2.5 times after 2 hours",
  "values": [
    { "componentId": "0f2c9687-409a-3720-809d-39f46be93a6f", "value": 2.5, "startsAfterHours": 2 }
  ]
}
```

A lock break keeps the vacancy on its version: the row's `fromVersionNo` and `toVersionNo` are the same, there is no
`target`, and each changed value has the reason `BROKEN`. The vacancy's other company choices are kept. It stays
inside the version's limits: to go outside them, activate a new Pay Structure version and move the vacancy (§6.12.2).
The checks and the money are the move's (§6.12.4). Unlike a move, a value that can't be set, or new terms that can't
be quoted, refuse the request (also the preview) instead of skipping the vacancy.

**Refused values** (422 `BUSINESS_RULE_VIOLATION`, one `fieldErrors` entry per problem, `i` being the entry's position
from 0; the message is the problem itself when there is one, else `The lock break has N problems. Fix them and try
again.`):

| `field` | Text |
|---|---|
| `values[i].componentId` | `{componentId} is not on this vacancy's Pay Structure.` (no component of the vacancy's version has this id) · `{name} is switched off in this vacancy's Pay Structure version, so it can't be set.` · `{name} can't be set for one vacancy: only company choices outside the Pay Rate Breakup can (see "breakable" in the vacancy's pay terms).` (a Pay Rate Breakup line, or a component with no value) · `{name} is sent twice.` · `Festival Pay isn't set on a vacancy: each company festival sets its own multiplier (Payroll → Festivals).` (since step 2f) · `{name} is fixed by the Pay Structure, so it can't be changed for one vacancy.` |
| `values[i].value` | `{name} can have at most 4 decimals.` · `{name} is fixed at {value}.` (an Overtime Pay whose multiplier is fixed, e.g. `Overtime Pay is fixed at 2×.`) · `{name} must be between {min} and {max}. To go outside them, activate a new Pay Structure version and move the vacancy.` (e.g. `Overtime Pay must be between 1× and 3×. To go outside them, …`) · `That is the current value.` (the value, and the hours when sent, are what the vacancy already has) |
| `values[i].startsAfterHours` | `Only Overtime Pay has “starts after” hours.` · `Overtime starts after 1 h, fixed by the Pay Structure.` · `Overtime must start after 0 to 4 hours.` |

(The code also has `values` `Choose at least one value to change.`, `values[i].componentId` `Choose a component.` and
`values[i].value` `Enter a value for {name}.`, but the request's own validation answers those cases first, with 400.)

**Errors of the lock break and its preview:**

| HTTP | `code` | When, with the exact `message` |
|---|---|---|
| 400 | `VALIDATION_ERROR` | `Request validation failed`, with `fieldErrors`: `effectiveFrom` missing (`must not be null`); `values` missing or empty (`must not be empty`) or over 20 entries (`size must be between 0 and 20`); an entry `values[i]` that is null, or its `componentId` or `value` missing (`must not be null`); `values[i].value` below 0 (`must be greater than or equal to 0`) or a giant number (`Must have at most 15 digits before the decimal point and 20 after it.`); `values[i].startsAfterHours` below 0 or above 24 (`must be greater than or equal to 0` / `must be less than or equal to 24`); `reason` over 500 characters (`size must be between 0 and 500`). A bad UUID in the path: `Invalid value for parameter 'vacancyId'`. |
| 400 | `MALFORMED_REQUEST` | No body, invalid JSON, or a date not in `yyyy-MM-dd`: `Request body is missing or malformed` |
| 401 | `UNAUTHENTICATED` | No sign-in: `Authentication is required` |
| 403 | `ACCESS_DENIED` | Not a Super Admin: `You do not have permission to perform this action` |
| 404 | `RESOURCE_NOT_FOUND` | The vacancy has no pay terms period: `This vacancy has no pay terms: it is not published, or it doesn't exist.` |
| 409 | `CONFLICT` | Save only (rule 5): `The vacancy's pay terms changed while you were saving. Preview again.` |
| 422 | `BUSINESS_RULE_VIOLATION` | In this order: the save's reason and date (as the move's item 1); the date (item 2); the vacancy doesn't run on the date (item 4); a date not after the start of the vacancy's latest period: save only, `effectiveFrom` `Its pay terms start on {date}: pick a later date.` or `A change from {date} is already saved: pick a later date, or cancel that change first.` (the preview shows a `SKIP` row instead, and checks no value); the refused values (above); new terms that can't be quoted: the quote's own refusal as it is (the texts of `POST /cost-preview` above, such as a minimum wage rate or a Payroll Setting missing on the date); save only, its blocks (as the move's item 5); save only, the day turned while saving (item 7). |

Example: a preview with two problems:

```json
{ "success": false, "error": {
    "code": "BUSINESS_RULE_VIOLATION",
    "message": "The lock break has 2 problems. Fix them and try again.",
    "fieldErrors": [
      { "field": "values[0].value", "message": "Overtime Pay must be between 1× and 3×. To go outside them, activate a new Pay Structure version and move the vacancy." },
      { "field": "values[1].componentId", "message": "Festival Pay isn't set on a vacancy: each company festival sets its own multiplier (Payroll → Festivals)." }
    ],
    "timestamp": "2026-12-27T06:35:00Z",
    "traceId": "0f8c...-correlation-id"
} }
```

#### 6.12.4 The checks, the warnings and the money

The new terms of each vacancy are quoted on the change's date like its cost preview (a `VacancyPayQuote`, see
`POST /cost-preview` above): its own pay rate, shift and designation, the values of the new terms, and the law, the
Payroll Settings and the minimum wage in force on that date (AW-2).

- **Blocks refuse the vacancy** (`blocks` on its row: a `TYPE` move skips it as `BLOCKED`, a one-vacancy save is
  refused with them): the quote's own blocks (a legal limit such as Bonus % below the legal minimum, overtime allowed
  without an active Overtime Pay, or overtime that can never be recorded; the texts are in `POST /cost-preview`
  above), and the two checks below.
- **Minimum wage.** A minimum-wage failure of the new terms blocks only when the change causes it. When the vacancy's
  current terms, quoted on the same date, fail it too, it is a warning instead: `Its current terms are already below
  the minimum wage on 01-Apr-2027, so this isn't refused: the automatic top-up pays its workers the difference. Raise
  the pay rate to clear it.` When the current terms can't be quoted, the block stays. Piece Rate quotes have no
  minimum-wage check (`applies: false`).
- **Gross pay cap**, as at publish, for Daily and Salary quotes (the ones with a `grossPayPerDay`). Above the
  designation's maximum daily gross pay cap, `Gross pay per day (1450.00) exceeds this designation's maximum daily
  gross pay cap (1400.00).` is a block when the Payroll Setting `GROSS_PAY_CAP_ENFORCEMENT` on the date is `BLOCK`,
  otherwise a warning that ends ` Allowed because GROSS_PAY_CAP_ENFORCEMENT is WARN.`. When the setting has no value
  on the date, it is two blocks: that text and `No value for “Gross pay cap enforcement” on 01-Apr-2027.` A
  designation that can't be found is a block too: `This vacancy's designation can't be found, so its gross pay cap
  can't be checked.`
- **Warnings never refuse** (`warnings` on the row, in this order): the quote's own (such as Overtime below the legal
  multiplier), the minimum-wage and gross pay cap ones above, then one for each value change that may lower pay for
  the vacancy's current workers (shown only; nothing enforces it):
  - `This lowers {name} for the vacancy's current workers: {before} → {after} {unit}.` (a lower number), for example
    `This lowers Overtime Pay for the vacancy's current workers: 2.5 → 2 (×).`; when the hours go up too, `, and it
    starts after {h2} h instead of {h1} h` comes before the full stop
  - `This lowers pay for the vacancy's current workers: {name} starts after {h2} h instead of {h1} h.` (the number
    doesn't go down, but Overtime Pay's hours go up, so fewer hours are paid as overtime)
  - `This may lower pay for the vacancy's current workers: {name} is dropped.` (a dropped component whose value wasn't
    0)
  - `This may change {name} for the vacancy's current workers: its unit changes, {before} {old unit} → {after} {unit}.`
    (every `UNIT_CHANGED`, whether the number goes up or down: numbers in two units can't be compared), for example
    `This may change Night Allowance for the vacancy's current workers: its unit changes, 30 (₹ per night shift) → 5
    (%).`; the hours part is added the same way

**The money** (`money`, previews only; `PayChangeMoney`): what the change does per day to the companies' bills and
to the workers' wages, over the vacancies that change.

| Field | Meaning |
|---|---|
| `companyBillChangePerDay` | The change of the bills per day, GST included (the quote's `totals.grandTotal`). Rupees, 2 decimals; below 0 = less. |
| `workerWagesChangePerDay` | The change of the wages per day: the quote's `totals.wages`, which adds up only the pay lines that count as wages (the "counts as wages" tick, §6.10), not the whole gross pay. Rupees, 2 decimals. |
| `vacanciesQuoted` | The changing vacancies the figures cover. |
| `vacanciesNotQuoted` | The changing vacancies left out: past the first 200, Piece Rate ones, or whose current terms can't be quoted. |
| `notes[]` | How the figures were made (below). |

How: for each of the first 200 changing vacancies by vacancy code, the quote of the new terms on the date minus the
quote of its current terms on the same date, times the workers assigned to it today. A Salary quote is for a month,
so it is divided by the quote's days in the month. A vacancy with no worker today adds nothing (it still counts as
quoted). A Piece Rate vacancy is left out: its quote is one shift making one piece, so its change per day can't be
worked out. The sums are rounded to 2 decimals (HALF_UP) at the end. Both amounts are left out when no vacancy is
quoted.

Read them as a rough guide:

- **Per day only:** how many days each vacancy still runs is not worked out.
- The quote is one normal shift (Salary: one month) with no overtime, week-off work or festival work, and Night
  Allowance only on a night shift. So a change of Overtime Pay, Week-off Work Pay, Festival Pay, or an Other Extra
  Pay paid per such an event, shows nothing here (a note names them): a lock break of Overtime Pay alone always shows
  `0.00`.
- A change of a component that doesn't count as wages (with the seeds, for example Bonus, Earned Leave and Night
  Allowance) moves the bill but not `workerWagesChangePerDay`, even when the workers' pay goes up.

`notes`, as they come:

- When at least one vacancy is quoted: `Per day: each quoted vacancy's cost quote on 01-Apr-2027 with the new terms
  minus the quote with its current terms, times the workers assigned to it today (a Salary quote is for a month, so it
  is divided by the quote's days in the month). A vacancy with no worker today adds nothing. The company bill includes
  GST. The workers' wages count only the pay lines the Pay Structure counts as wages: a change to any other line
  doesn't move them.`
- When a changed component is paid per event (each named once, with what it is paid per): `Not in these figures:
  Overtime Pay (per overtime hour), paid per event rather than per day (see each vacancy's value changes).` The
  others read `(per week-off day)`, `(per festival day)` and `(per cancelled worker-day)`.
- Piece Rate vacancies: `1 Piece Rate vacancy is not in the figures: a Piece Rate quote is for one shift making one
  piece, so its change per day isn't worked out.` (several: `3 Piece Rate vacancies are not in the figures: …`)
- Past 200: `Only the first 200 changing vacancies by vacancy code are quoted; 35 more are not.` (`1 more is not.`)
- Current terms that can't be quoted: `1 vacancy could not be quoted on its current terms and is left out of the
  figures. VAC0000140: {the refusal}` (several: `3 vacancies could not be quoted on their current terms and are left
  out of the figures. The first: VAC0000140: {the refusal}`)
- No vacancy changes: `No vacancy would change, so there is no money to work out.` (the amounts are left out and both
  counts are 0)

**The impact block** (`impact`, previews only) is step 2d's (§6.9), counted over the vacancies that change:
`countedOn` (the date), `scope` `The running vacancies whose pay terms this change moves or whose lock it breaks`,
`vacancies`, `workers` (assigned today), `companies`, `companiesNotified` (always `true`), `topCompanies` and `notes`
(`Counts are the vacancies published and running on or after 01-Apr-2027 and the workers assigned to them today.`).
It has no money part of its own (the `money` block above is separate) and no `alreadyCredited`.

#### 6.12.5 What the preview and the save answer

**The preview** (`PayChangePreviewResponse`, both previews):

| Field | Meaning |
|---|---|
| `kind` | `MOVE` or `LOCK_BREAK`. |
| `scope` | `VACANCY` or `TYPE` (a lock break is always `VACANCY`). |
| `effectiveFrom` | The change's date. |
| `target` | A move only: `{payStructureVersionId, vacancyType, versionNo, versionEffectiveFrom}`, the version moved to. Left out for a lock break. |
| `impact` | Step 2d's counts (§6.12.4). |
| `money` | The money per day (§6.12.4). |
| `toChange`, `skipped` | How many vacancies would change, and how many are skipped. |
| `workersToNotify` | The different workers assigned today to the vacancies that would change. |
| `skippedByReason[]` | `{reason, count}` for each skip reason that occurs, in the order of §6.12.2's table. Empty when none is skipped. |
| `vacancies[]` | The rows (below): the changing vacancies first, then the skipped ones, each by vacancy code; at most 200. |
| `vacanciesCut` | `true` when more than 200 rows exist, so some are not listed (the counts still cover them all). |
| `notes[]` | `Saving runs every check again and saves only the vacancies that still pass.` and `Workers aren't messaged yet (no worker app or SMS template): saving records the workers to tell.` |

**A row** (`PayChangeVacancyRow`, in the preview and in the save's answer):

| Field | Meaning |
|---|---|
| `vacancyId`, `vacancyCode` | The vacancy. |
| `companyId`, `companyName` | Its company; `companyName` is `(company not found)` when it no longer exists. |
| `workers` | The workers assigned to it today. |
| `fromVersionNo`, `toVersionNo` | The version of its latest period, and the version it goes to (a lock break: the same). Left out when unknown (a vacancy with no pay terms). |
| `outcome` | `CHANGE` or `SKIP`. |
| `skipReason`, `skipText` | A `SKIP` only (§6.12.2). |
| `valueChanges[]` | The values that change (§6.12.2). Empty for most skips. |
| `blocks[]`, `warnings[]` | §6.12.4. Empty for most skips. |

Example: the move of §6.12.2, previewed on 27-Dec-2026. VAC0000123 is a night-shift Daily vacancy with 3 workers; its
company chose Overtime Pay 2.5× (version 1 allows 1× to 3×). Version 2 allows only 1× to 2× (default 2×) and fixes
Night Allowance at ₹50 a night shift (it was a fixed ₹0). The money is illustrative:

```jsonc
{
  "success": true,
  "data": {
    "kind": "MOVE",
    "scope": "VACANCY",
    "effectiveFrom": "2027-04-01",
    "target": {
      "payStructureVersionId": "6c2a1d4f-3b5e-4f9a-8d7c-2e3f4a5b6c7d",
      "vacancyType": "DAILY",
      "versionNo": 2,
      "versionEffectiveFrom": "2027-04-01"
    },
    "impact": {
      "countedOn": "2027-04-01",
      "scope": "The running vacancies whose pay terms this change moves or whose lock it breaks",
      "vacancies": 1,
      "workers": 3,
      "companies": 1,
      "companiesNotified": true,
      "topCompanies": [
        { "companyId": "1d2e3f4a-5b6c-4d7e-8f90-a1b2c3d4e5f6", "companyName": "Acme Packaging Pvt Ltd", "vacancies": 1, "workers": 3 }
      ],
      "notes": [
        "Counts are the vacancies published and running on or after 01-Apr-2027 and the workers assigned to them today."
      ]
    },
    "money": {
      "companyBillChangePerDay": 204.36,     // illustrative: the allowance with its effect on the statutory, fee and GST
      "workerWagesChangePerDay": 0.00,       // Night Allowance doesn't count as wages; overtime isn't in the quote
      "vacanciesQuoted": 1,
      "vacanciesNotQuoted": 0,
      "notes": [
        "Per day: each quoted vacancy's cost quote on 01-Apr-2027 with the new terms minus the quote with its current terms, times the workers assigned to it today (a Salary quote is for a month, so it is divided by the quote's days in the month). A vacancy with no worker today adds nothing. The company bill includes GST. The workers' wages count only the pay lines the Pay Structure counts as wages: a change to any other line doesn't move them.",
        "Not in these figures: Overtime Pay (per overtime hour), paid per event rather than per day (see each vacancy's value changes)."
      ]
    },
    "toChange": 1,
    "skipped": 0,
    "workersToNotify": 3,
    "skippedByReason": [],
    "vacancies": [
      {
        "vacancyId": "7d6c5b4a-3f2e-4d1c-9b8a-7e6f5d4c3b2a",
        "vacancyCode": "VAC0000123",
        "companyId": "1d2e3f4a-5b6c-4d7e-8f90-a1b2c3d4e5f6",
        "companyName": "Acme Packaging Pvt Ltd",
        "workers": 3,
        "fromVersionNo": 1,
        "toVersionNo": 2,
        "outcome": "CHANGE",                 // no skipReason or skipText
        "valueChanges": [
          {
            "componentId": "0f2c9687-409a-3720-809d-39f46be93a6f",
            "name": "Overtime Pay",
            "unitLabel": "(×)",
            "before": 2.5,
            "after": 2,
            "startsAfterBefore": 1,
            "startsAfterAfter": 1,
            "reason": "OUT_OF_LIMITS"        // 2.5× is outside version 2's 1× to 2×, so its default
          },
          {
            "componentId": "4145bf7d-9b7a-3596-a303-ff717b69c9fb",
            "name": "Night Allowance",
            "unitLabel": "(₹ per night shift)",
            "before": 0,
            "after": 50,
            "reason": "FIXED_VALUE_CHANGED"
          }
        ],
        "blocks": [],
        "warnings": [
          "This lowers Overtime Pay for the vacancy's current workers: 2.5 → 2 (×)."
        ]
      }
    ],
    "vacanciesCut": false,
    "notes": [
      "Saving runs every check again and saves only the vacancies that still pass.",
      "Workers aren't messaged yet (no worker app or SMS template): saving records the workers to tell."
    ]
  }
}
```

A lock break preview has the same shape without `target`. Overtime Pay of VAC0000131 (2 workers, a day shift) from
2× to 2.5×, starting after 2 h instead of 1 h, gives this row, with `money` at `0.00` and `0.00` (the quote has no
overtime):

```jsonc
{
  "vacancyCode": "VAC0000131",
  "fromVersionNo": 1,
  "toVersionNo": 1,                          // the same version
  "outcome": "CHANGE",
  "valueChanges": [
    {
      "componentId": "0f2c9687-409a-3720-809d-39f46be93a6f",
      "name": "Overtime Pay",
      "unitLabel": "(×)",
      "before": 2,
      "after": 2.5,
      "startsAfterBefore": 1,
      "startsAfterAfter": 2,
      "reason": "BROKEN"
    }
  ],
  "blocks": [],
  "warnings": [ "This lowers pay for the vacancy's current workers: Overtime Pay starts after 2 h instead of 1 h." ]
  // … vacancyId, companyId, companyName, workers as in any row
}
```

A `TYPE` preview lists every running vacancy of the type. If only that lock break has been saved, moving every Daily
vacancy to version 2 from the same date skips VAC0000131:

```jsonc
{
  "kind": "MOVE",
  "scope": "TYPE",
  "toChange": 2,
  "skipped": 1,
  "skippedByReason": [ { "reason": "CHANGE_ALREADY_SCHEDULED", "count": 1 } ],
  "vacancies": [
    // … the two CHANGE rows first (VAC0000123, VAC0000140), then:
    {
      "vacancyId": "2b3c4d5e-6f7a-4b8c-9d0e-1f2a3b4c5d6e",
      "vacancyCode": "VAC0000131",
      "companyId": "2e3f4a5b-6c7d-4e8f-9a0b-b2c3d4e5f6a7",
      "companyName": "Sunrise Logistics",
      "workers": 2,
      "fromVersionNo": 1,
      "toVersionNo": 2,
      "outcome": "SKIP",
      "skipReason": "CHANGE_ALREADY_SCHEDULED",
      "skipText": "A change from 01-Apr-2027 is already saved: pick a later date, or cancel that change first.",
      "valueChanges": [],
      "blocks": [],
      "warnings": []
    }
  ]
  // … effectiveFrom, target, impact, money, workersToNotify, vacanciesCut, notes
}
```

**The save** (`PayChangeResultView`, both saves): what was saved. It has no `impact` and no `money`.

| Field | Meaning |
|---|---|
| `changeId` | The saved change: `GET /vacancies/pay-terms/changes/{changeId}` (§6.12.6), and `changeId` on its periods. |
| `kind`, `scope`, `effectiveFrom` | As in the preview. |
| `changed`, `skipped`, `skippedByReason[]` | The vacancies that got a new period, and the ones skipped, as the save planned them again. |
| `vacancies[]`, `vacanciesCut` | The rows, as in the preview. |
| `companiesToNotify` | The different companies of the changed vacancies: their owners get the change notice. |
| `workersToNotify` | The different workers assigned today to the changed vacancies, recorded to tell. |
| `notes[]` | Two texts (below). |

The first note is `Company owners are emailed about the change and reminded 3 days before 01-Apr-2027.`, or, when the
date is 3 days away or less, `Company owners are emailed about the change. It starts within 3 days, so no reminder
follows.` (3 is the reminder setting, `atw.payroll.change-notices.reminder-days-before`, §6.15). When change notices
are switched off on the server (§6.15 item 8), it is `Company owners aren't emailed: change notices are switched off.`
The second note is `Workers aren't messaged yet: 3 workers are recorded to tell.` (`1 worker is`).

```jsonc
{
  "success": true,
  "data": {
    "changeId": "9a8b7c6d-5e4f-4a3b-8c2d-1e0f9a8b7c6d",
    "kind": "MOVE",
    "scope": "VACANCY",
    "effectiveFrom": "2027-04-01",
    "changed": 1,
    "skipped": 0,
    "skippedByReason": [],
    "vacancies": [ /* the preview's row */ ],
    "vacanciesCut": false,
    "companiesToNotify": 1,
    "workersToNotify": 3,
    "notes": [
      "Company owners are emailed about the change and reminded 3 days before 01-Apr-2027.",
      "Workers aren't messaged yet: 3 workers are recorded to tell."
    ]
  }
}
```

#### 6.12.6 A saved change, and cancelling it

**`GET /vacancies/pay-terms/changes/{changeId}`** returns one change (`PayChangeView`), saved or cancelled:

| Field | Meaning |
|---|---|
| `id`, `kind`, `scope`, `vacancyType`, `effectiveFrom` | The change. |
| `vacancyId` | The vacancy of a `VACANCY` move or a lock break; left out for a `TYPE` move. |
| `payStructureVersionId`, `versionNo` | A move only: the version moved to; left out for a lock break. |
| `reason` | The reason it was saved with. |
| `changedBy`, `createdAt` | Who saved it (`{id, name, userType}`) and when. |
| `vacanciesChanged`, `vacanciesSkipped`, `workersToNotify` | The save's counts. |
| `status` | `SAVED` or `CANCELLED`. |
| `cancelledAt`, `cancelledBy`, `cancelReason` | A `CANCELLED` change only: when, who (`{id, name, userType}`) and why. |
| `details` | `{changed[], skipped[]}` as saved. `changed[]`: `{vacancyId, vacancyCode, companyId, fromVersionId, fromVersionNo, toVersionId, toVersionNo, workers, valueChanges, warnings}` (`valueChanges` as in §6.12.2). `skipped[]`: `{vacancyId, vacancyCode, companyId, reason, text}` (a skip reason and its text, §6.12.2). Every vacancy is listed here, even past the 200 a preview lists. |

```jsonc
{
  "success": true,
  "data": {
    "id": "9a8b7c6d-5e4f-4a3b-8c2d-1e0f9a8b7c6d",
    "kind": "MOVE",
    "scope": "VACANCY",
    "vacancyType": "DAILY",
    "vacancyId": "7d6c5b4a-3f2e-4d1c-9b8a-7e6f5d4c3b2a",
    "payStructureVersionId": "6c2a1d4f-3b5e-4f9a-8d7c-2e3f4a5b6c7d",
    "versionNo": 2,
    "effectiveFrom": "2027-04-01",
    "reason": "Moving to the night allowance of Daily version 2",
    "changedBy": { "id": "1f2e3d4c-5b6a-4978-8695-a4b3c2d1e0f9", "name": "Super Admin", "userType": "ADMIN" },
    "createdAt": "2026-12-27T06:30:00Z",
    "vacanciesChanged": 1,
    "vacanciesSkipped": 0,
    "workersToNotify": 3,
    "status": "SAVED",                       // no cancel fields while SAVED
    "details": {
      "changed": [
        {
          "vacancyId": "7d6c5b4a-3f2e-4d1c-9b8a-7e6f5d4c3b2a",
          "vacancyCode": "VAC0000123",
          "companyId": "1d2e3f4a-5b6c-4d7e-8f90-a1b2c3d4e5f6",
          "fromVersionId": "5b1f0c3e-2a4d-4e8f-9c7b-1d2e3f4a5b6c",
          "fromVersionNo": 1,
          "toVersionId": "6c2a1d4f-3b5e-4f9a-8d7c-2e3f4a5b6c7d",
          "toVersionNo": 2,
          "workers": 3,
          "valueChanges": [ /* the preview's two values */ ],
          "warnings": [ "This lowers Overtime Pay for the vacancy's current workers: 2.5 → 2 (×)." ]
        }
      ],
      "skipped": []
    }
  }
}
```

Errors: 400 `VALIDATION_ERROR` `Invalid value for parameter 'changeId'` (not a UUID); 401 `UNAUTHENTICATED`; 403
`ACCESS_DENIED`; 404 `RESOURCE_NOT_FOUND` `No pay terms change {changeId}.`

**`POST /vacancies/pay-terms/changes/{changeId}/cancel`** with `{"reason": "Saved with the wrong date"}`
(`CancelPayChangeRequest`: `reason` required, at most 500 characters, saved tidied) cancels a saved change before its
date (AW-4). Its periods are deleted (they never paid anything: the date is still ahead), so each vacancy's earlier
period runs on again; the change stays, `CANCELLED`, with who, when and why; the companies told about it get a
withdrawal notice (§6.15). The answer is the change as the GET shows it, now with the cancel fields:

```jsonc
{
  "success": true,
  "data": {
    "id": "9a8b7c6d-5e4f-4a3b-8c2d-1e0f9a8b7c6d",
    "status": "CANCELLED",
    "cancelledAt": "2026-12-28T04:45:00Z",
    "cancelledBy": { "id": "1f2e3d4c-5b6a-4978-8695-a4b3c2d1e0f9", "name": "Super Admin", "userType": "ADMIN" },
    "cancelReason": "Saved with the wrong date",
    "reason": "Moving to the night allowance of Daily version 2"   // the save's reason stays
    // … every other field as in the GET above
  }
}
```

**Errors of the cancel**, in the order they are checked:

| HTTP | `code` | When, with the exact `message` |
|---|---|---|
| 400 | `VALIDATION_ERROR` | `reason` over 500 characters: `Request validation failed` (`size must be between 0 and 500`). Not a UUID: `Invalid value for parameter 'changeId'`. |
| 400 | `MALFORMED_REQUEST` | No body, or invalid JSON: `Request body is missing or malformed` |
| 401 / 403 | `UNAUTHENTICATED` / `ACCESS_DENIED` | No sign-in / not a Super Admin. |
| 422 | `BUSINESS_RULE_VIOLATION` | `reason` missing or blank: `Enter a reason: it is saved with the change.` (checked before the change is looked up) |
| 404 | `RESOURCE_NOT_FOUND` | `No pay terms change {changeId}.` |
| 422 | `BUSINESS_RULE_VIOLATION` | `This change is already cancelled.` · `This change started on 01-Apr-2027, so it can't be cancelled: make a new change instead.` (its date is today or past) · `A later change is saved for VAC0000123: cancel it first.` (one of its vacancies has a period that starts later; up to 10 vacancy codes, sorted, then ` and N more`) |

---

### 6.13 Corrections (read-only) — `/api/v1/admin/payroll/corrections`

**New in step 2a-2** (plan `docs/payroll-redesign-plan.md` §18 AS-65). `AdminPayrollCorrectionController` (Swagger
tag "Payroll - Corrections") lists the posted corrections: what an approved attendance correction, or since step
2a-3 a late government notice's arrears (§6.14), changed in pay, per payroll month. It only reads. A correction is asked for, previewed, approved and rejected in attendance
(`docs/attendance-api.md`); payroll posts it as `CORRECTION` credits (§5), and each credit's detail shows the whole
chain (§6.1).

#### `GET /`
**Permission:** `payroll.view_credits` (the credits' own code; no new code)

Request — all optional except pagination:

| Param | Type | Notes |
|---|---|---|
| `companyId` | UUID | only this company's corrections; leave it out for every company. An unknown id gives an empty page, not a 404 |
| `month` | `yyyy-MM` | only the correction credits paid in this payroll month; leave it out for every month |
| `source` | `ATTENDANCE` or `LATE_NOTICE` | **New in step 2a-3.** Only attendance corrections, or only a late notice's arrears; leave it out for both. The page's `totalElements` follows the filter |
| `page`, `size` | standard Pageable | default size 100, max 500. A `sort` parameter is ignored: the order is fixed (below) |

Response: `ApiResponse<PageResponse<PayrollCorrectionRowResponse>>`, one row per posted correction **and payroll
month**. A correction's credits can be paid in different months: each goes into the month of the credit it
corrects while that month isn't released, else the first later month that isn't (§6.4), and an unpaid trial's held
correction moves with the trial's release (§4). The correction then has a row in each month. **Fixed order:**
newest `postedAt` first, then `payrollCorrectionId`, then `payrollMonth`.

| Field | Type | Notes |
|---|---|---|
| `payrollCorrectionId` | UUID | the correction (its header): the `payrollCorrectionId` of its credits (§6.1) |
| `source` | string | **New in step 2a-3.** `ATTENDANCE` (an approved attendance correction) or `LATE_NOTICE` (a late government notice's arrears, posted by payroll itself: one per notice, assignment and day) |
| `statutoryCategoryVersionId` | UUID, omitted when empty | **New in step 2a-3.** `LATE_NOTICE` only: the notice, as on the late-notices list (§6.14) |
| `payrollMonth` | `yyyy-MM` | the month this row's correction credits are paid in |
| `companyId`, `vacancyApplicationId`, `workerId` | UUID | the corrected assignment, its company and worker |
| `workDate` | date | the corrected day |
| `reason` | string | why the day was corrected, as the maker wrote it (`LATE_NOTICE`: "Late government notice ({category} from {dd-MMM-yyyy}): {the notice's reason}") |
| `changeSummary` | string, omitted when empty | what changed, times in India time, e.g. "Check-out 17:00 → 18:00; overtime 0 → 60 min" (`LATE_NOTICE`: the rate changes, e.g. "Arrears: Employee ESIC 0.75% → 1.00% from 01-Apr-2026") |
| `requestedByAdminId` | UUID | the admin who asked for it (the maker) |
| `requestedBy` | `{id, name, userType}` | the maker, for display; `name` is "Unknown admin" when the admin is no longer found |
| `approvedByAdminId` | UUID | the admin who approved it (the checker; the maker too for a self-approval) |
| `approvedBy` | `{id, name, userType}` | the checker, for display ("Unknown admin" when no longer found) |
| `selfApproved` | boolean | `true` when the maker approved it when submitting: allowed only when no other active admin holds `attendance.approve`, the gross change is at most ₹5,000.00 either way (and so is the day's self-approved change in all, with its earlier self-approved corrections) and nothing new becomes payable (`docs/attendance-api.md`) |
| `postedAt` | timestamp | when payroll posted the correction |
| `status` | string, omitted if mixed | the status this row's credits share (a correction's credits of one month are released, held or forfeited together): `PENDING` or `RELEASED` are payable and on the pay slip; `HELD` is an unpaid trial's, not payable until the trial's release; `FORFEITED` means the trial failed and it is never paid. So a `HELD` or `FORFEITED` row's amounts are not on that month's pay slip or salary sheet |
| `creditCount` | int | how many of the correction's credits are paid in this month, in any status |
| `grossChange`, `netChange` | decimal, 6dp | the signed change in gross and in net over those credits, in any status (`HELD` and `FORFEITED` included) |
| `toRecover` | decimal, 6dp | pay already released that is owed back: the net of those credits that are `RELEASED` and below zero, as a positive amount; `0.000000` when none. It is already inside the released totals, so since wallet v1 it lowers what the worker can withdraw (§4) |

The four admin fields are left out when that admin's row was deleted (admins are only soft-deleted, so
normally they are there), and always on a `LATE_NOTICE` row, which has no maker or checker (its `selfApproved` is
`false`).

- A correction with no correction credits isn't listed: one that changed no money (for example one whose day's
  credits were all forfeited, since a forfeited credit is never corrected, or whose new facts pay the same), or one
  that only made new pay payable (for example overtime the day had none of: normal crediting pays it after the
  approval as its own `OVERTIME` credit, on the credits list, AS-33).
- To see a row's credits, list the credits (§6.1) with its `vacancyApplicationId`, `creditTypes=CORRECTION` and
  `creditDateFrom` = `creditDateTo` = its `workDate` (that lists the day's correction credits of every correction),
  and open one for the full chain.
- One grouped query (and its count) per page, plus one batch of admin names. `V84` adds the partial index
  `idx_payroll_credit_correction_company_month` for one company's corrections of a month (and, for the nightly
  month-net step, `idx_payroll_credit_updated_at`).
- **No company scoping**, like the credits list: any admin with `payroll.view_credits` sees every company's
  corrections (§2).

Example row — the correction of §6.1's example: the 5 Oct 2026 day marked absent on 10 Dec 2026, its two credits
(the day and its overtime hour) paid in December 2026 because October was already released (fictional ids):

```json
{
  "payrollCorrectionId": "8f1e2d3c-4b5a-4c6d-9e7f-0a1b2c3d4e5f",
  "source": "ATTENDANCE",
  "payrollMonth": "2026-12",
  "companyId": "3c4d5e6f-7a8b-4c9d-8e0f-1a2b3c4d5e6f",
  "vacancyApplicationId": "a1111111-1111-4111-8111-111111111111",
  "workerId": "2f3e4d5c-6b7a-4c8d-9e0f-1a2b3c4d5e6f",
  "workDate": "2026-10-05",
  "reason": "Manual entry made for the wrong day; the worker didn't work on 5 Oct",
  "changeSummary": "Marked absent (was 09:00–18:00)",
  "requestedByAdminId": "5e6f7a8b-9c0d-4e1f-8a2b-3c4d5e6f7a8b",
  "requestedBy": {"id": "5e6f7a8b-9c0d-4e1f-8a2b-3c4d5e6f7a8b", "name": "Asha Verma", "userType": "ADMIN"},
  "approvedByAdminId": "6f7a8b9c-0d1e-4f2a-9b3c-4d5e6f7a8b9c",
  "approvedBy": {"id": "6f7a8b9c-0d1e-4f2a-9b3c-4d5e6f7a8b9c", "name": "Ravi Menon", "userType": "ADMIN"},
  "selfApproved": false,
  "postedAt": "2026-12-10T06:15:00Z",
  "status": "RELEASED",
  "creditCount": 2,
  "grossChange": -1125.000000,
  "netChange": -1061.250000,
  "toRecover": 1061.250000
}
```

A `LATE_NOTICE` row (since step 2a-3): §6.1's arrears credit, with the day's other arrears credits if it had any:

```json
{
  "payrollCorrectionId": "4a5b6c7d-8e9f-4a0b-9c1d-2e3f4a5b6c7d",
  "source": "LATE_NOTICE",
  "statutoryCategoryVersionId": "5b6c7d8e-9f0a-4b1c-8d2e-3f4a5b6c7d8e",
  "payrollMonth": "2026-05",
  "companyId": "3c4d5e6f-7a8b-4c9d-8e0f-1a2b3c4d5e6f",
  "vacancyApplicationId": "a1111111-1111-4111-8111-111111111111",
  "workerId": "2f3e4d5c-6b7a-4c8d-9e0f-1a2b3c4d5e6f",
  "workDate": "2026-04-10",
  "reason": "Late government notice (ESIC from 01-Apr-2026): ESIC notification 4/2026: employee rate revised",
  "changeSummary": "Arrears: Employee ESIC 0.75% → 1.00% from 01-Apr-2026",
  "selfApproved": false,
  "postedAt": "2026-05-20T09:41:07Z",
  "status": "RELEASED",
  "creditCount": 1,
  "grossChange": 0.000000,
  "netChange": -1.250000,
  "toRecover": 1.250000
}
```

Errors: `VALIDATION_ERROR` (a `companyId` that isn't a UUID, a `month` that isn't `yyyy-MM`, or a `source` that
isn't `ATTENDANCE` or `LATE_NOTICE`).

---

### 6.14 Late notices (read-only) — `/api/v1/admin/payroll/late-notices`

**New in step 2a-3** (plan `docs/payroll-redesign-plan.md` §18 AT-1 to AT-31, AS-22, Example 9; `V85`, on Azure dev
since 26 Dec 2026). `AdminPayrollLateNoticeController` (Swagger tag "Payroll - Late notices") lists every
late government notice and what payroll did about the credits already made for its dates. It only reads: payroll
posts the arrears itself, and no endpoint starts, repeats or stops a pass. The screen has no mockup yet
(`docs/payroll-ui-guide.md` S5c).

**How arrears work** (the flow behind this list):

1. A Super Admin saves a statutory change with `lateNotice: true` for a date that has already started (§6.9), for
   example Employee ESIC 0.75% → 1.00% from 1 April, saved on 20 May. The save's warning says what payroll will do
   (§6.9, "The late-notice warning").
2. **Right after the save commits**, payroll runs an arrears pass for the notice in the background (the save's
   response doesn't wait for it). **Every night**, the nightly job's last step ("Arrears", after "Month net") runs a
   pass for every late notice payroll hasn't finished with, oldest saved first; a notice saved before `V85` is
   picked up by the first night.
3. A pass compares the notice with the live version it replaced (AT-21):
   - a new category's first version: nothing changes (the category starts OFF in every Pay Structure) → `DONE`,
     "New category: no credit already made changes." (AT-13);
   - more than rates change (a ceiling, who is eligible, the wage limit, the eligibility period, the 50% rule, Paid
     by, a row added, removed or switched on/off, an age rule, rounding, the category switched on/off) →
     `NOT_AUTOMATIC`, "Not only a rate change: {reasons}", and nothing is posted: staff settle what the credits owe
     by hand (CA list item 16, AS-22);
   - only names or report fields change → `DONE`, "Only names or report fields changed: no credit already made
     changes." (AT-8);
   - rates change → every day in the notice's range (from `effectiveFrom` to `effectiveTo`, or open-ended) that has
     a credit priced under another rate of the category is posted, day by day, each in its own short transaction
     (AT-15, AT-18).
4. **Per day**, each credit already made (not a correction, not `FORFEITED`) gets one arrears correction: a
   `CORRECTION` credit pointing at it, with an `ARREARS` statutory line per changed row = the base the day saved for
   that row (the credit plus its attendance corrections) × (new rate − old rate) ÷ 100 (AT-1, AT-3; the example in
   §6.1). The rates are those the credit was last priced under, so a second notice adds only its own change
   (0.75% → 1.00% → 1.10% posts 0.25%, then 0.10%). It is paid in the first month that isn't released; a `HELD`
   credit's arrears are `HELD` and move with the trial; Daily, Hourly and Piece Rate arrears are `RELEASED` at once,
   Salary arrears `PENDING` (or `RELEASED` after the exit) (AT-4). An increase on a capped row is cut to the paid
   month's headroom (`CORRECTION_LIMITED`, §6.3). A credit with any row whose saved amount isn't exactly base × rate
   (capped at a ceiling, moved at an age or cut by an earlier correction), or whose saved calculation can't be read,
   gets no arrears on any row and is flagged `ARREARS_NOT_AUTOMATIC` for staff, once per notice (AT-2, AT-24). The
   day's arrears share one correction header (`source` `LATE_NOTICE`, on the corrections list, §6.13); a day already posted for the notice
   is never posted again, so a re-run, or two passes at once, post nothing new. Arrears never take or refund a
   deduction (AT-12). After the day, the worker-month net check runs (`MONTH_NET_NEGATIVE`, §6.3).
5. **Status** (AT-10, AT-16): `PENDING` while payroll is working through the notice. A pass that has looked at
   every day, with none failed, marks it `DONE`, but only when it started at least 10 minutes after the save (the
   settle time, `ATW_LATE_NOTICE_SETTLE_TIME`): so the pass right after the save posts the arrears and leaves a rate
   notice `PENDING`, its `lastSummary` ending "The next nightly run checks once more for days credited while the
   notice was being saved.", and the nightly pass looks once more (posting what a check-out credited at the moment
   of the save) and marks it `DONE`. A pass with a failed day leaves it `PENDING`, and the next night runs it again.
   `DONE` and `NOT_AUTOMATIC` notices are never run again.

#### `GET /`
**Permission:** `payroll.view_credits` (the credits' own code; no new code)

Request: no parameters. Not paginated (late notices are rare, a few a year).

Response: `ApiResponse<LateNoticeArrearsResponse[]>`, every live late notice (a cancelled one isn't listed),
**newest saved first**, then by `statutoryCategoryVersionId`; an empty list when there is none. Empty fields are
left out of the JSON.

| Field | Type | Notes |
|---|---|---|
| `statutoryCategoryVersionId` | UUID | the notice: its statutory version, as on the Statutory Components history (§6.9). The same id is on its `LATE_NOTICE` corrections (§6.13), their credits' `correction` (§6.1) and its `ARREARS_NOT_AUTOMATIC` anomalies (§6.3) |
| `categoryId`, `categoryCode`, `categoryName` | UUID, string, string | the statutory category |
| `effectiveFrom` | date | the first day the notice is in force |
| `effectiveTo` | date, omitted while open | the last day it is in force: the day before the category's next live version |
| `reason` | string | why the law changed, as the Super Admin wrote it |
| `savedAt` | timestamp | when the notice was saved |
| `savedBy` | `{id, name, userType}` | who saved it, for display |
| `status` | string | `NOT_STARTED` (payroll hasn't picked it up yet: it does right after the save, and every night), `PENDING` (started, not finished: days still to look at, the settle time not over, or a pass with a failed day, retried every night), `DONE` (every credit already made for its dates got its arrears, needed none, or was flagged for staff) or `NOT_AUTOMATIC` (it isn't only a rate change: payroll works out no arrears for it) |
| `notAutomaticReason` | string, omitted when empty | `NOT_AUTOMATIC` only: "Not only a rate change: " and the reasons joined by "; ", e.g. "Not only a rate change: the wage ceiling of Employee PF changed" (cut to 1,000 characters) |
| `rateChanges[]` | `{componentId, name, paidBy, oldRatePercent, newRatePercent}` | each row whose rate the notice changes, in display order, with the rate of the version it replaced and its own (name and `paidBy` as the notice has them). Listed for a `NOT_AUTOMATIC` notice too; empty for a category's first version or when no rate changes |
| `daysPosted` | long | the days arrears were posted on: one correction per assignment and day |
| `creditsPosted` | long | the arrears credits posted, one per credit already made; `FORFEITED` ones not counted |
| `workerStatutoryTotal`, `companyStatutoryTotal` | decimal, 6dp | the signed change in worker and in company statutory over those credits (`FORFEITED` left out): what workers' pay went down by (up by, for a rate decrease); `0.000000` when nothing was posted |
| `lastRunAt` | timestamp, omitted before the first pass | when payroll last worked on it |
| `completedAt` | timestamp, omitted while not finished | when it became `DONE` or `NOT_AUTOMATIC` |
| `lastSummary` | string, omitted before the first pass | what the **last** pass did, e.g. "42 day(s) posted (42 credit(s)), 0 line(s) not automatic, 0 failed." (cut to 1,000 characters). The nightly pass that finishes a notice usually finds nothing left, so a `DONE` notice often says "0 day(s) posted …": show `daysPosted` and `creditsPosted` as the totals |

Example (fictional ids): the ESIC notice of plan Example 9, finished by the nightly pass, and an EPF notice that
changes the wage ceiling:

```json
{
  "success": true,
  "data": [
    {
      "statutoryCategoryVersionId": "9d0e1f2a-3b4c-4d5e-8f6a-7b8c9d0e1f2a",
      "categoryId": "0e1f2a3b-4c5d-4e6f-9a7b-8c9d0e1f2a3b",
      "categoryCode": "EPF",
      "categoryName": "EPF",
      "effectiveFrom": "2026-05-01",
      "reason": "EPFO circular: wage ceiling raised",
      "savedAt": "2026-06-02T05:10:00Z",
      "savedBy": {"id": "1f2a3b4c-5d6e-4f7a-8b9c-0d1e2f3a4b5c", "name": "Neha Kapoor", "userType": "ADMIN"},
      "status": "NOT_AUTOMATIC",
      "notAutomaticReason": "Not only a rate change: the wage ceiling of Employee PF changed",
      "rateChanges": [],
      "daysPosted": 0,
      "creditsPosted": 0,
      "workerStatutoryTotal": 0.000000,
      "companyStatutoryTotal": 0.000000,
      "lastRunAt": "2026-06-02T05:10:03Z",
      "completedAt": "2026-06-02T05:10:03Z",
      "lastSummary": "Not only a rate change: the wage ceiling of Employee PF changed"
    },
    {
      "statutoryCategoryVersionId": "5b6c7d8e-9f0a-4b1c-8d2e-3f4a5b6c7d8e",
      "categoryId": "2a3b4c5d-6e7f-4a8b-9c0d-1e2f3a4b5c6d",
      "categoryCode": "ESIC",
      "categoryName": "ESIC",
      "effectiveFrom": "2026-04-01",
      "reason": "ESIC notification 4/2026: employee rate revised",
      "savedAt": "2026-05-20T09:41:00Z",
      "savedBy": {"id": "1f2a3b4c-5d6e-4f7a-8b9c-0d1e2f3a4b5c", "name": "Neha Kapoor", "userType": "ADMIN"},
      "status": "DONE",
      "rateChanges": [
        {"componentId": "d0000001-0000-4000-8000-000000000006", "name": "Employee ESIC", "paidBy": "WORKER", "oldRatePercent": 0.7500, "newRatePercent": 1.0000}
      ],
      "daysPosted": 42,
      "creditsPosted": 42,
      "workerStatutoryTotal": 105.000000,
      "companyStatutoryTotal": 0.000000,
      "lastRunAt": "2026-05-20T19:30:05Z",
      "completedAt": "2026-05-20T19:30:05Z",
      "lastSummary": "0 day(s) posted (0 credit(s)), 0 line(s) not automatic, 0 failed."
    }
  ]
}
```

Before the nightly pass, the ESIC notice was `PENDING` with no `completedAt` and the `lastSummary` "42 day(s) posted
(42 credit(s)), 0 line(s) not automatic, 0 failed. The next nightly run checks once more for days credited while
the notice was being saved."

- To see a notice's arrears, list the corrections with `source=LATE_NOTICE` (§6.13; each row's
  `statutoryCategoryVersionId` names its notice) and open a credit for its lines (§6.1). The credits payroll
  couldn't work out are on the anomaly list as `ARREARS_NOT_AUTOMATIC` with the same `statutoryCategoryVersionId`
  (§6.3).
- A fixed number of queries whatever the count: the statutory reads (the notices, the versions they replaced, where
  their ranges end), one for payroll's progress rows (`payroll_late_notice_arrears`) and one grouped sum of what was
  posted.
- **No company scoping**: a notice applies to every company, and its totals sum every company's arrears.

Errors: none of its own; `401`/`403` as for every admin endpoint (§1).

---

### 6.15 Change notices (read-only) — `/api/v1/admin/payroll/change-notices`

**New in step 2d** (plan `docs/payroll-redesign-plan.md` §18 AV-1, AV-2, AV-6, AV-7, AV-13 to AV-15, AV-19; `V88`;
built and tested 26 Dec 2026 (V87, V88), on Azure dev since 27 Dec 2026, revision 0000087). `AdminPayrollChangeNoticeController` (Swagger tag
"Payroll - Change notices") lists the emails that tell company owners about a statutory, Payroll Settings or minimum
wage change that affects their running vacancies, and who was told. Since step 2e (built and tested 27 Dec 2026, on
Azure dev since 27 Dec 2026, revision 0000089) it also lists those about a Super Admin's pay terms change of running
vacancies (§6.12.1; see "A pay terms change of running vacancies" below). It only reads: payroll sends the notices
itself, and no endpoint sends, repeats or stops one. The screen has no mockup yet.

**How change notices work** (the flow behind this list):

1. **What sends one**, right after the change's own transaction commits (the save's response doesn't wait for it,
   and doesn't change):
   - every statutory save from a date, future or late notice (`POST /{id}/versions`, §6.9), and every cancel of a
     future version (`DELETE /{id}/versions/{versionId}`);
   - scheduling or cancelling a Payroll Settings change (§6.6), except the eight settings that reach no running
     vacancy (`companiesNotified: false` in their preview);
   - saving a minimum wage rate, future or late notice, and switching off one that hasn't started (masterdata,
     `FRONTEND_HANDOVER.md` §10.3);
   - since step 2e, saving a move or a lock break of running vacancies' pay terms (§6.12.2, §6.12.3), and cancelling
     one before its date (§6.12.6).

   Creating a statutory category (it starts OFF in every Pay Structure), a designation switch (§6.11) and a minimum
   wage rate replaced by a late notice (the late notice's own notice tells the companies) send none.
2. **Three kinds** (`noticeKind`):
   - `CHANGE`: when the change is saved, to the companies it affects, worked out as the preview's `impact` (§6.9):
     their running vacancies on the change's date. A late government notice is told the same way, after the fact,
     with `lateNotice: true` and its own wording.
   - `REMINDER`: a few days before the change starts, to the companies it affects that day (worked out again), sent
     by the daily reminder job (item 6). Never for a late government notice, for a change saved inside the reminder
     window (it was just told), or after a withdrawal.
   - `WITHDRAWN`: when a change is cancelled before its date, to every company told about it (its `CHANGE` notice's
     companies, then its `REMINDER`'s not among them), at the email it was told at; nothing is worked out again.
3. **Who is told.** One email per company: to the ACTIVE `OWNER` login of an ACTIVE company (the earliest created,
   if there are several); `STAFF` logins never. A company that isn't ACTIVE or has no such login is skipped and
   counted in `lastSummary` ("… affected company has no active owner to email"). A `WITHDRAWN` email greets the owner
   by name only when the company's owner still has the email it was told at; otherwise it says "Hello,".
4. **One email per company, and retries.** Each company is handled in its own short transaction: its recipient row
   and its queued email are written together, so a re-run (a retry, or two runs at once) skips the companies already
   told and emails nobody twice. A run where a company fails still tells the others, leaves the notice `PENDING` with
   its `lastSummary` (e.g. "Queued 2 emails; 1 failed and will be tried again."), and is run again: a `CHANGE` or
   `WITHDRAWN` notice by the event outbox (up to 8 tries, about 16 hours, then `event_publication_dead_letter`), a
   `REMINDER` by the next day's job while the change is still ahead. A `REMINDER` still `PENDING` when no run can
   finish it any more is closed, `DONE` with the companies it had told: by its change's withdrawal ("Closed: the
   change was withdrawn before the reminder finished.") or by the first job run on or after the change's date
   ("Closed: the change started before the reminder finished."). When every company was handled, the notice is
   `DONE` and never changes again. The emails themselves go through the email outbox like every other email, and a
   failed notice never undoes the change.
5. **Cancelled while going out.** A `CHANGE` notice whose change is cancelled before its run is `DONE` with 0
   companies and "The change was cancelled before its notice went out."; when an earlier, failed run had told some
   companies, "The change was cancelled while its notice was going out; 2 companies had been told.". A run under way
   when the change is cancelled stops telling companies and ends `DONE`, its summary ending "the change was withdrawn
   meanwhile, so no other company was told."; companies that failed in that run are counted as "1 failed", without
   "will be tried again", since nothing is tried again (e.g. "Queued 1 email; 1 failed; the change was withdrawn
   meanwhile, so no other company was told."). Either way the `WITHDRAWN` notice tells the companies already told.
   A change that reaches no running vacancy still gets a `DONE` notice with 0 companies: "No running vacancy is
   affected: no company to tell." (a `WITHDRAWN` notice with nobody to tell: "No company had been told.").
6. **The reminder job**: every day at 09:00 India time (job `payroll.change-notice-reminders` in `scheduled_job`, one
   app copy at a time). It runs only while both `JOBS_ENABLED` and the change-notice switch (item 8) are on:
   `JOBS_ENABLED=false` stops its timer, as for the other jobs. Each run first closes the reminders a failed run left
   `PENDING` whose change has started (item 4). Then each change that starts within the next 3 days and whose
   `CHANGE` notice is `DONE` gets one `REMINDER`; a missed day is caught up while the change is still ahead. The
   run's summary (its `finished` log line and `scheduled_job.last_summary`) reads e.g. "1 change(s) due a reminder:
   1 reminded (3 email(s) queued), 0 skipped, 0 failed; 0 unfinished reminder(s) closed because their change has
   started". The keys are configuration (environment variables), not Payroll Settings:

   | Config key (environment variable) | Default | Notes |
   |---|---|---|
   | `atw.payroll.change-notices.reminder-days-before` (`ATW_CHANGE_NOTICE_REMINDER_DAYS`) | `3` | how many days before a change starts its reminder goes. At least 1, or the app refuses to start. A change saved inside this window gets no reminder |
   | `atw.jobs.change-notice-reminders-cron` (`JOB_CHANGE_NOTICE_REMINDERS_CRON`) | `0 0 9 * * *` | when the job runs, India time (Spring cron: second, minute, hour, day, month, weekday) |
   | `atw.payroll.change-notices.enabled` (`ATW_CHANGE_NOTICES_ENABLED`) | `true` | the change-notice switch (item 8); `false` also stops this job |

7. **The email** (template `PAYROLL_CHANGE_NOTICE`, `V88`). Dates read like `1 Apr 2027`, money like `₹1,234.50`.
   - Subject: `Anytime Work: {title} from {date}`, with ` (late government notice)` after it for a late notice
     (never on a reminder), and `Reminder: ` or `Withdrawn: ` before it for those kinds.
   - `Hi {owner name},` (or `Hello,`), then the opening line: `CHANGE` "From {date}, this change applies to your
     vacancies on Anytime Work:"; a late `CHANGE` "A government notice that arrived late applies from {date}, a
     date that has already started. It applies to your vacancies on Anytime Work:"; `REMINDER` "A reminder: from
     {date}, this change applies to your vacancies on Anytime Work:"; `WITHDRAWN` "The change below, due from
     {date}, has been withdrawn. If a corrected change replaces it, you get a separate notice.".
   - The change in plain lines: a statutory change's lines as the preview's `changes` say them (or "No rate or rule
     changes: the same rules are saved again from this date."), a setting's "{label}: {before} → {after}" (e.g.
     "Normal working-day hours: 8 hours → 9 hours"), a minimum wage's "Minimum wage: ₹350.00 → ₹375.00 a day"
     ("none" before when no rate was in force).
   - "Reason: …", the reason a statutory or minimum wage change was saved with (usually the government
     notification), when there is one; not on a withdrawal. A Payroll Settings change's reason is internal (kept for
     the audit trail) and is never in the email, and neither is the reason of a pay terms change of running vacancies
     (step 2e).
   - The company's affected vacancy codes, up to 20, then "and N more" (none on a withdrawal).
   - The closing: "Pay and costs follow the date: days before {date} keep the old values, and closed months never
     change." (`CHANGE`, `REMINDER`), "Pay already worked out for days from {date} is settled by Anytime Work."
     (a late `CHANGE`) or "No action is needed." (`WITHDRAWN`), each followed by "This is an automatic message from
     Anytime Work."
8. **The switch**: `atw.payroll.change-notices.enabled` (environment variable `ATW_CHANGE_NOTICES_ENABLED`), default
   `true`, so Azure needs no new setting. With `false`, no change notice is recorded or emailed (no `CHANGE`,
   `REMINDER` or `WITHDRAWN`) and no reminder runs; a change saved while it is off is never told later, and switching
   it back on sends nothing for it. The test profile sets it `false`; only the change-notice tests switch it on.

**A festival** (`sourceKind` `FESTIVAL`, `sourceId` the festival's history row id, `history[].id` in §6.16; since step
2f, plan §18 AY-11, AY-14) goes through the same flow, with these differences:

- **Who:** only the festival's own company, always (even when no vacancy of it runs on the date yet). One notice
  (`CHANGE`) per add, change and delete; **no reminder** and no `WITHDRAWN` (a delete is its own `CHANGE` notice).
- **Title:** `Festival added: {name}`, `Festival changed: {name}` or `Festival deleted: {name}`. The subject reads
  `Anytime Work: {title} on {d MMM yyyy}`, e.g. `Anytime Work: Festival added: Diwali on 8 Nov 2027`.
- **The lines** (frozen in the history row when saved): an add `Diwali on 8 Nov 2027: work that day is paid the day
  plus Festival Pay at 2×.`, `Covers: all your vacancies.` (or `the vacancies at 2 of your addresses`, or `vacancies
  VAC0000012, VAC0000014`) and `A Salary worker is paid the day whether or not they come; other workers are paid only
  if they work.`; a change one line per field that changed (`Date: 8 Nov 2027 → 9 Nov 2027`, `Name: … → …`,
  `Festival Pay: 2× → 2.5×`, `Covers: … → …`); a delete `Diwali on 8 Nov 2027 (2×) is no longer a festival: that day
  is an ordinary working day.`
- **Opening and closing:** "Anytime Work has updated your company's festival calendar:" and "A festival can be changed
  or deleted until the day before its date. Pay for that day follows the calendar as it stands then. This is an
  automatic message from Anytime Work."
- `vacancyCount` is the company's running vacancies the festival covers on its date; never a late notice.

**A pay terms change of running vacancies** (`sourceKind` `VACANCY_PAY_CHANGE`, `sourceId` the change's id; since
step 2e, on Azure dev since 27 Dec 2026, revision 0000089; plan §18 AW-3) goes through the same flow: one notice per
change, one email per company.

- **Who:** the companies of the vacancies the change gave a new period (its `details.changed`, §6.12.6) that run on
  its date; the reminder works this out again. A cancel sends the `WITHDRAWN` notice to every company told.
- **Title** (the list's `title`, and the email subject's `{title}`): a move `Pay terms change: {Type} Pay Structure
  version {n}` (e.g. `Pay terms change: Daily Pay Structure version 2`); a lock break `Pay terms change: {vacancy
  code}` (e.g. `Pay terms change: VAC0000131`). The subject then reads e.g. `Anytime Work: Pay terms change: Daily Pay
  Structure version 2 from 1 Apr 2027`.
- **The lines:** a move `Your vacancies move to the Daily Pay Structure version 2.` and `Company values stay where
  version 2 still allows them; otherwise its defaults apply.`; a lock break one line per value it changes, `{name}:
  {before} → {after} {unit}` (e.g. `Overtime Pay: 2 → 2.5 (×)`), plus `{name} starts after: {h1} h → {h2} h` when
  Overtime Pay's hours change (only that line when only the hours change), or `The company values of this vacancy
  change.` when no line can be made.
- **Never** a late notice (`lateNotice: false`; the date is always tomorrow or later), and never a "Reason: …" line:
  the reason is internal, kept with the change.
- Workers are not told by these notices (§6.12.1 rule 6).

**On Azure dev the emails are real** (ZeptoMail) since 27 Dec 2026: saving or cancelling a change there emails
the owners of the test companies with running vacancies (unless the switch, item 8, is off).

#### `GET /`
**Permission:** `payroll.setup_view` (the payroll setup's view code; no new code). The list shows no email address.

Request — all optional:

| Param | Type | Notes |
|---|---|---|
| `sourceKind` | `STATUTORY_VERSION`, `PAYROLL_SETTING`, `MINIMUM_WAGE_RATE`, (since step 2e) `VACANCY_PAY_CHANGE` or (since step 2f) `FESTIVAL` | only notices about this kind of change; leave it out for every kind |
| `noticeKind` | `CHANGE`, `REMINDER` or `WITHDRAWN` | only notices of this kind; leave it out for every kind |
| `page`, `size` | standard Pageable | default size 100, max 500 |
| `sort` | `createdAt`, `effectiveFrom`, `completedAt` or `title`, with `,asc` or `,desc` | default `createdAt,desc` (newest first) |

Response: `ApiResponse<PageResponse<ChangeNoticeResponse>>`, one row per notice. Empty fields are left out of the
JSON.

| Field | Type | Notes |
|---|---|---|
| `id` | UUID | the notice |
| `sourceKind` | string | `STATUTORY_VERSION`, `PAYROLL_SETTING`, `MINIMUM_WAGE_RATE`, (since step 2e) `VACANCY_PAY_CHANGE` or (since step 2f) `FESTIVAL`: what kind of change it is about |
| `sourceId` | UUID | the changed row: a statutory category version (its `id` in `GET /{id}/versions`, §6.9), a Payroll Settings row (its `id`, §6.6), a minimum wage rate (its `id`) or a pay terms change of running vacancies (its `changeId`, §6.12.6). A change's `CHANGE`, `REMINDER` and `WITHDRAWN` notices share it |
| `noticeKind` | string | `CHANGE`, `REMINDER` or `WITHDRAWN` (above) |
| `title` | string | what the change is: "Statutory change: {category name}" (e.g. "Statutory change: ESIC"), "Payroll setting change: {setting label}" (e.g. "Payroll setting change: GST"), "Minimum wage change: {state} · {skill category}" (e.g. "Minimum wage change: Rajasthan · Skilled"), or since step 2e "Pay terms change: {Type} Pay Structure version {n}" for a move (e.g. "Pay terms change: Daily Pay Structure version 2") and "Pay terms change: {vacancy code}" for a lock break (e.g. "Pay terms change: VAC0000131") |
| `effectiveFrom` | date | the date the change starts (or was due to start) |
| `lateNotice` | boolean | the change was saved as a late government notice |
| `status` | string | `PENDING` while the notice is going out (or a failed run waits for its retry), `DONE` once every affected company was handled |
| `companiesNotified` | int | how many companies were emailed (the detail's `recipients`) |
| `lastSummary` | string, omitted before the first run ends | what the last run did, e.g. "Queued 3 emails; 1 affected company has no active owner to email." or "Queued 1 email; 2 companies were already told." (a retry); a `REMINDER` closed unfinished says "Closed: the change started before the reminder finished." or "Closed: the change was withdrawn before the reminder finished." (item 4) |
| `createdAt` | timestamp | when the notice was started |
| `completedAt` | timestamp, omitted while `PENDING` | when it went out |

Example (fictional ids): an ESIC rate change from 01-Apr-2027, and a Rajasthan minimum wage that was saved and then
switched off before its date:

```json
{
  "success": true,
  "data": {
    "content": [
      {
        "id": "6c7d8e9f-0a1b-4c2d-8e3f-4a5b6c7d8e9f",
        "sourceKind": "MINIMUM_WAGE_RATE",
        "sourceId": "4a5b6c7d-8e9f-4a1b-9c2d-3e4f5a6b7c8d",
        "noticeKind": "WITHDRAWN",
        "title": "Minimum wage change: Rajasthan · Skilled",
        "effectiveFrom": "2027-04-01",
        "lateNotice": false,
        "status": "DONE",
        "companiesNotified": 2,
        "lastSummary": "Queued 2 emails.",
        "createdAt": "2026-12-26T06:20:00Z",
        "completedAt": "2026-12-26T06:20:01Z"
      },
      {
        "id": "7d8e9f0a-1b2c-4d3e-9f4a-5b6c7d8e9f0a",
        "sourceKind": "STATUTORY_VERSION",
        "sourceId": "8e9f0a1b-2c3d-4e4f-8a5b-6c7d8e9f0a1b",
        "noticeKind": "CHANGE",
        "title": "Statutory change: ESIC",
        "effectiveFrom": "2027-04-01",
        "lateNotice": false,
        "status": "DONE",
        "companiesNotified": 3,
        "lastSummary": "Queued 3 emails; 1 affected company has no active owner to email.",
        "createdAt": "2026-12-22T08:15:00Z",
        "completedAt": "2026-12-22T08:15:02Z"
      },
      {
        "id": "9f0a1b2c-3d4e-4f5a-8b6c-7d8e9f0a1b2c",
        "sourceKind": "MINIMUM_WAGE_RATE",
        "sourceId": "4a5b6c7d-8e9f-4a1b-9c2d-3e4f5a6b7c8d",
        "noticeKind": "CHANGE",
        "title": "Minimum wage change: Rajasthan · Skilled",
        "effectiveFrom": "2027-04-01",
        "lateNotice": false,
        "status": "DONE",
        "companiesNotified": 2,
        "lastSummary": "Queued 2 emails.",
        "createdAt": "2026-12-20T05:30:00Z",
        "completedAt": "2026-12-20T05:30:01Z"
      }
    ],
    "page": 0,
    "size": 100,
    "totalElements": 3,
    "totalPages": 1,
    "first": true,
    "last": true
  }
}
```

#### `GET /{id}`
**Permission:** `payroll.setup_view` **and** `company.view`: it shows the company owners' emails, which otherwise only
the company screens show (under `company.view`). `403 ACCESS_DENIED` when either is missing.

Response: `ApiResponse<ChangeNoticeDetailResponse>`: the fields of the list, plus `recipients[]`, one per company told,
**by company name** (then by `companyId`); an empty list when nobody was told.

| Field | Type | Notes |
|---|---|---|
| `companyId` | UUID | the company told |
| `companyName` | string | its name when it was told |
| `email` | string | the owner email the notice went to, as it was then |
| `vacancyCount` | int | how many of the company's running vacancies the change touched (a `WITHDRAWN` notice keeps the count from when the company was told) |
| `queuedAt` | timestamp | when the email was queued in the email outbox (it is sent right after) |

Example: the ESIC notice above. Its fourth company, Metro Facility Services, had no active owner, so it isn't here
(the `lastSummary` counts it):

```json
{
  "success": true,
  "data": {
    "id": "7d8e9f0a-1b2c-4d3e-9f4a-5b6c7d8e9f0a",
    "sourceKind": "STATUTORY_VERSION",
    "sourceId": "8e9f0a1b-2c3d-4e4f-8a5b-6c7d8e9f0a1b",
    "noticeKind": "CHANGE",
    "title": "Statutory change: ESIC",
    "effectiveFrom": "2027-04-01",
    "lateNotice": false,
    "status": "DONE",
    "companiesNotified": 3,
    "lastSummary": "Queued 3 emails; 1 affected company has no active owner to email.",
    "createdAt": "2026-12-22T08:15:00Z",
    "completedAt": "2026-12-22T08:15:02Z",
    "recipients": [
      {"companyId": "1d2e3f4a-5b6c-4d7e-8f90-a1b2c3d4e5f6", "companyName": "Acme Packaging Pvt Ltd", "email": "owner.acme@example.com", "vacancyCount": 3, "queuedAt": "2026-12-22T08:15:01Z"},
      {"companyId": "3f4a5b6c-7d8e-4f9a-8b1c-c3d4e5f6a7b8", "companyName": "Green Valley Foods", "email": "owner.greenvalley@example.com", "vacancyCount": 2, "queuedAt": "2026-12-22T08:15:01Z"},
      {"companyId": "2e3f4a5b-6c7d-4e8f-9a0b-b2c3d4e5f6a7", "companyName": "Sunrise Logistics", "email": "owner.sunrise@example.com", "vacancyCount": 5, "queuedAt": "2026-12-22T08:15:02Z"}
    ]
  }
}
```

- To see the change itself, open its source: the statutory category's history (`GET /{id}/versions`, §6.9), the
  setting's history (`GET /{key}/history`, §6.6), the minimum wage rates list (masterdata) or, for
  `VACANCY_PAY_CHANGE`, `GET /api/v1/admin/payroll/vacancies/pay-terms/changes/{sourceId}` (§6.12.6, Super Admin
  only); for `FESTIVAL`, the festival whose `history[]` holds the row `sourceId` (§6.16).
- **No company scoping**: a change applies to every company, so the list shows every notice and the detail every
  company told.

Errors (beyond the cross-cutting set): `VALIDATION_ERROR` (400): a `sourceKind` or `noticeKind` that isn't one of the
values, or an `id` that isn't a UUID ("Invalid value for parameter '{name}'"), or a sort field not allowed ("Cannot
sort by '{field}'. Allowed fields: completedAt, createdAt, effectiveFrom, title"); `RESOURCE_NOT_FOUND` (404) "Payroll
change notice not found" for `GET /{id}`.

---

### 6.16 Festivals (payroll redesign, step 2f) — `/api/v1/admin/payroll/festivals`

Each company's festival calendar (plan §18 AY; `V97`; built and tested 29 Dec 2026, on Azure dev since 30 Dec 2026, revision 0000094). A festival
is a date, a name, a Festival Pay multiplier and what it covers. What it does to pay and attendance:

- **Worked:** the day's own credit plus a `FESTIVAL_WORK` credit of (multiplier − 1) × the day's pay, by the share of
  the shift worked (§5). Overtime is paid as on any day. On a week-off, only the higher of the week-off extra and
  Festival Pay (a tie goes to Festival Pay).
- **Not worked:** a Salary worker is paid the day (`SALARY_DAY`, like a week-off); a Daily, Hourly or Piece Rate worker
  has an unpaid day off. Never an absence, never counted toward auto-exit, never cut in Fixed Month days mode.
- **Earned Leave** a Salary worker drew for the date is given back; when the festival is deleted, the leave draws it
  again, or stays unpaid (excused) leave when none is left.
- The **company owner is emailed** on every add, change and delete (§6.15, `sourceKind` `FESTIVAL`).

**Rules** (refused with 422 `BUSINESS_RULE_VIOLATION`, one `fieldErrors` entry per problem; the message is the first
problem, or "The festival can't be saved: {n} problems."):

| Field | Rule and message |
|---|---|
| `companyId` | Required ("Choose the company."); must exist ("No company has this id."). On a change it can't differ: "A festival can't move to another company: delete it and add it to the other company." |
| `date` | Required; tomorrow or later, India time: "A festival is dated tomorrow or later (India time): {dd-MMM-yyyy} has already started." |
| `name` | 1 to 80 characters after spaces are tidied: "Enter the festival's name." / "A festival's name is at most 80 characters." |
| `multiplier` | Required; at least 1 ("The multiplier is at least 1×: a festival never pays less than the day."); below 100; at most 4 decimals. And inside the Festival Pay limits of every running vacancy it covers, from that vacancy's pay terms on the date: "2.5× is outside the Festival Pay limits of VAC0000012 (1× to 2×), VAC0000014 (1× to 2×). Choose a multiplier every covered vacancy allows, or cover fewer vacancies." Never clamped. |
| `scope` | `ALL`, `SITE` or `VACANCY` ("Choose what the festival covers: ALL, SITE or VACANCY."). And no vacancy covered by two active festivals on one date: "“Holi” is already a festival on 08-Nov-2027 for all your vacancies: a vacancy can have only one festival a day." |
| `siteIds` | `SITE` only, at least one ("Choose at least one company address."); each an address of the company: `siteIds[0]` "{id} is not an address of this company."; "Only a SITE festival lists addresses." otherwise. A `SITE` festival also covers vacancies published at those addresses later |
| `vacancyIds` | `VACANCY` only, at least one ("Choose at least one vacancy."); each a published vacancy of the company that runs on the date (started by then): `vacancyIds[1]` "{id} is not a published vacancy of this company that runs on 08-Nov-2027."; "Only a VACANCY festival lists vacancies." otherwise |
| (both lists) | A repeated id: "{id} is listed twice."; an empty entry: "Choose an id." |

Overlap: `ALL` overlaps every festival of the company on the date; two `SITE` festivals overlap when they share an
address, two `VACANCY` festivals when they share a vacancy, and a `SITE` with a `VACANCY` festival when one of the
vacancies is at one of the addresses. A covered vacancy whose pay terms have Festival Pay switched off doesn't block:
it adds a `warnings` entry ("VAC0000012 pays no Festival Pay: its pay terms on 08-Nov-2027 have Festival Pay switched
off. A Salary worker is still paid the day.").

**Locked from its date:** a change or delete of a festival dated today or earlier answers 422 "“Diwali” on 08-Nov-2027
can't be changed: a festival is locked from its date (India time)." (or "deleted"); of a deleted one, "This festival
was deleted, so it can't be changed." Saves of one company's calendar are taken one at a time.

#### `GET /`
**Permission:** `payroll.view_festivals` or `payroll.manage_festivals`

Query (all optional): `companyId`, `from`, `to` (dates, inclusive), `status` (`ACTIVE` or `DELETED`; both when left
out), plus paging. Default sort `festivalDate,asc`; sort keys `festivalDate`, `name`, `multiplier`, `createdAt`,
`updatedAt` (another: 400 "Cannot sort by '{field}'. Allowed fields: …"). The default page size is the app-wide one.

Response: `ApiResponse<PageResponse<FestivalView>>`. A `FestivalView`:

```json
{
  "id": "6a1f0c2e-1b7d-4e55-9a3e-0c4d2f8b9a11",
  "companyId": "2e3f4a5b-6c7d-4e8f-9a0b-b2c3d4e5f6a7",
  "companyName": "Sunrise Logistics",
  "date": "2027-11-08",
  "name": "Diwali",
  "multiplier": 2.0000,
  "scope": "ALL",
  "siteIds": [],
  "vacancyIds": [],
  "status": "ACTIVE",
  "editable": true,
  "createdBy": { "id": "…", "name": "A. Admin", "userType": "ADMIN" },
  "createdAt": "2026-12-29T10:15:02Z",
  "updatedBy": { "id": "…", "name": "A. Admin", "userType": "ADMIN" },
  "updatedAt": "2026-12-29T10:15:02Z",
  "deletedBy": null,
  "deletedAt": null
}
```

- `editable`: active and dated tomorrow or later (India time): show Change and Delete only then.
- `updatedBy` is the admin who last added, changed or deleted it (on a new festival, the one who added it);
  `deletedBy`/`deletedAt` only on a `DELETED` one.

#### `GET /{id}`
**Permission:** `payroll.view_festivals` or `payroll.manage_festivals`

Response: `ApiResponse<FestivalDetailView>`: `{festival: FestivalView, coveredVacancies: [CoveredVacancy],
history: [FestivalHistoryRow]}`. 404 `RESOURCE_NOT_FOUND` "No festival has the id {id}." when it doesn't exist.

- `coveredVacancies`, by vacancy code: the company's published vacancies running on the date that it covers, worked
  out now: `{vacancyId, vacancyCode, startDate, endDate, festivalPayActive, lowerLimit, upperLimit, activeWorkers}`.
  `festivalPayActive=false` (limits `null`): its pay terms that day have no active Festival Pay, so no extra is paid.
- `history`, oldest first: `{id, action (ADDED | CHANGED | DELETED), festivalDate, title, lines[], changedBy,
  changedAt}`; `title` and `lines` are what the owner's email said (§6.15).

#### `POST /`
**Permission:** `payroll.manage_festivals`

Body (`FestivalRequest`):

```json
{
  "companyId": "2e3f4a5b-6c7d-4e8f-9a0b-b2c3d4e5f6a7",
  "date": "2027-11-08",
  "name": "Diwali",
  "multiplier": 2,
  "scope": "SITE",
  "siteIds": ["9b8c7d6e-5f4a-4b3c-2d1e-0f9a8b7c6d5e"],
  "vacancyIds": []
}
```

Response: `ApiResponse<FestivalSaveResult>`: `{festival: FestivalView, changed: true, coveredVacancies:
[CoveredVacancy], warnings: [string]}`. 400 `VALIDATION_ERROR` when `name` is over 200 characters or a list too long
(`siteIds` 200, `vacancyIds` 500); every rule above is a 422.

#### `PUT /{id}`
**Permission:** `payroll.manage_festivals`

The same body and rules; `companyId` may be left out (it can't change). Sending the festival exactly as it is saves
nothing and sends no email: `changed: false`. Otherwise one `CHANGED` history row and one email. Moving the date
rechecks Earned Leave on both dates. 404 when it doesn't exist.

#### `DELETE /{id}`
**Permission:** `payroll.manage_festivals`

Only before its date. The row stays (`status: DELETED`, who and when) with its history; that day is an ordinary
working day again. Response: `ApiResponse<FestivalView>`. 404 when it doesn't exist.

**For the screen:** a Festivals page per company (Payroll → Festivals): the list with Add, Change and Delete on
`editable` rows; the add form shows the covered vacancies and their limits from the save's answer, and the
refusals on their fields. See `docs/payroll-ui-guide.md` "Festivals".

---

### 6.17 Cancellation Compensation (payroll redesign, step 2h) — `/api/v1/admin/payroll/cancellation-compensations`

What companies owe their booked workers for cancelling or shortening a vacancy late (plan §4.7, §18 BB; `V101`).
A charge is made when an admin confirms a cancel or shorten on the vacancy (`docs/vacancy-api.md`, "Cancel or
shorten"); this section reads the charges and voids a mistake. Compensation is **not wages**: no statutory, no
deductions, never on a pay slip or in the credit list. The company is billed it on its own invoice line and the
workers are paid only after it pays: **billing and the payout come later**, so every charge with money stays
`AWAITING_PAYMENT` for now. The amount never changes after the confirm.

**How a charge is worked out** (at the confirm, with the Payroll Settings in force that day): only the **first
removed working day** (week-offs skipped) is charged, for each worker booked that day and not on approved leave;
each share = the one-day wage × the Cancellation window's % for the hours left before that day's shift (more than
24 h 0%, within 24 h 25%, within 12 h 50%, within 3 h 100% by default), half-up to the paisa; the total is the sum
of the shares. One-day wage: Daily = the day rate; Hourly = the rate × the shift's paid hours; Salary = the salary ÷
the days in that month; Piece Rate = the "Piece Rate one-day wage (for cancellation)" setting.

| Status | Meaning |
|---|---|
| `AWAITING_PAYMENT` | Something to pay: billed to the company, its workers paid once it pays |
| `NO_CHARGE` | Nothing to pay (outside the windows, nobody booked, or only week-offs removed); kept as the record of who asked |
| `VOIDED` | Cancelled by a Super Admin (ATW's mistake), with a reason; never billed or paid |

#### `GET /` — list

**Permission:** `payroll.view_reports`. Paged, newest first by default (`sort=confirmedAt,desc`).

| Query param | Notes |
|---|---|
| `companyId`, `vacancyId` | optional UUIDs |
| `status` | optional: `AWAITING_PAYMENT` (the pending list), `NO_CHARGE` or `VOIDED` |
| `page`, `size`, `sort` | standard Pageable; default size 100 |

Each row is the object below with `shares` empty and `workersCharged` left out.

#### `GET /{id}` — one charge

**Permission:** `payroll.view_reports`. 404 `RESOURCE_NOT_FOUND` when it doesn't exist.

| Field | Type | Notes |
|---|---|---|
| `id`, `companyId`, `companyName`, `vacancyId`, `vacancyCode` | | |
| `vacancyType` | string | `DAILY`, `HOURLY`, `SALARY`, `PIECE_RATE` |
| `action` | string | `CANCEL` or `SHORTEN` |
| `oldEndDate` | date | the vacancy's end date before the change |
| `lastKeptDay` | date, left out when empty | its last day after the change; absent for a cancel before its first day (every booking ended) |
| `firstRemovedDay`, `shiftStartsAt` | date, instant, left out when empty | the day charged and its shift start; absent when only week-offs were removed |
| `hoursBefore` | decimal 2dp, left out when empty | hours left at the confirm, in whole minutes, rounded down |
| `windowPercent` | decimal 4dp | the window's %, as set in Payroll Settings (up to 4 decimals) |
| `payRate`, `oneDayWage` | decimal | the vacancy's rate at the confirm; one worker's one-day wage (6dp) |
| `workersBooked`, `workersOnLeave` | int | booked that day (leave not counted); left out for approved leave |
| `workersCharged` | int | detail only: workers with a share |
| `total` | decimal 2dp | what the company owes |
| `status` | string | see the table above |
| `requestedBy` | string | who at the company asked, when and how, as the admin typed it |
| `confirmedByAdminId`, `confirmedBy`, `confirmedAt` | | the admin who confirmed, and when |
| `voidReason`, `voidedByAdminId`, `voidedBy`, `voidedAt` | left out when empty | set on a `VOIDED` charge |
| `shares[]` | array | detail only, by worker name: `vacancyApplicationId`, `workerId`, `workerCode`, `workerName`, `amount` (2dp) |

```json
{
  "id": "…", "companyId": "…", "companyName": "Acme Foods", "vacancyId": "…", "vacancyCode": "VAC-204",
  "vacancyType": "DAILY", "action": "SHORTEN", "oldEndDate": "2027-01-25", "lastKeptDay": "2027-01-18",
  "firstRemovedDay": "2027-01-19", "shiftStartsAt": "2027-01-19T03:30:00Z", "hoursBefore": 13.00,
  "windowPercent": 25.0000, "payRate": 1000.00, "oneDayWage": 1000.000000, "workersBooked": 5,
  "workersOnLeave": 0, "workersCharged": 5, "total": 1250.00, "status": "AWAITING_PAYMENT",
  "requestedBy": "Ravi Kumar, HR, phoned at 19:45", "confirmedByAdminId": "…", "confirmedBy": "Priya S",
  "confirmedAt": "2027-01-18T14:30:00Z",
  "shares": [ { "vacancyApplicationId": "…", "workerId": "…", "workerCode": "W-1001", "workerName": "Amit",
                "amount": 250.00 } ]
}
```

#### `GET /awaiting-payment-by-company` — what each company owes

**Permission:** `payroll.view_reports`. A plain array, by company name: `companyId`, `companyName`, `charges` (how
many are awaiting payment) and `total` (2dp). A company with nothing awaiting payment has no row.

#### `POST /{id}/void` — void a mistake

**Super Admin only.** Body: `{ "reason": "Wrong vacancy picked" }` (required, at most 500 characters). Only an
`AWAITING_PAYMENT` charge can be voided: it becomes `VOIDED` (422 `BUSINESS_RULE_VIOLATION` otherwise; 404 when it
doesn't exist). The vacancy change is **not** undone. Returns the charge as `GET /{id}` does.

---

## 7. Configuration reference

### Statutory rates read by the credit engine

The old `PayrollRateType` enum and the `payroll_rate` table are gone (step 1c, `V70`). The credit engine and the
vacancy cost read the statutory rows from the **Statutory screen** (§6.9), version in force on the date: seeded
Employee PF, Employer EPF, EPS, EDLI, Admin Charges (with the PF wage ceiling), Employee ESIC, Employer ESIC and
Gratuity (decision U3), plus any row a Super Admin adds (step 1f saves one line per row, §6.1). A category or row that is Inactive on the date counts as 0; no version in force on the
date is an error, never a silent default. A designation's switch Off (§6.11) makes that category 0 too.

### `PayrollSettingKey` (28 keys since step 2c, §6.6)

| Group | Key | Label | Type, unit | Value from 01-Jan-2026 (`V70`) |
|---|---|---|---|---|
| Month & time | `MONTH_DAYS` | Month days (changes only from the 1st) | MONTH_DAYS | Calendar |
| | `NORMAL_WORKING_DAY_HOURS` | Normal working-day hours | NUMBER, hours | 8 |
| | `NIGHT_SHIFT_WINDOW` | Night shift window | TIME_WINDOW | 22:00–06:00 |
| Legal limits | `STATUTORY_MIN_BONUS_PERCENT` | Bonus legal minimum | NUMBER, % | 8.33 |
| | `BONUS_BASE_CEILING` | Bonus base ceiling | NUMBER, ₹ | 7,000 |
| | `STATUTORY_MIN_OVERTIME_MULTIPLIER` | Overtime legal minimum multiplier | NUMBER, × | 2 |
| | `STATUTORY_MIN_EL_DAYS_SALARY` | EL floor (Salary) | NUMBER, days / month | 1.25 |
| | `SALARY_MIN_WAGE_CHECK_DAYS` | Salary minimum-wage check: days (was `STANDARD_MONTH_DAYS`) | NUMBER, days | 26 |
| Deductions | `MAX_TOTAL_DEDUCTION_PERCENT` | Maximum total deductions | NUMBER, % of gross | 50 |
| | `MIN_WAGE_WALL` | Minimum-wage wall | CHOICE `ON`/`OFF` | On |
| Piece rate | `PIECE_RATE_MIN_WAGE_TOP_UP` | Minimum-wage top-up for Piece Rate | CHOICE `ON`/`OFF` | Off |
| Cancellation | `CANCELLATION_WINDOWS` | Cancellation Compensation windows | CANCELLATION_WINDOWS | >24 h 0% · 24 h 25% · 12 h 50% · 3 h 100% |
| | `CANCELLATION_PIECE_RATE_DAY_WAGE` | Piece Rate one-day wage (for cancellation) | NUMBER, ₹ | 300 (placeholder, the PO sets it) |
| Funds | `BONUS_EL_PAYOUT_OTHER` | Bonus & EL payout: Daily / Hourly / Piece | CHOICE `WITH_EACH_CREDIT`/`INTO_FUND` | With each credit |
| | `BONUS_EL_PAYOUT_SALARY` | Bonus & EL payout: Salary | CHOICE, same | Into the fund |
| Alerts | `GROSS_PAY_CAP_ENFORCEMENT` | Gross pay cap enforcement | CHOICE `WARN`/`BLOCK` | Warn |
| Attendance & vacancy | `GRACE_PERIOD_DEFAULT_MINUTES` / `_MIN_` / `_MAX_` | Grace period: default / minimum / maximum | NUMBER, minutes | 30 / 0 / 60 |
| | `EARLIEST_CHECK_IN_HOURS` | Earliest check-in (how long before a shift starts its check-in opens. A check-in outside every shift's window is refused, and the day before stops taking its check-out then (never before its own shift ends); vacancy publish refuses overtime that could never be recorded before that) | NUMBER, hours (whole, 0 to 12) | 2 (`V78`, step 1h-2) |
| | `FORGOTTEN_CHECKOUT_CUTOFF_HOURS` | Forgotten check-out cut-off (how long after a shift ends a check-out is still taken (less when the next day's check-in opens sooner); after that the day is flagged as a forgotten check-out, and vacancy publish refuses overtime that could never be recorded before it) | NUMBER, hours (whole, 1 to 12) | 4 (`V78`, step 1h-2) |
| | `AUTO_EXIT_ABSENCE_DAYS` | Auto-exit absence days | NUMBER, days | 3 |
| | `AUTO_REFILL_MIN_DAYS_REMAINING` | Auto-refill minimum days remaining | NUMBER, days | 7 |
| | `TRIAL_MAX_DAYS_SALARY` | Trial max days (Salary) | NUMBER, days | 2 |
| | `TRIAL_MAX_HOURS_OTHER` | Trial max hours (others) | NUMBER, hours | 4 |
| Billing | `GST_PERCENT` | GST | NUMBER, % | 18 |
| | `BILLING_DAY` | Billing day (on this day of each month (at 01:00) the system approves the attendance requests still pending from earlier months and releases last month's Salary pay if nobody did. A month can be fully closed from its billing day.) | NUMBER, of the month (whole, 2 to 7 since step 1i; it was 2 to 28) | 5 (`V81`, step 1h-4) |
| | `MONTH_END_NET_ROUNDING` | Month-end net rounding (how each worker's month net is rounded at month end, as its own Round off line on the pay slip; changes only from the 1st). **New in step 2c** (`V98`, plan §18 AZ-4) | CHOICE `UP_TO_RUPEE` "Up to the rupee" / `PAISA` "Paisa" | Up to the rupee |

`DEFAULT_BONUS_PERCENT` and `DEFAULT_EL_PERCENT` (group "Today's engine (until step 1f)") were deleted in step 1f
(`V74` also deleted their rows); Bonus and EL come from each Pay Structure.

### Deduction types / `DeductionApprovalStatus`

Deduction types are a list in the database (§6.7), not an enum. `DeductionApprovalStatus`: `NOT_REQUIRED` /
`PENDING_APPROVAL` / `APPROVED` / `REJECTED` (§6.2). `DeductionStatus` (response only, worked out on each read; the
deduction fix, `V96`): `PENDING_APPROVAL` / `REJECTED` / `STOPPED` / `SCHEDULED` / `ACTIVE` / `RECOVERED` / `ENDED` /
`NOT_RECOVERED` (§6.2 has the table).

### `ActiveStatus`

`ACTIVE`/`INACTIVE` — used by deduction types (§6.7). Always an **explicit target value** on the status
endpoint, never a blind toggle, so two concurrent calls cannot race into an unpredictable end state. Setting
the status it already has succeeds (`200`) and says so.

### How a dated change interacts with time

Payroll Settings, statutory versions and designation switches all **follow the date**: every lookup asks "what
was in force on this date?". The vacancy module asks for **today** when publishing; the credit engine (§6.1)
asks for the **`creditDate`** being computed (the work date), which can be in the past when a day is approved
late or the attendance sweep retries it late — also when the credit is paid in a later payroll month (since
step 1h-3, §6.4). Settings and switches can only be scheduled for a **future** date (statutory changes allow a
past date only as a late government notice, §6.9). What a change can **never** do is reach back and change a
result already computed and saved — a `PayrollCredit` row, once saved, is never recomputed by any code path.
Since step 2a-3 a late notice that only changes rates is paid for **with new credits instead**: one arrears
correction per credit already made for its dates (§6.14). Since step 2b the month-end adjustment reads Month days
the same way, from the value saved with the month's latest Salary day credit (§5), so a change from the 1st of a
month applies from that month's adjustment on; an adjustment already posted never changes, and a later check posts
only a difference row. Since step 2d the **minimum wage** follows the same rule: a new rate starts tomorrow or later,
a date that has already started is saved only as a late government notice (Super Admin, with a reason), and the
credits already made keep the minimum wage they were worked out with: nothing is posted automatically, staff settle
them by hand (masterdata, `FRONTEND_HANDOVER.md` §10.3; the preview's `alreadyCredited` counts them, §6.9).
Since step 2e a vacancy's **pay terms** follow the date too: a Super Admin's move or lock break starts tomorrow or
later as a new period, the credits read the period in force on their own date, and the days before it keep the
earlier period (§6.12.1). It has no late-notice form: a date that has started can't be used.

---

## 8. Permission catalog (this document's endpoints)

| Code | Grants |
|---|---|
| `payroll.view_credits` | List/get payroll credits (§6.1); since step 2a-2 also the corrections list (§6.13); since step 2a-3 also the late-notices list (§6.14) |
| `payroll.view_reports` | All four reports (§6.5); since step 2g also the minimum-wage report (§6.5); since step 2h also the Cancellation Compensation reads (§6.17) |
| `payroll.run_sweep` | Not covered in this document — lives on a different controller (`AdminPayrollSweepController`, attendance module) |
| `payroll.close_month` | All six month-close endpoints, **including the two reads** (§6.4): the month overview, one company's month, "Release last month" (close-earnings) for one company or for all companies, close fully and challan details. Since step 1i its label reads "Release a company's month (close its earnings) and fully close it; record challan details" (plan §18 AR-14; no new permission) |
| `payroll.manage_anomalies` | List + resolve anomalies (§6.3) — one code for both read and the one write action |
| `deduction.view` | Get/list deductions (§6.2); read the deduction types list (§6.7) |
| `deduction.create` | Create single/bulk deductions, preview one, stop one (§6.2); read the deduction types list (§6.7) |
| `deduction.approve` | Decide a pending deduction (§6.2) |
| `payroll.setup_view` | Read Payroll Setup: statutory categories (§6.9), Pay Structures incl. Try it (§6.10), Payroll Settings (§6.6), designation switches (§6.11); since step 2d also the change-notices list and, together with `company.view`, a notice's detail (§6.15). Seeded by `V68` |
| `payroll.deduction_type_manage` | Deduction types (§6.7): add (with approval), rename, payslip name, Active/Inactive. Seeded by `V71` |
| `vacancy.view` | The vacancy pay-terms endpoints (§6.12): pay options, cost preview, a vacancy's pay terms. The vacancy module's own code, reused because the vacancy screens call them |
| `payroll.view_festivals` | **New in step 2f.** The festivals list and one festival (§6.16). Seeded by `V97` |
| `payroll.manage_festivals` | **New in step 2f.** Add, change and delete festivals (§6.16); also reads them. Seeded by `V97` |
| `company.view` | The company module's own code. Since step 2d also needed, together with `payroll.setup_view`, for a change notice's detail (`GET /api/v1/admin/payroll/change-notices/{id}`, §6.15), because it shows the company owners' emails. Seeded by `V37` |

**Super Admin only, no code grants it:** statutory changes, Pay Structure draft actions, every Payroll Settings
change and preview, designation switch changes, a deduction type without approval (new, or switched off),
masterdata's designation gross pay cap, and since step 2e the six pay terms change endpoints of running vacancies
(the move, the lock break, their previews, a saved change and its cancel, §6.12.1). The six old `payroll_rate.*` /
`payroll_setting.*` codes were deleted in step 1c (`V70`).

**Step 2a-2 adds no permission code** (plan §18 AS-65). The credit chain and the corrections list use
`payroll.view_credits`; the correction request endpoints are attendance's: `attendance.manual_entry` (preview and
submit) and `attendance.approve` (the approver's fresh preview, and approving or rejecting the request in the
approvals queue), see `docs/attendance-api.md`.

**Step 2a-3 adds no permission code** (plan §18 AT-27). The late-notices list uses `payroll.view_credits`; saving a
late notice stays Super Admin only (§6.9), and resolving an `ARREARS_NOT_AUTOMATIC` is `payroll.manage_anomalies`.

**Step 2b adds no permission code** (plan §18 AU). The month-end adjustment shows through the existing endpoints:
the credits list and detail with `payroll.view_credits`, the reports with `payroll.view_reports`; changing Month
days stays Super Admin only (§6.6).

**Step 2d adds no permission code** (plan §18 AV). The change-notices list (§6.15) uses `payroll.setup_view` and
shows no email; a notice's detail shows the owners' emails, so it needs `payroll.setup_view` and `company.view`
(`403 ACCESS_DENIED` when either is missing). The statutory and Payroll Settings previews, now with `impact`, stay
Super Admin only (§6.9, §6.6). Masterdata's minimum wage preview uses `minimum_wage.create`, like creating a rate,
and a late government notice is Super Admin only on top of it (`403 ACCESS_DENIED` for anyone else).

**Step 2e adds no permission code** (plan §18 AW). The six pay terms change endpoints (§6.12.1) are Super Admin only
(`403 ACCESS_DENIED` for anyone else). A vacancy's pay terms (`GET /vacancies/{vacancyId}/pay-terms`, §6.12), with
its new fields, stays under `vacancy.view`; the change notices about a pay terms change are in the change-notices
list under `payroll.setup_view`, like the others (§6.15).

**Step 2f adds two permission codes** (plan §18 AY-1): `payroll.view_festivals` (the list and one festival) and
`payroll.manage_festivals` (add, change, delete, and read). Neither is granted to any role by `V97`; give them in
Roles. A festival's change notices are in the change-notices list under `payroll.setup_view`, like the others (§6.15).

**Step 2g adds no permission code** (plan §18 BA-5): the minimum-wage report uses `payroll.view_reports`, the two
new credit-list filters `payroll.view_credits`.

**Step 2h adds no permission code** (plan §18 BB, P1): the Cancellation Compensation list, detail and
what-each-company-owes use `payroll.view_reports`; a void is Super Admin only. Cancelling or shortening a vacancy uses
the vacancy module's `vacancy.cancel` (seeded by `V47`, granted to no role: give it in Roles), see
`docs/vacancy-api.md`.

None of these are auto-granted to any role — confirmed in every migration that seeds them. A super-admin
bypasses all of them (§2).

---

## Open Questions for the Backend Team

These are gaps, inconsistencies, or genuinely ambiguous points found directly in the source while writing
this document. None are guessed at or papered over — each is exactly what the code does today, flagged
because it may not be what the business actually wants.

1. **Resolved in step 1c: `GRACE_PERIOD_MIN_MINUTES` can be `0` again.** The old payroll-rates API rejected `0`
   for every rate type. Payroll Settings (§6.6) give each key its own limits; the grace period keys allow 0 and
   check minimum ≤ default ≤ maximum instead.

2. **Resolved in step 1h-3 (plan §18 AP-2): a credit released or made after its month was fully closed.** A
   month can still be fully closed while credits of that company and month are `HELD` (the closes skip them),
   but a credit released from `HELD` afterwards — or made late for one of the month's days, e.g. a late
   approval — is now paid in the first later month that isn't fully closed (`payrollMonth`, §6.1), and that
   month's closes move it. It no longer sits `OPEN` inside a terminal month. Worth knowing: a `HELD` credit's
   `payrollMonth` is provisional until it is released (the release can move it to a later month), and the
   `OPEN` credits made the old way before step 1h-3 (AI-24) stayed in their closed months — re-seed
   development data to clear them. (§4, §6.4) *(Since step 1i such a credit's money state follows the start rule
   in the month it is paid in: a Salary credit is `PENDING` there until that month is released, plan §18 AR-20;
   `V82` mapped the old `OPEN` rows like any other, §4.)*

3. **Resolved in step 1f: reports are no longer status-blind.** Payslip, salary sheet and ECR/ESIC sum only
   payable credits (`PENDING` and `RELEASED` since step 1i; at step 1f `OPEN`, `EARNINGS_CLOSED`,
   `PENDING_WALLET_CREDIT`); `HELD` and `FORFEITED` are left out. The
   earning calendar still lists every credit, now with its `status` and `trial` flag (plan §18 AI-18). (§4, §6.5)

4. **No row-level or company-level scoping exists anywhere in this module.** Any admin holding only
   `payroll.view_credits` (or `.view_reports`, or `.close_month`) can read or act on **any** company's or
   worker's data — there is no "this admin may only see their own assigned companies" concept today. Given
   no company-portal/worker-portal auth exists yet this may be acceptable for the current phase, but is
   worth an explicit confirmation given this is financial data. (§2, §6.1, §6.4, §6.5)

5. **Resolved in step 1f: `GET /payroll/credits`'s date filters work on their own.** Only `creditDateFrom` = from
   that date on; only `creditDateTo` = up to that date; both = between them. (§6.1)

6. **Resolved by the deduction fix (29 Dec 2026): `GET /admin/deductions` sorts by `createdAt,desc` when no
   `?sort=` is sent** (`@SortDefault`, like its sibling list endpoints). (§6.2)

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

9. **Removed in step 1c: the bulk-status endpoints.** They belonged to the old payroll rates and settings
   APIs, deleted with them. For the record, every bulk-status action ran its whole id loop inside
   **one single transaction**, catching only `ResourceNotFoundException` per item into `failures`. Any other
   failure mid-batch (e.g. the documented reactivation-uniqueness collision, or a concurrent-edit
   optimistic-lock conflict) would silently roll back every id's update in that call, not just the offending
   one — only partially matching each endpoint's own "partial success is normal" description.

10. **Resolved in step 1f: `PayrollSplitCalculator` is deleted** with the rest of the old credit engine (the old
    `payroll/application/PayrollCreditService`, the legacy rate lookups). Every credit type, Piece Rate included,
    now goes through the new engine (`payroll/credit/application/PayrollCreditService`). (§5)

11. **Resolved in step 1b: missing required query parameters now give `VALIDATION_ERROR` (400)**
    `Missing parameter '{name}'`, not `INTERNAL_ERROR` (500). `GlobalExceptionHandler` now handles Spring's
    `MissingServletRequestParameterException`, so this holds for every endpoint in the codebase (the four
    report endpoints, the Pay Structure DELETEs and form-rules, and the attendance and leave endpoints). A
    missing **multipart part** (attendance check-in/check-out's `file`) is still a 500; see
    attendance-api.md §7. (§6.5)

12. **The statutory base still awaits a chartered accountant's sign-off.** Since step 1f the base is no longer
    hardcoded: it is each Pay Structure's own setting (seeded as Basic Pay, plus the Sec 2.4 50% add-back), and
    every statutory line shows the `baseAmount` it used (§6.1). The seeded choice comes from the spec, whose
    own matrix for this rule was illegible in the source document, so it stays **"CA to confirm"** (plan §17
    items 1, 2 and 8: HRA and Conveyance excluded from ESIC, ESIC on Basic only, the 50% rule). Changing it is a
    data change on the Pay Structure screen, not a code change. Flagged rather than asserted, per this
    backend's rule against inventing statutory/compliance figures. (§6.1, §6.10)

13. **A designation's daily gross pay cap is not re-checked on each credit.** The cap is enforced once, at
    vacancy publish (`GROSS_PAY_CAP_ENFORCEMENT`), by the vacancy module; the step-1f credit engine does not
    compare a day's `grossAmount` with it (e.g. a `PIECE_RATE` day with many units can earn more than the cap).
    Answered 22 Dec: PO question 2 in `docs/payroll-redesign-plan.md` §18 AI ("Should a single credit's gross
    pay have a cap?") is "no cap" (§18 AJ), so today's behaviour is final. (§6.1)

14. **Resolved in step 1f: worker-level anomalies are raised once, safely.** A unique partial index
    (`uq_payroll_anomaly_open_worker_level`, `V74`) allows only one unresolved `MISSING_UAN` / `MISSING_ESIC` /
    `MISSING_DOB` row per worker and type, so two sweeps running together can no longer create duplicates.
    (§6.3)

15. **Product questions from step 1f, answered 22 Dec.** The step-1f build choices (plan §18 AI-1 to AI-32) and
    the PO's questions are in `docs/payroll-redesign-plan.md` §18 AI; the answers are in §18 AJ. Those that change
    what these endpoints return: since step 1h-3 (credits on events) each day stands alone — a day waiting for
    approval no longer holds back the later days' credits of its assignment (question 1, AJ-10, plan §18 AP-4,
    AP-8; through step 1h-2 it did), except a Salary week-off's paid day off, which still waits while an earlier
    working day of the sweep's walk is open (a paid day off is never taken back); no gross pay cap per credit
    (question 2, see 13 above); week-offs inside a run of absences are paid (no "sandwich" rule, question 6,
    confirmed); a vacancy shorter than its unpaid trial forfeits all trial pay at the end (question 7; since
    step 1g publish refuses a trial no worker could pass inside the vacancy's working days, see
    `docs/vacancy-api.md`); everyone is ESIC-eligible, saved as provisional, until CA item 3 decides which wage
    counts (question 8 stays with the CA). (§4, §5, §6.5)

16. **Open for the CA: what the salary sheet and the ECR/ESIC file show when a worker's month comes out
    negative** (plan §18 AS-23; §17 items 28 and 33). Since step 2a-2 a correction counts in the month it is paid
    in, with signed amounts, and its base difference counts as wages there. So a month that holds little more than
    a reversal (a day corrected to Absent after its month was released) can give a worker a negative `totalGross`,
    `wages` or `amount`. The endpoints return what the credits add up to, each month figure rounded on its own (a
    negative one toward zero, §3); whether a filing may carry a negative figure is for the CA. (§6.5)

17. **Open for the CA: the salary sheet's day count** (plan §18 AS-64; §17 item 28). Since step 2a-2 a date counts
    only when its `DAY` or `SALARY_DAY` credit paid that month, with its corrections paid that month, nets above
    zero in **gross** (deductions never drop a day); a date paid only extra pay that month doesn't count; and a
    correction paid in a later month never adds or removes a day in the earlier month, which never changes. This
    is the interim register rule until the CA confirms it. (§6.5)

18. **Open for the CA: the ceiling on a correction paid in a later month** (plan §17 item 36; §18 AS-20, AS-43).
    The corrected day is worked out with the month totals of the original's moment, so an increase is limited by
    the original month's wage ceiling as it stood then, and again by the month it is paid in; only the second cut
    is recorded (`CORRECTION_LIMITED`, §6.3). The owner accepted this as the interim rule on 25 Dec 2026, so
    corrections can be posted before the CA answers. Decreases and reversals are exact either way. (§6.3)

19. **Open for the CA: how the EPFO file shows a late notice's arrears** (plan §17 item 37; §18 AT-14). Since step
    2a-3 a late notice's arrears count in the month they are paid in: their `ARREARS` lines add to that month's
    contributions in the ECR/ESIC file, and their base of 0 adds no wages. Whether they must go in the EPFO file's
    arrear columns instead, with the wages and month they belong to, is for the CA; the endpoint returns what the
    credits add up to. (§6.5, §6.14)

20. **Open for the CA: statutory, Bonus and EL on the month-end adjustment** (plan §18 AU; §17 items 38, 39 and
    41). Since step 2b a Fixed-mode month's adjustment carries no statutory line (PF, ESIC and the rest) and no
    Bonus or EL, and adds nothing to the ECR/ESIC wages: those stay on the calendar-day Salary credits for now.
    Whether they must follow the adjusted month pay (and in the work month or the month it is paid in), whether
    Fixed N is lawful when it takes a month to ₹0 (every working day unpaid, so the adjustment takes back the paid
    week-offs too) or when N is above the month's days (each unpaid absence then adds pay; a month with no Salary
    day credit at all gets no adjustment today), and the value of an EL day in Fixed mode are for the CA. Until
    then keep Month days on Calendar in production, as the Payroll Settings preview says (§6.6); the endpoints
    return what the credits add up to. (§5, §6.1, §6.5, §6.6)
