# ROC-20261228-017 — Store industry and stock priority

| Field | Value |
|---|---|
| Date | 2026-12-28, Asia/Ho_Chi_Minh |
| Agent | Codex |
| Type | Implementation, database, tests and documentation |
| Features | F01, F02, F03 and F05 version assertions |
| Branch and base | Khoi/feat/ext-p2-stock-industry from 6d6efa7 |
| Release | Local only, unreleased |
| Index | [Daily record](README.md) |

## 1. Request and scope

Implement extension items 22 and 17 under [DEC-20261228-17](../../decisions/2026-12-28/DEC-20261228-17-stock-priority-and-industry.md).

## 2. Changes

Store administration supports industry. The new product form defaults expiry from industry. Merchandisers save one stock priority with optimistic concurrency and last-editor metadata. No sellable stock suppresses the effective value. Alpha applies to either source. Exact expiry arithmetic, EFIM and historical snapshots are preserved.

## 3. Files

V45, catalog/store, utility, StoreAdministrationHttpTest, UtilityIntegrationTest, four version lines in FoodMartScaleSyntheticE2EMySqlIntegrationTest, scripts/seed/team_demo_electronics.sql, the decision and F01–F03 contracts and handoffs.

## 4. API and compatibility

The [utility contract](../../api/F03_UTILITY_API.md) adds PUT stock-priority. Store writes accept optional industry. The new frozen tag is W2_EXPIRY_STOCK_SEASON_V1. Stored matrices without source and value retain their old hash. Readers must handle the new tag before release.

## 5. Verification

Full Maven clean verify with CI opt-ins and FoodMart enabled ran 1,296 tests. 1,284 passed, 2 failed assertions, 1 errored and 9 were skipped. The current GET scores tag differs in RetailCatalogUtilityIntegrationTest and its MySQL subclass. UtilitySnapshotRoutingTest builds its own schema without the new columns. The same three classes passed 22/22 on origin/dev 5821443.
Standalone FoodMart run with paspm.test.foodmart-e2e=true passed all three tests. The realistic dense measurement reports OUTPUT_LIMIT under ABSOLUTE 500 as previously documented. The standard fixture retained total 17590.000000. A disposable MySQL V43 to V45 upgrade preserved the complete original matrix and hash. Concurrent writes returned 200 and 409.

FE lint, build and 1,107 tests passed. Both browser fixture scripts stopped at pre-existing mismatches on the batch code input and saved mining submission. Both were reproduced against the base UI. Six screenshots were captured against the local demo.

## 6. Previous evidence

The [whole-unit fallback record](../2026-11-19/03-f05-spmf-whole-dong-fallback.md) describes the synthetic dense fixture limit.

## 7. Limitations

Remote CI and Phase 1 acceptance tests were not run. The manual input was outside the original research evaluation. Recommendation reader integration and the separate Priority Layout A stock list are deferred until after Phase 1.

## 8. Delivery

Local commits only. No push, pull request or merge.
