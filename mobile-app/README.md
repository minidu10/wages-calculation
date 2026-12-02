# Field Mobile App (Place & Transport Managers)

Flutter 3.50 (Dart 3.14), Android, SQLCipher offline queue, biometric lock, Keystore token storage.

**Status:** not started — scheduled for Phase 5 (see `PROJECT_SPEC.md` §8).

Auth: Keycloak client `payroll-mobile` (Authorization Code + PKCE S256, redirect
`com.wages.payroll.mobile:/oauth2redirect`). The token's `place_id` claim (admin-managed user
attribute) drives PostgreSQL Row-Level Security for every request the app makes.
