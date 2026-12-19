# ROC-20261219-001 — Store Admin-only order status and enforced order transitions

| Field | Value |
|---|---|
| Record ID | ROC-20261219-001 |
| Date / timezone | 2026-12-19 / Asia/Ho_Chi_Minh |
| Agent | Claude Code |
| Type | Implementation / Bugfix |
| Features | F12 (orders), F11 (campaign revenue), FE store orders (separate PR) |
| Branch / base HEAD | `Khoi/fix/order-status-store-admin` / `8b88773b8a6fa9f7c2eb6f16fc2980f6a33d5b64` |
| Execution status | COMPLETED |
| Release status | MERGED_TO_DEV (PR #78, `35ad410`) |
| Daily summary | [2026-12-19 README](README.md) |

## 1. Request and scope

Implement the Product Owner decisions recorded in [DEC-20261219-01](../../decisions/2026-12-19/DEC-20261219-01-order-status-store-admin.md): order status changes are Store Admin-only; unpaid orders follow `PENDING_PAYMENT → PREPARING → READY → COMPLETED`; paid orders keep `CONFIRMED → PREPARING → READY → COMPLETED`; every other transition returns `409 ORDER_STATUS_CONFLICT`. Online payment code stays. The PO also answered, in the same session, the conflict between the 15-minute hold and the longer flow (hold kept after `PREPARING`) and the missing staff cancellation (Store Admin may cancel unpaid orders before completion).

Also confirm or refute the suspected bug that pay-at-pickup orders make Campaign Analytics revenue unavailable, and fix it only if confirmed.

### Cancellation rules before this change

- Who: only the owning `END_CUSTOMER` (`POST /api/storefront/{storeSlug}/checkout/orders/{orderId}/cancel`). Store staff had no cancel action; `PATCH .../status` with `CANCELLED` returned 409.
- From: an unexpired, unpaid `PENDING_PAYMENT` order. An already `CANCELLED` order replays 200. An expired order is marked `EXPIRED` and returns `409 ORDER_NOT_CANCELLABLE`.
- Inventory: the `HELD` reservation becomes `RELEASED` (stock was never deducted), pending payment attempts become `EXPIRED`.
- System expiry: when the hold deadline (15 minutes, capped at the batch expiry-day boundary) passes, a `PENDING_PAYMENT` order becomes `EXPIRED` lazily on customer reads, and the reservation becomes `EXPIRED`.

Customer cancellation is unchanged by this record.

## 2. Change details

### Changed

- `PATCH /api/store/orders/{orderId}/status` is `@PreAuthorize("hasRole('STORE_ADMIN')")`; the MERCHANDISER path and the role argument were removed from `CheckoutService.updateStatus`.
- `CheckoutService.updateStatus` dispatches on payment state and the `from>to` pair. `READY → COMPLETED` on an unpaid order runs the former pay-at-pickup completion (consume exactly the held allocation, `PAID`, one F04 sale). `PENDING_PAYMENT → COMPLETED` is rejected.
- Held stock: a `HELD` reservation of a `PREPARING`/`READY` order stays counted in allocation (`CheckoutService.allocate`) and in F02 batch protection (`InventoryBatchRepository.activeReservedQuantity`) after its original deadline. Completion no longer checks the original deadline, but held batches must still be ACTIVE and unexpired.
- Store Admin can set `CANCELLED` on an unpaid `PENDING_PAYMENT` (unexpired), `PREPARING` or `READY` order; the hold is released.

### Fixed

- Campaign Analytics revenue (`CampaignRevenue.orderEvidence`). **Confirmed:** a completed pay-at-pickup order has no SYSTEM `PENDING_PAYMENT → CONFIRMED` row, so `paid_at` was `NULL` and the whole revenue result became unavailable (new test failed with `complete=false` before the fix). Now a USER transition out of `PENDING_PAYMENT` while unpaid marks the order as pay at pickup, and its USER `COMPLETED` transition is used as payment time. Transfer orders without the SYSTEM row stay unavailable.

### Database

N/A — no migration.

### Documentation

DEC-20261219-01; F12 API (state table, RBAC row, errors, Vietnamese section); F12 handoff (breaking change for MERCHANDISER, action table); F12 feature README; F11 API revenue evidence; SRS FR-12.3/FR-12.4; BRD decision log; RBAC matrix; F12 state diagram; API README and changelog; OpenAPI operation summary/description.

## 3. Files changed

| Path | Change | Content |
|---|---|---|
| `src/main/java/vn/edu/fpt/paspm/storefront/checkout/StoreCheckoutController.java` | Modified | Store Admin-only PATCH |
| `src/main/java/vn/edu/fpt/paspm/storefront/checkout/CheckoutService.java` | Modified | Transition table, staff cancel, kept hold |
| `src/main/java/vn/edu/fpt/paspm/catalog/inventory/InventoryBatchRepository.java` | Modified | Kept hold protects the batch |
| `src/main/java/vn/edu/fpt/paspm/dashboard/CampaignRevenue.java` | Modified | Pay-at-pickup payment evidence |
| `src/test/java/vn/edu/fpt/paspm/storefront/checkout/OrderStatusTransitionIntegrationTest.java` | Added | 68 cases; registered in the `backend` CI group |
| `src/test/java/vn/edu/fpt/paspm/dashboard/CampaignRevenueTest.java` | Modified | 3 revenue regression cases (also run by `CampaignRevenueMySqlTest`) |
| `src/test/java/vn/edu/fpt/paspm/storefront/cart/CartIntegrationTest.java` | Modified | Pickup flow goes through PREPARING/READY |
| `src/test/java/vn/edu/fpt/paspm/storefront/checkout/CheckoutV40UpgradeMySqlTest.java` | Modified | New `updateStatus` signature |
| `.github/scripts/test-groups.py` | Modified | Registers the new test class |
| `docs/...` | Added / Modified | See §2 Documentation |

## 4. API and compatibility impact

- **Breaking for MERCHANDISER:** `PATCH /api/store/orders/{orderId}/status` returns 403. Read access is unchanged.
- **Breaking for clients that sent `COMPLETED` on a `PENDING_PAYMENT` order:** they must step through `PREPARING` and `READY`.
- New allowed value for Store Admin: `CANCELLED` on unpaid orders. No request or response shape change. OpenAPI stays 147 paths / 183 operations.
- Store isolation, version check and idempotency are unchanged.

## 5. Verification executed in this session

| Command / method | Environment | Actual result | Evidence |
|---|---|---|---|
| `./mvnw -B test -Dtest=CampaignRevenueTest` with only the new pay-at-pickup case added, before the fix | Local macOS, Java 17, H2 | FAIL as predicted: 14 tests, 1 failure (`payAtPickupCompletionCountsAsPaymentAndCompletionEvidence`: `complete` was false) — bug confirmed | Local Maven output |
| `./mvnw -B test -Dtest=OrderStatusTransitionIntegrationTest` before the service change | Local, H2 | FAIL as expected: 68 tests, 12 failures (MERCHANDISER got 409 not 403; `PENDING_PAYMENT → PREPARING`/staff cancel rejected; `PENDING_PAYMENT → COMPLETED` accepted) | Local Maven output |
| `./mvnw -B test -Dtest='OrderStatusTransitionIntegrationTest,CartIntegrationTest'` after the change | Local, H2 | PASS, 96 tests, 0 failures/errors/skips | Local Maven output |
| `./mvnw -B test -Dtest='CampaignRevenueTest,DashboardIntegrationTest'` after the fix | Local, H2 | PASS, 25 tests (16 + 9), 0 failures | Local Maven output |
| `./mvnw -B clean verify -Dtest="$(python3 .github/scripts/test-groups.py backend)"` | Local, H2 (CI backend group) | PASS, 691 tests, 0 failures/errors/skips, BUILD SUCCESS | Local Maven output |
| `./mvnw -B clean verify -Dtest="$(python3 .github/scripts/test-groups.py mysql)" -Dpaspm.test.mysql=true` | Local throwaway MySQL 8.4.11 (`mysqld --initialize-insecure`, temp datadir, port 33317, stopped afterwards), Homebrew `mysql`/`mysqldump`, executable copy of `provision-restore.py` | PASS, 212 tests, 0 failures/errors/skips, BUILD SUCCESS; includes `CampaignRevenueMySqlTest` 16/16, `CheckoutV40UpgradeMySqlTest` 1/1, `CartMySqlIntegrationTest` 28/28 | Local Maven output |
| `./mvnw -B test -Dtest='TransactionExcelImportIntegrationTest#openApiDocumentsBothMultipartImportRoutes' -Dpaspm.test.export-openapi=true` | Local, H2 | PASS; runtime export used only to copy the changed operation summary/description (other pre-existing drift left untouched) | Local Maven output |
| Full `integration` job (whole suite with SPMF) | — | NOT RUN locally; runs in PR CI | — |

## 6. Previous evidence referenced

The suspected revenue bug came from a code-reading audit note outside the repository (marked NOT RUN there); this record's test is the first execution.

## 7. Limitations and next actions

- Hold allocation stayed FIFO by `received_at`, then `batch_id` (DEC-20261208-01) in this record; the PO then chose FEFO in DEC-20261219-02 (ROC-20261219-002).
- A batch whose expiry date is edited after an unpaid order entered `PREPARING` is not blocked by `latestActiveReservationExpiry` (kept holds have no deadline); completion then returns `409 INSUFFICIENT_SELLABLE_STOCK` and the Store Admin can cancel.
- Store order lists do not expire stale `PENDING_PAYMENT` orders by themselves (unchanged); a Store Admin action on one marks it `EXPIRED`.
- Diagram backlog: the UML pack pages for F12 order states should follow `docs/diagrams/mermaid/state-f12-order-payment.mmd`.
