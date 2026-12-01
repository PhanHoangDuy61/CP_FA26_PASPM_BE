# F07/F08 React / TypeScript integration handoff

**OpenAPI client generation:** snapshot Product search uses the explicit ID `layoutSnapshotProducts`. The other renamed generated methods are listed in [ROC-20261125-010](../record-of-changes/2026-11-25/10-f07-openapi-annotations.md). Campaign promotions and the PROMOTION zone are additive.

This handoff is for frontend integration with the current backend contract; it does not implement the UI. See the [F07/F08 API contract](../api/F07_F08_LAYOUT_CAMPAIGN_API.md) for all operations, fields, metrics, and lifecycle rules. Authenticate through the existing F01 flow and send the bearer token. The backend derives Store scope from the token; never send a Store ID.

## Roles and workflow

| Capability | MERCHANDISER | STORE_ADMIN |
|---|---:|---:|
| Read layouts, policy, recommendations, campaigns, reports and active layout | Yes | Yes |
| Create campaign, edit B, mark B READY, simulate, record decision, publish, withdraw | Yes | No |
| Activate, end, rollback | No | Yes |

Suggested screens:

1. **Layout list/detail/preview.** `GET /api/layouts` supports optional `campaignId`, `page`, and `pageSize`. Read a layout or preview through `GET /api/layouts/{id}` or `/preview`. Show A as read-only. Label its score and B's score **Weighted utility (snapshot)**, not revenue/profit.
2. **Recommendation and product sources.** Call `GET /api/layouts/recommendations?snapshotId=…` for expandable approved F06 sources and `GET /api/layouts/products?snapshotId=…&q=…&page=…&pageSize=…` for searchable snapshot products. A sourced placement carries `sourceRecommendationId`; a manual placement uses `null`. One source recommendation may supply multiple independent placements, but a product may appear once in B. `PROMOTION` is a manually sourced zone; it has its own configurable capacity and is not an alias for `BANNER`.
3. **Edit B.** Send `{expectedVersion, placements:[{productId,zone,blockNo,position,sourceRecommendationId}]}` to `PUT /api/layouts/{id}/placements`. Replace local state with the returned layout/version. Re-fetch after a 409 and let the user resolve conflicts. `POST /api/layouts/{id}/ready` also requires the current layout version. Save visibly distinguishes F06 provenance from manual source and shows per-product validation errors.
4. **Campaign setup.** `POST /api/campaigns` with `{name,snapshotId,recommendationIds}` returns campaign, A ID and B ID. A ranks products by distinct transaction frequency in the snapshot (descending, then product ID ascending); B can be edited while DRAFT. Read campaign/detail and paginate with server `totalElements`.
5. **Optional simulation.** Make A and B READY, then POST `/api/campaigns/{id}/simulations` with current campaign/A/B versions and an inclusive date range whose start is strictly after the snapshot's `rangeEnd`. Overlapping or earlier ranges return `400`. Keep a synchronous loading indicator until the response. Render `simulated:true`, both layout versions, assumptions, dataset hash, range, sample sizes and nullable metric rates. Do not show a fabricated progress bar. Show nullable rates as N/A and numeric zero as 0%.
6. **Decision and publish.** A simulation is optional. Send `KEEP_A` or `CHOOSE_B` with expected campaign version; attach a report ID only if it matches the current layout versions. Publish with the updated version. Publish does not alter the storefront.
7. **Store Admin activation.** Activate a published campaign after rechecking current state. Only activation changes `GET /api/storefront/active-layout`. Ending returns the default layout. Rollback restores the prior active campaign from history or default if none exists.
8. **Promotions.** While DRAFT, Merchandisers create/read/update/delete campaign promotions under `/api/campaigns/{campaignId}/promotions`. PRODUCT promotions target one product in a `PROMOTION` placement; BUNDLE promotions target one `BUNDLE + blockNo`. Use the validation endpoint before publish and activation. Activation freezes the reference selling price, cost and promotional price. Below-cost offers require `allowBelowCost`, a stored reason and explicit `confirmBelowCost:true` from a Store Admin. Handle `409 PROMOTION_VALIDATION_FAILED` and `409 PROMOTION_BELOW_COST` without silently choosing another offer.

