# ROC-20261228-019 — Join Phase 1 and Phase 2

| Field | Value |
|---|---|
| Date | 2026-12-28, Asia/Ho_Chi_Minh |
| Agent | Claude |
| Type | Integration, tests and documentation |
| Features | F06 |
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
