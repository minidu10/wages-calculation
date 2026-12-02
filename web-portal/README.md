# Head Office Web Portal

React 19.3 + TypeScript (strict) + Vite + TanStack Query / Table + React Router.

```bash
npm install
npm run dev        # http://localhost:5173 ; /api is proxied to the backend on :8080
npm run typecheck && npm test && npm run build
```

**Status:** Phase 2 screens: Places & shift rules, Employees (masked PII, audited reveal),
Vehicles, Holidays, and Rates with the Maker-Checker workflow. Payroll runs, review queue,
period locking and reports arrive in Phase 4.

- Auth: Keycloak client `payroll-web`, Authorization Code + PKCE (`react-oidc-context`). Tokens are
  kept in sessionStorage. Head Office roles must pass TOTP.
- The UI hides actions a role cannot perform, but **every rule is enforced by the API**.
- Money is integer cents end to end; rupee text is converted with string/BigInt arithmetic only
  (`src/lib/money.ts`), never floating point.
- Config: `VITE_OIDC_AUTHORITY`, `VITE_OIDC_CLIENT_ID` (defaults target the local Compose stack).
