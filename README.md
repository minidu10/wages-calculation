# Multi-Location Payroll System

Monorepo for the payroll & workforce system described in [PROJECT_SPEC.md](PROJECT_SPEC.md).

| Path | Contents | Phase |
|---|---|---|
| `backend/` | Spring Boot 4.2.0 / Java 25 API, Flyway schema, payroll engines | 1–2 done, 3 next |
| `web-portal/` | React 19.3 Head Office portal (master data + Maker-Checker screens) | 2 done, 4 |
| `mobile-app/` | Flutter field app | 5 |
| `infra/` | Postgres init, Keycloak realm, MinIO bootstrap, scripts | 1, 6 |
| `docker-compose.yml` | PostgreSQL 19, Keycloak 26.8.2, MinIO | 1 |

## Prerequisites
- Docker Desktop (Compose v2)
- JDK 25 (`JAVA_HOME` must point to it; the build enforces Java ≥ 25)
- Node.js 22+ (web portal); Python 3 + `pip install openpyxl` (optional dev seed)

## Quick start
```bash
cp .env.example .env            # then replace every change-me value
docker compose up -d            # postgres :15432, keycloak :8081, minio :9000/:9001 (localhost only)
cd backend && ./mvnw spring-boot:run   # API on :8080, runs Flyway migrations on start
bash infra/scripts/smoke-test.sh       # end-to-end: real Keycloak tokens -> API -> RLS

# Web portal (second terminal) -> http://localhost:5173 (Vite proxies /api to :8080)
cd web-portal && npm install && npm run dev

# Optional: load sample master data from your local workbook through the API (nothing is committed)
python infra/scripts/seed_from_wages_xlsx.py --xlsx sample-data/wages.xlsx
```
The seed creates places, employees and vehicles, and **proposes** job/extra-work rates as
`wages.dev`; they stay PENDING until a different user (e.g. `finance.dev`) approves them in
*Rates*. It prints a "NEEDS HUMAN REVIEW" list of every inferred value (section groups, pay types,
assumed cost modes) and of workbook rules it could not import (all BGT transport rates).

Head Office logins (`hr.dev`, `wages.dev`, `finance.dev`, `sysadmin.dev`) must enrol an
authenticator app (Google Authenticator, Microsoft Authenticator…) on first sign-in.
`pm.place1` / `tm.dev` sign in with password only.
The backend reads `../.env` automatically (`spring.config.import`).

## Tests
```bash
cd backend && ./mvnw test                                # 84 tests
cd web-portal && npm run typecheck && npm test && npm run build
```
Windows note: if Vitest fails with `Cannot read properties of undefined (reading 'config')`, the
terminal's working directory has a lowercase drive letter (`c:` instead of `C:`). Open the terminal
at the uppercase path, e.g. in PowerShell `Set-Location C:/Users/<you>/Desktop/wages-calculation/web-portal`.
CI on Linux is unaffected.
Integration tests start a real `postgres:19-alpine` via Testcontainers, initialised with the same
`infra/postgres/init` script as Compose, and validate real RS256 JWTs against a local JWKS endpoint.

## Master data & Maker-Checker (Phase 2)
- APIs under `/api/v1`: `places` (+ `/{id}/shift-rules`), `holidays`, `vehicles`, `employees`,
  `rates/job`, `rates/transport`, `rates/extra-work`.
- **Rates**: WAGES_MAKER proposes; only the same maker can revise/withdraw while PENDING; a
  *different* FINANCE_APPROVER approves or rejects (reason required). Approval must quote the
  `rowVersion` the approver reviewed (stale -> 409). Approved/rejected versions are frozen; a rate
  can never take effect inside a LOCKED payroll period. Job rates are checked against the cost
  mode: ADDITIVE `full = basic + allowance`; COST_INCLUSIVE `full = basic + allowance + 12% + 3%`.
- **Employees**: NIC and bank account are AES-256-GCM encrypted by the API (bound to the EPF No),
  duplicate NICs detected via an HMAC blind index, shown masked; full values only via
  `POST /employees/{epf}/sensitive` (MAIN_HR, reason required, audited). Place/transport managers
  see only their own place's employees and no PII.
- **History**: shift rules, holidays and rates dated inside a locked payroll period cannot be
  created, changed or deleted.
- Encryption keys: `PAYROLL_FIELD_KEY` / `PAYROLL_BLIND_INDEX_KEY` in `.env` (base64, 32 bytes,
  different). **Back up the field key**: losing it makes stored NIC/bank numbers unrecoverable.

## Security model (Phase 1)
- **DB roles:** `payroll_owner` owns the schema and is used only by Flyway. The API connects as
  `payroll_app` (not owner, `NOBYPASSRLS`): DML only, `INSERT`/`SELECT` only on `audit_logs`,
  no `DELETE` on raw attendance or payroll periods.
- **RLS:** `job_allocations`, `allocation_slices`, `daily_section_timers`, `extra_work_logs`,
  `extra_work_participants`, `daily_earnings_ledger`. On every pooled-connection checkout the API
  sets `app.place_scope` / `app.current_place_id` / `app.current_user` from the JWT:
  Head Office payroll roles → all places; `PLACE_MANAGER`/`TRANSPORT_MANAGER` → their `place_id`
  claim; anything else (incl. `SYSTEM_ADMIN`, no token) → no rows. Ledger writes are Head-Office only.
- **Audit log:** append-only, SHA-256 hash chain computed by trigger (gapless `seq`, `prev_hash`,
  `row_hash`); UPDATE/DELETE/TRUNCATE blocked by grants *and* triggers; `audit_verify_chain()`
  detects edits and deletions. Sensitive tables are audited automatically by row triggers
  (encrypted columns redacted). Truncation of the newest rows needs an external anchor (Phase 6).
- **Immutability:** `LOCKED` payroll periods cannot be edited, reopened or deleted; ledger rows and
  wage adjustments cannot be written into them. Approved rates are frozen; approval requires a
  different user than the proposer (4-eyes `CHECK`).
- **Precision:** money is `BIGINT` cents, durations/clock times `INT` seconds, fractional rates are
  integer `num/den` cents. A test fails the build if any float/numeric column appears.
- **Keycloak realm (`infra/keycloak/import`):** 6 roles; Head Office roles are composites of
  `MFA_REQUIRED`, which the browser flow uses to require TOTP; brute-force protection; 12+ char
  password policy; tokens carry `aud=payroll-api` and `place_id`.

## Local-dev-only items — must not reach any shared environment
- Realm users `hr.dev`, `wages.dev`, `finance.dev`, `sysadmin.dev`, `pm.place1`, `pm.place2`,
  `tm.dev` with password `Dev-Only-Passw0rd!`.
- Client `payroll-dev-cli` (password grant; bypasses the browser MFA flow).
- `start-dev` Keycloak, HTTP everywhere, MinIO without KMS encryption.

## Notes
- MinIO's official images are no longer published publicly; Compose uses `pgsty/minio`
  (maintained build of the same AGPLv3 server), pinned to a release tag.
- Flyway 12.11 logs that PostgreSQL 19 is newer than its verified version (18); migrations run fine.
