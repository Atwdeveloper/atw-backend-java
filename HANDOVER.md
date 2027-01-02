# ATW Backend — Azure Deployment Handover

The real ATW admin backend: authentication (password + email OTP 2FA), account self-service,
role/permission management, staff address/KYC/bank-detail records, and workforce/geography reference
data (states, districts, departments, industries, designations, skills, skill categories, and
effective-dated statutory minimum wage rates) — backed by PostgreSQL (via Flyway), Redis, and Azure
Blob Storage. The original throwaway `testapi` pipe-cleaner code referenced in earlier versions of
this doc is gone — this now documents the real API and its real security requirements.

---

## 1. Stack / runtime requirements

| Component | Version | Notes |
|---|---|---|
| Java | **25** | Build and runtime base image must be JDK/JRE 25 (Eclipse Temurin). Confirmed consistent across `pom.xml`, `Dockerfile`, and this machine's local toolchain. |
| Spring Boot | 4.1.1 | |
| Build | Maven (via included `./mvnw` wrapper) | No local Maven needed; wrapper fetches 3.9.16. |
| PostgreSQL | 15+ (dev used 18) | Azure Database for PostgreSQL – Flexible Server. |
| Redis | 6+ (dev used 8) | Azure Cache for Redis. |

Packaging produces a single executable jar: `target/atw-backend-0.0.1-SNAPSHOT.jar`.

---

## 2. Azure resources to provision

1. **Azure Container Registry (ACR)** — to hold the image.
2. **Azure Database for PostgreSQL – Flexible Server** — create an empty database (e.g. `atw`).
   - The app user needs **DDL privileges** (Flyway creates/alters tables on startup).
   - Require SSL (`sslmode=require`).
3. **Azure Cache for Redis** — note the host, port **6380 (TLS)**, and an **access key**.
4. **Azure Container Apps** (recommended) or **App Service for Containers** — to run the image.
5. **Networking** — the container must reach the DB and Cache: allow it through their firewalls
   (private endpoint / VNet integration, or "Allow Azure services" for a quick test).
6. **Azure Blob Storage** — backs two features: staff KYC/profile document uploads (the `document`
   module) and masterdata icon uploads for industries/designations/skills. Building the blob client
   makes no network call, so **the app still boots without it reachable** — only those specific
   upload/download endpoints fail until it's configured. Local dev uses Azurite; in Azure, set
   `AZURE_STORAGE_ENDPOINT` and leave the connection string empty so managed identity is used
   (`azure-identity` is already a dependency) — grant the runtime identity the **Storage Blob Data
   Contributor** role on the storage account (needed for `generateUserDelegationSas`; there is no
   account key in this mode, so a narrower "reader" role is not enough).
7. **(Optional) Azure Communication Services or SMTP** — for outbound email (OTP codes, password
   reset links, notifications). Without one configured, `MAIL_PROVIDER=log` just writes emails to the
   application log — fine for a first smoke test, not for real use. **Admin login depends entirely on
   this** (OTP is mandatory 2FA, no password-only fallback) — see the `ADMIN_FIXED_OTP` escape hatch
   in §3 if real email isn't verified working yet on a dev-tier environment.
8. **Azure Key Vault and Azure App Configuration** — back the deploy pipeline's whole config/secrets
   story (see the "How a variable actually reaches the container" note in §3): every setting in §3's
   tables needs a matching `backend-<kebab-case>` entry in one of these two (plain values in App
   Configuration labeled `dev`, secrets in Key Vault), or it won't survive the next automated deploy.
9. **The runtime user-assigned managed identity** (`runtime_identity_resource_id` in the deploy
   pipeline) needs its own RBAC role assignments on the resources it touches — the pipeline *uses*
   these, it doesn't grant them: **`Key Vault Secrets User`** on the vault (to resolve `backend-*`
   secret references at container start), **`AcrPull`** on the registry (to pull the image —
   `containerapp registry set --identity` in the deploy action configures the Container App to use
   this identity for pulls, but the identity still needs the role itself), and, if/when Blob Storage
   or Azure Communication Services are switched to managed-identity mode instead of a connection
   string (§2.6/§3's `MAIL_PROVIDER=azure`), **`Storage Blob Data Contributor`** / the appropriate ACS
   role on those resources too. A deploy or a specific feature failing with an authorization/403 error
   despite correct configuration almost always means one of these role assignments is missing, not a
   code or config bug.
10. **Face recognition service (`faceauth` module)** — already hosted externally on Render
   (`atw-face-auth-service`, same codebase as `D:\Office_project\face_auth_model\face-auth` run
   locally) — **nothing to provision in Azure for this one**, just configuration (§3). Backs worker
   face enrollment, 1:N identify ("whose face is this"), and enrollment-time duplicate-face
   rejection. **Unlike every other integration above, leaving this unconfigured fails silently, not
   loudly**: the app boots fine and every enroll/identify call "succeeds" against a stub that returns
   random, photo-independent data — it will never actually recognize anyone or catch a real duplicate
   face, with no error anywhere to notice. Confirm `FACE_AUTH_PROVIDER=python` is actually set, not
   just assumed.
11. **Sandbox.co.in integrations (Aadhaar e-KYC, bank verification, GST verification)** — three
    separate SaaS products, **nothing to provision in Azure for any of them**, just configuration
    (§3). All three share face recognition's exact silent-failure shape above: each defaults to a
    stub adapter that always "succeeds" with fake, deterministic data when its provider flag is left
    unset, with no error anywhere to notice. **None of the three provider flags or their credential
    env vars have ever been in this document before today** — confirm all three are actually set to
    `sandbox` in the running Azure app, not just assumed.

---

## 3. Configuration — environment variables (the contract)

The app is **12-factor**: all environment-specific config comes from environment variables. No code
changes are needed between local and Azure — only these variables differ.

**How a variable actually reaches the container on this project's dev environment (updated
2026-11-17 — the automation below didn't exist when §4's manual example was first written, and that
example is now misleading if followed for an ongoing deploy):** `.github/workflows/deploy-backend.yml`
(push to `develop`, or manual dispatch) builds the jar, pushes the image to ACR, then
`.github/actions/backend-tasks` (`operation: deploy`) collects the variables from two sources and
pushes them, with the new image, in one `az containerapp update --set-env-vars`. That command **adds
or updates** the variables it is given and leaves every other variable on the container as it is
(verified live on 2026-11-23): it does not rebuild the whole set. The two sources:
- **Plain (non-secret) values** → an **Azure App Configuration** key-value, key named
  `backend-<kebab-case>`, **label `dev`**, ordinary text content-type (no Key Vault references or
  feature flags allowed here — the action rejects those). `backend-face-auth-base-url` becomes the
  `FACE_AUTH_BASE_URL` environment variable.
- **Secrets** → an **enabled** Key Vault secret, same `backend-<kebab-case>` naming. The action wires
  it as a Container Apps secret that's itself a Key Vault reference resolved by the attached runtime
  managed identity at container start — the raw value never appears in the pipeline, its logs, or
  anywhere in this repo. `backend-face-auth-api-key` becomes `FACE_AUTH_API_KEY`.
- A setting must live in **exactly one** of the two stores — the action errors out if the same
  derived name exists in both, or if an App Configuration entry isn't a plain value.
- Practical effect: **every variable in the tables below needs a matching `backend-*` entry in App
  Configuration or Key Vault (labeled/scoped to this dev environment)**, so that the store, not the
  container, is the source of truth. A variable set only by hand (as in §4's bootstrap example, or
  with `az containerapp update --set-env-vars`) is overwritten at the next deploy when a store entry
  with the same name exists, and otherwise **survives unnoticed**. Deleting a store entry does **not**
  remove the variable from the container: removing it there is a separate, deliberate step
  (`az containerapp update --remove-env-vars NAME`).

### Required outside a developer's own machine

| Variable | Required | Example (Azure) | Meaning |
|---|---|---|---|
| `DB_URL` | ✅ | `jdbc:postgresql://<srv>.postgres.database.azure.com:5432/atw?sslmode=require` | JDBC URL |
| `DB_USERNAME` | ✅ | `atwadmin` | DB user (needs DDL rights) |
| `DB_PASSWORD` | ✅ | *(secret)* | DB password |
| `REDIS_HOST` | ✅ | `<name>.redis.cache.windows.net` | Cache host |
| `REDIS_PORT` | ✅ | `6380` | TLS port on Azure |
| `REDIS_PASSWORD` | ✅ | *(access key)* | Cache access key |
| `REDIS_SSL` | ✅ | `true` | Enable TLS (Azure requires it) |
| `JWT_SECRET` | ✅ | *(secret, ≥32 bytes, unique per environment)* | HS256 signing key for admin access tokens. **There is no insecure fallback** — see §8. |
| `ADMIN_PII_ENCRYPTION_KEY` | ✅ | *(secret, base64, decodes to exactly 32 bytes, unique per environment)* | AES-256-GCM key encrypting staff/admin KYC numbers and bank account numbers at rest. **No insecure fallback, same as `JWT_SECRET`** — see §8. Renamed from `PII_ENCRYPTION_KEY` on 2026-11-23 for clarity alongside its siblings below. |
| `WORKER_PII_ENCRYPTION_KEY` | ✅ | *(secret, base64, decodes to exactly 32 bytes, unique per environment, DIFFERENT from `ADMIN_PII_ENCRYPTION_KEY`)* | AES-256-GCM key encrypting **worker** KYC/bank/statutory numbers at rest — deliberately a separate key from the staff one above so a compromise of one key doesn't also expose the other dataset. Same no-insecure-fallback rule — added when the `worker` module shipped; missing from this table until now. |
| `COMPANY_PII_ENCRYPTION_KEY` | ✅ | *(secret, base64, decodes to exactly 32 bytes, unique per environment, DIFFERENT from `ADMIN_PII_ENCRYPTION_KEY` and `WORKER_PII_ENCRYPTION_KEY`)* | AES-256-GCM key encrypting **company** GST/PAN numbers at rest — a third, independent key (bounds blast radius the same way the worker key does). Same no-insecure-fallback rule, enforced by `StartupSecurityValidator` since the `company` module shipped; missing from this table until now. |

> ⚠️ **Do not set `SPRING_PROFILES_ACTIVE` to `local` (or include `local` in a comma-list) anywhere
> outside a developer's own machine.** That profile layers in a publicly-committed dev JWT secret and
> a default bootstrap admin password (see §8) — it ships inside the image like any other classpath
> resource, and nothing stops it from activating except this one setting never containing `local`.
> On a production app, leave `SPRING_PROFILES_ACTIVE` unset. **Azure dev runs the `dev` profile**
> (`SPRING_PROFILES_ACTIVE=dev`), the one exception described next.
>
> The one deliberate exception is `dev` — a separate, narrower profile for a pre-SMTP dev/staging
> slot. It does **not** relax `JWT_SECRET`/`ADMIN_PII_ENCRYPTION_KEY`/`ADMIN_BOOTSTRAP_PASSWORD` at all; it
> only unlocks `ADMIN_FIXED_OTP` (see below). Never set `dev` on a production app.

### Required only for first boot (creating the first super-admin)

