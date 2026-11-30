# ROC-20261130-004 — F12 checkout, orders and SePay transfer

| Trường | Giá trị |
|---|---|
| Record ID | ROC-20261130-004 |
| Date / timezone | 2026-11-30 / Asia/Ho_Chi_Minh |
| Agent | Copilot SDK |
| Type | Implementation / Database / Documentation |
| Features | F12; F02 reservation guard; F04 actual-price transaction recording; F10 read-only pricing reuse |
| Branch / base HEAD | `Duy/feat/f12-sepay-checkout` / `801f86c` |
| Execution status | IN_PROGRESS |
| Release status | UNRELEASED |
| Daily summary | [README](README.md) |

## 1. Request and scope

Implement F12 from the repository and the PO-approved decisions in the task conversation. Preserve F09/F10 behavior and F04/F03/F05 history. No source changes were present before the feature branch was created.

The PO clarified fulfillment as Store pickup/receipt without delivery data; Store Admin and Merchandiser may progress orders, only Store Admin may complete, record refunds or reconcile Store-attributed exceptions. Active reservations protect their allocated quantity and are capped at the Store-local expiry-day boundary. The PO approved repeated F04 item rows for F12 where needed to preserve exact discounted unit prices; historical rows remain unchanged.

## 2. Change details

### Added

- F12 API contract, handoff, feature contract, state diagram and owner decision DEC-20261130-03.
- V34 checkout/payment schema, quote/order/reservation/payment/reconciliation/refund domain classes and fail-closed SePay adapter boundary.
- F12 checkout and database-transaction-source focused tests.

### Changed

- F02 inventory batch updates now protect quantity/status/expiry when an active F12 reservation exists.
- F03/F04 database source aggregates same-Product F12 transaction item tiers by exact margin without changing historical rows.
- F09/F10 cart/storefront behavior remains unchanged; F12 pricing is a separate server snapshot.

### Database

- V34 is the first free migration after checking fetched remote branch paths; no remote branch contained V34 or higher.

## 3. Files changed

| Path | Added / Modified / Moved / Deleted | Nội dung / lý do |
|---|---|---|
| `docs/api/F12_CHECKOUT_PAYMENT_API.md` | Added | F12 API contract, RBAC, errors and state machines |
| `docs/frontend_handoff/F12_HANDOFF.md` | Added | Screen checklist and integration flow |
| `docs/features/F12/README.md` | Added | Feature scope and readiness |
| `docs/decisions/2026-11-30/DEC-20261130-03-f12-checkout-sepay.md` | Added | PO-approved business rules |
| `docs/diagrams/mermaid/state-f12-order-payment.mmd` | Added | Order/payment/reservation/webhook states |

## 4. API and compatibility impact

Pending implementation. F10 continues to be a cart estimate. New F12 endpoints are additive. The F04 transaction-item uniqueness change is an additive schema capability for F12 price-tier rows only; no existing transaction or snapshot is rewritten.

## 5. Verification executed in this session

| Command / method | Environment | Actual result | Evidence |
|---|---|---|---|
| `git status --short --branch`; `git rev-parse HEAD`; `git rev-parse origin/dev` | Local Windows worktree | PASS — clean before branch creation; HEAD matched origin/dev (`801f86c`) | Session output |
| Fetched-branch path scan for migrations and same-day DEC/ROC IDs | Local Git metadata | PASS — V34 available; DEC-03 available; ROC-03 already used, so ROC-04 selected | Session output |
| CodeGraph survey of F02/F04/F09/F10/auth/security | Current repository index | PASS — F10 estimate/no hold; F04 item uniqueness; F03 rejects duplicate Product rows | Session output |
| `./mvnw.cmd -o -B -DskipTests compile` | Java 17 local | PASS — 207 main sources compiled | Session output |
| `./mvnw.cmd -o -B test "-Dtest=CartIntegrationTest,DatabaseTransactionSourceTest"` | H2/Flight migration V34 | PASS — 22 tests, 0 failures, 0 errors, 0 skipped | Session output |
| `./mvnw.cmd -o -B test "-Dtest=TransactionExcelImportIntegrationTest" "-Dpaspm.test.export-openapi=true"` | H2 runtime export | PASS — exported 141 paths / 174 operations | Session output |

## 6. Previous evidence referenced

No prior test result is claimed for F12.

## 7. Limitations and next actions

Implementation, tests, MySQL verification and OpenAPI export are pending. SePay account, bank/account type, sandbox, webhook payload/authentication and VA API are not supplied or verified.

## 8. Delivery

No commit, push, PR, merge or deployment performed. Source is on `Duy/feat/f12-sepay-checkout`.
