# ROC-20261228-018 — Fixes from the Phase 2 review

| Field | Value |
|---|---|
| Date | 2026-12-28, Asia/Ho_Chi_Minh |
| Agent | Claude |
| Type | Bug fix, tests and documentation |
| Features | F01, F03 and the electronics demo seed |
| Branch and base | Khoi/feat/ext-p2-review-fixes from cf2ff2e |
| Release | Local only, unreleased |
| Index | [Daily record](README.md) |

## 1. Request and scope

The owner accepted the six findings of the Phase 2 review and the additions now recorded in [DEC-20261228-17](../../decisions/2026-12-28/DEC-20261228-17-stock-priority-and-industry.md).

## 2. Changes

- **Demo seed.** With `mysql --force`, a second run wrote demo rows into another Store, because `LAST_INSERT_ID()` kept an older value. The Store id is now taken only when the insert created a row. The file also needs `@confirm_demo_seed = 'YES'` for every run. The `mysql` client sends a comment as its own statement, which resets `ROW_COUNT()`, so nothing may stand between the insert and that line.
- **Industry.** Jackson accepted a number and read it as a position (3 became ELECTRONICS). Only the exact names are accepted now; everything else returns 400.
- **Inactive product.** Scores adds `productStatus` and `stockOnHand`. The warning is "Product is inactive: priority is not applied" instead of "Out of stock". U stays 0, as before.
- **Texts.** The OpenAPI summary of the weight configuration names stock as well as expiry. The other three findings are in the frontend.

## 3. API and compatibility

Two response fields are added; no field is removed. A numeric industry, never documented, now returns 400. No migration.

## 4. Verification

`DemoElectronicsSeedMySqlTest` (4 tests, MySQL), one new test in `StoreAdministrationHttpTest` and one in `UtilityIntegrationTest` failed before the fix and pass after it. The seed was also run with the real `mysql` client on a disposable copy: without confirmation, once, twice and three times with `--force`; the rows of all other Stores kept the same checksums.

## 5. Delivery

Local commits only. No push, pull request or merge.
