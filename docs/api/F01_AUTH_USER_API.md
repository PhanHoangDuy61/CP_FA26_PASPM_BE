> **Updated 2026-11-12 — reconciled with published dev V20 plus V21.** Registration is 202 for a new email and 409 for an existing email; the current session contract adds refresh/CSRF/logout. Historical reference documents keep their original dates. This documentation update does not re-execute tests. See [current feature guide](../features/F01/README.md).

# F01 Authentication and User API Contract

> **Store management (2026-11-23, DEC-20261123-01, branch `Khoi/feat/store-management`).** The Store routes (System Admin Store administration, own Store profile, Store icon/banner, public image GET) are in [F01_STORE_MANAGEMENT_API.md](F01_STORE_MANAGEMENT_API.md). Effects on the routes below: a user of an **INACTIVE Store** gets **403 `{"error":"Store is inactive","code":"STORE_INACTIVE"}`** on login, Google login, refresh and every authenticated request (a wrong password still returns 401); assigning a user to an INACTIVE Store (`POST /api/users`, `PUT /api/users/{id}/role`) returns **409 `code: STORE_INACTIVE`**. Handled errors may now carry `code` next to `error`.

Original contract checked on 2026-10-17; session fields/routes updated against source, tests and actual runtime OpenAPI on 2026-11-11. In endpoint table, PASS means the operation and DTO match the runtime OpenAPI and source; it does not mean a separate Swagger UI request was executed for every operation in this documentation task. Full shared OpenAPI is [`openapi.json`](openapi.json). Every protected request uses `Authorization: Bearer <accessToken>`. Public registration never accepts a role or Store. Examples are synthetic; OTP and Google token examples are placeholders and cannot authenticate.

## Models

- `Token`: `{accessToken:string, expiresIn:integer seconds, tokenType:"Bearer", csrfToken:string}` for HTTP email/Google login and refresh. JWT issuer is `paspm`; access expiry is configured by `TOKEN_TTL_SECONDS` (default 3600). The opaque refresh credential is delivered only in an HttpOnly cookie, never in the response JSON.
- `UserView`: `{userId:int32,email:string,name:string|null,roleCode:string,storeId:int32|null,status:string,emailVerified:boolean,avatarUrl:string|null}`. `storeId` is null for global roles and End Customer; `avatarUrl` is null before upload and otherwise points to the authenticated owner-only image endpoint.
- User status values: `PENDING_VERIFICATION`, `ACTIVE`, `INACTIVE`. Role values from migration: `SYSTEM_ADMIN`, `STORE_ADMIN`, `MERCHANDISER`, `END_CUSTOMER`.
- Handled errors use `{ "error": string }`. Validation/deserialization errors use `{"error":"Invalid request fields"}`. Framework-generated authentication errors may have no JSON body.

## Authentication and registration endpoints

