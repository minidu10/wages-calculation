# MASTER SYSTEM SPECIFICATION: ENTERPRISE MULTI-LOCATION PAYROLL SYSTEM

## 1. PROJECT GOAL & SCOPE
Build a high-security, zero-floating-point, multi-location Payroll & Workforce Management System for a manufacturing and transport company (Main Factory + Sub-Centers + Logistics Fleet).

The system replaces manual Excel sheets, paper gate allocations, and WhatsApp transfer notes with:
1. A **Head Office Web Portal** (Main HR, Wages Maker, Approver).
2. An **Offline-First Mobile App** (Place Managers & Transport Managers).
3. A **Core Payroll Backend** with 4 calculation engines feeding one **Unified Daily Earnings Ledger**.

All reports — **Daily Cost, Weekly Wages, Monthly Payroll, Payslips, EPF (8%/12%), ETF (3%), and Bank Files** — MUST be generated from that single locked ledger.

---

## 2. LOCKED-IN TECH STACK
Do NOT substitute core technologies without explicit approval.

- **Backend API & Payroll Engines:** Java 25 LTS, Spring Boot 4.2.0, Spring Security (OAuth2 Resource Server), Spring Data JPA, Flyway (DB migrations), Apache POI (Excel parsing/export), OpenPDF (Payslips).
- **Identity & Access Management (IAM):** Keycloak 26.8.2 (OAuth 2.1 + OIDC, mandatory TOTP MFA for Head Office roles, brute-force protection).
- **Database:** PostgreSQL 19 (ACID transactions, Row-Level Security / RLS, `BIGINT` cents, `INT` seconds).
- **Head Office Web Portal:** React 19.3.0, TypeScript (strict mode), Vite, TanStack Query, TanStack Table.
- **Field Mobile App (Place & Transport Managers):** Flutter 3.50 (Dart 3.14), Android APK, SQLCipher (encrypted local SQLite for offline-first sync), Android Biometric Lock + Keystore token storage.
- **Storage & Infrastructure:** Docker + Docker Compose (local), AWS VPC (private subnets for API/DB/Keycloak), AWS RDS PostgreSQL (KMS AES-256 + PITR), AWS S3 (private bucket, versioning + KMS for raw ZIPs & PDFs), AWS WAF + ALB (TLS 1.3 only).
- **CI/CD & Quality Gates:** GitHub Actions, JUnit 5, Testcontainers (real PostgreSQL), Trivy (vulnerability scan), SonarQube.

---

## 3. ROLES & SEPARATION OF DUTIES (RBAC + RLS + 4-EYES)
No single user may control attendance, rates, and final payroll lock together.

1. `PLACE_MANAGER` (Mobile App — locked to assigned `place_id` via JWT claim + PostgreSQL RLS):
   - Morning job allocation (7:00 AM), mid-day job code transfers, cross-place transfer handshakes, daily section stop times (Machine/Bulk/Packing), OT pre-approval, and extra work task logging.
   - CANNOT edit fingerprint logs, change wage rates, or edit locked days.
2. `TRANSPORT_MANAGER` (Mobile App / Web):
   - Assigns vehicle class (`LQ`, `LP`, `LN/LJ`), Driver, and 1 or 2 Helpers; records weighbridge/gate-pass slip number, exact KG/Liters, start/end odometer KM, waiting hours, and meal batas.
   - CANNOT change trip rates or edit locked periods.
3. `MAIN_HR` (Web Portal):
   - Manages Employee Master (`carder`), uploads daily fingerprint ZIP/Excel files, resolves missing-punch or unapproved-OT review queue items (with mandatory reason), manages leave, salary advances, and loans.
   - CANNOT modify calculation formulas or finalize payout locks alone.
4. `WAGES_MAKER` (Web Portal):
   - Proposes Job Code / Trip / Extra Work rate updates, runs payroll engines, reviews sanity alerts, locks Daily/Weekly/Monthly payroll periods, and exports official payslips, EPF, ETF, and bank files.
   - CANNOT secretly alter raw attendance or job codes without an audit trail.
5. `FINANCE_APPROVER` (Web Portal — Maker-Checker 4-Eyes):
   - Must approve any rate change, manual bonus, or post-lock wage adjustment before it takes effect.
6. `SYSTEM_ADMIN`:
   - Manages Keycloak users, device registration/revocation, and system health. Zero access to edit payroll records.

---

## 4. NON-NEGOTIABLE MATH & PRECISION INVARIANTS
Violation of any rule below is a critical bug.

