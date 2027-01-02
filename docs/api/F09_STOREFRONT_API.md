# F09 — Public Storefront API

F09 exposes a read-only public catalogue and selected F08 homepage. It does not publish or activate campaigns. Public responses use storefront-specific DTOs and never include F02 cost/stock details, F06 evidence/review history, F07 utility, or batch data.

## Authorization

| Method and path | Access | Behavior |
|---|---|---|
| `GET /api/storefront/stores` | Public, no bearer required | Lists only ACTIVE Stores; each has `storeSlug` (= the Store's `slug`), `name`, `industry`, and the nullable `iconUrl` and `bannerUrl` (see "Store branding"). There is no `storeId` field. |
| `GET /api/storefront/{storeSlug}/home` | Public, no bearer required | Returns the currently ACTIVE campaign's selected READY layout, or `DEFAULT_CATALOG` only when there is no ACTIVE campaign. |
| `GET /api/storefront/{storeSlug}/products` | Public, no bearer required | Pages ACTIVE, non-deleted Products from the selected Store. |
| `GET /api/storefront/{storeSlug}/products/{productId}` | Public, no bearer required | Reads ACTIVE, non-deleted Product detail from the selected Store. |

Unknown and INACTIVE Stores both return `404 {"error":"Storefront not found"}`. Product ids are Store-scoped; INACTIVE, soft-deleted (DEC-20261124-03) or foreign Products return `404 {"error":"Product not found"}`.

## Store slug and visibility

The public `storeSlug` is the Store's existing `slug` from F01 Store management (V27, DEC-20261123-01): unique (`uk_store_slug`), set and changed only by the System Admin through the Store API. F09 adds no slug column of its own.

A Store is public exactly when `store.status = ACTIVE` (DEC-20261125-04). There is no separate storefront visibility flag or endpoint: deactivating a Store hides its storefront immediately, reactivating it shows it again. Neither action publishes, activates or ends a campaign.

> **Merge note (2026-11-25).** An older copy of the F09 branch (`Duy/Feature/F09_Storefront`) was merged into `dev` directly at `68d6f0b` (2026-11-21). It added `V29__f09_storefront.java` (`store.store_slug`, `store.storefront_enabled`, `product.image_url`, `product.description`) and `PUT /api/system/stores/{storeId}/storefront-visibility`. V29 is kept unchanged because it may already be applied. **V30** `f09_drop_old_storefront_columns` drops `store.store_slug` and `store.storefront_enabled`; the visibility endpoint is removed. Public lookup uses `store.slug` and `store.status` (DEC-20261125-04, addendum "Migrations").

## Store branding (2026-11-27)

Every public Store object has two nullable image URLs: `GET /api/storefront/stores` items, `store` in `GET /api/storefront/{storeSlug}/home`, and `store` in the F10 cart view (the same fields everywhere). They follow [DEC-20261123-01](../decisions/2026-11-23/DEC-20261123-01-store-management.md).

```json
{ "storeSlug": "green-market", "name": "Green Market", "industry": "FOOD_BEVERAGE",
  "iconUrl": "/api/public/stores/7/images/3f6c0d0e-5a2b-4c1e-9d55-0a6b8f2d9c11.png",
  "bannerUrl": null }
```

- `iconUrl` and `bannerUrl` are the public image routes of F01 (`GET /api/public/stores/{storeId}/images/{fileName}`, anonymous, PNG or JPEG), built by the same code as the staff Store views, so both APIs advertise identical URLs. They are relative paths: resolve them against the API origin.
- `null` means the Store has no such image; the client shows a placeholder. Each image is independent.
- Replacing an image gives a new UUID file name, so the URL changes and the old one answers 404; removing it makes the field `null`.
- Visibility is unchanged: only ACTIVE Stores are listed, and deactivating a Store also makes its image URLs answer 404. The Store id is not a field of the DTO; it appears only inside these URLs, as in the staff Store API.
- `industry` (2026-12-28, additive) is one of `FOOD_BEVERAGE`, `COSMETICS`, `FASHION`, `ELECTRONICS`, `HOUSEHOLD`, `OTHER`. A client uses it only to choose a default picture for a Store without its own banner.
- Additive change of 2026-11-27: no request, route, status code or existing field changed (OpenAPI stays at 118 paths / 147 operations; only the `PublicStore` and `StoreSummary` schemas gained the two properties).

## Public Product fields

`ProductCard` is separate from F02 `ProductView`:

```text
productId, name, description, imageUrl, unit, sellingPrice,
category { categoryId, name } | null,
availability: AVAILABLE | OUT_OF_STOCK,
promotion { referencePrice, discountAmount, promotionalPrice, startsAt, endsAt } | omitted
```

`imageUrl` is nullable and contains either an external HTTP(S) URL or the server-generated relative [F02 product image URL](F02_PRODUCT_INVENTORY_API.md#product-images). Resolve the latter against the API origin. `description` is optional (maximum 2,000 characters). Availability is a summary only (FR-09.3): `AVAILABLE` when the product has sellable stock, otherwise `OUT_OF_STOCK`; no quantity is returned. It uses Store-local today (`paspm.store-time-zone`, default `Asia/Ho_Chi_Minh`) and counts ACTIVE batches with positive remaining quantity whose expiry date is today or later: a batch is still sellable on its expiry date and expired only the day after (DEC-20261124-01). Soft-deleted Products are never AVAILABLE. Non-expiring Products may use batches without an expiry; when `requiresExpiry=true`, a missing-expiry batch contributes no sellable quantity.

The optional `promotion` is emitted only while the matching campaign is ACTIVE and `startsAt <= now < endsAt`. It exposes the frozen reference price, discount amount, final promotional price and effective instants; it never exposes cost or inventory data. Without an effective offer, the field is omitted and `sellingPrice` remains the standard F02 price. Bundle placements similarly expose an optional `promotion` with the frozen bundle reference price, discount amount, final price and period; it is attached to that exact BUNDLE block. The price reference is frozen on Store Admin activation. Product promotions use `PROMOTION` placements; bundle offers use `BUNDLE + blockNo`. Offers do not stack.

Product list query parameters follow F02 naming: `search` (name/description), `categoryId`, `page` (default 0), `pageSize` (default 20, maximum 100), `sortBy=name|sellingPrice` (default `name`), and `sortDirection=asc|desc` (default `asc`). Only ACTIVE, non-deleted Products are returned (soft-deleted Products are excluded before pagination). The response is `StorefrontProductPage {items,page,pageSize,totalElements}`, a distinct schema from the authenticated F02 `ProductPage`.

## Homepage projection

`GET /home` returns `{store,campaignName,fallbackType,zones,catalog}`.

- If an ACTIVE campaign exists, only `selected_layout_id` is read. The selected layout must be READY. Layout contents are emitted in stored zone/block/position order, one `HomePlacement` per zone and block. Since F07 product-level Layout B (DEC-20261125-01, `dev` `5436bf7`), `HomePlacement.type` is the zone name (`BUNDLE`, `CROSS_SELL`, `FBT`, `BANNER` or `PROMOTION`); `BASELINE` is no longer emitted.
- Under [DEC-20261203-01](../decisions/2026-12-03/DEC-20261203-01-bundle-structural-validation.md), a selected READY Layout B block must have at least two distinct persisted Product IDs to be published as a public `BUNDLE` and receive an opaque `HomePlacement.bundleKey`. A valid block remains visible even when all components are out of stock. Its public Product cards include ACTIVE, non-deleted components and their current availability. If all components are hidden, `products` is empty. Other placements omit `bundleKey`. The key is valid only for its Store, campaign, layout revision and block. Pass it to the [F10 add-bundle API](F10_BUNDLE_CART_API.md). Reload the homepage on `BUNDLE_UNAVAILABLE`.
- Every `HomePlacement` has a nullable `anchorProductId` (2026-11-30, additive, [DEC-20261130-05](../decisions/2026-11-30/DEC-20261130-05-f09-cross-sell-anchor-product.md)); see [Cross-sell anchor product](#cross-sell-anchor-product).
- In other zones and on Layout A, each placed product is checked on its own. A block is omitted only when none of its products pass. A product passes when it is ACTIVE, not soft-deleted, has no missing required-expiry metadata and has at least 1 sellable unit. A product placed from a recommendation also needs that recommendation APPROVED, from the selected snapshot, still containing the product, and stock at or above its captured F06 `minimumSellableQuantity`. The response does not expose recommendation ids, policy/evidence, review status/history, or utility.
- When there is no ACTIVE campaign, the response has `fallbackType=DEFAULT_CATALOG`, no zones, and ACTIVE, non-deleted Products grouped by category; within each category products sort by name and then `productId`. This is not baseline A.
- A DRAFT, PUBLISHED-but-not-active, or ENDED campaign is never projected.
- `priorityCoverage` is not part of F09; its F07/F08 definition/use remains a separate follow-up.

### Cross-sell anchor product

`HomePlacement.anchorProductId` (integer or `null`, always present) tells the storefront which product a `CROSS_SELL` block is "for" (F06 CROSS_SELL recommendations have one anchor product; the other products are suggested with it).

| Block | `anchorProductId` |
|---|---|
| `CROSS_SELL`, every stored placement of the block is sourced (`sourceRecommendationId`) from a CROSS_SELL recommendation, and all those recommendations have the same anchor | That anchor's `productId` |
| `CROSS_SELL` with a manual placement (`sourceRecommendationId = null`), or with source recommendations whose anchors differ | `null` |
| `BUNDLE`, `FBT`, `BANNER`, `PROMOTION` | `null` |

- It is evaluated over the block's **stored** placements, so hiding an ineligible product does not change it; the anchor product itself may be absent from `products` (for example out of stock, or placed in another block, since a product appears once per layout).
- It is only a Product id: no recommendation id, evidence, review data or utility is exposed. Blocks, products, order, `bundleKey`, promotions and highlights are unchanged, and no other rule (F07 Layout B, F10 cart, F12 checkout) changed. No migration: the value comes from the existing `recommendation.anchor_product_id` (V10).

F06 permits BANNER recommendations to contain a singleton or larger product pattern; the current contract does not define a one-banner-per-homepage rule. F09 does not invent one. F08 layout zone capacities are configured (DEC-20261119-06). As a defence, to prevent an unbounded active layout from being rendered publicly, `/home` returns `503 {"error":"Storefront layout capacities are not configured"}` until positive block and product caps are configured for every recommendation zone. This F09 guard does not change F07/F08 authorization or stored-layout behavior.

## Example response shapes

See [`../frontend_handoff/F09_examples/`](../frontend_handoff/F09_examples/) for synthetic Store list, active/fallback homepage, product list/detail, bundle and error examples. Related Products is deferred. The separate [F10 cart API](F10_BUNDLE_CART_API.md) handles cart writes. Checkout, payment, orders, image upload and priority-coverage calculation are outside F09. Public promotion display is read-only; promotion management is in F07/F08, and bundle discounts are applied by the F10 cart service.

## Verification scope

`StorefrontIntegrationTest` (registered in the CI `backend` group) covers anonymous access, INACTIVE Store hiding and reactivation, soft-deleted Product hiding (list, detail, homepage, availability), Store-isolated Product reads, fallback behavior, selected active layout/recommendation filtering, the expiry-date boundary, public DTO privacy, one bulk availability query, and runtime OpenAPI paths (the removed visibility route must be absent). `MigrationVersioningTest` checks V27/V28/V29 ordering and an H2 V28→V29 upgrade. A fresh MySQL 8.4 migrate V1→V29 was run for the merge; see the record of changes.

## Cold-start highlights

The home response includes `highlights: [{key, products}]`, using the existing public ProductCard. With an active campaign it is an empty array. With `fallbackType=DEFAULT_CATALOG`, nonempty sections may include `PUSH_PRIORITY`, `SEASONAL`, and `NEW_ARRIVALS`, in that order. Each section contains at most eight ACTIVE, non-deleted, sellable products.

PUSH_PRIORITY requires an expiry-tracked product with an ACTIVE batch with positive remaining quantity and `pushDay <= today <= expiryDate`. Missing push days are excluded. Each product appears once, ordered by the earliest qualifying expiry then productId. SEASONAL requires an assigned season active on the Store-local date, inclusive, ordered by productId. NEW_ARRIVALS is ordered by product id descending as the order in which products were added; there is no creation timestamp. The Store calendar defaults to Asia/Ho_Chi_Minh. No inventory quantities or cost fields are exposed. See DEC-20261130-02.

## Phase 3 active layouts

For a Phase 3 campaign the home response reflects the selected ACTIVE layout, including EXPIRY, SEASONAL and PROMOTION zones saved on that layout. An operational campaign may serve Layout A with no transaction history. The server filters out legacy STOCK placements before building public zones. Its published state alone does not replace the current storefront. Active Product offers for the selected layout use the existing `ProductCard.promotion` shape. Complete eligible Bundle offers use the existing `HomePlacement.promotion` shape.

## Phase 4 recommendation interactions — local branch

An eligible placement in `home.zones[].placements[]` carries an optional opaque `interactionKey`. It is issued for the currently selected saved layout revision and binds the Store, Campaign, Layout, revision, type and block number. Clients treat it as an opaque string. Older responses, fallback Catalog and EXPIRY, SEASONAL and PROMOTION do not provide a key.

`POST /api/storefront/{storeSlug}/interactions` accepts a Guest or authenticated END_CUSTOMER. Staff authorization returns 403. The endpoint preserves the existing cart and checkout authentication requirements.

```json
{
  "interactionId": "51c5c9d7-24cc-4528-a65b-c58d71c42100",
  "eventType": "CLICK",
  "interactionKey": "<opaque value returned by home>",
  "productId": 17
}
```

- `interactionId` is a canonical lowercase UUID. Each deliberate action uses a new UUID. A transport retry uses exactly the same payload.
- `eventType` is `CLICK` or `ADD_TO_CART_CLICK`. The latter records intent, including a Guest's sign-in-required add. Product actions provide the visible Product ID. Bundle details and group-add omit it. A Banner Product/CTA click carries its signed context into Product Detail, where an eligible add action records Banner add intent while that context is valid.
- The Backend derives and validates the actual scope and placement. The request provides no Store ID, Campaign ID, type, time, cart ID or actor identity. A group click has one event regardless of the number of Products.
- 204 means recorded or an identical retry. 400 means invalid fields or an unsupported action. 404 means invalid, unavailable or foreign scope. 409 `STOREFRONT_INTERACTION_STALE` means the referenced context is no longer active for a new event. 409 `STOREFRONT_INTERACTION_CONFLICT` means the existing identity has different immutable content. 429 means the temporary server rate limit was reached.
- Identical accepted retries succeed after a campaign switch. Event timestamps remain server-generated and unchanged. The rate limiter is per Backend instance and uses a temporary address bucket separate from persisted events.
- F10 `BUNDLE_ADDED` continues recording successful cart actions and quantities. Click intent does not increment F11 bundle success metrics.


## Phase 3 · 29 December 2026

### Automatic suggestions on the selected Store's customer home

GET /api/storefront/{storeSlug}/home returns personalisation=true for an ACTIVE campaign with a READY selected layout across all industries. Otherwise the field is absent and the page makes no suggestions request. Place For you directly after the main banner, above Featured products, and Buy again before the product list. Hide empty sections. The separate Store page does not render them.

POST /api/storefront/{storeSlug}/suggestions accepts an anonymous guest or an End-Customer bearer token. Send a JSON object with exactly one field.

```json
{"viewedProductIds":[12,7]}
```

Send zero to ten positive integer IDs, newest first. Ignore missing, deleted, hidden and foreign products. Invalid input returns 400, invalid authentication 401, staff 403 and an unavailable Store 404. An absent campaign or a selected layout that is not READY returns 200 with empty arrays. Never send a customer ID, cart or orders. The server does not retain or log the viewed list. Do not enable request-body tracing for this route.

The response contains forYou and buyAgain arrays. Each entry has a public product card, level (1–3 for For you, 0 for Buy again), a reason and an opaque interactionKey. Use the current price. A suggestion alone grants no bundle discount. Never display private weights, costs, quantities or priorities. Retry expired sessions through normal refresh. On failure hide both sections and let shopping continue.

`reason` is a complete English sentence. To write it in another language, use the typed fields (DEC-20270101-01). Optional fields are absent when the reason does not use them.

| `reasonType` | English sentence | `reasonName` | `reasonCategory` | `reasonCount` |
|---|---|---|---|---|
| `BOUGHT_TOGETHER` | Bought together with {name} | the viewed or bought product | only for a substitute of that product: “, another {category} product” | — |
| `STORE_PICK` | Picked by the store to go with {name} | as above | as above | — |
| `SAME_CATEGORY` | Also in {name} | the category | — | — |
| `BOUGHT_BEFORE` | Bought {count} time(s) | — | — | completed and paid orders with this product in the last 90 days, without refunded ones |

Use `reason` only when `reasonType` is missing or unknown.

Guest history stays in sessionStorage of the current tab. Only a direct sign-in transfers that tab's history. Passive tabs discard their copies. Signed-in history uses browser storage scoped by account and Store for seven days inclusive. Sign-out clears it. A shared open tab can expose a shared guest history. A product view may be missed if the customer leaves the detail page before the Store home response confirms availability.

See [the ranking and privacy decision](../decisions/2026-12-29/DEC-20261229-01-customer-suggestions.md).

Under Q6, viewing a purchase leaves it eligible for Buy again. Exclude only products in the cart, products that cannot be sold and For you results. Viewed products remain excluded from For you. Suggestions have an independent limit of 120 requests per remote IP per minute per server instance. A 429 hides the sections without interrupting shopping.

## Automatic suggestions · 30 December 2026

F07/F08 no longer expose campaign switches or PUT /api/campaigns/{id}/personalisation (404). Both V47 columns are true on creation. F09 offers both sections and accepts their signed events whenever the selected layout is READY on an ACTIVE campaign, regardless of flags or industry. Q6, Q7, ranking, limits, the ELECTRONICS and OTHER level 2 exclusion and history isolation remain in force. This amends DEC-20261229-01. Discard paspm.suggestions.off. There is no switch or manual history action. Sign-out clears views. When Web Storage is blocked, guests can still browse and request suggestions with an empty viewed list. If storage is blocked on page load, the existing session recovery screen may appear first. Guests can choose “Go to sign in” to leave recovery and browse the public page. Sign-in, session recovery and logout retain their existing behaviour. Hide empty or failed sections.

## Automatic shelves (DEC-20261231-01)

All routes below are GET relative to `/api/storefront/{storeSlug}`. An unknown or inactive Store or detail product returns 404. Empty results return 200 with `[]`. No pagination or client-supplied customer identity.

| Route | Access | Body |
| --- | --- | --- |
| `/category-shelves` | Public | S1, zero or 2–3 CategoryShelf entries |
| `/products/{productId}/category-shelf` | Public | S2, zero or one CategoryShelf |
| `/cart/category-shelf` | END_CUSTOMER | S3, zero or one CategoryShelf |
| `/products/{productId}/related-products` | Guest or END_CUSTOMER | S4, 0–8 ProductCard entries |
| `/cart/related-products` | END_CUSTOMER | S4, 0–8 ProductCard entries |

CategoryShelf contains `categoryId`, `name` (both nullable for the mixed cart row), `type` and `products` (existing ProductCard, 4–8 for home, 1–8 otherwise). Prices and offers follow the ordinary catalogue. No utility, score, rank, cost, snapshot, reason or interaction key is returned. Both cart routes and both related-products routes use private, no-store responses. Cart reads use the JWT subject and Store only.

The two singular category routes accept `exclude` (up to eight comma-separated product IDs already displayed by S4, applied before truncation) and `standalone` (boolean, default false, omit the layout lookup if home is unavailable). Existing visible placements suppress S4. The API returns structured data only. The client labels CATEGORY with the category name on S1. S2 uses MORE_IN with the current category name, S3 uses CART. Both switch to MORE_FROM_STORE only if a category represented in the returned row contains strictly more than half of all public products. A half share is insufficient. Rank S1 by total across all sellable members before selecting the top three.

On detail, visible related combo members are excluded before selecting S2 and S4. A combo never activates the FBT or cross-sell guard. A row with no remaining members is omitted. S1 may overlap For you and Buy again. S4 borrowing is evaluated per starting category. A different majority category does not prevent borrowing. ELECTRONICS and OTHER never borrow. Direct unplaced groups remain eligible independently of those restrictions.

Selection rules are in [DEC-20261231-01](../decisions/2026-12-31/DEC-20261231-01-category-shelves.md).

## Cold-start S1 · DEC-20270102-01

Without a snapshot, sort qualifying categories by distinct sellable push-or-season count and sellable count descending, then name and ID ascending. With a snapshot retain total utility ordering. Without an active campaign, remove products in the first two highlight rows only when four or more members remain in that category. Ranking precedes exclusion. The public payload is unchanged.
