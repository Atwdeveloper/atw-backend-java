# Partner Module — Full Guide

A from-scratch walkthrough of the `partner` module: what it does, its database schema, every business rule
in plain language, the request flow, security, concurrency, what was reused, and what is not done yet.
This guide grows with every slice of the module.

Audience: engineers who need to understand or maintain this module, not just call it. (For the HTTP
contract itself see Swagger UI at `/swagger-ui.html` and `postman/ATW-Partner.postman_collection.json`.)

See also: [`partner-module-handover.md`](partner-module-handover.md) (architecture, rules, decisions, review
findings, pending work) and [`partner-module-api-reference.md`](partner-module-api-reference.md) (every endpoint
with fields, examples, internal steps and error messages).

---

## 1. What problem this module solves

A **partner** (called "agent" in spec section 12) is an individual who brings **companies** and **workers**
to ATW. In return the partner earns **commission**: a share of ATW's service fee

- on every invoice of a company the partner onboarded (the *company share*), and
- on the wages of workers the partner sourced (the *worker share*).

Worker-side commission is paid by ATW out of its own fee — a worker's wages are never reduced.

The module is built in slices (one pull request each):

| Slice | What | Migration | Status |
|---|---|---|---|
| S1 | Commission rules | V81 | ✅ done |
| S2 | Partner profile, addresses, KYC, bank, status, rule assignment | V82 | ✅ done |
| S2b | Two ways to add a partner: Aadhaar e-KYC (mobile OTP + Aadhaar OTP) or manual | V83 | ✅ done |
| S3 | Company & worker links (onboard, transfer, end) | V84 | next |
| S4 | KYC / bank documents | V85 | planned |
| S5 | Partner login & auth backend (mobile number + SMS OTP, for the future partner portal) | V86 | planned |

> **Why the migrations start at V81:** they were first written as V67/V68, but on 2026-12-24 `develop`
> received V67–V80 (the payroll redesign). Two files with the same version number make Flyway refuse to
> start, so the partner migrations were renumbered after develop's last one. Re-check the next free number
> before every slice.

Commission **money** (ledger, TDS under section 194H, wallet, payouts) is Phase 2: it needs the Billing
module, because the service fee is only known when a company's monthly bill is produced.

---

## 2. Package layout

```
in.anytimework.atwbackend.partner
├── api/admin/          → REST controllers for the admin panel + request/response records (dto/)
├── application/        → services (business rules) + Command / View / SearchCriteria / Specifications
└── domain/             → JPA entities + repositories
```

Same three layers as every newer module (`payroll`, `uniform`, `company`):

- **Controller** (`api`) — checks the permission (`@PreAuthorize`) and the input (`@Valid`), converts the
  HTTP request into a *Command*, calls the service, converts the returned *View* into a *Response*.
- **Service** (`application`) — the business rules, inside a database transaction (`@Transactional`).
- **Repository** (`domain`) — Spring Data turns method names like `existsByNameIgnoreCase` into SQL.

No other module depends on `partner`. Later slices *read* other modules (company, worker, masterdata)
only through their public `lookup` APIs; `ModularityTests` fails the build if that rule is broken.

---

## 3. Slice 1 — Commission rules

### 3.1 The idea

A **commission rule** is a named plan, e.g. *"Pilot Standard: 10% company + 10% worker"*. Spec 12.7:

- there is a list of rules with **exactly one default**;
- every **new** partner is bound to the default rule (**no default → no registration**, enforced in S2);
- moving **existing** partners to another rule happens from a **future date** (S2).

### 3.2 Table `partner_commission_rule` (migration V81)

Standard audit columns (`created_at`, `updated_at`, `created_by`, `updated_by`, `version`) omitted.

| Column | Type | Meaning / rule |
|---|---|---|
| `id` | UUID | primary key |
| `name` | VARCHAR(100) | unique **ignoring case** (`uq_partner_commission_rule_name` on `lower(name)`) |
| `description` | VARCHAR(500) | optional note for admins |
| `company_share_percent` | NUMERIC(5,2) | 0–100; % of ATW's service fee (ex-GST) on held companies |
| `worker_share_percent` | NUMERIC(5,2) | 0–100; % of ATW's service fee on sourced workers |
| `monthly_cap_per_company` | NUMERIC(12,2) | optional rupee cap per company per month; `NULL` = no cap |
| `is_default` | BOOLEAN | `TRUE` for the one default rule |
| `status` | VARCHAR(20) | `ACTIVE` (offered) / `INACTIVE` (retired) |

Database safety rules (they hold even if someone bypasses the Java code):

| Constraint | Guarantees |
|---|---|
| `chk_..._company_share`, `chk_..._worker_share` | each share between 0 and 100 |
| `chk_..._total_share` | company share + worker share ≤ 100 (both come out of the same fee) |
| `chk_..._cap_positive` | a cap, when given, is > 0 |
| `chk_..._status` | status is `ACTIVE` or `INACTIVE` |
| `chk_..._default_active` | the default rule is always `ACTIVE` |
| `uq_partner_commission_rule_default` | at most **one** row with `is_default = TRUE` |

> **How "only one default" works.** `uq_partner_commission_rule_default` is a *partial unique index*:
> only rows with `is_default = TRUE` are put in it, and they all have the same key (`TRUE`). A second
> default would be a duplicate key, so PostgreSQL refuses it. Same trick as `company_address.is_primary`.

Example data:

| name | company % | worker % | cap | is_default | status |
|---|---|---|---|---|---|
| Pilot Standard | 10.00 | 10.00 | — | TRUE | ACTIVE |
| Demo Premium (12/8) | 12.00 | 8.00 | 25000.00 | FALSE | INACTIVE |

### 3.3 Business rules in plain language

1. **Terms never change.** After a rule is created, its two percentages and its cap cannot be edited —
   there is no setter in the entity and no field in the update request. To change terms, create a new rule.
   *Why:* a commission computed with a rule must be explainable forever ("you got 10% because you were on
   Pilot Standard"). If the row could change, history would silently change with it.
2. **Only the labels can be edited** (`name`, `description`).
3. **Exactly one default, and it must be ACTIVE.** Making rule B the default automatically removes the
   flag from the old default A. An INACTIVE rule cannot become the default (422), and the default rule
   cannot be deactivated (422) — make another rule the default first.
4. **INACTIVE = retired.** An inactive rule can't be given to more partners (enforced by S2's rule
   assignment, §4.7); partners already on it keep it.