| Variable | Required | Example | Meaning |
|---|---|---|---|
| `ADMIN_BOOTSTRAP_ENABLED` | only to bootstrap | `true` | Off by default outside local/test. Set `true` for the *first* deploy only, then set back to `false` (or just leave it `true` — it's a no-op once any admin row exists). |
| `ADMIN_BOOTSTRAP_EMAIL` | if bootstrapping | `superadmin@anytimework.in` | First super-admin's email |
| `ADMIN_BOOTSTRAP_PASSWORD` | if bootstrapping | *(secret, strong, unique)* | First super-admin's password. Startup **refuses to boot** if this equals the known local-dev default — see §8. |
| `ADMIN_BOOTSTRAP_USERNAME` | optional | `superadmin` | |
| `ADMIN_BOOTSTRAP_FULL_NAME` | optional | `Platform Super Admin` | |

The bootstrap admin is created with `mustChangePassword = true` — the frontend forces a password
change before anything else is usable, and that first login's OTP + password-change flow is the
actual smoke test (§7).

### Face recognition — required for real matching, but fails SILENTLY if skipped (see §2.8)

| Variable | Default | Example (Azure) | Meaning |
|---|---|---|---|
| `FACE_AUTH_PROVIDER` | `stub` | `python` | `stub` (default) returns random, photo-independent data for every photo — enroll/identify/duplicate-detection all return a plausible-looking response but never a real result, with no error. Set to `python` for the real integration. |
| `FACE_AUTH_BASE_URL` | *(empty)* | `https://face-auth-service-m2o7.onrender.com` | Only read once `FACE_AUTH_PROVIDER=python`. The already-hosted Render deployment — not an Azure resource. |
| `FACE_AUTH_API_KEY` | *(empty)* | *(secret)* | Checked via `X-API-Key` by the external service. Missing/wrong → every enroll/identify call fails loudly with `invalid_api_key` (unlike the silent stub fallback above). |
| `FACE_AUTH_TIMEOUT` | `PT75S` | — | Render's free tier cold-starts after idling; the default already accounts for it. |
| `FACE_AUTH_IDENTIFY_THRESHOLD` / `FACE_AUTH_IDENTIFY_MARGIN` | `0.5` / `0.05` | — | 1:N identify match confidence (legacy's own production-validated values, not yet recalibrated for this specific deployment). |
| `FACE_AUTH_DUPLICATE_THRESHOLD` | `0.5` | — | Enrollment-time duplicate-face rejection threshold. |

### Sandbox.co.in integrations — Aadhaar e-KYC, bank verification, GST verification: required for real verification, but fail SILENTLY if skipped (see §2.11)

Three separate products on the Sandbox.co.in vendor platform, each behind its own port/adapter pair
(a stub default and a real `Sandbox*Adapter`) switched by its own Spring property — mirrors face
recognition's pattern above, including its risk. **Leaving a provider flag unset silently activates
the stub**: it always "succeeds" with fake, deterministic data and makes no real vendor call — the
app boots fine, every call returns a plausible-looking response, and there is no error anywhere to
notice. (The opposite mistake — a typo'd value that is neither `sandbox` nor `stub` — fails the
opposite way: no adapter bean matches either condition and the app refuses to boot, so at least that
particular mistake is loud.) **None of the three provider flags or their credential env vars have
ever appeared in this document until today** — confirm each one below is actually `sandbox` in the
running Azure app, not just assumed, the same way the face-recognition table above already asks for
`FACE_AUTH_PROVIDER`.

**Aadhaar e-KYC** (`in.anytimework.atwbackend.kyc.infrastructure.SandboxAadhaarKycAdapter`, property `atw.aadhaar-kyc.provider`):

| Variable | Default | Example (Azure) | Meaning |
|---|---|---|---|
| `AADHAAR_KYC_PROVIDER` | `stub` | `sandbox` | Renamed from `ATW_AADHAAR_KYC_PROVIDER` on 2026-11-23 — now has a short alias just like `FACE_AUTH_PROVIDER`, instead of binding straight off the full `atw.aadhaar-kyc.provider` property path. `stub` (default) returns fake, fixed "verified" Aadhaar details for any OTP — never real UIDAI data. Set to `sandbox` for the real integration. |
| `SANDBOX_KYC_BASE_URL` | `https://api.sandbox.co.in` | — | Only read once the provider above is `sandbox`. Already correct by default; only override if Sandbox.co.in ever assigns a different host. |
| `SANDBOX_API_KEY` / `SANDBOX_API_SECRET` | *(empty)* | *(secret)* | Sandbox.co.in account credentials, exchanged for a bearer token via `/authenticate` on every call (no token caching, by design — see the adapter's Javadoc). **Shared with GST verification below** — the same two values, not two separate secrets. |
| `SANDBOX_KYC_TIMEOUT` | `PT20S` | — | HTTP client timeout for both the `/authenticate` and OTP send/verify calls. |

**Bank account verification** (`in.anytimework.atwbackend.worker.infrastructure.SandboxBankVerificationAdapter`, property `atw.bank-verification.provider`) — **its own, fully separate Sandbox.co.in account, never shared with the other two below**:

| Variable | Default | Example (Azure) | Meaning |
|---|---|---|---|
| `BANK_VERIFICATION_PROVIDER` | `stub` | `sandbox` | Renamed from `ATW_BANK_VERIFICATION_PROVIDER` on 2026-11-23, same reason as the Aadhaar one above. `stub` (default) returns a fake "account exists" penny-drop result for any account/IFSC — never a real bank check. Set to `sandbox` for the real integration. |
| `SANDBOX_BANK_BASE_URL` | `https://api.sandbox.co.in` | — | Logically independent of the other two base URLs even though it happens to default to the same host. |
| `SANDBOX_BANK_API_KEY` / `SANDBOX_BANK_API_SECRET` | *(empty)* | *(secret)* | **A separate Sandbox.co.in account/credential pair — do not reuse `SANDBOX_API_KEY`/`SANDBOX_API_SECRET` here.** This adapter's wire contract (endpoint path, field names) is a best-effort reading of Sandbox.co.in's public docs, not confirmed against a live instance and not ported from a working legacy reference (legacy used a different, dead vendor for this) — confirm against Sandbox's current docs before relying on it beyond a throwaway test call. |
| `SANDBOX_BANK_TIMEOUT` | `PT20S` | — | |

**GST verification** (`in.anytimework.atwbackend.company.infrastructure.SandboxGstVerificationAdapter`, property `atw.gst-verification.provider`) — **deliberately reuses the Aadhaar e-KYC credentials above, not a new secret**:

| Variable | Default | Example (Azure) | Meaning |
|---|---|---|---|
| `GST_VERIFICATION_PROVIDER` | `stub` | `sandbox` | Renamed from `ATW_GST_VERIFICATION_PROVIDER` on 2026-11-23, same reason as the Aadhaar one above. `stub` (default) returns a fake, fixed "active GSTIN" result for any GST number — never a real registry lookup. Set to `sandbox` for the real integration. |
| `SANDBOX_GST_BASE_URL` | `https://api.sandbox.co.in` | — | |
| `SANDBOX_API_KEY` / `SANDBOX_API_SECRET` | *(empty)* | *(secret)* | **The exact same two secrets as Aadhaar e-KYC's row above — not a separate credential.** GST verification is a second Sandbox.co.in product under the same already-wired account (confirmed against the legacy app's own PHP source), so nothing new needs adding to Key Vault here *if* those two secrets are already there — see the note below. |
| `SANDBOX_GST_TIMEOUT` | `PT20S` | — | |

> ⚠️ **Historical note:** this doc didn't mention any of the nine variables above, for any of the
> three integrations, until 2026-11-23 — before that date, all three may have silently been running
> the fake stub with no error anywhere to notice. Confirmed fixed and verified live in the dev
> environment the same day (all three correctly set to `sandbox`). On any new environment, check
> `az containerapp show --name <app> --resource-group <rg> --query
> "properties.template.containers[0].env"` (§4b) for `AADHAAR_KYC_PROVIDER` / `BANK_VERIFICATION_PROVIDER`
> / `GST_VERIFICATION_PROVIDER` before assuming any of the three is real.

### Optional (sensible defaults shown)

| Variable | Default | Meaning |
|---|---|---|
| `SERVER_PORT` | `8080` | HTTP port |
| `JAVA_OPTS` | *(none)* | Extra JVM flags, e.g. `-XX:MaxRAMPercentage=75` |
| `CORS_ALLOWED_ORIGINS` | `http://localhost:3000` | Comma-separated browser origins — **set this to the real frontend URL in Azure** |
| `FRONTEND_BASE_URL` | `http://localhost:3000` | Used to build the password-reset link emailed to admins — **set this to the real frontend URL in Azure** |
| `MAIL_PROVIDER` | `log` | `log` (writes to app log, no real email), `smtp`, or `azure` (Azure Communication Services) |
| `MAIL_FROM` / `MAIL_FROM_NAME` | `hello@anytimework.in` / `Anytime Work` | |
| `AZURE_COMMUNICATION_CONNECTION_STRING` / `AZURE_COMMUNICATION_ENDPOINT` | — | Only if `MAIL_PROVIDER=azure` |
| `MAIL_HOST` / `MAIL_PORT` / `MAIL_USERNAME` / `MAIL_PASSWORD` | — | Only if `MAIL_PROVIDER=smtp` |
| `AZURE_STORAGE_ENDPOINT` | — | Set this (and leave the connection string empty) to use managed identity in Azure |
| `AZURE_STORAGE_CONTAINER` | `atw-documents` | Blob container name |
| `ADMIN_OTP_ENABLED` | `true` | 2FA on login. Leave on. |
| `ADMIN_OTP_MAX_ATTEMPTS` | `5` | Wrong-code attempts before a challenge is locked out |
| `ADMIN_OTP_MAX_RESENDS` | `3` | Resends allowed per login attempt before it must restart |
| `ADMIN_MAX_FAILED_LOGINS` / `ADMIN_LOCKOUT_DURATION` | `5` / `PT15M` | **No longer enforced** — account-level lockout was removed in favor of the per-IP rate limit below + mandatory OTP. Safe to leave unset or set; it's inert either way. |
| `ADMIN_RATE_LIMIT_ENABLED` / `_MAX_ATTEMPTS` / `_WINDOW` | `true` / `10` / `PT1M` | Per-IP request cap on login/forgot-password/reset-password/accept-invite (Redis-backed, holds across replicas) |
| `ADMIN_OTP_IN_RESPONSE` | `false` | Test-only: puts the OTP directly in the login/resend-otp response instead of only emailing it. **Refused at startup outside local/test** — see §8. |
| `ADMIN_FIXED_OTP` | *(unset)* | Pre-SMTP dev-slot-only: every issued OTP (login + resend) is this fixed value instead of a random code, so you can log in by typing a known code instead of reading logs/email. Must be exactly `ADMIN_OTP_LENGTH` numeric digits. **Refused at startup unless `SPRING_PROFILES_ACTIVE` includes `dev`** — see §8. |
| `DOC_RECONCILE_STALE_AFTER` / `DOC_RECONCILE_INTERVAL` | `PT10M` / `PT5M` | How a background job self-heals a document upload that uploaded its blob but didn't finish committing |
| `JOBS_ENABLED` | `true` | The background jobs (§11): three timers, and since step 2d (on Azure dev since 27 Dec 2026, revision 0000087) a fourth, the change-notice reminders, which also needs `ATW_CHANGE_NOTICES_ENABLED` on (below). `false` stops all of them on that app copy (the tests and the `seed` profile turn them off); the document upload clean-up above keeps running. |
| `JOB_FORGOTTEN_CHECKOUTS_CRON` | `0 5 * * * *` | When the hourly forgotten check-out job runs (5 past every hour). |
| `JOB_NIGHTLY_CRON` | `0 0 1-6 * * *` | When the nightly job runs: 01:00, with 02:00–06:00 as catch-up ticks that run only after a night that failed or found no app copy running. |
| `JOB_OUTBOX_CRON` | `0 */15 * * * *` | When the outbox job runs (every 15 minutes). |
| `EVENTS_REPUBLISH_ON_RESTART` | `false` | `true` re-sends every unfinished event at each app start (the old behaviour; not recommended with several copies). The outbox job does the retries instead. |
| `ATW_OUTBOX_STUCK_AFTER` | `PT1H` | An event still unfinished this long after it was sent (or last retried) is treated as failed and retried, even if its listener is only slow (§11). ISO-8601 duration, **at least `PT15M`**: the app refuses to start with less. |
| `ATW_OUTBOX_MAX_ATTEMPTS` | `8` | Tries, the first delivery included, before an event is moved to `event_publication_dead_letter` (at least 2; 8 tries take about 16 hours). |
| `ATW_OUTBOX_RETENTION` | `P7D` | Every finished event (its completion date is set, whatever its status) is deleted this long after it finished. ISO-8601 duration. |
| `ATW_OUTBOX_BATCH_SIZE` | `100` | The most failed events retried per run (1–1000), fewer while earlier retries are still running. Each run looks for the due ones among the 1000 oldest failed events (§11). |
| `ATW_LATE_NOTICE_SETTLE_TIME` | `PT10M` | Since step 2a-3 (V85; on Azure dev since 26 Dec 2026). Only a late-notice arrears pass that starts at least this long after the notice was saved may mark the notice done, so a day credited at the moment of the save is still caught by the nightly pass (§11, "Late-notice arrears"). ISO-8601 duration; the app refuses to start with a negative one. Leave it at the default. |
| `JOB_CHANGE_NOTICE_REMINDERS_CRON` | `0 0 9 * * *` | Since step 2d (V87/V88; built and tested 26 Dec 2026 (V87, V88), on Azure dev since 27 Dec 2026, revision 0000087). When the change-notice reminder job runs (09:00 every day). It emails the owners of the companies a payroll change touches a few days before the change starts (§11, "Change notices to companies"). |
| `ATW_CHANGE_NOTICE_REMINDER_DAYS` | `3` | Since step 2d (on Azure dev since 27 Dec 2026, revision 0000087). How many days before a change starts its reminder goes out: with 3, a change from 1 Apr is reminded at 09:00 on 29 Mar (or on 30 or 31 Mar if that run was missed), and a change saved on 29 Mar or later gets no reminder. A whole number, **at least 1**: the app refuses to start with less. Leave it at the default. |
| `ATW_CHANGE_NOTICES_ENABLED` | `true` | Since step 2d (on Azure dev since 27 Dec 2026, revision 0000087). The change-notice switch. `false`: no change notice is recorded or emailed (none at a save, a withdrawal or a reminder) and the reminder job doesn't run; a change saved while it is off is never told later (switching it back on sends nothing for it). The reminder job needs both this and `JOBS_ENABLED`. The tests turn it off (only the change-notice tests switch it on). Azure needs no new setting: the default is on. |

> **The nine background-job variables above (`JOBS_ENABLED` to `ATW_OUTBOX_BATCH_SIZE`, added 24 Dec
> 2026) are all optional: no new env var is required for step 1h-4.** Their defaults are built into the
> app (`application.properties`), so **nothing needs adding to App Configuration or Key Vault for the
> defaults**. Add one only to change its value: a plain App Configuration entry, label `dev`, named
> `backend-<kebab-case>` (for example `backend-jobs-enabled` becomes `JOBS_ENABLED`), then deploy as
> usual (§4b). Never set it by hand in the Azure Portal. The cron values use Spring's 6 fields (second,
> minute, hour, day of month, month, day of week) and are always India time, whatever the container's
> own zone. Each job is done at most once per period (outbox: the minute; forgotten check-outs: the
> hour; nightly: the date; the billing-day approvals inside it: the month), so changing a cron can make
> a job run less often than its period, never more often. What the jobs do: §11.
>
> `ATW_LATE_NOTICE_SETTLE_TIME` (step 2a-3, V85) is optional in the same way: **no new env var is
> required for step 2a-3** either.
>
> `JOB_CHANGE_NOTICE_REMINDERS_CRON`, `ATW_CHANGE_NOTICE_REMINDER_DAYS` and `ATW_CHANGE_NOTICES_ENABLED` (step 2d,
> V87/V88) are optional in the same way: **no new env var is required for step 2d** either. Their App
> Configuration keys, if one ever needs changing, are `backend-job-change-notice-reminders-cron`,
> `backend-atw-change-notice-reminder-days` and `backend-atw-change-notices-enabled`. The reminder job is done at
> most once per India date, like the nightly job, and runs only while both `JOBS_ENABLED` and
> `ATW_CHANGE_NOTICES_ENABLED` are on.
>
> Step 2e (V89; on Azure dev since 27 Dec 2026, revision 0000089) adds no setting: **no new env var is
> required for step 2e** either. Its change notices use the three settings of step 2d above, and the
> replica size it sets is not an env var (§4b).

> **No working email yet on a dev slot?** Set `SPRING_PROFILES_ACTIVE=dev` *and* `ADMIN_FIXED_OTP=<N
> digits>` together (both required — setting only one does nothing extra). Every admin then logs in
> with that same fixed code instead of a random one. This is meant to be temporary: unset
> `ADMIN_FIXED_OTP` the moment a real `MAIL_PROVIDER` is configured on that environment. Never set it
> anywhere `SPRING_PROFILES_ACTIVE` isn't exactly `dev` — startup refuses to boot if it is.

> Store every secret (`DB_PASSWORD`, `REDIS_PASSWORD`, `JWT_SECRET`, `ADMIN_BOOTSTRAP_PASSWORD`, mail
> credentials) as a **Container Apps secret** / App Service app setting / Key Vault reference — never
> in the image or in plain env var definitions in a pipeline YAML.

---

## 4. Build & run the container

**This section is for the one-time initial creation of the Container App resource itself (it doesn't
exist yet), or for a from-scratch manual deploy with no pipeline.** Once `.github/workflows/
deploy-backend.yml` is live against it, every ongoing config change goes through App Configuration /
Key Vault instead (§4b below). On every run that pipeline **adds or updates** the container's env vars
from those two stores and **never removes one** (verified live on 2026-11-23): a variable set here by
hand is overwritten at the next deploy only if a store entry with the same name exists, and otherwise
stays on the container unnoticed. Deleting an App Configuration key doesn't remove the env var already
on the container either: the pipeline owner removes it on purpose with `az containerapp update --name
<app> --resource-group <rg> --remove-env-vars <NAME>`.

```bash
# Build (run from the repo root)
docker build -t atw-backend:latest .

# Push to ACR
az acr login --name <acrName>
docker tag atw-backend:latest <acrName>.azurecr.io/atw-backend:latest
docker push <acrName>.azurecr.io/atw-backend:latest
```

Run it with the environment variables from §3 (Container Apps example — first deploy, bootstrapping
the super-admin):

```bash
az containerapp create \
  --name atw-backend --resource-group <rg> --environment <cae> \
  --image <acrName>.azurecr.io/atw-backend:latest \
  --target-port 8080 --ingress external \
  --env-vars DB_URL=... DB_USERNAME=... REDIS_HOST=... REDIS_PORT=6380 REDIS_SSL=true \
             CORS_ALLOWED_ORIGINS=https://<your-frontend-domain> \
             FRONTEND_BASE_URL=https://<your-frontend-domain> \
             ADMIN_BOOTSTRAP_ENABLED=true ADMIN_BOOTSTRAP_EMAIL=superadmin@anytimework.in \
  --secrets dbpass=... redispass=... jwtsecret=... bootstrappass=... \
  --env-vars DB_PASSWORD=secretref:dbpass REDIS_PASSWORD=secretref:redispass \
             JWT_SECRET=secretref:jwtsecret ADMIN_BOOTSTRAP_PASSWORD=secretref:bootstrappass
```

Generate `JWT_SECRET` once with something like `openssl rand -base64 48` and store it as a secret —
treat it like any other credential (rotating it invalidates every currently-issued access token, by
design).

### 4b. Adding/changing a setting once the pipeline manages this app (the normal path)

Pick App Configuration for a plain value, or Key Vault for a secret — never both for the same
setting, and never a Key Vault reference *inside* App Configuration (the deploy action rejects both).
Example: wiring the face-recognition service from §3 end-to-end:

```bash
# Plain values -> App Configuration, labeled "dev", one key-value per setting
az appconfig kv set --endpoint <app_config_endpoint> --auth-mode login --label dev \
  --key backend-face-auth-provider  --value python
az appconfig kv set --endpoint <app_config_endpoint> --auth-mode login --label dev \
  --key backend-face-auth-base-url --value https://face-auth-service-m2o7.onrender.com

# Secret -> Key Vault, enabled, same backend-<kebab-case> naming
az keyvault secret set --vault-name <key_vault_name> \
  --name backend-face-auth-api-key --value "<the real key>"
```

Example: wiring the three Sandbox.co.in integrations from §3 end-to-end (same pattern — provider
flag to App Configuration, secrets to Key Vault):

```bash
# Plain values -> App Configuration, labeled "dev" -- the three provider flags (none of these
# existed in this doc before; all three currently default to the stub if left unset)
az appconfig kv set --endpoint <app_config_endpoint> --auth-mode login --label dev \
  --key backend-aadhaar-kyc-provider --value sandbox
az appconfig kv set --endpoint <app_config_endpoint> --auth-mode login --label dev \
  --key backend-bank-verification-provider --value sandbox
az appconfig kv set --endpoint <app_config_endpoint> --auth-mode login --label dev \
  --key backend-gst-verification-provider --value sandbox

# Secrets -> Key Vault. Aadhaar e-KYC and GST verification deliberately share ONE Sandbox.co.in
# credential pair -- set it once and both integrations read the same two secrets (GST needs no
# command of its own here). VERIFY these two don't already exist first (they should have been added
# when Aadhaar e-KYC first shipped, but this doc never said to -- check with
# `az keyvault secret list --vault-name <key_vault_name> --query "[].name"` before assuming):
az keyvault secret set --vault-name <key_vault_name> \
  --name backend-sandbox-api-key --value "<the real Sandbox.co.in API key>"
az keyvault secret set --vault-name <key_vault_name> \
  --name backend-sandbox-api-secret --value "<the real Sandbox.co.in API secret>"

# Bank verification's Sandbox.co.in account is separately credentialed -- a different pair, never
# reused from the two commands above.
az keyvault secret set --vault-name <key_vault_name> \
  --name backend-sandbox-bank-api-key --value "<the real bank-verification API key>"
az keyvault secret set --vault-name <key_vault_name> \
  --name backend-sandbox-bank-api-secret --value "<the real bank-verification API secret>"
```

**No new Key Vault secret commands are needed for GST specifically** — it reuses
`backend-sandbox-api-key`/`backend-sandbox-api-secret` above rather than getting its own.

Nothing further to run by hand — the next push to `develop` (or a manual `workflow_dispatch`) picks
both up automatically and updates the Container App. To confirm before/without a full pipeline run,
`az containerapp show --name <app> --resource-group <rg> --query
"properties.template.containers[0].env"` lists the env vars the app actually has right now.

**The replica size (CPU and memory)** is set by the deploy workflow since step 2e (on Azure dev since 27 Dec
2026, revision 0000089), never in the Portal: `.github/workflows/deploy-backend.yml` gives the deploy
action `cpu: '0.5'` and `memory: '1.0Gi'`, which it sets with the new image on every run, so a size changed
by hand in the Portal is overwritten at the next deploy. To change it, edit those two lines through a PR,
both together (on the Consumption plan the memory is twice the vCPU). `az containerapp show --name <app>
--resource-group <rg> --query "properties.template.containers[0].resources"` shows the current size. On
Azure dev it is 0.5 vCPU and 1 GiB since revision 0000089 (0.25 vCPU and 0.5 GiB until revision 0000088).
Why it changed: "Deploying V89 and rolling back past it" (§11).

---

## 5. Health probes (for Azure)

| Probe | Path |
|---|---|
| Liveness | `GET /actuator/health/liveness` |
| Readiness | `GET /actuator/health/readiness` |
| Overall (shows db + redis when authorized) | `GET /actuator/health` |

`/actuator/health` returns `{"status":"UP"}` and is **open** (no auth) so probes work. The detailed
component view (db, redis, mail) is shown only to authenticated callers.

---

## 6. Database migrations (Flyway)

Flyway runs **automatically on startup** and applies every `src/main/resources/db/migration/V*.sql`
in order. The DB must be reachable at boot with **DDL rights**.
`spring.jpa.hibernate.ddl-auto=validate` — Hibernate only validates the schema; it never alters it.

Current migrations (V1–V16): admin identity, documents, notifications/email templates, RBAC
(permissions/roles/admin accounts), admin security hardening (OTP resend tracking, per-account
security-version for session revocation), document upload status tracking, a data-only fix to a
broken Thymeleaf attribute in the seeded password-reset email template, a rename of the admin
refresh-token/auth-token tables to `admin_refresh_token`/`admin_auth_token`, three staff
profile/KYC/bank-detail satellite tables, the seeded email template for the staff-invite flow,
refresh-token "family" tracking for reuse detection, case-insensitive-identifier enforcement on
`admin_user` (lowercase + a CHECK constraint), widening the KYC/bank-detail columns for encrypted
storage plus the `admin_staff.view_kyc` / `admin_staff.view_bank_details` permissions, an `actor_email`
snapshot column on `admin_audit_log` so deleting a staff account doesn't strip attribution from
their historical audit entries, renaming the `staff`/`roles` permission modules to
`admin_staff`/`admin_roles` (code/module columns only, in place — same permission ids, so every
existing role grant survives) to avoid a future collision with a company-side "staff"/"roles"
concept, and — the same reasoning taken one layer deeper — renaming the `role`, `permission`, and
`role_permission` tables themselves to `admin_role`/`admin_permission`/`admin_role_permission`
(plain `ALTER TABLE ... RENAME TO`, all data/ids/FK relationships preserved automatically). The
matching Java classes (`StaffService` → `AdminStaffService`, `Role` → `AdminRole`,
`Permission` → `AdminPermission`, `RoleRepository`/`PermissionRepository` → `AdminRoleRepository`/
`AdminPermissionRepository`, etc.) and permission-code literals were renamed in the same changes.
`admin_user*` and API URLs (`/api/v1/admin/staff`, `/api/v1/admin/roles`) were already unambiguous
and are unchanged.

Migrations V17–V21 added the new `masterdata` module's reference data: `state`/`city` (V17 — all 36
states/UTs seeded; `city` left empty pending a real district import rather than hand-typed), a
structured, encrypted `admin_user_address` table replacing the free-text `address_line`/`pincode`
columns dropped from `admin_user_profile` (V18), `department`/`industry`/`designation`/`skill` plus
the `designation_industry` join table and new `department.*` permission rows — `industry.*`/
`designation.*`/`skill.*` already existed in the legacy permission seed, confirmed by query before
writing the migration to avoid a duplicate-insert (V19), `skill_category` and the effective-dated,
immutable `minimum_wage_rate` table plus the `designation.skill_category_id` link (V20), and a real
784-district seed of the `city` table sourced from `igod.gov.in` data, replacing the deliberately
empty V17 table (V21).

**All pending migrations run in one transaction** (`spring.flyway.group=true`, added 24 Dec 2026). If any of them fails,
PostgreSQL rolls all of them back, so the database stays at the version the running app expects and a failed deploy
changes nothing. That is how the first payroll redesign deploy, stopped by V70's guard, left Azure dev at V66. So a
migration must never hold a statement that can't run inside a transaction: `CREATE INDEX CONCURRENTLY`, `VACUUM`, or an
`ALTER TYPE ... ADD VALUE` whose new value the same deploy uses.

