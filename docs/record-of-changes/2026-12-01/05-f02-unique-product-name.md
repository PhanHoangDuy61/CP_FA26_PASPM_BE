# ROC-20261201-005 — F02 unique Product name

| Field | Value |
|---|---|
| Record ID | ROC-20261201-005 |
| Date / timezone | 2026-12-01 / Asia/Bangkok |
| Agent | Codex |
| Type | Implementation / Database / Documentation |
| Features | F02 |
| Branch / base HEAD | `Duy/feat/unique-product-name` / `12161f1` (`origin/dev`) |
| Execution status | PARTIAL |
| Release status | UNRELEASED |
| Daily summary | [README](README.md) |

## 1. Request and scope

Implement the accepted proposal to make Product names unique within each Store. Keep the current near-name confirmation flow. Delivery was subsequently authorized: commit, push and merge through PR #68.

## 2. Change details

### Added

- F02 Product name key V1: Unicode NFC, collapse and trim Unicode whitespace, lowercase with `Locale.ROOT`, then NFC. Accents and punctuation remain significant.
- Exact normalized duplicates among non-deleted products in the same Store return `409 PRODUCT_NAME_ALREADY_EXISTS`. `confirmSimilarName` cannot override this conflict.
- Flyway V37 preflights live data, reports colliding Store/Product IDs and stops before schema changes if existing duplicates need manual resolution. It adds `name_key`, backfills non-deleted Products, and adds unique `(store_id, name_key)`.

### Changed

- Create, update and delete serialize name writes on the Store row. Inactive Products reserve their names; soft delete clears the key and releases the name.
- Near-name confirmation remains for non-exact matches. Product display name, ID, SKU and API payload shapes are unchanged.
- Persistence maps a unique-index race to the same exact-duplicate API error.

### Documentation

- Updated F02 API contract, OpenAPI, frontend handoff, feature references, SRS, glossary, BRD, architecture notes and API changelog.
- Added [DEC-20261201-03](../../decisions/2026-12-01/DEC-20261201-03-unique-product-name.md).

## 3. Files changed

| Path | Added / Modified | Content / reason |
|---|---|---|
| `src/main/java/db/migration/V37__f02_unique_product_name.java` | Added | Data preflight, key backfill and unique index |
| `src/main/java/vn/edu/fpt/paspm/catalog/product/ProductNameNormalizer.java` | Added | Stable normalized key rules |
| `src/main/java/vn/edu/fpt/paspm/catalog/product/ProductNameAlreadyExistsException.java` | Added | Exact duplicate 409 error |
| `src/main/java/vn/edu/fpt/paspm/catalog/product/ProductController.java` | Modified | OpenAPI behavior for exact duplicates and near matches |
| `src/main/java/vn/edu/fpt/paspm/catalog/product/ProductRepository.java` | Modified | Store write lock and soft-delete key release |
| `src/main/java/vn/edu/fpt/paspm/catalog/product/ProductService.java` | Modified | Exact duplicate validation and normalized near-name comparison |
| `src/main/java/vn/edu/fpt/paspm/catalog/product/persistence/ProductEntity.java` | Modified | Persist the normalized name key |
| `src/main/java/vn/edu/fpt/paspm/catalog/product/persistence/ProductMetadataPersistence.java` | Modified | Translate unique-key conflicts to API error |
| `src/main/java/vn/edu/fpt/paspm/catalog/CatalogDevSeeder.java`; `src/main/java/vn/edu/fpt/paspm/utility/UtilityFixtureSource.java` | Modified | Populate the key in direct Product insert paths |
| `docs/api/`, `docs/frontend_handoff/F02_HANDOFF.md`, `docs/features/F02/`, `docs/product/` | Modified | Align API, handoff, feature and product rules |
| `docs/decisions/2026-12-01/DEC-20261201-03-unique-product-name.md` | Added | Record the approved business rule |
| `docs/record-of-changes/2026-12-01/` | Added / Modified | Session record, daily summary and index |
| `src/test/java/vn/edu/fpt/paspm/catalog/product/persistence/ProductPersistenceIntegrationTest.java` | Modified | Ensure repeated metadata-update test iterations use distinct product names under the new uniqueness rule |

## 4. API and compatibility impact

POST and PUT request/response shapes are unchanged. Exact duplicate names return a non-overridable 409. Existing clients may continue using `confirmSimilarName` for non-exact near matches. Store isolation and RBAC are unchanged. Existing rows are not renamed or deleted; if V37 finds normalized duplicates, migration stops and lists the affected Store/Product IDs for owner-led resolution.

## 5. Verification executed in this session

| Command / method | Environment | Actual result | Evidence |
|---|---|---|---|
| `git diff --check` | Local worktree | PASS — no whitespace errors | Command output |
| `ProductPersistenceIntegrationTest` | Local H2, Java 17 | PASS — 17 tests | Maven Surefire output, 2026-12-01 |
| PR #68 integration CI, run `46600244166` | GitHub Actions | FAIL before the follow-up test-fixture fix: 2 persistence test errors caused by repeated use of the same `Updated` name; MySQL/Flyway and Java foundation groups passed | [Workflow run](https://github.com/PhanHoangDuy61/CP_FA26_PASPM_BE/actions/runs/46600244166) |
| PR #68 CI after fixture fix | GitHub Actions | PENDING — rerun triggered by the follow-up commit | PR #68 |

## 6. Previous evidence referenced

The first hosted full integration run exposed duplicate product names in the repeated persistence test. The fixture was corrected to use a distinct name for each iteration and the H2 persistence test then passed locally. The hosted rerun is required before merge.

## 7. Limitations and next actions

- Wait for all required PR #68 checks to pass before merging.
- If V37 preflight identifies existing duplicate normalized names, have the data owner decide how to resolve them, then rerun the migration on a disposable database before release.
- Update the ERD to show `product.name_key` and the unique `(store_id, name_key)` index.

## 8. Delivery

Branch `Duy/feat/unique-product-name`; PR #68 targets `dev`. Commits `75e2fb1`, `83a757e`, `031df25`, and `dbf316f` are pushed. A follow-up commit addresses the integration-test fixture failure; merge remains pending until required checks are green.