| Method and path | Authentication / role | Request → response | Success / notable errors | Verification |
|---|---|---|---|---|
| `POST /api/auth/login` | Public | `Login` → `Token` | 200; 400 invalid fields/password >72 UTF-8 bytes; 401 invalid credentials or unavailable account; 429 limiter | PASS — source + runtime OpenAPI; AuthIntegrationTest covers login |
| `GET /api/auth/me` | Any valid active bearer | none → `UserView` | 200; 401 missing/invalid/expired or revoked token | PASS — source + runtime OpenAPI |
| `POST /api/auth/register` | Public | `EmailRequest` → `{message:string}` | 202 `{message}` for a new email **or an unfinished email registration** (same account, new code, old code refused, email must be verified again); **409 `{"error":"Email already exists"}` for every other existing account** (ACTIVE, INACTIVE, ADMIN_INVITE, Google; reveals registration status; pinned by `RegistrationResumeIntegrationTest`); 400 invalid email; 429 `code: "OTP_COOLDOWN"` when a code was sent less than 60 seconds ago; 429 without `code` for the attempt limits; 503 mail unavailable, nothing changed | PASS — source + runtime OpenAPI; existing AuthIntegrationTest exercises self-registration flow |
| `POST /api/auth/register/complete` | Public, but only eligible verified self-registration | `Registration` → `{message:string}` | 200; 400 with `code: "VERIFICATION_REQUIRED"` when `verificationToken` is not accepted; 400 without `code` for a missing field or an invalid password | PASS — source + runtime OpenAPI; `RegistrationProofIntegrationTest` |
| `POST /api/auth/otp/request` | Public | `OtpRequest` → `{message:string}` | 202; 400 invalid purpose/email; 429 rate/cooldown; 503 mail unavailable. Unknown/not-eligible account returns generic 202 | PASS — source + runtime OpenAPI |
| `POST /api/auth/otp/resend` | Public | Same `OtpRequest` → same response | 202; 400 invalid fields; 429 cooldown/rate; 503 mail unavailable | PASS — source + runtime OpenAPI; alias uses same controller method as request |
| `POST /api/auth/otp/verify` | Public | `Verify` → `{message:string, verificationToken?:string}` | 200, with `verificationToken` for an email registration; 400 invalid, expired, consumed, wrong-purpose OTP or five failed attempts | PASS — source + runtime OpenAPI |
| `POST /api/auth/activate` | Public invitation completion | `Activate` → `{message:string}` | 200; 400 invalid/expired OTP or invalid password; 429 verification limiter | PASS — source + runtime OpenAPI |
| `POST /api/auth/password/change` | Any valid active bearer; changes only its own account | `ChangePassword` → `{message:string}` | 200; 400 invalid fields, unavailable password credential or same password; 401 missing/invalid token or incorrect current password | Implemented — locks user row and increments token version; login again |
| `POST /api/auth/password-reset/request` | Public | `EmailRequest` → `{message:string}` | 202 with identical response for unknown/ineligible/existing accounts; 429 rate limit | Implemented — `PASSWORD_RESET` challenge, existing cooldown and request limits |
| `POST /api/auth/password-reset/confirm` | Public | `PasswordReset` → `{message:string}` | 200; 400 invalid/expired/consumed OTP, invalid password or five attempts | Implemented — consumes challenge and revokes prior JWTs |
| `POST /api/auth/google/register` | Public | `Google` → `{message:string}` | 202; 401 invalid Google ID token; 429 limiter; 503 Google config/mail unavailable. Creates pending `END_CUSTOMER` and requests PASPM OTP | PASS — source + runtime OpenAPI; GoogleRegistrationTest exists |
| `POST /api/auth/google` | Public | `Google` → `Token` | 200; 401 invalid/unlinked Google identity or unavailable account; 429; 503 if Google client is not configured | PASS — source + runtime OpenAPI |
| `POST /api/auth/google/link` | Any valid active bearer | `Google` → `{message:string}` | 200; 401 invalid Google token; 409 identity already belongs to another account; 503 if Google not configured | PASS — source + runtime OpenAPI |

