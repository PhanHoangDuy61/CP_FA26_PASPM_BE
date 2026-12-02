# ROC-20261130-006 — F09 cross-sell anchor product on home placements

| Trường | Giá trị |
|---|---|
| Record ID | ROC-20261130-006 |
| Date / timezone | 2026-11-30 / Asia/Ho_Chi_Minh |
| Agent | Claude Code (Opus 5.5) |
| Type | Implementation / Documentation |
| Features | F09 (F06 data read only; F07/F08, F10, F12, promotions and highlights unchanged) |
| Branch / base HEAD | `Khoi/feat/f09-placement-anchor` / `50ef3ef` (`origin/dev` after PR #61) |
| Execution status | COMPLETED (local) |
| Release status | UNRELEASED — pushed, PR [#63](https://github.com/PhanHoangDuy61/CP_FA26_PASPM_BE/pull/63) open to `dev` (not merged) |
| Daily summary | [README](README.md) |

Number 005 of this day is used by the open branch `Khoi/feat/f07-analysis-based-campaign` (PR #62), so this record is 006 and the decision is DEC-20261130-05 (checked on `origin/dev` and every `origin/*` branch).

## 1. Request and scope

Product Owner task of 2026-11-30 "anchorProductId (BE)": add an additive, nullable `anchorProductId` to `HomePlacement` in `GET /api/storefront/{storeSlug}/home`. Decision: [DEC-20261130-05](../../decisions/2026-11-30/DEC-20261130-05-f09-cross-sell-anchor-product.md). No other behaviour change, no migration, no change to Layout B rules, promotions, checkout or highlights.

## 2. Change details

### Added

- `HomePlacement.anchorProductId` (integer or `null`, always present). For a `CROSS_SELL` block: the anchor of its source recommendations when every stored placement of the block is sourced from a CROSS_SELL recommendation and all anchors are equal. Manual placement, mixed anchors and every other type: `null`.
- `StorefrontService.crossSellAnchor`; `StorefrontRepository.RecommendationRow.anchorProductId` read from the existing `recommendation.anchor_product_id` (V10).
- Black-box cases TC-F09-019 and TC-F09-020 (260 → 262).

### Database

None.

## 3. Files changed

| Path | Added / Modified | Nội dung / lý do |
|---|---|---|
| `src/main/java/vn/edu/fpt/paspm/storefront/StorefrontContracts.java` | Modified | `HomePlacement.anchorProductId` with schema description |
| `src/main/java/vn/edu/fpt/paspm/storefront/StorefrontRepository.java` | Modified | Select `anchor_product_id` into `RecommendationRow` |
| `src/main/java/vn/edu/fpt/paspm/storefront/StorefrontService.java` | Modified | `crossSellAnchor` per block |
| `src/test/java/vn/edu/fpt/paspm/storefront/StorefrontIntegrationTest.java` | Modified | New test (already-registered class): anchor present, shared anchor, mixed anchors, manual, sourced + manual, other types, no internal-field leak |
| [DEC-20261130-05](../../decisions/2026-11-30/DEC-20261130-05-f09-cross-sell-anchor-product.md) | Added | Owner decision |
| `docs/api/F09_STOREFRONT_API.md`, `docs/api/API_CHANGELOG.md`, `docs/api/openapi.json` | Modified | Contract; schema `HomePlacement` only (139 paths / 174 operations unchanged) |
| `docs/frontend_handoff/F09_HANDOFF.md`, `docs/frontend_handoff/F09_examples/{home_active_response,bundle_response}.json` | Modified | Field, TypeScript model, examples |
| `docs/product/SRS.md` (FR-09.2), `docs/features/F09/README.md` | Modified | Stated facts |
| `docs/testing/blackbox/{TEST_CASES.csv,TEST_CASES.md,TRACEABILITY.md,TEST_PLAN.md}` | Modified | Two new F09 cases |
| `docs/record-of-changes/2026-11-30/README.md`, `docs/record-of-changes/README.md` | Modified | Day summary and index |

## 4. API and compatibility impact

Additive response field only. RBAC (anonymous), Store isolation, routes, status codes, blocks, products, order, `bundleKey`, promotions and highlights are unchanged. Only a Product id is exposed; no recommendation id, evidence, review data or utility.

## 5. Verification executed in this session

| Command / method | Environment | Actual result | Evidence |
|---|---|---|---|
| `sh ./mvnw -B test -Dtest='StorefrontIntegrationTest#crossSellBlocksExposeTheSharedAnchorOfTheirSourceRecommendationsOnly'` before the code change | Temurin 17.0.21, H2 | FAIL as expected — "anchorProductId is always present (nullable)" (field absent) | Session output |
| `sh ./mvnw -B test -Dtest=StorefrontIntegrationTest` after the change | Temurin 17.0.21, H2 | PASS — 11 tests, 0 failures, 0 errors, 0 skipped | `target/surefire-reports` |
| `TransactionExcelImportIntegrationTest#openApiDocumentsBothMultipartImportRoutes -Dpaspm.test.export-openapi=true` | Temurin 17.0.21, H2 runtime export | PASS; only `HomePlacement.anchorProductId` differs from the committed file (plus a pre-existing `tags` order difference, not copied); 139 paths / 174 operations | Session output |
| `sh ./mvnw -B clean verify -Dtest="$(python3 .github/scripts/test-groups.py backend)"` (CI backend group) | Temurin 17.0.21, H2 | PASS — 526 tests, 0 failures, 0 errors, 0 skipped; BUILD SUCCESS | Session output |
| `gen.py` / `trace.py` (outputs/blackbox-tools) on the `dev` case set + the two new cases | Local | 262 cases, `missing: []`; without the new cases the output is byte-identical to `dev` | `docs/testing/blackbox` |

NOT RUN: CI MySQL group and integration job (need the CI provisioner, SPMF JAR and Java 25), GitHub CI, any live stack, black-box execution of TC-F09-019/020.

## 6. Limitations and next actions

- The shared black-box source (`outputs/blackbox-tools/cases.py`) also holds the PR #62 cases. Whichever of PR #62 and this PR merges second must regenerate the pack (273 cases: F07 24, F08 21, F09 20) and renumber nothing else.
- Diagram pages to update (not edited here): the F09 class/sequence pages of `PASPM_Unified_UML2_Editable.drawio` that show `HomePlacement` (add `anchorProductId`).
- Frontend use (show a CROSS_SELL block on its anchor's product page) is not part of this change.

## 7. Delivery

Pushed `Khoi/feat/f09-placement-anchor`; PR [#63](https://github.com/PhanHoangDuy61/CP_FA26_PASPM_BE/pull/63) to `dev`, not merged.
