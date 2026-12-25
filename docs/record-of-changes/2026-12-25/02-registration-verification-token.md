# ROC-20261225-002 — Registration requires proof of verification

| Field | Value |
|---|---|
| Record ID | ROC-20261225-002 |
| Date / timezone | 2026-12-25 / Asia/Ho_Chi_Minh |
| Agent | Claude Code |
| Type | Change |
| Features | F01 (self-registration); FE Register screen (separate PR) |
| Branch / base HEAD | `Khoi/fix/final-freeze-fixes` / `493b7e3` |
| Execution status | COMPLETED |
| Release status | PR_OPEN |
| Daily summary | [2026-12-25 README](README.md) |

## 1. Request and scope

Last fix round before the code freeze, backend part: `register/complete` requires proof of verification, as decided in [DEC-20261225-02](../../decisions/2026-12-25/DEC-20261225-02-registration-verification-token.md).

## 2. Change details

### Changed

- `POST /api/auth/otp/verify` returns `verificationToken` for an e-mail registration.
- **Breaking:** `POST /api/auth/register/complete` has the new required field `verificationToken`. A refused token answers 400 with `code: "VERIFICATION_REQUIRED"`.
- `scripts/seed/seed_demo.py` sends the token.

### Database

N/A — no migration. The token uses the existing `verification_challenge` row: after an accepted code the row keeps the hash and the expiry of the token instead of those of the code.

### Documentation

DEC-20261225-02; F01 API; F01 handoff; F01 feature README; SRS FR-01.2; BRD decision log; API changelog; OpenAPI (`Registration` schema and two descriptions).

## 3. Files changed

| Path | Change | Content |
|---|---|---|
| `src/main/java/vn/edu/fpt/paspm/auth/OtpService.java` | Modified | Issues and redeems the token |
| `src/main/java/vn/edu/fpt/paspm/auth/VerificationChallengeRepository.java` | Modified | `consumeForProof`, `delete` |
| `src/main/java/vn/edu/fpt/paspm/auth/AuthController.java` | Modified | Response of `otp/verify`; descriptions |
| `src/main/java/vn/edu/fpt/paspm/user/AccountService.java` | Modified | Completion requires the token |
| `src/main/java/vn/edu/fpt/paspm/common/Contracts.java` | Modified | `Registration.verificationToken` |
| `scripts/seed/seed_demo.py` | Modified | Sends the token |
| `src/test/java/vn/edu/fpt/paspm/RegistrationProofIntegrationTest.java` | Added | 12 cases, `backend` CI group |
| `src/test/java/vn/edu/fpt/paspm/RegistrationProofMySqlIntegrationTest.java` | Added | The same cases on MySQL 8.4, `mysql` CI group |
| `src/test/java/vn/edu/fpt/paspm/RegistrationResumeIntegrationTest.java`, `AuthIntegrationTest.java` | Modified | Send the token |
| `.github/scripts/test-groups.py` | Modified | Registers both new classes |
| `docs/...` | Added / Modified | See §2 Documentation |

## 4. API and compatibility impact

One new response field and one new required request field. OpenAPI stays 147 paths / 183 operations. **Release order:** backend first, frontend directly after it (see the decision).

## 5. Verification executed in this session

Environment: macOS arm64, backend on Java 17, SPMF on Java 25, disposable MySQL 8.4.13, SPMF 2.67a.

| Command / method | Actual result |
|---|---|
| New tests before the change (H2) | 11 of 12 failed |
| Five F01 classes after the change (H2) | PASS — 70 tests |
| Full suite with all integration opt-ins (H2, MySQL, SPMF), in three parallel shards | PASS — 1,279 tests, 0 failures, 0 errors, 12 skipped (within the CI allow-list) |
| `.github/scripts/tests` and `scripts/seed/tests` | PASS — 42 and 80 tests |
| Browser + Mailpit + throwaway MySQL | PASS — 10 checks: registration, expired token, used code, new code, sign-in |

## 6. Previous evidence referenced

None.

## 7. Limitations and next actions

- Real Google sign-in and a real SMTP server: NOT RUN.

## 8. Delivery

Pull request to `dev`; not merged in this session.
