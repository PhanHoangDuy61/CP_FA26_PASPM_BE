# ROC-20261225-001 — An unfinished registration can be started again (REG-01)

| Field | Value |
|---|---|
| Record ID | ROC-20261225-001 |
| Date / timezone | 2026-12-25 / Asia/Ho_Chi_Minh |
| Agent | Claude Code |
| Type | Bugfix |
| Features | F01 (self-registration); FE Register screen (separate PR) |
| Branch / base HEAD | `Khoi/fix/reg-01-resume-registration` / `c5d3904` |
| Execution status | COMPLETED |
| Release status | PR_OPEN |
| Daily summary | [2026-12-25 README](README.md) |

## 1. Request and scope

Fix defect REG-01 (Major) as decided in [DEC-20261225-01](../../decisions/2026-12-25/DEC-20261225-01-resume-unfinished-registration.md). A person who left the registration before the end could never use that e-mail again.

**Cause (confirmed by failing tests first):** `AccountService.requestRegistration` returned "exists" for any row with that e-mail, also for the row that the unfinished registration itself had created. When the code had already been accepted, `/otp/verify` and `/otp/resend` refused the account too, so no way out was left.

## 2. Change details

### Fixed

- `POST /api/auth/register` continues an unfinished e-mail registration: it locks the row, clears `email_verified_at`, issues a new code and answers 202.
- The method runs in `READ_COMMITTED`. With MySQL's default isolation, a request that had waited for the row lock still saw the old code time, so two parallel requests both sent a code. The new MySQL test showed this; H2 does not.
- Two parallel requests for a **new** e-mail: the second one now gets 429 (code just sent) instead of 409 "Email already exists".

### Changed

- The cooldown 429 carries `code: "OTP_COOLDOWN"` (additive), so that the client can tell it from the attempt limits.
- A repeated code from `/register` counts towards the existing limit of 5 codes per e-mail per hour.

### Database

N/A — no migration. All needed columns exist.

### Documentation

DEC-20261225-01; F01 API; F01 handoff; F01 feature README; SRS FR-01.2; BRD decision log; API changelog; OpenAPI (`register` description only).

## 3. Files changed

| Path | Change | Content |
|---|---|---|
| `src/main/java/vn/edu/fpt/paspm/user/AccountService.java` | Modified | Unfinished registration is started again |
| `src/main/java/vn/edu/fpt/paspm/user/UserRepository.java` | Modified | `clearEmailVerified`, `hasExternalIdentity` |
| `src/main/java/vn/edu/fpt/paspm/auth/OtpService.java` | Modified | `reissue`, `OTP_COOLDOWN` |
| `src/main/java/vn/edu/fpt/paspm/auth/AuthController.java` | Modified | Description; duplicate handling moved to the service |
| `src/test/java/vn/edu/fpt/paspm/RegistrationResumeIntegrationTest.java` | Added | 17 cases, `backend` CI group |
| `src/test/java/vn/edu/fpt/paspm/RegistrationResumeMySqlIntegrationTest.java` | Added | The same cases on MySQL 8.4, `mysql` CI group |
| `src/test/java/vn/edu/fpt/paspm/AuthIntegrationTest.java` | Modified | `registrationCannotChooseRoleAndOtpIsSingleUse` asserted the defect (409 for its own pending e-mail); it now expects the cooldown 429 |
| `.github/scripts/test-groups.py` | Modified | Registers both new classes |
| `docs/...` | Added / Modified | See §2 Documentation |

## 4. API and compatibility impact

No route or request change. 202 instead of 409 for unfinished registrations; ACTIVE, INACTIVE, ADMIN_INVITE and Google accounts still answer 409 and are not changed. OpenAPI stays 147 paths / 183 operations. **Release order:** the frontend PR uses `POST /register` for "Resend code", so this backend change must be deployed first.

## 5. Verification executed in this session

Environment: Linux arm64 containers, Java 17, disposable MySQL 8.4.13, the commands of `backend-verification.yml`.

| Command / method | Actual result |
|---|---|
| New tests before the fix (H2) | 10 of 16 failed, all because of 409 |
| New tests with the fix but without `READ_COMMITTED` (MySQL) | 3 of 16 failed: the parallel cases |
| CI group `backend` | PASS — 715 tests, 0 failures, 0 errors, 0 skipped |
| CI group `mysql` | PASS — 229 tests, 0 failures, 0 errors, 0 skipped |
| CI job `integration` (full suite, SPMF, Java 25) | Still running when this record was written; see the pull request for the local and the GitHub result |
| Browser + Mailpit + throwaway MySQL: case A and case B | PASS — old code refused, new code accepted, account created, sign-in 200 |

## 6. Previous evidence referenced

None.

## 7. Limitations and next actions

- The rate limits stay in memory and per process, as before.
- A pending self-registered account whose name was set by a System Admin is not an e-mail-only registration any more and still answers 409.
- Real Google sign-in and a real SMTP server: NOT RUN.

## 8. Delivery

Pull request to `dev`; not merged in this session.