1. **ZERO FLOATING-POINT MATH:**
   - Never use `float` or `double` anywhere for money, rates, hours, or percentages.
   - Store all money in **cents** as 64-bit integers (`BIGINT` in PostgreSQL, `long` in Java). Example: Rs. 2,080.00 = `208000L`.
   - Store all durations and clock times in **whole seconds** (`INT` in PostgreSQL, `int`/`long` in Java). Example: 8 hours = `28800`, 1 hour = `3600`, 24 hours = `86400`.
   - Store ultra-small piece rates (e.g., Rs. 0.013/bag) as integer rational fractions (`rate_num = 13`, `rate_den = 1000` in rupees, or scaled integer micro-cents).
2. **MULTIPLY FIRST, DIVIDE LAST:**
   - Standard Normal Day = `28800` seconds (8 hours).
   - Normal Pay (cents): `(full_daily_cents * normal_sec) / 28800`
   - Normal OT 1.5x (cents): `(full_daily_cents * 3 * ot_sec) / (28800 * 2)`
   - Sunday / Poya / Holiday OT 2.0x (cents): `(full_daily_cents * 2 * ot_sec) / 28800`
   - Apply explicit **HALF_UP** integer rounding only at the final cent step.
3. **REMAINDER-SAFE POOL SPLITTING:**
   - When splitting a trip or team pool across N workers, calculate the first `N - 1` shares using integer math, and assign `total_cents - sum(first_N_minus_1)` to the final worker so 0 cents are ever lost or created.
4. **SRI LANKA STATUTORY EPF & ETF RULES:**
   - Calculated on **Basic Salary ONLY** (never on Allowance or OT, unless explicitly flagged `is_epf_eligible = true` on a rate).
   - Employee EPF Deduction: `8%` -> `(basic_cents * 8) / 100`
   - Employer EPF Contribution: `12%` -> `(basic_cents * 12) / 100`
   - Employer ETF Contribution: `3%` -> `(basic_cents * 3) / 100`
   - Support two branch cost modes (`cost_mode`) per Place/Job Rate:
     - `ADDITIVE` (Ang Factory, Binkama, Sankapala, Jandura Drying Floor): `Gross = Basic + Allowance`; Employer 12% + 3% paid on top.
     - `COST_INCLUSIVE` (Jandura Husk Cutting, Godakawela Husk Cutting, Sooriyawewa Alt): Target daily cost includes Employer 12% + 3% (carved out first before Allowance).
5. **IMMUTABLE HISTORY & RATE SNAPSHOTTING:**
   - Every ledger row MUST store a snapshot of the exact rates (`basic_cents`, `allowance_cents`, `ot_multiplier`, `cost_mode`) used at calculation time. Updating master rates with a future `effective_from` date must NEVER alter historical payslips.
   - Locked payroll periods are **READ-ONLY FOREVER**. Post-lock corrections MUST be recorded as separate `wage_adjustments` rows in the next open period.

---

## 5. CORE BUSINESS LOGIC: THE 4 PAYROLL ENGINES

### STEP A: FINGERPRINT NORMALIZER & SMART TIME CLAMPING
- **Multi-Format Parser:** Support pluggable Excel parsers per fingerprint machine vendor:
  - Format 1 (e.g., Ang Factory): columns `Employee ID`, `Clock In`, `Clock Out`.
  - Format 2 (e.g., Jandura Center): columns `ID`, `Clock-In Time`, `Clock-Out Time`, absent marker `--`.
  - Output one normalized schema: `(epf_no, work_date, place_id, clock_in_sec, clock_out_sec)`.
  - Handle duplicate scans (ignore punches < 120s apart) and night shifts (if `clock_out_sec < clock_in_sec`, add `86400`).
- **Smart Section Stop-Time Clamping:**
  - Each Job Code belongs to a `section_timer_group` (e.g., `MACHINE`, `BULK`, `PACKING`, `CENTER_SHIFT`).
  - Place Managers enter daily actual start/stop times (e.g., Machine `08:00–18:30`, Bulk `18:45`, Packing `19:00`).
  - Clamp worked window: `paid_start = max(clock_in_sec, section_start_sec)` and `paid_end = min(clock_out_sec, section_stop_sec)`.
  - **3-Rule Post-Stop Gate:**
    1. Excess punch `1–30 mins` after section stop -> **Auto-cut** to section stop (normal queue/wash-up).
    2. Manager logged a post-stop transfer or extra task -> **Pay** the extra slice under the new task code.
    3. Excess punch `> 30 mins` with NO logged task -> **Pause worker** and send to `review_exceptions` queue for Manager/HR decision.
- **Cross-Check Gate:** Hold row in `review_exceptions` if: missing IN/OUT punch, present worker has no Job Code, or Helper is double-booked on both a factory shift and a lorry trip during overlapping times.

