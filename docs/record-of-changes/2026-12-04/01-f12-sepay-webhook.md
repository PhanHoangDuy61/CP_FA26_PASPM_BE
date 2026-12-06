# ROC-20261204-001 — F12 SePay Test Mode webhook adapter

| Trường | Giá trị |
|---|---|
| Record ID | ROC-20261204-001 |
| Date / timezone | 2026-12-04 / Asia/Ho_Chi_Minh |
| Agent | Copilot SDK |
| Type | Implementation / Security / Documentation |
| Features | F12; F04 pickup completion boundary |
| Branch / base HEAD | `Duy/feat/f12-sepay-webhook` / base `546a1c7` (`origin/dev`) |
| Execution status | COMPLETED |
| Release status | UNRELEASED |
| Daily summary | [README](README.md) |

## 1. Request and scope

Implement the verified SePay Test Mode JSON/HMAC-SHA256 callback for F12 without JWT or frontend contract changes. Payment callbacks may settle a valid F12 attempt and consume its reservation; they must never create an F04 sales transaction. Preserve the existing working branch and changes.

The confirmed configuration is raw-body HMAC-SHA256 using `X-SePay-Timestamp` and `X-SePay-Signature`, with a five-minute timestamp window. No real secret value is copied into source, configuration, docs, logs or tests. The Test Mode secret is supplied only through `SEPAY_WEBHOOK_SECRET`.

## 2. Change details

### Added

- Bounded raw-body handling and SePay HMAC verification; strict validation of the confirmed JSON payload; matching only the backend-generated F12 reference.
- Durable idempotent settlement/reconciliation using the existing V34 provider transaction ID uniqueness constraint, including concurrent duplicate handling.
- H2 integration coverage for accepted, invalid, duplicate, concurrent and reconciliation callbacks.

### Changed

- `POST /api/webhooks/sepay` now returns HTTP 200 `{"success":true}` only after the F12 event transaction is safely recorded; a blank secret remains fail-closed with 503.
- OpenAPI now documents the JSON payload, signature headers, success body and operation-level `security: []`. The export retains 140 paths / 175 operations.
- F12 API, feature, handoff and product documentation describe the verified Test Mode behavior and explicitly withhold live readiness.

### Security

- The route remains narrowly permitted without user JWT by the existing `SecurityConfig`; the endpoint itself requires valid SePay HMAC.
- Payloads, authorization headers and signatures are not logged or persisted; only the payload digest is recorded with the event.

### Database

No new migration. V34 already provides the unique provider transaction ID constraint required for durable idempotency.

## 3. Files changed

| Path | Added / Modified / Moved / Deleted | Nội dung / lý do |
|---|---|---|
| `src/main/java/vn/edu/fpt/paspm/storefront/checkout/SePayWebhookController.java` | Modified | Raw JSON ingestion, HMAC verification, strict payload parsing and response |
| `src/main/java/vn/edu/fpt/paspm/storefront/checkout/CheckoutService.java` | Modified | Safe duplicate-event handling during concurrent settlement |
| `src/main/resources/application.yml` | Modified | Secret placeholder from `SEPAY_WEBHOOK_SECRET` |
| `src/test/java/vn/edu/fpt/paspm/storefront/cart/CartIntegrationTest.java` | Modified | Focused webhook, security and F04-boundary cases |
| `docs/api/F12_CHECKOUT_PAYMENT_API.md` | Modified | Verified provider payload/authentication and settlement contract |
| `docs/api/openapi.json` | Modified | Surgical update to existing webhook operation and schemas |
| `docs/api/README.md`, `docs/api/API_CHANGELOG.md`, `docs/api/F01_F02_RBAC_MATRIX.md` | Modified | Branch status, behavior and HMAC-only route authentication |
| `docs/features/F12/README.md`, `docs/frontend_handoff/F12_HANDOFF.md` | Modified | F12 readiness and frontend-facing integration notes |
| `docs/product/SRS.md`, `docs/product/BRD_VISION.md`, `docs/product/ARCHITECTURE_SDD.md` | Modified | Test Mode adapter and live-readiness status |
| `docs/record-of-changes/README.md`, `docs/record-of-changes/2026-12-04/README.md` | Modified / Added | Record index and daily summary |

## 4. API and compatibility impact

The existing webhook path is unchanged. The non-OAuth endpoint now accepts only the confirmed JSON/HMAC contract; no JWT is required and the route is not broadened. Other F12 endpoints and frontend contracts are unchanged. Exact matching transfers follow existing F12 transitions; mismatches, outgoing transfers and late payments go to reconciliation. F04 sales are still created only when Store Admin completes pickup.

## 5. Verification executed in this session

| Command / method | Environment | Actual result | Evidence |
|---|---|---|---|
| `./mvnw.cmd -o -B test "-Dtest=CartIntegrationTest#sepayWebhookSettlesOnlyAnAuthenticatedMatchingTransferWithoutJwtOrSale"` | Java 17 / H2 | PASS — 1 test, 0 failures, 0 errors, 0 skipped | Maven output |
| `./mvnw.cmd -o -B test "-Dtest=TransactionExcelImportIntegrationTest#openApiDocumentsBothMultipartImportRoutes" "-Dpaspm.test.export-openapi=true"` | Java 17 / H2 runtime export | PASS — 1 test, 0 failures, 0 errors, 0 skipped; 140 paths / 175 operations | Maven output and generated `/v3/api-docs` |
| PowerShell-extracted `backend` selector from `.github/scripts/test-groups.py`; `./mvnw.cmd -o -B clean verify "-Dtest=$selector"` | Java 17 / H2 | PASS — 76 registered suites, 1,094 tests, 0 failures, 0 errors, 0 skipped | Maven output; selector checked against existing test classes |
| OpenAPI `security: []`, payload schema and endpoint operation | Runtime export compared with committed JSON | PASS — operation-level authentication is explicitly empty; header/body/ack schemas match runtime | Runtime `/v3/api-docs`; surgical OpenAPI update |
| `git diff --check`, final tree and `.env` status | Local worktree | PASS — whitespace check clean; no `.env` changes | Git status and diff check |
| MySQL CI group and live SePay Test Mode transfer | MySQL / SePay | NOT RUN | Requires CI MySQL environment and account-owner-controlled live test |

The first export invocation had an unquoted Maven system-property argument and failed before test execution; the corrected quoted command above passed. The Python launcher was unavailable, so the registered backend class list was extracted with PowerShell and every selector was checked against the existing test source tree before running.

## 6. Previous evidence referenced

Earlier in this task, before context compaction, the full `CartIntegrationTest` ran 27 tests with 0 failures, 0 errors and 0 skipped; the concurrency case ran separately with 1/1 passing. These are previous local H2 results, not a MySQL, CI or live SePay result. The current backend-group run is the final regression check.

## 7. Limitations and next actions

The webhook is verified only for the confirmed Test Mode JSON/HMAC contract. Production credentials, live SePay connectivity, bank provisioning and real transfers are not verified; live readiness remains NOT_READY. The HMAC secret must be configured by the operator through `SEPAY_WEBHOOK_SECRET`. Any credential accidentally disclosed during the conversation must be rotated by its account owner; its value is not repeated here.

## 8. Delivery

Delivery is through a pull request into `dev`; commit, PR and merge status are tracked by the repository hosting platform. This record does not claim live SePay Test Mode verification.
