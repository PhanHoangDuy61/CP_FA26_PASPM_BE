> **Updated 2026-11-12 — reconciled with published dev V20 plus V21.** Registration is 202 for a new email and 409 for an existing email; the current session contract adds refresh/CSRF/logout. Historical reference documents keep their original dates. This documentation update does not re-execute tests. See [current feature guide](../features/F01/README.md).

# F01 Frontend Handoff

## Industry — V45

System Admin can set `industry` in POST /api/system/stores or PUT /api/system/stores/{storeId}. Values are FOOD_BEVERAGE, COSMETICS, FASHION, ELECTRONICS, HOUSEHOLD and OTHER. Missing industry defaults to FOOD_BEVERAGE on creation and preserves the current value on update. PUT still requires expectedVersion. StoreView, StoreDetailView and GET /api/store/profile include industry. PUT /api/store/profile still accepts contact fields and expectedVersion only. Existing products and frozen data stay unchanged.

See the [current contract](../api/F01_STORE_MANAGEMENT_API.md) for details.

For React + TypeScript. Contract and synthetic JSON files: [`../api/F01_AUTH_USER_API.md`](../api/F01_AUTH_USER_API.md), [`F01_examples/`](F01_examples), and shared [`../api/openapi.json`](../api/openapi.json).

## Base URL and development setup

Backend default is `http://localhost:8080` (`PORT` overrides it). Use `VITE_PASPM_API_BASE_URL` in the Frontend's local environment, without a trailing slash, e.g. `http://localhost:8080`. Swagger UI is `/swagger`; OpenAPI is `/v3/api-docs`. QA has used port8799; that is not the default. Backend environment names used by deployment include `PORT`, `DB_URL`, `DB_USER`, `DB_PASSWORD`, `JWT_SECRET`, `OTP_SECRET`, `TOKEN_TTL_SECONDS`, `OTP_TTL_SECONDS`, `OTP_COOLDOWN_SECONDS`, `SMTP_HOST`, `SMTP_PORT`, `SMTP_USERNAME`, `SMTP_PASSWORD`, `SMTP_AUTH`, `SMTP_TLS`, `MAIL_FROM`, and optional `GOOGLE_CLIENT_ID`. Configure these in the Backend environment/secrets manager; never expose them to React. For the React app, only the API origin belongs in `VITE_PASPM_API_BASE_URL`.

