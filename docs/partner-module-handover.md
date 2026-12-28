# Partner Module - Developer Handover

> **Status on 2026-12-28:** slices **S1, S2 and S2b are built and tested, but not committed** (branch `feature-amee`).
> Nothing about partners is in `develop` yet. Read section 16 before opening a pull request: the migration numbers
> must change first.

This document explains the whole Partner module as it exists in the code today: what it is for, how it is built,
which tables it uses, the rules it enforces, the decisions behind it, and what is left. It documents only what is
implemented.

| Read this... | ...for |
|---|---|
| This file | Architecture, data model, rules, security, decisions, review findings, pending work |
| [`partner-module-api-reference.md`](partner-module-api-reference.md) | Every endpoint: fields, types, examples, internal steps, tables touched, responses, every error message |
| [`partner-module-guide.md`](partner-module-guide.md) | Longer explanations written slice by slice while building (S1, S2, S2b) |
| `postman/ATW-Partner.postman_collection.json` | The 31 requests, ready to run, with saved example responses |
| Swagger UI `{{baseUrl}}/swagger-ui.html` | Live contract; tags start with `Partner - ` |

---

## Contents

1. [What the module is](#1-what-the-module-is)
2. [What is built and what is not](#2-what-is-built-and-what-is-not)
3. [Where the code lives](#3-where-the-code-lives)
4. [Architecture](#4-architecture)
5. [Authentication and authorization](#5-authentication-and-authorization)
6. [Database](#6-database)
7. [Business rules](#7-business-rules)
8. [End-to-end workflows](#8-end-to-end-workflows)
9. [Security design](#9-security-design)
10. [Concurrency and data integrity](#10-concurrency-and-data-integrity)
11. [Configuration](#11-configuration)
12. [Responses and errors](#12-responses-and-errors)
13. [Tests](#13-tests)
14. [Running it locally](#14-running-it-locally)
15. [Changes outside the partner module](#15-changes-outside-the-partner-module)
16. [Before the pull request](#16-before-the-pull-request)
17. [Decisions log](#17-decisions-log)
18. [Review findings](#18-review-findings)
19. [Pending work](#19-pending-work)
20. [How to extend](#20-how-to-extend)
21. [Glossary](#21-glossary)

---

## 1. What the module is

A **partner** (called "agent" in spec section 12) is an **individual** who brings companies and workers to Anytime
Work and earns a **commission**: a percentage of ATW's service fee.

- The **company share** is a % of ATW's fee on the companies the partner holds.
- The **worker share** is a % of ATW's fee on the workers the partner sourced. ATW pays this out of its own fee; the
  worker's pay is never reduced.
- A rule can cap the earning **per company per month**.

Each partner is bound to one **commission rule** at any date. Rules are named plans (e.g. "Pilot Standard 10/10").

Today the module covers the **admin side of setup**: commission rules, registering partners (two ways), their
profile, KYC, bank account, approval lifecycle, and the rule timeline. **No money is calculated or paid yet**. That
is Phase 2.

---

## 2. What is built and what is not

| Slice | Content | Migration (today) | State |
|---|---|---|---|
| **S1** | Commission rules: create, rename, make default, activate/deactivate, list | `V81__partner_commission_rule.sql` | Built, tested, uncommitted |
| **S2** | Partner core: manual registration, list/filters/export, profile, addresses, KYC, bank, status lifecycle, rule timeline, apply rule to all | `V82__partner.sql` | Built, tested, uncommitted |
| **S2b** | Second way to add a partner: mobile SMS code + Aadhaar e-KYC, name and date of birth locked to UIDAI's data | `V83__partner_ekyc_intake.sql` | Built, tested, uncommitted |
| S3 | Links: which partner holds which company, which partner sourced which worker | (planned V84, will be renumbered) | **Plan written, not approved, not started** |
| S4+ | Commission calculation, statements, payouts | - | Not started (Phase 2) |
| S5 | Partner portal login (mobile + SMS OTP) and portal APIs | - | Not started |

**31 admin endpoints** exist, in 5 controllers. There are no partner-portal endpoints yet: a partner cannot log in.

---

## 3. Where the code lives

Root package: `in.anytimework.atwbackend.partner` (about 6,100 lines in 108 files: 42 in `api`, 41 in
`application`, 25 in `domain`). There is no `infrastructure` package: the module has no external adapter of its
own. It uses other modules' ports (section 4.5).

```
partner/
├── api/admin/                          HTTP layer (thin)
│   ├── AdminPartnerCommissionRuleController   /api/v1/admin/partner-commission-rules     (8 endpoints)
│   ├── AdminPartnerController                 /api/v1/admin/partners                     (9 endpoints)
│   ├── AdminPartnerIntakeController           /api/v1/admin/partners/intake              (5 endpoints)
│   ├── AdminPartnerProfileController          /api/v1/admin/partners/{partnerId}/...     (6 endpoints)
│   ├── AdminPartnerRuleAssignmentController   /api/v1/admin/partners/{partnerId}/commission-rules (3)
│   ├── PartnerResponses                       View → Response mapping helpers (package-private)
│   └── dto/                                   35 request/response records + PartnerFieldRules (shared regexes)
├── application/                        Business logic
│   ├── PartnerService                  register, edit, list, export
│   ├── PartnerIntakeService            the e-KYC wizard (SMS code, Aadhaar OTP, register)
│   ├── PartnerStatusService            status lifecycle + history
│   ├── PartnerKycService               Aadhaar/PAN numbers + KYC verification
│   ├── PartnerBankDetailService        payout account + verification (penny drop / passbook)
│   ├── PartnerAddressService           PERMANENT / CURRENT addresses
│   ├── PartnerCommissionRuleService    the rule catalog
│   ├── PartnerRuleAssignmentService    rule timeline per partner, preview + apply to all
│   ├── PartnerFilterOptionsService     states/cities for the list filters
│   ├── PartnerViewAssembler            builds the full partner view; the ONLY place masking happens
│   ├── PartnerChecks                   shared find / lock / "not TERMINATED" / 18+ helpers
│   ├── PartnerSpecifications, PartnerCommissionRuleSpecifications   list filters (JPA Specifications)
│   └── *Command, *View, *Criteria, PartnerRegistration, ...          internal data carriers
└── domain/                             Entities, enums, repositories
    ├── Partner, PartnerKyc, PartnerBankDetail, PartnerAddress, PartnerStatusHistory
    ├── PartnerCommissionRule, PartnerRuleAssignment
    ├── PartnerMobileOtp, PartnerAadhaarVerification          (e-KYC staging, S2b)
    ├── 9 repositories, PartnerRuleCount (projection)
    └── enums: PartnerStatus, PartnerGender, PartnerAddressType, PartnerBankVerificationMethod,
               PartnerOtpPurpose, PartnerAadhaarVerificationStatus
```

Partner-specific security helpers live in `shared/security` (next to the worker and company equivalents):
`PartnerPiiEncryptionProperties`, `PartnerEncryptedStringConverter`, `PartnerIdentityNumberHasher`.

---

## 4. Architecture

### 4.1 Layers

```
 Admin UI / Postman
        │  HTTPS + "Authorization: Bearer <JWT>"
        ▼
 ┌─────────────────────────── Spring Security filter chain (shared) ───────────────────────────┐
 │ CorrelationIdFilter → JWT check (401) → AdminSessionPolicyFilter (401 SESSION_REVOKED / 403) │
 └──────────────────────────────────────────────┬──────────────────────────────────────────────┘
                                                ▼
  api/admin   Controller   @PreAuthorize(permission) → @Valid Request DTO → Command → service
                                                │
  application Service      @Transactional; business rules; locks; calls other modules' public APIs
                                                │
  domain      Entity + Repository   (Spring Data JPA; entities change state only through their own methods)
                                                │
                                        PostgreSQL (Flyway V81-V83)
```

**Rule of thumb:** controllers contain no business logic. Services decide. Entities protect their own state. The
database constraints are the last safety net.

### 4.2 The five kinds of objects, and why

| Object | Where | Example | Why it exists |
|---|---|---|---|
| **Request DTO** | `api/admin/dto` | `CreatePartnerRequest` | The JSON shape. Bean Validation annotations, plus a constructor that **normalises** values (trims, uppercases the PAN, removes Aadhaar spaces, lowercases the email) before validation |
| **Command** | `application` | `CreatePartnerCommand` | What the service needs, without HTTP or JSON details |
| **Entity** | `domain` | `Partner` | One table row. No public setters: changes go through methods like `changeStatus(...)` |
| **View** | `application` | `PartnerView` | What the service returns. Sensitive numbers are already masked here |
| **Response DTO** | `api/admin/dto` | `PartnerResponse` | The JSON that leaves the server |

The API contract (DTOs) can change without touching business logic, and entities are never serialized directly, so
no internal column can leak by accident.

### 4.3 One request from start to end: "register a partner manually"

```
POST /api/v1/admin/partners  { fullName, dateOfBirth, ..., aadhaarNumber, panNumber, permanentAddress }
 1. Filters: correlation id → JWT valid? → admin still ACTIVE and security version unchanged?
 2. AdminPartnerController.create
      @PreAuthorize("@authz.has('partner.create')")         → 403 if missing
      CreatePartnerRequest constructor normalises; @Valid    → 400 + fieldErrors
      builds CreatePartnerCommand
 3. PartnerService.create → register(...)                   @Transactional (all or nothing)
      addresses valid?           GeographyLookupService (masterdata)     → 400
      18 or older?               PartnerChecks.isAdult                    → 422
      mobile / email free?       PartnerRepository                        → 409
      Aadhaar / PAN free?        PartnerIdentityNumberHasher + PartnerKycRepository  → 409
      default rule exists?       PartnerCommissionRuleRepository          → 422
      partner_code = "PRT" + nextval('partner_code_seq')
      INSERT partner, partner_kyc (encrypted), partner_address,
             partner_rule_assignment (default rule, today), partner_status_history
 4. PartnerViewAssembler.toView → masks numbers unless the caller has partner.view_sensitive
 5. PartnerResponses → PartnerResponse → ApiResponse.ok(...) → 200 JSON
 Any exception → GlobalExceptionHandler → { success:false, error:{ code, message, ... } }, and the transaction rolls back
```

### 4.4 Controller → service → repository → table map

| Controller | Service(s) | Repositories / tables written |
|---|---|---|
| `AdminPartnerCommissionRuleController` | `PartnerCommissionRuleService`; `PartnerRuleAssignmentService` (preview, apply) | `partner_commission_rule`; `partner_rule_assignment` (apply) |
| `AdminPartnerController` | `PartnerService`, `PartnerStatusService`, `PartnerFilterOptionsService` | `partner`, `partner_kyc`, `partner_address`, `partner_rule_assignment`, `partner_status_history` |
| `AdminPartnerIntakeController` | `PartnerIntakeService` → `PartnerService.register` | `partner_mobile_otp`, `partner_aadhaar_verification` + everything registration writes |
| `AdminPartnerProfileController` | `PartnerAddressService`, `PartnerKycService`, `PartnerBankDetailService` | `partner_address`, `partner_kyc`, `partner_bank_detail` |
| `AdminPartnerRuleAssignmentController` | `PartnerRuleAssignmentService` | `partner_rule_assignment` |

`PartnerViewAssembler` (used by `PartnerService`, `PartnerStatusService`, `PartnerKycService`,
`PartnerBankDetailService`) only **reads** `partner_kyc`, `partner_bank_detail`, `partner_address`,
`partner_rule_assignment`, `partner_commission_rule`.

### 4.5 What the module uses from other modules

The module never touches another module's tables, entities or repositories. It only calls their **public**
interfaces. `ModularityTests` (Spring Modulith) checks this on every test run.

| Used | From module | What for |
|---|---|---|
| `GeographyLookupService` (`stateExists`, `cityExists`, `cityBelongsToState`, `listStates`, `listCitiesByIds`, name lookups) | masterdata | Validate addresses; filter-option names; map e-KYC state/district to ids |
| `AadhaarKycPort` (`sendOtp`, `verifyOtp`), `AadhaarVerifiedDetails` | kyc | Aadhaar e-KYC (stub locally, Sandbox when configured) |
| `NotificationService.sendSms` | notification | The intake SMS code |
| `BankVerificationPort`, `BankVerificationResult` | worker | Penny-drop bank check (the port is owned by the worker module today) |
| `AdminActorLookupService` | identity | Admin names for "verified by", "changed by", "assigned by" |
| `CurrentAdmin` | shared (`shared.security.jwt`) | Who is calling (id, email) |
| `PermissionChecker` (`@authz`), `RateLimiter`, `HttpRequests`, `PiiMasking`, `PiiEncryptor` | shared | Permissions, rate limits, client IP, masking, encryption |
| `ApiResponse`, `PageResponse`, `BulkActionResult`, exceptions, `BaseEntity`, `Specifications`, `SortValidation`, `DistinctColumnValues`, `ExcelWriter`, `ActorRef`, `Address`, `ActiveStatus` | shared | Common building blocks, reused rather than duplicated |

Nothing outside `partner` depends on `partner` yet.

---

## 5. Authentication and authorization

### 5.1 Authentication (shared, nothing partner-specific)

1. The admin logs in (`POST /api/v1/admin/auth/login` then `/verify-otp`) and receives a JWT access token
   (15 minutes by default, `JWT_ACCESS_TTL`) and a refresh token.
2. Every partner endpoint is outside the public paths, so Spring Security requires a valid token. No or bad
   token → **401 `UNAUTHENTICATED`**.
3. `AdminSessionPolicyFilter` checks that the admin is still `ACTIVE` and that the token's security version still
   matches (a password reset or change invalidates older tokens) → **401 `SESSION_REVOKED`**. If the admin must
   change their password → **403 `MUST_CHANGE_PASSWORD`**.
4. The token's authorities (role + permission codes) are what `@PreAuthorize` checks.

### 5.2 Authorization: the permissions

Every endpoint has a `@PreAuthorize` on its controller method. `@authz.has('x')` is true for a **Super Admin** or
for an admin holding exactly the code `x`. `@authz.isSuperAdmin()` is true **only** for a Super Admin.

| Permission code | Seeded by | Gives access to |
|---|---|---|
| `partner.view` | V81 | Every read: rules list/detail/preview, partner list/detail/filters/history, addresses, rule timeline |
| `partner.create` | V82 | Manual registration + all 5 e-KYC intake endpoints |
| `partner.edit` | V82 | Edit profile, set address, correct KYC numbers, set bank account |
| `partner.verify` | V82 | Verify KYC, verify bank account |
| `partner.manage_status` | V82 | Change status, bulk change status |
| `partner.view_sensitive` | V82 | Full (unmasked) Aadhaar, PAN and account numbers in responses |
| `partner.export` | V82 | Excel export |
| **Super Admin only** | - | Create / rename / make default / activate-deactivate a rule; apply a rule to all partners; schedule or cancel a partner's rule change |

- The migrations **only create** the permission codes. They are granted to **no role**. A Super Admin can use
  everything. Other staff need a role that includes these codes (built through the RBAC admin APIs).
- Commission terms are money decisions, so all rule writes are Super Admin only (approved 2026-12-21).
- `partner.verify` is separate from `partner.edit`, so the person who types the numbers needn't be the one who
  confirms them.
- **Resource-level access:** partners are platform-level records with no company owner. Any admin with the
  permission can see any partner. No tenant isolation applies.

### 5.3 Masking of sensitive data

- `PartnerViewAssembler` is the single place masking happens. It checks `partner.view_sensitive` once per request.
- Without that permission: Aadhaar `********0123`, PAN `******234F`, account number `*******5678` (last 4 kept,
  `PiiMasking.maskTail`). IFSC, names and addresses are not masked.
- **Excel export never contains Aadhaar, PAN or account numbers**, whatever the permission.
- List rows (`PartnerSummaryResponse`) have no KYC or bank numbers at all.

---

## 6. Database

### 6.1 The nine tables

```
                      partner_commission_rule (S1)
                        ▲                 ▲
          RESTRICT      │                 │
 partner_rule_assignment┘                 │ (is_default: exactly one ACTIVE default)
        │ CASCADE
        ▼
     partner ◄──CASCADE── partner_kyc            (1 : 0..1 in DB, always 1 in practice)
        ▲    ◄──CASCADE── partner_bank_detail    (1 : 0..1)
        │    ◄──CASCADE── partner_address        (1 : 0..2, one per type) ──RESTRICT──► state, city (masterdata)
        │    ◄──CASCADE── partner_status_history (1 : many)
        │
        └─── consumed_by_partner_id (CASCADE) ── partner_mobile_otp, partner_aadhaar_verification (S2b staging)

 *_by_admin_id columns → admin_user (ON DELETE SET NULL; the email is also snapshotted in status history)
```

Every table has a UUID primary key, `created_at`, `updated_at`, `created_by`, `updated_by` (auditing from
`BaseEntity`) and `version` (optimistic locking). Rows are never deleted by the API.

### 6.2 Table by table

**`partner_commission_rule`** (V81). The plan catalog.

| Column | Type | Rule |
|---|---|---|
| `name` | VARCHAR(100) | Unique ignoring case (`uq_partner_commission_rule_name` on `lower(name)`) |
| `description` | VARCHAR(500) | Optional |
| `company_share_percent`, `worker_share_percent` | NUMERIC(5,2) | Each 0-100; together ≤ 100 (CHECKs). Never updated by the code |
| `monthly_cap_per_company` | NUMERIC(12,2) | NULL = no cap; otherwise > 0. Never updated |
| `is_default` | BOOLEAN | Partial unique index `uq_partner_commission_rule_default` (only one TRUE); a default must be ACTIVE (CHECK) |
| `status` | VARCHAR(20) | ACTIVE / INACTIVE |

**`partner`** (V82 + V83). One row per person.

| Column | Type | Rule |
|---|---|---|
| `partner_code` | VARCHAR(20) | Unique; `PRT` + 7 digits from sequence `partner_code_seq` |
| `full_name` | VARCHAR(150) | Required |
| `date_of_birth` | DATE | Required (V83) |
| `gender` | VARCHAR(10) | MALE / FEMALE / OTHER (V83) |
| `father_name` | VARCHAR(150) | Optional (V83) |
| `mobile_number` | VARCHAR(20) | Unique among non-TERMINATED partners (`uq_partner_mobile_number_live`) |
| `mobile_verified_at` | TIMESTAMPTZ | Set by the e-KYC way; cleared when the mobile changes (V83) |
| `email` | VARCHAR(320) | Optional since V83; must be lowercase (CHECK); unique among non-TERMINATED (`uq_partner_email_live`) |
| `work_experience_years` | INT | 0-70, optional |
| `status` | VARCHAR(30) | PENDING_APPROVAL / ACTIVE / SUSPENDED / REJECTED / TERMINATED |
| `status_reason` | VARCHAR(500) | Reason of the latest change |
| `approved_at` | TIMESTAMPTZ | CHECK: set exactly when status is ACTIVE, SUSPENDED or TERMINATED |

Indexes: `idx_partner_status`, `idx_partner_created_at`, plus the two partial unique indexes.

**`partner_kyc`** (V82 + V83). Exactly one per partner (created at registration).
- `aadhaar_number`, `pan_number`: **ciphertext** (AES-256-GCM), VARCHAR(255).
- `aadhaar_number_hash`, `pan_number_hash`: HMAC-SHA256 hex (64). **Unique across all partners**, TERMINATED
  included.
- `verified_at`, `verified_by_admin_id`: the admin's KYC check.
- `aadhaar_ekyc_verified_at`, `aadhaar_ekyc_reference`: the e-KYC mark (V83). CHECK: both set or both null.
- Unique on `partner_id`.

**`partner_bank_detail`** (V82). 0 or 1 per partner.
- `account_holder_name`, `bank_name` (150), `account_number` (**ciphertext**), `ifsc_code` (15).
- `verification_method` (PENNY_DROP / PASSBOOK), `verification_ref`, `verified_at`, `verified_by_admin_id`.
  CHECK: method set exactly when `verified_at` is set.
- `payout_hold_until` NOT NULL: set to now + 24 h on every real change.

**`partner_address`** (V82). 0-2 per partner.
- `address_type` PERMANENT / CURRENT; UNIQUE (`partner_id`, `address_type`).
- `line1` (required), `line2`, `state_id`, `city_id` (required, FK to masterdata, ON DELETE RESTRICT), `pincode`.
- `latitude`, `longitude`, `formatted_address` exist (shared `Address` shape) but no API sets them yet.

**`partner_status_history`** (V82). Append-only audit of status changes.
- `from_status` (NULL for the registration row), `to_status`, `reason`, `changed_by_admin_id`,
  `changed_by_admin_email` (snapshot, survives admin deletion).
- Index (`partner_id`, `created_at` DESC).

**`partner_rule_assignment`** (V82). The rule timeline.
- `commission_rule_id` (FK RESTRICT: a used rule can never be deleted), `effective_from` DATE, `status`
  ACTIVE / INACTIVE, `reason`, `assigned_by_admin_id`, `cancelled_at`, `cancelled_by_admin_id`, `cancel_reason`.
- CHECK: INACTIVE exactly when `cancelled_at` is set.
- `uq_partner_rule_assignment_active_date`: one ACTIVE change per partner per date.
- Indexes (`partner_id`, `effective_from` DESC) and on `commission_rule_id`.

**`partner_mobile_otp`** (V83). Staging for the SMS code.
- `purpose` (only INTAKE today), `mobile_number`, `code_hash` (BCrypt, never the code), `expires_at`, `attempts`,
  `verified_at`, `consumed_at`, `consumed_by_partner_id`.
- CHECKs: attempts ≥ 0; consumed only if verified; consumed time and partner set together.

**`partner_aadhaar_verification`** (V83). Staging for the e-KYC check.
- `aadhaar_number` (ciphertext, **nullable**: wiped on failure or use), `aadhaar_number_hash`,
  `provider_reference_id`, `status` OTP_SENT / VERIFIED / FAILED, `expires_at`, `attempts`, `consent_given_at`
  NOT NULL, `consent_ip`, `verified_at`, `verified_full_name`, `verified_date_of_birth`, `consumed_at`,
  `consumed_by_partner_id`.
- CHECKs: VERIFIED exactly when `verified_at` is set; consumed only if VERIFIED; consumed time and partner set
  together.

### 6.3 Why some choices were made

| Choice | Reason |
|---|---|
| Rule terms never editable | A commission computed last month must still be explainable from the rule it used |
| Timeline of assignments instead of a `rule_id` column on `partner` | "Which rule on date D?" = latest ACTIVE row with `effective_from ≤ D`. Future changes need no scheduled job, and history is kept |
| Mobile/email unique only among non-TERMINATED | A terminated partner's phone number can be reused by a new person |
| Aadhaar/PAN unique forever | One real person = one partner, even after termination |
| Hash columns next to ciphertext | AES-GCM output is random each time, so a duplicate cannot be found by comparing ciphertexts. The HMAC hash makes the unique index possible without storing the number in clear |
| Separate address table | Same pattern as workers; two typed addresses per partner; filterable by state/city |
| Staging tables for OTP / e-KYC | A proof can be created, verified and consumed exactly once, and survives between requests without server memory (stateless instances) |

---

## 7. Business rules

Every rule below is enforced in code. The **source** column says who decided it.

### 7.1 Commission rules

| Rule | Source |
|---|---|
| `company_share + worker_share ≤ 100`; each 0-100 with 2 decimals; cap > 0 or none | Spec 12 (draft), approved 2026-12-21 |
| Percentages and cap can never change; only name and description | Approved 2026-12-21 |
| Name unique ignoring case | Design |
| Exactly one default rule; it must be ACTIVE; it cannot be deactivated | Approved 2026-12-21 |
| No partner can be registered until a default rule exists (422) | Design |
| INACTIVE rules cannot be assigned or made default; partners already on them keep them | Approved 2026-12-21 |

### 7.2 Registering a partner (both ways)

| Rule | Source |
|---|---|
| Individuals only, no business/firm partners | User, 2026-12-21 |
| Two ways: manual entry, or SMS code + Aadhaar e-KYC | User, 2026-12-24 |
| 18 or older on the India date (29 Feb birthday → 18 on 1 Mar) | Developer, 2026-12-24 |
| PAN must be an individual's (4th character `P`) | Design (individuals only) |
| Email optional | User, 2026-12-24 |
| Mobile and email unique among non-TERMINATED partners; Aadhaar and PAN unique among all partners forever | Design |
| New partner: status PENDING_APPROVAL, bound to the default rule **from today**, code `PRTnnnnnnn`, first history row | Design |
| e-KYC way: name and date of birth come from UIDAI and are not in the register request (locked); no photo is stored | User, 2026-12-24 |
| e-KYC way: proofs expire 10 minutes after sending and must be used within 60 minutes of verifying; each is usable once | Design (S2b plan, approved) |
| e-KYC way: the admin still checks the PAN (KYC not auto-verified) | User, 2026-12-24 |
| Work experience in whole years (0-70) | User, 2026-12-22 |

### 7.3 Status lifecycle

```
                 ┌──────── resubmit ─────────┐
                 ▼                           │
   (register) PENDING_APPROVAL ──reject*──► REJECTED
                 │
              approve (KYC must be verified)
                 ▼
               ACTIVE ◄──reinstate── SUSPENDED
                 │  └────suspend*────►   │
                 │                       │
                 └──terminate*──► TERMINATED ◄──terminate*──┘     (* = reason required)
```

| Rule | Source |
|---|---|
| Only the moves above; anything else (including "already in that status") is 400 | Design, approved 2026-12-22 |
| Reason required for REJECTED, SUSPENDED, TERMINATED | Design |
| Approval needs verified KYC (checked only on PENDING_APPROVAL → ACTIVE) | Design |
| `approved_at` = first approval, never changes | Design |
| TERMINATED is final: every write endpoint for that partner returns 422 | Design |
| Every change writes a history row in the same transaction | Design |

### 7.4 KYC, bank and addresses

| Rule | Source |
|---|---|
| Changing the Aadhaar or PAN to a **different** number clears the KYC verification; a new Aadhaar also clears the e-KYC mark; re-sending the same numbers changes nothing | Design |
| Editing the name or date of birth clears the e-KYC mark (not the admin's verification) | Design (S2b) |
| Editing the mobile number clears `mobile_verified_at` | Design (S2b) |
| Bank verification method chosen by the admin: PENNY_DROP or PASSBOOK | User, 2026-12-23 |
| Any real bank change clears verification and sets a 24 h payout hold | Design |
| Penny drop: holder name must match (case and spaces ignored), else 409 | Design |
| Two addresses at most: PERMANENT and CURRENT; city must belong to the state | User, 2026-12-22 |

### 7.5 Rule timeline

| Rule | Source |
|---|---|
| A change is always future-dated (tomorrow or later, India date) | Design, approved |
| One ACTIVE change per partner per date | Design |
| Only an UPCOMING change can be cancelled; cancelled rows are kept | Design |
| "Apply to partners" covers everyone except TERMINATED; skips partners with a different change on that date; safe to re-run | User, 2026-12-23 |
| New partners = make default; existing partners = apply to partners (two separate actions) | Design |

---

## 8. End-to-end workflows

### 8.1 First-time setup (once per environment)

1. Super Admin: **Create Commission Rule** (A3) → **Make Rule Default** (A5).
2. (Optional) create roles with the `partner.*` permissions for staff (RBAC module).

### 8.2 Add a partner manually, then approve

1. **Register Partner** (B4) → partner `PENDING_APPROVAL`, KYC unverified, default rule from today.
2. (Optional) **Set Address** (D2), **Set Payout Bank Account** (D5) → **Verify Payout Bank Account** (D6).
3. An admin with `partner.verify` checks the documents → **Verify KYC** (D4).
4. **Change Partner Status** → `ACTIVE` (B6). `approved_at` is set.

### 8.3 Add a partner via Aadhaar e-KYC

```
C1 send SMS code ─► partner_mobile_otp (code hash)          SMS "Your Anytime Work verification code is ..."
C2 verify code   ─► partner_mobile_otp.verified_at
C3 send Aadhaar OTP (consent) ─► provider sendOtp ─► partner_aadhaar_verification (encrypted Aadhaar, OTP_SENT)
C4 verify Aadhaar OTP ─► provider verifyOtp ─► VERIFIED + verified name / DOB; returns pre-fill data
C5 register (PAN, gender, email, address, ...) ─► locks both proofs ─► PartnerService.register(...)
                                                 ─► both proofs consumed, staged Aadhaar/name/DOB wiped
then: D4 Verify KYC (PAN check) ─► B6 ACTIVE
```

### 8.4 Change a partner's commission

- **One partner:** **Schedule a Rule Change** (E2) for a future date. **Cancel** (E3) before it starts if needed.
  **Partner Rule Timeline** (E1) shows CURRENT / UPCOMING / PAST / CANCELLED.
- **Everyone:** **Preview** (A7) → **Apply a Rule to All Partners** (A8). For new partners as well, also
  **Make Rule Default** (A5).

### 8.5 Suspend, reinstate, terminate

B6 (or B7 in bulk) with a reason. TERMINATED cannot be undone, and the partner becomes read-only. The mobile and
email become free for a new partner, but the Aadhaar and PAN stay blocked.

---

## 9. Security design

| Topic | What the code does |
|---|---|
| Encryption at rest | Aadhaar, PAN, account number and the staged e-KYC Aadhaar: AES-256-GCM, random 12-byte IV, stored as `base64(iv‖ciphertext‖tag)`, by `PartnerEncryptedStringConverter` (`@Convert` per field) with the **partner's own key** (`partnerPiiEncryptor` bean), separate from the worker and admin keys |
| Duplicate detection without clear text | `PartnerIdentityNumberHasher`: HMAC-SHA256 over the normalised number (whitespace removed, uppercase), using the partner key. Same pattern as the worker and company hashers |
| Startup guard | `StartupSecurityValidator` refuses to start outside the `local`/`test` profiles if `PARTNER_PII_ENCRYPTION_KEY` is missing, is the committed local-dev value, is not base64, or does not decode to 32 bytes |
| Masking | Section 5.3. Export never includes the numbers |
| SMS code | 6 digits from `SecureRandom`; only a BCrypt hash is stored; 10-minute expiry; max 5 tries; used once |
| Aadhaar OTP | Max 3 tries (the 3rd provider error fails the check); 10-minute expiry; consent time and IP stored |
| Rate limits (Redis) | Per 10 minutes: 3 SMS per mobile, 10 per admin IP; 3 Aadhaar OTPs per Aadhaar **hash**, 10 per IP. Redis keys never contain the Aadhaar number |
| Data minimisation | A failed e-KYC check wipes the encrypted Aadhaar; a used one wipes the Aadhaar, verified name and date of birth. Gender, father's name and address from UIDAI are returned for pre-fill but never stored by the e-KYC step. No photo is stored |
| No trust in the browser | The e-KYC register request has no name / DOB / mobile / Aadhaar fields: the server reads them from the proofs |
| Paid provider protection | Every cheap check (consent, duplicate, rate limit) runs **before** the Aadhaar provider is called |
| Audit | Status history (with admin email snapshot), `verified_by_admin_id`, `assigned_by_admin_id`, `cancelled_by_admin_id`, plus `created_by` / `updated_by` on every row |
| Error safety | Unexpected errors return a generic 500 `INTERNAL_ERROR`; details only in the server log. Every bad-code case of C2 gives the same message |

---

## 10. Concurrency and data integrity

| Situation | Protection |
|---|---|
| Two admins edit the same partner | Every write locks the partner row (`SELECT ... FOR UPDATE` via `findByIdForUpdate`) for the whole transaction; `@Version` is the backstop (409) |
| Two admins register the same person at once | Friendly 409 checks first; the partial unique indexes are the real guarantee (409 `CONFLICT`) |
| Two Super Admins switch the default rule | Rule row lock + flush old default before setting the new one + partial unique index |
| Bulk status on overlapping sets | Ids processed in sorted order → no deadlock |
| Apply rule to 1,000 partners | One short transaction per partner: a failure affects only that partner; re-running is safe |
| Penny drop while someone edits the account | Provider call outside any transaction; afterwards the row's `version` is compared → 409 "verify again" |
| Same SMS code verified twice at once | `@Version` + up to 5 retries; "already verified" counts as success |
| Same e-KYC proof used by two registrations | Both proofs locked in a fixed order (SMS first, then Aadhaar) inside the registration transaction |
| Partial registration | One transaction: partner, KYC, addresses, rule assignment, history and proof consumption all commit together or not at all |
| Money values | `BigDecimal` / `NUMERIC` only, with explicit scale (`@Digits`) |

---

## 11. Configuration

Only names are listed here. Values live in environment variables / Key Vault, never in documents.

| Setting (property / env var) | Used for | Default |
|---|---|---|
| `atw.security.partner-pii-encryption.key` / `PARTNER_PII_ENCRYPTION_KEY` | Encrypting and hashing partner Aadhaar, PAN, account numbers. Base64 of 32 random bytes. **Required outside local/test** | Empty in `application.properties`; a committed dev-only value in `application-local.properties` and `application-test.properties` |
| `atw.aadhaar-kyc.provider` / `AADHAAR_KYC_PROVIDER` | `stub` (fixed answer, OTP `123456`) or `sandbox` | `stub` |
| `atw.bank-verification.provider` / `BANK_VERIFICATION_PROVIDER` | `stub` (always confirms) or `sandbox` | `stub` |
| `atw.sms.provider` | `log` (writes `[DEV SMS] ...` to the log) or `exotel` | `log` |
| `atw.security.jwt.access-ttl` / `JWT_ACCESS_TTL` | Access-token lifetime | `PT15M` |
| `spring.data.web.pageable.default-page-size` / `max-page-size` | List paging | 100 / 500 |

> **Deployment blocker:** `PARTNER_PII_ENCRYPTION_KEY` must exist in the Azure environment (Key Vault /
> Container App settings) **before** this code reaches `develop`, which auto-deploys. Without it the app refuses to
> start. Azure configuration is owned by Rahul. Generate a new key per environment and never reuse the local one.
> The same key is used for encryption and for the uniqueness hashes. Changing it later needs a data migration
> (re-encrypt and re-hash every row), and no tool for that exists today.

---

## 12. Responses and errors

Full details are in the API reference ("Conventions"). The essentials:

- Success: `{ "success": true, "data": ... }`. Failure: `{ "success": false, "error": { code, message, fieldErrors?, timestamp, traceId } }`.
- **Null fields are omitted** from all JSON (`default-property-inclusion=non_null`). The frontend must treat a
  missing field as null.
- The HTTP status says what kind of problem it is: 400 validation, 401 not signed in, 403 no permission, 404 not
  found, 409 conflict/duplicate, 422 business rule, 500 unexpected.
- Messages are written for humans and are safe to show in the UI. The API reference lists every message per
  endpoint.

---

## 13. Tests

**16 test files, 195 test methods** under `src/test/java/.../partner` and `shared/security`:

| File | Type | Methods | Covers |
|---|---|---|---|
| `PartnerRequestValidationTest` | Unit | 17 | DTO validation and normalisation |
| `PartnerServiceTest` | Unit (Mockito) | 22 | Register, edit, duplicates, 18+, list, export |
| `PartnerIntakeServiceTest` | Unit | 37 | SMS code, Aadhaar OTP, attempts, expiry, consumption, gender/state mapping |
| `PartnerStatusServiceTest` | Unit | 8 | Transitions, reasons, KYC gate, bulk |
| `PartnerKycServiceTest` | Unit | 10 | Number changes, verification reset |
| `PartnerBankDetailServiceTest` | Unit | 11 | Upsert, hold, passbook, penny drop, name mismatch, concurrent edit |
| `PartnerAddressServiceTest` | Unit | 5 | Address validation, upsert |
| `PartnerCommissionRuleServiceTest` | Unit | 16 | Shares, names, default switching, deactivation |
| `PartnerRuleAssignmentServiceTest` | Unit | 16 | Assign, cancel, states, preview, apply |
| `PartnerViewAssemblerTest` | Unit | 7 | Masking, current rule, names |
| `PartnerIdentityNumberHasherTest` | Unit | 4 | Normalisation, determinism |
| `PartnerCommissionRuleIntegrationTest` | Integration (real PostgreSQL) | 6 | Default switching (also concurrent), DB CHECKs and unique indexes, case-insensitive names |
| `PartnerIntegrationTest` | Integration | 13 | Ciphertext on disk + masking, registration, duplicates (service and DB), concurrent registration, lifecycle, TERMINATED read-only, DB CHECKs, addresses, penny drop + hold, rule timeline, apply = preview, filters, export without identity numbers |
| `PartnerIntakeIntegrationTest` | Integration | 12 | Whole e-KYC flow + wiping, single-use proofs, racing registrations, retry after a refusal, 60-minute window, wrong-code counting, 3 wrong Aadhaar OTPs, duplicates refused before SMS/provider, partners without email, e-KYC mark removal, DB CHECKs |
| `AdminPartnerAuthorizationIntegrationTest` | Integration (HTTP) | 7 | 403 per permission, `view_sensitive` unmasking, edit vs verify, Super-Admin-only rule changes, intake needs `partner.create` |
| `AdminPartnerCommissionRuleAuthorizationIntegrationTest` | Integration (HTTP) | 4 | Super-Admin-only writes |

(Parameterized tests run more cases than their method count.)

**Last recorded runs: 2026-12-24.** Full suite: `Tests run: 3090, Failures: 0, Errors: 0, Skipped: 0`. Partner and
related subset: `Tests run: 237, Failures: 0`. No partner source file has changed since that run (checked by file
timestamps on 2026-12-28). **The tests were not re-run on 2026-12-28.** Re-run them before the pull request.

How to run (local test database, see section 14):

```
SPRING_DATASOURCE_URL=jdbc:postgresql://localhost:5432/atw_rahul_test REDIS_PORT=6380 ./mvnw -o test
```

---

## 14. Running it locally

1. PostgreSQL with database `atw_rahul`; Redis on 6380 (`docker compose up -d redis`; without Redis the app runs
   and rate limits are simply not enforced).
2. Start: `DB_URL=jdbc:postgresql://localhost:5432/atw_rahul REDIS_PORT=6380 SERVER_PORT=8090 ATW_FACE_AUTH_PROVIDER=stub ./mvnw spring-boot:run`
   (port 8090 because 8080 is busy on this machine). Flyway applies V81-V83 on start.
3. Swagger: `http://localhost:8090/swagger-ui.html`. Postman: import `ATW-Partner.postman_collection.json` and the
   `ATW-Local` environment, set `baseUrl` to `http://localhost:8090`.
4. Log in as the local Super Admin (the local profile returns the login OTP as `testOtp`).
5. Local behaviour: SMS codes appear in the log as `[DEV SMS] ...`; the Aadhaar stub accepts only OTP `123456` and
   always returns the same person ("Stub Verified Worker", born 1995-01-01, Delhi / New Delhi); the bank stub always
   confirms the account.

---

## 15. Changes outside the partner module

All are **additions**, and existing callers behave as before (14 files, +157 / −7 lines; the 7 removed lines were
replaced by updated versions: the Sandbox OTP request now passes the caller's reason, a reworded Javadoc in
`PiiEncryptionConfig`, and two constructor calls in `StartupSecurityValidatorTest`).

| File | Change | Why |
|---|---|---|
| `shared/security/PartnerPiiEncryptionProperties` (new) | Binds `atw.security.partner-pii-encryption.key` | Partner key |
| `shared/security/PartnerEncryptedStringConverter` (new) | JPA converter using the partner encryptor | Encrypt partner columns |
| `shared/security/PartnerIdentityNumberHasher` (new) | HMAC hasher with the partner key | Uniqueness without clear text |
| `shared/security/PiiEncryptionConfig` | + `partnerPiiEncryptor` bean | Separate key per data set |
| `identity/infrastructure/StartupSecurityValidator` | + checks the partner key | Never start without encryption |
| `kyc/application/AadhaarKycPort` | + default method `sendOtp(aadhaar, reason)` | Partner sends its own consent reason ("Partner Registration KYC"); existing callers unchanged |
| `kyc/infrastructure/SandboxAadhaarKycAdapter` | Sends the given reason | Same |
| `masterdata/.../GeographyLookupService` (+Impl), `CityRepository` | + `cityBelongsToState` / `existsByIdAndStateId` | Address validation |
| `application.properties` | + partner key line (env var, empty default) | Config |
| `application-local.properties`, `src/test/resources/application-test.properties` | + a dev-only partner key | Local/test runs |
| 3 existing test classes | + tests for the above | Coverage |
| `postman/ATW-Local.postman_environment.json` | + 5 partner variables | Postman |

---

## 16. Before the pull request

> **High priority.** `develop` now contains Rahul's migrations **V81-V85** (payroll). The partner migrations use
> the same numbers (V81-V83). Merging as is would break Flyway.

Checklist (the user decided on 2026-12-26 to do the sync later, right before the PR):

1. `git pull` `develop` into `feature-amee` and resolve the overlapping files (expected: `application.properties`,
   `application-local.properties`, `application-test.properties`).
2. Rename the partner migrations to the next free numbers after `develop`'s highest, keeping their order (rules →
   partner → e-KYC intake). Update any doc that names them.
3. Local databases `atw_rahul` and `atw_rahul_test` already recorded V81-V83 as the *partner* scripts. Reset only the
   partner objects and their Flyway history rows. This needs the user's approval and is never done on a shared DB.
4. Run the full test suite, including `ModularityTests`.
5. Ask Rahul to add `PARTNER_PII_ENCRYPTION_KEY` to the Azure dev environment **before** merging.
6. Regenerate or review the Postman collection and the docs if anything changed.
7. Commit and push to `feature-amee` only when the user says so, then open a PR `feature-amee` → `develop`.

---

## 17. Decisions log

| Date | Decision | By |
|---|---|---|
| 2026-12-21 | Partners are **individuals only** | User |
| 2026-12-21 | ATW pays the worker-side commission out of its own fee | User |
| 2026-12-21 | Phase 1 = setup only; commission money in Phase 2 | User |
| 2026-12-21 | Spec section 12 used as draft rules; rule writes Super Admin only | User approved plan |
| 2026-12-22 | Portal login backend is part of Phase 1 (built later as S5) | User |
| 2026-12-22 | Work experience in whole years; separate address table (PERMANENT + CURRENT) | User |
| 2026-12-23 | Don't commit yet | User |
| 2026-12-23 | Admin picks the bank verification method (penny drop / passbook) | User |
| 2026-12-23 | "Apply to partners" covers all except TERMINATED | User |
| 2026-12-24 | Two ways to add a partner (e-KYC or manual), like workers | User |
| 2026-12-24 | Portal login will be **mobile + SMS OTP** (not email) | User |
| 2026-12-24 | e-KYC: no photo (show the name instead); lock name and DOB; admin still checks PAN; email optional | User |
| 2026-12-24 | Minimum age 18 | Developer |
| 2026-12-24 | Migrations renumbered once to V81-V83 after a develop collision | User |
| 2026-12-26 | For S3 (not built): sync develop before the PR; self-referral = mobile or email match; link stays when a company/worker leaves; e-KYC staging cleanup job later | User |

---

## 18. Review findings

From a full read of the module on 2026-12-28. None of these is a known wrong result in normal use. They are
risks, limits and follow-ups.

| # | Severity | Finding | Suggested action |
|---|---|---|---|
| 1 | **High** (process) | Partner migrations V81-V83 collide with `develop`'s V81-V85 | Section 16, steps 1-3, before the PR |
| 2 | **High** (deploy) | Azure will not start without `PARTNER_PII_ENCRYPTION_KEY` | Rahul adds it before merge |
| 3 | Medium | Abandoned e-KYC staging rows (sent but never used) keep the encrypted Aadhaar, and verified rows keep the verified name/DOB, indefinitely | Cleanup job (decided "later") |
| 4 | Low | `GET /partners/{id}/status-history` passes `sort` to the database without an allow-list (the company module does the same); an unknown property is not turned into a clean 400 | Add `SortValidation` like the other lists |
| 5 | Low | Export by `ids` has no size limit and `findAllById(ids)` is one `IN (...)` query | Cap `ids` (e.g. 500, like bulk status) or chunk |
| 6 | Low | A provider timeout during Aadhaar verify counts as one of the 3 attempts | Accept, or skip the count for timeouts |
| 7 | Low | Rate limits fail open when Redis is down (shared `RateLimiter` design); the database attempt limits still apply | Known, shared behaviour |
| 8 | Info | After 5 wrong SMS codes even the correct code is refused (send a new one) | By design |
| 9 | Info | Bulk status without a required reason returns 200 with every id in `failures`, not a 400 | Frontend should require the reason |
| 10 | Info | KYC is checked only at first approval; correcting KYC numbers later does not suspend an ACTIVE partner | By design; revisit when payouts arrive |
| 11 | Info | "Apply to all partners" runs inside the HTTP request | Fine for hundreds; move to a background job if partner count grows to many thousands |
| 12 | Info | `BankVerificationPort` lives in the worker module | Move to a shared/kyc place if a third module needs it |
| 13 | Info | Created-date filters use the India day; the company/worker lists use UTC days | Keep in mind when comparing lists |
| 14 | Info | Postman environment `baseUrl` is 8080 (team default); this machine runs on 8090 | Change locally only |

Fixed in this documentation pass: the older Postman collection said the default page size was 10 (it is 100, max
500), showed `"error": null` on success (null fields are omitted), and labelled two masterdata ids with the wrong
state/city names.

---

## 19. Pending work

| Item | State |
|---|---|
| S3: partner ↔ company and partner ↔ worker links | Detailed plan presented 2026-12-26, **awaiting approval** (plus two open suggestions: end all links on termination; link counts on the partner) |
| Develop sync + migration renumbering + partner-only local DB reset | Before the PR (section 16) |
| Key Vault key for Azure | Before the merge |
| Commit / PR | Only when the user asks |
| e-KYC staging cleanup job | Decided "later" |
| Commission calculation, statements, payouts (Phase 2) | Not started; rules come from the business, not invented |
| Partner portal login (mobile + SMS OTP) and portal APIs (S5) | Not started |
| Findings 4-6 | Small follow-ups, not started |
| Delete `hs_err_pid*.log` / `replay_pid*.log` crash files in the project root | Waiting for the user's OK |

---

## 20. How to extend

| You want to... | Do this |
|---|---|
| Add a field to the partner | New Flyway migration (never edit V81-V83 once shared) → entity field + method → command/DTO → view → response → tests. Add the field to `PartnerViewAssembler` if it is sensitive (masking) |
| Add an endpoint | Controller method with `@PreAuthorize` + `@Valid` DTO → service method with `@Transactional` → use `PartnerChecks.lockEditable` for writes |
| Use another Aadhaar / bank / SMS provider | Implement the port in its owning module (`kyc` `AadhaarKycPort`, `worker` `BankVerificationPort`, `notification` `SmsSender`) and switch with the provider property. The partner module needs no change |
| Send partners email | The partner module sends no email today. Email goes through `NotificationService.send(SendEmailCommand)`. The provider is chosen with `atw.mail.provider` (`log`, `smtp`, `azure`). A new mail vendor = a new `EmailSender` implementation in `notification/infrastructure` with `@ConditionalOnProperty(name = "atw.mail.provider", havingValue = "...")`, plus its credentials as environment variables (never in properties files in git) |
| Read "the partner's rule on date D" (commission later) | Latest `partner_rule_assignment` row with `status = 'ACTIVE'` and `effective_from <= D` (same logic as `PartnerRuleAssignmentRepository.countPartnersByRuleOn` / the current-rule lookup) |
| Give staff access | Create a role with the needed `partner.*` codes through the RBAC admin APIs; never grant in a migration without approval |

---

## 21. Glossary

| Term | Meaning |
|---|---|
| Partner / agent | An individual who brings companies and workers to ATW for commission |
| Commission rule | A named plan: company share %, worker share %, optional monthly cap per company |
| Default rule | The rule every newly registered partner starts on |
| Rule assignment | "From date D, this partner is on rule R" - one row of the timeline |
| e-KYC | Electronic Know Your Customer: UIDAI confirms the person's Aadhaar details via an OTP sent to their Aadhaar-linked mobile |
| Proof (intake) | A verified SMS code or Aadhaar check, stored in a staging table, usable once to register |
| Penny drop | Bank check: the provider confirms the account exists and returns the holder's name |
| Payout hold | No payout to a bank account until 24 h after it was last changed |
| Masking | Showing only the last 4 characters of a sensitive number |
| HMAC hash | A keyed fingerprint of a number: the same number gives the same hash, but the number cannot be recovered from it |
| `FOR UPDATE` lock | A database row lock held until the transaction ends, so two edits of one partner happen one after the other |
| `@Version` | A counter on each row; if it changed since you read the row, your save fails (409) instead of overwriting |
| IST / India date | Asia/Kolkata calendar date used for "today", "tomorrow" and age |
