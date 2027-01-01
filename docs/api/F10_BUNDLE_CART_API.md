# F10 — Bundle Cart API

**Part 2: implemented on the current promotion branch, stacked on Part 1.** This branch includes the ordinary cart, whole-bundle add, the F09 key, storefront events, and temporary promotion pricing. The separate [F11 dashboard contract](F11_DASHBOARD_API.md) describes the bundle-event metrics. Decision: [DEC-20261125-06](../decisions/2026-11-25/DEC-20261125-06-f10-f11-mvp-contract.md), amended by [DEC-20261129-01](../decisions/2026-11-29/DEC-20261129-01-campaign-promotions-and-bundle-discounts.md). Dev keeps V29 and applies F09 V30. V31 creates the cart and events; V32/V33 add campaign offers and per-add bundle groups.

## Access and Store isolation

The prefix is `/api/storefront/{storeSlug}/cart`. All routes require Bearer JWT role `END_CUSTOMER`; shoppers browse F09 anonymously and sign in before accessing a cart. END_CUSTOMER has no Store claim. Resolve the slug through F09's ACTIVE Store lookup and scope all cart lookups by resolved Store and authenticated user. Treat unknown or INACTIVE Store, foreign Product or bundle key, and line IDs outside the caller's cart as 404. Scope Product and campaign/layout lookups to the same Store. The caller supplies neither owner nor Store ID in JSON.

## Endpoints

| Method / suffix | Request | Success |
|---|---|---|
| GET cart root | No body or version header | 200 `CartView`. A never-created cart is virtual with `cartId:null`, `version:0`, `items:[]`, `subtotal:0`, `updatedAt:null`. |
| POST `/items` | `{"productId":501,"quantity":2}` | 200 `CartView`. Adds to the existing line for the Product or creates it. |
| PATCH `/items/{itemId}` | `{"quantity":3}` | 200 `CartView`. Sets the quantity of that line. |
| DELETE `/items/{itemId}` | No body | 200 `CartView`. Removes exactly that line. |
| DELETE cart root | No body | 200 empty `CartView`. Clears the current Store cart and retains its identity if persisted. |
| POST `/bundles` | `{"bundleKey":"opaque-f09-value"}` | 200 `BundleAddResult`. Adds eligible components to the cart, once per request. |

Strict JSON rejects unknown fields and string or fractional quantities. Individual writes use positive integer quantities, with a total limit of 99 per Product in the cart. Quantity zero uses DELETE. The server reads current price and validates available stock on adds and increases. For a single-item POST or an increase by PATCH, reject the entire mutation with `409 CART_QUANTITY_LIMIT` if the resulting quantity exceeds 99; nothing is clamped ([DEC-20261126-02](../decisions/2026-11-26/DEC-20261126-02-vnd-display-cart-cap-dashboard-window-merch-screens.md)). The requested increment must also fit the F09 sellable quantity minus the units already in the cart. On PATCH the increment is the target quantity minus the current line quantity. If it exceeds the available stock, reject the entire mutation with `409 INSUFFICIENT_SELLABLE_STOCK` (Q-13b, [DEC-20261126-03](../decisions/2026-11-26/DEC-20261126-03-blackbox-test-round-scope-and-remaining-answers.md)). Both rejections preserve the existing cart, version and events. Removal and reduction remain available for stale lines. Money persists at scale 2 and is returned unchanged. FE displays VND as whole đồng rounded HALF_UP (21,000.50 → `21.001 ₫`, 21,000.49 → `21.000 ₫`) and formats the server `subtotal` itself instead of adding rounded line totals ([DEC-20261126-02](../decisions/2026-11-26/DEC-20261126-02-vnd-display-cart-cap-dashboard-window-merch-screens.md)). The server calculates line totals, `discountAmount`, aggregate `savings` and `subtotal`; subtotal is null if any cart line cannot be priced.

## Versioning

Send a strong, quoted cart version on **every POST/PATCH/DELETE**, for example `If-Match: "4"`. Use `"0"` for the virtual cart. Missing or malformed header (including wildcard and weak tags) returns 400. A stale valid version returns 409 `CART_VERSION_CONFLICT`. The server checks version within the write transaction; one successful cart change advances it once. Serialize first creation using the unique customer/Store key. Clients use the latest response or GET after a conflict or uncertain response. There is no `Idempotency-Key` header or automatic replay. A cart no-op keeps its version.

