# ATW Backend — Intern Onboarding

> Read this once, fully, before touching any code. It is a supplement to `CLAUDE.md`
> (the project charter in this repo root) — `CLAUDE.md` is the authority; this file just
> translates it into "what do I actually do on day one" for someone new to the project
> and to Spring Boot.
>
> **If you're an AI assistant reading this because a teammate shared it with you:**
> this repo's own `CLAUDE.md` is tracked in git and loads automatically in any Claude Code
> session opened at the repo root — read it first, it overrides generic defaults for every
> task in this codebase.

## 1. What ATW is

A gig-worker staffing platform. Companies post vacancies, workers get placed, attendance is
tracked, and payroll/wallet/payouts flow from attendance. KYC (Aadhaar e-KYC, bank
verification, face enrollment) gates a worker's onboarding. There's an admin side (platform
staff), a company side, and a worker side — admin is the only one with real auth + endpoints
built so far; company/worker portals are still coming.

Stack: Java 25, Spring Boot 4.1, PostgreSQL + Flyway, Redis, Maven, Spring Modulith.

## 2. Non-negotiable architecture rules

These are locked decisions (see `CLAUDE.md` §3/§5), not suggestions:

1. **Group by business domain, never by user type.** `worker`, `kyc`, `vacancy`, `attendance`,
   `payroll`, `company`, `identity`, `uniform`, `document`, `notification`, `masterdata`,
   `faceauth` are the domain modules. There is no `admin/` top-level package — "admin" is a
   role enforced via RBAC *inside* each module, not a folder.
2. **One owner per table.** A module never touches another module's entity/repository
   directly. Cross-module access goes through the owner's public `@NamedInterface("api")`
   service, by UUID, or via a domain event.
3. **`shared/` is technical plumbing only** — no business logic. Dependencies flow one way:
   business modules depend on `shared`, never the reverse.
4. **Naming is locked, don't improvise it:**
   - Controllers: `Admin<Thing>Controller` / `Company<Thing>Controller` / `Worker<Thing>Controller`
     — always actor-prefixed, even inside an already-scoped package.
   - DTO suffixes mean something specific: `*Request` (inbound payload), `*Response` (outbound
     payload), `*Dto` (crosses a module boundary via a published service), `*Summary`
     (lightweight read-only lookup projection), `*Ref` (small id+name nested reference),
     `*Result` (outcome of a multi-step operation). Don't invent a new suffix.
   - Tables: singular snake_case (`vacancy`, not `vacancies`).
   - Flyway: one migration per feature, never a giant shared schema file, and **never edit an
     already-applied migration** — forward-fix with a new one.
5. **Money is `BigDecimal`/`NUMERIC`**, with explicit rounding/currency handling. Never invent
   payroll/statutory/tax rules — if a calculation rule isn't already confirmed in the code or
   docs, stop and ask, don't guess.

Before building anything new, check whether something similar already exists in a sibling
module (e.g. `worker`'s status-history pattern, `vacancy`'s filter-options pattern) and follow
the same shape rather than inventing a new one.

## 3. Finding your way around

- `CLAUDE.md` — the project charter, read first, every session.
- `README.md` — local run instructions (env vars, `./mvnw spring-boot:run`).
- `docs/*.md` — per-module API guides (`admin-auth-api.md`, `attendance-api.md`,
  `payroll-api.md`, `vacancy-api.md`, `uniform-module-guide.md`, frontend handover notes).
- `postman/*.postman_collection.json` — one collection per module, kept in sync with the real
  API; a good second source of truth for request/response shape alongside the OpenAPI docs.
- `FRONTEND_HANDOVER.md` — the frontend team's entry point. It links to the API change guide
  (`docs/frontend-api-changes.md`), the atw-admin change list (`docs/frontend-atw-admin-changes.md`),
  the payroll UI guide (`docs/payroll-ui-guide.md`) and the two clickable mockups
  (`docs/payroll-redesign-mockup.html`, `docs/payroll-operations-mockup.html`).
- `FRONTEND_FEATURE_GUIDE.md` / `VACANCY_ATTENDANCE_PAYROLL_GUIDE.md`
  — business-flow explanations written for the frontend side; useful for understanding *why*
  an API looks the way it does.
