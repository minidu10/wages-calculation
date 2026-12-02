# Head Office Web Portal

React 19.3 + TypeScript (strict) + Vite + TanStack Query/Table.

**Status:** not started — scheduled for Phase 4 (see `PROJECT_SPEC.md` §8).

Auth: Keycloak client `payroll-web` (Authorization Code + PKCE S256, redirect `http://localhost:5173/*`).
Head Office roles must complete TOTP on login (enforced by the realm's `browser-head-office-mfa` flow).
