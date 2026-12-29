# F07 Layout Simulator and F08 Campaign API

Source-derived contract for the current working tree. This adds Store-scoped layout, campaign, and promotion operations; it does not change F01–F06 contracts. Swagger is `/swagger`, the UI is `/swagger-ui/index.html`, and the runtime OpenAPI endpoint is `/v3/api-docs`.

## Authorization and common behavior

Every endpoint derives Store scope from the authenticated JWT; clients must not send a `storeId`. `MERCHANDISER` and `STORE_ADMIN` may read layouts, recommendations, campaigns, reports, rejection history, policy, and the active-layout projection. A `MERCHANDISER` creates/edits layouts, creates campaigns, simulates, decides, publishes, and withdraws. A `STORE_ADMIN` rejects, activates, ends, and rolls back. Other roles are denied.

An own-Store resource that does not exist or belongs to another Store returns `404`. Role denial returns `403`; missing/invalid authentication returns `401`. Invalid input returns `400` with `{"error":"Invalid request fields"}`; stale versions, invalid transitions, or live eligibility conflicts return `409` with `{"error":"..."}`. Writing to Layout A is an invalid transition, not invalid input: `PUT /api/layouts/{id}/placements` or `POST /api/layouts/{id}/ready` on an A layout returns `409 {"error":"Layout A is immutable and read-only"}` (DEC-20261126-03). Validation errors and constraint conflicts use the shared API error contract. No endpoint in this feature is asynchronous and no progress percentage or polling endpoint is needed.

Paged reads use `page` (default `0`, minimum `0`) and `pageSize` (default `20`, range `1..100`) and return `{items,page,pageSize,totalElements}`.

## Operations

| Method and path | Role | Response |
|---|---|---|
| `GET /api/layouts` (`campaignId` optional) | Both | Page of Store layouts |
| `GET /api/layouts/policy` | Both | Shared zones and configured capacities |
| `GET /api/layouts/analyses` | Both | Page of the Store's COMPLETED Analyses (READY Snapshot) a campaign can be created from, newest first |
| `GET /api/layouts/recommendations?miningRunId=…` | Both | Page of APPROVED, currently consumable recommendations **sourced from that Analysis**. `?snapshotId=…` alone is the legacy snapshot-scoped listing (see Analysis-based campaigns) |
| `GET /api/layouts/{id}` | Both | Layout with placements, validation, and snapshot utility score |
| `GET /api/layouts/{id}/preview` | Both | Same current validation/score projection for preview |
| `PUT /api/layouts/{id}/placements` | Merchandiser | Updated Layout B |
| `POST /api/layouts/{id}/ready` | Merchandiser | Revalidated Layout B |
| `GET /api/campaigns` | Both | Page of campaign summaries |
| `POST /api/campaigns` | Merchandiser | `201`, new DRAFT campaign created from one COMPLETED Analysis (`miningRunId`, **required**) and its A/B layout IDs |
| `GET /api/campaigns/{id}` | Both | Campaign detail and report IDs |
| `PUT /api/campaigns/{id}/decision` | Merchandiser | Updated campaign |
| `POST /api/campaigns/{id}/simulations` | Merchandiser | `201`, immutable simulated report |
| `GET /api/campaigns/{id}/reports` | Both | Page of immutable reports |
| `GET /api/campaign-reports/{reportId}` | Both | Immutable report |
| `POST /api/campaigns/{id}/publish` | Merchandiser | Published campaign; storefront is unchanged |
| `POST /api/campaigns/{id}/withdraw` | Merchandiser | Withdrawn campaign in DRAFT |
| `POST /api/campaigns/{id}/reject` | Store Admin | `200`, rejected campaign in DRAFT |
| `GET /api/campaigns/{id}/rejections` | Both | `200`, immutable rejection history, newest first |
| `POST /api/campaigns/{id}/activate` | Store Admin | Active campaign |
| `POST /api/campaigns/{id}/end` | Store Admin | Ended campaign; active-layout API returns default |
| `POST /api/campaigns/{id}/rollback` | Store Admin | Restored active-layout projection |
| `GET /api/storefront/active-layout` | Both | Active selected layout or `defaultLayout:true` |
| `GET /api/campaigns/{campaignId}/promotions` | Both | Campaign promotions |
| `GET /api/campaigns/{campaignId}/promotions/{promotionId}` | Both | Campaign promotion detail |
| `POST /api/campaigns/{campaignId}/promotions` | Merchandiser | `201`, new promotion on a DRAFT campaign |
| `PUT /api/campaigns/{campaignId}/promotions/{promotionId}` | Merchandiser | Updated unfrozen promotion; requires `expectedVersion` |
| `DELETE /api/campaigns/{campaignId}/promotions/{promotionId}` | Merchandiser | `204`, removes an unfrozen promotion |
| `POST /api/campaigns/{campaignId}/promotions/validation` | Both | `{valid,errors}`; runs before publish and activation |

