# DEC-20261225-01 — An unfinished self-registration can be started again

Source: explicit Product Owner instruction in the PASPM session on 2026-12-25 (Nguyễn Minh Khôi, acting PO), defect REG-01 (Major). **Changes the F01 rule "409 for an existing email"**: 409 now applies only to accounts that are not an unfinished e-mail registration.

## Decision

`POST /api/auth/register` with an e-mail that already has a row:

| Existing account | Answer | Effect |
|---|---|---|
| A. Code never entered: `PENDING_VERIFICATION`, `SELF_REGISTER`, `email_verified_at` null | 202, as for a new e-mail | Same row; new one-time code; the old code stops working |
| B. Code entered, name and password never saved: same status and purpose, `email_verified_at` set, `name` and `password_hash` null | 202, as for a new e-mail | Same row; `email_verified_at` cleared; new code. The e-mail must be proved again; the flow never skips to the name/password step |
| `ACTIVE`, `INACTIVE`, `ADMIN_INVITE`, Google (linked identity) | 409 `Email already exists` | Nothing changes: no code, and role, Store, purpose and password stay |

## Limits and safety

- The IP limit (10 per hour) and the 60-second code cooldown stay. Cooldown answers 429 with `code: "OTP_COOLDOWN"`.
- A repeated code counts towards the existing limit of 5 codes per e-mail per hour of `/otp/request` and `/otp/resend`. Without this, registration would be a way around that limit.
- The row is locked. Two parallel requests send one code: one gets 202, the other 429.
- When the mail cannot be sent, the whole change rolls back (503), including a cleared `email_verified_at`.
- No migration.

## Frontend

- The normal flow continues at the code step. A 429 also opens the code step and says that a code was sent recently.
- The Terms of Service / Privacy Policy check box is removed, because these documents do not exist.