5. **No delete.** Rules are retired, never removed (same reason as rule 1).
6. **No hard-coded numbers.** V81 seeds no rule; a Super Admin enters the numbers through the API
   (spec 12.3's pilot terms are 10% + 10%).

### 3.4 Who can do what

| Action | Endpoint | Access |
|---|---|---|
| List / get | `GET /api/v1/admin/partner-commission-rules[/{id}]` | `partner.view` |
| Create | `POST /api/v1/admin/partner-commission-rules` | **Super Admin only** |
| Rename | `PUT /api/v1/admin/partner-commission-rules/{id}` | **Super Admin only** |
| Make default | `POST /api/v1/admin/partner-commission-rules/{id}/make-default` | **Super Admin only** |
| Set status | `POST /api/v1/admin/partner-commission-rules/{id}/status` | **Super Admin only** |

*Why Super Admin only:* a rule decides how much money every partner on it earns. `@authz.isSuperAdmin()`
has no permission code, so no role can be given this power by accident. `partner.view` is seeded by V81
and given to no role — a Super Admin assigns it through the RBAC screens.

### 3.5 Request flow — "make rule B the default"

```
POST /api/v1/admin/partner-commission-rules/{B}/make-default   (Authorization: Bearer <admin JWT>)
 │
 ├─ Security filters: JWT valid? session still valid (security version)? → else 401
 ├─ @PreAuthorize("@authz.isSuperAdmin()")                                → else 403
 │
 ├─ AdminPartnerCommissionRuleController.makeDefault(B)
 │     └─ PartnerCommissionRuleService.makeDefault(B)          ── one DB transaction (@Transactional)
 │          1. SELECT ... WHERE id = B FOR UPDATE              (lock B: no one can change it meanwhile)
 │          2. B already default?  → return it, nothing to do
 │          3. B INACTIVE?         → 422 BUSINESS_RULE_VIOLATION
 │          4. find current default A → is_default = FALSE → FLUSH (UPDATE sent to PostgreSQL now)
 │          5. B.is_default = TRUE  → FLUSH
 │          6. COMMIT
 │
 └─ 200 { success: true, data: { ...B, defaultRule: true } }
```

**Why step 4 flushes before step 5.** Hibernate normally collects changes and sends them at commit, in an
order it chooses. If it sent "B = TRUE" before "A = FALSE", PostgreSQL would briefly see two defaults and
reject the change. `saveAndFlush` forces "A = FALSE" to be sent first. Same approach as
`CompanyAddressService.demoteCurrentPrimary`.

**Two Super Admins at the same moment.** If two requests make two different rules default at once, both
try to update the old default A. The `@Version` check on A (optimistic locking) or the one-default index
makes the slower request fail cleanly with **409 CONFLICT** ("refresh and try again"). There is never a
second default. This is proven by `PartnerCommissionRuleIntegrationTest`.

### 3.6 Errors you can get

| Situation | HTTP | Code |
|---|---|---|
| blank name, percent outside 0–100, more than 2 decimals | 400 | `VALIDATION_ERROR` (with `fieldErrors`) |
| company % + worker % > 100 | 400 | `VALIDATION_ERROR` |
| unknown `sort` field | 400 | `VALIDATION_ERROR` |
| no / expired token | 401 | `UNAUTHENTICATED` |
| not a Super Admin (writes) / no `partner.view` (reads) | 403 | `ACCESS_DENIED` |
| unknown rule id | 404 | `RESOURCE_NOT_FOUND` |
| name already used (any letter case), or a concurrent change | 409 | `CONFLICT` |
| make an INACTIVE rule default, or deactivate the default | 422 | `BUSINESS_RULE_VIOLATION` |

### 3.7 Files

| File | Role |
|---|---|
| `db/migration/V81__partner_commission_rule.sql` | table, constraints, indexes, `partner.view` permission |
| `partner/domain/PartnerCommissionRule.java` | entity; no setters for the terms |
| `partner/domain/PartnerCommissionRuleRepository.java` | name checks, find default, lock-for-update |
| `partner/application/PartnerCommissionRuleService.java` | all rules of §3.3 |
| `partner/application/*Command`, `*View`, `*SearchCriteria`, `*Specifications` | service input/output and list filters |
| `partner/api/admin/AdminPartnerCommissionRuleController.java` | 6 endpoints, permissions, Swagger docs |
| `partner/api/admin/dto/*` | HTTP request/response records with Bean Validation |

Reused, not rebuilt: `BaseEntity` (id, audit, `@Version`), `ActiveStatus`, `ApiResponse`, `PageResponse`,
`SortValidation`, `Specifications.allOf`, `PermissionChecker` (`@authz`), `GlobalExceptionHandler`
(DB conflicts → 409).

### 3.8 Tests

| Test | Kind | Proves |
|---|---|---|
| `PartnerCommissionRuleServiceTest` (16) | unit, Mockito | every rule in §3.3, incl. "old default flushed before new one" |
| `PartnerCommissionRuleIntegrationTest` (6) | real PostgreSQL | V81 constraints reject bad rows even when the service is bypassed; default switching works with the real index, also under concurrency |
| `AdminPartnerCommissionRuleAuthorizationIntegrationTest` (4) | real security | reads need `partner.view`; every write needs Super Admin |
| `ModularityTests` | architecture | no module-boundary violations |

### 3.9 Try it locally

1. Start the app locally — Flyway applies V81 automatically on startup.
2. Log in as a Super Admin (Postman **ATW-Auth-Account → Login / Verify OTP**).
3. **ATW-Partner → Commission Rules → Create**, then **Make Default**.

---

## 4. Slice 2 — The partner core

### 4.1 What this slice adds

An admin can now register a partner and manage everything about them except links and money:

| Area | What an admin can do |
|---|---|
| Profile | register, edit, list with filters, see the full profile, export to Excel |
| Addresses | one PERMANENT and one CURRENT address |
| KYC | Aadhaar + PAN (required at registration), mark them verified |
| Bank account | the payout account; verify it by penny drop or passbook |
| Status | approve, reject, resubmit, suspend, reinstate, terminate — every step recorded |
| Commission rule | see the partner's rule timeline, schedule a future change, cancel it, move all partners to a rule from a date |

### 4.2 Tables (migration V82)

```
partner_commission_rule (V81)
        ▲  commission_rule_id  (RESTRICT: a rule that is in use can never be deleted)
        │
partner_rule_assignment   many ─┐
partner_status_history    many ─┤
partner_address           0..2 ─┼──►  partner
partner_kyc                  1 ─┤
partner_bank_detail       0..1 ─┘
```

No code path deletes a partner: REJECTED and TERMINATED are the end states, because money will be attached to
partners in Phase 2. Standard audit columns (`created_at`, `updated_at`, `created_by`, `updated_by`,
`version`) are omitted below.

**`partner`** — the person and their approval state.

| Column | Type | Meaning / rule |
|---|---|---|
| `partner_code` | VARCHAR(20) | `PRT0000001`, `PRT0000002`, … from the sequence `partner_code_seq`; unique; for humans, never a join key |
| `full_name` | VARCHAR(150) | required |
| `date_of_birth`, `gender`, `father_name`, `mobile_verified_at` | | added by S2b — see §5.3 |
| `mobile_number` | VARCHAR(20) | 10-digit Indian mobile (`6`–`9` first); unique among partners that are not TERMINATED |
| `email` | VARCHAR(320) | **optional since S2b**, always lowercase; unique among partners that are not TERMINATED when given (several partners without email are fine) |
| `work_experience_years` | INT | optional, 0–70 |
| `status` | VARCHAR(30) | `PENDING_APPROVAL` → … (see §4.3) |
| `status_reason` | VARCHAR(500) | the reason given for the latest status change |
| `approved_at` | TIMESTAMPTZ | the **first** approval; never changes afterwards |

**`partner_address`** — like `worker_address`, but a saved address is always complete.

| Column | Meaning / rule |
|---|---|
| `partner_id`, `address_type` | `PERMANENT` or `CURRENT`; unique together → at most one of each |
| `line1` (required), `line2` | street lines |
| `state_id`, `city_id` | required; foreign keys to masterdata; the city must belong to the state |
| `pincode` | required, 6 digits |
| `latitude`, `longitude`, `formatted_address` | reserved for geocoding, same as other address tables |

**`partner_kyc`** — exactly one row per partner, created at registration.

| Column | Meaning / rule |
|---|---|
| `aadhaar_number`, `pan_number` | **encrypted** (AES-256-GCM ciphertext, never plain text) |
| `aadhaar_number_hash`, `pan_number_hash` | HMAC-SHA256 of the number — **unique across every partner ever** |
| `verified_at`, `verified_by_admin_id` | set by "verify KYC"; cleared when a number changes |

**`partner_bank_detail`** — at most one row per partner (optional until payouts exist).

| Column | Meaning / rule |
|---|---|
| `account_holder_name`, `bank_name` | required |
| `account_number` | **encrypted**; 9–18 digits |
| `ifsc_code` | 11 characters, e.g. `SBIN0001234` (not secret, not masked) |
| `verification_method` | `PENNY_DROP` or `PASSBOOK`; `NULL` = not verified |
| `verification_ref` | the bank-verification provider's reference (penny drop only) |
| `verified_at`, `verified_by_admin_id` | who verified, when |
| `payout_hold_until` | now + 24 h whenever the details change (spec 12.1); Phase 2 payouts must wait for it |

**`partner_status_history`** — append-only audit trail, exactly like `company_status_history`:
`from_status` (`NULL` for registration), `to_status`, `reason`, `changed_by_admin_id`, `changed_by_admin_email`.

**`partner_rule_assignment`** — which commission rule applies from which date (details in §4.7).

| Column | Meaning / rule |
|---|---|
| `commission_rule_id` | the V81 rule |
| `effective_from` | DATE the rule starts applying (IST calendar day) |
| `status` | `ACTIVE`, or `INACTIVE` = cancelled |
| `reason`, `assigned_by_admin_id` | why and by whom |
| `cancelled_at`, `cancelled_by_admin_id`, `cancel_reason` | filled only when cancelled |

Database safety rules (they hold even if someone bypasses the Java code — `PartnerIntegrationTest` writes bad
rows with plain SQL to prove the important ones):

| Constraint / index | Guarantees |
|---|---|
| `uq_partner_mobile_number_live`, `uq_partner_email_live` | one live partner per mobile / email (partial: `WHERE status <> 'TERMINATED'`) |
| `uq_partner_kyc_aadhaar_hash`, `uq_partner_kyc_pan_hash` | one person = one partner, forever |
| `chk_partner_email_lowercase` | `Ravi@X.com` and `ravi@x.com` can never be two partners |
| `chk_partner_approved_at` | `approved_at` is set **exactly** for ACTIVE / SUSPENDED / TERMINATED |
| `chk_partner_status`, `chk_partner_work_experience`, `chk_partner_address_type` | only known values |
| `chk_partner_bank_detail_verified_pair` | a verification method always comes with a time (no half-verified rows) |
| `uq_partner_rule_assignment_active_date` | at most one live rule change per partner per start date |
| `chk_partner_rule_assignment_cancelled` | `INACTIVE` (cancelled) rows always say when |

> **What a "partial unique index" is.** A normal unique index checks every row. A partial one only checks
> the rows matching its `WHERE`. `uq_partner_mobile_number_live` ignores TERMINATED partners, so after a
> partner is terminated someone new can register with that mobile number — but two *live* partners can never
> share one. A REJECTED partner keeps their numbers, because a rejection can be resubmitted.

Indexes for the list page and its filters: `idx_partner_status`, `idx_partner_created_at`,
`idx_partner_address_state_id`, `idx_partner_address_city_id`; for history and the rule timeline:
`idx_partner_status_history_partner_id_created_at`, `idx_partner_rule_assignment_partner_effective`,
`idx_partner_rule_assignment_rule`.

V82 also seeds six permission codes (see §4.8). Like V81, it grants them to no role.

### 4.3 Status lifecycle

```
                    approve (needs verified KYC)
 PENDING_APPROVAL ─────────────────────────────────► ACTIVE ─────── terminate ──────┐
    │         ▲                                       │   ▲                         │
    │ reject  │ resubmit                      suspend │   │ reinstate               │
    ▼         │                                       ▼   │                         ▼
 REJECTED ────┘                                     SUSPENDED ──── terminate ───► TERMINATED
                                                                                 (final, read-only)
```

| From | To | Reason required | Extra rule |
|---|---|---|---|
| PENDING_APPROVAL | ACTIVE (approve) | no | KYC must be verified, else **422** |
| PENDING_APPROVAL | REJECTED | **yes** | — |
| REJECTED | PENDING_APPROVAL (resubmit) | no | — |
| ACTIVE | SUSPENDED | **yes** | — |
| SUSPENDED | ACTIVE (reinstate) | no | `approved_at` keeps the first approval time |
| ACTIVE or SUSPENDED | TERMINATED | **yes** | final; from S3 also "no current company/worker links" |

Any other move, including "already in that status", is **400**. A TERMINATED partner is **read-only**:
profile, addresses, KYC, bank details and rule changes all answer **422**.

Every change writes one `partner_status_history` row **in the same transaction**, so the history can never
miss a change or record one that was rolled back. **Bulk status** applies exactly the same rules to up to 500
ids and lists every id that failed, with the reason. It locks the partners in sorted id order, so two bulk
requests that overlap wait for each other instead of deadlocking.

### 4.4 KYC: encryption, the duplicate check, masking

**What is stored.** Aadhaar and PAN are encrypted by `PartnerEncryptedStringConverter` (AES-256-GCM, key
`PARTNER_PII_ENCRYPTION_KEY`). Hibernate encrypts on save and decrypts on load, so Java code works with
plain values while the database only ever sees ciphertext:

| | Aadhaar |
|---|---|
| What the admin types | `2345 6789 0123` |
| What the request record turns it into | `234567890123` (spaces removed) |
| What PostgreSQL stores | `k3Jx…9Q==` (ciphertext — different each time, even for the same number) |
| What `aadhaar_number_hash` stores | `5be0…a1` (64 hex characters, always the same for the same number) |
| What the API returns | `********0123` (or `234567890123` with `partner.view_sensitive`) |

Each dataset has **its own key**: worker, company and partner PII cannot unlock each other. The application
**refuses to start** in a deployed profile if the partner key is missing or invalid (`StartupSecurityValidator`).

> **Why a hash next to the ciphertext.** Encryption uses a random IV, so the same Aadhaar encrypts
> differently every time — the database can't find duplicates by comparing ciphertexts. The HMAC hash is
> the same every time, so `uq_partner_kyc_aadhaar_hash` can enforce "one person = one partner". It is a
> *keyed* hash: without the key, nobody can rebuild it by trying all 10¹² Aadhaar numbers.

**Format rules** (checked in the request records, after normalising): Aadhaar = 12 digits; PAN =
an individual's PAN — 5 letters, 4 digits, 1 letter, with the **4th letter `P`** (`ABCPE1234F`; a company
PAN like `ABCCE1234F` is refused, because partners are individuals only). Lowercase PAN is accepted and
uppercased.