## Request examples

Create a campaign with an immutable baseline A and recommendations for editable B. An empty recommendation list is allowed at creation, but B must contain valid blocks before it can become READY or be selected.

```json
{
  "name": "Summer display comparison",
  "miningRunId": 214,
  "recommendationIds": [401, 405]
}
```

`miningRunId` is **required** (2026-11-30, DEC-20261130-04); `snapshotId` is optional and, when sent, must equal the Snapshot of that Analysis. See "Analysis-based campaigns" below.

Replace all placements in B with individual product placements and provenance using the version returned by the last layout response. `sourceRecommendationId` is nullable for manually added products:

```json
{
  "expectedVersion": 2,
  "placements": [
    {"placementId": 801, "productId": 1001, "zone": "BUNDLE", "blockNo": 1, "position": 1, "sourceRecommendationId": 401},
    {"productId": 1002, "zone": "BUNDLE", "blockNo": 1, "position": 2, "sourceRecommendationId": 401},
    {"productId": 1001, "zone": "CROSS_SELL", "blockNo": 1, "position": 1, "sourceRecommendationId": null}
  ]
}
```

A saved row returns its positive `placementId`. Re-send that ID when retaining or moving the row. Omit it for a new occurrence. Omitting a row from the replacement removes that occurrence. An ID outside this layout returns 404. Reusing an ID in the same payload or changing its product returns 400. Legacy clients may omit IDs; unambiguous same-block or single-product matches can retain the saved ID. Clients editing repeated layouts should provide the saved IDs.

`LayoutView.placementCount` counts rows, while `distinctProductCount` counts unique Product IDs. New offline reports record `layoutBPlacementCount` and `layoutBDistinctProductCount` in `assumptions`. Existing reports can omit both. Utility, hit rate, priority coverage and A's comparison prefix still use distinct products. Bundle conversion still evaluates each saved BUNDLE block as a set.

Each B placement requires positive `blockNo` and `position`. The allowed zones are `BANNER`, `BUNDLE`, `CROSS_SELL`, `FBT` and `PROMOTION`. `PROMOTION` placements are manually sourced (`sourceRecommendationId:null`) and only accept PRODUCT promotions; a BUNDLE promotion targets one concrete `BUNDLE + blockNo`. OpenAPI declares the zone set, positive coordinates and nullable `sourceRecommendationId` on the request and response. The legacy response alias `recommendationId` is also nullable. The snapshot product search operation ID is `layoutSnapshotProducts`.

`PUT /api/layouts/{id}/placements` is the only B placement write. A product can appear once, but the same source recommendation ID may be used by multiple placements. Removing or moving one product updates only F07 placement/revision data and does not change F06 evidence or Layout A.

`GET /api/layouts/products?snapshotId=...&q=...&page=0&pageSize=20` returns paginated snapshot products for the editor. Results include current product status, sellable quantity, snapshot weighted utility, deleted/eligible flags and per-product validation errors.

Under [DEC-20261203-01](../decisions/2026-12-03/DEC-20261203-01-bundle-structural-validation.md), a one-Product BUNDLE can be saved in DRAFT. The layout and preview return `valid: false` and `BUNDLE block N: A bundle must contain at least two different products.` Mark Ready, selection, publish, activate and rollback reject an invalid selected B with 409. The rule leaves an eligible selected Layout A available.

Since 2026-12-28 ([DEC-20261228-01](../decisions/2026-12-28/DEC-20261228-01-recommendation-rules-v2.md)) the same rule covers FBT and CROSS_SELL blocks. The message names the block and the correction, for example `FBT block 1: A group must contain at least two different products. Add another product to this block or remove the block.` The BUNDLE message has the same ending. A running campaign keeps showing.

Under [DEC-20261203-03](../decisions/2026-12-03/DEC-20261203-03-layout-duplicate-recommendation-groups.md), Layout B validates equivalent complete groups within a revision. BUNDLE and FBT compare the full set of distinct Product IDs within their own zone, starting at two Products. CROSS_SELL compares the shared source anchor and distinct target IDs, excluding the anchor from the target set. Blocks with manual, missing or mixed source anchors compare their full Product set with other unanchored CROSS_SELL blocks. Position and recommendation, placement and mining-run identities do not affect equality. BANNER and PROMOTION are outside this rule.

