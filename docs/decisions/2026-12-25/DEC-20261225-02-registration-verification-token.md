# DEC-20261225-02 — Self-registration requires proof of verification

Source: explicit Product Owner instruction in the PASPM session on 2026-12-25 (Nguyễn Minh Khôi, acting PO). Adds one step to the e-mail registration flow of [DEC-20261225-01](DEC-20261225-01-resume-unfinished-registration.md).

## Decision

1. `POST /api/auth/otp/verify` answers an accepted code of an e-mail registration with `verificationToken` next to `message`.
2. `POST /api/auth/register/complete` requires that `verificationToken`.

| Rule | Value |
|---|---|
| Use | Single use; completing the registration consumes it |
| Lifetime | 15 minutes |
| Bound to | The account whose code was accepted |
| Cancelled by | A new code for the same account |
| Storage | Only a hash (HMAC-SHA-256 with its own domain) in the existing `verification_challenge` row |
| Refused | 400 with `code: "VERIFICATION_REQUIRED"`; the account does not change |

A missing or blank token is an invalid request: 400 without that code, like every other required field.

## Unchanged

- Invitations, Google registration and password reset: no token, same requests and responses.
- Code lifetime, cooldown and attempt limits. An accepted code still counts for the 60-second cooldown.
- No migration.

## Client rules

- Keep the token in memory only: not in storage, the URL or logs.
- On `VERIFICATION_REQUIRED`, return to the code step. "Resend code" calls `POST /api/auth/register`.

## Release order

`verificationToken` is a new required field, and requests refuse unknown fields. Release the backend first and the frontend directly after it. Until both are released, a new registration fails at its last step; it can be started again with the same e-mail. A person who verified the e-mail before the release needs a new code.
