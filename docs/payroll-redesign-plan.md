# Payroll Redesign: Plan

> **Status:** Phase 1 in progress. **Step 1a (statutory) is built and tested (19 Dec). Step 1b (Pay Structures) is built and tested (21 Dec). Step 1c (settings rework, deduction types, designation switches) is built and tested (21 Dec). Step 1d (the engine for real credits + the golden spec tests) is built and tested (21 Dec). Step 1e (vacancy pay terms: pay options, engine cost preview, lock at publish) is built and tested (21 Dec)**. **Step 1f (credits on the new engine: credit lines, running totals, the Salary month formula, the week-off fix, the reworked sweep and reports) is built and committed (22 Dec, `6174965`). Step 1g (vacancy form rules: Field Config deleted, each type's payout frequency fixed, the overtime switch, Bonus and EL always active, the trial unit, lock and fit) is built, tested and committed (22 Dec, `30523e2`); its choices are in §18 AK. Step 1h is built in four sub-steps (§18 AL-1); 1h-1 (part days paid by the share of the shift, the trial clock on paid minutes) is built, tested and committed (22 Dec, `1a2ebc5`); its choices are in §18 AM. 1h-2 (approvals: one row per decision, Reject, bulk approve, the normal-day mode, overtime Manual by default, the check-in window and the check-out cut-off; V78) is built, tested and committed (22 Dec, `5283c95`); your four answers are in §18 AN and its build choices in §18 AO. A review of 1h-2 found 20 problems: the fixes are AO-17 to AO-20, and you decided the five questions it raised (AO-Q1 to AO-Q5) on 22 Dec, as recommended. The small follow-up that builds AO-Q1 to AO-Q4 is built and committed (23 Dec, `b4f4b10`); the rules as built, with your four answers to the questions the build raised, are in §18 AO. 1h-3 (credits on events, the credited-day lock, late approvals into the next open month; V79) is built, tested (23 Dec: 2,880 tests pass, none fail) and committed (23 Dec, `40e15ef`), and was handed to the frontend team on 23 Dec (FRONTEND_HANDOVER.md): your three answers, each with its rule as built, are in §18 AP-1 to AP-3, its build choices in AP-4 to AP-10, then the 23 Dec review (13 problems found, all fixed), its known limits and what step 1h-4 had to do. On 23 Dec you kept AP-8's Salary week-off wait (the one case where a waiting day holds back a later day, AJ-10). 1h-4 (the background jobs; V81) is built and tested (24 Dec), and the fixes from its code review are in: an hourly job flags forgotten check-outs; a nightly job at 01:00 India time silently approves the leave nobody answered, approves on billing day what is still pending from earlier months, and runs the payroll walk, so "retry now" is no longer a daily task; an outbox job every 15 minutes retries failed events. Its choices, with the review's fixes, are in §18 AQ. With it, steps 1a to 1h are all built. Azure dev runs the redesign (V80) since 24 Dec 2026 and step 1h-4 (V81) since the same day. Step 1i (Salary money; V82) is built and tested (25 Dec: the full suite of 3,157 tests passes, and its code review found no code problem, only doc fixes, all made): a credit's status is now its money state (Held, Pending, Released, Forfeited); Daily, Hourly and Piece rate pay is Released at once, and Salary pay stays Pending until its month is released ("Release last month", for one company or all, or the nightly job on billing day) or the worker leaves; a month can be fully closed only once it is released and from its billing day. Its decisions, your answers to its six questions (24 Dec) and its known limits are in §18 AR. Next: Phase 2, starting with the correction and arrears credits (§16; §18 AJ-16).** **22 Dec: new direction decided by you (§18 AJ): no Field Config, credits made at check-out or approval instead of a sweep, part days paid by time, Salary money Pending until released; built in steps 1g, 1h and 1i (§16).** Review rounds 1 to 5 are applied (see the boxes below). §18 A to AD are decided; §18 AE, AF, AG, AH and AI list the routine choices made while building 1b, 1c, 1d, 1e and 1f, for your review (AI's open questions are answered by AJ). §17 still waits for the CA and the lawyer. **19 Dec:** the clean-up before Phase 1 is done (V67), and old payroll code is deleted step by step as the new code replaces it (§13, §18 AD). Phase 2 started 25 Dec: step 2a (corrections) approved; 2a-1 (the correction engine, V83) is built (tests: see §16).
> **Date:** 25 Dec 2026 (first written 17 Dec 2026) · **Branch:** `feature-rahul`
> **Clickable mockups:** [`payroll-redesign-mockup.html`](payroll-redesign-mockup.html), v3.4 (the setup screens; 136 built-in checks), and its companion [`payroll-operations-mockup.html`](payroll-operations-mockup.html), v1.1 (attendance and payroll operations; 132 built-in checks). Open them in any browser. Add `?selftest` to the address to run a mockup's checks.
> **Rule source:** *ATW Master Development Specification v2.0* ("the spec"). Section numbers like **§2.1** point to it.

> **Changes after the 22 Dec discussion (credit at check-out), all decided by you** *(details: §18 AJ)*
>
> 1. **No Field Config.** The admin screen, API, table and permission go. Lunch, trial and week-off days are always shown; payout frequency is fixed per vacancy type (Salary = Monthly, the others = Daily) in a read-only table; pay fields follow the type's Pay Structure, as pay options already do. *This differs from spec §6.2 (admin switches) and §9.3 (weekly or monthly salary).*
> 2. **A day's hours come from the shift** (start to end, minus an unpaid lunch). Part days are paid by the **share of the shift** for every type: present 13:00–18:00 on a 9:00–18:00 ₹800 day → 5/9 × ₹800 = ₹444.44. The 8-hour normal day stays only for the minimum-wage hourly rate and the Salary overtime rate.
> 3. **No manual sweep.** A day is credited the moment it is final: at check-out, or when approved. Only overtime waits for its own approval. New: a company setting to approve normal days, Reject with a reason, bulk approve, an hourly job that flags a forgotten check-out at shift end + 4 hours, nightly jobs for absences / auto-exit / Salary week-offs / retries, and the billing-day backstop. A credited day is locked until correction credits exist.
> 4. **Salary money is Pending until released.** Daily, Hourly and Piece rate credits are Released at once; Salary credits wait for "Release last month" (from the 1st) or the automatic release on billing day (a setting, default the 5th; the spec says the 3rd). A leaver's pending salary is released at exit.

> **Changes after review round 5 (19 Dec 2026), all decided by you**
>
> 1. **Overtime has one base** (§18 AB). It is a plain tick list, like every other base: the admin ticks the Breakup rows the hourly rate is worked out on (seed: Basic Pay only). There are no named options, no Default and no Add / Remove, and the company does not pick a base in the vacancy. Nothing ticked is refused at Save and at Activate, because overtime would pay ₹0. *This differs from spec §2.5, where the company picks from an admin-managed list. Several options can be added later if they are ever needed.* See §4.1 and §4.5.
> 2. **Cancellation: only the first removed day is charged** (§18 AC). The hours left before that day's shift start pick the window. The later removed days are free, because the workers have time to find other work. Workers are still paid **only after the company pays** (spec §6.6; you confirmed this in round 5). See §4.7.
> 3. **Scale work waits** (§18 AA, "not now, think later"). No monthly partitions, no lean rows, no background jobs, no timers, no connection budget, no outbox clean-up, no cache and no load test for now. §8.3 keeps the numbers and lists when to look again. *(22 Dec, §18 AJ-18: step 1h adds the first timers, hourly and nightly jobs that run on one app copy at a time. Built in step 1h-4, 24 Dec, with an outbox job that also does the outbox clean-up, §18 AQ.)* The protections against paying twice stay, because they are about correctness, not scale.
> 4. **§18 A to R approved.**

> **Changes after review round 4 (19 Dec 2026)** *(items 1, 3 and 5 were changed in round 5, see above)*
>
> 1. ~~Overtime base options are tick boxes now. Each option is a name, a tick box for every Breakup row and a Default choice; the company picks one per vacancy.~~ *Replaced in round 5: Overtime has one base.*
> 2. **New-allowance warning (§18 Z, decided).** If an allowance is missing from a base that holds the balance, a warning shows on its row, after Save and at Activate. It never blocks.
> 3. **Cancellation (§18 Y, decided by you).**
>    - The one-day wage is what that worker earns for one day of this vacancy. One day = one attendance (check-in to check-out, or as the company approves), dated by its check-in date.
>    - ~~Shortening is charged exactly like cancelling, day by day.~~ *Changed in round 5: shortening is charged like cancelling, but only the first removed day counts.*
> 4. **§18 S to X approved.**
> 5. **Scale: 1,000 workers now, 50,000 within 6 months.** §8.3 holds the numbers. ~~The scale design in §18 AA~~ *waits (round 5).* There is also a new CA/lawyer question on how long payroll records must be kept (§17 item 27).

> **Changes after review rounds 2 and 3 (19 Dec 2026), all approved by you**
>
> 1. **Balance of Pay Rate is a built-in** (no longer a method). It is created in every Pay Structure, starts with the name "Conveyance Allowance", has **no method and no value**, and is always last and always active. You can rename it and tick it. There are now **9 built-ins** (8 for Piece Rate, which has no Overtime).
> 2. **Inside the pay rate, only %.** Pay Rate Breakup rows use % only. An **Included** benefit uses % only. Flat Amount and Days of Pay are allowed only where the money is on top. So the whole inside can be checked before any money is paid.
> 3. **The 100% check.** Everything inside the rate must fit in 100%. A live bar shows "Used X% · balance gets Y%". Each Included benefit counts at its **upper limit** (the most a company could pick). Over 100% blocks Save and Activate. See §4.1.
> 4. **Method lists are fixed per component** (table in §4.1). Statutory Bonus has a **"Apply the government ceiling" tick** instead of a separate method.
> 5. **"Paid when" is a fixed list of events the system detects**, and each event brings its unit: every worked shift (₹ per shift), night shift (₹ per night shift), week-off worked (₹ per week-off day), festival worked (₹ per festival day). Built-ins use the same events and can't change theirs. A Flat Amount benefit that is Not included uses the pay rate's own unit (Salary month, Daily day, Hourly hour, Piece Rate piece). The old "Per day/hour/month" box is gone.
> 6. **Which components a benefit may use:** an Included benefit may use every Breakup row **except the balance**; a Not-included benefit may use the balance too.
> 7. **Statutory: Paid by, name and report field are saved per version.** You change them in "Change from a date…", with a warning when Paid by changes. The old "locked after first use" rule is gone.
> 8. **Cancellation Compensation follows spec §6.6.** Its notice windows and the Piece Rate one-day wage are dated settings in **Payroll Settings → Cancellation**. New §4.7 explains the whole flow.
> 9. **System design and scalability** are written down in §8.2 and §8.3.
>
> *(Round 5: §18 A–R are approved now, and AA–AC are decided.)* §18 **S–Z** were decided in round 4. Three new worked examples are in §6 (Examples 12–14), plus the cancellation examples in §4.7. §17 still waits for the CA.

> **Changes after review round 1 (19 Dec 2026)**
>
> 1. **No "Type" dropdown.** Every Pay Structure gets **built-in** components: Basic Pay, Statutory Bonus, Earned Leave, Overtime Pay, Night Allowance, Week-off Work Pay, Festival Pay and Cancellation Compensation (round 2 added Balance of Pay Rate). You can rename them and change their numbers, but you can't add them twice. **+ Add** in any section makes a **plain** component: an Allowance, an Other Benefit or an **Other Extra Pay**. Extra Pay now has + Add too.
> 2. ~~"Balance of Pay Rate" is a method.~~ *Replaced in round 2: it is a built-in now.*
> 3. **"Of which components?" lists only valid choices**, meaning components that are worked out before. Every value box shows its unit, and allowances can be reordered with ↑ ↓.
> 4. **Basic Pay and the balance can't be made inactive.**
> 5. **Names are saved per version.** Components are linked by id, so a rename never breaks a base, a lock or a report. A different component can't reuse an old name.
> 6. **Statutory rows.** Inside "Change from a date…" you can switch a row off (or back on) and add a row, with safety checks. A new category can have several rows.
> 7. **Month days is one setting** (Calendar, or Fixed N days). The salary minimum-wage check days moved to Legal limits with a clearer name.

---

## How to read this document

| Part | For whom | What it covers |
|---|---|---|
| **A. What and how** | You, the PO, the CA | The idea, the four screens, how money is worked out, worked examples |
| **B. How we build it** | Developers | Code folders, tables, APIs, migrations, tests, phases |
| **C. Open points** | You, the PO, the CA | What the CA or lawyer must confirm, my assumptions, risks |

**Contents**

- Part A: [1. The idea in one page](#1-the-idea-in-one-page) · [2. Decisions already agreed](#2-decisions-already-agreed) · [3. Words used](#3-words-used-in-this-plan) · [4. The screens](#4-the-screens) · [5. How one credit is worked out](#5-how-one-credit-is-worked-out-the-engine) · [6. Worked examples](#6-worked-examples) · [7. Locked or follows the date](#7-locked-or-follows-the-date)
- Part B: [8. Code folders and system design](#8-code-folders-and-system-design) · [9. Database](#9-database) · [10. APIs](#10-apis) · [11. Validation rules](#11-validation-rules) · [12. Changes in vacancy and attendance](#12-changes-in-vacancy-and-attendance) · [13. Remove, replace, keep](#13-what-gets-removed-replaced-or-kept) · [14. Migration plan](#14-migration-plan) · [15. Testing plan](#15-testing-plan) · [16. Phases](#16-phases)
- Part C: [17. CA and lawyer must confirm](#17-ca-and-lawyer-must-confirm) · [18. Decisions made while writing](#18-decisions) · [19. Risks](#19-risks) · [20. Frontend impact](#20-frontend-impact)

---

# Part A: What and how

## 1. The idea in one page

**The problem today.** Many payroll rules are written inside the Java code:

- HRA is always 50% of Basic. Conveyance is always "the rest".
- PF, ESIC and Gratuity are always worked out on Basic only.
- Bonus %, EL, overtime and night allowance are fixed columns on the vacancy.
- Adding a new pay component, or changing which components count for PF, needs a developer.

**The new idea (like Zoho Payroll).** The admin sets up payroll on screens. The engine only follows what the screens say. No statutory or business number lives in code (spec §0.2).

There is a new admin menu, **Payroll Setup**, with four screens:

| Screen | What it holds | Who can change it |
|---|---|---|
| **Pay Structures** | How each vacancy type's pay rate is split, and what is added on top | Super Admin |
| **Statutory Components** | One global copy of the law: EPF, ESIC, Gratuity | Super Admin |
| **Deduction Types** | Food, Accommodation, Travel, Custom… a list you can grow | Admin with permission |
| **Payroll Settings** | Month days, working hours, legal limits, deduction walls… | Super Admin *(my suggestion, see §18)* |

**Two simple rules decide which version of a rule is used:**

1. **Pay design is locked per vacancy.** When a vacancy is published, it is locked to the Pay Structure version in force that day. It is also locked to the values the company chose: bonus %, EL days, overtime terms and night allowance. Later edits to the Pay Structure do not change running vacancies. Only Super Admin can move a vacancy to a newer version.
2. **Law and settings follow the date.** Statutory rates, minimum wage and Payroll Settings come from the version in force **on the date of work**. A law change from 1 April applies to everyone from 1 April.

**Every payroll credit saves which versions it used.** That means any amount can be explained later.

**This redesign also fixes these problems:**

- **Salary week-off bug.** A ₹20,000 salary pays only ₹17,419.35 in a 31-day month with 4 week-offs, because week-off days get no credit. After the fix it pays ₹20,000.
- **Piece-rate top-up.** Piece rate is always topped up to minimum wage today, but the spec says no top-up (§8). It becomes a switch, default **Off**.
- **Cost preview.** The vacancy cost preview and payroll use two different calculations, so they can disagree. Both will use one engine.
- **Night window.** The night-shift window (22:00–06:00) is hardcoded. It becomes a setting.

**Why this design is safe:**

- **One engine.** Try it, the vacancy cost preview and real payroll all run the same calculation code, so a preview always equals real payroll.
- **No edits after use.** Nothing is edited after it has been used. Changes are new versions from a date.
- **No recomputing.** A saved credit is never recomputed. A fix is a new "correction" credit (§3.3, §9.5).

---

## 2. Decisions already agreed

These are the decisions we agreed in our discussion. They are listed so you can check that nothing was lost.

| # | Decision |
|---|---|
| D1 | Pay Structures are **per vacancy type**: Salary, Daily, Hourly, Piece Rate. Later we can add one per company or per vacancy. The engine looks for vacancy → company → vacancy type, so a later scope only adds rows. |
| D2 | Admin menu **Payroll Setup** with 4 screens. Only Super Admin can change Pay Structures and Statutory Components. |
| D3 | **One Pay Structure page** has 3 sections on the same page, with no tabs inside tabs. It also has: tick columns (EPF / ESIC / Gratuity / Counts as wages), Try it, a version bar, "Copy from another vacancy type", a statutory switch row, and every formula shown in words. |
| D4 | *(updated in rounds 1 and 2)* Each section has a **"+ Add"** button, and it always makes that section's **plain** component: Allowance (Pay Rate Breakup), Other Benefit (Benefits) or Other Extra Pay (Extra Pay). There is **no Type dropdown**. The system creates the **9 built-in** components once in every Pay Structure (8 for Piece Rate, which has no Overtime): Basic Pay, **Balance of Pay Rate**, Statutory Bonus, Earned Leave, Overtime Pay, Night Allowance, Week-off Work Pay, Festival Pay and Cancellation Compensation. You can rename and edit them, but never add them twice. A component's section and kind never change. To retire a component, make it **Inactive**. Basic Pay and Balance of Pay Rate are the exceptions: they are always active. |
| D5 | *(updated in round 2)* **Pay Rate Breakup.** The built-in Basic Pay, any number of plain Allowances, and the built-in **Balance of Pay Rate**. Always inside the pay rate, and only the admin can change it. **% only**: Basic uses % of Pay Rate; an Allowance uses % of Pay Rate or % of Other Components. Balance of Pay Rate has no method and no value: it takes whatever is left, so the parts always add up to the rate. It is always last and always active (seed name "Conveyance Allowance"). Everything inside the rate must pass the **100% check** (D23). |
| D6 | *(updated in round 2)* **Benefits.** The built-in Statutory Bonus and Earned Leave, plus any number of plain Other Benefits. **Included** (inside the pay rate) or **Not included** (on top) is the admin's choice per vacancy type. A new benefit starts as Not included. Seeds: Daily/Hourly/Piece inside, Salary on top. The company changes **only the amount**, inside the admin's lower–upper limit. Lower = upper means the value is fixed. **An Included benefit uses % only.** Methods per component are in §4.1: Statutory Bonus = % of Other Components (plus an **"Apply the government ceiling" tick**); Earned Leave = % of Other Components or Days of Pay; Other Benefit = %, Days of Pay or Flat Amount. **"Of which components?"**: an Included benefit may use every Breakup row except the balance, plus Extra Pay; a Not-included benefit may also use the balance. |
| D7 | *(updated in round 2)* **Extra Pay.** The built-in Overtime Pay (not for Piece Rate), Night Allowance, Week-off Work Pay, Festival Pay and Cancellation Compensation, plus any number of plain **Other Extra Pay** items. Always on top. The company sets values inside the limits. Every Extra Pay item is paid **when an event happens**. A plain item picks its event under **"Paid when"** from a fixed list, and the unit comes with the event: every worked shift (₹ per shift), night shift (₹ per night shift), week-off worked (₹ per week-off day), festival worked (₹ per festival day). A built-in's event is fixed: Overtime = approved overtime hours, Night Allowance = night shift, Week-off Work Pay = week-off worked, Festival Pay = festival worked, Cancellation Compensation = a late cancel. Methods are in §4.1. Cancellation Compensation has no method or value: its numbers live in Payroll Settings (D24). |
| D8 | *(updated 19 Dec)* The **section** decides where the money sits and who can change it. A **built-in** brings its legal rule, shown as a "Built-in" badge and a one-line note. A plain component has no special rule. Ticks work the same on every row. One `pay_component` table holds each component's identity: section, kind and the built-in flag. |
| D9 | **Statutory has one global copy** (confirmed by the PO). Rows are flat and grouped by category. Each category has **one base**: the ticked components plus the 50% add-back. Each row is **Paid by** Worker or Company. There is no "included" toggle on statutory. Rules are split into category rules and row rules. EPS-at-58 is a row rule. "Change from a date" creates a new version of the whole category. *(Updated 19 Dec)* Inside it you can also **switch a row off or back on** and **add a row**. *(Round 2)* A row's **name, Paid by and report field are saved per version** too, so they can change from a date; a change of Paid by shows a warning and its effect in the impact preview. Category on/off per vacancy type lives in the Pay Structure version. A new category starts **OFF** everywhere and can be created with several rows. |
| D10 | **Money flow.** The company pays ATW the full amount, including the worker's own PF/ESIC, because that sits inside the worker's gross. ATW deducts the worker's share from the payout and deposits both shares. |
| D11 | **Locked at publish** (spec §6.4): the Pay Structure version and the company's values. Pay rate: increase only after the first applicant, and workers are notified. Only Super Admin can break a lock: the reason is mandatory, the change is audited, and workers are notified. The **move tool** moves one vacancy, or all running vacancies of a type, to a newer version from a chosen future date, after an impact preview. |
| D12 | **Follow the date** (spec §0.2) for statutory rows and rates, minimum wage and Payroll Settings. Guard rails: future dates only (the Month days setting changes only from the 1st), an impact preview, a notice to companies, a late government notice becomes an arrears credit in the current month, and closed months are never recomputed. Business ranges live in the Pay Structure (locked). The legal limits behind them are dated settings. |
| D13 | *(updated 19 Dec)* Names are unique, ignoring capital letters and extra spaces. Pay Structure component names are **saved per version**: a rename shows from the new version, and old payslips keep the old name. A different component of the same structure can never reuse a name. Nothing in payroll setup is deleted, only made Inactive. |
| D14 | *(updated 19 Dec)* **Month days** is **one setting**: Calendar (28–31) or Fixed N days. N is 20 to 31 and is used only when Fixed is picked. It is one choice for the whole system, and it changes only from the 1st of a month. The salary formula includes the week-off fix. Fixed adds a month-end adjustment line. The separate "salary minimum-wage check: days" (26) is a legal limit, used only at publish. |
| D15 | A salary **EL leave day** is paid from the EL fund and is not billed as salary again. |
| D16 | If the **minimum wage rises above a running vacancy's rate**, the system tops the worker up automatically, bills the company and sends an alert. Piece Rate is the exception: the switch exists but is Off by default (spec §8). |
| D17 | Statutory version 1 covers EPF, ESIC and Gratuity. PT/LWF come later and will need a "calculation method" field (slabs). |
| D18 | **Deduction types** become a list in the database, so adding one needs no code change. |
| D19 | A clean start for old payroll **test** data is approved in principle. Nothing is deleted without your OK at that moment. *(19 Dec, §18 AD: old code and tables are deleted step by step; the clean start of old credit data comes with step 1f, and that step's report names it before the commit.)* |
| D20 | One payroll module with **feature folders**. |
| D21 | No fixed launch date. We build in phases. |
| D22 | Zoho's pro-rata and taxable flags come later. |
| D23 | *(round 2)* **The 100% check.** For every Breakup row except the balance: its % × (1 + the % of the Included benefits worked out on it). The total must be **100% or less**; the balance gets the rest. Each Included benefit counts at its **upper limit**, so no company choice can ever overflow the rate. A live bar shows "Used X% · balance gets Y%". Over 100% blocks Save and Activate. Payroll itself uses the company's real value. |
| D24 | *(round 3)* **Cancellation Compensation** (spec §6.6): % of each booked worker's one-day wage, by the hours left before that day's shift. *(Round 5: only the first removed day is charged, §18 AC.)* The windows (0% / 25% / 50% / 100%) and the Piece Rate one-day wage are **dated settings in Payroll Settings → Cancellation**, not values inside a Pay Structure. It is compensation, not wages, and reaches workers only after the company pays. Full flow in §4.7. |
| D25 | *(round 2)* **One rule checker.** The same rules run on every Save, Copy, Activate and in Try it, on the server. The screens get the rules from a "form rules" API (§10), so the browser and the server can never disagree. |
| D26 | *(round 3)* **Built for scale.** Immutable versions are cached, the calculator is a pure function, credits are idempotent, running totals are locked rows, and the app stays stateless for Azure Container Apps. Details in §8.3. *(Round 5: the version cache waits with the other scale work, §18 AA. Until then a credit reads its version with one query by id.)* |

---

## 3. Words used in this plan

| Word | Meaning |
|---|---|
| **Pay rate** | What the company quotes: per hour, per day, per piece, or per month (salary). |
| **Pay Structure** | The admin's recipe for one vacancy type. It says how the pay rate is split and what is added on top. |
| **Version** | A saved copy of a Pay Structure or a statutory category. It is never edited after it is activated. |
| **Draft** | The one version you are still editing. It does nothing until you **Activate** it from a date. |
| **Component** | One line in a Pay Structure, e.g. Basic Pay, HRA, Bonus. |
| **Section** | Where a component sits: Pay Rate Breakup, Benefits or Extra Pay. |
| **Built-in component** | One of the 9 components the system creates once in every Pay Structure: Basic Pay, Balance of Pay Rate, Statutory Bonus, Earned Leave, Overtime Pay, Night Allowance, Week-off Work Pay, Festival Pay and Cancellation Compensation (Piece Rate has no Overtime, so 8). Each one brings a rule. You can rename it and change its numbers, but you can't add a second one. |
| **Plain component** | A component you add with **+ Add**: an Allowance, an Other Benefit or an Other Extra Pay. It has no special legal rules. |
| **Balance of Pay Rate** | The built-in last row of the Pay Rate Breakup. It takes whatever is left of the pay rate, so the parts always add up to the rate. No method, no value; always last and active. It starts with the name "Conveyance Allowance". |
| **Method** | How the amount is worked out, e.g. "% of Pay Rate". |
| **Upper limit** | The highest value a company may pick for a benefit or extra pay. The 100% check counts Included benefits at their upper limit. |
| **Event / Paid when** | Something the system detects that triggers an Extra Pay item: a worked shift, a night shift, a week-off worked, a festival worked, approved overtime hours, or a late cancel. Each event has its unit (₹ per shift, ₹ per week-off day, …). |
| **Inside / On top** | Inside means the amount is carved out of the pay rate. On top means it is added over the pay rate. |
| **Statutory category** | A group of legal contributions: EPF, ESIC, Gratuity. |
| **Statutory row** | One contribution inside a category, e.g. Employee PF 12%. |
| **Base** | The amount a statutory percentage is applied to: the ticked components, plus the add-back. |
| **Counts as wages** | A tick that says a component is "wages" for the 50% rule. |
| **50% rule / add-back** | If the non-wage parts are more than half of the total pay, the extra is added back to the statutory base (§2.4). |
| **Credit** | One payroll entry: a day, an overtime, a festival, a trial day or a correction. |
| **Running total** | What a worker has already contributed this month, across all companies. Used for caps. |
| **Effective date** | The date a new version starts. |
| **Lock** | A vacancy keeps its pay design even when the Pay Structure changes. |
| **Impact preview** | Before a change: "this many vacancies, workers and companies are affected, and money changes by this much". |
| **Arrears / correction** | A new credit that fixes a past difference. Old credits are never changed. |

---

## 4. The screens

### 4.1 Pay Structures

**Layout** (see the mockup for the clickable version):

```
Payroll Setup › Pay Structures                                         (only Super Admin can change)
[ Salary ] [ Daily ] [ Hourly ] [ Piece Rate ]

Version:  v2 · DRAFT   |   v1 · ACTIVE since 01-Jan-2026      [History] [Copy from another type] [Activate…]

Statutory that applies to Daily workers:   [✓] EPF   [✓] ESIC   [✓] Gratuity

[Built-in] = created by the system once in every Pay Structure (9 of them), with a rule. "+ Add" makes a plain component.

1) PAY RATE BREAKUP: splits the pay rate. Always inside, % only. Only admin can change.    [+ Add allowance]
   ███████████████████████████░░░░░░  Used 81.665% · balance gets 18.335% (Conveyance Allowance)
   Component                                  How it is worked out                         EPF ESIC Grat Wages
   Basic Pay [Built-in]                       50% of Pay Rate, never below minimum wage     ✓   ✓    ✓    ✓
   House Rent Allowance                 ↑ ↓   50% of Basic Pay, limited to what is left
   Conveyance Allowance [Built-in]            Whatever is left of the Pay Rate (always last)

2) BENEFITS: inside the pay rate (% only) or on top. Company may change only the amount.   [+ Add benefit]
   Bonus [Built-in]          8.33% of Basic (inside) + 8.33% of Week-off Work + Festival (on top)   Inside  8.33% (fixed)
   Earned Leave [Built-in]   5% of Basic Pay                                                         Inside  5% (fixed)

3) EXTRA PAY: paid when an event happens. Always on top. Company chooses inside the limits. [+ Add extra pay]
   Overtime Pay [Built-in]        2 × hourly rate of Basic Pay, per overtime hour          1× – 3×
   Night Allowance [Built-in]     ₹0 per night shift                                        ₹0 (fixed), per night shift
   Week-off Work Pay [Built-in]   1 × day pay, per week-off day                             1× (fixed)
   …

Statutory in words:  Employee PF 12% (Worker) … all on: Basic Pay + Week-off Work Pay + Festival Pay (+ 50% add-back)

[ Try it ]  Pay rate ₹ 1,000 per day … → every line, worker's net, company's cost, and "Paid per event"
```

#### The three sections

| Section | Where the money sits | Can the company change it? | Built-in components | "+ Add" makes |
|---|---|---|---|---|
| **Pay Rate Breakup** | Always **inside** the pay rate. % only | No, admin only | Basic Pay, Balance of Pay Rate | Allowance |
| **Benefits** | **Inside** (Included, % only) or **on top** (Not included); the admin chooses per type | Only the amount, inside the admin's limits | Statutory Bonus, Earned Leave | Other Benefit |
| **Extra Pay** | Always **on top**, paid per event | Yes, inside the admin's limits | Overtime Pay (not for Piece Rate), Night Allowance, Week-off Work Pay, Festival Pay, Cancellation Compensation | Other Extra Pay |

#### Methods per component *(round 2)*

The rule behind this table: **inside the pay rate, only %**. Then the whole inside can be checked against 100% before any money is paid (see "The 100% check" below). Flat Amount and Days of Pay are allowed only where the money is on top.

| Component | Section | Methods it may use |
|---|---|---|
| Basic Pay | Breakup | % of Pay Rate |
| Allowance | Breakup | % of Pay Rate, % of Other Components |
| Balance of Pay Rate | Breakup | None: it takes whatever is left |
| Statutory Bonus | Benefits | % of Other Components, plus the **"Apply the government ceiling"** tick |
| Earned Leave | Benefits | % of Other Components; Days of Pay only when Not included |
| Other Benefit | Benefits | % of Other Components; Days of Pay and Flat Amount only when Not included |
| Overtime Pay | Extra Pay | Multiple of Rate |
| Night Allowance | Extra Pay | Flat Amount, Multiple of Rate |
| Week-off Work Pay | Extra Pay | Multiple of Rate, Flat Amount |
| Festival Pay | Extra Pay | Multiple of Rate |
| Cancellation Compensation | Extra Pay | None here: its numbers live in Payroll Settings → Cancellation (§4.7) |
| Other Extra Pay | Extra Pay | Flat Amount, % of Other Components |

When you switch a benefit to **Included**, the method list shows only % of Other Components at once. The server refuses any other method there too.

#### Calculation methods, in words

| Method | Meaning | Example |
|---|---|---|
| % of Pay Rate | A percent of the rate | Basic Pay = 50% of Pay Rate |
| % of Other Components | A percent of the components you tick | HRA = 50% of Basic Pay |
| Flat Amount | Fixed rupees. The unit is **fixed by where the component sits**, never typed: Extra Pay → per its event (₹ per shift, per night shift, per week-off day, per festival day); a Not-included Other Benefit → the pay rate's own unit (Salary per month, Daily per day, Hourly per hour, Piece Rate per piece) | Night Allowance ₹100 per night shift; Tool Benefit ₹2 per hour |
| Days of Pay | N days of pay per month | EL = 1.25 days × (salary ÷ days in month) |
| Multiple of Rate | N × the hourly or daily rate of the components you choose | Overtime = 2 × hourly Basic; Week-off Work Pay = 1 × day pay |

#### The 100% check *(round 2)*

Everything inside the rate is a %, so the screen can check it before any money is paid:

> **Used** = for each Breakup row except the balance: its % × (1 + the % of the Included benefits worked out on it).
> The balance gets 100% − Used. **Used must be 100% or less.**

- Each Included benefit counts at its **upper limit**, the most a company could pick, so no company choice can ever push the inside over the rate. Payroll itself uses the company's real value, and whatever that leaves goes to the balance.
- A "% of Other Components" row counts as its share of the rate: HRA = 50% of Basic 50% = 25%.
- **Example (the seeds):** Basic 50% × (1 + 8.33% + 5%) + HRA 25% = **81.665% used**, so the balance gets **18.335%**. On an Hourly ₹100 rate that is Conveyance ₹18.335, exactly spec §2.1.
- A bar under the Pay Rate Breakup shows "**Used 81.665% · balance gets 18.335% (Conveyance Allowance)**", with each row's share. The edit dialog shows the same bar live as you type, for the version as it would be after Save.
- Over 100%, the bar turns red, and Save, switching a row back on, and Activate are all blocked, with the reason. Example: a new 30% allowance on the seeds makes 111.665% and is refused; 15% fits (96.665%, balance 3.335%).
- Raising Bonus's upper limit to 20% makes the check 87.5% (Basic 50% × 1.25 + HRA 25%), but a company still paying 8.33% leaves the balance at ₹18.335 on ₹100.

#### Built-in components and their rules

The system creates these once in every Pay Structure (Piece Rate has no Overtime Pay, spec §3.6). Each one brings a rule from the law or the spec. The rule is built into the engine because it is a rule, not a number. The numbers stay on screens.

On the screen, each built-in shows a **Built-in** badge and its rule in one line. You can rename a built-in and change its numbers, but you can't add a second one or change what it is. Basic Pay and Balance of Pay Rate are always active. The others can be made inactive; for Bonus and EL, Activate warns you, because the law may still require them. *(22 Dec, §18 AJ-4: replaced. Statutory Bonus and Earned Leave are always active too, like Basic Pay and the balance; an inactive Bonus or EL, possible only in a draft started from a version made before step 1g, blocks Activate until it is switched back on.)*

| Built-in | Its rule |
|---|---|
| Basic Pay | Never below the minimum-wage floor (§2.1, §2.3). On a low-earning day it shrinks so that Basic + the Included benefits on it fit inside the earning (§2.2). % of Pay Rate only. **Always active.** |
| Balance of Pay Rate | Takes whatever is left of the pay rate after Basic, the allowances and the Included benefits, so the parts always add up to the rate. No method, no value. **Always last, always active.** It starts with the name "Conveyance Allowance"; rename it if you like (for example "Special Allowance"). |
| Statutory Bonus | The company value can never go below the legal minimum, a dated setting (§2.3 "red popup"). Tick **"Apply the government ceiling"** to cap its base at max(₹7,000, minimum wage × days in month) (§3.6). The ₹7,000 is the dated setting "Bonus base ceiling". **Always active** (since 22 Dec, §18 AJ-4). |
| Earned Leave | Can't go below the EL floor (a dated setting). A salary EL leave day is paid from the EL fund (§7.8). **Always active** (since 22 Dec, §18 AJ-4). |
| Overtime Pay | Paid per approved overtime hour. Approval is **Auto** by default (credited at check-out); the company may switch to **Manual** (credited when it approves). That setting already exists today. *(Round 5)* **You set the base** with tick boxes (seed: Basic Pay only), and it is used for every vacancy. The company picks only the multiplier and the "starts after" hours. Below the legal minimum multiplier the company sees a **warning** (§2.5). No statutory on overtime unless you tick it. |
| Night Allowance | Paid per night shift: a shift that touches the night window, which is a setting (§6.3). |
| Week-off Work Pay | Paid per week-off day worked, on top of that day's pay. Only when the vacancy has week-off days: Salary always; Daily, Hourly and Piece Rate only if the vacancy sets them (§6.4; the vacancy already stores its week-off days). Approval is Auto or Manual, like overtime (exists today). |
| Festival Pay | Paid per festival day worked. The multiplier comes from the company's festival (§7.7) and must be inside your limits. A salary worker gets 2 days in total if they work, never 3. |
| Cancellation Compensation | **Not wages**: no deductions and no statutory, and it is never part of a base (its ticks are locked off). Its windows and the Piece Rate one-day wage live in Payroll Settings → Cancellation and follow the date. It reaches workers only after the company pays (§6.6). Full flow in §4.7. |

**Plain components** (made with **+ Add**) have no special legal rules:

| Plain component | Section | Notes |
|---|---|---|
| Allowance | Pay Rate Breakup | % only. Limited to what is left, in display order (§2.1 "limited to what remains"). Reorder with ↑ ↓. |
| Other Benefit | Benefits | Included (% only) or Not included (%, Days of Pay, or a Flat Amount in the pay rate's unit). |
| Other Extra Pay | Extra Pay | Paid on an event picked under **"Paid when"** from a fixed list: every worked shift, night shift, week-off worked, festival worked. The unit comes with the event. A brand-new kind of event needs a small code change *(§18 Q, decided: keep the fixed list)*. If a built-in already pays on the same event, the dialog says so, for example: "Night Allowance already pays on night shift. Use this item only for a second, separate amount, for example a night meal of ₹30." |

#### Tick columns

- **EPF / ESIC / Gratuity tick:** this component is part of that category's **base**. There is one base per category, and every row in the category uses it.
- **Counts as wages tick:** used by the 50% rule (§2.4).
- A new statutory category appears as a new column, unticked on every row (§3.1).
- If a category is switched off for this vacancy type, its column is greyed out.

#### Adding or editing a component

1. Click **+ Add allowance**, **+ Add benefit** or **+ Add extra pay** in a section. You never pick a type: the button makes that section's plain component. To change a built-in, click **Edit** on its row.
2. **Method:** only the methods allowed for that component, and for where it sits, appear (table above). The list changes at once when you switch a benefit between Included and Not included.
3. Only the fields that apply are shown. Every value and limit box shows its **unit**: %, ₹ per …, days a month, or ×.

| Field | Shown when |
|---|---|
| Name, payslip name | Always. The name must be unique in this structure, and it can't be a name that another component had in any version |
| Paid when | Other Extra Pay: a fixed list, each event with its unit, e.g. "Night shift (₹ per night shift)". Built-in Extra Pay: shown read-only ("fixed for this built-in") |
| Inside / On top | Benefits only: "Included (inside the pay rate, % only)" or "Not included (on top)" |
| Method, and Value (Breakup) or Default (Benefits, Extra Pay) | Always, except Balance of Pay Rate and Cancellation Compensation, which have neither |
| "Apply the government ceiling" tick | Statutory Bonus only |
| "Of which components?" (tick list) | % of Other Components, Multiple of Rate. *(Round 5)* This is also **Overtime's one base**: the hourly rate is worked out on the total of the ticked rows |
| Company limits (lower, upper) | Benefits and Extra Pay, in the same unit as the default (not Cancellation Compensation) |
| "Starts after" hours (lower, default, upper) | Overtime Pay only |
| EPF / ESIC / Gratuity ticks, Counts as wages | Always. Locked off for Cancellation Compensation ("compensation is not wages", §6.6) |
| Live 100% bar ("Inside the pay rate after this change") | Pay Rate Breakup and Benefits |
| Read-only notice windows, with a link to Payroll Settings | Cancellation Compensation only |

**"Of which components?" shows only valid choices.** A component may only use components that are worked out **before** it (§5), so the list offers only those:

| Component | Offered in its list |
|---|---|
| Allowance | Basic Pay + the allowances above it. Never itself, and never the balance, because the balance is worked out last |
| Included Benefit | Every Breakup row **except the balance** + Extra Pay items. The part on Extra Pay is paid **on top** (§18 F), and the screen says so. *Why not the balance:* an Included benefit sits inside the rate, so the balance waits for the benefit; if the benefit also waited for the balance, they would wait for each other forever |
| Not-included Benefit | Every Breakup row (**the balance too**) + Extra Pay items |
| Extra Pay | Every Breakup row (the balance too) |
| Overtime base *(round 5: one list)* | Every Breakup row (the balance too) |

Cancellation Compensation is never offered, because it is not wages. A saved base may hold something that is no longer allowed, for example after a reorder or a switch to Included. Then the form warns that saving will remove it, and Activate blocks until it is fixed.

**An empty base is never saved** *(round 5)*. Save refuses a base with nothing ticked, and Activate checks it again (§11 rule 11). This matters most for Overtime: with no base, every overtime hour would pay ₹0 and nobody would notice. A ticked row that is later made inactive counts as ₹0, with a warning. Basic Pay can never be made inactive, so a base that holds Basic Pay never drops to ₹0.

**New-allowance warning** *(round 4, §18 Z)*. A new allowance takes its % from the balance. So if a base list holds the balance but **not** the new allowance, that pay goes **down**. This can happen with the Week-off and Festival day pay, or with Overtime if you tick the balance into its base. Example: a 5% Shift Allowance on Daily ₹1,000 drops the week-off day pay from ₹933.35 to ₹883.35. The system warns in three places:

- on the allowance's row: "⚠️ Not in the base of Week-off Work Pay, Festival Pay, so that pay goes down. Tick it there if it should count.";
- in the message right after Save;
- in the Activate checks.

It is a **warning, never a block**, because leaving an allowance out of a base can be a deliberate choice. Bases that don't hold the balance (e.g. the seed Overtime base, Basic Pay only) are not affected, so they get no warning. The seeds have no warning.

**Reorder.** Allowances have ↑ ↓ buttons. Basic Pay always stays first, and the balance always stays last. A move is refused if it would put an allowance above a component it uses.

**Names are saved per version.** A rename is stored in the new version only. The screen, Try it and payslips for credits in that version show the new name. Older versions and their payslips keep the old one. Behind the scenes everything links by component id, never by name, so bases, company values, locks and reports never break.

#### Version bar: Draft → Activate

- You always edit a **Draft**. A structure has at most one Draft.
- **Activate** asks for an effective date (today or later), then runs these checks:
  - Basic Pay and Balance of Pay Rate are there and active, and the balance is last;
  - each built-in appears once;
  - every method is allowed where it sits (inside the rate: % only);
  - every "Of which components?" list uses only components worked out before it;
  - **the 100% check passes** (inside the rate ≤ 100%, Included benefits at their upper limit);
  - no line goes below 0 at sample pay rates;
  - company limits are inside the legal limits: a block for bonus or EL below the minimum, a warning for overtime below 2×, and a warning if Bonus or Earned Leave is inactive *(22 Dec, §18 AJ-4: replaced: an inactive Bonus or EL is now a block)*;
  - *(round 4)* a **warning** for every allowance that is missing from a base holding the balance (the new-allowance warning above);
  - names are unique.
- After activation the version is **read-only forever**.
- Vacancies published on or after the effective date get the new version. **Running vacancies keep their version** (D11). To move them, use the move tool (§4.5).
- **History** lists every version: who activated it, when, from which date, and the note.

#### Copy from another vacancy type

This copies every component and its settings from another type's active version into this type's Draft, replacing the Draft. It is useful when Hourly should start the same as Daily.

Components keep **this** type's identity: built-ins match by kind, and plain components match by name. That way company values and reports stay linked. Overtime Pay is never copied into Piece Rate (spec §3.6). If this type has a built-in that the source lacks, it is kept. *(§18 R)* After the copy the rule checker runs at once; if anything breaks a rule, the message says so and Activate lists it.

#### Try it

You type a sample, and the panel shows every line with its formula in words, the worker's net and the company's cost. The sample includes:
- the pay rate, and hours, units or days in month;
- a sample minimum wage;
- the worker's age;
- ESIC eligible yes/no;
- "Employee PF already deducted this month";
- night shift yes/no;
- the company's choices.

For Salary it also asks for the worked shifts in the month (default 26). That number is used only by Extra Pay paid per shift.

The sample includes the Extra Pay paid on **every worked shift** or a **night shift**. Week-off work, festival work, overtime and cancellations are their own credits (§3.3), so a **"Paid per event"** table under the result shows what each Extra Pay item pays for one such event, with the same engine numbers. Example (Daily ₹1,000): Week-off Work Pay ₹933.35 per week-off day, Festival Pay ₹933.35 per festival day (on top of that day's pay), Overtime ₹125.00 per overtime hour. Try it runs the **real engine**, so what you see is what payroll will pay.

#### Starting data (seeded from the spec, the CA must confirm the ticks)

**Daily / Hourly / Piece Rate** (the same seeds; Piece Rate has no Overtime, spec §3.6):

| Section | Component | Kind | How it is worked out | Inside / On top | Company limits | EPF | ESIC | Grat. | Wages |
|---|---|---|---|---|---|:-:|:-:|:-:|:-:|
| Breakup | Basic Pay | Built-in | 50% of Pay Rate, never below minimum wage for the hours | inside | admin only | ✓ | ✓ | ✓ | ✓ |
| Breakup | House Rent Allowance | Allowance | 50% of Basic Pay, limited to what is left | inside | admin only | | | | |
| Breakup | Conveyance Allowance | Built-in (Balance of Pay Rate) | Whatever is left of the Pay Rate (always last) | inside | admin only | | | | |
| Benefits | Bonus | Built-in (Statutory Bonus) | 8.33% of Basic Pay (inside) + 8.33% of Week-off Work Pay + Festival Pay (on top, §18 F) | **Inside** | 8.33% fixed | | | | |
| Benefits | Earned Leave | Built-in | 5% of Basic Pay | **Inside** | 5% fixed | | | | |
| Extra | Overtime Pay | Built-in | 2 × hourly rate of **Basic Pay**, per overtime hour, starts after 1 hour. *(Round 5: one base, ticked by the admin, the same for every vacancy. The spec's "Basic only" choice is the seed; the admin may tick more rows, e.g. HRA and Conveyance for a "wages" base)* | on top | 1×–3× *(placeholder)* | | | | |
| Extra | Night Allowance | Built-in | ₹0 per night shift | on top | ₹0 fixed (hidden, as today) | | | | |
| Extra | Week-off Work Pay | Built-in | 1 × day pay, per week-off day *(placeholder)* | on top | 1× fixed | ✓ | ✓ | ✓ | ✓ |
| Extra | Festival Pay | Built-in | (multiplier − 1) × day pay, per festival day | on top | 1×–3× *(placeholder)* | ✓ | ✓ | ✓ | ✓ |
| Extra | Cancellation Compensation | Built-in | % of each booked worker's one-day wage, by notice window (Payroll Settings → Cancellation, §4.7) | on top | from Settings | | | | |

The 100% check on these seeds: Basic 50% × (1 + 8.33% + 5%) + HRA 25% = 81.665%, so the balance gets 18.335%.

**Salary** (bonus and EL on top, spec §2.3):

| Section | Component | Kind | How it is worked out | Inside / On top | Company limits | EPF | ESIC | Grat. | Wages |
|---|---|---|---|---|---|:-:|:-:|:-:|:-:|
| Breakup | Basic Pay | Built-in | 50% of Pay Rate, never below daily minimum wage × days in month | inside | admin only | ✓ | ✓ | ✓ | ✓ |
| Breakup | House Rent Allowance | Allowance | 50% of Basic Pay, limited to what is left | inside | admin only | | | | |
| Breakup | Conveyance Allowance | Built-in (Balance of Pay Rate) | Whatever is left of the Pay Rate (always last) | inside | admin only | | | | |
| Benefits | Bonus | Built-in (Statutory Bonus) | 8.33% of Basic Pay + Week-off Work Pay + Festival Pay (tick "Apply the government ceiling" to cap the base) | **On top** | 8.33–20% (20 = Bonus Act maximum, CA to confirm) | | | | |
| Benefits | Earned Leave | Built-in | 1.25 days of pay a month (salary ÷ days in month) | **On top** | 1.25–3 days *(placeholder)* | | | | |
| Extra | Overtime Pay | Built-in | 2 × hourly rate of the base, where hourly = (base for the month ÷ days in month) ÷ 8 (§2.5), per overtime hour. Seed base: Basic Pay only, as above | on top | 1×–3× *(placeholder)* | | | | |
| Extra | Night Allowance | Built-in | ₹0 per night shift | on top | ₹0 fixed | | | | |
| Extra | Week-off Work Pay | Built-in | 1 × day pay, per week-off day *(placeholder)* | on top | 1× fixed | ✓ | ✓ | ✓ | ✓ |
| Extra | Festival Pay | Built-in | (multiplier − 1) × day pay, per festival day; the festival day itself is already in the salary | on top | 1×–3× *(placeholder)* | ✓ | ✓ | ✓ | ✓ |
| Extra | Cancellation Compensation | Built-in | % of each booked worker's one-day wage (salary ÷ days in month), by notice window (§4.7) | on top | from Settings | | | | |

Salary has no Included benefits, so its 100% check is Basic 50% + HRA 25% = 75%, and the balance gets 25%.

The statutory switch row starts with EPF ✓, ESIC ✓ and Gratuity ✓ for all four types.

> *Placeholder* means I picked a starting value so the screen works. The PO should set the real business limits, which takes a few clicks on the screen.

---

### 4.2 Statutory Components

There is **one global copy of the law**, with one tab per category: **EPF · ESIC · Gratuity · + New category**.

**Category rules vs row rules**

| Category rules (one per category) | Row rules (one per row) |
|---|---|
| Who is eligible: everyone, or "wages up to a limit" | Rate % |
| Eligibility period: month, or half-year (ESIC: Apr–Sep, Oct–Mar) | Wage ceiling (e.g. ₹15,000) |
| Apply the 50% wage rule: yes / no | Age rule (e.g. EPS: from 58, stop and move the amount to Employer EPF) |
| Caps apply per worker across all companies (§3) | Rounding at month end (default: up to the rupee, §9.1) |
| The **base** = components ticked in this category's column (+ add-back) | **Paid by**: Worker (deducted) or Company (added to the bill) |
| | Report field (where it goes in the ECR / ESIC file) |
| | *(round 2)* The row's **name, Paid by and report field are saved per version**, like the rate |

**Starting data** (effective 01-Jan-2026, the same values as today's seeds):

| Category | Category rules | Row | Paid by | Rate | Wage ceiling | Age rule |
|---|---|---|---|---|---|---|
| **EPF** | Everyone gets PF (§3.2); monthly; 50% rule on | Employee PF | Worker | 12% | ₹15,000 (max ₹1,800/month) | — |
| | | Employer EPF | Company | 3.67% | — | — |
| | | Employer EPS | Company | 8.33% | — | From age 58 (from the 1st of the next month): stop, move the amount to Employer EPF |
| | | EDLI | Company | 0.50% | — | — |
| | | Admin Charges | Company | 0.50% | — | — |
| **ESIC** | Eligible if wages ≤ ₹21,000 a month; decided per half-year, and contributions continue to the period end (§3.2); 50% rule on | Employee ESIC | Worker | 0.75% | — | — |
| | | Employer ESIC | Company | 3.25% | — | — |
| **Gratuity** | Everyone (payout eligibility is a fund rule, §11); 50% rule on | Gratuity | Company | 4.81% | — | — |

**When does a category apply to a credit?** All four must be true:

1. The category is active in the law on that date.
2. It is switched on in the vacancy's Pay Structure version.
3. It is switched on for the vacancy's designation on that date (today's designation PF/ESIC/Gratuity switches; the
   designation the worker works under).
4. The worker is eligible, e.g. inside the ESIC wage limit for that half-year.

**Change from a date.** This creates a **new version of the whole category**. You get a copy of the current rules and rows, edit what changed, pick the date, write the reason, look at the **impact preview**, then save. Credits from that date use the new version. Credits store which version they used.

- *(updated 19 Dec)* **Switch a row off, or back on, from a date.** Inside "Change from a date…", each row has an Active / Inactive choice. The row stops being charged from that date, and earlier credits keep it. For example, switching off Admin Charges saves the company ₹50 a month on a ₹10,000 base, and the impact preview says so.
- *(updated 19 Dec)* **Add a row from a date.** Use "+ Add row" inside "Change from a date…". You give:
  - the name and who pays it;
  - the rate, and an optional wage ceiling;
  - the rounding;
  - the **report field**, which is required so the ECR / ESIC file stays right;
  - an optional age rule, with the row its amount moves to.

  The new row exists only from the new version.
- *(round 2)* **Change a row's name, Paid by or report field from a date.** They are editable in "Change from a date…" and saved in the new version, so earlier credits, payslips and government files keep the old values. When **Paid by** changes, a warning explains what moves: from that date a Worker row is deducted from the worker's payout, and a Company row is added to the company bill. The impact preview shows the money moving between the two sides. Example: EDLI 0.5% switched from Company to Worker on a ₹10,000 base = worker deduction +₹50, company cost −₹50 a month. *(How the law treats a company paying a worker's share, or the reverse, is on the CA list, §17.)* A renamed row keeps its links: if EPS moves its amount to "Employer EPF" and that row is renamed, the link follows it.
- **Safety checks when saving:**
  - a row can't be switched off while another row moves its amount to it (Employer EPF, while EPS moves there at 58);
  - a category keeps at least one active row (to stop the whole category, use the next point);
  - row names are unique across all categories, and never empty;
  - the report field can't be empty (write "Not in any file" if the row is in no government file);
  - an age rule may move its amount only to a row paid by the same side.
- **Make the whole category inactive from a date.** The button is now called "Make whole category inactive…". The new version says "category not active". This is a change in the law, so it affects everyone.
- **New category:** created with **one or more rows** ("+ Add row"). It starts **OFF in every Pay Structure** and appears as a new unticked column.
- A future change can be cancelled before its date. A change that is already in force can only be replaced by a newer one.

**Money flow** (D10), example Daily ₹1,000:

| | Worker | Company pays ATW | ATW deposits |
|---|---|---|---|
| Employee PF ₹60 | Deducted from the payout | Already inside the ₹1,000 wage | ₹60 |
| Employer PF ₹65 | Not touched | Added on top of the wage | ₹65 |

The worker's own share is **never** subtracted from the company bill.

---

### 4.3 Deduction Types

This is a plain list that replaces today's fixed enum (FOOD, ACCOMMODATION, TRAVEL, CUSTOM).

| Column | Meaning |
|---|---|
| Name | Unique, ignoring capital letters and extra spaces |
| Payslip name | What the worker sees |
| Needs approval | Yes = a **different** admin must approve (today's CUSTOM maker-checker rule) |
| Status | Active / Inactive (never deleted) |

Seeds: Food, Accommodation, Travel (no approval) and Custom (needs approval). How deductions are applied does not change: the per-occurrence amount, recurring or one-time, the minimum-wage wall, the 50% wall and the per-credit breakdown all stay as they are.

---

### 4.4 Payroll Settings

All settings **follow the date**. A change is scheduled from a future date, with a reason and an impact preview.

| Group | Setting | Starting value | Used for | Change rule |
|---|---|---|---|---|
| Month & time | **Month days** *(one setting, updated 19 Dec)* | Calendar (28–31) | One choice: **Calendar** (the real days in each month) or **Fixed N days**. N is 20 to 31, and its box works only when Fixed is picked. It changes only the salary cut for one unpaid absence (salary ÷ M) | Only from the 1st of a month |
| | Normal working-day hours | 8 | Hourly minimum wage, salary hourly rate (§2.5, §3.6) | Future date |
| | Night shift window | 22:00–06:00 | Night Allowance and the transport-safety check (§6.3) | Future date |
| Legal limits | Bonus legal minimum | 8.33% | Blocks a company bonus below it | Future date |
| | Bonus base ceiling | ₹7,000 | The "Apply the government ceiling" tick on Statutory Bonus: the base is capped at max(this, minimum wage × days in month) (§3.6) | Future date |
| | Overtime legal minimum multiplier | 2× | Warning below it | Future date |
| | EL floor (Salary) | 1.25 days a month *(CA)* | Blocks EL below it | Future date |
| | **Salary minimum-wage check: days** *(moved and renamed, 19 Dec)* | 26 | Used only at publish: a monthly salary must be at least the daily minimum wage × this number (₹283 × 26 = ₹7,358 in the example). Payroll does not use it. This is today's `STANDARD_MONTH_DAYS` | Future date |
| Deductions | Maximum total deductions | 50% of the credit's gross | Deduction wall (§9.1 step 3) | Future date |
| | Minimum-wage wall | On | Deductions never take pay below minimum wage | Future date |
| Piece rate | Minimum-wage top-up for Piece Rate | **Off** | Spec §8 | Future date |
| **Cancellation** *(new, round 3)* | **Cancellation Compensation windows** | No applicant or more than 24 h: 0% · within 24 h: 25% · within 12 h: 50% · within 3 h: 100% (spec §6.6) | % of each booked worker's one-day wage, by the hours left before that day's shift start. A cancel uses the version in force when the company **confirms** it. Checks: hours go down from window to window, the % never goes down, each % is 0–100. "Within X h" means X hours or less | Future date |
| | **Piece Rate one-day wage (for cancellation)** | ₹300 per worker per day *(placeholder, the PO sets it)* | Cancellation Compensation for Piece Rate. The other types need no setting: Daily = day rate, Hourly = rate × the shift's paid hours, Salary = salary ÷ days in month | Future date |
| Funds | Bonus & EL payout, Daily / Hourly / Piece | With each credit ("advance bonus") | §9.1 step 5, §11 | Future date |
| | Bonus & EL payout, Salary | Into the Bonus / EL fund | §2.3, §11 | Future date |
| Alerts | Gross pay cap enforcement | Warn | Designation daily cap (exists today) | Future date |
| Attendance & vacancy *(moved, not changed)* | Grace period default / min / max, auto-exit absence days, auto-refill minimum days, trial max days (Salary), trial max hours (others) | Today's values | Attendance and vacancy, as today | Future date |
| | **Earliest check-in** *(new, step 1h-2, V78, `EARLIEST_CHECK_IN_HOURS`)* | 2 hours; a whole number from 0 to 12 | How long before a shift starts its check-in opens (§18 AM-12). It also ends the day before's check-out, never before that day's own shift end (§18 AO-Q1) | Future date |
| | **Forgotten check-out cut-off** *(new, step 1h-2, V78, `FORGOTTEN_CHECKOUT_CUTOFF_HOURS`)* | 4 hours; a whole number from 1 to 12 | How long after the shift end a check-out is still taken; after that the day is flagged as a forgotten check-out (§18 AL-10, AO-Q1) | Future date |
| Billing | GST | 18% | Cost preview, later invoices | Future date |
| | **Billing day** *(new, step 1h-4, `BILLING_DAY`)* | 5 of the month (the spec says the 3rd); a whole number from 2 to 7 *(2 to 28 until step 1i; you capped it at the 7th on 24 Dec until the lawyer answers §17 item 32, §18 AR-24)* | The night (01:00) the system approves the attendance requests still pending from earlier months (§18 AQ-1) and, since step 1i, releases last month's Salary pay if nobody did (§18 AR-8); a month can be fully closed only from its billing day (AR-21). The screen's "used for" text: "On this day of each month (at 01:00) the system approves the attendance requests still pending from earlier months and releases last month's Salary pay if nobody did. A month can be fully closed from its billing day." | Future date |

**What the Month days setting changes.** Only one thing changes: the amount cut for one unpaid salary absence (salary ÷ M). M is the real days in the month with Calendar, or N with Fixed. Everything else uses the real days in the month. That covers the salary day credit, EL value, overtime hourly rate and Basic floor, exactly as the spec writes them (§2.3, §2.5). See Example 4. This setting has nothing to do with the "salary minimum-wage check: days" legal limit, which is used only at publish.

---

### 4.5 The company's vacancy form (pay part)

- The form asks payroll for its **pay options**: every Benefit and Extra Pay component of that vacancy type, with its default, lower and upper limit.
- **Lower ≠ upper:** the company sees the field and can change it.
- **Lower = upper:** the field is hidden and the fixed value is used ("admin floor applies silently", §2.1).
- *(round 5)* **Overtime base:** the company does **not** pick it. The form shows it as a read-only line, e.g. "Overtime base (set by admin): Basic Pay", and the cost box shows the hourly amount the worker will see. "Starts after" hours show only when their lower and upper limits differ. Example (Daily ₹1,000, 2×, base Basic Pay): 500 ÷ 8 × 2 = ₹125.00 an hour. *(Round 4 had a list to pick from; round 5 removed it, §18 AB.)*
- Every ₹ field shows its **fixed unit**, which comes from the event or the pay rate, never from a typed box: "Night Allowance (₹0 – ₹100, per night shift)", "Site Allowance (₹0 – ₹100, per shift)". For Salary, the cost box asks for the expected worked shifts in a month; that number is used only by per-shift Extra Pay.
- *(22 Dec, §18 AJ-1)* **Field Config is deleted.** Lunch, trial and week-off days are always on the form for every type; the payout frequency comes from the type (read-only); the overtime switch shows whenever pay options include Overtime Pay (AJ-5). The round 3 note below is replaced.
- *(round 3, replaced 22 Dec)* **Week-off days.** The vacancy already stores its week-off days (`weekOffDays`), and attendance already uses them to spot week-off work. Spec §6.4: Salary always has the field; for Daily, Hourly and Piece Rate it is a switch in the vacancy form configuration. Week-off Work Pay is paid only when the vacancy has week-off days; otherwise the cost box marks it "not used: this vacancy has no week-off days".
- A **live cost box** updates as the company types, e.g. "₹100 rate ≈ ₹140 total cost" (§2.1). It runs the real engine. Under it, **"Paid per event, on top"** shows what one week-off day or festival day worked adds, e.g. "Week-off Work Pay: ₹933.35 per week-off day".
- **Checks at publish:**
  - minimum-wage hard stop: the rate per payable hour, after removing bonus and EL, against minimum wage ÷ normal hours (§6.3; not for Piece Rate). Note: the spec's own example says a 4-hour ₹200 day gives ₹50/hour, which skips the "after removing bonus and EL" step. With that step it is ₹45.28/hour. It still passes (minimum ₹35.38/hour), but the golden test must expect ₹45.28;
  - bonus below the legal minimum is a **red block** (§2.3);
  - overtime below 2× is a **yellow warning** (§2.5);
  - values outside the limits are blocked;
  - a night shift needs transport safety confirmed (§6.3).
- **At publish** payroll saves the lock: the version in force today, the company's values and a cost quote. The quote also records which law and settings versions it used.
- After the first applicant the rate can only go up, and workers are notified (§6.4, unchanged).

**Super Admin tools** (on the vacancy's "Pay terms" panel):

- **Move to a newer version.** Moves one vacancy, or all running vacancies of a type, from a chosen future date, never back-dated. Shows the impact preview first. Each vacancy gets a new "period" from that date, and old periods stay as history.
- **Break a lock.** Changes one locked value from a future date. The reason is mandatory, the change is audited, and all workers on the vacancy are notified (§6.4).

---

### 4.6 Payslip and invoice

- **Payslip:** one ATW payslip per worker per month (§9.4). Lines use each component's **payslip name from the version the credits used**, because names are saved per version. Lines are grouped by component id, so a renamed component is still one line. If a month mixes two versions, the line shows the newer name. The lines are grouped by section:
  - Pay Rate Breakup;
  - Benefits ("advance bonus" where paid with each credit);
  - Extra Pay;
  - Deductions, each with its reason;
  - Statutory (worker rows);
  - Net;
  - Funds: Bonus, EL and Gratuity accruing.
- **Rounding** happens once at month end per worker, upward (§9.1). It shows as its own small line.
- **Invoice (billing module, later):**
  - vacancy-wise wages, with benefits inside the total (§10.1);
  - a statutory block with Employer EPF (four rows), Employer ESIC and Gratuity;
  - the service fee, then GST.
- Every output (salary sheet, ECR, ESIC file, payslip, invoice) is built from the **same saved lines** (§9).

---

### 4.7 Cancellation Compensation *(new, round 3, spec §6.6)*

**What it is.** When a company cancels or shortens booked days late, each worker booked for the **first removed day** gets compensation for that one day. It is **compensation, not wages**. The spec says "each **applicant's** one-day wage". You decided (round 4, §18 Y) that this means each specific worker booked for that day, and that worker's own one-day wage.

**Only the first removed day counts** *(decided in round 5, §18 AC)*. A worker who hears late about a cancel is left without work for that day. For the later days there is time to find other work, so those days are free. Spec §6.6 counts the hours to each removed day's shift start. With the spec's windows (all 24 h or less) that gives exactly the same amounts, because the next day always starts 24 h later. The two readings differ only if an admin ever sets a window longer than 24 h: then the later days still stay free.

**One day** = one attendance: check-in to check-out, or as the company approves. Its date is the **check-in date**, so a night shift from 22:00 on the 5th to 06:00 on the 6th is the 5th's day. This matches spec §7.8 ("A shift belongs to the date it starts") and §7.9 ("One day = one attendance"). For a cancelled day nobody checks in, so the hours are counted to that day's **planned shift start**.

**How much.** The numbers live in **Payroll Settings → Cancellation** and follow the date. A cancel uses the version in force when the company **confirms** it.

| Hours left before the first removed day's shift start | % of each booked worker's one-day wage |
|---|--:|
| No applicant yet, or more than 24 h | 0% |
| Within 24 h | 25% |
| Within 12 h | 50% |
| Within 3 h | 100% |

"Within X h" means X hours or less, so exactly 12 h left is 50%.

| Vacancy type | One-day wage (what that worker earns for one day of this vacancy) |
|---|---|
| Daily | The day rate |
| Hourly | Rate × the shift's paid hours (check-in to check-out of the planned shift, minus unpaid lunch) |
| Salary | Salary ÷ days in that month |
| Piece Rate | A flat ₹ per worker per day: the setting "Piece Rate one-day wage" (placeholder ₹300, the PO sets it). A cancelled day has no pieces to count, so it can't be the worker's real earning (your round-2 decision) |

**The flow:**

1. **Cancel and shorten are one code path.** Both remove days, and **only the first removed day is charged** *(round 5, §18 AC)*: the hours left before its shift start pick the window, and each worker booked for that day gets their share. Shortening is charged like cancelling, so it is not automatically free *(round 4, §18 Y)*. If the company shortens to today and tomorrow's shift starts within a window, tomorrow is charged. If the first removed day starts more than 24 h away, it is free. That is how the spec's "shortening to today carries no charge" is read.
2. **The Cancel button shows the amount first**, e.g. "Cancelling now costs ₹2,500.00: 5 booked workers × 50% × ₹1,000".
3. **The company confirms.** The system records who, when, the amount, the settings version used and each booked worker's share. The amount never changes after that.
4. **Billing.** It is its own invoice line, **outside the service-fee base** (spec §1.2: "Cancellation charge: No, separate line"). GST on it is on the CA list (§17).
5. **Paying workers.** A worker gets their share **only after the company pays that bill** *(spec §6.6; you confirmed it again in round 5, rather than ATW paying first)*, in proportion for a part payment, with a notice when it is credited. Workers are **never shown or promised it before**, so nobody is told about money that may not come.
6. **If the company never pays,** workers get nothing. Admin sees a **pending list by company**.
7. **No charge for workers who fail to show up.** It pays for the company's late cancel, not for absence.

**Not wages** (spec §3.1 matrix: unticked everywhere): no deductions, no PF / ESIC / Gratuity, never part of any base, and it doesn't count for the 50% rule. On the Pay Structure screen its ticks are locked off, and it has no method or value there.

**Examples** (default windows):

| Situation | Amount |
|---|--:|
| Daily ₹1,000, cancelled 10 h before, 5 booked workers (50%). *(Round 5: the same if they were booked for 7 days, because only the first day counts)* | 5 × 50% × ₹1,000 = **₹2,500.00** |
| Hourly ₹100, 8-hour shift, cancelled 2 h before, 1 worker (100%) | **₹800.00** |
| Salary ₹30,000 in a 30-day month, exactly 12 h before, 2 workers (50%) | 2 × 50% × ₹1,000 = **₹1,000.00** |
| Piece Rate, 3 h before, 4 workers (100% of ₹300) | **₹1,200.00** |
| Cancelled 30 h before (0%), or nobody booked yet | **₹0** |
| **Shortening:** Daily ₹1,000, shift starts at 09:00, 5 workers. At 14:00 on the 18th the company shortens the end date from the 25th to today. *(Round 5)* Only the first removed day counts: the 19th starts in 19 h (within 24 h: 25%). The 20th to the 25th are free | 5 × 25% × ₹1,000 = **₹1,250.00** |
| *(round 5)* The same shortening, if an admin had added a window "within 48 h: 10%". The 20th (43 h away) is **still free**, because only the first removed day counts. *(Charging every removed day would have given ₹1,750.00.)* | **₹1,250.00** |

**Who owns what.** The vacancy module owns the Cancel action and the booked-worker list. Payroll owns the windows, the one-day-wage rule, the quote, the confirmed record and the worker shares. Vacancy asks payroll for a quote through payroll's lookup interface, and confirms through it (§8.2). This is Phase 2 (§16).

---

## 5. How one credit is worked out (the engine)

A **credit** is one payroll entry, for example one working day or one overtime approval. The engine follows the spec's order (§9.1).

| Step | What happens | Spec |
|---|---|---|
| 1 | **Find the rules.** The vacancy's locked Pay Structure version and company values in force on the credit date, and the statutory versions, minimum wage and settings in force **on that date**. | §0.2, §6.4 |
| 2 | **Earning for the credit:** the day rate, hours × rate, units × piece rate, the salary day share (salary ÷ days in month), overtime, week-off work, festival, trial or correction. | §9.1 step 1 |
| 3 | **Basic Pay** = its % of the earning, never below the minimum-wage floor. | §2.1, §2.3 |
| 4 | **Room for the Included benefits.** Each Breakup row "reserves" its amount × (1 + its *load*), where the load is the total % of the Included benefits worked out on it. If Basic × (1 + load) would be more than the earning, Basic shrinks to earning ÷ (1 + load), and the allowances then get 0. This is spec §2.2 (Basic = E ÷ (1 + bonus% + EL%)), written for any number of rows and benefits. | §2.2 |
| 5 | **Allowances**, in display order. Each gets its %, limited to what is left after its own load. | §2.1 |
| 6 | **Included benefits** on the real amounts (only their Breakup part; the ceiling tick caps the base). Then **Balance of Pay Rate** = earning − the other Breakup rows − the Included benefits (never below 0). It always comes last. | §2.1 |
| 7 | **Extra Pay.** One rule for every item: **"when event X happens, pay every active Extra Pay item set to X"**. A day credit carries two events: the worked shift, and a night shift if it touches the night window. Week-off worked, festival worked, overtime hours and late cancels are their own credits. One event pays: Flat = the ₹ amount; Multiple of Rate = N × the day pay of the chosen components; % = that % of them. If an Included benefit's base includes Extra Pay, that part of the benefit is added **on top** here (§18 F). | §2.5, §6.3, §7.7 |
| 8 | **Not-included benefits**, on their base: % (the ceiling tick caps the base); Days of Pay = N × earning ÷ days in month; Flat Amount × the pay rate's units (Salary: once a month; Daily: once a day; Hourly: × paid hours; Piece Rate: × pieces). | §2.3 |
| 9 | **Minimum-wage top-up line**, if needed (not for Piece Rate while the switch is Off): floor × (1 + Basic's load) − earning, so Basic reaches the floor and its Included benefits still fit (exact formula: CA to confirm). | D16, §8 |
| 10 | **Deductions** (food, accommodation…), limited by the minimum-wage wall and the 50% wall. | §9.1 step 3 |
| 11 | **Statutory**, for each category that applies. The base is the ticked lines, plus the 50% add-back. Each row is rate × base, limited by its wage ceiling using the worker's **running monthly total across all companies**. Age rules (EPS at 58) and eligibility (ESIC half-year) apply here. | §3, §9.1 step 4 |
| 12 | **Net** = gross − worker statutory − deductions. Benefits go to the wallet or to their fund, per the payout setting. | §9.1 step 5, §11 |
| 13 | **Save** the credit, its lines and the versions it used. Numbers keep 6 decimals. Rounding happens once at month end per worker, upward. | §9.1 |

Day credits run steps 3–6. Extra Pay credits (overtime, week-off work, festival) are never split, so they skip steps 3–6. An Other Extra Pay set to "week-off worked" or "festival worked" is an extra line on that credit. Cancellation Compensation is not a payroll credit of wages at all: it follows §4.7.

**Why steps 3–6 are one simple pass.** Everything inside the rate is a %, and the 100% check (§4.1) has already proved that the parts fit. So on a normal day every row gets its full % and the balance gets the rest. Only on a low-earning day, when the minimum-wage floor lifts Basic, do the later rows shrink, in display order, and the balance may be 0. The engine never needs a second pass or a loop.

**Important rules**

- Each credit is worked out **on its own and never recomputed** (§3.3). A fix is a new correction credit.
- Statutory runs only after the day's check-out completes or the item is approved (§3.3).
- The running total for a worker-month is **locked** while a credit is being worked out, so two credits at the same moment can't break a cap.
- Credits held for an unpaid trial don't count toward caps until they are released (same as today).

**Salary month.** There is one credit for every employed calendar day: working days, week-offs and festival days, each worth salary ÷ days in month. An unpaid absence gets no credit. In Fixed mode a month-end adjustment line corrects the absence cut to salary ÷ N. The month total never goes below 0. This is the week-off fix.

---

## 6. Worked examples

All numbers come from the spec or from the seeds above. Benefit splits like these are exactly what Try it shows.

### Example 1: Hourly ₹100 (spec §2.1, numbers match the spec exactly)

| Worker side | Per hour | | Company bill | Per hour |
|---|--:|---|---|--:|
| Basic Pay (50%) | 50.000 | | Pay rate | 100.000 |
| HRA (50% of Basic) | 25.000 | | Employer EPF 3.67% | 1.835 |
| Conveyance (the rest) | 18.335 | | Employer EPS 8.33% | 4.165 |
| Bonus (8.33% of Basic, inside) | 4.165 | | EDLI 0.50% | 0.250 |
| EL (5% of Basic, inside) | 2.500 | | Admin Charges 0.50% | 0.250 |
| **Rate** | **100.000** | | Employer ESIC 3.25% | 1.625 |
| − Employee PF 12% of Basic | −6.000 | | Gratuity 4.81% | 2.405 |
| − Employee ESIC 0.75% of Basic | −0.375 | | Service fee 8% (billing) | 8.000 |
| **Net to wallet** (bonus and EL paid with each credit) | **93.625** | | Before GST / GST 18% / **Total** | 118.530 / 21.335 / **139.865** |

50% rule: the wage part is Basic 50 out of a total of 100, so the non-wage part is exactly 50% and there is **no add-back**.
A **Daily ₹1,000** day is the same ×10: the worker gets **₹936.25**, and the company pays ₹1,105.30 + fee ₹80 + GST ₹213.35 = **₹1,398.65**.

### Example 2: Salary ₹20,000, 30-day month, full month (spec §2.3)

| Worker side | Month | | Company side | Month |
|---|--:|---|---|--:|
| Basic Pay (50%) | 10,000.00 | | Salary + Bonus + EL (billed inside the wage total) | 21,666.33 |
| HRA (50% of Basic) | 5,000.00 | | Employer EPF 3.67% | 397.58 |
| Conveyance (the rest) | 5,000.00 | | Employer EPS 8.33% | 902.40 |
| **Salary** | **20,000.00** | | EDLI 0.50% | 54.17 |
| Bonus 8.33% of Basic (on top) → Bonus fund | 833.00 | | Admin Charges 0.50% | 54.17 |
| EL 1.25 days × ₹666.67 (on top) → EL fund | 833.33 | | Employer ESIC 3.25% | 352.08 |
| − Employee PF 12% | −1,299.98 | | Gratuity 4.81% | 521.08 |
| − Employee ESIC 0.75% | −81.25 | | **Before fee and GST** | **23,947.80** |
| **Salary net to wallet** | **18,618.77** | | | |

**The 50% rule at work** (§2.4, done automatically):

- Total pay = 21,666.33. Wages (Basic) = 10,000. The non-wage part is 11,666.33, which is 53.8%.
- The extra above half is 11,666.33 − 10,833.17 = **833.17**, and it is added back.
- So the EPF / ESIC / Gratuity base = 10,833.17, not 10,000. Without the add-back, Employee PF would be ₹1,200.00; with it, ₹1,299.98.
- **The CA must confirm this** (§17), because every salary vacancy with bonus and EL on top will trigger it.

### Example 3: Piece rate, low-earning day ₹210 (spec §2.2)

The minimum wage for the day is ₹283 (example), and Piece Rate gets no top-up.

- Basic would be max(50% × 210, 283) = 283, but Basic + Bonus + EL must fit inside 210.
- So Basic = 210 ÷ (1 + 0.0833 + 0.05) = **185.30**, Bonus **15.44**, EL **9.26**, HRA **0**, Conveyance **0**. This matches the spec.
- Employee PF 22.24, Employee ESIC 1.39, so the **net is ₹186.37** (bonus and EL paid with the credit).
- The day appears in the "below minimum wage" list for admin and the RM (§8).

### Example 4: Salary month, Calendar vs Fixed (salary ₹20,000)

| Situation | Calendar mode | Fixed mode (N = 26) |
|---|--:|--:|
| Full 31-day month with 4 week-offs | **20,000.00** (today's bug pays 17,419.35) | **20,000.00** |
| 2 unpaid absences in a 31-day month | 20,000 − 2 × 20,000/31 = **18,709.68** | 20,000 − 2 × 20,000/26 = **18,461.54** |
| How Fixed mode gets there | Daily credits give 18,709.68 | Daily credits 18,709.68 + month-end adjustment line **−248.14** |
| Joins on the 15th of a 31-day month | 20,000 × 17/31 = **10,967.74** | **10,967.74** |

Formula: **salary × employed days ÷ days in month − unpaid absences × salary ÷ M**, never below 0. M is the real days in the month (Calendar mode) or N (Fixed mode).

### Example 5: PF cap across companies (spec §3.3)

- The most Employee PF a worker can pay in a month is 12% × ₹15,000 = **₹1,800**.
- ₹1,750 has already been deducted this month, at any company.
- A new credit that would deduct ₹200 deducts **₹50**. Later credits this month deduct ₹0 until the 1st.

### Example 6: EPS at 58

- A worker turns 58 on 10 March. From **1 April**, Employer EPS 8.33% becomes ₹0 and Employer EPF 3.67% becomes 12%.
- On a ₹10,000 base: before, EPF ₹367 + EPS ₹833; after, EPF ₹1,200 + EPS ₹0.
- The company's cost does not change.

### Example 7: ESIC half-year

- Wages are ₹18,000 on 1 April, so the worker is eligible until **30 September**, even if wages go to ₹23,000 in July.
- On 1 October they are checked again: not eligible, so there is no ESIC from October.

### Example 8: Festival (spec §7.7)

- **Salary** ₹31,000 in a 31-day month, so a day is worth ₹1,000, and the company's festival multiplier is 2.
  - Absent on the festival: ₹1,000 (already in the salary).
  - Works on the festival: ₹1,000 + Festival Pay ₹1,000 = **2 days in total, never 3**.
- **Daily** ₹800 with multiplier 2: works = ₹800 + Festival Pay on the day pay; absent = ₹0. *(Step 1d: the day pay is the Breakup rows, as in Example 13, so with the seeds Festival Pay is ₹746.68 and the day totals ₹1,546.68. It is ₹800, a total of ₹1,600, only when no benefit is Included.)*
- Festival Pay counts for PF / ESIC / Gratuity because it is ticked.

### Example 9: Late government notice → arrears (imaginary numbers)

- On 20 May the government says Employee ESIC goes from 0.75% to 1% **from 1 April**.
- Super Admin enters the change with the date 1 April, a reason and the "late notice" option.
- **Nothing already saved is recomputed.** April is closed, and the credits for 1–19 May stay as they are.
- The system creates a **correction credit in May** for every affected worker. For example, an April ESIC base of ₹10,000 gives an extra 0.25% = ₹25 deducted. From 20 May, new credits use 1%.

### Example 10: Minimum wage goes up (D16)

- If a new minimum wage is more than a running vacancy's rate can cover, every credit from that date gets a **"Minimum-wage top-up"** line, so the worker still gets at least minimum wage.
- The company is billed for it. Admin and the company get an alert so the rate can be raised.
- Piece Rate gets no top-up while the switch is Off.
- *The exact top-up formula (how Basic and Benefits are recalculated) is on the CA list.*

### Example 11: Trial (unchanged)

Credits earned in an **unpaid** trial are saved as HELD. If the worker passes they are released; if the worker fails they are forfeited (§5.5).

### Example 12: An Included bonus on two rows *(round 2, point 6)*

Hourly ₹100. The admin ticks Bonus 8.33% on **Basic + HRA** (Included). EL stays 5% of Basic. The balance is not offered in the Bonus list (§4.1).

- The 100% check: Basic 50% × (1 + 8.33% + 5%) + HRA 25% × (1 + 8.33%) = 56.665% + 27.0825% = **83.7475% used**, so the balance gets 16.2525%.
- Payroll: Basic **50**, HRA **25**, Bonus 8.33% × 75 = **6.2475**, EL **2.5**, Conveyance (the balance) **16.2525**. The parts add up to exactly ₹100.

### Example 13: Week-off and festival work for Daily ₹1,000 *(round 3)*

The vacancy has Sunday as a week-off day. Seeds: Week-off Work Pay 1 × day pay; Festival Pay (2 − 1) × day pay; the day pay is the Breakup rows Basic 500 + HRA 250 + Conveyance 183.35 = **₹933.35**.

- Works on Sunday: that day's normal ₹1,000 credit, **plus** a Week-off Work Pay credit of **₹933.35**.
- Works on a company festival: ₹1,000 + Festival Pay **₹933.35**.
- One overtime hour (2 × hourly Basic, Basic ₹500 ÷ 8 h): **₹125.00**.
- These are what Try it's "Paid per event" table and the vacancy form's cost box show.
- If the vacancy has **no** week-off days, Week-off Work Pay is never paid, and the cost box says "not used".

### Example 14: Cancellation Compensation *(round 3, spec §6.6)*

Daily ₹1,000, 5 booked workers, the company cancels tomorrow's shift **10 hours** before it starts:

- 10 h is within 12 h, so the window is **50%**.
- Each worker's share: 50% × ₹1,000 = ₹500. Total on the company's invoice: **₹2,500.00** (its own line, outside the service fee).
- Workers see nothing until the company pays that invoice. If the company pays half, each worker gets ₹250 and the rest stays on the pending list.
- No PF / ESIC / Gratuity and no deductions on it, because it is not wages.

More cases are in the table in §4.7.

---

## 7. Locked or follows the date

| Thing | Rule | Stored in | How it changes |
|---|---|---|---|
| Pay Structure version | **Locked** at publish | `vacancy_pay_structure` | Super Admin move tool |
| Company's values (bonus %, EL days, overtime terms, night allowance) | **Locked** at publish | `vacancy_pay_component_value` | Super Admin "break a lock" |
| Pay rate | Increase only after the first applicant | `vacancy.pay_rate` (unchanged) | Company or admin increase |
| Statutory rows: rate, ceiling, rounding, age rule, and *(round 2)* name, Paid by, report field | **Follow the date** | `statutory_category_version` + `statutory_component_rate` | "Change from a date" |
| Cancellation windows and the Piece Rate one-day wage *(round 3)* | **Follow the date**; a confirmed cancel keeps the version it used | `payroll_setting` | "Schedule a change" |
| Minimum wage | **Follow the date** | `minimum_wage_rate` (masterdata, unchanged) | A new rate from a date |
| Payroll Settings | **Follow the date** | `payroll_setting` | "Schedule a change" |
| Designation statutory switches | **Follow the date** | `designation_statutory_setting` | A change from a date |
| Deduction types | A live list | `deduction_type` | Edit or make Inactive |
| Month a credit is paid in *(step 1h-3)* | The work month; once the company has fully closed it, the first later month that isn't (AJ-17, §18 AP-2) | `payroll_credit.payroll_month` | Picked when the credit is saved, and again when a HELD trial credit is released; never changed after |

**Guard rails for "follow the date":**

- Future dates only, and the Month days setting changes only from the 1st.
- An impact preview before saving.
- A notice to affected companies before the date (the §12.7 pattern).
- A late government notice with a past date creates arrears corrections in the current month.
- Closed months are never recomputed. *(Step 1h-3: a day of a fully closed month that is credited later counts in the next month that isn't fully closed, §18 AP-2.)*

> **Suggestion for the PO:** the company terms should say that legal changes (statutory rates, minimum wage) apply from their official date.

---

# Part B: How we build it

## 8. Code folders and system design

### 8.1 Code folders

One `payroll` module, split into feature folders (D20). Each folder has `api/` (controllers + DTOs), `application/` (services) and `domain/` (entities + repositories), and only adds a layer when it needs one.

```
payroll/
├── lookup/          The ONLY package other modules may call (@NamedInterface("api"); today it is payroll/application/lookup)
│                      VacancyPayTermsService     vacancy → payroll: pay options, cost preview, lock at publish
│                      PayrollCreditIngestionService  attendance → payroll (exists)
│                      PayrollSettingLookup       attendance/vacancy read settings (replaces PayrollRateLookupService)
│                      CancellationCompensationService  vacancy → payroll: quote + confirm (Phase 2)
├── paystructure/    Pay Structures, versions, components, Try it, copy, vacancy locks, move tool
│                      PayStructureRules          plain Java, NO database: THE one rule checker (D25)
├── statutory/       Categories, versions, rows, eligibility, designation switches
├── deduction/       Deduction types + worker deductions (existing code moves here)
├── setting/         Dated settings (incl. the Cancellation group) + impact preview
├── engine/          Plain Java, NO database: one credit in → lines out (PayCalculator)
├── credit/          Credits, lines, running totals
├── cancellation/    Phase 2: confirmed cancels, worker shares, payout after the company pays
├── monthclose/      Two-step month close (exists) + month-end rounding
├── anomaly/         Anomaly worklist (exists)
└── report/          Payslip, earning calendar, salary sheet, ECR/ESIC (exist, rebuilt on lines)
```

**Why the engine and the rule checker have no database.** They are plain Java, with no Spring and no repositories, so they are easy to test with simple unit tests. Every caller collects the inputs and calls the same code: Try it, the vacancy cost preview and real payroll call the same engine; Save, Copy, Activate and the "form rules" API call the same rule checker. That is how **"preview = payroll"** and **"the screen and the server never disagree"** are guaranteed.

**Module dependencies stay one-way.** Vacancy and attendance call payroll. Payroll never calls vacancy or attendance. Payroll calls masterdata (minimum wage, designation) and worker (date of birth, UAN/ESIC numbers) through their public lookups. Later, billing will call payroll too (to read invoice lines and to report that a company paid a cancellation charge), never the other way round. The Spring Modulith verify test keeps checking this. *(Lesson from the KYC work: an event class owned by the other module also counts as a dependency, so a module loop can hide inside an event.)*

### 8.2 How a request flows

Controller → Service → Repository → PostgreSQL, for the four most important actions:

**1. Admin saves a component in a Draft**

1. `PayStructureController` receives the form. Bean Validation checks the simple things: required fields, numbers, lengths.
2. `PayStructureService.saveComponent` runs in one transaction. It loads the Draft with its `version` number (optimistic locking).
3. It builds "the Draft as it would be after this save" and gives it to `PayStructureRules`. That checks every rule, including the 100% check.
4. If there are problems, nothing is saved. The API returns **422** with the list, and the dialog shows them.
5. Otherwise the repositories save the rows. If another admin saved the same Draft a moment earlier, the `version` number no longer matches, and the second admin gets "someone else changed this Draft, please reload" instead of silently overwriting.

**2. Admin activates a Draft**

The same rule checker runs, then the legal-limit checks and a run of the engine at sample rates. The version becomes ACTIVE with its effective date, and the audit row records who, when and the note. A unique index stops two versions taking the same date.

**3. A credit is made (a check-out, an approval)**

1. Attendance calls `PayrollCreditIngestionService` (exists today). *(Step 1h-3: from the day-final event's listener, after the attendance write commits, or from the "retry now" walk; both through one routine, `AttendanceDayCreditor`, §18 AP-4.)*
2. `CreditService` starts one transaction and checks the idempotency key (V58 unique index): a repeat request returns the saved credit instead of a second one.
3. It loads the vacancy's locked terms for that date, and the statutory, minimum-wage and settings versions in force on that date. Each is one indexed query (a cache can come later, see 8.3).
4. It locks the worker's running-total rows for the month (`SELECT … FOR UPDATE`).
5. `PayCalculator` works out every line. This is pure Java: no database calls inside the calculation, so no N+1.
6. It saves the credit, its earning, statutory and deduction lines, and the new running totals. Then it commits.

**4. The vacancy form's cost preview and publish**

Vacancy calls `VacancyPayTermsService.preview(...)`, which collects the inputs and calls the same `PayCalculator`, without saving. At publish, `lock(...)` saves the period, the company values and the quote in one transaction.

**Cancellation (Phase 2)**

1. Vacancy sends the removed days, each day's shift start and the booked workers to `CancellationCompensationService.quote(...)`, and shows the amount. Payroll picks the first removed day and charges only that day (§4.7). The rule stays in payroll, so a later change to it never touches the vacancy module.
2. On confirm, payroll saves the record and each worker's share. The idempotency key is the vacancy plus the cancel request id.
3. Billing puts the record on the invoice.
4. When the company pays, billing tells payroll, and payroll credits each share once. The idempotency key is the payment id.
5. The notice to the worker goes out through the existing event registry (below), so an email failure can never undo the money.

### 8.3 System design and scale *(D26; numbers from round 4; round 5: the scale work waits)*

**Expected size** *(your numbers: 1,000 workers now, 50,000 within 6 months)*. The per-worker figures are my assumptions: one credit per worker per working day, about 13 lines per credit.

| | Now: 1,000 workers | In 6 months: 50,000 workers |
|---|---|---|
| Credits | about 30,000 a month | about **1.5 million a month** (about 50,000 a day) |
| Credit line rows | about 400,000 a month | about **20 million a month**, about 240 million a year |
| Busiest hour (guess: a fifth of a day's credits arrive in the hour after the main shift ends) | about 1,200 credits | about 10,000 credits, about 3 a second |
| Space for the two line tables, indexes included (rough estimate, to measure) | under 0.1 GB a month | about **4–5 GB a month**, 50–60 GB a year |

What this means: about 3 credits a second is easy for PostgreSQL. The hard parts come later, as the workers grow:

- tables that grow by 20 million rows a month;
- month close, and files for 50,000 workers;
- timers with several app copies running;
- database connections as copies are added.

**Round 5 decision (§18 AA): not now, think later.** Phase 1 is built the simple way: normal tables with good indexes, month close and files as normal requests (as today), no new timers and no cache. *(22 Dec, §18 AJ-18: superseded for timers. Step 1h-4 (24 Dec) added an hourly, a nightly and a 15-minute outbox job, each run by one app copy at a time, as the table below says, §18 AQ.)* At 1,000 workers that is fine. The table **"When to look again"** below the next one keeps the round-4 ideas and says when each one is needed.

| Concern | How the design handles it |
|---|---|
| More users → more app instances | The app keeps **no state in memory between requests**. Everything is in PostgreSQL, so Azure Container Apps can add instances freely. |
| Reading the rules on every credit | An **activated version never changes**. For now each credit reads the versions it needs with one indexed query by id, which is cheap at this size. "Which version is in force on this date" is also one indexed query. Because versions never change, a cache can be added later with no risk of stale data (see "When to look again"). |
| Fast, safe calculation | The engine is a pure function: CPU only, no database calls, the same code everywhere. |
| Retries and double clicks | Credits, confirmed cancels and compensation payouts each have an **idempotency key** with a unique index, so a retry can never pay twice. Every event listener is also **safe to run twice**, so an event delivered again pays nothing extra. *(Round 5: this stays, because it is about correctness, not scale.)* *(Step 1h-3: the day-credit listener `attendance.credit-final-day` is one of them, §18 AP-4.)* *(Step 1h-4, 24 Dec, §18 AQ-5: unfinished events are no longer resent at every restart (`republish-outstanding-events-on-restart` is off by default everywhere, `EVENTS_REPUBLISH_ON_RESTART`). The outbox job resends failed and stuck events instead, every 15 minutes with a back-off: 15 minutes after the first try, then 30 minutes, 1 hour, 2 hours and every 4 hours. After 8 tries, about 16 hours, an event moves to `event_publication_dead_letter`. A day whose credit failed is also credited by the nightly walk.)* |
| Two credits for one worker at the same moment | **Locked running-total rows**, one per worker, month and capped item. Only that worker waits; other workers run in parallel. This replaces today's advisory lock + SUM query, whose cost grows with every credit in the month. |
| Two admins editing one Draft | Optimistic locking (`version`): the second save gets a clear "reload" message. |
| Law and setting changes | A change is **one new version row**. Old credits are never rewritten, so there are no huge UPDATEs and no recalculation storms. |
| Reports | On-screen reports read one company-month or one worker-month at a time, and lists are paged. |
| Slow or failing side work (email, notices, payouts) | Spring Modulith's event registry, already in the project (the JDBC "outbox"), runs it **after** the payroll transaction commits, and retries it. Payroll money is never rolled back because an email failed. *(Step 1h-4: the outbox job retries a failed one with a back-off and moves it to `event_publication_dead_letter` after 8 tries, emails included, §18 AQ-5, AQ-6.)* |
| Keeping records | How long payroll records must be kept is a legal question (§17 item 27). |
| Audit and support | Every activation, law change, setting change, lock break and confirmed cancel records who, when and why. Every credit stores the versions it used, so any payslip can be explained years later. |
| Money precision | `NUMERIC`, 6 decimals on lines, rounding once at month end (§9.1). |
| Local vs Azure | Nothing new for Azure: Flyway runs the migrations, and settings live in the database, not in config files. The app stays one stateless container. |

**When to look again** *(the round-4 scale ideas, waiting since round 5, §18 AA)*. Please review this list by **mid-March 2027** (about halfway to 50,000 workers), or sooner if a trigger below is hit. The triggers are a rough guide.

| Idea | Look again when | What it is |
|---|---|---|
| Monthly partitions for the two line tables | Before they pass about 50 million rows (about 2–3 months at 50,000 workers), or when month-end queries slow down | One partition per month: small indexes, and old months can be archived without slow mass deletes. Done later, it is a one-time migration that copies the rows into a new table. It needs a quiet window, and it gets slower with every month we wait |
| Lean line rows | Together with partitions | Insert-only line rows without update columns: about a fifth less space |
| Batch inserts | When credits arrive in big bursts. It is only a few settings | `hibernate.jdbc.batch_size`, `order_inserts`, and the PostgreSQL driver's `reWriteBatchedInserts`. Our UUIDs are made in the app, so batching works |
| Month close and big files as background jobs | When a month close or a file takes more than about a minute | The button returns at once with a job id, and the screen shows progress. Files go to Blob Storage with a download link. A `payroll_job` table stores the progress, so a stopped job continues from its last finished page and doubles nothing |
| Timers safe with several app copies | When the first payroll timer is added: **reached in step 1h** (§18 AJ-18); **built in step 1h-4** (§18 AQ-9) | Work lists use `SELECT … FOR UPDATE SKIP LOCKED`; once-a-period jobs first claim a unique (job, period) row. No new library. *(As built: each job first claims a lease on its own row in `scheduled_job` (V81, the method ShedLock uses) and records the last period it finished, so one copy runs each period and the others skip it. Inside a run, each item is locked and checked on its own.)* |
| Connection budget and PgBouncer | Before Azure may run more than one or two app copies | Each copy keeps a pool of connections (Spring's default is 10; none is set today). Copies × pool size must stay under the database limit. Our locks are transaction-scoped, so they work with PgBouncer. *(Step 1h-3: the background listeners share 4 threads. A day credit, an ending flag or a KYC event holds one connection at a time and an email send briefly two, so they hold at most 8 of a copy's 10 connections, §18 AP-9; the new day lock is transaction-scoped too, AP-6.)* *(Step 1h-4: the jobs run on 2 timer threads, `spring.task.scheduling.pool.size=2`, §18 AQ-7, each holding one connection while its job works, so the listeners and the jobs together can hold all 10 of a copy's connections at once. Setting the Hikari connection pool size is still to do (AQ's known limits).)* |
| Outbox clean-up | When the event table passes about a million rows *(step 1h-3: every day credited by an event adds a row, at least one per worked day, so at 50,000 workers that is within a month)*; **built in step 1h-4** (§18 AQ-5) | `spring.modulith.events.completion-mode` deletes or archives finished events. *(As built in step 1h-4: our own outbox job deletes finished events older than 7 days, every 15 minutes; `completion-mode` is not used.)* |
| Version cache | If measurements show that version lookups matter | Spring's simple cache (`spring.cache.type=simple`). Versions never change, so nothing goes stale |
| Load test with 50,000 fake workers | Before companies with thousands of workers go live on the new engine | Measures the credit path, month close and files on the Azure database tier. Pool sizes and indexes are tuned from it |

---

## 9. Database

All money is `NUMERIC`. Credit lines keep 6 decimals (`NUMERIC(14,6)`), as today (§9.1). Every table also has the usual `id`, `created_at`, `updated_at`, `created_by`, `updated_by` and `version` columns, the line tables included *(round 5: lean line rows wait, §18 AA)*. Tables use singular snake_case names (the project convention).

### 9.1 Statutory (4 tables)

| Table | What one row is | Key columns | Rules |
|---|---|---|---|
| `statutory_category` | A category: EPF, ESIC, Gratuity | `code` (stable, used by government files), `name`, `display_order`, `status` | Name unique (ignoring case and spaces) |
| `statutory_category_version` | The category's rules **from a date** | `statutory_category_id`, `effective_from`, `category_active` (false = "inactive from this date"), `eligibility_rule` (EVERYONE / WAGE_LIMIT), `wage_limit`, `eligibility_period` (MONTH / HALF_YEAR), `apply_fifty_percent_rule`, `late_notice`, `reason` | Unique (category, effective_from). A version already in force is never edited; a future one can be cancelled |
| `statutory_component` | The **identity** of one flat row, e.g. Employee PF (the same across versions) | `statutory_category_id`, `display_order` | *(round 2: name, Paid by and report field moved to the next table, because they are saved per version. 19 Dec: no `status` here either; a row is switched on or off per category version)* |
| `statutory_component_rate` | A row's settings inside one category version | `statutory_category_version_id`, `statutory_component_id`, **`name`**, **`paid_by`** (WORKER / COMPANY), **`report_field`**, `active` (switches a row off or on from a date), `rate_percent`, `wage_ceiling`, `stop_at_age`, `move_to_component_id`, `rounding` (UP / NEAREST / NONE) | Unique (version, component). Name and report field not empty; the service keeps names unique across all categories in force on a date. `move_to` points at the component **identity**, so a rename never breaks it; it must be in the same category, paid by the same side, and active. Each version keeps at least one active row. A row added from a date has rate rows only from that version on. A credit stores the rate row it used, so its payslip and government file always show the name and Paid by of that date |

### 9.2 Pay Structures (7 tables)

| Table | What one row is | Key columns | Rules |
|---|---|---|---|
| `pay_structure` | One recipe. Version 1 has one per vacancy type | `vacancy_type`, `company_id` (null for now), `vacancy_id` (null for now), `name`, `status` | One per vacancy type while company and vacancy are null |
| `pay_structure_version` | One version | `pay_structure_id`, `version_no`, `state` (DRAFT / ACTIVE), `effective_from`, `activated_at`, `activated_by`, `note` | At most one DRAFT per structure. Unique (structure, effective_from) for ACTIVE. ACTIVE is read-only |
| `pay_component` | The identity of a component (the same across versions) | `pay_structure_id`, `section`, `component_kind` (BASIC_PAY, **BALANCE_OF_PAY_RATE**, ALLOWANCE, STATUTORY_BONUS, EARNED_LEAVE, OTHER_BENEFIT, OVERTIME_PAY, NIGHT_ALLOWANCE, WEEK_OFF_WORK_PAY, FESTIVAL_PAY, CANCELLATION_COMPENSATION, OTHER_EXTRA_PAY), `built_in` | A CHECK that the kind matches the section. One row per built-in kind per structure (a partial unique index), created by the system. Section and kind never change. *(19 Dec: name and status moved to the next table, because names are saved per version)* |
| `pay_structure_component` | A component's settings inside one version | `pay_structure_version_id`, `pay_component_id`, **`name`**, **`payslip_name`**, **`active`**, `display_order`, `calculation_method` (PCT_OF_PAY_RATE / PCT_OF_COMPONENTS / FLAT_AMOUNT / DAYS_OF_PAY / MULTIPLE_OF_RATE; **null** for the balance and Cancellation Compensation), `value` (the default for Benefits / Extra Pay; null when there is no method), `inside_pay_rate`, `company_min`, `company_max`, `counts_as_wages`, **`apply_bonus_ceiling`** (Statutory Bonus only), `paid_when` (Other Extra Pay only: EVERY_SHIFT / NIGHT_SHIFT / WEEK_OFF_WORKED / FESTIVAL_WORKED; a built-in's event comes from its kind), `starts_after_hours_default/min/max` (Overtime only) | CHECKs by section: Breakup is always inside with no company limits; Extra Pay is always on top; Benefits must say inside or on top; **inside the rate the method must be a %**; min ≤ default ≤ max; method null only for the balance and cancellation. Name unique per version (ignoring case and spaces); the service also refuses a name that a **different** component had in any version of the structure. *(round 2: `flat_per` is gone, because the unit comes from the event or the pay rate.)* Checked by the rule checker at Save and Activate: the methods allowed per kind, Basic Pay and the balance active, the balance last, and the 100% check |
| `pay_component_base_item` | One component inside a component's base (the "Of which components?" ticks) | `pay_structure_component_id`, `base_pay_component_id` | Unique (component, base component). No loops: a base may only use components worked out earlier. A component whose method needs a base (% of Other Components, Multiple of Rate) has at least one row, checked by the rule checker (§11 rule 11). *(Round 5: Overtime uses this same list, so the round-4 table for named options with a default is gone. If several options are ever needed, one table is added then, and today's ticks become its first option.)* |
| `pay_structure_component_statutory` | One **tick** | `pay_structure_component_id`, `statutory_category_id` | A row means ticked |
| `pay_structure_statutory_category` | "Statutory that applies to this type" | `pay_structure_version_id`, `statutory_category_id`, `enabled` | No row means off, so a new category starts off |

> **Name clash:** a table called `pay_component` already exists (V49, old design, seed data only). Migration V69 first **renames** it to `legacy_pay_component`, along with its mapping table. Nothing is deleted then: the old engine still reads them until step 1f, which drops the legacy tables with the old engine (§14, §18 AD).

### 9.3 Vacancy locks (2 tables, owned by payroll, keyed by vacancy UUID)

| Table | What one row is | Key columns | Rules |
|---|---|---|---|
| `vacancy_pay_structure` | A **period** of a vacancy's pay terms. The first row is created at publish; a move or a lock break adds a new row from a later date | `vacancy_id`, `pay_structure_version_id`, `effective_from`, `change_kind` (PUBLISH / MOVE / LOCK_BREAK), `reason`, `changed_by_admin_id`, `quote_snapshot` (JSON: cost per unit + the law and settings versions used) | Unique (vacancy, effective_from). Never edited |
| `vacancy_pay_component_value` | The company's chosen value for that period | `vacancy_pay_structure_id`, `pay_component_id`, `value`, `starts_after_hours` *(round 5: no base choice; Overtime's base comes from the locked Pay Structure version)* | One row per Benefit / Extra Pay component, including fixed ones, so the terms are a complete snapshot |

### 9.4 Settings, deduction types, designation switches

| Table | What one row is | Key columns | Rules |
|---|---|---|---|
| `payroll_setting` *(reworked)* | One setting value from a date | `setting_key`, `value_number`, `value_text`, **`value_json`** (JSONB), `effective_from`, `status`, `reason` | Exactly one value column filled. The one exception is `MONTH_DAYS`: it stores the choice in `value_text` (CALENDAR / FIXED) and N in `value_number` (only for FIXED, 20–31). *(round 3)* `CANCEL_WINDOWS` stores its list in `value_json`, e.g. `[{"within":null,"pct":0},{"within":24,"pct":25},{"within":12,"pct":50},{"within":3,"pct":100}]`, checked in Java on save (hours go down, % never goes down, 0–100). Unique (key, effective_from) for ACTIVE. Allowed keys and values live in the Java enum (as today) |
| `deduction_type` | A deduction type | `name`, `payslip_name`, `needs_approval`, `display_order`, `status` | Name unique. `worker_deduction.deduction_type` (text) becomes `deduction_type_id` (FK) |
| `designation_statutory_setting` | A category on/off for a designation, from a date | `designation_id`, `statutory_category_id`, `enabled`, `effective_from` | Replaces `designation.pf_enabled / esic_enabled / gratuity_enabled`. Owned by payroll so that masterdata never depends on payroll (that would be a module loop) |

### 9.5 Credits (reworked) and their lines

| Table | What one row is | Key columns | Rules |
|---|---|---|---|
| `payroll_credit` *(reworked)* | One credit | Kept: ids, `credit_date`, `credit_type`, `status`, ~~month-close link~~ *(dropped in step 1i)*, `overtime_minutes`, `total_deductions_applied`, `net_amount`. **Added:** `vacancy_pay_structure_id`, `pay_structure_version_id`, `minimum_wage_rate_id`, `settings_snapshot` (JSON), `gross_amount`, `worker_statutory_total`, `company_statutory_total`, `corrects_credit_id`. *(Step 1h-3, V79: `payroll_month`, the month the credit is paid in, §18 AP-2.)* *(Step 1i, V82: `status` is the credit's money state, `HELD` / `PENDING` / `RELEASED` / `FORFEITED`; new `vacancy_type` (the vacancy type it was paid under, fixed when written), `released_at` and `release_kind` (`AT_ONCE` / `MONTH_RELEASE` / `EXIT`); `payroll_month_close_id` is dropped, because the company and payroll month already name the month's close row, §18 AR-1, AR-2.)* *(Step 2a-1, V83: `payroll_correction_id`, the approval record of a `CORRECTION` credit, whose `corrects_credit_id` names the credit it corrects, §18 AS-2.)* | The idempotency key stays the same (`credit_date` stays the day worked). *(Step 1h-3:)* `payroll_month` is always a 1st and never before the work month (two CHECKs); indexed by (worker, payroll month, date) and (company, payroll month). The old fixed columns (`basic`, `hra`, `conveyance`, `bonus`, `el`, `employee_pf`…) are dropped in the clean-up. *(Step 1i:)* CHECKs tie the money state to the vacancy type (only Salary can be `PENDING`; `AT_ONCE` only for the other types; `SALARY_DAY` only on Salary, `DAY` only on the others) and `released_at` / `release_kind` to `RELEASED`; the (company, payroll month) index is replaced by (payroll month, company), plus a partial index on the `PENDING` credits (§18 AR-16). *(Step 2a-1, V83:)* only a `CORRECTION` credit may be negative (the gross, statutory-totals, fund and top-up CHECKs skip it); a CHECK ties `credit_type = 'CORRECTION'` to both links; the unique (assignment, date, type) index now leaves corrections out (`WHERE credit_type <> 'CORRECTION'`), so a day keeps one original per type but may have any number of corrections; a plain (assignment, date) index serves the lookups by assignment; one correction per approval and original (unique); an index on `corrects_credit_id` (§18 AS-25) |
| `payroll_month_close` *(exists, V57)* | One company's payroll month | `company_id`, `period_month`, `state` (OPEN / EARNINGS_CLOSED / FULLY_CLOSED), `earnings_closed_at`, `fully_closed_at`, challan fields. *(Step 1i, V82: `earnings_closed_by_admin_id`, `fully_closed_by_admin_id`.)* | Unique (company, month). *(Step 1i:)* empty actor on a step that happened = the System (the nightly job); months closed before V82 show System (§18 AR-7). `EARNINGS_CLOSED` is shown as "Released" |
| `payroll_exit_release` *(new, step 1i, V82)* | The release-at-exit marker of one Salary assignment whose worker has left | `vacancy_application_id`, `exit_kind` (ENDED / VACANCY_END_DATE), `released_through` | Unique per assignment; `released_through` is empty exactly when ENDED. Only ever widened (a later date, or ENDED), never narrowed. Read and written only under payroll's assignment lock (§18 AR-10, AR-11) |
| `payroll_correction` *(new, step 2a-1, V83)* | The approval record of one approved correction request | `source` (`ATTENDANCE`; step 2a-3 adds late notices), `attendance_approval_id`, `vacancy_application_id`, `credit_date`, `reason`, `requested_by_admin_id`, `approved_by_admin_id`, `self_approved`, `fingerprint` (a SHA-256 of what was posted) | Unique `attendance_approval_id`: one approval posts once. Never edited; written even when no credit changes (the audit). CHECKs: an `ATTENDANCE` row has its approval id; the reason isn't blank; the fingerprint is 64 lower-case hex characters; self-approved only when the maker is the checker. Indexed by (assignment, date). Each correction credit points to it (`payroll_credit.payroll_correction_id`) (§18 AS-8) |
| `payroll_credit_earning` | One earning line | `payroll_credit_id`, `pay_component_id` (null for system lines), `line_kind` (COMPONENT / MIN_WAGE_TOP_UP / MONTH_END_ADJUSTMENT / ARREARS), `section`, `inside_pay_rate`, `amount`, `goes_to` (WALLET / BONUS_FUND / EL_FUND) | Never edited after insert. Indexed by `payroll_credit_id` *(round 5: a normal table; monthly partitions wait, §9.7)*. *(Step 2a-1, V83: an `ARREARS` line, a correction's difference on one component, may be negative and always names its component, a CHECK, §18 AS-2.)* |
| `payroll_credit_statutory` | One statutory row applied | `payroll_credit_id`, `statutory_component_id`, `statutory_component_rate_id` (this tells you the category version used), `paid_by`, `base_amount`, `amount`, `note` (e.g. "capped at ceiling", "moved to Employer EPF, age 58") *(Step 2a-1, V83: `line_kind`, `CALCULATED` for the engine's own row or `CORRECTION` for a correction's difference; step 2a-3 adds `ARREARS`.)* | As above. *(Step 2a-1:)* only a `CALCULATED` line must have a non-negative base and amount; a `CORRECTION` line may be negative |
| `payroll_credit_deduction` | One deduction applied *(exists, V66, unchanged)* | — | — |
| `payroll_running_total` | A worker's running total for one month *(since step 1h-3: the credits' payroll month, §18 AP-2)* and one capped item | `worker_id`, `period_month`, `total_key` (statutory row id or BONUS_BASE), `base_used`, `amount_used` | Unique (worker, month, key). **Locked** with `SELECT … FOR UPDATE` while a credit is worked out. Replaces today's advisory lock + SUM query |
| `statutory_eligibility` | An eligibility decision for one period (ESIC half-year) | `worker_id`, `statutory_category_id`, `period_start`, `period_end`, `eligible`, `decided_on`, `basis_amount` | Unique (worker, category, period_start) |

**Phase 2 tables:**

- `payroll_worker_month`: per worker per month totals and the rounding line.
- `payroll_worker_month_statutory`: rounded amounts per row, for the ECR/ESIC files.

Payslip, ECR and invoice then all read the **same** rounded numbers.

*(Round 4 also planned a `payroll_job` table for background jobs. It waits with the other scale work, §8.3 "When to look again".)* *(Step 1h-4's `scheduled_job` table, V81, is not that table: it holds only each timer job's lease and last run, §18 AQ-9.)*

**Phase 2 tables for Cancellation Compensation** *(round 3, §4.7)*:

| Table | What one row is | Key columns | Rules |
|---|---|---|---|
| `cancellation_compensation` | One confirmed cancel or shorten | `vacancy_id`, `cancel_request_id`, `confirmed_by`, `confirmed_at`, `windows_setting_id` + `piece_day_setting_id` (the setting versions used), `vacancy_type`, `total_amount`, `paid_amount`, `status` (AWAITING_PAYMENT / PART_PAID / PAID) | Unique (vacancy, cancel_request_id), so a double click confirms once. Never edited after confirm, except `paid_amount` and `status` |
| `cancellation_compensation_share` | One booked worker's share. *(Round 5: only for the first removed day, so one share per worker per cancel)* | `cancellation_compensation_id`, `worker_id`, `vacancy_application_id`, `work_date` (the first removed day), `hours_left`, `window_pct`, `one_day_wage`, `amount`, `paid_amount` | Unique (compensation, application). `amount` = `one_day_wage` × `window_pct` |
| `cancellation_compensation_payout` | One payment passed on to one worker | `share_id`, `company_payment_id`, `amount`, `paid_at` | Unique (share, company_payment_id), so one company payment pays each share only once |

These are **not** `payroll_credit` rows. Compensation is not wages, and keeping it in its own tables means it can never reach statutory, deductions, caps or the 50% rule by mistake. The payslip shows it as a separate "not wages" line.

> **Locking, simply:** two credits for the same worker and month can arrive at the same moment, for example from two companies. The first one locks the running-total row. The second one waits until the first one finishes, then reads the updated total. So a cap can never be broken.

### 9.6 How the tables connect

```mermaid
erDiagram
    pay_structure ||--o{ pay_structure_version : "has versions"
    pay_structure ||--o{ pay_component : "owns"
    pay_structure_version ||--o{ pay_structure_component : "contains"
    pay_component ||--o{ pay_structure_component : "settings per version"
    pay_structure_component ||--o{ pay_component_base_item : "base ticks"
    pay_structure_component ||--o{ pay_structure_component_statutory : "ticks"
    pay_structure_version ||--o{ pay_structure_statutory_category : "category on or off"
    statutory_category ||--o{ statutory_category_version : "has versions"
    statutory_category ||--o{ statutory_component : "flat rows"
    statutory_category_version ||--o{ statutory_component_rate : "row numbers"
    statutory_component ||--o{ statutory_component_rate : "rates"
    pay_structure_version ||--o{ vacancy_pay_structure : "used by"
    vacancy_pay_structure ||--o{ vacancy_pay_component_value : "company values"
    vacancy_pay_structure ||--o{ payroll_credit : "used by"
    payroll_credit ||--o{ payroll_credit_earning : "earning lines"
    payroll_credit ||--o{ payroll_credit_statutory : "statutory lines"
    payroll_credit ||--o{ payroll_credit_deduction : "deduction lines"
    statutory_component_rate ||--o{ payroll_credit_statutory : "rate used"
```

### 9.7 Size and speed *(numbers from round 4; round 5: partitions and lean rows wait)*

- **Numbers** (§8.3): about 1.5 million credits and about 20 million line rows a month at 50,000 workers, about 240 million line rows a year.
- **For now** *(round 5, §18 AA)*: every table is a normal table (no partitions), with the usual columns. `payroll_credit` (about 18 million rows a year at 50,000 workers), `payroll_credit_deduction` (V66) and attendance stay normal tables anyway.
- **Indexes:** lines by `payroll_credit_id`; credits by `(worker_id, credit_date)`. *(Step 1h-3, V79: also credits by `(worker_id, payroll_month, credit_date)` for the payslip, and by `(company_id, payroll_month)` for the month close, salary sheet and ECR/ESIC.)*
- Reports read one company-month or one worker-month at a time, never the whole table.
- **Partitioning later.** The two line tables can be split by month later. It is a one-time migration: a new partitioned table is created and the rows are copied in, with each line's month taken from its credit. It needs a quiet window, and it gets slower the more rows there are. §8.3 "When to look again" says when (review by mid-March 2027).

---

## 10. APIs

The base path is `/api/v1/admin/payroll`. "SA" means **Super Admin only**, checked on the server. "View" means the new permission `payroll.setup_view`.

**Pay Structures**

| Method | Path | What it does | Who |
|---|---|---|---|
| GET | `/pay-structures` | The 4 structures, with active version and draft flag | View |
| GET | `/pay-structures/form-rules?vacancyType=` | *(round 2, D25)* The rules the screen needs, straight from the server's rule checker: methods allowed per kind and per Included / Not included, the "Paid when" events with their units, which components each base list may offer, the legal limits in force, the field limits. The screen never hardcodes them | View |
| GET | `/pay-structures/{id}/versions` | History | View |
| GET | `/pay-structures/{id}/versions/{versionId}` | A full version: sections, components, ticks, switches, formulas in words | View |
| POST | `/pay-structures/{id}/draft` | Start a draft (a copy of the latest active version) | SA |
| POST | `/pay-structures/{id}/draft/copy-from/{sourceStructureId}` | Replace the draft with a copy of another type | SA |
| POST | `/pay-structures/{id}/draft/components` | Add a plain component. The section decides its kind: Allowance, Other Benefit or Other Extra Pay. Built-ins can't be added | SA |
| PUT | `/pay-structures/{id}/draft/components/{rowId}` | Edit a component in the draft. Refused with **422** and the problem list if any rule fails, the 100% check included. *(round 5)* For Overtime the body carries its base (the ticked components, like any other base) and the "starts after" hours. The response carries any **warnings** too (e.g. the new-allowance warning, §18 Z), without refusing | SA |
| POST | `/pay-structures/{id}/draft/components/validate` | *(round 2)* A dry run of Save: returns the problems and the 100% numbers (used, balance gets, each row's share) for the form as typed, without saving. The live bar in the dialog uses it | SA |
| DELETE | `/pay-structures/{id}/draft/components/{rowId}` | Remove it from the draft (only if never activated; otherwise make it Inactive) *(22 Dec, §18 AK-14: a built-in is never deleted; only a built-in that can be made inactive gets the "make it inactive" hint, never Basic Pay, the balance, Bonus or EL)* | SA |
| PUT | `/pay-structures/{id}/draft/order` | Reorder allowances. Basic Pay stays first and the balance stays last; a move that breaks a base is refused | SA |
| PUT | `/pay-structures/{id}/draft/statutory-categories` | The switch row | SA |
| POST | `/pay-structures/{id}/draft/activation-check` | Run the checks, return blocks and warnings | SA |
| POST | `/pay-structures/{id}/draft/activate` | Activate from a date | SA |
| DELETE | `/pay-structures/{id}/draft` | Discard the draft | SA |
| POST | `/pay-structures/versions/{versionId}/try` | Try it (works on drafts and active versions) | View |
| PATCH | `/pay-structures/{id}/draft/components/{rowId}/status` | Active / Inactive **in the draft**, because status is saved per version. Refused for Basic Pay and Balance of Pay Rate *(22 Dec, §18 AJ-4: replaced: switching off is also refused for Statutory Bonus and Earned Leave; an inactive one, from a version made before step 1g, can still be switched back on)*. Switching a row back on must pass the 100% check | SA |

**Statutory**

| Method | Path | What it does | Who |
|---|---|---|---|
| GET | `/statutory-categories` | Categories with the version in force and any upcoming change | View |
| GET | `/statutory-categories/{id}/versions` | History | View |
| POST | `/statutory-categories` | A new category, with its first version and rows (OFF in every Pay Structure) | SA |
| POST | `/statutory-categories/{id}/versions/preview` | Impact preview of a change | SA |
| POST | `/statutory-categories/{id}/versions` | Change from a date (rules + rows, including each row's name, Paid by and report field; add rows; inactive; late notice) | SA |
| DELETE | `/statutory-categories/{id}/versions/{versionId}` | Cancel a future change | SA |
| GET / PUT | `/designations/{designationId}/statutory` | Designation switches, dated | View / SA |

**Deduction types**: `GET /deduction-types`, `POST /deduction-types`, `PUT /deduction-types/{id}`, `PATCH /deduction-types/{id}/status`. Permission: `payroll.deduction_type_manage`.

**Settings**

| Method | Path | What it does | Who |
|---|---|---|---|
| GET | `/settings` | Every key: the value now, since when, the next change | View |
| GET | `/settings/{key}/history` | History of one key | View |
| POST | `/settings/preview` | Impact preview | SA |
| POST | `/settings` | Schedule a change (key, value, from date, reason). `CANCEL_WINDOWS` takes its list of windows as JSON | SA |
| DELETE | `/settings/{id}` | Cancel a future change | SA |

**Cancellation Compensation** *(Phase 2, §4.7)*

| Method | Path | What it does | Who |
|---|---|---|---|
| GET | `/cancellation-compensations?companyId=&status=` | The pending list by company, and the history | View |
| GET | `/cancellation-compensations/{id}` | One confirmed cancel: who, when, the windows used, each worker's share and what has been paid | View |

The quote and the confirm happen inside the vacancy module's own cancel / shorten endpoint, which calls payroll's lookup (`CancellationCompensationService.quote / confirm`), the same way publish saves the lock. So no new public URL is needed for them. Billing (later) reports a company payment the same way.

**Vacancy pay terms**

| Method | Path | What it does | Who |
|---|---|---|---|
| GET | `/pay-options?vacancyType=&companyId=` | The fields the company may set: name, default, lower, upper, unit, warnings. *(Round 5)* For Overtime also its base, as read-only text (e.g. "Basic Pay"), because the company can't change it | Vacancy permissions |
| POST | `/cost-preview` | Live cost for draft values (runs the engine) | Vacancy permissions |
| GET | `/vacancies/{vacancyId}/pay-terms` | Locked terms, periods and quote | Vacancy permissions |
| POST | `/vacancies/pay-terms/move/preview` | Impact preview: one vacancy, or all running vacancies of a type | SA |
| POST | `/vacancies/pay-terms/move` | Move to a newer version from a future date | SA |
| POST | `/vacancies/{vacancyId}/pay-terms/break-lock` | Change a locked value from a future date (reason; workers notified) | SA |

The vacancy module's own **publish** endpoint calls payroll inside the same transaction to save the lock. No new public URL is needed for that.

- **Kept** (responses updated for dynamic lines): `/credits`, `/anomalies`, `/month-close`, `/reports`, and `/api/v1/admin/deductions` (the type becomes `deductionTypeId`).
- *(round 5)* Month close and big exports **stay normal requests** for now (§18 AA). If they later become background jobs (§8.3 "When to look again"), starting one will return **202 Accepted** with a job id, and `GET …/jobs/{jobId}` will show progress and the result. The frontend docs get the new shapes then.
- **Removed** (replaced by the above): `/api/v1/admin/pay-components`, `/api/v1/admin/payroll-rates`, `/api/v1/admin/payroll-settings`.

New permissions are **not** given to any role automatically (the same as every other module). Super Admin covers everything until roles are assigned.

---

## 11. Validation rules

**Pay Structure: activating a version**

1. Basic Pay and Balance of Pay Rate are present and active. The balance is last in the Pay Rate Breakup and has no method and no value. Each built-in appears once: the system creates them, and a second copy can't be added.
2. *(round 2)* Each component uses only the methods allowed for its kind and its place (the table in §4.1). **Inside the rate, only %**: Basic Pay, allowances and Included benefits. The "Apply the government ceiling" tick is only for Statutory Bonus. An Other Extra Pay's "Paid when" is one of the fixed events.
3. *(round 2)* **The 100% check:** Σ over Breakup rows except the balance of row % × (1 + the % of the Included benefits worked out on it, each at its upper limit) ≤ 100%.
4. A base can only use components worked out earlier (no loops). The screen offers only these, and Save and Activate check them again:
   - an Allowance may use Basic Pay and the allowances above it, never the balance;
   - an Included Benefit may use the Breakup rows except the balance, and Extra Pay (the Extra Pay part is paid on top, §18 F);
   - a Not-included Benefit may use every Breakup row (the balance too) and Extra Pay;
   - Extra Pay may use every Breakup row (the balance too);
   - Cancellation Compensation is never part of a base.
5. No line below 0 when the engine runs on sample rates (minimum wage, 1.5× and 3× minimum wage).
6. Company limits: lower ≤ default ≤ upper. These are checked against the legal limits in force:
   - bonus or EL below the minimum is a **block**;
   - overtime below 2× is a **warning**;
   - Bonus or Earned Leave being inactive is a **warning**. *(22 Dec, §18 AJ-4: replaced: it is a **block**, and they can't be made inactive any more.)*
7. Effective date is today or later.
8. Names are unique in the version (ignoring case and spaces). A name can't be one that a **different** component had in any version of the structure. A component's section and kind never change.
9. Basic Pay and Balance of Pay Rate can't be made inactive. Other components can be made inactive in a draft; switching one back on must pass the 100% check. Older versions still show them as they were. *(22 Dec, §18 AJ-4: replaced: Statutory Bonus and Earned Leave can't be made inactive either; deleting a built-in that can't be inactive no longer suggests making it inactive.)*
10. Only active statutory categories can be switched on.
11. *(round 5)* **No empty base:** every active component whose method needs a base (% of Other Components, Multiple of Rate, Overtime Pay included) has at least one ticked component; otherwise it would pay ₹0. Overtime's base may use every Breakup row, the balance too. "Starts after" hours: lower ≤ default ≤ upper. *(Round 4's named Overtime options and their default are gone, §18 AB.)*
12. *(round 4, §18 Z)* **Warning, never a block:** an active allowance that is missing from a base list holding the balance (Week-off Work Pay, Festival Pay, Overtime Pay, or any other % / Multiple-of-Rate base). The warning names each base it is missing from.

Rules 2–4, 8–9 and 11 also run on **every Save and Copy**, not only at Activate, through the same rule checker (D25). Rule 12's warning shows on the allowance's row, right after Save and in the Activate checks.

**Statutory: change from a date**

1. Future date, except a "late government notice" (Super Admin, reason mandatory), which creates arrears corrections.
2. Rate between 0 and 100% (a new row: above 0); ceiling > 0; age rule > 0; `move_to` in the same category, paid by the same side, and active.
3. A row can't be switched off while another active row moves its amount to it (e.g. Employer EPF, while EPS moves there at 58). Each category version keeps at least one active row.
4. Every row, old or new, has a name that is unique across all categories, and a report field. Neither may be empty.
5. *(round 2)* A row's name, Paid by and report field may change from a date. They are saved in the new version, and earlier credits keep the old values. A Paid by change shows a warning, and the impact preview shows the money moving between the worker and the company.
6. One version per category per date. A version already in force is never edited or cancelled.

**Settings**

1. Value matches the key's type and limits (e.g. Month days: Calendar, or Fixed with N between 20 and 31; hours between 1 and 24).
2. Future date; Month days changes only from the 1st of a month.
3. Only future rows can be cancelled.
4. *(round 3)* Cancellation windows: every window after the first has hours above 0, the hours go **down** from window to window (24 → 12 → 3), the % **never goes down** (0 → 25 → 50 → 100), and each % is between 0 and 100. The Piece Rate one-day wage is ₹0 or more.

**Vacancy publish**

1. Every company value is inside its limits, from the version in force today.
2. Legal limits in force today: block or warn, as above.
3. Minimum-wage hard stop (§6.3), run by the engine (not for Piece Rate).
4. A night shift needs transport safety confirmed (window from settings).

**Engine (runtime)**

1. Statutory only after check-out completes or the item is approved.
2. The deduction walls apply, and the lines always add up to the capped total (as today).
3. Running totals are locked per worker-month.
4. A saved credit is never recomputed; corrections are new credits.

---

## 12. Changes in vacancy and attendance

**Vacancy module**

- The create/update vacancy requests lose `bonusPercent`, `elAmount`, `overtimeRateMultiplier`, `overtimeBase`, `overtimeMinimumHours` and `nightAllowanceAmount`. They gain `payValues: [{componentId, value, startsAfterHours?}]`. *(Round 5: no base choice. Today's `overtimeBase` (BASIC / GROSS) has no replacement on the vacancy, because the Overtime base now comes from the Pay Structure, §18 AB. The backfill (V73) puts every existing vacancy on its type's base, and the check script lists the vacancies that had GROSS, so their overtime change can be seen. Today that is only dev/test data.)*
- `overtimeAllowed` (yes/no) **stays** on the vacancy. It is an engagement term that attendance reads.
- **Publish** calls `VacancyPayTermsService.lockAtPublish(...)`, which saves the period, the values and the quote. This replaces `VacancyCostCalculator` and the `cost_*` snapshot columns.
- The cost preview endpoint delegates to payroll's engine.
- The minimum-wage check uses the engine. The "salary minimum-wage check: days" (26) comes from settings as a legal limit, as today.
- The night window comes from settings, not the hardcoded constant.
- In `vacancy_type_field_config`, the rows for Bonus %, EL, overtime pay terms and Night allowance are no longer needed: the Pay Structure limits decide what the company sees (§4.5).
- Rate increase-only after the first applicant is unchanged.
- *(round 3)* `weekOffDays` stays where it is. The cost box reads it to show or hide Week-off Work Pay (§4.5).
- *(round 3, Phase 2)* The cancel and shorten actions call payroll's `CancellationCompensationService` for the quote and the confirm (§4.7). Vacancy sends the facts: the removed days, each day's shift start and the booked workers.

**Attendance module**

- `PayrollCreditSweepService`: for **salary** assignments it creates a credit for every employed calendar day (week-offs and festivals included), which is the week-off fix. Other types are unchanged. *(Step 1h-3: a day is credited by an event when it becomes final, through one routine, `AttendanceDayCreditor`; this sweep is now the "retry now" behind it and still pays the Salary week-offs, §18 AP-4, AP-8.)* *(Step 1h-4: the nightly job runs this sweep every night at 01:00 India time; "retry now" only runs it sooner, §18 AQ-4.)*
- `PayrollIngestionRequest` gets **smaller**. It loses bonus, EL and overtime terms, because payroll now reads the vacancy's locked terms itself using the new `vacancyId` field. It keeps only facts: dates, check-in/out, overtime minutes, units, trial and leave facts.
- Overtime "starts after" hours are read from payroll's vacancy terms, not from the vacancy.
- Grace period and auto-exit settings are read through the new `PayrollSettingLookup`, with the same values as before.

---

## 13. What gets removed, replaced or kept

**Delete as we replace** *(your decision, 19 Dec, §18 AD)*. Each Phase 1 step deletes the old code, API and tables it replaces, in the same commit. Nothing is left for a separate clean-up at the end, and nothing breaks in between. All old payroll data is test data, so no long "keep the old table just in case" period is needed. Before each commit I list exactly what that step drops.

*Already done before Phase 1 (V67):* the never-used `vacancy_cancellation` / `vacancy_cancellation_tier` placeholders and their 5 classes, the never-checked `vacancy.view_applicants` / `vacancy.assign_worker` permission codes, and 2 unused queries.

| Today | After the redesign | Removed in |
|---|---|---|
| `PayrollSplitCalculator` (fixed split in code) | **Replaced** by `engine/PayCalculator`. *(Done in 1f, with the old `payroll/application/PayrollCreditService`.)* | 1f |
| `PayrollRateType` enum + `payroll_rate` table + `/admin/payroll-rates` | **Replaced** by statutory tables (rates) + new `payroll_setting` (everything else) | 1c: the table, entity and API. The old rate lookup keeps its interface but reads the new tables (a thin adapter), so the old engine keeps working; 1f deletes the adapter with the old engine. *(Done in 1f.)* |
| Old `payroll_setting` shape + `/admin/payroll-settings` | **Reworked** into dated typed settings + new API | 1c |
| `PayComponent`, `PayComponentStatutoryMapping`, `StatutoryHead` + `/admin/pay-components` | **Replaced** by Pay Structures | 1b: the admin API (the old tables are renamed `legacy_*`). 1f: the entities, lookup and `legacy_*` tables. *(Done in 1f.)* |
| `DeductionType` enum | **Replaced** by the `deduction_type` table | 1c, with the old `worker_deduction.deduction_type` text column once the ids are filled |
| `VacancyCostCalculator` + vacancy `cost_*` columns | **Replaced** by the engine quote saved at publish. *(Done in 1e.)* | 1e |
| Vacancy pay columns (bonus %, EL, overtime multiplier, base, minimum hours, night allowance) | **Moved** to `vacancy_pay_component_value`. *(Round 5: except the overtime base, which is replaced by the Pay Structure's one Overtime base.)* *(1e: **dropped, not copied**: the backfill uses the version's defaults, §18 AH.)* | 1e, with the old request fields and the unused form-config rows |
| `designation.pf_enabled / esic_enabled / gratuity_enabled` | **Moved** to `designation_statutory_setting` | 1c: the columns, masterdata's statutory-settings endpoint and DTO fields; payroll and vacancy read the new table |
| Fixed component columns on `payroll_credit` | **Moved** to the line tables. *(Done in 1f.)* | 1f, with the clean start of old credit test data |
| Hardcoded night window (in `VacancyService`) | **Moved** to settings | 1c |
| Credit sweep, trial HELD/release/forfeit, piece-unit approval, deductions + walls + breakdown, anomalies, two-step month close, reports, minimum wage master | **Kept** and re-wired to the new engine and lines. *(Done in 1f: the sweep and the reports were reworked, §18 AI; month close and the minimum wage master are unchanged.)* | — |
| The attendance row's one approval (`approval_status`, `approval_reason`, `approved_by_admin_id`, `approved_at`) and its units approval columns; the `ApprovalReason` enum; `POST /admin/attendance/{id}/approve`, `/{id}/units/approve` and the daily report's `approvalStatus` filter | **Replaced** by the `attendance_approval` table (one row per decision) and the approvals queue (§18 AL-2, AO-12) | 1h-2 (V78, the decisions copied first) |

---

## 14. Migration plan

Flyway runs numbered SQL files once, in order, in every environment. The next free number is **V83** (V67 was the clean-up done before Phase 1; V66.1 is the 24 Dec deploy fix that runs before it). Applied migrations are never edited. We still follow **expand → move data → contract**, but **inside each step** *(your decision, §18 AD)*: the step's migration adds the new things, copies the data across, then drops the old things that step replaces. Every drop is copied first where there is anything to keep, and I list each one in the step's report before the commit.

| # | Step | Migration | What it does | Destructive? |
|---|---|---|---|---|
| V66.1 | deploy fix (24 Dec) | `reset_old_payroll_rates_and_settings_to_seeds` | Added after the first Azure deploy stopped in V70's guard on a tester's Employee PF rate (20% from 13-Dec-2026). Puts `payroll_rate` and the old `payroll_setting` back to their seed rows: deletes every row the old admin API added (`created_by` not `system`, or not dated 01-Jan-2026) and switches every seed row back to ACTIVE, so V70 copies only the starting values. Changes nothing on a fresh database. Its version sorts before V67, so a local database that already ran V67 or later must be recreated (Flyway refuses a lower version it hasn't applied) | Yes: rows testers added (the user confirmed on 24 Dec that Azure dev's data is test data) |
| V67 | Before Phase 1 | `cleanup_unused_placeholders` *(done)* | Drops the never-used `vacancy_cancellation` / `vacancy_cancellation_tier` placeholders (the Cancellation Compensation tables replace them) and the never-checked `vacancy.view_applicants` / `vacancy.assign_worker` permission codes. Stops with an error if either table holds a row | Yes (empty tables only) |
| V68 | 1a | `statutory_setup` | 4 statutory tables + seeds (EPF / ESIC / Gratuity), with the values of today's active `payroll_rate` rows (which match the spec) | No |
| V69 | 1b | `pay_structure_setup` | **Renames** old `pay_component` / `pay_component_statutory_mapping` to `legacy_*` (the old engine's entities point at the renamed tables until 1f); creates the Pay Structure tables; seeds 4 structures (version 1, effective 01-Jan-2026) from §4.1. Deletes the old `/admin/pay-components` API and its permission codes | Permission codes only |
| V70 | 1c | `payroll_setting_rework` | Reshapes `payroll_setting` (typed values incl. `value_json` + reason); copies the non-statutory `payroll_rate` keys; adds the new keys from §4.4 (incl. the Cancellation group and the night window). Then **drops** `payroll_rate` and the old `payroll_rate.*` / `payroll_setting.*` permission codes | Yes: `payroll_rate` (values copied first) |
| V71 | 1c | `deduction_type` | New table + seeds; `worker_deduction.deduction_type_id` filled from the old text column, then the text column is **dropped** | Yes: one column (copied first) |
| V72 | 1c | `designation_statutory_setting` | New table, filled from the designation booleans, then the 3 boolean columns are **dropped** | Yes: 3 columns (copied first) |
| V73 | 1e | `vacancy_pay_terms` | Lock tables; every already-published vacancy gets a period on version 1 of its type, with its current values. Then the old vacancy pay and `cost_*` columns and the unused form-config rows are **dropped**. *(As built: the version in force on the publish date, with that version's **default** values, because nothing old is kept (§18 AH); plus the draft-picks table `vacancy_pay_value`.)* | Yes: columns (not copied) |
| V74 | 1f | `payroll_credit_lines` | **Clean start:** deletes the old payroll **test** data (credits, their deduction lines, anomalies, month-close rows), because today's credits use the old fixed shape. Then the new credit columns + line tables + running totals + eligibility *(round 5: normal tables, §9.7)*. Then **drops** the old credit columns and the `legacy_*` tables. *(As built: also resets `worker_deduction.applied_at`, deletes the two old-engine setting rows `DEFAULT_BONUS_PERCENT` / `DEFAULT_EL_PERCENT`, renames `gross_earning` → `gross_amount`, adds `fund_total` with a CHECK that the net adds up, allows `MISSING_DOB` and makes worker-level anomalies unique while open, §18 AI-10, AI-17, AI-21.)* | **Yes: data + schema** |
| V75 | 1f | `assignment_payroll_settled` | *(Added while building 1f.)* `vacancy_application.payroll_settled_at` (the sweep's "finished for payroll" stamp, §18 AI-19, AI-28) and the index the sweep's list uses. No data change | No |
| V76 | 1g | `vacancy_type_rules` | Drops the Field Config table and permission; `vacancy_type_rule` with each type's payout frequency; payout frequency NOT NULL (§18 AK) | Yes: Field Config |
| V77 | 1g | `vacancy_trial_unit` | One trial unit per type: clears values saved in the unused unit, then a CHECK (§18 AK-8) | Yes: unused values |
| V78 | 1h-2 | `attendance_approval` | The decisions table; copies the decisions held on attendance rows, then **drops** the old approval columns; the normal-day mode; overtime Manual by default; the earliest check-in and forgotten check-out cut-off settings (§18 AL-2, AL-10, AM-12, AO) | Yes: 7 columns (copied first) |
| V79 | 1h-3 | `credits_on_events` | `payroll_credit.payroll_month`, the month a credit is paid in (existing credits get their work month; then NOT NULL, two CHECKs and two indexes); the `attendance_pay_progress` table (one settled mark per assignment, deleted with its application); a check that no request other than overtime or week-off work is pending on a day that already has a credit: it stops the migration if one is (none is expected; re-seed that database) (§18 AP-2, AP-5, AP-6) | No |
| V80 | handover (24 Dec) | `backfilled_pay_terms_from_first_day` | A fix to V73's backfill, found by testing the upgrade on a copy of real data: each backfilled pay terms period starts on the vacancy's first day (the earliest of its start date, its first attendance day and its publish day) instead of its publish day, so attendance from before the publish day can be credited by the first "retry now" (otherwise: "No locked pay terms for this vacancy on …" and nothing credited for that assignment). Only V73's rows (`PUBLISH` with `{"backfilled": true}`) change. | No (moves a start date earlier) |
| V81 | 1h-4 | `background_jobs` | `scheduled_job`: one row per background job, its lease (so one app copy runs it at a time) and its last run (outcome, summary or error, and the last period it finished, §18 AQ-9); `event_publication_dead_letter`: the events the outbox job gave up on after 8 tries, with the same columns as `event_publication` plus `dead_lettered_at` (AQ-5); the `BILLING_DAY` Payroll Setting, 5 from 01-Jan-2026 (AQ-1). The two tables are additive, but the `BILLING_DAY` row isn't harmless to the V80 app version: while it still runs during the deploy (or after a rollback to a pre-V81 image), its Payroll Settings screens answer 500; everything else keeps working. Rollback steps: §18 AQ-12 | No |
| V82 | 1i | `salary_money_pending_released` | `payroll_credit.status` becomes the money state (`HELD` / `PENDING` / `RELEASED` / `FORFEITED`); the existing rows are mapped by step 1i's start rule, not deleted (§18 AR-18). New `vacancy_type` (filled from each credit's vacancy), `released_at`, `release_kind` and the CHECKs that tie them together; `payroll_month_close` records who released and who fully closed (empty = the System); new `payroll_exit_release`, with markers for the Salary assignments whose worker has already left, whose Pending is released at exit; the (company, payroll month) index replaced by (payroll month, company) plus a partial index on the Pending credits; the `payroll.close_month` permission's label | Yes: `payroll_credit.payroll_month_close_id` and its foreign key (derivable from the company and payroll month), the status default `'OPEN'`, the old status CHECK and index (re-created with the new values and columns). The V81 app version still serving during the deploy can't read the new statuses, so its credit and month-close calls fail until the new version takes the traffic; going back to a pre-V82 image needs a database restore or a re-seed (HANDOVER.md, "Background jobs"; §18 AR's known limits) |
| V8x | Phase 2 | `cancellation_compensation` | The 3 cancellation tables (§9.5) | No |

Each migration ships **with** the code that uses it, in the same change, because Hibernate schema validation would otherwise fail.

---

## 15. Testing plan

| Kind | What it proves |
|---|---|
| **Golden spec tests** (engine unit tests) | Every example in §6 gives exactly the spec's numbers: ₹100/hour, ₹1,000/day, ₹20,000 salary, ₹210 low day, the PF cap ₹1,750 → ₹50, EPS at 58, ESIC half-year, the 50% add-back, festival, arrears, the Included bonus on two rows (Example 12), week-off and festival per event (Example 13) |
| Engine unit tests | Every method and built-in rule, Balance of Pay Rate (always last, takes the rest, never below 0), allowance order and "only components worked out before", the low-day squeeze with several Included benefits, the bonus government ceiling (Salary capMonth, daily per credit), "Paid when" events and their units, the order of steps, rounding, edge cases (0 pay, very high pay, missing minimum wage) |
| **Rule checker unit tests** *(round 2)* | The 100% check (seeds 81.665%; 30% allowance refused, 15% fits; upper limit 20% → 87.5%), methods per kind and per Included / Not included, base lists (the balance never offered to an Included benefit), the balance always last and active, and the same results through Save, Copy, Activate and the form-rules API |
| *(round 5)* Overtime base and the new-allowance warning | Overtime has one base: nothing ticked is refused at Save **and** at Activate (it would pay ₹0); every Breakup row is offered, the balance too; "starts after" lower ≤ default ≤ upper. Ticking Basic + HRA changes the hourly rate (Daily ₹1,000: 750 ÷ 8 × 2 = ₹187.50). The vacancy form shows the base read-only, with nothing to pick (Basic Pay: ₹125.00 an hour). The warning: the seeds have none; a 2% allowance missing from Week-off, Festival and an Overtime base that holds the balance is warned about, never blocked; a base without the balance (Bonus) is not named; ticking it in clears it |
| Cancellation tests *(Phase 2)* | Every window edge ("within 12 h" includes exactly 12 h), no applicant = 0%, one-day wage per type, the setting version at confirm time, a double click confirms once, part payments split in proportion, never paid twice for one company payment, nothing shown to workers before payment. *(round 5)* **Only the first removed day is charged**: Daily ₹1,000, 5 workers, shortened at 14:00 to today, tomorrow starts in 19 h → ₹1,250.00; with an extra "within 48 h: 10%" window the second day is still free (₹1,250.00, not ₹1,750.00); the order of the removed days doesn't matter; a 7-day booking cancelled 10 h before costs one day; one share per worker. A night shift's day is its check-in date |
| *(round 5)* Scale tests | They wait with the scale work (§8.3 "When to look again"). Phase 1 still tests that a repeated credit request, or an event handled twice, pays nothing extra, plus the concurrency test below, because those protect money, not speed |
| Integration tests (Testcontainers, real PostgreSQL) | Migrations run on an empty database; seeds (9 built-ins per structure, 8 for Piece Rate, none twice); draft/activate rules; names saved per version (a rename keeps bases, company values, locks and payslips linked); statutory row on/off, add-row, and name / Paid by / report-field change from a date; vacancy lock at publish; move tool; follow-the-date (a mid-month change applies from its date, closed months are unchanged) |
| **Concurrency test** | Two credits for the same worker and month at the same time never break the PF cap |
| **Preview = payroll test** | Try it and the vacancy cost preview give exactly the same numbers as a real saved credit for the same inputs |
| Salary month tests | Calendar vs Fixed, joining mid-month, absences, EL days, the week-off fix (₹20,000, not ₹17,419.35) |
| Regression | Existing vacancy, attendance, deduction, month-close and report tests are updated and stay green |
| Authorization tests | SA-only endpoints refuse normal admins; view permissions work |
| Modulith verify | No module loops |

Tests are reported as passed only after they have actually run.

---

## 16. Phases

**Phase 1: Foundation (setup + engine + credits).** Each step is a small, complete, tested slice.

| Step | What | Done when |
|---|---|---|
| 1a | Statutory tables, seeds, APIs | Categories, versions and rows work through the API, with tests. **Done 19 Dec:** V68, `payroll/statutory/`, 82 tests; API in `docs/payroll-api.md` §6.9. Nothing reads the new tables until 1c |
| 1b | Pay Structures: tables, seeds, the rule checker (incl. the 100% check) + form-rules and validate APIs, draft / activate, copy, Try it with the "Paid per event" table | All 4 structures seeded; Try it matches Examples 1–3, 12 and 13; Save, Copy and Activate give the same rule results; the old pay-components API is deleted. **Done 21 Dec:** V69, `payroll/paystructure/` and `payroll/engine/`, 538 tests there (full run on 21 Dec after the final review fixes: 1,746 tests, 0 failures); API in `docs/payroll-api.md` §6.10. The old pay-components API and its 6 permission codes are deleted, and the old tables are renamed `legacy_*`. Routine build choices: §18 AE. Nothing but Try it and Activate's sample reads the new tables until 1e |
| 1c | Settings rework, deduction types, designation switches | Attendance and vacancy still read their settings; deductions use type ids; `payroll_rate`, the old rates and settings APIs, the deduction enum, the designation booleans and the hardcoded night window are deleted. **Done 21 Dec:** V70 (`payroll/settings/`, 26 keys), V71 (`payroll/deduction/`), V72 (`payroll/statutory/` switches); APIs in `docs/payroll-api.md` §6.6, §6.7, §6.11. Today's engine and the vacancy cost read the statutory rates from the Statutory screen (U3), the deduction walls, night window and every other number from Payroll Settings, and the switches per date. Full run on 21 Dec: 1,798 tests, 1 error in an unrelated company test (a random GST number already in the test database; it passes on rerun). Routine build choices and the 1c decisions U1–U3: §18 AF |
| 1d | Engine + golden spec tests | Every §6 example passes. **Done 21 Dec:** `payroll/engine/` works out real credits (Salary day, overtime, week-off work, festival work), statutory caps from per-row running totals, and comes with pure helpers for the age rule, ESIC half-years, the Salary month formula, Cancellation Compensation and arrears. `PayrollSpecExamplesTest` checks Examples 1–10, 12–14 (Example 11 is about saving credits: 1f). Try it is unchanged. No database or API change. Routine build choices: §18 AG |
| 1e | Vacancy: pay options, cost preview, lock at publish, minimum-wage check via engine, backfill | Publishing locks terms; preview = engine; the old cost calculator and vacancy pay columns are deleted. **Done 21 Dec:** V73 (`vacancy_pay_value` for the company's picks; `vacancy_pay_structure` + `vacancy_pay_component_value` for the lock; backfill of every published vacancy with its version's default values; 11 vacancy pay columns and the BONUS_PERCENT / EL_AMOUNT / NIGHT_ALLOWANCE field-config rows dropped). Payroll's `VacancyPayQuoter` runs the engine for one worker; publish refuses on a minimum-wage, Bonus or EL block and locks version, values and quote; attendance reads Overtime "starts after" from the lock. New endpoints: pay options, cost preview (form values), a vacancy's pay terms (`docs/payroll-api.md` §6.12); the vacancy cost preview returns the same quote. `VacancyCostCalculator`, `VacancyCostBreakdown` and `WageBase` are deleted; Salary credits carry no Bonus or EL until 1f. Devseed V1 and V8 raised to ₹850 to pass the new check. Full run: 1,871 tests, 0 failures. Routine build choices: §18 AH |
| 1f | Credits on the new engine: lines, running totals, salary month formula + week-off fix, versions saved | A full test-mode month runs end to end on dev; the old payroll code and tables are deleted. **Done 22 Dec (commit `6174965`):** V74 (clean start; new credit columns incl. `trial` and `fund_total`; `payroll_credit_earning`, `payroll_credit_statutory`, `payroll_running_total`, `statutory_eligibility`; old fixed columns and the `legacy_*` tables dropped) and V75 (`vacancy_application.payroll_settled_at`). The credit writer, reads and line tables live in `payroll/credit/`; credit types DAY, SALARY_DAY, OVERTIME, WEEK_OFF_WORK (+ `trial` flag); Salary pays every employed day incl. week-offs; worked week-offs and approved overtime get their own Extra Pay credits; trial HELD / release / forfeit and settling in the reworked sweep (close-out first, up to yesterday, result object); reports rebuilt from the lines (payable credits only). The old credit service, `PayrollSplitCalculator`, the legacy rate / pay-component lookups and `DEFAULT_BONUS_PERCENT` / `DEFAULT_EL_PERCENT` are deleted. API changes: `docs/payroll-api.md` ("Breaking changes in step 1f"), `docs/attendance-api.md` §4.6. Tests (21 Dec): full suite **2,013 run, 0 failures, 0 errors** (unit + integration on PostgreSQL, V74/V75 migrated); after the adversarial review's fixes (close-out gap behind a later check-in, Salary week-off before day 1 = `FIRST_DAY_PENDING`, soft-deleted workers credited, overtime re-checked after a check-out edit, month figures no longer rounded up by the day lines' leftovers, a forfeited credit no longer blocks that day's recurring deduction, report test on real swept credits, seeder end-date guard) **2,026 run, 0 failures, 0 errors**. Dev month check: the dev seeder on a fresh scratch database credited every employed day up to yesterday (551 credits over 14 assignments, 0 problems; the 3 waiting assignments wait on approvals the seed leaves pending): the passed unpaid trial was released, the failed one forfeited, the 4 finished assignments settled, 4 company-months fully closed; every credit header equals its lines, the running totals equal the saved statutory lines, Employee PF never passes ₹1,800 a month, and the payslip, earning calendar, salary sheet, ECR/ESIC file and credit list/detail APIs answer from the lines. Found on the way (rules, not code bugs; see §17 items 4 and 18): with a ₹900/day minimum wage a ₹26,000 salary passes the 26-day publish check but gets a minimum-wage top-up every month (₹27,000 paid in a 30-day month), so the seed now uses ₹28,000; employer EPF/EPS/EDLI rows have no seeded wage ceiling, so EPS is 8.33% of the full wage. Routine build choices and the open questions for the PO: §18 AI |
| 1g | Vacancy form rules (§18 AJ-1 to AJ-6, migrations V76 and V77): delete Field Config; `vacancy_type_rule` with each type's payout frequency; the overtime switch only with an active Overtime Pay; Bonus and EL never inactive; trial unit check, lock at publish and fit check | The Field Config screen, API, table and permission are gone; the server sets every vacancy's payout frequency from its type; the rules are enforced on save and at publish; tests, docs and Postman updated. **Built and tested 22 Dec (commit `30523e2`):** V76 (Field Config dropped, `vacancy_type_rule`, payout frequency NOT NULL), V77 (one trial unit per type, CHECK); the type-rules API; overtime and trial checks on save and at publish (the trial cap again at publish, the fit counted from today, and checked again when a published vacancy's start moves later); Bonus and EL always active; an adversarial review's findings fixed; choices in §18 AK |
| 1h | Credits on events (§18 AJ-7 to AJ-18): credit at check-out or approval; part days by the share of the shift; overtime as its own approval; the normal-day mode, Reject and bulk approve; the forgotten check-out job, the nightly jobs and the billing-day backstop; credited days locked; late approvals into the next open month; the bugs found on 22 Dec | No admin sweep in normal use (it stays as "retry now"); a test month runs end to end on the jobs alone. Built in four sub-steps, 1h-1 to 1h-4 (§18 AL-1). 1h-1 built and committed 22 Dec (`1a2ebc5`; choices §18 AM); 1h-2 built and committed 22 Dec (`5283c95`; answers §18 AN, choices §18 AO); its follow-up (AO-Q1 to AO-Q4) built and committed 23 Dec (`b4f4b10`; §18 AO). **1h-3 built and tested 23 Dec (2,880 tests pass), committed `40e15ef`:** V79 (`payroll_credit.payroll_month`, the `attendance_pay_progress` settled mark, a check that no request that can no longer be decided is pending on a credited day); each day is credited by an event when it becomes final, and the sweep is the "retry now" behind it; a credited day is locked (422 `DAY_CREDITED`) and a settled assignment refuses attendance changes; a day credited after its month's full close counts in the next month that isn't fully closed; a month can be closed only once it has ended; payslip, salary sheet and ECR/ESIC by payroll month (answers and build choices §18 AP). **1h-4 built and tested 24 Dec:** V81 (`scheduled_job`, the lease that lets one app copy run each job; `event_publication_dead_letter`; the `BILLING_DAY` Payroll Setting, the 27th key). An hourly job (5 past every hour) flags the open days whose check-out has closed as forgotten check-outs; a nightly job (01:00 India time) silently approves the leave nobody answered, approves on billing day what is still pending from earlier months (`SYSTEM_APPROVED`), and runs the payroll walk; an outbox job (every 15 minutes) retries failed events with a back-off, moves them to the dead-letter table after 8 tries and deletes finished ones after 7 days; a Payroll Settings change that leaves published vacancies' overtime out of reach shows a warning. "Retry now" stays as an optional "run it sooner" (choices §18 AQ) |
| 1i | Salary money (§18 AJ-19 to AJ-22): Pending / Released, "Release last month", the automatic release at the window end, release at exit | Salary credits stay Pending until released; Daily, Hourly and Piece rate credits are Released at once. **Built 24 Dec, tested 25 Dec (V82; the full suite of 3,157 tests passes; the decisions and your six answers: §18 AR):** a credit's status is its money state (`HELD` / `PENDING` / `RELEASED` / `FORFEITED`, with `releaseKind` `AT_ONCE` / `MONTH_RELEASE` / `EXIT` and `releasedAt`), keyed on the vacancy type stored on each credit; "Release last month" is the earnings close, safe to repeat (200 `changed: false`, no more 500), for one company or all (new `POST /month-close/all-companies/{yearMonth}/close-earnings`); the nightly job's new fourth step releases last month on billing day when nobody did (never a full close), and each nightly step now runs even when an earlier one fails; a leaver's Pending is released at once by a new listener (`attendance.release-pay-at-exit`) and by the walk (an exit marker per Salary assignment, also when the vacancy's end date passes); close fully needs a released month and its billing day, and moves no credit; the month view always answers 200 with Pending and Released totals and who released and fully closed; a new month overview lists one month's companies; the payslip and salary sheet show Pending and Released; Billing day is limited to 2 to 7. The existing data is mapped, not deleted (§18 AR-18) |

**Phase 2: Month end and outputs**

- Month-end rounding per worker; Fixed-mode adjustment line.
- Payslip, earning calendar, salary sheet, ECR/ESIC file, invoice data, all from the lines. *(1f already builds the four reports from the lines, §18 AI-18; per-line month-end rounding and the invoice data stay here.)*
- Correction and arrears credits *(step 2a, §18 AS)*. *(22 Dec, §18 AJ-16: first in line after step 1i; until then a credited day is locked.)*
- Move tool and break-lock.
- Impact previews and notices to companies.
- Minimum-wage top-up billing and alerts.
- The company **festival calendar** (company-owned, §7.7) and Festival Pay.
- **Cancellation Compensation** (§4.7): quote and confirm from the vacancy's cancel / shorten, its tables, the admin's pending list, and the payout after the company pays. The payout part needs the billing module.
- *(No separate clean-up any more: each Phase 1 step deletes what it replaces, §13 and §18 AD.)*
- Update `docs/payroll-api.md`, `docs/vacancy-api.md` and Postman.

**The Phase 2 order** *(approved 25 Dec)*:

1. **2a** Correction and arrears credits (§18 AS), in three sub-steps (table below).
2. **2b** Month-end rounding per worker, and the Fixed-mode adjustment line (§17 item 7).
3. **2c** The reports from the lines with per-line month-end rounding: pay slip, earning calendar, salary sheet, ECR/ESIC file (§17 items 28 and 33).
4. **2d** Impact previews and notices to companies for statutory, minimum-wage and Payroll Settings changes. The minimum-wage back-dating fix comes just before it (§18 AS-34).
5. **2e** Move tool and break-lock (D11), with 2d's preview.
6. **2f** The company festival calendar (§7.7) and Festival Pay. It can run alongside 2b to 2e.
7. **2g** Minimum-wage top-up alerts.
8. **2h** Cancellation Compensation: quote and confirm, its tables and the admin's pending list.

The parts that need billing wait for the billing module and the wallet: the invoice data, the Cancellation Compensation payout and billing the minimum-wage top-up.

**Phase 2 steps:**

| Step | What | Done when |
|---|---|---|
| 2a-1 | The correction engine (§18 AS), payroll only and nothing visible: V83 (the `payroll_correction` approval record; corrections may be negative; one original per day and type, any number of corrections); the replay of a saved credit from its pinned inputs, with the reproduce guard; target minus posted; the month and start rules; the wage-ceiling rule and its limited part; deductions flagged, never changed; one post per approval, and the fingerprint; `PayrollCorrectionService` (preview, then post) | A credited day can be corrected through `PayrollCorrectionService` in every case of §18 AS (more pay, less pay, Absent, a chain of corrections, overtime, Piece Rate units, Salary before and after its month's release and at exit, unpaid trials, the PF ceiling, deductions over the walls, a repeat, a changed fingerprint), and a saved credit of every type replays exactly. Only tests call it. **Built and tested 25 Dec (V83; the full suite of 3,330 tests passes; a code review's fixes: §18 AS-36, AS-42).** |
| 2a-2 | Attendance correction requests (V84): preview, submit, approve and reject, with maker and checker, a reason and the ₹5,000 rule, in place of the credited-day refusals (settled assignments too); the corrected overtime minutes; the billing day skips corrections; the worker-month net anomaly; the reports (the credit chain and a corrections list, the pay slip's Corrections block, salary-sheet days, ECR/ESIC wages); docs and Postman (§18 AS) | An admin corrects a credited day end to end, and the screens and reports show it. Not started |
| 2a-3 | Late-notice arrears (V85): one arrears correction per affected credit for a statutory rate change, in the first month that isn't released (§18 AS-22) | Example 9 posts its arrears (₹10,000 × 0.25% = ₹25 in May), and a re-run posts nothing new. Not started |

**Phase 3: Later**

- Per-company and per-vacancy Pay Structures.
- PT/LWF, with a slab calculation method.
- Government file templates (§15.8).
- Zoho pro-rata and taxable flags.
- Joining up with the funds payout module (§11).
- Several Overtime base options for the company to pick, if they are ever needed (§18 AB).

**When needed: scale work** *(round 5, §18 AA)*. Monthly partitions, lean rows, batch inserts, background jobs with the `payroll_job` table, timers safe with several app copies, a connection budget, outbox clean-up, a version cache, and a load test with 50,000 fake workers. §8.3 "When to look again" says when each is needed. Review the list by **mid-March 2027**. *(Timers safe with several app copies and the outbox clean-up are built in step 1h-4, §18 AQ.)*

---

# Part C: Open points

## 17. CA and lawyer must confirm

The engine will do what the screens say, so these answers change **data, not code**. Until the answers arrive, the spec's values are seeded and marked "CA to confirm".

| # | Question | Who |
|---|---|---|
| 1 | The tick defaults (§3.1), especially HRA and Conveyance excluded from ESIC | CA |
| 2 | ESIC worked out on Basic only (§2.1 note) | CA |
| 3 | ESIC eligibility for daily and hourly workers: which wage figure decides it at the start of a half-year? | CA |
| 4 | Wage ceilings for employer rows (EPS, EDLI, Admin Charges). The spec gives a ceiling only for Employee PF | CA |
| 5 | The basis for EPF admin charges | CA |
| 6 | EPS at 58: "from the 1st of the next month", with the whole share moving to EPF | CA |
| 7 | Rounding per row (the spec says once at month end, upward). *(step 1f)* Day lines keep 6 decimals; each month figure is rounded to 3 decimals first, then up to the paisa, so the day lines' leftovers never add a paisa (₹15,000 over 31 days shows ₹15,000.00) | CA |
| 8 | The 50% rule: per credit (today) or per month? Which components count? Does it apply to Gratuity? Overtime credits skip it? It always triggers for salary with bonus and EL on top (Example 2) *(25 Dec, step 2a: interim answer: a correction claims and refunds no deduction; when the corrected day no longer leaves room under the walls for the deductions the original took, staff are flagged (`DEDUCTION_OVER_WALL`) and settle it by hand, §18 AS-21; CA to confirm.)* | CA |
| 9 | Bonus: methods, legal min/max (8.33% / 20%), the government ceiling on its base (max of ₹7,000 or minimum wage × days in month), 30-day eligibility, earnings ceiling | CA |
| 10 | Bonus on Extra Pay (e.g. on Festival Pay): added on top? | CA |
| 11 | EL: the floor (1.25 days a month?), the value of an EL day in Fixed mode, conversion when leaving | CA |
| 12 | Overtime below 2×: warn or block? The minimum threshold? | Lawyer (spec §18.1) |
| 13 | Gratuity 4.81% on every invoice; eligibility period (fixed-term vs regular) | CA / Lawyer |
| 14 | Piece rate without minimum-wage top-up | Lawyer (spec §18.1) |
| 15 | The minimum-wage top-up formula (how Basic and Benefits are recalculated) | CA |
| 16 | Arrears for late notices, as correction credits in the current month *(25 Dec, step 2a: interim answer: one arrears correction per affected original credit, in the first month that isn't released, for rate changes only (the saved base × the rate difference); a notice that changes a ceiling, a base, eligibility or Paid by gets no automatic arrears and shows a warning; built last, in step 2a-3, §18 AS-22. How a correction meets a wage ceiling: §18 AS-20; CA to confirm.)* | CA |
| 17 | Fixed-26 mode legality: a month with many absences can reach ₹0 even with some work | CA |
| 18 | The day counts for minimum wage: 26 for the salary check at publish; "days in the month" for the salary Basic floor (§2.3) | CA |
| 19 | Festival and national-holiday pay for daily / hourly / piece workers; night shifts for women | Lawyer (spec §18.1) |
| 20 | Bonus and EL paid with daily credits ("advance bonus", EL encashment) | Lawyer (spec §18.1) |
| 21 | Food and custom deductions without worker consent | Lawyer (spec §18.1) |
| 22 | Unpaid trials *(22 Dec: on every vacancy type, §18 AJ-1)* | Lawyer (spec §18.1) |
| 23 | Company terms: legal changes apply from their official date | Lawyer |
| 24 | *(round 2)* A statutory row's **Paid by** changed from a date, e.g. the company paying a worker's share (or the reverse): is it allowed, and how must it be shown in the ECR / ESIC files? | CA |
| 25 | *(round 3)* The bonus **government ceiling** for daily, hourly and piece credits: is a per-credit cap of max(₹7,000, minimum wage × days in month) ÷ days in month right? (Salary uses the monthly figure.) | CA |
| 26 | *(round 3)* GST on cancellation charges (the spec's own CA list) | CA |
| 27 | *(round 4)* How long must payroll records be kept, and in what form: credits and their lines, payslips, ECR / ESIC files, wage registers? This decides when old records may be archived or moved to cheaper storage | CA + lawyer |
| 28 | *(step 1f)* ECR / ESIC file **wages**: today each field's wages = the sum of the lines' bases, uncapped, including the base of a row moved at age 58 or cut by the wage ceiling (seed run: ₹17,726.48 EPF wages against a ₹1,800 employee contribution). Must the ECR "EPF wages" / "EPS wages" be capped at ₹15,000, and which base goes in each column? *(25 Dec, step 2a: interim answer: a correction's base difference counts as wages in the month it is paid, and a day corrected to Absent drops out of the salary sheet's day count; the CA is to say what the files show when a month's wages come out negative, §18 AS-23; CA to confirm.)* | CA |
| 29 | *(22 Dec, §18 AJ-4)* Bonus and EL can never be made inactive: right for every company (Bonus Act coverage, EL rules)? | CA |
| 30 | *(22 Dec, §18 AJ-8)* Part days paid by the share of the shift, the unpaid lunch taken off in proportion, and the minimum-wage floor shrinking by the same share | CA / Lawyer |
| 31 | *(22 Dec, §18 AJ-9)* Shifts longer than 8 paid hours: are the hours beyond the normal day overtime by law (spec p.20 note)? The Salary overtime rate stays on the 8-hour normal day | Lawyer |
| 32 | *(22 Dec, §18 AJ-12, AJ-15, AJ-20, AJ-21)* Payment deadlines: the Code on Wages (daily wages at the end of the shift, monthly by the 7th, leavers within two working days) against days held for company approval, the billing-day backstop and a Salary release window ending on billing day (the 5th by default). *(24 Dec, step 1i, your answers to its questions 3 and 4:)* (a) Billing day is limited to 2 to 7 until the lawyer answers (it was 2 to 28), so the automatic Salary release always comes by the 7th (§18 AR-24); widening it later is a one-line change. (b) A leaver's last days still waiting for approval (for example a forgotten check-out flagged at the ending) are released the moment they are approved, which can be later than two working days after the exit; the only backstop is the billing-day system approval (§18 AR-26). Is that acceptable, or must the system approve them (or warn the company) within two working days? | Lawyer |
| 33 | *(22 Dec, §18 AL-9)* A credit approved after its month's full close goes into the next open month: may its PF / ESIC (and their monthly wage limits) count in that month, as the government files for the month it is paid in? *(Built in step 1h-3 as AL-9 says: such a credit counts in its payroll month, running totals included, §18 AP-2. Still open for the CA.)* *(25 Dec, step 2a: interim answer: a correction's PF / ESIC difference counts in the month it is paid in too; an increase is cut to that month's headroom under the wage ceiling and flagged (`CORRECTION_LIMITED`), and a decrease lowers that month's total, never below zero, §18 AS-20, AS-26; CA to confirm.)* | CA |
| 34 | *(25 Dec, §18 AS-24)* A correction made after a month's invoice was raised goes on the next month's invoice, and a raised invoice never changes or is reissued: right? *(Interim answer; built with billing.)* | Lawyer |
| 35 | *(25 Dec, §18 AS-10)* A correction that lowers pay already released is recorded "to recover": within which legal limits may the wallet recover it from later pay? *(Needed by the wallet step.)* | Lawyer |
| 36 | *(25 Dec, step 2a-1, §18 AS-4, AS-20, AS-26)* A correction paid in a later month than its day: the corrected day is worked out with the month totals of the original's moment, so the original month's PF ceiling, as it stood then, also limits an increase, and the month it is paid in cuts it again. Should only the month paid in count (as AS-20 says), or both? *(Built: both. A decrease or a reversal is exact either way. To settle before step 2a-2 lets a person post a correction.)* | CA |

---

<a id="18-decisions"></a>

## 18. Decisions made while writing (A–AD decided; AE–AI made while building steps 1b–1f; AJ decided 22 Dec; AK made while building step 1g; AL decided 22 Dec for step 1h; AM made while building step 1h-1; AN decided 22 Dec for step 1h-2; AO made while building step 1h-2 and its follow-up; AP-1 to AP-3 decided 22 Dec for step 1h-3, AP-4 to AP-10 made while building it; AQ made while building step 1h-4; AR designed for step 1i and approved 24 Dec, with your answers; AS designed for step 2a and approved 25 Dec, with your answers)

These are **not** in our agreed list (§2). I chose what looked simplest and safest, and you reviewed each one. *(Round 4: you approved S–X and decided Y and Z. Round 5: you approved A–R and decided AA, AB and AC. 19 Dec, before Phase 1: you decided AD. A to AD are decided. 21 Dec: AE, AF, AG, AH and AI list the routine choices made while building steps 1b, 1c, 1d, 1e and 1f; they wait for your review. AI also lists eleven open questions for the PO. 22 Dec: you approved every recommendation of the credit-at-check-out discussion; AJ records them and answers AI's questions. AK lists the routine choices made while building step 1g; they wait for your review. 22 Dec: you approved all ten recommendations of the step 1h design; AL records them. AM lists the routine choices made while building step 1h-1; you approved them and both recommendations on 22 Dec. 22 Dec: you chose all four recommendations for step 1h-2's questions; AN records them. AO lists the routine choices made while building step 1h-2; you approved them on 22 Dec. 22 Dec: you chose all three recommendations for step 1h-3's questions; AP-1 to AP-3 record them. AP-4 to AP-10 list the routine choices made while building step 1h-3 (23 Dec); they wait for your review. 23 Dec: you kept AP-8's Salary week-off wait. AQ lists the routine choices made while building step 1h-4 (24 Dec); they wait for your review. 24 Dec: you approved step 1i's design with your answers; AR records it. 25 Dec: you approved step 2a's design with the recommended answers to its 16 questions; AS records it, and AS-35 to AS-42 list the routine choices made while building step 2a-1; they wait for your review.)*

| # | My choice | Why |
|---|---|---|
| A | A new vacancy gets the Pay Structure version **in force on its publish day**. | One clear rule, the same as the lock moment (§6.4). |
| B | The company's pay fields come from the Pay Structure limits: lower = upper means the field is **hidden** and the fixed value is used. This replaces the old form-config rows for Bonus %, EL, Overtime terms and Night allowance. | One place to manage, with no two switches that can disagree. It is the same as the spec's "admin floor applies silently" (§2.1). |
| C | "Overtime allowed? yes/no" **stays on the vacancy**. Multiplier, base and "starts after" hours move into the Overtime component. | "Allowed" is an attendance rule; the rest is pay. |
| D | The festival multiplier is set by the company **per festival** (§7.7), inside the Pay Structure limits. The festival calendar does not exist yet, so it goes in Phase 2. | Follows the spec. |
| E | Festival Pay = **(multiplier − 1) × day pay**, so the day totals multiplier × day pay ("2 days, never 3"). | Matches §7.7 for salary, and works the same for daily. |
| F | Benefits on Extra Pay (e.g. Bonus on Festival Pay) are **added on top** of it. | Extra Pay is never part of the rate. CA item 10. |
| G | **One settings table** for everything dated (numbers and choices) replaces `payroll_rate` + the old `payroll_setting`. The attendance and vacancy keys move along unchanged. | One screen, one API, one lookup. |
| H | *(updated 19 Dec)* "Salary minimum-wage check: days = 26" stays as its own setting, now under **Legal limits**, and is used only for the publish check (today's behaviour). The Month days setting only changes the absence cut. | Keeps today's legal comparison; follows the spec's formulas literally. CA item 18. |
| I | Bonus & EL payout (with each credit, or into the fund) is a **dated setting**, not part of the Pay Structure. | It is on the lawyer's list. If the law forces a switch, it must apply to everyone from a date. |
| J | Payroll Settings changes are **Super Admin only**, like Statutory. | They change money for everyone. |
| K | Designation statutory switches move to payroll (one row per category, dated). | Masterdata can't depend on payroll (that would be a module loop). |
| L | The old `pay_component` table is **renamed** to `legacy_pay_component`, not deleted, to free the name. | Nothing is lost; the old engine reads it until step 1f, which drops it (§18 AD). |
| M | A past date on a statutory change is allowed **only** as a "late government notice" (Super Admin + reason). It creates arrears; nothing saved is recomputed. | Matches D12 and §3.3 / §9.5. |
| N | Unpaid-trial (HELD) credits don't count toward caps until released. Overtime credits skip the 50% add-back. | Both are today's behaviour. |
| O | The company limits in the seeds (overtime 1×–3×, EL 1.25–3 days, salary bonus up to 20%, week-off 1×) are **placeholders** for the PO. | The spec doesn't give them. |
| P | **Payslip rounding** (found while building the mockup). At month end each earnings line is rounded to the paisa, and any paisa left over goes to the Balance of Pay Rate line, so the lines always add up to the gross. Each statutory row is rounded by its own rule (default: up to the rupee). Then the net is rounded up to the rupee as its own line. | Without this, two half-paise can make the lines add up to ₹24,950.01 while the gross says ₹24,950.00. It only changes how the month is shown and stored; statutory is already worked out per credit. CA item 7. |
| Q | *(decided in round 2: keep the fixed list)* **Other Extra Pay** ("+ Add extra pay") is paid on an event the system already detects, picked under **"Paid when"**: every worked shift, night shift, week-off worked, or festival worked. The unit comes with the event. Methods: Flat Amount (₹ per event) or % of Other Components (on the Breakup rows). Overtime hours and late cancels are not on the list, because their built-ins own them. Company limits work like the other Extra Pay. A brand-new kind of event needs a small code change. | You asked for "+ Add" in Extra Pay. Tying each item to an event the system already knows keeps the engine simple and testable, with no free-form formulas. |
| R | *(new, 19 Dec)* **Copy from another type keeps this type's identities**: built-ins match by kind, plain components by name. Overtime is never copied into Piece Rate, and a built-in this type has but the source lacks is kept. | So company values, locks and reports stay linked after a copy. |
| S | *(round 3; approved in round 4)* **"Within X h" means X hours or less.** Exactly 12 hours left is 50%, not 25%. | The safer reading for the worker, and one clear rule for tests. |
| T | *(round 3; approved in round 4)* The windows' % **never goes down** from a longer notice to a shorter one; two windows may have the same %. | A shorter notice should never cost the company less. Equal values let the PO merge two windows without deleting one. |
| U | *(round 3; approved in round 4)* The **Piece Rate one-day wage** for cancellation is a flat ₹ setting, with ₹300 as a **placeholder**. | The spec gives no piece figure, and a piece worker's day has no fixed size. The PO sets the real number. |
| V | *(round 3; approved in round 4)* The bonus **government ceiling** on a daily, hourly or piece credit is the monthly cap ÷ days in month. Salary uses the monthly cap. | The spec gives only the monthly figure (§3.6). CA item 25. |
| W | *(round 3; approved in round 4)* When the ceiling cuts an **Included** bonus, the rupees it no longer takes **go to the balance**. | The parts must still add up to the rate, and the balance is the one row made for "whatever is left". |
| X | *(round 3; approved in round 4)* Cancellation Compensation is kept in **its own tables**, not as a `payroll_credit` (§9.5). The payslip shows it as a separate "not wages" line. | So it can never reach statutory, deductions, caps or the 50% rule by mistake. |
| Y | *(round 3; **decided by you in round 4**)* Spec §6.6 wording. **"Each applicant's one-day wage"** = what that specific worker, booked for that day, earns for one day of this vacancy. One day = one attendance (check-in to check-out, or as the company approves), dated by its **check-in date** (spec §7.8, §7.9). **Shortening** is charged like cancelling, with the admin's windows *(round 5: only the first removed day counts, see AC)*. That is how "shortening to today carries no charge" is read. Example: shortened at 14:00 to today, tomorrow starts at 09:00 (19 h, within 24 h: 25%), Daily ₹1,000, 5 workers → ₹1,250.00 (§4.7). | Your round-4 answer: the one-day wage is what that specific worker earns in one day; a day is check-in to check-out (or as the company approves), dated by the check-in; and if the shift starts within the windows the admin sets (e.g. 24 hours), the charge applies. |
| Z | *(round 3; **decided in round 4: warn**)* A **new allowance is not added automatically** to other components' base lists (for example the Week-off and Festival day pay, or Overtime if its base holds the balance). The admin ticks it where it should count. A new allowance takes its % from the balance, so if it is left out of a base list that holds the balance, that pay goes **down**. Example: a 5% Shift Allowance on Daily ₹1,000 drops the week-off day pay from ₹933.35 to ₹883.35. **The system warns** on the allowance's row, right after Save and at Activate (§4.1, §11 rule 12). It never blocks. | Automatic adding would silently change other components' money. Explicit ticks plus a clear warning keep every rupee visible. You agreed with the warning in round 4. |
| AA | *(round 4; **round 5: not now, think later**)* **Scale design for 50,000 workers.** Round 4 proposed: monthly partitions for the two credit line tables, lean line rows, background jobs for month close and big files, timers safe with several app copies, a database connection budget, automatic outbox clean-up, a version cache and a load test with 50,000 fake workers. **None of it is built now.** Phase 1 uses normal tables and normal requests. §8.3 "When to look again" keeps each idea with its trigger, and the list is reviewed by **mid-March 2027**. *Kept, because it is correctness, not scale:* idempotency keys, and every event listener safe to run twice. | Your round-5 answer: "monthly partitions and all: not now think later". At 1,000 workers the simple way is fine. The risk is waiting too long: partitioning later is a one-time copy that grows by about 20 million rows a month at 50,000 workers. That is why the review date is set at the halfway point. |
| AB | *(**decided by you in round 5**)* **Overtime has one base**: a plain tick list the admin sets (seed: Basic Pay only), used for every vacancy. No named options, no Default, no Add / Remove, and the company does not pick a base. Nothing ticked is refused at Save and at Activate, because overtime would pay ₹0. **This differs from spec §2.5** ("The company chooses the overtime base in the vacancy … Options list is admin-managed"). | Your round-5 answer: "make only single … if we need multiple then think later". One base is simpler for admins, companies and workers. Adding options later is a small change: one new table, and today's ticks become its first option. The PO should know the spec is not followed here for now. |
| AC | *(**decided by you in round 5**)* **Cancelling or shortening charges only the first removed day.** The hours left before its shift start pick the window; each worker booked for that day gets their share; later removed days are free. Workers are still paid **only after the company pays** (spec §6.6; you confirmed this in round 5 rather than ATW paying first). | Your round-5 answer: a worker who hears late loses that one day, and for later days there is time to find other work. With the spec's windows (all 24 h or less) this gives the same amounts as checking every removed day; it only differs if an admin sets a window longer than 24 h. |
| AD | *(**decided by you, 19 Dec, before Phase 1**)* **Delete as we replace.** Each Phase 1 step deletes the old code, API and tables it replaces, in the same commit (§13, §14), instead of keeping everything until one clean-up in Phase 2. The truly unused leftovers went first, before Phase 1 (V67). | You asked to remove the old payroll before Phase 1. Apart from the V67 leftovers, all of it is still used today (vacancy publish and cost preview, attendance grace period and auto-exit, refill signals, trial limits, credits), so deleting it all first would have broken dev for weeks. This way nothing breaks, and nothing old is left behind. |
| AE | *(21 Dec, **for your review**)* **Step 1b's build choices** (the design's D1–D27 and its later additions), one line each in the list below this table. None changes an agreed rule; they fill gaps the plan and the mockup left open. | Each one is the simplest safe reading of the plan, the mockup and the spec. The API docs (`docs/payroll-api.md` §6.10) show how each one behaves. |
| AF | *(21 Dec)* **Step 1c**: your three decisions U1–U3 and the build choices **for your review**, one line each in the list below AE's. | The API docs (`docs/payroll-api.md` §6.6, §6.7, §6.11) show how each one behaves. |
| AG | *(21 Dec, **for your review**)* **Step 1d**: how the engine works out real credits, one line each in the list below AF's. Two are money-model gaps the plan left open, marked `TODO(1d-question)` in the code. | Each follows the plan's §5 and §6 where they speak, and the spec or today's credits where they don't. `PayrollSpecExamplesTest` and `PayCalculatorCreditTest` show each one. |
| AH | *(21 Dec, **for your review**)* **Step 1e**: vacancy pay terms (pay options, cost preview, the lock at publish), one line each in the list below AG's. | Each follows plan §4.5, §6.3 and §11 where they speak. `VacancyPayQuoterTest`, `VacancyServiceTest` and `AdminVacancyControllerIntegrationTest` show each one; the API is in `docs/payroll-api.md` §6.12 and `docs/vacancy-api.md`. |
| AI | *(21 Dec, **for your review**)* **Step 1f**: credits on the new engine, one line each in the list below AH's. Eight open questions for the PO follow the list. | Each follows plan §5, §6, §13 and §16 where they speak, and today's behaviour where they don't; nothing is guessed (a missing rule stops the day with a message). The API changes are in `docs/payroll-api.md` ("Breaking changes in step 1f") and `docs/attendance-api.md` §4.6. |

**AE, one line each:**

- **D1 Names:** compared ignoring capital letters and every space (`Shift Allowance` = `ShiftAllowance`), across all statuses; saved trimmed, with inner spaces collapsed to one.
- **D2 Two new legal limits** are `payroll_rate` rows for now: overtime legal minimum 2× and Salary EL floor 1.25 days, from 01-Jan-2026. A missing one blocks Activate, never a 500. Step 1c moves them into Payroll Settings.
- **D3 One settings reader** for Pay Structures. It never throws on a missing value. The settings that arrive in 1c (piece top-up Off, the two Bonus & EL payout choices) are fixed starting values, shown as Try it assumptions.
- **D4 Try it's service fee** is an optional input (default 8%) and is never stored.
- **D5 Activate's date** must be today or later, and after every activated version's date.
- **D6 "Had vs added":** a save is refused only for the saved component's own problems and the new blocks it causes elsewhere; a reorder only for the new blocks it causes. Old problems of other components never refuse a save.
- **D7 Copy never refuses** on rule problems. A base item that has no place in the target (Overtime into Piece Rate) is dropped and reported.
- **D8 Delete** is in the API only, for a plain component that is in no activated version and in no other base.
- **D9 Switch row:** a category can be switched on if it is active in the law now or from a later date; Activate blocks one that is inactive on the effective date.
- **D10 "No line below 0"** at Activate: 9 engine runs (company values at the defaults, all lower limits, all upper limits), each at ₹283 × 1, × 1.5 and × 3. It also catches a Festival lower limit below 1.
- **D11 Field limits** (value per method, at most 4 decimals, whole "starts after" hours 0–24, names 1–100 characters) are rule checks, so validate and Save give the same texts.
- **D12 Engine money** is exact BigDecimal, rounded to 6 decimals only at the end.
- **D13 Try it** follows the mockup's algorithm; its money-model questions stay open for 1d and 1f.
- **D14 Activate's sample minimum wage** is a fixed ₹283 (the spec's example), not a legal figure.
- **D15 The API's component id** is the stable identity id, `componentId` (this plan's `{rowId}`).
- **D16 Revision:** every draft write sends the structure's `revision`; a stale one gives 409 and changes nothing.
- **D17 The balance and Cancellation Compensation** take only name, payslip name, ticks and "counts as wages". Fields a kind does not use are cleaned in one place, shared by seeds, Save and Copy.
- **D18 A base item the form does not offer** (an inactive one included) refuses the save.
- **D19 A new draft** copies the activated version with the highest number, even a future one.
- **D20 Discard** deletes the draft and the components created only in it; its number and names are free again.
- **D21 Percent and multiplier texts** show up to 4 decimals, with trailing zeros removed.
- **D22 Texts take settings from the data** (for example the bonus ceiling), never a typed-in figure.
- **D23 Status:** only Basic Pay, the balance, and switching a row back on above 100% are refused; anything else the change causes comes back as a warning, and Activate still blocks on it.
- **D24 Warnings after a change:** the new gap warnings, the saved component's inactive base items, and the twin hint.
- **D25 Rule problems** have a stable code, a severity, the component, the field, a second id and the text (the codes are in `RuleCodes`).
- **D26 The form-rules API** carries everything the dialog and Try it need, so the screen hardcodes no rule.
- **D27 Every built-in** must be in the version (9; Piece Rate 8), or Activate blocks.
- **Later addition, legal limits:** a missing legal limit blocks only where its line compares with it, so a missing Salary EL floor never blocks a Daily draft.
- **Later addition, the sample's signal:** "below 0" is judged on exact amounts, before the 6-decimal rounding.
- **Later addition, more codes:** `ORDER_INVALID`, `ALWAYS_ACTIVE`, `DELETE_BUILT_IN`, `DELETE_IN_ACTIVE_VERSION`, `DELETE_IN_BASE`, `BASE_NOT_OFFERED`, `NAME_TOO_LONG`, `PAYSLIP_NAME_TOO_LONG` and `LIMITS_OUT_OF_RANGE`. The rule checker never emits `BASE_OTHER_STRUCTURE` (another structure's id shows as `BASE_MISSING`); only Copy uses it, as a warning, when it drops an item.
- **Later addition, validate:** validate and Save share one evaluation, so validate returns exactly Save's refusals.
- **Later addition, built-in duplicates:** they are counted over rows of every status.
- **Later addition, the draft badge:** a row is marked Changed only when a setting changes or a real reorder moves it, so adding or deleting a row never marks the others.
- **Later addition, Try it's text:** several problems give "The Try it inputs have N problems. Fix them and try again.", because Try it changes nothing.
- **Known gap, not built:** an activated version that starts in the future can't be cancelled yet. Statutory has this; a later step should add `DELETE /pay-structures/{id}/versions/{versionId}` for future versions.

**AF, step 1c (21 Dec).** Three decisions were yours (asked during the build); the rest are build choices **for your review**:

- **U1 Maker-checker for deduction types (yours):** admins with `payroll.deduction_type_manage` add types that need approval, rename, change the payslip name and set Inactive. Adding a type **without** approval, or switching approval **off**, needs a Super Admin (403 otherwise). A deduction's approval need is fixed when it is made.
- **U2 Old grants (yours):** V70 does not remap `payroll_rate.view` / `payroll_setting.view` to `payroll.setup_view`; roles that had them lose them.
- **U3 Statutory for today's engine (yours):** it follows the Statutory screen. A category or row Inactive on the date counts as 0; no version in force is an error (500 `PAYROLL_RATE_NOT_CONFIGURED`), never a silent default.
- **Settings limits:** each key has its own (e.g. hours 1–24, % 0–100, ₹ above 0, Month days Fixed 20–31, grace period minimum ≤ default ≤ maximum on every affected date). Values are scheduled for a future date only; Month days only from the 1st.
- **Cancel a scheduled change:** `DELETE` for settings and switches, not in the plan; a value in force can't be cancelled (schedule a new one). Cancelling warns about later changes of the same key or category.
- **Preview** returns before/after display values and one impact sentence, with a worked example only for Month days, the cancellation windows and the Piece Rate one-day wage.
- **Try it assumptions** now read the real settings: labelled with each setting's own label, note `Payroll Settings on {date}`, `Not set` when missing.
- **Deduction types:** names unique ignoring capital letters and all spaces; a blank payslip name means the name; a new type goes last (`displayOrder` = highest + 1, no reorder API yet); status is `PATCH {status}` with an explicit target; the list is also readable with `deduction.view` / `deduction.create` so the deduction screens can show the picker.
- **Deduction JSON:** `deductionType` → `deductionTypeId` + `deductionTypeName` (the type's current name) in deductions, the credit detail and the earning calendar; filter `types` → `deductionTypeIds`; `deductionType` is no longer a sort field.
- **Old engine wired to settings:** the deduction walls read `MAX_TOTAL_DEDUCTION_PERCENT` and `MIN_WAGE_WALL` (seeded 50% / On, today's behaviour), and the night window reads `NIGHT_SHIFT_WINDOW` (seeded 22:00–06:00).
- **Switch backfill:** V72 writes only the Off switches, from 01-Jan-2026 (no row = On). Switch changes are future-only, Super Admin.
- **Gross pay cap** stays on the designation, set with masterdata's new `PUT /designations/{id}/gross-pay-cap` (Super Admin), which replaces `/statutory-settings`. `DesignationResponse` and `DesignationSummary` (seen in the skill-category and worker filter-options responses) lose `pfEnabled` / `esicEnabled` / `gratuityEnabled`.
- **Not tested against Postgres:** saving a `worker_deduction` with a type id (worker fixtures are heavy). The schema was checked by a V71 dry run and Hibernate validation; the service is unit-tested.

**AG, step 1d (21 Dec).** Build choices **for your review**:

- **One engine, six credit kinds:** a worked day (Daily, Hourly, Piece Rate), a Salary day, Try it's Salary month, overtime, week-off work and festival work. Try it and the activation sample still send what they sent before, so every 1b number is unchanged.
- **Salary day:** salary ÷ days in month, with one day's minimum wage as its floor and the monthly bonus cap ÷ days in month. 30 Salary days add up to Try it's Salary month line by line (checked to the 6th decimal). A day without a shift (week-off, festival not worked) pays the day share but no every-shift or night Extra Pay.
- **Extra Pay credits are never split:** the engine splits the same day only to know the day pay, then pays the event's own Extra Pay items, the Included benefits' Extra Pay part (§18 F) and the Not-included % benefits whose base holds that Extra Pay. Benefit lines of ₹0 are left out on these credits. Festival Pay is (multiplier − 1) × day pay; an Other Extra Pay set to "festival worked" pays its full value. Piece Rate has no Overtime Pay, so its overtime credit pays nothing.
- **`TODO(1d-question)` Days of Pay and Flat Amount on Extra Pay credits:** they pay nothing there, because they are per pay-rate unit and per employed day. *(The other reading, EL as days of pay on overtime pay, gives tiny odd amounts.)*
- **`TODO(1d-question)` A Salary Flat Amount benefit** (a monthly ₹ amount) is spread over the Salary days (÷ days in month), so an absence cuts it like the salary, and a full month pays it once.
- **Overtime and the 50% rule:** an overtime credit gets no add-back, because spec §2.5 says overtime has "no statutory step at all" and today's credits do the same. A line the admin ticks for a category still gets that category. Whether the 50% rule should work per month is still CA item 8.
- **Top-up on an Extra Pay credit:** its day pay is the topped-up day, but the top-up line, the low-day flag and their notes stay on the day credit.
- **Running totals:** the engine takes, per statutory row, what that row already took this month (all companies), and caps every row with a wage ceiling with it, company rows too. The seeds have a ceiling only on Employee PF (CA item 4). Try it still applies its one "Employee PF already this month" figure to Worker rows only. The bonus base cap stays per credit (CA item 25), so the `BONUS_BASE` running total of §9.5 is needed only if the CA says "per month".
- **Age rule:** the age that counts is the age reached by the last day of the previous month, so a stop age applies from the 1st of the month after the birthday (Example 6, CA item 6). A birthday on the 1st also waits for the next month.
- **Eligibility:** half-years run 1 April – 30 September and 1 October – 31 March; "wages up to ₹21,000" includes ₹21,000. The engine takes the categories the worker is **not** eligible for, per category, instead of one ESIC box; Try it's box still means "every wage-limit category". Which wage figure decides it for Daily and Hourly workers stays CA item 3, for 1f's caller.
- **Salary month formula:** the credits' total, the Fixed-mode adjustment and the month total, never below 0. An N above the days in the month (Fixed 30 in February) gives a positive adjustment, as the formula says. The settings preview's Month days example now uses it.
- **Cancellation and arrears arithmetic** are small pure helpers now (window %, one-day wage per type, share; base × rate difference). The settings preview's cancellation examples use the first. Their flows (quote and confirm, correction credits, and how a correction meets a wage ceiling, CA item 16) are Phase 2.
- **What 1d deleted:** the settings preview's own copies of the month and cancellation arithmetic. Today's credit calculator (`PayrollSplitCalculator`) stays until 1f, which rebuilds credit saving on the engine: deleting it now would stop attendance credits with nothing in their place for longer than needed.
- **Example 8, Daily:** with the seeds the day pay is the Breakup rows (Example 13), so Daily ₹800 festival work pays ₹800 + ₹746.68. The example's text is corrected.

**AH, step 1e (21 Dec).** Build choices **for your review**:

- **Where the values live:** a draft's picks are the vacancy's own (`vacancy_pay_value`, Tier 1: free while DRAFT, frozen once published). Publish locks the **complete** values in payroll (`vacancy_pay_structure` + `vacancy_pay_component_value`: every active Benefit and Extra Pay component with a value, the fixed ones too) with the version and the quote. After publish, payroll's lock is the truth. Only `PUBLISH` periods are written; `MOVE` and `LOCK_BREAK` are in the schema for Phase 2's version moves.
- **Checked early and again:** create and a DRAFT update refuse bad picks at once (422, field errors `payValues[i].componentId|value|startsAfterHours`) against today's version. Publish checks again against the version in force that day. A component the company can't change is refused even at its own value.
- **Backfill drops the old values:** each already-published vacancy gets a `PUBLISH` period on the version in force on its IST publish date, with that version's **default** values and the quote `{"backfilled": true}`. The old per-vacancy bonus %, EL, overtime multiplier / minimum hours / base, night allowance and cost snapshots are discarded, not copied (the 21 Dec "build the new version only" decision). This differs from §13's V73 row.
- **What one quote covers:** Salary, one month (30-day month, 26 worked shifts unless `expectedWorkedShifts` says otherwise); Daily and Hourly, one shift of the paid hours; Piece Rate, one shift making 1 piece unless `expectedUnits` says otherwise. The worker is Try it's: age 30, ESIC eligible (CA item 3), no PF so far this month.
- **Minimum wage = the engine's:** it fails exactly when the engine would add a top-up (Basic at the floor with the Included Benefits on top, §6.3's ₹45.28 example). Daily and Hourly are checked on the shift's paid hours (floor = minimum daily wage × paid hours ÷ normal hours); Salary on "salary minimum-wage check: days" (26) × normal hours; Piece Rate isn't checked. A failure blocks and names the lowest passing rate, rounded up to the paisa. *Consequence:* a 9-hour Daily shift at a ₹650 minimum needs at least ₹828.73, so the dev seed's two Daily vacancies are raised to ₹850.
- **Legal limits:** Bonus % below the legal minimum and Salary EL days below the floor block; Overtime below the legal multiplier only **warns**, and only when overtime is allowed; a missing limit setting blocks.
- **Night shift** = the night window overlaps the shift (same rule as the night-transport check). "Paid per event" rows the vacancy can't have (no week-off days, overtime not allowed, not a night shift) stay in the quote marked "not used".
- **Designation switches:** a category is applied only if the version's switch row **and** the designation's switch on the quote date are On.
- **Gross pay cap and night transport stay in the vacancy.** The cap reads the quote's gross pay per day (Salary: the check month ÷ its days; Daily: the shift; Hourly and Piece Rate: none, so no cap). A cap BLOCK after the lock rolls the lock back (one transaction).
- **APIs:** three payroll endpoints, all `vacancy.view`: pay options, a cost preview from form values, and a vacancy's pay terms. The vacancy's own cost preview is payroll's quote: DRAFT = today's version and the picks; published = the locked version and values with today's law, settings, minimum wage and the current pay rate. `totalForHeadcount` = grand total × the current headcount.
- **Attendance:** the overtime "starts after" hours at check-out come from the lock in force on the attendance date; no lock means no overtime. Until 1f (decision A) the old credit flow makes **no overtime credits** and Salary day credits carry **no Bonus or EL**.
- **Deleted:** the 11 old vacancy columns, the field-config keys BONUS_PERCENT, EL_AMOUNT and NIGHT_ALLOWANCE (12 rows), `VacancyCostCalculator`, `VacancyCostBreakdown`, `WageBase`, the old overtime-credit code, and the old vacancy request and response fields (see `docs/vacancy-api.md`).

**AI, step 1f (21 Dec).** Build choices **for your review**:

- **AI-1:** `credit_type` = the engine kind: DAY, SALARY_DAY, OVERTIME, WEEK_OFF_WORK, FESTIVAL_WORK (not produced until the festival calendar exists), CORRECTION (Phase 2). The old TRIAL type becomes a `trial` flag on the credit; the old FESTIVAL becomes FESTIVAL_WORK. One credit per (assignment, date, type). *Why:* A trial is a phase, not a kind of pay; the key keeps a worked week-off's two credits apart.
- **AI-2:** A worked week-off = the day credit plus a WEEK_OFF_WORK credit (Example 13). Approved overtime = an OVERTIME credit (only when the vacancy allows overtime). An Extra Pay credit that comes to ₹0 is not saved. *Why:* Plan §5 "Extra Pay credits are their own credits".
- **AI-3:** Salary: one SALARY_DAY credit for every employed calendar day — a worked day and a week-off alike, so a full month pays exactly the salary (the Salary month formula). Absences get none; an EL-covered leave day gets none in 1f (paid later from the EL fund, Phase 2; the attendance row's EL flag is the record). *Why:* Plan §5 Salary month; D15.
- **AI-4:** Employed window: from the later of the assignment start and the vacancy start, to the earliest of the vacancy end date and the leaving day. Leaving day: day-1 no-show → no days at all; 3-day auto-exit → the absence that triggered it; any other ending → the end date when the worker has an attendance row that day, else the day before. Credits are made up to yesterday. *Why:* The leaving day must not depend on when a background job happened to run. *(The window's start changed with AO-Q4, built 23 Dec: it is the assignment's day 1, the first shift whose check-in window was still open at the acceptance, never dated before the acceptance date.)*
- **AI-5:** Week-offs inside a run of absences are paid (no "sandwich" rule). *Why:* The formula counts every employed day except unpaid absences; the spec is silent. PO to confirm.
- **AI-6:** Hours: Daily = the shift's paid hours (no half-day); Hourly and Piece Rate = actual check-in → check-out, never more than the shift's paid hours (shift minus unpaid lunch). Zero worked time stops the day. *Why:* The vacancy quote uses the same paid hours, so preview = payroll.
- **AI-7:** Pay rate = the vacancy's current rate (increase-only). After the clean start every past day is credited again at today's rate. *Why:* Your decision "rate increases are live".
- **AI-8:** Credits always use calendar days. A FIXED Month days setting is saved in each credit's snapshot and its impact preview warns that the month-end adjustment comes in Phase 2. *Why:* Plan §16 Phase 2.
- **AI-9:** Deductions apply only to the day credit of a worked day, never to Extra Pay credits or paid days off. Both walls are measured on the pay that goes to the wallet (gross − the part sent to funds), with the engine's minimum-wage floor (for Daily it is pro-rated to the paid hours — a deliberate change that matches the 1e publish check). *Why:* Spec: "pay after deductions may not fall below minimum wage"; Bonus/EL sent to funds never reach the wallet.
- **AI-10:** `net_amount` = gross − worker statutory − the part sent to funds − deductions. The part sent to funds is stored (`fund_total`) and a database rule checks the sum. *Why:* Plan §5 step 12, Example 2.
- **AI-11:** `goes_to` = WALLET or FUND (the engine's destination). Which fund = the component kind; an Other Benefit sent to a fund waits for design Q6. *Why:* The engine has WALLET/FUND only.
- **AI-12:** No separate minimum-wage top-up line (the engine's lines already include it). The credit keeps `min_wage_top_up` and `below_minimum_wage`. *Why:* A line would count it twice.
- **AI-13:** Running totals only for statutory rows with a wage ceiling (today Employee PF), keyed by statutory component. *Why:* The engine reads the month's totals only for ceiling rows.
- **AI-14:** HELD (unpaid trial) credits are worked out against the month's totals plus the same trial's earlier held days, and don't add to the totals; release adds them. Known limit: a release can push a month over the cap if credits of another assignment used the headroom meanwhile (Phase 2 corrections). *Why:* §18 N.
- **AI-15:** Forfeit leaves one-time deductions consumed. *Why:* Today's behaviour.
- **AI-16:** ESIC eligibility is decided once per worker, category and half-year and kept for the period. Until CA item 3 says which wage decides it, everyone is eligible and the decision is saved as provisional (no basis), to be decided again when the rule lands. *Why:* Spec p.9; today charges everyone.
- **AI-17:** Missing date of birth: the age rules use 0 and a MISSING_DOB worklist item is raised. MISSING_UAN / MISSING_ESIC only when the credit has EPF / ESIC lines. Each is raised once until resolved (safe under concurrency). *Why:* Never hide data gaps.
- **AI-18:** Reports are rebuilt from the lines: payslip with payslip names and each deduction's reason; earning calendar with the worker's PF/ESIC lines and the fund part; salary sheet with the earnings breakdown (Bonus/EL) and statutory lines; ECR/ESIC file limited to EPF and ESIC. Payslip, salary sheet and ECR leave out HELD and FORFEITED credits; the calendar lists every credit with its status. Month totals still round up to 2 dp, after first rounding to 3 dp so the leftovers of the 6-decimal day lines can't add a paisa (₹15,000 over 31 days sums to 15000.000008 and shows ₹15,000.00, not ₹15,000.01). *Why:* Plan §4.6, spec §10.1, §9.1 ("kept to the paisa … rounded once at month end, upward").
- **AI-19:** The sweep visits an assignment until it is settled: every employed day credited, held trial credits released or forfeited. It records attendance close-out first, reports failures with a safe message, and lists every assignment waiting on attendance, approval, check-out, units or day 1 (AI-33). For an ended assignment a missing working day counts as an unpaid absence (the same rule close-out applies to active ones). Close-out starts the day after payroll's latest credit, not after the newest attendance row, so a working day missed before a later check-in still gets its absence; an assignment whose close-out fails is logged and skipped, the rest go on. *Why:* Fixes both old sweep bugs (stall, forfeit never reached) and the review's "waits for ever behind a later check-in". *(Changed by step 1h-3, 23 Dec: days are credited by events and this sweep is the "retry now" behind them, which carries on past a waiting day (§18 AP-4, AP-8); the close-out and the walk start the day after the assignment's settled mark, not after payroll's latest credit (AP-5).)*
- **AI-20:** Versions saved per credit: the vacancy's lock period, the Pay Structure version, the minimum wage rate, each statutory line's rate row, and a JSON snapshot of the settings and facts used. *Why:* Spec §0.2.
- **AI-21:** The clean start (V74) also resets `worker_deduction.applied_at` and deletes the two old-engine setting rows. *Why:* The clean start must be consistent.
- **AI-22:** The earning lines' component column is indexed (components can be deleted, and Postgres checks it); the other new reference columns are not (their parents are never deleted while used, and these tables grow by millions of rows a month). *Why:* Write cost on the hottest tables.
- **AI-23:** Statutory rows that come out ₹0 because of a cap or the age-58 move are saved with their note; rows with nothing to explain (no base, no amount, no note) are skipped. *Why:* Explains why PF was 0.
- **AI-24:** A credit dated in a closed month is still created OPEN (today's behaviour); late items are Phase 2 corrections. *Why:* Plan §16 Phase 2. *(Replaced by AJ-17 and built in step 1h-3, 23 Dec: such a credit now counts in the next payroll month that isn't fully closed, and starts EARNINGS_CLOSED in a month whose earnings are closed (§18 AP-2). Credits made OPEN in a fully closed month before V79 stay there.)*
- **AI-25:** Credits, their lines and running totals live in `payroll/credit/`. *Why:* Plan §8.1.
- **AI-26:** Each credit's totals are the sums of its saved 6-decimal lines (the engine's own totals can differ by a few millionths of a rupee because each line is rounded). *Why:* Every credit is explained by its lines.
- **AI-27:** A pay line that comes out below zero stops the day (reported in the sweep result) instead of being saved. *Why:* A negative earning line is a Pay Structure mistake.
- **AI-28:** A vacancy reaching its end date finishes its assignments for payroll without ending them (VACANCY_ENDED stays unwired, so no headcount or refill side effects). An unpaid trial not passed by then is forfeited — your approved rule "not passed when the assignment ends → forfeit" applied to this ending. Extending the end date reopens the assignments for payroll (forfeited credits stay forfeited). *Why:* Fixes "swept for ever"; PO to confirm the forfeit for vacancies shorter than their trial.
- **AI-29:** Overtime paid = the recorded overtime minutes, but never more than the time from the scheduled shift end to the check-out, and nothing when that time doesn't pass the check-out rule (more than the grace, at least Overtime Pay's "starts after" hours). *Why:* A manual edit of the check-out doesn't recompute overtime today; the sweep re-applies the same rule check-out uses.
- **AI-30:** A missing rule (locked pay terms, Payroll Settings, night window, minimum wage, units) stops the day with a message saying what to set up; nothing is guessed. *Why:* Never invent payroll rules.
- **AI-31:** The engine's billing totals on a credit use the default 8% service fee; nothing is billed in 1f (billing is Phase 2). *Why:* The engine needs a fee value.
- **AI-32:** A one-time deduction is claimed atomically (taken once even under concurrency); a recurring deduction is charged at most once per date, under a per-worker lock (two assignments of one worker credited at the same moment can't both charge it). A FORFEITED credit's line doesn't count, so a later credit that day can still take it; a same-day credit saved before the forfeit isn't charged again (rare; Phase 2 corrections). *Why:* Prevents double charges.
- **AI-33:** A Salary week-off before the worker's first attendance waits for day 1 (the sweep lists it as `FIRST_DAY_PENDING`) and is paid once the worker has any attendance row; a day-1 no-show then gets nothing (AI-4). A Salary window of nothing but week-offs is paid (no day 1 to wait for). *Why:* A week-off credited before day 1 used to stay paid after a day-1 no-show.
- **AI-34:** A missed first day is a day-1 no-show only while the worker has no attendance row at all; if the worker came later (the close-out runs after the later check-in), day 1 is an ordinary unexcused absence and the assignment goes on. *Why:* A later row proves the worker came; ending the assignment then would be wrong.
- **AI-35:** A soft-deleted worker is still credited for the days worked before the deletion (the payroll profile is read past the soft-delete filter). *Why:* Payroll owes those days; before, their credits failed with "Worker not found".

**Superseded 22 Dec by AJ** *(built in steps 1g–1i)*: AI-3 (part days paid by time; Salary money Pending until released), AI-4 (credits made on events; the leaving-day rules move into the nightly job), AI-6 (part days paid by time), AI-14 (held trial pay released on the event that passes the trial), AI-19, AI-33 and AI-34 (the sweep's rules move into the nightly job), AI-24 (approvals after a close go into the next open month), AI-28 (the forfeit at vacancy end runs in the nightly job) and AI-29 (overtime checked when it is approved or edited).

**AI, open questions for the PO:**

1. A day waiting for approval holds back every later day's credits for that assignment (incl. Salary week-offs). OK?
2. Should a single credit's gross pay have a cap?
3. May manual attendance entries carry overtime (today they keep whatever the online check-out recorded)?
4. Hourly/Piece partial days: is the unpaid lunch deducted when the worker leaves early?
5. Day-1 no-show earns nothing; auto-exit ends on the triggering absence — confirm.
6. No "sandwich" rule (week-offs inside absences are paid) — confirm (AI-5).
7. A vacancy shorter than its unpaid trial forfeits all trial pay at the end — add a publish check that the trial fits the vacancy?
8. Which wage decides ESIC eligibility for Daily/Hourly workers (CA item 3)?
9. A Salary vacancy that starts on a week-off, worker removed by the company before day 1: today the week-offs inside the employed window are paid (AI-3/AI-4; only a day-1 no-show gets nothing). OK, or nothing at all?
10. Soft-deleted workers: their credits are made (AI-35), but the payslip says "Worker not found" and the salary sheet / ECR show "Unknown worker" (unchanged behaviour). Should the reports show deleted workers' names?
11. The absence close-out runs only with the on-demand payroll sweep (no nightly job yet). A worker absent Mon–Wed who checks in again on Thursday before anyone runs the sweep gets the three absences recorded but is **not** auto-exited (the newest rows show the return); had the sweep run each night, the auto-exit would have ended the assignment on Wednesday. The same timing decides a day-1 no-show (AI-34). OK, or should the close-out run on a nightly schedule (recommended, small ops change)? *(Step 1h-4, 24 Dec: the nightly job runs the close-out every night at 01:00, §18 AQ.)*

**Answered 22 Dec:** see AJ below (1 → AJ-10, 11 → AJ-18, the others in "Answers to AI's other questions").

**AJ, 22 Dec: the PO's decisions on the new direction.** You approved every recommendation of the 22 Dec discussion. *Examples use a Daily worker on ₹800/day, shift 9:00–18:00 with a 1-hour unpaid lunch (8 paid hours, ₹100/hour), grace 15 minutes, and a Salary worker on ₹30,000 a month (₹1,000/day in a 30-day month).*

*Vacancy form (step 1g)*

- **AJ-1:** Field Config is deleted (screen, API, table, permission). Lunch, trial and week-off days are always shown for every vacancy type. *Why:* Your decision; spec §6.2 made these admin switches, so this is an approved change to the spec. Attendance needs week-off days for every type (without them every Sunday looks like an absence).
- **AJ-2:** Payout frequency is fixed per vacancy type in the read-only table `vacancy_type_rule`: Salary = MONTHLY; Daily, Hourly and Piece rate = DAILY. WEEKLY is dropped (a later rule is one migration). The server copies the rule into the vacancy; the request field is gone. *Why:* Your decision; the spec also allows weekly for Salary (approved change).
- **AJ-3:** Pay fields follow the type's Pay Structure (today's pay options): an Active component the company can change (lower < upper) is shown; an Active fixed one (lower = upper) is hidden, used silently and shown read-only in the cost preview; an inactive one is neither shown nor paid.
- **AJ-4:** Bonus and EL can never be made inactive. *Why:* Spec: Bonus below 8.33% is a hard block. CA to confirm (§17 item 29).
- **AJ-5:** The vacancy's overtime switch is offered whenever the type's Overtime Pay is Active (Salary, Daily and Hourly; never Piece rate). The backend refuses `overtimeAllowed = true` when the version in force has no active Overtime Pay, on save and at publish.
- **AJ-6:** Trial: a wrong-unit value is refused (hours on Salary, days on the others); the trial locks at publish (spec §6.4); publish refuses a trial that can't fit inside the vacancy's working days. *Example:* a 1-day, 3-hour vacancy with a 4-hour unpaid trial can never be passed (answers AI question 7). *Built in 1g:* "fit" means the vacancy offers MORE than the trial, because a worker passes a trial only by working longer than it (the spec's example: 4h00m of a 4-hour trial is not yet passed, 4h01m is). So a 2-day Salary trial needs 3 working days, and a 4-hour trial on a 1-day vacancy needs more than 4 paid hours. A day's paid hours are AJ-7's (the shift minus an unpaid lunch). *For step 1h:* the trial clock still counts lunch (one of the 22 Dec bugs below, fixed in 1h); once it counts the same paid hours, the publish check and the trial pass agree.

*Hours, part days and approvals (step 1h)*

- **AJ-7:** A day's hours = the vacancy's shift, start to end (overnight allowed), minus an unpaid lunch. A vacancy has one shift for all its days.
- **AJ-8:** Part days are paid by time for every type (replaces AI-6): pay = day pay × minutes present inside the shift ÷ shift minutes, the share of the shift, so an unpaid lunch is taken off in proportion. A check-in within grace counts from shift start; time after the shift end counts only as overtime; leaving early needs no approval. Hourly uses the same rule; Piece rate stays per unit. The minimum-wage floor shrinks by the same share (§17 item 30). *Examples:* present 13:00–18:00 → 5/9 × ₹800 = ₹444.44; 9:16–18:00 → ₹776.30; 9:00–17:00 → ₹711.11; a Salary day 13:00–18:00 → ₹555.56. *Why:* Your decision; spec §7.2 "actual time" (§7.9 "No half-day anywhere" read as "one attendance per day"). Answers AI question 4.
- **AJ-9:** The admin's normal working day (8 hours) stays for the minimum-wage hourly rate and the Salary overtime hourly rate; everything else uses the shift. *Example:* Salary Basic ₹500/day ÷ 8 × 2 = ₹125 per overtime hour. Lawyer: shifts longer than 8 paid hours (§17 item 31).
- **AJ-10:** A day is credited when it becomes final, not by a sweep: at check-out when no approval is needed, otherwise on approval (Piece rate: when its units are approved). Only the overtime waits: the day is credited at check-out and the OVERTIME credit when approved. Each day stands alone; a waiting day never holds back later days (answers AI question 1). *Example:* check-out at 20:00 → ₹800 at once; 2 hours of overtime (₹200 at 2× on Basic ₹400) when approved. *Why:* Spec §9 "earnings are computed after each check-out"; §3.3 "the original day is never recomputed". *(Built in step 1h-3, 23 Dec: §18 AP-4.)*
- **AJ-11:** Overtime keeps each company's Auto/Manual setting; the default becomes Manual. An approver may approve fewer overtime minutes than recorded (3 hours cut to 2 = ₹200).
- **AJ-12:** New company setting for normal days: Auto (credited at check-out, the default) or Manual (each day waits for approval), with bulk approve. *Why:* Your decision (not in the spec).
- **AJ-13:** Missed punch-out: an hourly job flags a check-in still open at shift end + 4 hours (a setting) as a forgotten check-out, pre-filled with the shift end; after the flag, that check-out is refused and the next check-in allowed. The approver may move the time earlier, never later (spec §7.5). *Example:* flagged at 22:00; approved at 18:00 → ₹800, at 17:00 → ₹711.11. This also ends the next-morning check-out that recorded about 12 hours of overtime. *(Refined by the AO follow-up, built 23 Dec: a day stops taking its check-out at its closing time, the earlier of the shift end + the cut-off and the next date's check-in opening (AO-Q1); a day left open when its assignment ends is flagged at once, pre-filled at the moment it ended when that came before the shift end (AO-Q3).)* *(The hourly job is built in step 1h-4, 24 Dec: it runs at 5 past every hour, so with the seeded 4-hour cut-off a 09:00–18:00 day left open is flagged by the 22:05 run, §18 AQ.)*
- **AJ-14:** Reject, always with a reason: overtime → not paid, the day stays paid; week-off work → the extra pay isn't paid, the hours are; late arrival → still paid for the time worked, flagged for ATW; manual entry → the day doesn't count; forgotten check-out → re-timed instead of rejected.
- **AJ-15:** Nobody approves: a reminder after 24 hours; on billing day the system approves what is left (forgotten check-outs at shift end), saved as system-approved. Legal deadlines: §17 item 32. *(The billing-day approvals are built in step 1h-4, 24 Dec: §18 AQ-1.)*
- **AJ-16:** A credited day is locked (no attendance edit) until correction credits exist; corrections move to the front of Phase 2. *(Built in step 1h-3, 23 Dec: §18 AP-6; a settled assignment's days too, AP-1.)*
- **AJ-17:** Approvals after a month closes: from the 1st to billing day they still count in last month; after the full close they go into the next open month (replaces AI-24). *(Built in step 1h-3, 23 Dec: §18 AP-2, AP-7.)*
- **AJ-18:** Background jobs replace the manual sweep: hourly (forgotten check-outs) and nightly (absences, day-1 no-show, auto-exit, Salary week-offs, leave days, trial release and forfeit, settling, retrying failed credits, billing-day system approvals, the Salary release). Each job runs on one app copy at a time (a database lock). The sweep endpoint stays as a hidden admin "retry now" tool. *Why:* Answers AI question 11; supersedes "no new timers" (§8.3, AA). *(Step 1h-3, 23 Dec: the sweep is now that "retry now" behind the events, §18 AP-8.)* *(Built in step 1h-4, 24 Dec: §18 AQ. The sweep endpoint stays visible as "retry now", not hidden (AQ-4); the Salary release is step 1i.)* *(Built in step 1i, 24 Dec: the Salary release is the nightly job's fourth step, and each step now runs even when an earlier one fails, §18 AR-8, AR-9.)*
- **Answers to AI's other questions:** 2 → no cap on a credit's gross pay; 3 → a manual entry may carry overtime, credited on approval (a forgotten check-out stays capped at shift end); 5 → follow the spec (day-1 no-show → exit, nothing paid; three consecutive unexcused absences → auto-exit); 6 → no sandwich rule (AI-5 confirmed); 8 → stays with the CA (§17 item 3); 9 → nothing is paid before the first attendance (a Salary worker removed before day 1 gets ₹0); 10 → reports show deleted workers' names with a "deleted" tag.
- **Bugs found on 22 Dec, fixed in step 1h:** overtime is paid without approval when a late arrival was approved before the check-out; Hourly pays time before the shift and ignores an unpaid lunch; the trial clock counts lunch and days still waiting for approval; a check-out has no time limit (AJ-13).

*Salary money (step 1i)*

- **AJ-19:** Every credit has a money state: Pending or Released (= officially credited). Daily, Hourly and Piece rate credits are Released at once; Salary credits stay Pending until released. The future wallet reads Released credits. *(Built in step 1i, 24 Dec: the credit's status is its money state, `HELD` / `PENDING` / `RELEASED` / `FORFEITED`, keyed on the vacancy type stored on each credit; every credit of a Salary assignment waits, its overtime and week-off work too, §18 AR-1 to AR-3.)*
- **AJ-20:** "Release last month" (one company or all) from the 1st; it is the month close's first step (earnings close). If nobody presses it by the window end, billing day, the system does it. Billing day is a Payroll Setting, default the 5th (the spec says the 3rd). *Example:* June at ₹1,000/day with 2 absences earns ₹28,000; its net (after PF, ESIC and the funds) shows as Pending on 30 June and is Released on 2 July. *(The `BILLING_DAY` setting is built in step 1h-4, V81, default 5, §18 AQ-1. Built in step 1i, 24 Dec: "Release last month" is the close-earnings action, safe to repeat, for one company or all; the nightly job releases last month on billing day when nobody did; Pending and Released are net amounts; a month can be fully closed only from its billing day; Billing day is limited to 2 to 7, §18 AR-4, AR-5, AR-8, AR-12, AR-21, AR-24.)*
- **AJ-21:** A leaver's Pending salary is released when they leave. *Why:* Spec §9.3: "all pending money is released at once (Code: dues within two working days)". *(Built in step 1i, 24 Dec: an exit marker per Salary assignment, written when the assignment ends or its vacancy's end date passes; only that assignment's Pending is released, your answer to question 5, §18 AR-10, AR-11, AR-22.)*
- **AJ-22:** A correction before release changes the Pending amount; after release it goes into the next month. *(Not built in step 1i: corrections are Phase 2 (AJ-16). They must follow this rule on top of step 1i's money states: see §18 AR's known limits.)*

**AK, step 1g (22 Dec).** Build choices **for your review**:

- **AK-1:** A trial in the wrong unit is a 400 (an input mistake: *"'trialPeriodDays' is only for a SALARY vacancy: a DAILY vacancy's trial is set in hours (trialPeriodHours). Leave trialPeriodDays empty."*); a trial over its cap stays a 422 (a business limit).
- **AK-2:** "Fits" is strict (AJ-6 note): the vacancy must offer more than the trial. *Example:* a 2-day Salary trial needs 3 working days; a 5-hour trial needs more than 5 paid hours. Paid time is compared in whole minutes, so a 7 h 40 min shift is exact (in hours it would be 7.666… and could round past the trial).
- **AK-3:** The fit check uses payroll's paid hours from the publish quote (the shift minus an unpaid lunch, AJ-7) and runs right after payroll's lock, in the same transaction: a refusal rolls the lock back. A shift with no paid hours never reaches it (the quote refuses it first). After publish (AK-13) the same figure comes from payroll's lookup (`paidMinutesPerShift`, the formula the quote uses; it reads no setting, so it can't fail).
- **AK-4:** The trial unit and cap, the pay picks and the overtime switch are checked only while DRAFT, and once more at publish (the trial cap in force that day; the picks and overtime through payroll's quote). A published vacancy's trial can't change (Tier 1); sending the same values again is a no-op, even if the cap was lowered since.
- **AK-5:** The payout frequency is copied from the type's rule on create and on every save while DRAFT (changing the type moves it) and is kept from publish on, even if a migration later changes the rule. An old client that still sends `payoutFrequency` is not refused: the field is ignored (tested).
- **AK-6:** `vacancy_type_rule` is read-only: no admin API, changed only by a migration. A missing row is a server error (500); V76 seeds all four.
- **AK-7:** `GET /admin/vacancies/type-rules` needs only `vacancy.view`. The `vacancy.manage_field_config` permission is deleted (its role grants go with it); nothing replaces it.
- **AK-8:** V77 clears trial values saved in the unused unit (no code ever read them) and adds a database CHECK, so a vacancy can never hold both units.
- **AK-9:** "Overtime offered" = the version in force has an Overtime Pay that is active and has a value. On save, a `fieldErrors` entry on `overtimeAllowed` comes in the same 422 as the pay-pick problems; at publish it is a quote block (its entry has no field); the cost preview shows it as a block. Pay options' `overtimeOffered` is there even when every value is fixed.
- **AK-10:** Switching Bonus or EL off is refused: *"Earned Leave is always paid, so it can’t be made inactive."* (422). BONUS_INACTIVE and EL_INACTIVE are now blocks; they can only appear on a draft started or copied from a version made before 1g, and switching the row back on fixes it.
- **AK-11:** Publish order: payroll's pay checks and lock, then the trial (today's cap, then the fit), then the gross-pay cap.
- **AK-12:** At publish the fit counts from the later of the start date and today: nobody can join before publish, so a day already gone can't be worked. *Example:* published on Fri 27 Nov, a 2-day Salary trial on Mon 23 to Sat 28 Nov has 2 days left (Fri, Sat) and is refused. A vacancy whose end date has passed can't publish with a trial (one without a trial still can: an older gap, not changed here). *Changed 23 Dec by AO-Q4 (built and committed, `b4f4b10`):* the fit counts from day 1 of a worker joining now: the later of the start date and today, or the next day when that day's shift has already ended at publish.
- **AK-13:** The start date stays open until the first worker joins (Tier 2), but the trial is Tier 1, so a published vacancy's start moved **later** (past the old start and today) runs the fit check again on the new dates; an end date extended in the same request counts. *Example:* published Mon 4 to Fri 8 Jan with a 2-day trial; moving the start to Thu 7 is refused ("Choose an earlier start date or extend the end date"). A start moved earlier, or to a day still not after today, is never checked.
- **AK-14:** Deleting a built-in that can't be made inactive (Basic Pay, the balance, Bonus, EL) says only *"Bonus is a built-in, so it can’t be deleted."*, without "Make it inactive instead."
- **For Phase 2:** a re-quote (MOVE, LOCK_BREAK) of an old published vacancy that allows overtime without an Overtime Pay would now be blocked; decide what to do when building Phase 2.

**AL, step 1h design (22 Dec).** You approved all ten recommendations:

- **AL-1:** Step 1h is built in four sub-steps, each tested, reviewed and committed on its own with your OK: **1h-1** day pay by time (AJ-7, AJ-8) and the trial clock, no migration; **1h-2** approvals (Reject, the normal-day mode, bulk approve, overtime Manual by default, the check-out cut-off; V78); **1h-3** credits on events (credited-day lock, late approvals into the next open month; V79); **1h-4** the background jobs (V81).
- **AL-2:** Approvals move to a new table `attendance_approval`, one row per decision: the day, overtime (the approver may cut the minutes), week-off extra pay, Piece rate units. It replaces the single `approval_status` / `approval_reason` pair and the units approval columns on `attendance`. *Why:* one queue for the lists, bulk approve, reminders and billing day; separate decisions end the 22 Dec bug where an approved late arrival let overtime through.
- **AL-3:** Week-off work in Manual mode: the day's hours are credited at check-out; only the week-off extra pay waits for approval, like overtime. *Why:* spec §3.3 (a later credit is "computed on its own amount when approved; the original day is never recomputed") and AJ-14 ("the extra pay isn't paid, the hours are").
- **AL-4:** When a day becomes final, attendance publishes an event; after the transaction commits, one routine that is safe to repeat credits everything final on that attendance row. The event is stored and retried (Spring Modulith), and the nightly job retries anything final but not credited. *(Built in step 1h-3, 23 Dec: §18 AP-4. Since step 1h-4 a failed day is retried by the outbox job (15 minutes later, then less and less often) and by the nightly walk; before it, only "retry now" or a restart retried it, §18 AQ-5.)*
- **AL-5:** One app copy per job through our own small `scheduled_job` table (a lease, the method ShedLock uses), which also shows each job's last run. No new library. *(Built in step 1h-4, V81: §18 AQ-9.)*
- **AL-6:** The 24-hour reminder (AJ-15) is an "overdue" flag and a count in the approvals queue; email waits for the company portal.
- **AL-7:** On billing day the system approves every item still pending from earlier months: forgotten check-outs at the shift end (since AO-Q3: as pre-filled, see "For step 1h-4" under the AO questions), overtime as recorded, late arrivals, normal days, Piece rate units as recorded, and manual entries, each saved as system-approved. Manual entries confirmed by you on 22 Dec (the risk of approving an entry nobody checked is accepted; legal deadlines: §17 item 32). *(Built in step 1h-4, 24 Dec: §18 AQ-1.)*
- **AL-8:** The trial clock counts paid time inside the shift (the share of the shift × the shift's paid minutes, the measure publish's fit check uses), only for final days, never overtime. A Salary trial needs more than its days × the paid minutes per shift.
- **AL-9:** A credit approved after its month's full close goes into the next open month, and the monthly PF / ESIC limits count it in that month (§17 item 33). *(Built in step 1h-3, 23 Dec: §18 AP-2.)*
- **AL-10:** Forgotten check-out cut-off: one global Payroll Setting (default 4 hours after the shift end). A check-out after the cut-off is refused and the day is flagged as a forgotten check-out at once. *(AO-Q1, built 23 Dec: the day stops taking its check-out at the earlier of the cut-off and the next date's check-in opening, never before the shift end.)*

**AM, step 1h-1 (22 Dec).** Build choices, **approved by you on 22 Dec** with both recommendations (AM-6 and AM-12):

- **AM-1:** AJ-8's "shift minutes" are the shift start to end with the lunch inside (540 for 9:00–18:00), as its examples show; the share is never more than 1. Attendance works out the minutes present inside the shift (`ShiftPresence`); payroll turns them into the share (`PayrollIngestionRequest.Shift#share`).
- **AM-2:** Times are read to the minute as the screens show them (9:16:40 counts as 9:16). "Within the grace" uses the exact time, the same test that flags a late arrival: with a 15-minute grace, 9:15:00 counts from 9:00, and 9:15:30 is late and counts from 9:15.
- **AM-3:** A worked day with no minute inside the shift (the worker came after it ended) gets no day or week-off credit; its overtime is still credited. Two exceptions, found in the review: a **Piece rate** day still pays its approved units (its share is 0, so it has no minimum-wage floor and no per-shift Extra Pay); and a **Salary week-off** keeps its whole Salary day, because a week-off is paid whether or not the worker came (AI-3). A Salary week-off worked for part of the shift also keeps its whole Salary day and adds Week-off Work Pay on the part worked, so working a week-off never pays less than staying home.
- **AM-4:** Overtime counts from the later of the shift end and the check-in, both at check-out and when the sweep re-checks it. *Example:* in at 19:00 after an 18:00 end, out at 21:00 → 120 minutes, not 180.
- **AM-5:** The share also applies to the Week-off Work and Festival credits worked out on that day's pay (a % or a multiple of the rate): a half day worked on a week-off gets half the week-off pay. Overtime is per hour on the whole day's rate, so its share is always 1 and a late arrival never changes the overtime rate.
- **AM-6:** Flat amounts on a part day. A % item follows the part day's pay by itself, and an Hourly flat amount per hour is paid per paid hour worked (the shift's paid hours × the share). A flat amount **per day** (Daily benefit), **per month** (Salary benefit, spread over the days), **per shift or night shift** (Extra Pay) or **per week-off or festival worked** is paid whole, because the day or shift happened. Nothing seeded uses one today (the seeded Night Allowance is a flat ₹0). **Decided 22 Dec: they stay whole** (your choice, as recommended).
- **AM-7:** Piece rate earns per unit; only its minimum-wage floor shrinks by the share (before, it shrank by the check-in to check-out time).
- **AM-8:** The trial clock reads only final days: today a `PRESENT` row with nothing pending approval, checked out, and for Piece rate its units approved (the days the sweep credits); 1h-2 moves this onto the approval table. Each paid-leave day still counts one shift (now its paid minutes). It reads the present days a page of 31 at a time and stops once the trial is passed. Both sides are compared in whole numbers (multiplied by the shift's minutes), so a part day's share is never rounded and an exact tie stays "not passed".
- **AM-9:** The trial-window label of an hours trial is "trial minutes ÷ the shift's paid minutes + 1" days (strict, like AK-2's fit: an 8-hour trial on 8 paid hours runs 2 days). A Salary trial's window stays its days.
- **AM-10:** Each credit's snapshot saves `minutesInShift` and `share`, so a part day's amount can be explained ("300 of 540 minutes").
- **AM-11:** One formula for paid minutes: `PayrollIngestionRequest.Shift#paidMinutes`, which the quote's `paidMinutes` now calls. Attendance's `shiftDurationMinutes` and the SQL sum the trial clock used are deleted.
- **AM-12 (for 1h-2):** An older bug that 1h-1 makes costlier: a shift that starts at or just after midnight and doesn't cross it (e.g. 00:00 to 08:00) dates a check-in at 23:50 to the day before. That day then has no minute inside its shift, so it gets no day credit, and the real day is marked absent. Before 1h-1 the day was paid, but on the wrong date and with about 24 hours of overtime. The fix needs your rule for how early a check-in may come. **Decided 22 Dec (as recommended):** a check-in counts for the next shift when it comes within an "earliest check-in" window before that shift's start (a Payroll Setting, default 2 hours, the example value you approved; change it in Payroll Settings), and a check-in outside every window is refused with a clear message. Built with 1h-2's check-out cut-off.

**AN, step 1h-2 questions (22 Dec).** You chose all four recommendations:

- **AN-1:** A shift's check-in window runs from the earliest check-in (AM-12, 2 hours before the shift start) up to the shift end. A check-in at or after the shift end is refused, and manual entries follow the same window. When two windows overlap (very long shifts), the next shift wins. *Why:* such a check-in earns no day pay (AM-3), and a forgotten check-out pre-filled at the shift end can then never be earlier than the check-in.
- **AN-2:** A rejected manual entry makes the day **Absent** (excused if approved leave covers it, otherwise unexcused), so the absence, auto-exit and uniform-count rules treat it as not worked. The rejection, its reason and the entered times stay on the approval record, and an admin may enter a corrected manual entry for that day.
- **AN-3:** Rejecting a normal day (the Manual mode of AJ-12) works like a rejected late arrival: the face-verified day is still paid for the time worked, and the rejection with its reason stays as a flag ATW staff can list.
- **AN-4:** Piece rate units: the approver approves the recorded count or a lower one, or rejects with a reason. Rejected units are not paid (the day is credited with 0 units; the minimum-wage top-up still applies if `PIECE_RATE_MIN_WAGE_TOP_UP` is On). The recorder may enter units again before the day is credited.

**AO, step 1h-2 (22 Dec).** Build choices made while building step 1h-2. **You approved all of them on 22 Dec** (AO-7 and AO-15 included), and step 1h-2 was committed (`5283c95`):

- **AO-1:** What each decision holds back. A pending manual entry, forgotten check-out, late arrival or normal day holds the whole day; a pending overtime or week-off decision holds only its own extra pay; Piece rate units hold the units pay. Until step 1h-3 the sweep waited while anything on the day was pending, so each day was credited once, complete. *(Since step 1h-3, §18 AP-4: a day is credited once nothing that holds the whole day is pending; a pending overtime or week-off decision holds back only its own extra credit, made when it is approved.)* The trial clock (AM-8) counts a day once nothing that holds the whole day is pending: a pending overtime or week-off decision doesn't delay it, because it never changes the time inside the shift.
- **AO-2:** Each decision is its own row, never changed once decided. A new request for the same thing (a day entered again, units entered again) replaces the current one: a pending one is cancelled, a decided one keeps its decision, and both stay in the day's history.
- **AO-3:** Who may decide. The admin who entered a day or its units never approves or rejects it, nor the overtime and week-off decisions that entry opened; a second admin with the approve permission does. When no other **active** admin holds that permission, the entry is self-approved at once, as before (a disabled admin no longer counts). A forgotten check-out may be approved by the admin who flagged it: the flag only says the worker didn't check out, and the time comes from the shift. A worker's own punch (late arrival, normal day, overtime, week-off) has no maker, so any admin with the permission decides it.
- **AO-4:** At check-in, a late arrival in Manual mode opens only a late-arrival decision, not a normal-day one as well: one question per day ("was this day all right?"). Week-off work in Manual mode opens its own decision next to it (AL-3).
- **AO-5:** Manual entries follow the punch rules: the check-in must be inside the shift's check-in window (AN-1), no time may be in the future, and overtime is recorded from the entered times (AM-4) and, in Manual mode, waits for its own approval (before 1h-2 a manual entry never recorded overtime). A manual entry can't replace a face-verified punch, and can't be made while a forgotten check-out on that day waits for approval (approve it, moving the time, instead). On a day that was a forgotten check-out, the check-out can never be moved past the shift end (since AO-Q3: or the moment the assignment ended, when that came earlier). A manual entry with no check-out is refused when the worker already has another open day, or when the day's check-out has closed (its closing time since AO-Q1; nobody could ever close it). Entering a day again re-opens its manual-entry and overtime decisions; an existing week-off decision is kept.
- **AO-6:** The approver approves as entered or rejects; to correct a manual entry, enter it again. The approver can change only the overtime minutes (down, AL-2), the Piece rate units (down, AN-4) and a forgotten check-out's time (earlier, between the check-in and the shift end, or the moment the assignment ended when that came earlier (AO-Q3); saved as an attendance adjustment). Bulk approve approves everything as recorded.
- **AO-7:** Rejecting a manual entry (AN-2) also cancels the day's other pending decisions (overtime, week-off, units), since an absent day has none of them. The absence is excused when leave covers the day, approved **or still pending** (the close-out's existing rule, reused so a rejected entry and a missed day are treated alike; AN-2 said "approved leave"). If the absence is unexcused, the three-absences-in-a-row exit applies, as in the close-out. A day that had a forgotten check-out keeps that mark after the rejection, so a corrected entry stays capped at the shift end (AO-5).
- **AO-8:** Forgotten check-outs. An admin can flag one only after the shift has ended (or, since AO-Q3, once the assignment has ended), and a day can't be flagged twice (re-flagging used to reset an approved day). The next check-in or check-out flags any open day past its closing time (its cut-off before AO-Q1) by itself. When that happens at a check-out, the flag is saved even though the check-out is refused (`CHECK_OUT_CLOSED`); at a check-in it is undone if the check-in fails (the face doesn't match, say) and made again at the next punch.
- **AO-9:** The missed-day close-out waits until a shift has ended: a night shift ending this morning isn't marked absent before its end.
- **AO-10:** The uniform free-quota count of days worked leaves out a day whose manual entry is still pending.
- **AO-11:** Settings. The normal-day mode is optional when saving a company's attendance settings (left out = unchanged), so today's screens keep working. The two new Payroll Settings take whole hours: earliest check-in 0 to 12 (default 2), forgotten check-out cut-off 1 to 12 (default 4).
- **AO-12:** One approvals queue, `/api/v1/admin/attendance/approvals`: a list with filters (status, type, company, vacancy, assignment, dates, overdue), a summary with the pending and overdue counts per type, approve, reject with a reason (required, up to 500 characters) and bulk approve (up to 200; each request on its own, so one failure doesn't stop the rest). Pending for 24 hours or more = overdue (AL-6). The old `/{id}/approve` and `/{id}/units/approve` endpoints and the daily report's approval-status filter are removed; each attendance row lists its decisions instead of the old approval fields.
- **AO-13:** Smaller limits: a bulk manual entry takes up to 200 workers; units have up to 2 decimals; an unexpected error on one bulk item is reported for that item and the others go on.
- **AO-14 (known gap):** Company owners can't approve forgotten check-outs yet, because the company portal doesn't exist; ATW admins approve them for now.
- **AO-15:** A manual entry's check-out must be before the day's check-out closing time (the cut-off, AL-10; since AO-Q1 the earlier of it and the next date's check-in opening), the same limit a punch has. *Why:* no more overtime can be recorded by hand than by face, and a mistyped next-morning check-out isn't saved as a night of overtime (in Auto overtime mode, or when the entry is self-approved, nobody would catch it). A company needing longer overtime raises the cut-off setting (up to 12 hours).
- **AO-16:** A new read-only endpoint, `GET /api/v1/admin/attendance/{attendanceId}/history` (`attendance.view`): the day with its current decisions, every decision ever made about it and every edit. *Why:* approve now answers with the queue item, so without it the adjustment written when an approver moves a forgotten check-out's time, and a day's full decision history, could not be read back.
- **AO-17 (from the review):** A face-verified check-out is protected. A manual entry whose day has one (the worker checked out by face on a day entered by hand) can't be rejected, because the punch proves the worker was there; to correct the check-in, enter the day again without a check-out (the face check-out stays), then decide that entry. A new entry can't change a face-verified check-out either (leaving the check-out out keeps it, and so does sending it back to the minute, as the app shows it: the punch is kept to the second; a check-in after it is refused with a message that names the face check-out). And a day that was a forgotten check-out can't be left open again by an entry: after a rejected entry, the corrected entry must give a check-out, no later than the shift end. *Why:* rejecting used to erase the face-verified time for good, and typing over it left the punch's face score and location on a typed time.
- **AO-18 (from the review):** A manual entry is taken only for a day payroll walks: never after the assignment ended (the ending day itself is fine, but the check-in must come before the ending moment, as a punch needs an active assignment: an auto-exit recorded at 00:15 leaves that date's shift unworkable), none for an assignment that ended as a day-1 no-show, none for an application never accepted. *Why:* such days were accepted and approved, then never paid, with no message. Whether entering day 1 should instead undo a no-show was question AO-Q5 below (decided 22 Dec: no, it stays refused).
- **AO-19 (from the review):** The payroll sweep walks a day only once its shift has ended, the close-out's boundary (AO-9; both use one shared rule now), so a night shift's yesterday waits until that shift ends this morning. The sweep reads each walk's days and their decisions from one database snapshot, and so does the trial clock. *Why:* a sweep between midnight and the end of a night shift could credit a Salary week-off before a late check-in for that day; and with the decisions in their own table, two separate reads could see the old day with the new decision (for example pay a day just rejected).
- **AO-20 (from the review):** Smaller fixes: a requested sort of the approvals list always ends with the id, so paging never shows a request twice or skips one; a bulk manual entry enters a repeated worker once, and the 200 limit and the units limits (8 digits, 2 decimals) are checked by the service too, not only by the request, and counted the same way (a trailing zero is a decimal: 12.340 is refused, 12.34 is taken); the reject reason's 500 characters are counted after trimming, as documented.

**AO questions from the review (22 Dec). Decided 22 Dec: you approved every recommendation.** AO-Q1 to AO-Q4 are built as a small follow-up to step 1h-2 (23 Dec, committed `b4f4b10`; the rules as built, with your four answers to the questions the build raised, are under each question); AO-Q5 changes nothing (a day-1 no-show stays refused):

- **AO-Q1 (very long shifts):** When a shift's length plus the earliest check-in plus the cut-off adds up to more than 24 hours (today: shifts over 18 hours; shifts over 10 hours if the cut-off is raised to 12), a worker who forgot to check out is told "check out first" when arriving for the next shift, and that check-out records overtime on the previous day that was never worked. *Recommendation:* a day stops taking check-outs at the earlier of its cut-off and the next shift's check-in opening (never before its own shift end); a check-in in the next shift's window then flags the open day as a forgotten check-out.
  - **Built 23 Dec (follow-up to 1h-2, committed `b4f4b10`).** A day stops taking its check-out at its **closing time**: the earlier of its shift end + the cut-off in force on that day and the moment the next date's check-in opens (that date's shift start − the earliest check-in in force on it), never before its own shift end. One formula, `PayrollIngestionRequest.Shift#checkOutWindow` (how long after the shift end a check-out is still taken: the cut-off, or 24 h − the shift's length − the earliest check-in when that is shorter, never below 0), used by everything that asks whether a day's check-out has closed: check-in ("check out first", or flag the open day), check-out (`CHECK_OUT_CLOSED`) and manual entry (its check-out limit; leaving a day open). The messages are unchanged; only the time moves. *Examples* (cut-off 4 h, earliest check-in 2 h): 09:00–18:00 closes at 22:00 and 22:00–06:00 at 10:00 the next day, as before; a 20-hour shift 06:00–02:00 closes at 04:00, when the next check-in opens.
  - **A 24-hour shift** (08:00–08:00) closes at its end, 08:00. A check-in for the next shift from 06:00 to 07:59 is told "check out first" until 08:00; from 08:00 the open day is flagged as a forgotten check-out and the check-in goes ahead.
  - **Review fix (23 Dec).** A manual entry may always record the shift end itself, also on a day that closes at it: before the fix a 24-hour shift's 08:00 check-out was refused and only 07:59 could be entered, one minute short of the full shift a forgotten check-out pre-filled at 08:00 pays. After the shift end such a day refuses with "The check-out can be at most the shift end (…): the shift of … stops taking check-outs at its end, the same limit a punch has." A punch is unchanged (refused from the closing time, flagged at the shift end, same pay). On an ended assignment whose cap comes before the closing time, a check-out past both now gets the ending's message, which names the limit that binds.
  - **The next calendar date always counts** (the design's OQ2, as recommended), even when the worker can't work it (a week-off, or after the vacancy's last day), so the closing time depends only on the vacancy's shift and the two settings. A new earliest check-in from a date X also moves the closing time of the day before X (by design; since step 1h-4, a Payroll Settings change that takes published vacancies' overtime out of reach this way shows a warning, §18 AQ-8).
- **AO-Q2 ("overtime starts after" vs the cut-off):** A vacancy whose overtime starts after 4 hours (the seeded highest company choice) can never record overtime with the seeded 4-hour cut-off, because a check-out must come before the cut-off. *Recommendation:* refuse publishing such a vacancy, and warn in the cost preview, with a clear message (raise the cut-off or lower the choice).
  - **Built 23 Dec (follow-up to 1h-2, committed `b4f4b10`).** Overtime is recorded only at a check-out, so overtime whose "starts after" hours don't fit before the closing time (AO-Q1's formula) can never be recorded. It is a **block** in the vacancy pay quote: shown in a draft's cost preview, refused at publish (422 with the block) and shown in a published vacancy's preview. It is checked on the two settings in force on the quote's date (today), only for a vacancy that allows overtime and whose Pay Structure has an active Overtime Pay; "starts after" equal to the time left is out of reach too (a check-out must come before the closing time); a setting with no value is a block naming it. Not checked when a draft is saved. The company's grace is not counted (the design's OQ3, a known limit: the grace is the company's own setting and may change after publish).
  - The text is the fact plus only the fixes that each help on their own: lower "starts after" (when the company may pick that low) or else turn overtime off, raise the cut-off, shorten the shift, lower the earliest check-in. *Example* (the seeds: a 4-hour cut-off, company picks 0 to 4 h): "No overtime can be recorded on this vacancy: it starts after 4 h, but a check-out is taken only until 4 h after the shift end (the “Forgotten check-out cut-off” in Payroll Settings). Lower “starts after” to 3 h or ask a Super Admin to raise the cut-off."
  - **Your answer (22 Dec) on the reverse case** (the design's OQ1: a Super Admin lowers the cut-off or raises the earliest check-in, so live vacancies' locked "starts after" can no longer be reached): allow the change with a non-blocking warning. **Built in step 1h-4 (24 Dec, §18 AQ-8):** the Payroll Settings preview and the saved change carry a warning that names the published vacancies whose overtime could no longer be recorded (up to 10, then a count). Such a vacancy's preview still shows the block once the change is in force.
- **AO-Q3 (an ended assignment's open day):** A worker removed while checked in can still check out, and earn overtime, until the cut-off; if nobody checks out, the payroll walk waits for ever. *Recommendation:* when an assignment ends, its open day becomes a forgotten check-out pre-filled at the earlier of the shift end and the ending time; the hourly job of step 1h-4 also looks at ended assignments.
  - **Built 23 Dec (follow-up to 1h-2, committed `b4f4b10`).** Every ending (company removal, auto-exit, day-1 no-show, extension clash) publishes `VacancyAssignmentEndedEvent` (vacancy's lookup API) inside the ending's transaction (Spring Modulith's outbox, the `event_publication` table; no migration). After the commit, attendance's listener flags the assignment's open days (checked in, never checked out) as forgotten check-outs: the check-out pre-filled, no overtime, a pending `FORGOTTEN_CHECKOUT` decision for an approver (never self-approved). It runs in the background, is delivered again after a restart if it fails, and is safe to repeat; with nothing open it does nothing. *(Since step 1h-4 a failed one is retried by the outbox job, not at a restart, §18 AQ-5.)*
  - **The limit** (the pre-fill, the approver's "only earlier" bound and a manual entry over a flagged day): the shift end, or the moment the assignment ended when that came earlier; never before the check-in. **Extension clash (your answer, 22 Dec): always the shift end.** The worker keeps the shift they were on, because the company's extension caused the clash. A clash in the middle of a shift is therefore pre-filled at a shift end still to come; approving it early pays the same (accepted).
  - **Ending cap** for a manual entry on an ended assignment: its check-out may be at most the moment the assignment ended; after an extension clash, the later of the ending and that day's shift end. Such a day can't be left open by an entry (the design's OQ2 and OQ3, as recommended).
  - **No more punched check-outs:** a check-out on an ended assignment flags every open day at its limit (saved) and is refused (`CHECK_OUT_CLOSED`). **Check-in:** after the face check the assignment is read again; if it has ended meanwhile, the check-in is refused and nothing is saved. **AO-8 relaxed** (the design's OQ4): the admin's "flag as forgotten check-out" works before the shift end once the assignment has ended, since the worker can no longer check out.
  - **Known race:** the listener can't see rows not yet committed, so a check-in or manual entry committing just after it ran leaves that day open; the hourly job (step 1h-4) is the backstop: it flags such a day within about an hour, at the same limit as any other.
- **AO-Q4 (accepted after the day's shift):** The day the worker is accepted counts as day 1 even when that day's shift is already over (a check-in that evening is refused), so the close-out marks it absent and may end the assignment as a day-1 no-show. *Recommendation:* employment starts on the first shift whose check-in window was still open when the worker was accepted.
  - **Built 23 Dec (follow-up to 1h-2, committed `b4f4b10`).** Day 1 = the first shift whose check-in window was still open when the worker was accepted: the acceptance date (IST), or the vacancy's start date when that is later, unless that shift had already ended at the acceptance; then the next date. **Never goes back (your answer, 22 Dec):** day 1 is never dated before the acceptance date. Accepted at 01:00 on 2 Dec onto a 22:00–06:00 vacancy, day 1 is the shift of 2 Dec (22:00 that evening), not the shift of 1 Dec still running. One shared rule (`ShiftCalendar`, in vacancy's lookup API) for check-in, the close-out, the day-1 no-show check, manual entry, the payroll sweep, the extension-clash check and publish.
  - *Examples:* accepted at 20:00, after that day's 09:00–18:00 shift ended → day 1 is the next day (no absence and no day-1 no-show for the day of the acceptance). Every day of the week a week-off → no working day and never a day-1 no-show (the old code looped for ever there). Accepted after the vacancy's last shift ended → no working days: a check-in or entry for any date is refused ("This assignment has no working days: the worker was accepted at …, too late for the vacancy's last shift (…).").
  - **Direct assign (your answer, 22 Dec):** refused (422) when a worker assigned now would have no working day before the vacancy's end date ("This vacancy has no working day left: a worker assigned now could first work on 2026-12-01, after its end date (2026-11-30). Extend the vacancy's end date first."), or when every day of the week is a week-off ("This vacancy has no working day: every day of the week is a week-off."). So no new assignment without a working day can be made; one made before this (dev data only) is never closed out and keeps its headcount slot, because `VACANCY_ENDED` isn't wired.
  - **Publish's trial fit** (the design's OQ2, as recommended; changes AK-12): counted from day 1 of a worker joining now. When that day is after the end date the refusal now reads "The trial (1 day) doesn't fit this vacancy: a worker joining now would start on 2026-11-27, after its end date (2026-11-26), so no worker can work it. Extend the vacancy."
  - **Manual entry** (the design's OQ4, as recommended): a check-in before the acceptance (read to the minute) is refused ("The worker was accepted at …, so a check-in at … can't be recorded: attendance must start after the acceptance.").
  - **Extension clash:** the other assignment's booked days start on its day 1 (an older bug used the raw acceptance date); an assignment whose day 1 falls after its vacancy's end date never clashes.
- **AO-Q5 (a day-1 no-show who did come):** AO-18 refuses a manual entry for a day-1 no-show. Should entering day 1 instead undo the no-show and re-open the assignment? *Recommendation:* keep refusing. If reinstating is needed, make it its own admin action with its own checks (for example, whether the place was already refilled), not a side effect of a manual entry. **Decided 22 Dec:** keep refusing; nothing is built.
- **Deferred (22 Dec, nothing built):** a `firstWorkingDay` field on the application response, so the admin sees whether a worker accepted late in the day must still check in today (AO-Q4 OQ3); publish looking ahead at settings changes already scheduled (AO-Q2 OQ2); a refusal or warning when a draft is saved (AO-Q2 OQ4); anything automatic for vacancies already published with overtime out of reach (AO-Q2 OQ5); limiting the "starts after" choices on the form (AO-Q2 OQ6); leaving flags made at an ending out of a reliability score (AO-Q3 OQ5, note (c) below; no score exists yet); a grace floor for shifts that take no check-out after their end (AO-Q1 OQ1: none, not built).
- **For step 1h-4** *(done 24 Dec, §18 AQ: (a), (b) and (d) are built; (c) stays a note, since no score exists yet)*: (a) the hourly job reuses `AttendanceService.flagForgottenCheckouts`; it also flags running assignments' days whose check-out has closed (AO-Q1's closing time), and scans ended assignments (the backstop for AO-Q3's race); (b) the billing-day approval (AL-7) approves forgotten check-outs **as pre-filled**, never reset to the shift end, because an ended assignment's pre-fill can be earlier (AO-Q3); (c) a future reliability score must not count the system's flags made at an ending; (d) the warning when a Payroll Settings change lowers the cut-off or raises the earliest check-in (your answer to AO-Q2's reverse case).

**AP, step 1h-3 (22–23 Dec).** Your three answers before it was built (all as recommended), each now with its rule as built. Then the choices made while building step 1h-3 (23 Dec), **for your review** (AP-4 to AP-10; AP-8's wait you kept on 23 Dec), the 23 Dec review and its fixes, its known limits, and what step 1h-4 had to do (done 24 Dec, §18 AQ). Step 1h-3 is built and tested (23 Dec: 2,880 tests pass, none fail) and committed (`40e15ef`):

- **AP-1 (settled assignments):** Once an assignment's pay is settled (AI-19), manual entries and units for any of its days are refused (422) until Phase 2 brings payroll corrections (AJ-16).
  - **Built 23 Dec.** The refusal is 422 `BUSINESS_RULE_VIOLATION`: "This assignment's pay is settled, so its attendance can't be changed; that needs a payroll correction, which isn't available yet." A manual entry checks it right after the assignment is read: after the request's own 400 checks, before the employed-day check, any lock and every time rule. Recording units checks it after the row lock and the PRESENT and Piece rate checks. Decisions don't check it: a settled assignment has nothing pending. An end-date extension clears the settled stamp of the assignments still running (AI-28), and the refusal lifts with it; an ended assignment stays settled.
  - *Known race, accepted:* the check reads the assignment without any lock that settling takes. An entry that races the settling by milliseconds can still be saved; its own event then credits the day. On an unpaid trial that credit stays HELD, because the release or forfeit has already run.
- **AP-2 (closed months):** Entries for days of a month whose earnings, or the full month, are closed stay allowed; their credit is paid in the next open month (AJ-17, AL-9).
  - **Built 23 Dec.** A credit now has two dates. `credit_date` stays the day worked: it picks the rates, minimum wage, settings and terms, and it stays in the "one credit per assignment, day and type" key. The new `payroll_month` (V79) is the month the credit is paid in. Payroll picks it when it saves the credit: the work month, or, when the company has already fully closed it, the first later month that isn't fully closed. A month with no close row is open. A credit saved while its payroll month's earnings are closed (from the 1st to the billing day) starts `EARNINGS_CLOSED`, joined to that month's close. *(Since step 1i the credit has no link to the close, and it starts `RELEASED` (`MONTH_RELEASE`) in a released month; an `OPEN` credit below is now a `PENDING` or `RELEASED` one, §18 AR-1, AR-3.)*
  - The monthly running totals (the PF and ESIC wage limits) count each credit in its payroll month, as AL-9 says; §17 item 33 is still open for the CA.
  - An unpaid trial's HELD credit is saved in a provisional payroll month and adds nothing to the totals. Its release moves it into the first month from there on that isn't fully closed, and adds it to that month's totals as saved (AI-14).
  - An OPEN credit of an assignment whose unpaid trial still has HELD credits in its payroll month (the trial was passed a moment ago, and their release follows) is capped against them too, like a HELD one. The release adds them as saved, with no new cap, so without them the month's Employee PF could pass ₹1,800 (review MONTH-1). Without an unpaid trial nothing is held, so nothing more is read.
  - Each month looked at is locked in shared mode before its state is read; a month close takes the same lock exclusively. So a credit and the close of its month never overlap. Payroll refuses to pick the month inside a transaction stricter than READ COMMITTED: an older snapshot can't see a close that committed meanwhile.
  - V79 gave every existing credit its work month. Credits made OPEN in a fully closed month before V79 (old AI-24) stay in that month; re-seed to clear them.
- **AP-3 (a rejected manual entry on a week-off):** It makes an unworked week-off, not an absence: it doesn't count towards the auto-exit for absences in a row, and a Salary worker keeps the paid day off (AI-3). On other days AN-2 stays: a rejected entry makes the day Absent.
  - **Built 23 Dec.** A new attendance status, `WEEK_OFF` (the column is plain text, so no migration). Rejecting a manual entry on one of the vacancy's week-off days turns the row into `WEEK_OFF`: its times, overtime and units are cleared, and its other open requests are cancelled (AO-7). No leave is looked up and no auto-exit check runs. On a working day nothing changed: the day becomes Absent (excused when leave covers it) and the auto-exit check runs.
  - Pay is the same as a week-off with no row: on Salary one `SALARY_DAY` credit, a paid day off, which keeps the row's attendance id; on Daily, Hourly and Piece rate nothing. Only the payroll walk pays it, never the day-final event, and it waits like a week-off with no row: `FIRST_DAY_PENDING` while the worker has never come, and while an earlier working day of the same pass is still open as a whole (no row, a pending request that holds the day, or no check-out; AP-8). So the paid day off appears at the next sweep, not at the rejection (step 1h-4: the nightly run).
  - A `WEEK_OFF` row never counts as "the worker came": the day-1 no-show check, the wait for day 1 and an ended assignment's leaving day all leave it out. The auto-exit run skips it like a week-off with no row: it neither breaks nor extends a run of absences.
  - The day can be entered again until its paid day off is credited; after that the entry is refused with the paid-day-off message (AP-6).
- **AP-4 (credits on events):** A day is credited when it becomes final, by an event, not by the sweep (AJ-10, AL-4).
  - **What publishes.** The check-out, a manual entry, recorded units and every approval or rejection (bulk approve included) publish `AttendanceDayFinalizedEvent` in the transaction that writes the day, after the save and with the row still locked, but only when the day has a credit to make now. Check-in, the forgotten check-out flags, the close-out and the walk never publish.
  - **One rule for what a day pays,** `DayPayStatus`, shared by the trial clock, the publisher, the walk and the crediting routine. Checked in this order: a pending request that holds the whole day (manual entry, forgotten check-out, late arrival, normal day) → it waits (`APPROVAL_PENDING`); a `WEEK_OFF` row → it waits while anything is pending, otherwise a Salary paid day off (AP-3); an absence or a leave day → it waits while anything is pending, otherwise it pays nothing; no check-out → `CHECKOUT_MISSING`; Piece rate units not decided → `UNITS_PENDING`; otherwise the day is credited. A pending overtime or week-off work decision holds back only its own extra credit: the day is credited now, and the event that decision publishes later adds only the extra. This replaces AO-1's "until step 1h-3".
  - **Delivery.** Spring Modulith saves the event in the `event_publication` table (the transactional outbox, like the email and KYC events) in the same transaction, and hands it to the listener `attendance.credit-final-day` only after the commit: a write that rolls back publishes nothing. The listener runs in the background, outside any transaction. It reads the assignment and works out its pay context (employed window, pay type, shift, trial). When that context already says an unpaid trial is passed, it releases the trial's HELD credits first, as the walk does before it walks, so the day is capped against totals that hold them (AP-2, review MONTH-1). Then it credits the day in one READ COMMITTED transaction of its own (the row locked first, then its requests read, then payroll), and then checks the trial again and releases the HELD credits if the trial is passed now (the day it just credited may have passed it). It trusts only the two ids and reads the day again under its lock, so a late, repeated or stale event is harmless: payroll makes only the credits the day doesn't have yet. An application that no longer exists, or was never accepted, has nothing to credit.
  - Each event carries a fresh `eventId`, so two events for one day are never equal. The listener id and the event's class name are saved in the outbox: never rename them without migrating the saved rows.
  - **Failures** are logged (WARN for a business failure such as a missing Payroll Setting, ERROR for anything else) and rethrown, so the event is marked FAILED and nothing is saved for the day. The user's write has already committed. The day waits for a retry: since step 1h-4 the outbox job resends the event (15 minutes later, then less and less often) and the nightly walk credits the day, and "retry now" does it at once (§18 AQ-5; before step 1h-4 only "retry now" or a restart did, known limits below).
  - The dev seeder waits for these credits before its steps 3, 5 and 7: every 500 ms, for up to 2 minutes, until no day-credit event is waiting or running; then it logs how many failed and goes on.
- **AP-5 (the settled mark):** A new table, `attendance_pay_progress` (V79), keeps one date per assignment, `settled_through`: every employed day up to it is credited in full or pays nothing. It replaces payroll's newest credit date as the point where the close-out and the walk resume, because days are now credited one at a time, in any order.
  - The close-out and the walk start the day after the mark (day 1 while there is none).
  - Only the walk moves it forward: when it finishes, or when a day fails (before the failure goes on), the mark moves to the end of the unbroken run of settled days the walk began with. That write never moves it back.
  - A manual entry on or before the mark moves it back to the day before the entry, so the close-out and the walk pass that day again. That write never moves it forward.
  - **The check before settling.** When a walk that began after the mark reaches the end of a finished window, it walks the whole window again from day 1 with the same rules. A day the mark passed while it wasn't settled is found there: it is credited when it can be; otherwise it is reported, the mark goes back to the day before it, and the assignment isn't settled.
  - No backfill: existing assignments have no mark and start from day 1. The row is deleted with its application (ON DELETE CASCADE): it is progress, not financial history.
- **AP-6 (the credited-day lock):** A day (assignment and date) is credited once payroll holds any credit for it: any type (a paid day off included) and any status (HELD and FORFEITED too). Credits are never deleted, so a credited day never unlocks. `CreditedDayLock` is the one place attendance asks; the answer comes from PostgreSQL in the caller's transaction, never from a cache. Phase 2's corrections will replace the refusal there (AJ-16).
  - The refusals are 422 `DAY_CREDITED`, each with its own message (the date written like "3 Dec 2026"):
    - a manual entry or re-entry: "The shift of 3 Dec 2026 is already credited to payroll, so its attendance is locked and can't be entered again. Overtime or week-off work still waiting for a decision can be approved (overtime with fewer minutes) or rejected; any other change needs a payroll correction, which isn't available yet."
    - a manual entry on a week-off that has no row, or only a `WEEK_OFF` row: "The week-off of 3 Dec 2026 is already credited to payroll as a paid day off, so attendance can't be entered for it. That change needs a payroll correction, which isn't available yet."
    - recording units again: "The shift of 3 Dec 2026 is already credited to payroll with its approved units, so units can't be recorded again. A different count needs a payroll correction, which isn't available yet."
    - deciding any request other than overtime or week-off work: "The shift of 3 Dec 2026 is already credited to payroll, so this request can't be decided any more: on a credited day only overtime and week-off work can still be approved or rejected. Any other change needs a payroll correction, which isn't available yet."
  - Still allowed on a credited day: approving (overtime with fewer minutes), rejecting and bulk approving overtime and week-off work. Each pays only its own extra credit, or none, and changes no attendance fact.
  - Where it is checked: a manual entry (single, or each bulk item in its own transaction) takes the assignment's day lock, then the day's row lock (when the day has a row), then checks; recording units checks under the row lock; a decision checks after locking the row and then the request. Not checked, because they never reach a credited day: check-in, check-out, the forgotten check-out flags, the close-out, leave decisions and every read.
  - **The day lock** is a PostgreSQL advisory lock per assignment, held until the transaction ends (its key is salted, so it never equals payroll's lock keys for the same id). A manual entry, the paid day off on a week-off with no row, and the close-out take it first, so they run one after another. It makes the check safe on a day that has no row yet.
  - **One global lock order,** written in `CreditedDayLock` and `PayrollCreditService`: the day lock → the attendance row → its requests → payroll's assignment lock → the payroll month locks, oldest first → statutory eligibility rows → running totals → the worker's deduction lock. Release and forfeit: the assignment lock → the month locks → the totals. A month close: the month's exclusive lock → its close row → its credits. A path may skip a lock but never take one out of order, so two writers never wait for each other in a circle.
  - The daily report and the monthly register show `credited` on each row, read with one query per page or month (none for an empty page).
  - V79 checks that no request other than overtime or week-off work is pending on a day that already has a credit (nobody could ever decide it). If one is, the migration stops: "V79: an attendance request is pending on a day that already has a payroll credit, so it can never be decided (plan §18 AP-6). Re-seed this database." None is expected: V74's clean start removed every credit, so only a database where the code of steps 1f to 1h-2 entered a credited day again, or recorded its units again, can have one. The fix is to re-seed it. V79 doesn't cancel such a request (review V79-UNITS-1, V79-ENTRY-2), because the edit that opened it wrote facts the credit wasn't paid from. A cancelled manual entry would leave its unapproved times in force, so their overtime or week-off work would then be paid. A cancelled units request would leave the day with no units decision (it had replaced the one the credit was paid from), so the day would wait `UNITS_PENDING` for ever.
- **AP-7 (month close and reports by payroll month):** A month's earnings, or the full month, can be closed only after the month has ended, by the app clock (IST): its days are still being worked and credited until then. Otherwise 422, for example "December 2026 hasn't ended yet, so it can't be closed. Its earnings can be closed from 1 Jan 2027." An unknown company is still 404 first. *(Step 1i rewords the text to "December 2026 hasn't ended yet, so it can't be released or closed. It can be released from 1 Jan 2027." (§18 AR-15), and since step 1i only the release moves credits (Pending to Released); the full close moves none (AR-4, AR-6).)*
  - Both closes move the credits paid in the month (their `payroll_month`): the month's own days and any earlier month's day paid late.
  - The payslip, the salary sheet and the ECR/ESIC file go by payroll month; each payslip line shows its `creditDate` and `payrollMonth`. The earning calendar stays by work date and shows each day's `payrollMonth`.
  - The credit list and detail show `payrollMonth`; the list filters by it (`payrollMonth=2026-12`) and can sort by it.
- **AP-8 (the sweep becomes "retry now"):** `POST /admin/payroll/credits/sweep` (permission `payroll.run_sweep`) stays as the "retry now" behind the events (AJ-18), and it also runs the close-out. Since step 1h-4 the nightly job runs this same sweep every night at 01:00 India time, so pressing it is optional: it only runs the sweep sooner (§18 AQ-4). It runs the close-out first, then walks each assignment that isn't settled, from the day after its mark to its last ended shift (yesterday at most) or the end of its window, whichever comes first.
  - It reads 31 days at a time, each page from one read-only snapshot, and classifies each day with `DayPayStatus`. A day with a credit to make goes to the same routine as the events, which locks and reads the row again: its answer counts, not the snapshot's.
  - A week-off with no row on Salary is a paid day off, credited under the day lock (on other types, nothing). A working day with no row waits `ATTENDANCE_MISSING` on an active assignment, and is an unpaid absence on an ended one.
  - **A waiting day no longer stops the walk.** The final days after it are still credited; the first waiting day is reported (`waiting[]`), and the mark stops before it. A day credited while its overtime or week-off work still waits for a decision counts as waiting (`APPROVAL_PENDING`).
  - **The extra wait:** a Salary paid day off (a week-off with no row, or a `WEEK_OFF` row) waits for day 1 (`FIRST_DAY_PENDING`) while the worker has never come. Within one pass it also waits while any earlier working day of that pass is still open as a whole: no row (`ATTENDANCE_MISSING`), or a row still waiting on something that holds the day, as the crediting routine answers under the row lock (a pending manual entry, forgotten check-out, late arrival or normal day: `APPROVAL_PENDING`; no check-out: `CHECKOUT_MISSING`). The week-off waits for that day's reason. Such a day can still become an absence that ends the assignment before the week-off: a rejected manual entry makes a working day Absent (AN-2), which can auto-exit the assignment with that day as the leaving day (AI-4), and a paid day off is never taken back. A day credited while only its overtime or week-off work waits holds nothing: it is locked (AP-6), so it can't become an absence. Nor does a pending entry on a week-off date: rejected, it is an unworked week-off (AP-3). The first walk after the earlier day is settled pays the week-off. **Decided 23 Dec: keep the wait** (your choice). It stays the one case where a waiting day holds back a later day (AJ-10 says it never does); only a Salary paid day off waits. (The walk before 1h-3 stopped at the first day that wasn't final, so it never paid such a week-off either. The first 1h-3 build waited only after a day with no row, so a week-off could be paid while an earlier day's manual entry was pending, and it stayed paid when rejecting that entry auto-exited the assignment: review MONEY-1.)
  - `daysProcessed` counts the days the walk handed to the routine (not the check before settling); a day credited already adds no credit. The trial release and forfeit and settling work as in step 1f (AI-19), with the check before settling (AP-5).
- **AP-9 (config):** `spring.task.execution.pool.core-size=4`: the background listeners (day credits, ending flags, emails, KYC) share 4 threads. A day credit, an ending flag or a KYC event holds one connection at a time (the day credit's leaving-day read runs in its own read-only transaction, so the listener never keeps a connection while the day's own transaction runs, review CONC-1). An email send briefly holds two (its listener's transaction and the notification log's). So the listeners hold at most 8 of Hikari's default 10 connections (review DOC-2). The test profile sets `spring.modulith.events.republish-outstanding-events-on-restart=false`, so a test run never resends old events; step 1h-4 turned it off in the main config too (`EVENTS_REPUBLISH_ON_RESTART`, default false), when the outbox job took over the retries (§18 AQ-5). Integration tests wait for the day credits with `CreditPublications.awaitAttempted`.
- **AP-10 (dropped):** the salary sheet's `earlierMonthDaysCount` isn't built. `creditDaysCount` counts the work dates paid in the month, earlier months' late days included (so it can pass the days in the month), and each payslip line shows its `creditDate` and `payrollMonth`.
- **Review (23 Dec):** an adversarial review of step 1h-3 confirmed four important problems, all fixed:
  - **MONEY-1:** a Salary paid day off now waits while any earlier working day of the pass is still open as a whole, not only one with no row (AP-8).
  - **MONTH-1:** the event releases a passed trial's held credits before it credits its day, and payroll caps an OPEN credit against the trial's credits still HELD in its payroll month, so a release can't take the month's Employee PF past ₹1,800 (AP-2, AP-4).
  - **V79:** its cancel of the requests pending on credited days is replaced by a check that stops the migration; the advice to re-run an UPDATE after a rolling deploy is withdrawn (AP-6).
  - **CONC-1:** the day credit's leaving-day read has its own read-only transaction, so each listener thread holds one connection at a time (AP-9).
  - The nits were text fixes (the OpenAPI and doc wording; a fully closed month's "never changes" now covers only that company's salary sheet and ECR/ESIC file, not the pay slip, which spans every company; the sweep's lock text; the connection count) plus two test fixes: a HELD or FORFEITED credit locks its day, now checked against the database (TEST-1), and the Daily `WEEK_OFF`-row test now reaches the Sunday's pay decision (TEST-2).
- **Known limits** (accepted for now; step 1h-4 closed the last three on 24 Dec, §18 AQ):
  - **The settled race** (AP-1): an entry racing the settling by milliseconds is saved; its event credits the day, but on an unpaid trial that credit stays HELD.
  - **A mark racing an entry** (AP-5): a manual entry that commits after the walk read its page moves the mark back, but that walk's own move of the mark can still pass the day. The day's own event credits it once it is final, and the check before settling finds it, so the assignment is never settled over it.
  - **Salary week-offs are paid only by the walk** (AP-3, AP-8): a week-off with no row, and a `WEEK_OFF` row, got their paid day off only at the next "retry now". *Closed by step 1h-4:* the nightly walk at 01:00 pays them every night.
  - **Failed day credits wait** (AP-4): a day whose event failed waited for "retry now" (it credits the day; the outbox row stays FAILED) or a restart (it resent the event). *Closed by step 1h-4:* the outbox job resends the event with a back-off (AQ-5), and the nightly walk credits the day.
  - **The outbox grows** (§8.3): every day credited by an event leaves a completed row in `event_publication`, and nothing deleted them. *Closed by step 1h-4:* the outbox job deletes finished events older than 7 days (AQ-5).
- **For step 1h-4** (besides (a) to (d) under the AO questions) *(done 24 Dec; how each was built is in §18 AQ)*:
  - System decisions (AL-7's billing-day approvals) go through `AttendanceApprovalService.approveLocked`, the path an admin's approval takes, with the system as the decider: never a bulk UPDATE. So the lock order, the credited-day check and the day-final event all still apply. *Built (AQ-1):* each system approval takes the same locks and checks as an admin's (`lockForDecision`, which `approveLocked` uses too), is saved as `SYSTEM_APPROVED` and publishes the day-final event.
  - The billing-day job credits the days it approves before it fully closes the month (`closeFully`), for example by running the walk for those assignments: the day-final events run in the background after the commit, so a close that doesn't wait for them pays those days a month later (AP-2). *Not needed in step 1h-4:* the nightly job closes no month (AQ-2). The approved days are credited by their events and by the walk that runs right after, in the same night. An automatic close added later must keep this order. *(Step 1i adds an automatic release, not a full close (§18 AR-8): a credit made after the release still counts in that month and starts Released, so the release doesn't depend on this order. The full close stays an admin action, allowed only from billing day (AR-21).)*
  - A scheduled resubmission of FAILED day-credit events and a purge of completed ones; then turn `republish-outstanding-events-on-restart` off in production, and hide the sweep endpoint (it stays as the hidden admin "retry now" tool, AJ-18). *Built (AQ-5), with one change:* the outbox job retries the failed events of every listener, not only day credits, with a back-off; it dead-letters them after 8 tries and deletes finished ones after 7 days. The restart resend is off by default in every environment. The sweep endpoint stays visible as "retry now" instead of hidden (AQ-4).
  - The warning when a Payroll Settings change lowers the forgotten check-out cut-off or raises the earliest check-in (your answer to AO-Q2's reverse case; (d) under the AO questions). *Built (AQ-8).*
  - The hourly forgotten check-out job reuses AO-Q3's flag routine, `AttendanceService.flagForgottenCheckouts` ((a) under the AO questions). *Built:* it runs at 5 past every hour.
  - The nightly job runs the close-out and the walk, so Salary week-offs are paid and failed day credits are retried without an admin (the known limits above). *Built:* at 01:00 every night, after the silent leave approvals and the billing-day approvals.

**AQ, step 1h-4 (24 Dec).** The background jobs (V81). Step 1h-4 is built and tested (24 Dec), and the fixes from its code review (24 Dec) are in. Below: what runs when, then the choices made while building it and fixing what the review found (AQ-1 to AQ-12; AQ-10 to AQ-12 came with the review's fixes, and the other entries describe the code as it is after them), **for your review**, and its known limits. AQ-11's three Earned Leave rules wait for your confirmation. Times are India time, whatever the server's zone, and each job runs on one app copy at a time, however many copies Azure runs (AQ-9):

- **Hourly, at 5 past every hour: forgotten check-outs** (AJ-13; `AttendanceJobs#flagClosedCheckOuts`). Every assignment with an open day (checked in, never checked out) is checked in its own transaction by AO-Q3's routine, `AttendanceService#flagForgottenCheckouts`. A running assignment's open day whose check-out has closed (AO-Q1's closing time: the shift end + the cut-off, or the next date's check-in opening when that is sooner; never before the shift end) is flagged: its check-out is pre-filled at the shift end and a `FORGOTTEN_CHECKOUT` request waits for an approver. An ended assignment's open days are flagged at once, as since AO-Q3. *Example:* a 09:00–18:00 shift with the seeded 4-hour cut-off closes at 22:00, so the 22:05 run flags it. Before step 1h-4 such a day was flagged only at the worker's next check-in or check-out (which still do it, as a backstop, AO-8) or when the assignment ended. A check-out that comes after the job flagged the day still gets 422 `CHECK_OUT_CLOSED` while the flag waits for an approver (AQ-10).
- **Nightly, at 01:00** (`AttendanceJobs#runNightly`; the 02:00 to 06:00 timers run it again only after a night that failed or found no app copy running), in this order:
  1. **Silent leave approval** (AQ-3): every leave application still `PENDING` whose leave day is yesterday or earlier becomes `SILENTLY_APPROVED`.
  2. **Billing-day approvals** (AQ-1): once a month, on the first night on or after billing day, and again on the next nights while a request fails.
  3. **The payroll walk:** exactly what "retry now" does (AP-8): the close-out (absences up to yesterday, day-1 no-show, auto-exit), Salary week-offs, trial release and forfeit, crediting what the events left behind, settling.
  4. *(Since step 1i, §18 AR-8)* **The Salary release:** from billing day on, last month is released for every company that hasn't released it, and so is any older month that still holds Pending pay. Since step 1i each step runs even when an earlier one fails (AR-9).
- **Every 15 minutes: the outbox** (AQ-5; `shared/outbox/OutboxMaintenance`).

The choices:

- **AQ-1 (billing day):** Billing day is a Payroll Setting, `BILLING_DAY` (group Billing, "of the month", a whole number from 2 to 7, seeded 5 from 01-Jan-2026: AJ-20's default; the spec says the 3rd). *(2 to 28 until step 1i; your answer of 24 Dec capped it at the 7th until the lawyer answers, §18 AR-24.)* It is the 27th key, and an admin can change it from any future date (not only from a 1st). The billing-day approvals run once per month, on the first night on or after billing day; a missed night (no app copy running, a failure) is caught up the next night, because the month is the job's period (`attendance.billing-day-approvals`). They approve every attendance request still pending on a day before the 1st of the current month (AL-7), each in its own transaction and as recorded: overtime for the full requested minutes, Piece rate units as recorded, a forgotten check-out as pre-filled (the shift end, or the moment an ended assignment ended when that came earlier, AO-Q3), and late arrivals, normal days, week-off work and manual entries. Each is saved as `SYSTEM_APPROVED`, with the System actor as `decidedBy`: `{"name": "System", "userType": "SYSTEM"}`, with no `id` key (the API leaves out empty fields), so a screen recognises it by `decidedBy.userType === "SYSTEM"`; no admin and no maker-checker is involved. A request that can no longer be approved (decided meanwhile, or its day already credited, AP-6) is skipped and logged, and the others go on; a skipped request is not a failure. **If any request fails unexpectedly**, the month is not marked done: the next night approves the ones still pending (the approved ones no longer are), until none fails. If they keep failing until the month ends, they are approved on the next month's billing day: a month late, not lost. Each approval then offers the day to payroll, as an admin's approval does (the day-final event, AP-4). A request about an earlier month entered after that month's run waits for the next billing day. *Example:* Billing day 5 → at 01:00 on 5 Jan every request still pending from 31 Dec or earlier is approved; a request about 3 Jan waits for 5 Feb. *Why:* AJ-15, AJ-20 and AL-7; with the month as the period, a missed night costs nothing.
- **AQ-2 (no automatic full close):** The nightly job never fully closes a month; from step 1i it releases (closes the earnings of) a month nobody released by billing day (§18 AR-8). *Why:* a full close can't be undone. *(Reworded in step 1i, AR-23. Until step 1i the job closed nothing at all, because AJ-20's release on billing day came with step 1i.)*
- **AQ-3 (silent leave approval):** Every night, the leave applications still `PENDING` whose leave day is yesterday or earlier become `SILENTLY_APPROVED`, with the same Earned Leave draw-down an explicit approval makes (under AQ-11's rules). Each is locked and checked again in its own transaction, so an admin's decision made meanwhile wins. So a company can still answer during the leave day itself, until the nightly run at 01:00 after it; then silence means approved. *Why:* spec §7.6, "no response = approved leave". Nothing in pay waited for it: the close-out already treats a pending leave like an approved one.
- **AQ-4 (the sweep stays visible):** `POST /api/v1/admin/payroll/credits/sweep` (permission `payroll.run_sweep`) keeps its path, permission, request and response, and stays visible in Swagger as "retry now"; its button reads "Retry now". It is no longer a daily task, because the nightly job runs the same walk at 01:00; an admin presses it only to get the credits sooner, for example right after fixing a missing setting. *Why:* AJ-18 said "hidden"; this small deviation is kept because admins use it that way.
- **AQ-5 (the outbox job):** Every 15 minutes, one run does four things: (1) an event still unfinished 1 hour after it was sent or last retried is marked failed, so step 3 retries it (the app copy handling it stopped: a deploy or a crash). It may only be slow, so its listener can then get a second, overlapping delivery: accepted, because every listener is safe to run twice, also at the same time. The limit can't be set below 15 minutes (the app refuses to start); (2) a failed event that has had 8 tries moves to the new table `event_publication_dead_letter` and is logged as an ERROR, so it stops being retried. So does a failed event this version can no longer read (its class is gone, or its stored JSON no longer fits the class): it is never retried, and it is moved once a day has passed since its last try (the day's wait keeps an older app copy, still running during a deploy, from giving up a newer version's events); (3) the failed events that are due go to their listener again, 15 minutes after the first try, then 30 minutes, 1 hour, 2 hours and every 4 hours, so 8 tries span about 16 hours. A run looks for the due ones among the 1,000 oldest failed events (so events still waiting out their delay can't hide a newer one that is due) and sends at most 100, fewer while earlier retries are still running; (4) every finished event (its completion date is set) older than 7 days is deleted, whatever its status. A run whose retry step throws still does step 4, then records the run as `FAILED` on its `scheduled_job` row, with its summary line ("…, the retry failed, …") in the error. The restart resend (`republish-outstanding-events-on-restart`) is now off by default (`EVENTS_REPUBLISH_ON_RESTART`): turned on, every starting app copy would resend every unfinished event at once, including ones another copy is still handling. *Trade-off:* an event in flight during a deploy is retried up to about 75 minutes later (the 1-hour limit plus a 15-minute tick), not at the restart. Every listener is safe to run twice (AP-4, AO-Q3), so a retry never pays twice. The four numbers are settings with these defaults (`ATW_OUTBOX_STUCK_AFTER` PT1H, `ATW_OUTBOX_MAX_ATTEMPTS` 8, `ATW_OUTBOX_RETENTION` P7D, `ATW_OUTBOX_BATCH_SIZE` 100; HANDOVER.md, "Background jobs").
- **AQ-6 (emails):** An email whose send failed is now retried by the outbox job (15 minutes, 30 minutes, …), at most 8 tries. Before, it was retried only when the app restarted, and again at every restart, with no limit. An OTP email retried late carries an expired code (accepted: OTPs are short-lived anyway).
- **AQ-7 (config):** Spring Modulith's "moments" (hour-passed and day-passed events, in UTC) are unused, so they are off and the timers run only our jobs. The timers get 2 threads (`spring.task.scheduling.pool.size=2`; Spring Boot's default is 1), so the nightly job never holds back the others. Every timer names the India zone, because a timer otherwise follows the server's zone and the container sets none. `JOBS_ENABLED=false` stops all three timers on an app copy; the test and seed profiles turn them off, and the tests call the jobs directly.
- **AQ-8 (the settings warning):** Lowering the forgotten check-out cut-off, or raising the earliest check-in (more hours before the shift start, so the next shift's check-in opens sooner), so that published vacancies that allow overtime and still run then could no longer record it (their locked "starts after" no longer fits in the check-out window), gives a warning and never blocks (AO-Q2's reverse case, your answer). Only vacancies whose overtime was reachable before the change and isn't after it are named: up to 10 codes, then "and K more". The warning is in the preview's new `warnings` list (`POST /api/v1/admin/payroll/settings/preview`) and in the saved change's `warnings` (`POST /api/v1/admin/payroll/settings`). *Example* (one vacancy): "From the 10-Jan-2027 shift, no overtime could be recorded on 1 published vacancy that allows it: a check-out would be taken only until before the overtime starts. VAC0000001 (starts after 1 h; check-out taken until 1 h after the shift end). This vacancy is already published, so its “starts after” hours are locked. Publishing checks overtime against the settings in force on the day of publishing, so a vacancy published before this change takes effect isn't checked against it." With two or more it reads "on 2 published vacancies that allow it" and "These vacancies are already published, so their “starts after” hours are locked.", with the same last sentence. That last sentence is new with the review's fixes: publish checks only the settings in force on its own day (see the known limits).
- **AQ-9 (the lease runner):** Our own `scheduled_job` table (V81), the method ShedLock uses, with no new library (AL-5). A run first claims its job's row in one statement, committed at once: it takes the lease when the last lease has run out and this period isn't done yet, and otherwise skips. It then does the work outside any transaction and gives the lease back with its outcome (`SUCCEEDED` or `FAILED`; `RUNNING` while it works), its summary or its error, and, on success, the period as done. A failed run leaves the period open, so the next timer tries it again. Times come from the database clock, so copies whose clocks differ still agree. A copy killed mid-run holds the lease until it runs out: hourly job 50 minutes, nightly 2 hours, billing-day approvals 2 hours, outbox 10 minutes. Each job is done once per period: the outbox job once per minute, the forgotten check-outs once per hour, the nightly job once per date and the billing-day approvals once per month. **When the database can't be reached** (stopped, say), a timer tick logs one WARN ("Job <name> not started for <period>: its row can't be claimed (…)") and does nothing; the next tick tries again. If the database fails only when a run's result is saved, a WARN says so: the lease then runs out by itself and the period isn't marked done, so a later tick runs it again (all the work is safe to repeat).
- **AQ-10 (from the review: a late check-out after the hourly flag):** Once the hourly job has flagged a day, the day is no longer open, but a check-out for it still gets 422 `CHECK_OUT_CLOSED`, the same answer it got before the flag. This holds when nothing is open on a running assignment, its latest day is a flagged forgotten check-out whose `FORGOTTEN_CHECKOUT` request is still `PENDING`, and that day's closing time has passed (an admin may flag a day early, after its shift end: until its closing time a check-out is told nothing is open, since nothing closed yet). *Example:* "Check-out for the shift of 1 Dec 2026 closed at 22:00 on 1 Dec 2026. The day is flagged as a forgotten check-out with the check-out at the shift end (18:00 on 1 Dec 2026); an approver may move it earlier." Otherwise (the flag was decided, the latest day isn't such a flag, or its closing time hasn't come yet) a check-out with nothing open gets 422 `BUSINESS_RULE_VIOLATION` "No open check-in to check out of on this assignment."; on an ended assignment always that refusal, naming when it ended. *Why:* the worker gets the same answer whether the job ran first or not.
- **AQ-11 (from the review: Earned Leave on an approved leave; awaiting your confirmation):** A Salary assignment's approved leave (an explicit approval, or the nightly silent approval, AQ-3) draws 1 Earned Leave (EL) day only when all three hold: (1) the leave date is one of the days the assignment employs the worker on (the days payroll walks, AO-18), so not for an application never accepted or a day-1 no-show, nor for a date before day 1, after the vacancy's end date or after the assignment ended, nor for a week-off (Salary already pays a week-off as a day off, so EL would be spent on a paid day, and paid twice once Phase 2 pays EL days); (2) the worker didn't come to work that day (the day's attendance isn't `PRESENT`); (3) at least one whole EL day remains at that company: a part-day balance such as 0.5 draws nothing (before the fix, it threw and the approval failed). Otherwise the application is still approved or silently approved, but `elApplied` stays false and the leave pays nothing (a day the worker did work is paid as worked); a day not worked is still excused, never an unannounced absence. *Why:* there is no absent working day to fill, and a part-day balance can't fill a whole day; the nightly job now approves applications after their date, when these cases come up. **These three rules are not in the spec** (§7.6 only says that an applied leave with an EL balance is filled from EL and paid) **and wait for your confirmation.** **Open question:** an EL day drawn by an approval made in advance is kept even if the worker then works that day (a known limit below). Should working that day give the EL day back? **Answered 24 Dec (you):** no. An EL day drawn by a leave approved in advance stays taken unless the leave is cancelled. No leave cancellation exists yet, so for now it always stays; a future cancel action should give the EL day back (§18 AR-27). *(The three rules above still wait for your confirmation.)*
- **AQ-12 (from the review: rollback, and setting keys added later):** The V80 app version maps every live Payroll Settings row onto its own key list, which has no `BILLING_DAY`. So during the deploy window, or after rolling the app back to a pre-V81 image, its Payroll Settings screens (list, preview, schedule, cancel) answer 500; credits, attendance and every other screen keep working. Before rolling the app back to a pre-V81 image, run `UPDATE payroll_setting SET status = 'CANCELLED' WHERE setting_key = 'BILLING_DAY';` and after rolling forward again, `UPDATE payroll_setting SET status = 'ACTIVE' WHERE setting_key = 'BILLING_DAY';` (V81's header; HANDOVER.md, "Background jobs"). From V81's app version on, the settings screens load only the keys the code knows. **Rule for later keys (expand first, use later):** a migration may add a new key's rows while an older version (V81's or later) still runs, because that version ignores keys it doesn't know; only the code of the new version reads them.
- **Known limits** (accepted for now):
  - Piece rate days whose units were never recorded stay waiting: the billing-day approvals have nothing to approve.
  - A request about an earlier month created after that month's billing-day run waits for the next billing day.
  - Billing-day approvals that keep failing (an unexpected error; a skipped request isn't one) are tried again every night until the month ends; after that they wait for the next month's billing day: a month late, not lost (AQ-1).
  - An EL day drawn by a leave approved in advance stays drawn if the worker then works that day. *Your answer, 24 Dec (AQ-11):* that is right: it stays taken unless the leave is cancelled. No leave cancellation exists yet, so it always stays for now; when a cancel action is built, it should give the EL day back.
  - The settings warning doesn't count the company's grace, or later scheduled changes of either setting.
  - Publishing checks overtime only against the settings in force on the day of publishing. So a vacancy published after a cut-off or earliest check-in change is scheduled, but before its date, isn't checked against it, and that change's warning (worked out when it was previewed or saved) doesn't name it. Publish looking ahead at scheduled changes was deferred (AO-Q2 OQ2). *You confirmed on 24 Dec that this stays a known limit (open) for now (§18 AR-27).*
  - A copy killed during the nightly run holds its lease up to 2 hours; the 02:00 to 06:00 timers then catch up.
  - A due failed event waits behind others only when more than 1,000 failed events are waiting at once: each run looks for the due ones among the 1,000 oldest (and sends at most 100).
  - An event still unfinished an hour after it was sent may only be slow: it is then sent again, so its listener can get a second, overlapping delivery. Accepted, because every listener is safe to run twice, also at the same time (AQ-5).
  - `event_publication_dead_letter` has no automatic clean-up, and each row keeps the event's raw JSON, which can hold personal data, e-mail content or one-time codes. After fixing the cause (and moving the rows back) or giving up, a person should delete the handled rows (HANDOVER.md, "Background jobs").
  - Changing a cron (`JOB_FORGOTTEN_CHECKOUTS_CRON`, `JOB_NIGHTLY_CRON`, `JOB_OUTBOX_CRON`) can only make a job run less often than its period, never more often: each job is done once per period (outbox: minute; forgotten check-outs: hour; nightly: date; billing-day approvals: month), and once a period is done, later ticks in it skip (AQ-9).
  - Azure dev's Postgres stop/start schedule (`.github/workflows/postgres-stop.yml` stops it at 03:00 India time, `postgres-start.yml` starts it at 09:00) isn't active today, because GitHub runs scheduled workflows only from the default branch, `main`. If it is ever turned on, the nightly catch-up ticks after 03:00 find no database, and a nightly run still going at 03:00 is cut off. Then move the stop to after 07:00 India time, or set `JOB_NIGHTLY_CRON=0 0 1-2 * * *` on dev. While the database is stopped, AQ-9's WARN lines are expected.
  - Hikari pool sizing, and extra `event_publication` indexes for very large volumes, are deferred (§8.3).
  - A future worker "reliability score" must not count the forgotten check-outs the system flags at an assignment's ending: they are the system's, not the worker's (note (c) under the AO questions).
  - Each run puts its token in the logging context as `traceId`, but the current log format (Spring Boot's default; no pattern is set) doesn't print it, so a run's lines are found by the job's name and the time (HANDOVER.md, "Background jobs").

**AR, step 1i (24 Dec).** Salary money (V82). You approved the design on 24 Dec with the recommended answers to its six questions: AR-20 to AR-22 and AR-24 to AR-26 record them, and AR-27 records your earlier answers of the same day. Step 1i is built (24 Dec) and tested (25 Dec: the full suite of 3,157 tests passes; a five-part code review, each part checked again by a second reviewer, found no code problem, and its doc fixes and one fragile test are fixed). Examples use billing day 5 and December 2026. Money states are written as the API returns them (`HELD`, `PENDING`, `RELEASED`, `FORFEITED`); the screens say Held, Pending, Released and Forfeited, and show the month state `EARNINGS_CLOSED` as "Released".

- **AR-1 (the credit's status is its money state):** `payroll_credit.status` is now `HELD` (an unpaid trial's pay, not payable yet), `PENDING` (Salary pay waiting for its release), `RELEASED` (officially credited; the future wallet reads these) or `FORFEITED` (the unpaid trial failed). `OPEN`, `EARNINGS_CLOSED` and `PENDING_WALLET_CREDIT` are gone. New `released_at` and `release_kind` (`AT_ONCE`, `MONTH_RELEASE`, `EXIT`) are filled exactly when the credit is `RELEASED` (a CHECK). `payroll_month_close_id` is dropped: the company and the payroll month already name the month's close row (one per company and month), and the month's stage lives only there. *Why:* AJ-19 gives every credit a money state. The old statuses mixed the credit's state with the month's stage, and `PENDING_WALLET_CREDIT` waited for a wallet that doesn't exist. One state per row is simpler, and CHECKs can guard it.
- **AR-2 (keyed on the vacancy type stored on each credit):** new column `vacancy_type` (`SALARY`, `DAILY`, `HOURLY`, `PIECE_RATE`), written once with the credit and never changed. Every credit of a Salary assignment waits for its release, its `OVERTIME` and `WEEK_OFF_WORK` credits too; Daily, Hourly and Piece rate credits are released at once. CHECKs: `SALARY_DAY` only on Salary and `DAY` only on the other types; `PENDING` only on Salary; `AT_ONCE` only on the other types. *Why:* AJ-19 speaks of vacancy types, and the spec (§9.1 step 5) sends a Salary worker's net to Pending. The trial release has no request to read the type from, and an `OVERTIME` credit doesn't say which type it belongs to, so the type is stored on the row.
- **AR-3 (one start rule, one invariant):** a credit's state is decided when it is written, under the locks the writer already takes: an unpaid trial's day is `HELD`; Daily, Hourly or Piece rate pay is `RELEASED` (`AT_ONCE`); Salary pay whose payroll month is already released is `RELEASED` (`MONTH_RELEASE`; this wins when both apply); Salary pay of a day the worker's exit marker covers is `RELEASED` (`EXIT`); any other Salary pay is `PENDING`. A trial's release applies the same rule in its target month. The invariant: a `PENDING` credit only sits in a payroll month that is open or has no close row yet. *Why:* no new lock is needed. A release takes the month's exclusive lock, so a writer either commits `PENDING` before the release (which then releases it) or sees the released month and starts `RELEASED`. This matches the spec (§9.2: from the 1st to billing day each approval is credited at once) and AP-6's lock order.
- **AR-4 ("Release last month" is the earnings close, safe to repeat):** `POST /api/v1/admin/payroll/month-close/{companyId}/{yearMonth}/close-earnings` keeps its path; the screens call it "Release last month" (or "Release"). It closes the month's earnings and turns the company-month's `PENDING` credits into `RELEASED` (`MONTH_RELEASE`) in one bulk update under the exclusive month lock. A repeat answers 200 with `changed: false` and `creditsReleased: 0`. It works for any month that has ended, not only last month. It refuses to run inside a transaction stricter than READ COMMITTED (a programming error, 500). *Why:* AJ-20 calls the release the month close's first step. A safe repeat lets admins, the all-companies release and the nightly job meet without errors. Under REPEATABLE READ the update could miss credits committed while it waited for the lock.
- **AR-5 (release one month for all companies):** new `POST /api/v1/admin/payroll/month-close/all-companies/{yearMonth}/close-earnings`. It releases, each in its own transaction, every company with credits paid in that month whose month isn't released yet; soft-deleted companies are included, because the work starts from the credits. The answer: `yearMonth`, `companiesReleased`, `companiesAlreadyReleased` (counted before the loop), `creditsReleased` and `failures` (`id` is the company; `reason` is the server's text, or "Unexpected error; see the server log." for an unexpected error). *Why:* AJ-20 says "one company or all". One transaction per company keeps each lock short and stops one failure undoing the others.
- **AR-6 (close fully needs a released month and moves no credit):** close fully is refused (422) while the month has no close row or is `OPEN`: "December 2026 can't be fully closed yet: it hasn't been released. Release it first ("Release last month"): that closes its earnings and releases its Salary pay." A month already `FULLY_CLOSED` answers 200 with `changed: false`. A released month becomes `FULLY_CLOSED`, and no credit is touched. It stays an admin action: the nightly job never does it. *Why:* after the release no Pending credit is left, and later Salary credits of that month start Released, so there is nothing to move. It also fixes the handover follow-up where a close in the wrong state answered 500.
- **AR-7 (who released, who fully closed):** `payroll_month_close` gets `earnings_closed_by_admin_id` and `fully_closed_by_admin_id`: an admin, or empty for the System (the nightly job). The month view and the overview show them as `earningsClosedBy` / `fullyClosedBy` (`{id, name, userType}`; the System has no id). Months closed before V82 show System. *Why:* releasing money is a financial action, so the trail must tell a manual release from an automatic one. The same convention as the attendance decisions (`decided_by_admin_id`).
- **AR-8 (the automatic release on billing day: the nightly job's fourth step):** after the walk, the nightly job runs "Salary release". Billing day is the value in force today; if none is in force, the step logs a warning and is skipped. The month released through is last month once today is billing day or later, else the month before. Every company-month up to that month still holding a `PENDING` credit, and every company with credits in that month whose month isn't released yet, is released, each in its own transaction, with the System as the actor. A failure is logged and counted, doesn't stop the others, and is tried again the next night. The step has no `scheduled_job` row of its own: the work is worked out again from the data each night and is safe to repeat. It never fully closes a month. *Example:* with billing day 5, on 4 Jan at 01:00 nothing is due for December; on 5 Jan at 01:00 December is released for every company nobody released. *Why:* AJ-20: if nobody presses Release by billing day, the system does it. Releasing the due month for every company, not only those with Pending pay, gives Daily-only companies their earnings close too; picking up older Pending months catches late or failed ones.
- **AR-9 (the nightly steps no longer block each other):** each of the four nightly steps (silent leave approval, billing-day approvals, the walk, the Salary release) runs in its own try/catch. A failed step is logged at ERROR and summarised as "<step>: failed (<message>)". After all four, the night fails if any step failed, so the 02:00 to 06:00 timers run it again (every step is safe to repeat). *Why:* a walk that fails must not hold back the billing-day release. Before step 1i the first failure stopped the steps after it.
- **AR-10 (release at exit: a marker per Salary assignment):** new table `payroll_exit_release`, one row per assignment: `exit_kind` (`ENDED` or `VACANCY_END_DATE`) and `released_through` (empty when `ENDED`). Under payroll's assignment lock, the exit release writes or widens the marker (never narrows it) and turns the assignment's covered `PENDING` credits into `RELEASED` (`EXIT`), taking those months' locks in shared mode, oldest first. Two triggers: a new listener, `attendance.release-pay-at-exit`, on the assignment-ended event (Salary assignments only), and the nightly walk, which calls it before releasing held trial pay and before settling, so a settled Salary assignment always has its marker. Credits written later for covered days start `RELEASED` (`EXIT`). *Why:* AJ-21 and the spec (§9.3, "released at once"). A marker read under the assignment lock is free of races; a flag worked out outside the locks isn't. Payroll can't listen to vacancy events (a module cycle), so the listener lives in attendance; every way an assignment ends publishes the event.
- **AR-11 (a vacancy's end date passing is an exit; an extension makes later days Pending again):** for a Salary assignment that hasn't ended but whose vacancy end date is before today, the walk releases through that end date (a `VACANCY_END_DATE` marker). An extension moves the end date later, so the days after the marker's date follow the month rule again (`PENDING`). When the new end date passes, the walk widens the marker; if the assignment then ends, the marker becomes `ENDED`. *Why:* the App Flow (§13.3) lists "vacancy end" as an exit, followed by "Salary pending released immediately", and "finished" already means ended or past the vacancy end date.
- **AR-12 (Pending and Released are net amounts):** every Pending and Released figure adds up `net_amount` (gross − worker statutory − funds − deductions). Month totals add each worker's month total rounded up to the paisa (CEILING), as the salary sheet does; single credits keep 6 decimals. AJ-20's example now says net; the rule doesn't change. *Why:* the spec (§9.1 step 5) and the TRD (TR-PAY-20) send the net to Pending. The same rounding as the payslip and the salary sheet.
- **AR-13 (what the screens read):** the month view (`GET .../month-close/{companyId}/{yearMonth}`) always answers 200; an unknown or deleted company is 404 "Company not found". With no close row it is an `OPEN` view without an `id`. It shows `pendingNet`, `releasedNet`, `pendingCredits` and who released and fully closed, and, after an action, `changed` and `creditsReleased` (formerly `creditsAdvanced`). A new overview, `GET .../month-close?yearMonth=&state=`, lists one month's companies, paged, in a fixed order (most Pending first); a `sort` is refused with 400 "The month overview has a fixed order (most Pending first) and can't be sorted." The payslip gains `totalPendingNet` and `totalReleasedNet`; each salary-sheet row gains `pendingNet` and `releasedNet`. The credit list, the credit detail and the payslip lines gain `vacancyType`, `releaseKind` and `releasedAt` and lose `payrollMonthCloseId`; the `statuses` filter takes the new values. *Why:* admins must see what Release will move, for one company or many. Before step 1i there was no list, and the screens showed a 404 as "nothing closed yet".
- **AR-14 (no new permission):** every month-close endpoint, the overview and the all-companies release included, needs `payroll.close_month`. V82 only rewords its label: "Release a company's month (close its earnings) and fully close it; record challan details". *Why:* the release is the earnings close the permission already covers, and a new permission would start out granted to no role.
- **AR-15 (the release window opens at 00:00 India time on the 1st):** AP-7's month-ended check stays, with a new text: "December 2026 hasn't ended yet, so it can't be released or closed. It can be released from 1 Jan 2027." The release (one company and all) and close fully use it. *Why:* AJ-20 says "from the 1st", and AP-7 already uses the end of the month by the India clock, not the spec's 10:00.
- **AR-16 (indexes for releases by month):** the (company, payroll month) index is replaced by (payroll month, company), which serves every company-and-month lookup and one month's companies; a small partial index (payroll month, company) holds only the `PENDING` credits. The exit release uses the existing unique (assignment, date, type) index. *Why:* the nightly and all-companies releases scan one month's companies, which a company-first index serves badly. The Pending index stays small, so the nightly "older months still holding Pending" lookup doesn't read all history.
- **AR-17 (no wallet entry, event or notification yet):** a release only changes the credits' and the month's state: no wallet entry, no outbox event, no notification (the PRD's "Salary pending released" notification waits for the notifications work). *Why:* AJ-19: the future wallet reads Released credits, and no wallet module exists yet.
- **AR-18 (V82 maps the existing data, no clean start):** `vacancy_type` is filled from each credit's vacancy. The old statuses are mapped by the start rule (AR-3); `released_at` is approximate for this test data. Salary assignments whose worker has already left get their exit marker, and their covered `PENDING` credits are released (`EXIT`). The CHECKs are added after the mapping, so a row that breaks one fails the whole migration (all pending migrations run in one transaction). *Why:* a clean start would also mean resetting the settled marks, running totals and applied deductions. Mapping is short and keeps the test data.
- **AR-19 (a release also clears stragglers):** a release always runs the month's bulk update, even on a month already released or fully closed. If it finds Pending credits there, it releases them and logs a WARN: "Month {month} of company {id} was already {state} but still had {n} Pending credit(s); released them now (they should have started Released)." *Why:* the invariant (AR-3) makes this impossible by design, but if it ever broke, the nightly job would pick the same month every night and never release it. It costs one indexed update that normally matches nothing.
- **AR-20 (a Salary day credited after its month was fully closed; your answer to question 1):** it goes into the next month that isn't fully closed (AJ-17) and is `PENDING` there until that month's release. *Why:* it follows AJ-17 and, by analogy, AJ-22 ("after release it goes into the next month"), with no new rule. Releasing it at once would be a one-line change.
- **AR-21 (close fully only from billing day; your answer to question 2):** close fully is refused (422) before the month's billing day: "December 2026 can't be fully closed before its billing day, 5 Jan 2027: until then companies can still approve its attendance, and on billing day the system approves what is left." The billing date of month M is billing day (the value in force today) in the month after M. The checks run in this order: the company exists (404), the month has ended (AR-15), a month already fully closed answers 200 with `changed: false` (before the billing-day check), the billing day, then the release (AR-6). The screen enables "Close fully" once the month is released and shows the server's text before billing day. *Why:* the spec (§9.2) puts the full close on billing day, after the system approvals. Closing earlier would push the approvals made from the 1st to billing day into the next month (Pending there) instead of their own, released month. *(The design kept the old rule; you chose to refuse.)*
- **AR-22 (an exit releases only that assignment's Pending; your answer to question 5):** a worker may hold two assignments at once, because overlapping bookings aren't refused when a worker is assigned. Leaving one Salary assignment releases only that assignment's Pending; the other's waits for its month's release or its own exit. *Why:* the other job's month is still running, and the TRD (TR-PAY-21) says "all pending for that vacancy".
- **AR-23 (wording that changes with step 1i):** AQ-2 is reworded (the nightly job never fully closes a month; it now releases a month nobody released by billing day); AJ-19 to AJ-22 carry "built in step 1i" notes, and AJ-20's example says net; Billing day's "used for" text on the settings screen is "On this day of each month (at 01:00) the system approves the attendance requests still pending from earlier months and releases last month's Salary pay if nobody did. A month can be fully closed from its billing day." *Why:* keeps the plan and the settings screen right.
- **AR-24 (Billing day 2 to 7; your answer to question 4):** Billing day is limited to 2 to 7 (it was 2 to 28) until the lawyer answers §17 item 32. The seeded 5 stays valid; V82 changes no settings data. *Why:* billing day ends the Salary release window, and the Code on Wages wants monthly wages paid by the 7th. Narrowing was safe because the only value is the seeded 5, and widening later is a one-line change.
- **AR-25 (company suspended: no exit release yet; your answer to question 6):** the App Flow (§13.3) lists "company suspended" as an exit trigger, but suspending a company ends no assignment today. So nothing is released at exit, and its workers' Pending waits for the monthly release (billing day at the latest). Accepted until Phase 2's orderly worker release (TRD TR-FIN-42), which will end the assignments and so release their pay through the exit marker, with no further change. *Why:* the monthly release still pays them.
- **AR-26 (a leaver's days still waiting for approval; your answer to question 3):** a leaver's last days still waiting for approval (for example a forgotten check-out flagged at the ending) are released the moment they are approved, as built. That can be later than the Code's "dues within two working days", and the only backstop is the billing-day system approval. It is on the lawyer's list (§17 item 32), to revisit with the deadline answers. *Why:* approving for the company, or reminding it, needs the legal answer first.
- **AR-27 (your earlier answers of 24 Dec):** (a) AQ-11's open question: an EL day drawn by a leave approved in advance stays taken unless the leave is cancelled. No leave cancellation exists yet, so for now it always stays; a future cancel action should give the EL day back. (b) Publishing checks overtime only against the settings in force on the day of publishing, so a vacancy published after a cut-off or earliest check-in change is scheduled, but before that change applies, isn't checked against it: you confirmed this stays a known limit (open). Both are noted where they arise (AQ-11 and the AQ known limits).
- **Known limits** (accepted for now):
  - Deploying V82: the V81 app version still serving during the switch can't read the new statuses and still writes the dropped column, so its credit reads, credit writes and month-close calls fail until the new version takes the traffic. Day credits that fail meanwhile are retried by the new version's outbox job and nightly walk, so no money is lost, but the logs show errors. Deploy outside working hours, together with the atw-admin frontend, because the responses change (HANDOVER.md, "Background jobs"; docs/payroll-api.md).
  - No rollback to a pre-V82 image without a database restore or a re-seed (the new status values and the dropped column). Acceptable while all Azure dev data is test data; revisit before production.
  - On Azure dev the first nightly run after the deploy releases November 2026 and any older month still holding Pending pay. Testers should expect it.
  - An admin who fully closes a month on billing day before that night's 01:00 run makes the requests the night approves count in the next month (Pending there).
  - Suspending a company ends no assignment, so its workers get no exit release until Phase 2 (AR-25).
  - A leaver's days still waiting for approval can be released later than two working days after the exit (AR-26; §17 item 32).
  - The nightly release covers every company only for the month that is due. After an outage of more than a month, a company-month with only Daily, Hourly or Piece rate credits can stay `OPEN` (its money is already released); close fully then needs a manual Release first.
  - For credits released from Held before V82, the backfilled `released_at` is approximate (the credit's creation time). Months closed before V82 show System as the actor.
  - Phase 2's correction credits must apply the same start rule (AJ-22: before the release a correction changes the Pending; after it, the correction goes into the next month). The future wallet must post each `RELEASED` credit exactly once, keyed by the credit's id, and must not use `released_at` alone as its cursor.
  - The overview, payslip and salary-sheet totals add per-worker amounts rounded up to the paisa, so they can differ by paise from the unrounded sum of the credits (as the reports already do).
  - A release holds the month's exclusive lock during one bulk update. For a very large company-month (tens of thousands of Pending credits), that company's credit writers wait for seconds. Fine at today's scale (§18 AA); watch the release times in the logs.
  - The straggler release (AR-19) would hide a broken invariant unless its WARN lines are watched; HANDOVER.md ("Background jobs") has the Log Analytics check.
  - "Released" moves no money until the wallet exists: the screens must not show it as paid out.
  - The listener id `attendance.release-pay-at-exit` is stored in `event_publication`, so renaming it later needs a migration of the stored rows.

**AS, step 2a (25 Dec).** Correction and arrears credits. You approved the design on 25 Dec, with the recommended answers to its 16 questions (Q1 to Q16) and the minimum-wage back-dating fix before step 2d. AS-1 to AS-8 are the core rules; AS-9 to AS-24 record your 16 answers, one item per question; AS-25 to AS-33 are the build choices of step 2a-1 (the design review found 22 problems, P1 to P22; their fixes are cited where they apply); AS-34 is the minimum-wage fix; AS-35 to AS-42 are the choices made while building step 2a-1 (25 Dec), which wait for your review. Each answer says which sub-step builds it (AS-1); the core rules and the build choices are step 2a-1's. The answers for the CA and the lawyer are interim: they can change later, and each is kept in one place in the code. Step 2a-1 is built and tested (25 Dec, V83): the full suite of 3,330 tests passes, after a code review whose fixes are AS-36 and AS-42. Examples use a Daily worker on ₹800/day with a 9:00–18:00 shift (as in AJ), December 2026, billing day 5 and the Employee PF ceiling of ₹1,800 a month. Money states are written as the API returns them (`HELD`, `PENDING`, `RELEASED`, `FORFEITED`), as in AR.

*The core rules*

- **AS-1 (three sub-steps):** step 2a is built in three sub-steps, each tested, reviewed and committed on its own with your OK. **2a-1** is the correction engine (V83): payroll only, nothing visible, and only tests call it. **2a-2** brings the attendance correction requests (preview, submit, approve, reject), the reports (the credit chain and a corrections list, the pay slip, the salary sheet, ECR/ESIC), the worker-month anomaly, the docs and Postman (V84). **2a-3** brings the late-notice arrears (V85), last (AS-22). *Why:* the design's five sub-steps were merged into three for speed. The engine is tested on its own before anything is visible.
- **AS-2 (a correction is a new credit; nothing saved changes):** a saved credit and its lines are never updated or worked out again. A fix is a new credit of type `CORRECTION`, positive or negative, that names the credit it corrects (`corrects_credit_id`) and its approval record (`payroll_correction_id`, AS-8). It keeps the original's work date (`credit_date`), vacancy type, trial flag and saved version ids, and gets its own payroll month (AS-6). Its earning lines are `ARREARS` lines: the difference on one component, which may be negative and always names the component. Its statutory lines are `CORRECTION` lines (a normal credit's lines are `CALCULATED`). It takes no deductions (AS-21) and has no overtime minutes of its own. *Why:* the TRD (TR-PAY-01): "rows are never updated. Corrections insert a CORRECTION credit (positive or negative) … referencing the original"; the spec (§0.4): "ledgers are append-only; corrections are new rows". A day's history stays readable: the original first, then each fix.
- **AS-3 (the amount: what the day should be, minus what is already posted):** for each original credit of the day, payroll works out what it should be with the corrected facts (the target). It posts the difference from what is already posted for that credit (the original plus its earlier corrections), line by line: each earning component, each statutory row, the minimum-wage top-up. When every difference is zero, nothing is posted for that credit. A type the corrected facts no longer plan (the day corrected to Absent, or overtime cut to 0) has a target of zero, so its correction reverses it in full. A day with no credit at all has nothing to correct (422): "{date} has no credit for this assignment, so there is nothing to correct: enter the day normally." *Example:* a Daily day credited for 9:00–17:00 (₹711.11 gross) is corrected to 9:00–18:00: the target is ₹800.00, so the correction is +₹88.89. Corrected again to 13:00–18:00: the target is ₹444.44 and ₹800.00 is posted, so the correction is −₹355.56. Corrected to Absent: −₹444.44, and the day's credits add up to ₹0. *Why:* a new rule, approved with the design (the plan had none). However many corrections a day gets, it always ends at exactly what its latest facts pay, and correcting back to the old facts posts the exact opposite of the earlier fixes.
- **AS-4 (pinned inputs: only the corrected facts differ):** the target is worked out with exactly the inputs the original saved: its settings, month days, pay rate (AS-12), age, minimum daily wage, statutory eligibility, the month totals already used at that moment, the statutory rules (the same category versions and rate rows) and the vacancy's locked terms (the same lock period and Pay Structure version). Only the corrected facts differ: the times (and so the share of the shift), the Piece Rate units, the overtime minutes, or Absent. Eligibility comes from the snapshot, so a correction never decides eligibility again. *Why:* the TRD (TR-CC-03) has every calculation store the versions it used, and TR-CALC-14 takes rates from the settings as of the work date (AI-20). A fact correction must never bring in a law change: D12 and M send late notices to arrears (AS-22, AS-29).
- **AS-5 (the reproduce guard):** before it works out a target, payroll re-runs the original's own facts from those saved inputs. The result must equal the saved credit exactly, to 6 decimals: every earning line (component, amount, where it goes), every statutory line (component, rate row, paid by, base, amount), the gross, the funds, the statutory totals, the top-up and the below-minimum-wage flag. If anything differs, the correction is refused (422) and nothing is written: "The {type} credit of {date} can't be worked out again exactly from what it saved, so it can't be corrected safely. Nothing was changed." The differences are logged at ERROR. *Why:* the TRD (TR-CC-03): "Re-running a calculation with the same inputs and versions MUST produce identical output." Without the guard, an engine change made after the day was paid (step 2b's rounding, say) would slip into the correction as if it were part of the fix. A test replays a saved credit of every type (`CreditReplayIntegrationTest`), so an engine change that breaks the replay fails the test suite.
- **AS-6 (the month a correction is paid in):** if the original's payroll month isn't released yet (`OPEN`, or no close row), the correction goes into that month; a Salary correction then changes the month's Pending amount. Otherwise it goes into the first later month that isn't released. The month is picked once, when the correction is written (a `HELD` correction moves at its trial's release, like a held original, AS-27). The current month is always open, because only a month that has ended can be released (AP-7, AR-15), so the walk always stops. Each month looked at is locked in shared mode before its state is read, oldest first. A month's release takes the same lock exclusively, so when a release commits first, the correction moves on to the next month. *Example:* a December day corrected before December is released goes into December; corrected after December's release (on 5 Jan at the latest), it goes into January. *Why:* AJ-22: "A correction before release changes the Pending amount; after release it goes into the next month"; the TRD (TR-PAY-01: "in the current open month"; §5.2) and the spec (§9.5: "After full close, corrections are new rows in the next month"). Step 1h-3's month pick skips only fully closed months (AP-2), so a correction gets its own walk that also skips released ones. Otherwise a `PENDING` correction could sit in a released month and break AR-3's invariant.
- **AS-7 (its money state: the start rule):** a correction's state is decided when it is written, by step 1i's start rule (AR-3). The correction of a `HELD` original (an unpaid trial not decided yet) is `HELD`. A Daily, Hourly or Piece Rate correction is `RELEASED` (`AT_ONCE`), a negative one too (AS-10). A Salary correction is `RELEASED` (`EXIT`) when the assignment's exit marker covers the day, else `PENDING`. `MONTH_RELEASE` never happens when a correction is written, because its month is never a released one (AS-6). A `FORFEITED` original is never corrected and never counts as posted (AS-15). *Why:* AR's known limits: "Phase 2's correction credits must apply the same start rule". One rule for every credit keeps AR-3's invariant: a `PENDING` credit only sits in a month that isn't released.
- **AS-8 (one approval posts once; the fingerprint):** every approved correction writes one approval record, a `payroll_correction` row (V83): the attendance approval it came from, the assignment and date, the reason, the maker and the checker, whether it was self-approved, and the fingerprint. The approval id is unique, so posting the same approval again writes nothing and answers with what was posted the first time (`alreadyPosted`). The record is written even when no credit changes: it is the audit of the approved request. The fingerprint is a SHA-256 of exactly what would be posted: each change's original, month, state, amounts and lines. The preview returns it; posting works it out again under its locks and refuses with 409 when it differs from the one reviewed: "The amounts changed since they were reviewed (the month was released, or another change reached this day). Review the correction again." Then nothing is written. *Why:* the spec (p.3): "Idempotency keys on every money or state-changing request"; the TRD (TR-CC-21, TR-CC-32) wants the audit record written in the same transaction as the money. The fingerprint makes the checker approve exactly the amounts they saw: a month released between the preview and the approval moves the correction into the next month, which changes it.

*Your 16 answers (Q1 to Q16, 25 Dec)*

- **AS-9 (one month rule for every vacancy type; your answer to Q1; built in 2a-1):** Daily, Hourly, Piece Rate and Salary corrections all follow AS-6. *Why:* AJ-22 names no vacancy type, and one rule is simpler to explain and to test. For Daily, Hourly and Piece Rate the release moves no money (their pay is released at once), but it closes the month's earnings, so a later correction belongs in the next month's figures, as in the TRD (§5.2: "corrections go to the next open month").
- **AS-10 (a correction that lowers released pay is recorded "to recover"; your answer to Q2; built in 2a-1, shown in 2a-2):** a negative correction of pay that is already released (Daily, Hourly and Piece Rate pay at once; Salary pay after its month's release or the worker's exit) is saved `RELEASED`, like any other correction. No money moves, because there is no wallet yet (AR-17). The screens (2a-2) show it as "to recover", never as paid. **A hard requirement for the wallet step:** it must handle negative `RELEASED` credits, recovering the money from later pay only within the legal limits (a question for the lawyer then), and it must post each `RELEASED` credit exactly once, keyed by the credit's id (AR's known limits). *Why:* refusing a downward correction would leave pay on the record that the worker didn't earn. "Released" moves no money until the wallet exists, so recording the negative credit now loses nothing. The spec allows a negative balance, recovered from later credits, only for the agent wallet (§12.5); for workers the limits are a legal matter.
- **AS-11 (who may correct; your answer to Q3; built in 2a-2):** the maker needs `attendance.manual_entry`, the checker `attendance.approve`, and a reason is required. The maker may approve their own request only when no other approver exists (it is then logged as self-approved), and never when the change is above ₹5,000 (the change in gross pay, up or down): then a second person must approve (spec §11.6). V83's approval record already holds the maker, the checker, the self-approved flag and the reason, and a database CHECK allows "self-approved" only when the maker is the checker. *Why:* the spec (p.3): "Maker ≠ checker; if no second approver exists, the entry is logged as self-approved"; §11.6 and §15.5: manual money entries above ₹5,000 need a second person. A correction is worked out, not typed, but it moves money like one. No new permission, as in AR-14.
- **AS-12 (the original's pay rate; your answer to Q4; built in 2a-1):** if the vacancy's pay rate was raised after the day was paid, a correction still uses the rate the original used (saved in its snapshot). A day credited for the first time after the raise gets the new rate, as before (AI-7). *Example:* ₹800 raised to ₹850 on 10 Dec; a correction of 3 Dec still works on ₹800. *Why:* a correction fixes facts, never prices (TR-CC-03). Today's rate would give the raise only to the days that happen to be corrected; raising past days would need its own arrears flow.
- **AS-13 (a rejected request changes nothing; your answer to Q5; built in 2a-2):** the day keeps its credited facts and money, and the request keeps the checker's reason. *Why:* the credited facts were approved once, and a rejected fix must not undo them. AN-2 (a rejected manual entry makes the day Absent) is about a first entry, made before any credit.
- **AS-14 (settled assignments; your answer to Q6; built in 2a-2):** on a settled assignment (AP-1), corrections of its credited days are allowed; entries and units on days that were never credited stay refused. *Why:* AP-1 refused only "until Phase 2 brings payroll corrections". A brand-new credit after settling would escape the trial release or forfeit that settling already ran (AP-1's race note: it "stays HELD").
- **AS-15 (unpaid trials; your answer to Q7; built in 2a-1):** the correction of a `HELD` day is `HELD` and goes with the trial: it is released or forfeited together with the trial's other held credits (AS-27). A `FORFEITED` day gets no correction credit: only the attendance record changes (2a-2), and the preview lists the day as not corrected. A correction never decides a trial again, whether it passed or failed. *Why:* AR-3 makes trial money `HELD`, and AR's known limits require corrections to follow the same rule. Forfeited money is never paid (AJ-19). Deciding a trial again would undo releases or forfeits, which the plan never does.
- **AS-16 (overtime minutes travel with the correction; your answer to Q8; the engine in 2a-1, the minutes in 2a-2):** a correction request carries the corrected approved overtime minutes. In Auto mode, attendance works them out from the corrected times with the same rule as a check-out; in Manual mode, the maker proposes them and the checker approves them with the correction. They are never more than the time after the shift end, and they must pass the "starts after" minimum. Payroll corrects an `OVERTIME` credit like any other: its target is 0 when the corrected day has no paid overtime. Overtime that becomes payable on a day with no `OVERTIME` credit is made by the normal crediting (AS-33). Late-arrival and normal-day decisions don't change pay, so they stay as decided; week-off work keeps its decision, and its credit is worked out again from the corrected hours. *Why:* today the paid minutes are the smaller of the approved minutes and the time after the shift end, so a later corrected check-out could never raise them. The checker decides the minutes, as for any overtime (AJ-11, AO-6).
- **AS-17 (billing day never approves a correction; your answer to Q9; built in 2a-2):** the billing-day system approvals (AQ-1) skip correction requests. A correction nobody decided shows as overdue in the approvals queue. *Why:* the backstop exists so that no day stays unpaid for lack of a decision (AJ-15). A correction's day is already paid, so waiting holds back no pay, and a change to money already paid must be decided by a person.
- **AS-18 (no notifications in step 2a; your answer to Q10; nothing to build):** a correction notifies nobody in 2a (data only, as in step 1i, AR-17); notices come with the notifications work. *Why:* the spec (§9.3) wants "every approval or rejection … notified immediately with its reason", but no notification module exists yet.
- **AS-19 (no time limit; your answer to Q11; built in 2a-2):** any credited day can be corrected, however old. The request shows how old the day is and the month the correction will be paid in. A limit can come with the lawyer's answer on record keeping (§17 item 27). *Why:* neither the spec nor the plan sets one.
- **AS-20 (monthly wage ceilings; your answer to Q12; interim, CA to confirm, §17 items 16 and 33; built in 2a-1):** a correction's statutory difference counts in the running totals of the month it is paid in, as a late credit does (AL-9). An increase is cut to that month's headroom under the ceiling (today only Employee PF has one, ₹1,800 a month); the cut part is recorded and flagged (`CORRECTION_LIMITED`). A decrease is refunded in full and lowers that month's total, never below zero. Rates and ceilings come from the original's own rate rows; rows without a ceiling take their difference in full. How a cut meets a later decrease: AS-26. The rule is one method, so the CA's answer is a change in one place. *Why:* it never deducts above the ceiling (spec §3.2: "once a cap is reached, later credits deduct zero until the 1st") and never takes a running total below zero (its CHECK). In the common case (a correction made before its month's release), that month is the original's own month.
- **AS-21 (deductions; your answer to Q13; interim, CA to confirm, §17 item 8; built in 2a-1):** a correction claims and refunds no deduction: the day keeps the deductions the original took, and every correction carries ₹0 of deductions. When the corrected day no longer leaves room under the walls for what the original took (the Maximum total deductions and Minimum-wage wall settings, worked out by the same method as a new credit's deductions), the correction raises `DEDUCTION_OVER_WALL` for staff: "The day's deductions of ₹X no longer fit the minimum-wage/50%-of-wages wall after this correction (₹Y allowed). Refunds aren't automatic yet: settle the difference by hand." What follows the CA's answer isn't decided; the design suggests refund only (give back the part above the walls, never claim more), which needs an "unclaim" step in the deductions module. *Why:* a deduction is claimed once per date and, once counted, is used up (AI-32); the TRD (TR-CALC-20) says a limited amount is "not carried forward"; and whether the 50% rule works per credit or per month is still open (§17 item 8). Flagging changes no deduction and leaves every case visible.
- **AS-22 (late-notice arrears; your answer to Q14; interim, CA to confirm, §17 item 16; built last, in 2a-3):** one arrears correction per affected original credit, with its lines summed over the original and its corrections, in the first month that isn't released. Only rate changes get automatic arrears: the saved base × (new rate − old rate) ÷ 100, as in Example 9; nothing saved is recomputed. A notice that changes a ceiling, a base, eligibility or Paid by gets no automatic arrears and shows a warning. A `HELD` credit gets its arrears at its release. Built last, so the CA's answer can still shape it; nothing in 2a-1 or 2a-2 waits for it. *Why:* the TRD (TR-PAY-01) wants a correction "referencing the original", and the engine's arrears helper (`StatutoryArrears`) already works out base × rate difference. Ceilings, eligibility (TR-CALC-12) and Paid by (§17 item 24) are separate CA questions. Example 9's "correction credit in May for every affected worker" becomes one per affected credit, so each day's chain stays whole.
- **AS-23 (registers and the pay slip; your answer to Q15; interim, CA to confirm, §17 items 28 and 33; built in 2a-2):** the pay slip shows corrections in their own "Corrections" block (the work date, what changed, the amounts), and the month totals include them. In the salary sheet, a date counts as a day only while its day pay (the `DAY` or `SALARY_DAY` credit plus its corrections) is above zero: a day corrected to Absent drops out, and a correction paid in a later month never adds a day. ECR/ESIC wages include a correction's base difference in the month it is paid. Open for the CA: what the files show when a month's wages come out negative. *Why:* Example 9 treats a correction as its own item. Days and ECR wages are register figures, which the CA decides (§17 items 28 and 33).
- **AS-24 (corrections after an invoice; your answer to Q16; interim, lawyer to confirm; nothing to build yet):** a correction made after a month's invoice was raised goes on the next month's invoice; a raised invoice never changes and is never reissued. Once the company portal exists, a company's requests on an invoiced month are refused. *Why:* the spec (§10): "once raised, the company cannot ask for corrections"; §9.5 sends later corrections to the next month. Billing isn't built, so this settles the rule for the billing step.

*Build choices for step 2a-1*

- **AS-25 (indexes: one original per type, any number of corrections):** V83 makes `uq_payroll_credit_app_date_type` partial (`WHERE credit_type <> 'CORRECTION'`): a day still has at most one original of each type, but may have any number of corrections. A new plain index on (assignment, date), `idx_payroll_credit_app_date`, serves every lookup by assignment: the day's credits, the trial release and the exit release, which used the unique index before (P7). Two more: `uq_payroll_credit_correction_original` (one correction per approval and original) and `idx_payroll_credit_corrects_credit` (an original's corrections). *Why:* a partial index serves only the queries that repeat its condition, so without the plain index those lookups would read the whole table. The existing queries need no new type filter: their answers don't change, because a correction always sits on a credited day, and the crediting's "planned minus already there" ignores corrections.
- **AS-26 (the limited part: a cut is never refunded and never collected later):** when AS-20 cuts an increase, the cut part (the "limited" part) is recorded in the correction's snapshot and in its statutory line's note, for example "₹20.00 not deducted: the worker's Employee PF for December 2026 is at its ceiling (₹1,800.00 a month)". A later correction of the same day counts it as already posted (P4). So a decrease first uses up the earlier limited part (it was never deducted, so nothing is refunded for it), and only the rest is refunded; that rest lowers the month's total, never below zero, and any shortfall at zero is recorded in the snapshot (P19). *Examples* (Employee PF): (a) the original's line is ₹60; the corrected day should deduct ₹90, and the month paid has used ₹1,790 of its ₹1,800: the correction deducts +₹10 and records ₹20 as limited. (b) Then the day is corrected again, to ₹50: already posted counts as ₹90 (60 + 10 + the limited 20), a difference of −₹40, of which ₹20 uses up the limited part, so the line is −₹20. In all ₹50 is deducted, and nothing is limited any more. (c) Instead of (b), the day is corrected to ₹120 in a month with headroom: the line is +₹30, in all ₹100 is deducted, and the ₹20 stays limited: it is never collected later (spec §3.2). *Why:* refunding a part that was never deducted would hand the worker money they never paid, and collecting it later would break "deduct zero until the 1st". The arithmetic is one small helper (`CorrectionDeltas.cap`) with these three examples as its tests.
- **AS-27 (a held correction at the trial's release):** a `HELD` correction moves with the trial's other held credits, through the same release and the same month rule as held originals: the first month from its own that isn't fully closed (AP-2), with the start rule there (AR-3) (P17). The released credits' statutory lines are added to that month's running totals as saved, now with their sign: a negative line lowers a total, never below zero, and a part that couldn't be taken off is logged as a WARN. Before its release a held correction counts toward no cap: its cap check reads the month's totals plus the assignment's held amounts there, like a held original (AI-14). The trial's forfeit forfeits it too. *Why:* the trial decides all its days together (AI-14, AR-3), and a correction must not escape its release or forfeit (AS-15). This is the one exception to "the month is picked once" (AS-6), the same as for held originals.
- **AS-28 (no `NEGATIVE_NET` on a correction; the month check comes in 2a-2):** a correction credit never raises the per-credit `NEGATIVE_NET` anomaly, because a negative correction is normal. The worker-month check (one open anomaly per worker and month while the worker's month net is below zero, resolved by itself once it is back at zero or more; planned as `MONTH_NET_NEGATIVE`) comes with step 2a-2, V84 (P9). Until then, corrections that push a worker's month net below zero raise nothing. The two new anomalies, `CORRECTION_LIMITED` (AS-20) and `DEDUCTION_OVER_WALL` (AS-21), attach to the correction credit, like `DEDUCTION_CAPPED`. *Why:* the TRD (TR-PAY-30): "Each creates one open anomaly per (type, worker, month)". One anomaly per downward correction would fill the worklist with normal events.
- **AS-29 (a law or terms change since the day was paid: refused until 2a-3):** the replay reads the statutory rules and the vacancy's locked terms for the work date and checks them against what the original saved. If the locked terms differ (another lock period or Pay Structure version), the correction is refused (422): "The vacancy's pay terms for {date} changed after the day was paid, so it can't be corrected." If the statutory rules differ (another set of category versions, or another rate row for a saved line, from a late government notice), it is refused too: "The statutory rules for {date} changed after the day was paid (a late government notice), so it can't be corrected until arrears for that notice exist." Nothing is written. *Why:* pricing the day under the new law would mix a law change into a fact correction (D12, M). Once step 2a-3 posts a notice's arrears, a fact correction replays with the law the day was last priced under: the original's versions plus those of any arrears posted for the day (P5).
- **AS-30 (no shift check):** the design's check that the shift's paid hours still match the snapshot is dropped (P18). A vacancy's shift is Tier 1, locked for good once the vacancy is published, so it can't change after a day is paid. The reproduce guard (AS-5) stays. *Why:* a check that can never fail is dead code, and the snapshot doesn't save the shift times anyway, so it would have been a weak check.
- **AS-31 (natural keys instead of an Idempotency-Key header; a deviation from TR-CC-20):** the TRD (TR-CC-20) asks for a generic Idempotency-Key on money requests; no such filter exists in the code. Corrections use natural keys instead: the unique approval id on the approval record (AS-8), the request's state checked under its lock (2a-2), and one correction per approval and original (AS-25). A repeat for the same approval writes nothing and answers with what was posted; in 2a-2 a retried approve answers 200 with the posted result, not 409 (P22). *Why:* the approval already names the action exactly once, so a key the client invents adds nothing. Recorded as a deviation from TR-CC-20.
- **AS-32 (how attendance will call it, and the lock order):** payroll offers `PayrollCorrectionService` in its public interface (`payroll.application.lookup`, the package other modules may use). `previewCorrection` says what the correction would post; it writes nothing and takes no lock. `correctDay` posts it inside the caller's READ COMMITTED transaction, given the approval id, the reason, the maker, the checker, the self-approved flag and the reviewed fingerprint (the approval id, the reason and the fingerprint are required). The corrected day is sent as a normal crediting request; a day corrected to Absent uses the new day kind `ABSENT` (no times, units or overtime; it plans no credit, so the normal crediting makes nothing for it). The lock order, inside the one global order (AP-6): payroll's assignment lock → the exit marker → the month locks in shared mode, oldest first → the running totals. In 2a-1 only tests call it. *Why:* attendance keeps to payroll's public interface (Spring Modulith), and `PayrollCreditService` doesn't grow: corrections have their own class. With one lock order, two writers never wait for each other in a circle.
- **AS-33 (credit types the corrected day newly plans):** a type the corrected facts plan but the day has no original of (overtime added by a later check-out, say) isn't written by the correction. The preview lists it (`newCreditTypes`), and the normal crediting makes it once attendance sends the corrected day again (2a-2), in its own month and with its own state, as today. *Why:* a correction only adjusts what is already posted. Leaving new types to the crediting keeps "one original per day and type" (AS-25), and its month and state rules stay in one place.

*Before step 2d*

- **AS-34 (the minimum-wage back-dating fix; your answer to the extra question):** today the minimum-wage screen accepts a start date in the past and lets a rate already in force be switched off, against D12's "future dates only". A small separate fix comes before step 2d: future dates only, plus a late-notice path like the statutory one (M). *Why:* corrections are already safe, because they use the original's saved minimum wage (AS-4), but a late approval of an old day would silently get a back-dated rate. D12's guard rails need future dates.
- **AS-35 (running totals: a row's lines are netted before the zero floor):** when signed lines reach a month's running totals (a correction, or a trial's release that moves a held original and its held correction together), each row's lines are added up first and the total is changed once, never below zero. *Why:* applied one by one, the result would depend on the order: on a total of ₹0, a held correction's −₹24 taken before its original's +₹84 would leave ₹84 instead of ₹60.
- **AS-36 (held amounts count in a correction's headroom):** the headroom a correction's increase is cut to (AS-20) also counts the assignment's held credits of that month, for a payable correction as well as a held one, netted with their sign: a held refund correction paid in a later month than its original (its month was released while the trial was still open) lowers what the month has used. *Why:* new credits follow the same rule (AP-2), with the same signed sum: a trial's release moves all the held credits of a payroll month into one month together and nets them there (or forfeits them together), and a payable credit sits beside held ones only between the trial's pass and their release. Flooring the held part at zero (the first build) cut increases that fit, so a held day corrected back to its original facts didn't post the exact reverse (found by the code review, 25 Dec).
- **AS-37 (a festival work credit can't be corrected yet):** a day with a `FESTIVAL_WORK` credit that isn't forfeited is refused (422): "The festival work credit of {date} can't be corrected yet: payroll doesn't work out festival pay, so correcting the day would reverse it. Nothing was changed." No code makes such credits today; step 2f (Festival Pay) lifts the refusal. *Why:* the corrected facts never plan festival pay yet, so the target would be ₹0 and the correction would take the festival pay back.
- **AS-38 (a Salary week-off is never corrected to Absent):** payroll refuses an `ABSENT` day on a Salary week-off; attendance sends that day as a paid day off instead (2a-2). *Why:* a Salary week-off is paid whether or not the worker came (AI-3). An empty plan would take that pay back; a paid day off keeps it and takes back only the week-off work.
- **AS-39 (what is kept when a total can't go lower):** when a decrease can't be taken off a running total because the total would go below zero (AS-20, P19), the correction's snapshot keeps the amount that couldn't be taken off; a base that couldn't be taken off is only logged (WARN). At a trial's release, a part that can't be taken off is logged (WARN) with the ids of the credits released into that month (AS-27), because a saved snapshot can't change; a lasting record comes with step 2a-2's anomaly work. *Why:* the ceiling counts the amount (AS-20); the logs keep the rest until then.
- **AS-40 (deploys: a statutory line's kind defaults to `CALCULATED`):** V83 keeps `DEFAULT 'CALCULATED'` on `payroll_credit_statutory.line_kind`. The application always sets the kind itself; the default only serves the previous app version, which saves its lines without one while a deploy switches over. A negative line saved without a kind is still refused, because it counts as `CALCULATED`. *Why:* without the default, every day credit the previous version made during the switch would fail, and going back to an older image would first need a schema change.
- **AS-41 (an admin who approved their own correction can still be deleted):** the self-approval CHECK on `payroll_correction` lets one of the two admin columns be empty. *Why:* deleting an admin empties each of the two columns on its own (`ON DELETE SET NULL`), so a strict "the same admin, or both empty" rule would refuse the delete. Admins are only soft-deleted today; this keeps the record valid if one is ever deleted for good.
- **AS-42 (a posting reads the day again under its lock):** after it takes the assignment lock, `correctDay` reads the day's credits and the exit marker again from the database, even when its own transaction loaded them before (a preview a moment earlier, say). *Why:* the persistence layer otherwise hands back the copies it already holds, so a trial's release, a forfeit or an exit that committed in between would be missed, and the fingerprint would match the old state; with the fresh read the posting answers 409 instead. So step 2a-2 may preview and post in one transaction (found by the code review, 25 Dec).

*Known limits* (accepted for now)

- Nothing calls the engine until step 2a-2: no screen can correct a day yet, and a credited day stays locked (AP-6).
- Until step 2a-2, corrections that push a worker's month net below zero raise no anomaly (AS-28).
- Until step 2a-2, the reports treat a correction as one more credit of its month, with no Corrections block yet, and the salary sheet counts its work date as a day, so a day corrected to Absent still counts (AS-23). Only tests write corrections before then.
- Deductions that no longer fit the walls after a correction are settled by hand (AS-21).
- A day whose statutory rules or locked terms changed after it was paid can't be corrected until step 2a-3 (AS-29).
- An engine change that changes the result for old inputs (step 2b's rounding, Festival Pay) would make old credits fail the reproduce guard, so they could no longer be corrected (AS-5). The replay test and the guard's ERROR log show it at once.
- Negative `RELEASED` credits exist before the wallet does (AS-10).
- In 2a-1 a wrong request (another worker's day, Absent on a Salary week-off, a blank reason, a malformed fingerprint) is a programming error and answers 500. Step 2a-2 checks the request at the endpoint first, so a person gets a clear 400 or 422.
- `DEDUCTION_OVER_WALL` is raised again by each correction of the day while the corrected day stays too small (AS-21).
- A held original and its held correction can be released into different months, because each moves by its own month (AS-27); a negative line that can't be taken off a total there is only logged, with the credits' ids, until step 2a-2 (AS-39).
- **Open for the CA (§17 item 36), to settle before step 2a-2:** the corrected day is worked out with the month totals of the original's moment (AS-4), so a correction paid in a later month is also limited by the original month's ceiling as it stood then, and that cut isn't recorded as a limited part (AS-20, AS-26). Decreases and reversals are exact either way.

---

## 19. Risks

| Risk | What we do about it |
|---|---|
| A big change across vacancy, attendance and payroll can break things | Small phases, golden spec tests first, old tests kept green until replaced |
| CA answers may change seeds and ticks | They are data on screens, not code |
| The frontend needs new screens | The mockup exists now. API docs are updated as each slice is built |
| More rows (line tables) *(updated in round 5)* | At 50,000 workers, about 20 million line rows a month. For now: normal tables with indexes (§9.7). The scale ideas wait in §8.3 "When to look again", with a review by **mid-March 2027** |
| *(round 5)* Partitioning later is a big copy | Every month of waiting adds rows to copy. The review date is set at the halfway point to 50,000 workers, so there is time to plan the copy in a quiet window |
| *(round 5)* Month close or big files get too slow as workers grow | They stay normal requests for now. When one takes more than about a minute, they become background jobs (§8.3) |
| *(round 5)* Too many database connections if Azure adds app copies | Set a pool size and a copy limit before allowing more than one or two copies (§8.3) |
| *(round 5)* The numbers in §8.3 are estimates | The load test (waiting, §18 AA) measures the real ones before companies with thousands of workers go live |
| *(round 5)* The Overtime base differs from spec §2.5 | Written down as your decision (§18 AB). Several options can be added later with a small change |
| *(19 Dec, §18 AD)* A step deletes something another module still reads | Before each drop: search every module for readers, re-point them in the same commit, then run the full test suite. Data is copied before any column or table is dropped, and each step's report lists every drop |
| Lock waits on running totals | One row per worker per month, short transactions, so waits are rare and tiny |
| "Follow the date" surprises companies | Impact preview, a notice before the date, a contract clause |
| Moving existing vacancies to the new tables | A backfill migration plus a check script. Today it is only dev/test data |
| Spec gaps (e.g. the 50% rule per credit or per month) | Listed for the CA (§17). The engine supports changing the rule by setting |
| *(round 2)* The 100% check blocks an admin who wants a bigger allowance | The message says how much room is left. Lower another row, or the upper limit of an Included benefit |
| *(round 3)* A new allowance left out of the overtime / week-off / festival bases lowers that pay | §18 Z, decided in round 4: a warning on the allowance's row, right after Save and at Activate. The admin ticks it in where it should count |

---

## 20. Frontend impact

- **New screens:**
  - Pay Structures, with the live 100% bar;
  - Statutory Components;
  - Deduction Types;
  - Payroll Settings, including the Cancellation windows editor;
  - the vacancy pay section (dynamic fields, live cost, "Paid per event", the week-off days option for non-Salary, *round 5:* the Overtime base shown read-only);
  - *(round 5)* in the Pay Structure, Overtime uses the normal **"Of which components?" tick list** (no options, no Default), and rows show the new-allowance warning;
  - vacancy pay terms: the read-only view (`GET /admin/payroll/vacancies/{vacancyId}/pay-terms`, permission `vacancy.view`, built in step 1e); only Phase 2's Move to a newer version and Break a lock are Super Admin;
  - payslip and earning calendar with dynamic lines;
  - Phase 2: the pending Cancellation Compensation list.
- *(round 2, D25)* **Build the component dialog as one generic form** driven by the form-rules API: methods, events, units, base lists and limits all come from the server. A new rule then needs no frontend change, and the browser can never allow what the server refuses. The live bar calls the validate API (debounced while typing).
- **Changed APIs:**
  - vacancy create/update (`payValues` replaces the fixed pay fields);
  - vacancy response: `payValues[]` (the company's picks, step 1e). There is no `payTerms` field; the locked terms come from `GET /admin/payroll/vacancies/{vacancyId}/pay-terms`;
  - credit detail (lines instead of fixed columns);
  - deductions (`deductionTypeId`);
  - *(step 1f, as built: `docs/payroll-api.md` "Breaking changes in step 1f")* **credits:** the `TRIAL` and `FESTIVAL` types are gone (a `trial` flag and list filter instead; `FESTIVAL_WORK`, new `SALARY_DAY`); the fixed Basic/HRA/Conveyance/Bonus/EL and PF/ESIC/gratuity fields are gone → the detail's `earnings[]` and `statutory[]` lines; `grossEarning` → `grossAmount`; new `workerStatutoryTotal`, `companyStatutoryTotal`, `fundTotal`, `minWageTopUp`, `belowMinimumWage`, `versions`, `snapshot`; net = gross − worker statutory − fund − deductions; the list and the detail are now two DTOs;
  - *(step 1f)* **reports:** payslip, earning calendar, salary sheet and ECR/ESIC are rebuilt from the lines (`earnings[]`, `workerStatutory[]` / `companyStatutory[]`, `statutory[]`, `fields[]`, `totalToFunds`; the earning calendar's `employeePf` / `employeeEsic` → `workerStatutory[]`); payslip, salary sheet and ECR/ESIC count payable credits only;
  - *(step 1f)* **sweep:** `POST /admin/payroll/credits/sweep` returns a result object (`absencesRecorded`, `assignmentsVisited`, `daysProcessed`, `creditsCreated`, `assignmentsSettled`, `problemCount` + `problems[]`, `waitingCount` + `waiting[]`) instead of an integer (`docs/attendance-api.md` §4.6);
  - *(step 1f)* Payroll Settings: `DEFAULT_BONUS_PERCENT` and `DEFAULT_EL_PERCENT` removed (24 keys at step 1f; 26 since step 1h-2's V78 added `EARLIEST_CHECK_IN_HOURS` and `FORGOTTEN_CHECKOUT_CUTOFF_HOURS`; 27 since step 1h-4's V81 added `BILLING_DAY`); anomalies: new type `MISSING_DOB`.
- *(22 Dec, §18 AJ, steps 1g–1i, planned)* **Field Config screen removed:** the vacancy form always shows lunch, trial and week-off days; the payout frequency is read-only text from `GET /admin/vacancies/type-rules`; the pay fields come from pay options as today; the overtime switch shows when pay options include Overtime Pay. **Approvals:** Reject with a reason, bulk approve, partial overtime approval, and a company setting for normal days. **Credits:** a money state (Pending / Released) and, for Salary, "Release last month".
- *(step 1h-3, built 23 Dec, §18 AP)* **Attendance:** a day is credited in the background a moment after it becomes final (check-out, approval or rejection, a self-approved manual entry, units), so refresh before showing it as credited. The daily report and the monthly register show `credited` on each row: a credited day can't be entered again, and only its overtime and week-off work can still be decided, so hide or disable the other actions. New 422 code `DAY_CREDITED` (four messages) and a refusal for a settled assignment; a new status `WEEK_OFF` (a manual entry rejected on a week-off). **Credits and reports:** `payrollMonth` on the credit list and detail (list filter `payrollMonth=yyyy-MM`, and a sort key), on payslip lines and on earning calendar rows; the payslip, salary sheet and ECR/ESIC go by payroll month; closing a month that hasn't ended is refused (422). **Sweep:** show it as "retry now"; it reports each assignment's first waiting day and carries on past it.
- *(step 1h-4, built 24 Dec, §18 AQ)* No endpoint added, removed or renamed, and no request body changed; the response changes only add. **Payroll Settings:** a new key `BILLING_DAY` (group Billing, a whole number from 2 to 28 *(2 to 7 since step 1i)*, shown as "5 of the month"), so 27 keys; the preview (`POST /api/v1/admin/payroll/settings/preview`) now returns `warnings: string[]` (always there, often empty), like the saved change already did: show them as yellow notices on the preview step and after saving, and never disable Save for them. **Approvals:** a request can now be `SYSTEM_APPROVED` (decided by the System actor: `decidedBy` is `{"name": "System", "userType": "SYSTEM"}` with no `id` key, so check `decidedBy.userType === "SYSTEM"`; overtime and units approved in full): show it as a success badge "System-approved" with the title "Approved by the system (billing day)" (`docs/payroll-ui-guide.md` §2.6); it is final like APPROVED. A forgotten check-out now appears within about an hour after the day's check-out closes, without waiting for the next check-in; a check-out after that still gets 422 `CHECK_OUT_CLOSED` while the flag waits for an approver (AQ-10). **Leave:** a `PENDING` application turns `SILENTLY_APPROVED` at 01:00 after its leave day. An approved leave may draw no EL day (AQ-11): then `elApplied` is false and the leave pays nothing. **Sweep:** no longer a daily task, since the nightly job runs the same walk at 01:00; keep the button as an optional "Retry now".
- *(step 1i, built 24 Dec, §18 AR; breaking: `docs/payroll-api.md` "Breaking changes in step 1i")* **Credits:** `status` is the money state (`HELD`, `PENDING`, `RELEASED`, `FORFEITED`; the old `OPEN`, `EARNINGS_CLOSED` and `PENDING_WALLET_CREDIT` are gone, also in the `statuses` filter); new `vacancyType`, `releaseKind`, `releasedAt`; `payrollMonthCloseId` removed. Show "Released" as officially credited, never as paid out (no wallet yet). **Month close:** "Release last month" is the existing close-earnings call, safe to repeat (200 `changed: false`); new "Release for all companies" (`POST /api/v1/admin/payroll/month-close/all-companies/{yearMonth}/close-earnings`) and a month overview (`GET /api/v1/admin/payroll/month-close?yearMonth=&state=`); the month view always answers 200 (no more 404 for "nothing closed yet") with `pendingNet`, `releasedNet`, `pendingCredits`, `earningsClosedBy`, `fullyClosedBy`; `creditsAdvanced` is renamed `creditsReleased`; "Close fully" is enabled once the month is released, and before billing day the screen shows the server's 422 text; the month state `EARNINGS_CLOSED` is shown as "Released". **Reports:** the payslip adds `totalPendingNet` and `totalReleasedNet`, each salary-sheet row adds `pendingNet` and `releasedNet`. **Payroll Settings:** Billing day takes 2 to 7. Deploy the frontend together with V82.
- **Removed APIs** *(deleted step by step, §18 AD)*: old pay-components (step 1b); payroll-rates, payroll-settings and masterdata's `PUT /admin/masterdata/designations/{id}/statutory-settings` (step 1c; the switches move to `/admin/payroll/designations/{designationId}/statutory`); Field Config `GET /admin/vacancies/type-field-config` and `PUT …/{vacancyType}/{fieldKey}` (step 1g).
- `docs/payroll-api.md` and `docs/vacancy-api.md` become **out of date** once Phase 1 starts. They will be rewritten as the slices land, and so will the Postman collections. *(Step 1f: `docs/payroll-api.md`, `docs/attendance-api.md` and the Payroll and Attendance Postman collections are updated for the new credit, report and sweep responses.)*

---

*End of plan. Mockup: [`payroll-redesign-mockup.html`](payroll-redesign-mockup.html).*
