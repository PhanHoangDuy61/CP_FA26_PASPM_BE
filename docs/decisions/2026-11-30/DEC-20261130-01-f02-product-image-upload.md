# DEC-20261130-01 — F02 product image upload

- Status: APPROVED
- Date: 2026-11-30, Asia/Ho_Chi_Minh
- Owner: Product Owner

## Decision

A Store Admin can POST a multipart `file` or DELETE the image at `/api/products/{id}/image` for a live product in their own active Store. Both return 200 ProductView. DELETE clears either a managed image or an external URL; it is safe to repeat. Cross-Store, unknown and soft-deleted products return 404. Inactive Store users receive 403 `STORE_INACTIVE`. Existing Merchandiser product reads are unchanged.

Use the [Store branding design](../2026-11-23/DEC-20261123-01-store-management.md#5-store-branding-images-icon-banner): shared MediaStorage under `PASPM_MEDIA_ROOT`, generated UUID filenames, byte signature plus ImageIO decoding, PNG/JPEG only and at most 4000×4000 px. Default limit is 2 MiB, overridden by `PASPM_PRODUCT_IMAGE_MAX_BYTES`. Invalid or oversized files return HTTP 400. Clean up the old file after commit and the new file on rollback.

Anonymous GET `/api/public/products/{productId}/images/{fileName}` serves only the current file for a non-deleted product in an ACTIVE Store. Missing or stale files return 404. Preserve the Store media cache and nosniff headers.

## Persistence and compatibility

Store the server-generated relative public URL in the existing V29 `product.image_url` column. The validated path identifies a server-owned file under `products/{productId}` in MediaStorage. No migration. Existing absolute HTTP(S) URLs remain valid. Full PUT with an absolute URL or null/omission replaces or clears the managed file after commit. Echoing only the product's own current managed URL allows the existing full-update workflow to preserve it. Soft-delete keeps the row and historical references while retiring its uploaded file.