A duplicate group saved in DRAFT returns `200` with `valid: false` and an error identifying both blocks, for example `FBT Block 2: A group with the same products already exists in FBT Block 1.` The group error appears in `LayoutView.validationErrors`. Placement-level validity still describes the individual product and source, so the editor can correct and resave the group. Creating a campaign with equivalent complete recommendation groups returns `409` without creating the campaign. Mark Ready, simulation, selecting the invalid B, publishing, activating and rolling back to an invalid selected B return `409`. This rule does not affect an eligible selected Layout A. If a previous active campaign has an invalid selected Layout B, rollback returns `409` and the current campaign stays active. Stored layouts and replay reports remain intact.

`PlacementView.anchorProductId` is the nullable anchor of that placement's own CROSS_SELL source recommendation. `RecommendationOption.anchorProductId` is the nullable frozen F06 anchor for that recommendation. Both are response-only. The public F09 block anchor still requires all placements to agree on the source anchor.

Move B to READY after editing:

```json
{"expectedVersion": 3}
```

Run an optional, synchronous offline simulation. Date bounds are inclusive in the Store timezone; `rangeStart` must be strictly after the selected snapshot's `rangeEnd`, and all three versions must match the current campaign/layouts. A range that overlaps or precedes the training period is rejected with `400`.

```json
{
  "expectedCampaignVersion": 1,
  "expectedLayoutAVersion": 1,
  "expectedLayoutBVersion": 3,
  "rangeStart": "2026-01-01",
  "rangeEnd": "2026-01-31"
}
```

Record a decision; a report is optional. When supplied, it must belong to this campaign and match both current layout versions.

```json
{"expectedVersion": 1, "decision": "CHOOSE_B", "reportId": 72}
```

Publish, withdraw, activate, end, and rollback accept `{"expectedVersion": <current campaign version>}`. Re-read the campaign after each mutation and use the returned version for the next command.

## 2026-11-19 — zone capacities, top-K baseline and equal-size comparison

[DEC-20261119-06](../decisions/2026-11-19/DEC-20261119-06-layout-caps-topk-baseline-equal-size.md). This section supersedes the rules below where they differ.

**Capacities** (`GET /api/layouts/policy` now returns them; `capacityPolicy` keeps its value because an absent cap is still unbounded):

| Zone | maxBlocks | maxProducts | Environment override |
|---|---:|---:|---|
| BANNER | 5 | 5 | `PASPM_LAYOUT_MAX_BLOCKS_BANNER`, `PASPM_LAYOUT_MAX_PRODUCTS_BANNER` |
| BUNDLE | 6 | 24 | `PASPM_LAYOUT_MAX_BLOCKS_BUNDLE`, `PASPM_LAYOUT_MAX_PRODUCTS_BUNDLE` |
| CROSS_SELL | 3 | 12 | `PASPM_LAYOUT_MAX_BLOCKS_CROSS_SELL`, `PASPM_LAYOUT_MAX_PRODUCTS_CROSS_SELL` |
| FBT | 3 | 12 | `PASPM_LAYOUT_MAX_BLOCKS_FBT`, `PASPM_LAYOUT_MAX_PRODUCTS_FBT` |
| PROMOTION | 6 | 24 | `PASPM_LAYOUT_MAX_BLOCKS_PROMOTION`, `PASPM_LAYOUT_MAX_PRODUCTS_PROMOTION` |
| BASELINE | 77 | 77 | `PASPM_LAYOUT_MAX_BLOCKS_BASELINE`, `PASPM_LAYOUT_MAX_PRODUCTS_BASELINE` |

A B placement that exceeds a cap is rejected with 400 (`<ZONE> exceeds configured blocks|products capacity <n>`); a stored layout that exceeds one is shown with that validation error and cannot become READY.

The values above supersede the original owner-approved capacities in [DEC-20261119-06](../decisions/2026-11-19/DEC-20261119-06-layout-caps-topk-baseline-equal-size.md), as amended by [DEC-20261201-01](../decisions/2026-12-01/DEC-20261201-01-layout-capacity-77.md). The five editable B zones now allow up to 23 blocks and 77 product placements in aggregate. BASELINE A is capped at 77 blocks/products so a new A can match the maximum B size. Existing campaigns and stored revisions are unchanged.

## Campaign promotions (2026-11-29, additive)

Merchandisers manage promotions only while the campaign is `DRAFT`. PRODUCT promotions target one product in a `PROMOTION` placement and allow `PERCENT` or `FIXED_AMOUNT`; BUNDLE promotions target one `BUNDLE` block with at least two products and allow `PERCENT` or `FIXED_PRICE`. `discountValue` is non-negative; percentage is limited to 0–100. Requests use ISO-8601 instants, and a valid period has `startsAt < endsAt`.