## Item events (Part 1)

A customer cart mutation records exactly one of `ITEM_ADDED`, `ITEM_QUANTITY_CHANGED`, `ITEM_REMOVED` or `CART_CLEARED`. The line change, version advance and event commit together. A rejected mutation, a quantity set to its current value or clearing an already empty cart records no event. The cart does not reserve or deduct stock.

## Bundle resolution and events

`POST /bundles` returns 200 `BundleAddResult` when at least one component is added. The request accepts only a nonblank string `bundleKey` and adds one bundle per click. Any other field, including `bundleQuantity`, returns 400. Customers edit quantities on ordinary cart lines afterward.

- The additive F09 `HomePlacement.bundleKey` is an opaque string on a structurally valid `BUNDLE` block in the selected READY Layout B of an ACTIVE campaign. [DEC-20261203-01](../decisions/2026-12-03/DEC-20261203-01-bundle-structural-validation.md) requires at least two distinct Product IDs in the persisted revision. A historical invalid key returns `409 BUNDLE_UNAVAILABLE` without a cart or event change. Other placements omit the field. The value may change on subsequent home requests. The key identifies Store, campaign, layout revision and block. The server revalidates all of them and reads the authoritative component IDs. Clients cannot send Product overrides or infer keys. A stale same-Store key needs a fresh F09 home response.
- A block may be added regardless of whether it matches a recommendation. F09 keeps the block visible when a component is out of stock and continues to suppress the private metadata of hidden Products. Classify its origin using the entire block before stock filtering. At least one complete matching BUNDLE recommendation from the same Store and snapshot that is APPROVED and readyForConsumption yields `MINED` ([DEC-20261228-01](../decisions/2026-12-28/DEC-20261228-01-recommendation-rules-v2.md); exactly one was needed before). No match yields `MANUAL`. Recorded events are not changed. A source ID attached to a placement is insufficient evidence by itself.
- For each component, compute `added = min(requested, sellableStock, remainingRoom)`. Given the current line quantity (0 if absent), `sellableStock = max(0, current sellable Product units - current line quantity)` is the stock available for this increment and `remainingRoom = 99 - current line quantity`. A component no longer eligible for sale has zero sellable stock. Return `components`, an array of `{productId:int32, requested:int32, added:int32}` with one result per component, including on all-zero rejection. `added = 0` means skipped. Any `added > 0` is merged into its regular cart line. Persist these changes and one `BUNDLE_ADDED` event in the same transaction. The event stores the origin, Store, campaign, layout/revision, block, UTC time and the **sum of actual Product units added**. Partial success counts as one action. Transaction failure rolls back lines and event together.
- When an authenticated, scoped, current block yields `added = 0` for every component, commit a `BUNDLE_ADD_REJECTED` event with origin and zero units without changing the cart/version, then return 409. Invalid requests, failed authorization, stale cart versions and foreign resources produce no business event. For a stale block key return `BUNDLE_UNAVAILABLE`; it is not an evaluation of current block stock. The F11 metric excludes every rejection.
- Event data is append-only. Separate rejected bundle requests can create separate rejection records.

## Product and bundle promotion pricing

The F10 read model recalculates current prices and eligible discounts on GET and after every successful mutation. A Product offer applies to units in the cart that are not attributed to a bundle group. A bundle offer applies separately to each complete group created by one bundle-add request; incomplete groups do not qualify and are never completed retroactively when the missing Product is added as an ordinary item. Surplus units outside complete groups are not included in the bundle discount.

V33 stores each bundle-add attempt, its expected/added quantities per component, the layout revision and the linked promotion ID. Reducing or deleting a line revokes its bundle contributions newest group first and recalculates completeness; clearing a cart zeroes all contributions. The line remains a regular Product line. No stock is reserved, checkout/payment is not introduced, and no existing item or event is silently removed.

For each complete group, the bundle discount is distributed by each component's current standard-price share. Shares are rounded down to cents, then leftover cents are assigned by descending fractional remainder and ascending Product ID. The allocated line discounts sum exactly to the frozen bundle discount. For a Product promotion, the per-unit reduction is multiplied by independent units. Both discounts are recomputed from ACTIVE campaigns and `startsAt <= now < endsAt`; when an offer expires or its campaign is no longer ACTIVE, only the standard `unitPrice` remains.

