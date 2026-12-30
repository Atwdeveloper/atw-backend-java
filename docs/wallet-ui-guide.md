# Wallet UI Guide (frontend)

**For:** frontend developers of the ATW admin panel (`atw-admin`, Next.js, React, Tailwind).

**Goal:** build the wallet screens of version 1 so every number, label and message comes from the API.

**Backend version:** migrations `V99` (wallet slices 1 and 2) and `V100` (slice 3: the workers-below-zero list and
the correction guard). Azure dev runs it since 30 Dec 2026 (PR #60, database version `V100`); a local backend
on `V100` works too.

**Start here:** [FRONTEND_HANDOVER.md](../FRONTEND_HANDOVER.md). The API contract, with every field and error text,
is [docs/wallet-api.md](wallet-api.md). This guide says what to build with it. There is **no mockup**: use the design
kit of [docs/payroll-ui-guide.md](payroll-ui-guide.md) §2 and its global rules §3.

**Tags used in this guide**

- Plain statements are facts taken from the backend code.
- **(recommendation)** marks a suggestion. You may choose differently.

## Contents

0. The rules in one minute
1. Routes and menu
2. Who sees what (permissions)
3. Screen by screen
   - W1. The worker's wallet page
   - W2. The Earnings tab
   - W3. The Withdraw dialog (quote, then request)
   - W4. The worker's Withdrawals tab
   - W5. The finance queue
   - W6. One withdrawal: the detail and its actions
   - W7. Wallet settings
   - W8. Workers below zero
   - W9. The balance warning in attendance corrections
4. Labels and colours
5. Handling each error code
6. Do not build
7. Checklist before a screen is done

---

## 0. The rules in one minute

1. **The server is the only calculator.** Never add, subtract or round money in the browser. Available, the
   charge, what the bank sends: every figure comes from the API.
2. **Server texts are the UI copy.** Show `error.message`, the settings' `usedFor`, `message` and `warnings`
   exactly as sent.
3. **Money:** ₹, Indian grouping, 2 decimals (₹1,234.50). An Earnings line's `netAmount` has 6 decimals: show 2.
   A negative amount in red text, with the minus sign.
4. **Dates and times in India time (IST).** "This month" for free withdrawals is the India calendar month.
5. **Send back `version`** with every action on a withdrawal. On 409 `CONFLICT`, reload it and tell the admin.
6. **Gate by permission** (`wallet.view`, `wallet.withdraw`, `wallet.payout`) and, for settings changes, by the
   Super Admin flag. The server checks again.
7. **The two-person rule:** the admin who asked for a withdrawal can't take it further (a Super Admin neither).
   Disable those buttons for them (section 2).
8. **Not built means not built:** no button or placeholder for the items of section 6.

---

## 1. Routes and menu

| Screen | Route **(recommendation)** | Opened from |
|---|---|---|
| W1 Worker's wallet (tabs W2 Earnings, W4 Withdrawals) | `/admin/wallet/workers/[workerId]` | A "Wallet" button or tab on the worker's profile; a row of W5 or W8 |
| W5 Finance queue | `/admin/wallet/withdrawals` | Menu: Wallet → **Withdrawals** |
| W6 One withdrawal | `/admin/wallet/withdrawals/[withdrawalId]` (a page or a drawer) | A row of W4 or W5; the open withdrawal card on W1 |
| W7 Settings | `/admin/wallet/settings` | Menu: Wallet → **Settings** |
| W8 Workers below zero | `/admin/wallet/below-zero` | Menu: Wallet → **Workers below zero** |

- A new **Wallet** section in the sidebar, after Payroll **(recommendation)**, with the three items. Show each item
  with `wallet.view`.
- The wallet has no worker search of its own: open a worker's wallet from the worker's profile (the worker list
  already exists), or from a queue or below-zero row.

---

## 2. Who sees what (permissions)

The three `wallet.*` codes are granted to no role at first: a Super Admin grants them in Roles.

| Thing on screen | Show it when |
|---|---|
| The Wallet menu, W1, W2, W4, W5, W6, W7 (read), W8 | `wallet.view` |
| "Withdraw" on W1 (the W3 dialog) | `wallet.withdraw` |
| "Cancel" on a `REQUESTED` withdrawal | `wallet.withdraw` (the requester too) |
| "Take to bank", "Reject" on a `REQUESTED` withdrawal | `wallet.payout`, and the admin is not the requester |
| "Mark paid", "Mark failed" on a `PROCESSING` withdrawal | `wallet.payout`, and the admin is not the requester |
| "Mark returned" on a `PAID` withdrawal | `wallet.payout`, and the admin is not the requester |
| The full bank details on W6 | The server decides: `bank.unmasked` is `true` only with `workers.view_bank_details`. Show what it sends |
| "Schedule a change", "Cancel" a future change on W7 | Super Admin only (the `superAdmin` flag, never `hasPermission`) |

**Buttons by status** (W6, and as row actions on W5 **(recommendation)**):

| Status | Buttons |
|---|---|
| `REQUESTED` | Take to bank, Reject, Cancel |
| `PROCESSING` | Mark paid, Mark failed |
| `PAID` | Mark returned |
| `FAILED`, `RETURNED`, `REJECTED`, `CANCELLED` | none (final) |

**Showing the two-person rule.** Read the signed-in admin's `id` from `GET /api/v1/admin/account/me`. When
`withdrawal.requestedBy.id` equals it, show the payout buttons **disabled**, with the note "You asked for this
withdrawal. Another admin must take the next step." **(recommendation)**. Do this for a Super Admin too. Keep Cancel
enabled. The server still refuses with 422 `SAME_ADMIN_NOT_ALLOWED` if a button gets through: show its message.

---

## 3. Screen by screen

### W1. The worker's wallet page

**API:** `GET /api/v1/admin/wallet/workers/{workerId}` (W-1). Load it on open and after every action that changes
the worker's money (a request, a cancel, any finance step).

**Layout (recommendation):**

1. **Header:** the worker's name and code (from the worker module), and a "Below zero" danger badge when
   `belowZero` is `true`.
2. **Figure tiles**, in this order:

| Tile | Field | Note |
|---|---|---|
| **Available** (large) | `available` | Red when below 0. Help text: "Released pay minus withdrawals on the way and paid." |
| Pending | `pending` | "Salary pay waiting for its month's release. Not withdrawable yet." |
| Trial pay | `trialPay` | "Paid only if the trial passes. Not withdrawable yet." Hide the tile when 0 **(recommendation)** |
| On the way | `onTheWay` | Withdrawals asked for or being processed |
| Withdrawn | `withdrawn` | Paid withdrawals, charges included |
| Released | `released` | Smaller, under Available |

3. **Open withdrawal card** when `openWithdrawal` is there: reference, status badge, amount, asked-for time, and a
   link to W6. Text: "A new withdrawal can be asked for once this one is paid or closed." **(recommendation)**.
4. **This month:** "{countedThisMonth} of {freePerMonth} free withdrawals used · {freeLeft} left · after that
   {extraCharge} per withdrawal · minimum {minimumAmount}" **(recommendation)**. When `extraCharge` is 0, leave out
   the charge part.
5. **Bank account:** `hasBankAccount` false → "No bank account saved"; `verified` false → "Bank account not
   verified"; else "Paid to account ending {accountLast4}". Link to the worker's bank details screen.
6. **Withdraw** button (`wallet.withdraw`). Opens W3.
7. **Tabs:** Earnings (W2) and Withdrawals (W4).
8. Small muted text: "Figures as of {asOf, IST}".

**Hints, not blocks.** When `openWithdrawal` is there, `belowZero` is true, or `bankAccount.verified` is false, show
the matching line inside the W3 dialog, above the amount. Let the server decide: the quote answers with the exact
reason (section 5) **(recommendation)**.

**Errors:** 404 "Worker not found" → an empty state with a link back. 500 `WALLET_SETTING_NOT_CONFIGURED` → show the
message and "Tell the backend team"; the settings data is broken.

### W2. The Earnings tab

**API:** `GET /api/v1/admin/wallet/workers/{workerId}/earnings?payrollMonth=&status=&page=&size=` (W-2). **Never
send `sort`**: the order is fixed, newest first, and a sort is 400.

- **Filters:** Payroll month (month picker, `yyyy-MM`), Status (multi-select: Held (trial), Pending, Released).
- **Columns:** Date (`creditDate`), Paid in (`payrollMonth`, as "Dec 2026"), Company (`companyName`), Type
  (`creditType`, with the payroll credit type labels of docs/payroll-ui-guide.md §2.6; show an unknown code as it
  is), Status badge, Net (`netAmount`, 2 decimals, red when below 0), Released (`releasedAt` and `releaseKind`, only
  on `RELEASED`), and a "Trial" badge when `trial` is true.
- **Footnote (recommendation):** "Each line is one payroll credit. A month's total in the wallet is rounded like the
  pay slip, so the lines can differ from it by a few paise."
- Forfeited trial pay is never listed. Empty: "No earnings yet." **(recommendation)**.

### W3. The Withdraw dialog (quote, then request)

**API:** `POST .../workers/{workerId}/withdrawals/quote` (W-4), then `POST .../workers/{workerId}/withdrawals`
(W-5), both with `{ "amount": 1500.00 }`.

1. **Amount** field: rupees, at most 2 decimals. Show "Available {available}" and "Minimum {thisMonth.minimumAmount}"
   from W1 as hints.
2. **Check** (a button, or a live call 400 ms after typing stops; drop late answers): call the quote. Show:
   - "Charge: {chargeAmount}" (and "Free withdrawal ({freeLeft} free left this month)" when `chargeApplies` is
     false, or "This is withdrawal no. {monthSequence} this month: the {chargeAmount} charge applies" when true);
   - "**The bank sends: {bankAmount}**";
   - "Available after: {availableAfter}".
3. **Confirm withdrawal** is enabled only after a quote for the current amount. Any change to the amount clears the
   quote.
4. On Confirm, call the request. On success: toast "Withdrawal {referenceNumber} asked for. The bank will send
   {bankAmount}." **(recommendation)**, close, reload W1. Show the request's own figures: they can differ from the
   quote when something changed in between.
5. **Errors** (the quote and the request answer the same codes, in the same order):
   - under the amount: `BELOW_MINIMUM_WITHDRAWAL`, `INSUFFICIENT_BALANCE`, `AMOUNT_NOT_ENOUGH_FOR_CHARGE`, and a 400
     with `fieldErrors` on `amount`;
   - at the top of the dialog: `WITHDRAWAL_ALREADY_OPEN` (with a link to the open withdrawal after reloading W1),
     `BANK_NOT_VERIFIED` (with a link to the worker's bank details), `WALLET_SETTING_NOT_CONFIGURED`.

### W4. The worker's Withdrawals tab

**API:** `GET .../workers/{workerId}/withdrawals?status=&page=&size=&sort=requestedAt,desc` (W-3). Sort allowed:
`requestedAt`, `amount`.

- **Columns:** Reference, Asked for (`requestedAt`, `requestedBy.name`), Amount, Charge, Bank sends
  (`bankAmount`), Status badge, Account (`…{bankAccountLast4}`), UTR (once paid), Closed (`closedAt`).
- Row click opens W6. A status filter (multi-select) on top.

### W5. The finance queue

**API:** `GET /api/v1/admin/wallet/withdrawals?status=&workerId=&requestedFrom=&requestedTo=&page=&size=&sort=`
(W-6). Default order: oldest first (`requestedAt,asc`), so finance works the queue in order.

- **Default filter (recommendation):** status `REQUESTED` and `PROCESSING` ("To do"), with a tab or chip for
  "All". Other filters: worker, and "Asked for from / to" (India dates; from must not be after to).
- **Columns:** Reference, Worker (`workerName`, `workerCode`; "Deleted worker" has no code), Amount, Charge, Bank
  sends, Status badge, Asked for (date and `requestedBy.name`), Account (`…{bankAccountLast4}`), UTR, Actions.
- **Row actions (recommendation):** the buttons of section 2 for the row's status, each opening the same dialogs as
  W6. A row the signed-in admin asked for shows them disabled with the two-person note.
- The list shows only the last 4 characters of the account number. Finance opens W6 to see what to pay.
- Refresh the list after every action.

### W6. One withdrawal: the detail and its actions

**API:** `GET /api/v1/admin/wallet/withdrawals/{withdrawalId}` (W-7). Every action answers with the same shape:
replace the page's data with the answer (it carries the new `version`).

**Layout (recommendation):**

1. **Header:** reference (`referenceNumber`), status badge, worker (name, code, link to W1).
2. **Money:** Amount, Charge, **Bank sends** (`bankAmount`, large: "Pay exactly this"), "Withdrawal no.
   {monthSequence} of its month ({freeCountAtRequest} free that month)".
3. **Pay to** (`bank`): holder name, bank name, account number, IFSC. When `bank.unmasked` is false, show the masked
   values as sent, with the note "Full bank details need the 'View bank details' permission." The details are the
   copy taken when the withdrawal was asked for. **Bank remark:** "{referenceNumber}".
4. **Timeline:** Asked for (`requestedBy`, `requestedAt`); Taken to bank (`processingBy`, `processingAt`); Paid
   (`paidBy`, `paidAt`, `utr`); Closed (`closedBy`, `closedAt`, `closeReason`, with the status as the verb: Failed,
   Returned, Rejected, Cancelled). Show only the steps that happened.
5. **Actions** (section 2), each with a confirm dialog:

| Button | Dialog | Call |
|---|---|---|
| Take to bank | "Take {referenceNumber} to the bank? After this it can't be cancelled." | `POST .../processing` `{ version }` |
| Mark paid | **UTR** field (required; help: "The bank's reference. Spaces are removed and letters made upper case: 6 to 30 letters or digits.") and the amount to check: "{bankAmount} to …{accountLast4}" | `POST .../paid` `{ version, utr }` |
| Mark failed | **Reason** (required, up to 500) | `POST .../failed` `{ version, reason }` |
| Mark returned | **Reason** (required, up to 500) | `POST .../returned` `{ version, reason }` |
| Reject | **Reason** (required, up to 500) | `POST .../reject` `{ version, reason }` |
| Cancel | **Reason** (optional, up to 500) | `POST .../cancel` `{ version, reason }` |

- After failed, returned, rejected or cancelled, tell the admin: "The whole {amount} is back in the worker's
  Available." **(recommendation)**.
- **Errors in the dialog:** `fieldErrors` on `reason` or `utr` (422, and `DUPLICATE_UTR` 409) under the field; the
  rest at the top. On 409 `CONFLICT`: show the message, reload the withdrawal, close the dialog. On 422 with the
  wrong status ("Only a … This one is Paid."): show it and reload.

### W7. Wallet settings

**API:** `GET /api/v1/admin/wallet/settings?asOf=` (W-14), `GET .../settings/{key}/history` (W-15), and for a Super
Admin `POST .../settings` (W-16) and `DELETE .../settings/{id}` (W-17).

**Layout (recommendation):** one card per setting, in the order sent (Minimum withdrawal, Free withdrawals per
month, Charge per extra withdrawal):

- the `label`, the value in force (`displayValue` of the row with `inForce: true`) and "since {effectiveFrom}";
- `usedFor` as help text;
- the upcoming changes (`upcoming: true`): "{displayValue} from {effectiveFrom}" with a warning tone, the reason, who
  scheduled it, and **Cancel** (Super Admin only);
- **History** link: a drawer with W-15's rows, newest first, cancelled ones greyed with `cancelledBy` and
  `cancelledAt`.

**Schedule a change** (Super Admin only):

| Field | Request field | Notes |
|---|---|---|
| Setting | `key` | Preset from the card |
| New value | `value` | Rupees (2 decimals) or a whole number, by `unit`. Show the range from `limits` ("₹0.01 to ₹1,00,000.00"); never hard-code it |
| From | `effectiveFrom` | A date picker that starts tomorrow (India time) |
| Reason | `reason` | Required, up to 500 characters |

- On success show `message` as the toast ("Minimum withdrawal changes to ₹100.00 from 01-Feb-2027. Until then the
  current value stays.") and reload the list.
- **Refusals (422):** put each `fieldErrors` entry under its field (`value`, `effectiveFrom`, `reason`) and the
  `message` at the top ("The change has 2 problems. Fix them and try again.").
- **Cancel** a future change: confirm "Cancel the change to {displayValue} from {effectiveFrom}?", then `DELETE`.
  Show `message` ("Scheduled change cancelled.") and each line of `warnings` as a warning (they never block).

### W8. Workers below zero

**API:** `GET /api/v1/admin/wallet/negative-balances?page=&size=&sort=firstSeenAt,asc` (W-18). Sort allowed:
`firstSeenAt` (default) and `updatedAt`.

- **Columns:** Worker (`workerName`, `workerCode`, link to W1), Available (`available`, red), Below zero since
  (`firstSeenAt`, IST), Last cause (`lastSource`, label in section 4), Updated (`updatedAt`).
- **Every load checks the balances again.** A worker back at 0 or more drops off by itself, and the amounts are
  current. There is no "resolve" button.
- **Explain it on the page (recommendation):** "These workers can't withdraw until new pay covers the amount below
  zero. It closes when more pay is released, or when an open withdrawal is cancelled or rejected."
- Empty: "No worker is below zero." **(recommendation)**.

### W9. The balance warning in attendance corrections

Where: the maker's correction dialog (preview, then submit) and the checker's correction preview before Approve
(docs/frontend-atw-admin-changes.md P1-13 and P1-1). Contract: docs/wallet-api.md §9 and docs/attendance-api.md
§3.9.

Both previews now carry `balanceImpact`:

- **Left out:** the correction doesn't lower the worker's Available. Show nothing new.
- **Present, `blocked: false`:** a warning box **(recommendation)**: the server's `message`, and "Available
  {availableNow} → {availableAfter}". Submitting or approving is allowed.
- **Present, `blocked: true`:** a danger box with the server's `message` and "Available {availableNow} →
  {availableAfter}". Then:
  - **checker:** Approve will be refused with 422 `CORRECTION_MAKES_BALANCE_NEGATIVE`. Keep the button but show the
    box right above it **(recommendation)**; the request can stay pending and be approved later;
  - **maker:** when `selfApproval.willSelfApprove` is true, Submit will be refused the same way and nothing is
    saved. When it is false, Submit saves the request to wait for a checker, and the check happens at the approval.
- The preview never blocks and reads the balance without a lock, so the real answer can still differ. Always handle
  the 422.
- **On 422 `CORRECTION_MAKES_BALANCE_NEGATIVE`:** show `error.message` at the top of the dialog, keep the form,
  and say nothing was saved. Don't retry by itself.

---

## 4. Labels and colours

Tones as in docs/payroll-ui-guide.md §2.6. All labels below are recommendations except where marked "server".

| Where | Code | Tone | Label |
|---|---|---|---|
| Withdrawal status | `REQUESTED` | warning | Requested |
| | `PROCESSING` | info | Processing (at the bank) |
| | `PAID` | success | Paid |
| | `FAILED` | danger | Failed |
| | `RETURNED` | danger | Returned |
| | `REJECTED` | neutral | Rejected |
| | `CANCELLED` | neutral | Cancelled |
| Earnings status | `HELD`, `PENDING`, `RELEASED` | neutral, warning, success | Held (trial), Pending, Released |
| Release kind | `AT_ONCE`, `MONTH_RELEASE`, `EXIT` | muted text | At once, With the month, At exit |
| Wallet | `belowZero: true` | danger | Below zero |
| Below-zero cause (`lastSource`) | `CORRECTION` | info | Correction |
| | `MONTH_END_ADJUSTMENT` | info | Month-end adjustment |
| | `ROUNDING` | neutral | Rounding |
| | `MONTH_RELEASE` | neutral | Month release |
| | `EXIT_RELEASE` | neutral | Exit release |
| | `WALLET_CHECK` | neutral | Found by a wallet check |
| | another value | neutral | the code as sent |
| Setting row | `upcoming: true` | warning | "{displayValue} from {effectiveFrom}" |
| | `status: CANCELLED` | neutral | Cancelled |
| Setting label, unit, `displayValue`, `usedFor` | | | server |
| Money | below 0 | red text, minus sign | |

---

## 5. Handling each error code

Show `error.message` as sent in every case. `fieldErrors` go under their fields; the message goes at the top.

| Code | HTTP | Where | What the screen does |
|---|---|---|---|
| `WITHDRAWAL_ALREADY_OPEN` | 409 | W3 | Message at the top; reload W1 so the open withdrawal card shows |
| `BELOW_MINIMUM_WITHDRAWAL` | 422 | W3 | Under the amount |
| `INSUFFICIENT_BALANCE` | 422 | W3 | Under the amount; reload W1 (Available may have changed) |
| `BANK_NOT_VERIFIED` | 422 | W3 | At the top, with a link to the worker's bank details |
| `AMOUNT_NOT_ENOUGH_FOR_CHARGE` | 422 | W3 | Under the amount |
| `WALLET_SETTING_NOT_CONFIGURED` | 500 | W1, W3 | Message and "Tell the backend team" |
| `SAME_ADMIN_NOT_ALLOWED` | 422 | W5, W6 | Message; keep the buttons disabled for this admin |
| `DUPLICATE_UTR` | 409 | W6 Mark paid | Under the UTR field |
| `CONFLICT` | 409 | W5, W6 actions | Message, reload the withdrawal, close the dialog |
| `BUSINESS_RULE_VIOLATION` | 422 | W5, W6, W7 | `fieldErrors` under `reason`, `utr`, `value`, `effectiveFrom`; else the message (a wrong status: reload) |
| `RESOURCE_NOT_FOUND` | 404 | W1, W6, W7 | Message and a link back to the list |
| `ACCESS_DENIED` | 403 | any | The button should not have been shown: check the gates of section 2 |
| `VALIDATION_ERROR`, `MALFORMED_REQUEST` | 400 | any | A bug in the request: fix the screen (a `fieldErrors` on `amount` in W3 is the one to show under the field) |
| `CORRECTION_MAKES_BALANCE_NEGATIVE` | 422 | W9 | Message at the top of the correction dialog; nothing was saved |

---

## 6. Do not build

These are not in v1 (docs/wallet-api.md §11). No button, menu item or placeholder.

- A worker app or worker login: an admin asks for every withdrawal.
- Automatic bank payouts or a payout provider: finance pays by hand and records the UTR.
- A bulk bank file, or "pay all" for many withdrawals.
- SMS or email on a withdrawal.
- Withdrawal limits or holds.
- Uniform charges shown as taken from the wallet: the wallet doesn't read them in v1.
- Partner wallets; Bonus, EL or gratuity balances.
- A "resolve" button on W8: rows clear by themselves.

---

## 7. Checklist before a screen is done

- [ ] Every amount comes from the API; nothing is added or rounded in the browser.
- [ ] Every action sends the `version` it shows, and a 409 reloads.
- [ ] The payout buttons are disabled for the requester (Super Admin too); Cancel stays.
- [ ] Settings changes show only for a Super Admin; the ranges come from `limits`.
- [ ] `fieldErrors` show under `amount`, `reason`, `utr`, `value`, `effectiveFrom`.
- [ ] Dates and times are IST.
- [ ] The Earnings tab never sends `sort`.
- [ ] The correction dialogs show `balanceImpact` and handle 422 `CORRECTION_MAKES_BALANCE_NEGATIVE`.
- [ ] The full bank details appear only when `bank.unmasked` is true.