```json
{
  "type": "PRODUCT",
  "productId": 1001,
  "layoutId": 91,
  "blockNo": 1,
  "discountType": "PERCENT",
  "discountValue": 15,
  "startsAt": "2026-12-01T00:00:00Z",
  "endsAt": "2026-12-15T00:00:00Z",
  "allowBelowCost": false,
  "belowCostReason": null
}
```

Update accepts the same fields plus the current `expectedVersion`. The campaign check validates the selected Layout B, target placements, active/non-deleted Products, prices, cost floor and overlaps. Publish/activation fail with `409 PROMOTION_VALIDATION_FAILED` and actionable error text when the check fails. Offers for the same Product cannot have intersecting periods; promotions do not stack. Store Admin activation is the only point that freezes the reference selling price, cost and final price. A below-cost final price additionally requires `allowBelowCost:true`, a reason and explicit `confirmBelowCost:true` on activation; the approver and reason are persisted. F02 `sellingPrice` remains the standard price and changing it is blocked while a promotion is ACTIVE and in its effective period.

Instants are compared in UTC; a storefront offer is effective only while its campaign is ACTIVE and `startsAt <= now < endsAt`. Currency persists at scale 2 and follows the project VND whole-đồng HALF_UP display rule. Existing transaction `unit_price` values remain the actual paid price; promotions never rewrite transactions or change Mining inputs. Offline replay remains simulated historical analysis, not a revenue forecast or evidence that a discount increased sales.

**Baseline A (`F07_BASELINE_V2`)**: a new campaign's A keeps only the top-K snapshot products in the existing frequency order, `K` = BASELINE `maxProducts` (77 by default); `baseline_params` stores `ruleVersion`, `k` and `candidateProducts`. Campaign creation therefore succeeds for snapshots with more than 77 products. Without a BASELINE cap the V1 behaviour (all products, `F07_BASELINE_V1`) is kept. Existing A layouts are not changed; the BASELINE cap is validated only for V2 baselines.

**Equal-size simulation (`OFFLINE_REPLAY_V2` and later)**: B is compared with the first N products of A in placement order, N = distinct products in B's revision; when N > |A| all of A is used and `nExceedsBaseline` is `true`. The report's `assumptions` add `comparisonMode: EQUAL_SIZE_TOP_N_OF_A`, `comparisonRule`, `comparedProductCountN`, `baselineProductCount` (|A|), `baselineProductsCompared` (min(N, |A|)), `baselineK` and `nExceedsBaseline`. The A row of the report is A's layout and version, with metrics over that prefix. Reports with `algorithmVersion: OFFLINE_REPLAY_V1` are returned exactly as stored (A measured in full).

**Additive `LayoutView` fields** (layout B only, `null` for A): `equalSizeBaselineScore` — weighted utility score of A's first N products; `equalSizeProductCount` — min(N, |A|). For the F07 "difference vs A" use `weightedUtilityScore(B) − equalSizeBaselineScore(B)`; A's `weightedUtilityScore` remains the full-A score. No field was removed or renamed; no route changed.

## Analysis-based campaigns (2026-11-30, DEC-20261130-04)

A **new** campaign is created from exactly one **COMPLETED Analysis** (a mining run; `miningRunId` is the id F06 generation uses and `GET /api/mining/runs/{runId}` returns). One Snapshot can have several Analyses, so basing a campaign on the Snapshot alone let Layout B mix recommendations of different runs. The run is stored once as `campaign.source_mining_run_id` (Flyway V35) and is **immutable**: no endpoint changes it. The campaign's Snapshot is resolved from the run (`mining_run → mining_request.utility_snapshot_id`); Layout A and Layout B use that Snapshot and the Layout A ranking is unchanged.

**Create validation** (checked in this order; Store scope comes from the JWT):

| Check | Failure | HTTP `code` |
|---|---|---|
| `miningRunId` present | `400` | `MINING_RUN_REQUIRED` |
| Run exists in the caller's Store (a foreign Store's run is indistinguishable from a missing one) | `404` | — |
| Run `status = COMPLETED` (not PENDING/RUNNING/FAILED/TIMED_OUT) | `409` | `ANALYSIS_NOT_COMPLETED` |
| The run's Snapshot is `READY` | `409` | `ANALYSIS_SNAPSHOT_NOT_READY` |
| `snapshotId`, when sent, equals the run's Snapshot | `400` | `ANALYSIS_SNAPSHOT_MISMATCH` |
| Every id in `recommendationIds` is APPROVED, currently consumable and **sourced from this run** | `409` for the existing snapshot/status/readiness checks, then `400` | `RECOMMENDATION_NOT_FROM_ANALYSIS` |