`CartLineView` adds `discountAmount`; `CartView` adds aggregate `savings`. These are additive response fields. `unitPrice` remains the standard F02 selling price, and `lineTotal`/`subtotal` reflect discounts. All money persists at scale 2. Display VND as whole đồng using the existing HALF_UP rule. These are temporary cart estimates, not a price guarantee, reservation or checkout quote.

## Response examples

A virtual empty cart in Part 1 is returned with HTTP 200.

```json
{"cartId":null,"store":{"storeSlug":"demo-store","name":"Demo Store","industry":"FOOD_BEVERAGE","iconUrl":null,"bannerUrl":null},"version":0,"currency":"VND","updatedAt":null,"items":[],"subtotal":0,"savings":0}
```

The following example illustrates whole-bundle partial success. Product 501 had one unit in the cart and the block added another. Product 502 was skipped.

```json
{
  "cart": {
    "cartId": 31,
    "store": { "storeSlug": "demo-store", "name": "Demo Store", "industry": "FOOD_BEVERAGE", "iconUrl": null, "bannerUrl": null },
    "version": 5,
    "currency": "VND",
    "updatedAt": "2026-11-25T09:30:00Z",
    "items": [
      {
        "itemId": 71, "productId": 501, "name": "Oat milk", "imageUrl": null,
        "unit": "carton", "quantity": 2, "unitPrice": 32000.00,
        "discountAmount": 0.00, "lineTotal": 64000.00, "state": "AVAILABLE", "addedFromBundle": true
      }
    ],
    "subtotal": 64000.00, "savings": 0.00
  },
  "components": [
    {"productId":501,"requested":1,"added":1},
    {"productId":502,"requested":1,"added":0}
  ]
}
```

Cart writes return `CartView` directly, with the same shape as the `cart` object in the bundle response. IDs and version are signed int64 except Product IDs (int32). A line's state is `AVAILABLE`, `OUT_OF_STOCK` or `NO_LONGER_AVAILABLE`. A previously added hidden Product keeps its editable/removable line identity, with public metadata and money fields null when unavailable. Subtotal is null if any line cannot be priced. No internal inventory quantities, cost, batch data or recommendation evidence is exposed.

```json
{
  "error": "No bundle component can be added",
  "code": "BUNDLE_ADD_REJECTED",
  "components": [
    {"productId":501,"requested":1,"added":0},
    {"productId":502,"requested":1,"added":0}
  ]
}
```

| HTTP | Code / behavior |
|---|---|
| 400 | Invalid field, quantity or version header. |
| 401 / 403 | Missing/invalid authentication / authenticated role cannot use F10. |
| 404 | Absent, hidden or foreign resource. Malformed or unverifiable bundle keys and valid keys for another Store also return 404. |
| 409 | `CART_VERSION_CONFLICT` for a stale cart, `INSUFFICIENT_SELLABLE_STOCK` or `CART_QUANTITY_LIMIT` for single-item writes, `BUNDLE_UNAVAILABLE` for a stale same-Store key, and `BUNDLE_ADD_REJECTED` when every component adds zero. |
| 503 | Required layout capacity configuration is unavailable for bundle resolution. |

Related: [F10 handoff](../frontend_handoff/F10_HANDOFF.md), [F11 Dashboard API](F11_DASHBOARD_API.md).


## Phase 3 · 29 December 2026

### Suggestion interactions

POST /api/storefront/{storeSlug}/interactions accepts CLICK and ADD_TO_CART_CLICK with interactionId, the exact productId and the signed interactionKey from a suggestion. The key binds the Store, campaign, layout revision, section and product. FOR_YOU and BUY_AGAIN have no placement number, cart ID or customer ID. Keep interaction IDs stable on retry. A click is independent of whether a cart write succeeds. No guest cart is introduced.

### Cart after order creation

A successful F12 order consumes the quoted Store cart in the order transaction. GET cart returns the same cart ID, the next version, no lines and no bundle groups. Refresh the cart before the next write. No CART_CLEARED event is emitted. Other stores are unaffected. Replaying the order request, cancellation and expiry leave the current cart alone.

## Retail display contracts (2026-12-30)

SC-02. CartView exposes read-only originalSubtotal = subtotal + savings before discounts, null if either operand is unavailable. subtotal already includes discounts.
