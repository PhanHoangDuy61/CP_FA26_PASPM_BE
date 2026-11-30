# ROC-20261130-003 — UML and ERD diagrams brought in line with `dev` (V31, product images, cold-start highlights)

| Field | Value |
|---|---|
| Date / timezone | 2026-11-30 / Asia/Ho_Chi_Minh |
| Agent | Claude Code (Claude Sonnet 5.5), requested by Nguyễn Minh Khôi |
| Type | Documentation (diagrams) |
| Branch / base | `Khoi/docs/diagrams-update-20261130` / `origin/dev` @ `441ee11` |
| Execution status | PARTIAL: the Screen Flow page (R2-03) and the "import guidance" use case wait for the two FE branches (`Khoi/fix/fe-blackbox-defects`, `Khoi/feat/cold-start-storefront-and-guidance`) to be merged into FE `dev` |
| Release | UNRELEASED |
| Daily index | [2026-11-30](README.md) |

## Scope
Only the `.drawio` files were edited (XML), with the page names, numbering, styles and layout kept; nothing else of the archived Mermaid pack changed. ERD file renamed `PASPM_ERD_V1_V30.drawio` → `PASPM_ERD_V1_V31.drawio` (every link updated). Code evidence per change is in the table.

## ERD (10 pages, was 9)
| Page | Change | Evidence |
|---|---|---|
| Logical ERD | Title V1–V31; new zone **Storefront Cart & Events (F10, V31)** with `shopping_cart`, `shopping_cart_item`, `storefront_event` and their 9 foreign-key relationships; note on product image upload; the last leg of `utility_snapshot → store` moved so it does not cross the new zone | `V31__f10_bundle_cart_and_events.sql`; schema compared with a fresh Flyway V1–V31 migration on MySQL 8.4 (all 45 existing tables and their columns matched; only the 3 V31 tables were missing) |
| Conceptual ERD | Title V1–V31; Cart/CartItem no longer "planned"; new `StorefrontEvent` and relationships Cart→User, Event→Cart, Store, Campaign, Layout, LayoutRevision | V31 foreign keys |
| Catalog & Inventory | Note: an upload reuses `image_url` (relative URL), bytes in MediaStorage, no new column | `ProductImageService.replace`, `ProductRepository.updateImage`, DEC-20261130-01 |
| **Storefront Cart & Events** (new) | The three V31 tables with the referenced tables as PK stubs, UNIQUE/CHECK notes | `V31__…sql`; `CartRepository.recordChange` |

## UML (44 pages, was 42)
| Page | Change | Evidence |
|---|---|---|
| Use Case | UC36 Upload / Remove Product Image (Store Admin, «extend» UC17); UC37 View Rule-Based Highlights («extend» UC26 when no campaign is active); "planned" removed from UC29 (cart) and UC24 (dashboard) | `ProductImageController` (`@PreAuthorize STORE_ADMIN`); `StorefrontService.fallbackHome`, DEC-20261130-02; `CartController`; `DashboardController` |
| AD01 | Cold-start branch: no eligible transactions → storefront still shows highlights (AD08), import first (AD02), then rerun; AD08 node mentions the cart | `UtilitySnapshotService` ("No eligible transaction items in the selected range", 400); `StorefrontService.fallbackHome` |
| AD08 | Rebuilt: decision "ACTIVE campaign with a selected layout?" → selected layout placements (bundleKey only on Layout B, highlights = []) vs DEFAULT_CATALOG + PUSH_PRIORITY / SEASONAL / NEW_ARRIVALS (≤ 8, empty omitted); sign-in, versioned add, storefront event, full `/cart` page; "planned" removed | `StorefrontService.home/activeHome/fallbackHome`; `CartService.add/addBundle`; `CartController` (If-Match); `StorefrontRepository.highlightProducts` |
| R2-08.08 Sequence AD08 | Rebuilt with the real participants (StorefrontController, StorefrontService, StorefrontRepository, CartService, CartRepository); alt campaign vs fallback, loop over highlight keys, opt add-to-cart with version alt; activation bars | same classes; `CartService.checkVersion` (409 `CART_VERSION_CONFLICT`) |
| R2-07.08 Class AD08 | Rebuilt: `HomeView.highlights : List<Highlight>`, Highlight, HomeZone, HomePlacement, ProductCard, CartController, CartService, CartRepository, CartView, CartLineView; the invented ActiveLayoutRepository / BundleOfferService / HomepageView removed | `StorefrontContracts`, `CartContracts` |
| **R2-08.10 Sequence Product Image** (new) | Upload/replace, remove, anonymous public read; opt/alt fragments; activation bars | `ProductImageController`, `ProductImageService`, `ImageUploadSupport.validate`, `MediaStorage` |
| **R2-07.10 Class Product Image** (new) | Product (table and view), ProductImageController/Service, MediaStorage ← LocalMediaStorage, ImageUploadSupport, ProductImageUploadLimit, ProductRepository, StoredMedia | same sources |

## Pending (waits for FE `dev`)
R2-03 Screen Flow (product image editor, `/cart`, `/f03/product-weights` and the redirect of `/f03/expiry-window` and `/f03/product-scores`, homepage sections, auth "Back to sign in" / "Back to home", empty-state import guidance) and the use case for the import guidance. On 2026-11-30 FE `origin/dev` was at `505c60d`; `Khoi/fix/fe-blackbox-defects` was not merged and `Khoi/feat/cold-start-storefront-and-guidance` was not pushed.

## Verification
- Both `.drawio` files parse as XML; page counts equal the README (UML 44, ERD 10); no duplicate ids or dangling edge ends; the other pages are byte-identical to `origin/dev` (checked by comparing every page).
- Each changed or new page was exported to PNG with the draw.io CLI 29.6.1 (`docs/diagrams/rendered-20261130/`); before/after images are kept outside the repository.
- NOT RUN: opening in the draw.io GUI by hand; CI beyond the PR checks.

## Files
`docs/diagrams/PASPM_Unified_UML2_Editable.drawio`, `docs/diagrams/PASPM_ERD_V1_V31.drawio` (renamed), `docs/diagrams/rendered-20261130/*.png`, `docs/diagrams/README.md`, `docs/diagrams/mermaid/README.md`, `docs/product/ARCHITECTURE_SDD.md`, this record, the day README and the index.
