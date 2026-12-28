# ROC-20261228-019 — Join Phase 1 and Phase 2

| Field | Value |
|---|---|
| Date | 2026-12-28, Asia/Ho_Chi_Minh |
| Agent | Claude |
| Type | Integration, tests and documentation |
| Features | F06, F07 |
| Branch and base | Khoi/feat/ext-v2-join from the local dev_v2 |
| Release | Local only, unreleased. Frontend and backend belong together |
| Index | [Daily record](README.md) |

## 1. Request and scope

Phase 2 gives a Product a stock priority. Phase 1 recommendations still recorded only the expiry risk. The owner asked to join them under [DEC-20261228-17](../../decisions/2026-12-28/DEC-20261228-17-stock-priority-and-industry.md).

## 2. Recommendation eligibility (F06)

- Every checked Product records `prioritySource` and `priorityValue`, the same U as F03 on current data. New checks use `W2_EXPIRY_STOCK_SEASON_V1`.
- Older stored checks keep their version and shape. An unknown version returns 409.
- The inventory fingerprint is unchanged, so the new version alone is never reported as an inventory change.

`RecommendationStockPriorityIntegrationTest` covers a new recommendation with a STOCK and an EXPIRY Product, an empty and an inactive Product, an old recommendation, an old approved one that stays usable, and an unknown version.

## 3. Stock priority list (F07)

- `priority-suggestions` returns a third list, `stock`, in `COMBINED` and in the new mode `STOCK_ONLY`: ACTIVE Products that do not require expiry, with a stock priority above 0 and sellable stock, by priority descending and then Product ID. The policy version is `PRIORITY_SECTIONS_V2`.
- The expiry and seasonal rankings and the purchase-frequency baseline are unchanged. Layouts saved under V1 open and keep their evidence.
- **Not done, waiting for the owner:** placing these Products in a layout. The checks of V39 and V40 fix the allowed zones, their limits and the campaign modes, so this needs a new migration. Until then a campaign with `STOCK_ONLY` is refused with 400.

Three new tests in `LayoutCampaignIntegrationTest` cover order and filters, the refused campaign mode and zone, and an older layout. One existing assertion now expects V2 for a newly saved placement, because the owner asked to raise the version.

## 4. API and compatibility

Additive response fields and one new query value. No migration, path or operation. Deploy the frontend before or together with the backend.

## 5. Delivery

Local commits only. No push, pull request or merge.