**Sourced-recommendation rule for Layout B.** A recommendation is accepted for a campaign with a source run when it is APPROVED, currently eligible and has at least one `recommendation_source` row for that run. A recommendation with several source runs is accepted when the selected run is one of them. A recommendation sourced only from another run, or from no run, is refused with `400 RECOMMENDATION_NOT_FROM_ANALYSIS` when creating the campaign or saving placements (`PUT /api/layouts/{id}/placements`), and is reported as a Layout B validation error (`valid:false`, text "Source recommendation does not come from this campaign's Analysis N") so Mark Ready, publish, activate and rollback refuse it with the existing `409`. **Manual product placements** (`sourceRecommendationId:null`) are unchanged and need no run (DEC-20261125-01). Simulation, decision, publish, activate, end and rollback are otherwise unchanged.

**`GET /api/layouts/analyses?page=0&pageSize=20`** (both roles) returns `{items,page,pageSize,totalElements}` of the Store's COMPLETED runs whose Snapshot is READY, newest run first. Use it for the Analysis picker:

```json
{
  "items": [{
    "miningRunId": 214, "requestId": 120, "snapshotId": 18,
    "minUtilMode": "PERCENTAGE", "minUtilValue": 0.5,
    "completedAt": "2026-11-30T03:14:07Z",
    "snapshotRangeStart": "2026-01-01", "snapshotRangeEnd": "2026-10-31",
    "approvedRecommendationCount": 7
  }],
  "page": 0, "pageSize": 20, "totalElements": 1
}
```

`approvedRecommendationCount` counts APPROVED recommendations sourced from the run; it does not re-check eligibility (the options list does).

**`GET /api/layouts/recommendations`** accepts `miningRunId` and/or `snapshotId` (plus `page`, `pageSize`):

- `miningRunId` — only APPROVED, currently consumable recommendations sourced from that run. The run goes through the same checks as creation (`404`, `409 ANALYSIS_NOT_COMPLETED`, `409 ANALYSIS_SNAPSHOT_NOT_READY`).
- `miningRunId` + `snapshotId` — `snapshotId` must match the run's Snapshot, otherwise `400 ANALYSIS_SNAPSHOT_MISMATCH`.
- `snapshotId` only — **legacy** snapshot-scoped listing of every APPROVED, consumable recommendation of the Snapshot (any run). Keep it only for legacy campaigns; do not use it to fill a new campaign.
- neither — `400 ANALYSIS_OR_SNAPSHOT_REQUIRED`.

**Response fields (additive).** `CampaignView` (create, get, list) and `CampaignSummary` (active-layout projection) add `miningRunId` (integer or `null`); `CampaignView` adds `analysis` (object or `null`); `CampaignReportView` adds `miningRunId`. `analysis` carries `miningRunId`, `requestId`, `snapshotId`, `minUtilMode`, `minUtilValue`, `completedAt`, `snapshotRangeStart`, `snapshotRangeEnd`.

```json
{
  "campaignId": 31, "snapshotId": 18, "miningRunId": 214,
  "analysis": {
    "miningRunId": 214, "requestId": 120, "snapshotId": 18,
    "minUtilMode": "PERCENTAGE", "minUtilValue": 0.5,
    "completedAt": "2026-11-30T03:14:07Z",
    "snapshotRangeStart": "2026-01-01", "snapshotRangeEnd": "2026-10-31"
  },
  "name": "Summer display comparison", "status": "DRAFT", "version": 1,
  "layoutAId": 91, "layoutBId": 92
}
```

**Legacy campaigns.** Campaigns created before V35 keep `source_mining_run_id = NULL`; provenance is never inferred or back-filled. The API returns `miningRunId: null` and `analysis: null`; the frontend labels them "Legacy (no Analysis source)". They keep the old snapshot-scoped behaviour: any APPROVED recommendation of the same Snapshot may be placed (no source-run check), and viewing, editing, simulation, reports, lifecycle and the storefront projection are unchanged.

**Breaking change for creation.** `POST /api/campaigns` previously required `snapshotId`. A body with only `snapshotId` now returns `400 MINING_RUN_REQUIRED`; the frontend must send `miningRunId`. All other changes are additive.

## Layout rules and utility

