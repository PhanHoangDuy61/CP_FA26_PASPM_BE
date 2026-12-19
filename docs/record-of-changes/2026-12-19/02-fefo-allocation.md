# ROC-20261219-002 — FEFO batch allocation for checkout

| Field | Value |
|---|---|
| Record ID | ROC-20261219-002 |
| Date / timezone | 2026-12-19 / Asia/Ho_Chi_Minh |
| Agent | Claude Code |
| Type | Implementation |
| Features | F12 (checkout holds, pickup completion, online settlement), F02 (documentation only) |
| Branch / base HEAD | `Khoi/feat/fefo-allocation` / `35ad41003e787c10bdedcf3f66c1047a2cb36612` |
| Execution status | COMPLETED |
| Release status | PR_OPEN |
| Daily summary | [2026-12-19 README](README.md) |

## 1. Request and scope

Implement [DEC-20261219-02](../../decisions/2026-12-19/DEC-20261219-02-fefo-allocation.md): switch batch allocation from FIFO (`received_at`, `batch_id`; DEC-20261208-01) to FEFO (`expiry_date`, `received_at`, `batch_id`) everywhere stock is held or consumed, never allocate expired or BLOCKED batches, and keep the rest of the checkout behaviour.

## 2. Change details

### Changed

- `CheckoutService.allocate` orders eligible batches by `CASE WHEN expiry_date IS NULL THEN 1 ELSE 0 END, expiry_date, received_at, batch_id`. Batches without an expiry date go last (the column is nullable for Products that do not require an expiry).
- `CheckoutService.consumeHeldStock`, used by pay-at-pickup completion and the online-transfer settlement, locks the held batches in the same FEFO order, so holding and consuming take row locks in one consistent order.
- Eligibility is unchanged: `status='ACTIVE'`, `remaining_quantity>0`, expiry date today or later (Store-local). Batch status values are `ACTIVE`/`BLOCKED`; there is no `INACTIVE` batch status.
- Checked: no F04 import path deducts batch stock; storefront/cart sellable quantities are order-independent sums.

### Unchanged

Hold lifetime (15 minutes, capped at the earliest held batch's expiry-day boundary, kept after `PREPARING`), idempotency, version checks, exactly one F04 sale on `COMPLETED`, F02 protection of held stock. Existing holds are not re-allocated.

### Database

N/A — no migration.

### Documentation

DEC-20261219-02 (and a "superseded in part" note on DEC-20261208-01); F12 API, handoff and README; F02 API inventory rules; SRS FR-12.3 and BR-39; ARCHITECTURE_SDD module/migration/decision wording; BRD decision log; API changelog; OpenAPI `createCheckoutOrder` description.

## 3. Files changed

| Path | Change | Content |
|---|---|---|
| `src/main/java/vn/edu/fpt/paspm/storefront/checkout/CheckoutService.java` | Modified | FEFO order for holding and consuming |
| `src/main/java/vn/edu/fpt/paspm/storefront/checkout/CustomerCheckoutController.java` | Modified | OpenAPI description of the allocation rule |
| `src/test/java/vn/edu/fpt/paspm/storefront/checkout/FefoAllocationIntegrationTest.java` | Added | 7 cases; registered in the `backend` CI group |
| `src/test/java/vn/edu/fpt/paspm/storefront/checkout/CheckoutV40UpgradeMySqlTest.java` | Modified | Expectations follow FEFO (earliest-expiring batch covers the order) |
| `.github/scripts/test-groups.py` | Modified | Registers the new test class |
| `docs/...` | Added / Modified | See §2 Documentation |

## 4. API and compatibility impact

No route, request, response, RBAC or Store-isolation change. Which batches a new order holds changes from oldest-received to earliest-expiring. OpenAPI stays 147 paths / 183 operations.

## 5. Verification executed in this session

| Command / method | Environment | Actual result | Evidence |
|---|---|---|---|
| `./mvnw -B test -Dtest=FefoAllocationIntegrationTest` before the change | Local macOS, Java 17, H2 | FAIL as expected: 7 tests, 4 failures (FIFO picked the older-received batch; split order; online settlement consumed the FIFO hold; concurrent orders held across two batches). Tie, expired/BLOCKED and hold-deadline cases already passed | Local Maven output |
| `./mvnw -B test -Dtest='FefoAllocationIntegrationTest,OrderStatusTransitionIntegrationTest,CartIntegrationTest'` after the change | Local, H2 | PASS, 103 tests, 0 failures | Local Maven output |
| `./mvnw -B clean verify -Dtest="$(python3 .github/scripts/test-groups.py backend)"` | Local, H2 (CI backend group) | PASS, 698 tests, 0 failures/errors/skips, BUILD SUCCESS | Local Maven output |
| `./mvnw -B clean verify -Dtest="$(python3 .github/scripts/test-groups.py mysql)" -Dpaspm.test.mysql=true` | Local throwaway MySQL 8.4.11 (temp datadir, port 33318, stopped and deleted afterwards) | PASS, 212 tests, 0 failures/errors/skips; `CheckoutV40UpgradeMySqlTest` 1/1 checks the FEFO pick on MySQL | Local Maven output |
| OpenAPI runtime export (`-Dpaspm.test.export-openapi=true`) | Local, H2 | PASS; only the `createCheckoutOrder` description was copied | Local Maven output |
| Full `integration` job (whole suite with SPMF) | — | NOT RUN locally; runs in PR CI | — |

## 6. Previous evidence referenced

ROC-20261219-001 (merged by PR #78) for the order state machine this change builds on.

## 7. Limitations and next actions

- `FefoAllocationIntegrationTest` runs on H2 only; MySQL ordering is covered by `CheckoutV40UpgradeMySqlTest`.
- Diagram backlog: any UML page that says FIFO reservation for F12 should say FEFO.
