# ROC-20261130-001 — F02 product image upload

| Field | Value |
|---|---|
| Date / timezone | 2026-11-30 / Asia/Ho_Chi_Minh |
| Agent | Codex |
| Type | Implementation |
| Features | F02 product images, F09 product display |
| Branch / base | `Khoi/feat/f02-product-image-upload` from `0581b24` |
| Execution status | COMPLETED |
| Release status | UNRELEASED |
| Daily summary | [2026-11-30](README.md) |

## 1. Scope

[DEC-20261130-01](../../decisions/2026-11-30/DEC-20261130-01-f02-product-image-upload.md) applies the existing Store branding storage and validation to F02 product images.

## 2. Changes

- Added [ProductImageController](../../../src/main/java/vn/edu/fpt/paspm/catalog/product/ProductImageController.java) and [ProductImageService](../../../src/main/java/vn/edu/fpt/paspm/catalog/product/ProductImageService.java). The existing MediaStorage validates storage filenames and generates an independent UUID for every upload. Shared validation checks PNG/JPEG bytes and dimensions. The default 2 MiB limit is overridden with `PASPM_PRODUCT_IMAGE_MAX_BYTES`.
- The existing `product.image_url` from V29 holds the active URL. A Store-scoped product row lock serializes attachment updates. Old managed files are removed after commit, and a failed transaction removes the new file. Flyway is unchanged. Local remote-tracking refs showed dev through V31 with V32 and V33 present on other branches.
- POST and DELETE return the existing ProductView. Store Admin writes are scoped to the caller's Store and use the existing inactive-Store guard. Anonymous GET reads only the current file of a non-deleted product in an active Store. Existing product reads and F09 visibility rules are preserved.
- Editing a product can echo its exact current uploaded URL to retain the file. An absolute HTTP(S) URL or a null image replaces the uploaded reference. F09 returns the same imageUrl field.
- Updated the [F02 API contract](../../api/F02_PRODUCT_INVENTORY_API.md), [F02 handoff](../../frontend_handoff/F02_HANDOFF.md), [F09 API contract](../../api/F09_STOREFRONT_API.md) and [API changelog](../../api/API_CHANGELOG.md). The runtime [OpenAPI export](../../api/openapi.json) grows from 118 paths / 147 operations to 120 / 150.
- Generated [black-box cases](../../testing/blackbox/TEST_CASES.md) TC-F02-038 through TC-F02-043 and traced them to FR-02.6. All 252 existing cases and IDs were retained. The pack now contains 258 cases.

## 3. Verification

| Check | Actual result |
|---|---|
| Test-first run | RED. The new upload case returned 404 where it expected 200 before implementation. |
| Focused tests and OpenAPI hook, Temurin 17.0.21.1 | 28 PASS, 0 failures, 0 errors, 0 skipped. Includes six [product image tests](../../../src/test/java/vn/edu/fpt/paspm/catalog/product/ProductImageHttpTest.java), Store branding regressions, soft delete, local MediaStorage and the runtime OpenAPI export. |
| CI backend group locally, Temurin 17.0.21.1 | `./mvnw -o -B clean verify -Dtest="$(python3 .github/scripts/test-groups.py backend)"` succeeded. 511 PASS, 0 failures, 0 errors, 0 skipped. |
| Runtime OpenAPI vs committed candidate | JSON structures are identical. The upload schema requires a binary `file` part. |
| Hosted CI, MySQL-only integration group and live black-box pack execution | NOT RUN in this session. |

## 4. Delivery

Local branch only. The product image changes are backend-only.
