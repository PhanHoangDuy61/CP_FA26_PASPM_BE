# API Changelog

## 2026-12-30 — F12 pickup contact for the Store Admin only

- Access change, same response shape. `GET /api/store/orders/{orderId}` returns `contact: null` to a Merchandiser. Store Admin and customer responses do not change. No migration. See [DEC-20261230-02](../decisions/2026-12-30/DEC-20261230-02-contact-store-admin-only.md).

## 2026-12-30 — F12 pickup contact

- Breaking request change. [Create order](F12_CHECKOUT_PAYMENT_API.md#pickup-contact) requires contact and checks it on replay. Only customer and staff GET detail add nullable contact. Run V48 before deploying and coordinate the FE release.

## 2026-12-30 — F01 and F02 field validation

BB-014 / BB-004. DTO validation returns HTTP 400 with error "Invalid request fields", code VALIDATION_ERROR and fieldErrors [{field, message}]. Show messages beside matching inputs and retain a general fallback. Malformed JSON keeps the error-only response. Rejected values are omitted.

## 2026-12-30 — F12 pagination

SC-09. Store and system reconciliation and customer and store order lists accept page >= 0 and pageSize 1..100 (defaults 0 and 20). An out-of-range integer or offset above 2147483647 returns HTTP 400 INVALID_PAGINATION. Reset the page when resizing.

## 2026-12-30 — Retail display contracts

SC-07. Poll progress using requestElapsedMs for total time including queue, frozen at terminal stage entry. stageElapsedMs aliases elapsedMs (time since stage entry). Missing stage timestamps can produce null. All durations are milliseconds.

SC-03 / SC-08. Below-cost approval warnings identify the product or bundle by name. Weighted Utility Score sums distinct product utilities in the shared snapshot and measures priority, not money.

SC-02. CartView exposes read-only originalSubtotal = subtotal + savings before discounts, null if either operand is unavailable. subtotal already includes discounts.

SC-02. QuoteView and OrderView expose read-only originalSubtotal = subtotal + savings before discounts. Keep using totalAmount for payment. Do not subtract savings again.

## 2026-12-29 — Customer suggestions

- Add a versioned draft settings PUT and a guest or customer suggestions POST. Extend staff campaign reads, enabled home responses, signed interaction keys and separate analytics lines.
- F02 rejects duplicate category names within the Store with 409 CATEGORY_NAME_DUPLICATE. Existing names remain usable.
- V47 keeps existing campaigns disabled. See [F09](F09_STOREFRONT_API.md) and [F07/F08](F07_F08_LAYOUT_CAMPAIGN_API.md).

## 2026-12-28 — F06 explanations at read time; F02 product list with stock priority

- Additive: `RecAnalysis.warning` and `RecAnalysis.products`. `summary` keeps its shape; its sentences are now built at every read, so older recommendations show the new text.
- Additive: `includePriority=true` on `GET /api/products` returns `stockPriority` and `estimatedDaysToSellOut`; `sortBy` accepts both names. Without the parameter the response is unchanged.
- No path, operation, rule or migration changes: **154 / 190** on `dev_v2`. See [F06](F06_RECOMMENDATION_API.md), [F02](F02_PRODUCT_INVENTORY_API.md) and [DEC-20261228-19](../decisions/2026-12-28/DEC-20261228-19-explanations-at-read-time.md).

## 2026-12-28 — F07 stock priority suggestions

- Additive: `stock[]` and `mode=STOCK_ONLY` in `GET /api/layouts/{id}/priority-suggestions`; new priority evidence carries `PRIORITY_SECTIONS_V2`. A campaign with `STOCK_ONLY` is refused with 400. No path, operation or migration. See [F07/F08](F07_F08_LAYOUT_CAMPAIGN_API.md).

## 2026-12-28 — F06 eligibility carries the stock priority

- Additive: `ProductEligibilityV2.prioritySource` and `priorityValue`; new checks use `W2_EXPIRY_STOCK_SEASON_V1`. The frontend must accept the new version before this backend is deployed. No path or operation changes. See [F06](F06_RECOMMENDATION_API.md).

## 2026-12-28 — F07 Stock Priority section; F09 public industry

- **Behaviour (V46):** the zone `STOCK` and the campaign mode `STOCK_ONLY` are accepted. `priorityEvidence` of a STOCK placement adds `stockPriority` and `sellableQuantity`.
- **Breaking for System Admin clients:** the capacity policy returns and requires the section `STOCK` (default 1 block, 8 placements). A PUT without it answers 400.
- **Additive:** `industry` in the public Store of F09 and of the F10 cart.
- Paths and operations are unchanged: **154 / 190** on `dev_v2`. See [F07/F08](F07_F08_LAYOUT_CAMPAIGN_API.md), [F09](F09_STOREFRONT_API.md) and [DEC-20261228-18](../decisions/2026-12-28/DEC-20261228-18-stock-priority-section.md).

## 2026-12-28 — F06 rules V2, run summary and evidence; F07 two-product blocks

- Add `GET /api/recommendations/summary?miningRunId=` (Store Admin and Merchandiser, own Store): created, reused, skipped groups and checks with reasons, and review counts per type.
- Additive: query parameter `visibility=ALL|DEFAULT|HIDDEN` (default `ALL`) and `RecPage.hiddenCount`; `RecView.analysis` and `RecView.ruleCheck`; `bannerTopN` in the policy, optional in `PUT /api/recommendations/config`.
- **Behaviour:** rule version `F06_RULES_V2`; default FBT ratio 0.05 → 0.01; new skip reasons `LIFT_NOT_ABOVE_ONE` and `BANNER_BELOW_TOP_N`; generating again after a policy change reuses recorded groups. A Store with its own saved policy keeps its thresholds.
- **Behaviour:** FBT and CROSS_SELL layout blocks need two different products, like BUNDLE; the BUNDLE error text now ends with how to fix it. F10 `MINED` needs at least one matching approved recommendation, not exactly one.
- Migration V44 (new tables only). On `dev_v2`, with Phase 2, OpenAPI has **154 paths / 190 operations** (`dev` has 152 / 188). See [F06](F06_RECOMMENDATION_API.md) and [DEC-20261228-01](../decisions/2026-12-28/DEC-20261228-01-recommendation-rules-v2.md).

## 2026-12-28 — Store industry and stock priority

V45 adds industry to Store contracts, a Merchandiser PUT for stock priority and W2_EXPIRY_STOCK_SEASON_V1 for new matrices. Readers must recognize the new tag. Historical rows stay unchanged. On `dev_v2`, with Phase 1, the export has **154 paths / 190 operations**. See [F01](F01_STORE_MANAGEMENT_API.md), [F02](F02_PRODUCT_INVENTORY_API.md) and [F03](F03_UTILITY_API.md).

## 2026-12-25 — F01 registration requires proof of verification

- **Breaking:** `POST /api/auth/register/complete` has the new required field `verificationToken`. A token that is not accepted answers 400 with `code: "VERIFICATION_REQUIRED"`.
- Additive: `POST /api/auth/otp/verify` returns `verificationToken` for an email registration (single use, 15 minutes, cancelled by a new code).
- Release the backend first and the frontend directly after it. No migration; OpenAPI stays **147 paths / 183 operations** (`Registration` schema and two descriptions). See [F01](F01_AUTH_USER_API.md) and [DEC-20261225-02](../decisions/2026-12-25/DEC-20261225-02-registration-verification-token.md).

## 2026-12-25 — F01 unfinished registration can be started again (REG-01)

- `POST /api/auth/register` answers 202 instead of 409 for an unfinished email registration: same account, new code, the old code is refused, and an email that was already verified must be verified again. ACTIVE, INACTIVE, ADMIN_INVITE and Google accounts still answer 409.
- Additive: the 429 of the code cooldown (`register`, `otp/request`, `otp/resend`) carries `code: "OTP_COOLDOWN"`; the attempt limits stay without `code`.
- No route or request change, no migration; OpenAPI stays **147 paths / 183 operations** (the `register` description now states the rule). See [F01](F01_AUTH_USER_API.md) and [DEC-20261225-01](../decisions/2026-12-25/DEC-20261225-01-resume-unfinished-registration.md).

## 2026-12-19 — F12 FEFO batch allocation

- Checkout holds and pickup/online settlement consume batches FEFO: earliest expiry date, then `received_at`, then batch ID; batches without an expiry date last; expired and `BLOCKED` batches never. Supersedes the FIFO order of DEC-20261208-01.
- No route, request or response change; OpenAPI stays **147 paths / 183 operations** (the `createCheckoutOrder` description now states the rule). See [F12](F12_CHECKOUT_PAYMENT_API.md) and [DEC-20261219-02](../decisions/2026-12-19/DEC-20261219-02-fefo-allocation.md).

## 2026-12-19 — F12 Store Admin-only order status and enforced transitions

- **Breaking for MERCHANDISER:** `PATCH /api/store/orders/{orderId}/status` is `STORE_ADMIN` only; Merchandiser gets 403 and keeps read-only order list/detail.
- Unpaid orders follow `PENDING_PAYMENT → PREPARING → READY → COMPLETED` (completion collects payment, consumes the hold and creates one F04 sale); Store Admin may set `CANCELLED` on an unpaid `PENDING_PAYMENT`, `PREPARING` or `READY` order. Paid orders keep `CONFIRMED → PREPARING → READY → COMPLETED`. `PENDING_PAYMENT → COMPLETED` and every other transition return `409 ORDER_STATUS_CONFLICT`.
- No request/response shape change, no migration, OpenAPI stays **147 paths / 183 operations** (operation summary/description updated). See [F12](F12_CHECKOUT_PAYMENT_API.md#order-state-machine-store-admin) and [DEC-20261219-01](../decisions/2026-12-19/DEC-20261219-01-order-status-store-admin.md).

## 2026-12-09 — F02 Store caps and F05 daily Mining quota

- Add HTTP 409 limit errors `CATEGORY_ACTIVE_LIMIT_EXCEEDED` and `PRODUCT_STORE_LIMIT_EXCEEDED`; add HTTP 429 `MINING_DAILY_LIMIT_EXCEEDED`. Existing request and success response shapes, routes, RBAC and Store isolation are unchanged.
- No migration and no OpenAPI path/operation count change. OpenAPI response descriptions document the machine-readable codes and applicable limits. See [F02](F02_PRODUCT_INVENTORY_API.md), [F05](F05_MINING_API.md), [DEC-20261209-01](../decisions/2026-12-09/DEC-20261209-01-store-and-mining-limits.md) and [ROC-20261209-001](../record-of-changes/2026-12-09/01-store-and-mining-limits.md).

## 2026-12-05 — Phase 6 Campaign Analytics

- Add `GET /api/dashboard/campaigns/{campaignId}/analytics` for same-Store staff. It separates confirmed F12 revenue in verified active intervals from persisted Phase 4 interactions. Independent coverage states preserve unavailable history. Existing dashboard reads and response shapes are unchanged.
- OpenAPI grows from 146 paths / 182 operations to **147 paths / 183 operations**. [F11 API](F11_DASHBOARD_API.md) · [Phase 6 revenue decision](../decisions/2026-12-05/DEC-20261205-02-phase6-campaign-analytics.md).

## 2026-12-05 — Phase 4 Storefront recommendation interactions

- Add `POST /api/storefront/{storeSlug}/interactions` and optional `HomePlacement.interactionKey` for eligible recommendation blocks. Guest and End-Customer interactions use the same durable UUID and exact revision checks. F10/F11 bundle success remains unchanged.
- The Phase 3 checked-in export has **145 paths / 181 operations**. Adding Phase 4 produces **146 paths / 182 operations**, confirmed against the isolated runtime path and operation counts. See [F09](F09_STOREFRONT_API.md) and [P4-D01/P4-D02](../decisions/2026-12-05/DEC-20261205-01-phase4-storefront-interactions.md).

## 2026-12-03 — F08 unresolved rejection projection

- Add nullable `CampaignView.unresolvedRejection` to campaign list, detail and lifecycle responses. Existing roles, endpoints, statuses and history remain the same. OpenAPI remains 142 paths and 177 operations.

## 2026-12-03 — F08 campaign rejection and feedback history

- Store Admins can reject own-Store PUBLISHED campaigns using `POST /api/campaigns/{id}/reject` with `expectedVersion` and 5–1,000 trimmed feedback characters. Success returns the DRAFT `CampaignView` and writes immutable feedback in the same transaction.
- Same-Store Store Admins and Merchandisers can read `GET /api/campaigns/{id}/rejections`, an array ordered newest first. Entries pin the rejected campaign version and immutable selected layout revision.
- Both additions use the existing schema. OpenAPI grows from **140 paths / 175 operations** to **142 paths / 177 operations**. [F07/F08 API](F07_F08_LAYOUT_CAMPAIGN_API.md#campaign-rejection-and-feedback-history) · [DEC-20261203-04](../decisions/2026-12-03/DEC-20261203-04-campaign-reject-feedback.md).

## 2026-12-03 — F07 duplicate recommendation groups

- Layout B validates complete duplicate groups by type and membership, including CROSS_SELL anchor semantics. Duplicate groups can be saved for correction in DRAFT and block lifecycle transitions for an invalid selected Layout B. Campaign creation returns `409` if its initial recommendations would insert an equivalent group.
- Placement and recommendation option responses add nullable `anchorProductId`. Request shapes, operation counts and migrations are unchanged. See [F07/F08 API](F07_F08_LAYOUT_CAMPAIGN_API.md) and [DEC-20261203-03](../decisions/2026-12-03/DEC-20261203-03-layout-duplicate-recommendation-groups.md).

## 2026-12-03 — F07 Layout B Product Reuse

- Layout placement responses expose `placementId`. Clients may supply it when retaining or moving the same occurrence in a replacement request. Layout responses expose `placementCount` and `distinctProductCount`.
- Layout B allows the same Product across blocks and zones. Duplicate Products within a block remain invalid. Capacity still counts placements, while score and comparison metrics use distinct Products. Existing revisions and reports are preserved. See [F07/F08 API](F07_F08_LAYOUT_CAMPAIGN_API.md) and [DEC-20261203-02](../decisions/2026-12-03/DEC-20261203-02-layout-product-reuse.md).

## 2026-12-01 — F02 unique normalized Product names

- Product names are unique per Store among non-deleted Products after Unicode NFC, whitespace and case normalization. Exact duplicates on create/update return `409 PRODUCT_NAME_ALREADY_EXISTS`; `confirmSimilarName` cannot override that conflict.
- Non-exact near matches retain `409 PRODUCT_NAME_CONFIRMATION_REQUIRED`. Soft-deleted Products release their names; INACTIVE Products continue to reserve them. Different Stores may use the same name.
- Product request/response shapes and API operation counts are unchanged. Migration V37 backfills a Store-scoped `name_key` and adds a unique index. The migration refuses to proceed if existing live Products collide and reports IDs for manual resolution. See [F02 API](F02_PRODUCT_INVENTORY_API.md), [F02 handoff](../frontend_handoff/F02_HANDOFF.md), and [DEC-20261201-03](../decisions/2026-12-01/DEC-20261201-03-unique-product-name.md).

## 2026-12-01 — F06 optional review reason

- `POST /api/recommendations/{id}/approve` and `/reject` now require only `expectedVersion`. `reason` may be omitted or null; when supplied, it must be nonblank and no longer than 1000 characters. Existing request bodies with a reason remain valid.
- `RecView.reviewReason` and `reviewHistory[].reason` may be null for reviews made without a note. Reviewer, review time, status, version, append-only history and eligibility evidence remain recorded. Existing historical reasons are preserved.
- Migration V36 relaxes the finalized-review reason check and permits null in history rows; it does not alter RBAC, optimistic locking, or current eligibility/F07 consumption rules. No operation count change. See [F06 API](F06_RECOMMENDATION_API.md), [F06 handoff](../frontend_handoff/F06_HANDOFF.md), and [DEC-20261201-02](../decisions/2026-12-01/DEC-20261201-02-f06-optional-review-reason.md).

## 2026-11-30 — F07/F08 campaigns are created from a COMPLETED Analysis (breaking for creation)

- **Breaking:** `POST /api/campaigns` now requires `miningRunId` (the COMPLETED mining run the campaign is based on). `snapshotId` becomes optional and, when sent, must equal the run's Snapshot. A body with only `snapshotId` returns `400` `{"error":"…","code":"MINING_RUN_REQUIRED"}`. The Snapshot is resolved from the run; Layout A is unchanged.
- New error codes: `MINING_RUN_REQUIRED` (400), `ANALYSIS_SNAPSHOT_MISMATCH` (400), `RECOMMENDATION_NOT_FROM_ANALYSIS` (400), `ANALYSIS_OR_SNAPSHOT_REQUIRED` (400, options list), `ANALYSIS_NOT_COMPLETED` (409), `ANALYSIS_SNAPSHOT_NOT_READY` (409); an unknown or foreign-Store run is `404`.
- Layout B recommendation sources must come from the campaign's Analysis: enforced on creation, every `PUT /api/layouts/{id}/placements`, and in the Layout B validation used by Mark Ready, publish, activate and rollback. Manual placements are unchanged.
- Added `GET /api/layouts/analyses` (Analysis picker: COMPLETED runs with a READY Snapshot, newest first, with `approvedRecommendationCount`). `GET /api/layouts/recommendations` now takes `miningRunId` (optional matching `snapshotId`); `snapshotId` alone remains as the legacy listing; neither is `400`.
- Additive response fields: `miningRunId` (nullable) on `CampaignView`, `CampaignSummary` and `CampaignReportView`; `analysis` (nullable) on `CampaignView`. Legacy campaigns return `null` for both and keep the snapshot-scoped behaviour.
- Migration V35 (`campaign.source_mining_run_id`, nullable, no rewrite). OpenAPI export: **139 → 140 paths; 174 → 175 operations**. See [F07/F08 API](F07_F08_LAYOUT_CAMPAIGN_API.md#analysis-based-campaigns-2026-11-30-dec-20261130-04), [handoff](../frontend_handoff/F07_F08_HANDOFF.md) and [DEC-20261130-04](../decisions/2026-11-30/DEC-20261130-04-f07-f08-analysis-based-campaign.md).

## 2026-11-30 — F09 cross-sell anchor product (additive, unreleased branch)

- `GET /api/storefront/{storeSlug}/home`: every `HomePlacement` adds nullable `anchorProductId`. For a `CROSS_SELL` block it is the anchor product shared by all the block's source recommendations; manual, mixed-anchor and all other block types return `null`. See [F09 API](F09_STOREFRONT_API.md#cross-sell-anchor-product) and [DEC-20261130-05](../decisions/2026-11-30/DEC-20261130-05-f09-cross-sell-anchor-product.md).
- Additive only: no route, request, status code, block, product, order, promotion or highlight changed; no migration. OpenAPI: schema `HomePlacement` only; still **139 paths / 174 operations**.

## 2026-11-30 — F12 checkout, orders and SePay (unreleased branch)

- Added quote, customer order/payment, Store order progress, payment-account, manual refund and reconciliation operations. New paths are documented in [F12 API](F12_CHECKOUT_PAYMENT_API.md) and [F12 handoff](../frontend_handoff/F12_HANDOFF.md).
- F12 is additive and does not change F10 cart mutations or F09 public browsing. Strict JSON remains required; order/attempt/cancel/progress/refund/reconciliation mutations use `Idempotency-Key`. Customer and Store resources are Store/customer scoped.
- Quote is five minutes; a 15-minute FEFO reservation is distinct from official stock and is consumed only after exact verified incoming transfer. The SePay webhook route is currently fail-closed 503; its real payload, HMAC/API-key contract and success response are NOT_READY until a Store account owner supplies/verifies them.
- Runtime export: **139 paths / 174 operations**. Migration V34 is implemented and migration/H2 behavior is verified. DEC: [DEC-20261130-03](../decisions/2026-11-30/DEC-20261130-03-f12-checkout-sepay.md).

## 2026-11-30 — F09 cold-start highlights

The storefront home response gains the additive `highlights` array. See [F09 API](F09_STOREFRONT_API.md#cold-start-highlights) and DEC-20261130-02. No routes or operation counts change.

## 2026-11-30 — F02 product image upload (additive)

- Added Store Admin POST and DELETE `/api/products/{id}/image` returning 200 ProductView, plus anonymous GET `/api/public/products/{productId}/images/{fileName}`. PNG/JPEG only, maximum 2 MiB by default, with 400 for invalid or oversize files. See [F02 contract](F02_PRODUCT_INVENTORY_API.md#product-images).
- Existing external URL and description writes remain available. Clients should handle a server-generated relative `imageUrl` on Product and storefront reads and echo it unchanged on a full product update to retain it. No migration.
- OpenAPI: **118 → 120 paths; 147 → 150 operations**. [DEC-20261130-01](../decisions/2026-11-30/DEC-20261130-01-f02-product-image-upload.md).

## 2026-11-29 — Campaign promotions and bundle discounts (unreleased branch)

- Added six F07/F08 operations under `/api/campaigns/{campaignId}/promotions`: create, list, read, update, delete and validate before publish/activation. Product offers use a PROMOTION placement; bundle offers target a BUNDLE block. Publish/activation validates Store/layout/target eligibility, price and cost, below-cost authorization, and overlapping product-offer periods.
- Additive response fields expose only an effective product or bundle offer on the public F09 DTOs. F10 cart responses add discount/savings values; each bundle add has its own V33 group and only complete groups receive bundle discounts. Existing cart version, stock, cap and event semantics remain.
- F02 `sellingPrice` remains the standard price and cannot be changed while an effective promotion is active. Transaction `unit_price` remains the actual price paid; F03/F05 never apply current offers to historical transactions.
- OpenAPI runtime export for this branch: **121 paths / 153 operations** from the then-current 118 / 147 baseline; the merged Dev export includes later F02 operations. Promotion/cart response schemas are additive. Migrations: V32 promotions; V33 bundle-add groups/components. See [DEC-20261129-01](../decisions/2026-11-29/DEC-20261129-01-campaign-promotions-and-bundle-discounts.md), [F07/F08](F07_F08_LAYOUT_CAMPAIGN_API.md), [F09](F09_STOREFRONT_API.md), [F10](F10_BUNDLE_CART_API.md), and [ROC-20261129-001](../record-of-changes/2026-11-29/01-campaign-promotions-and-bundle-discounts.md).

## 2026-11-27 — F05: request history list no longer fails on large frozen input (no contract change)

- **No contract change.** `GET /api/mining/requests` returns the same body, order (newest `requestId` first), paging and `totalElements` as before; no route, request, field, status code or error changed. No migration. OpenAPI is unchanged (118 paths / 147 operations).
- Fixed: on MySQL the list answered `500` (error 1038 "Out of sort memory") once a request's frozen input was larger than the server's default `sort_buffer_size` (262,144 bytes), which the co-purchase demo seed produces (about 280,000 bytes per request). The repository now sorts the request ids only and loads each row by id, as `GET /api/mining/snapshots` already did. Record: [ROC-20261127-005](../record-of-changes/2026-11-27/05-f05-request-list-sort-memory.md).

## 2026-11-27 — F09: public Store icon and banner URLs (additive)

- The public Store object gains two nullable fields, `iconUrl` and `bannerUrl`: items of `GET /api/storefront/stores`, `store` in `GET /api/storefront/{storeSlug}/home`, and `store` in the F10 cart view. They hold the public image route `/api/public/stores/{storeId}/images/{fileName}` of F01 ([DEC-20261123-01](../decisions/2026-11-23/DEC-20261123-01-store-management.md)), built by the same code as the staff Store views, and are `null` without an image. See [F09 API, "Store branding"](F09_STOREFRONT_API.md) and the [F09 handoff](../frontend_handoff/F09_HANDOFF.md).
- Additive: no route, request, status code or existing field changed; who can see the storefront is unchanged (ACTIVE Stores only). No migration.
- OpenAPI stays at **118 paths / 147 operations**; only the `PublicStore` and `StoreSummary` schemas gained the two properties (16 inserted lines). Generated clients regenerate those two types. Record: [ROC-20261127-001](../record-of-changes/2026-11-27/01-f09-store-images.md).

## 2026-11-26 — PO answers DEC-20261126-02/-03 and documentation fixes (black-box test pack)

- Documentation only. No route, schema or behaviour change; OpenAPI stays 118 paths / 147 operations.
- [F10](F10_BUNDLE_CART_API.md) and [F11](F11_DASHBOARD_API.md) cite the PO decisions their implemented rules follow: a single-item add or PATCH increase above 99 or above the sellable stock is refused as a whole (`409 CART_QUANTITY_LIMIT` / `409 INSUFFICIENT_SELLABLE_STOCK`); a bundle request carries only `bundleKey` (`bundleQuantity` returns 400); the F11 window accepts exactly 90 inclusive days and rejects 91 with 400.
- Money keeps 2 decimals in responses; every UI displays VND as whole đồng rounded HALF_UP ([DEC-20261126-02](../decisions/2026-11-26/DEC-20261126-02-vnd-display-cart-cap-dashboard-window-merch-screens.md)). The [F09](../frontend_handoff/F09_HANDOFF.md), [F10](../frontend_handoff/F10_HANDOFF.md) and [F11](../frontend_handoff/F11_HANDOFF.md) handoffs state it.
- [F07/F08](F07_F08_LAYOUT_CAMPAIGN_API.md): editing Layout A returns 409 `Layout A is immutable and read-only` (existing behaviour). [F05](F05_MINING_API.md): historical sections that call `POST /api/mining/requests` forbidden are labelled Superseded ([DEC-20261126-03](../decisions/2026-11-26/DEC-20261126-03-blackbox-test-round-scope-and-remaining-answers.md)).
- Record: [ROC-20261126-009](../record-of-changes/2026-11-26/09-blackbox-test-cases.md).

## 2026-11-26 — F11 retail performance dashboard

- Added `GET /api/dashboard/snapshot-utilities` and `GET /api/dashboard/bundle-additions` for STORE_ADMIN and MERCHANDISER. Both use the authenticated Store. Saved simulations use the existing F08 reads with their existing permissions.
- Snapshot totals come from READY headers. Bundle counts use successful F10 events, group by Store-local day with zero-filled days, and allow a maximum of 90 inclusive days.
- OpenAPI grows from 116 paths / 145 operations to 118 paths / 147 operations. No migration. See the [F11 API](F11_DASHBOARD_API.md).

## 2026-11-26 — F10 Part 2 whole-bundle add

- Added `POST /api/storefront/{storeSlug}/cart/bundles` for END_CUSTOMER. It uses the cart version and adds one bundle per request. The result reports the actual increment per Product.
- F09 home adds the opaque `HomePlacement.bundleKey` for BUNDLE blocks on active selected Layout B. Blocks remain visible when components are out of stock. Other F09 routes are unchanged.
- OpenAPI grows from 115 paths / 144 operations to 116 paths / 145 operations. The new operation ID is `addStorefrontCartBundle`. Uses existing V31 tables. F11 remains PLANNED.

## 2026-11-26 — F10 Part 1 ordinary cart

- Added five END_CUSTOMER operations under `/api/storefront/{storeSlug}/cart`. Every mutation uses a quoted `If-Match` version and records one item event for each actual change.
- V31 creates `shopping_cart`, `shopping_cart_item` and `storefront_event`. The branch export grows from 112 paths / 139 operations to 115 paths / 144 operations.
- Whole-bundle add and F11 remain planned. See the [F10 contract](F10_BUNDLE_CART_API.md).

## 2026-11-25 — Stable operation IDs and F07 placement schema

- `GET /api/layouts/products` explicitly uses `layoutSnapshotProducts`. See [ROC-20261125-010](../record-of-changes/2026-11-25/10-f07-openapi-annotations.md) for all 47 prior runtime IDs and replacements. Regenerated client method names can change.
- The F07 request schema now declares the four editable zones, positive required placement coordinates and nullable provenance. The response schema declares nullable provenance and its legacy alias.
- OpenAPI remains at **112 paths / 139 operations**. HTTP routes, validation and responses are unchanged.

## 2026-11-25 — OpenAPI synchronization on dev `cded4ab`

- Documentation only. The committed and runtime exports both contain **112 paths / 139 operations**.
- Synchronized the generated test server URL, the required CSV async `Idempotency-Key` header schema (`minLength: 1`), F07 placement schemas and summaries, and snapshot product search response metadata. Its generated operation ID is now `products_2` in the file. This can rename a generated client method.
- The [F07/F08 contract](F07_F08_LAYOUT_CAMPAIGN_API.md) explains validation and nullable provenance that the generated schema does not capture. See [ROC-20261125-009](../record-of-changes/2026-11-25/09-openapi-status-sync.md).

## 2026-11-25 — F09 Storefront MVP merged with dev (branch `Khoi/merge/f09-storefront-be`, PR to `dev` pending; replaces the old F09 merge `68d6f0b`)

Rules: [DEC-20261125-04](../decisions/2026-11-25/DEC-20261125-04-f09-public-store-follows-store-status.md), DEC-20261117-03, DEC-20261123-01, DEC-20261124-01, DEC-20261124-03. Contract: [F09_STOREFRONT_API.md](F09_STOREFRONT_API.md). Migrations: **V29** `f09_storefront` from the old F09 merge on `dev` (`68d6f0b`) is kept unchanged; new **V30** drops `store.store_slug` and `store.storefront_enabled`. Original implementation: Duy Phan (`Duy/Feature/F09_Storefront`, 2026-11-21).

- **Added (additive):** anonymous `GET /api/storefront/stores`, `GET /api/storefront/{storeSlug}/home`, `GET /api/storefront/{storeSlug}/products`, `GET /api/storefront/{storeSlug}/products/{productId}`; public schemas `PublicStore`, `StoreSummary`, `ProductCard`, `ProductCategory`, `StorefrontProductPage`, `CatalogCategory`, `HomePlacement`, `HomeZone`, `HomeView`.
- **Added (additive) to F02:** optional `imageUrl` (absolute HTTP(S), max 2048) and `description` (max 2000) on `ProductRequest`; both returned on `ProductView`. PUT stays a full replacement: omitting them clears them.
- **Rules:** a Store is public exactly when ACTIVE; `storeSlug` = `store.slug`. `ProductCard.availability` is `AVAILABLE | OUT_OF_STOCK` (FR-09.3; the original branch used `UNAVAILABLE`). INACTIVE and soft-deleted products are never listed, shown or AVAILABLE. A batch is sellable on its expiry date.
- **Removed (was on `dev` since the direct merge `68d6f0b`):** `PUT /api/system/stores/{storeId}/storefront-visibility` and its `VisibilityRequest`/`VisibilityView` schemas; `store.store_slug` and `store.storefront_enabled` (dropped by V30). Public `availability` `UNAVAILABLE` is replaced by `OUT_OF_STOCK`.
- **OpenAPI:** `dev` 113 paths / 140 operations → **112 / 139** (visibility route removed; F07 paths from `dev` unchanged).
- **Breaking for clients:** against current `dev`, the System Admin visibility route is gone, public Stores follow `store.status` instead of the toggle, `storeSlug` is `store.slug`, and `availability` is `AVAILABLE | OUT_OF_STOCK`. No staff route other than the visibility route changes.

## 2026-11-25 — F07/F08 snapshot priority coverage

- Added coverage and its denominator to LayoutView for A and B. New OFFLINE_REPLAY_V4 reports populate the existing fields from frozen W > 1 and the actual products compared on each side. Historical reports remain as stored. The runtime export confirms the same 113 paths and 140 operations.

## 2026-11-25 — F07 individual Layout B products (feature branch, owner-approved)

- **Breaking `PUT /api/layouts/{id}/placements`:** replaces `recommendationIds` with `placements`, each containing `productId`, `zone`, `blockNo`, `position`, and nullable `sourceRecommendationId`. Multiple placements may reference the same F06 recommendation, and `null` means manual provenance.
- **Added:** `GET /api/layouts/products?snapshotId=...&q=...&page=...&pageSize=...` for snapshot product search, snapshot utility, current status, sellable quantity and individual eligibility.
- **Changed behavior:** saving a Layout B revision validates and persists individual placements; removing or moving one placement leaves F06 evidence and Layout A unchanged. READY rechecks each placed product rather than invalidating a whole source recommendation.
- **F08:** `OFFLINE_REPLAY_V3` derives BUNDLE conversion from `BUNDLE + blockNo` in the exact saved Layout B revision. Historical V1/V2 reports remain unchanged.
- No migration: V23 already has nullable `layout_placement.recommendation_id` and placement zone/block/position columns.
- Contract/handoff: [F07/F08 API](F07_F08_LAYOUT_CAMPAIGN_API.md), [F07/F08 handoff](../frontend_handoff/F07_F08_HANDOFF.md), [DEC-20261125-01](../decisions/2026-11-25/DEC-20261125-01-f07-product-level-layout-b.md).

## 2026-11-24 — F02 expiry boundary, push-day warning, product soft delete (branch `Khoi/feat/f02-expiry-pushday-product-delete`, PR to `dev` pending)

Rules: [DEC-20261124-01](../decisions/2026-11-24/DEC-20261124-01-batch-expiry-boundary-effective-status.md), [DEC-20261124-02](../decisions/2026-11-24/DEC-20261124-02-push-day-missing-warning.md), [DEC-20261124-03](../decisions/2026-11-24/DEC-20261124-03-product-soft-delete.md). Contract: [F02_PRODUCT_INVENTORY_API.md](F02_PRODUCT_INVENTORY_API.md). Migration **V28**.

- **Added (additive):**
  - `DELETE /api/products/{id}` (STORE_ADMIN of the owning Store): 204; 404 unknown / foreign / already deleted; 409 `{code, error, reason, sellableQuantity, campaigns[]}` with `PRODUCT_HAS_SELLABLE_STOCK` or `PRODUCT_IN_LIVE_CAMPAIGN`.
  - `BatchView.effectiveStatus` (`ACTIVE|BLOCKED|EXPIRED`), `BatchView.daysToExpiry` (int or null), `BatchView.warnings` (`["MISSING_PUSH_DAY"]` or `[]`); `InventorySummary.batchesMissingPushDay`; `SeasonProduct.deleted`.
  - `409 PRODUCT_DELETED` on `PUT /api/utility/seasons/{seasonId}/products/{productId}` for a deleted product; an import warning (`PRODUCT_DELETED` in `errorDetails` of a `PROCESSED` row) in `GET /api/transactions/imports/{id}/errors`.
- **Changed (behaviour, same shapes):**
  - A batch is expired only when today (`Asia/Ho_Chi_Minh`) is **after** its expiry date (it was "on or before"). This moves `expiredQuantity`, `sellableQuantity` and `expiringSoonQuantity` of the inventory summary and the F03 / F06 results on the expiry date.
  - EXPIRED wins over BLOCKED: a BLOCKED expired batch moves from `blockedQuantity` to `expiredQuantity`.
  - `GET /api/products` and every product/batch route exclude soft-deleted products (list: before pagination; by id: 404). `PATCH /api/products/{id}/status` on a deleted product is 404.
  - `PATCH /api/inventory-batches/{id}` still accepts only `status` `ACTIVE|BLOCKED`; `EXPIRED` and `INACTIVE` are 400.
- **Not changed:** no request field was added, removed or renamed. The push day has no default (the backend never had one).
- **OpenAPI:** 107 paths / 133 operations → **107 / 134**.
- **Breaking for clients:** none in the shapes. The frontend must stop comparing dates for "expired", "expiring soon" and the missing-push-day state, and read the new fields (see [F02 handoff](../frontend_handoff/F02_HANDOFF.md)).

## 2026-11-23 — F01 Store management (branch `Khoi/feat/store-management`, PR to `dev` pending)

Rules: [DEC-20261123-01](../decisions/2026-11-23/DEC-20261123-01-store-management.md). Contract: [F01_STORE_MANAGEMENT_API.md](F01_STORE_MANAGEMENT_API.md). Migration **V27**.

- **Added (additive):**
  - System Admin: `POST /api/system/stores`, `GET`/`PUT /api/system/stores/{storeId}`, `PATCH /api/system/stores/{storeId}/status`.
  - Own Store: `GET`/`PUT /api/store/profile`.
  - Images: `GET`/`PUT`/`DELETE /api/stores/{storeId}/images/{kind}`, and the first anonymous route, `GET /api/public/stores/{storeId}/images/{fileName}`.
  - Schemas: `StoreDetailView`, `AssignedUser`, `CreateStore`, `UpdateStore`, `ChangeStatus`, `UpdateProfile`.
- **Changed — picker `GET /api/system/stores`:**
  - `StoreView` gains `slug`, `status`, `address`, `phone`, `iconUrl`, `bannerUrl`, `version`, `createdAt`, `updatedAt` and `deactivatedAt`; `storeId` and `name` are unchanged.
  - New optional parameters `q` and `status`.
  - **Behaviour change:** without `status` it now lists **ACTIVE Stores only** (`status=INACTIVE` or `status=ALL` to see the others).
- **Changed — INACTIVE Store:**
  - Users of an INACTIVE Store get **403 `{"error":"Store is inactive","code":"STORE_INACTIVE"}`** on every authenticated route and on login, Google login and refresh.
  - `POST /api/system/mining/requests`, `POST /api/system/mining/schedules`, enabling a schedule (`PUT …/schedules/{id}` with `enabled: true`), `POST /api/users` and `PUT /api/users/{id}/role` return **409 `code: STORE_INACTIVE`** for an INACTIVE Store.
  - Schedule occurrences can now be `SKIPPED` with `skipReason: STORE_INACTIVE`.
- **Errors:** handled errors may carry `code` next to `error`.
- **OpenAPI:** 102 paths / 123 operations → **107 / 133**. Only the Store paths and schemas were inserted into the checked-in file. The runtime export also differs, before this change, in `servers`, one CSV async parameter, one batch description and `PlacementView`; those differences were left untouched.
- **Breaking for clients:** none in the request shapes. Behaviour changes for the frontend: the picker default and the 403 `STORE_INACTIVE` screen. The local avatar folder is unchanged (`~/.paspm/profile-images`); in Docker both avatars and Store images are on the `paspm_media` volume. A missing avatar or Store image file now returns 404 instead of 503.

## 2026-11-20 — F02 Product SKU generated by backend (working changes)

- Removed `sku` from `ProductRequest`; clients must omit it from Product POST/PUT bodies. The backend generates SKU at create time as `SKU-` plus the database Product ID padded to 11 digits, and returns it in `ProductView` as read-only.
- Product updates preserve the existing SKU. Existing Product records are not rewritten. This changes the F02 request contract; update clients to display the returned SKU instead of accepting manual input.
- No migration or route change. The current OpenAPI export and F02 examples are updated with the request/response contract.

## 2026-11-20 — F09 public storefront MVP

- Added anonymous read-only Store selection, Homepage, Product list and Product detail APIs under /api/storefront.
- Added a SYSTEM_ADMIN visibility toggle. Existing Stores remain private unless enabled; visibility does not publish or activate a campaign.
- Added Product imageUrl and description display fields, a distinct public ProductCard response and Store-local availability summary. Public DTOs omit cost, stock quantities, batch data, recommendation evidence and utility.
- Added migration V29 to assign stable Store slugs and add Store visibility and Product display metadata columns. It was renumbered from V27 during integration because F01 uses V27 and F02 uses V28. See [F09 contract](F09_STOREFRONT_API.md) and [handoff](../frontend_handoff/F09_HANDOFF.md).
- The combined checked-in OpenAPI now contains 112 paths and 139 operations, including the F01/F02 additions and F09 routes.

## 2026-11-19 — F04 Excel import brought onto current `dev` (branch `Khoi/feat/f04-excel-import-v26`, PR to `dev`)

The Excel route of 2026-10-26 (entry at the end of this file) is cherry-picked onto `dev` `530651b` without contract change: `POST /api/transactions/imports/excel`, `STORE_ADMIN`, multipart `file`, synchronous `201 ImportSummary`; there is no async Excel route. The sync and async CSV routes keep their behavior and messages. OpenAPI: **101 paths / 122 operations** (100 / 121 plus the Excel route); no existing path or component schema changed. New runtime dependencies: Apache POI `poi-ooxml` 6.0.0 and `commons-io` 2.22.0. No migration.

## 2026-11-17 — F05 EFIM-aware lossless numeric guard (local feature branch)

- Replaced the global normalized-total int32 rejection with exact EFIM-specific checks for each converted transaction utility, each Product TWU, and converted positive `minUtil`. New validation errors identify the failed value: transaction utility, `Product <id> TWU`, or minUtil. The conversion remains scale-6/GCD and lossless; no quantization was introduced.
- `RequestView.totalScaledUtility` widens from OpenAPI `integer/int32` to `integer/int64`; percentage threshold calculation and F06 frozen-evidence validation also use signed-64-bit totals. JSON property names and conversion version are unchanged. Existing int-sized frozen JSON remains compatible and byte-identical; no database column stores this total, so no migration or historical rewrite was needed.
- OpenAPI remains 100 paths / 121 operations; this is a response-type widening, not a route change. Frontend impact: handle the JSON number as potentially larger than int32; under the current 20,000-row × int32-per-transaction bound, the theoretical total remains below JavaScript's `2^53` safe integer limit. See [F05 API](F05_MINING_API.md#lossless-efim-numeric-bounds--2026-11-17), [handoff](../frontend_handoff/F05_HANDOFF.md), [decision](../decisions/2026-11-17/DEC-20261117-01-efim-aware-lossless-int32-guard.md), and [Record 015](../record-of-changes/2026-11-17/15-f05-efim-aware-int32-guard.md).

## 2026-11-16 — Legacy product fields and two obsolete F03 routes removed (branch, not merged)

- **Removed fields (DEC-20261116-02):** `expiryPushDays` from `ProductRequest`/`ProductView`; `stockPriorityScore`/`seasonalPriorityScore` from every live path. Sending one → **400** (`fail-on-unknown-properties` stays on). Migration **V26** drops `product.expiry_push_days`, `product.stock_priority_score`, `product.seasonal_priority_score`; back up first — not reversible without the backup.
- **Deleted routes (DEC-20261116-03):** `PUT /api/utility/config/expiry-window` (now 404) and `PATCH /api/utility/products/{productId}/scores` (now 405; the GET stays). Replacements: batch `pushDay` (create, PATCH, `DELETE /api/inventory-batches/{id}/push-day`) and season assignment.
- **`expiryWindowDays`:** not in `GET/PUT /api/utility/config` (`config` is `WeightV2`); a PUT body containing it → 400. It stays only in the frozen legacy snapshot configuration (`WeightConfig` reader). Breaking change 18.
- **Approved (DEC-20261116-01):** P2, P3, P4 as built; no behaviour change.
- Frozen JSON unchanged and still readable (legacy reader records keep the old names). W2 scoring and the F06 fingerprint for new recommendations unchanged.
- OpenAPI: 101 paths / 123 operations → 100 / 121. Frontend list: [breaking changes 15–18](../frontend_handoff/F03_W2_BREAKING_CHANGES.md). Record: [ROC-20261116-010](../record-of-changes/2026-11-16/10-remove-legacy-product-fields-and-routes.md).

## 2026-11-16 — F05 EFIM-only mining and benchmark removal

- New manual and scheduled mining requests create exactly one EFIM run. The System Admin minUtil configuration no longer accepts an algorithm; existing configuration history is retained and reads report effective EFIM.
- `compareAlgorithms` is removed from new manual and schedule request bodies. Existing comparison metadata and results remain readable; historical schedule flags are ignored for future occurrences.
- Removed both mining benchmark routes. Per-run runtime and memory telemetry remains available through `RunView`; it is not a benchmark endpoint.
- OpenAPI now distinguishes mining configuration request/response schemas from schedule schemas; the config response advertises only EFIM, while comparison metadata is documented only on historical schedule/occurrence responses.
- No migration or historical data rewrite. See the [current F05 contract](F05_MINING_API.md#current-contract--2026-11-16).

## 2026-11-16 — F05 FoodMart-scale input bound

- Raised the distinct-Product limit for new mining requests from 256 to 1,600 after bounded EFIM measurements on the 1,559-Product FoodMart reference input. The 20,000-row bound and 4 MiB output, 64 KiB log, 256 MiB child heap, 60-second timeout and 2,000-pattern protections remain.
- Inputs above the bound still return HTTP 400 before enqueueing; the validation text now names 1,600. The F06 frozen-evidence reader shares the bound. No request/response schema or OpenAPI shape changed; no migration or historical input rewrite.
- Standalone EFIM completed at `minUtil=10,000`; a lower-threshold attempt reached OUTPUT_LIMIT. A synthetic 1,559-Product persisted F03 → F05 → F06 acceptance passed on disposable MySQL; authentic FoodMart F03 snapshot acceptance remains NOT RUN because source order grouping and approved inventory expiry/push-day/season evidence are unavailable. See [benchmark report](../testing/F05_FOODMART_SCALABILITY_BENCHMARK.md).

## 2026-11-15 — F03 Weight v2 (`W2_EXPIRY_SEASON_V1`) and F05 mining progress (branch, not merged)

- **F05 (V24):** `GET /api/mining/requests/{id}/progress` (Store Admin, Merchandiser, own Store) and `GET /api/system/mining/stores/{storeId}/requests/{requestId}/progress` (System Admin, `REQUESTS` read gate, audited). Merchandiser may submit `POST /api/mining/requests` for its own Store using the System Admin mining configuration (P1). Details in [F05 API](F05_MINING_API.md).
- **F03 (V25):** new formula `W = 1 + λ[α·U_expiry + β·M]`, rounded half-up to 2 decimals; FEFO expiry risk from batch push days and sales rate v(i) over N days; seasons with weights. Same paths, new bodies (P6). Policy `{lambdaMax}`; config `{alpha, beta, lambda, salesWindowDays}`; Store expiry window and product score PATCH → 410; 8 new season operations; product scores, matrix rows, expiry-push items and snapshot configuration have new shapes. Full list: [F03 W2 breaking changes](../frontend_handoff/F03_W2_BREAKING_CHANGES.md); contract: [F03 API](F03_UTILITY_API.md).
- **F02:** optional `pushDay` on batch create/PATCH/view; `expiryPushDays` deprecated and ignored (P5).
- **F06:** `EligibilityV2` (no `expiryPushDays`), push-day expiry alerts, one-time `inventoryChanged = true` for pre-W2 recommendations, ended-season warning in `explanation`, no automatic re-run.
- **Data:** V25 converts live Store configs and the λ policy with the owner rule of 2026-11-15 (evidence table `utility_weight_v2_conversion`); frozen JSON is never rewritten and is read by version-aware readers. Schema: [V24/V25 notes](../architecture/F03_W2_SCHEMA_V24_V25.md).
- OpenAPI regenerated from Springdoc ([openapi.json](openapi.json)); legacy stored shapes (`Evidence`, `FrozenConfiguration`, `RecEligibility`) are registered explicitly so every `oneOf` reference resolves.

## 2026-11-12 — F07 Layout Simulator and F08 Campaign/A-B workflow

- Added 20 Store-scoped operations for layout/policy/recommendation reads, layout preview/edit/READY, campaign create/read/decision/synchronous offline simulation, immutable report reads, publish/withdraw/activate/end/rollback, and the active-layout projection for F09.
- Added Flyway V23 for campaign, A/B layouts, immutable layout revisions, placements, report/layout-version pins, evaluation transaction membership, and lifecycle history. A is deterministic/read-only; B edits use expectedVersion; active-campaign changes serialize on the Store row.
- Simulation replays completed F03-eligible transactions outside the snapshot training IDs, stores the evaluation IDs/hash/assumptions/runner/timestamp and exact evaluated layout versions, and returns simulated metrics. Priority coverage is null pending an approved F03 formula; no progress percent or async simulation API was added.
- Publish alone does not affect the storefront. Activation changes the active-layout projection; end returns to default; rollback restores prior active history or default. Withdrawal clears the previous decision/selection.
- OpenAPI refreshed from Springdoc: 96 paths, 114 operations. Verification: `LayoutCampaignIntegrationTest` 8/8 passed in H2; MySQL deployment compatibility remains unverified.
- See [F07/F08 API](F07_F08_LAYOUT_CAMPAIGN_API.md), [frontend handoff](../frontend_handoff/F07_F08_HANDOFF.md), and [schema notes](../architecture/F07_F08_LAYOUT_CAMPAIGN_SCHEMA.md).
- Research alignment: baseline A now ranks by distinct snapshot transaction frequency (descending, product ID ascending on ties); simulation requests require `rangeStart` strictly after snapshot `rangeEnd` to preserve the temporal holdout.

## 2026-11-12 — F04 durable asynchronous CSV import and processing visibility

- Added `POST /api/transactions/imports/csv/async` (Store Admin, `202 Accepted`) with required store-scoped idempotency key and database-staged rows; existing synchronous `POST /api/transactions/imports/csv` remains unchanged.
- Added `GET /api/transactions/imports/{id}/progress` for store-scoped status, stage, measured row counts/percentage, timestamps, statistics and error summary.
- Added Flyway V22 for async lifecycle/idempotency metadata, worker lease fencing and persistent row outcomes. The worker starts with the app, resumes queued/expired-lease batches, and keeps DB raw-row evidence (no local file temp storage).
- Documented F05 request/run status polling. F03 preview/snapshot and F06 recommendation generation remain synchronous; no fabricated percentage or new job API was added.
- See [F04 API contract](F04_TRANSACTION_API.md) and [frontend handoff](../frontend_handoff/F04_HANDOFF.md).

## 2026-11-12 — Reconcile F01 sessions with dev 42b8a9c

- Preserved published V20 and AuthSessionService, its absolute/idle TTLs, bounded cleanup and existing logout response payloads. Removed the competing local session service/controller.
- Added V21 nullable BINARY(32) csrf_hash to auth_refresh_token. Existing V20 tokens are preserved but require sign-in again when refreshed; no historical binding is fabricated.
- Added refresh token/CSRF binding, same-family CSRF validation for logout, Origin/duplicate-cookie checks and JWT sid revocation/absolute/idle expiry validation.
- Invalid refresh 401 clears cookies; 403 does not rotate or clear valid cookies. Login/google/refresh explicitly public in OpenAPI; no new route added beyond dev's existing three session routes.
- Canonical settings stay TOKEN_TTL_SECONDS=3600, REFRESH_TOKEN_ABSOLUTE_TTL_SECONDS=2592000, REFRESH_TOKEN_IDLE_TTL_SECONDS=604800, REFRESH_COOKIE_SECURE=true. PASPM_SESSION_ALLOWED_ORIGINS is additive. Earlier local PASPM_SESSION_COOKIE_SECURE/REFRESH_TTL settings are not supported by the reconciled implementation.
- Evidence/status: [reconciliation report](../testing/reports/F01_SESSION_RECONCILIATION_2026-11-12.md).

## 2026-11-11 — F01 browser session compatibility (uncommitted working tree)

- Email/Google HTTP login now returns `csrfToken` and sets refresh + CSRF cookies.
- Added POST `/api/auth/refresh`, `/api/auth/logout`, `/api/auth/logout-all` with rotation/reuse detection, explicit CSRF/Origin checks, and persisted revocation.
- Added V20 auth session/hash tables; V1–V19 unchanged. Session access JWTs carry `sid`; version-based account invalidation remains active.
- Secure cookies default on; loopback HTTP development needs the explicit local setting. Existing Frontend implementation unchanged.
- Actual verification and limitations: [F01 session report](../testing/reports/F01_SESSION_VERIFICATION.md).

## 2026-11-02 — F05 Scheduler branch (`Khoi/feat/f05-scheduled-mining-option-b-completion`, not on `dev`)

- **Added** `GET /api/system/stores` (SYSTEM_ADMIN, `Page<StoreView{storeId,name}>`, decision D2). OpenAPI 88 → 89 operations.
- **Changed (D1)** System Admin `GET /api/system/mining/stores/{storeId}/snapshots`, `/requests`, `/requests/{requestId}`, `/requests/{requestId}/runs` are open by default; `GET …/runs/{runId}/patterns` is always 403 for System Admin. `paspm.mining.system-store-read.routes` now accepts only `SNAPSHOTS,REQUESTS,RUNS` (naming `PATTERNS` fails startup).
- **Changed (D3, D4)** schedule `lookbackDays` is optional, 7–365 (was required, 1–3660); omitted → 30 weekly / 90 monthly. `timeZone` must be the Store calendar zone `Asia/Ho_Chi_Minh`.
- **Changed (D10)** `PUT /api/system/mining/schedules/{id}` with `enabled=true` succeeds where `paspm.mining.schedule-dispatch-enabled=true`; default remains 503 (`Scheduled mining dispatch is not available`).
- **Added fields (D6, D7)** `OccurrenceView.failureMessage`, `OccurrenceView.skipReason`; new occurrence status `SKIPPED`.
- **Data (D9)** Flyway V18 (SKIPPED, skip_reason, failure_message) and V19 (role `SYSTEM_SCHEDULER` and its machine user, hidden from `/api/users` and `/api/roles`).
- Details: [F05 API](F05_MINING_API.md), [register](../decisions/PO_DECISION_REGISTER_F05_2026-11-01.md).

## 2026-11-02 — F03/F05 Core merged into `dev` (PR #11, `11973a0`)

- F05 administration is on `dev`: System Admin mining configuration (versioned), manual Store-targeted request, benchmark, durable lease/fencing dispatch, schedule administration (activation returns 503, dispatcher off by default), five System Admin Store-read routes gated by `paspm.mining.system-store-read.routes` (default none, decision D1). `POST /api/mining/requests` and `GET /api/mining/runs/{id}/benchmark` are forbidden for every role. Flyway V13–V17 added; V1–V12 unchanged.
- OpenAPI now has 88 operations (F05 23). F01 registration duplicate answer documented as 409; F04 role rows added to the RBAC matrix. No endpoint was added or removed by the documentation synchronisation itself.
- Details: [F05 API](F05_MINING_API.md), [RBAC matrix](F01_F02_RBAC_MATRIX.md), [Core release readiness](../reports/F03_F05_CORE_RELEASE_READINESS_2026-11-02.md).

## 2026-10-21 — Backend Retail Catalog access and current F03 Product Weight

- GET Product/Category list/detail now permits Store Admin and Merchandiser in their own Store. Product/Category mutations and batch/summary APIs remain StoreAdmin-only; SystemAdmin/customer remain denied.
- GET Product scores also permits Store Admin. Merchandiser-only PATCH retains manual S/M input and adds recalculated current E/W to its response. Added read-only expiryStatus/evidence/T, Store-local date/timezone, configVersion, lambdaValid/ready/warnings; nullable W explicitly represents incomplete current calculation. Existing routes and manual fields are preserved.
- Reused shared F03 calculators; no new migration, new endpoint, Frontend change, inventory mutation, historical snapshot rewrite or mining execution. Unknown score inputs/calculated fields are rejected explicitly.
- Java17 clean verify:232/232 PASS, including22 new H2/MySQL test executions and strengthened F03/F05 immutability regression. Real standalone MySQL HTTP checks32/32 PASS; interactive Swagger UI11/11 PASS. Actual runtime OpenAPI remains59 paths/73 operations.
- [Verification and actual evidence](../testing/reports/RETAIL_CATALOG_UTILITY_VERIFICATION.md), [F03 API](F03_UTILITY_API.md), [role matrix](F01_F02_RBAC_MATRIX.md).

## 2026-10-20 — F06 recommendation contract and frontend handoff

- Documented eight implemented Store-scoped operations: generation, list/detail, approve/reject, config GET/PUT and independent expiry-push GET. Merchandiser generates/reviews; Store Admin configures; both read.
- Added source-derived nested response types, nullability, exact-count support/confidence rules, frozen policy/provenance, deterministic run ranking, chronological history, optimistic review/configuration conflicts and current eligibility checks.
- Added React/TypeScript integration workflow with F01 authentication, role-specific screens, lossless numeric handling, current expiry boundaries and downstream APPROVED + readyForConsumption gate. Approval has no publishing, reservation, campaign, discount or stock side effect.
- Verified Java17 clean build:210 tests PASS (63 new F06 +147 regression), fresh/upgrade MySQL and27 Swagger UI cases. Exported actual runtime OpenAPI59 paths/73 operations. Kept F03 expiry Evidence separate from RecTransactionEvidence to preserve schema compatibility. See [verification](../testing/reports/F06_VERIFICATION.md).
- Contracts: [F06 API](F06_RECOMMENDATION_API.md), [frontend handoff](../frontend_handoff/F06_HANDOFF.md).

## 2026-10-20 — F05 P0 deployment fixes

- Corrected V7/F04 identifier quoting for MySQL8.4; V7 checksum changes from -1762009830 to -1490036030. Existing environments require controlled review/reconciliation; no automatic repair or baseline. See [recovery guide](../setup/FLYWAY_MYSQL_V7_RECOVERY.md).
- New mining admission preflight checks the same pinned SPMF2.67a JAR, independent Java25+ executable, real entrypoint and temporary storage. Both runtime paths now default empty; configure PASPM_MINING_SPMF_JAR and PASPM_MINING_JAVA_EXECUTABLE.
- Invalid dependency returns503 before creating work with actionable SPMF_* diagnostic prefixes in the existing error string. Historical reads, endpoints, DTO shapes, algorithms and numerical conversion are unchanged.
- Verified backend Java17 with real Java25 child, fresh MySQL8.4 V1–V9, persisted equal patterns, and147 tests. See [P0 report](../audits/F05_P0_DEPLOYMENT_FIX_REPORT.md) and [setup](../setup/F05_SPMF_RUNTIME_SETUP.md).

## 2026-10-19 — F05 High-Utility Mining P0

- Added eight Store-scoped operations: mining snapshot selection, asynchronous request creation/history/detail/runs, run detail/patterns/benchmark. Merchandiser creates; Merchandiser/StoreAdmin reads; SystemAdmin/EndCustomer denied.
- Added V9 using the existing MINING_REQUEST, MINING_RUN, HIGH_UTILITY_PATTERN, PATTERN_ITEM ERD entities; durable frozen inputs, idempotency, bounded worker, restart recovery and atomic normalized results.
- Integrated actual external SPMF2.67a HUI-Miner/EFIM with exact scale6/GCD conversion, shared threshold, resource limits and exact result comparison. Backend remains release17; this pinned JAR needs a Java25 child JVM.
- Exported final runtime OpenAPI (52 paths, 65 operations, 8 F05 operations); documented nullable run metrics/support and validated algorithm-array bounds. Added F05 API/F06/React handoff and real sanitized examples.
- Verified113 automated tests and23 Swagger UI cases; both algorithms produce8 equal patterns on the same96-unit fixture at minUtil30. Native MySQL V9 upgrade passed on isolated prepared baseline8. Fresh MySQL V1–V9 provisioning remains blocked by preexisting V7 unquoted row_number; original V7 unchanged.
- No Frontend/F03 scoring/F04 ingestion/F06 recommendation/P1 scheduling implementation changed.

## 2026-10-19 — Final Weight Business Rules v1.2 (breaking scoring semantics)

- Product POST/PUT accepts optional strict nonnegative integer expiryPushDays (omitted/null→0); Product responses expose it. Store Admin owns the field.
- New E is binary using the earliest future-expiry eligible INVENTORY_BATCH and Product threshold only. No Store fallback, linear scoring or quantity average.
- Store expiry-window PUT remains deprecated for compatibility; its saved value has no scoring effect.
- Preview/matrix add expiryEvidence; new snapshot configuration freezes timezone/scoring version; snapshot warnings are persisted/read. Historical rows, scores, hashes and JSON remain unchanged.
- Added GET /api/utility/expiry-push-batches for Store Admin/Merchandiser, Store-scoped, independent of Mining.
- F02 summary excludes expiry today (expired uses <=today); frontend should use the new boundary.
- Added Flyway V8 (Product threshold/check, nullable matrix evidence and snapshot warnings). F04 import/historical prices are unchanged; F05/F06 engines remain outside this change.
- Numerical fixtures: T7→E1/W1.435/17220; T3 or0→E0/W1.335/16020. See the v1.2 verification report for executed checks; prior sections below are historical release records.

## 2026-10-19 — F04 transaction data pipeline

- Added authenticated Store-scoped CSV import, import batch/error reads, and transaction list/detail APIs.
- CSV upload is `STORE_ADMIN` only; `STORE_ADMIN` and `MERCHANDISER` can read imports and transactions. Store scope is always derived from the F01 identity.
- Added response schemas for import counters, validation errors, historical transaction lines and F03 eligibility.
- Exported the running application's OpenAPI 3.1.0 document after Flyway V7 startup; six F04 routes are present in `openapi.json`.
- CSV processing is synchronous, bounded, idempotent by Store/source/order, and does not mutate inventory. Excel and external POS API synchronization remain deferred.
- Swagger UI was opened and the transaction-list `Try it out` request returned the expected `401` without a token. Authenticated import was not run because this isolated H2 environment had no Store Admin credential or matching product fixture; controller behavior is covered by MockMvc integration tests.

## 2026-10-19 — F03 weight example and snapshot verification alignment

- Clarified the existing Preview API contract and React handoff with the exact T=30 and T=10 reference calculations, including frozen historical base utility.
- Added deterministic test cases for both reference calculations, direct System Admin policy GET coverage, and old/new snapshot values after score/T/policy updates.
- Read the seven-page PASPM Weight Report and documented its unresolved production decisions and the synthetic-data boundary.
- No route, DTO, authorization, migration or runtime behavior changed. New verification ran through Maven/MockMvc; it does not claim a new interactive Swagger UI run.

## 2026-10-18 — F01 authenticated password change

- Added `POST /api/auth/password/change` for an authenticated user to verify their current password and change only their own password.
- Reuses BCrypt policy, row locking and the existing `token_version`; all existing access tokens are revoked and no replacement token is returned.
- Kept the public `PASSWORD_RESET` OTP endpoints separate and unchanged.
- Updated the F01 API contract, RBAC matrix, frontend handoff and README. Runtime OpenAPI export is maintained in `openapi.json`.

## 2026-10-17 — F03 contract and Frontend handoff verification

- Expanded `F03_UTILITY_API.md` with field-level request/response contracts, implemented routes, source-derived role rules, validations, utility/expiry math, snapshot persistence and F04/F05 dependency gaps.
- Expanded the React handoff with screen-to-route mapping, TypeScript types, form/error behavior, setup and mining handoff details; added synthetic JSON examples for implemented endpoints.
- Extended the existing shared RBAC matrix with F03 routes instead of creating a duplicate matrix.
- Compared all 11 F03 controller operations with the existing runtime-generated OpenAPI 3.1.0 export and source DTOs. The export already included all routes, so it was validated and preserved rather than replaced with a new or partial specification.
- Recorded that MockMvc tests exercise F03 runtime routes, while interactive Swagger UI “Try it out” was NOT RUN in this documentation task.
- Recorded implementation gaps: no default F04 validated transaction provider (Preview/Snapshot return 503), no snapshot-history list route, no F05 `MINING_REQUEST` FK/export, and OpenAPI response-nullability/role metadata gaps.

No Backend API behavior, source code, or database migration was changed as part of this documentation verification.

## 2026-10-17 — F03 Utility API contract

Published the implemented F03 contract and runtime OpenAPI export in `docs/api/openapi.json`.

- Added versioned global lambda policy GET/PUT for `SYSTEM_ADMIN`.
- Added Store config GET; Merchandiser weight/lambda PUT; Store Admin integer expiry-window PUT.
- Added per-Product stock/seasonal priority score GET/PATCH for `MERCHANDISER`.
- Added utility preview, immutable snapshot create/read, and paginated snapshot matrix read for `MERCHANDISER`.
- Confirmed Store scope comes from authenticated F01 identity. Cross-Store record access returns 404.
- Confirmed expiry T is a positive JSON integer; quoted numbers and fractions are invalid.
- Confirmed enabled coefficients must sum exactly to 1, and lambda is checked against the current versioned system bounds.
- Snapshot contract freezes analysis date/configuration and reports unavailable production F04 source with 503 until that dependency is implemented.

No endpoint contract changes were made as part of this documentation export; this entry records the implemented F03 API surface for Frontend integration. Existing F01/F02 contracts were not changed by the handoff documents.

## 2026-10-17 — F01/F02 API handoff documentation (documentation only)

- Added source- and runtime-verified F01 auth/user contract and F02 category/product/inventory contract.
- Added role matrix, React handoffs and synthetic JSON examples.
- No Backend API behavior, schema or migration changed in this documentation task.
- Explicitly documented missing logout/refresh/password-change flows, F02 Store Admin-only permissions, lack of CORS configuration, and inventory summary/Product-status behavior.
- OpenAPI remains the full shared runtime export; no endpoints were fabricated.

### Contract metadata and integration gaps

- OpenAPI `info.version`: `0.1.0`; F01/F02 handoff checked against the 2026-10-17 runtime export.
- Missing F01 endpoints: logout, refresh and self-profile editing. Authenticated password change and OTP reset are implemented in source; Google operations are conditional on external Google/SMTP configuration.
- Missing F02 endpoints: deletion and stock adjustment/movement history. No cross-origin CORS mapping is present in current Backend source.
- OpenAPI does not mark nullable `UserView.name`, `UserView.storeId`, `ProductView.category`, or `BatchView.expiryDate`; handoff types document actual null behavior.

## 2026-10-26 — F04 CSV staging validation correction

No endpoint, DTO, authorization or idempotency-key change. Invalid overlong order IDs use NULL in the staging lookup projection while raw row evidence remains exact; unrelated valid orders return the existing 201 summary contract. See [F04 improvement report](../features/F04/F04_IMPROVEMENT_REPORT.md). F04 is file-based CSV/Excel scope; external API/POS ingestion is excluded.

## 2026-10-26 — F04 Excel import (stacked on CSV/V12 correction)

Added `POST /api/transactions/imports/excel`, StoreAdmin multipart `file`, 201 ImportSummary. Reuses all CSV validation, history/error reads, transaction atomicity and CSV_UPLOAD idempotency; no historical label changes. Accepts one nonempty worksheet, seven ordered headers and text IDs/SKU/offset timestamp. [Approved contract and templates](../features/F04/F04_EXCEL_FORMAT_CONTRACT.md). Runtime OpenAPI now includes the actual new route. Shared-money bounds reject hostile exponent expansion before setScale while preserving valid DECIMAL(12,2) values.

## Phase 3 priority layout candidate

Adds capacity policy GET/PUT, editable operational and Analysis campaign creation, and layout priority suggestions. Campaign and layout responses expose the source and frozen placement evidence. A new offline report version compares actual saved A/B sizes. Legacy campaign creation and historical replay stay available. The updated OpenAPI lists 145 paths and 181 HTTP operations.

## 2026-12-08 — Layout sections and pickup payment

- LayoutView adds grouped sections for both layouts.
- Store Admin can complete an unpaid pickup order and settle held FIFO inventory atomically. New bank transfer attempts return 503.

## F12 SePay · 2026-12-25

Default PAY_AT_PICKUP. Optional SEPAY_TRANSFER requires an enabled, allowlisted Store and a signed webhook. Only Store Admin progresses orders. An unpaid transfer cannot enter PREPARING. Verified payment consumes FEFO once and sets PAID / CONFIRMED. Store Admin completion creates one F04 sale. Pickup retains settlement at completion. Provider E2E NOT RUN.

## Notifications · 2026-12-26

Four personal inbox endpoints and 19 event types added. See [API contract](NOTIFICATIONS_API.md).

### English notifications · 2026-12-28

GET and PATCH return English notification text. Legacy messages are rendered on read without rewriting stored rows or changing event types.

## 2026-12-30 — Automatic suggestions

F07/F08 no longer expose campaign switches or PUT /api/campaigns/{id}/personalisation (404). Both V47 columns are true on creation. F09 offers both sections and accepts their signed events whenever the selected layout is READY on an ACTIVE campaign, regardless of flags or industry. Q6, Q7, ranking, limits, the ELECTRONICS and OTHER level 2 exclusion and history isolation remain in force. This amends DEC-20261229-01.

Discard paspm.suggestions.off. There is no switch or manual history action. Sign-out clears views. When Web Storage is blocked, guests can still browse and request suggestions with an empty viewed list. Sign-in, session recovery and logout retain their existing behaviour. Hide empty or failed sections.

F11 returns suggestionBreakdown when active, previously enabled or backed by at least one suggestion event. Otherwise omit it and show “Not available”. Keep these two lines separate from the four existing interaction totals.

## 2026-12-30 — Retire the stock shelf

DEC-20261230-03 withdraws DEC-20261228-18 and the Layout A stock list in DEC-20261228-17. Keep the public industry, existing F03 stock priority, W, snapshots, F06 recommendation rules and explanations. BUNDLE, CROSS_SELL and FBT still require two distinct products. The Merchandiser creates a discount on a PROMOTION placement. The Store Admin activates the campaign. No automatic discount.

Current priority suggestions use PRIORITY_SECTIONS_V3. COMBINED means Expiry and Seasonal. There is no stock array. Reject new STOCK_ONLY campaigns and any submitted STOCK placement with 400. The seven-section capacity policy ignores the saved STOCK key and rejects it on update. V46 checks and old rows remain. Read historical modes and evidence as stored. A legacy STOCK_ONLY layout has no current priority list.

Show existing STOCK placements to staff as “Stock Priority (no longer used)”. Allow only removal when editing a DRAFT. Remove all of them before saving. Affected layouts cannot become ready, be simulated, published, activated or restored by rollback (409). An active campaign continues serving all other sections. Public home omits STOCK entirely.
