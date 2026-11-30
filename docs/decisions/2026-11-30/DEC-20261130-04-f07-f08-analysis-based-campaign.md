# DEC-20261130-04 — F07/F08 campaign is created from one COMPLETED Analysis

| Field | Value |
|---|---|
| Date | 2026-11-30 (Asia/Ho_Chi_Minh) |
| Source | Product Owner decision of 2026-11-30 (task "F07/F08 Analysis-based Campaign") |
| Status | OWNER_DECISION — implemented on `Khoi/feat/f07-analysis-based-campaign`, not merged |
| Related | [DEC-20261112-01](../2026-11-12/DEC-20261112-01-f07-f08-two-layout-ab-comparison.md) (two layouts A/B); [DEC-20261119-06](../2026-11-19/DEC-20261119-06-layout-caps-topk-baseline-equal-size.md) (caps, top-K baseline); [DEC-20261125-01](../2026-11-25/DEC-20261125-01-f07-product-level-layout-b.md) (product-level Layout B); [DEC-20261129-01](../2026-11-29/DEC-20261129-01-campaign-promotions-and-bundle-discounts.md) (promotions) |
| Contract | [F07/F08 Layout and Campaign API](../../api/F07_F08_LAYOUT_CAMPAIGN_API.md) |

## Problem
A campaign was created from a utility `snapshotId`, and the recommendation options listed every APPROVED recommendation of the snapshot. One Snapshot can have several Analyses (mining runs), so Layout B could mix recommendations of different runs and the research provenance of a campaign was lost.

## Decision
1. A **new** campaign is created from exactly one **COMPLETED Analysis**, identified by `miningRunId` (the id F06 generation uses). The run is persisted once as `campaign.source_mining_run_id` and is **immutable**: no endpoint or statement updates it.
2. The campaign's Snapshot is **resolved from the run** (`mining_run → mining_request.utility_snapshot_id`). Layout A and Layout B use that Snapshot; the Layout A ranking is unchanged. A request that also sends `snapshotId` must match it.
3. Creation validates, in this order: run exists in the caller's Store (else **404**, Store isolation); run `status = COMPLETED` (else **409** `ANALYSIS_NOT_COMPLETED`); its Snapshot is `READY` (else **409** `ANALYSIS_SNAPSHOT_NOT_READY`); `snapshotId`, when sent, equals the resolved one (else **400** `ANALYSIS_SNAPSHOT_MISMATCH`). A missing `miningRunId` is **400** `MINING_RUN_REQUIRED`.
4. **Sourced recommendations** of Layout B must be APPROVED, currently eligible, **and have a `recommendation_source` row for the selected run**. A recommendation with several source runs is accepted when the selected run is one of them. A recommendation sourced only from another run is rejected with **400** `RECOMMENDATION_NOT_FROM_ANALYSIS` when creating the campaign or saving placements, and is reported as a Layout B validation error (so Mark Ready, publish, activate and rollback refuse it with the existing 409). The options list (`GET /api/layouts/recommendations?miningRunId=`) returns only such recommendations.
5. **Manual product placements** are unchanged ([DEC-20261125-01](../2026-11-25/DEC-20261125-01-f07-product-level-layout-b.md)): `sourceRecommendationId = null` needs no run.
6. **Legacy campaigns** (created before this change) keep `source_mining_run_id = NULL`; provenance is never fabricated. They keep the old snapshot-scoped behaviour for viewing, editing and reports, and the API returns `miningRunId: null` and `analysis: null` so the frontend can label them "Legacy (no Analysis source)". `GET /api/layouts/recommendations?snapshotId=` remains for them.
7. Mining, weighting, F06 generation, promotions, checkout and storefront behaviour are not changed.

## Persistence
Flyway **V35** adds the nullable column, the Store-safe composite foreign key `(store_id, source_mining_run_id) → mining_run(store_id, run_id)` and an index. No existing row is rewritten.

## Compatibility
- `POST /api/campaigns` now requires `miningRunId`; `snapshotId` becomes optional (it must match when sent). Existing clients that send only `snapshotId` get **400 `MINING_RUN_REQUIRED`**: this is a **breaking change for campaign creation** and the frontend must add the Analysis picker.
- Responses add `miningRunId` and `analysis` (additive). New helper `GET /api/layouts/analyses` lists the Store's COMPLETED Analyses with a READY Snapshot and their APPROVED-recommendation counts.
- `GET /api/layouts/recommendations` accepts `miningRunId` (and optionally a matching `snapshotId`); `snapshotId` alone is the legacy listing; neither is `400 ANALYSIS_OR_SNAPSHOT_REQUIRED`. The run goes through the same checks as creation.
