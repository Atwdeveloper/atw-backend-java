# Partner Module - API Reference

Every admin API of the `partner` module as it is implemented today (slices S1, S2, S2b, S3; 43 endpoints): what each one is for, why it exists, the exact request fields and rules, what happens inside (controller → service → repository → table), what is stored, what comes back, and every error it can return.

- Companion documents: `docs/partner-module-handover.md` (architecture, rules, decisions, pending work) and `docs/partner-module-guide.md` (deep explanations per slice).
- Postman: `postman/ATW-Partner.postman_collection.json` has the same content per request, with saved example responses.
- Written from the code on 2026-12-28. Example values are illustrative; response shapes are real (captured from the running app on 2026-12-23/24).

## Conventions (apply to every endpoint)

**Base URL.** `{{baseUrl}}` - locally `http://localhost:8090` on this machine (the team default in
`ATW-Local.postman_environment.json` is `http://localhost:8080`). Swagger UI: `{{baseUrl}}/swagger-ui.html`
(tags `Partner - ...`); OpenAPI JSON: `{{baseUrl}}/v3/api-docs`.

**Authentication.** Every partner endpoint needs an admin access token: `Authorization: Bearer <accessToken>`.
Get it with `POST /api/v1/admin/auth/login` then `POST /api/v1/admin/auth/verify-otp` (Postman collection
"ATW Backend — Auth & Account", file `postman/ATW-Auth-Account.postman_collection.json`). The access token lives 15 minutes by default (`JWT_ACCESS_TTL`); renew it with
`POST /api/v1/admin/auth/refresh`.

**Authorization.** `@PreAuthorize("@authz.has('partner.x')")` - the caller must hold that permission code, or
be a Super Admin (passes every check). `@authz.isSuperAdmin()` - only a Super Admin; no permission code is enough.

**Response envelope.**

```json
{ "success": true, "data": { } }
{ "success": false, "error": { "code": "VALIDATION_ERROR", "message": "...", "fieldErrors": [ { "field": "...", "message": "..." } ], "timestamp": "...", "traceId": "..." } }
```

- **Fields whose value is null are left out of the JSON** (`spring.jackson.default-property-inclusion=non_null`).
  A missing field means "null / not set". Booleans are always present (`false` is not null).
- `traceId` echoes the request's `X-Correlation-Id` (generated when not sent) - quote it when reporting a problem.
- `fieldErrors` is present only for Bean Validation failures; nested fields look like `permanentAddress.pincode`.

**Pagination** (list endpoints): `page` (0-based, default 0), `size` (default 100, capped at 500), `sort`
(`property,asc|desc`, only the allow-listed properties). `data` is a `PageResponse`:
`{ content[], page, size, totalElements, totalPages, first, last }`.

**Dates and times.** A `date` is `yyyy-MM-dd`. A timestamp (`...At`, `payoutHoldUntil`) is ISO-8601 UTC, e.g.
`2026-12-23T11:52:30.474679Z`. "Today", "tomorrow" and "18 years old" use the **India date** (application clock
`Asia/Kolkata`).

**Error codes**

| HTTP | `code` | Meaning |
|---|---|---|
| 400 | `VALIDATION_ERROR` | A field/parameter breaks a rule, an unknown `sort`, a refused status move, a date not in the future, unknown state/city |
| 400 | `MALFORMED_REQUEST` | Body missing or not JSON, an unknown enum value or a bad date inside the body |
| 401 | `UNAUTHENTICATED` | No token, or an invalid/expired token |
| 401 | `SESSION_REVOKED` | The admin is no longer ACTIVE, or their password was reset/changed after the token was issued (security version no longer matches) |
| 403 | `ACCESS_DENIED` | Missing permission, or not a Super Admin for a Super-Admin-only endpoint |
| 403 | `MUST_CHANGE_PASSWORD` | The admin must change their password first |
| 404 | `RESOURCE_NOT_FOUND` | Unknown partner / rule / assignment / address |
| 404 | `NOT_FOUND` | No such endpoint (typo in the URL) |
| 409 | `CONFLICT` | Duplicate (mobile, email, Aadhaar, PAN, rule name, same-date rule change), bank name mismatch, or a concurrent change |
| 415 | `UNSUPPORTED_MEDIA_TYPE` | Body sent without `Content-Type: application/json` |
| 422 | `BUSINESS_RULE_VIOLATION` | A business rule refuses it (TERMINATED partner, approve without KYC, no default rule, under 18, rate limit, ...) |
| 500 | `INTERNAL_ERROR` | Unexpected; details only in the server log |

**Masking.** `aadhaarNumber`, `panNumber` and `accountNumber` come back with only the last 4 characters visible
(`********0123`, `******234F`, `*******5678`) unless the caller holds `partner.view_sensitive` (a Super Admin
always sees them in full). `ifscCode` is never masked. The examples here show the masked form.

**Enums**

| Enum | Values |
|---|---|
| `PartnerStatus` | `PENDING_APPROVAL`, `ACTIVE`, `SUSPENDED`, `REJECTED`, `TERMINATED` |
| `PartnerGender` | `MALE`, `FEMALE`, `OTHER` |
| `PartnerAddressType` | `PERMANENT`, `CURRENT` |
| `PartnerBankVerificationMethod` | `PENNY_DROP`, `PASSBOOK` |
| `ActiveStatus` (commission rule) | `ACTIVE`, `INACTIVE` |
| `PartnerRuleAssignmentState` (computed) | `CURRENT`, `UPCOMING`, `PAST`, `CANCELLED` |
| `ActorType` (in `ActorRef`) | `ADMIN`, `SYSTEM`, `COMPANY` |

## Shared response objects

Fields marked *optional* are omitted from the JSON when null.

**`ActorRef`** - who did something: `id` (UUID, *optional* - absent for SYSTEM), `name` (display name;
`System` when no admin was recorded, `Unknown admin` if the id is not found), `userType` (`ActorType`).

**`PartnerResponse`** (B3, B4, B5, B6, C5)

| Field | Type | Meaning |
|---|---|---|
| `id` | UUID | Partner id |
| `partnerCode` | string | `PRT` + 7 digits, e.g. `PRT0000001` (for humans; never a join key) |
| `fullName` | string | Locked to UIDAI's name for an e-KYC partner (editable later with B5) |
| `dateOfBirth` | date | 18+ |
| `gender` | `PartnerGender` | |
| `fatherName` | string, *optional* | |
| `mobileNumber` | string | 10 digits |
| `mobileVerified` | boolean | `true` when an SMS code proved the number (e-KYC way); becomes `false` when the number is edited |
| `mobileVerifiedAt` | timestamp, *optional* | |
| `email` | string, *optional* | Lowercase |
| `workExperienceYears` | integer, *optional* | 0-70 |
| `status` | `PartnerStatus` | |
| `statusReason` | string, *optional* | Reason given with the **latest** status change (a later change without a reason clears it) |
| `approvedAt` | timestamp, *optional* | First approval; never changes afterwards |
| `kyc` | `PartnerKycResponse` | Every partner has one |
| `bankDetail` | `PartnerBankDetailResponse`, *optional* | Absent until D5 |
| `addresses` | array of `PartnerAddressResponse` | 0-2, PERMANENT first |
| `currentRule` | `PartnerCurrentRuleResponse`, *optional* | The rule in effect today |
| `currentCompanyLinks` | integer | Companies the partner holds today (always present, 0 when none) |
| `currentWorkerLinks` | integer | Workers the partner holds today (always present, 0 when none) |
| `createdAt`, `updatedAt` | timestamp | |