## Response/state handling

- Layout and campaign edits use optimistic `expectedVersion`; on `409`, reload the resource instead of retrying the stale payload.
- Promotion updates use `expectedVersion`. Offers do not stack; overlapping offers for any shared Product are a publish/activation conflict.
- Handle `401` through existing session logic; `403` as role denial; `404` as missing or outside the current Store; `400` as request validation; and `409` as stale version, invalid state, or live eligibility conflict.
- Withdraw only applies to PUBLISHED and returns the campaign to DRAFT while clearing its decision/selection. Editing creates a new revision; a report can be attached to a new decision only when it matches the current layout versions.
- Lifecycle statuses: `DRAFT -> PUBLISHED -> ACTIVE -> ENDED`; `PUBLISHED -> DRAFT` is the explicit withdrawal transition. Simulation/report reads are synchronous/persisted; no endpoint needs polling.
- Cancel stale GET requests on route/Store change. Clear Store-scoped caches when the authenticated identity changes.
- Keep int64 IDs/versions and decimals losslessly if the frontend's numeric adapter requires it. JSON IDs/versions are numbers, not quoted strings.

## Simulation interpretation

The simulator replays historical completed, F03-eligible transactions strictly after the selected snapshot's training date range and excludes training transaction IDs. It retains equal-content baskets with distinct transaction IDs. Hit rate, saved-layout `BUNDLE + blockNo` conversion, and captured utility use the formulas and sample sizes in the [API contract](../api/F07_F08_LAYOUT_CAMPAIGN_API.md). F06 provenance does not define a simulation block. This is not a real-user A/B test and does not establish causal impact or forecast revenue/profit.

## 2026-11-19 — zone caps, top-K baseline, equal-size comparison (all additive)

- `GET /api/layouts/policy` returns configured caps (BANNER 5/5, BUNDLE 6/24, CROSS_SELL 3/12, FBT 3/12, PROMOTION 6/24, BASELINE 77/77 blocks/products). Use them to limit the editor; the server rejects over-cap placements with 400. B's editable zones sum to a maximum of 23 blocks and 77 product placements.
- Baseline A of a new campaign holds at most 77 products (top-K by frequency), matching B's maximum product capacity for equal-size replay. Old campaigns keep their A.
- New `LayoutView` fields on **layout B**: `equalSizeBaselineScore` (A's score over its first N products, N = distinct products in B) and `equalSizeProductCount`. Show "difference vs A" as `B.weightedUtilityScore − B.equalSizeBaselineScore`. Both fields are `null` on layout A, whose `weightedUtilityScore` stays the full-A score.
- Reports from `OFFLINE_REPLAY_V2` onward use the top-N comparison. Show `assumptions.comparedProductCountN` and `assumptions.baselineProductCount` ("B: N products vs A's top N of |A|"). For `OFFLINE_REPLAY_V1` reports, A was measured in full; label them accordingly.

See [F07/F08 API](../api/F07_F08_LAYOUT_CAMPAIGN_API.md) and [DEC-20261119-06](../decisions/2026-11-19/DEC-20261119-06-layout-caps-topk-baseline-equal-size.md).

## 2026-11-25 — Priority coverage (additive)

- Render `priorityCoverage` as a share (`0.25` means 25%). Show `priorityCoverageDenominator` as the actual displayed product count. The backend reads frozen W > 1. The UI does not recalculate it.
- Layout detail and preview show coverage for the full A or B. A in an `OFFLINE_REPLAY_V4` report uses the top-N products actually compared. If `nExceedsBaseline` is true, display that all of A was used and show each side's own count.
- Display N/A for a null rate. An empty draft B has denominator 0. A positive denominator with null rate signals unavailable frozen W. Historical reports retain null coverage and denominator. Zero evaluation transactions can still have numeric coverage.
