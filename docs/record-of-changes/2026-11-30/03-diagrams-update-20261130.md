# ROC-20261130-003 — UML and ERD diagrams brought in line with `dev` (V31, product images, cold-start highlights)

| Field | Value |
|---|---|
| Date / timezone | 2026-11-30 / Asia/Ho_Chi_Minh |
| Agent | Claude Code (Claude Sonnet 5.5), requested by Nguyễn Minh Khôi |
| Type | Documentation (diagrams) |
| Branch / base | `Khoi/docs/diagrams-update-20261130` / `origin/dev` @ `441ee11`, merged with `origin/dev` @ `6c21641` (promotions V32/V33, F12 checkout V34) |
| Execution status | COMPLETED (Screen Flow and the import-guidance use case were drawn after FE PR #27 and #28 were merged; FE `dev` @ `b58ce99`) |
| Release | UNRELEASED |
| Daily index | [2026-11-30](README.md) |

## Scope
Only the `.drawio` files were edited (XML), with the page names, numbering, styles and layout kept; nothing else of the archived Mermaid pack changed. ERD file renamed `PASPM_ERD_V1_V30.drawio` → `PASPM_ERD_V1_V34.drawio` (every link updated). Code evidence per change is in the table.

## ERD (12 pages, was 9)
| Page | Change | Evidence |
|---|---|---|
| Logical ERD | Title V1–V31; new zone **Storefront Cart & Events (F10, V31)** with `shopping_cart`, `shopping_cart_item`, `storefront_event` and their 9 foreign-key relationships; note on product image upload; the last leg of `utility_snapshot → store` moved so it does not cross the new zone | `V31__f10_bundle_cart_and_events.sql`; schema compared with a fresh Flyway V1–V31 migration on MySQL 8.4 (all 45 existing tables and their columns matched; only the 3 V31 tables were missing) |
| Conceptual ERD | Title V1–V31; Cart/CartItem no longer "planned"; new `StorefrontEvent` and relationships Cart→User, Event→Cart, Store, Campaign, Layout, LayoutRevision | V31 foreign keys |
| Catalog & Inventory | Note: an upload reuses `image_url` (relative URL), bytes in MediaStorage, no new column | `ProductImageService.replace`, `ProductRepository.updateImage`, DEC-20261130-01 |
| Logical ERD (V32–V33) | New zone **Promotions & Bundle Groups** with `campaign_promotion`, `shopping_cart_bundle_group`, `shopping_cart_bundle_component` and 13 relationships; title V1–V33; note that `layout_placement.zone` also allows PROMOTION | `V32__f07_f08_campaign_promotions.sql`, `V33__f10_bundle_cart_promotion_groups.sql` |
| Logical ERD (V34) | New zone **Checkout & Payments** with the 12 tables of V34 (`store_payment_account`, `checkout_quote`, `checkout_quote_item`, `customer_order`, `customer_order_item`, `customer_order_status_history`, `inventory_reservation`, `inventory_reservation_batch`, `payment_attempt`, `sepay_webhook_event`, `payment_reconciliation`, `manual_refund`) and the relationships between them; foreign keys to other domains are marked with an arrow after the column; title V1–V34 | `V34__f12_checkout_orders_sepay.sql` (tables, keys, UNIQUE (batch_id, product_id) on `inventory_batch`, dropped unique index on `transaction_item`) |
| Conceptual ERD (V34) | New entities CheckoutQuote, CustomerOrder, InventoryReservation, PaymentAttempt, SepayWebhookEvent, ManualRefund | same migration |
| **Checkout & Payments** (new) | The 12 V34 tables, relationships, note on the F12 flow | same migration; ROC-20261130-004 |
| Conceptual ERD (V32–V33) | New entities CampaignPromotion, CartBundleGroup, CartBundleComponent with their relationships | same migrations |
| Layout & Campaign | Note on the PROMOTION zone | `V32__…sql` (`ck_placement_zone`) |
| **Promotions & Bundle Groups** (new) | The three V32/V33 tables with the referenced tables as PK stubs, notes on the frozen price columns and bundle groups | same migrations |
| **Storefront Cart & Events** (new) | The three V31 tables with the referenced tables as PK stubs, UNIQUE/CHECK notes | `V31__…sql`; `CartRepository.recordChange` |

## UML (44 pages, was 42)
| Page | Change | Evidence |
|---|---|---|
| Use Case | UC36 Upload / Remove Product Image (Store Admin, «extend» UC17); UC37 View Rule-Based Highlights («extend» UC26 when no campaign is active); "planned" removed from UC29 (cart) and UC24 (dashboard) | `ProductImageController` (`@PreAuthorize STORE_ADMIN`); `StorefrontService.fallbackHome`, DEC-20261130-02; `CartController`; `DashboardController` |
| AD01 | Cold-start branch: no eligible transactions → storefront still shows highlights (AD08), import first (AD02), then rerun; AD08 node mentions the cart | `UtilitySnapshotService` ("No eligible transaction items in the selected range", 400); `StorefrontService.fallbackHome` |
| AD08 | Rebuilt: decision "ACTIVE campaign with a selected layout?" → selected layout placements (bundleKey only on Layout B, highlights = []) vs DEFAULT_CATALOG + PUSH_PRIORITY / SEASONAL / NEW_ARRIVALS (≤ 8, empty omitted); sign-in, versioned add, storefront event, full `/cart` page; "planned" removed | `StorefrontService.home/activeHome/fallbackHome`; `CartService.add/addBundle`; `CartController` (If-Match); `StorefrontRepository.highlightProducts` |
| R2-08.08 Sequence AD08 | Rebuilt with the real participants (StorefrontController, StorefrontService, StorefrontRepository, CartService, CartRepository); alt campaign vs fallback, loop over highlight keys, opt add-to-cart with version alt; activation bars | same classes; `CartService.checkVersion` (409 `CART_VERSION_CONFLICT`) |
| R2-07.08 Class AD08 | Rebuilt: `HomeView.highlights : List<Highlight>`, Highlight, HomeZone, HomePlacement, ProductCard, CartController, CartService, CartRepository, CartView, CartLineView; the invented ActiveLayoutRepository / BundleOfferService / HomepageView removed | `StorefrontContracts`, `CartContracts` |
| Use Case (second pass) | UC38 Guide a Store without Transaction Data to Import: association with Store Admin and Merchandiser, «extend» UC31 (no eligible transaction items) and UC24 (empty dashboard); note that only the Store Admin gets the Import transactions button, which opens UC21. Store panel and system boundary enlarged to hold it | FE `src/features/guidance/NoTransactionDataPanel.tsx:38` (panel), `:39,43` (`canImport` = Store Admin), `noTransactionData.ts:6` (text); BE `UtilitySnapshotService` 400 message |
| R2-03 Screen Flow | Edit-product and inventory nodes show the image editor; Product Weights `/f03/product-weights` (image read-only); the Expiry Window node replaced by "Retired URLs" with a dashed redirect to the role's landing page; new Customer Home, Product and Cart (`/cart`) nodes; "Back to sign in" and "Back to home" edges from Register, Activate and Forgot Password; Merchandising workspaces node (F05/F06/F07-F08/F11) → import guidance panel → Import Transactions (Store Admin only) | FE: `store/components/ProductImageEditor.tsx:7`, `EditProductView.tsx:57`, `ProductInventoryView.tsx:143`, `f03/components/MerchantProductScores.tsx:42`; `utils/navigationRouter.ts:33` (`f03-product-scores` → `/f03/product-weights`), `:80,97` (`isRetiredF03Path`), `App.tsx:111` (redirect to `defaultScreen`); `navigationRouter.ts:16,17` (`/customer-home`, `/cart`), `authService.ts:102` (End-Customer `defaultScreen`); `auth/components/AuthFormFeedback.tsx:34` with `RegisterView.tsx:550`, `ActivateView.tsx:532`, `ForgotPasswordView.tsx:235`; `customer/components/CustomerHomeView.tsx:90` and `CustomerStorefrontView.tsx:175` (highlights); guidance used in `f03/components/F03Shared.tsx:33`, `UtilityMatrixTable.tsx:31`, `f05/components/SnapshotPicker.tsx:80`, `MiningHistoryView.tsx:71`, `f06/components/F06RankedSource.tsx:25`, `f07f08/components/F07F08WorkspaceView.tsx:201,205`, `f11/F11Dashboard.tsx:61` |
| **R2-08.10 Sequence Product Image** (new) | Upload/replace, remove, anonymous public read; opt/alt fragments; activation bars | `ProductImageController`, `ProductImageService`, `ImageUploadSupport.validate`, `MediaStorage` |
| **R2-07.10 Class Product Image** (new) | Product (table and view), ProductImageController/Service, MediaStorage ← LocalMediaStorage, ImageUploadSupport, ProductImageUploadLimit, ProductRepository, StoredMedia | same sources |

## Notes
- The promotions of PR #57 (UML: use cases, AD06/AD08 offers and discounts, sequences) are **not** drawn in the UML pack: only their schema is in the ERD. The UML pages need a separate update with the F07/F08 and F10 owners.
- The Merchandising workspaces node is joined to the Store Admin node only; the Merchandiser has the same screens (`authService.ts` `allowedScreens`), which the node label states. A second edge was left out because every route crossed other nodes.
- The Merchandiser branch of the Screen Flow still shows the older mock routes (`/merchandiser/...`) that this change did not touch; `ROLE_PERMISSIONS` gives the Merchandiser `defaultScreen: 'merchandiser-recommendations'` (`authService.ts`), which differs from DEC-20261126-03 (`/f03/configuration`). Reported, not changed.

## Verification
- Both `.drawio` files parse as XML; page counts equal the README (UML 44, ERD 12); no duplicate ids or dangling edge ends; the other pages are byte-identical to `origin/dev` (checked by comparing every page).
- Each changed or new page was exported to PNG with the draw.io CLI 29.6.1 (`docs/diagrams/rendered-20261130/`); before/after images are kept outside the repository.
- NOT RUN: opening in the draw.io GUI by hand; CI beyond the PR checks.

## Files
`docs/diagrams/PASPM_Unified_UML2_Editable.drawio`, `docs/diagrams/PASPM_ERD_V1_V34.drawio` (renamed), `docs/diagrams/rendered-20261130/*.png`, `docs/diagrams/README.md`, `docs/diagrams/mermaid/README.md`, `docs/product/ARCHITECTURE_SDD.md`, this record, the day README and the index.
