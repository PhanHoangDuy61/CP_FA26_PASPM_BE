# DEC-20261130-05 — F09 storefront home exposes the CROSS_SELL anchor product

| Field | Value |
|---|---|
| Date | 2026-11-30 (Asia/Ho_Chi_Minh) |
| Source | Product Owner task of 2026-11-30 "anchorProductId (BE)" |
| Status | OWNER_DECISION — implemented on `Khoi/feat/f09-placement-anchor`, not merged |
| Related | [DEC-20261125-01](../2026-11-25/DEC-20261125-01-f07-product-level-layout-b.md) (product-level Layout B, `sourceRecommendationId`); [DEC-20261130-02](DEC-20261130-02-f09-cold-start-highlights.md) (highlights, unchanged) |
| Contract | [F09 Storefront API](../../api/F09_STOREFRONT_API.md#cross-sell-anchor-product) |

## Problem
An F06 CROSS_SELL recommendation has one anchor product (`recommendation.anchor_product_id`, V10) and suggests the other products with it. The public home response groups a CROSS_SELL block's products but did not say which product the block is for, so the storefront could not place the block on the right product page without guessing.

## Decision
1. `GET /api/storefront/{storeSlug}/home` adds a nullable `anchorProductId` to **every** `HomePlacement` (always present, additive).
2. For a `CROSS_SELL` block it is the anchor product of the block's source recommendations when **every** stored placement of the block has a source recommendation (`sourceRecommendationId`, stored as `layout_placement.recommendation_id`) that is a CROSS_SELL recommendation, and **all** of them have the same anchor.
3. It is `null` when the block contains a manual placement (`sourceRecommendationId = null`), when the source recommendations have different anchors, and for every other type (`BUNDLE`, `FBT`, `BANNER`, `PROMOTION`).
4. It is evaluated over the block's stored placements, not only the products currently shown; the anchor may be absent from `products`.
5. No other behaviour changes: block and product eligibility, order, `bundleKey`, promotions, highlights, F07 Layout B rules, F10 cart and F12 checkout are unchanged. Only the Product id is exposed; no recommendation id, evidence, review data or utility.

## Persistence
None. The value is read from the existing `recommendation.anchor_product_id`; no migration.

## Compatibility
Additive response field. OpenAPI schema `HomePlacement` only; paths and operations unchanged (139 / 174).
