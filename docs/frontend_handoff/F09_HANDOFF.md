# F09 Storefront MVP — Frontend Handoff

The public storefront is anonymous and read-only. Staff routes remain protected. Do not reuse F02 `ProductView`, F07 `LayoutView`, or F06 `RecView` as public models.

## Base URL and public access

- `GET /api/storefront/stores` returns ACTIVE Stores only, as `{storeSlug,name,industry,iconUrl,bannerUrl}`. `storeSlug` is the Store's `slug` from Store management (DEC-20261123-01). There is no public Store id field. `iconUrl` and `bannerUrl` are nullable public image URLs (2026-11-27, below); `home.store` and `cart.store` carry the same four fields.
- Public paths require no bearer token: `GET /api/storefront/{storeSlug}/home`, `/products`, and `/products/{productId}`.
- A Store is public exactly when it is ACTIVE (DEC-20261125-04). There is **no** storefront visibility endpoint: the System Admin deactivates/reactivates the Store and edits its slug through the existing Store management screens (`/api/system/stores`).
- Unknown and INACTIVE Store slugs intentionally share a 404 response so the API does not reveal the existence of inactive Stores.

## Screen checklist

### Store selection

- [ ] Load ACTIVE Stores and navigate by `storeSlug`.
- [ ] Show an empty state when no Store is ACTIVE.
- [ ] Do not depend on Store ids or expose internal Store ids in links.

### Homepage