### ENGINE A: FACTORY & SUB-CENTERS (TIME-SLICED)
- Supports multiple Job Code slices per worker per day (mid-day transfers with exact handover seconds).
- Supports cross-place transfer handshake (`TRANSFER_OUT` by Place A -> `ACCEPT_IN` by Place B).
- Deducts configured unpaid meal break seconds per shift/place (e.g., `3600s` lunch).
- Allocates net worked seconds chronologically across slices: first `28800s` at Normal rate, remaining seconds at OT rate (using the Job Code active during those OT seconds).
- Calculates EPF 8%, EPF 12%, ETF 3% based on `cost_mode` and configurable short-day/half-day policy.

### ENGINE B: DRIVERS & TRANSPORTERS (`BGT` CODES)
- Supports 5 transport pay structures:
  1. **Weight/Volume Trips:** `qty (KG or Liters) * rate` determined by Route Code, KM Tier (`0–99`, `100–300`, `>300 km`), Material (`DRY`/`WET`), and Vehicle Class (`LQ 2020/3030`, `LP 6060/4040`, `LN/LJ`).
  2. **Fixed Route / Duty Pay:** Flat trip or 8-hour duty rate + hourly bata after 8 hours.
  3. **Unit / Load Jobs:** Per tractor load, per pallet, per coconut husk, or per empty bag.
  4. **Waiting Time & Meal Batas:** Lost duty hours (`Driver Rs. 200/hr`, `Helper Rs. 150/hr`) + Morning/Lunch/Dinner/After-9PM batas.
  5. **Helper Factory Fallback:** If assigned to factory floor instead of a lorry (`BGT17`), pay flat helper factory rate.
- **Mandatory Verification Fields:** Weighbridge/Gate Pass Slip No + Start/End Odometer KM.
- **Automatic Crew Pool Split:**
  - 1 Driver + 1 Helper: **55% Driver / 45% Helper**.
  - 1 Driver + 2 Helpers: **40% Driver / 30% Helper 1 / 30% Helper 2**.

### ENGINE C: EXTRA WORK & SHARED TEAM POOLS (`BGA` CODES)
- **Team Pool Tasks:** Fixed pool (e.g., Container Loading Rs. 6,000, Container Unloading Rs. 4,000, Bulk Switching Rs. 10,000) divided equally across manager-selected participants in cents.
- **Piece-Rate Tasks:** Exact integer rational math for per-piece / per-bag jobs (e.g., Grow Bag Checking, Bag Loading).

### ENGINE D: MONTHLY FIXED STAFF & MONTHLY DRIVERS
- Fixed monthly base salary (`BGT14`, without OT) + approved meal batas (`BGT15`) + statutory EPF/ETF + deductions/advances.

---

## 6. UNIFIED DATABASE SCHEMA (POSTGRESQL 19 + FLYWAY)
Design normalized Flyway SQL migrations for these core tables:

1. **Master Data:** `places` (`id`, `code`, `name`, `cost_mode`), `shift_rules` (`place_id`, `start_sec`, `end_sec`, `unpaid_break_sec`, `auto_cut_buffer_sec`), `holidays` (`holiday_date`, `name`, `ot_multiplier_num`, `ot_multiplier_den`), `employees` (`epf_no` PK, `full_name`, `home_place_id`, `pay_cycle`, `nic_encrypted`, `bank_account_encrypted`, `active`), `vehicles` (`reg_no`, `vehicle_class`, `dry_kg_cap`, `wet_liter_cap`).
2. **Versioned Rates (Maker-Checker):** `job_rates` (`job_code`, `place_id`, `section_timer_group`, `basic_cents`, `allowance_cents`, `full_daily_cents`, `cost_mode`, `effective_from`, `approval_status`), `transport_rates`, `extra_work_rates`.
3. **Field & Attendance Inputs:** `fingerprint_batches` (`s3_key`, `sha256_hash`, `uploaded_by`), `normalized_punches`, `daily_section_timers` (`work_date`, `place_id`, `section_timer_group`, `start_sec`, `stop_sec`), `job_allocations` & `allocation_slices` (`idempotency_key` UNIQUE, `start_sec`, `end_sec`, `transfer_status`), `transport_trips` & `trip_crew_members`, `extra_work_logs` & `extra_work_participants`.
4. **Control, Ledger & Audit:** `review_exceptions` (`status`, `exception_type`, `resolved_by`, `resolution_reason`), `payroll_periods` (`period_type`, `start_date`, `end_date`, `status` [`OPEN`, `LOCKED`], `locked_by`, `locked_at`), `daily_earnings_ledger` (`work_date`, `epf_no`, `place_id`, `engine_type`, `source_ref_id`, `code`, `normal_sec`, `ot_sec`, `gross_cents`, `epf_emp_cents`, `epf_empr_cents`, `etf_empr_cents`, `net_cents`, `rate_snapshot_jsonb`, `period_id`), `wage_adjustments`, `employee_deductions` (advances/loans), `audit_logs` (append-only, hash-chained `prev_hash` + `row_hash`; app DB user has `INSERT` & `SELECT` ONLY).

