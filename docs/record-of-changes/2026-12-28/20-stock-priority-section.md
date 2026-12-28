# ROC-20261228-020 — Stock Priority section and public industry

| Field | Value |
|---|---|
| Date | 2026-12-28, Asia/Ho_Chi_Minh |
| Agent | Claude |
| Type | Feature, migration, tests and documentation |
| Features | F07, F08, F09, F10 |
| Branch and base | Khoi/feat/ext-v2-stock-zone from the local dev_v2 |
| Release | Local only, unreleased. Frontend and backend belong together |
| Index | [Daily record](README.md) |

## 1. Request and scope

The owner approved a separate Stock Priority section ([DEC-20261228-18](../../decisions/2026-12-28/DEC-20261228-18-stock-priority-section.md)) and a neutral default picture for Stores outside food and beverage.

## 2. Changes

- V46 extends two CHECK constraints (`ck_placement_zone`, `ck_campaign_priority_source`) and adds the STOCK limit to the saved capacity policy.
- The layout service accepts STOCK placements, freezes their stock priority and sellable units, and checks the list again at every status change.
- The public Store returns `industry` in the Store list, the home view and the cart.

## 3. Effect on existing data and clients

- Old layouts, campaigns and evidence are unchanged.
- An older frontend cannot save the capacity policy, because the policy now needs the section STOCK. Ship both sides together.

## 4. Tests

New: `StockZoneV46MigrationTest` (H2), `StockZoneV46MySqlTest`, two cases in `LayoutCampaignIntegrationTest`, one group of checks in `LayoutCapacityPolicyTest`. Existing tests that list the public Store fields or the section order now include the new item. `CheckoutV40UpgradeMySqlTest` runs the current code on the V38 schema on purpose, so its fixture adds the V45 column `industry`. The results of the full run are in the extension report of the owner, not here.