- Baseline A is generated deterministically from the campaign snapshot by the number of distinct snapshot transactions containing each product, descending; ties are ordered by `product_id` ascending. A is read-only; placement or READY requests on A return 409. This is the frequency baseline defined for the F08 comparison, not a weighted-utility ranking.
- B placements contain individual products. A sourced placement's recommendation must be in the same Store and snapshot, `reviewStatus=APPROVED`, and (for a campaign created from an Analysis) have a `recommendation_source` row for the campaign's `miningRunId`; the placed product must belong to that recommendation. The aggregate F06 `readyForConsumption` flag is not used to invalidate every placement in that recommendation; at save/READY, each placed product is evaluated independently for eligibility. Manual placements use `sourceRecommendationId:null`, must be in the snapshot and active, and must have at least 1 sellable unit.
- A product may appear once per `zone + blockNo` and in any number of distinct blocks within configured placement capacity. A block that later loses eligibility remains visible and is marked invalid; preview exposes validation errors and READY/publish/activate are blocked until corrected. Eligibility is rechecked at these actions.
- Zone names map to recommendation types. Capacities are shared policy, exposed by `GET /api/layouts/policy`, and configured with `paspm.layout.max-blocks-by-zone` / `paspm.layout.max-products-by-zone`. An absent cap is unbounded; this implementation invents no default capacity.
- A layout utility score is the sum of `utility_matrix_item.weighted_utility` for distinct displayed products in the same snapshot. Itemset/recommendation utility is not added. The label is “Weighted utility (snapshot)”; it is not revenue or actual profit.
- A and B comparisons use the same snapshot and formula. The report pins the exact layout revisions used.

## Offline simulated metrics and report

The evaluation set contains completed, F03-eligible F04 transaction IDs in the requested date range, which must begin strictly after the snapshot's `rangeEnd`, and excludes every transaction ID present in `utility_matrix_item` for the campaign snapshot. Different transaction IDs with identical baskets remain eligible. The report stores the source namespace, date range, SHA-256 dataset hash, evaluation transaction IDs, assumptions, runner (`createdBy`), timestamp, simulation version, and exact A/B layout versions.

The response has `simulated:true`. It describes historical replay fit, not a real-user A/B test, causal lift, revenue forecast, or actual profit.

- **Hit rate:** transactions with at least one displayed product / evaluation transactions.
- **Bundle conversion (`OFFLINE_REPLAY_V3` and later):** transactions containing every product in at least one saved `BUNDLE` block, grouped by `blockNo` in the exact Layout B revision, / evaluation transactions. F06 source-recommendation provenance does not define simulation blocks. FBT is not counted as BUNDLE. Historical V1/V2 reports remain as stored.
- **Captured utility:** numerator is F03 `UtilityMath.base` for purchased item lines whose product is displayed; denominator is F03 base utility for all item lines in the evaluation set. Base utility is `(unit_price - unit_cost) * quantity`, rounded HALF_UP to six decimals.
- **Priority coverage (`OFFLINE_REPLAY_V4`):** distinct displayed products whose frozen F03 snapshot weight W > 1, divided by distinct displayed products on that side, rounded HALF_UP to six decimals. Read only `utility_matrix_item.weight_value` in the same Store and campaign snapshot. For reports, A uses the same top-N prefix as replay and B uses all its products. When N > |A|, use all of A, set `nExceedsBaseline=true` and divide each side by its own actual count.
- **LayoutView:** additive `priorityCoverage` (number in [0,1] or null) and `priorityCoverageDenominator` (integer). Each reads the full layout, so full A can differ from report A. An empty draft returns `null` and `0`. If a displayed product's frozen W is missing or inconsistent across its rows, the rate is null and the actual count remains visible.
- Zero evaluation denominators yield `rate:null` for the replay metrics. Layout coverage is independent of evaluation transactions. Historical V1–V3 reports keep both coverage fields as stored (null/null).

Example report excerpt (Layout A row, illustrative IDs and values):

```json
{
  "reportId": 72,
  "campaignId": 31,
  "snapshotId": 18,
  "miningRunId": 214,
  "createdBy": 9,
  "rangeStart": "2026-01-01",
  "rangeEnd": "2026-01-31",
  "sourceNamespace": "F04_DATABASE_V1",
  "datasetHash": "<64 lowercase hex characters>",
  "evaluationCount": 120,
  "simulated": true,
  "algorithmVersion": "OFFLINE_REPLAY_V4",
  "assumptions": {
    "comparedProductCountN": 8,
    "baselineProductCount": 35,
    "baselineProductsCompared": 8,
    "nExceedsBaseline": false
  },
  "layouts": [
    {
      "layoutId": 91,
      "layoutVersion": 1,
      "role": "A",
      "hitRate": {"numerator": 84, "denominator": 120, "rate": 0.7},
      "bundleConversion": {"numerator": 0, "denominator": 120, "rate": 0},
      "capturedUtility": {"numerator": 840, "denominator": 1200, "rate": 0.7},
      "priorityCoverage": 0.25,
      "priorityCoverageDenominator": 8
    }
  ],
  "createdAt": "2026-01-31T12:00:00Z"
}
```