**A version between two existing ones** (such as `V66_1__reset_old_payroll_rates_and_settings_to_seeds.sql`, version
66.1, added after V67 to V80 to clean Azure dev's test rates before them) runs in order on a database that hasn't
reached it. A database that already ran a later version refuses to start with `Detected resolved migration not
applied to database: 66.1`. Only local databases that ran the newer code are affected: drop and recreate them empty
(for the test database: `DROP DATABASE atw_test; CREATE DATABASE atw_test OWNER atw;`, and the next test run
migrates it). Never turn on Flyway's `outOfOrder` to get around it.

---

## 7. Validate the deployment (smoke test)

Once running, against the app's public URL `<BASE>` (replace `<challengeId>`/`<otp>`/`<token>` with
real values returned by each step — see **FRONTEND_HANDOVER.md**, the frontend entry point that links to every module's API reference):

```bash
# 1. Health
curl <BASE>/actuator/health                       # -> {"status":"UP"}

# 2. Log in as the bootstrap super-admin (password step)
curl -X POST <BASE>/api/v1/admin/auth/login -H "Content-Type: application/json" \
  -d '{"usernameOrEmail":"<ADMIN_BOOTSTRAP_EMAIL>","password":"<ADMIN_BOOTSTRAP_PASSWORD>"}'
#   -> {"success":true,"data":{"otpRequired":true,"challengeId":"..."}}
#   The OTP is emailed via whatever MAIL_PROVIDER is configured (or printed to the app log if "log").

# 3. Verify the OTP
curl -X POST <BASE>/api/v1/admin/auth/verify-otp -H "Content-Type: application/json" \
  -d '{"challengeId":"<challengeId>","otp":"<otp>"}'
#   -> {"success":true,"data":{"accessToken":"...","admin":{"mustChangePassword":true,...}}}

# 4. Confirm the forced-password-change gate is active (expect 403 MUST_CHANGE_PASSWORD)
curl <BASE>/api/v1/admin/account/my-permissions -H "Authorization: Bearer <accessToken>"

# 5. Change the bootstrap password (now usable — anyone else with the bootstrap password can't log in anymore)
curl -X POST <BASE>/api/v1/admin/account/change-password -H "Authorization: Bearer <accessToken>" \
  -H "Content-Type: application/json" \
  -d '{"currentPassword":"<ADMIN_BOOTSTRAP_PASSWORD>","newPassword":"<a-real-strong-password>"}'
```

If step 2–5 complete, Postgres connectivity, Redis connectivity (the OTP/session machinery uses
both), and the security hardening added in this handover (forced first password change,
immediate session revocation on password change) are all proven live. If `/actuator/health`
(authenticated) shows `redis: UP` and `db: UP`, that confirms both dependencies explicitly too.

**This exact sequence has been run against a real instance of this build** (locally, with a
dockerized Postgres/Redis/the app itself — see §9) and produces exactly the responses shown above.

---

## 8. Security notes (read this before your first real deploy)

- **No insecure fallback for `JWT_SECRET`, `ADMIN_PII_ENCRYPTION_KEY`, `WORKER_PII_ENCRYPTION_KEY`, or
  `COMPANY_PII_ENCRYPTION_KEY`.** Startup has a dedicated check (`StartupSecurityValidator`) that
  refuses to boot — throws and exits non-zero — if, outside the `local`/`test` Spring profiles: the
  JWT secret is missing, shorter than 32 bytes, or the publicly-committed local-dev literal; **any**
  of the three PII keys (staff, worker, or company — same four checks, run independently for each) is
  missing, not valid base64, doesn't decode to exactly 32 bytes, or is the publicly-committed
  local-dev literal; or `ADMIN_OTP_IN_RESPONSE` is left on. Same check for `ADMIN_BOOTSTRAP_PASSWORD`
  when bootstrap is enabled. **A failed deploy here means a missing/weak secret (or a test-only flag
  left on), not a bug** — fix the env var, don't work around the check.
- **`ADMIN_FIXED_OTP` is gated the same strict way, plus a profile check.** It's refused at startup
  if set under any profile other than `dev` (a static, config-known OTP is a standing 2FA bypass for
  every admin — see §3), and refused if it isn't exactly `ADMIN_OTP_LENGTH` numeric digits. When it
  *is* active, startup logs a loud warning on every boot so it's never silently forgotten about.
- **Staff KYC numbers and bank account numbers are encrypted at rest** (AES-256-GCM, a fresh random
  IV per value) and masked in every API response unless the caller holds the narrower
  `admin_staff.view_kyc` / `admin_staff.view_bank_details` permission.
- **Masterdata icon uploads (industry/designation/skill) get the same scrutiny as any other file
  upload** — PNG/JPEG/WEBP only (SVG is deliberately excluded: it can embed `<script>` and would be
  served back to a browser that opens the image URL directly), a 2MB cap, and the actual file bytes
  are checked against a magic-byte signature rather than trusting the declared `Content-Type` header.
  Gated by the same per-resource RBAC as the rest of masterdata (`industry.edit` / `designation.edit`
  / `skill.edit`), not reachable by just any authenticated caller.
- **Access tokens can be revoked before they expire.** Each admin carries a `securityVersion`; a
  password change/reset or account disable bumps it, and every authenticated request checks the
  token's version against the live value — so a stolen/leaked token stops working immediately, not
  just at its natural 15-minute expiry.
- **Refresh-token reuse is detected, not just rejected.** Replaying a token that was already rotated
  away (not merely expired) revokes every token in that session's rotation chain, not just the
  replayed one — see FRONTEND_HANDOVER.md §9.2.
- **OTP brute-force is rate-limited and the limit is actually enforced** (persists across concurrent
  attempts too) — 5 wrong codes locks the challenge; resends are cooldown- and count-limited. On top
  of that, `login`/`verify-otp`/`resend-otp`/`forgot-password`/`reset-password`/`accept-invite` now
  also have a general, Redis-backed per-IP request cap (`ADMIN_RATE_LIMIT_*`), independent of those
  per-challenge limits. **A Redis outage does not take auth down with it** — `RateLimiter.allow`
  catches `DataAccessException` and fails open (logs a warning, lets the request through) rather than
  propagating; this runs inside a `Filter`, ahead of the servlet dispatcher, so an uncaught exception
  there would have bypassed `GlobalExceptionHandler` entirely and surfaced as a raw error page on
  every login attempt during the outage. Covered by `RateLimiterRedisOutageTest` (simulated
  connection failure) alongside `RateLimiterTest` (real Redis, happy path).
- **The per-IP rate limit (and audit IP attribution) trusts exactly one proxy hop in `X-Forwarded-For`**
  (`HttpRequests.clientIp`, takes the last entry, not the first) — this assumes Azure Container
  Apps' own ingress is the only reverse proxy in front of the app. If a WAF, CDN, or Application
  Gateway is ever added in front of it, this needs to trust a different hop count or it starts
  trusting an attacker-controllable value again.
- **A caller can never grant a permission they don't themselves hold** — enforced on both role
  definition (`POST`/`PUT /api/v1/admin/roles`) and role assignment (`POST`/`PUT /api/v1/admin/staff`),
  so holding only `admin_staff.edit` or only `admin_roles.edit` can't be used to self-escalate via a custom role.
  Super-admins are exempt (they already hold everything implicitly).
- **`admin_user.email`/`username` are enforced lowercase** (normalized on write, plus a DB CHECK
  constraint) so a case-only duplicate (`Riya@x.com` vs `riya@x.com`) can't slip past the
  case-insensitive login lookup and the case-insensitive pre-create uniqueness check.
- **CSRF is disabled** — this is a stateless, bearer-token JSON API with no cookie-based session, so
  CSRF doesn't apply the way it would to a cookie-authenticated app. Don't add cookie-based auth
  without reintroducing CSRF protection.
- **Keep `ADMIN_BOOTSTRAP_ENABLED` off (the default) once a super-admin exists.** It's a no-op by then
  anyway (bootstrap only fires when the `admin_user` table is empty), but there's no reason to leave
  it on.

---

## 9. Run the full stack locally in Docker (recommended before a real handover/demo)

`compose.yaml` has a `full-stack` profile that runs Postgres, Redis, Azurite, **and the app itself**
all in containers — a self-contained environment that mirrors the Azure topology (containerized app +
managed Postgres/Redis) and deliberately does **not** set `SPRING_PROFILES_ACTIVE=local`, so it
exercises the exact same startup checks a real deployment would.

```bash
docker compose --profile full-stack up --build -d
# wait ~20-30s for the app to finish starting, then:
curl http://localhost:8081/actuator/health
# run the §7 smoke test against http://localhost:8081 instead of <BASE>

docker compose --profile full-stack down -v   # stop and wipe everything when done
```

(Ports are offset — app on `8081`, Postgres on `5433`, Redis on `6380` — so this doesn't collide with
anything you might already have running natively on the default ports.)

**Local troubleshooting note:** if `docker compose ... up` hangs or fails to pull images with DNS/
connection errors, and you're on a machine running **Cloudflare WARP** (or a similar VPN client), it
can block WSL2's outbound networking even after you "disconnect" it in the app — the underlying
Windows service needs to be fully stopped (`Stop-Service CloudflareWARP` as Administrator), and
sometimes a full reboot is needed to clear stale network state afterward. This is a local-machine
quirk, unrelated to the app or to how Azure's build pipeline will behave.

---

## 10. Notes / caveats

- **Java 25 is relatively new** — ensure the Temurin 25 base images are pullable in your registry/
  environment.
- No HTTPS/TLS termination is handled by the app; terminate TLS at the Azure ingress.
- **Business-date calculations (e.g. minimum-wage effective-dating) use `Asia/Kolkata` explicitly**
  (`ClockConfig`), independent of the container host's or JVM's default timezone — no `TZ` env var is
  needed for "today" to resolve correctly against Indian statutory dates. The background jobs' timers
  (§11) name the same zone, so they also run at India times without a `TZ` setting.
- See **FRONTEND_HANDOVER.md** (the frontend entry point: every error code, and links to each module's endpoint reference) and
  **postman/** for ready-to-import Postman collections, split by module (Auth & Account, RBAC &
  Staff, Masterdata, Health, Worker, Worker-KYC, Worker-FaceAuth, Company, Vacancy, Attendance, and
  Payroll) rather than bundled into one file — both are kept current as the API evolves. The Company
  collection (`ATW-Company.postman_collection.json`) is new alongside GST verification; the Vacancy
  collection (`ATW-Vacancy.postman_collection.json`) is also already in `postman/`; the Attendance
  (`ATW-Attendance.postman_collection.json`) and Payroll (`ATW-Payroll.postman_collection.json`)
  collections are new this round, with full endpoint detail in `docs/vacancy-api.md`,
  `docs/attendance-api.md`, and `docs/payroll-api.md` respectively. The frontend dev has already
  integrated against Auth & Account and RBAC & Staff; keep the pre-rename `staff.*`/`roles.*`
  permission codes in mind as a real, not just theoretical, compatibility concern if either of those
  is ever touched again.

---

## 11. Background jobs

Since 24 Dec 2026 (payroll redesign step 1h-4, migration V81) the app runs three more timers by
itself, besides the older document upload clean-up (`DOC_RECONCILE_*`, §3), which `JOBS_ENABLED`
doesn't touch. Nothing needs setting up for them: they start with the app. Each job runs on **one
app copy at a time**, however many copies Azure runs: before a run, a copy claims a lease on the
job's row in the `scheduled_job` table, and the other copies skip that run. All times are **India
time (IST)**, whatever the container's own zone. V81 adds two tables (`scheduled_job`,
`event_publication_dead_letter`), which the old app version still running during a deploy ignores,
and one Payroll Setting row (Billing day), which it does not: until the new version takes the traffic,
the old version's Payroll Settings screens answer 500 (see "Rolling back past V81" below).

Since payroll redesign step 1i (migration V82) the nightly job has a fourth step, the **Salary
release**, and a new background listener releases a leaver's Salary pay ("The Salary release and the
release at exit" below). V82 can't be rolled back without a database restore ("Deploying V82 and
rolling back past it" below).

Since payroll redesign step 2a-2 (migration V84) the nightly job has a fifth step, the **month-net
re-check** ("The month-net check" below), and billing day never approves a correction request (an
admin's request to change a day already credited to payroll, which waits for a second admin). V84
only adds columns, CHECKs and indexes, so the previous version keeps working while the revisions
switch over, and the V83 image starts on it after a rollback; but that image can't read a correction
request or the two new anomaly types, so check for them first ("Deploying V84 and rolling back past
it" below).

Since payroll redesign step 2a-3 (migration V85; on Azure dev since 26 Dec 2026) the
nightly job has a sixth and last step, the **late-notice arrears**, and a new background listener
(`payroll.late-notice-arrears`) posts a late government notice's arrears right after the notice is
saved ("Late-notice arrears" below). V85 only adds columns, CHECKs, a unique key, a unique index and
a table, and widens one column, so the previous version keeps working while the revisions switch
over; but the V84 image can't read posted arrears or the new anomaly type, so check for them first
("Deploying V85 and rolling back past it" below).

Since payroll redesign step 2b (migration V86; built and tested 26 Dec 2026, on Azure dev since 26 Dec 2026, revision 0000085)
the payroll walk (the nightly job's step 3) also checks each Salary month's **Fixed month-end
adjustment** when it walks the month's last employed day, and a new background listener
(`attendance.salary-month-changed`) checks a month again after an approved correction or an Earned
Leave draw for one of its past days ("The Fixed month-end adjustment" below). With the Payroll
Setting Month days on Calendar (the default, and production's setting until the CA answers) it posts
nothing and refuses nothing. V86 only adds a credit type, a nullable column, CHECKs and unique
indexes, so the previous version keeps working while the revisions switch over; but the V85 image
can't read a posted adjustment, so check for them first ("Deploying V86 and rolling back past it"
below).

Since payroll redesign step 2d (migrations V87 and V88; built and tested 26 Dec 2026 (V87, V88), on Azure dev since 27 Dec 2026, revision 0000087)
the app runs a fourth timer, the **change-notice reminders** (last row below), and three new background
listeners (`payroll.change-notice.saved`, `payroll.change-notice.withdrawn` and
`payroll.change-notice.minimum-wage`) email the owners of the companies a statutory change, a Payroll
Setting change or a minimum wage touches, right after it is saved or withdrawn ("Change notices to
companies" below); the timer and the listeners run only while the change-notice switch
`ATW_CHANGE_NOTICES_ENABLED` is on (the default, §3). A new minimum wage now starts tomorrow or later,
unless a Super Admin saves it as a late government notice. V87 and V88 only add columns, CHECKs, two
tables and an email template, and change no data, so the previous version keeps working while the
revisions switch over, and the V86 image starts on them after a rollback ("Deploying V87/V88 and rolling
back past them" below).

Since payroll redesign step 2e (migration V89; on Azure dev since 27 Dec 2026, revision 0000089) there
is no new timer or listener, but 2d's change notices also tell companies about a Super Admin's **pay terms
change of running vacancies** (a move to a newer Pay Structure version, or a lock break): the listeners
`payroll.change-notice.saved` and `payroll.change-notice.withdrawn` email the owners when such a change is
saved or cancelled, and the reminder job (last row below) reminds them ("Pay terms changes of running
vacancies" below). V89 only adds two tables and a nullable column, and widens one CHECK; it changes no
data, so the previous version keeps working while the revisions switch over. But the V88 image can't read
a notice, or deliver a change-notice event, about a step 2e change, so roll forward rather than back once
one is saved ("Deploying V89 and rolling back past it" below). The same deploy made each replica bigger
(0.5 vCPU and 1.0 GiB since revision 0000089, set by the deploy workflow, §4b).

| Job (`job_name`) | When (default) | What it does |
|---|---|---|
| `attendance.forgotten-checkouts` | 5 past every hour | Flags every open day (checked in, never checked out) whose check-out has closed, or whose assignment has ended, as a forgotten check-out: the check-out is pre-filled (normally at the shift end) and the day waits in the approvals queue. Example: a 09:00–18:00 shift with the 4-hour cut-off is flagged by the 22:05 run. |
| `attendance.nightly` | 01:00. The 02:00–06:00 ticks run it only after a night that failed or found no app copy running | Six steps, in this order: (1) leave applications nobody answered, dated yesterday or earlier, become silently approved; (2) on billing day, the billing-day approvals (next row); (3) the payroll walk, the same as the admin's "Retry now" button (`POST /api/v1/admin/payroll/credits/sweep`): missed days and absences, Salary week-offs, a leaver's Salary pay released at exit, trials, crediting what is left, settling, and *(since step 2b, V86; built and tested 26 Dec 2026, on Azure dev since 26 Dec 2026, revision 0000085)* each Salary month's Fixed month-end adjustment, checked when the walk reaches the month's last employed day ("The Fixed month-end adjustment" below); (4) *(since step 1i, V82)* the Salary release: from billing day on, last month is released (its earnings closed and its Salary pay turned from Pending to Released) for every company that hasn't released it, and so is any older month still holding Pending pay (details below); (5) *(since step 2a-2, V84)* the month-net re-check: every open `MONTH_NET_NEGATIVE` anomaly, and every worker-month with a credit created or changed (a trial's release) in the last 2 days, is checked again, so a worker's payroll month whose net pay is below zero is flagged and one back at zero or more is resolved ("The month-net check" below); (6) *(since step 2a-3, V85; on Azure dev since 26 Dec 2026)* the late-notice arrears: a pass for every live late notice payroll hasn't finished with, last so a long run never delays the Salary release ("Late-notice arrears" below). **Each step runs even when an earlier one fails** (since step 1i): the failed step shows as `<step>: failed (<message>)` in the summary and logs its error, and the night is then saved as `FAILED`, so the 02:00–06:00 ticks run all six steps again (every step is safe to repeat). It never fully closes a payroll month. |
| `attendance.billing-day-approvals` | Inside the nightly job, once a month: the first night on or after Billing day (a Payroll Setting, 5 by default) | Approves every attendance request still pending on a day before the 1st of the current month, except correction requests (end of this row), saved as `SYSTEM_APPROVED` ("System" as the decider). A missed night is caught up the next night. If any request fails unexpectedly, the month is not marked done: the next night approves the ones still pending, until none fails. Requests that keep failing until the month ends are approved on the next month's billing day (a month late, not lost). A request that could no longer be approved (decided meanwhile, or its day already credited) is skipped, which is not a failure. Correction requests (subject `CORRECTION`, since step 2a-2, V84) are never on its list, and the database refuses a system approval of one (`chk_attendance_approval_correction_not_system`): they wait for a second admin and show as overdue in the approvals queue. |
| `outbox.maintenance` | Every 15 minutes | Looks after the `event_publication` table (the "outbox": every event the app handles after a save, such as a day's credit, an email or a KYC result). It marks an event still unfinished 1 hour after it was sent or last retried as failed, retries failed events (15 minutes after the first try, then 30 minutes, 1 hour, 2 hours, then every 4 hours; at most 100 per run), moves an event that failed 8 times to `event_publication_dead_letter`, and deletes finished events older than 7 days. Details: "How the outbox job works" below. |
| `payroll.change-notice-reminders` | 09:00 every day *(since step 2d, V87/V88; built and tested 26 Dec 2026 (V87, V88), on Azure dev since 27 Dec 2026, revision 0000087)* | Sends the reminders of payroll changes that start soon. A statutory change, Payroll Setting change or minimum wage that starts in the next 3 days (`ATW_CHANGE_NOTICE_REMINDER_DAYS`), and whose own notice went out when it was saved, gets one `REMINDER` notice: the job works out again which companies the change touches that day and emails each one's owner once. None for a late government notice, a change saved inside those 3 days (it was just announced) or a change withdrawn meanwhile. *(Since step 2e, V89; on Azure dev since 27 Dec 2026, revision 0000089)* a Super Admin's pay terms change of running vacancies (a move or a lock break) gets its reminder the same way ("Pay terms changes of running vacancies" below). A missed day is caught up the next day while the change is still ahead, and so is a reminder that failed for a company; each run first closes the reminders left unfinished whose change has started (`Closed: the change started before the reminder finished.`). Its summary reads, for example, `2 change(s) due a reminder: 2 reminded (5 email(s) queued), 0 skipped, 0 failed; 0 unfinished reminder(s) closed because their change has started`. It runs only while both `JOBS_ENABLED` and `ATW_CHANGE_NOTICES_ENABLED` are on. Settings: `JOB_CHANGE_NOTICE_REMINDERS_CRON`, `ATW_CHANGE_NOTICE_REMINDER_DAYS` and `ATW_CHANGE_NOTICES_ENABLED` (§3). Details: "Change notices to companies" below. |

Before 24 Dec, a failed event was retried only when the app restarted. That restart resend is now
off (`EVENTS_REPUBLISH_ON_RESTART`, §3): the outbox job retries instead. So an event that was being
handled during a deploy is retried up to about 75 minutes later (the 1-hour limit plus one
15-minute tick), not at the restart.

### The Salary release and the release at exit (since step 1i, V82)

Two things release Salary pay without an admin (plan `docs/payroll-redesign-plan.md` §18 AR-8 and
AR-10). Daily, Hourly and Piece rate pay needs neither: it is Released the moment it is credited.
"Released" means officially credited; since wallet v1 (`docs/wallet-api.md`) it is what the worker can
withdraw, and money moves only when a withdrawal is paid.

- **The nightly job's fourth step, "Salary release".** It reads Billing day (the value in force
  today). Once today is billing day or later, last month is due; before that, the month before it.
  It then releases, each in its own transaction and with the System recorded as who released it,
  every company with credits in the due month whose month isn't released yet, and every company-month
  up to the due month that still holds Pending pay (for example one that failed the night before). A
  company-month that fails is logged and tried again the next night; it doesn't fail the night. The
  step has no `scheduled_job` row of its own (it works out what is due from the data every night), and
  it never fully closes a month: that stays an admin action, allowed from billing day. Its part of the
  night's summary is one of:
  - `Salary release: nothing to release (months up to November 2026 are released).`
  - `Salary release: released 3 company-month(s) up to November 2026 (42 credit(s)), 0 failed.`
  - `Salary release: released 2 company-month(s) up to November 2026 (30 credit(s)), 1 failed, see the log; retried at the next run.`
  - `Salary release: skipped, no Billing day setting in force.`
- **The release at exit.** When a Salary assignment ends, the listener
  `attendance.release-pay-at-exit` releases that assignment's Pending pay a few seconds later,
  through the outbox like a day's credit; if it fails, the outbox job retries it like any other event
  (below). The nightly walk does the same for every Salary assignment that ended, or whose vacancy's
  end date has passed, so a missed event is caught the next night. **The listener id is a stored
  contract:** every row in `event_publication` and `event_publication_dead_letter` keeps it in
  `listener_id`, so renaming the listener later needs a migration that renames the stored rows too.

The log lines (INFO unless marked):

```
Released 2026-11 for company <company id>: 42 credit(s) (automatic)
Released 2026-12 for company <company id>: 186 credit(s) (manual by admin <admin id>)
Released 3 Pending credit(s) of assignment <assignment id> at the worker's exit (the assignment ended)
Released 2 Pending credit(s) of assignment <assignment id> at the worker's exit (the vacancy ended on 2026-12-20)
```

Lines that need a person:

- **WARN** `Month 2026-11 of company <id> was already EARNINGS_CLOSED but still had 2 Pending
  credit(s); released them now (they should have started Released).` This should never happen: a
  credit paid in a released month must start Released. The pay is safe (it was released at that
  moment), but tell the developers, because it means a bug in how credits start.
- **WARN** `Salary release of 2026-11 failed for company <id>: <message>` (a business rule), or the
  same line at **ERROR** with the stack trace (anything else). That company-month is tried again the
  next night; fix the cause if it repeats.
- **WARN** `Salary release skipped: No value for the payroll setting BILLING_DAY ...`: no Billing day
  is in force, so nothing is released automatically until one is (Payroll Settings screen).
- **WARN** `Couldn't release the pay of assignment <id> at its exit: <message>`, or **ERROR**
  `Couldn't release the pay of assignment <id> at its exit; the publication stays incomplete`: the
  outbox job retries it, and the next nightly walk releases the pay anyway.

**A Log Analytics check** for all of these (the app's console logs, table
`ContainerAppConsoleLogs_CL`; replace `<app>` with the container app's name). From Windows PowerShell
5.1, keep every string in the query in single quotes, because PowerShell strips double quotes from
arguments to `az`:

```kusto
ContainerAppConsoleLogs_CL
| where TimeGenerated > ago(2d)
| where RevisionName_s startswith '<app>'
| where Log_s contains 'Salary release' or Log_s contains 'should have started Released'
     or Log_s contains 'Pending credit(s) of assignment' or Log_s contains 'release the pay of assignment'
| project TimeGenerated, RevisionName_s, Log_s
| order by TimeGenerated desc
```

Run it in the Azure Portal's Logs view of the workspace (reading logs only; change nothing there), or
with `az monitor log-analytics query -w <workspace id> --analytics-query $q -o table`, where `$q`
holds the query. The night's summary (the `Job attendance.nightly finished` line) contains
`Salary release`, so the query shows every night's result too.

### The month-net check (since step 2a-2, V84)

A worker's payable net for a payroll month is the sum of the net of their Pending and Released
credits paid in that month, across companies. It can fall below zero, for example after an approved
attendance correction takes pay back (a `CORRECTION` credit with a negative net). The app then raises
one `MONTH_NET_NEGATIVE` anomaly for that worker and month (at most one open per worker and month: a
unique index guards it). It resolves by itself, with no admin, once the month's net is back at zero
or more; an admin can't resolve it by hand (the screen gets a 422).

Each posting checks the months it changes: crediting a day, releasing a trial, posting a correction.
Two postings at the same moment can leave that check out of date, so the nightly job's fifth step
checks again every open `MONTH_NET_NEGATIVE` anomaly and every worker-month with a credit created or
changed (a trial's release) in the last 2 days, found through V84's `idx_payroll_credit_updated_at`. Its part of the night's summary reads, for example, `Month net: 12 worker-month(s)
checked, 0 raised, 0 resolved.`, and it logs `Month-net re-check: 12 worker-month(s) checked, 0
raised, 0 resolved` at INFO. A failure shows as `Month net: failed (<message>)`, like any step. It
has no row of its own in `scheduled_job`: it is part of `attendance.nightly`.

Step 2a-2 also adds the `RELEASE_SHORTFALL` anomaly: when releasing an unpaid trial's credits
couldn't take part of their lines' amounts off a month's running totals (they stay at zero), the app
raises it on the first credit released into that month, naming the components and amounts. An admin
checks that month's PF/ESIC figures and resolves it by hand. A shortfall on the wages alone raises
nothing; it is only in the WARN log ("could not take ... off the running totals").

### Late-notice arrears (since step 2a-3, V85)

*On Azure dev since 26 Dec 2026 (V85).*

A late government notice is a statutory change that a Super Admin saves with "late notice" for a
date that has already started (for example Employee ESIC 0.75% → 1.00% from 1 April, saved on 20
May). When it only changes rates, payroll gives every credit already made for its dates one arrears
correction: a `CORRECTION` credit with an `ARREARS` statutory line (base 0; the amount is the saved
base × the rate difference), under one `payroll_correction` header per notice, assignment and day
(`source = 'LATE_NOTICE'`), paid in the first month that isn't released. A notice that changes more
than rates gets none (`NOT_AUTOMATIC`: staff settle it by hand), and a credit whose line payroll
can't work out exactly raises an `ARREARS_NOT_AUTOMATIC` anomaly (at most once per notice and
credit, resolved or not). `payroll_late_notice_arrears` has one row per notice payroll has looked
at: `PENDING`, `DONE` or `NOT_AUTOMATIC`, with `last_run_at`, `completed_at` and `last_summary`.
Admins see it on `GET /api/v1/admin/payroll/late-notices`.

Two things run a notice's pass, and nobody has to press anything:

1. **Right after the save:** the background listener `payroll.late-notice-arrears` (after the save
   commits, tracked in `event_publication` like the day credits) runs one pass. It logs, at INFO,
   `Late notice <id> arrears pass after its save: PENDING (42 day(s) posted, 42 credit(s), 0 line(s)
   not automatic, 0 failed)`.
2. **Every night:** the nightly job's sixth and last step, `Arrears`, runs a pass for every live late
   notice with no row yet or still `PENDING`, oldest saved first. Its part of the night's summary
   reads `Arrears: no late notice waiting`, or for example `Arrears: 1 notice(s): 0 day(s) posted, 0
   line(s) not automatic, 0 day(s) failed` (plus `, 1 notice(s) failed` when a whole pass failed). It
   has no row of its own in `scheduled_job`.

**The settle time** (`ATW_LATE_NOTICE_SETTLE_TIME`, 10 minutes, §3): only a pass that starts at
least this long after the save may mark a notice `DONE`. So the pass right after the save posts the
arrears but leaves a rate notice `PENDING` (its `last_summary` ends `The next nightly run checks once
more for days credited while the notice was being saved.`), and the next nightly run finishes it.
That catches a day credited at the very moment of the save. A notice that needs no credit read (a new
category, only names, more than rates) finishes at once.

**Each day is its own short transaction,** under the assignment's lock. A posted day logs, at INFO,
`Late notice <id> arrears <header id> posted for assignment <id> on <date>: 1 correction credit(s),
worker statutory change 1.250000, company statutory change 0.000000, 0 line(s) not automatic`. A day
that fails logs `Late notice <id> arrears for assignment <id> on <date> weren't posted: <reason>` at
WARN, is counted as failed, and leaves the notice `PENDING`, so the next night runs it again; days
already posted are skipped (the unique key `uq_payroll_correction_late_notice_day`). A failed day
never fails the night: the step's text counts it (`1 day(s) failed`) and the night is saved as `SUCCEEDED`,
so the 02:00–06:00 ticks don't repeat it; the next night does.

**When a whole pass fails** (the notice can't be read, its row can't be written): after the save,
the listener logs WARN `Couldn't run the arrears pass of late notice <id>: <message>` (a business
failure) or ERROR `Couldn't run the arrears pass of late notice <id>; the publication stays
incomplete`, and its `event_publication` row is retried by the outbox job; the nightly step runs the
notice anyway. At night, a failing notice logs ERROR `The arrears pass of late notice <id> failed;
the next night runs it again`, counts in `notice(s) failed`, and the other notices still run.

**A credit payroll can't explain is not a failure.** A credit whose snapshot (or its latest
correction's) can't be read or names no statutory versions, names a version that doesn't exist, or
has lines of the notice's rows but no version of the category is flagged `ARREARS_NOT_AUTOMATIC`
(once per notice) for staff to settle by hand, and the notice still finishes. The ERROR line is one
of `Credit <id> has a snapshot that can't be read, so it can't be corrected`, `Credit <id> has a
snapshot without its statutory versions, so it gets no arrears`, a `Correction credit <id> has …`
text (its latest correction's snapshot), or `Credit <id> was priced under statutory version <id>,
which doesn't exist, so it gets no arrears for late notice <id>`; lines with no version of the
category log nothing. A credit with any line that isn't plain base × rate gets no arrears on
any row and the same flag.

**Stored contract:** the listener id `payroll.late-notice-arrears` is saved in
`event_publication.listener_id`, and the event's class name
(`in.anytimework.atwbackend.payroll.statutory.application.StatutoryLateNoticeSavedEvent`) in
`event_type`. Never rename either without migrating the stored rows, or the events still outstanding
are orphaned.

**Load** (from reading the code; not measured): the pass right after the save runs on one of the 4
background threads (`spring.task.execution.pool.core-size`), so while a long pass runs, day credits
and emails share the other 3. Each day holds one database connection at a time.

**Where each notice stands:**

```sql
SELECT statutory_category_version_id, status, last_run_at, completed_at, last_summary, not_automatic_reason
  FROM payroll_late_notice_arrears ORDER BY created_at DESC;
```

A late notice saved but not yet looked at has no row (the admin list shows it as `NOT_STARTED`). A
Log Analytics check, as for the Salary release above:

```kusto
ContainerAppConsoleLogs_CL
| where TimeGenerated > ago(2d)
| where RevisionName_s startswith '<app>'
| where Log_s contains 'Late notice' or Log_s contains 'late notice' or Log_s contains 'Arrears:'
| project TimeGenerated, RevisionName_s, Log_s
| order by TimeGenerated desc
```

### The Fixed month-end adjustment (since step 2b, V86)

*Built and tested 26 Dec 2026 (V86), on Azure dev since 26 Dec 2026, revision 0000085.*

The Payroll Setting **Month days** (`MONTH_DAYS`) is Calendar (the default) or Fixed with a number of
days N (for example 26). Every Salary day credit is worked out on the calendar days, salary ÷ days in
the month, so an unpaid absence (a day with no credit) costs that much. In Fixed mode an unpaid
absence must cost salary ÷ N instead, so at the month's end payroll posts the difference as one
`MONTH_END_ADJUSTMENT` credit per Salary assignment and work month (plan
`docs/payroll-redesign-plan.md` §18 AU). Example 4: ₹20,000, a 31-day month, 2 unpaid absences,
Fixed 26: the Salary day credits pay ₹18,709.68, the month should pay ₹18,461.54, so the adjustment
is −248.138958. A later change to the month (a correction, an Earned Leave draw, a day credited late)
posts a new row for the difference only, numbered 2, 3, … in `adjustment_seq`; a posted row is never
edited. For now the adjustment carries no PF, ESIC, Bonus or EL and no deductions (its net is its
gross), until the CA confirms how statutory treats it. That is why **production stays on Calendar**:
a process rule, as no config switch enforces it. The Payroll Settings preview says so when Month days
is changed to Fixed.

**In Calendar mode nothing happens.** With nothing posted for the month, payroll answers "no change"
before it reads anything or runs any check, so step 2b can never refuse or block anything in
Calendar mode. Only a month that already holds an adjustment gets a row that reverses it: that
needs the month's own Month days to read Calendar after the adjustment was posted, which only a
missing setting can cause (Month days changes only from a coming 1st, and earlier dates keep their
value). Scheduling Calendar again later reverses nothing.

Four things check a month, and nobody has to press anything. Each check works the month out from
scratch and posts only the difference from what the month's earlier adjustments posted, so a repeat
posts nothing. A month is checked only once the shift of its last employed day has ended.

1. **The payroll walk** (the nightly job's step 3, and "Retry now"): right after it walks a Salary
   month's last employed day (the month's end, or the leaving day or the vacancy's end date when that
   comes first), in both of its passes (trigger `WALK`, or `CHECK` in the pass from day 1 before an
   assignment is settled). The night's summary doesn't count adjustments: `credit(s) created` counts
   day credits only.
2. **An approved attendance correction** of a day of a Salary assignment: the approval publishes
   `SalaryMonthChangedEvent` (cause `CORRECTION`) for that day's month, and the listener
   `attendance.salary-month-changed` checks it after the commit, tracked in `event_publication` like
   a day's credit. A settled assignment is never walked again, so for its months only these events
   (2 to 4) check.
3. **An Earned Leave draw for a past day** (a leave approved, normally silently by the nightly job,
   after its date): the same event, cause `EL_DRAW`. A draw made in advance sends nothing; the walk
   checks the month later anyway.
4. **A day of an ended month credited late by its own event** (a late approval, or a day a correction
   newly made payable): the day listener `attendance.credit-final-day` checks the month after
   crediting the day (trigger `DAY_CREDITED`), also when the day was already credited, so a resent
   event checks too.

Each check is one short READ COMMITTED transaction for one assignment and month, under the
assignment's payroll lock. A posted adjustment logs, at INFO, `Posted the month-end adjustment of
assignment <id> for 2026-10 (WALK): -248.138958 (credit <id>, number 1, PENDING in 2026-10)`: the
amount, the credit, its number in the month, its money state and the month it is paid in. A check
that changes nothing logs only at DEBUG.

**Its money state and month** follow the correction rule: it is paid in its work month while that
isn't released, else in the first later month that isn't. It is `HELD` when one of the month's Salary
day credits is held (an undecided unpaid trial; it is released or forfeited with them), else
`PENDING`, or `RELEASED` at once (`EXIT`) when the worker's exit already covers its date. A negative
`RELEASED` one counts as "to recover" on the pay slip only when some of its month's Salary day pay was
released before it (a leaver's adjustment posted after the exit, or a difference posted after its
month's release); since wallet v1 it lowers what the worker can withdraw (`docs/wallet-api.md`).

**When a check refuses,** nothing is saved. Two refusals exist, and both should never happen in
practice:

- **The safety check:** a day attendance counts as an unpaid absence still has a Salary day that
  pays. The message is `The month-end adjustment for October 2026 can't be worked out: attendance
  says 14 Oct 2026 was an unpaid absence, but payroll still pays a Salary day for it. Correct the day
  first.` (several dates: `… were unpaid absences, but payroll still pays a Salary day for them. …`),
  with the ERROR line `Refused the month-end adjustment of assignment <id> for 2026-10: attendance
  counts [2026-10-14] as unpaid absences, but their Salary days still pay`.
- **An unusable saved credit:** the Salary day credit the salary and Month days are read from (or the
  month's first adjustment) saved no usable salary or Month days: `The month-end adjustment for
  October 2026 can't be worked out: the Salary day credit of 31-Oct-2026 didn't save a usable salary or
  Month days. Nothing was posted.`, with an ERROR line such as `Salary day credit <id> has a snapshot
  that can't be read, so the month-end adjustment of 2026-10 can't be worked out`.

On the walk, a refusal stops that assignment's walk at the month's last employed day: it counts in
the night's `with a problem`, logs WARN `Payroll sweep stopped for assignment <id>: <message>`, shows
in "Retry now"'s `problems[]`, and the settled mark stays before that day, so every walk tries again
until the day is corrected. On an event, the listener logs WARN `Couldn't check the month-end
adjustment of assignment <id> for 2026-10 (CORRECTION): <message>` (anything unexpected: ERROR `…
(CORRECTION); the publication stays incomplete`) and rethrows, so the outbox job retries it and,
after 8 tries, moves it to `event_publication_dead_letter` ("Dead-lettered events" below). The day
listener's two failure lines now read `Couldn't credit attendance <id> on <date> for assignment <id>,
or check its month: <message>` (WARN) and `…, or check its month; the publication stays incomplete`
(ERROR).

**Stored contracts:** the listener id `attendance.salary-month-changed` is saved in
`event_publication.listener_id`, and the event's class name
(`in.anytimework.atwbackend.attendance.application.SalaryMonthChangedEvent`) in `event_type`. Never
rename either without migrating the stored rows, or the events still outstanding are orphaned.

**Load** (from reading the code; not measured): one check per Salary assignment and month end the
walk passes, one per correction or past-day EL draw on a Salary assignment, and one per day credited
by its event on a Salary assignment (answered at once, with no transaction, while the day's month
hasn't ended). In Calendar mode a check is one lock and one read of the month's credits.

**The adjustments posted so far:**

```sql
SELECT id, vacancy_application_id, credit_date, adjustment_seq, gross_amount, status, release_kind,
       payroll_month, created_at
  FROM payroll_credit WHERE credit_type = 'MONTH_END_ADJUSTMENT' ORDER BY created_at DESC;
```

The credit detail screen (`GET /api/v1/admin/payroll/credits/{id}`) shows how each amount was worked
out (its `monthEndAdjustment` block). A Log Analytics check, as for the Salary release above:

```kusto
ContainerAppConsoleLogs_CL
| where TimeGenerated > ago(2d)
| where RevisionName_s startswith '<app>'
| where Log_s contains 'month-end adjustment'
| project TimeGenerated, RevisionName_s, Log_s
| order by TimeGenerated desc
```

**Step 2b's build record** (the rules: `docs/payroll-redesign-plan.md` §18 AU):

- **Status:** built and tested 26 Dec 2026 (V86), on Azure dev since 26 Dec 2026, revision 0000085.
- **What it adds:** the credit type `MONTH_END_ADJUSTMENT` with exactly one earning line of the kind
  `MONTH_END_ADJUSTMENT` (no component, Pay Rate Breakup, to the wallet, either sign, never zero); the
  four checks above; the `MONTH_END_ADJUSTMENT` filter on the credits list and the credit detail's
  `monthEndAdjustment` block (16 fields); a "Month-end adjustment (Oct 2026)" row on the pay slip and
  one "Month-end adjustment" row per worker on the salary sheet; and the new text of the Payroll
  Settings preview for Fixed: "Fixed adds a month-end adjustment line to each Salary worker's month.
  Until the CA confirms how statutory treats it, the line carries no PF, ESIC, Bonus or EL, so keep
  Calendar in production." No new endpoint (still 273 operations), no new permission, no new env var.
- **New classes:** payroll's `MonthEndAdjuster` (the posting), `MonthEndAdjustmentCalculator`,
  `MonthEndAdjustmentSnapshot` and `MonthEndAdjustmentView` (`payroll/credit/application`); the
  lookup types `MonthEndAdjustmentResult`, `MonthEndAdjustmentTrigger`, `SalaryMonthFacts` and
  `SalaryMonthFactsSource` (`payroll/application/lookup`); attendance's `SalaryMonthPoster`,
  `SalaryMonthDays`, `SalaryMonthChangedEvent` and `SalaryMonthChangedListener`
  (`attendance/application`). 33 existing main files changed (among them the walk, the day creditor,
  corrections, leave, the credit entity and its repositories, the reports and the settings note).
- **Migration:** `V86__payroll_month_end_adjustment.sql` ("Deploying V86 and rolling back past it"
  below). The next free migration number is **V87**.
- **Tests:** 12 new test classes. Unit: `MonthEndAdjustmentCalculatorTest` (24),
  `SalaryMonthDaysTest` (19), `PayrollCreditMonthEndAdjustmentTest` (30),
  `PayrollCreditEarningMonthEndAdjustmentTest` (8), `PayrollCreditViewTest` (8),
  `MonthEndAdjustmentSnapshotTest` (7). Integration: `MonthEndAdjustmentMigrationIntegrationTest` (7),
  `MonthEndAdjustmentWalkIntegrationTest` (9), `MonthEndAdjustmentMoneyStateIntegrationTest` (4),
  `MonthEndAdjustmentEventsIntegrationTest` (5), `MonthEndAdjustmentExclusionsIntegrationTest` (5),
  `MonthEndAdjustmentReportsIntegrationTest` (5). Plus the helper `MonthEndWalkFixture`, and 7
  existing test classes updated for the new constructors and texts. The full suite, **3,803 tests in
  234 classes, passes** (run in two halves on 26 Dec; 1 test skipped as before; the 2 `RateLimiterTest`
  tests failed only while local Redis was down and passed on a rerun with Redis up).
- **Four decisions made after the build spec** (plan §18 AU-16 to AU-18):
  1. The owner moved all of rule P's month-end rounding to step 2c (26 Dec, AU-16): the lines to the paisa
     with the leftover on the Balance of Pay Rate line, the statutory rows by their own rule, and the
     net up to the rupee as its own line. So 2b changes no rounding, and every month figure keeps the
     interim rule (3 decimals half up, then up to the paisa).
  2. Calendar mode is inert (AU-17): with nothing posted for the month, payroll answers "no change"
     before it reads the facts or runs any check.
  3. A negative `RELEASED` adjustment is "to recover" only when some of its month's Salary day pay was
     released before it (AU-18). One released in the same batch as the month's Salary days (the month's
     release, an exit that releases a Pending month, a trial's release) was netted there.
  4. "No change" is the answer for Calendar with nothing posted; "not applicable" means the month has
     no Salary day credit that isn't forfeited.
- **Known limits:**
  - No PF, ESIC, Bonus or EL on the adjustment, and it isn't in the ECR/ESIC wages (interim, until the
    CA answers plan §17 item 38), which is why production stays on Calendar; nothing but this rule
    keeps it there.
  - A floor month (every working day an unpaid absence in Fixed mode) can take back the whole wallet
    pay while the statutory already withheld on the paid days isn't given back, so the month's net
    goes below zero and raises `MONTH_NET_NEGATIVE` (never `NEGATIVE_NET`). The detail's
    `floorApplied` can also say true by a few millionths when the formula's own "never below 0" was
    the cause.
  - A month released before the walk covers its end gets its line in the next month (the money is
    right, a month late): a manual release between 00:00 and the walk on the 1st, a night shift ending
    after the walk, or a walk failing or refused on billing day. Press "Retry now" before a manual
    release on the 1st or 2nd.
  - The pay slip shows −248.13 where the plan's Example 4 says −248.14 (the interim rule rounds a
    negative figure toward zero), and its rows can miss the gross by a paisa, until step 2c.
  - Rolling back to the V85 image works only until the first adjustment exists.
  - Until step 2f a skipped festival counts as an unpaid absence, so Fixed mode cuts it at ÷ N.
  - No backfill: months the walk passed before 2b get no line unless a later check covers them.
  - A refusal blocks that month's last day on the walk until the day is fixed; on an event it is
    retried, then dead-lettered.
  - Two assignments in one work month give two rows (one pay slip row when they share a destination).
  - A month with no Salary day credit that isn't forfeited posts nothing, where the formula with N
    above the month's days would pay something (a CA question, plan §17 item 39).
  - A missing Month days setting silently counts as Calendar, as before.
  - The facts are read by two READ COMMITTED statements (the days, then their decisions), so a
    decision written between them is caught by the next check.
  - Stored contracts: renaming `SalaryMonthChangedEvent` or the listener id
    `attendance.salary-month-changed` later needs a migration of the stored outbox rows.
- **Open CA items** (plan §17 items 38 to 44, added for step 2b): whether PF, ESIC, EDLI, admin
  charges and gratuity (bases and the ₹15,000 ceiling), Bonus and EL accrual and the ECR/ESIC wages
  follow the adjusted pay (item 38, linked to items 7, 9, 11, 28 and 33); whether a Fixed N that
  takes a month with work to ₹0, or an N above the month's days, is lawful (item 39); the month-end
  rounding of step 2c (item 40, linked to item 7); the value of an EL day in Fixed mode (item 41); a
  monthly minimum-wage check after a negative adjustment (item 42); deduction walls per credit or per
  month (item 43); register days and the ECR's NCP days (item 44).
- **Next step:** step 2c (month-end rounding per worker, all of rule P, and the reports built from
  the lines with per-line month-end rounding; plan §17 items 7, 28 and 33) once the CA answers §17
  item 7 (its questions are item 40). Until then step 2d (impact previews and notices to companies,
  with the minimum-wage back-dating fix just before it) or step 2f (the company festival calendar and
  Festival Pay), which don't wait for the CA.

### Change notices to companies (since step 2d, V87/V88)

*Built and tested 26 Dec 2026 (V87, V88), on Azure dev since 27 Dec 2026, revision 0000087.*

When a payroll change moves what companies pay or what workers get, the owner of each company it touches
gets an email, and every email is recorded per company (plan `docs/payroll-redesign-plan.md` §18 AV).
Nobody presses anything: the emails go out by themselves after the change is saved, through the email
outbox like every other email, and a failed email never undoes the change.

*Since step 2e (V89; on Azure dev since 27 Dec 2026, revision 0000089), a Super Admin's pay terms change
of running vacancies (a move or a lock break) sends these notices too, as the source kind
`VACANCY_PAY_CHANGE`: "Pay terms changes of running vacancies" below.*

**The switch:** `ATW_CHANGE_NOTICES_ENABLED` (§3, default on). Set to `false`, nothing in this section
happens on that environment: no notice is recorded or emailed and the reminder job doesn't run. A change
saved while it is off is never told later: switching it back on sends nothing for it.

**What sends an email** (the notice kind, as `payroll_change_notice.notice_kind` stores it, in brackets):

1. **A change is saved** (`CHANGE`), right after the save commits: every statutory change from a date
   (Payroll Setup → Statutory; future or late, also one that changes nothing, whose email then says `No
   rate or rule changes: the same rules are saved again from this date.`), a Payroll Setting change of a
   setting that reaches running vacancies (see below), and every new minimum wage (Masterdata → Minimum
   Wage Rates). A late government notice (a date that has already started) is told after the fact, in its
   own words, and its subject ends `(late government notice)`.
2. **A reminder** (`REMINDER`): the daily job `payroll.change-notice-reminders` (09:00), 3 days before the
   change starts (`ATW_CHANGE_NOTICE_REMINDER_DAYS`, §3). It works out again which companies the change
   touches that day, so they can differ from the ones told at the save. Only after the change's own notice
   went out to every company (`DONE`), and never for a late notice, a change saved inside those 3 days or a
   change withdrawn meanwhile. Each change gets one reminder at most.
3. **A change is withdrawn** (`WITHDRAWN`), right after the cancel commits: a future statutory version
   cancelled, a scheduled Payroll Setting change cancelled (the same settings as above), or a minimum wage
   that hasn't started switched off, one by one or in bulk. It goes only to the companies the change's
   notice and reminder went to, at the email each was told at (nothing is worked out again), and it lists
   no vacancies and no reason. A change cancelled before its notice went out tells nobody. A minimum wage
   replaced by a late notice gets no withdrawal: the late notice's own email tells the companies.

**Nothing else sends one:** creating a statutory category (it starts off everywhere), a designation's
statutory switches (a known limit), and the eight Payroll Settings that only new Pay Structures, new
vacancies or internal checks read: `STATUTORY_MIN_BONUS_PERCENT`, `STATUTORY_MIN_OVERTIME_MULTIPLIER`,
`STATUTORY_MIN_EL_DAYS_SALARY`, `SALARY_MIN_WAGE_CHECK_DAYS`, `GROSS_PAY_CAP_ENFORCEMENT`,
`AUTO_REFILL_MIN_DAYS_REMAINING`, `TRIAL_MAX_DAYS_SALARY` and `TRIAL_MAX_HOURS_OTHER`. Their preview's
`impact.companiesNotified` is false, and saving or cancelling them publishes nothing.

**Which companies, and who in them.** A company is affected when it has a running vacancy the change
touches: PUBLISHED, with an end date on or after the change's date. A statutory change touches the
vacancies whose locked Pay Structure version and designation both have the category switched on on that
date; a minimum wage, those whose designation is in its skill category, at a company address in its state
(both as they are today); a Payroll Setting, the vacancies its preview's `impact.scope` names (every
running vacancy for most settings; only the Salary, the Daily, Hourly and Piece Rate, or the Piece Rate
vacancies for a few; for the night shift window, those whose shift overlaps the old or the new window).
The email goes to the company's **owner login** (role OWNER), when both the company and that login are
ACTIVE and not deleted; with several owners, the earliest created. Staff logins get nothing. A company
with no such owner is skipped and counted in the notice's summary (`Queued 4 emails; 1 affected company
has no active owner to email.`). The owner's email can't be edited yet, so a wrong one can only be fixed
in the database.

**What the email says.** The subject is `Anytime Work: <title> from <date>`, for example `Anytime Work:
Statutory change: EPF from 1 Apr 2027` (the titles: `Statutory change: <category>`, `Payroll setting
change: <setting>`, `Minimum wage change: <state> · <skill category>`; a reminder's subject starts
`Reminder: `, a withdrawal's `Withdrawn: `). Then a greeting, the change in plain lines (for example
`Minimum wage: ₹650.00 → ₹700.00 a day`), the reason saved with a statutory or minimum-wage change when
there is one (usually the government notification; a Payroll Settings change's reason is internal, kept
for the audit trail, and never emailed), the company's vacancies the change touches (at most 20 codes,
then `and 5 more`), and a closing that ends `This is an automatic message from Anytime Work.` A
withdrawal opens `The change below, due from <date>, has been withdrawn. If a corrected change replaces
it, you get a separate notice.` and closes `No action is needed.` The template is
`PAYROLL_CHANGE_NOTICE` (added by V88): the app writes every word, the template only lays it out.

**One email per company and notice.** Each notice is one row of `payroll_change_notice`, at most one per
change and kind (`uq_payroll_change_notice`). Each company is handled in its own short transaction that
adds the company's row to `payroll_change_notice_recipient` and queues its email together, and the
recipient's unique key (`uq_payroll_change_notice_recipient`: notice and company) lets only one run add
it. So a re-run, or two runs at the same moment, never emails a company twice for one notice. A notice is
`PENDING` until every affected company is handled, then `DONE` with `companies_notified` and a summary; a
`DONE` notice never changes again.

**Failures and retries**, in two layers:

1. **Queuing the emails** (the three listeners, tracked in `event_publication` like a day's credit, so a
   notice isn't lost when the app stops before it runs): a company that fails (for example a database
   error) is counted, the other companies still get theirs, and the notice stays `PENDING` with a summary
   such as `Queued 3 emails; 1 failed and will be tried again.` The listener then fails on purpose, so the
   outbox job sends the event again (15 minutes later, then 30 minutes, 1 hour, 2 hours, then every 4
   hours; after 8 tries, about 16 hours, it moves to `event_publication_dead_letter`, "Dead-lettered
   events" below). The re-run tells only the companies not told yet. The reminder job has no event: a
   reminder that failed for a company stays `PENDING`, and the next day's run tries it again while the
   change is still ahead. Once no run can finish it, it is closed (`DONE` with the companies it had
   told): by the first run on or after the change's date (`Closed: the change started before the
   reminder finished.`), or by the change's withdrawal (`Closed: the change was withdrawn before the
   reminder finished.`), whose email still reaches every company the reminder told. A run that meets a
   withdrawal stops, ends `DONE`, and counts its failed companies as `1 failed`, without `and will be
   tried again`: nothing is tried again.
2. **Sending each email** (the email outbox, `EmailRequestedListener`, as for every other email): a send
   that fails (for example the mail server is down) writes a `FAILED` row to `notification_log` and is
   retried by the outbox job on the same schedule. So a recipient row means the email was **queued**, not
   that it arrived: delivery is in `notification_log` and at the mail provider.

A change whose row no longer exists when its listener runs is skipped, and nothing is written. A change
cancelled before its notice went out ends `DONE` with `The change was cancelled before its notice went
out.`, and its withdrawal with `No company had been told.`

**Logs:**

- INFO `Payroll change notice (change) for STATUTORY_VERSION <id>: Queued 4 emails.` after each listener
  run (`(withdrawal)` for a withdrawal; the change kind is `STATUTORY_VERSION`, `PAYROLL_SETTING` or
  `MINIMUM_WAGE_RATE`), and INFO `No payroll change notice for <kind> <id>: the changed row no longer
  exists` for a skipped one.
- WARN `Couldn't queue the CHANGE notice <notice id> for company <company id>: <message>` for each company
  that failed, then ERROR `Couldn't send the payroll change notice (change) for <kind> <id>; the
  publication stays incomplete` with the error (a business error logs WARN `Couldn't send the payroll
  change notice (change) for <kind> <id>: <message>` instead).
- The reminder job: its start and end lines (`Job payroll.change-notice-reminders finished for 2027-03-29:
  1 change(s) due a reminder: 1 reminded (3 email(s) queued), 0 skipped, 0 failed; 0 unfinished
  reminder(s) closed because their change has started`), WARN `Couldn't send the reminder of payroll
  change notice <id>` with the error for a change that failed, WARN `Couldn't close the unfinished
  reminder notice <id>` with the error (a later run closes it), and INFO `No reminder for <kind> <id>:
  the change was cancelled`.

**How to see the notices.** The admin screens read `GET /api/v1/admin/payroll/change-notices` (paged,
newest first; filters `sourceKind` and `noticeKind`; permission `payroll.setup_view`; no email shown) and
`GET /api/v1/admin/payroll/change-notices/{id}` (with the companies told, by name, and the owner email
each was told at), which needs `payroll.setup_view` and `company.view` because it shows those emails (403
when either is missing). No new permission; Postman: `ATW-Payroll` → **Change Notices**. In the database:

```sql
SELECT id, source_kind, source_id, notice_kind, effective_from, late_notice, title, status,
       companies_notified, last_summary, created_at, completed_at
  FROM payroll_change_notice ORDER BY created_at DESC LIMIT 50;

SELECT company_name, email, vacancy_count, queued_at
  FROM payroll_change_notice_recipient WHERE notice_id = '<id>' ORDER BY company_name;

SELECT recipient, subject, status, error_detail, created_at
  FROM notification_log WHERE template_code = 'PAYROLL_CHANGE_NOTICE' ORDER BY created_at DESC LIMIT 50;
```

`source_id` is the changed row: a `statutory_category_version`, `payroll_setting` or `minimum_wage_rate`
id (no foreign key: a notice outlives its change). The last query shows whether each email was sent
(`SENT`) or failed (`FAILED`, with `error_detail`; the outbox job retries it). A Log Analytics check, as
for the Salary release above:

```kusto
ContainerAppConsoleLogs_CL
| where TimeGenerated > ago(2d)
| where RevisionName_s startswith '<app>'
| where Log_s contains 'change notice' or Log_s contains 'change-notice' or Log_s contains 'reminder' or Log_s contains 'queue the'
| project TimeGenerated, RevisionName_s, Log_s
| order by TimeGenerated desc
```

**The minimum-wage date rules (since V87)**, for whoever enters minimum wages (Masterdata → Minimum Wage
Rates; the same checks run on `POST /api/v1/admin/masterdata/minimum-wage-rates/preview`, which saves
nothing and emails nobody):

- A new minimum wage starts **tomorrow or later** (India date). Today or earlier answers 422 `A minimum
  wage starts from tomorrow (27 Dec 2026) or later. A date that has already started is saved only as a
  late government notice (Super Admin, with a reason).`
- A date that has already started is saved only as a **late government notice** (`lateNotice: true`): by
  a Super Admin (anyone else gets 403), with a `reason` such as the government notification's number and
  date (422 without one), for today or earlier (422 for a future date). When an ACTIVE rate already starts
  on that exact date, the notice replaces it in one step: the old rate is switched off and the new one
  names it in `replacesRateId`. **Nothing is posted for the credits already made:** they keep the minimum
  wage they were worked out with (the preview counts them in `impact.alreadyCredited`), and staff settle
  them by hand. Only credits made after the save use the new rate. A late notice can't be switched off
  (its date has started); only another late notice for the same date replaces it.
- A rate equal to the one already in force on its date is refused (422 `₹650.00 a day is already the
  minimum wage in force on 1 Apr 2027.`). A second ACTIVE rate for the same date answers 409: switch the
  first one off (it hasn't started, so it can be), then create the new one.
- **Switching off:** only a rate that hasn't started (a started one answers 422: it is history for the
  days it covered; correct it with a late notice for the same date). A rate switched off **stays off**:
  switching it on again answers 422 (create it again instead). Switching off a rate that is already off
  changes nothing. `POST .../bulk-status` changes the others and lists each refused id in `failures` with
  the same text.
- Every save emails the companies the rate touches, and every switch-off of a rate that hasn't started
  emails a withdrawal to the companies told (above).
- Rates saved before V87 keep their dates and status: nothing checks them again (V87 changes no row). The
  dev seeder saves its rates (from 1 Jan 2026) straight through the repository, since the service now
  refuses a date that has started.

**On Azure dev the emails are real** (ZeptoMail) since 27 Dec 2026: every statutory save or
cancel, every save or cancel of a setting that tells companies, and every minimum-wage save or switch-off
emails the owners of the test companies whose running vacancies the change touches, at their owner
login's email. Before such a change on Azure dev, agree it with the team, check that those owners' emails
are test mailboxes (placeholders such as owner@example.com, or mailboxes the team reads), and run the
preview first: its `impact.companies` and `impact.topCompanies` say who would be told. Afterwards, the
change-notices list shows who was told. A cancel or switch-off emails the companies told, at the email
each was told at. To stop every change-notice email on an environment, set `ATW_CHANGE_NOTICES_ENABLED`
to `false` (§3: the App Configuration entry `backend-atw-change-notices-enabled`, then deploy); a change
saved while it is off is never told later.

**Load** (from reading the code; not measured): a notice reads the running vacancies in a few queries
whatever their number (IN lists of 1,000), then runs one short transaction per company; the reminder job
runs once a day and does the same for each change due. The previews make the same reads; the
minimum-wage preview also quotes at most 200 vacancies (two pay engine runs each). A late notice's
preview counts the credits already made from its date, and the statutory preview sums last month's
statutory lines, through the existing index `idx_payroll_credit_payroll_month_company` (V82): only the
credits paid from the 1st of the start date's month on are read (a V79 CHECK makes sure a credit is
never paid in a month before the one it was worked in), then filtered by date.

**Step 2d's build record** (the rules: `docs/payroll-redesign-plan.md` §18 AV):

- **Status:** built and tested 26 Dec 2026 (V87, V88), on Azure dev since 27 Dec 2026, revision 0000087.
- **What it adds:** the change notices above (three listeners, the reminder job, the two tables and the
  email template); one `impact` block on the statutory and Payroll Settings previews and on the new
  minimum-wage preview (`countedOn`, `scope`, `vacancies`, `workers`, `companies`, `companiesNotified`,
  `topCompanies` (up to 10), `statutoryMoney` (statutory only), `minimumWageMoney` (minimum wage only),
  `alreadyCredited` (late notices only) and `notes`); and the minimum-wage date rules above (plan AS-34,
  built first). Three new endpoints, so the admin API grows from 273 to 276 operations:
  `POST /api/v1/admin/masterdata/minimum-wage-rates/preview` (`minimum_wage.create`, plus Super Admin for a
  late notice), `GET /api/v1/admin/payroll/change-notices` and `GET /api/v1/admin/payroll/change-notices/{id}`
  (`payroll.setup_view`; the detail also `company.view`, as it shows the owners' emails). No new
  permission; three optional settings (the reminder cron, the reminder days and the change-notice switch)
  and no new required env var (§3).
- **Breaking for the frontend** (the minimum-wage endpoints; `docs/payroll-api.md`, "Changes in step 2d",
  item 8): creating a minimum wage dated today or earlier answers 422 unless `lateNotice: true` (Super
  Admin, `reason` required); switching a minimum wage on again is refused (422); switching off a rate that
  has started is refused (422); `POST .../bulk-status` reports those per id in `failures`. The rate
  responses gain `lateNotice`, `reason` and `replacesRateId`, and the create's 409 has a new text. The
  payroll previews only gain `impact`; the save and cancel responses don't change.
- **New classes:** the package `payroll/changenotice`: in `application`, `ChangeNoticeService` (the notices
  and the reminders), `ChangeNoticeRecipientWriter` (one company in one transaction), `ChangeNoticeListener`,
  `ChangeNoticeReminderTimer`, `ChangeNoticeEmail` (every word of the email), `ChangeFactsReader`,
  `ChangeImpactService` (the `impact` block), `StatutoryMoneyEstimator`, `MinimumWageMoneyEstimator`,
  `SettingImpactScope`, `MinimumWageImpactPortAdapter`, `ChangeNoticeQueryService`, the events
  `PayrollChangeSavedEvent` and `PayrollChangeWithdrawnEvent`, and four views; in `domain`, the entities
  `PayrollChangeNotice` and `PayrollChangeNoticeRecipient`, their repositories and three enums; in
  `api/admin`, `AdminPayrollChangeNoticeController` and three DTOs. Elsewhere: payroll's
  `RunningVacancyLookup` (implemented by vacancy's `RunningVacancyLookupAdapter`), company's
  `CompanyNoticeContact`, and in masterdata the impact port (`MinimumWageImpactPort` with its request and
  answer, implemented by payroll, so masterdata never calls payroll), `MinimumWageRateChangedEvent`,
  `MinimumWageRateDetails`, `MinimumWageRatePreviewView` and the two preview DTOs. 31 existing main files
  changed (among them the statutory, Payroll Settings and minimum-wage services, controllers and DTOs, the
  company, vacancy and credit repositories, the dev seeder and `application.properties`).
- **Migrations:** `V87__minimum_wage_late_notice.sql` and `V88__payroll_change_notices.sql` ("Deploying
  V87/V88 and rolling back past them" below). The next free migration number is **V89**.
- **Tests:** 16 new test classes. Unit: `StatutoryMoneyEstimatorTest` (25), `ChangeNoticeEmailTest` (8),
  `ChangeNoticeListenerTest` (6), `SettingImpactScopeTest` (4), `ChangeNoticeServiceTest` (4),
  `ChangeNoticeSwitchTest` (3), `MinimumWageImpactPortAdapterTest` (2). Integration: `V88MigrationIntegrationTest`
  (10), `ChangeNoticeServiceIntegrationTest` (15), `MinimumWageLateNoticeMigrationIntegrationTest` (8),
  `AdminPayrollChangeNoticeControllerIntegrationTest` (9), `MinimumWageMoneyEstimatorIntegrationTest` (7),
  `ChangeImpactServiceIntegrationTest` (5), `CompanyLookupServiceImplIntegrationTest` (3),
  `VacancyPayTermsQuoteLockedOnIntegrationTest` (3), `RunningVacancyLookupAdapterIntegrationTest` (3).
  Updated: `MinimumWageRateAdminIntegrationTest` (36, rewritten), `StatutoryServiceIntegrationTest` (32),
  `PayrollSettingServiceIntegrationTest` (22), `CompanyLookupServiceImplTest` (14),
  `MinimumWageRateServiceTest` (8) and `MinimumWageRateLookupServiceImplTest` (8); and 14 more test files
  (11 test classes and the fixtures `AttendanceCorrectionTestFixture`, `SalaryReleaseTestFixture` and
  `CreditTestFixture`) now save their past-dated minimum wages through the repository, and 6 of them delete
  a company's `payroll_change_notice_recipient` rows before the company. **The full suite of 3,951 tests in
  250 classes passes (1 skipped)** on 26 Dec, after the code review's fixes (in two halves: payroll 1,906 tests,
  the rest 2,045).
- **Decisions** (plan §18 AV-1 to AV-21): the owner's four answers of 26 Dec (AV-1, email each affected
  company's owner and record it; AV-2, at the save, a reminder and a withdrawal; AV-3, a late minimum wage
  is settled by hand; AV-4, money "exact where cheap"); AV-5, the minimum-wage date rules as built; and
  AV-6 to AV-21, build choices the owner approved on 27 Dec (among them the reminder 3 days ahead at 09:00,
  the owner login as the only recipient, which vacancies and which settings count, one email per company
  and notice, and the stored contracts).
- **Known limits:**
  - On Azure dev the emails are real (above).
  - Designation statutory switches and new statutory categories send no notice and have no impact
    preview.
  - A late minimum wage posts nothing: staff settle the credits already made by hand, and a late statutory
    notice's preview shows the credit count, not the arrears total.
  - The counts are a forecast from today's vacancies and assignments, and a minimum wage reaches a vacancy
    by today's skill category and address state.
  - The money figures are estimates: statutory from last full month's lines, each re-priced from the
    rate it was worked out at (no wage ceiling or age limit for a row switched on without lines or a
    group worked out at 0%; a row that stays on or is switched off but had no lines last month isn't in
    it, and `notEstimated` names it), minimum wage from the pay engine's quote assumptions (worker age
    30, ESIC eligible, a 30-day month), at most 200 vacancies, and not the vacancies that have already
    ended.
  - The notices list shows each email as queued; whether it arrived is in `notification_log` and at the
    mail provider.
  - The company owner's email can't be edited yet, so a company whose owner email is wrong can't be told
    until it is fixed in the database.
  - The "credits already made" counts and the statutory money sums read `payroll_credit` through
    `idx_payroll_credit_payroll_month_company` (payroll month from the 1st of the start date's month on);
    their speed at production volume isn't measured.
  - A change saved while `ATW_CHANGE_NOTICES_ENABLED` is `false` is never told, even after the switch is
    back on.
  - A reminder that keeps failing until the change's date never reaches the companies it missed: the job
    tries it again only while the change is still ahead, then closes it (`Closed: the change started
    before the reminder finished.`).
  - Stored contracts: renaming the three events or the three listener ids later needs a migration of the
    stored outbox rows.
- **Next step:** step 2e (the move tool and break-lock, D11, with 2d's preview) or step 2f (the company
  festival calendar and Festival Pay), which don't wait for the CA; step 2c once the CA answers plan §17
  item 7; automatic minimum-wage arrears once the CA answers §17 item 15.

### Pay terms changes of running vacancies (since step 2e, V89)

*On Azure dev since 27 Dec 2026, revision 0000089.*

Publishing a vacancy locks its pay terms: its Pay Structure version and the company's values, saved as the
vacancy's first pay terms period (`vacancy_pay_structure`, V73). Step 2e gives a Super Admin two tools to
change those locked terms from a later date (plan `docs/payroll-redesign-plan.md` D11 and §18 AW):

1. **Move to a newer version** (`MOVE`): one vacancy (scope `VACANCY`), or every running vacancy of a type
   (scope `TYPE`), moves to a newer ACTIVE version of the same Pay Structure. This is how a new version
   reaches running vacancies: activating it doesn't move them, and the activation's message now says so,
   for example `Daily v3 activated from 01-Feb-2027. Running vacancies keep their version. Use Move to a
   newer version on a vacancy's pay terms to move them.`
2. **Break the lock** (`LOCK_BREAK`): set 1 to 20 company-choice values of one vacancy, inside its version's
   company limits. The vacancy stays on its version.

A change never edits a period: it adds a new period from its date to each vacancy it changes, and that
period names the change (`vacancy_pay_structure.vacancy_pay_change_id`). The days before the date keep the
old terms, so credits already made never change. Only payroll's locked terms change: the vacancy's own
fields (pay rate, shift, dates) stay as they are. Each tool has a **preview** that saves nothing and never
blocks the save: the save works everything out again and saves only the vacancies that still pass. A saved
change can be **cancelled** before its date, with a reason. The companies' owners get 2d's change-notice
emails ("Change notices to companies" above): when the change is saved, a reminder before its date, and
"withdrawn" when it is cancelled. The workers of the changed vacancies are only recorded
(`vacancy_pay_change_worker`), not messaged: there is no worker app or SMS template yet.

**The owner's answers** (27 Dec 2026, plan §18 AW-1 to AW-4):

- **AW-1, keep real choices** (a move): a company value counts as the company's real choice when it differs
  from the old version's default. It is kept only when the new version still lets the company set it, in
  the same unit (the same calculation method and, for an Other Extra Pay, the same event) and inside the new
  company limits; otherwise the new version's default (or fixed value) applies. A value is never carried
  across a unit change: ₹15 a shift is not 15%. Overtime Pay's "starts after" hours follow the same rule on
  their own.
- **AW-2, the checks:** the new terms are quoted on the change date with the pay engine, and the quote's
  blocks refuse them (the legal limits, overtime allowed with no Overtime Pay, overtime out of reach). A
  minimum-wage failure refuses them only when the change causes it: when the vacancy's current terms, quoted
  on the same day, fail it too, it is a warning instead, because the automatic top-up already pays the gap.
  The gross pay cap works as at publish (a block while `GROSS_PAY_CAP_ENFORCEMENT` is `BLOCK`, a warning
  while it is `WARN`). A value that lowers pay only adds a warning.
- **AW-3, who is told:** one change notice per change and one email per company, through 2d's change
  notices. The workers to tell are recorded (one row per change, vacancy and worker assigned when it was
  saved), and nothing is sent to them yet.
- **AW-4, cancel:** a saved change can be cancelled before its date. Its periods are deleted with their
  values (no credit used them: the date is still ahead), and the change row stays, as `CANCELLED`, with who
  cancelled it, when and why.

**Build choices** (plan §18 AW-5 onward):

- **The date** is tomorrow or later (India date), any day of the month, for both tools and every type: a
  change never starts today or earlier. The save checks it again just before it writes.
- **Append-only:** the date must come after the start of the vacancy's latest period. To use an earlier
  date than a change already saved, cancel that change first.
- **The version moved to** is an ACTIVE version of the vacancy's own Pay Structure that starts on or before
  the date and is newer than the vacancy's version (no move back to an older one).
- **A type move** takes every running vacancy of the type (PUBLISHED, ending on or after the date). A
  vacancy that can't move is skipped with its reason and the others still move; the save is refused only
  when none can move. A move of one vacancy that can't move is refused (422) with that reason.
- **A lock break** sets only company choices of the vacancy's current version, inside its company limits
  (to go outside them, activate a new version and move the vacancy), never Festival Pay (not set per vacancy
  until the festival calendar, step 2f), and it must change something.
- **All or nothing:** a save is one transaction for every vacancy it changes.
- **Only the latest period's values count**, never the vacancy form's draft picks (`vacancy_pay_value`).
- **The reason** is required to save or cancel (500 characters at most). It is kept on the change (and the
  save's reason on its periods) for the audit trail, and never emailed, like a Payroll Settings reason.
- **Saves and cancels take turns** (one advisory lock), so two saves can't both add a period to one vacancy.
- **Capped lists:** a preview or a save lists at most 200 vacancies (the changing ones first), and the
  preview's money quotes at most the first 200 changing vacancies by code; the counts always cover every
  vacancy.

**The endpoints** (all Super Admin only, no new permission; the paths start with `/api/v1/admin/payroll`):

| Method and path | What it does |
|---|---|
| `POST /vacancies/pay-terms/move/preview` | What a move would do. Saves nothing; no reason needed. |
| `POST /vacancies/pay-terms/move` | Saves a move. |
| `POST /vacancies/{vacancyId}/pay-terms/break-lock/preview` | What a lock break would do. Saves nothing; no reason needed. |
| `POST /vacancies/{vacancyId}/pay-terms/break-lock` | Saves a lock break. |
| `GET /vacancies/pay-terms/changes/{changeId}` | One saved change: who, when, why, the counts, the status and the details. |
| `POST /vacancies/pay-terms/changes/{changeId}/cancel` | Cancels a saved change before its date. |

What they take and answer (the full API: `docs/payroll-api.md`; Postman: `ATW-Payroll`):

- **A move** sends `scope` (`VACANCY` or `TYPE`), `vacancyId` (scope `VACANCY` only), `payStructureVersionId`,
  `effectiveFrom` and `reason`. **A lock break** sends `effectiveFrom`, `reason` and `values`: 1 to 20 of
  `{componentId, value, startsAfterHours}` (`value` 0 or more; `startsAfterHours` 0 to 24, for Overtime Pay
  only). **A cancel** sends `reason`. A preview doesn't need the reason.
- **A preview** answers `kind`, `scope`, `effectiveFrom`, `target` (a move's version), `impact` (2d's block:
  the vacancies that change, their workers today and their companies; `companiesNotified` is true), `money`,
  `toChange`, `skipped`, `workersToNotify`, `skippedByReason`, `vacancies` (one row per vacancy: `outcome`
  `CHANGE` or `SKIP`, the skip reason and text, the value changes, the blocks and the warnings; at most 200,
  `vacanciesCut` true when there are more) and `notes`.
- **A save** answers `changeId`, `kind`, `scope`, `effectiveFrom`, `changed`, `skipped`, `skippedByReason`,
  `vacancies`, `vacanciesCut`, `companiesToNotify`, `workersToNotify` and `notes`, for example `Company owners
  are emailed about the change and reminded 3 days before 15-Jan-2027.` (or `Company owners are emailed
  about the change. It starts within 3 days, so no reminder follows.`) and `Workers aren't messaged yet: 3
  workers are recorded to tell.`
- **The change view and the cancel** answer the change: `id`, `kind`, `scope`, `vacancyType`, `vacancyId`,
  `payStructureVersionId`, `versionNo`, `effectiveFrom`, `reason`, `changedBy`, `createdAt`,
  `vacanciesChanged`, `vacanciesSkipped`, `workersToNotify`, `status` (`SAVED` or `CANCELLED`) and `details`
  (every changed vacancy with its versions, workers, value changes and warnings, and every skipped one with
  its reason), plus `cancelledAt`, `cancelledBy` and `cancelReason` once cancelled.

The preview's `money` (`companyBillChangePerDay`, `workerWagesChangePerDay`, `vacanciesQuoted`,
`vacanciesNotQuoted`, `notes`) is per day: for each quoted vacancy, its cost quote on the date with the new
terms minus the quote with its current terms, times the workers assigned to it today (a Salary quote is for
a month, so it is divided by the quote's days in the month). A vacancy with no worker today adds nothing,
and the company bill includes GST. Piece Rate vacancies (a Piece Rate quote is one shift making one piece)
and pay paid per event, such as Overtime Pay, are left out of the figures; `money.notes` says so.

**Why a vacancy is skipped** (each row's `skipReason` and `skipText`; `skippedByReason` counts them). A
move checks, in this order: `NO_PAY_TERMS` (`It has no locked pay terms.`), `NOT_RUNNING` (`It isn't
running any more.`), `OTHER_STRUCTURE` (`Its pay terms use another Pay Structure.`), the date
(`DATE_NOT_AFTER_CURRENT`, `Its pay terms start on <date>: pick a later date.`, or
`CHANGE_ALREADY_SCHEDULED`, `A change from <date> is already saved: pick a later date, or cancel that
change first.`), `ALREADY_ON_VERSION` (`Already on <Type> version <n>.` or `On version <m>, newer than
<n>.`), `QUOTE_REFUSED` (the quote's own refusal) and `BLOCKED` (the blocks, joined with `; `); the save
adds `CHANGED_WHILE_SAVING`. The date comes before the version on purpose: a vacancy with a change already
saved from that date or later is told so, even when that change is to the same version. **Why a value
changes** (each value change's `reason`): `NEW_DEFAULT` (it wasn't a real company choice, so the new
default applies), `OUT_OF_LIMITS` (a real choice outside the new limits: the new default), `UNIT_CHANGED`
(another calculation method or event: the new default), `NOW_FIXED` (the new version fixes it),
`FIXED_VALUE_CHANGED` (a fixed value is different in the new version), `NEW_COMPONENT` (its default),
`DROPPED` (no longer paid), and `BROKEN` for a lock break's values. Each value that lowers pay for the
vacancy's current workers adds a warning, for example `This lowers <name> for the vacancy's current
workers: <before> → <after> (<unit>).`

**The pay-terms screen** reads `GET /api/v1/admin/payroll/vacancies/{vacancyId}/pay-terms` (`vacancy.view`,
as before). It now shows the periods a change added and gains, on each period, `effectiveTo` (the day
before the next period starts; left out for the last one), `status` (`ENDED`, `IN_FORCE` or `SCHEDULED` on
today's date: a saved change that hasn't started is `SCHEDULED`) and `changeId` (the change that added it,
for its details and its cancel; left out for the `PUBLISH` period); and on each value `companyMin`,
`companyMax`, `startsAfterMin`, `startsAfterMax` and `breakable` (true for a company choice a lock break may
set; never Festival Pay). There is no list of changes: a change's id comes from a period's `changeId`, or
from the change-notices list (`sourceKind` `VACANCY_PAY_CHANGE`, which is also a filter there, and
`sourceId`).

**The request flow** (where it begins and ends):

1. `AdminVacancyPayChangeController` (`payroll/paystructure/api/admin`) lets only a Super Admin in
   (`@PreAuthorize("@authz.isSuperAdmin()")`), checks the body (Bean Validation: 400 `VALIDATION_ERROR`),
   turns it into a command and, for a save, takes the admin's id from the login token
   (`CurrentAdmin.requireId()`). It holds no rules.
2. `VacancyPayChangeService` holds the rules. A preview runs in a read-only transaction. A save runs in one
   transaction: the request's shape (400), the reason and the date (checked together), the planner, a
   refusal when no vacancy would change, then the writer.
3. `VacancyPayChangePlanner` works out the plan and only reads: the candidates (through payroll's
   `RunningVacancyLookup`, which vacancy's `RunningVacancyLookupAdapter` implements), then their latest
   periods, versions, values and facts in batches (IN lists of 1,000). Then each vacancy, by code: the
   values it is left with (`VacancyPayValueCarry`), the new terms quoted on the date
   (`VacancyPayTermsServiceImpl.quoteChange`), its current terms quoted on the same day when the
   minimum-wage rule or the preview's money needs them (`quoteLockedAt`), the checks, and the outcome: a
   change, or a skip with its reason. A refused quote doesn't spoil the transaction (`noRollbackFor`).
4. `VacancyPayChangeWriter` (it runs only inside the service's transaction: `MANDATORY`) takes the advisory
   lock, checks the date again and re-reads each changing vacancy's latest period (below). Then it saves the
   `vacancy_pay_change` row with the details JSON, one new period per changed vacancy with its values, and
   the workers to tell, and publishes `PayrollChangeSavedEvent` (`VACANCY_PAY_CHANGE`, the change id) in the
   same transaction.
5. PostgreSQL: `vacancy_pay_change`, `vacancy_pay_structure`, `vacancy_pay_component_value`,
   `vacancy_pay_change_worker` and the event's `event_publication` row, committed together.

After the commit, 2d's listener `payroll.change-notice.saved` reads the change through `ChangeFactsReader`,
which gets the title, the lines and the changed vacancies from `VacancyPayChangeQueryService.noticeFacts`,
and `ChangeImpactService.vacancyPayChange` keeps the vacancies still running on the date. Each company's
owner is then emailed as in "Change notices to companies" above.

**A cancel** (`VacancyPayChangeService.cancel`, one transaction) checks the reason, takes the same advisory
lock and checks the change (404 for an unknown one; 422 when it is already cancelled, when its date has
come, or when a later change is saved for one of its vacancies). Then it deletes the change's periods (their
values go with them), marks the change `CANCELLED` with who, when and why, and publishes
`PayrollChangeWithdrawnEvent` in the same transaction. After the commit, `payroll.change-notice.withdrawn`
emails the companies that were told, at the email each was told at.

**Transactions and two saves at once.** The planning runs before the lock, so a preview never waits for
it, and a save holds it only while it re-checks and writes. The writer takes `pg_advisory_xact_lock(7300,
2)` (every save and cancel takes it; it is held until the transaction ends) and re-reads each changing
vacancy's latest period. If that is no longer the period the plan started from, a change was saved or
cancelled meanwhile: a one-vacancy save answers **409** `The vacancy's pay terms changed while you were
saving. Preview again.`; a type move skips that vacancy (`CHANGED_WHILE_SAVING`, `Its pay terms changed
while saving.`) and saves the rest, or answers 409 `Every vacancy's pay terms changed while you were saving.
Preview again.` when none is left. So two saves of one move at once leave exactly one period: the second
gets the 409, or, when it plans after the first one committed, the 422 `A change from <date> is already
saved: pick a later date, or cancel that change first.` The unique key `uq_vacancy_pay_structure_vacancy_from`
(one period per vacancy and start date, V73) backs this up. Any refusal rolls the whole save back.

**Security.** Every endpoint is Super Admin only, because a change moves the pay of running vacancies whose
companies already agreed their terms; there is no new permission, and anyone else gets 403. The admin's id
comes from the login token, never from the body. The reasons are internal: kept with the change and never
emailed. The change-notices list and detail keep 2d's permissions. The admin's IP address isn't recorded
(a payroll-wide gap).

**What the companies get** (2d's emails, "Change notices to companies" above):

- **When the change is saved** (`CHANGE`): a move's title is `Pay terms change: <Type> Pay Structure version
  <n>`, with the lines `Your vacancies move to the <Type> Pay Structure version <n>.` and `Company values stay where version
  <n> still allows them; otherwise its defaults apply.`; a lock break's is `Pay terms change: <vacancy code>`,
  with one line per value, such as `Overtime Pay: 1.5 → 2 (×)` and `Overtime Pay starts after: 8 h → 10 h`
  (`The company values of this vacancy change.` when there is no line). The subject reads, for example,
  `Anytime Work: Pay terms change: Daily Pay Structure version 3 from 15 Jan 2027`. The vacancies listed
  are the changed ones still running on the date. No reason is sent, and a change is never a late notice.
- **A reminder** (`REMINDER`) 3 days before the date (`ATW_CHANGE_NOTICE_REMINDER_DAYS`), only for a change
  saved more than 3 days before its date (the save's notes say which).
- **When it is cancelled** (`WITHDRAWN`): `Withdrawn: Anytime Work: <title> from <date>`, to the companies
  told.

**The main answers a screen shows** (422 `BUSINESS_RULE_VIOLATION` with `fieldErrors` unless said
otherwise; dates as `dd-MMM-yyyy`). Where several problems come together, the message counts them (`The
change has 2 problems. Fix them and try again.`) and `fieldErrors` lists each; a single problem is the
message itself.

- The date: `Pick a date from tomorrow (28-Dec-2026) or later: a pay terms change never starts today or
  earlier.` (field `effectiveFrom`); at the write, `It is now <date>: pick a date from tomorrow (<date>) or
  later.`
- The reason: `Enter a reason: it is saved with the change.` (field `reason`). A reason over 500
  characters gets the request's own 400 first (`size must be between 0 and 500`).
- The version: 404 `No Pay Structure version <id>.`; `<Type> version <n> is a draft: activate it first.`
  (field `payStructureVersionId`); `<Type> version <n> starts on <date>: pick that date or later.` (field
  `effectiveFrom`).
- The one vacancy: 404 `This vacancy has no pay terms: it is not published, or it doesn't exist.`; `This
  vacancy isn't running on <date>: it ends before then, or it is no longer published.` (no field).
- A one-vacancy move that can't be made answers its skip text on the field to fix: `Its pay terms start on
  <date>: pick a later date.` or `A change from <date> is already saved: pick a later date, or cancel that
  change first.` (field `effectiveFrom`); `Already on <Type> version <n>.`, `On version <m>, newer than
  <n>.` or `Its pay terms use another Pay Structure.` (field `payStructureVersionId`). Its blocks come one
  problem per block, headed `The change can't be saved: <n> problems. Fix them and try again.`
- A type move with nothing to move: `Nothing to move: none of the <n> running <Type> vacancies can move to
  version <v> from <date>.` (`Nothing to move: no <Type> vacancy is running on <date>.` with none, `Nothing
  to move: the one running <Type> vacancy can't move to version <v> from <date>.` with one), with one line
  per skip reason, such as `3 vacancies already on version 4 or a newer one.`
- A lock break's values: each problem on `values[i].componentId`, `values[i].value` or
  `values[i].startsAfterHours`, headed `The lock break has <n> problems. Fix them and try again.`, for
  example `Festival Pay isn't set per vacancy yet: it comes with the festival calendar.`, `<name> is fixed by
  the Pay Structure, so it can't be changed for one vacancy.`, `<name> must be between <min> and <max>. To
  go outside them, activate a new Pay Structure version and move the vacancy.` or `That is the current
  value.`
- A cancel: 404 `No pay terms change <id>.`; `This change is already cancelled.`; `This change started on
  <date>, so it can't be cancelled: make a new change instead.`; `A later change is saved for <codes>:
  cancel it first.` (at most 10 codes, then `and <n> more`).
- 400 `VALIDATION_ERROR` for a body that doesn't fit, such as `Send vacancyId for scope VACANCY, and none
  for scope TYPE.`; 409 for two saves at once (above).

**Logs:**

- INFO `Pay terms change <id> saved: MOVE TYPE from 2027-01-15; vacancies changed: 12, skipped: 3; workers
  to tell: 40` after each save (the kind `MOVE` or `LOCK_BREAK`, the scope `VACANCY` or `TYPE`).
- INFO `Pay terms move: vacancy <code> skipped, its pay terms changed while saving` for a type move's
  vacancy that changed meanwhile.
- INFO `Pay terms change <id> cancelled: periods deleted: <n> (from <date>)` after each cancel.
- INFO `Pay terms change money: quoting the first 200 changing vacancies by code, <n> more left out` for a
  preview with more than 200 changing vacancies.
- WARN `The details of pay terms change <id> can't be read; naming vacancies by id` (a cancel's "later
  change" refusal then names the vacancies by id).
- 2d's listener lines, with the kind `VACANCY_PAY_CHANGE`: for example INFO `Payroll change notice (change)
  for VACANCY_PAY_CHANGE <id>: Queued 4 emails.`

**In the database:**

```sql
SELECT id, change_kind, scope, vacancy_type, vacancy_id, pay_structure_version_id, effective_from, status,
       vacancies_changed, vacancies_skipped, workers_to_notify, changed_by_admin_id, created_at,
       cancelled_at, cancel_reason
  FROM vacancy_pay_change ORDER BY created_at DESC LIMIT 50;

SELECT id, effective_from, change_kind, pay_structure_version_id, vacancy_pay_change_id, reason
  FROM vacancy_pay_structure WHERE vacancy_id = '<vacancy id>' ORDER BY effective_from;

SELECT vacancy_id, count(*) AS workers
  FROM vacancy_pay_change_worker WHERE vacancy_pay_change_id = '<change id>' GROUP BY vacancy_id;

SELECT notice_kind, status, companies_notified, last_summary, created_at
  FROM payroll_change_notice
 WHERE source_kind = 'VACANCY_PAY_CHANGE' AND source_id = '<change id>' ORDER BY created_at;
```

`details` holds every changed and skipped vacancy (`SELECT details -> 'skipped' FROM vacancy_pay_change
WHERE id = '<change id>';` lists the skipped ones with their reasons). A cancelled change keeps its row, and
its periods are gone from `vacancy_pay_structure`.

**Load** (from reading the code; not measured): a preview or a save reads its candidates in a few batch
queries whatever their number (IN lists of 1,000), then works out each vacancy in memory: one pay engine
quote of the new terms, plus a quote of the current terms when the minimum-wage rule needs one, and in a
preview for the money (at most 200). A type move of a few thousand vacancies is therefore a few thousand
quotes in one request. A save keeps the whole plan in memory until it writes, then writes one period, its
values and the worker rows per changed vacancy in one transaction, holding the advisory lock while it
writes (other saves and cancels wait). The lists are capped at 200 rows. The notices then work as in 2d: one
short transaction per company.

**Step 2e's build record** (the rules: `docs/payroll-redesign-plan.md` §18 AW):

- **Status:** on Azure dev since 27 Dec 2026, revision 0000089.
- **What it adds:** the two tools above, each with a preview, the change view and the cancel: six new
  endpoints, all Super Admin only, so the admin API grows from 276 to 282 operations; and the pay-terms
  GET's new fields. Companies are told through 2d's change notices (a new source kind,
  `VACANCY_PAY_CHANGE`); workers are recorded, not messaged. No new permission, setting or env var (the
  reminder days and the change-notice switch are 2d's). Step 2e also makes the deploy workflow set the
  replica size ("Deploying V89 and rolling back past it" below).
- **Breaking for the frontend:** nothing a request relies on: the endpoints and fields are new. But the Pay
  Structure activation's message now ends `Use Move to a newer version on a vacancy's pay terms to move
  them.`, and the change notices' `sourceKind` can now be `VACANCY_PAY_CHANGE` (a screen that names each
  kind must know it).
- **New classes** (28, all in `payroll/paystructure`): in `api/admin`, `AdminVacancyPayChangeController`
  and the DTOs `MovePayTermsRequest`, `BreakLockRequest`, `CancelPayChangeRequest` and
  `PayChangePreviewResponse` (the previews' answer, its `impact` typed as 2d's `ChangeImpactResponse`); in
  `application`, `VacancyPayChangeService` (the rules and the transactions), `VacancyPayChangePlanner` (the
  plan, read only), `VacancyPayChangeWriter` (the save under the lock), `VacancyPayChangeQueryService` (a saved change,
  and what its notices say), `VacancyPayValueCarry` (which values a change leaves; plain Java), the commands
  `MovePayTermsCommand` and `BreakLockCommand`, the views `PayChangePreviewView`, `PayChangeResultView`,
  `PayChangeView`, `PayChangeVacancyRow`, `PayChangeMoney`, `PayValueChange` and `SkipCount`,
  `VacancyPayChangeDetails` (the stored details JSON) and the enums `PayChangeSkipReason` and
  `PayValueChangeReason`; in `domain`, the entities `VacancyPayChange` and `VacancyPayChangeWorker`, their
  repositories (`VacancyPayChangeRepository` holds the advisory lock) and the enums `VacancyPayChangeScope`
  and `VacancyPayChangeStatus`.
- **Changed files:** 24 existing main files: `VacancyPayTermsServiceImpl` (the quotes `quoteChange` and
  `quoteLockedAt`, and the pay-terms GET's new fields), `VacancyPayTermsView`, `VacancyPayStructure` (the
  change link, and a factory for a changed period), `VacancyPayStructureRepository` (batch reads of the
  latest periods, and the cancel's read and delete), `PayStructureDraftService` (the activation message),
  and Javadoc or Swagger texts in `VacancyPayChangeKind`, `AdminPayStructureController` and
  `AdminVacancyPayTermsController`; in `payroll/changenotice`, `ChangeSourceKind` (`VACANCY_PAY_CHANGE`),
  `ChangeFactsReader` and `ChangeImpactService`, and the texts of `PayrollChangeNotice`,
  `PayrollChangeSavedEvent`, `PayrollChangeWithdrawnEvent`, `AdminPayrollChangeNoticeController`,
  `ChangeNoticeResponse`, `ChangeNoticeDetailResponse` and `ChangeImpactResponse`; payroll's
  `RunningVacancyLookup` (`findRunning`) and its `package-info`, and `VacancyPayQuote` (`withChecks`, so a
  changed period's saved quote keeps only the checks the change was judged by); vacancy's
  `RunningVacancyLookupAdapter` and `VacancyRepository`; and the dev
  seeder's `DevSeedVacancies` (it back-dates only `PUBLISH` periods). Plus the deploy files
  `.github/actions/backend-tasks/action.yaml`, `.github/actions/backend-tasks/index.js` and
  `.github/workflows/deploy-backend.yml`.
- **Migrations:** `V89__vacancy_pay_change.sql` ("Deploying V89 and rolling back past it" below) and
  `V90__vacancy_pay_change_indexes.sql` (two indexes, a review follow-up; no data change). The next free
  migration number is **V91**.
- **Tests:** 9 new test classes (96 tests). Unit: `VacancyPayValueCarryTest` (34),
  `VacancyPayChangeQueryServiceTest` (6) and `VacancyPayChangeWriterNotesTest` (3, the save notes with change
  notices on and off). Integration: `VacancyPayChangeServiceIntegrationTest` (20, three of them the writer's
  re-check under the lock made deterministic: a type move that skips a vacancy changed meanwhile, the 409s,
  and a date no longer ahead), `V89MigrationIntegrationTest` (15, V90's two indexes too),
  `AdminVacancyPayChangeControllerIntegrationTest` (7, one of them the OpenAPI schema of the previews'
  `impact`), `VacancyPayTermsChangeViewIntegrationTest` (5), `VacancyPayChangeEngineIntegrationTest` (4) and
  `VacancyPayChangeNoticeIntegrationTest` (2). Updated: `PayStructureDraftIntegrationTest` (the activation
  message), `ChangeImpactServiceIntegrationTest` (5; its raw `MOVE` period now has a change row),
  `RunningVacancyLookupAdapterIntegrationTest` (5, two of them new for `findRunning`), the fixture
  `CreditTestFixture` (it deletes a vacancy's step 2e rows first) and `application-test.properties` (the
  reminder days fixed at 3, so the expected texts never follow `ATW_CHANGE_NOTICE_REMINDER_DAYS`). **Full
  suite on 27 Dec, after the code review's fixes: 4,049 tests pass, 1 skipped** (the skip as before, in
  `PayrollCorrectionIntegrationTest`): payroll 2,002 in 137 classes (the full payroll run, plus a re-run of
  the two classes edited after it started) and the rest 2,047 in 122 classes, run in two halves on this PC.
  The setup mockup v3.5's self-test passes its 139 checks (headless Edge).
- **Decisions** (plan §18 AW): the owner's four answers of 27 Dec (AW-1, keep real choices; AW-2, the
  checks; AW-3, 2d's notices to the company owners, the workers only recorded; AW-4, cancel before the
  date), and the build choices above (AW-5 onward).
- **Known limits:**
  - On Azure dev, saving or cancelling a change emails real people (2d's notices are switched on there).
  - Workers aren't messaged: there is no worker app or SMS template. `vacancy_pay_change_worker` keeps whom
    to tell (the workers assigned when the change was saved).
  - There is no list of changes: a change is found from a period's `changeId` or from the change-notices
    list.
  - While `ATW_CHANGE_NOTICES_ENABLED` is `false`, a save's first note says `Company owners aren't emailed:
    change notices are switched off.`, but the preview's `impact.companiesNotified` still says `true`, as in
    2d.
  - A Piece Rate vacancy has no minimum-wage check at all (its quote has none, as at publish; plan AW-28), so a
    change is never refused for the minimum wage and never gets the minimum-wage warning, even while the
    Payroll Setting `PIECE_RATE_MIN_WAGE_TOP_UP` is on. The preview's money leaves Piece Rate vacancies out
    too.
  - The money is a forecast from today's workers and the pay engine's quotes, for at most 200 vacancies; a
    vacancy with no worker today counts as 0.
  - A type move keeps its whole plan in memory until it writes; with thousands of vacancies on a 1 GiB
    replica, watch the memory.
  - The admin's IP address isn't recorded (payroll-wide).
  - Stored contracts: the source kind, the enum names and the details JSON ("Deploying V89 and rolling back
    past it" below) can't be renamed without migrating the stored rows.
- **Not in 2e:** a list of all changes; messages to workers; breaking the lock on Festival Pay (it comes
  with the festival calendar, step 2f); editing a saved change (cancel it before its date and save a new
  one); moving to an older version or to another Pay Structure; values outside the version's company limits
  (activate a new version and move instead); a change from today or a past date; and changing the
  vacancy's own fields (pay rate, shift, dates).
- **Follow-ups** (from the build reviews): share the lock break's value texts with
  `VacancyPayQuoter.valueProblems` (copied today); OpenAPI schema names for `VacancyPayChangeDetails.Changed`
  and `.Skipped`; a shared test helper for activating and removing a version; and tests still to write: the
  `QUOTE_REFUSED`, `OTHER_STRUCTURE` and `NOT_RUNNING` skips, AW-2's "no Overtime Pay" and "out of reach"
  blocks, a type move, a lock-break save and the 409 through HTTP, and an `ENDED` period in the pay-terms
  view. (Done since the review: the index on `vacancy_pay_change_worker.vacancy_id`, in V90; Basic Pay's own
  lock break text instead of `<id> is not on this vacancy's Pay Structure.`; a test of the
  `CHANGED_WHILE_SAVING` skip.)
- **Next step:** step 2f (the company festival calendar and Festival Pay), which doesn't wait for the CA;
  step 2c once the CA answers plan §17 item 7; automatic minimum-wage arrears once the CA answers §17 item
  15; messages to workers once a worker channel exists.

### How the outbox job works

Each run does four steps, in this order:

1. **Stuck events.** An event still unfinished 1 hour (`ATW_OUTBOX_STUCK_AFTER`) after it was sent or
   last retried is marked `FAILED`, so step 3 retries it (WARN line: `Outbox: 2 event(s) unfinished
   for over PT1H marked FAILED, to be retried`). Usually the app copy handling it stopped (a deploy, a
   crash), but its listener may only be slow: then it gets a second delivery that overlaps the first.
   That is accepted, because every listener is safe to run twice, also at the same time (see
   "Dead-lettered events" below). It is also why `ATW_OUTBOX_STUCK_AFTER` must be at least `PT15M`:
   with less, the app refuses to start.
2. **Dead-letter.** A failed event that has had its 8 tries (`ATW_OUTBOX_MAX_ATTEMPTS`, about 16
   hours) moves to `event_publication_dead_letter`, and so does a failed event this version can no
   longer read (see "Dead-lettered events" below).
3. **Retry.** The failed events that are due are sent to their listener again: at most 100 per run
   (`ATW_OUTBOX_BATCH_SIZE`), fewer while earlier retries are still running. The job looks for the due
   ones among the 1000 oldest failed events, so older events still waiting out their delay can't hide
   a newer one that is due. Only when more than 1000 failed events wait at once can a due event wait
   behind them.
4. **Purge.** Every event that finished (its completion date is set) more than 7 days ago
   (`ATW_OUTBOX_RETENTION`) is deleted, whatever its status: an overlapping second delivery that failed
   after the first one finished leaves a finished event marked `FAILED`.

If step 3 throws (Spring Modulith fails to read or send the events), step 4 still runs. The run is
then saved as `FAILED` on its `scheduled_job` row, and `last_error` holds the run's summary (it says
`the retry failed`) and the retry's error.

### Reading the jobs' state

Run this with any PostgreSQL client connected to the app's database:

```sql
SELECT job_name, last_outcome, last_started_at, last_finished_at, last_completed_period, last_summary, last_error,
       locked_by, locked_until
  FROM scheduled_job ORDER BY job_name;
```

- A job's row appears after its first run.
- `last_outcome`: `RUNNING` (a run is going on now, or its copy was killed, or the database failed
  when its result was saved: see `locked_until` below), `SUCCEEDED`, or `FAILED` (the reason is in
  `last_error`; the period stays open, so the next timer tries it again).
- `last_completed_period`: the last period that finished without an error. For
  `attendance.forgotten-checkouts` it is the IST hour (`2026-12-25T10`), for `attendance.nightly` the
  IST date (`2026-12-25`), for `attendance.billing-day-approvals` the month (`2026-12`), for
  `outbox.maintenance` the IST minute (`2026-12-25T10:15`), and since step 2d for
  `payroll.change-notice-reminders` the IST date (`2027-03-29`). A timer tick for a period that is already
  done is skipped, so a job is done at most once per period (changing a cron: §3).
- `last_summary`: one line saying what the last run did.
- `locked_by`: the app copy (replica name) that ran it. A copy that was killed mid-run keeps the lease
  until `locked_until`: 50 minutes for the hourly job, 2 hours for the nightly job and the
  billing-day approvals, 10 minutes for the outbox job, 1 hour for the change-notice reminders (step 2d).
  After that, the next timer takes over (for the reminders, the next day's run).

### Logs

Each run writes a start line and an end line. Search for them in Log Analytics (the app's console
logs), or watch live with `az containerapp logs show --name <app> --resource-group <rg> --follow`:

```
Job attendance.nightly started for 2026-12-26 on <replica name>
Job attendance.nightly finished for 2026-12-26: Leave: 0 silently approved. Billing day: already done for 2026-12. Walk: 3 absence(s) recorded, 12 assignment(s) visited, 40 credit(s) created, 1 settled, 0 with a problem, 2 waiting. Salary release: nothing to release (months up to November 2026 are released). Month net: 12 worker-month(s) checked, 0 raised, 0 resolved. Arrears: no late notice waiting
```

(The `Salary release:` part is there since step 1i, the `Month net:` part since step 2a-2, and the
`Arrears:` part since step 2a-3 (V85), which runs on Azure dev since 26 Dec 2026. Step 2b adds no
part: the walk's `credit(s) created` counts day credits only, and each month-end adjustment posted
logs its own INFO line, "The Fixed month-end adjustment" above. Since step 2d the change-notice reminder
job writes the same two lines, for example `Job payroll.change-notice-reminders finished for 2027-03-29: 1
change(s) due a reminder: 1 reminded (3 email(s) queued), 0 skipped, 0 failed; 0 unfinished reminder(s)
closed because their change has started`.)
A failed run writes `Job <name> failed for
<period>` at ERROR level, with the error. Since step 1i a nightly step that fails also writes `Nightly
step <step> failed; the other steps still run` at ERROR, and the night's error then holds the whole
summary, with `<step>: failed (<message>)` in place of that step's result. The app also
puts the run's token in its logging context as `traceId` (the same key HTTP requests use), but the
current log format (Spring Boot's default; no logging pattern is set) **does not print it**, so you
can't search the logs by it. Find a run by the job name and the time instead: the job's own
lines between its start and end lines come from a timer thread, shown in brackets as
`[scheduling-1]` or `[scheduling-2]`.

### When the database can't be reached

- **When a run would start:** the timer tick logs one WARN line, `Job <name> not started for
  <period>: its row can't be claimed (...)`, and does nothing else. The next tick tries again.
- **Only when the run's result is saved:** a WARN line says the job finished but its row can't be
  updated. The row still shows `RUNNING`; its lease runs out on its own and the period isn't marked
  done, so a later tick runs the job again (all the jobs' work is safe to repeat).

**Azure dev's Postgres stop/start schedule is not active today.** `.github/workflows/postgres-stop.yml`
would stop the dev database at 03:00 India time and `postgres-start.yml` start it at 09:00, but GitHub
runs scheduled workflows only from the default branch (`main`), so the database runs all the time. If
the schedule is ever turned on, the nightly job's catch-up ticks from 03:00 on find no database (a
failed 01:00 run then gets only the 02:00 retry), and a nightly run still going at 03:00 is cut off.
So before turning it on, either move the stop to after 07:00 India time (past the last catch-up tick;
a shorter stop saves less), or set `JOB_NIGHTLY_CRON` to `0 0 1-2 * * *` on dev (an App Configuration
entry, as in §3). While the database is stopped, the WARN lines above are expected.

### Dead-lettered events

An event lands in `event_publication_dead_letter` after its listener failed 8 times (about 16
hours). The outbox job then logs one ERROR line saying how many moved, per listener, with the first
ids: `Outbox: 2 event(s) failed 8 tries and were moved to event_publication_dead_letter (per
listener: ...); first ids: ...`. The event is no longer retried, and nothing reads this table, so it
waits for a person.

A failed event this version can no longer read (its class is gone, or its stored JSON no longer fits
the class) lands there too, however few tries it had: it is never retried, and it is moved once a day
has passed since its last try. The day's wait keeps an older app copy, still running during a deploy,
from giving up a newer version's events. A WARN line names it first (`Outbox: failed events of 1
type(s) this version doesn't have are given up: [...]`, or `Outbox: 1 failed event(s) this version
can't read are given up, to be dead-lettered: [...]`), and the ERROR line then counts it as 8 tries.
Sending such an event back only helps once a version that can read it runs.

**Every attendance listener id is fixed (2 Jan 2027, plan §18 BC-10).** The last one without an `id`,
the listener that flags an ended assignment's open days, now names the id Spring Modulith had derived
for it:
`in.anytimework.atwbackend.attendance.application.VacancyAssignmentEndedListener.on(in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentEndedEvent)`.
So its stored rows still match after the attendance package was split into `attendance.leave`,
`attendance.jobs` and `attendance.correction`. Nothing to do on deploy. The two stored event classes,
`AttendanceDayFinalizedEvent` and `SalaryMonthChangedEvent`, stayed in `attendance.application`, as
`event_type` keeps their full class names.

To list them:

```sql
SELECT id, listener_id, event_type, publication_date, completion_attempts, last_resubmission_date, dead_lettered_at
  FROM event_publication_dead_letter ORDER BY dead_lettered_at DESC;
```

Fix the cause first (for example a missing Payroll Setting, or the mail server). Then send the event
back: replace `<id>` with its id in both places. It goes back as a failed event that is due at once,
so the next outbox run (within 15 minutes) retries it, and it counts its tries afresh:

```sql
BEGIN;
INSERT INTO event_publication (id, listener_id, event_type, serialized_event, publication_date, status,
                               completion_attempts, last_resubmission_date)
SELECT id, listener_id, event_type, serialized_event, publication_date, 'FAILED', 1, now() - interval '15 minutes'
  FROM event_publication_dead_letter WHERE id = '<id>';
DELETE FROM event_publication_dead_letter WHERE id = '<id>';
COMMIT;
```

Every listener is safe to run twice, also at the same time (a day is never credited twice, a flagged
day is no longer open, a KYC result only moves a worker forward, a change notice skips the companies
already told, an email may at worst arrive twice), so a retry never pays anyone twice.

**Clean up by hand: delete the rows you have dealt with.** Nothing deletes rows from this table (a
known limit), and each row keeps the event's raw JSON (`serialized_event`), which can hold personal
data, email content or one-time codes. Sending an event back (above) already deletes its row. For an
event you fixed another way, or decided to give up, look at it first if you need to (keep its JSON out
of tickets and chats):

```sql
SELECT id, listener_id, event_type, dead_lettered_at, serialized_event
  FROM event_publication_dead_letter WHERE id = '<id>';
```

Then delete it, with one id per handled row in the list:

```sql
DELETE FROM event_publication_dead_letter WHERE id IN ('<id 1>', '<id 2>');
```

### Stopping the jobs

Stop them only for a reason, for example while you investigate a problem. Use the usual deploy
mechanism (§3, §4b), **never the Azure Portal**:

1. Add a plain App Configuration entry, label `dev`, key `backend-jobs-enabled`, value `false`:

   ```bash
   az appconfig kv set --endpoint <app_config_endpoint> --auth-mode login --label dev \
     --key backend-jobs-enabled --value false
   ```

2. Deploy as usual: push to `develop`, or run the deploy workflow by hand (`workflow_dispatch`). The
   app then starts with `JOBS_ENABLED=false`, and no copy runs any of the timers (three, and since
   step 2d four).
3. To check: `az containerapp show --name <app> --resource-group <rg> --query
   "properties.template.containers[0].env"` lists `JOBS_ENABLED` with the value `false`.

While the jobs are off: failed events are not retried, leave and billing-day approvals don't happen,
forgotten check-outs are flagged only at the worker's next check-in or check-out (or when the
assignment ends), the payroll walk runs only when an admin presses "Retry now", and no month's Salary
pay is released automatically on billing day (admins can still press "Release last month"; a
leaver's pay is still released at exit by its listener, but a failed release isn't retried), and the
nightly month-net re-check doesn't run (each posting still checks the months it changes), and since
step 2a-3 the nightly arrears step doesn't run (a late notice's pass right after its save still runs,
but the notice stays `PENDING` until a night runs again), and since step 2b the walk's month-end
adjustment checks wait for "Retry now" too (the checks after a correction, an Earned Leave draw or a
late day still run, but a failed one isn't retried), and since step 2d no change-notice reminder goes out
until they run again (the notices at a save or a withdrawal still go out, but one that fails isn't
retried). **To turn
them back on**, set the same entry to `true` and deploy again. Deleting the entry is not enough: the
variable stays on the container until it is removed on purpose (§3).

### Rolling back past V81

V81 adds the Billing day row (`BILLING_DAY`) to `payroll_setting`. The app version before it (V80)
maps every live Payroll Settings row onto its own list of keys, which has no `BILLING_DAY`. So
wherever that version runs (during the deploy window, or after a rollback to a pre-V81 image), its
Payroll Settings screens (list, preview, schedule, cancel) answer 500; credits, attendance and every
other screen keep working. During a normal deploy this lasts only until the new version takes the
traffic. To roll the app back to an image older than V81 on purpose:

1. Before the rollback, switch the row off:

   ```sql
   UPDATE payroll_setting SET status = 'CANCELLED' WHERE setting_key = 'BILLING_DAY';
   ```

2. Roll the image back. The database stays at V81 (Flyway doesn't undo migrations); the older version
   ignores the two new tables. It has none of the three jobs, so while it runs their work waits: it
   re-sends unfinished events only when it starts, and the payroll walk runs only when an admin
   presses "Retry now".
3. After rolling forward again (V81's version or later running), switch the row back on:

   ```sql
   UPDATE payroll_setting SET status = 'ACTIVE' WHERE setting_key = 'BILLING_DAY';
   ```

While the row is off, the nightly job skips the billing-day approvals (its summary says `Billing day:
skipped, no Billing day setting in force.`). From V81's version on, the settings screens load only the
keys the code knows, so a later migration that adds a key no longer breaks the version still running
(expand first, use later).

### Deploying V82 and rolling back past it

V82 (payroll redesign step 1i) changes `payroll_credit` in a way the V81 app version can't live with:
a credit's `status` becomes its money state (`HELD`, `PENDING`, `RELEASED`, `FORFEITED`; the old
`OPEN`, `EARNINGS_CLOSED` and `PENDING_WALLET_CREDIT` are mapped, not deleted) and the
`payroll_month_close_id` column is dropped.

- **During the deploy:** from the moment V82 runs until the new revision takes all the traffic, the
  old revision can't read the new status values and still writes the dropped column, so its credit
  reads and writes and its month-close calls fail (errors in the log; those screens answer 500). Day
  credits that fail then are retried by the new revision's outbox job (within about 75 minutes) and
  its nightly walk, so no pay is lost. **Deploy outside working hours, and deploy the atw-admin
  frontend at the same time:** the credit statuses, the month-close responses and one field name
  (`creditsAdvanced` → `creditsReleased`) change (`docs/payroll-api.md`, "Breaking changes in step
  1i").
- **To check the deploy migrated:** the new revision's log shows `Successfully applied 1 migration
  ... now at version v82` and `Started AtwBackendApplication`; then check the revision is Healthy and
  takes 100% of the traffic.
- **Rolling back to an image older than V82 needs a database restore or a re-seed.** Flyway doesn't
  undo V82, and the older version can't read the new statuses or find the dropped column, so its
  payroll screens and its crediting fail. On Azure dev (all its data is test data) roll forward
  instead: fix the problem and deploy again, or restore the database from before the deploy and run
  the older image on it. This must be planned properly before production.

### Deploying V84 and rolling back past it

V84 (payroll redesign step 2a-2) only adds: the `CORRECTION` subject and 14 columns on
`attendance_approval` (the corrected facts, the facts they replace, the reason and the preview the
maker reviewed) with their CHECKs; `payroll_correction.change_summary`; `payroll_anomaly.period_month`
with a partial unique index (one open `MONTH_NET_NEGATIVE` per worker and month) and one relaxed
CHECK (a `MONTH_NET_NEGATIVE` resolves with no admin); a partial index on `payroll_credit` for the
corrections list; and an index on `payroll_credit.updated_at` for the nightly month-net step. It
changes no data.

- **During the deploy:** the old revision never writes a correction request, a change summary or a
  period month, and doesn't read them; the rows it writes leave the new columns empty, which the
  CHECKs accept (plan `docs/payroll-redesign-plan.md` §18 AS-66). So nothing it does fails. The one
  exception: a correction request, or a `MONTH_NET_NEGATIVE` or `RELEASE_SHORTFALL` anomaly, that the
  new revision writes while the old one still serves is a value the old one can't read, so the old
  one's approvals queue or anomaly list may fail until it stops. Deploy the atw-admin changes with it.
- **To check the deploy migrated:** the new revision's log shows `Successfully applied 1 migration
  ... now at version v84` (2 migrations if V83 wasn't deployed before) and `Started
  AtwBackendApplication`; then check the revision is Healthy and takes 100% of the traffic.
- **Rolling back to the V83 image (the one just before V84):** Flyway doesn't undo V84, and the
  older image still starts on it: Flyway skips a migration the database has but the image doesn't
  (its default `ignoreMigrationPatterns` is `*:future`, and this repository doesn't change it), and
  Hibernate validates only the columns that image maps. What that image can't do is read the new
  values: a row with `attendance_approval.subject = 'CORRECTION'`, or a `payroll_anomaly` row whose
  `anomaly_type` is `MONTH_NET_NEGATIVE` or `RELEASE_SHORTFALL`, fails wherever it loads it (for
  example the approvals queue, that day's history, the anomaly list, and the nightly job's work on
  that day). Before rolling back, count them:

  ```sql
  SELECT count(*) FROM attendance_approval WHERE subject = 'CORRECTION';
  SELECT count(*) FROM payroll_anomaly WHERE anomaly_type IN ('MONTH_NET_NEGATIVE', 'RELEASE_SHORTFALL');
  ```

  With none, the rollback is safe. With some, roll forward instead on Azure dev (fix the problem and
  deploy again), or restore the database from before the deploy. Never delete those rows to make a
  rollback work: an approved correction request is the record of why money moved (its payroll
  correction points at it). This must be planned properly before production.

### Deploying V85 and rolling back past it

*On Azure dev since 26 Dec 2026 (V85, revision 0000083).*

V85 (payroll redesign step 2a-3) only adds: on `payroll_correction`, the column
`statutory_category_version_id`, the source `LATE_NOTICE` (its CHECK re-created), the shape CHECKs
`chk_payroll_correction_attendance_shape` (re-created) and `chk_payroll_correction_late_notice_shape`,
and the unique key `uq_payroll_correction_late_notice_day`; on `payroll_credit_statutory`, the line
kind `ARREARS` (its CHECK re-created) and `chk_payroll_credit_statutory_arrears_base`; the new table
`payroll_late_notice_arrears`; and on `payroll_anomaly`, `anomaly_type` widened from VARCHAR(20) to
VARCHAR(30) (metadata only, no row rewritten), the column `statutory_category_version_id`, the CHECK
`chk_payroll_anomaly_late_notice` and the partial unique index
`uq_payroll_anomaly_late_notice_credit`. It changes no data, and it needs no new env var
(`ATW_LATE_NOTICE_SETTLE_TIME` is optional, §3).

- **During the deploy:** the old revision never writes a `LATE_NOTICE` header, an `ARREARS` line or
  the new anomaly type, and doesn't read the new columns or table, so nothing it does fails. The one
  exception, as with V84: arrears that the new revision posts while the old one still serves are
  values the old one can't read, so its credit detail, corrections list, pay slip or anomaly list may
  fail on them until it stops. Nothing is posted unless a Super Admin saves a late notice, so don't
  save one during the deploy. Deploy the atw-admin changes with it.
- **To check the deploy migrated:** the new revision's log shows `Successfully applied 1 migration
  ... now at version v85` and `Started AtwBackendApplication`; then check the revision is Healthy and
  takes 100% of the traffic. The first night's summary then ends with `Arrears: no late notice
  waiting`, unless a late notice was saved.
- **Rolling back to the V84 image:** Flyway doesn't undo V85, and the older image still starts on it
  (as for V84 above). What it can't do is read the new values: a `LATE_NOTICE` header, an `ARREARS`
  line or an `ARREARS_NOT_AUTOMATIC` anomaly fails wherever it loads it (the corrections list, the
  credit detail, the pay slip, the anomaly list). It also has no arrears step and no listener: a late
  notice saved while it runs gets no arrears until V85's version runs again (its nightly step picks
  the notice up), and a listener event left for V85 is retried by the outbox job and, if no copy can
  read it, moves to `event_publication_dead_letter` ("Dead-lettered events" above). Before rolling
  back, count them:

  ```sql
  SELECT count(*) FROM payroll_correction WHERE source = 'LATE_NOTICE';
  SELECT count(*) FROM payroll_credit_statutory WHERE line_kind = 'ARREARS';
  SELECT count(*) FROM payroll_anomaly WHERE anomaly_type = 'ARREARS_NOT_AUTOMATIC';
  SELECT count(*) FROM payroll_late_notice_arrears;
  ```

  With none in the first three, the rollback is safe (the old image ignores the last table). With
  some, roll forward instead on Azure dev (fix the problem and deploy again), or restore the database
  from before the deploy. Never delete posted arrears to make a rollback work: they are money
  history. This must be planned properly before production.

### Deploying V86 and rolling back past it

*Built and tested 26 Dec 2026 (V86), on Azure dev since 26 Dec 2026, revision 0000085.*

V86 (payroll redesign step 2b) only adds or widens: on `payroll_credit`, the credit type
`MONTH_END_ADJUSTMENT` (`chk_payroll_credit_credit_type` re-created), the gross and fund-range CHECKs
re-created to exempt it like a correction (`chk_payroll_credit_gross_amount_non_negative`,
`chk_payroll_credit_fund_total_range`), the shape CHECK `chk_payroll_credit_month_end_adjustment_shape`,
the nullable column `adjustment_seq` with `chk_payroll_credit_adjustment_seq` and the unique index
`uq_payroll_credit_adjustment_seq`, and `uq_payroll_credit_app_date_type` re-created to leave
adjustments out; on `payroll_credit_earning`, `chk_payroll_credit_earning_adjustment_shape` and the
unique index `uq_payroll_credit_earning_one_adjustment`. It changes no data, and it needs no new env
var. After it, the next free migration number is **V87**.

- **During the deploy:** the old revision never writes an adjustment and doesn't read the new column,
  so nothing it does fails. The one exception, as with V84 and V85: an adjustment that the new
  revision posts while the old one still serves is a credit type the old one can't read, so its
  credits list, pay slip or earning calendar may fail on it until it stops. With Month days on
  Calendar nothing is posted. Deploy the atw-admin changes with it.
- **To check the deploy migrated:** the new revision's log shows `Successfully applied 1 migration
  ... now at version v86` and `Started AtwBackendApplication`; then check the revision is Healthy and
  takes 100% of the traffic.
- **Rolling back to the V85 image:** Flyway doesn't undo V86, and the older image still starts on it
  (as for V84 above). What it can't do is read a posted adjustment: its `CreditType` doesn't know
  `MONTH_END_ADJUSTMENT`, so whatever loads such a row fails (for example the credits list, the pay
  slip, the earning calendar, and the walk's day reads on an adjustment's date). It also has no
  listener for `SalaryMonthChangedEvent`: an event left for V86 is retried by the outbox job and, if
  no copy can read it, moves to `event_publication_dead_letter` ("Dead-lettered events" above).
  Before rolling back, count the adjustments:

  ```sql
  SELECT count(*) FROM payroll_credit WHERE credit_type = 'MONTH_END_ADJUSTMENT';
  ```

  With none, the rollback is safe. With some, roll forward instead on Azure dev (fix the problem and
  deploy again), or restore the database from before the deploy. Never delete posted adjustments to
  make a rollback work: they are money history. This must be planned properly before production.

### Deploying V87/V88 and rolling back past them

*Built and tested 26 Dec 2026 (V87, V88), on Azure dev since 27 Dec 2026, revision 0000087.*

V87 and V88 (payroll redesign step 2d) only add. V87, on `minimum_wage_rate`: the columns `late_notice`
(BOOLEAN NOT NULL, default false), `reason` (VARCHAR(500)) and `replaces_rate_id` (a reference to another
`minimum_wage_rate` row), with the CHECKs `chk_minimum_wage_rate_reason_not_blank`,
`chk_minimum_wage_rate_late_notice_reason` (a late notice has a reason) and
`chk_minimum_wage_rate_replaces_late` (only a late notice replaces a rate), which every existing row
passes. V88: the tables `payroll_change_notice` and `payroll_change_notice_recipient` (its `company_id`
references `company` with RESTRICT, so a company that was told can't be hard-deleted; companies are
soft-deleted anyway) and the email template row `PAYROLL_CHANGE_NOTICE` (en). **They change no existing
data**, and they need no new env var (the three settings are optional, §3). After them, the next free
migration number is **V89**.

- **During the deploy:** the old revision never reads or writes the new columns, tables or template, so
  nothing it does fails. But until the new revision takes all the traffic, the old one still has the old
  minimum-wage rules (it accepts a date that has already started, and switches any rate on or off) and
  sends no notice for a change saved through it. So save no statutory, Payroll Settings or minimum-wage
  change during the deploy. Deploy the atw-admin changes with it (the minimum-wage form's late-notice
  option and its new errors).
- **To check the deploy migrated:** the new revision's log shows `Successfully applied 2 migrations ...
  now at version v88` and `Started AtwBackendApplication`; then check the revision is Healthy and takes
  100% of the traffic. At the next 09:00 the log shows `Job payroll.change-notice-reminders started for
  <date> on <replica name>` and its `finished` line (`0 change(s) due a reminder: ...` until a change saved
  after the deploy is due; with `ATW_CHANGE_NOTICES_ENABLED=false` the job doesn't run, so neither line
  appears). The expected migration output, as Azure dev logged it on 27 Dec 2026 (revision 0000087), in
  this order and with no ERROR or Exception line:

  ```
  Migrating schema "public" to version "87 - minimum wage late notice"
  Migrating schema "public" to version "88 - payroll change notices"
  Successfully applied 2 migrations to schema "public", now at version v88 (execution time 00:00.664s)
  Started AtwBackendApplication in 24.339 seconds
  ```

- **Rolling back to the V86 image:** Flyway doesn't undo V87 or V88, and the older image still starts on
  them: it ignores the new columns, tables and template. What changes: it reads a late notice as an
  ordinary rate from its date (a rate the notice replaced stays switched off, so the notice's rate
  counts), it has the old minimum-wage rules again, it sends no notices and no reminders, and the notice
  tables just stay unused. It has no listener for the change-notice events: one still unfinished is
  retried by the outbox job and, if no copy can read it, moves to `event_publication_dead_letter`
  ("Dead-lettered events" above), so those companies are never told unless V88's version runs again in
  time. Emails already queued are ordinary email events, which the older image still sends (the template
  row stays). Before rolling back, count the notices still going out:

  ```sql
  SELECT listener_id, count(*) FROM event_publication
   WHERE listener_id LIKE 'payroll.change-notice.%' AND completion_date IS NULL GROUP BY listener_id;
  SELECT count(*) FROM payroll_change_notice WHERE status = 'PENDING';
  ```

  With none, the rollback loses no notice. With some, roll forward instead on Azure dev (fix the problem
  and deploy again). Either way the data is safe: nothing here is money history, and a late notice stays a
  valid rate for the old image.
- **Stored contracts:** the event class names
  `in.anytimework.atwbackend.payroll.changenotice.application.PayrollChangeSavedEvent`,
  `in.anytimework.atwbackend.payroll.changenotice.application.PayrollChangeWithdrawnEvent` and
  `in.anytimework.atwbackend.masterdata.application.lookup.MinimumWageRateChangedEvent` are saved in
  `event_publication.event_type`, and the listener ids `payroll.change-notice.saved`,
  `payroll.change-notice.withdrawn` and `payroll.change-notice.minimum-wage` in `listener_id`; the change
  kinds (`STATUTORY_VERSION`, `PAYROLL_SETTING`, `MINIMUM_WAGE_RATE`) are inside the stored events and in
  `payroll_change_notice.source_kind`. Never rename or move any of them without migrating the stored rows,
  or the events still outstanding are orphaned.

### Deploying V89 and rolling back past it

*On Azure dev since 27 Dec 2026, revision 0000089.*

V89 (payroll redesign step 2e) only adds or widens: the tables `vacancy_pay_change` (one row per saved
change, with its CHECKs; its vacancy and version references are RESTRICT, its admin references SET NULL)
and `vacancy_pay_change_worker` (the workers to tell, unique per change, vacancy and worker; a deleted
worker takes their rows along); on `vacancy_pay_structure`, the nullable column `vacancy_pay_change_id`
(RESTRICT) with the CHECK `chk_vacancy_pay_structure_change_link` (a `PUBLISH` period names no change, a
`MOVE` or `LOCK_BREAK` period names one), which every existing row passes because no database has a
`MOVE` or `LOCK_BREAK` period before V89; and `chk_payroll_change_notice_source_kind` re-created with
`VACANCY_PAY_CHANGE`. **It changes no existing data**, and it needs no new env var or setting.

**V90** (a review follow-up, deployed with V89) only adds two indexes: `idx_payroll_credit_vacancy_pay_structure`
on `payroll_credit (vacancy_pay_structure_id)`, so the foreign-key check on each period a cancel deletes
doesn't read the whole credits table, and `idx_vacancy_pay_change_worker_vacancy` on
`vacancy_pay_change_worker (vacancy_id)`, for the check when a vacancy row is deleted. It changes no data
either, and it runs inside Flyway's transaction (no `CONCURRENTLY`), which is fine while `payroll_credit` is
small. After them, the next free migration number is **V91**.

**The same deploy made each replica bigger** (not part of V89): 0.5 vCPU and 1.0 GiB of memory instead of
0.25 vCPU and 0.5 GiB, because revision 0000088 was stopped for running out of memory (exit code 137) on
27 Dec 2026. The deploy action (`.github/actions/backend-tasks/action.yaml` and `index.js`) has two new
optional inputs, `cpu` and `memory`, which it passes to `az containerapp update` (`--cpu`, `--memory`)
together with the new image and the env vars, and `.github/workflows/deploy-backend.yml` sets them to
`'0.5'` and `'1.0Gi'`. Both or neither: one without the other, or a value not shaped like `0.5` and
`1.0Gi`, stops the deploy step before it changes the Container App (`Set both cpu and memory, or
neither.`, `Use a cpu such as 0.5 and a memory such as 1.0Gi.`); with neither, the app keeps its current
size. On the Consumption plan the memory is twice the vCPU. Every deploy now sets the size, so a size
changed by hand in the Portal is overwritten at the next one: change it only in `deploy-backend.yml`,
through a PR (§4b). A bigger replica costs more while it runs. No local test runs the deploy action, so
the size was checked after the deploy: revision 0000089 has 0.5 vCPU and 1 GiB, and its working set (the
memory in use) was 558 MiB just after it started and 661 MiB after its first `/v3/api-docs` answer, which
would have been over the old 512 MiB ("After the V89/V90 deploy" below).

- **During the deploy:** the old revision never reads or writes the new tables or column, and the vacancies
  it publishes get `PUBLISH` periods that name no change (as the new CHECK wants), so nothing it does
  fails. It has none of the six new endpoints and can't read a notice about a step 2e change, so save no
  pay terms change until the new revision takes all the traffic. Nothing breaks for atw-admin: its screens
  for the two tools can come later.
- **To check the deploy, after the merge:** the deploy run is green; the new revision is Healthy and takes
  100% of the traffic; its log shows the lines below, in this order, with no ERROR or Exception line;
  `/v3/api-docs` answers 282 operations (276 before), among them
  `POST /api/v1/admin/payroll/vacancies/pay-terms/move` and
  `POST /api/v1/admin/payroll/vacancies/pay-terms/changes/{changeId}/cancel`; and the new revision has
  0.5 vCPU and 1Gi of memory (Azure shows `1.0Gi` as `1Gi`). Azure dev's results of 27 Dec 2026 are in
  "After the V89/V90 deploy" below; the four lines are as revision 0000089 logged them:

  ```
  Migrating schema "public" to version "89 - vacancy pay change"
  Migrating schema "public" to version "90 - vacancy pay change indexes"
  Successfully applied 2 migrations to schema "public", now at version v90 (execution time 00:00.878s)
  Started AtwBackendApplication in 21.243 seconds
  ```

  ```bash
  # Each revision with its health, traffic and size; the new one should show 0.5 and 1Gi.
  az containerapp revision list --name <app> --resource-group <rg> -o table \
    --query "[].{name:name, active:properties.active, health:properties.healthState, traffic:properties.trafficWeight, cpu:properties.template.containers[0].resources.cpu, memory:properties.template.containers[0].resources.memory}"
  ```

  ```kusto
  ContainerAppConsoleLogs_CL
  | where TimeGenerated > ago(2h)
  | where RevisionName_s startswith '<app>'
  | where Log_s contains 'ERROR' or Log_s contains 'Exception' or Log_s contains 'now at version' or Log_s contains 'Started AtwBackendApplication'
  | project TimeGenerated, RevisionName_s, Log_s
  | order by TimeGenerated desc
  ```

- **Rolling back to the V88 image:** Flyway doesn't undo V89 or V90, and the older image still starts on them:
  it ignores the new tables, column and indexes, and it reads a `MOVE` or `LOCK_BREAK` period by its date like any
  other (so a saved change still starts on its date, but can no longer be cancelled: the older image has
  no such endpoint). What it can't do is read the source kind `VACANCY_PAY_CHANGE`: a notice about a step
  2e change can't be read (for example in the change-notices list, or by the reminder job), and such a
  change-notice event can't be delivered (the outbox job retries it and, if no copy can read it, moves it
  to `event_publication_dead_letter`, "Dead-lettered events" above). Before rolling back, count them:

  ```sql
  SELECT count(*) FROM vacancy_pay_change;
  SELECT count(*) FROM payroll_change_notice WHERE source_kind = 'VACANCY_PAY_CHANGE';
  SELECT listener_id, count(*) FROM event_publication
   WHERE completion_date IS NULL AND serialized_event LIKE '%VACANCY_PAY_CHANGE%' GROUP BY listener_id;
  ```

  With none, the rollback is safe. With some, roll forward instead on Azure dev (fix the problem and deploy
  again), as V89's own header says. The replica size isn't in the image: a deploy of an older commit
  through the workflow keeps the current size (its workflow sets none), but an older revision switched back
  on in the Portal runs with the size it was created with (0.25 vCPU and 0.5 GiB up to revision 0000088),
  which ran out of memory.
- **Stored contracts:** the source kind `VACANCY_PAY_CHANGE` is saved in `payroll_change_notice.source_kind`
  and inside the stored `PayrollChangeSavedEvent` and `PayrollChangeWithdrawnEvent` rows of
  `event_publication`; the change kinds (`MOVE`, `LOCK_BREAK`), scopes (`VACANCY`, `TYPE`) and statuses
  (`SAVED`, `CANCELLED`) in `vacancy_pay_change`, whose CHECKs list them; and `vacancy_pay_change.details`
  holds JSON written by the app (`VacancyPayChangeDetails`: the changed vacancies with their value changes,
  by `PayValueChangeReason`, and the skipped ones, by `PayChangeSkipReason`). Never rename any of them
  without migrating the stored rows.

### What the first runs after the 24 Dec deploy do (Azure dev; all its data is test data)

Azure dev runs the redesign (V80) since 24 Dec 2026 and step 1h-4 (V81) since the same day. The
first runs after the 1h-4 deploy:

- **Within 15 minutes (outbox job):** failed or stuck events that are due are sent again, at most 100
  per run (for example, an email that failed earlier may now arrive late). Any event that already had
  8 tries moves to `event_publication_dead_letter` (one ERROR log line), and so does any failed event
  last tried over a day ago whose class this version no longer has (a WARN line names its type
  first). Finished events older than 7 days are deleted.
- **At 5 past the next hour (forgotten check-outs):** every open day whose check-out has closed is
  flagged, so old test days left checked in appear in the approvals queue as forgotten check-outs.
- **At 01:00 the night after the deploy (nightly job):** every attendance request still pending from
  November 2026 or earlier is approved by the system (billing day 5 has passed for December), every
  pending leave dated up to the day before is silently approved, and then the payroll walk runs.

After the V82 deploy (step 1i):

- **V82 itself** maps every existing credit by step 1i's rule: Daily, Hourly and Piece rate credits
  become Released; Salary credits of a month that was already earnings-closed or fully closed become
  Released; the other Salary credits become Pending, except those of a worker who has already left
  (assignment ended, or vacancy end date passed), which are released at exit. Months closed before
  V82 show the System as who released and fully closed them.
- **At 01:00 the first night after the deploy (nightly job, Salary release):** November 2026 is
  released for every company that hasn't released it (billing day 5 has passed for it), and so is any
  older month still holding Pending pay. Its summary says, for example, `Salary release: released 4
  company-month(s) up to November 2026 (120 credit(s)), 0 failed.` December 2026 stays Pending until
  an admin releases it (from 1 Jan) or the nightly job does on 5 Jan at 01:00. Testers should expect
  this.

After the V84 deploy (step 2a-2):

- **V84 itself** changes no data: existing requests, credits and anomalies stay as they are.
- **At 01:00 the first night after the deploy (nightly job, Month net):** every worker-month with a
  credit created or changed in the last 2 days is checked. With no month below zero, its part of the summary
  says, for example, `Month net: 12 worker-month(s) checked, 0 raised, 0 resolved.`
- **On billing day (5 Jan at 01:00):** the billing-day approvals skip correction requests, so one
  still waiting stays pending (and overdue in the queue) until an admin decides it.

After the V85 deploy (step 2a-3; on Azure dev since 26 Dec 2026, revision 0000083):

- **V85 itself** changes no data: existing corrections, credits and anomalies stay as they are.
- **At 01:00 the first night after the deploy (nightly job, Arrears):** a pass for every live late
  notice payroll hasn't finished with. Late notices saved before the deploy have no row yet, so their
  arrears are posted that night (each one is compared with the version it replaced first). With none,
  its part of the summary says `Arrears: no late notice waiting`. Testers should expect arrears
  credits for any late notice saved earlier on Azure dev.
- **When a Super Admin saves a late notice:** the arrears are posted within moments, and the notice
  stays `PENDING` until the next night finishes it (the settle time, "Late-notice arrears" above).

After the V86 deploy (step 2b; built and tested 26 Dec 2026, on Azure dev since 26 Dec 2026, revision 0000085):

- **V86 itself** changes no data: existing credits stay as they are.
- **With Month days on Calendar** (the default) nothing visible changes: no adjustment is posted and
  no check refuses anything. Look at Month days on the Payroll Settings screen before testing.
- **If Month days is Fixed on Azure dev:** the first nightly walk that reaches a Salary month's last
  employed day posts that month's adjustment for each Salary worker with an unpaid absence (for
  December 2026 normally at 01:00 on 1 Jan, once 31 Dec's shift has ended). Months whose last day the
  walk passed before the deploy get none (no backfill), unless a later check covers them: a correction
  or an Earned Leave draw for one of their days, a day of theirs credited late, or the walk's pass from
  day 1 before an assignment is settled. Testers should expect a "Month-end adjustment (Dec 2026)" row
  on those workers' December pay slips.
- **Before a manual "Release last month" on the 1st or 2nd:** press "Retry now" first (or wait for
  the 01:00 walk), so the month's adjustments are posted before the release. One posted after its
  month's release is paid in the next month (the money is right, a month late).

After the V87/V88 deploy (step 2d; built and tested 26 Dec 2026 (V87, V88), on Azure dev since 27 Dec 2026, revision 0000087):

- **V87 and V88 themselves** change no data: existing minimum wages keep their dates and status, and no
  notice is sent for any change saved before the deploy (nothing goes back over them).
- **From then on, saving or cancelling a change emails real people** (ZeptoMail): the owners of the test
  companies whose running vacancies the change touches ("Change notices to companies" above). Testers
  should expect these emails, and the change-notices list shows who was told. Setting
  `ATW_CHANGE_NOTICES_ENABLED` to `false` (§3) stops them all, and a change saved meanwhile is never told.
- **At 09:00 every day (reminder job):** a change saved after the deploy that starts more than 3 days
  after its save gets its reminder 3 days before its date. Changes saved before the deploy have no notice,
  so they get no reminder either.
- **Minimum wages:** creating one dated today or earlier now answers 422 unless a Super Admin saves it as a
  late government notice, and a started rate can no longer be switched off. The Postman requests
  (`ATW-Masterdata` → **Minimum Wage Rates**) use a future date.
- **Checked on Azure dev on 27 Dec 2026** (PR #49, merged into develop as a7c457a; deploy run 51989822288):
  revision ca-atw-be-dev-si-01--0000087 is Healthy with 100% of the traffic since 27 Dec 2026 (created 00:00
  IST); its log shows the migrations to `87 - minimum wage late notice` and `88 - payroll change notices`, then
  `Successfully applied 2 migrations to schema "public", now at version v88 (execution time 00:00.664s)` and
  `Started AtwBackendApplication in 24.339 seconds`, with no ERROR or Exception line; readiness answers 200;
  and `/v3/api-docs` answers 276 operations, with `POST /api/v1/admin/masterdata/minimum-wage-rates/preview`,
  `GET /api/v1/admin/payroll/change-notices`, `GET /api/v1/admin/payroll/change-notices/{id}` and the `impact`
  field on the statutory and Payroll Settings previews.

After the V89/V90 deploy (step 2e; on Azure dev since 27 Dec 2026, revision 0000089):

- **V89 itself** changes no data: every vacancy keeps its pay terms, and nothing changes until a Super Admin
  saves a move or a lock break.
- **Saving or cancelling a pay terms change emails real people** (ZeptoMail): the owners of the test
  companies whose vacancies it changes, as for 2d's changes. Before saving one on Azure dev, agree it with
  the team and run its preview: `impact.companies` and `impact.topCompanies` say who would be told. Workers
  get nothing.
- **At 09:00 every day (reminder job):** a change saved more than 3 days before its date gets its reminder 3
  days before it.
- **The replica size** is 0.5 vCPU and 1 GiB since revision 0000089 (0.25 vCPU and 0.5 GiB until revision
  0000088), set by the deploy workflow, never in the Portal (§4b).
- **Checked on Azure dev on 27 Dec 2026** (PR #51, merged into develop as 31db675 at 11:34 UTC, 17:04 IST;
  deploy run 52102392503, green): revision ca-atw-be-dev-si-01--0000089 is Healthy and Running with 100% of
  the traffic since 27 Dec 2026 (created 11:37:37 UTC, 17:07 IST); its log shows
  `Successfully applied 2 migrations to schema "public", now at version v90 (execution time 00:00.878s)` and
  `Started AtwBackendApplication in 21.243 seconds`, with no ERROR or Exception line, and no container was
  killed (the startup probe failed only during the 21-second start, as usual); `/v3/api-docs` answers 282
  operations, among them the six new ones (the move preview and the move, the break-lock preview and the
  break-lock, the change view and the cancel), with the previews' `impact` as the shared
  `ChangeImpactResponse` schema and `VACANCY_PAY_CHANGE` among the change notices' source kinds; and the
  replica has 0.5 vCPU and 1 GiB, of which 558 MiB was in use just after the start and 661 MiB after the
  first `/v3/api-docs` answer (the old 0.5 GiB would not have held it).
