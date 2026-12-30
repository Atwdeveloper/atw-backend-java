# Uniform / Dress-Order Module — Full Guide

A from-scratch walkthrough of the `uniform` module: what it does, its full database schema (with example
data), every business rule explained in plain language, the backend request flow, security, concurrency,
what was reused vs. built new, and what's intentionally not done yet.

Audience: engineers on this team who need to understand or maintain this module, not just call its API.
(For the HTTP contract itself — paths, request/response JSON — see the Swagger UI at `/swagger-ui.html`.)

---

## 1. What problem this module solves

ATW workers wear a uniform. ATW wants to:
- Give every worker a **small number of free uniform pieces per year** (e.g. 2), but only **after they've
  worked a minimum number of days** (e.g. 7 days) — like a loyalty/probation unlock.
- Let them **buy extra pieces beyond the free quota**, priced by ATW admin (not the company, not a vendor).
- Track every order through a clear pipeline: **Ordered → Approved → Dispatched → Received** (or
  **Cancelled**).
- Record paid orders as a "Uniform" transaction so money history shows them (the worker wallet, v1, doesn't
  take uniform charges yet, so this is a stub for now — see §8).

There is **no worker login/app** anywhere in this backend yet — every controller is admin-only. So this
entire module is **admin-proxied**: an ATW admin places the order *on behalf of* the worker, and later
records "yes, they received it." The service layer is written so that when a worker app exists later, the
exact same service methods can be reused — only new controllers are needed.

---

## 2. Package layout

```
in.anytimework.atwbackend.uniform
├── domain/        → Entities (JPA) + Repositories (query methods)
├── application/    → Services (business logic) + internal DTOs ("views")
└── api/admin/      → REST Controllers + request/response DTOs
```

Same 3-layer shape as every other module (`vacancy`, `payroll`, `kyc`...):
- `domain` ≈ Eloquent models + raw queries
- `application` ≈ service classes — business-rule logic lives here
- `api` ≈ controllers + Form Requests + API Resources, combined

---

## 3. Database schema

7 new tables, created by 3 migrations (`V59`, `V60`, `V61`), plus `V62` which only inserts permission rows.
Every table also has the standard audit columns every table in this codebase has — `created_at`,
`updated_at`, `created_by`, `updated_by`, `version` (omitted below for brevity). `version` is used for
**optimistic locking**: if two updates race on the same row, the second save fails instead of silently
overwriting.

### 3.1 `dress_type` — the category list

| Column | Type | Meaning |
|---|---|---|
| `id` | UUID | primary key |
| `name` | varchar(100), **unique** | "Shirt", "Trousers", "Cap" |
| `status` | ACTIVE / INACTIVE | can be hidden from the catalog without deleting |

**Example data** (seeded by the migration itself):

| id | name | status |
|---|---|---|
| `dt-shirt` | Shirt | ACTIVE |
| `dt-trouser` | Trousers | ACTIVE |
| `dt-cap` | Cap | ACTIVE |

### 3.2 `uniform_item` — the actual priced catalog

| Column | Type | Meaning |
|---|---|---|
| `id` | UUID | primary key |
| `name` | varchar(150) | "Half-Sleeve Shirt – Blue" |
| `dress_type_id` | UUID (FK → `dress_type.id`, `ON DELETE RESTRICT`) | which category this belongs to |
| `price` | NUMERIC(10,2), `CHECK > 0` | ATW admin's price for this piece |
| `status` | ACTIVE / INACTIVE | inactive = can't be ordered anymore |

`name` is unique **within its `dress_type`**, not globally — so "Standard" can exist as both a Shirt item
and a Cap item, but not twice under Shirt.

**Example data:**

| id | name | dress_type_id | price | status |
|---|---|---|---|---|
| `ui-1` | Half-Sleeve Shirt – Blue | dt-shirt | 300.00 | ACTIVE |
| `ui-2` | Full-Sleeve Shirt – Blue | dt-shirt | 350.00 | ACTIVE |
| `ui-3` | Formal Trouser – Black | dt-trouser | 400.00 | ACTIVE |
| `ui-4` | ATW Cap | dt-cap | 100.00 | ACTIVE |