`layouts` contains both A and B. `assumptions` in actual responses documents the train/test split, duplicate-cart handling, formulas, zero-denominator behavior, and simulated interpretation.

## Campaign lifecycle and storefront effect

```text
DRAFT -> PUBLISHED -> ACTIVE -> ENDED
  ^          |
  +----------+  withdraw or reject
```

Only a DRAFT campaign can be edited, simulated, and decided. Simulation is optional for publish. Publish requires a decision and a currently valid selected READY layout, but does not change the storefront. Withdrawal and rejection return a published campaign to DRAFT and clear the decision, selected layout and decision report. A new decision is required before republishing. Layout edits create a new revision and clear any prior decision, and a report can be attached to a new decision only while it matches the current layout versions. Activation rechecks validity and atomically ends the current active campaign, if any. Store-row locking serializes publish, reject, activate and rollback and enforces at most one active campaign per Store. End returns F09 to the default layout. Rollback restores the previously active campaign from history, or ends the current campaign and returns to default if no prior active campaign exists; an ENDED campaign is never silently exposed as active.

## Campaign rejection and feedback history

Campaign list, detail and lifecycle responses include nullable `unresolvedRejection` on `CampaignView`. The value has the same fields as one rejection history record. It is populated only for a DRAFT campaign whose latest return from PUBLISHED was a rejection. A failed publish or saving an edit leaves it visible. A successful publish clears it. An ordinary withdrawal after a successful republish leaves it null. List reads resolve this field for the page in one Store-scoped query. The separate history API continues to return every rejection.

Send the current campaign version and mandatory feedback to `POST /api/campaigns/{id}/reject` as Store Admin.

```json
{"expectedVersion": 7, "feedback": "Reduce the number of products in the first bundle."}
```

The request rejects missing or invalid fields with `400`. Feedback must contain 5–1,000 Unicode characters after trimming surrounding whitespace. A stale version or a campaign outside PUBLISHED returns `409`. A successful response is the updated `CampaignView` in DRAFT with the next version, and the active storefront is unchanged.

Both Store staff roles may read `GET /api/campaigns/{id}/rejections`. The response is an array ordered by action time descending, then history ID descending. It is empty until the campaign has been rejected. Each entry references the rejected version before its transition and the frozen selected layout revision.

```json
[
  {
    "historyId": 34,
    "campaignId": 8,
    "campaignVersion": 7,
    "layoutId": 12,
    "layoutVersion": 3,
    "actorId": 6,
    "actorRole": "STORE_ADMIN",
    "feedback": "Reduce the number of products in the first bundle.",
    "previousStatus": "PUBLISHED",
    "newStatus": "DRAFT",
    "occurredAt": "2026-12-03T08:00:00Z"
  }
]
```

Ordinary withdrawal creates its existing lifecycle entry and leaves the rejection history unchanged. Feedback records survive later edits, publish, activation and rollback. [DEC-20261203-04](../decisions/2026-12-03/DEC-20261203-04-campaign-reject-feedback.md)

## Loading and polling

F07 preview, F08 simulation, and all lifecycle mutations are synchronous. Keep the corresponding action in a loading state until its HTTP response; success ends loading and renders that response, while an error ends loading and follows the shared `{"error":"..."}` contract. There is no polling interval, job ID, or percentage progress for these operations.

## Phase 3 priority campaigns

The campaign creation route for editable priority layouts is `POST /api/campaigns/priority` (Merchandiser). For an operational campaign send `{"name":"Weekly features","source":"OPERATIONAL","priorityMode":"COMBINED"}`. Operational campaigns have a single editable Layout A and nullable snapshot, mining run and Layout B fields. The analysis variant sends `source: "ANALYSIS"` and a COMPLETED `miningRunId`, with optional `recommendationIds` from that Analysis. The original create route retains its legacy frequency baseline.

`GET /api/layouts/{id}/priority-suggestions` returns Store-scoped expiry, seasonal and stock ranks. An optional `mode` can filter to one list: `EXPIRY_ONLY`, `SEASONAL_ONLY` or `STOCK_ONLY`.

**Stock priority list (policy `PRIORITY_SECTIONS_V2`, DEC-20261228-17).** `stock[]` holds `{productId, productName, position, stockPriority, sellableQuantity}` for ACTIVE Products that do not require expiry, have a saved stock priority above 0 and have sellable stock on the reference date. Order: `stockPriority` descending, then `productId`. `COMBINED` includes it. The expiry and seasonal rankings, and the purchase-frequency baseline, are unchanged. Evidence saved under `PRIORITY_SECTIONS_V1` stays as it is.

