# R-16 — Frontend tenant-context switcher (backend contract)

The frontend app is not in this repository; this document is the contract the
UI must implement against the current backend.

## Backend surface (already landed)

1. `GET /api/v1/companies` (R-01)
   - Roles: `SYSADMIN`, `ADMIN`, `01`.
   - Returns `[{ id, code, name, alias, isActive }, ...]` for all **active**
     companies. This is the switcher's option list; call it after login
     (and after logout) to (re)build the selector.
2. `X-Company-Context` header / `ibs_company_context` cookie (R-02)
   - Gecko `CompanyContextFilter` reads the header first, then the cookie.
   - Only `SYSADMIN` principals can switch context. A value of `ALL` or an
     absent value means "union across companies" (historical default).
   - Non-sysadmin principals **cannot** switch: a header attempt is logged and
     ignored (RLS keeps using the JWT company scope).
3. Row-level security
   - `ScopedQueryService` narrows every scoped query for a SYSADMIN to the
     selected tenant code when the context is set; with context `ALL`/absent
     the SYSADMIN sees the union exactly as before.

## Expected frontend behavior

- After login (role `SYSADMIN`), fetch `GET /api/v1/companies` and render a
  company dropdown. Preselect from a persisted `ibs_company_context` cookie.
- On selection:
  - set the `ibs_company_context` cookie (7-day max-age, `path=/`, `Secure` in
    production), and
  - send `X-Company-Context: <code>` on every subsequent API call.
- Default/absent selection = `ALL` (union) — do **not** send the header.
- Do not render the switcher for any non-`SYSADMIN` role.
- The M-Pesa callback endpoints and the captive-portal public endpoints are
  exempt by design: porters receive no `X-Company-Context`; callbacks are
  IP/token-gated and rely on the payment rows' own `company_id`.
- Passwords/creds are only visible to `SYSADMIN`; creating companies and
  payment accounts is `SYSADMIN`-only (`POST /api/v1/companies`,
  `POST /api/v1/companies/{code}/payment-accounts`).