- [ ] Render zones and placements in response order.
- [ ] Render the selected active layout only; DRAFT, PUBLISHED-but-not-active and ENDED campaigns are not public.
- [ ] When `fallbackType=DEFAULT_CATALOG`, render category groups and their name-then-productId sorted products.
- [ ] Render `BUNDLE`, `CROSS_SELL`, `FBT` and `BANNER` placement types. Only `fallbackType` identifies the catalog fallback.
- [ ] Render `PROMOTION` as its own zone; do not map it to `BANNER`.
- [ ] Use the shared Recommended Bundles card on Homepage and Store. Display the Products, current VND prices and availability from the active layout. Use the existing public Product links and image fallback. When no separate Bundle name is supplied, derive a title from its Product names. The signed-in add action uses the F10 versioned cart contract and displays per-component results. Keep a valid Bundle visible when a component is unavailable.
- [ ] Use English for application labels and controls. Display Store names, Product names and descriptions exactly as returned by the API.
- [ ] Treat omitted products or blocks as no longer eligible; do not infer why from private F06 evidence.
- [ ] `anchorProductId` (2026-11-30, additive, always present, nullable): for a `CROSS_SELL` block it is the product the suggestions are for, e.g. show the block on that product's page ("Customers who buy X also like…"). `null` means the block has no single anchor (manual or mixed sources) or the block is not `CROSS_SELL`; keep the current behaviour then. The anchor may not be among the block's `products`. See [F09 API](../api/F09_STOREFRONT_API.md#cross-sell-anchor-product) and DEC-20261130-05.
- [ ] If an active layout returns `503` because capacities are unconfigured, show a generic unavailable state and retry later. Do not show the internal configuration error to shoppers.

### Product list and Product Detail

- [ ] Use `search`, `categoryId`, `page`, `pageSize`, `sortBy=name|sellingPrice`, and `sortDirection=asc|desc`.
- [ ] Render only `AVAILABLE` / `OUT_OF_STOCK` (show "Out of Stock" for `OUT_OF_STOCK`); never estimate or display stock quantities.
- [ ] Display `sellingPrice` in VND as whole đồng rounded HALF_UP (`15000.50` → `15.001 ₫`, `15000.49` → `15.000 ₫`); the API value keeps 2 decimals ([DEC-20261126-02](../decisions/2026-11-26/DEC-20261126-02-vnd-display-cart-cap-dashboard-window-merch-screens.md)).
- [ ] Render `imageUrl` as an external HTTP(S) URL or resolve the uploaded relative path against the API origin. Upload and deletion are Store Admin actions in [F02](F02_HANDOFF.md#upload-replace-or-clear-a-product-image).
- [ ] Use `productId` for detail navigation. Cross-Store, INACTIVE and soft-deleted Products return 404.
- [ ] Do not show SKU, cost, batch/expiry data, F03 scores, utility, or review information.
- [ ] If `promotion` is present, show its `promotionalPrice`, `referencePrice`, `discountAmount`, `startsAt` and `endsAt`. Keep `sellingPrice` as the standard F02 price; do not persist a display promotion as the regular price. The API omits offers unless the campaign is ACTIVE and `startsAt <= now < endsAt`.

### Bundles

- [ ] Treat each placement (one zone + block) as a grouped list of public Products; `type` is the zone name.
- [ ] On the F10 Part 2 branch, a `BUNDLE` placement with `bundleKey` supports the whole-bundle action. Its cards include visible products with `OUT_OF_STOCK` status. The block stays visible and may have an empty products list when every component is hidden.
- [ ] Treat the key as opaque and use the latest F09 home result. Use the [F10 handoff](F10_HANDOFF.md) for authentication, request and error handling.

### Store visibility (no separate control)

- [ ] Do not build a storefront visibility toggle. Public visibility follows Store status; the existing Store management screen already deactivates/reactivates a Store and edits its slug.
- [ ] If a slug changes, old links return 404; reload the Store list.

> **Breaking vs current `dev` (old F09 merge `68d6f0b`, 2026-11-21):** `PUT /api/system/stores/{storeId}/storefront-visibility`, its `{"storefrontEnabled":…}` body and the `store_visibility_not_found_error.json` example are removed; V30 drops `store.store_slug` and `store.storefront_enabled`. Example slugs no longer carry a hash suffix because they are ordinary Store slugs. `availability` value `UNAVAILABLE` is renamed to `OUT_OF_STOCK` (FR-09.3, PO review 2026-11-25).

## Store icon and banner (2026-11-27, additive)

- [ ] Show `iconUrl` as the Store logo and `bannerUrl` as the Store banner in the Store chooser and the Store header. Use `<img src>`; the routes are anonymous, so no `Authorization` header is needed (do not send one).
- [ ] The URLs are relative (`/api/public/stores/{storeId}/images/{uuid}.png|jpg`). Resolve them against the API origin (the same origin or proxy as the other storefront calls); never store or log them as stable ids.
- [ ] `null` is a normal state, not an error: show a placeholder (for example the Store initial). The two images are independent.
- [ ] Treat the URL as opaque and re-read it with the Store (`/stores` or `/home`): replacing an image changes the file name, and the old URL then answers 404. An image that fails to load must fall back to the placeholder.
- [ ] An INACTIVE Store is not listed at all, so there is no separate case for it.
- Source of the rule: [DEC-20261123-01](../decisions/2026-11-23/DEC-20261123-01-store-management.md) (Store icon and banner).

## Public models

```ts
export type Availability = 'AVAILABLE' | 'OUT_OF_STOCK';
export interface PublicStore { storeSlug: string; name: string; industry: 'FOOD_BEVERAGE' | 'COSMETICS' | 'FASHION' | 'ELECTRONICS' | 'HOUSEHOLD' | 'OTHER'; iconUrl: string | null; bannerUrl: string | null }
export interface ProductCard {
  productId: number; name: string; description: string | null; imageUrl: string | null;
  unit: string; sellingPrice: number;
  category: { categoryId: number; name: string } | null;
  availability: Availability;
  promotion?: { referencePrice: number; discountAmount: number; promotionalPrice: number;
    startsAt: string; endsAt: string };
}
export interface StorefrontProductPage {
  items: ProductCard[]; page: number; pageSize: number; totalElements: number;
}
export interface HomePlacement {
  type: 'BUNDLE' | 'CROSS_SELL' | 'FBT' | 'BANNER' | 'PROMOTION'; // the zone name
  blockNo: number; startPosition: number; products: ProductCard[];
  bundleKey?: string;
  promotion?: { referencePrice: number; discountAmount: number; promotionalPrice: number;
    startsAt: string; endsAt: string };
  anchorProductId: number | null; // CROSS_SELL anchor shared by every source recommendation; otherwise null (2026-11-30)
}
export interface HomeZone { name: string; placements: HomePlacement[] }
```

Examples: [`F09_examples/`](F09_examples/). A bundle promotion is attached to its exact BUNDLE placement. F10 applies eligible bundle discounts in the cart; homepage prices are public display data only, not a reservation or checkout quote. Related Products is deferred. F07/F08 `priorityCoverage` remains a separate follow-up and is not included in F09 responses.

## Cold-start highlights

The home response includes `highlights: [{key, products}]`, using the existing public ProductCard. With an active campaign it is an empty array. With `fallbackType=DEFAULT_CATALOG`, nonempty sections may include `PUSH_PRIORITY`, `SEASONAL`, and `NEW_ARRIVALS`, in that order. Each section contains at most eight ACTIVE, non-deleted, sellable products.

PUSH_PRIORITY requires an expiry-tracked product with an ACTIVE batch with positive remaining quantity and `pushDay <= today <= expiryDate`. Missing push days are excluded. Each product appears once, ordered by the earliest qualifying expiry then productId. SEASONAL requires an assigned season active on the Store-local date, inclusive, ordered by productId. NEW_ARRIVALS is ordered by product id descending as the order in which products were added; there is no creation timestamp. The Store calendar defaults to Asia/Ho_Chi_Minh. No inventory quantities or cost fields are exposed. See DEC-20261130-02.

## Phase 3 active placements and prices

Render EXPIRY, SEASONAL and PROMOTION when present in the active layout's zones. Never render a legacy STOCK placement. Use `industry` only for a neutral default picture when a Store outside food and beverage has no banner. For individual purchases display `product.promotion.promotionalPrice` when the API includes an offer. A complete Bundle's quoted offer comes from `placement.promotion`. Cart and checkout amounts come from their server responses, including when a bundle is partial or the offer is no longer active.

## Phase 4 recommendation tracking

Read `interactionKey?: string` from the visible block. Use the clicked block's exact key, even when a Product is repeated in another block. A Product interaction sends its visible Product ID. Bundle details and group-add omit it. Send the ID and context from an actual handler, including Guest click intent before a sign-in prompt. Submit tracking independently of navigation and cart calls. One retry on a transient delivery failure uses the original UUID and request. On stale or other rejected context, discard the event and preserve the user's action. A reload or restored Catalog/deep link creates no click and has no inherited attribution.

See [F09 tracking contract](../api/F09_STOREFRONT_API.md#phase-4-recommendation-interactions--local-branch).

## Automatic suggestions · 30 December 2026

F07/F08 no longer expose campaign switches or PUT /api/campaigns/{id}/personalisation (404). Both V47 columns are true on creation. F09 offers both sections and accepts their signed events whenever the selected layout is READY on an ACTIVE campaign, regardless of flags or industry. Q6, Q7, ranking, limits, the ELECTRONICS and OTHER level 2 exclusion and history isolation remain in force. This amends DEC-20261229-01. Discard paspm.suggestions.off. There is no switch or manual history action. Sign-out clears views. When Web Storage is blocked, guests can still browse and request suggestions with an empty viewed list. If storage is blocked on page load, the existing session recovery screen may appear first. Guests can choose “Go to sign in” to leave recovery and browse the public page. Sign-in, session recovery and logout retain their existing behaviour. Hide empty or failed sections.

## Automatic shelves · 31 December 2026

Use the five GET routes in [F09](../api/F09_STOREFRONT_API.md#automatic-shelves-dec-20261231-01). Treat every shelf as optional. Render S1 after Buy again and before the full list. View all selects the existing category filter and moves focus to the catalogue. From detail use a Store link with categoryId and preserve browser Back.

Use the existing FBT and cross-sell selectors. If either has output, keep detail combos before S2. Otherwise render optional S4, then S2, then combos. In cart keep checkout first and render S3 after existing suggestions or S4. Use “You May Also Like” for S4 on detail and “You May Also Need” in cart. Pass displayed S4 IDs as exclude to allow refilling. Skip S4 on home failure. Keep old cart rows on refresh, removing in-cart products immediately. Isolate failures, use ordinary product navigation and Add, and never supply a placement or emit a recommendation event.

### Shelf review amendments

S1 contains at most three shelves. Map `type` to text in one client helper. CATEGORY shows the category name, MORE_IN shows “More in <name>”, MORE_FROM_STORE shows “More from this store”, and CART shows “More like what's in your cart”. Use `name` for S1 filtering and `categoryId` for the detail link. No title is supplied. Keep a delayed S1 response until inserting it will not displace the catalogue. Never scroll back after the shopper moves.

Exclude detail combo products from S2 and S4, keeping combos separate from the mined guard. S1 can repeat products already shown in For you or Buy again. Keep keyboard focus on failed Add and return it to the same row heading on success. Use transparent cart rows under checkout. The two selector tests consume the same shelf-layouts.json fixture. Keep its Git blob identical in both repositories.

## Customer design A (DEC-20261231-02)

Read the Store industry, icon, banner and existing catalog counts. Omit unknown counts. The directory keeps search and filters. The home introduction contains the category options. Preserve the existing order, eligibility, shelfTitle mapping and limit of three category shelves. Short rows have horizontal cards. A missing image uses the industry icon. Show the entire image. After Add, prefer the original button while it exists, then the row heading.

Product images have maximum widths of 440 px, 560 px for electronics and 380 px for fashion. Stack below 900 px. Render description lines as escaped text, paragraph breaks and lists. Leave the details box when the description is absent. Never change the recommendation source or tracking to fit the layout.

For Direction A, cap product card picture height at 300 px, or 220 px on phones. Keep the entire image visible. Use the same industry-tinted combo card on Store home and product detail, with two columns on desktop and one on phones. The Store name is already in context. Omit the promotional introduction and shopping benefit panels. Preserve product links, stock messages, server prices, both combo actions, feedback and interaction sources.

While the Store home loads, reserve the space of the introduction and the category chips so the content below does not move. Do not show a guessed Store name. If the Stores cannot be loaded, show one small state with the message and “Try again”. If the Store does not exist, show “Store not found” with a link to all stores.

## Store home: limits and loading (1 January 2027)

Layout limits are set by the System Admin, and a layout is never cut. The home shows at first at most 8 products in Enjoy soon, In season, Product Promotions and Featured products, and at most 4 combos, in server order. When there are more, “View all (n)” opens the section in place as a grid and “Show less” closes it. Keep the focus and the place of the button. Changing Store closes the section. Products behind the button use the same interaction source as the others.

Read the public Store list, then the layout and the catalogue of the chosen Store only. Read the first catalogue page (`pageSize=100`, `sortBy=name`) alone and the others at most three at a time. Show the introduction, sections and shelves without waiting for the catalogue. While pages are missing, do not show a product count for the list, “No products found”, category chips or page numbers. The first 12 products may show early only in the default order and when 12 products in stock are already known. If one page fails, show the catalogue error with “Try again”.

On return to the browser tab, read only the layout and the catalogue of the chosen Store again. If its layout answers 404, read the Store list again. Ignore late answers of a Store that the customer has left.

The full list keeps 12 products per page. Wide screens show page numbers with `aria-current="page"`; phones show “Page 5 of 130”. After a change of page, move the focus to the heading of the list and bring it into view.

## Customer language (DEC-20270101-01)

Write the reason of a suggestion from `reasonType`, `reasonName`, `reasonCategory` and `reasonCount`. Use `reason` only when the type is missing or unknown. Titles of shelves come from `type` and `name`, those of zones and highlights from their keys.

Translate industries by their code and known units without looking at upper or lower case. Never translate the names and descriptions of Stores, products, categories and combos. A change of language must not load a page again, send a request, clear filters or move the scroll position and the focus.

## Combo price (DEC-20270101-02)

The price of a combo equals what the cart adds for one combo put into an empty cart. Use `promotion.promotionalPrice` only when every product shown is `AVAILABLE` and the sum of their `sellingPrice` equals `promotion.referencePrice`. Without an offer, or when some products are sold out, add `product.promotion.promotionalPrice ?? sellingPrice` of the products that are `AVAILABLE`, and label an incomplete combo “Price of available products”. When none is available, show “Combo out of stock” and no total. When an offer exists, everything shown is available and the two sums differ, show “See the price in your cart”: a product may be missing from the answer, so the offer is not certain.

## Cold home · DEC-20270102-01

Render Enjoy soon, In season, S1, New arrivals, All products. Keep S1 between Buy again and the catalogue for active campaigns. Use the existing loading boundary for shelves and catalogue. Keep the server's S1 selection, including deliberate repeats for small categories. Use On sale for promotions. Refresh combo pricing at the earliest displayed bundle or product offer end.
