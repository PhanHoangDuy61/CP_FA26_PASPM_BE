# ROC-20261129-001 — Campaign promotions and bundle discounts

| Field | Value |
|---|---|
| Record ID | ROC-20261129-001 |
| Date / timezone | 2026-11-29 / Asia/Ho_Chi_Minh |
| Agent | Copilot |
| Type | Implementation / Database / Documentation |
| Features | F02, F03–F05 contract preservation, F07/F08, F09, F10 |
| Branch / base HEAD | `Duy/feat/promo-bundle-discounts` / `0581b24` |
| Execution status | COMPLETED locally |
| Release status | UNRELEASED |
| Daily summary | [README](README.md) |

## 1. Request and scope

Implement the PO-approved promotion and bundle pricing rules across campaign layout, public storefront and cart while preserving the standard F02 selling price and historical F04 transaction `unit_price`. Continue in the existing branch and preserve its pre-existing work. No branch creation, commit, push or merge was performed.

Business rules are recorded in [DEC-20261129-01](../../decisions/2026-11-29/DEC-20261129-01-campaign-promotions-and-bundle-discounts.md).

## 2. Change details

### Added

- F07/F08 campaign-scoped product and bundle promotion management, preflight validation and a dedicated configurable `PROMOTION` zone.
- Activation-time reference price/cost freeze; below-cost activation requires Store Admin confirmation and a persisted reason. Product/time conflicts block publication/activation.
- F09 public offer fields for effective product and bundle offers; no cost or batch data is exposed.
- V33 per-add bundle groups and component quantities. Complete groups alone receive bundle discounts; line changes reconcile affected groups and deterministic allocation sums to the rounded bundle discount.
- V32 campaign promotion schema and V33 cart bundle group/component schema.

### Changed

- F02 standard `sellingPrice` is not overwritten; edits are blocked while an applicable promotion is active. F04 `transaction_item.unit_price` remains the actual price paid, and F03/F05 do not apply current promotions to historical transactions.
- F10 cart response calculates discount, savings and subtotal on read/mutation while retaining stock checks, Store isolation, If-Match, cap 99, and existing event behavior.
- Updated SRS, Glossary, BRD, architecture/schema notes, API contracts, handoffs, RBAC matrix, feature indexes, ERD slice and API changelog/OpenAPI.

## 3. Files changed

| Path | Added / Modified | Content |
|---|---|---|
| `src/main/java/vn/edu/fpt/paspm/layout/` | Added / Modified | Promotion pricing, contracts, repository, service/controller, zone and campaign validation |
| `src/main/java/vn/edu/fpt/paspm/catalog/product/` | Modified | Active-promotion standard-price lock |
| `src/main/java/vn/edu/fpt/paspm/storefront/` | Modified | Effective public offer lookup and additive response fields |
| `src/main/java/vn/edu/fpt/paspm/storefront/cart/` | Modified | Per-add groups, eligibility reconciliation, discount allocation and totals |
| `src/main/resources/db/migration/V32__f07_f08_campaign_promotions.sql` | Added | Campaign promotion and activation audit data |
| `src/main/resources/db/migration/V33__f10_bundle_cart_promotion_groups.sql` | Added | Bundle-add groups and component contributions |
| `src/test/java/vn/edu/fpt/paspm/layout/PromotionPricingTest.java` | Added | Price formulas, bounds and below-cost authorization |
| `src/test/java/vn/edu/fpt/paspm/layout/LayoutCampaignIntegrationTest.java` | Modified | Promotion activation, price freeze, conflicts, zone policy and public product offer |
| `src/test/java/vn/edu/fpt/paspm/storefront/cart/CartIntegrationTest.java` | Modified | Bundle/product discounts, allocation, partial groups, revocation and expired/public offers |
| `.github/scripts/test-groups.py` | Modified | Registers the promotion pricing test class |
| `docs/api/`, `docs/product/`, `docs/features/`, `docs/frontend_handoff/`, `docs/architecture/`, `docs/diagrams/` | Modified | Contracts, status, product rules, handoffs, schema and ERD documentation |
| `docs/decisions/2026-11-29/` | Added | PO-approved business decision |
| `docs/record-of-changes/` | Added / Modified | This record, daily README and index |

## 4. API and compatibility impact

OpenAPI runtime export is **121 paths / 153 operations**: six promotion operations added to the 118 / 147 baseline, no routes removed. Promotion/cart response fields are additive. F02 price editing has a new actionable conflict while an effective promotion is active. V32/V33 are additive migrations; V1–V31 were not edited.

F04 `unit_price` and existing F03/F04 eligibility are unchanged. No F06 evidence, F03 snapshots, historical reports, Layout A or replay rows are rewritten. The offline replay remains a simulation, not a revenue forecast or proof of causal sales lift.

## 5. Verification executed in this session

| Command / method | Environment | Actual result | Evidence |
|---|---|---|---|
| `.\mvnw.cmd -o -B test "-Dtest=PromotionPricingTest,LayoutCampaignIntegrationTest,CartIntegrationTest,StorefrontIntegrationTest,TransactionEvidenceTest,MigrationVersioningTest"` | Local H2 | PASS — 55 tests, 0 failures, 0 errors, 0 skipped | Maven console output |
| `.\mvnw.cmd -o -B test "-Dtest=TransactionExcelImportIntegrationTest" "-Dpaspm.test.export-openapi=true"` | Local H2 | PASS — 26 tests, 0 failures, 0 errors, 0 skipped; runtime export captured | Maven console output |
| `.\mvnw.cmd -o -B clean verify "-Dtest=$testClasses"`; `$testClasses` was expanded and validated from the `backend` list in `.github/scripts/test-groups.py` using Node because `py -3` points to a missing `C:\Python314\python.exe` | Local H2 | PASS — 514 tests, 0 failures, 0 errors, 0 skipped; `BUILD SUCCESS` | Maven console output |
| Parse `docs/api/openapi.json`, count paths/operations and resolve local schema refs | Local | PASS — valid JSON, 121 paths / 153 operations, all local schema references resolve | Node validation output |
| `git diff --check` | Local | PASS; Git reported the existing LF-to-CRLF working-copy warning for `openapi.json` | Git output |

MySQL 8.4 migration/group verification: **NOT RUN**. Hosted CI: **NOT RUN**.

## 6. Previous evidence referenced

No prior test totals are used in the verification results above. The user-provided PO approval and existing DEC/ROC number checks are project context, not test evidence.

## 7. Limitations and next actions

- Validate V32/V33 against a disposable MySQL 8.4 database, including fresh install and upgrade from V31; H2 passing does not prove MySQL DDL compatibility.
- Run hosted CI before any PR merge. No push or PR was requested or performed.
- At the original feature-branch checkpoint, the backend group included 514 H2 tests. After merging Dev on 2026-11-30, `clean verify` passes with 522 tests, 0 failures, 0 errors and 0 skipped; this also covers the F02 Product Image tests introduced on Dev. MySQL 8.4 was not run locally; hosted CI for the synchronized branch is pending.

## 8. Delivery

Local implementation and documentation are complete on `Duy/feat/promo-bundle-discounts`. No commit, push, merge, database deployment or production verification was performed. Unrelated existing worktree changes were retained.