**Stock Priority section (V46, DEC-20261228-18).** The zone `STOCK` works like EXPIRY and SEASONAL in Layout A and in Layout B. `POST /api/campaigns/priority` accepts `priorityMode: "STOCK_ONLY"`; Layout A then takes STOCK and PROMOTION placements only. `COMBINED` takes EXPIRY, SEASONAL, STOCK and PROMOTION. Layout B takes every section in any mode.

- A new STOCK placement must be on the current `stock[]` list. Its `priorityEvidence` has `source: "STOCK"` and the frozen `stockPriority` and `sellableQuantity`. These two fields are absent from EXPIRY and SEASONAL evidence.
- Save, Mark Ready, publish, activate and rollback check the STOCK Products again. "Product is not currently sellable" means no sellable stock or an inactive Product. "Product is no longer on the Stock Priority list" means that the stock priority is now 0 or the Product now requires expiry.
- The storefront hides a STOCK Product that becomes inactive or runs out of stock after activation.
- The default limit is 1 block and 8 placements. V46 adds it to a saved capacity policy and keeps the other values, the version and the author.

 `PUT /api/layouts/{id}/placements` uses positive block and position numbers. Pass the returned `placementId` when retaining an occurrence so its frozen priority evidence can be retained. The selected layout can expose EXPIRY, SEASONAL, STOCK and PROMOTION alongside the existing zones. A Store Admin can read both layouts, while the Merchandiser edits and publishes. Activation and rollback are Store Admin actions. A foreign Store's layout or campaign resolves to 404.

`GET /api/system/layouts/capacity-policy` and `PUT /api/system/layouts/capacity-policy` require System Admin. PUT carries the current `expectedVersion` and complete `totalPlacements` and `sections` configuration, including `STOCK` since V46 (**breaking** for a client that sends the seven older sections: 400). Caps apply independently to each new layout and count placement occurrences. Publish, activation and rollback apply the latest policy. An active storefront remains available if a transition fails validation.

An analysis-backed priority campaign may compare its two saved layouts using the existing simulation route. `OFFLINE_REPLAY_V5` compares actual distinct membership and exposes both layout counts in the report assumptions, including when counts differ. It retains the same offline cohort for both sides. Weighted utility for Phase 3 Layout B uses distinct Products with genuine HUIM provenance and the frozen Analysis snapshot. A valid B with zero HUIM Products reports zero, and an operational A has no comparable HUIM score. An operational campaign carries no Layout B, so its simulation request returns 409 `SIMULATION_UNAVAILABLE_NO_LAYOUT_B`.

Promotions belong to a specific layout. A Merchandiser can configure Product promotions on editable A or B and Bundle promotions on BUNDLE blocks of B. A Product promotion can target an eligible same-Store Product outside the Analysis snapshot. A below-cost activation requires the configured reason and Store Admin confirmation. Rollback validates current structure, availability of the offer period and latest layout capacity, using the frozen price and approval.

### Capacity corrections and promotion restoration

A structurally well-formed Phase 3 placement request may save an over-capacity draft. Read `valid` and `validationErrors` on the response. Mark Ready is still subject to validation. Publish, Activate and Rollback recheck current caps and return 409 on violation. The same rule applies to Layout A and Layout B. Saving draft corrections or updating the capacity policy does not mutate an earlier layout revision.

Rollback applies the eligible selected layout's previously frozen promotion values, using the original effective interval. Storefront, cart and checkout use the frozen payable amount within that interval. Expired and unselected offers remain ineffective. If restoration fails validation, the existing active storefront and effective offers remain in place.

## Nội dung theo khu vực

`LayoutView.sections` là danh sách `{zone, blocks}`. Mỗi block có `blockNo` và `products` (các placement theo `position`). Các khu vực rỗng có `blocks: []`. A dùng thông tin sản phẩm Catalog của baseline/các placement hiện hành và trả rỗng cho BUNDLE và FBT. B giữ nhóm theo cặp zone và blockNo đã lưu. Mảng placements hiện có vẫn là nguồn dữ liệu để chỉnh và lưu layout.


## Phase 3 · 29 December 2026

### Campaign settings

Staff campaign views include personalisation and buyAgain. Both default to false on migration. Only a Merchandiser can PUT /api/campaigns/{id}/personalisation with a DRAFT campaign in the same Store.

```json
{"expectedVersion":1,"personalisation":true,"buyAgain":false}
```

The first two fields are required. If buyAgain is omitted when enabling, FOOD_BEVERAGE and COSMETICS default to true. Other industries default to false. An enabled campaign retains its current choice on omission. Turning personalisation off also disables Buy again. Success returns the campaign with its new version. Stale versions and non-draft states return 409. Decisions and simulations stay intact. No layout blocks are added.

The two switches accept JSON booleans. Quoted booleans return 400.