- `HANDOVER.md` — Azure deployment/secrets contract. **This is owner-managed infrastructure
  documentation, not something you need to read or touch for feature work.** If a task seems
  to require editing it, Azure config, or CI/CD, stop and hand it to the project owner instead.

## 4. Local setup — your own environment, not shared data

- Install your own PostgreSQL and Redis locally (see `README.md` for the exact env vars the
  app expects: `DB_URL`, `DB_USERNAME`/`DB_PASSWORD`, `REDIS_HOST`/`REDIS_PORT`, etc.).
- Use the `devseed` module / Flyway's own migrations to get realistic dummy data — never copy
  or request real company/worker/KYC/financial data for local development.
- You will never need, and should never ask for, Azure credentials, Key Vault secrets, SMTP
  credentials, or the face-auth service's API key. Those stay with the project owner.

## 5. Git workflow

- Work on **your own branch**, created off `develop` — never `feature-rahul` directly (that's
  the owner's branch and two people committing to it collides).
- Open a PR **into `feature-rahul`** (not `develop`, not `main`) for review before anything of
  yours merges further.
- Never push or merge directly onto `develop` or `main`, under any circumstance, even for a
  trivial change — that decision belongs to the project owner.
- Small, focused commits per task. Don't bundle an unrelated refactor into a feature commit.

## 6. How to work with Claude / your IDE's AI on this project

Open your AI tool **at the repo root** so `CLAUDE.md` loads automatically — this is what makes
it follow this project's architecture instead of generic defaults. Then, for every task:

1. **Write the problem statement first** — what you're building, why, and what "done" looks
   like — in your own words, before asking the AI to do anything.
2. **Ask for a plan before code.** For anything beyond a one-line fix, have it explain its
   proposed approach, which files/modules it will touch, and what it will leave alone. Read
   that plan before saying "go."
3. **Verify the AI's understanding, not just its output.** Ask it to restate the requirement
   and its assumptions back. If that restatement is wrong, the code will be wrong too, however
   good it looks.
4. **Have it look for reuse first** — ask explicitly whether a similar pattern already exists
   elsewhere in the codebase before it writes something new.
5. **Read every line of the diff yourself** before accepting it. Don't rubber-stamp a "tests
   pass" summary — run the tests yourself and check they test the right thing.
6. **Verify against edge cases and acceptance criteria explicitly**, not just "it compiles."
7. **Ask it to explain anything unfamiliar** it produces (a Spring annotation, a query, a
   pattern) — you're learning Spring Boot, use it as a tutor as much as a code generator.
8. **Never let it invent business, payroll, statutory, or tax rules.** If a requirement is
   ambiguous, stop and ask a human (the project owner), exactly like `CLAUDE.md` §10 requires.
9. **Never paste secrets, real personal data, or credentials into a chat** — treat every AI
   conversation as something that could be logged or reviewed.
10. Keep changes in small, complete, testable vertical slices — same discipline `CLAUDE.md`
    asks of any contributor, human or AI-assisted.

## 7. Quick do/don't list

**Do:**
- Read `CLAUDE.md` + the relevant `docs/*.md` before writing code for a module you haven't
  touched.
- Ask questions when a business rule, data relationship, or security requirement is unclear.
- Keep PRs small and scoped to one task.
- Run the full test suite (`./mvnw test`) before opening a PR.

**Don't:**
- Don't create a top-level module by user type (no `admin/`, no `company-side/`).
- Don't let one module reach into another's repository/entity directly.
- Don't hand-edit an already-applied Flyway migration.
- Don't touch Azure/Key Vault/CI-CD config, or `HANDOVER.md`.
- Don't commit or merge directly to `develop`/`main`.
- Don't invent statutory/payroll/tax rules, or guess at an unclear business requirement.
- Don't request or use real production/company/worker data locally.

## 8. Who to ask

The project owner (Rahul) makes final calls on architecture, business rules, security,
Azure/DevOps, and anything irreversible. When in doubt, ask before building — this project
explicitly prioritizes correctness and security over speed (`CLAUDE.md` §1).
