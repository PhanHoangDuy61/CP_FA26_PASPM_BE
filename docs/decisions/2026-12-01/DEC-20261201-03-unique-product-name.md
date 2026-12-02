# DEC-20261201-03 — Unique normalized Product names per Store

| Field | Value |
|---|---|
| Date | 2026-12-01 (Asia/Bangkok) |
| Source | Explicit Product Owner approval in this session |
| Status | OWNER_DECISION; implementation on `Duy/feat/unique-product-name` |
| Related | F02 Product create/update, soft delete, API error contract, V37 |

## Decision

1. A Product name is unique among non-deleted Products within the authenticated Store. Different Stores may use the same name. An INACTIVE Product still reserves its name; a soft-deleted Product releases it.
2. Compare names after Unicode NFC normalization, collapsing and trimming Unicode whitespace, then lowercasing with `Locale.ROOT`; normalize the result to NFC again. Accents and punctuation remain significant.
3. An exact normalized duplicate returns HTTP 409 `PRODUCT_NAME_ALREADY_EXISTS`. `confirmSimilarName` cannot override this conflict.
4. The existing confirmation flow remains for non-exact near matches: a one-character edit when both normalized names have at least four characters returns HTTP 409 `PRODUCT_NAME_CONFIRMATION_REQUIRED` until confirmed.
5. Product ID and SKU remain the stable identifiers. The submitted/displayed name is not rewritten; only the comparison key is normalized.
6. Existing live Products are backfilled in migration V37. If the normalized key reveals existing duplicates, migration stops before schema changes and reports Store/Product IDs for owner-directed resolution; it must not rename or delete Products automatically.

## Consequences

- Create and update validate the exact normalized name, while a Store row lock serializes name writes. A database unique index on `(store_id, name_key)` provides the final integrity guard; the key is set to NULL on soft delete.
- API request and response shapes do not change. API clients must distinguish the hard duplicate conflict from the confirmable near-match warning.
- Normalization is persisted as a versioned V1 rule. Changing it later requires a new migration and collision review.