Send `Authorization: Bearer <accessToken>` for protected calls. HTTP login now returns `accessToken`, `expiresIn`, `tokenType`, `csrfToken`, and sets refresh/CSRF cookies. Use `credentials: include`; keep the access token in memory. POST `/api/auth/refresh` with the matching CSRF cookie/header restores or renews the session. POST `/api/auth/logout` revokes this session; `/api/auth/logout-all` revokes every session of the account. Both require Bearer plus the CSRF cookie/header belonging to that family; a raw refresh cookie is not required for logout. See the [current session contract](../api/F01_AUTH_USER_API.md#session-integration-update--2026-11-11). Use HTTPS in deployment and keep JWT/OTP/database/mail secrets out of `VITE_*` and browser bundles.

Backend source has no CORS mapping or allowed-origin configuration. A browser served from a different origin may fail preflight; for local work use a same-origin dev proxy or arrange allowed origins in deployment infrastructure before browser integration. Do not assume CORS is currently configured by this API.

## Screen-to-API mapping

| Screen | Implemented API and notes |
|---|---|
| Login | `POST /api/auth/login`; active, verified account required |
| Register | `POST /api/auth/register` with email only; 202 for a new email or an unfinished registration (continue at the code step both times), **409 `Email already exists`** for any other existing account. **429 `code: "OTP_COOLDOWN"`**: a code was sent less than 60 seconds ago; open the code step and let the person enter it |
| Email OTP verification | `POST /api/auth/otp/verify` for SELF_REGISTER returns `verificationToken`; then `POST /api/auth/register/complete` with name/password **and that token (BREAKING, DEC-20261225-02)**. 400 `code: "VERIFICATION_REQUIRED"`: go back to the code step |
| Invite activation | `POST /api/auth/activate` for ADMIN_INVITE OTP + new password |
| Google login/register | `POST /api/auth/google`, `/google/register`; requires Google client configured. Google registration still uses PASPM OTP |
| Link Google identity | `POST /api/auth/google/link`; authenticated; never auto-links by matching email |
| User profile | `GET /api/auth/me`; `POST /api/auth/password/change` changes only the caller's password after current-password verification |
| User management | System Admin only: `GET /api/users`, `/api/users/{id}`, `GET /api/roles`, `POST /api/users`, `PUT /api/users/{id}`, `PATCH /api/users/{id}/status`, `PUT /api/users/{id}/role`. *(Scheduler branch: the machine role `SYSTEM_SCHEDULER` and its user are hidden from `GET /api/roles`, `GET /api/users` and `GET /api/users/{id}` (404), cannot be modified or assigned, and cannot log in; expect no such entry in lists.)* |
| Create User | Admin invitation; user remains pending until `/api/auth/activate` succeeds |
| Edit User | Only name can be changed through current PUT; no email/password edit |
| Account activation | `/api/auth/activate` invitation flow or successful self-registration completion; no manual OTP bypass |
| Password reset | `POST /api/auth/password-reset/request` + `POST /api/auth/password-reset/confirm` via separate OTP flow |
| Logout / refresh token | POST `/api/auth/refresh`, `/logout`, `/logout-all`; use cookies + X-CSRF-Token, and Bearer for logout |

## Real authentication sequences

Self-registration: email request → OTP email → verify (keep `verificationToken`) → complete with password/name/`verificationToken` → login → load `/me`. The token is single use and valid for 15 minutes, and a new code cancels it. Keep it in component state only: never in storage, the URL or logs. Public registration has no role/store fields and creates only `END_CUSTOMER`. An unfinished registration can be started again with the same email: 202, a new code, and the old code is refused (DEC-20261225-01). To send another code in this flow call `POST /api/auth/register` again, not `/otp/resend`: resend answers 202 but sends nothing when a code was already accepted. The email of any other existing account receives 409 `Email already exists`; this discloses registration status.

Staff: System Admin creates an invitation with role and optional Store assignment → recipient receives `ADMIN_INVITE` OTP → recipient sets password and activates → login. For Store Admin/Merchandiser the System Admin must provide an existing `storeId`; global roles and End Customer must have null/no Store.

Google: obtain a Google ID token from Google Identity Services; send it to the appropriate endpoint. The backend verifies Google signature, issuer, configured audience, expiry and verified email. Google account registration creates a pending End Customer which still requires PASPM OTP. For account linking, require an existing PASPM login and explicitly call `/google/link`.

No API returns OTP. The OTP e-mails are professional multipart e-mails with purpose-specific subjects (`Verify your PASPM account`, `You're invited to PASPM`, `Reset your PASPM password`; DEC-20261128-01); this changes no request or response, so the UI needs no change, but copy that tells the user which e-mail to look for can use these subjects. Default OTP TTL is 10 minutes; resend cooldown defaults60 seconds; a challenge stops accepting attempts after five incorrect codes. Login/OTP throttles are in-memory, so UI should handle `429` with a wait message. OTP request returns a generic response even when email is not eligible; do not promise an account exists.

Authenticated password change: send `POST /api/auth/password/change` with the current bearer token and `{"currentPassword":"CurrentPassword123!","newPassword":"NewPassword456!"}`. On `200 {"message":"Password changed"}`, clear the old JWT and direct the user to login again; the endpoint intentionally does not issue a replacement token. A wrong current password returns 401; policy/same-password errors return 400. This flow does not send OTP and does not replace the separate email OTP reset flow. Google-only accounts without a password credential cannot use this endpoint. Synthetic examples are in `F01_examples/password_change_request.json` and `F01_examples/password_change_response.json`.

## Role-based UI

`SYSTEM_ADMIN` sees global user/role management and may assign roles and Stores. `STORE_ADMIN`, `MERCHANDISER`, and `END_CUSTOMER` may call `/api/auth/me`; no self-service role selection exists. Store Admin and Merchandiser are Store-scoped identities; End Customer and System Admin have no Store. F01 has no customer storefront/catalog endpoint. UI navigation may reflect roles, but Backend authorization is mandatory and returns 403 otherwise.

## TypeScript types

```ts
export type RoleCode = 'SYSTEM_ADMIN' | 'STORE_ADMIN' | 'MERCHANDISER' | 'END_CUSTOMER';
export type AccountStatus = 'PENDING_VERIFICATION' | 'ACTIVE' | 'INACTIVE';
export interface LoginRequest { email: string; password: string }
export interface ChangePasswordRequest { currentPassword: string; newPassword: string }
export interface TokenResponse { accessToken: string; expiresIn: number; tokenType: 'Bearer'; csrfToken: string }
export interface UserView { userId: number; email: string; name: string | null; roleCode: RoleCode | string; storeId: number | null; status: AccountStatus | string; emailVerified: boolean; avatarUrl: string | null }
export interface EmailRequest { email: string }
export interface RegistrationRequest { name: string; email: string; password: string; verificationToken: string }
export interface OtpRequest { email: string; purpose: 'SELF_REGISTER' | 'ADMIN_INVITE' }
export interface VerifyRequest { email: string; otp: string }
export interface VerifyResponse { message: string; verificationToken?: string }
export interface ActivateRequest extends VerifyRequest { password: string }
export interface CreateUserRequest { name: string; email: string; roleCode: RoleCode | string; storeId?: number | null }
export interface UpdateUserRequest { name: string }
export interface UserStatusRequest { status: 'ACTIVE' | 'INACTIVE' }
export interface RoleDto { code: RoleCode | string; display_name: string }
export type UsersListResponse = UserView[];
export interface MessageResponse { message: string }
export interface GoogleRequest { idToken: string }
export interface RoleAssignmentRequest { roleCode: RoleCode | string; storeId?: number | null }
export interface ApiError { error: string }
```

`GET /api/users` and `GET /api/roles` return arrays, not `{data, pagination}` wrappers. User search pagination has no total count. Use OpenAPI-generated types for schema fields and preserve nullable `name`/`storeId` for pending/global users. The current OpenAPI schema does not mark these Java nullable fields as nullable; the source/data lifecycle does, as documented in the API contract.

## Loading and errors

Show pending while requests run; registration may show “check your email” after generic 202. Map 400 to field/form validation, 401 to login/session reset, 403 to access denied, 404 to missing account, 409 to duplicate/identity conflict, 429 to a wait/retry-after style message (`code: "OTP_COOLDOWN"` means a code was sent recently; without `code` it is an attempt limit; server does not return Retry-After contract), 503 to email/Google configuration unavailable, and network/5xx to retryable server error. Handled JSON errors have `{error:string}`; a Spring Security 401 may have no JSON body.

## Local cookie configuration

For local HTTP development set Backend `REFRESH_COOKIE_SECURE=false` and `PASPM_SESSION_ALLOWED_ORIGINS=http://localhost:3000,http://127.0.0.1:3000`. Use the existing same-origin Vite `/api` proxy; direct cross-origin requests still require a separate CORS deployment decision. Production keeps Secure cookies and HTTPS. Refresh requires no request JSON and no Bearer. Read `__Host-PASPM-CSRF` (HTTPS) or `PASPM-CSRF` (local HTTP), send the value as `X-CSRF-Token`, and replace the in-memory credentials with each refresh response. On permanent refresh rejection clear local session state and return to sign-in. Do not retry a consumed refresh credential.

## Reconciliation update — 2026-11-12

Use the canonical dev settings REFRESH_COOKIE_SECURE and absolute/idle TTLs in the [current contract](../api/F01_AUTH_USER_API.md#session-integration-update--2026-11-11). V20 is retained; V21 binds CSRF server-side. Users with V20 refresh cookies must sign in again when refresh returns401; never retry that rejected token. Existing FE login response fields/cookie names remain compatible. Logout response text stays dev's `Logged out` / `Logged out from all sessions`; do not depend on the earlier local messages. No Frontend implementation was edited. The earlier browser evidence is historical; current runtime checks are listed in the reconciliation report.

## Store management (2026-11-23)

Contract: [F01_STORE_MANAGEMENT_API.md](../api/F01_STORE_MANAGEMENT_API.md). Rules: [DEC-20261123-01](../decisions/2026-11-23/DEC-20261123-01-store-management.md). Branch `Khoi/feat/store-management`.

| Screen | API | Role |
|---|---|---|
| Stores (list, search, status filter) | `GET /api/system/stores?page&pageSize&q&status` (`status` ACTIVE by default, INACTIVE or ALL) | System Admin |
| Create Store | `POST /api/system/stores` `{name, slug, address?, phone?}` → 201 | System Admin |
| Store detail and edit | `GET` / `PUT /api/system/stores/{storeId}` (`expectedVersion`); detail lists `assignedUserCount` and read-only `assignedUsers` | System Admin |
| Deactivate / reactivate (confirm dialog) | `PATCH /api/system/stores/{storeId}/status` `{expectedVersion, status}` | System Admin |
| My Store | `GET /api/store/profile`; Store Admin edits only address and phone with `PUT /api/store/profile` `{expectedVersion, address, phone}` | Store Admin (edit), Merchandiser (read-only) |
| Icon and banner upload, with local preview | `PUT` / `DELETE /api/stores/{storeId}/images/{icon\|banner}` (multipart part `file`); preview of an INACTIVE Store's image with `GET /api/stores/{storeId}/images/{kind}` (Bearer, returns bytes) | System Admin (any Store), Store Admin (own Store) |

```ts
export type StoreStatus = 'ACTIVE' | 'INACTIVE';
export interface StoreView { storeId: number; name: string; slug: string; status: StoreStatus; address: string | null; phone: string | null; iconUrl: string | null; bannerUrl: string | null; version: number; createdAt: string; updatedAt: string; deactivatedAt: string | null }
export interface AssignedUser { userId: number; name: string | null; email: string; role: string; status: string }
export interface StoreDetailView extends StoreView { deactivatedBy: number | null; assignedUserCount: number; assignedUsers: AssignedUser[] }
export interface CreateStoreRequest { name: string; slug: string; address?: string | null; phone?: string | null }
export interface UpdateStoreRequest { expectedVersion: number; name: string; slug: string; address: string | null; phone: string | null }
export interface ChangeStoreStatusRequest { expectedVersion: number; status: StoreStatus }
export interface UpdateStoreProfileRequest { expectedVersion: number; address: string | null; phone: string | null }
export interface ApiError { error: string; code?: string }
```

Frontend notes:
- **INACTIVE Store users.**
  - Any call may return **403 `{code: "STORE_INACTIVE"}`**, and so may login or refresh.
  - Show a "your Store is inactive" screen and do not loop on refresh.
  - Keep the session: it works again once the Store is reactivated.
- **Images.**
  - Check the type (PNG or JPEG) and size (icon ≤ 1 MiB, banner ≤ 5 MiB) on the client and preview the chosen file locally. The server is the authority: it returns 400 for type, content or dimensions over 4000×4000, and 413 for size.
  - When a URL is `null`, show a placeholder.
  - `iconUrl` and `bannerUrl` are public, cacheable `<img src>` values, but only while the Store is ACTIVE. For an INACTIVE Store's preview, fetch the authenticated route with the Bearer token and show a blob URL.
- **Version after an image change.** Uploading or removing an icon or banner increments the Store `version`. After any image `PUT` or `DELETE`, the client **must re-fetch the Store** (`GET /api/store/profile`, or `GET /api/system/stores/{storeId}` for a System Admin) and use the new `version` as `expectedVersion` before the next `PUT /api/store/profile` or `PUT /api/system/stores/{storeId}`. Otherwise the save returns **409** `Store version conflict`. The image response's `StoreView.version` is the same value, but re-fetching keeps the form in sync.
- **Conflicts.**
  - On 409 `Store version conflict`, reload the Store and ask the user to retry.
  - On 409 `Store name already exists` or `Store slug already exists`, show the error on that field.
  - On 409 `STORE_INACTIVE` (mining, schedules, user assignment), say "reactivate the Store first".
- **Pickers.** The existing pickers (mining, account creation) need no change: the list now returns ACTIVE Stores by default.

## F01 and F02 field validation (2026-12-30)

BB-014 / BB-004. DTO validation returns HTTP 400 with error "Invalid request fields", code VALIDATION_ERROR and fieldErrors [{field, message}]. Show messages beside matching inputs and retain a general fallback. Malformed JSON keeps the error-only response. Rejected values are omitted.

## Customer language (DEC-20270101-01)

Sign-in, register, activate and forgot password are in the language saved in the browser, for staff too. After a member of staff signs in, every page is English. The choice stays after sign-in and sign-out and is never sent to the server.

Decide by status and `code`, not by the text of `error`. Keep the code in state and write the message when it is drawn, so a message on the screen follows a change of language. Show an English sentence of the server only on an English page. E-mails stay English.
