# F07/F08 React / TypeScript integration handoff

**OpenAPI client generation:** snapshot Product search uses the explicit ID `layoutSnapshotProducts`. The other renamed generated methods are listed in [ROC-20261125-010](../record-of-changes/2026-11-25/10-f07-openapi-annotations.md). Campaign promotions and the PROMOTION zone are additive.

This handoff is for frontend integration with the current backend contract; it does not implement the UI. See the [F07/F08 API contract](../api/F07_F08_LAYOUT_CAMPAIGN_API.md) for all operations, fields, metrics, and lifecycle rules. Authenticate through the existing F01 flow and send the bearer token. The backend derives Store scope from the token; never send a Store ID.

## Roles and workflow

| Capability | MERCHANDISER | STORE_ADMIN |
|---|---:|---:|
| Read layouts, policy, recommendations, campaigns, reports and active layout | Yes | Yes |
| Create campaign, edit B, mark B READY, simulate, record decision, publish, withdraw | Yes | No |
| Reject, activate, end, rollback | No | Yes |
| Read campaign rejection history | Yes | Yes |

Suggested screens:

1. **Layout list/detail/preview.** `GET /api/layouts` supports optional `campaignId`, `page`, and `pageSize`. Read a layout or preview through `GET /api/layouts/{id}` or `/preview`. Show A as read-only. Label its score and B's score **Weighted utility (snapshot)**, not revenue/profit.
2. **Recommendation and product sources.** For a campaign with an Analysis call `GET /api/layouts/recommendations?miningRunId=…` (the campaign's `miningRunId`); `?snapshotId=…` alone is the legacy listing for campaigns whose `miningRunId` is `null`. They return expandable approved F06 sources and `GET /api/layouts/products?snapshotId=…&q=…&page=…&pageSize=…` for searchable snapshot products. A sourced placement carries `sourceRecommendationId`; a manual placement uses `null`. One source recommendation may supply multiple independent placements, but a product may appear in several blocks or zones, once per block. `PROMOTION` is a manually sourced zone; it has its own configurable capacity and is not an alias for `BANNER`.
3. **Edit B.** Send `{expectedVersion, placements:[{placementId?,productId,zone,blockNo,position,sourceRecommendationId}]}` to `PUT /api/layouts/{id}/placements`. Keep the saved `placementId` when moving retained occurrences; omit it on a new row. Key UI rows by occurrence ID (use a temporary key for an unsaved row). Removing one occurrence omits only that row. Replace local state with the returned layout/version and show `placementCount` separately from `distinctProductCount`. Re-fetch after a 409 and let the user resolve conflicts. `POST /api/layouts/{id}/ready` also requires the current layout version. Save visibly distinguishes F06 provenance from manual source and shows per-product validation errors.
4. **Campaign setup.** `POST /api/campaigns` with `{name,miningRunId,recommendationIds}` (`snapshotId` optional, must match the Analysis) returns campaign, A ID and B ID. Pick the Analysis first (see "2026-11-30 — campaigns are created from an Analysis" below). A ranks products by distinct transaction frequency in the snapshot (descending, then product ID ascending); B can be edited while DRAFT. Read campaign/detail and paginate with server `totalElements`.
5. **Optional simulation.** Make A and B READY, then POST `/api/campaigns/{id}/simulations` with current campaign/A/B versions and an inclusive date range whose start is strictly after the snapshot's `rangeEnd`. Overlapping or earlier ranges return `400`. Keep a synchronous loading indicator until the response. Render `simulated:true`, both layout versions, assumptions, dataset hash, range, sample sizes and nullable metric rates. Do not show a fabricated progress bar. Show nullable rates as N/A and numeric zero as 0%.
6. **Decision and publish.** A simulation is optional. Send `KEEP_A` or `CHOOSE_B` with expected campaign version; attach a report ID only if it matches the current layout versions. Publish with the updated version. Publish does not alter the storefront.
7. **Store Admin activation.** Activate a published campaign after rechecking current state. Only activation changes `GET /api/storefront/active-layout`. Ending returns the default layout. Rollback restores the prior active campaign from history or default if none exists.
8. **Promotions.** While DRAFT, Merchandisers create/read/update/delete campaign promotions under `/api/campaigns/{campaignId}/promotions`. PRODUCT promotions target one product in a `PROMOTION` placement; BUNDLE promotions target one `BUNDLE + blockNo`. Use the validation endpoint before publish and activation. Activation freezes the reference selling price, cost and promotional price. Below-cost offers require `allowBelowCost`, a stored reason and explicit `confirmBelowCost:true` from a Store Admin. Handle `409 PROMOTION_VALIDATION_FAILED` and `409 PROMOTION_BELOW_COST` without silently choosing another offer.

## Response/state handling

- Layout and campaign edits use optimistic `expectedVersion`; on `409`, reload the resource instead of retrying the stale payload.
- Promotion updates use `expectedVersion`. Offers do not stack; overlapping offers for any shared Product are a publish/activation conflict.
- Handle `401` through existing session logic; `403` as role denial; `404` as missing or outside the current Store; `400` as request validation; and `409` as stale version, invalid state, or live eligibility conflict.
- Withdraw only applies to PUBLISHED and returns the campaign to DRAFT while clearing its decision/selection. Editing creates a new revision; a report can be attached to a new decision only when it matches the current layout versions.
- Lifecycle statuses: `DRAFT -> PUBLISHED -> ACTIVE -> ENDED`. Withdrawal and rejection return a PUBLISHED campaign to DRAFT. Simulation/report reads are synchronous/persisted; no endpoint needs polling.
- Cancel stale GET requests on route/Store change. Clear Store-scoped caches when the authenticated identity changes.
- Keep int64 IDs/versions and decimals losslessly if the frontend's numeric adapter requires it. JSON IDs/versions are numbers, not quoted strings.

## Reject and republish a campaign

- Show **Reject Campaign** only to STORE_ADMIN reviewing a PUBLISHED campaign. Let the reviewer inspect the selected layout and the attached Offline Simulation when available.
- Confirm with a feedback field. Trim feedback and validate a length of 5–1,000 Unicode characters. Send `{expectedVersion,feedback}` to `POST /api/campaigns/{id}/reject` and disable duplicate submission while the request is pending. Show validation errors near the field and reload current campaign data on a stale-version `409`.
- Use the returned DRAFT campaign and refresh `GET /api/campaigns/{id}/rejections`. Both Store staff roles can read the array on Campaign Detail and Campaign History. Use the first record for the latest feedback and show the history in server order. Render feedback as plain text and display `occurredAt`, `campaignVersion`, and the pair `layoutId` / `layoutVersion` as the historical layout reference.
- The Merchandiser can correct a DRAFT layout, select it with a new decision, and republish using the current campaign version. Keep rejection history visible in later campaign states. [F07/F08 API contract](../api/F07_F08_LAYOUT_CAMPAIGN_API.md#campaign-rejection-and-feedback-history)
- Show **Changes requested** on a Merchandiser's DRAFT campaign option when `unresolvedRejection` is present. Place its feedback above the workspace tabs and link to the complete history. Render the original multiline feedback as plain text, with the actor role and ID, timestamp, rejected campaign version and layout ID/revision. Use the campaign summary field for list entries and fetch complete history from the selected campaign only.
- Entry, selection, Refresh and successful writes load the latest server state. This screen has no realtime notifications.

## Duplicate recommendation groups

Show duplicate messages against the later block and identify the earlier conflicting block. Keep drafts editable and allow invalid draft saves. Block recommendation insertion when the whole group already exists, and use the validation on the save/preview response and the backend's lifecycle errors as the final check. Compare distinct, order-independent Product IDs per BUNDLE or FBT zone for groups with at least two Products. For CROSS_SELL, compare the shared anchor and distinct targets, dropping the anchor from the target list. All placements must have the same non-null CROSS_SELL source anchor to establish that shared anchor. Use the full set for a block without consensus and compare it with other unanchored blocks only. Leave BANNER and PROMOTION under their existing rules.

Use nullable `anchorProductId` from the recommendation option for new sourced placements and from each placement on reload. Placement requests use the existing fields. On rollback `409`, show the target layout's validation error and keep the current active campaign visible.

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

## 2026-11-30 — campaigns are created from an Analysis (breaking for creation, otherwise additive)

DEC-20261130-04. A new campaign is created from one **COMPLETED Analysis** (a mining run), not from a bare Snapshot. Layout B can then only contain recommendations sourced from that run.

**What changes for the frontend**

1. **Create-campaign screen: add an Analysis picker.** `GET /api/layouts/analyses?page=0&pageSize=20` returns the Store's COMPLETED Analyses (READY Snapshot), newest first. Show per row: run id (`miningRunId`), `completedAt`, `minUtilMode`/`minUtilValue`, the Snapshot range (`snapshotRangeStart`–`snapshotRangeEnd`) and `approvedRecommendationCount`. Disable or hint rows with `approvedRecommendationCount = 0` (a campaign can still be created with no recommendations and edited with manual products).
2. **Send `miningRunId`.** `POST /api/campaigns` body: `{ "name", "miningRunId", "recommendationIds" }`. Do **not** send only `snapshotId`: that is now `400` with `code: "MINING_RUN_REQUIRED"`. `snapshotId` is optional; if you send it, it must be the Analysis's Snapshot (`400 ANALYSIS_SNAPSHOT_MISMATCH` otherwise), so the simplest client omits it. Strict JSON still rejects unknown fields.
3. **Recommendation picker.** Load options with `GET /api/layouts/recommendations?miningRunId=<campaign.miningRunId>`; they are the only recommendations Layout B accepts. Sending another run's recommendation id returns `400 RECOMMENDATION_NOT_FROM_ANALYSIS`; if a source loses its link, the layout reports `valid:false` with the text "Source recommendation does not come from this campaign's Analysis N" and READY/publish/activate return the existing `409`. Manual products (`sourceRecommendationId:null`) are unaffected.
4. **Show the provenance.** `CampaignView` (create, get, list) and `CampaignSummary` (active-layout projection) carry `miningRunId`; `CampaignView.analysis` carries `{miningRunId, requestId, snapshotId, minUtilMode, minUtilValue, completedAt, snapshotRangeStart, snapshotRangeEnd}`; `CampaignReportView` carries `miningRunId`. Render "Analysis #214 · completed 30/11/2026 · Snapshot 01/01–31/10".
5. **Legacy label.** Campaigns created before this change have `miningRunId: null` and `analysis: null`. Label them "Legacy (no Analysis source)". Do not guess a run and never offer to set one: the field is immutable. They keep the old snapshot-scoped behaviour (any APPROVED recommendation of the same Snapshot), so for them use `GET /api/layouts/recommendations?snapshotId=<campaign.snapshotId>`.

**Error codes (`{ "error": "...", "code": "..." }`)**

| HTTP | `code` | When | Suggested UI |
|---|---|---|---|
| 400 | `MINING_RUN_REQUIRED` | Create without `miningRunId` | Block submit until an Analysis is chosen |
| 400 | `ANALYSIS_SNAPSHOT_MISMATCH` | `snapshotId` differs from the Analysis's Snapshot | Drop `snapshotId` from the request |
| 400 | `RECOMMENDATION_NOT_FROM_ANALYSIS` | Create/save with a recommendation not sourced from the campaign's Analysis | Refresh the options list; remove the item |
| 400 | `ANALYSIS_OR_SNAPSHOT_REQUIRED` | Options list with neither `miningRunId` nor `snapshotId` | Programming error |
| 404 | — | Analysis does not exist in the current Store | Reload the picker |
| 409 | `ANALYSIS_NOT_COMPLETED` | Analysis is PENDING/RUNNING/FAILED/TIMED_OUT | Reload the picker; the Analysis may have finished since |
| 409 | `ANALYSIS_SNAPSHOT_NOT_READY` | The Analysis's Snapshot is not READY | Choose another Analysis |

**Migration notes.** Flyway V35 adds the nullable `campaign.source_mining_run_id`; no existing row is changed, so every pre-V35 campaign is a legacy campaign. A deployed frontend that still sends `{name, snapshotId, recommendationIds}` will get `400 MINING_RUN_REQUIRED` until it ships the picker; deploy backend and frontend together.

Examples: request `{ "name": "Summer display comparison", "miningRunId": 214, "recommendationIds": [401, 405] }`; response and picker payloads are in the [F07/F08 API](../api/F07_F08_LAYOUT_CAMPAIGN_API.md#analysis-based-campaigns-2026-11-30-dec-20261130-04). Regenerate the OpenAPI client: new operation `listLayoutAnalyses`, new schemas `AnalysisOption` and `AnalysisSummary`, `CreateCampaignRequest.miningRunId` (optional in the schema, required by the service), nullable `miningRunId` on `CampaignView`, `CampaignSummary` and `CampaignReportView`, nullable `analysis` on `CampaignView`.

## Phase 3 integration

Load the layout policy and use `phase3Capacity` for the current shared caps. Create operational or analysis campaigns with `POST /api/campaigns/priority`. An operational campaign supplies only Layout A, with no Analysis and no replay. Show editable A and B for analysis campaigns, and retain `placementId` when saving existing priority occurrences. Display server validation results on the selected layout.

Use the per-layout promotions endpoints with `layoutId` and target `blockNo`. Only Store Admin can confirm a below-cost activation. For `OFFLINE_REPLAY_V5`, render actual placement and distinct Product counts on each side, and show `weightedUtilityScore` with `evaluatedHuimProductCount` for B. Render zero for a completed comparison with no HUIM Products. Keep the existing renderer for historical reports.

System Admin owns the capacity policy endpoint. A failed capacity validation at publish, activate or rollback leaves the storefront serving the current active layout.

**Designer recovery.** Both Phase 3 roles use the existing Recommendation Library and Layout Canvas. Editorial sources appear as cards. Use the server's original priority evidence on saved placements and track manual order by `position`. Preserve `placementId` across drag, reorder and save. An over-capacity draft can be saved for correction, while Mark Ready stays blocked. Layout tabs can show non-draft revisions for review. Promotion forms require a saved target and use the existing promotion endpoints. Price estimates use the current catalogue and the backend remains authoritative at activation and checkout.

## Cập nhật dữ liệu theo khu vực

A và B có thêm `sections → blocks → products` trong LayoutView. A trả BUNDLE và FBT rỗng. Dùng một blockNo chung cho các sản phẩm cùng card FBT khi lưu lại Layout B. Chuyển lựa chọn F06 qua API tạo campaign với miningRunId và recommendationIds đã duyệt của cùng Analysis.

## 2026-12-30 — Retired stock shelf

Current priority suggestions use PRIORITY_SECTIONS_V3. COMBINED means Expiry and Seasonal. There is no stock array. Reject new STOCK_ONLY campaigns and any submitted STOCK placement with 400. The seven-section capacity policy ignores the saved STOCK key and rejects it on update. V46 checks and old rows remain. Read historical modes and evidence as stored. A legacy STOCK_ONLY layout has no current priority list.

Show existing STOCK placements to staff as “Stock Priority (no longer used)”. Allow only removal when editing a DRAFT. Remove all of them before saving. Affected layouts cannot become ready, be simulated, published, activated or restored by rollback (409). An active campaign continues serving all other sections. Public home omits STOCK entirely.

## Automatic suggestions · 30 December 2026

F07/F08 no longer expose campaign switches or PUT /api/campaigns/{id}/personalisation (404). Both V47 columns are true on creation. F09 offers both sections and accepts their signed events whenever the selected layout is READY on an ACTIVE campaign, regardless of flags or industry. Q6, Q7, ranking, limits, the ELECTRONICS and OTHER level 2 exclusion and history isolation remain in force. This amends DEC-20261229-01.

## Retail display contracts (2026-12-30)

SC-03 / SC-08. Below-cost approval warnings identify the product or bundle by name. Weighted Utility Score sums distinct product utilities in the shared snapshot and measures priority, not money.
