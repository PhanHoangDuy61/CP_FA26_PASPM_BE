# F09 — Storefront MVP

Backend scope: public Store selection, Homepage, Product list/detail, and the selected F08 layout and recommendation projection. Status: four public GET operations merged into `dev` through PR #33 (`0ef5a55`). Original implementation: Duy Phan, branch `Duy/Feature/F09_Storefront` (2026-11-21).

The promotion branch adds additive `promotion` response fields for eligible product offers and bundle-block offers. Offers are shown only for ACTIVE campaigns and their half-open effective period; cost and batch data stay private. The [F07/F08 contract](../../api/F07_F08_LAYOUT_CAMPAIGN_API.md) owns management and the [F10 contract](../../api/F10_BUNDLE_CART_API.md) owns bundle-cart pricing.

- API contract: [F09 Storefront API](../../api/F09_STOREFRONT_API.md)
- Frontend handoff and screen checklist: [F09 handoff](../../frontend_handoff/F09_HANDOFF.md)
- OpenAPI: [runtime export](../../api/openapi.json)
- Decisions: [DEC-20261117-03](../../decisions/2026-11-17/DEC-20261117-03-f09-f10-proceed-with-mvp-plans.md) (proceed with MVP plans), [DEC-20261123-01](../../decisions/2026-11-23/DEC-20261123-01-store-management.md) (Store slug = F09 `storeSlug`), [DEC-20261124-01](../../decisions/2026-11-24/DEC-20261124-01-batch-expiry-boundary-effective-status.md) (expiry boundary), [DEC-20261124-03](../../decisions/2026-11-24/DEC-20261124-03-product-soft-delete.md) (soft delete), [DEC-20261125-04](../../decisions/2026-11-25/DEC-20261125-04-f09-public-store-follows-store-status.md) (public = Store ACTIVE)
- Change records: [F09 Storefront MVP (branch)](../../record-of-changes/2026-11-20/02-f09-storefront-mvp.md), [merge into dev](../../record-of-changes/2026-11-25/05-f09-storefront-merge-into-dev.md)
- Promotion decision and implementation: [DEC-20261129-01](../../decisions/2026-11-29/DEC-20261129-01-campaign-promotions-and-bundle-discounts.md) · [F10 feature note](../F10/README.md)

## Rules

| Rule | Where |
|---|---|
| A Store is public only while `store.status = ACTIVE`; `storeSlug` is `store.slug` | `storefront/StorefrontRepository.java` (`publicStores`, `publicStore`) |
| The public Store carries `industry` (2026-12-28) and nullable `iconUrl` and `bannerUrl` (2026-11-27), built by the shared `catalog/store/StoreImageUrls` from `store.icon_key` / `banner_key`; no migration | `StorefrontRepository.StoreRow.toPublic/toSummary`, `StorefrontContracts.PublicStore/StoreSummary`; tests `StorefrontIntegrationTest`, `StoreImageHttpTest` |
| Only ACTIVE, non-deleted Products (`deleted_at IS NULL`) are listed, shown or AVAILABLE | `storefront/StorefrontRepository.java` (`products`, `activeProduct`, `activeProductsByCategory`, `availability`, `placements`) |
| A batch is sellable on its expiry date, expired only the day after | `StorefrontRepository.availability` (`expiry_date >= today`) |
| Homepage placements are checked one by one (F07 product-level Layout B, DEC-20261125-01): the product must be public and sellable; a placement from a recommendation also needs that recommendation APPROVED, from the active snapshot, still containing the product, and stock at or above its policy minimum | `storefront/StorefrontService.java` (`validPlacement`) |
| Product display metadata: `product.image_url`, `product.description` | Migration `V29__f09_storefront.java` (old F09 merge on `dev`, kept unchanged) |
| `HomePlacement.anchorProductId` (2026-11-30, additive, DEC-20261130-05): the anchor shared by every source recommendation of a CROSS_SELL block, else null; read from `recommendation.anchor_product_id`, no migration | `StorefrontService.crossSellAnchor`, `StorefrontRepository.recommendations` |
| Offers are additive to public DTOs and require current campaign/time eligibility | `StorefrontRepository.activeProductPromotions/activeBundlePromotion`; no cost or stock fields are returned |
| No F09 Store columns: `store.store_slug` and `store.storefront_enabled` (added by V29) are dropped | Migration `V30__f09_drop_old_storefront_columns.sql` (DEC-20261125-04, addendum "Migrations") |

The draft plan lives outside the repository (`outputs/plans/F09_STOREFRONT_PLAN_API_SCREENS.md`, DEC-20261117-03). Related Products, checkout, image upload and priority coverage remain deferred. F10 cart and promotion display are implemented on this unreleased branch.


## Phase 4 interactions

Supported recommendation actions emit CLICK or ADD_TO_CART_CLICK for Guest and End-Customer storefront use. The Backend resolves the currently selected revision and validates the actual block. Product Reuse preserves exact source placement. One UUID per interaction deduplicates delivery retries. See the [F09 contract](../../api/F09_STOREFRONT_API.md) and [owner decision](../../decisions/2026-12-05/DEC-20261205-01-phase4-storefront-interactions.md).