**Verification.** `POST …/kyc/verify` records that an admin checked the numbers against the documents
(`partner.verify`). Approval needs it. Correcting a number later (`PUT …/kyc`, `partner.edit`) clears the
verification — an ACTIVE partner stays ACTIVE but shows "KYC not verified" until someone verifies again.
Sending the same numbers again changes nothing.

**Masking.** Anyone with `partner.view` sees the last 4 characters (`********0123`, `******234F`,
`********9012`). Full numbers need `partner.view_sensitive`. The Excel export **never** contains Aadhaar,
PAN or account numbers, whatever the caller's permissions.

### 4.5 The payout bank account

- `PUT …/bank-detail` creates or replaces it. A real change (any field) **clears the verification** and sets
  `payout_hold_until = now + 24 h`; sending exactly what is on file changes nothing (no new hold).
- `POST …/bank-detail/verify` with `{ "method": "PENNY_DROP" }` or `{ "method": "PASSBOOK" }`:

| Method | What happens |
|---|---|
| `PENNY_DROP` | a real check through the bank-verification provider (the worker module's `BankVerificationPort`; locally a stub that always says "exists"). **422** if the bank can't confirm the account, **409** if the bank's name doesn't match the holder name |
| `PASSBOOK` | the admin confirms they checked the passbook / cancelled cheque. (Slice 4 will require the passbook image to be uploaded first.) |

**Why penny drop is three short steps, not one transaction.** The provider is an outside service and may
take seconds. Holding a database transaction (and a row lock) open while waiting for it would block other
work and waste connections. So:

```
1. short read-only transaction : read the account number, IFSC and the row's version
                                 (already verified? → return it, the provider is NOT called again)
2. no transaction             : call the provider
3. short write transaction    : lock the partner, re-read the row
                                 version changed meanwhile?  → 409 "please verify again"
                                 (someone edited the account while the bank was checking the old one)
                                 otherwise                 → save method, provider reference, who, when
```

### 4.6 Addresses

`PUT …/addresses/PERMANENT` or `PUT …/addresses/CURRENT` creates or replaces that address. `line1`, state,
city and a 6-digit pincode are required, and the city must belong to the state (**400** otherwise — checked
through masterdata's public `GeographyLookupService.cityBelongsToState`). Addresses can also be given at
registration, or added later.

### 4.7 Commission rule on a date (effective dating)

A partner's rule is a **timeline**, not one field. "The rule on date D" = the latest **ACTIVE** assignment
with `effective_from ≤ D`. Example (today = 2026-12-23):

| effective_from | rule | status | state shown |
|---|---|---|---|
| 2027-04-01 | Premium 12/8 | ACTIVE | **UPCOMING** — starts applying by itself on 1 April |
| 2027-02-01 | Gold | INACTIVE | **CANCELLED** (who / when / why kept) |
| 2026-12-23 | Pilot Standard | ACTIVE | **CURRENT** — the rule in force today |

This needs **no scheduled job**: on 1 April the query simply starts returning Premium. (`payroll_rate` uses
the same pattern.)

Rules:

1. Registration binds the partner to the **default** rule from **today** (reason "Default rule at
   registration"). No default rule → registration fails with **422**.
2. A change must start **tomorrow or later** (**400** otherwise) — commission for a day that has already started
   must never change retroactively.
3. The rule must be **ACTIVE** (422). One live change per start date (**409**; cancel it first). Being put on
   the rule you are already on that day is refused (422).
4. Only a change that **has not started yet** can be cancelled (422 otherwise). Nothing is ever deleted.
5. Scheduling and cancelling are **Super Admin only** — they change how much money a partner earns.

**Moving every partner to a rule** (spec 12.7, e.g. "new terms from the next financial year"):

- `GET /partner-commission-rules/{id}/impact-preview?effectiveFrom=2027-04-01` (`partner.view`) — a dry run.
  It counts, with two aggregate queries inside PostgreSQL, how many partners would move, how many are already
  on the rule, how many already have a different change on exactly that date (they will be skipped), and the
  rule everybody is on at that date. Nothing is written.
- `POST /partner-commission-rules/{id}/apply-to-partners` (Super Admin) with `{ "effectiveFrom", "reason" }` —
  does it for every partner that is not TERMINATED. Each partner gets its **own small transaction** (lock,
  re-check, insert), so one problem never undoes the others and no lock is held for the whole run. Running
  it twice is safe: the second run counts everybody as "already on rule". The response has the same numbers
  as the preview, plus a `failures` list.

### 4.8 Who can do what

| Action | Endpoint | Access |
|---|---|---|
| List / filter options / get / status history | `GET /api/v1/admin/partners`, `…/filter-options`, `…/{id}`, `…/{id}/status-history` | `partner.view` |
| Register | `POST /api/v1/admin/partners` | `partner.create` |
| Edit profile | `PUT /api/v1/admin/partners/{id}` | `partner.edit` |
| Change status (single / bulk) | `POST …/{id}/status`, `POST …/bulk-status` | `partner.manage_status` |
| Export to Excel | `POST …/export` | `partner.export` |
| Get an address | `GET …/{partnerId}/addresses/{type}` | `partner.view` |
| Set an address / KYC numbers / bank account | `PUT …/{partnerId}/addresses/{type}`, `…/kyc`, `…/bank-detail` | `partner.edit` |
| Verify KYC / bank account | `POST …/{partnerId}/kyc/verify`, `…/bank-detail/verify` | `partner.verify` |
| See unmasked Aadhaar / PAN / account | (any read) | `partner.view_sensitive` |
| Rule timeline | `GET …/{partnerId}/commission-rules` | `partner.view` |
| Schedule / cancel a rule change | `POST …/{partnerId}/commission-rules`, `…/{assignmentId}/cancel` | **Super Admin only** |
| Preview moving everyone | `GET /api/v1/admin/partner-commission-rules/{id}/impact-preview` | `partner.view` |
| Move everyone | `POST /api/v1/admin/partner-commission-rules/{id}/apply-to-partners` | **Super Admin only** |

*Why "edit" and "verify" are separate permissions:* the person who types the numbers in doesn't have to be
the person who confirms them (maker–checker). A Super Admin passes every check.

### 4.9 Request flow — "register a partner"

```
POST /api/v1/admin/partners        (Authorization: Bearer <admin JWT>)
 │
 ├─ Security: JWT valid? → else 401.   @PreAuthorize("@authz.has('partner.create')") → else 403
 ├─ CreatePartnerRequest: normalise (lowercase email, uppercase PAN, strip spaces), then @Valid → else 400
 │
 ├─ AdminPartnerController.create  → CreatePartnerCommand
 │     └─ PartnerService.create                                  ── ONE transaction
 │          1. addresses valid? (state exists, city exists, city ∈ state)      → else 400
 │          2. mobile / email used by a live partner?                          → 409
 │          3. HMAC(Aadhaar), HMAC(PAN) already in partner_kyc?               → 409
 │          4. find the default commission rule                                → none: 422
 │          5. INSERT partner (code PRT + next value of partner_code_seq)
 │          6. INSERT partner_kyc (numbers encrypted by the converter)
 │          7. INSERT partner_address × 0–2
 │          8. INSERT partner_rule_assignment (default rule, from today)
 │          9. INSERT partner_status_history (NULL → PENDING_APPROVAL)
 │         10. COMMIT — all nine steps, or none of them
 │
 └─ 200 { success: true, data: { …partner, kyc (masked), addresses, currentRule } }
```

Steps 2 and 3 give friendly messages. The unique indexes are the real guarantee: if two admins register the
same person at the same moment, both pass step 3, but only one INSERT can commit. The other gets **409**.
`PartnerIntegrationTest.samePersonRegisteredTwiceAtOnce_exactlyOneSucceeds` proves it with two threads.

### 4.10 Two admins at the same moment

| Situation | What protects it | Result for the slower admin |
|---|---|---|
| Same person registered twice | unique hash indexes | 409 |
| Same mobile/email on two live partners | partial unique indexes | 409 |
| Status change + KYC edit on one partner | both lock the `partner` row first (`SELECT … FOR UPDATE`) | waits, then runs on fresh data |
| Two rule changes for the same date | partial unique index on (partner, date) | 409 |
| Bank account edited during a penny drop | version check in step 3 | 409 "please verify again" |
| Two overlapping bulk status requests | sorted lock order | waits (no deadlock) |
| Apply-to-partners while an admin schedules a change for one partner | both lock that partner's row first | they take turns; whoever is second sees the first one's change (apply skips it as a same-date conflict, the single request gets 409) |

### 4.11 Errors you can get

| Situation | HTTP | Code |
|---|---|---|
| bad field format (mobile, PAN, Aadhaar, IFSC, pincode, …), missing reason, unknown `sort` | 400 | `VALIDATION_ERROR` (with `fieldErrors` where it is a field) |
| status move not allowed / already in that status | 400 | `VALIDATION_ERROR` |
| unknown state/city, city of another state, unknown commission rule in a body | 400 | `VALIDATION_ERROR` |
| rule change dated today or in the past | 400 | `VALIDATION_ERROR` |
| no / expired token | 401 | `UNAUTHENTICATED` |
| missing permission, or not a Super Admin for rule changes | 403 | `ACCESS_DENIED` |
| unknown partner / address not added yet / unknown assignment / unknown rule in the path | 404 | `RESOURCE_NOT_FOUND` |
| mobile, email, Aadhaar or PAN already used; same-date rule change; bank name mismatch; concurrent change | 409 | `CONFLICT` |
| approve without verified KYC; partner TERMINATED; no default rule; inactive rule; bank can't confirm the account; no bank details; cancel a started change | 422 | `BUSINESS_RULE_VIOLATION` |

### 4.12 Files

| File | Role |
|---|---|
| `db/migration/V82__partner.sql` | six tables, constraints, indexes, sequence, six permissions |
| `partner/domain/Partner*.java` | entities (`Partner`, `PartnerAddress`, `PartnerKyc`, `PartnerBankDetail`, `PartnerStatusHistory`, `PartnerRuleAssignment`), enums, repositories |
| `partner/application/PartnerService.java` | register, edit, list, export |
| `partner/application/PartnerStatusService.java` | lifecycle rules (§4.3), bulk, history |
| `partner/application/PartnerKycService.java` | correct / verify KYC |
| `partner/application/PartnerBankDetailService.java` | bank account + three-step penny drop |
| `partner/application/PartnerAddressService.java` | addresses + city-in-state check |
| `partner/application/PartnerRuleAssignmentService.java` | rule timeline, assign, cancel, preview, apply |
| `partner/application/PartnerViewAssembler.java` | builds the full partner view; does the masking |
| `partner/application/PartnerChecks.java` | shared "find / lock / not TERMINATED" helpers |
| `partner/application/PartnerSpecifications.java` | list filters |
| `partner/api/admin/AdminPartnerController.java` | 9 endpoints: list, filter options, get, register, edit, status, bulk status, history, export |
| `partner/api/admin/AdminPartnerProfileController.java` | 6 endpoints: addresses, KYC, bank |
| `partner/api/admin/AdminPartnerRuleAssignmentController.java` | 3 endpoints: timeline, assign, cancel |
| `partner/api/admin/AdminPartnerCommissionRuleController.java` | + impact preview, apply to partners |
| `partner/api/admin/dto/PartnerFieldRules.java` | the format rules (regexes) and input normalisers, in one place |
| `shared/security/PartnerEncryptedStringConverter.java`, `PartnerIdentityNumberHasher.java`, `PartnerPiiEncryptionProperties.java` | encryption, keyed hash, key setting |
| `shared/security/PiiEncryptionConfig.java`, `identity/infrastructure/StartupSecurityValidator.java` | partner key wiring + "refuse to start without it" |
| `masterdata/application/lookup/GeographyLookupService.java` | + `cityBelongsToState` |

Reused, not rebuilt: `BaseEntity`, the `Address` embeddable, `ActiveStatus`, `ApiResponse`, `PageResponse`,
`BulkActionResult`, `SortValidation`, `Specifications.allOf`, `PiiMasking`, `ExcelWriter`,
`DistinctColumnValues`, `AdminActorLookupService` / `ActorRefs` (who did it), `CurrentAdmin`, the AES-GCM
encryptor, the worker module's `BankVerificationPort`, masterdata's `GeographyLookupService`.

### 4.13 Tests

| Test | Kind | Proves |
|---|---|---|
| `PartnerServiceTest` (22, incl. S2b) | unit | registration writes every row in order; every conflict; edit rules; sort whitelist |
| `PartnerStatusServiceTest` (8) | unit | every allowed / refused move, reasons, KYC-before-approval, bulk + lock order |
| `PartnerKycServiceTest` (10, incl. S2b) | unit | corrections reset verification, conflicts, verify is idempotent |
| `PartnerBankDetailServiceTest` (11) | unit | hold + reset on change, both methods, provider failures, "changed meanwhile" 409, no second provider call |
| `PartnerAddressServiceTest` (5) | unit | city-in-state, replace vs create |
| `PartnerRuleAssignmentServiceTest` (16) | unit | timeline states, assign/cancel rules, preview arithmetic, apply outcomes incl. races |
| `PartnerViewAssemblerTest` (7, incl. S2b) | unit | masking with/without `partner.view_sensitive` |
| `PartnerRequestValidationTest` (17, incl. S2b) | unit, real Hibernate Validator | formats, normalisation, nested address errors |
| `PartnerIdentityNumberHasherTest` (4) | unit | same input → same hash, normalisation, key matters |
| `PartnerIntegrationTest` (13) | real PostgreSQL | ciphertext on disk, every V82 constraint, lifecycle + history, preview = apply, filters, export without PII, concurrent registration |
| `AdminPartnerAuthorizationIntegrationTest` (7, incl. S2b) | real security | every permission boundary in §4.8, masking by permission, Super-Admin-only rule changes |
| `StartupSecurityValidatorTest`, `GeographyLookupServiceImplTest`, `ModularityTests` | unit / architecture | partner key check; city-in-state; module boundaries |

### 4.14 Try it locally

1. Start the app — Flyway applies V82 on startup.
2. Log in as a Super Admin; make sure a default commission rule exists (§3.9).
3. **ATW-Partner → Partners → Register Partner** (saves `{{partnerId}}`).
4. **Partner Profile → Verify KYC**, then **Partners → Change Status** with `ACTIVE`.
5. **Partner Profile → Set Bank Account**, then **Verify Bank Account** (`PENNY_DROP` uses the local stub).
6. **Partner Commission Rules → Schedule Rule Change** for a future date, or **Commission Rules → Preview
   Impact / Apply To Partners**.

### 4.15 Known limits and decisions to revisit

- **Apply-to-partners runs inside the HTTP request.** Fine for hundreds of partners; with many thousands
  it should become a background job (same per-partner transactions, just not inside the request).
- **`BankVerificationPort` belongs to the worker module.** Partner reuses it through worker's public API
  rather than duplicating the provider integration. If a third module needs it, move it to `shared`.
- **Created-date filters use IST days**; the company and worker lists use UTC days — an existing
  inconsistency worth aligning in one place later.
- **KYC is checked at first approval only.** An ACTIVE partner whose KYC was corrected stays ACTIVE (but
  unverified); Phase 2 payouts must require verified KYC + a verified bank account at payout time.
- **`PARTNER_PII_ENCRYPTION_KEY` must exist in every deployed environment** before this code is deployed,
  or the app refuses to start. Never change the key once real partners exist: their numbers could no longer
  be decrypted and the duplicate check would stop working (a re-encryption migration would be needed).

---

## 5. Slice 2b — Two ways to add a partner

### 5.1 What this slice adds

The admin can now add a partner in **two ways**, exactly like a worker:

| | **A. Aadhaar e-KYC** (new) | **B. Manual** (S2's form, extended) |
|---|---|---|
| How | 5-step wizard: SMS code to the partner's mobile → Aadhaar OTP → UIDAI's details pre-fill the form → admin fills the rest | admin types everything |
| Name, date of birth | **locked** — taken from UIDAI's verified data | typed |
| Mobile number | the one the SMS code proved (marked *verified*) | typed (not verified) |
| Aadhaar number | the one e-KYC checked (KYC marked *Aadhaar verified by e-KYC*) | typed |
| Gender, father's name, address | pre-filled where possible, editable | typed |
| PAN | typed — **the admin still checks it** (Verify KYC) before approval | typed |
| Endpoints | `/api/v1/admin/partners/intake/...` (5) | `POST /api/v1/admin/partners` |

Also new for **every** partner (both ways, and on edit):

- **date of birth** — required, and the partner must be **at least 18** (422 otherwise);
- **gender** — required: `MALE`, `FEMALE` or `OTHER`;
- **father's name** — optional;
- **email** — now **optional** (blank = no email);
- no photo is stored (decision 2026-12-24: the e-KYC photo is not kept; the UI shows the name instead).

### 5.2 The wizard, step by step

| # | Endpoint (`POST`, all under `/api/v1/admin/partners/intake`) | What happens | Stored |
|---|---|---|---|
| 1 | `/mobile-otp` `{mobileNumber}` | 409 if a partner who is not TERMINATED has the number; rate limits; a random 6-digit code is **hashed (BCrypt) and saved first**, then texted | `partner_mobile_otp` row (hash only, never the code), valid 10 min |
| 2 | `/mobile-otp/verify` `{otpId, code}` | checks the code; a wrong code still counts (max 5) | `verified_at` set |
| 3 | `/aadhaar-otp` `{aadhaarNumber, consentGiven}` | consent must be `true`; 409 if the Aadhaar belongs to any partner ever; rate limits; then the kyc module's `AadhaarKycPort` asks UIDAI to send an OTP (purpose "Partner Registration KYC") | `partner_aadhaar_verification` row: Aadhaar **encrypted**, its hash, consent time + IP, valid 10 min |
| 4 | `/aadhaar-otp/verify` `{verificationId, otp}` | provider checks the OTP and returns UIDAI's details; under 18, no date of birth, or a name over 150 characters → the check **fails** | status `VERIFIED` + the verified name and date of birth (the values that will be locked) |
| 5 | `/register` `{mobileOtpId, aadhaarVerificationId, gender, fatherName, email, workExperienceYears, panNumber, addresses}` | both proofs locked, checked, used by the normal registration, and marked **consumed** — one transaction | the partner (+ KYC, addresses, rule, history "Registered through Aadhaar e-KYC"); the staged Aadhaar number, name and date of birth are **wiped** |

Step 4's answer (`PartnerAadhaarVerificationResponse`) gives the form everything UIDAI knows:
`fullName` and `dateOfBirth` (show read-only), `gender` mapped to MALE/FEMALE/OTHER (`M`/`F`/`T` or spelled
out; anything else → null and the admin picks) plus `genderAsProvided`, `fatherName` exactly as UIDAI writes
it (e.g. `S/O: Ramesh Patel` — the admin can clean it up), and the address with `stateId` / `cityId` filled
when UIDAI's state and district names match masterdata exactly (ignoring letter case); otherwise those ids are
null and the admin picks from the dropdowns.

### 5.3 Tables (migration V83)

**`partner`** — four new columns, one relaxed:

| Column | Type | Rule |
|---|---|---|
| `date_of_birth` | DATE NOT NULL | 18+ is checked by the service (it needs today's date, so it cannot be a CHECK) |
| `gender` | VARCHAR(10) NOT NULL | CHECK `MALE` / `FEMALE` / `OTHER` |
| `father_name` | VARCHAR(150) | optional |
| `mobile_verified_at` | TIMESTAMPTZ | set when an SMS code proved the number; cleared when the number is edited |
| `email` | | NOT NULL dropped |

**`partner_kyc`** — `aadhaar_ekyc_verified_at` + `aadhaar_ekyc_reference` (the provider's id for the check).
CHECK: both set or both empty. Removed when the Aadhaar number, the name or the date of birth is edited
(e-KYC confirmed the *old* values). It never replaces the admin's own *Verify KYC*.

**`partner_mobile_otp`** — one SMS code.

| Column | Meaning |
|---|---|
| `purpose` | `INTAKE` (CHECK; S5 adds `LOGIN`) |
| `mobile_number`, `code_hash` | the number, and a BCrypt hash of the code |
| `expires_at`, `attempts` | 10 minutes; wrong tries (max 5) |
| `verified_at` | the right code was entered |
| `consumed_at`, `consumed_by_partner_id` | used by this registration (FK → `partner`) |

CHECKs: attempts ≥ 0; consumed ⇒ verified; consumed time and partner set together.

**`partner_aadhaar_verification`** — one e-KYC attempt.

| Column | Meaning |
|---|---|
| `aadhaar_number` | **encrypted** (same AES-GCM converter as `partner_kyc`); NULL once wiped |
| `aadhaar_number_hash` | HMAC — kept for the audit trail, and the rate-limit key |
| `provider_reference_id` | the e-KYC provider's reference (needed to verify the OTP) |
| `status` | `OTP_SENT` → `VERIFIED` or `FAILED` (final) |
| `expires_at`, `attempts` | 10 minutes; wrong OTPs (max 3) |
| `consent_given_at`, `consent_ip` | proof of the partner's consent |
| `verified_at`, `verified_full_name`, `verified_date_of_birth` | UIDAI's values, kept until registration copies them (then wiped) |
| `consumed_at`, `consumed_by_partner_id` | used by this registration |

CHECKs: status list; attempts ≥ 0; `VERIFIED` ⇔ `verified_at` set; only a `VERIFIED` check can be consumed;
consumed time and partner set together.

*Why own tables instead of the worker's:* the worker staging tables belong to the kyc module and are tied to
worker rules. Modules never share tables (§2). Partner keeps its own, and **reuses the provider integration**
(`AadhaarKycPort`) through the kyc module's public API.

### 5.4 The rules in plain language

1. **The server decides the locked values.** The register request has no name, date of birth, mobile or
   Aadhaar field at all: they come from the proofs. A modified browser cannot change them.
2. **Each proof works once, and for 60 minutes after it was verified.** The registration consumes both in the
   same transaction that creates the partner. If registration fails (say the PAN is taken), nothing is
   written and both proofs stay usable — fix the form and submit again.
3. **Limits:** 10 minutes to enter each code; 5 wrong SMS codes, then request a new one; 3 wrong Aadhaar OTPs
   and the check fails for good. Sending: at most 3 SMS per number and 3 Aadhaar OTPs per Aadhaar per 10 min,
   and 10 of each per admin IP. The Redis key for the Aadhaar limit is the **hash**, never the number.
4. **Duplicates are refused before anything is sent:** the mobile of a partner who is not TERMINATED, the
   Aadhaar of any partner ever (409). No SMS or paid provider call is wasted.
5. **18+ everywhere:** manual registration, e-KYC (a minor's check fails at step 4), and edits. Someone born on
   29 February counts as 18 from 1 March in a non-leap year.
6. **Staged personal data does not linger after use:** the Aadhaar number is wiped when the check fails or is
   used; the verified name and date of birth are wiped when used. What stays: hash, provider reference,
   times, consent, which partner used it.
7. **The admin still checks the PAN.** Approval still needs *Verify KYC*, also for e-KYC partners.
8. **Edits remove marks that are no longer true:** a new mobile number is no longer "verified"; a new
   Aadhaar number, name or date of birth removes "Aadhaar verified by e-KYC".
9. **SMS text** is word for word the worker one ("Your Anytime Work verification code is …"): SMS in India
   must match a registered (DLT) template, and the provider sends every message under that one template.

### 5.5 Request flow — "register from e-KYC" (step 5)

```
POST /api/v1/admin/partners/intake/register        (Bearer <admin JWT>)
 │
 ├─ @PreAuthorize partner.create → else 403;  RegisterPartnerFromEkycRequest normalised, @Valid → else 400
 │
 ├─ AdminPartnerIntakeController.register → RegisterPartnerFromEkycCommand
 │     └─ PartnerIntakeService.register                       ── ONE transaction
 │          1. SELECT partner_mobile_otp … FOR UPDATE          (verified? unused? ≤ 60 min?)  → else 422
 │          2. SELECT partner_aadhaar_verification … FOR UPDATE (same checks)                → else 422
 │          3. PartnerService.register(name + DOB + Aadhaar from (2), mobile from (1), rest from the form)
 │               → the same steps as §4.9 (addresses, 18+, duplicates 409, default rule 422, 5 INSERTs)
 │               → partner.mobile_verified_at, partner_kyc.aadhaar_ekyc_* set
 │          4. both proofs: consumed_at + consumed_by_partner_id; Aadhaar number, name, DOB wiped
 │          5. COMMIT — or nothing at all
 └─ 200 { data: partner }
```

The manual form calls the very same `PartnerService.register` (with no proofs), so both ways share every
duplicate check, the default-rule binding and the history row — there is one registration, not two.

### 5.6 Why steps 1–4 run without a transaction

- **No database connection is held while a provider answers** (SMS gateway, UIDAI can take seconds). Each
  repository call commits on its own.
- **A wrong code must still count.** If step 2 or 4 ran in a transaction, the exception would roll back the
  attempt counter, and someone could guess forever. Without one, the counter is saved *before* the error is
  thrown. `PartnerIntakeIntegrationTest` proves the count really is in the database.
- **Two verifies of the same SMS code at once:** the entity's `version` column detects it; the loser retries
  against the fresh row (up to 5 times) and simply finds it verified.

### 5.7 Two admins at the same moment

| Situation | What protects it | Result for the slower one |
|---|---|---|
| Same proofs registered twice at once | `FOR UPDATE` on the SMS proof, always locked before the Aadhaar proof | waits, then 422 "already been used" |
| Same SMS code verified twice at once | optimistic `version` + retry | success (already verified) |
| Same Aadhaar OTP submitted twice at once | optimistic `version` | 409 (no retry: the provider OTP is single-use) |
| Same person added via e-KYC and manually at once | the unique hash/mobile indexes from S2 | 409 |

### 5.8 Errors you can get (new in S2b)

| Situation | HTTP | Code |
|---|---|---|
| bad mobile / 6-digit code / Aadhaar format; `consentGiven` false; DOB missing or in the future; gender missing | 400 | `VALIDATION_ERROR` |
| unknown, expired or used SMS code, or a wrong one (one message for all) | 400 | `VALIDATION_ERROR` |
| unknown, expired or already verified Aadhaar check | 400 | `VALIDATION_ERROR` |
| mobile of a live partner / Aadhaar of any partner (at send time, or at registration) | 409 | `CONFLICT` |
| too many sends; 5 wrong SMS codes; wrong Aadhaar OTP; check FAILED; under 18; provider gave no DOB / an unusable name | 422 | `BUSINESS_RULE_VIOLATION` |
| a proof not verified, already used, or verified over 60 minutes ago | 422 | `BUSINESS_RULE_VIOLATION` |

### 5.9 Who can do what

All five wizard endpoints need **`partner.create`** — the same permission as the manual form, because both
are just ways to add a partner. `AdminPartnerAuthorizationIntegrationTest` proves a viewer/editor is refused
on all five and a creator gets through.

### 5.10 Files

| File | Role |
|---|---|
| `db/migration/V83__partner_ekyc_intake.sql` | new columns, two staging tables, CHECKs |
| `partner/domain/PartnerMobileOtp.java`, `PartnerAadhaarVerification.java` (+ repositories) | staging entities with their own state rules (`markVerified`, `markFailed`, `markConsumed` wipes PII) |
| `partner/domain/PartnerGender.java`, `PartnerOtpPurpose.java`, `PartnerAadhaarVerificationStatus.java` | enums |
| `partner/domain/Partner.java`, `PartnerKyc.java` | new fields; "mark removed on edit" rules |
| `partner/application/PartnerIntakeService.java` | the wizard (§5.2, §5.4, §5.6) |
| `partner/application/PartnerService.java` | `register(PartnerRegistration)` — the one registration both ways use; edit rules |
| `partner/application/PartnerRegistration.java` | what a registration needs, incl. the optional proofs |
| `partner/application/PartnerChecks.java` | + the 18+ rule |
| `partner/api/admin/AdminPartnerIntakeController.java` | the 5 endpoints |
| `partner/api/admin/dto/*Intake*`, `Send…OtpRequest`, `Verify…OtpRequest`, `RegisterPartnerFromEkycRequest`, `Partner…ChallengeResponse`, `PartnerAadhaarVerificationResponse` | requests / responses |
| `kyc/application/AadhaarKycPort.java`, `kyc/infrastructure/SandboxAadhaarKycAdapter.java` | + `sendOtp(aadhaar, reason)`, so the provider records "Partner Registration KYC" (the worker call is unchanged) |

Reused, not rebuilt: `AadhaarKycPort` (stub locally, Sandbox when configured), `NotificationService.sendSms`,
`RateLimiter`, `HttpRequests.clientIp`, the app's `PasswordEncoder` (BCrypt), `GeographyLookupService`,
`PartnerEncryptedStringConverter` + `PartnerIdentityNumberHasher` from S2.

### 5.11 Tests

| Test | Kind | Proves |
|---|---|---|
| `PartnerIntakeServiceTest` (37) | unit (real BCrypt) | every step's order of checks, attempts, expiry, idempotent verify, retry on concurrent verify, consent, hash-only rate-limit keys, provider purpose, FAILED rules (3rd OTP, under 18, no DOB, long name), gender mapping, registration from server-side values, 60-minute window incl. the boundary, lock order, proofs untouched on refusal |
| `PartnerIntakeIntegrationTest` (12) | real PostgreSQL + stub provider | the whole flow; BCrypt hash and Aadhaar ciphertext on disk; wipe after use and after 3 failures; single use; **two racing registrations → exactly one partner**; refused registration keeps the proofs; 60-minute expiry; attempts saved although the call fails; duplicates refused before sending; several partners without email; e-KYC mark removed on name edit; V83's CHECKs |
| `PartnerServiceTest` (+9) | unit | 18+ boundary (17y364d refused, 18 today accepted), no email query without email, e-KYC registration marks, edit rules (marks removed / kept) |
| `PartnerKycServiceTest` (+2), `PartnerViewAssemblerTest` (+2), `PartnerRequestValidationTest` (+9) | unit | e-KYC mark vs Aadhaar/PAN edits; new view fields; new request rules |
| `AdminPartnerAuthorizationIntegrationTest` (+1) | real security | the five endpoints need `partner.create` |
| `SandboxAadhaarKycAdapterTest` (+2) | unit, mock HTTP | the worker purpose is unchanged; the partner purpose is sent |

### 5.12 Try it locally

1. Start the app (Flyway applies V83). Locally the SMS is **not sent**: the code appears in the app log as
   `[DEV SMS] to='98…' Your Anytime Work verification code is 123456 …`. The stub Aadhaar provider accepts
   only OTP **123456** and always returns "Stub Verified Worker", born 1995-01-01.
2. **ATW-Partner → Add Partner via Aadhaar e-KYC**: run the five requests in order (they save
   `{{partnerMobileOtpId}}`, `{{partnerAadhaarVerificationId}}` and `{{partnerId}}`).
3. The new partner is PENDING_APPROVAL with `mobileVerified: true` and `kyc.aadhaarVerifiedByEkyc: true`;
   **Verify KYC**, then **Change Status → ACTIVE**, as before.
4. Option B: **Partners → Register Partner** (now with `dateOfBirth`, `gender`, optional `fatherName` / `email`).

### 5.13 Known limits and decisions to revisit

- **Abandoned wizards keep staged data.** If an admin verifies an Aadhaar but never registers, that row keeps
  the encrypted Aadhaar number and the verified name/date of birth (the same is true of the worker wizard's
  staging table today). Recommended follow-up: a small daily job that wipes the personal data of unused rows
  older than a day (and the same for the worker table) — needs approval first.
- **State/city pre-fill is an exact name match.** UIDAI's spellings sometimes differ from masterdata
  ("Delhi" vs "NCT of Delhi"); then the ids are null and the admin picks. Good enough; an alias table would
  only be worth it if admins complain.
- **Rate limits fail open:** if Redis is down, `RateLimiter` allows the request (an existing, deliberate choice
  of the shared component — availability over strictness). The attempt limits in the database still apply.
- **The 60-minute window and the attempt limits are constants** in `PartnerIntakeService`. Move them to
  configuration only if the business wants to tune them per environment.