`Login`: required `email` (valid email), `password` (nonblank, max 72 characters; service also checks BCrypt's 72-byte limit). Invalid password, unknown user, unverified/pending or inactive account intentionally share `401 Invalid credentials or account unavailable`.

`EmailRequest`: required email, max 254. `Registration`: required name (max 150), email (max 254), password (12–72 characters and at least one lowercase, uppercase, and digit; password is also limited to 72 UTF-8 bytes), and `verificationToken` (max 100) from `otp/verify`. `OtpRequest`: required email and `purpose` equal to `SELF_REGISTER` or `ADMIN_INVITE`. `Verify`: email plus `otp` exactly six digits. `Activate`: email, six-digit OTP, and password with the same 12–72 and complexity rules. `Google`: required `idToken` string max 8192; backend verifies signature, issuer, configured audience, expiry and Google `email_verified`.

Self-registration sequence: `POST register` with email → email OTP → `POST otp/verify` (purpose is fixed to `SELF_REGISTER`), which returns `verificationToken` → `POST register/complete` with name/email/password and that token → login → `GET me`. The first request creates a pending End Customer with no password/name. The verification token is single use, valid for 15 minutes, bound to that account and cancelled by a new code ([DEC-20261225-02](../decisions/2026-12-25/DEC-20261225-02-registration-verification-token.md)); keep it in memory only. Completion does not issue an access token. A person who stops before completion can call `POST register` again at any time and continues with a new code ([DEC-20261225-01](../decisions/2026-12-25/DEC-20261225-01-resume-unfinished-registration.md)); if the code had already been accepted, the email must be proved again. Registration discloses duplicates: the email of any other existing account answers 409 `Email already exists` (this replaces the earlier "generic response" text; other flows such as OTP request and password reset remain generic).

Admin invite sequence: System Admin creates a pending account with `POST /api/users`; `ADMIN_INVITE` OTP is sent → invitee calls `POST /api/auth/activate` with email/OTP/new password → login. Activation requires OTP; changing a status to ACTIVE cannot bypass it.

OTP e-mail (DEC-20261128-01): every OTP is sent as a multipart e-mail (HTML part and plain-text part, English, inline CSS, a text-only PASPM header, no remote images or tracking) with a purpose-specific subject: self-registration and the Google sign-up verification `Verify your PASPM account`, admin invitation `You're invited to PASPM`, password reset `Reset your PASPM password`. The body has a greeting (the account name when it has one), one purpose line, the 6-digit code `Your verification code: NNNNNN`, the expiry (`This code expires in 10 minutes.`, taken from the configured TTL), and the security note `If you didn't request this, you can ignore this email. Never share this code with anyone.` It never shows a purpose name (`SELF_REGISTER`, `ADMIN_INVITE`, `PASSWORD_RESET`), an ID or another internal value; every dynamic value in the HTML is escaped. The e-mail change does not touch the API: request and response bodies, status codes, the OTP, TTL, cooldown and rate limits, and the `503 Email delivery unavailable; retry later` answer are unchanged.

OTP rules: configured TTL defaults to 600 seconds (10 minutes), accepted config range 60–1800 seconds; resend cooldown defaults to 60 seconds and configured value must be at least 30 seconds; inside it, `register`, `otp/request` and `otp/resend` answer 429 with `code: "OTP_COOLDOWN"`. A challenge permits at most five incorrect attempts. Rate limits are in-memory, single-process: login 30/IP and 10/normalized email per 900s; registration 10/IP per 3600s; OTP request 20/IP and 5/email per 3600s (a repeated code from `POST register` counts towards the same 5/email); verification 30/IP per 900s. Limits reset on process restart and are not shared across replicas. Do not build a workflow that depends on knowing whether an email exists.

Password reset only sends to ACTIVE, verified accounts that already have a password credential. A different purpose replaces an older per-user OTP challenge and has a separate cooldown; request response remains generic during cooldown and on SMTP delivery failure. Password reset changes the existing DB-backed `token_version`; previous access tokens and refresh sessions then fail validation. This endpoint does not issue replacement credentials; sign in again.

`PasswordReset`: required email, six-digit OTP and password with the registration rules (12–72 characters, at least one lowercase, uppercase and digit, maximum 72 UTF-8 bytes). Never log or return the OTP/password. The in-memory rate limiter remains single-process and needs a shared gateway/Redis policy for replicas.

`ChangePassword`: required `currentPassword` (max 72 characters) and `newPassword` (12–72 characters, at least one lowercase, uppercase and digit; maximum 72 UTF-8 bytes). After locking the JWT owner's account row, the service checks the token version again, verifies the current password with BCrypt and rejects a new password matching the current hash. A missing password credential (for example, a Google-only account) receives 400 and must use an account flow that establishes a password first. Incorrect current password receives 401. On success the password is BCrypt-encoded and `token_version` increments in the same transaction. No replacement token is issued; sign in again. This route is distinct from public OTP reset and doesn't accept an account identifier.

## User administration endpoints

All `/api/users` and `/api/roles` operations require `SYSTEM_ADMIN` and are global, not Store filtered. System Admin can list/read accounts across Stores, invite users, edit names, assign roles/Stores, and change status.

| Method and path | Request / response | Success / errors | Verification |
|---|---|---|---|
| `GET /api/users?q=&role=&status=&page=0&size=20` | returns raw `UserView[]`; q searches email/name; no pagination envelope/total count | 200, 400 invalid page/size, 401, 403  | PASS — source + runtime OpenAPI |
| `GET /api/users/{id}` | returns `UserView` | 200, 404, 401, 403  | PASS — source + runtime OpenAPI |
| `POST /api/users` | `CreateUser` → `UserView` | 201; duplicate email 409; invalid role/Store scope 400; invitation mail may return 503  | PASS — source + runtime OpenAPI |
| `PUT /api/users/{id}` | `UpdateUser` → `UserView`; only name changes | 200, 400, 404, 401, 403  | PASS — source + runtime OpenAPI |
| `PATCH /api/users/{id}/status` | `Status` → `UserView` | 200; invalid status/self-disable/unverified activation 400; 404, 401, 403  | PASS — source + runtime OpenAPI |
| `PUT /api/users/{id}/role` | `RoleAssignment` → `UserView` | 200; invalid role/store scope or self-removal of admin access 400; 404, 401, 403  | PASS — source + runtime OpenAPI |
| `PUT /api/users/me/avatar` | authenticated owner, multipart `file` → `UserView` | 200; 400 invalid/non-image; 413 over 5 MiB; 401; 503 storage unavailable | Implemented — owner only |
| `DELETE /api/users/me/avatar` | authenticated owner → `UserView` with `avatarUrl:null` | 200; 401 | Implemented — owner only |
| `GET /api/users/{id}/avatar` | authenticated owner only → JPEG/PNG bytes | 200; 403 for another user's avatar; 404 if absent; 401; 503 storage unavailable | Implemented — owner only |
| `GET /api/roles` | returns raw array of `{code:string,display_name:string}` | 200, 401, 403  | PASS — source + runtime OpenAPI |

`CreateUser`: required name (max150), email (valid, max254), roleCode; optional nullable `storeId:int32`. `RoleAssignment`: required roleCode and optional nullable storeId. `STORE_ADMIN` and `MERCHANDISER` require an existing Store.

Avatar upload validates actual JPEG/PNG content using image readers; client filename and MIME type are ignored. Maximum upload size is 5 MiB, each image dimension is at most 4096 pixels and decoded image area at most 12 megapixels. Storage generates UUID-based `.jpg`/`.png` object keys and stores only the key in `app_user.avatar_key`. `PROFILE_IMAGE_DIRECTORY` selects a persistent local directory; default is `${user.home}/.paspm/profile-images` (unchanged). Since 2026-11-23 the files are written by the shared `LocalMediaStorage` implementation (DEC-20261123-01); keys, validation and the default folder are unchanged, and the Docker image puts avatars on the `paspm_media` volume (`/var/lib/paspm/media/avatars`). A stored key whose file is missing now returns **404** (`Avatar not found`) instead of 503. Configure a private durable mount for one instance, or register a shared `AvatarObjectStorage` adapter as a Spring `@Primary` bean for replicas/object storage. Files are written before DB update and removed on transaction rollback; replaced/deleted objects are removed after DB commit. Failed cleanup is logged and may leave an unreachable orphan for operator cleanup.

`SYSTEM_ADMIN` and `END_CUSTOMER` must have no Store. Unknown role is 400. Thus an authenticated System Admin can assign privileged roles; the public register API cannot. `UpdateUser` requires nonblank name max150. `Status.status` is `ACTIVE` or `INACTIVE`. Status/role changes increment token version and invalidate prior JWTs; a System Admin cannot deactivate their own account or remove their own System Admin access.

Search parameters: `q`, `role`, `status` default empty; `page` defaults 0, range 0..100000; `size` defaults 20, range 1..100. The API returns only the current page as an array, with no total count.

## Examples

Examples are in [`../frontend_handoff/F01_examples/`](../frontend_handoff/F01_examples). Representative success response:

```json
{"accessToken":"<synthetic JWT omitted>","expiresIn":3600,"tokenType":"Bearer","csrfToken":"<synthetic CSRF>"}
```

Representative user response:

```json
{"userId":42,"email":"planner@example.test","name":"Planner Example","roleCode":"MERCHANDISER","storeId":7,"status":"ACTIVE","emailVerified":true}
```

Representative error:

```json
{"error":"Invalid credentials or account unavailable"}
```

Change-password request (authenticated with the caller's bearer JWT):

```json
{"currentPassword":"CurrentPassword123!","newPassword":"NewPassword456!"}
```

Success response (the bearer token used for the request is now revoked):

```json
{"message":"Password changed"}
```

## Authorization and verification notes

JWT authentication maps the current database role to `ROLE_<role>` and checks account active status and token version. F01 admin endpoints require System Admin; `GET /me` requires authentication but has no role restriction. Store association is nullable for global/customer accounts and required for Store Admin/Merchandiser on creation/assignment. F01 user administration intentionally has no Store isolation because it is a global System Admin feature.

Verification status means contract/source mapping only unless a specific existing test covers behavior. The OpenAPI export is runtime-generated and includes all routes, but Springdoc does not emit `@PreAuthorize` role declarations. See the shared RBAC matrix and handoff for source-derived roles. No credentials, actual OTPs, tokens, or Google credentials are included in examples. OpenAPI currently does not mark nullable Java response values: `UserView.name` is null for a pending self-registration and `storeId` is null for global/customer accounts, although the generated schema only says `string` / `integer`. Treat those two fields as nullable in TypeScript.

## Session integration update — 2026-11-11

**Reconciled on 2026-11-12 with dev 42b8a9c; this section supersedes the competing local V20 implementation.** Canonical service is AuthSessionService; V20 is unchanged. V21 adds nullable `auth_refresh_token.csrf_hash BINARY(32)`; no auth_session table or duplicate SessionController is used.

| Endpoint | Authentication / input | Success / errors |
|---|---|---|
| POST `/api/auth/login`, `/api/auth/google` | Existing credential DTO, valid active identity; Origin checked when present | 200 Token + refresh/CSRF cookies; existing credential errors; 403 rejected Origin |
| POST `/api/auth/refresh` | No Bearer/body. Refresh cookie + CSRF cookie + matching X-CSRF-Token, bound to stored token hash | 200 Token and rotated cookies; 401 invalid/expired/reused/unbound old token; 403 CSRF/Origin/duplicate cookie; 429 limiter |
| POST `/api/auth/logout` | Active Bearer + CSRF cookie/header bound to that JWT family; raw refresh cookie is not required | 200 `{"message":"Logged out"}` and cleared cookies |
| POST `/api/auth/logout-all` | Same active-session CSRF requirement | 200 `{"message":"Logged out from all sessions"}`, all own families revoked and token_version incremented |

Token JSON: `{accessToken:string,expiresIn:integer,tokenType:"Bearer",csrfToken:string}`. Opaque refresh credentials are cookie-only. Cookie names default to `__Host-PASPM-REFRESH` (HttpOnly) and `__Host-PASPM-CSRF` (readable), both Secure, SameSite=Strict, Path=/, no Domain. Local HTTP with REFRESH_COOKIE_SECURE=false uses PASPM-REFRESH/PASPM-CSRF and requires a loopback hostname.

Use credentials:'include', keep access JWT in memory and send X-CSRF-Token from the readable cookie. Browser Origin must equal the server origin or an exact allowlisted value. No Origin still requires the CSRF pair; allowlisting does not enable CORS. Duplicate matching cookie names are rejected. Credential responses are no-store. Refresh401 clears cookies; CSRF403 leaves the valid session usable.

| Setting | Default | Validation |
|---|---|---|
| TOKEN_TTL_SECONDS | 3600 | 60–3600 seconds |
| REFRESH_TOKEN_ABSOLUTE_TTL_SECONDS | 2592000 (30 days) | 3600–7776000 seconds |
| REFRESH_TOKEN_IDLE_TTL_SECONDS | 604800 (7 days) | 60 through absolute TTL |
| REFRESH_COOKIE_SECURE | true | false only for local HTTP |
| PASPM_SESSION_ALLOWED_ORIGINS | empty | Comma-separated exact origins; local example http://localhost:3000,http://127.0.0.1:3000 |

Properties are paspm.token-ttl-seconds, paspm.refresh-token-absolute-ttl-seconds, paspm.refresh-token-idle-ttl-seconds, paspm.refresh-cookie-secure and paspm.session.allowed-origins. Do not use the earlier local-only paspm.session.refresh-ttl-seconds or paspm.session.cookie-secure settings.

Refresh extends idle expiry up to the immutable absolute expiry. SHA-256 token/CSRF hashes are persisted; row locks serialize rotation. Reuse revokes the family, including its sid JWTs. Two simultaneous requests using the same credential fail closed (one rotates, the reuse revokes); clients must coordinate refresh. Normal rotation does not invalidate earlier access JWTs of the same active family. Logout accepts a stored CSRF value from any token of the same active family, including consumed tokens, so an otherwise valid pre-rotation access token can still log out. Refresh requires the exact token/CSRF pairing.

Published V20 tokens have csrf_hash=NULL after V21: a refresh attempt revokes that family and returns401, requiring sign-in again. No rows/hashes are rewritten or fabricated by migration. Password, role/status and reset version checks remain active. Legacy access tokens without sid keep their prior version/expiry behavior; logout requires a session-bound JWT/CSRF, and logout-all bumps the account version.

Origin and cookie/header checks precede token lookup: no CSRF pair returns403; a syntactically supplied pair with unknown refresh credential returns401. Protected APIs without Bearer return401; wrong role403; Store-scoped foreign records404. New refresh rate limit preserves dev's 30/IP/900s, per process. Bounded cleanup preserves dev's 30-day replay-retention behavior for old revoked/absolute-expired families, up to100 families per issue/refresh. No shared rate limiter is added.

[Session guide](../features/F01/F01_SESSION_MANAGEMENT.md) · [reconciliation evidence](../testing/reports/F01_SESSION_RECONCILIATION_2026-11-12.md). Earlier tests/reports describe their original variant and cannot certify this schema unless listed in the new report. Do not run this build against a database that applied the rejected local V20; checksum/schema reconciliation is a separate operation, never automatic repair.

## F01 and F02 field validation (2026-12-30)

BB-014 / BB-004. DTO validation returns HTTP 400 with error "Invalid request fields", code VALIDATION_ERROR and fieldErrors [{field, message}]. Show messages beside matching inputs and retain a general fallback. Malformed JSON keeps the error-only response. Rejected values are omitted.
