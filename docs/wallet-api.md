# ATW Admin API — Wallet (v1)

Reference for the admin frontend. Covers the **worker wallet, version 1**: a worker's Earnings (the pay that payroll
has credited them), withdrawals that an admin asks for on the worker's behalf and that finance pays by hand in the
bank portal, the wallet settings, and the list of workers whose balance is below zero. It also covers the one thing
the wallet changes outside its own screens: an admin's attendance correction that would take a worker below zero is
refused, and the correction preview warns about it first (§9).

- **What is built:** slices 1 and 2 (migration `V99`: 17 endpoints) and slice 3 (migration `V100`: the
  workers-below-zero list, the correction guard and the preview's `balanceImpact` field). Nothing that existed
  before is removed or renamed.
- **Where it runs:** Azure dev since 30 Dec 2026 (merged to `develop` with PR #60, database version `V100`), and any
  local backend on `V100`.
- **Base URL (local):** `http://localhost:8080`
- **Base URL (Azure dev):** `https://ca-atw-be-dev-si-01.mangocliff-a44a4caf.southindia.azurecontainerapps.io`
- **API version:** every path below is under `/api/v1/admin/wallet` (for example
  `/api/v1/admin/wallet/withdrawals`).
- **Swagger tags:** "Wallet - Earnings" (with the workers-below-zero list), "Wallet - Withdrawals", "Wallet -
  Settings". Swagger UI at `/swagger-ui/index.html`, OpenAPI JSON at `/v3/api-docs`.
- **Admin-console only:** there is no worker login yet. Every endpoint is called by an ATW admin, and a withdrawal
  is always asked for by an admin **for** the worker.

Companion documents:

| Document | What it gives you |
|---|---|
| [docs/wallet-ui-guide.md](wallet-ui-guide.md) | The screens: what to show, which buttons to show to whom, how to handle each error |
| [postman/ATW-Wallet.postman_collection.json](../postman/ATW-Wallet.postman_collection.json) | One request for each of the 18 endpoints |
| [docs/attendance-api.md](attendance-api.md) §3.9, §4.7, §4.8 | The attendance correction preview (`balanceImpact`) and the new 422 on submit and approve |
| [docs/payroll-api.md](payroll-api.md) §3, §4 | Where Released, Pending and Held pay come from, and how a month is rounded |
| [FRONTEND_HANDOVER.md](../FRONTEND_HANDOVER.md) | The entry point: login, environments, conventions |

**Contents**

1. The money model in simple words (with a worked example)
2. Conventions: envelope, errors, pages, money, dates
3. Permissions
4. Endpoints (18)
5. Withdrawal statuses
6. The two-person rule
7. The order of the checks
8. Settings reference
9. Below zero, and attendance corrections (slice 3)
10. Error codes the UI can switch on
11. Not in v1 / later
12. Open questions and known limits

---

## 1. The money model in simple words

**The wallet keeps no copy of pay.** Every time a screen asks, the wallet reads the worker's pay from payroll. The
only things the wallet stores are the withdrawals, its own settings and (slice 3) the list of workers below zero.

| Figure | Field | What it is |
|---|---|---|
| Released | `released` | Pay credited to the worker: payroll's `RELEASED` credits. Each payroll month is rounded the way the pay slip rounds it, so Released = the sum of the worker's pay slips' `totalReleasedNet`. |
| Pending | `pending` | Salary pay waiting for its month's release or the worker's exit: payroll's `PENDING` credits. Not withdrawable yet. |
| Trial pay | `trialPay` | Unpaid trial pay waiting for the trial's outcome: payroll's `HELD` credits. Paid only if the trial passes. Not withdrawable yet. |
| On the way | `onTheWay` | The withdrawals asked for or being processed (`REQUESTED`, `PROCESSING`). |
| Withdrawn | `withdrawn` | The withdrawals paid (`PAID`), charges included. |
| **Available** | `available` | **Released − On the way − Withdrawn.** What can be withdrawn now. |

Rules that follow from this:

- **Forfeited trial pay never counts** anywhere in the wallet.
- When payroll releases pay (a month's release, the worker's exit, a trial passed), it moves from Pending or Trial
  pay into Released, and Available grows by itself. The wallet does nothing for it.
- **Available can be below zero.** This happens when payroll takes back pay that was already released after some of
  it was withdrawn (§9). Then `belowZero` is `true` and every new withdrawal is refused with 422
  `INSUFFICIENT_BALANCE` until new pay covers the gap.
- Paying a withdrawal does not change Available: its amount only moves from On the way to Withdrawn.
- A withdrawal that is **failed, returned, rejected or cancelled gives its whole amount back** to Available, the
  charge included.
- A worker has **at most one open withdrawal** (`REQUESTED` or `PROCESSING`) at a time.
- A soft-deleted worker keeps their wallet and can still be paid. Only an id that was never a worker gives 404.

### Worked example

The settings in this example: a minimum of ₹100.00, 4 free withdrawals a month, then a charge of ₹10.00 for each
extra withdrawal. (The starting values on a new database are ₹1.00, 4 and ₹0.00: §8.)

Ramesh Kumar, 30 Dec 2026:

1. Payroll has released ₹5,350.50 of his pay. ₹1,200.00 of his December Salary is Pending. He has no trial pay.
2. One withdrawal of ₹2,000.00 is paid (Withdrawn). Another of ₹1,000.00 is asked for and waits for finance (On the
   way).
   **Available = 5,350.50 − 1,000.00 − 2,000.00 = ₹2,350.50.**
3. While the ₹1,000.00 one is open, a new withdrawal is refused: 409 `WITHDRAWAL_ALREADY_OPEN`.
4. Finance takes the ₹1,000.00 one to the bank and marks it paid. On the way is ₹0.00, Withdrawn is ₹3,000.00, and
   Available is still ₹2,350.50.
5. This month he already has 4 withdrawals that count (requested, processing or paid; the ₹1,000.00 one is one of
   them). The admin asks for ₹1,500.00. It is his 5th this month, so the ₹10.00 charge applies: **the bank sends
   ₹1,490.00, and ₹1,500.00 leaves Available.** Available = ₹850.50. On the way = ₹1,500.00.
6. An admin correction of his attendance that would take back ₹1,000.00 of released pay is **refused** (422
   `CORRECTION_MAKES_BALANCE_NEGATIVE`): Available would be −₹149.50. A correction that takes back ₹500.00 is
   allowed: Available becomes ₹350.50.
7. An **automatic** payroll posting that takes back ₹1,000.00 of released pay (for example arrears for a late
   government notice) is not refused. Available becomes −₹149.50, `belowZero` is `true`, he appears on "Workers
   below zero", and no new withdrawal can be asked for.
8. Finance rejects the ₹1,500.00 withdrawal. The whole ₹1,500.00 comes back: Available = ₹1,350.50. He leaves the
   below-zero list the next time it is read.
9. When December is released, his ₹1,200.00 of Salary moves from Pending to Released, and Available grows with it.

The amounts above are worked out by hand to explain the model. The screens must show the server's figures and never
compute them: each month is rounded separately, so a sum done in the browser can be a paisa off.

---

## 2. Conventions: envelope, errors, pages, money, dates

These are the backend's usual rules (the same as `docs/payroll-api.md` §1).

- **Envelope.** Success: `{ "success": true, "data": ... }`. Failure: `{ "success": false, "error": { "code",
  "message", "fieldErrors": [ { "field", "message" } ], "timestamp", "traceId" } }`. `fieldErrors` is present only
  when a field is to blame.
- **Null fields are left out** of every response. For example `utr` is missing until a withdrawal is paid, and
  `openWithdrawal` is missing when there is none. Treat a missing field as null.
- **Pages** come back as `{ content, page, size, totalElements, totalPages, first, last }`. Query parameters:
  `page` (from 0), `size` (default 100, at most 500), `sort=field,asc` or `sort=field,desc`. A sort field that is
  not allowed gives 400 `VALIDATION_ERROR` "Cannot sort by 'x'. Allowed fields: ...". A page that starts too far in
  (page × size above 2,147,483,647) gives 400 "The page number is too large for this page size."
- **Money.** Every wallet amount is a JSON number in rupees with 2 decimals. The one exception is an Earnings line's
  `netAmount`, which has 6 decimals, as payroll stores it. Show amounts as ₹1,234.50 (Indian grouping, 2 decimals).
  Never add, subtract or round amounts in the browser.
- **Amounts you send** (`amount`, a setting's `value`) are JSON numbers with at most 2 decimals.
- **Dates and times.** Dates are `yyyy-MM-dd`, months `yyyy-MM`, times ISO-8601 instants in UTC (for example
  `2026-12-30T05:10:00Z`). Show them in India time (IST). "This month" for free withdrawals is the **India**
  calendar month, and every "today" is India time.
- **Optimistic version.** Every withdrawal has a `version`. Every action on a withdrawal sends back the `version`
  the screen shows. If someone else changed it since, the answer is 409 `CONFLICT` "This withdrawal was changed by
  someone else. Refresh and try again."
- **Server texts are the UI copy.** The messages name amounts and dates (for example "The minimum withdrawal is
  ₹100.00. Enter ₹100.00 or more."). Show them as sent.
- **Errors produced before any wallet code runs** (`UNAUTHENTICATED` 401, `SESSION_REVOKED` 401, `ACCESS_DENIED`
  403, `MUST_CHANGE_PASSWORD` 403, `NOT_FOUND` 404 for a wrong path, `METHOD_NOT_ALLOWED` 405,
  `UNSUPPORTED_MEDIA_TYPE` 415, `INTERNAL_ERROR` 500) can come from every endpoint. They are listed once in
  `docs/payroll-api.md` §1 and not repeated below.

---

## 3. Permissions

| Code | Lets the admin | Endpoints |
|---|---|---|
| `wallet.view` | See wallets, Earnings, withdrawals, the settings and the below-zero list | The 8 `GET` endpoints |
| `wallet.withdraw` | Ask for a withdrawal for a worker (preview and request), and cancel a requested one | quote, request, cancel |
| `wallet.payout` | The finance steps: take to the bank, mark paid, failed or returned, reject | processing, paid, failed, returned, reject |
| `workers.view_bank_details` (existing) | See the bank details of a withdrawal in full | `GET /withdrawals/{id}` and the answer of every action. Without it they are masked (§4.7) |
| Super Admin (no code) | Change the wallet settings | `POST /settings`, `DELETE /settings/{id}` |

- The three `wallet.*` codes come with `V99` and are **granted to no role**. A Super Admin passes every check and
  can grant them in Roles.
- `wallet.withdraw` and `wallet.payout` don't include `wallet.view`. An admin who asks for withdrawals or pays them
  needs `wallet.view` too, to see the wallet and the queue. Grant them together **(recommendation)**.
- The settings changes check for a Super Admin (`@authz.isSuperAdmin()`); no permission code grants them.
- On top of the permissions, the **two-person rule** (§6) stops the admin who asked for a withdrawal from taking it
  further.

---

## 4. Endpoints (18)

| # | Method and path | Permission | What it does |
|---|---|---|---|
| W-1 | `GET /workers/{workerId}` | `wallet.view` | The worker's wallet: the figures, the open withdrawal, this month, the bank status |
| W-2 | `GET /workers/{workerId}/earnings` | `wallet.view` | The worker's Earnings: payroll's credits, newest first |
| W-3 | `GET /workers/{workerId}/withdrawals` | `wallet.view` | The worker's withdrawals |
| W-4 | `POST /workers/{workerId}/withdrawals/quote` | `wallet.withdraw` | What a withdrawal would cost now. Saves nothing |
| W-5 | `POST /workers/{workerId}/withdrawals` | `wallet.withdraw` | Ask for a withdrawal for the worker (`REQUESTED`) |
| W-6 | `GET /withdrawals` | `wallet.view` | The finance queue: every worker's withdrawals, oldest first |
| W-7 | `GET /withdrawals/{withdrawalId}` | `wallet.view` | One withdrawal in full |
| W-8 | `POST /withdrawals/{withdrawalId}/processing` | `wallet.payout` | `REQUESTED` → `PROCESSING` (taken to the bank) |
| W-9 | `POST /withdrawals/{withdrawalId}/paid` | `wallet.payout` | `PROCESSING` → `PAID`, with the bank's UTR |
| W-10 | `POST /withdrawals/{withdrawalId}/failed` | `wallet.payout` | `PROCESSING` → `FAILED` |
| W-11 | `POST /withdrawals/{withdrawalId}/returned` | `wallet.payout` | `PAID` → `RETURNED` |
| W-12 | `POST /withdrawals/{withdrawalId}/reject` | `wallet.payout` | `REQUESTED` → `REJECTED` |
| W-13 | `POST /withdrawals/{withdrawalId}/cancel` | `wallet.withdraw` | `REQUESTED` → `CANCELLED` |
| W-14 | `GET /settings` | `wallet.view` | The settings in force, and the changes scheduled after |
| W-15 | `GET /settings/{key}/history` | `wallet.view` | One setting's whole history |
| W-16 | `POST /settings` | Super Admin | Schedule a change from a future date |
| W-17 | `DELETE /settings/{id}` | Super Admin | Cancel a change whose date is still ahead |
| W-18 | `GET /negative-balances` | `wallet.view` | The workers whose Available is below zero (slice 3) |

Every path is under `/api/v1/admin/wallet`. The W-numbers are only names for this document.

### 4.1 W-1 `GET /workers/{workerId}` — the worker's wallet

**Permission:** `wallet.view`. Path var `workerId`: the worker's id.

**Response:** `WalletSummaryResponse`. Every amount is in rupees with 2 decimals.

```jsonc
{ "success": true, "data": {
    "workerId": "3f6c1b2a-7d4e-4c8a-9b1f-2a3b4c5d6e7f",
    "available": 2350.50,        // released − onTheWay − withdrawn; can be below 0
    "released": 5350.50,
    "pending": 1200.00,
    "trialPay": 0.00,
    "onTheWay": 1000.00,
    "withdrawn": 2000.00,
    "belowZero": false,          // true when available < 0
    "openWithdrawal": {          // left out when there is none
      "id": "8b2d6f4e-1c3a-4e5b-9f7a-0d1e2f3a4b5c", "referenceNumber": "WDR0000012",
      "status": "REQUESTED", "amount": 1000.00, "requestedAt": "2026-12-30T05:10:00Z", "version": 0 },
    "thisMonth": {
      "freePerMonth": 4,         // the setting in force today
      "countedThisMonth": 1,     // this India month's REQUESTED, PROCESSING and PAID withdrawals
      "freeLeft": 3,             // never below 0
      "extraCharge": 10.00,      // the charge for each withdrawal after the free ones
      "minimumAmount": 100.00 },
    "bankAccount": {
      "hasBankAccount": true,    // bank details are saved for the worker
      "verified": true,          // a withdrawal can be paid to it (§7)
      "accountLast4": "7890" },  // left out when there is no account number
    "asOf": "2026-12-30T06:00:00Z" } }
```

| Field | Meaning |
|---|---|
| `available`, `released`, `pending`, `trialPay`, `onTheWay`, `withdrawn` | The figures of §1 |
| `belowZero` | `true` when `available` is below 0. No withdrawal can be asked for until new pay covers it |
| `openWithdrawal` | The worker's withdrawal that is `REQUESTED` or `PROCESSING`, with the `version` the next action sends. Left out when there is none |
| `thisMonth` | This India month's counted withdrawals, and the settings in force **today**. `freeLeft` = `freePerMonth` − `countedThisMonth`, never below 0. A failed, returned, rejected or cancelled withdrawal doesn't count |
| `bankAccount` | Whether the worker can be paid: saved, verified, with an account number, an IFSC code and the holder's name. Never the full number |
| `asOf` | When these figures were read |

**Slice 3:** opening a worker's wallet also keeps the below-zero list right: a worker found below zero who is not
listed yet is added with `lastSource` `WALLET_CHECK`, and a listed worker who is back at 0 or more is removed
(§4.10). Calling it again is safe.

| Code | HTTP | When |
|---|---|---|
| `VALIDATION_ERROR` | 400 | `workerId` is not a UUID ("Invalid value for parameter 'workerId'") |
| `RESOURCE_NOT_FOUND` | 404 | An id that was never a worker: "Worker not found" |
| `WALLET_SETTING_NOT_CONFIGURED` | 500 | A wallet setting has no value today, for example "No value for the wallet setting Minimum withdrawal on 30-Dec-2026." The data is broken; tell the backend team |

### 4.2 W-2 `GET /workers/{workerId}/earnings` — the Earnings list

**Permission:** `wallet.view`.

**Query parameters:**

| Parameter | Meaning |
|---|---|
| `payrollMonth` | Only the credits paid in this month, `yyyy-MM`. Left out: every month |
| `status` | Any of `HELD`, `PENDING`, `RELEASED` (repeat it, `status=HELD&status=PENDING`, or comma-separate it). Left out: all three. Another value is 400 "Unknown earnings status 'X'. Use HELD, PENDING or RELEASED." |
| `page`, `size` | As usual (default size 100) |
| `sort` | **Not allowed.** The order is fixed, newest first (credit date, then created time, then id). Any `sort` is 400 "Earnings are always shown newest first, so they can't be sorted." |

**Response:** `PageResponse<EarningLineResponse>`. Forfeited trial pay is never in it.

```jsonc
{ "success": true, "data": {
    "content": [
      { "creditId": "c1d2e3f4-...", "creditDate": "2026-12-05", "payrollMonth": "2026-12",
        "companyId": "2e3f4a5b-...", "companyName": "Sunrise Logistics",
        "creditType": "DAY", "status": "RELEASED", "netAmount": 612.903226,
        "releasedAt": "2026-12-05T13:02:11Z", "releaseKind": "AT_ONCE", "trial": false },
      { "creditId": "d2e3f4a5-...", "creditDate": "2026-12-04", "payrollMonth": "2026-12",
        "companyId": "7a8b9c0d-...", "companyName": "Green Valley Foods",
        "creditType": "SALARY_DAY", "status": "PENDING", "netAmount": 645.161290, "trial": false }
        // releasedAt and releaseKind are left out unless RELEASED
    ],
    "page": 0, "size": 100, "totalElements": 2, "totalPages": 1, "first": true, "last": true } }
```

| Field | Meaning |
|---|---|
| `creditDate` | The day worked; for a month-end adjustment, the last employed day of the month it adjusts |
| `payrollMonth` | The month the credit is paid in (its pay slip) |
| `companyName` | "Unknown company" when the company is deleted |
| `creditType` | A payroll credit type, for example `DAY`, `SALARY_DAY`, `OVERTIME`, `CORRECTION`, `MONTH_END_ADJUSTMENT`, `ROUNDING`. Payroll may add types: show an unknown one as it is |
| `status` | `HELD` (trial pay waiting for the trial's outcome), `PENDING` (Salary pay waiting for its release) or `RELEASED` (withdrawable) |
| `netAmount` | The credit's net, **6 decimals, either sign** (a correction can be below 0). A single credit is never rounded, so a month's lines need not add up to the month's rounded figure in the wallet |
| `releasedAt`, `releaseKind` | Only on `RELEASED`: when, and why (`AT_ONCE`, `MONTH_RELEASE`, `EXIT`) |
| `trial` | Whether the day is in the vacancy's trial window |

The `sort`, page and `status` checks run before the worker is looked up. Then an id that was never a worker is 404
"Worker not found". A malformed `payrollMonth` is 400 "Invalid value for parameter 'payrollMonth'".

### 4.3 W-3 `GET /workers/{workerId}/withdrawals` — the worker's withdrawals

**Permission:** `wallet.view`.

**Query parameters:** `status` (any of `REQUESTED`, `PROCESSING`, `PAID`, `FAILED`, `RETURNED`, `REJECTED`,
`CANCELLED`; left out: all; another value is 400 "Invalid value for parameter 'status'"), `page`, `size`, `sort`
(allowed: `requestedAt`, `amount`; default `requestedAt,desc`, newest first).

**Response:** `PageResponse<WithdrawalSummaryResponse>` (the row shape is in §4.6). A deleted worker's withdrawals
are listed too. 404 "Worker not found" for an id that was never a worker.

### 4.4 W-4 `POST /workers/{workerId}/withdrawals/quote` — preview a withdrawal

**Permission:** `wallet.withdraw`.

**Request:**

```json
{ "amount": 1500.00 }
```

`amount` is what leaves the worker's Available, in rupees: required, at least 0.01, at most 2 decimals and 12 digits
before the point. A bad amount is 400 `VALIDATION_ERROR` "Request validation failed" with a `fieldErrors` entry on
`amount`, before anything else is checked. A charge, if any, is taken **out of** the amount.

**Response:** `WithdrawalQuoteResponse`. Saves nothing.

```jsonc
{ "success": true, "data": {
    "workerId": "3f6c1b2a-7d4e-4c8a-9b1f-2a3b4c5d6e7f",
    "amount": 1500.00,          // what would leave Available, the charge included
    "chargeAmount": 10.00,      // 0.00 while free withdrawals are left this month
    "bankAmount": 1490.00,      // what the bank would send: amount − chargeAmount
    "available": 2350.50,       // Available now
    "availableAfter": 850.50,   // available − amount
    "monthSequence": 5,         // which withdrawal of this India month it would be, from 1
    "freePerMonth": 4,
    "freeLeft": 0,              // free withdrawals left this month before this one
    "chargeApplies": true,
    "minimumAmount": 100.00 } }
```

The quote runs **the same checks as the request, in the same order** (§7), so a refusal comes back with the same
code. It takes no lock: a request right after it can still differ if something changes in between (another
withdrawal, a cancel, a new month, or a setting that starts today).

| Code | HTTP | When |
|---|---|---|
| `VALIDATION_ERROR` | 400 | A bad `amount` (`fieldErrors`); a malformed `workerId` |
| `MALFORMED_REQUEST` | 400 | No body, or not valid JSON |
| `RESOURCE_NOT_FOUND` | 404 | "Worker not found" |
| `WITHDRAWAL_ALREADY_OPEN` | 409 | "This worker already has an open withdrawal, WDR0000012. A new one can be requested once that one is paid or closed." |
| `WALLET_SETTING_NOT_CONFIGURED` | 500 | A wallet setting has no value today |
| `BELOW_MINIMUM_WITHDRAWAL` | 422 | "The minimum withdrawal is ₹100.00. Enter ₹100.00 or more." |
| `INSUFFICIENT_BALANCE` | 422 | "Only ₹2,350.50 is available to withdraw. Enter ₹2,350.50 or less." When Available is 0 or below: "Nothing is available to withdraw: the available balance is −₹149.50." |
| `BANK_NOT_VERIFIED` | 422 | "This worker can't be paid yet: {what is missing}. Save and verify the worker's bank account first." (§7 lists the texts) |
| `AMOUNT_NOT_ENOUGH_FOR_CHARGE` | 422 | "After the ₹10.00 charge nothing is left to send. Withdraw more than ₹10.00." |

### 4.5 W-5 `POST /workers/{workerId}/withdrawals` — ask for a withdrawal

**Permission:** `wallet.withdraw`.

**Request:** the same body as the quote: `{ "amount": 1500.00 }`.

**Response:** `WithdrawalResponse` (§4.7), status `REQUESTED`, `version` 0. The signed-in admin is `requestedBy`.

What it does:
- Runs the checks of §7 under the worker's wallet lock, so two requests for one worker at the same moment run one
  after the other: the second gets 409 `WITHDRAWAL_ALREADY_OPEN`. A double tap saves one withdrawal.
- Freezes on the withdrawal: the amount, the charge, what the bank sends, which withdrawal of the month it is
  (`monthSequence`), the free count of the day (`freeCountAtRequest`), and a **copy of the bank account**. A later
  settings change or bank change never alters it.
- Gives it a reference number such as `WDR0000013`. Finance puts it in the bank remark.
- Sends no message to anyone (no SMS or email in v1).

Errors: as the quote (§4.4).

### 4.6 W-6 `GET /withdrawals` — the finance queue

**Permission:** `wallet.view`.

**Query parameters:**

| Parameter | Meaning |
|---|---|
| `status` | One or more of `REQUESTED`, `PROCESSING`, `PAID`, `FAILED`, `RETURNED`, `REJECTED`, `CANCELLED`. Left out: all |
| `workerId` | Only this worker's withdrawals |
| `requestedFrom`, `requestedTo` | Asked for on or after / on or before this **India** date, `yyyy-MM-dd`, both included. Each from 2000-01-01 to 9999-12-31: another date is 400 "requestedFrom must be between 2000-01-01 and 9999-12-31." `requestedFrom` after `requestedTo` is 400 "requestedFrom can't be after requestedTo." |
| `page`, `size` | As usual (default size 100) |
| `sort` | Allowed: `requestedAt`, `amount`. Default `requestedAt,asc`: **oldest first**, so the queue is worked in order |

**Response:** `PageResponse<WithdrawalSummaryResponse>`. A row shows only the last 4 characters of the account
number; open the withdrawal (W-7) for the rest.

```jsonc
{ "success": true, "data": {
    "content": [
      { "id": "8b2d6f4e-1c3a-4e5b-9f7a-0d1e2f3a4b5c", "referenceNumber": "WDR0000013",
        "workerId": "3f6c1b2a-7d4e-4c8a-9b1f-2a3b4c5d6e7f",
        "workerName": "Ramesh Kumar",        // "Deleted worker" for a deleted worker
        "workerCode": "WRK0000042",          // left out for a deleted worker
        "amount": 1500.00, "chargeAmount": 10.00, "bankAmount": 1490.00,
        "status": "REQUESTED", "requestedAt": "2026-12-30T05:10:00Z",
        "requestedBy": { "id": "5d6e7f80-...", "name": "Priya Sharma", "userType": "ADMIN" },
        "bankAccountLast4": "7890",
        "version": 0 }
        // utr, paidAt and closedAt are left out until they apply
    ],
    "page": 0, "size": 100, "totalElements": 1, "totalPages": 1, "first": true, "last": true } }
```

### 4.7 W-7 `GET /withdrawals/{withdrawalId}` — one withdrawal

**Permission:** `wallet.view`. 404 "Withdrawal not found" for an unknown id.

**Response:** `WithdrawalResponse`, the same shape every action answers with.

```jsonc
{ "success": true, "data": {
    "id": "8b2d6f4e-1c3a-4e5b-9f7a-0d1e2f3a4b5c",
    "referenceNumber": "WDR0000013",
    "workerId": "3f6c1b2a-7d4e-4c8a-9b1f-2a3b4c5d6e7f",
    "workerName": "Ramesh Kumar", "workerCode": "WRK0000042",
    "amount": 1500.00, "chargeAmount": 10.00, "bankAmount": 1490.00,   // pay exactly bankAmount
    "status": "PAID",
    "requestedAt": "2026-12-30T05:10:00Z",
    "requestedBy": { "id": "5d6e7f80-...", "name": "Priya Sharma", "userType": "ADMIN" },
    "bankAccountLast4": "7890",
    "utr": "SBIN426512345678",
    "paidAt": "2026-12-30T09:40:00Z",
    "version": 2,
    "monthSequence": 5,
    "freeCountAtRequest": 4,
    "requestedVia": "ADMIN",            // the only value in v1
    "payoutMethod": "MANUAL",           // the only value in v1: finance pays in the bank portal
    "bank": {                           // the copy taken when it was asked for
      "accountHolderName": "********umar",
      "bankName": "***************ndia",
      "accountNumber": "*******7890",
      "ifscCode": "SB*******34",
      "accountLast4": "7890",
      "unmasked": false },              // true: the four fields above are in full
    "processingBy": { "id": "6e7f8091-...", "name": "Arjun Mehta", "userType": "ADMIN" },
    "processingAt": "2026-12-30T08:15:00Z",
    "paidBy": { "id": "6e7f8091-...", "name": "Arjun Mehta", "userType": "ADMIN" } } }
    // closedAt, closedBy and closeReason are left out: it isn't failed, returned, rejected or cancelled
```

**Bank masking.** With `workers.view_bank_details` the `bank` block is in full (`"unmasked": true`; for example
`"accountHolderName": "Ramesh Kumar"`, `"bankName": "State Bank of India"`, `"accountNumber": "31234567890"`,
`"ifscCode": "SBIN0001234"`). Without it, the holder name, bank name and account number show only their last 4
characters, and the IFSC only its first 2 and last 2. `accountLast4` is never masked. The same rule applies to the
answer of every action. The lists (W-3, W-6) and the wallet (W-1) never carry the account number.

| Field | Meaning |
|---|---|
| `amount`, `chargeAmount`, `bankAmount` | Frozen at the request. `bankAmount` = `amount` − `chargeAmount`, always above 0 |
| `status` | §5 |
| `requestedBy`, `processingBy`, `paidBy`, `closedBy` | Who did each step (`{ id, name, userType }`). `closedBy` is who marked it failed or returned, or rejected or cancelled it |
| `processingAt`, `paidAt`, `closedAt` | When. `closedAt` is set for `FAILED`, `RETURNED`, `REJECTED`, `CANCELLED` |
| `utr` | The bank's reference, upper case, no spaces. Set once paid, and kept after `RETURNED` |
| `closeReason` | Why it failed, was returned, rejected or cancelled. A cancel may have none |
| `version` | Send it back with the next action |
| `monthSequence`, `freeCountAtRequest` | Which withdrawal of its India month it was, and the free withdrawals a month allowed on the request day |

### 4.8 W-8 to W-13 — the actions on a withdrawal

| # | Path (`POST /withdrawals/{withdrawalId}/...`) | Permission | From → to | Body |
|---|---|---|---|---|
| W-8 | `processing` | `wallet.payout` | `REQUESTED` → `PROCESSING` | `{ "version": 0 }` |
| W-9 | `paid` | `wallet.payout` | `PROCESSING` → `PAID` | `{ "version": 1, "utr": "SBIN426512345678" }` |
| W-10 | `failed` | `wallet.payout` | `PROCESSING` → `FAILED` | `{ "version": 1, "reason": "The bank says the account is closed" }` |
| W-11 | `returned` | `wallet.payout` | `PAID` → `RETURNED` | `{ "version": 2, "reason": "The bank sent the money back" }` |
| W-12 | `reject` | `wallet.payout` | `REQUESTED` → `REJECTED` | `{ "version": 0, "reason": "The worker asked to stop it" }` |
| W-13 | `cancel` | `wallet.withdraw` | `REQUESTED` → `CANCELLED` | `{ "version": 0, "reason": "Asked for by mistake" }` (`reason` optional) |

Every action answers 200 with the `WithdrawalResponse` (§4.7) as it now stands, with the new `version`.

What each one means:
- **processing:** finance has started paying it in the bank portal. From now on it **can't be cancelled**, so it is
  never paid twice.
- **paid:** the bank paid it. `utr` is the bank's reference: spaces are removed and letters made upper case, then it
  must be 6 to 30 letters or digits, and not recorded on another withdrawal.
- **failed:** the bank could not pay it. The whole amount, charge included, goes back to Available.
- **returned:** the bank sent the money back after it was paid. The whole amount goes back to Available. The UTR
  stays on the withdrawal.
- **reject:** finance refuses it before taking it to the bank. The whole amount goes back to Available.
- **cancel:** the request is withdrawn before finance takes it to the bank. Anyone with `wallet.withdraw` may cancel
  it, **the admin who asked for it included**. The whole amount goes back to Available.

**Body rules.** `version` is required (400 `VALIDATION_ERROR` without it). `reason` is required for failed,
returned and reject, optional for cancel; it is checked once trimmed: missing or blank is 422
`BUSINESS_RULE_VIOLATION` "Give a reason." and over 500 characters is 422 "A reason can have at most 500
characters.", each with a `fieldErrors` entry on `reason` (never a 400). A bad UTR is 422 "Enter the bank's
reference (UTR): 6 to 30 letters or digits." on the field `utr`.

The checks run in the order of §7.2. The errors:

| Code | HTTP | When |
|---|---|---|
| `VALIDATION_ERROR` | 400 | No `version`; a malformed `withdrawalId` |
| `MALFORMED_REQUEST` | 400 | No body, or not valid JSON |
| `BUSINESS_RULE_VIOLATION` | 422 | The `reason` or `utr` problems above (with `fieldErrors`); the wrong status: "Only a requested withdrawal can be taken to the bank. This one is Processing." / "Only a withdrawal that is being processed can be marked paid. This one is Requested." / "… can be marked failed. …" / "Only a paid withdrawal can be marked returned. …" / "Only a requested withdrawal can be rejected. …" / "Only a requested withdrawal can be cancelled. …" (the last word is the current status: Requested, Processing, Paid, Failed, Returned, Rejected or Cancelled) |
| `RESOURCE_NOT_FOUND` | 404 | "Withdrawal not found" |
| `CONFLICT` | 409 | A stale `version`: "This withdrawal was changed by someone else. Refresh and try again." |
| `SAME_ADMIN_NOT_ALLOWED` | 422 | Not on cancel. The admin who asked for it: "The admin who requested this withdrawal can't also mark this withdrawal paid. Another admin must do it." (§6) |
| `DUPLICATE_UTR` | 409 | paid only: "This UTR is already recorded on withdrawal WDR0000007.", with a `fieldErrors` entry on `utr` |

### 4.9 W-14 to W-17 — the wallet settings

There are three settings (§8). Each one follows the date, like a Payroll Setting: a change is scheduled from a
future date with a reason, and a withdrawal uses the values in force on the day it is requested (India time).

#### W-14 `GET /settings`

**Permission:** `wallet.view`. Query parameter `asOf` (optional, `yyyy-MM-dd`, default today in India).

**Response:** a list (not a page). For each setting in screen order (Minimum withdrawal, Free withdrawals per month,
Charge per extra withdrawal): the value in force on `asOf` with `inForce: true`, then the changes scheduled after
that date, nearest first, with `upcoming: true`.

```jsonc
{ "success": true, "data": [
    { "id": "1a2b3c4d-...", "key": "MIN_WITHDRAWAL_AMOUNT", "label": "Minimum withdrawal", "unit": "RUPEES",
      "value": 1.00, "displayValue": "₹1.00", "effectiveFrom": "2026-01-01", "status": "ACTIVE",
      "reason": "Starting value (wallet v1 plan §6): no real minimum until an admin sets one",
      "createdBy": { "name": "System", "userType": "SYSTEM" },   // no id for the starting values
      "createdAt": "2026-12-30T04:00:00Z",
      "inForce": true, "upcoming": false,
      "usedFor": "The smallest amount an admin can withdraw for a worker at one time. The charge, when there is one, is taken out of this amount.",
      "limits": { "min": 0.01, "max": 100000.00, "wholeNumber": false } },
    { "id": "2b3c4d5e-...", "key": "MIN_WITHDRAWAL_AMOUNT", "label": "Minimum withdrawal", "unit": "RUPEES",
      "value": 100.00, "displayValue": "₹100.00", "effectiveFrom": "2027-02-01", "status": "ACTIVE",
      "reason": "Bank charges for small transfers",
      "createdBy": { "id": "9a8b7c6d-...", "name": "Super Admin", "userType": "ADMIN" },
      "createdAt": "2026-12-30T10:00:00Z",
      "inForce": false, "upcoming": true,
      "usedFor": "…", "limits": { "min": 0.01, "max": 100000.00, "wholeNumber": false } },
    { "id": "3c4d5e6f-...", "key": "FREE_WITHDRAWALS_PER_MONTH", "label": "Free withdrawals per month",
      "unit": "COUNT", "value": 4, "displayValue": "4", "effectiveFrom": "2026-01-01", "status": "ACTIVE",
      "inForce": true, "upcoming": false,
      "limits": { "min": 0, "max": 100, "wholeNumber": true } /* other fields as above */ },
    { "id": "4d5e6f70-...", "key": "EXTRA_WITHDRAWAL_CHARGE", "label": "Charge per extra withdrawal",
      "unit": "RUPEES", "value": 0.00, "displayValue": "₹0.00", "effectiveFrom": "2026-01-01", "status": "ACTIVE",
      "inForce": true, "upcoming": false,
      "limits": { "min": 0.00, "max": 10000.00, "wholeNumber": false } /* other fields as above */ }
] }
```

| Field | Meaning |
|---|---|
| `id` | Use it to cancel a future change (W-17) |
| `unit` | `RUPEES` (2 decimals) or `COUNT` (a whole number) |
| `value`, `displayValue` | The value, and how the screen prints it (`₹1,00,000.00`, `4`) |
| `status` | `ACTIVE`, or `CANCELLED` for a future change that was cancelled (history only) |
| `createdBy`, `createdAt`, `reason` | Who scheduled it, when, why ("System" for the starting values) |
| `cancelledBy`, `cancelledAt` | Only on a `CANCELLED` row |
| `inForce` | The value in force on the date asked for (the list's `asOf`; today for the history and after a change) |
| `upcoming` | A live change whose date is after that date |
| `usedFor` | What the setting is used for, in plain words: show it as help text |
| `limits` | The values a change can take, both ends allowed (`min`, `max`, `wholeNumber`) |

A malformed `asOf` is 400 "Invalid value for parameter 'asOf'".

#### W-15 `GET /settings/{key}/history`

**Permission:** `wallet.view`. Path var `key`: `MIN_WITHDRAWAL_AMOUNT`, `FREE_WITHDRAWALS_PER_MONTH` or
`EXTRA_WITHDRAWAL_CHARGE` (another value is 400 "Invalid value for parameter 'key'").

**Response:** every value the setting ever had or will have, newest date first, cancelled changes included (with
`cancelledBy` and `cancelledAt`). `inForce` and `upcoming` are as of today. Same row shape as W-14.

#### W-16 `POST /settings` — schedule a change

**Permission:** Super Admin only (403 `ACCESS_DENIED` for anyone else).

```json
{ "key": "MIN_WITHDRAWAL_AMOUNT", "value": 100.00, "effectiveFrom": "2027-02-01",
  "reason": "Bank charges for small transfers" }
```

| Field | Rules |
|---|---|
| `key` | Required (400 `VALIDATION_ERROR` without it) |
| `value` | A JSON number (text that is not a number is 400 `MALFORMED_REQUEST`). Minimum withdrawal: ₹0.01 to ₹1,00,000.00, at most 2 decimals. Free withdrawals per month: a whole number from 0 to 100. Charge per extra withdrawal: ₹0.00 to ₹10,000.00, at most 2 decimals. Not the value already in force on `effectiveFrom` |
| `effectiveFrom` | Tomorrow or later (India time). One change per setting and date: cancel the scheduled one first |
| `reason` | Required. At most 500 characters (over 500 is 400 `VALIDATION_ERROR`). Spaces are trimmed and runs of spaces made one |

**Response:** `WalletSettingChangeResponse`:

```jsonc
{ "success": true, "data": {
    "setting": { /* the new row, as in W-14, "upcoming": true */ },
    "message": "Minimum withdrawal changes to ₹100.00 from 01-Feb-2027. Until then the current value stays.",
    "warnings": [] } }
```

Show `message` as the toast. Until the date, the value in force stays, and a withdrawal always uses the values of
the day it is requested.

**Refused** with 422 `BUSINESS_RULE_VIOLATION` and one `fieldErrors` entry per problem. The reason, the date and
the value are checked together, and every problem comes back at once:
- `reason`: "Reason is required."
- `effectiveFrom`: "Pick a future date." (also when it is missing)
- `value`: "Enter a valid number." (missing); "Free withdrawals per month must be a whole number."; "Minimum
  withdrawal can have at most 2 decimals."; "Charge per extra withdrawal must be between ₹0.00 and ₹10,000.00."
  (the label and limits of the key)

With one problem the `message` is that problem's text; with more it is "The change has 2 problems. Fix them and try
again." When those pass, two more checks follow, one at a time:
- `effectiveFrom`: "A change from 01-Feb-2027 is already scheduled. Cancel it first."
- `value`: "That is already the value on 01-Feb-2027."

#### W-17 `DELETE /settings/{id}` — cancel a future change

**Permission:** Super Admin only. Path var `id`: the `id` of a row with `upcoming: true`.

**Response:** `WalletSettingChangeResponse` with the row now `CANCELLED`, `message` "Scheduled change cancelled.",
and `warnings`: one line for each later change of the same setting, "The later change from 01-Mar-2027 was
scheduled while this one was, so check that it still makes sense." Warnings never block. The cancelled row stays in
the history, and its date is free again.

| Code | HTTP | When |
|---|---|---|
| `RESOURCE_NOT_FOUND` | 404 | "Wallet setting change not found" |
| `BUSINESS_RULE_VIOLATION` | 422 | "This change was already cancelled."; a value already in force: "This value is in force since 01-Jan-2026. A value in force can't be cancelled; schedule a new change instead." |

### 4.10 W-18 `GET /negative-balances` — workers below zero (slice 3)

**Permission:** `wallet.view`.

**Query parameters:** `page`, `size` (default 100), `sort`: allowed `firstSeenAt` (the default, ascending: the
oldest problem first) and `updatedAt`. Any other sort field is 400 `VALIDATION_ERROR`.

**Response:** `PageResponse` of the workers whose Available is below zero.

```jsonc
{ "success": true, "data": {
    "content": [
      { "workerId": "3f6c1b2a-7d4e-4c8a-9b1f-2a3b4c5d6e7f",
        "workerCode": "WRK0000042",            // left out for a deleted worker
        "workerName": "Ramesh Kumar",          // "Deleted worker" for a deleted worker
        "available": -149.50,                  // 2 decimals, below 0
        "firstSeenAt": "2026-12-30T07:15:00Z", // when the worker was first found below zero
        "lastSource": "CORRECTION",            // what last took or found the worker below zero
        "updatedAt": "2026-12-30T07:15:00Z" }  // when the amount or the source last changed
    ],
    "page": 0, "size": 100, "totalElements": 1, "totalPages": 1, "first": true, "last": true } }
```

- **Every read first checks again** the balance of every listed worker. A worker whose Available is back to 0 or
  more drops off the list by itself, and the amounts shown are current. No button is needed to clear a row. A
  re-check keeps the row's `lastSource`.
- A worker who recovers and later falls below zero again gets a new `firstSeenAt`.
- `lastSource` says what last took the worker below zero, or found them there:

| `lastSource` | Meaning |
|---|---|
| a payroll credit type, such as `CORRECTION`, `MONTH_END_ADJUSTMENT` or `ROUNDING` | An automatic payroll posting (for example late-notice arrears, which are `CORRECTION` credits, or the Salary month-end adjustment) |
| `MONTH_RELEASE` | A month's release (a month whose total is below zero) |
| `EXIT_RELEASE` | Pay released at the worker's exit |
| `WALLET_CHECK` | Found below zero when the worker's wallet was opened (W-1), or when the list was read, without a posting having reported them |

Show an unknown value as it is. How a worker gets here is in §9.

---

## 5. Withdrawal statuses

```mermaid
stateDiagram-v2
    [*] --> REQUESTED : request (wallet.withdraw)
    REQUESTED --> PROCESSING : processing (wallet.payout)
    REQUESTED --> REJECTED : reject (wallet.payout)
    REQUESTED --> CANCELLED : cancel (wallet.withdraw)
    PROCESSING --> PAID : paid + UTR (wallet.payout)
    PROCESSING --> FAILED : failed (wallet.payout)
    PAID --> RETURNED : returned (wallet.payout)
```

The same as text:

```
REQUESTED  --> PROCESSING --> PAID --> RETURNED
    |              |
    |              +--> FAILED
    +--> REJECTED
    +--> CANCELLED
```

| Status | Label | Open | Takes the amount out of Available | Counts for this month's free withdrawals | Final |
|---|---|---|---|---|---|
| `REQUESTED` | Requested | yes | yes (On the way) | yes | no |
| `PROCESSING` | Processing | yes | yes (On the way) | yes | no |
| `PAID` | Paid | no | yes (Withdrawn) | yes | no: it can still be `RETURNED` |
| `FAILED` | Failed | no | no: the whole amount came back | no | yes |
| `RETURNED` | Returned | no | no: the whole amount came back | no | yes |
| `REJECTED` | Rejected | no | no: the whole amount came back | no | yes |
| `CANCELLED` | Cancelled | no | no: the whole amount came back | no | yes |

The labels are the ones the server uses in its messages ("This one is Processing.").

---

## 6. The two-person rule

**The admin who asked for a withdrawal can never take it further.** They can't take it to the bank, mark it paid,
failed or returned, or reject it. **This holds for a Super Admin too.** The answer is 422 `SAME_ADMIN_NOT_ALLOWED`:
"The admin who requested this withdrawal can't also {take this withdrawal to the bank / mark this withdrawal paid /
mark this withdrawal failed / mark this withdrawal returned / reject this withdrawal}. Another admin must do it."

- **The requester may cancel** their own request (while it is `REQUESTED`).
- The rule compares admins, not permissions: an admin who holds `wallet.payout` is still refused on a withdrawal
  they asked for.
- The database refuses it too, as a backstop.
- The screen can tell in advance: compare `requestedBy.id` with the signed-in admin's id (`GET
  /admin/account/me`), and disable those buttons with a short note (docs/wallet-ui-guide.md).

---

## 7. The order of the checks

### 7.1 A request (W-5) and a quote (W-4)

The first failure wins:

1. The body: a missing or bad `amount` → 400 `VALIDATION_ERROR` (field `amount`), even for an unknown worker.
2. The worker exists → 404 "Worker not found". A deleted worker can still withdraw.
3. No withdrawal is open (`REQUESTED` or `PROCESSING`) → 409 `WITHDRAWAL_ALREADY_OPEN`, naming it.
4. The wallet settings have a value today → 500 `WALLET_SETTING_NOT_CONFIGURED`.
5. The amount is at least the Minimum withdrawal → 422 `BELOW_MINIMUM_WITHDRAWAL`.
6. The amount is at most Available → 422 `INSUFFICIENT_BALANCE`, naming Available. When Available is 0 or below,
   every amount is refused.
7. The bank account can be paid → 422 `BANK_NOT_VERIFIED`, naming what is missing:
   - "This worker can't be paid yet: no bank account is saved for this worker. Save and verify the worker's bank
     account first."
   - "... the bank account is not verified yet. ..."
   - "... the bank account has no account number, IFSC code or account holder's name. ..." (only the missing ones,
     and ", and it is not verified yet" when it isn't)
8. The charge leaves something to send → 422 `AMOUNT_NOT_ENOUGH_FOR_CHARGE`.

**The charge.** The month's free withdrawals are counted in India time: this calendar month's `REQUESTED`,
`PROCESSING` and `PAID` withdrawals. While fewer than "Free withdrawals per month" are counted, the charge is ₹0.00.
After that, each withdrawal pays the "Charge per extra withdrawal", taken out of the amount: the bank sends amount −
charge, which must be more than ₹0.00. The minimum (step 5) is checked on the amount, the charge included.

### 7.2 An action (W-8 to W-13)

1. The body: no `version` → 400. Then the `reason` (failed, returned, reject; and its length on cancel) or the `utr`
   (paid) → 422 on its field.
2. The withdrawal exists → 404 "Withdrawal not found".
3. The `version` is current → 409 `CONFLICT`. A stale screen is told this first, before any other rule.
4. The status allows the action → 422 `BUSINESS_RULE_VIOLATION`.
5. The two-person rule (not on cancel) → 422 `SAME_ADMIN_NOT_ALLOWED`.
6. paid only: the UTR is not on another withdrawal → 409 `DUPLICATE_UTR`.

Two finance admins pressing the same button at once: the withdrawal is locked, so only one change happens; the
other gets 409 `CONFLICT` (its `version` is stale) and nothing else changes.

---

## 8. Settings reference

| Key | Label | Unit | Starting value (from 01-Jan-2026, `V99`) | A change can take | What it does |
|---|---|---|---|---|---|
| `MIN_WITHDRAWAL_AMOUNT` | Minimum withdrawal | `RUPEES` | ₹1.00 | ₹0.01 to ₹1,00,000.00, 2 decimals | The smallest amount of one withdrawal, the charge included |
| `FREE_WITHDRAWALS_PER_MONTH` | Free withdrawals per month | `COUNT` | 4 | 0 to 100, whole | How many withdrawals in one India calendar month have no charge. Requested, processing and paid ones count; cancelled, rejected, failed and returned ones don't |
| `EXTRA_WITHDRAWAL_CHARGE` | Charge per extra withdrawal | `RUPEES` | ₹0.00 | ₹0.00 to ₹10,000.00, 2 decimals | Taken out of each withdrawal after the month's free ones: the bank sends amount − charge |

- A change starts **tomorrow or later** (India time), needs a reason, and is **Super Admin only**.
- A change whose date is still ahead can be cancelled. A value in force can't: schedule a new change instead.
- A withdrawal uses the values in force on the day it is requested, and freezes them (§4.5).
- The upper limits only stop typos. They are not business rules, and they wait for the owner's confirmation (§12).
  Read them from each row's `limits`, never hard-code them.

---

## 9. Below zero, and attendance corrections (slice 3)

### 9.1 How a worker can go below zero

Available is Released − On the way − Withdrawn. If payroll takes back pay that is already **released** after some
of it was withdrawn or asked for, Available can drop below zero.

- **Automatic payroll postings are never blocked.** Late-notice arrears, the Salary month-end adjustment, releasing
  a month whose total is below zero, and an exit release may take Available below zero. The worker is then added to
  the below-zero list (W-18) with the posting's `lastSource`.
- **Opening the worker's wallet** (W-1) also adds or removes the worker on the list, so it stays right
  (`WALLET_CHECK`).
- While a worker is below zero, `belowZero` is `true` and every new withdrawal is refused (`INSUFFICIENT_BALANCE`).
  The gap closes when new pay is released, or when an open withdrawal is cancelled or rejected (its amount comes
  back).

### 9.2 Admin attendance corrections that would go below zero are blocked

An admin's attendance correction (`docs/attendance-api.md` §4.8) that would take the worker's Available below zero
is **refused**: 422 `CORRECTION_MAKES_BALANCE_NEGATIVE`, and **nothing is saved**.

- **When:** when the correction is posted to payroll. That is on the checker's approval (`POST
  /api/v1/admin/attendance/approvals/{approvalId}/approve`), and on the maker's submit (`POST
  /api/v1/admin/attendance/assignments/{assignmentId}/days/{date}/corrections`) when it approves itself. A submit
  that waits for a checker is not checked at that moment; its approval is.
- **Only released pay matters.** A Salary correction in a month not released yet (`PENDING`) or a correction of
  trial pay (`HELD`) is never blocked: it doesn't change Released.
- **A correction that raises pay is never blocked.**
- **A worker already below zero:** a correction that lowers pay further is blocked; one that raises it is allowed.
- **The message** names the amounts. For example: "This correction takes back ₹1,000.00 of pay the worker
  already has, and their available balance is ₹850.50, so it would go to −₹149.50. It can't be approved until the
  worker's available balance covers it (for example after more pay is released, or an open withdrawal is cancelled
  or rejected)." Show it as sent.
- **The order on approval:** the existing checks run first, including the fingerprint check (409 `CONFLICT` "The
  amounts changed since they were reviewed ..."). The balance check runs last, just before anything is saved, under
  the worker's wallet lock: a withdrawal can't slip in at the same moment.

### 9.3 The correction preview warns first: `balanceImpact`

Both correction previews (the maker's `POST .../corrections/preview` and the checker's `GET
.../approvals/{approvalId}/correction-preview`) have a new field, `balanceImpact`:

- **Left out (null)** when the correction does not lower the worker's Available: it changes no released pay, or
  it raises it, or (across months) it raises it as much as it lowers it.
- Otherwise:

```jsonc
"balanceImpact": {
  "availableNow": 850.50,     // what the worker can withdraw now (may already be below 0)
  "change": -1000.00,         // availableAfter − availableNow: below 0
  "availableAfter": -149.50,  // once the correction is posted
  "blocked": true,            // true: posting it would be refused with CORRECTION_MAKES_BALANCE_NEGATIVE
  "message": "This correction takes back ₹1,000.00 of pay the worker already has, and their available balance is ₹850.50, so it would go to −₹149.50. It can't be approved until the worker's available balance covers it (for example after more pay is released, or an open withdrawal is cancelled or rejected)."
}
```

When `blocked` is `false`, the message reads like "This correction takes back ₹500.00 of pay the worker already
has. Their available balance goes from ₹850.50 to ₹350.50."

- Numbers have 2 decimals. `change` covers released pay only, with each payroll month rounded the pay slip's way,
  so it can differ from the preview's `netChange` (6 decimals, all pay).
- **The preview never blocks;** it only warns. `blocked: false` with a `balanceImpact` means the correction lowers
  Available but leaves it at 0 or more.
- The preview reads the balance without a lock. The answer at approval time can differ (a withdrawal or a release in
  between).
- The `fingerprint` doesn't include `balanceImpact`. A change in the balance alone never makes the approval a 409;
  it can make it the 422 above.

Nothing else in the attendance API changes: the field is additive.

---

## 10. Error codes the UI can switch on

| Code | HTTP | Endpoints | What it means | What the screen does |
|---|---|---|---|---|
| `WITHDRAWAL_ALREADY_OPEN` | 409 | W-4, W-5 | The worker has a requested or processing withdrawal | Show the message; reload the wallet and show its `openWithdrawal` |
| `BELOW_MINIMUM_WITHDRAWAL` | 422 | W-4, W-5 | Amount below the Minimum withdrawal | Show it under the amount |
| `INSUFFICIENT_BALANCE` | 422 | W-4, W-5 | Amount above Available (or Available ≤ 0) | Show it under the amount; reload the wallet |
| `BANK_NOT_VERIFIED` | 422 | W-4, W-5 | The bank account can't be paid | Show it; link to the worker's bank details |
| `AMOUNT_NOT_ENOUGH_FOR_CHARGE` | 422 | W-4, W-5 | The charge would leave nothing to send | Show it under the amount |
| `WALLET_SETTING_NOT_CONFIGURED` | 500 | W-1, W-4, W-5 | A setting has no value today: broken data | Show the message and "Tell the backend team" |
| `SAME_ADMIN_NOT_ALLOWED` | 422 | W-8 to W-12 | The two-person rule | Show it; another admin must do the step |
| `DUPLICATE_UTR` | 409 | W-9 | The UTR is on another withdrawal | Show it under the UTR field (`fieldErrors`) |
| `CONFLICT` | 409 | W-8 to W-13 | A stale `version` | Show it, reload the withdrawal, let the admin try again |
| `BUSINESS_RULE_VIOLATION` | 422 | W-8 to W-13, W-16, W-17 | Wrong status; a `reason` or `utr` problem; a settings rule | Put `fieldErrors` under their fields; show `message` |
| `VALIDATION_ERROR` | 400 | all | A bad parameter, sort, page or body field | A bug in the screen: fix the request |
| `MALFORMED_REQUEST` | 400 | the `POST`s | No body or bad JSON | A bug in the screen |
| `RESOURCE_NOT_FOUND` | 404 | all with an id | "Worker not found", "Withdrawal not found", "Wallet setting change not found" | Show it; go back to the list |
| `ACCESS_DENIED` | 403 | all | A missing permission, or not a Super Admin on W-16 / W-17 | Hide the action (§3) |
| `CORRECTION_MAKES_BALANCE_NEGATIVE` | 422 | attendance correction approve, and a self-approving submit | The correction would take Available below zero | Show the message; nothing was saved; approve later |

---

## 11. Not in v1 / later

None of these exist. Build nothing for them: no button, menu item or placeholder.

| Item | Status |
|---|---|
| Worker app endpoints (the worker sees their own wallet and asks for a withdrawal) | Later. Today an admin asks for every withdrawal (`requestedVia` is always `ADMIN`) |
| A payout provider (automatic bank transfers) | Later. Today finance pays by hand in the bank portal (`payoutMethod` is always `MANUAL`) |
| SMS or email on a withdrawal | Later. No message is sent on any status change |
| A bulk bank file for many withdrawals | Later. Finance pays one withdrawal at a time |
| Withdrawal limits and holds (daily or monthly caps, fraud holds) | Later |
| Uniform charges from the wallet | Later. The uniform module's paid orders (`PENDING_WALLET_DEBIT` rows) are **not** read by the wallet in v1, so they don't lower Available (docs/uniform-module-guide.md) |
| Partner wallets; Bonus, EL and gratuity fund balances | Later |

---

## 12. Open questions and known limits

**Open questions (for the owner, not the frontend):**
- **The settings' typo-guard limits** (Minimum withdrawal ₹0.01 to ₹1,00,000.00; Free withdrawals per month 0 to
  100; Charge per extra withdrawal ₹0.00 to ₹10,000.00) wait for the owner's confirmation. Changing them is a small
  backend code change, with no migration and no API change: the screen reads them from `limits`.

**Known limits:**
- The quote takes no lock. The request after it can differ when something changes in between.
- A `payrollMonth` filter on the Earnings with a year after 9999 can answer 409 instead of 400.
- `GET /workers/{workerId}` and `GET /negative-balances` can write: they keep the below-zero list right (§9.1).
  Calling them again is safe.