---

## 7. SECURITY & PRODUCTION GUARDRAILS
- **PostgreSQL RLS:** Enable Row-Level Security on `job_allocations`, `daily_section_timers`, `extra_work_logs`, and `daily_earnings_ledger` scoped by `current_setting('app.current_place_id')` for `PLACE_MANAGER` sessions.
- **Idempotency:** All mobile sync endpoints (`POST /api/v1/allocations`, `/transfers`, `/trips`, `/extra-work`) MUST require an `Idempotency-Key` header (UUID) so poor 4G retries never double-save or double-pay.
- **Application-Level Encryption:** Encrypt `nic` and `bank_account` using AES-256-GCM before persisting to PostgreSQL.
- **Mobile Offline Security:** Store offline Flutter queue inside SQLCipher; require biometric unlock; implement `POST /api/v1/devices/revoke` so lost manager phones auto-wipe local SQLCipher on next check.
- **Automated Sanity Checks (Pre-Lock Gate):** Block period lock if any worker has: net pay <= 0, worked > 16 hours (`57600s`) in a day, duplicate overlapping shifts/trips, unresolved `review_exceptions`, or EPF/ETF math mismatch.
- **Golden Dataset Regression Tests:** Include automated JUnit 5 integration tests validating exact cent-for-cent results on real baseline days (e.g., Machine Op stop-time clamping `07:42–18:58` clamped to `08:00–18:30`, `23:10` unapproved gap held for review, Jandura center rules, `BGT01` 55/45 and 40/30/30 splits, and `BGA02` shared pool + multi-hat worker summing).

---

## 8. STEP-BY-STEP BUILD ROADMAP (EXECUTE IN ORDER)
Do NOT build all phases at once. Complete, test, and verify each phase before moving to the next.

- **Phase 1 — Foundation, Repo & Security Skeleton:**
  - Create monorepo structure (`/backend`, `/web-portal`, `/mobile-app`, `/infra`).
  - Set up `docker-compose.yml` (PostgreSQL 19, Keycloak 26.8.2 with pre-configured realm/roles, MinIO for local S3).
  - Initialize Spring Boot 4.2.0 (Java 25), Spring Security JWT + role guards, Flyway migrations for all tables, RLS policies, and append-only `audit_logs` trigger/grants.
- **Phase 2 — Master Data & Maker-Checker Workflows:**
  - Build CRUD APIs + React screens for Places, Shift Rules, Employees, Vehicles, and Versioned Rates (`LWAGP`, `BGT`, `BGA`) with Maker-Checker approval.
  - Seed sample master data from `wages.xlsx`.
- **Phase 3 — Attendance Ingestion & The 4 Payroll Engines (Core Brain):**
  - Build pluggable Fingerprint Excel/ZIP Normalizer (Ang + Jandura parsers), Section Stop-Time Clamping, Cross-Check Gate, Review Queue, and all 4 integer-only Payroll Engines writing to `daily_earnings_ledger`.
  - Write full JUnit 5 + Testcontainers **Golden Dataset** test suite verifying exact cent accuracy across all edge cases.
- **Phase 4 — Head Office Web Portal (HR & Wages Maker):**
  - Build React 19.3 + TypeScript screens: Fingerprint ZIP Upload, Red-Flag Review Queue, Payroll Run & Sanity Check Dashboard, Period Locking, Wage Adjustments, and Excel/PDF Report Exports (Daily Cost, Weekly Wages, Monthly Payroll, Payslips, EPF/ETF).
- **Phase 5 — Field Mobile App (Place & Transport Managers):**
  - Build Flutter 3.50 Android app with Biometric Lock, SQLCipher offline storage, idempotent sync queue, and 4 fast screens: Morning Allocation, Mid-Day Transfer + Handshake, Stop Times + Extra Work, and Transport Trip Logger.
- **Phase 6 — Production Hardening & Shadow Payroll Deployment:**
  - Add GitHub Actions CI/CD (Maven tests + Trivy + SonarQube + Flutter APK build), Terraform/AWS deployment templates (VPC, RDS, S3, WAF), and Shadow Payroll Comparison Tool (System vs Legacy Excel diff report by EPF No).