### 3.3 `uniform_setting` — the admin-adjustable numbers

The "7 days" and "2 free units" rules, editable without a code deploy. Versioned by date, never overwritten
in place (the same idea as Payroll Settings, `payroll_setting`).

| Column | Type | Meaning |
|---|---|---|
| `setting_type` | `MIN_DAYS_WORKED_FOR_FIRST_FREE` or `FREE_UNITS_PER_YEAR` | which rule this row is |
| `setting_value` | INTEGER, `CHECK > 0` | the number |
| `effective_from` | DATE | when this value starts applying |
| `status` | ACTIVE / INACTIVE | |

**Example data (what's actually seeded today):**

| setting_type | setting_value | effective_from | status |
|---|---|---|---|
| MIN_DAYS_WORKED_FOR_FIRST_FREE | 7 | 2026-01-01 | ACTIVE |
| FREE_UNITS_PER_YEAR | 2 | 2026-01-01 | ACTIVE |

**Why effective-dated instead of just updating the number?** If admin changes "7 days" to "10 days"
starting 2027-01-01, the old row flips to INACTIVE and a new row is inserted (10 days, effective
2027-01-01, ACTIVE) — history is preserved, and "what was the rule on this past date?" stays answerable. A
database-enforced partial unique index prevents two *ACTIVE* rows for the same `setting_type` sharing an
`effective_from` date.

### 3.4 `worker_uniform_entitlement` — one row per worker, the lock anchor

| Column | Type | Meaning |
|---|---|---|
| `worker_id` | UUID (FK → `worker.id`), **unique** | one row per worker, ever |
| `first_eligible_at` | TIMESTAMPTZ, nullable | the exact moment this worker crossed the days-worked threshold — set **once**, never changed again |

Doesn't exist for a worker until their first order attempt or eligibility check (created lazily).

**Example data** — Ramesh crossed 7 days worked on 15 June 2026; Suresh hasn't yet:

| worker_id | first_eligible_at |
|---|---|
| `worker-ramesh` | 2026-06-15T09:12:00Z |
| `worker-suresh` | `NULL` |

### 3.5 `uniform_order` — the order header

| Column | Meaning |
|---|---|
| `worker_id` | who it's for |
| `status` | `ORDERED` / `APPROVED` / `DISPATCHED` / `RECEIVED` / `CANCELLED` |
| `total_amount` | sum of the **paid** lines only — also doubles as "is this paid?" (`total_amount > 0`), no separate boolean |
| `ordered_at`, `placed_by_admin_id` | who placed it and when |
| `approved_by_admin_id` / `approved_at` | who approved it and when |
| `dispatched_by_admin_id` / `dispatched_at` | " |
| `received_recorded_by_admin_id` / `received_at` | who recorded the worker confirmed receipt |
| `cancelled_by_admin_id` / `cancelled_at` / `cancellation_reason` | if cancelled |

**Example data** — Suresh orders 5 shirts with 2 free units remaining:

| id | worker_id | status | total_amount | ordered_at |
|---|---|---|---|---|
| `order-1` | worker-suresh | ORDERED | 900.00 | 2026-06-20T10:00:00Z |

(900.00 = 3 paid shirts × 300.00 — see the split example in §3.6.)

### 3.6 `uniform_order_item` — line items (the interesting one)

| Column | Meaning |
|---|---|
| `order_id` | FK → `uniform_order` (`ON DELETE CASCADE`) |
| `uniform_item_id` | FK → `uniform_item` (`ON DELETE RESTRICT`) — which catalog row this was |
| `item_name_snapshot`, `dress_type_name_snapshot` | name **copied at order time** |
| `size` | free text, e.g. "L", "42", "9" — not an enum, since dress types use different size vocabularies |
| `quantity` | how many |
| `is_free` | true/false |
| `unit_price_snapshot` | price copied at order time |
| `line_total` | `0` if free, else `unit_price_snapshot × quantity` |

**Why snapshot columns?** If admin later renames or reprices a catalog item, an already-placed order must
still show what was actually ordered and paid — not today's catalog. Name and price are copied onto the
line at order time and never updated again, even if the catalog changes afterward (like an invoice that
doesn't change after you've paid, even if the product's price goes up next week).

**Why can one requested line become two database rows?** Suresh asked for "5 Half-Sleeve Shirts, size L"
in one request, with 2 free units left. A single row can't be "half free," so it splits into two:

**Example data for `order-1`:**

| id | order_id | item_name_snapshot | size | quantity | is_free | unit_price_snapshot | line_total |
|---|---|---|---|---|---|---|---|
| `item-1a` | order-1 | Half-Sleeve Shirt – Blue | L | 2 | **true** | 300.00 | 0.00 |
| `item-1b` | order-1 | Half-Sleeve Shirt – Blue | L | 3 | **false** | 300.00 | 900.00 |

Order total = 900.00 (only the paid row counts).

### 3.7 `uniform_order_status_history` — the audit trail

Same pattern as `vacancy_status_history`. Every transition appends one row — nothing is ever updated or
deleted.

| Column | Meaning |
|---|---|
| `order_id` | which order |
| `from_status` → `to_status` | e.g. `ORDERED` → `APPROVED` |
| `reason` | only meaningful for cancellations |
| `changed_by_admin_id` + `changed_by_admin_email` | both stored — the id for a live link, the email as a snapshot so the record still reads correctly even if that admin account is later deleted |

**Example data for `order-1`'s full lifecycle:**

| from_status | to_status | reason | changed_by_admin_email | created_at |
|---|---|---|---|---|
| NULL | ORDERED | NULL | admin@anytimework.in | 2026-06-20T10:00:00Z |
| ORDERED | APPROVED | NULL | admin@anytimework.in | 2026-06-20T11:00:00Z |
| APPROVED | DISPATCHED | NULL | admin@anytimework.in | 2026-06-21T09:00:00Z |
| DISPATCHED | RECEIVED | NULL | admin@anytimework.in | 2026-06-25T15:00:00Z |

### 3.8 `uniform_order_payment` — the wallet stub (temporary, important)

**The worker wallet (v1, `docs/wallet-api.md`) doesn't read this table yet**, so a uniform charge doesn't lower
what the worker can withdraw. (Payroll's side is connected: its old `PENDING_WALLET_CREDIT` status is gone since
payroll step 1i, and wallet v1 reads payroll's `RELEASED` credits.) Rather than invent fake money movement, this
table just **records what a real wallet transaction should eventually do**:

| Column | Meaning |
|---|---|
| `order_id` | FK, **unique** — only exists if the order is paid |
| `amount` | how much |
| `transaction_type` | always `'UNIFORM'` — ready to match a wallet transaction-type label later |
| `status` | `PENDING_WALLET_DEBIT` → `REFUND_PENDING` → `REFUNDED` |
| `wallet_transaction_id` | nullable, **no foreign key** (wallet v1 has no transaction table to point at) — reserved so a later wallet phase can fill it in without an `ALTER TABLE` |

**Example data for `order-1` (paid ₹900):**

| order_id | amount | transaction_type | status |
|---|---|---|---|
| order-1 | 900.00 | UNIFORM | PENDING_WALLET_DEBIT |

If `order-1` is later cancelled, this row's `status` flips to `REFUND_PENDING` (see §4.6). **No money
actually moves anywhere today** — a human or a later wallet phase is expected to look at every
`PENDING_WALLET_DEBIT` / `REFUND_PENDING` row and perform the real transaction.

### Entity-relationship picture

```
worker (existing table)
  │
  ├── worker_uniform_entitlement (1-to-1, one row per worker)
  │
  └── uniform_order (1-to-many: a worker has many orders)
        │
        ├── uniform_order_item (1-to-many: an order has many lines)
        │     └── uniform_item (many lines reference one catalog item)
        │           └── dress_type (many items belong to one dress type)
        │
        ├── uniform_order_status_history (1-to-many: an order has many history rows)
        │
        └── uniform_order_payment (1-to-1, only if paid)

uniform_setting — standalone, not linked to anything, just global admin-tunable numbers
```

---

## 4. Business logic, situation by situation

### 4.1 "How many days has this worker worked?"

Computed **live**, never stored as a running counter:
1. Ask the `vacancy` module: all `vacancy_application` ids for this worker (a worker can hold multiple
   concurrent assignments across different companies).
2. Ask the `attendance` module: across those assignment ids, count the **distinct calendar days** marked
   `PRESENT`.

**Why distinct days, across ALL assignments, not per-assignment?** `attendance` doesn't even store a
`worker_id` — only `vacancy_application_id`. If a worker holds 2 jobs at once, they shouldn't need "7 days"
separately on each job before unlocking a benefit that's framed as theirs, not the job's. So it's: total
unique days worked, lifetime, across every assignment ever held.

### 4.2 "Has this worker unlocked their first free uniform?"

Every time eligibility is checked (or an order is placed):
1. Lock this worker's `worker_uniform_entitlement` row (see §6).
2. If `first_eligible_at` is still NULL, recompute days worked. If `daysWorked >= 7` (today's setting
   value), **set `first_eligible_at = now()` and save it, permanently.**
3. If already set, do nothing — it never gets recalculated or un-set.

This runs as a side effect of just **checking eligibility** (a GET request), not only when placing an
order — in this admin-proxied phase, there's no worker app to notice the unlock another way, so an admin
viewing the progress screen is the realistic moment this gets detected.

### ⚠️ A behavior worth double-checking against intent

**The free-quota (2 units/year) is usable from a worker's very first order — it does NOT require
`first_eligible_at` to be set first.** The "7 days worked" rule only controls *when the unlock moment gets
recorded*; it does not gate whether the yearly free quota can be spent.

Concretely: a worker who's worked only 2 days (below the 7-day threshold) can still have free units spent
for them in `placeOrder` — the code never checks `first_eligible_at` before granting free units. This
matches the originally-approved implementation plan's own pseudocode (the unlock-check and the
free-quota-consumption are two independent things in it), but "free uniform *after* 7 days worked" is also
a reasonable reading the other way. If the quota should be gated behind the unlock too, it's a one-line
change in `UniformOrderService.placeOrder` (check `entitlement.isFirstEligibleSet()` before computing
`remainingFree`).

### 4.3 "How much free quota does this worker have left this year?"

Also computed **live**, never cached:

```
usedThisYear = SUM(quantity) from uniform_order_item
               WHERE is_free = true
               AND order status <> CANCELLED
               AND order's ordered_at falls in this calendar year (IST)
remaining = max(0, FREE_UNITS_PER_YEAR setting - usedThisYear)
```

**Why live, not a stored counter?** Because then **cancelling a free order automatically gives the quota
back** — no separate "refund the quota" code needed. The moment a cancelled order's status flips, its
items simply stop being counted by this sum.

**Year boundary = IST (Indian Standard Time), not UTC** — computed via the application's injected IST
clock, regression-tested directly. (The original plan document still literally says "computed in UTC"; that
line was never corrected, but the actual code is right.)

### 4.4 Placing an order — full worked example

Request: "Order 5 Half-Sleeve Shirts, size L, for Suresh." Suresh has used 0 of his 2 free units this year.

1. Check Suresh is `ACTIVE` (not suspended/blacklisted) → yes.
2. Lock his entitlement row.
3. Check/update the days-worked unlock (independent of what follows).
4. Compute remaining free quota → `2 - 0 = 2`.
5. Loop through requested lines (one here, quantity 5):
   - Look up "Half-Sleeve Shirt – Blue" → must exist and be `ACTIVE`, else reject the whole order.
   - `freeQuantity = min(5, 2) = 2`
   - `paidQuantity = 5 - 2 = 3`
   - `remainingFree` becomes `0` (consumed, affects any further lines in the same order)
   - Paid amount for this line = `3 × 300.00 = 900.00`
6. Save the order header: `status = ORDERED`, `total_amount = 900.00`.
7. Save two line rows (free row qty 2, paid row qty 3) — see §3.6's table.
8. Save one status-history row: `NULL → ORDERED`.
9. Since `total_amount > 0`, create a `uniform_order_payment` row: `amount = 900.00`,
   `status = PENDING_WALLET_DEBIT`.

If instead only 1 shirt had been ordered, it would be **entirely free** (1 row, `is_free = true`), and
**no payment row at all would be created** — payment rows only ever exist for orders with a paid portion.

**Rejected cases** (the order is never created; a clear error is returned instead):
- Worker isn't `ACTIVE` → "Cannot place a uniform order for a worker who is not ACTIVE."
- Line list is empty → "An order must contain at least one line item."
- Quantity is 0 or missing → "Line item quantity must be greater than zero."
- `uniformItemId` doesn't exist → "Uniform catalog item not found."
- Catalog item exists but is `INACTIVE` → "Catalog item '...' is not currently available to order."

### 4.5 The lifecycle — what each status means and who can do what

```
ORDERED --approve--> APPROVED --dispatch--> DISPATCHED --mark-received--> RECEIVED
   │                     │
   └────cancel───────────┘
                (cancel is NOT allowed once DISPATCHED or RECEIVED)
```

- **Every** order, free or paid, must go through an explicit admin **Approve** step before it can be
  Dispatched — no auto-approval shortcut, even for a ₹0 free order.
- Each transition is a guard clause: e.g. `dispatch()` throws if the order isn't currently `APPROVED`. No
  skipping steps or going backwards.
- **Cancel from `ORDERED` or `APPROVED` only.** Once `DISPATCHED`, physical shipping has already started —
  cancellation isn't supported (a real "return" flow would be separate, future work). `RECEIVED` is
  terminal.
- **Mark Received** is the admin recording "yes, the worker confirmed they got it" — there's no real
  courier/delivery-tracking integration; it's a manual confirmation step by design.

### 4.6 Cancelling a paid vs. a free order

- **Free order cancelled** → nothing happens to payments (there was never a payment row). Its free units
  simply stop counting toward "used this year" the instant the order's status flips to `CANCELLED` — the
  quota is automatically "returned," zero extra bookkeeping.
- **Paid order cancelled** → its `uniform_order_payment` row moves from `PENDING_WALLET_DEBIT` to
  `REFUND_PENDING`. **It does not jump straight to `REFUNDED`** — the wallet (v1) doesn't handle uniform money
  yet, so nothing gives the money back. `REFUND_PENDING` flags it for a human (or a later wallet phase) to actually
  process.

---

## 5. Backend request flow (Controller → Service → Repository → Postgres)

Every endpoint lives under `/api/v1/admin/uniform/...` and follows the identical shape. Tracing one
concrete call — `POST /api/v1/admin/uniform/workers/{workerId}/orders`:

1. **Spring Security filter** — validates the JWT, extracts the logged-in admin.
2. **`@PreAuthorize("@authz.has('uniform_order.place')")`** — runs *before the controller method body
   executes at all*. If the admin's role lacks this permission code, the request is rejected with 403
   before any business logic runs. Super-admins bypass this entirely.
3. **Bean Validation (`@Valid`)** — checks the request JSON shape (e.g. line items aren't null).
4. **`AdminUniformOrderController.placeOrder(...)`** — thin: converts the HTTP request DTO into a plain
   `PlaceUniformOrderCommand`, calls `uniformOrderService.placeOrder(command)`.
5. **`UniformOrderService.placeOrder(...)`** — all the logic in §4.4, wrapped in **`@Transactional`**:
   every database write inside this method either all commits together, or (if an exception is thrown
   partway) all rolls back. You never end up with an order header saved but its line items missing.
6. Every read/write goes through a **Repository** (`UniformOrderRepository`, `UniformOrderItemRepository`,
   etc.) — Spring Data JPA interfaces; declare a method signature like `findByIdForUpdate(UUID id)` and
   Spring auto-generates the SQL.
7. Postgres executes the actual `INSERT`s, with table constraints (foreign keys, `CHECK (price > 0)`, etc.)
   as a final safety net even if application code had a bug.
8. The service re-reads the full order (`getDetail`) and returns an internal `UniformOrderDetailView`.
9. The controller converts that into `UniformOrderResponse` (the public JSON shape), wrapped in the
   standard `ApiResponse<T>` envelope every endpoint in this backend uses.

Every other endpoint (`approve`, `dispatch`, `markReceived`, `cancel`) follows the same shape: lock the
order row → check it's in the one legal starting status → call a plain method on the `UniformOrder` entity
to change its state → append one status-history row → return the updated detail.

### Full endpoint list

| Method | Path | Permission | What it does |
|---|---|---|---|
| GET | `/workers/{workerId}/eligibility` | `uniform_order.view` | days worked, unlock status, free quota used/remaining |
| POST | `/workers/{workerId}/orders` | `uniform_order.place` | place a new order |
| GET | `/orders` | `uniform_order.view` | list/search orders (filter by worker, status) |
| GET | `/orders/{id}` | `uniform_order.view` | full detail incl. line items, history + worker contact details |
| POST | `/orders/{id}/approve` | `uniform_order.approve` | ORDERED → APPROVED |
| POST | `/orders/{id}/dispatch` | `uniform_order.dispatch` | APPROVED → DISPATCHED |
| POST | `/orders/{id}/mark-received` | `uniform_order.mark_received` | DISPATCHED → RECEIVED |
| POST | `/orders/{id}/cancel` | `uniform_order.cancel` | ORDERED/APPROVED → CANCELLED |

**Worker contact details on a single order.** Every endpoint that returns one order (`GET /orders/{id}`,
place, approve, dispatch, mark-received, cancel) also carries `workerMobileNumber`, `workerEmail`,
`workerCurrentAddress` and `workerPermanentAddress` (each address: `line1`, `line2`, `city`, `state`,
`pincode` - city/state as names). They come from the worker module's public lookup
(`WorkerLookupService#contactDetail`), never from the worker module's tables directly, and are read
**live** from the worker's profile on every call - not snapshotted at order time - so editing a worker's
address changes what all of their orders show. An address is `null` when none of that type is on file;
all four fields are `null` if the worker has since been deleted. The list endpoint (`GET /orders`) does
not include them.

```json
"workerMobileNumber": "9876543210",
"workerEmail": "suresh@example.com",
"workerCurrentAddress": { "line1": "Worker Hostel", "line2": "Sector 18", "city": "Gurugram", "state": "Haryana", "pincode": "122001" },
"workerPermanentAddress": null,
```

Plus standard masterdata CRUD controllers for `dress_type` and `uniform_item` (list/get/create/update/
toggle-status/delete/bulk-delete), and a settings controller for viewing/editing the two `uniform_setting`
rows (editing requires **super-admin only**, same as Payroll's statutory settings — a platform-wide,
cost-affecting change, not a per-row edit).

---

## 6. Concurrency — the one tricky part

**The problem:** two admins (or an accidental double-click) try to place an order for the *same* worker at
the *exact same millisecond*, and the worker only has 1 free unit left. Without protection, both requests
could read "1 remaining" at the same time and both grant a free unit — a double-grant bug.

**The fix:** before doing anything else, `placeOrder` takes a **pessimistic row lock** on that worker's
single `worker_uniform_entitlement` row — in SQL terms, `SELECT ... FOR UPDATE`. This tells Postgres:
"nobody else may touch this exact row until my transaction finishes." The second concurrent request waits
until the first commits, then sees the updated (correct) remaining-quota number.

This only locks **that one worker's** row — it does not slow down or block anyone placing an order for a
*different* worker at the same time. This is a standard Spring annotation
(`@Lock(LockModeType.PESSIMISTIC_WRITE)` on the repository method), nothing custom-built.

---

## 7. Security / RBAC

12 new permission codes (`V62` migration), following the `module.action` convention used everywhere else:
- `uniform_catalog.view/create/edit/toggle_status/delete` — covers **both** dress types and catalog items
  together (same admin staff manage both, so one namespace rather than a split per table)
- `uniform_order.view/place/approve/dispatch/mark_received/cancel`
- `uniform_setting.view` (deliberately **no** `uniform_setting.edit` permission code at all — editing
  settings is gated purely by `@authz.isSuperAdmin()`, a stricter check with no bypass, matching how
  Payroll's own statutory settings are protected)

**None of these are auto-granted to any existing role.** A super-admin can use everything immediately; any
other admin role needs these permissions deliberately assigned via the existing Roles screen — same
precedent as every other recently-added feature in this codebase.

---

## 8. What was reused vs. built fresh

**Reused, nothing reinvented:** `ApiResponse<T>` / `PageResponse<T>` (standard envelope), `BaseEntity`
(audit columns), `Specifications.allOf(...)` (dynamic search filters), `SortValidation` (safe sort-param
whitelisting), `PermissionChecker`/`CurrentAdmin` (who's logged in + what they can do), the shared `Clock`
bean (testable, IST-correct dates), `ActiveStatus` enum, the `*StatusHistory` audit pattern (copied from
Vacancy), and the "translate a DB foreign-key violation into a clean 409 Conflict" pattern used for catalog
deletes.

**Two brand-new, tiny cross-module methods** were needed because Uniform needs data another module owns —
and in this codebase, one module is never allowed to directly query another module's database table; it
must call the owning module's own published service method:
- `attendance` module: `countDistinctWorkedDays(ids)` — attendance's first-ever published method for
  another module to call.
- `worker` module: `getAll(ids)` — batch-fetch worker summaries (name/code/status) for many workers at
  once, used by the orders list screen.
- `vacancy` module's existing `applicationIdsForWorker` method was reused as-is, no changes needed.

---

## 9. Testing — what was verified

- 50 new automated tests, all passing: masterdata CRUD + uniqueness + delete-guards (21 tests across dress
  types, catalog items, and settings), and 27 tests on the order/eligibility business logic itself (quota
  math, every status-transition guard, snapshot stability, the IST year-boundary, the lazy unlock), plus 2
  full end-to-end tests against a real local Postgres database (place → approve → dispatch → receive, and
  place-with-split → cancel → refund-pending).
- Full existing test suite (1088 tests total) passes.
- Spring Modulith's module-boundary check (`ModularityTests`) passed, confirming the new cross-module calls
  (`uniform → vacancy`, `uniform → attendance`, `uniform → worker`) don't create a circular dependency.

---

## 10. What's explicitly NOT done yet (by design, not an oversight)

1. **Not connected to the wallet.** `uniform_order_payment` is a clearly-labeled stub. Wallet v1
   (`docs/wallet-api.md`) exists but doesn't read these rows, and no balance check exists — nothing stops a paid
   order from being approved even if the worker's wallet couldn't afford it. Admin approval is the only control
   point right now. A later wallet phase is meant to walk every `PENDING_WALLET_DEBIT` / `REFUND_PENDING` row
   later and do the actual money movement, without this module's order logic needing to change.
2. **No worker self-service.** A worker can't log in and place their own order or confirm receipt
   themselves — there's no worker-login system anywhere in this backend yet. Everything is admin-proxied.
3. **No real push/in-app notification.** `first_eligible_at` records the unlock *moment* as data, ready for
   a future notifier to watch — but nothing actually sends anything to anyone today.
4. **No inventory/stock tracking.** The catalog is a price list only — it doesn't know how many physical
   units exist in a warehouse.
5. **No dedicated authorization integration test** for this module specifically (the permission wiring
   follows the exact proven pattern every other module uses, just hasn't been separately
   integration-tested yet, unlike Vacancy/Attendance/Payroll).