**`PartnerKycResponse`** (inside `PartnerResponse`, and D3/D4): `aadhaarNumber` (masked), `panNumber` (masked),
`verified` (boolean - an admin pressed Verify KYC; approval needs it), `verifiedAt` (*optional*), `verifiedBy`
(`ActorRef`, *optional*), `aadhaarVerifiedByEkyc` (boolean - a live e-KYC check confirmed the Aadhaar, name and
date of birth; removed when any of them is edited), `aadhaarEkycVerifiedAt` (*optional*), `aadhaarEkycReference`
(*optional*, the provider's id for that check).

**`PartnerBankDetailResponse`** (D5/D6): `accountHolderName`, `bankName`, `accountNumber` (masked), `ifscCode`,
`verified` (boolean), `verificationMethod` (*optional*), `verificationRef` (*optional*, penny-drop provider
reference), `verifiedAt` (*optional*), `verifiedBy` (*optional*), `payoutHoldUntil` (no payout before this time).

**`PartnerAddressResponse`**: `id`, `addressType`, `line1`, `line2` (*optional*), `stateId`, `cityId`, `pincode`.

**`PartnerCurrentRuleResponse`**: `assignmentId`, `commissionRuleId`, `commissionRuleName`, `effectiveFrom`.

**`PartnerSummaryResponse`** (B1 rows): `id`, `partnerCode`, `fullName`, `mobileNumber`, `email` (*optional*),
`workExperienceYears` (*optional*), `status`, `kycVerified` (boolean), `currentCompanyLinks` (integer),
`currentWorkerLinks` (integer), `createdAt`.

**`PartnerCommissionRuleResponse`** (A-group): `id`, `name`, `description` (*optional*), `companySharePercent`,
`workerSharePercent`, `monthlyCapPerCompany` (*optional* - absent = no cap), `defaultRule` (boolean), `status`
(`ActiveStatus`), `createdAt`, `updatedAt`.

**`PartnerRuleAssignmentResponse`** (E-group): `id`, `commissionRuleId`, `commissionRuleName`, `effectiveFrom`,
`state` (computed as of today), `reason`, `assignedBy` (`ActorRef`), `assignedAt`, `cancelledAt` (*optional*),
`cancelledBy` (*optional*), `cancelReason` (*optional*).

**`PartnerStatusHistoryResponse`** (B8 rows): `id`, `fromStatus` (*optional* - absent on the registration row),
`toStatus`, `reason` (*optional*), `changedBy` (`ActorRef`), `changedAt`.

**`BulkActionResult`** (B7): `successCount` (integer), `failures` (array of `{ id, reason }`).

**`PartnerLinkResponse`** (F-group)

| Field | Type | Meaning |
|---|---|---|
| `id` | UUID | Link id |
| `partner` | `{ id, partnerCode, fullName }` | Who holds (or held) the subject |
| `company` | `{ id, companyCode, name }`, *optional* | Present on a company link (`companyCode`/`name` absent if the company was deleted later) |
| `worker` | `{ id, workerCode, fullName }`, *optional* | Present on a worker link (same rule) |
| `origin` | `PartnerLinkOrigin` | ONBOARDING (brought to ATW by this partner) or TRANSFER (taken over) |
| `previousLinkId` | UUID, *optional* | For a TRANSFER: the link it replaced |
| `effectiveFrom` | date | First day this partner holds it |
| `effectiveTo` | date, *optional* | **Exclusive**: this partner held it up to the day before. Absent while current |
| `current` | boolean | `true` while `effectiveTo` is absent |
| `note` | string, *optional* | The onboarding note, or the transfer reason on a TRANSFER link |
| `endType` | `PartnerLinkEndType`, *optional* | TRANSFERRED or ENDED (closed links only) |
| `endReason` | string, *optional* | Why it closed |
| `linkedBy`, `endedBy` | `ActorRef` (`endedBy` *optional*) | Who created / closed it |
| `linkedAt`, `endedAt` | timestamp (`endedAt` *optional*) | When |

**`PartnerLinkBulkResultResponse`** (F11, F12): `partnerId`, `toPartnerId` (*optional* - absent for F12),
`companyLinks` / `workerLinks` (current links found when the run started), `succeeded` (integer), `failures` (array
of `{ id, reason }` - `id` is the link id, `reason` starts with `Company link:` or `Worker link:`).

## Endpoint index

| # | Method | Path | What for | Access |
|---|---|---|---|---|
| A1 | GET | `/api/v1/admin/partner-commission-rules` | List Commission Rules | `partner.view` |
| A2 | GET | `/api/v1/admin/partner-commission-rules/{id}` | Get Commission Rule | `partner.view` |
| A3 | POST | `/api/v1/admin/partner-commission-rules` | Create Commission Rule | **Super Admin only** |
| A4 | PUT | `/api/v1/admin/partner-commission-rules/{id}` | Rename Commission Rule | **Super Admin only** |
| A5 | POST | `/api/v1/admin/partner-commission-rules/{id}/make-default` | Make Rule Default | **Super Admin only** |
| A6 | POST | `/api/v1/admin/partner-commission-rules/{id}/status` | Set Commission Rule Status | **Super Admin only** |
| A7 | GET | `/api/v1/admin/partner-commission-rules/{id}/impact-preview` | Preview Applying a Rule to All Partners | `partner.view` |
| A8 | POST | `/api/v1/admin/partner-commission-rules/{id}/apply-to-partners` | Apply a Rule to All Partners | **Super Admin only** |
| B1 | GET | `/api/v1/admin/partners` | List Partners | `partner.view` |
| B2 | GET | `/api/v1/admin/partners/filter-options` | Partner List Filter Options | `partner.view` |
| B3 | GET | `/api/v1/admin/partners/{id}` | Get Partner | `partner.view` |
| B4 | POST | `/api/v1/admin/partners` | Register Partner (manual) | `partner.create` |
| B5 | PUT | `/api/v1/admin/partners/{id}` | Edit Partner Profile | `partner.edit` |
| B6 | POST | `/api/v1/admin/partners/{id}/status` | Change Partner Status | `partner.manage_status` |
| B7 | POST | `/api/v1/admin/partners/bulk-status` | Bulk Change Partner Status | `partner.manage_status` |
| B8 | GET | `/api/v1/admin/partners/{id}/status-history` | Partner Status History | `partner.view` |
| B9 | POST | `/api/v1/admin/partners/export` | Export Partners to Excel | `partner.export` |
| C1 | POST | `/api/v1/admin/partners/intake/mobile-otp` | Step 1 - Send SMS Code | `partner.create` |
| C2 | POST | `/api/v1/admin/partners/intake/mobile-otp/verify` | Step 2 - Verify SMS Code | `partner.create` |
| C3 | POST | `/api/v1/admin/partners/intake/aadhaar-otp` | Step 3 - Send Aadhaar OTP | `partner.create` |
| C4 | POST | `/api/v1/admin/partners/intake/aadhaar-otp/verify` | Step 4 - Verify Aadhaar OTP | `partner.create` |
| C5 | POST | `/api/v1/admin/partners/intake/register` | Step 5 - Register Partner from e-KYC | `partner.create` |
| D1 | GET | `/api/v1/admin/partners/{partnerId}/addresses/{type}` | Get Address | `partner.view` |
| D2 | PUT | `/api/v1/admin/partners/{partnerId}/addresses/{type}` | Set Address | `partner.edit` |
| D3 | PUT | `/api/v1/admin/partners/{partnerId}/kyc` | Correct KYC Numbers | `partner.edit` |
| D4 | POST | `/api/v1/admin/partners/{partnerId}/kyc/verify` | Verify KYC | `partner.verify` |
| D5 | PUT | `/api/v1/admin/partners/{partnerId}/bank-detail` | Set Payout Bank Account | `partner.edit` |
| D6 | POST | `/api/v1/admin/partners/{partnerId}/bank-detail/verify` | Verify Payout Bank Account | `partner.verify` |
| E1 | GET | `/api/v1/admin/partners/{partnerId}/commission-rules` | Partner Rule Timeline | `partner.view` |
| E2 | POST | `/api/v1/admin/partners/{partnerId}/commission-rules` | Schedule a Rule Change | **Super Admin only** |
| E3 | POST | `/api/v1/admin/partners/{partnerId}/commission-rules/{assignmentId}/cancel` | Cancel a Scheduled Rule Change | **Super Admin only** |
| F1 | POST | `/api/v1/admin/partners/{partnerId}/company-links` | Onboard a Company | `partner.manage_links` |
| F2 | GET | `/api/v1/admin/partners/{partnerId}/company-links` | List a Partner's Company Links | `partner.view` |
| F3 | POST | `/api/v1/admin/partner-company-links/{linkId}/transfer` | Transfer a Company Link | `partner.manage_links` |
| F4 | POST | `/api/v1/admin/partner-company-links/{linkId}/end` | End a Company Link | `partner.manage_links` |
| F5 | GET | `/api/v1/admin/partner-company-links` | A Company's Partner History | `partner.view` |
| F6 | POST | `/api/v1/admin/partners/{partnerId}/worker-links` | Onboard a Worker | `partner.manage_links` |
| F7 | GET | `/api/v1/admin/partners/{partnerId}/worker-links` | List a Partner's Worker Links | `partner.view` |
| F8 | POST | `/api/v1/admin/partner-worker-links/{linkId}/transfer` | Transfer a Worker Link | `partner.manage_links` |
| F9 | POST | `/api/v1/admin/partner-worker-links/{linkId}/end` | End a Worker Link | `partner.manage_links` |
| F10 | GET | `/api/v1/admin/partner-worker-links` | A Worker's Partner History | `partner.view` |
| F11 | POST | `/api/v1/admin/partners/{partnerId}/transfer-all-links` | Transfer All of a Partner's Links | `partner.manage_links` |
| F12 | POST | `/api/v1/admin/partners/{partnerId}/end-all-links` | End All of a Partner's Links | `partner.manage_links` |

## A. Commission Rules

Base path: `/api/v1/admin/partner-commission-rules`

The catalog of commission plans. Exactly one ACTIVE rule is the default and every new partner is bound to it. A rule's percentages and cap never change - a change of terms is a new rule. A7/A8 move every existing partner to a rule from a future date. Reads need `partner.view`; every write is Super Admin only.

### A1. List Commission Rules

`GET /api/v1/admin/partner-commission-rules`

| Item | Value |
|---|---|
| Permission | `partner.view` |
| Code path | `AdminPartnerCommissionRuleController.list` → `PartnerCommissionRuleService.list` |
| Transaction | Read-only |

**What it does.** Returns the catalog of commission plans, page by page, with optional filters.

**Why it is needed.** Admins pick a rule from this list (to make it the default, to schedule a change for a partner, or to apply it to everyone). It also shows which rule is the current default.

**Query parameters**

| Name | Type | Required | Rules | Example |
|---|---|---|---|---|
| `statuses` | enum `ActiveStatus` (repeatable) | no | `ACTIVE` and/or `INACTIVE`. Repeat the parameter for several values; rows matching ANY value are returned. | `ACTIVE` |
| `search` | string | no | Case-insensitive "contains" match on the rule name. | `pilot` |
| `page` | integer | no | 0-based page number. Default `0`. | `0` |
| `size` | integer | no | Rows per page. Default `100`; values above `500` are capped at 500. | `20` |
| `sort` | string | no | `property,asc\|desc`. Default `name,asc`. Allowed properties: `name`, `companySharePercent`, `workerSharePercent`, `status`, `createdAt`. | `name,asc` |

**How it works inside**

1. The controller packs `statuses` and `search` into a `PartnerCommissionRuleSearchCriteria`.
2. `SortValidation.assertSortable` rejects any sort property outside the allowed list (400).
3. `PartnerCommissionRuleSpecifications` turns each given filter into a WHERE condition (`status IN (...)`, `lower(name) LIKE %search%`); `Specifications.allOf` ANDs them.
4. `PartnerCommissionRuleRepository.findAll(spec, pageable)` runs one paged query.
5. Each entity is mapped to a `PartnerCommissionRuleView`, then to `PartnerCommissionRuleResponse`, inside a `PageResponse`.

**Database**

| Table | What happens |
|---|---|
| `partner_commission_rule` | SELECT (paged) |

**Response (200)**

```json
{
  "success": true,
  "data": {
    "content": [
      {
        "id": "c827a5c8-1916-4dc2-af4b-530ad06c3893",
        "name": "Pilot Standard",
        "description": "Pilot terms: 10% company + 10% worker.",
        "companySharePercent": 10.00,
        "workerSharePercent": 10.00,
        "defaultRule": true,
        "status": "ACTIVE",
        "createdAt": "2026-12-23T06:40:01.120Z",
        "updatedAt": "2026-12-23T06:40:05.530Z"
      },
      {
        "id": "051cb2f4-8991-4fb6-8cf2-f026210b55a9",
        "name": "Gold 12/8",
        "description": "Example premium plan with a monthly cap.",
        "companySharePercent": 12.00,
        "workerSharePercent": 8.00,
        "monthlyCapPerCompany": 25000.00,
        "defaultRule": false,
        "status": "ACTIVE",
        "createdAt": "2026-12-23T07:10:44.210Z",
        "updatedAt": "2026-12-23T07:10:44.210Z"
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

- `data` is a `PageResponse` of `PartnerCommissionRuleResponse` (see *Shared response objects*).
- A rule without a cap has no `monthlyCapPerCompany` field (null fields are omitted).

**Errors**

| When | HTTP | Code | Message |
|---|---|---|---|
| `sort` uses a property that is not allowed | 400 | `VALIDATION_ERROR` | Cannot sort by 'x'. Allowed fields: companySharePercent, createdAt, name, status, workerSharePercent |
| `statuses` has a value that is not ACTIVE/INACTIVE | 400 | `VALIDATION_ERROR` | Invalid value for parameter 'statuses' |

Plus the common errors of every endpoint: 401 `UNAUTHENTICATED` / `SESSION_REVOKED`, 403 `ACCESS_DENIED` / `MUST_CHANGE_PASSWORD`.

---

### A2. Get Commission Rule

`GET /api/v1/admin/partner-commission-rules/{id}`

| Item | Value |
|---|---|
| Permission | `partner.view` |
| Code path | `AdminPartnerCommissionRuleController.get` → `PartnerCommissionRuleService.get` |
| Transaction | Read-only |

**What it does.** Returns one commission rule.

**Why it is needed.** Detail screen of a rule, and to re-read a rule after a change.

**Path parameters**

| Name | Type | Meaning |
|---|---|---|
| `id` | UUID | The commission rule's id. |

**How it works inside**

1. `PartnerCommissionRuleRepository.findById(id)`; not found → 404.
2. Entity → View → Response.

**Database**

| Table | What happens |
|---|---|
| `partner_commission_rule` | SELECT by primary key |

**Response (200)**

```json
{
  "success": true,
  "data": {
    "id": "051cb2f4-8991-4fb6-8cf2-f026210b55a9",
    "name": "Gold 12/8",
    "description": "Example premium plan with a monthly cap.",
    "companySharePercent": 12.00,
    "workerSharePercent": 8.00,
    "monthlyCapPerCompany": 25000.00,
    "defaultRule": false,
    "status": "ACTIVE",
    "createdAt": "2026-12-23T07:10:44.210Z",
    "updatedAt": "2026-12-23T07:10:44.210Z"
  }
}
```

**Errors**

| When | HTTP | Code | Message |
|---|---|---|---|
| Unknown rule id | 404 | `RESOURCE_NOT_FOUND` | Commission rule not found |

Plus the common errors of every endpoint: 401 `UNAUTHENTICATED` / `SESSION_REVOKED`, 403 `ACCESS_DENIED` / `MUST_CHANGE_PASSWORD`.

---

### A3. Create Commission Rule

`POST /api/v1/admin/partner-commission-rules`

| Item | Value |
|---|---|
| Permission | **Super Admin only** (`@authz.isSuperAdmin()`; no `partner.*` permission is enough) |
| Code path | `AdminPartnerCommissionRuleController.create` → `PartnerCommissionRuleService.create` |
| Transaction | One transaction |

**What it does.** Creates a new named commission plan. It starts **ACTIVE** and **not** the default.

**Why it is needed.** A rule decides how much a partner earns: a percentage of ATW's service fee on the companies they hold and on the workers they sourced, optionally capped per company per month. Without at least one rule made default, no partner can be registered. The percentages and the cap can **never be edited** afterwards - a change of terms is always a new rule, so any commission computed with a rule stays explainable.

**Request body (JSON)**

| Field | Type | Required | Rules | Example |
|---|---|---|---|---|
| `name` | string | yes | Max 100. Trimmed. Unique ignoring letter case. | `Gold 12/8` |
| `description` | string | no | Max 500. Blank becomes null. | `Example premium plan with a monthly cap.` |
| `companySharePercent` | number (decimal) | yes | 0.00-100.00, at most 3 integer digits and 2 decimals. | `12.00` |
| `workerSharePercent` | number (decimal) | yes | 0.00-100.00, at most 2 decimals. `companySharePercent + workerSharePercent` must be ≤ 100. | `8.00` |
| `monthlyCapPerCompany` | number (decimal) | no | Rupees per company per month. ≥ 0.01, at most 10 integer digits and 2 decimals. Omit or null = no cap. | `25000.00` |

Example request:

```json
{
  "name": "Gold 12/8",
  "description": "Example premium plan with a monthly cap.",
  "companySharePercent": 12.00,
  "workerSharePercent": 8.00,
  "monthlyCapPerCompany": 25000.00
}
```

**How it works inside**

1. Bean Validation checks each field (400 with `fieldErrors`).
2. The service checks the two shares together: sum > 100 → 400.
3. `existsByNameIgnoreCase(name)` → 409 if the name is taken in any letter case.
4. A new `PartnerCommissionRule` is built (status ACTIVE, `defaultRule=false`) and saved.
5. Database backstops (V91): CHECKs on each share, on the total, on the cap, and the unique index on `lower(name)`.

**Database**

| Table | What happens |
|---|---|
| `partner_commission_rule` | INSERT one row |

**Response (200)**

```json
{
  "success": true,
  "data": {
    "id": "051cb2f4-8991-4fb6-8cf2-f026210b55a9",
    "name": "Gold 12/8",
    "description": "Example premium plan with a monthly cap.",
    "companySharePercent": 12.00,
    "workerSharePercent": 8.00,
    "monthlyCapPerCompany": 25000.00,
    "defaultRule": false,
    "status": "ACTIVE",
    "createdAt": "2026-12-23T07:10:44.210Z",
    "updatedAt": "2026-12-23T07:10:44.210Z"
  }
}
```

**Errors**

| When | HTTP | Code | Message |
|---|---|---|---|
| A field breaks its rule (see the table above) | 400 | `VALIDATION_ERROR` | Request validation failed (+ `fieldErrors`) |
| Body missing, not JSON, or an unknown enum value / bad date format | 400 | `MALFORMED_REQUEST` | Request body is missing or malformed |
| Shares add up to more than 100 | 400 | `VALIDATION_ERROR` | companySharePercent + workerSharePercent must not exceed 100 (got 110.00). |
| Name already used (any letter case) | 409 | `CONFLICT` | A commission rule named 'Gold 12/8' already exists. |
| Caller is not a Super Admin | 403 | `ACCESS_DENIED` | You do not have permission to perform this action |

Plus the common errors of every endpoint: 401 `UNAUTHENTICATED` / `SESSION_REVOKED`, 403 `ACCESS_DENIED` / `MUST_CHANGE_PASSWORD`.

---

### A4. Rename Commission Rule

`PUT /api/v1/admin/partner-commission-rules/{id}`

| Item | Value |
|---|---|
| Permission | **Super Admin only** |
| Code path | `AdminPartnerCommissionRuleController.update` → `PartnerCommissionRuleService.update` |
| Transaction | One transaction |

**What it does.** Changes a rule's **labels only**: `name` and `description` (full replace).

**Why it is needed.** Admins may need a clearer name. There is deliberately no way to change the percentages or the cap.

**Path parameters**

| Name | Type | Meaning |
|---|---|---|
| `id` | UUID | The commission rule's id. |

**Request body (JSON)**

| Field | Type | Required | Rules | Example |
|---|---|---|---|---|
| `name` | string | yes | Max 100. Trimmed. Unique ignoring case among the other rules. | `Gold 12/8 (2027)` |
| `description` | string | no | Max 500. Omit, null or blank **clears** it. | `Premium plan.` |

Example request:

```json
{
  "name": "Gold 12/8 (2027)",
  "description": "Premium plan."
}
```

**How it works inside**

1. `findById` → 404.
2. `existsByNameIgnoreCaseAndIdNot` → 409 if another rule has the name.
3. `updateDetails(name, description)` then `saveAndFlush`. The `@Version` column makes a concurrent edit fail with 409 instead of silently overwriting.

**Database**

| Table | What happens |
|---|---|
| `partner_commission_rule` | UPDATE `name`, `description` (+ `updated_at`, `version`) |

**Response (200)**

```json
{
  "success": true,
  "data": {
    "id": "051cb2f4-8991-4fb6-8cf2-f026210b55a9",
    "name": "Gold 12/8 (2027)",
    "description": "Premium plan.",
    "companySharePercent": 12.00,
    "workerSharePercent": 8.00,
    "monthlyCapPerCompany": 25000.00,
    "defaultRule": false,
    "status": "ACTIVE",
    "createdAt": "2026-12-23T07:10:44.210Z",
    "updatedAt": "2026-12-28T06:02:13.004Z"
  }
}
```

**Errors**

| When | HTTP | Code | Message |
|---|---|---|---|
| A field breaks its rule (see the table above) | 400 | `VALIDATION_ERROR` | Request validation failed (+ `fieldErrors`) |
| Name used by another rule | 409 | `CONFLICT` | A commission rule named '...' already exists. |
| Someone changed the rule at the same moment | 409 | `CONFLICT` | This record was changed by someone else just now - please refresh and try again |
| Unknown rule id | 404 | `RESOURCE_NOT_FOUND` | Commission rule not found |
| Caller is not a Super Admin | 403 | `ACCESS_DENIED` | You do not have permission to perform this action |

Plus the common errors of every endpoint: 401 `UNAUTHENTICATED` / `SESSION_REVOKED`, 403 `ACCESS_DENIED` / `MUST_CHANGE_PASSWORD`.

---

### A5. Make Rule Default

`POST /api/v1/admin/partner-commission-rules/{id}/make-default`

| Item | Value |
|---|---|
| Permission | **Super Admin only** |
| Code path | `AdminPartnerCommissionRuleController.makeDefault` → `PartnerCommissionRuleService.makeDefault` |
| Transaction | One transaction; the rule row is locked (`SELECT ... FOR UPDATE`) |

**What it does.** Makes this rule **the one default rule**. The previous default stops being the default.

**Why it is needed.** Every newly registered partner is bound to the default rule from their registration day. This is the "new partners" scope of a rule change; it does not move existing partners (that is A8).

**Path parameters**

| Name | Type | Meaning |
|---|---|---|
| `id` | UUID | The commission rule's id. |

No request body.

**How it works inside**

1. Lock the rule (`findByIdForUpdate`) → 404 if missing.
2. Already the default → returned unchanged (safe to repeat).
3. Not ACTIVE → 422.
4. Find the current default; set its flag to false and **flush** (send the UPDATE now).
5. Set this rule's flag to true and flush. Flushing the old one first matters: the partial unique index `uq_partner_commission_rule_default` allows only one `is_default = TRUE` row at any moment.

**Database**

| Table | What happens |
|---|---|
| `partner_commission_rule` | UPDATE old default `is_default=false`; UPDATE this rule `is_default=true` |

**Response (200)**

```json
{
  "success": true,
  "data": {
    "id": "051cb2f4-8991-4fb6-8cf2-f026210b55a9",
    "name": "Gold 12/8",
    "description": "Example premium plan with a monthly cap.",
    "companySharePercent": 12.00,
    "workerSharePercent": 8.00,
    "monthlyCapPerCompany": 25000.00,
    "defaultRule": true,
    "status": "ACTIVE",
    "createdAt": "2026-12-23T07:10:44.210Z",
    "updatedAt": "2026-12-28T06:03:00.000Z"
  }
}
```

**Errors**

| When | HTTP | Code | Message |
|---|---|---|---|
| The rule is INACTIVE | 422 | `BUSINESS_RULE_VIOLATION` | Only an ACTIVE commission rule can be the default. Activate it first. |
| Another Super Admin switched the default at the same moment | 409 | `CONFLICT` | This record was changed by someone else just now - please refresh and try again |
| Unknown rule id | 404 | `RESOURCE_NOT_FOUND` | Commission rule not found |
| Caller is not a Super Admin | 403 | `ACCESS_DENIED` | You do not have permission to perform this action |

Plus the common errors of every endpoint: 401 `UNAUTHENTICATED` / `SESSION_REVOKED`, 403 `ACCESS_DENIED` / `MUST_CHANGE_PASSWORD`.

---

### A6. Set Commission Rule Status

`POST /api/v1/admin/partner-commission-rules/{id}/status`

| Item | Value |
|---|---|
| Permission | **Super Admin only** |
| Code path | `AdminPartnerCommissionRuleController.updateStatus` → `PartnerCommissionRuleService.updateStatus` |
| Transaction | One transaction; the rule row is locked |

**What it does.** Sets a rule to `ACTIVE` or `INACTIVE` (an explicit target, never a toggle).

**Why it is needed.** `INACTIVE` retires a rule: it can no longer be assigned to partners (A7, A8, E2), while partners already on it keep it. Rules are never deleted.

**Path parameters**

| Name | Type | Meaning |
|---|---|---|
| `id` | UUID | The commission rule's id. |

**Request body (JSON)**

| Field | Type | Required | Rules | Example |
|---|---|---|---|---|
| `status` | enum `ActiveStatus` | yes | `ACTIVE` or `INACTIVE`. | `INACTIVE` |

Example request:

```json
{
  "status": "INACTIVE"
}
```

**How it works inside**

1. Lock the rule → 404.
2. `INACTIVE` on the current default → 422.
3. `activate()` / `deactivate()` then `saveAndFlush`.

**Database**

| Table | What happens |
|---|---|
| `partner_commission_rule` | UPDATE `status` |

**Response (200)**

```json
{
  "success": true,
  "data": {
    "id": "051cb2f4-8991-4fb6-8cf2-f026210b55a9",
    "name": "Gold 12/8",
    "description": "Example premium plan with a monthly cap.",
    "companySharePercent": 12.00,
    "workerSharePercent": 8.00,
    "monthlyCapPerCompany": 25000.00,
    "defaultRule": false,
    "status": "INACTIVE",
    "createdAt": "2026-12-23T07:10:44.210Z",
    "updatedAt": "2026-12-28T06:04:00.000Z"
  }
}
```

**Errors**

| When | HTTP | Code | Message |
|---|---|---|---|
| A field breaks its rule (see the table above) | 400 | `VALIDATION_ERROR` | Request validation failed (+ `fieldErrors`) |
| Body missing, not JSON, or an unknown enum value / bad date format | 400 | `MALFORMED_REQUEST` | Request body is missing or malformed |
| Deactivating the current default rule | 422 | `BUSINESS_RULE_VIOLATION` | The default commission rule cannot be deactivated. Make another rule the default first. |
| Unknown rule id | 404 | `RESOURCE_NOT_FOUND` | Commission rule not found |
| Caller is not a Super Admin | 403 | `ACCESS_DENIED` | You do not have permission to perform this action |

Plus the common errors of every endpoint: 401 `UNAUTHENTICATED` / `SESSION_REVOKED`, 403 `ACCESS_DENIED` / `MUST_CHANGE_PASSWORD`.

---

### A7. Preview Applying a Rule to All Partners

`GET /api/v1/admin/partner-commission-rules/{id}/impact-preview`

| Item | Value |
|---|---|
| Permission | `partner.view` |
| Code path | `AdminPartnerCommissionRuleController.previewImpact` → `PartnerRuleAssignmentService.previewImpact` |
| Transaction | Read-only (nothing is written) |

**What it does.** A dry run of A8: shows what moving every existing partner to this rule from `effectiveFrom` would do.

**Why it is needed.** Moving all partners changes how much money everyone earns. The preview lets a Super Admin check the numbers before pressing the button.

**Path parameters**

| Name | Type | Meaning |
|---|---|---|
| `id` | UUID | The commission rule's id. |

**Query parameters**

| Name | Type | Required | Rules | Example |
|---|---|---|---|---|
| `effectiveFrom` | date `yyyy-MM-dd` | yes | Tomorrow or later (IST). | `2027-04-01` |

**How it works inside**

1. `effectiveFrom` must be after today (IST) → else 400.
2. The rule must exist (404) and be ACTIVE (422).
3. `eligiblePartners` = count of partners whose status is not TERMINATED.
4. `countPartnersByRuleOn` (one native SQL query with `DISTINCT ON`) finds each eligible partner's rule on that date and counts partners per rule.
5. `alreadyOnRule` = the count for this rule; `sameDateConflicts` = partners that already have an ACTIVE change to a *different* rule starting exactly that day (`countSameDateConflicts`).
6. `willMove = eligiblePartners - alreadyOnRule - sameDateConflicts` (never below 0). Rule names are added and the breakdown is sorted biggest group first.

**Database**

| Table | What happens |
|---|---|
| `partner` | COUNT by status |
| `partner_rule_assignment` | aggregate SELECTs (no writes) |
| `partner_commission_rule` | SELECT names |

**Response (200)**

```json
{
  "success": true,
  "data": {
    "ruleId": "051cb2f4-8991-4fb6-8cf2-f026210b55a9",
    "effectiveFrom": "2027-04-01",
    "eligiblePartners": 120,
    "willMove": 117,
    "alreadyOnRule": 2,
    "sameDateConflicts": 1,
    "currentRules": [
      {
        "ruleId": "c827a5c8-1916-4dc2-af4b-530ad06c3893",
        "ruleName": "Pilot Standard",
        "partnerCount": 118
      },
      {
        "ruleId": "051cb2f4-8991-4fb6-8cf2-f026210b55a9",
        "ruleName": "Gold 12/8",
        "partnerCount": 2
      }
    ]
  }
}
```

- `currentRules` = which rule the eligible partners are on at that date, before applying.
- Partners in `sameDateConflicts` will be skipped by A8; cancel their change first (E3) to include them.

**Errors**

| When | HTTP | Code | Message |
|---|---|---|---|
| `effectiveFrom` missing | 400 | `VALIDATION_ERROR` | Missing parameter 'effectiveFrom' |
| `effectiveFrom` is today or earlier (IST) | 400 | `VALIDATION_ERROR` | effectiveFrom must be a future date (tomorrow or later) - a rule change never applies to days that have already started. |
| The rule is INACTIVE | 422 | `BUSINESS_RULE_VIOLATION` | Only an ACTIVE commission rule can be assigned to partners. |
| Unknown rule id | 404 | `RESOURCE_NOT_FOUND` | Commission rule not found |

Plus the common errors of every endpoint: 401 `UNAUTHENTICATED` / `SESSION_REVOKED`, 403 `ACCESS_DENIED` / `MUST_CHANGE_PASSWORD`.

---

### A8. Apply a Rule to All Partners

`POST /api/v1/admin/partner-commission-rules/{id}/apply-to-partners`

| Item | Value |
|---|---|
| Permission | **Super Admin only** |
| Code path | `AdminPartnerCommissionRuleController.applyToPartners` → `PartnerRuleAssignmentService.applyToPartners` |
| Transaction | **One small transaction per partner** (`TransactionTemplate`, REQUIRES_NEW); no transaction around the run |

**What it does.** Schedules this rule from `effectiveFrom` for **every partner who is not TERMINATED**.

**Why it is needed.** The "existing partners" scope of a rule change (e.g. new terms from the next financial year). For new partners use A5; to cover both, call both.

**Path parameters**

| Name | Type | Meaning |
|---|---|---|
| `id` | UUID | The commission rule's id. |

**Request body (JSON)**

| Field | Type | Required | Rules | Example |
|---|---|---|---|---|
| `effectiveFrom` | date `yyyy-MM-dd` | yes | Tomorrow or later (IST). | `2027-04-01` |
| `reason` | string | yes | Not blank, max 500. Stored on every assignment created. | `New partner terms from FY 2027-28` |

Example request:

```json
{
  "effectiveFrom": "2027-04-01",
  "reason": "New partner terms from FY 2027-28"
}
```

**How it works inside**

1. Date in the future (400), rule exists (404) and ACTIVE (422) - checked once at the start.
2. `findIdsByStatusNot(TERMINATED)` loads the ids only, sorted by id.
3. For each id, in its own new transaction: lock the partner row; TERMINATED meanwhile → counted in `skippedTerminated`; an ACTIVE change on that exact date → `alreadyOnRule` (same rule) or `skippedSameDateConflicts` (other rule); already on this rule on that date → `alreadyOnRule`; otherwise INSERT a `partner_rule_assignment` row.
4. A partner that disappeared → failure "Not found"; a concurrent change → failure "Another change for this partner was saved at the same moment - run again to include this partner." Other partners are not affected.
5. **Safe to run again**: everyone already done is counted as `alreadyOnRule`.

**Database**

| Table | What happens |
|---|---|
| `partner` | SELECT ids; lock each row in turn |
| `partner_rule_assignment` | INSERT one row per moved partner (`effective_from`, `reason`, `assigned_by_admin_id`) |

**Response (200)**

```json
{
  "success": true,
  "data": {
    "ruleId": "051cb2f4-8991-4fb6-8cf2-f026210b55a9",
    "effectiveFrom": "2027-04-01",
    "processedPartners": 120,
    "assigned": 117,
    "alreadyOnRule": 2,
    "skippedSameDateConflicts": 1,
    "skippedTerminated": 0,
    "failures": []
  }
}
```

- Runs inside the HTTP request - fine for hundreds of partners (see the handover's known limits).

**Errors**

| When | HTTP | Code | Message |
|---|---|---|---|
| A field breaks its rule (see the table above) | 400 | `VALIDATION_ERROR` | Request validation failed (+ `fieldErrors`) |
| `effectiveFrom` is today or earlier (IST) | 400 | `VALIDATION_ERROR` | effectiveFrom must be a future date (tomorrow or later) - a rule change never applies to days that have already started. |
| The rule is INACTIVE | 422 | `BUSINESS_RULE_VIOLATION` | Only an ACTIVE commission rule can be assigned to partners. |
| Unknown rule id | 404 | `RESOURCE_NOT_FOUND` | Commission rule not found |
| Caller is not a Super Admin | 403 | `ACCESS_DENIED` | You do not have permission to perform this action |

Plus the common errors of every endpoint: 401 `UNAUTHENTICATED` / `SESSION_REVOKED`, 403 `ACCESS_DENIED` / `MUST_CHANGE_PASSWORD`.

---

## B. Partners

Base path: `/api/v1/admin/partners`

Register (manual way), list, view, edit, status lifecycle, bulk status, history and Excel export.

### B1. List Partners

`GET /api/v1/admin/partners`

| Item | Value |
|---|---|
| Permission | `partner.view` |
| Code path | `AdminPartnerController.list` → `PartnerService.list` |
| Transaction | Read-only |

**What it does.** Returns partner summaries, page by page, with filters. No KYC or bank data.

**Why it is needed.** The partner list screen: search, filter by status/KYC/date/place, sort.

**Query parameters**

| Name | Type | Required | Rules | Example |
|---|---|---|---|---|
| `status` | enum `PartnerStatus` (repeatable) | no | Rows matching ANY given status. | `ACTIVE` |
| `search` | string | no | Case-insensitive "contains" on name, partner code, mobile number or email. | `ravi` |
| `kycVerified` | boolean | no | `true` = KYC verified only, `false` = not verified only. | `true` |
| `createdFrom` | date `yyyy-MM-dd` | no | Registered on or after this day (IST, from midnight). | `2026-12-01` |
| `createdTo` | date `yyyy-MM-dd` | no | Registered on or before this day (IST, the whole day). | `2026-12-31` |
| `stateId` | UUID (repeatable) | no | Partners with an address (either type) in ANY of these states. | `f8012b4f-8e0f-41f8-9ff5-2ced69bad1fe` |
| `cityId` | UUID (repeatable) | no | Partners with an address (either type) in ANY of these cities. | `3aff6082-3fdb-4fe6-839c-d07187e32118` |
| `page` | integer | no | 0-based page number. Default `0`. | `0` |
| `size` | integer | no | Rows per page. Default `100`; values above `500` are capped at 500. | `20` |
| `sort` | string | no | Default `createdAt,desc`. Allowed: `fullName`, `partnerCode`, `status`, `workExperienceYears`, `createdAt`. | `createdAt,desc` |

**How it works inside**

1. The controller builds a `PartnerSearchCriteria` from the filters (all optional, combined with AND).
2. `SortValidation` checks the sort property (400).
3. `PartnerSpecifications` builds one condition per filter: status IN, LIKE on 4 columns, a subquery on `partner_kyc.verified_at` for `kycVerified`, an IST day range on `created_at`, subqueries on `partner_address` for state/city.
4. `PartnerRepository.findAll(spec, pageable)` - one paged query.
5. ONE extra query for the whole page (`PartnerKycRepository.findVerifiedPartnerIds`) fills `kycVerified` - never one query per row.
6. Two grouped COUNT queries for the whole page (`countCurrentByPartnerIds`, one per link table) fill `currentCompanyLinks` / `currentWorkerLinks`; a partner without links gets 0. Skipped for an empty page.

**Database**

| Table | What happens |
|---|---|
| `partner` | SELECT (paged) |
| `partner_kyc` | SELECT verified partner ids (and subquery for `kycVerified`) |
| `partner_address` | subquery, only when `stateId`/`cityId` is given |
| `partner_company_link`, `partner_worker_link` | one grouped COUNT each for the page (partial index) |

**Response (200)**

```json
{
  "success": true,
  "data": {
    "content": [
      {
        "id": "f2dc42b1-1a03-4d3a-8a75-1ded90380aea",
        "partnerCode": "PRT0000001",
        "fullName": "Ravi Kumar Patel",
        "mobileNumber": "9876543210",
        "email": "ravi.patel@example.com",
        "workExperienceYears": 5,
        "status": "ACTIVE",
        "kycVerified": true,
        "currentCompanyLinks": 1,
        "currentWorkerLinks": 1,
        "createdAt": "2026-12-23T11:52:30.474679Z"
      }
    ],
    "page": 0,
    "size": 100,
    "totalElements": 1,
    "totalPages": 1,
    "first": true,
    "last": true
  }
}
```

- `data` is a `PageResponse` of `PartnerSummaryResponse`.
- A partner without email has no `email` field.

**Errors**

| When | HTTP | Code | Message |
|---|---|---|---|
| `sort` uses a property that is not allowed | 400 | `VALIDATION_ERROR` | Cannot sort by 'x'. Allowed fields: createdAt, fullName, partnerCode, status, workExperienceYears |
| A filter value has the wrong type (bad date, unknown status, not a UUID) | 400 | `VALIDATION_ERROR` | Invalid value for parameter 'createdFrom' |

Plus the common errors of every endpoint: 401 `UNAUTHENTICATED` / `SESSION_REVOKED`, 403 `ACCESS_DENIED` / `MUST_CHANGE_PASSWORD`.

---

### B2. Partner List Filter Options

`GET /api/v1/admin/partners/filter-options`

| Item | Value |
|---|---|
| Permission | `partner.view` |
| Code path | `AdminPartnerController.filterOptions` → `PartnerFilterOptionsService.get` |
| Transaction | Read-only |

**What it does.** Returns only the states and cities that at least one partner address uses.

**Why it is needed.** Feeds the state/city dropdowns of the list page, so admins never pick a place with no partners.

**How it works inside**

1. `DistinctColumnValues` reads the distinct `state_id` and `city_id` of `partner_address`.
2. masterdata's public `GeographyLookupService` turns the ids into names (`listStates`, `listCitiesByIds`).

**Database**

| Table | What happens |
|---|---|
| `partner_address` | SELECT DISTINCT state_id / city_id |
| `state`, `city` (masterdata) | read through `GeographyLookupService`, never directly |

**Response (200)**

```json
{
  "success": true,
  "data": {
    "states": [
      {
        "id": "f8012b4f-8e0f-41f8-9ff5-2ced69bad1fe",
        "name": "Gujarat",
        "code": "GJ"
      }
    ],
    "cities": [
      {
        "id": "3aff6082-3fdb-4fe6-839c-d07187e32118",
        "name": "Ahmedabad"
      }
    ]
  }
}
```

Plus the common errors of every endpoint: 401 `UNAUTHENTICATED` / `SESSION_REVOKED`, 403 `ACCESS_DENIED` / `MUST_CHANGE_PASSWORD`.

---

### B3. Get Partner

`GET /api/v1/admin/partners/{id}`

| Item | Value |
|---|---|
| Permission | `partner.view` (+ `partner.view_sensitive` to see full numbers) |
| Code path | `AdminPartnerController.get` → `PartnerService.get` → `PartnerViewAssembler.toView` |
| Transaction | Read-only |

**What it does.** Returns the full partner profile: personal data, KYC, bank account, addresses and today's commission rule.

**Why it is needed.** The partner detail page.

**Path parameters**

| Name | Type | Meaning |
|---|---|---|
| `id` | UUID | The partner's id. |

**How it works inside**

1. `PartnerChecks.find` → 404 if the id is unknown.
2. `PartnerViewAssembler.toView` (about eight small queries - single record only): checks `partner.view_sensitive` once; loads KYC, bank detail, addresses (PERMANENT first) and the current rule (latest ACTIVE assignment with `effective_from` ≤ today) with its name; counts the current company and worker links; resolves verifier admin names in one batch call.
3. Aadhaar, PAN and account number are masked here (last 4 visible) unless the caller holds `partner.view_sensitive`. A Super Admin passes that check.

**Database**

| Table | What happens |
|---|---|
| `partner` | SELECT |
| `partner_kyc`, `partner_bank_detail`, `partner_address` | SELECT |
| `partner_rule_assignment`, `partner_commission_rule` | SELECT current rule + name |
| `partner_company_link`, `partner_worker_link` | COUNT current links (partial index) |
| `admin_user` (identity) | names via `AdminActorLookupService` |

**Response (200)**

```json
{
  "success": true,
  "data": {
    "id": "f2dc42b1-1a03-4d3a-8a75-1ded90380aea",
    "partnerCode": "PRT0000001",
    "fullName": "Ravi Kumar Patel",
    "dateOfBirth": "1990-05-15",
    "gender": "MALE",
    "fatherName": "Ramesh Patel",
    "mobileNumber": "9876543210",
    "mobileVerified": false,
    "email": "ravi.patel@example.com",
    "workExperienceYears": 5,
    "status": "ACTIVE",
    "approvedAt": "2026-12-23T11:52:30.818525Z",
    "kyc": {
      "aadhaarNumber": "********0123",
      "panNumber": "******234F",
      "verified": true,
      "verifiedAt": "2026-12-23T11:52:30.774308Z",
      "verifiedBy": {
        "id": "ff92bba5-9855-4e3b-ba20-1af50b2ad922",
        "name": "Platform Super Admin",
        "userType": "ADMIN"
      },
      "aadhaarVerifiedByEkyc": false
    },
    "bankDetail": {
      "accountHolderName": "RAVI KUMAR PATEL",
      "bankName": "State Bank of India",
      "accountNumber": "*******5678",
      "ifscCode": "SBIN0001234",
      "verified": true,
      "verificationMethod": "PENNY_DROP",
      "verificationRef": "stub-82966df4-fca8-4c4f-971f-2f2b2e418331",
      "verifiedAt": "2026-12-23T11:52:31.125615Z",
      "verifiedBy": {
        "id": "ff92bba5-9855-4e3b-ba20-1af50b2ad922",
        "name": "Platform Super Admin",
        "userType": "ADMIN"
      },
      "payoutHoldUntil": "2026-12-24T11:52:31.062906Z"
    },
    "addresses": [
      {
        "id": "7e55c93e-5352-4b06-87b3-f762bf6e9f43",
        "addressType": "PERMANENT",
        "line1": "Flat 12, Shanti Apartments",
        "line2": "Near City Mall, Ring Road",
        "stateId": "f8012b4f-8e0f-41f8-9ff5-2ced69bad1fe",
        "cityId": "3aff6082-3fdb-4fe6-839c-d07187e32118",
        "pincode": "380015"
      },
      {
        "id": "3a21dbe5-3ba1-4095-aa12-ad615558a226",
        "addressType": "CURRENT",
        "line1": "Flat 4, Sunrise Towers",
        "stateId": "f8012b4f-8e0f-41f8-9ff5-2ced69bad1fe",
        "cityId": "3aff6082-3fdb-4fe6-839c-d07187e32118",
        "pincode": "380009"
      }
    ],
    "currentRule": {
      "assignmentId": "192c847d-43f9-41d6-ae97-9c3d700a0de3",
      "commissionRuleId": "c827a5c8-1916-4dc2-af4b-530ad06c3893",
      "commissionRuleName": "Pilot Standard",
      "effectiveFrom": "2026-12-23"
    },
    "currentCompanyLinks": 1,
    "currentWorkerLinks": 1,
    "createdAt": "2026-12-23T11:52:30.474679Z",
    "updatedAt": "2026-12-23T11:52:30.852051Z"
  }
}
```

- `data` is a `PartnerResponse` (field list in *Shared response objects*).

**Errors**

| When | HTTP | Code | Message |
|---|---|---|---|
| Unknown partner id | 404 | `RESOURCE_NOT_FOUND` | Partner not found |
| `id` is not a UUID | 400 | `VALIDATION_ERROR` | Invalid value for parameter 'id' |

Plus the common errors of every endpoint: 401 `UNAUTHENTICATED` / `SESSION_REVOKED`, 403 `ACCESS_DENIED` / `MUST_CHANGE_PASSWORD`.

---

### B4. Register Partner (manual)

`POST /api/v1/admin/partners`

| Item | Value |
|---|---|
| Permission | `partner.create` |
| Code path | `AdminPartnerController.create` → `PartnerService.create` → `PartnerService.register` |
| Transaction | One transaction - everything is saved, or nothing |

**What it does.** Way **B** of adding a partner: the admin types everything. Creates the partner in `PENDING_APPROVAL`, bound to the current default commission rule from today.

**Why it is needed.** Not every partner can do a live Aadhaar OTP check. Both ways (this one and the e-KYC wizard C1-C5) end in the same `register` method, so all duplicate checks and side effects exist only once.

**Request body (JSON)**

| Field | Type | Required | Rules | Example |
|---|---|---|---|---|
| `fullName` | string | yes | Max 150. Trimmed. | `Ravi Kumar Patel` |
| `dateOfBirth` | date `yyyy-MM-dd` | yes | In the past; the partner must be **18 or older** today (IST) - checked by the service (422). | `1990-05-15` |
| `gender` | enum `PartnerGender` | yes | `MALE`, `FEMALE` or `OTHER`. | `MALE` |
| `fatherName` | string | no | Max 150. Blank becomes null. | `Ramesh Patel` |
| `mobileNumber` | string | yes | 10 digits starting 6-9, no +91 (`^[6-9][0-9]{9}$`). Outer spaces trimmed. | `9876543210` |
| `email` | string | no | Valid email, max 320. Lowercased; blank = no email. | `ravi.patel@example.com` |
| `workExperienceYears` | integer | no | 0-70. | `5` |
| `aadhaarNumber` | string | yes | 12 digits; spaces are removed first. Stored encrypted. | `2345 6789 0123` |
| `panNumber` | string | yes | An **individual's** PAN: `^[A-Z]{3}P[A-Z][0-9]{4}[A-Z]$` (4th letter P). Uppercased first. Stored encrypted. | `ABCPE1234F` |
| `permanentAddress` | object `PartnerAddressRequest` | no | Can also be added later (D2). |  |
| `permanentAddress.line1` | string | yes, when the address is sent | Max 255. Trimmed. | `Flat 12, Shanti Apartments` |
| `permanentAddress.line2` | string | no | Max 255. Blank becomes null (omit to clear). | `Near City Mall, Ring Road` |
| `permanentAddress.stateId` | UUID | yes, when the address is sent | A masterdata state. | `f8012b4f-8e0f-41f8-9ff5-2ced69bad1fe` |
| `permanentAddress.cityId` | UUID | yes, when the address is sent | A masterdata city that belongs to `stateId`. | `3aff6082-3fdb-4fe6-839c-d07187e32118` |
| `permanentAddress.pincode` | string | yes, when the address is sent | Exactly 6 digits (outer spaces trimmed). | `380015` |
| `currentAddress` | object `PartnerAddressRequest` | no | Same fields as `permanentAddress`. |  |

Example request:

```json
{
  "fullName": "Ravi Kumar Patel",
  "dateOfBirth": "1990-05-15",
  "gender": "MALE",
  "fatherName": "Ramesh Patel",
  "mobileNumber": "9876543210",
  "email": "Ravi.Patel@Example.com",
  "workExperienceYears": 5,
  "aadhaarNumber": "2345 6789 0123",
  "panNumber": "abcpe1234f",
  "permanentAddress": {
    "line1": "Flat 12, Shanti Apartments",
    "line2": "Near City Mall, Ring Road",
    "stateId": "f8012b4f-8e0f-41f8-9ff5-2ced69bad1fe",
    "cityId": "3aff6082-3fdb-4fe6-839c-d07187e32118",
    "pincode": "380015"
  }
}
```

**How it works inside**

1. `CreatePartnerRequest`'s constructor **normalises before validation**: email lowercased (blank → null), PAN uppercased, spaces removed from the Aadhaar, father's name and mobile trimmed. Then `@Valid` runs (400).
2. Controller → `CreatePartnerCommand` → `PartnerService.create`, which calls `register` with reason "Registered manually".
3. `register`, in this order (every refusal happens before anything is written): addresses valid (state exists, city exists, city belongs to state) → 18+ → mobile and email not used by a partner who is not TERMINATED → HMAC hash of Aadhaar and PAN not in `partner_kyc` (any partner, ever) → a default rule exists.
4. Generates `partner_code` = `PRT` + 7 digits from the `partner_code_seq` sequence.
5. INSERT `partner` (status PENDING_APPROVAL) → INSERT `partner_kyc` (Aadhaar/PAN encrypted by `PartnerEncryptedStringConverter`, plus their hashes) → INSERT 0-2 `partner_address` → INSERT `partner_rule_assignment` (default rule, from today, reason "Default rule at registration") → INSERT `partner_status_history` (null → PENDING_APPROVAL, "Registered manually", admin id + email).
6. The friendly 409 checks run first; the database unique indexes are the real guarantee if two admins register the same person at the same moment.

**Database**

| Table | What happens |
|---|---|
| `partner` | INSERT |
| `partner_kyc` | INSERT (encrypted numbers + HMAC hashes) |
| `partner_address` | INSERT 0-2 rows |
| `partner_rule_assignment` | INSERT (default rule from today) |
| `partner_status_history` | INSERT first row |
| `partner_commission_rule` | SELECT the default rule |
| `state`, `city` | checked through `GeographyLookupService` |

**Response (200)**

```json
{
  "success": true,
  "data": {
    "id": "f2dc42b1-1a03-4d3a-8a75-1ded90380aea",
    "partnerCode": "PRT0000001",
    "fullName": "Ravi Kumar Patel",
    "dateOfBirth": "1990-05-15",
    "gender": "MALE",
    "fatherName": "Ramesh Patel",
    "mobileNumber": "9876543210",
    "mobileVerified": false,
    "email": "ravi.patel@example.com",
    "workExperienceYears": 5,
    "status": "PENDING_APPROVAL",
    "kyc": {
      "aadhaarNumber": "********0123",
      "panNumber": "******234F",
      "verified": false,
      "aadhaarVerifiedByEkyc": false
    },
    "addresses": [
      {
        "id": "7e55c93e-5352-4b06-87b3-f762bf6e9f43",
        "addressType": "PERMANENT",
        "line1": "Flat 12, Shanti Apartments",
        "line2": "Near City Mall, Ring Road",
        "stateId": "f8012b4f-8e0f-41f8-9ff5-2ced69bad1fe",
        "cityId": "3aff6082-3fdb-4fe6-839c-d07187e32118",
        "pincode": "380015"
      }
    ],
    "currentRule": {
      "assignmentId": "192c847d-43f9-41d6-ae97-9c3d700a0de3",
      "commissionRuleId": "c827a5c8-1916-4dc2-af4b-530ad06c3893",
      "commissionRuleName": "Pilot Standard",
      "effectiveFrom": "2026-12-23"
    },
    "currentCompanyLinks": 0,
    "currentWorkerLinks": 0,
    "createdAt": "2026-12-23T11:52:30.474679Z",
    "updatedAt": "2026-12-23T11:52:30.474679Z"
  }
}
```

- `kyc.verified` is false until D4. `mobileVerified` is false for a manual registration.
- No `bankDetail`, `approvedAt` or `statusReason` yet (null fields are omitted).

**Errors**

| When | HTTP | Code | Message |
|---|---|---|---|
| A field breaks its rule (see the table above) | 400 | `VALIDATION_ERROR` | Request validation failed (+ `fieldErrors`) |
| Body missing, not JSON, or an unknown enum value / bad date format | 400 | `MALFORMED_REQUEST` | Request body is missing or malformed |
| `stateId` does not exist | 400 | `VALIDATION_ERROR` | Unknown state. |
| `cityId` does not exist | 400 | `VALIDATION_ERROR` | Unknown city. |
| The city is in another state | 400 | `VALIDATION_ERROR` | The selected city does not belong to the selected state. |
| Under 18 today (IST) | 422 | `BUSINESS_RULE_VIOLATION` | A partner must be at least 18 years old. |
| Mobile used by a partner who is not TERMINATED | 409 | `CONFLICT` | A partner with this mobile number already exists. |
| Email used by a partner who is not TERMINATED | 409 | `CONFLICT` | A partner with this email already exists. |
| Aadhaar used by any partner, ever | 409 | `CONFLICT` | A partner with this Aadhaar number already exists. |
| PAN used by any partner, ever | 409 | `CONFLICT` | A partner with this PAN number already exists. |
| No default commission rule exists yet | 422 | `BUSINESS_RULE_VIOLATION` | No default commission rule is set. A Super Admin must create a rule and make it the default before partners can be registered. |
| Two admins registered the same person at the same moment (database unique index) | 409 | `CONFLICT` | This conflicts with an existing record (e.g. a duplicate email, username, or name) |

Plus the common errors of every endpoint: 401 `UNAUTHENTICATED` / `SESSION_REVOKED`, 403 `ACCESS_DENIED` / `MUST_CHANGE_PASSWORD`.

---

### B5. Edit Partner Profile

`PUT /api/v1/admin/partners/{id}`

| Item | Value |
|---|---|
| Permission | `partner.edit` |
| Code path | `AdminPartnerController.update` → `PartnerService.update` |
| Transaction | One transaction; partner row locked |

**What it does.** Full replace of the personal fields: name, date of birth, gender, father's name, mobile, email, work experience.

**Why it is needed.** Corrections. KYC numbers, bank details and addresses have their own endpoints (D-group).

**Path parameters**

| Name | Type | Meaning |
|---|---|---|
| `id` | UUID | The partner's id. |

**Request body (JSON)**

| Field | Type | Required | Rules | Example |
|---|---|---|---|---|
| `fullName` | string | yes | Max 150. Trimmed. | `Ravi Kumar Patel` |
| `dateOfBirth` | date `yyyy-MM-dd` | yes | In the past; 18+ (422). | `1990-05-15` |
| `gender` | enum `PartnerGender` | yes | `MALE` / `FEMALE` / `OTHER`. | `MALE` |
| `fatherName` | string | no | Max 150. Omit or blank **clears** it. | `Ramesh Patel` |
| `mobileNumber` | string | yes | Same rule as B4. | `9876543210` |
| `email` | string | no | Valid email, max 320, lowercased. Omit or blank **clears** it. | `ravi.patel@example.com` |
| `workExperienceYears` | integer | no | 0-70. Omit to clear. | `6` |

Example request:

```json
{
  "fullName": "Ravi Kumar Patel",
  "dateOfBirth": "1990-05-15",
  "gender": "MALE",
  "fatherName": "Ramesh Patel",
  "mobileNumber": "9876543210",
  "email": "ravi.patel@example.com",
  "workExperienceYears": 6
}
```

**How it works inside**

1. `PartnerChecks.lockEditable`: lock the row (`SELECT ... FOR UPDATE`), 404 if unknown, 422 if TERMINATED. Any other status (including REJECTED) can be edited.
2. 18+ (422); mobile/email not used by another partner who is not TERMINATED (409).
3. `Partner.updateProfile`: a **different mobile number clears `mobile_verified_at`** (the SMS code proved the old number).
4. If the name or date of birth changed and the KYC has the *Aadhaar verified by e-KYC* mark, the mark is removed (e-KYC confirmed the old values). The admin's own KYC verification stays.

**Database**

| Table | What happens |
|---|---|
| `partner` | UPDATE profile columns (maybe `mobile_verified_at = NULL`) |
| `partner_kyc` | UPDATE `aadhaar_ekyc_verified_at/reference = NULL` - only when name/DOB changed and a mark existed |

**Response (200)**

```json
{
  "success": true,
  "data": {
    "id": "f2dc42b1-1a03-4d3a-8a75-1ded90380aea",
    "partnerCode": "PRT0000001",
    "fullName": "Ravi Kumar Patel",
    "dateOfBirth": "1990-05-15",
    "gender": "MALE",
    "fatherName": "Ramesh Patel",
    "mobileNumber": "9876543210",
    "mobileVerified": false,
    "email": "ravi.patel@example.com",
    "workExperienceYears": 6,
    "status": "ACTIVE",
    "approvedAt": "2026-12-23T11:52:30.818525Z",
    "kyc": {
      "aadhaarNumber": "********0123",
      "panNumber": "******234F",
      "verified": true,
      "verifiedAt": "2026-12-23T11:52:30.774308Z",
      "verifiedBy": {
        "id": "ff92bba5-9855-4e3b-ba20-1af50b2ad922",
        "name": "Platform Super Admin",
        "userType": "ADMIN"
      },
      "aadhaarVerifiedByEkyc": false
    },
    "bankDetail": {
      "accountHolderName": "RAVI KUMAR PATEL",
      "bankName": "State Bank of India",
      "accountNumber": "*******5678",
      "ifscCode": "SBIN0001234",
      "verified": true,
      "verificationMethod": "PENNY_DROP",
      "verificationRef": "stub-82966df4-fca8-4c4f-971f-2f2b2e418331",
      "verifiedAt": "2026-12-23T11:52:31.125615Z",
      "verifiedBy": {
        "id": "ff92bba5-9855-4e3b-ba20-1af50b2ad922",
        "name": "Platform Super Admin",
        "userType": "ADMIN"
      },
      "payoutHoldUntil": "2026-12-24T11:52:31.062906Z"
    },
    "addresses": [
      {
        "id": "7e55c93e-5352-4b06-87b3-f762bf6e9f43",
        "addressType": "PERMANENT",
        "line1": "Flat 12, Shanti Apartments",
        "line2": "Near City Mall, Ring Road",
        "stateId": "f8012b4f-8e0f-41f8-9ff5-2ced69bad1fe",
        "cityId": "3aff6082-3fdb-4fe6-839c-d07187e32118",
        "pincode": "380015"
      },
      {
        "id": "3a21dbe5-3ba1-4095-aa12-ad615558a226",
        "addressType": "CURRENT",
        "line1": "Flat 4, Sunrise Towers",
        "stateId": "f8012b4f-8e0f-41f8-9ff5-2ced69bad1fe",
        "cityId": "3aff6082-3fdb-4fe6-839c-d07187e32118",
        "pincode": "380009"
      }
    ],
    "currentRule": {
      "assignmentId": "192c847d-43f9-41d6-ae97-9c3d700a0de3",
      "commissionRuleId": "c827a5c8-1916-4dc2-af4b-530ad06c3893",
      "commissionRuleName": "Pilot Standard",
      "effectiveFrom": "2026-12-23"
    },
    "currentCompanyLinks": 1,
    "currentWorkerLinks": 1,
    "createdAt": "2026-12-23T11:52:30.474679Z",
    "updatedAt": "2026-12-28T06:05:40.000Z"
  }
}
```

**Errors**

| When | HTTP | Code | Message |
|---|---|---|---|
| A field breaks its rule (see the table above) | 400 | `VALIDATION_ERROR` | Request validation failed (+ `fieldErrors`) |
| Body missing, not JSON, or an unknown enum value / bad date format | 400 | `MALFORMED_REQUEST` | Request body is missing or malformed |
| Under 18 | 422 | `BUSINESS_RULE_VIOLATION` | A partner must be at least 18 years old. |
| Mobile used by another partner who is not TERMINATED | 409 | `CONFLICT` | A partner with this mobile number already exists. |
| Email used by another partner who is not TERMINATED | 409 | `CONFLICT` | A partner with this email already exists. |
| The partner is TERMINATED (read-only) | 422 | `BUSINESS_RULE_VIOLATION` | This partner is TERMINATED and can no longer be changed. |
| Unknown partner id | 404 | `RESOURCE_NOT_FOUND` | Partner not found |

Plus the common errors of every endpoint: 401 `UNAUTHENTICATED` / `SESSION_REVOKED`, 403 `ACCESS_DENIED` / `MUST_CHANGE_PASSWORD`.

---

### B6. Change Partner Status

`POST /api/v1/admin/partners/{id}/status`

| Item | Value |
|---|---|
| Permission | `partner.manage_status` |
| Code path | `AdminPartnerController.updateStatus` → `PartnerStatusService.updateStatus` |
| Transaction | One transaction; partner row locked |

**What it does.** Moves a partner to an explicit target status (approve, reject, resubmit, suspend, reinstate, terminate).

**Why it is needed.** The approval lifecycle. Every change is recorded in the status history in the same transaction.

**Allowed moves** (anything else, including "already in that status", is 400):

| From | To | `reason` | Extra rule |
|---|---|---|---|
| PENDING_APPROVAL | ACTIVE (approve) | optional | KYC must be verified (D4), else 422 |
| PENDING_APPROVAL | REJECTED | **required** | - |
| REJECTED | PENDING_APPROVAL (resubmit) | optional | - |
| ACTIVE | SUSPENDED | **required** | - |
| SUSPENDED | ACTIVE (reinstate) | optional | `approvedAt` keeps the first approval time |
| ACTIVE or SUSPENDED | TERMINATED | **required** | final - the partner becomes read-only |

**Path parameters**

| Name | Type | Meaning |
|---|---|---|
| `id` | UUID | The partner's id. |

**Request body (JSON)**

| Field | Type | Required | Rules | Example |
|---|---|---|---|---|
| `status` | enum `PartnerStatus` | yes | The target status. | `ACTIVE` |
| `reason` | string | see table | Max 500. Required for REJECTED, SUSPENDED, TERMINATED. Blank counts as missing. | `Documents could not be verified` |

Example request:

```json
{
  "status": "ACTIVE"
}
```

**How it works inside**

1. Lock the partner (404).
2. Same status → 400; move not in the allowed table → 400; reason missing where required → 400.
3. PENDING_APPROVAL → ACTIVE needs `partner_kyc.verified_at` set → else 422.
4. → TERMINATED needs **no current company or worker link** → else 422 (transfer or end them first: F3/F4, F8/F9, or all at once with F11/F12).
5. `Partner.changeStatus`: sets `status`, sets `status_reason` to this request's reason (or null), and stamps `approved_at` the first time the partner becomes ACTIVE (never changed afterwards).
6. INSERT `partner_status_history` (from, to, reason, admin id, admin email snapshot).

**Database**

| Table | What happens |
|---|---|
| `partner` | UPDATE `status`, `status_reason` (+ `approved_at` on first approval) |
| `partner_status_history` | INSERT one row |
| `partner_kyc` | SELECT (approval only) |
| `partner_company_link`, `partner_worker_link` | COUNT current links (termination only) |

**Response (200)**

```json
{
  "success": true,
  "data": {
    "id": "f2dc42b1-1a03-4d3a-8a75-1ded90380aea",
    "partnerCode": "PRT0000001",
    "fullName": "Ravi Kumar Patel",
    "dateOfBirth": "1990-05-15",
    "gender": "MALE",
    "fatherName": "Ramesh Patel",
    "mobileNumber": "9876543210",
    "mobileVerified": false,
    "email": "ravi.patel@example.com",
    "workExperienceYears": 5,
    "status": "ACTIVE",
    "approvedAt": "2026-12-23T11:52:30.818525Z",
    "kyc": {
      "aadhaarNumber": "********0123",
      "panNumber": "******234F",
      "verified": true,
      "verifiedAt": "2026-12-23T11:52:30.774308Z",
      "verifiedBy": {
        "id": "ff92bba5-9855-4e3b-ba20-1af50b2ad922",
        "name": "Platform Super Admin",
        "userType": "ADMIN"
      },
      "aadhaarVerifiedByEkyc": false
    },
    "bankDetail": {
      "accountHolderName": "RAVI KUMAR PATEL",
      "bankName": "State Bank of India",
      "accountNumber": "*******5678",
      "ifscCode": "SBIN0001234",
      "verified": true,
      "verificationMethod": "PENNY_DROP",
      "verificationRef": "stub-82966df4-fca8-4c4f-971f-2f2b2e418331",
      "verifiedAt": "2026-12-23T11:52:31.125615Z",
      "verifiedBy": {
        "id": "ff92bba5-9855-4e3b-ba20-1af50b2ad922",
        "name": "Platform Super Admin",
        "userType": "ADMIN"
      },
      "payoutHoldUntil": "2026-12-24T11:52:31.062906Z"
    },
    "addresses": [
      {
        "id": "7e55c93e-5352-4b06-87b3-f762bf6e9f43",
        "addressType": "PERMANENT",
        "line1": "Flat 12, Shanti Apartments",
        "line2": "Near City Mall, Ring Road",
        "stateId": "f8012b4f-8e0f-41f8-9ff5-2ced69bad1fe",
        "cityId": "3aff6082-3fdb-4fe6-839c-d07187e32118",
        "pincode": "380015"
      },
      {
        "id": "3a21dbe5-3ba1-4095-aa12-ad615558a226",
        "addressType": "CURRENT",
        "line1": "Flat 4, Sunrise Towers",
        "stateId": "f8012b4f-8e0f-41f8-9ff5-2ced69bad1fe",
        "cityId": "3aff6082-3fdb-4fe6-839c-d07187e32118",
        "pincode": "380009"
      }
    ],
    "currentRule": {
      "assignmentId": "192c847d-43f9-41d6-ae97-9c3d700a0de3",
      "commissionRuleId": "c827a5c8-1916-4dc2-af4b-530ad06c3893",
      "commissionRuleName": "Pilot Standard",
      "effectiveFrom": "2026-12-23"
    },
    "currentCompanyLinks": 1,
    "currentWorkerLinks": 1,
    "createdAt": "2026-12-23T11:52:30.474679Z",
    "updatedAt": "2026-12-23T11:52:30.852051Z"
  }
}
```

**Errors**

| When | HTTP | Code | Message |
|---|---|---|---|
| A field breaks its rule (see the table above) | 400 | `VALIDATION_ERROR` | Request validation failed (+ `fieldErrors`) |
| Body missing, not JSON, or an unknown enum value / bad date format | 400 | `MALFORMED_REQUEST` | Request body is missing or malformed |
| Already in that status | 400 | `VALIDATION_ERROR` | Partner is already ACTIVE. |
| Move not allowed (e.g. from TERMINATED) | 400 | `VALIDATION_ERROR` | Cannot move a partner from TERMINATED to ACTIVE. |
| Reason missing for REJECTED / SUSPENDED / TERMINATED | 400 | `VALIDATION_ERROR` | A reason is required when setting status to SUSPENDED. |
| Approve while KYC is not verified | 422 | `BUSINESS_RULE_VIOLATION` | The partner's KYC must be verified before the partner can be approved. |
| Terminate while the partner still holds links | 422 | `BUSINESS_RULE_VIOLATION` | Transfer or end this partner's 2 current company links and 1 worker link before terminating. |
| Unknown partner id | 404 | `RESOURCE_NOT_FOUND` | Partner not found |

Plus the common errors of every endpoint: 401 `UNAUTHENTICATED` / `SESSION_REVOKED`, 403 `ACCESS_DENIED` / `MUST_CHANGE_PASSWORD`.

---

### B7. Bulk Change Partner Status

`POST /api/v1/admin/partners/bulk-status`

| Item | Value |
|---|---|
| Permission | `partner.manage_status` |
| Code path | `AdminPartnerController.bulkUpdateStatus` → `PartnerStatusService.bulkUpdateStatus` |
| Transaction | One transaction for the whole batch |

**What it does.** Applies B6's exact rules to up to 500 partners, each on its own. Partial success is normal.

**Why it is needed.** Mass actions from the list page (e.g. suspend several partners).

**Request body (JSON)**

| Field | Type | Required | Rules | Example |
|---|---|---|---|---|
| `ids` | array of UUID | yes | 1-500 ids (duplicates collapse). | `["f2dc42b1-1a03-4d3a-8a75-1ded90380aea"]` |
| `status` | enum `PartnerStatus` | yes | Target status. | `SUSPENDED` |
| `reason` | string | see B6 | Max 500. Required for REJECTED, SUSPENDED, TERMINATED. | `Complaint under review` |

Example request:

```json
{
  "ids": [
    "f2dc42b1-1a03-4d3a-8a75-1ded90380aea"
  ],
  "status": "SUSPENDED",
  "reason": "Complaint under review"
}
```

**How it works inside**

1. Ids are processed in **sorted order**, so two overlapping bulk requests lock shared partners in the same order and wait instead of deadlocking.
2. For each id: the same checks as B6. An unknown id → failure "Not found"; a refused move → failure with the same message B6 would give.
3. One shared transaction is safe because every failure is a Java check thrown before anything is written for that id.
4. TERMINATED: a partner who still holds links fails with B6's "Transfer or end this partner's ..." message; the others are terminated.
5. Note: a missing reason for REJECTED/SUSPENDED/TERMINATED is **not** a 400 here - every id fails with "A reason is required..." in `failures`.

**Database**

| Table | What happens |
|---|---|
| `partner` | lock + UPDATE each succeeding row |
| `partner_status_history` | INSERT per success |

**Response (200)**

```json
{
  "success": true,
  "data": {
    "successCount": 1,
    "failures": [
      {
        "id": "00000000-0000-0000-0000-000000000000",
        "reason": "Not found"
      },
      {
        "id": "0c01825c-3d19-4be5-9902-509a0c2d5d28",
        "reason": "Cannot move a partner from TERMINATED to SUSPENDED."
      }
    ]
  }
}
```

- `data` is a `BulkActionResult`.

**Errors**

| When | HTTP | Code | Message |
|---|---|---|---|
| A field breaks its rule (see the table above) | 400 | `VALIDATION_ERROR` | Request validation failed (+ `fieldErrors`) |
| Body missing, not JSON, or an unknown enum value / bad date format | 400 | `MALFORMED_REQUEST` | Request body is missing or malformed |

Plus the common errors of every endpoint: 401 `UNAUTHENTICATED` / `SESSION_REVOKED`, 403 `ACCESS_DENIED` / `MUST_CHANGE_PASSWORD`.

---

### B8. Partner Status History

`GET /api/v1/admin/partners/{id}/status-history`

| Item | Value |
|---|---|
| Permission | `partner.view` |
| Code path | `AdminPartnerController.statusHistory` → `PartnerStatusService.listStatusHistory` |
| Transaction | Read-only |

**What it does.** Every status change of one partner, newest first, with who made it and why.

**Why it is needed.** Audit trail (who approved / suspended / terminated, and the reason).

**Path parameters**

| Name | Type | Meaning |
|---|---|---|
| `id` | UUID | The partner's id. |

**Query parameters**

| Name | Type | Required | Rules | Example |
|---|---|---|---|---|
| `page` | integer | no | 0-based page number. Default `0`. | `0` |
| `size` | integer | no | Rows per page. Default `100`; values above `500` are capped at 500. | `20` |
| `sort` | string | no | Only `createdAt` is allowed (`createdAt,asc` for oldest first). Default and recommended: leave it out (newest first). | `createdAt,desc` |

**How it works inside**

1. `SortValidation.assertSortable(pageable, {createdAt})` → 400 for any other property.
2. `requireExists` → 404.
3. `findByPartnerIdOrderByCreatedAtDesc(id, pageable)`.
4. Admin names resolved in one batch (`AdminActorLookupService.findNames`); an empty admin id shows as `System`.

**Database**

| Table | What happens |
|---|---|
| `partner_status_history` | SELECT (paged) |
| `admin_user` | names via the identity lookup |

**Response (200)**

```json
{
  "success": true,
  "data": {
    "content": [
      {
        "id": "fb6d6656-6d10-41d8-825c-b6e7b9225dbc",
        "fromStatus": "PENDING_APPROVAL",
        "toStatus": "ACTIVE",
        "changedBy": {
          "id": "ff92bba5-9855-4e3b-ba20-1af50b2ad922",
          "name": "Platform Super Admin",
          "userType": "ADMIN"
        },
        "changedAt": "2026-12-23T11:52:30.819740Z"
      },
      {
        "id": "d9abb1eb-a535-47d0-90b6-3c9da0aba61c",
        "toStatus": "PENDING_APPROVAL",
        "reason": "Registered manually",
        "changedBy": {
          "id": "ff92bba5-9855-4e3b-ba20-1af50b2ad922",
          "name": "Platform Super Admin",
          "userType": "ADMIN"
        },
        "changedAt": "2026-12-23T11:52:30.516576Z"
      }
    ],
    "page": 0,
    "size": 20,
    "totalElements": 2,
    "totalPages": 1,
    "first": true,
    "last": true
  }
}
```

- The registration row has no `fromStatus`; its `reason` is `Registered manually` or `Registered through Aadhaar e-KYC`.
- Without `sort` the order is newest first.

**Errors**

| When | HTTP | Code | Message |
|---|---|---|---|
| `sort` uses a property other than `createdAt` | 400 | `VALIDATION_ERROR` | Cannot sort by 'toStatus'. Allowed fields: createdAt |
| Unknown partner id | 404 | `RESOURCE_NOT_FOUND` | Partner not found |

Plus the common errors of every endpoint: 401 `UNAUTHENTICATED` / `SESSION_REVOKED`, 403 `ACCESS_DENIED` / `MUST_CHANGE_PASSWORD`.

---

### B9. Export Partners to Excel

`POST /api/v1/admin/partners/export`

| Item | Value |
|---|---|
| Permission | `partner.export` |
| Code path | `AdminPartnerController.export` → `PartnerService.exportToExcel` |
| Transaction | Read-only |

**What it does.** Downloads an `.xlsx` file (`partners.xlsx`) - **not JSON**.

**Why it is needed.** Offline reporting. Aadhaar, PAN and account numbers are **never** exported, whatever the caller's permissions (an Excel file gets emailed and copied around).

**Request body (JSON)**

| Field | Type | Required | Rules | Example |
|---|---|---|---|---|
| `ids` | array of UUID | no | Exact set to export, **at most 500** (else 400). When non-empty, all filters below are ignored; unknown ids are skipped. |  |
| `status` | array of `PartnerStatus` | no | Same meaning as B1. | `["ACTIVE"]` |
| `search` | string | no | Same as B1. |  |
| `kycVerified` | boolean | no | Same as B1. | `true` |
| `createdFrom` | date | no | Same as B1 (IST day). | `2026-12-01` |
| `createdTo` | date | no | Same as B1 (IST day). | `2026-12-31` |
| `stateId` | array of UUID | no | Same as B1. |  |
| `cityId` | array of UUID | no | Same as B1. |  |

Send `{}` to export everyone. A body is required (an empty body is 400 `MALFORMED_REQUEST`).

Example request:

```json
{
  "status": [
    "ACTIVE"
  ],
  "kycVerified": true
}
```

**How it works inside**

1. `ids` given → `findAllById(ids)`, sorted newest first; otherwise the B1 filters with sort `createdAt DESC` (no paging).
2. KYC-verified and bank-verified flags are fetched with `IN (...)` lookups in chunks of 1,000 ids.
3. `ExcelWriter.write("Partners", headers, rows)` builds the workbook.
4. Columns: Partner Code, Full Name, Mobile Number, Email, Work Experience (Years), Status, KYC Verified (Yes/No), Bank Verified (Yes/No), Created At (ISO-8601 UTC text).

**Database**

| Table | What happens |
|---|---|
| `partner` | SELECT all matching |
| `partner_kyc`, `partner_bank_detail` | SELECT verified ids |
| `partner_address` | subquery when filtering by state/city |

**Response (200)** - a binary `.xlsx` file.

- Response headers: `Content-Type: application/vnd.openxmlformats-officedocument.spreadsheetml.sheet`, `Content-Disposition: attachment; filename="partners.xlsx"`. In Postman use **Send and Download**.

**Errors**

| When | HTTP | Code | Message |
|---|---|---|---|
| More than 500 `ids` | 400 | `VALIDATION_ERROR` | Request validation failed (+ `fieldErrors` on `ids`) |
| Body missing, not JSON, or an unknown enum value / bad date format | 400 | `MALFORMED_REQUEST` | Request body is missing or malformed |

Plus the common errors of every endpoint: 401 `UNAUTHENTICATED` / `SESSION_REVOKED`, 403 `ACCESS_DENIED` / `MUST_CHANGE_PASSWORD`.

---

## C. Add Partner via Aadhaar e-KYC

Base path: `/api/v1/admin/partners/intake`

The other way of adding a partner: SMS code → Aadhaar OTP → UIDAI's details pre-fill the form (name and date of birth locked) → register. Run the five requests in order. All need `partner.create`.

### C1. Step 1 - Send SMS Code

`POST /api/v1/admin/partners/intake/mobile-otp`

| Item | Value |
|---|---|
| Permission | `partner.create` |
| Code path | `AdminPartnerIntakeController.sendMobileOtp` → `PartnerIntakeService.sendMobileOtp` |
| Transaction | **No transaction** (each repository call commits on its own; the SMS call holds no DB connection) |

**What it does.** Texts a 6-digit code to the partner's mobile number. Valid for 10 minutes.

**Why it is needed.** Proves the partner really has this phone. The verified number becomes the partner's mobile number and is marked verified.

**Request body (JSON)**

| Field | Type | Required | Rules | Example |
|---|---|---|---|---|
| `mobileNumber` | string | yes | 10 digits starting 6-9, no +91. Outer spaces trimmed. | `9123409876` |

Example request:

```json
{
  "mobileNumber": "9123409876"
}
```

**How it works inside**

1. A partner who is not TERMINATED already has this number → 409 **before** any SMS is sent.
2. Redis rate limits (10-minute window): max 3 codes per number (`partner-intake:mobile-send:number:<n>`) and max 10 per admin IP (`partner-intake:mobile-send:ip:<ip>`) → 422. (If Redis is down the limiter allows the request - shared `RateLimiter` behaviour.)
3. A random 6-digit code (`SecureRandom`) is generated; only its **BCrypt hash** is saved, in `partner_mobile_otp` (purpose INTAKE, expires in 10 minutes). Saved **before** the SMS, so a DB problem never sends a code that cannot work.
4. `NotificationService.sendSms` sends: "Your Anytime Work verification code is NNNNNN. It expires in 10 minutes." (the same DLT-registered text as the worker wizard). Locally (`atw.sms.provider=log`) it is only written to the app log as `[DEV SMS] ...`.

**Database**

| Table | What happens |
|---|---|
| `partner` | SELECT (mobile already used?) |
| `partner_mobile_otp` | INSERT (code hash, expires_at, attempts 0) |
| Redis | INCR two rate-limit counters |

**Response (200)**

```json
{
  "success": true,
  "data": {
    "otpId": "3a76c0eb-d3d6-4f34-ad5f-c37fd2d3945b",
    "expiresInSeconds": 600
  }
}
```

- The code itself is never returned.

**Errors**

| When | HTTP | Code | Message |
|---|---|---|---|
| A field breaks its rule (see the table above) | 400 | `VALIDATION_ERROR` | Request validation failed (+ `fieldErrors`) |
| A partner who is not TERMINATED has this number | 409 | `CONFLICT` | A partner with this mobile number already exists. |
| More than 3 codes for this number or 10 from this IP in 10 minutes | 422 | `BUSINESS_RULE_VIOLATION` | Too many attempts. Please try again later. |
| The SMS provider failed (the saved code simply expires) | 422 | `BUSINESS_RULE_VIOLATION` | Failed to send SMS to 9123409876 |

Plus the common errors of every endpoint: 401 `UNAUTHENTICATED` / `SESSION_REVOKED`, 403 `ACCESS_DENIED` / `MUST_CHANGE_PASSWORD`.

---

### C2. Step 2 - Verify SMS Code

`POST /api/v1/admin/partners/intake/mobile-otp/verify`

| Item | Value |
|---|---|
| Permission | `partner.create` |
| Code path | `AdminPartnerIntakeController.verifyMobileOtp` → `PartnerIntakeService.verifyMobileOtp` |
| Transaction | No transaction (so a wrong try is saved even though the request fails) |

**What it does.** Checks the code the partner received.

**Why it is needed.** Completes the mobile proof that step 5 will consume.

**Request body (JSON)**

| Field | Type | Required | Rules | Example |
|---|---|---|---|---|
| `otpId` | UUID | yes | From step 1. | `3a76c0eb-d3d6-4f34-ad5f-c37fd2d3945b` |
| `code` | string | yes | Exactly 6 digits (outer spaces trimmed). | `482913` |

Locally, copy the code from the app log line `[DEV SMS] to='...' Your Anytime Work verification code is ...`.

Example request:

```json
{
  "otpId": "3a76c0eb-d3d6-4f34-ad5f-c37fd2d3945b",
  "code": "482913"
}
```

**How it works inside**

1. Find the code row with purpose INTAKE → unknown → 400.
2. Already consumed → 400. **Already verified → success, nothing changes** (safe retry after a timeout).
3. Expired (after 10 minutes) → 400. 5 wrong tries already → 422 (even the right code is then refused - send a new one).
4. `attempts + 1`; wrong code → the attempt is saved, then 400. Right code → `verified_at = now`.
5. Every "bad code" case gives the same message, so nobody can probe which case it was.
6. Two verifies of the same code at the same moment: the `@Version` column detects it and the service retries against the fresh row (up to 5 times).

**Database**

| Table | What happens |
|---|---|
| `partner_mobile_otp` | SELECT; UPDATE `attempts` / `verified_at` |

**Response (200)**

```json
{
  "success": true
}
```

- Success has no `data`: the body is just `{"success": true}`.

**Errors**

| When | HTTP | Code | Message |
|---|---|---|---|
| A field breaks its rule (see the table above) | 400 | `VALIDATION_ERROR` | Request validation failed (+ `fieldErrors`) |
| Unknown, expired, already used, or wrong code (one message for all) | 400 | `VALIDATION_ERROR` | Invalid or expired verification code |
| 5 wrong tries already | 422 | `BUSINESS_RULE_VIOLATION` | Too many invalid attempts. Please request a new code. |

Plus the common errors of every endpoint: 401 `UNAUTHENTICATED` / `SESSION_REVOKED`, 403 `ACCESS_DENIED` / `MUST_CHANGE_PASSWORD`.

---

### C3. Step 3 - Send Aadhaar OTP

`POST /api/v1/admin/partners/intake/aadhaar-otp`

| Item | Value |
|---|---|
| Permission | `partner.create` |
| Code path | `AdminPartnerIntakeController.sendAadhaarOtp` → `PartnerIntakeService.sendAadhaarOtp` → kyc module's `AadhaarKycPort.sendOtp` |
| Transaction | No transaction (the provider call holds no DB connection) |

**What it does.** Starts a live Aadhaar e-KYC check: UIDAI sends an OTP to the mobile number linked to the Aadhaar. Valid for 10 minutes.

**Why it is needed.** UIDAI's verified name and date of birth will be **locked** into the partner record, so they cannot be typed wrong or faked.

**Request body (JSON)**

| Field | Type | Required | Rules | Example |
|---|---|---|---|---|
| `aadhaarNumber` | string | yes | 12 digits; spaces removed first. | `3456 7890 1234` |
| `consentGiven` | boolean | yes | Must be `true`: the partner agreed to the e-KYC check. | `true` |

Example request:

```json
{
  "aadhaarNumber": "3456 7890 1234",
  "consentGiven": true
}
```

**How it works inside**

1. Checked in this order, so a request that would fail never reaches the paid provider: consent (400) → Aadhaar hash already in `partner_kyc` (409, any partner ever) → rate limits keyed by the **hash**, never the number (3 per Aadhaar, 10 per IP, 10 minutes → 422) → provider call.
2. `AadhaarKycPort.sendOtp(aadhaar, "Partner Registration KYC")` - the stub locally, Sandbox when `atw.aadhaar-kyc.provider=sandbox`. A provider refusal → 422.
3. INSERT `partner_aadhaar_verification`: Aadhaar **encrypted**, its HMAC hash, the provider reference, status OTP_SENT, expiry, consent time and consent IP.

**Database**

| Table | What happens |
|---|---|
| `partner_kyc` | SELECT (Aadhaar hash already used?) |
| `partner_aadhaar_verification` | INSERT |
| Redis | INCR two rate-limit counters |

**Response (200)**

```json
{
  "success": true,
  "data": {
    "verificationId": "0ac5acd7-4512-4f9e-968e-37272da8a8aa",
    "expiresInSeconds": 600
  }
}
```

**Errors**

| When | HTTP | Code | Message |
|---|---|---|---|
| A field breaks its rule (see the table above) | 400 | `VALIDATION_ERROR` | Request validation failed (+ `fieldErrors`) |
| `consentGiven` false (field error on `consentGiven`) | 400 | `VALIDATION_ERROR` | Request validation failed |
| This Aadhaar belongs to a partner (any status, ever) | 409 | `CONFLICT` | A partner with this Aadhaar number already exists. |
| More than 3 sends for this Aadhaar or 10 from this IP in 10 minutes | 422 | `BUSINESS_RULE_VIOLATION` | Too many attempts. Please try again later. |
| The provider refused or could not be reached | 422 | `BUSINESS_RULE_VIOLATION` | (provider message, e.g. "Aadhaar e-KYC provider timed out - please try again.") |

Plus the common errors of every endpoint: 401 `UNAUTHENTICATED` / `SESSION_REVOKED`, 403 `ACCESS_DENIED` / `MUST_CHANGE_PASSWORD`.

---

### C4. Step 4 - Verify Aadhaar OTP

`POST /api/v1/admin/partners/intake/aadhaar-otp/verify`

| Item | Value |
|---|---|
| Permission | `partner.create` |
| Code path | `AdminPartnerIntakeController.verifyAadhaarOtp` → `PartnerIntakeService.verifyAadhaarOtp` → `AadhaarKycPort.verifyOtp` |
| Transaction | No transaction (attempts are saved even when the request fails) |

**What it does.** Checks the Aadhaar OTP with the provider and returns UIDAI's verified details to pre-fill the form.

**Why it is needed.** `fullName` and `dateOfBirth` returned here are the values step 5 will lock into the partner.

**Request body (JSON)**

| Field | Type | Required | Rules | Example |
|---|---|---|---|---|
| `verificationId` | UUID | yes | From step 3. | `0ac5acd7-4512-4f9e-968e-37272da8a8aa` |
| `otp` | string | yes | Not blank, max 10 (outer spaces trimmed). Locally the stub accepts only `123456`. | `123456` |

Example request:

```json
{
  "verificationId": "0ac5acd7-4512-4f9e-968e-37272da8a8aa",
  "otp": "123456"
}
```

**How it works inside**

1. Unknown → 400; already verified or used → 400; FAILED → 422; expired → 400; 3 attempts already → 422.
2. `attempts + 1`, then the provider call. A provider error (wrong OTP, timeout, ...) is saved as an attempt; the **3rd** one marks the check FAILED (final) and wipes the encrypted Aadhaar. Then 422.
3. The check also FAILS (422) if the provider returned no date of birth, the person is under 18, or the name is missing or longer than 150 characters (register such a partner manually).
4. Success: status VERIFIED, `verified_at`, `verified_full_name`, `verified_date_of_birth` saved.
5. Pre-fill helpers: `gender` mapped from M/F/T (or MALE/FEMALE/TRANSGENDER/OTHER) to MALE/FEMALE/OTHER, else null; `stateId`/`cityId` found by an exact, case-insensitive name match against masterdata (UIDAI's district vs masterdata cities), else null.
6. Gender, father's name and address are **only returned, never stored** here.
7. Two submits of the same OTP at the same moment: the second gets 409 (no retry - the provider OTP is single-use).

**Database**

| Table | What happens |
|---|---|
| `partner_aadhaar_verification` | SELECT; UPDATE attempts / status / verified values |
| `state`, `city` | name lookup through `GeographyLookupService` |

**Response (200)**

```json
{
  "success": true,
  "data": {
    "verificationId": "0ac5acd7-4512-4f9e-968e-37272da8a8aa",
    "fullName": "Stub Verified Worker",
    "dateOfBirth": "1995-01-01",
    "gender": "MALE",
    "genderAsProvided": "MALE",
    "fatherName": "S/O: Stub Father Name",
    "addressLine1": "123 Stub Street",
    "pincode": "110001",
    "stateName": "Delhi",
    "stateId": "a557341c-2da7-4006-af8e-9b3a8e32a5f4",
    "districtName": "New Delhi",
    "cityId": "9553ba67-7c12-4ad9-9b0c-93c408c75fbe"
  }
}
```

- This example is the local **stub** provider's fixed answer.
- Show `fullName` and `dateOfBirth` read-only. `fatherName` is UIDAI's "care of" text as is; the admin may clean it up. No photo is kept.

**Errors**

| When | HTTP | Code | Message |
|---|---|---|---|
| A field breaks its rule (see the table above) | 400 | `VALIDATION_ERROR` | Request validation failed (+ `fieldErrors`) |
| Unknown verification id | 400 | `VALIDATION_ERROR` | Invalid or expired verification request |
| Already verified or already used | 400 | `VALIDATION_ERROR` | This Aadhaar verification has already been completed. |
| Expired (10 minutes) | 400 | `VALIDATION_ERROR` | Invalid or expired verification code |
| The check has FAILED earlier | 422 | `BUSINESS_RULE_VIOLATION` | This Aadhaar verification has failed. Please send a new Aadhaar OTP. |
| Wrong OTP / provider error (3rd one fails the check) | 422 | `BUSINESS_RULE_VIOLATION` | Invalid or expired OTP (provider message) |
| Under 18 (check FAILS) | 422 | `BUSINESS_RULE_VIOLATION` | A partner must be at least 18 years old. |
| No date of birth / no name / name over 150 characters (check FAILS) | 422 | `BUSINESS_RULE_VIOLATION` | The Aadhaar e-KYC provider returned no date of birth. Please register this partner manually. |
| Same OTP submitted twice at the same moment | 409 | `CONFLICT` | This record was changed by someone else just now - please refresh and try again |

Plus the common errors of every endpoint: 401 `UNAUTHENTICATED` / `SESSION_REVOKED`, 403 `ACCESS_DENIED` / `MUST_CHANGE_PASSWORD`.

---

### C5. Step 5 - Register Partner from e-KYC

`POST /api/v1/admin/partners/intake/register`

| Item | Value |
|---|---|
| Permission | `partner.create` |
| Code path | `AdminPartnerIntakeController.register` → `PartnerIntakeService.register` → `PartnerService.register` |
| Transaction | One transaction: both proofs locked, partner created, proofs consumed - all or nothing |

**What it does.** Creates the partner in `PENDING_APPROVAL` from the two proofs plus the remaining form fields.

**Why it is needed.** Way **A** of adding a partner. There is deliberately **no** name, date of birth, mobile or Aadhaar field in this request: the server takes them from the proofs, so a modified browser cannot change them.

**Request body (JSON)**

| Field | Type | Required | Rules | Example |
|---|---|---|---|---|
| `mobileOtpId` | UUID | yes | Verified in step 2, unused, verified ≤ 60 minutes ago. | `3a76c0eb-d3d6-4f34-ad5f-c37fd2d3945b` |
| `aadhaarVerificationId` | UUID | yes | Verified in step 4, unused, verified ≤ 60 minutes ago. | `0ac5acd7-4512-4f9e-968e-37272da8a8aa` |
| `gender` | enum `PartnerGender` | yes | Pre-filled from step 4; the admin may change it. | `MALE` |
| `fatherName` | string | no | Max 150. Blank becomes null. | `Stub Father Name` |
| `email` | string | no | Valid email, max 320, lowercased; blank = no email. | `stub.partner@example.com` |
| `workExperienceYears` | integer | no | 0-70. | `3` |
| `panNumber` | string | yes | Individual's PAN (4th letter P), uppercased. The admin still checks it with D4 before approval. | `QRSPT2468W` |
| `permanentAddress` | object `PartnerAddressRequest` | no | Same fields as B4 (step 4's address can pre-fill it). |  |
| `currentAddress` | object `PartnerAddressRequest` | no | Same fields as B4. |  |

Example request:

```json
{
  "mobileOtpId": "3a76c0eb-d3d6-4f34-ad5f-c37fd2d3945b",
  "aadhaarVerificationId": "0ac5acd7-4512-4f9e-968e-37272da8a8aa",
  "gender": "MALE",
  "fatherName": "Stub Father Name",
  "email": "stub.partner@example.com",
  "workExperienceYears": 3,
  "panNumber": "QRSPT2468W",
  "permanentAddress": {
    "line1": "123 Stub Street",
    "stateId": "a557341c-2da7-4006-af8e-9b3a8e32a5f4",
    "cityId": "9553ba67-7c12-4ad9-9b0c-93c408c75fbe",
    "pincode": "110001"
  }
}
```

**How it works inside**

1. Lock the SMS proof (`SELECT ... FOR UPDATE`): must be INTAKE and verified, not consumed, verified ≤ 60 minutes ago → else 422.
2. Then lock the Aadhaar proof (always in this order, so two registrations can never deadlock): must be VERIFIED, not consumed, ≤ 60 minutes → else 422.
3. Call the same `PartnerService.register` as B4 with: name + date of birth + Aadhaar from the e-KYC row, mobile + its verified time from the SMS row, the rest from the request, reason "Registered through Aadhaar e-KYC". So all B4 checks apply (addresses 400, 18+ 422, duplicates 409, default rule 422).
4. Extra marks: `partner.mobile_verified_at` = the SMS proof's verified time; `partner_kyc.aadhaar_ekyc_verified_at/reference` = the e-KYC check.
5. Both proofs get `consumed_at` + `consumed_by_partner_id`; the staged Aadhaar number, verified name and date of birth are **wiped**.
6. If anything fails, nothing is written and both proofs stay usable - fix the form and send again.

**Database**

| Table | What happens |
|---|---|
| `partner_mobile_otp` | SELECT FOR UPDATE; UPDATE consumed |
| `partner_aadhaar_verification` | SELECT FOR UPDATE; UPDATE consumed + wipe |
| `partner`, `partner_kyc`, `partner_address`, `partner_rule_assignment`, `partner_status_history` | INSERTs exactly as B4 |

**Response (200)**

```json
{
  "success": true,
  "data": {
    "id": "bcee7f42-c0b5-47e5-b5fc-3455ad40d6a6",
    "partnerCode": "PRT0000002",
    "fullName": "Stub Verified Worker",
    "dateOfBirth": "1995-01-01",
    "gender": "MALE",
    "fatherName": "Stub Father Name",
    "mobileNumber": "9123409876",
    "mobileVerified": true,
    "mobileVerifiedAt": "2026-12-24T11:25:04.220375Z",
    "email": "stub.partner@example.com",
    "workExperienceYears": 3,
    "status": "PENDING_APPROVAL",
    "kyc": {
      "aadhaarNumber": "********1234",
      "panNumber": "******468W",
      "verified": false,
      "aadhaarVerifiedByEkyc": true,
      "aadhaarEkycVerifiedAt": "2026-12-24T11:25:04.387658Z",
      "aadhaarEkycReference": "stub-0d90926d-19ad-437b-b3ab-4a6616ebcd4a"
    },
    "addresses": [
      {
        "id": "080ddc47-eb46-467d-a6b2-67191c626778",
        "addressType": "PERMANENT",
        "line1": "123 Stub Street",
        "stateId": "a557341c-2da7-4006-af8e-9b3a8e32a5f4",
        "cityId": "9553ba67-7c12-4ad9-9b0c-93c408c75fbe",
        "pincode": "110001"
      }
    ],
    "currentRule": {
      "assignmentId": "6ef9bc70-a0a0-40c1-8145-5c20fded6d30",
      "commissionRuleId": "c827a5c8-1916-4dc2-af4b-530ad06c3893",
      "commissionRuleName": "Pilot Standard",
      "effectiveFrom": "2026-12-24"
    },
    "currentCompanyLinks": 0,
    "currentWorkerLinks": 0,
    "createdAt": "2026-12-24T11:25:04.487473Z",
    "updatedAt": "2026-12-24T11:25:04.487473Z"
  }
}
```

- `mobileVerified: true` and `kyc.aadhaarVerifiedByEkyc: true`; `kyc.verified` stays false until an admin checks the PAN (D4).

**Errors**

| When | HTTP | Code | Message |
|---|---|---|---|
| A field breaks its rule (see the table above) | 400 | `VALIDATION_ERROR` | Request validation failed (+ `fieldErrors`) |
| Body missing, not JSON, or an unknown enum value / bad date format | 400 | `MALFORMED_REQUEST` | Request body is missing or malformed |
| SMS proof unknown or not verified | 422 | `BUSINESS_RULE_VIOLATION` | The mobile number has not been verified. Please verify it with an SMS code first. |
| SMS proof already used | 422 | `BUSINESS_RULE_VIOLATION` | This mobile verification has already been used. Please verify the mobile number again. |
| SMS proof verified more than 60 minutes ago | 422 | `BUSINESS_RULE_VIOLATION` | The mobile verification is more than 60 minutes old. Please verify the mobile number again. |
| Aadhaar proof unknown or not verified | 422 | `BUSINESS_RULE_VIOLATION` | The Aadhaar e-KYC has not been completed. Please verify the Aadhaar with an OTP first. |
| Aadhaar proof already used | 422 | `BUSINESS_RULE_VIOLATION` | This Aadhaar verification has already been used. Please verify the Aadhaar again. |
| Aadhaar proof verified more than 60 minutes ago | 422 | `BUSINESS_RULE_VIOLATION` | The Aadhaar verification is more than 60 minutes old. Please verify the Aadhaar again. |
| `stateId` does not exist | 400 | `VALIDATION_ERROR` | Unknown state. |
| `cityId` does not exist | 400 | `VALIDATION_ERROR` | Unknown city. |
| The city is in another state | 400 | `VALIDATION_ERROR` | The selected city does not belong to the selected state. |
| Under 18 today (IST) | 422 | `BUSINESS_RULE_VIOLATION` | A partner must be at least 18 years old. |
| Mobile used by a partner who is not TERMINATED | 409 | `CONFLICT` | A partner with this mobile number already exists. |
| Email used by a partner who is not TERMINATED | 409 | `CONFLICT` | A partner with this email already exists. |
| Aadhaar used by any partner, ever | 409 | `CONFLICT` | A partner with this Aadhaar number already exists. |
| PAN used by any partner, ever | 409 | `CONFLICT` | A partner with this PAN number already exists. |
| No default commission rule exists yet | 422 | `BUSINESS_RULE_VIOLATION` | No default commission rule is set. A Super Admin must create a rule and make it the default before partners can be registered. |
| Two admins registered the same person at the same moment (database unique index) | 409 | `CONFLICT` | This conflicts with an existing record (e.g. a duplicate email, username, or name) |

Plus the common errors of every endpoint: 401 `UNAUTHENTICATED` / `SESSION_REVOKED`, 403 `ACCESS_DENIED` / `MUST_CHANGE_PASSWORD`.

---

## D. Partner Profile

Base path: `/api/v1/admin/partners/{partnerId}`

A partner's PERMANENT/CURRENT addresses, Aadhaar + PAN, and payout bank account, with their verification. Editing needs `partner.edit`; verifying needs `partner.verify`. A TERMINATED partner is read-only (422).

### D1. Get Address

`GET /api/v1/admin/partners/{partnerId}/addresses/{type}`

| Item | Value |
|---|---|
| Permission | `partner.view` |
| Code path | `AdminPartnerProfileController.getAddress` → `PartnerAddressService.get` |
| Transaction | Read-only |

**What it does.** Returns one of the partner's two addresses.

**Why it is needed.** Edit forms load one address at a time (the full profile B3 also lists both).

**Path parameters**

| Name | Type | Meaning |
|---|---|---|
| `partnerId` | UUID | The partner's id. |
| `type` | enum `PartnerAddressType` | `PERMANENT` or `CURRENT`. |

**How it works inside**

1. `requireExists` → 404.
2. `findByPartnerIdAndAddressType` → 404 if that address was never added.

**Database**

| Table | What happens |
|---|---|
| `partner_address` | SELECT |

**Response (200)**

```json
{
  "success": true,
  "data": {
    "id": "3a21dbe5-3ba1-4095-aa12-ad615558a226",
    "addressType": "CURRENT",
    "line1": "Flat 4, Sunrise Towers",
    "stateId": "f8012b4f-8e0f-41f8-9ff5-2ced69bad1fe",
    "cityId": "3aff6082-3fdb-4fe6-839c-d07187e32118",
    "pincode": "380009"
  }
}
```

**Errors**

| When | HTTP | Code | Message |
|---|---|---|---|
| Unknown partner id | 404 | `RESOURCE_NOT_FOUND` | Partner not found |
| That address has not been added yet | 404 | `RESOURCE_NOT_FOUND` | This partner has no CURRENT address yet. |
| `type` is not PERMANENT/CURRENT | 400 | `VALIDATION_ERROR` | Invalid value for parameter 'type' |

Plus the common errors of every endpoint: 401 `UNAUTHENTICATED` / `SESSION_REVOKED`, 403 `ACCESS_DENIED` / `MUST_CHANGE_PASSWORD`.

---

### D2. Set Address

`PUT /api/v1/admin/partners/{partnerId}/addresses/{type}`

| Item | Value |
|---|---|
| Permission | `partner.edit` |
| Code path | `AdminPartnerProfileController.putAddress` → `PartnerAddressService.upsert` |
| Transaction | One transaction; partner row locked |

**What it does.** Creates the PERMANENT or CURRENT address, or replaces it if it exists.

**Why it is needed.** Each partner has at most one address of each type (unique `(partner_id, address_type)`).

**Path parameters**

| Name | Type | Meaning |
|---|---|---|
| `partnerId` | UUID | The partner's id. |
| `type` | enum `PartnerAddressType` | `PERMANENT` or `CURRENT`. |

**Request body (JSON)**

| Field | Type | Required | Rules | Example |
|---|---|---|---|---|
| `line1` | string | yes | Max 255. Trimmed. | `Flat 12, Shanti Apartments` |
| `line2` | string | no | Max 255. Blank becomes null (omit to clear). | `Near City Mall, Ring Road` |
| `stateId` | UUID | yes | A masterdata state. | `f8012b4f-8e0f-41f8-9ff5-2ced69bad1fe` |
| `cityId` | UUID | yes | A masterdata city that belongs to `stateId`. | `3aff6082-3fdb-4fe6-839c-d07187e32118` |
| `pincode` | string | yes | Exactly 6 digits (outer spaces trimmed). | `380015` |

Example request:

```json
{
  "line1": "Flat 4, Sunrise Towers",
  "stateId": "f8012b4f-8e0f-41f8-9ff5-2ced69bad1fe",
  "cityId": "3aff6082-3fdb-4fe6-839c-d07187e32118",
  "pincode": "380009"
}
```

**How it works inside**

1. `lockEditable` (404 / 422 TERMINATED).
2. `validate`: state exists, city exists, city belongs to the state - through masterdata's `GeographyLookupService` (400).
3. Existing slot → `update(...)`; empty slot → new `PartnerAddress`; `saveAndFlush`.
4. `latitude`, `longitude`, `formatted_address` are not set by this API (reserved columns).

**Database**

| Table | What happens |
|---|---|
| `partner_address` | INSERT or UPDATE one row |

**Response (200)**

```json
{
  "success": true,
  "data": {
    "id": "3a21dbe5-3ba1-4095-aa12-ad615558a226",
    "addressType": "CURRENT",
    "line1": "Flat 4, Sunrise Towers",
    "stateId": "f8012b4f-8e0f-41f8-9ff5-2ced69bad1fe",
    "cityId": "3aff6082-3fdb-4fe6-839c-d07187e32118",
    "pincode": "380009"
  }
}
```

**Errors**

| When | HTTP | Code | Message |
|---|---|---|---|
| A field breaks its rule (see the table above) | 400 | `VALIDATION_ERROR` | Request validation failed (+ `fieldErrors`) |
| Body missing, not JSON, or an unknown enum value / bad date format | 400 | `MALFORMED_REQUEST` | Request body is missing or malformed |
| `stateId` does not exist | 400 | `VALIDATION_ERROR` | Unknown state. |
| `cityId` does not exist | 400 | `VALIDATION_ERROR` | Unknown city. |
| The city is in another state | 400 | `VALIDATION_ERROR` | The selected city does not belong to the selected state. |
| The partner is TERMINATED (read-only) | 422 | `BUSINESS_RULE_VIOLATION` | This partner is TERMINATED and can no longer be changed. |
| Unknown partner id | 404 | `RESOURCE_NOT_FOUND` | Partner not found |

Plus the common errors of every endpoint: 401 `UNAUTHENTICATED` / `SESSION_REVOKED`, 403 `ACCESS_DENIED` / `MUST_CHANGE_PASSWORD`.

---

### D3. Correct KYC Numbers

`PUT /api/v1/admin/partners/{partnerId}/kyc`

| Item | Value |
|---|---|
| Permission | `partner.edit` |
| Code path | `AdminPartnerProfileController.updateKyc` → `PartnerKycService.update` |
| Transaction | One transaction; partner row locked |

**What it does.** Replaces the Aadhaar and PAN numbers (send both).

**Why it is needed.** Fixes a typo. If a number really changes, the old verification proves nothing about the new one, so it is cleared.

**Path parameters**

| Name | Type | Meaning |
|---|---|---|
| `partnerId` | UUID | The partner's id. |

**Request body (JSON)**

| Field | Type | Required | Rules | Example |
|---|---|---|---|---|
| `aadhaarNumber` | string | yes | 12 digits; spaces removed. | `2345 6789 0123` |
| `panNumber` | string | yes | Individual's PAN, uppercased. | `ABCPE1234F` |

Example request:

```json
{
  "aadhaarNumber": "2345 6789 0123",
  "panNumber": "ABCPE1234F"
}
```

**How it works inside**

1. `lockEditable` (404 / 422).
2. Hash both numbers; another partner already has either hash → 409.
3. `PartnerKyc.replaceNumbers` compares by hash: **same numbers → nothing changes** (verification kept). A real change clears `verified_at`/`verified_by_admin_id`; a new Aadhaar also clears the e-KYC mark.
4. An ACTIVE partner stays ACTIVE; only the KYC shows as unverified until D4.

**Database**

| Table | What happens |
|---|---|
| `partner_kyc` | UPDATE numbers (encrypted), hashes, verification columns - only on a real change |

**Response (200)**

```json
{
  "success": true,
  "data": {
    "aadhaarNumber": "********0123",
    "panNumber": "******234F",
    "verified": false,
    "aadhaarVerifiedByEkyc": false
  }
}
```

**Errors**

| When | HTTP | Code | Message |
|---|---|---|---|
| A field breaks its rule (see the table above) | 400 | `VALIDATION_ERROR` | Request validation failed (+ `fieldErrors`) |
| Another partner has this Aadhaar | 409 | `CONFLICT` | A partner with this Aadhaar number already exists. |
| Another partner has this PAN | 409 | `CONFLICT` | A partner with this PAN number already exists. |
| The partner is TERMINATED (read-only) | 422 | `BUSINESS_RULE_VIOLATION` | This partner is TERMINATED and can no longer be changed. |
| Unknown partner id | 404 | `RESOURCE_NOT_FOUND` | Partner not found |

Plus the common errors of every endpoint: 401 `UNAUTHENTICATED` / `SESSION_REVOKED`, 403 `ACCESS_DENIED` / `MUST_CHANGE_PASSWORD`.

---

### D4. Verify KYC

`POST /api/v1/admin/partners/{partnerId}/kyc/verify`

| Item | Value |
|---|---|
| Permission | `partner.verify` |
| Code path | `AdminPartnerProfileController.verifyKyc` → `PartnerKycService.verify` |
| Transaction | One transaction; partner row locked |

**What it does.** Records that the calling admin checked the Aadhaar and PAN against the partner's documents.

**Why it is needed.** Approval (B6 → ACTIVE) requires it - also for e-KYC partners, whose PAN still needs a human check. A separate permission from `partner.edit`, so the person who types the numbers needn't be the one who confirms them.

**Path parameters**

| Name | Type | Meaning |
|---|---|---|
| `partnerId` | UUID | The partner's id. |

No request body.

**How it works inside**

1. `lockEditable` (404 / 422).
2. Already verified → returned unchanged (repeat-safe).
3. Else `verified_by_admin_id` = caller, `verified_at` = now.

**Database**

| Table | What happens |
|---|---|
| `partner_kyc` | UPDATE `verified_at`, `verified_by_admin_id` |

**Response (200)**

```json
{
  "success": true,
  "data": {
    "aadhaarNumber": "********0123",
    "panNumber": "******234F",
    "verified": true,
    "verifiedAt": "2026-12-23T11:52:30.774308Z",
    "verifiedBy": {
      "id": "ff92bba5-9855-4e3b-ba20-1af50b2ad922",
      "name": "Platform Super Admin",
      "userType": "ADMIN"
    },
    "aadhaarVerifiedByEkyc": false
  }
}
```

**Errors**

| When | HTTP | Code | Message |
|---|---|---|---|
| The partner is TERMINATED (read-only) | 422 | `BUSINESS_RULE_VIOLATION` | This partner is TERMINATED and can no longer be changed. |
| Unknown partner id | 404 | `RESOURCE_NOT_FOUND` | Partner not found |

Plus the common errors of every endpoint: 401 `UNAUTHENTICATED` / `SESSION_REVOKED`, 403 `ACCESS_DENIED` / `MUST_CHANGE_PASSWORD`.

---

### D5. Set Payout Bank Account

`PUT /api/v1/admin/partners/{partnerId}/bank-detail`

| Item | Value |
|---|---|
| Permission | `partner.edit` |
| Code path | `AdminPartnerProfileController.putBankDetail` → `PartnerBankDetailService.upsert` |
| Transaction | One transaction; partner row locked |

**What it does.** Creates or replaces the account commission will be paid to (payouts arrive in Phase 2).

**Why it is needed.** Any real change clears the verification and starts a new **24-hour payout hold**, so a hijacked account change cannot be paid out at once.

**Path parameters**

| Name | Type | Meaning |
|---|---|---|
| `partnerId` | UUID | The partner's id. |

**Request body (JSON)**

| Field | Type | Required | Rules | Example |
|---|---|---|---|---|
| `accountHolderName` | string | yes | Max 150, trimmed. Name exactly as the bank has it. | `RAVI KUMAR PATEL` |
| `bankName` | string | yes | Max 150, trimmed. | `State Bank of India` |
| `accountNumber` | string | yes | 9-18 digits (spaces removed). Stored encrypted. | `33412345678` |
| `ifscCode` | string | yes | `^[A-Z]{4}0[A-Z0-9]{6}$`, uppercased first. | `SBIN0001234` |

Example request:

```json
{
  "accountHolderName": "RAVI KUMAR PATEL",
  "bankName": "State Bank of India",
  "accountNumber": "33412345678",
  "ifscCode": "SBIN0001234"
}
```

**How it works inside**

1. `lockEditable` (404 / 422).
2. No account yet → INSERT (unverified, `payout_hold_until` = now + 24 h).
3. Account exists → `replaceDetails`: exactly the same values → nothing changes (no new hold); any change → new values, verification cleared, new 24 h hold.

**Database**

| Table | What happens |
|---|---|
| `partner_bank_detail` | INSERT or UPDATE (account number encrypted) |

**Response (200)**

```json
{
  "success": true,
  "data": {
    "accountHolderName": "RAVI KUMAR PATEL",
    "bankName": "State Bank of India",
    "accountNumber": "*******5678",
    "ifscCode": "SBIN0001234",
    "verified": false,
    "payoutHoldUntil": "2026-12-24T11:52:31.062906Z"
  }
}
```

**Errors**

| When | HTTP | Code | Message |
|---|---|---|---|
| A field breaks its rule (see the table above) | 400 | `VALIDATION_ERROR` | Request validation failed (+ `fieldErrors`) |
| The partner is TERMINATED (read-only) | 422 | `BUSINESS_RULE_VIOLATION` | This partner is TERMINATED and can no longer be changed. |
| Unknown partner id | 404 | `RESOURCE_NOT_FOUND` | Partner not found |

Plus the common errors of every endpoint: 401 `UNAUTHENTICATED` / `SESSION_REVOKED`, 403 `ACCESS_DENIED` / `MUST_CHANGE_PASSWORD`.

---

### D6. Verify Payout Bank Account

`POST /api/v1/admin/partners/{partnerId}/bank-detail/verify`

| Item | Value |
|---|---|
| Permission | `partner.verify` |
| Code path | `AdminPartnerProfileController.verifyBankDetail` → `PartnerBankDetailService.verify` (→ worker module's `BankVerificationPort` for PENNY_DROP) |
| Transaction | PASSBOOK: one short transaction. PENNY_DROP: short read → provider call with **no** transaction → short write |

**What it does.** Verifies the account on file by the method the admin picks.

**Why it is needed.** Payouts (Phase 2) must go to a confirmed account.

**Path parameters**

| Name | Type | Meaning |
|---|---|---|
| `partnerId` | UUID | The partner's id. |

**Request body (JSON)**

| Field | Type | Required | Rules | Example |
|---|---|---|---|---|
| `method` | enum `PartnerBankVerificationMethod` | yes | `PENNY_DROP` = real check through the bank-verification provider; `PASSBOOK` = the admin checked the passbook / cancelled cheque. | `PENNY_DROP` |

Example request:

```json
{
  "method": "PENNY_DROP"
}
```

**How it works inside**

1. **PASSBOOK:** lock the partner (404 / 422 TERMINATED), account must exist (422), already verified → returned as is, else saved as verified (method PASSBOOK, no reference).
2. **PENNY_DROP step 1** (short read): partner exists, not TERMINATED, account exists; already verified → returned as is and the provider is **not** called again.
3. **Step 2** (no transaction open): `BankVerificationPort.verify(accountNumber, ifsc)`. Account not found → 422. The bank reports a holder name that does not match (case and extra spaces ignored) → 409.
4. **Step 3** (short write): lock the partner again; if the row's `version` changed since step 1 (someone edited the account meanwhile) → 409 "verify again"; else save PENNY_DROP + the provider reference.
5. Locally the stub provider always confirms and returns a `stub-...` reference.

**Database**

| Table | What happens |
|---|---|
| `partner_bank_detail` | UPDATE `verification_method`, `verification_ref`, `verified_at`, `verified_by_admin_id` |

**Response (200)**

```json
{
  "success": true,
  "data": {
    "accountHolderName": "RAVI KUMAR PATEL",
    "bankName": "State Bank of India",
    "accountNumber": "*******5678",
    "ifscCode": "SBIN0001234",
    "verified": true,
    "verificationMethod": "PENNY_DROP",
    "verificationRef": "stub-82966df4-fca8-4c4f-971f-2f2b2e418331",
    "verifiedAt": "2026-12-23T11:52:31.125615Z",
    "verifiedBy": {
      "id": "ff92bba5-9855-4e3b-ba20-1af50b2ad922",
      "name": "Platform Super Admin",
      "userType": "ADMIN"
    },
    "payoutHoldUntil": "2026-12-24T11:52:31.062906Z"
  }
}
```

**Errors**

| When | HTTP | Code | Message |
|---|---|---|---|
| A field breaks its rule (see the table above) | 400 | `VALIDATION_ERROR` | Request validation failed (+ `fieldErrors`) |
| Body missing, not JSON, or an unknown enum value / bad date format | 400 | `MALFORMED_REQUEST` | Request body is missing or malformed |
| No bank details yet | 422 | `BUSINESS_RULE_VIOLATION` | No bank details on file for this partner yet. |
| The bank could not confirm the account | 422 | `BUSINESS_RULE_VIOLATION` | The bank could not confirm this account - please re-check the account number and IFSC code. |
| The bank's holder name does not match | 409 | `CONFLICT` | The bank's name on this account does not match the declared account holder name - please correct it and try again. |
| The account was edited during the check | 409 | `CONFLICT` | The bank details changed while they were being verified - please verify again. |
| The partner is TERMINATED (read-only) | 422 | `BUSINESS_RULE_VIOLATION` | This partner is TERMINATED and can no longer be changed. |
| Unknown partner id | 404 | `RESOURCE_NOT_FOUND` | Partner not found |

Plus the common errors of every endpoint: 401 `UNAUTHENTICATED` / `SESSION_REVOKED`, 403 `ACCESS_DENIED` / `MUST_CHANGE_PASSWORD`.

---

## E. Partner Commission Rule Timeline

Base path: `/api/v1/admin/partners/{partnerId}/commission-rules`

Which rule one partner is on from which date. Changes are future-dated and can be cancelled until they start. Reading needs `partner.view`; scheduling/cancelling is Super Admin only.

### E1. Partner Rule Timeline

`GET /api/v1/admin/partners/{partnerId}/commission-rules`

| Item | Value |
|---|---|
| Permission | `partner.view` |
| Code path | `AdminPartnerRuleAssignmentController.list` → `PartnerRuleAssignmentService.list` |
| Transaction | Read-only |

**What it does.** Every commission-rule assignment of one partner, newest start date first, each with its state as of today.

**Why it is needed.** Shows which rule the partner earns under now, which change is coming, and the history. "The rule on date D" = the latest ACTIVE assignment with `effective_from` ≤ D - no scheduled job needed.

**Path parameters**

| Name | Type | Meaning |
|---|---|---|
| `partnerId` | UUID | The partner's id. |

**How it works inside**

1. `requireExists` → 404.
2. All rows ordered by `effective_from DESC, created_at DESC` (not paged).
3. `state` is computed, never stored: CANCELLED (status INACTIVE), UPCOMING (starts after today), CURRENT (latest ACTIVE row on or before today), PAST (an older ACTIVE row).
4. Rule names and admin names are fetched in one batch each.

**Database**

| Table | What happens |
|---|---|
| `partner_rule_assignment` | SELECT |
| `partner_commission_rule` | SELECT names |
| `admin_user` | names via the identity lookup |

**Response (200)**

```json
{
  "success": true,
  "data": [
    {
      "id": "1385b33a-b182-4f9a-acff-b7ac53429a55",
      "commissionRuleId": "051cb2f4-8991-4fb6-8cf2-f026210b55a9",
      "commissionRuleName": "Gold 12/8",
      "effectiveFrom": "2027-01-01",
      "state": "UPCOMING",
      "reason": "Top performer upgrade",
      "assignedBy": {
        "id": "ff92bba5-9855-4e3b-ba20-1af50b2ad922",
        "name": "Platform Super Admin",
        "userType": "ADMIN"
      },
      "assignedAt": "2026-12-28T06:20:11.251330Z"
    },
    {
      "id": "192c847d-43f9-41d6-ae97-9c3d700a0de3",
      "commissionRuleId": "c827a5c8-1916-4dc2-af4b-530ad06c3893",
      "commissionRuleName": "Pilot Standard",
      "effectiveFrom": "2026-12-23",
      "state": "CURRENT",
      "reason": "Default rule at registration",
      "assignedBy": {
        "id": "ff92bba5-9855-4e3b-ba20-1af50b2ad922",
        "name": "Platform Super Admin",
        "userType": "ADMIN"
      },
      "assignedAt": "2026-12-23T11:52:30.510179Z"
    }
  ]
}
```

- `data` is a plain array (not paged) of `PartnerRuleAssignmentResponse`.

**Errors**

| When | HTTP | Code | Message |
|---|---|---|---|
| Unknown partner id | 404 | `RESOURCE_NOT_FOUND` | Partner not found |

Plus the common errors of every endpoint: 401 `UNAUTHENTICATED` / `SESSION_REVOKED`, 403 `ACCESS_DENIED` / `MUST_CHANGE_PASSWORD`.

---

### E2. Schedule a Rule Change

`POST /api/v1/admin/partners/{partnerId}/commission-rules`

| Item | Value |
|---|---|
| Permission | **Super Admin only** |
| Code path | `AdminPartnerRuleAssignmentController.assign` → `PartnerRuleAssignmentService.assign` |
| Transaction | One transaction; partner row locked |

**What it does.** From `effectiveFrom` on, this partner earns under `commissionRuleId`.

**Why it is needed.** Individual deals (e.g. a top performer moves to a better plan). Always future-dated, so commission for a day that already started never changes.

**Path parameters**

| Name | Type | Meaning |
|---|---|---|
| `partnerId` | UUID | The partner's id. |

**Request body (JSON)**

| Field | Type | Required | Rules | Example |
|---|---|---|---|---|
| `commissionRuleId` | UUID | yes | An ACTIVE rule. | `051cb2f4-8991-4fb6-8cf2-f026210b55a9` |
| `effectiveFrom` | date `yyyy-MM-dd` | yes | Tomorrow or later (IST). | `2027-01-01` |
| `reason` | string | yes | Not blank, max 500 - the audit trail of a money decision. | `Top performer upgrade` |

In Postman `{{partnerCommissionRuleId}}` is the last rule created with A3 - create a second rule first, because the partner is already on the default rule.

Example request:

```json
{
  "commissionRuleId": "051cb2f4-8991-4fb6-8cf2-f026210b55a9",
  "effectiveFrom": "2027-01-01",
  "reason": "Top performer upgrade"
}
```

**How it works inside**

1. `lockEditable` (404 / 422 TERMINATED).
2. Date after today → else 400.
3. Rule must exist (400 "Unknown commission rule.") and be ACTIVE (422).
4. An ACTIVE change already starts that day → 409 (cancel it first).
5. The partner would already be on this rule that day → 422.
6. INSERT `partner_rule_assignment` (ACTIVE, reason, admin).

**Database**

| Table | What happens |
|---|---|
| `partner_rule_assignment` | INSERT one row |

**Response (200)**

```json
{
  "success": true,
  "data": {
    "id": "1385b33a-b182-4f9a-acff-b7ac53429a55",
    "commissionRuleId": "051cb2f4-8991-4fb6-8cf2-f026210b55a9",
    "commissionRuleName": "Gold 12/8",
    "effectiveFrom": "2027-01-01",
    "state": "UPCOMING",
    "reason": "Top performer upgrade",
    "assignedBy": {
      "id": "ff92bba5-9855-4e3b-ba20-1af50b2ad922",
      "name": "Platform Super Admin",
      "userType": "ADMIN"
    },
    "assignedAt": "2026-12-28T06:20:11.251330Z"
  }
}
```

**Errors**

| When | HTTP | Code | Message |
|---|---|---|---|
| A field breaks its rule (see the table above) | 400 | `VALIDATION_ERROR` | Request validation failed (+ `fieldErrors`) |
| `effectiveFrom` is today or earlier (IST) | 400 | `VALIDATION_ERROR` | effectiveFrom must be a future date (tomorrow or later) - a rule change never applies to days that have already started. |
| Unknown rule id in the body | 400 | `VALIDATION_ERROR` | Unknown commission rule. |
| The rule is INACTIVE | 422 | `BUSINESS_RULE_VIOLATION` | Only an ACTIVE commission rule can be assigned to partners. |
| A change already starts that day | 409 | `CONFLICT` | This partner already has a commission rule change starting on 2027-01-01. Cancel that change first. |
| Already on that rule that day | 422 | `BUSINESS_RULE_VIOLATION` | The partner is already on this commission rule on 2027-01-01. |
| The partner is TERMINATED (read-only) | 422 | `BUSINESS_RULE_VIOLATION` | This partner is TERMINATED and can no longer be changed. |
| Unknown partner id | 404 | `RESOURCE_NOT_FOUND` | Partner not found |
| Caller is not a Super Admin | 403 | `ACCESS_DENIED` | You do not have permission to perform this action |

Plus the common errors of every endpoint: 401 `UNAUTHENTICATED` / `SESSION_REVOKED`, 403 `ACCESS_DENIED` / `MUST_CHANGE_PASSWORD`.

---

### E3. Cancel a Scheduled Rule Change

`POST /api/v1/admin/partners/{partnerId}/commission-rules/{assignmentId}/cancel`

| Item | Value |
|---|---|
| Permission | **Super Admin only** |
| Code path | `AdminPartnerRuleAssignmentController.cancel` → `PartnerRuleAssignmentService.cancel` |
| Transaction | One transaction; partner row locked |

**What it does.** Cancels a change that has **not started yet** (state UPCOMING). The row is kept, marked CANCELLED.

**Why it is needed.** Mistakes happen. Rows are never deleted, so the audit trail stays complete. The registration assignment always started on the registration day, so a partner can never be left without a rule.

**Path parameters**

| Name | Type | Meaning |
|---|---|---|
| `partnerId` | UUID | The partner's id. |
| `assignmentId` | UUID | The assignment to cancel (must belong to this partner). |

**Request body (JSON)**

| Field | Type | Required | Rules | Example |
|---|---|---|---|---|
| `reason` | string | yes | Not blank, max 500. | `Scheduled by mistake` |

Example request:

```json
{
  "reason": "Scheduled by mistake"
}
```

**How it works inside**

1. `lockEditable` (404 / 422).
2. Find the assignment for this partner → 404.
3. Already cancelled → 422; `effective_from` ≤ today (already started) → 422.
4. Set status INACTIVE + `cancel_reason`, `cancelled_by_admin_id`, `cancelled_at`.

**Database**

| Table | What happens |
|---|---|
| `partner_rule_assignment` | UPDATE status + cancel columns |

**Response (200)**

```json
{
  "success": true,
  "data": {
    "id": "1385b33a-b182-4f9a-acff-b7ac53429a55",
    "commissionRuleId": "051cb2f4-8991-4fb6-8cf2-f026210b55a9",
    "commissionRuleName": "Gold 12/8",
    "effectiveFrom": "2027-01-01",
    "state": "CANCELLED",
    "reason": "Top performer upgrade",
    "assignedBy": {
      "id": "ff92bba5-9855-4e3b-ba20-1af50b2ad922",
      "name": "Platform Super Admin",
      "userType": "ADMIN"
    },
    "assignedAt": "2026-12-28T06:20:11.251330Z",
    "cancelledAt": "2026-12-28T06:25:40.391009Z",
    "cancelledBy": {
      "id": "ff92bba5-9855-4e3b-ba20-1af50b2ad922",
      "name": "Platform Super Admin",
      "userType": "ADMIN"
    },
    "cancelReason": "Scheduled by mistake"
  }
}
```

**Errors**

| When | HTTP | Code | Message |
|---|---|---|---|
| A field breaks its rule (see the table above) | 400 | `VALIDATION_ERROR` | Request validation failed (+ `fieldErrors`) |
| Unknown assignment for this partner | 404 | `RESOURCE_NOT_FOUND` | Commission rule assignment not found |
| Already cancelled | 422 | `BUSINESS_RULE_VIOLATION` | This commission rule change is already cancelled. |
| Already started | 422 | `BUSINESS_RULE_VIOLATION` | Only a change that has not started yet can be cancelled. |
| The partner is TERMINATED (read-only) | 422 | `BUSINESS_RULE_VIOLATION` | This partner is TERMINATED and can no longer be changed. |
| Unknown partner id | 404 | `RESOURCE_NOT_FOUND` | Partner not found |
| Caller is not a Super Admin | 403 | `ACCESS_DENIED` | You do not have permission to perform this action |

Plus the common errors of every endpoint: 401 `UNAUTHENTICATED` / `SESSION_REVOKED`, 403 `ACCESS_DENIED` / `MUST_CHANGE_PASSWORD`.

---

## F. Company & Worker Links

Base path: `/api/v1/admin/partners/{partnerId}/..., /api/v1/admin/partner-company-links, /api/v1/admin/partner-worker-links`

Which partner holds which company and which worker, from which date. A company or worker is onboarded once in its life (only while it is new); a link can later be transferred to another ACTIVE partner or ended. Rows are never deleted - together they are the history. Reading needs `partner.view`; every change needs `partner.manage_links`. Every change takes effect today (IST).

### F1. Onboard a Company

`POST /api/v1/admin/partners/{partnerId}/company-links`

| Item | Value |
|---|---|
| Permission | `partner.manage_links` |
| Code path | `AdminPartnerLinkController.onboardCompany` → `PartnerCompanyLinkService.onboard` |
| Transaction | One transaction; partner row locked |

**What it does.** Records that this partner brought the company to ATW, from today (IST). Creates an ONBOARDING link.

**Why it is needed.** Commission (a later slice) is paid to whoever holds the company on a given day. A company can be onboarded **once in its life**, only while it is new, so a partner cannot claim one that ATW already has.

**Path parameters**

| Name | Type | Meaning |
|---|---|---|
| `partnerId` | UUID | The partner's id. |

**Request body (JSON)**

| Field | Type | Required | Rules | Example |
|---|---|---|---|---|
| `companyId` | UUID | yes | A company that is still PENDING_VERIFICATION and was never onboarded. | `8d4c1f6e-2b7a-4c39-a1d5-6e7f8a9b0c1d` |
| `note` | string | no | Max 500. Trimmed; blank becomes null. | `Met at the Surat trade fair` |

In Postman set `{{companyId}}` to a company that is still new (see the rules above).

Example request:

```json
{
  "companyId": "8d4c1f6e-2b7a-4c39-a1d5-6e7f8a9b0c1d",
  "note": "Met at the Surat trade fair"
}
```

**How it works inside**

1. Lock the partner (404) - not ACTIVE → 422.
2. The company must exist (`CompanyLookupService.exists`) → else 404.
3. The company must still be PENDING_VERIFICATION (`CompanyLookupService.isPendingVerification`) → else 422.
4. An ONBOARDING row already exists for this company (even a closed one) → 409, naming the partner and date.
5. INSERT `partner_company_link` (`origin` ONBOARDING, `effective_from` today, `linked_by_admin_id`) and flush, so a concurrent duplicate fails here (unique index) instead of at commit.

**Database**

| Table | What happens |
|---|---|
| `partner` | SELECT ... FOR UPDATE |
| `partner_company_link` | SELECT onboarding row; INSERT one row |
| `company` | read through `CompanyLookupService` (other module) |

**Response (200)**

```json
{
  "success": true,
  "data": {
    "id": "4a1b2c3d-5e6f-4789-8abc-def012345678",
    "partner": {
      "id": "f2dc42b1-1a03-4d3a-8a75-1ded90380aea",
      "partnerCode": "PRT0000001",
      "fullName": "Ravi Kumar Patel"
    },
    "company": {
      "id": "8d4c1f6e-2b7a-4c39-a1d5-6e7f8a9b0c1d",
      "companyCode": "CMP0000012",
      "name": "Shree Textiles Pvt Ltd"
    },
    "origin": "ONBOARDING",
    "effectiveFrom": "2026-12-28",
    "current": true,
    "note": "Met at the Surat trade fair",
    "linkedBy": {
      "id": "ff92bba5-9855-4e3b-ba20-1af50b2ad922",
      "name": "Platform Super Admin",
      "userType": "ADMIN"
    },
    "linkedAt": "2026-12-28T07:05:12.402118Z"
  }
}
```

- `data` is a `PartnerLinkResponse`.

**Errors**

| When | HTTP | Code | Message |
|---|---|---|---|
| A field breaks its rule (see the table above) | 400 | `VALIDATION_ERROR` | Request validation failed (+ `fieldErrors`) |
| Body missing, not JSON, or an unknown enum value / bad date format | 400 | `MALFORMED_REQUEST` | Request body is missing or malformed |
| Unknown partner id | 404 | `RESOURCE_NOT_FOUND` | Partner not found |
| Unknown `companyId` | 404 | `RESOURCE_NOT_FOUND` | Company not found |
| The partner is not ACTIVE | 422 | `BUSINESS_RULE_VIOLATION` | Only an ACTIVE partner can onboard companies and workers (this partner is PENDING_APPROVAL). |
| The company is no longer PENDING_VERIFICATION | 422 | `BUSINESS_RULE_VIOLATION` | Only a new company (still PENDING_VERIFICATION) can be onboarded by a partner - companies that are already approved earn no partner commission. |
| The company was onboarded before (by anyone) | 409 | `CONFLICT` | This company was already onboarded by partner PRT0000001 on 2026-12-28. A company can be onboarded only once. |
| Two admins onboarded it at the same moment (database unique index) | 409 | `CONFLICT` | This conflicts with an existing record (e.g. a duplicate email, username, or name) |

Plus the common errors of every endpoint: 401 `UNAUTHENTICATED` / `SESSION_REVOKED`, 403 `ACCESS_DENIED` / `MUST_CHANGE_PASSWORD`.

---

### F2. List a Partner's Company Links

`GET /api/v1/admin/partners/{partnerId}/company-links`

| Item | Value |
|---|---|
| Permission | `partner.view` |
| Code path | `AdminPartnerLinkController.listCompanyLinks` → `PartnerCompanyLinkService.listForPartner` |
| Transaction | Read-only |

**What it does.** The companies this partner holds now and/or held before, newest first.

**Why it is needed.** The partner detail page's "Companys" tab.

**Path parameters**

| Name | Type | Meaning |
|---|---|---|
| `partnerId` | UUID | The partner's id. |

**Query parameters**

| Name | Type | Required | Rules | Example |
|---|---|---|---|---|
| `current` | boolean | no | `true` = only current links, `false` = only closed ones, absent = all. | `true` |
| `page` | integer | no | 0-based page number. Default `0`. | `0` |
| `size` | integer | no | Rows per page. Default `100`; values above `500` are capped at 500. | `20` |
| `sort` | string | no | Default `effectiveFrom,desc`. Allowed: `effectiveFrom`, `effectiveTo`, `createdAt`. | `effectiveFrom,desc` |

**How it works inside**

1. `SortValidation` checks the sort property (400).
2. `requireExists(partnerId)` → 404.
3. One paged query, chosen by `current`: `findByPartnerId`, `...AndEffectiveToIsNull` or `...AndEffectiveToIsNotNull`.
4. Partners, subjects (company/worker lookup) and admin names are fetched with **one batch call each** for the whole page.

**Database**

| Table | What happens |
|---|---|
| `partner_company_link` | SELECT (paged; partial index for `current=true`) |
| `partner` | SELECT names |
| `company` | names via `CompanyLookupService` |
| `admin_user` | names via the identity lookup |

**Response (200)**

```json
{
  "success": true,
  "data": {
    "content": [
      {
        "id": "4a1b2c3d-5e6f-4789-8abc-def012345678",
        "partner": {
          "id": "f2dc42b1-1a03-4d3a-8a75-1ded90380aea",
          "partnerCode": "PRT0000001",
          "fullName": "Ravi Kumar Patel"
        },
        "company": {
          "id": "8d4c1f6e-2b7a-4c39-a1d5-6e7f8a9b0c1d",
          "companyCode": "CMP0000012",
          "name": "Shree Textiles Pvt Ltd"
        },
        "origin": "ONBOARDING",
        "effectiveFrom": "2026-12-28",
        "current": true,
        "note": "Met at the Surat trade fair",
        "linkedBy": {
          "id": "ff92bba5-9855-4e3b-ba20-1af50b2ad922",
          "name": "Platform Super Admin",
          "userType": "ADMIN"
        },
        "linkedAt": "2026-12-28T07:05:12.402118Z"
      }
    ],
    "page": 0,
    "size": 20,
    "totalElements": 1,
    "totalPages": 1,
    "first": true,
    "last": true
  }
}
```

- `data` is a `PageResponse` of `PartnerLinkResponse`.
- If a company was deleted later, its link still shows with only `id` in `company`.

**Errors**

| When | HTTP | Code | Message |
|---|---|---|---|
| `sort` uses a property that is not allowed | 400 | `VALIDATION_ERROR` | Cannot sort by 'x'. Allowed fields: createdAt, effectiveFrom, effectiveTo |
| `current` is not `true`/`false` | 400 | `VALIDATION_ERROR` | Invalid value for parameter 'current' |
| Unknown partner id | 404 | `RESOURCE_NOT_FOUND` | Partner not found |

Plus the common errors of every endpoint: 401 `UNAUTHENTICATED` / `SESSION_REVOKED`, 403 `ACCESS_DENIED` / `MUST_CHANGE_PASSWORD`.

---

### F3. Transfer a Company Link

`POST /api/v1/admin/partner-company-links/{linkId}/transfer`

| Item | Value |
|---|---|
| Permission | `partner.manage_links` |
| Code path | `AdminPartnerLinkController.transferCompanyLink` → `PartnerCompanyLinkService.transfer` |
| Transaction | One transaction; link row and target partner locked |

**What it does.** Hands the company over to another partner from today. Returns the **new** link.

**Why it is needed.** A partner leaves, moves city, or the business reassigns. The old row is closed, never edited or deleted, so the history shows exactly who held it on which day.

**Path parameters**

| Name | Type | Meaning |
|---|---|---|
| `linkId` | UUID | The link's id (from F1/F2/F5, or F6/F7/F10 for a worker link). |

**Request body (JSON)**

| Field | Type | Required | Rules | Example |
|---|---|---|---|---|
| `toPartnerId` | UUID | yes | An ACTIVE partner, not the current holder. | `5b0e1c2d-7f3a-4e8b-9c1d-2a3b4c5d6e7f` |
| `reason` | string | yes | Not blank, max 500. Stored as the old link's `endReason` and the new link's `note`. | `Ravi moved to Pune` |

In Postman set `{{toPartnerId}}` to a second ACTIVE partner. The response's id is saved into `{{partnerCompanyLinkId}}`, so the next transfer/end acts on the new link.

Example request:

```json
{
  "toPartnerId": "5b0e1c2d-7f3a-4e8b-9c1d-2a3b4c5d6e7f",
  "reason": "Ravi moved to Pune"
}
```

**How it works inside**

1. Lock the link row (`SELECT ... FOR UPDATE`) → 404 if unknown; not current → 422 (so two admins transferring the same link at once: the second waits for the first, then gets this 422).
2. `toPartnerId` = the current holder → 422.
3. Lock the target partner → 404; not ACTIVE → 422.
4. Close the old link: `effective_to` = today (IST), `end_type` TRANSFERRED, `end_reason`, `ended_by_admin_id`, `ended_at`; flush.
5. INSERT the new link: `origin` TRANSFER, `previous_link_id` = old link, `effective_from` = today, `note` = reason. Both writes are one transaction: either both happen or neither.
6. `effective_to` is **exclusive**: the old partner earns up to yesterday, the new one from today.

**Database**

| Table | What happens |
|---|---|
| `partner_company_link` | SELECT ... FOR UPDATE; UPDATE the old row; INSERT the new row |
| `partner` | SELECT ... FOR UPDATE (target) |

**Response (200)**

```json
{
  "success": true,
  "data": {
    "id": "9f8e7d6c-5b4a-4392-8170-fedcba987654",
    "partner": {
      "id": "5b0e1c2d-7f3a-4e8b-9c1d-2a3b4c5d6e7f",
      "partnerCode": "PRT0000003",
      "fullName": "Meena Shah"
    },
    "company": {
      "id": "8d4c1f6e-2b7a-4c39-a1d5-6e7f8a9b0c1d",
      "companyCode": "CMP0000012",
      "name": "Shree Textiles Pvt Ltd"
    },
    "origin": "TRANSFER",
    "previousLinkId": "4a1b2c3d-5e6f-4789-8abc-def012345678",
    "effectiveFrom": "2027-01-15",
    "current": true,
    "note": "Ravi moved to Pune",
    "linkedBy": {
      "id": "ff92bba5-9855-4e3b-ba20-1af50b2ad922",
      "name": "Platform Super Admin",
      "userType": "ADMIN"
    },
    "linkedAt": "2027-01-15T05:31:40.131954Z"
  }
}
```

- `data` is the NEW `PartnerLinkResponse` (`origin` TRANSFER, `previousLinkId` = the old link).

**Errors**

| When | HTTP | Code | Message |
|---|---|---|---|
| A field breaks its rule (see the table above) | 400 | `VALIDATION_ERROR` | Request validation failed (+ `fieldErrors`) |
| Body missing, not JSON, or an unknown enum value / bad date format | 400 | `MALFORMED_REQUEST` | Request body is missing or malformed |
| Unknown link id | 404 | `RESOURCE_NOT_FOUND` | Partner company link not found |
| The link has already ended (transferred or ended) | 422 | `BUSINESS_RULE_VIOLATION` | This link has already ended. |
| `toPartnerId` already holds this link | 422 | `BUSINESS_RULE_VIOLATION` | This link already belongs to that partner - choose a different partner. |
| Unknown `toPartnerId` | 404 | `RESOURCE_NOT_FOUND` | Partner not found |
| `toPartnerId` is not ACTIVE | 422 | `BUSINESS_RULE_VIOLATION` | Links can only be transferred to an ACTIVE partner (this partner is SUSPENDED). |

Plus the common errors of every endpoint: 401 `UNAUTHENTICATED` / `SESSION_REVOKED`, 403 `ACCESS_DENIED` / `MUST_CHANGE_PASSWORD`.

---

### F4. End a Company Link

`POST /api/v1/admin/partner-company-links/{linkId}/end`

| Item | Value |
|---|---|
| Permission | `partner.manage_links` |
| Code path | `AdminPartnerLinkController.endCompanyLink` → `PartnerCompanyLinkService.end` |
| Transaction | One transaction; link row locked |

**What it does.** Closes the link today with nobody taking over.

**Why it is needed.** A partner leaves and nobody takes over: from today ATW keeps the share. Works whatever the partner's status (also for a SUSPENDED partner).

**Path parameters**

| Name | Type | Meaning |
|---|---|---|
| `linkId` | UUID | The link's id (from F1/F2/F5, or F6/F7/F10 for a worker link). |

**Request body (JSON)**

| Field | Type | Required | Rules | Example |
|---|---|---|---|---|
| `reason` | string | yes | Not blank, max 500. Stored as `endReason`. | `Partner left ATW` |

Example request:

```json
{
  "reason": "Partner left ATW"
}
```

**How it works inside**

1. Lock the link row → 404 if unknown; not current → 422.
2. Close it: `effective_to` = today (IST), `end_type` ENDED, `end_reason`, `ended_by_admin_id`, `ended_at`.
3. From today nobody holds the subject and ATW keeps the share. The subject can never be onboarded again (its ONBOARDING row stays).

**Database**

| Table | What happens |
|---|---|
| `partner_company_link` | SELECT ... FOR UPDATE; UPDATE the row |

**Response (200)**

```json
{
  "success": true,
  "data": {
    "id": "4a1b2c3d-5e6f-4789-8abc-def012345678",
    "partner": {
      "id": "f2dc42b1-1a03-4d3a-8a75-1ded90380aea",
      "partnerCode": "PRT0000001",
      "fullName": "Ravi Kumar Patel"
    },
    "company": {
      "id": "8d4c1f6e-2b7a-4c39-a1d5-6e7f8a9b0c1d",
      "companyCode": "CMP0000012",
      "name": "Shree Textiles Pvt Ltd"
    },
    "origin": "ONBOARDING",
    "effectiveFrom": "2026-12-28",
    "effectiveTo": "2027-02-01",
    "current": false,
    "note": "Met at the Surat trade fair",
    "endType": "ENDED",
    "endReason": "Partner left ATW",
    "linkedBy": {
      "id": "ff92bba5-9855-4e3b-ba20-1af50b2ad922",
      "name": "Platform Super Admin",
      "userType": "ADMIN"
    },
    "linkedAt": "2026-12-28T07:05:12.402118Z",
    "endedBy": {
      "id": "ff92bba5-9855-4e3b-ba20-1af50b2ad922",
      "name": "Platform Super Admin",
      "userType": "ADMIN"
    },
    "endedAt": "2027-02-01T09:12:03.550411Z"
  }
}
```

- `data` is the closed `PartnerLinkResponse`.

**Errors**

| When | HTTP | Code | Message |
|---|---|---|---|
| A field breaks its rule (see the table above) | 400 | `VALIDATION_ERROR` | Request validation failed (+ `fieldErrors`) |
| Body missing, not JSON, or an unknown enum value / bad date format | 400 | `MALFORMED_REQUEST` | Request body is missing or malformed |
| Unknown link id | 404 | `RESOURCE_NOT_FOUND` | Partner company link not found |
| The link has already ended (transferred or ended) | 422 | `BUSINESS_RULE_VIOLATION` | This link has already ended. |

Plus the common errors of every endpoint: 401 `UNAUTHENTICATED` / `SESSION_REVOKED`, 403 `ACCESS_DENIED` / `MUST_CHANGE_PASSWORD`.

---

### F5. A Company's Partner History

`GET /api/v1/admin/partner-company-links`

| Item | Value |
|---|---|
| Permission | `partner.view` |
| Code path | `AdminPartnerLinkController.companyHistory` → `PartnerCompanyLinkService.history` |
| Transaction | Read-only |

**What it does.** Every link of one company, newest first: who onboarded it, every transfer, and how it ended.

**Why it is needed.** The company detail page ("Partner" section) and support questions like "who held this company in March?".

**Query parameters**

| Name | Type | Required | Rules | Example |
|---|---|---|---|---|
| `companyId` | UUID | yes | The company's id. | `8d4c1f6e-2b7a-4c39-a1d5-6e7f8a9b0c1d` |

**How it works inside**

1. `findByCompanyIdOrderByEffectiveFromDescCreatedAtDesc` - not paged (a company has a handful of rows).
2. Names resolved with one batch call each.

**Database**

| Table | What happens |
|---|---|
| `partner_company_link` | SELECT |
| `partner` | SELECT names |
| `company` | names via `CompanyLookupService` |
| `admin_user` | names via the identity lookup |

**Response (200)**

```json
{
  "success": true,
  "data": [
    {
      "id": "9f8e7d6c-5b4a-4392-8170-fedcba987654",
      "partner": {
        "id": "5b0e1c2d-7f3a-4e8b-9c1d-2a3b4c5d6e7f",
        "partnerCode": "PRT0000003",
        "fullName": "Meena Shah"
      },
      "company": {
        "id": "8d4c1f6e-2b7a-4c39-a1d5-6e7f8a9b0c1d",
        "companyCode": "CMP0000012",
        "name": "Shree Textiles Pvt Ltd"
      },
      "origin": "TRANSFER",
      "previousLinkId": "4a1b2c3d-5e6f-4789-8abc-def012345678",
      "effectiveFrom": "2027-01-15",
      "current": true,
      "note": "Ravi moved to Pune",
      "linkedBy": {
        "id": "ff92bba5-9855-4e3b-ba20-1af50b2ad922",
        "name": "Platform Super Admin",
        "userType": "ADMIN"
      },
      "linkedAt": "2027-01-15T05:31:40.131954Z"
    },
    {
      "id": "4a1b2c3d-5e6f-4789-8abc-def012345678",
      "partner": {
        "id": "f2dc42b1-1a03-4d3a-8a75-1ded90380aea",
        "partnerCode": "PRT0000001",
        "fullName": "Ravi Kumar Patel"
      },
      "company": {
        "id": "8d4c1f6e-2b7a-4c39-a1d5-6e7f8a9b0c1d",
        "companyCode": "CMP0000012",
        "name": "Shree Textiles Pvt Ltd"
      },
      "origin": "ONBOARDING",
      "effectiveFrom": "2026-12-28",
      "effectiveTo": "2027-01-15",
      "current": false,
      "note": "Met at the Surat trade fair",
      "endType": "TRANSFERRED",
      "endReason": "Ravi moved to Pune",
      "linkedBy": {
        "id": "ff92bba5-9855-4e3b-ba20-1af50b2ad922",
        "name": "Platform Super Admin",
        "userType": "ADMIN"
      },
      "linkedAt": "2026-12-28T07:05:12.402118Z",
      "endedBy": {
        "id": "ff92bba5-9855-4e3b-ba20-1af50b2ad922",
        "name": "Platform Super Admin",
        "userType": "ADMIN"
      },
      "endedAt": "2027-01-15T05:31:40.118207Z"
    }
  ]
}
```

- `data` is a plain array of `PartnerLinkResponse` (empty if the company was never onboarded; an unknown `companyId` also gives an empty array).

**Errors**

| When | HTTP | Code | Message |
|---|---|---|---|
| `companyId` missing | 400 | `VALIDATION_ERROR` | Missing parameter 'companyId' |
| `companyId` is not a UUID | 400 | `VALIDATION_ERROR` | Invalid value for parameter 'companyId' |

Plus the common errors of every endpoint: 401 `UNAUTHENTICATED` / `SESSION_REVOKED`, 403 `ACCESS_DENIED` / `MUST_CHANGE_PASSWORD`.

---

### F6. Onboard a Worker

`POST /api/v1/admin/partners/{partnerId}/worker-links`

| Item | Value |
|---|---|
| Permission | `partner.manage_links` |
| Code path | `AdminPartnerLinkController.onboardWorker` → `PartnerWorkerLinkService.onboard` |
| Transaction | One transaction; partner row locked |

**What it does.** Records that this partner brought the worker to ATW, from today (IST). Creates an ONBOARDING link.

**Why it is needed.** Commission (a later slice) is paid to whoever holds the worker on a given day. A worker can be onboarded **once in its life**, only while it is new, so a partner cannot claim one that ATW already has.

**Path parameters**

| Name | Type | Meaning |
|---|---|---|
| `partnerId` | UUID | The partner's id. |

**Request body (JSON)**

| Field | Type | Required | Rules | Example |
|---|---|---|---|---|
| `workerId` | UUID | yes | A worker that is still REGISTERED or KYC_PENDING, was never onboarded, and is not the partner. | `e2f3a4b5-c6d7-48e9-8f0a-1b2c3d4e5f6a` |
| `note` | string | no | Max 500. Trimmed; blank becomes null. | `Referred at the Naroda labour camp` |

In Postman set `{{workerId}}` to a worker that is still new (see the rules above).

Example request:

```json
{
  "workerId": "e2f3a4b5-c6d7-48e9-8f0a-1b2c3d4e5f6a",
  "note": "Referred at the Naroda labour camp"
}
```

**How it works inside**

1. Lock the partner (404) - not ACTIVE → 422.
2. The worker must exist (`WorkerLookupService.exists`) → else 404.
3. The worker must still be REGISTERED or KYC_PENDING (`WorkerLookupService.isOnboarding`) → else 422.
4. Self-referral check (`WorkerLookupService.contactDetail`): the worker's mobile equals the partner's (compared on the last 10 digits), or both have an email and they match ignoring case → 422.
5. An ONBOARDING row already exists for this worker (even a closed one) → 409, naming the partner and date.
6. INSERT `partner_worker_link` (`origin` ONBOARDING, `effective_from` today, `linked_by_admin_id`) and flush, so a concurrent duplicate fails here (unique index) instead of at commit.

**Database**

| Table | What happens |
|---|---|
| `partner` | SELECT ... FOR UPDATE |
| `partner_worker_link` | SELECT onboarding row; INSERT one row |
| `worker` | read through `WorkerLookupService` (other module) |

**Response (200)**

```json
{
  "success": true,
  "data": {
    "id": "6c5d4e3f-2a1b-4c0d-9e8f-7a6b5c4d3e2f",
    "partner": {
      "id": "f2dc42b1-1a03-4d3a-8a75-1ded90380aea",
      "partnerCode": "PRT0000001",
      "fullName": "Ravi Kumar Patel"
    },
    "worker": {
      "id": "e2f3a4b5-c6d7-48e9-8f0a-1b2c3d4e5f6a",
      "workerCode": "WRK0000045",
      "fullName": "Suresh Yadav"
    },
    "origin": "ONBOARDING",
    "effectiveFrom": "2026-12-28",
    "current": true,
    "note": "Referred at the Naroda labour camp",
    "linkedBy": {
      "id": "ff92bba5-9855-4e3b-ba20-1af50b2ad922",
      "name": "Platform Super Admin",
      "userType": "ADMIN"
    },
    "linkedAt": "2026-12-28T07:09:44.871302Z"
  }
}
```

- `data` is a `PartnerLinkResponse`.

**Errors**

| When | HTTP | Code | Message |
|---|---|---|---|
| A field breaks its rule (see the table above) | 400 | `VALIDATION_ERROR` | Request validation failed (+ `fieldErrors`) |
| Body missing, not JSON, or an unknown enum value / bad date format | 400 | `MALFORMED_REQUEST` | Request body is missing or malformed |
| Unknown partner id | 404 | `RESOURCE_NOT_FOUND` | Partner not found |
| Unknown `workerId` | 404 | `RESOURCE_NOT_FOUND` | Worker not found |
| The partner is not ACTIVE | 422 | `BUSINESS_RULE_VIOLATION` | Only an ACTIVE partner can onboard companies and workers (this partner is PENDING_APPROVAL). |
| The worker is no longer new | 422 | `BUSINESS_RULE_VIOLATION` | Only a new worker (still REGISTERED or KYC_PENDING) can be onboarded by a partner - workers who are already active earn no partner commission. |
| The worker is the partner (same mobile, or same email) | 422 | `BUSINESS_RULE_VIOLATION` | A partner cannot onboard themselves: this worker has the partner's own mobile number or email. |
| The worker was onboarded before (by anyone) | 409 | `CONFLICT` | This worker was already onboarded by partner PRT0000001 on 2026-12-28. A worker can be onboarded only once. |
| Two admins onboarded it at the same moment (database unique index) | 409 | `CONFLICT` | This conflicts with an existing record (e.g. a duplicate email, username, or name) |

Plus the common errors of every endpoint: 401 `UNAUTHENTICATED` / `SESSION_REVOKED`, 403 `ACCESS_DENIED` / `MUST_CHANGE_PASSWORD`.

---

### F7. List a Partner's Worker Links

`GET /api/v1/admin/partners/{partnerId}/worker-links`

| Item | Value |
|---|---|
| Permission | `partner.view` |
| Code path | `AdminPartnerLinkController.listWorkerLinks` → `PartnerWorkerLinkService.listForPartner` |
| Transaction | Read-only |

**What it does.** The workers this partner holds now and/or held before, newest first.

**Why it is needed.** The partner detail page's "Workers" tab.

**Path parameters**

| Name | Type | Meaning |
|---|---|---|
| `partnerId` | UUID | The partner's id. |

**Query parameters**

| Name | Type | Required | Rules | Example |
|---|---|---|---|---|
| `current` | boolean | no | `true` = only current links, `false` = only closed ones, absent = all. | `true` |
| `page` | integer | no | 0-based page number. Default `0`. | `0` |
| `size` | integer | no | Rows per page. Default `100`; values above `500` are capped at 500. | `20` |
| `sort` | string | no | Default `effectiveFrom,desc`. Allowed: `effectiveFrom`, `effectiveTo`, `createdAt`. | `effectiveFrom,desc` |

**How it works inside**

1. `SortValidation` checks the sort property (400).
2. `requireExists(partnerId)` → 404.
3. One paged query, chosen by `current`: `findByPartnerId`, `...AndEffectiveToIsNull` or `...AndEffectiveToIsNotNull`.
4. Partners, subjects (company/worker lookup) and admin names are fetched with **one batch call each** for the whole page.

**Database**

| Table | What happens |
|---|---|
| `partner_worker_link` | SELECT (paged; partial index for `current=true`) |
| `partner` | SELECT names |
| `worker` | names via `WorkerLookupService` |
| `admin_user` | names via the identity lookup |

**Response (200)**

```json
{
  "success": true,
  "data": {
    "content": [
      {
        "id": "6c5d4e3f-2a1b-4c0d-9e8f-7a6b5c4d3e2f",
        "partner": {
          "id": "f2dc42b1-1a03-4d3a-8a75-1ded90380aea",
          "partnerCode": "PRT0000001",
          "fullName": "Ravi Kumar Patel"
        },
        "worker": {
          "id": "e2f3a4b5-c6d7-48e9-8f0a-1b2c3d4e5f6a",
          "workerCode": "WRK0000045",
          "fullName": "Suresh Yadav"
        },
        "origin": "ONBOARDING",
        "effectiveFrom": "2026-12-28",
        "current": true,
        "note": "Referred at the Naroda labour camp",
        "linkedBy": {
          "id": "ff92bba5-9855-4e3b-ba20-1af50b2ad922",
          "name": "Platform Super Admin",
          "userType": "ADMIN"
        },
        "linkedAt": "2026-12-28T07:09:44.871302Z"
      }
    ],
    "page": 0,
    "size": 20,
    "totalElements": 1,
    "totalPages": 1,
    "first": true,
    "last": true
  }
}
```

- `data` is a `PageResponse` of `PartnerLinkResponse`.
- If a worker was deleted later, its link still shows with only `id` in `worker`.

**Errors**

| When | HTTP | Code | Message |
|---|---|---|---|
| `sort` uses a property that is not allowed | 400 | `VALIDATION_ERROR` | Cannot sort by 'x'. Allowed fields: createdAt, effectiveFrom, effectiveTo |
| `current` is not `true`/`false` | 400 | `VALIDATION_ERROR` | Invalid value for parameter 'current' |
| Unknown partner id | 404 | `RESOURCE_NOT_FOUND` | Partner not found |

Plus the common errors of every endpoint: 401 `UNAUTHENTICATED` / `SESSION_REVOKED`, 403 `ACCESS_DENIED` / `MUST_CHANGE_PASSWORD`.

---

### F8. Transfer a Worker Link

`POST /api/v1/admin/partner-worker-links/{linkId}/transfer`

| Item | Value |
|---|---|
| Permission | `partner.manage_links` |
| Code path | `AdminPartnerLinkController.transferWorkerLink` → `PartnerWorkerLinkService.transfer` |
| Transaction | One transaction; link row and target partner locked |

**What it does.** Hands the worker over to another partner from today. Returns the **new** link.

**Why it is needed.** A partner leaves, moves city, or the business reassigns. The old row is closed, never edited or deleted, so the history shows exactly who held it on which day.

**Path parameters**

| Name | Type | Meaning |
|---|---|---|
| `linkId` | UUID | The link's id (from F1/F2/F5, or F6/F7/F10 for a worker link). |

**Request body (JSON)**

| Field | Type | Required | Rules | Example |
|---|---|---|---|---|
| `toPartnerId` | UUID | yes | An ACTIVE partner, not the current holder. | `5b0e1c2d-7f3a-4e8b-9c1d-2a3b4c5d6e7f` |
| `reason` | string | yes | Not blank, max 500. Stored as the old link's `endReason` and the new link's `note`. | `Ravi moved to Pune` |

In Postman set `{{toPartnerId}}` to a second ACTIVE partner. The response's id is saved into `{{partnerWorkerLinkId}}`, so the next transfer/end acts on the new link.

Example request:

```json
{
  "toPartnerId": "5b0e1c2d-7f3a-4e8b-9c1d-2a3b4c5d6e7f",
  "reason": "Ravi moved to Pune"
}
```

**How it works inside**

1. Lock the link row (`SELECT ... FOR UPDATE`) → 404 if unknown; not current → 422 (so two admins transferring the same link at once: the second waits for the first, then gets this 422).
2. `toPartnerId` = the current holder → 422.
3. Lock the target partner → 404; not ACTIVE → 422.
4. Close the old link: `effective_to` = today (IST), `end_type` TRANSFERRED, `end_reason`, `ended_by_admin_id`, `ended_at`; flush.
5. INSERT the new link: `origin` TRANSFER, `previous_link_id` = old link, `effective_from` = today, `note` = reason. Both writes are one transaction: either both happen or neither.
6. `effective_to` is **exclusive**: the old partner earns up to yesterday, the new one from today.

**Database**

| Table | What happens |
|---|---|
| `partner_worker_link` | SELECT ... FOR UPDATE; UPDATE the old row; INSERT the new row |
| `partner` | SELECT ... FOR UPDATE (target) |

**Response (200)**

```json
{
  "success": true,
  "data": {
    "id": "1d2e3f4a-5b6c-4d7e-8f9a-0b1c2d3e4f5a",
    "partner": {
      "id": "5b0e1c2d-7f3a-4e8b-9c1d-2a3b4c5d6e7f",
      "partnerCode": "PRT0000003",
      "fullName": "Meena Shah"
    },
    "worker": {
      "id": "e2f3a4b5-c6d7-48e9-8f0a-1b2c3d4e5f6a",
      "workerCode": "WRK0000045",
      "fullName": "Suresh Yadav"
    },
    "origin": "TRANSFER",
    "previousLinkId": "6c5d4e3f-2a1b-4c0d-9e8f-7a6b5c4d3e2f",
    "effectiveFrom": "2027-01-15",
    "current": true,
    "note": "Ravi moved to Pune",
    "linkedBy": {
      "id": "ff92bba5-9855-4e3b-ba20-1af50b2ad922",
      "name": "Platform Super Admin",
      "userType": "ADMIN"
    },
    "linkedAt": "2027-01-15T05:33:02.004417Z"
  }
}
```

- `data` is the NEW `PartnerLinkResponse` (`origin` TRANSFER, `previousLinkId` = the old link).

**Errors**

| When | HTTP | Code | Message |
|---|---|---|---|
| A field breaks its rule (see the table above) | 400 | `VALIDATION_ERROR` | Request validation failed (+ `fieldErrors`) |
| Body missing, not JSON, or an unknown enum value / bad date format | 400 | `MALFORMED_REQUEST` | Request body is missing or malformed |
| Unknown link id | 404 | `RESOURCE_NOT_FOUND` | Partner worker link not found |
| The link has already ended (transferred or ended) | 422 | `BUSINESS_RULE_VIOLATION` | This link has already ended. |
| `toPartnerId` already holds this link | 422 | `BUSINESS_RULE_VIOLATION` | This link already belongs to that partner - choose a different partner. |
| Unknown `toPartnerId` | 404 | `RESOURCE_NOT_FOUND` | Partner not found |
| `toPartnerId` is not ACTIVE | 422 | `BUSINESS_RULE_VIOLATION` | Links can only be transferred to an ACTIVE partner (this partner is SUSPENDED). |

Plus the common errors of every endpoint: 401 `UNAUTHENTICATED` / `SESSION_REVOKED`, 403 `ACCESS_DENIED` / `MUST_CHANGE_PASSWORD`.

---

### F9. End a Worker Link

`POST /api/v1/admin/partner-worker-links/{linkId}/end`

| Item | Value |
|---|---|
| Permission | `partner.manage_links` |
| Code path | `AdminPartnerLinkController.endWorkerLink` → `PartnerWorkerLinkService.end` |
| Transaction | One transaction; link row locked |

**What it does.** Closes the link today with nobody taking over.

**Why it is needed.** A partner leaves and nobody takes over: from today ATW keeps the share. Works whatever the partner's status (also for a SUSPENDED partner).

**Path parameters**

| Name | Type | Meaning |
|---|---|---|
| `linkId` | UUID | The link's id (from F1/F2/F5, or F6/F7/F10 for a worker link). |

**Request body (JSON)**

| Field | Type | Required | Rules | Example |
|---|---|---|---|---|
| `reason` | string | yes | Not blank, max 500. Stored as `endReason`. | `Partner left ATW` |

Example request:

```json
{
  "reason": "Partner left ATW"
}
```

**How it works inside**

1. Lock the link row → 404 if unknown; not current → 422.
2. Close it: `effective_to` = today (IST), `end_type` ENDED, `end_reason`, `ended_by_admin_id`, `ended_at`.
3. From today nobody holds the subject and ATW keeps the share. The subject can never be onboarded again (its ONBOARDING row stays).

**Database**

| Table | What happens |
|---|---|
| `partner_worker_link` | SELECT ... FOR UPDATE; UPDATE the row |

**Response (200)**

```json
{
  "success": true,
  "data": {
    "id": "6c5d4e3f-2a1b-4c0d-9e8f-7a6b5c4d3e2f",
    "partner": {
      "id": "f2dc42b1-1a03-4d3a-8a75-1ded90380aea",
      "partnerCode": "PRT0000001",
      "fullName": "Ravi Kumar Patel"
    },
    "worker": {
      "id": "e2f3a4b5-c6d7-48e9-8f0a-1b2c3d4e5f6a",
      "workerCode": "WRK0000045",
      "fullName": "Suresh Yadav"
    },
    "origin": "ONBOARDING",
    "effectiveFrom": "2026-12-28",
    "current": false,
    "note": "Referred at the Naroda labour camp",
    "effectiveTo": "2027-02-01",
    "endType": "ENDED",
    "endReason": "Partner left ATW",
    "linkedBy": {
      "id": "ff92bba5-9855-4e3b-ba20-1af50b2ad922",
      "name": "Platform Super Admin",
      "userType": "ADMIN"
    },
    "linkedAt": "2026-12-28T07:09:44.871302Z",
    "endedBy": {
      "id": "ff92bba5-9855-4e3b-ba20-1af50b2ad922",
      "name": "Platform Super Admin",
      "userType": "ADMIN"
    },
    "endedAt": "2027-02-01T09:12:03.601882Z"
  }
}
```

- `data` is the closed `PartnerLinkResponse`.

**Errors**

| When | HTTP | Code | Message |
|---|---|---|---|
| A field breaks its rule (see the table above) | 400 | `VALIDATION_ERROR` | Request validation failed (+ `fieldErrors`) |
| Body missing, not JSON, or an unknown enum value / bad date format | 400 | `MALFORMED_REQUEST` | Request body is missing or malformed |
| Unknown link id | 404 | `RESOURCE_NOT_FOUND` | Partner worker link not found |
| The link has already ended (transferred or ended) | 422 | `BUSINESS_RULE_VIOLATION` | This link has already ended. |

Plus the common errors of every endpoint: 401 `UNAUTHENTICATED` / `SESSION_REVOKED`, 403 `ACCESS_DENIED` / `MUST_CHANGE_PASSWORD`.

---

### F10. A Worker's Partner History

`GET /api/v1/admin/partner-worker-links`

| Item | Value |
|---|---|
| Permission | `partner.view` |
| Code path | `AdminPartnerLinkController.workerHistory` → `PartnerWorkerLinkService.history` |
| Transaction | Read-only |

**What it does.** Every link of one worker, newest first: who onboarded it, every transfer, and how it ended.

**Why it is needed.** The worker detail page ("Partner" section) and support questions like "who held this worker in March?".

**Query parameters**

| Name | Type | Required | Rules | Example |
|---|---|---|---|---|
| `workerId` | UUID | yes | The worker's id. | `e2f3a4b5-c6d7-48e9-8f0a-1b2c3d4e5f6a` |

**How it works inside**

1. `findByWorkerIdOrderByEffectiveFromDescCreatedAtDesc` - not paged (a worker has a handful of rows).
2. Names resolved with one batch call each.

**Database**

| Table | What happens |
|---|---|
| `partner_worker_link` | SELECT |
| `partner` | SELECT names |
| `worker` | names via `WorkerLookupService` |
| `admin_user` | names via the identity lookup |

**Response (200)**

```json
{
  "success": true,
  "data": [
    {
      "id": "1d2e3f4a-5b6c-4d7e-8f9a-0b1c2d3e4f5a",
      "partner": {
        "id": "5b0e1c2d-7f3a-4e8b-9c1d-2a3b4c5d6e7f",
        "partnerCode": "PRT0000003",
        "fullName": "Meena Shah"
      },
      "worker": {
        "id": "e2f3a4b5-c6d7-48e9-8f0a-1b2c3d4e5f6a",
        "workerCode": "WRK0000045",
        "fullName": "Suresh Yadav"
      },
      "origin": "TRANSFER",
      "previousLinkId": "6c5d4e3f-2a1b-4c0d-9e8f-7a6b5c4d3e2f",
      "effectiveFrom": "2027-01-15",
      "current": true,
      "note": "Ravi moved to Pune",
      "linkedBy": {
        "id": "ff92bba5-9855-4e3b-ba20-1af50b2ad922",
        "name": "Platform Super Admin",
        "userType": "ADMIN"
      },
      "linkedAt": "2027-01-15T05:33:02.004417Z"
    },
    {
      "id": "6c5d4e3f-2a1b-4c0d-9e8f-7a6b5c4d3e2f",
      "partner": {
        "id": "f2dc42b1-1a03-4d3a-8a75-1ded90380aea",
        "partnerCode": "PRT0000001",
        "fullName": "Ravi Kumar Patel"
      },
      "worker": {
        "id": "e2f3a4b5-c6d7-48e9-8f0a-1b2c3d4e5f6a",
        "workerCode": "WRK0000045",
        "fullName": "Suresh Yadav"
      },
      "origin": "ONBOARDING",
      "effectiveFrom": "2026-12-28",
      "effectiveTo": "2027-01-15",
      "current": false,
      "note": "Referred at the Naroda labour camp",
      "endType": "TRANSFERRED",
      "endReason": "Ravi moved to Pune",
      "linkedBy": {
        "id": "ff92bba5-9855-4e3b-ba20-1af50b2ad922",
        "name": "Platform Super Admin",
        "userType": "ADMIN"
      },
      "linkedAt": "2026-12-28T07:09:44.871302Z",
      "endedBy": {
        "id": "ff92bba5-9855-4e3b-ba20-1af50b2ad922",
        "name": "Platform Super Admin",
        "userType": "ADMIN"
      },
      "endedAt": "2027-01-15T05:33:01.990215Z"
    }
  ]
}
```

- `data` is a plain array of `PartnerLinkResponse` (empty if the worker was never onboarded; an unknown `workerId` also gives an empty array).

**Errors**

| When | HTTP | Code | Message |
|---|---|---|---|
| `workerId` missing | 400 | `VALIDATION_ERROR` | Missing parameter 'workerId' |
| `workerId` is not a UUID | 400 | `VALIDATION_ERROR` | Invalid value for parameter 'workerId' |

Plus the common errors of every endpoint: 401 `UNAUTHENTICATED` / `SESSION_REVOKED`, 403 `ACCESS_DENIED` / `MUST_CHANGE_PASSWORD`.

---

### F11. Transfer All of a Partner's Links

`POST /api/v1/admin/partners/{partnerId}/transfer-all-links`

| Item | Value |
|---|---|
| Permission | `partner.manage_links` |
| Code path | `AdminPartnerLinkController.transferAll` → `PartnerLinkBulkService.transferAll` |
| Transaction | One short transaction per link |

**What it does.** Moves every current company and worker link of the partner to `toPartnerId`, from today.

**Why it is needed.** The usual step before terminating a partner who has a successor (terminating is refused while links are open).

**Path parameters**

| Name | Type | Meaning |
|---|---|---|
| `partnerId` | UUID | The partner's id. |

**Request body (JSON)**

| Field | Type | Required | Rules | Example |
|---|---|---|---|---|
| `toPartnerId` | UUID | yes | An ACTIVE partner, not the current holder. | `5b0e1c2d-7f3a-4e8b-9c1d-2a3b4c5d6e7f` |
| `reason` | string | yes | Not blank, max 500. Stored as the old link's `endReason` and the new link's `note`. | `Ravi moved to Pune` |

Example request:

```json
{
  "toPartnerId": "5b0e1c2d-7f3a-4e8b-9c1d-2a3b4c5d6e7f",
  "reason": "Region handover"
}
```

**How it works inside**

1. Up-front checks (nothing written yet): the partner exists → else 404.
2. `toPartnerId` = the same partner → 422; unknown → 404; not ACTIVE → 422.
3. Read the ids of the partner's current company links, then worker links (ordered by id).
4. Each link is handled in **its own small transaction** (`TransactionTemplate`, REQUIRES_NEW) with exactly F3/F8 (or F4/F9) logic - a failure is recorded and the loop goes on; it never undoes the links already done.
5. A link changed by someone else at the same moment is reported as "another change to this link was saved at the same moment - run again to include it."
6. Safe to run again: a second run finds no current links and returns zeros.

**Database**

| Table | What happens |
|---|---|
| `partner_company_link`, `partner_worker_link` | SELECT current ids; per link: lock, UPDATE old row, INSERT new row |
| `partner` | SELECT; lock the target per link |

**Response (200)**

```json
{
  "success": true,
  "data": {
    "partnerId": "f2dc42b1-1a03-4d3a-8a75-1ded90380aea",
    "toPartnerId": "5b0e1c2d-7f3a-4e8b-9c1d-2a3b4c5d6e7f",
    "companyLinks": 2,
    "workerLinks": 1,
    "succeeded": 2,
    "failures": [
      {
        "id": "6c5d4e3f-2a1b-4c0d-9e8f-7a6b5c4d3e2f",
        "reason": "Worker link: This link has already ended."
      }
    ]
  }
}
```

- `data` is a `PartnerLinkBulkResultResponse`. Each failure's `id` is the link id.

**Errors**

| When | HTTP | Code | Message |
|---|---|---|---|
| A field breaks its rule (see the table above) | 400 | `VALIDATION_ERROR` | Request validation failed (+ `fieldErrors`) |
| Body missing, not JSON, or an unknown enum value / bad date format | 400 | `MALFORMED_REQUEST` | Request body is missing or malformed |
| Unknown partner id | 404 | `RESOURCE_NOT_FOUND` | Partner not found |
| `toPartnerId` is the same partner | 422 | `BUSINESS_RULE_VIOLATION` | Choose a different partner to transfer the links to. |
| Unknown `toPartnerId` | 404 | `RESOURCE_NOT_FOUND` | Partner not found |
| `toPartnerId` is not ACTIVE | 422 | `BUSINESS_RULE_VIOLATION` | Links can only be transferred to an ACTIVE partner (this partner is SUSPENDED). |

Plus the common errors of every endpoint: 401 `UNAUTHENTICATED` / `SESSION_REVOKED`, 403 `ACCESS_DENIED` / `MUST_CHANGE_PASSWORD`.

---

### F12. End All of a Partner's Links

`POST /api/v1/admin/partners/{partnerId}/end-all-links`

| Item | Value |
|---|---|
| Permission | `partner.manage_links` |
| Code path | `AdminPartnerLinkController.endAll` → `PartnerLinkBulkService.endAll` |
| Transaction | One short transaction per link |

**What it does.** Ends every current company and worker link of the partner today.

**Why it is needed.** The step before terminating a partner who has no successor: from today ATW keeps those shares.

**Path parameters**

| Name | Type | Meaning |
|---|---|---|
| `partnerId` | UUID | The partner's id. |

**Request body (JSON)**

| Field | Type | Required | Rules | Example |
|---|---|---|---|---|
| `reason` | string | yes | Not blank, max 500. Stored as `endReason`. | `Partner left ATW` |

Example request:

```json
{
  "reason": "Partner left ATW"
}
```

**How it works inside**

1. Up-front checks (nothing written yet): the partner exists → else 404.
2. Read the ids of the partner's current company links, then worker links (ordered by id).
3. Each link is handled in **its own small transaction** (`TransactionTemplate`, REQUIRES_NEW) with exactly F3/F8 (or F4/F9) logic - a failure is recorded and the loop goes on; it never undoes the links already done.
4. A link changed by someone else at the same moment is reported as "another change to this link was saved at the same moment - run again to include it."
5. Safe to run again: a second run finds no current links and returns zeros.

**Database**

| Table | What happens |
|---|---|
| `partner_company_link`, `partner_worker_link` | SELECT current ids; per link: lock + UPDATE |

**Response (200)**

```json
{
  "success": true,
  "data": {
    "partnerId": "f2dc42b1-1a03-4d3a-8a75-1ded90380aea",
    "companyLinks": 1,
    "workerLinks": 1,
    "succeeded": 2,
    "failures": []
  }
}
```

- `data` is a `PartnerLinkBulkResultResponse` (no `toPartnerId`).

**Errors**

| When | HTTP | Code | Message |
|---|---|---|---|
| A field breaks its rule (see the table above) | 400 | `VALIDATION_ERROR` | Request validation failed (+ `fieldErrors`) |
| Body missing, not JSON, or an unknown enum value / bad date format | 400 | `MALFORMED_REQUEST` | Request body is missing or malformed |
| Unknown partner id | 404 | `RESOURCE_NOT_FOUND` | Partner not found |

Plus the common errors of every endpoint: 401 `UNAUTHENTICATED` / `SESSION_REVOKED`, 403 `ACCESS_DENIED` / `MUST_CHANGE_PASSWORD`.

---
