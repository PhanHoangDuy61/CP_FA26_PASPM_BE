# ROC-20261209-001 — Store catalogue and Mining limits

| Field | Value |
|---|---|
| Record ID | ROC-20261209-001 |
| Date / timezone | 2026-12-09 / Asia/Ho_Chi_Minh |
| Agent | Copilot SDK |
| Type | Implementation |
| Features | F02, F05, demo seed, product/API documentation |
| Branch / base HEAD | `Whisa/feat/store-mining-limits` / `07eb326a09586d04320b3a971928936c06145e3f` |
| Execution status | COMPLETED |
| Release status | UNRELEASED |
| Daily summary | [2026-12-09 README](README.md) |

## 1. Request and scope

Implement the three Product Owner-approved caps in [DEC-20261209-01](../../decisions/2026-12-09/DEC-20261209-01-store-and-mining-limits.md): 30 ACTIVE categories and 500 non-deleted Products per Store; 3 persisted manual Mining requests per user per Store-local date. Preserve RBAC, Store isolation, API success contracts, EFIM, scheduling, and recommendation flows.

## 2. Change details

### Added / changed

- Added transactional Store-row locking and active-category/non-deleted-Product counts, with existing `ApiException` envelope and machine-readable 409 codes.
- Serialized Mining admission on the authenticated user row; checked idempotency under the lock, counted persisted requests in the configured Store timezone, and returned 429 `MINING_DAILY_LIMIT_EXCEEDED`. Scheduled execution remains outside this manual path.
- Limited the REST demo seed to 500 selected FoodMart Products, preserving co-purchase codes and filtering import copies. An existing over-cap demo Store is reported and left untouched. The full 1,559-item synthetic scale fixture is retained for direct-JDBC Mining tests.
- Added catalog, quota, date-boundary and concurrency tests to existing CI-registered test classes; documented DEC, API and handoff behavior.

## 3. Files changed

| Path | Added / Modified | Content |
|---|---|---|
| `src/main/java/vn/edu/fpt/paspm/catalog/CatalogLimits.java` | Added | Store locking and category/Product limit checks |
| `src/main/java/vn/edu/fpt/paspm/catalog/category/CategoryService.java` | Modified | Count ACTIVE categories on create/activation |
| `src/main/java/vn/edu/fpt/paspm/catalog/product/ProductService.java` | Modified | Check non-deleted Product cap on create |
| `src/main/java/vn/edu/fpt/paspm/mining/MiningService.java` | Modified | Per-user daily quota and transaction serialization |
| `src/main/java/vn/edu/fpt/paspm/mining/MiningRepository.java` | Modified | Locking idempotency lookup |
| `src/test/java/vn/edu/fpt/paspm/catalog/CatalogIntegrationTest.java` | Modified | Catalog limit and Store isolation cases |
| `src/test/java/vn/edu/fpt/paspm/mining/MiningIntegrationTest.java` | Modified | Daily quota, replay, timeout, timezone, concurrency, scheduler and isolated queue stress cases |
| `src/test/java/vn/edu/fpt/paspm/mining/MiningMultiJvmMySqlTest.java` | Modified | Keep multi-process queue stress independent from daily quota |
| `scripts/seed/foodmart_mapping.py`, `scripts/seed/seed_demo.py`, `scripts/seed/tests/test_foodmart_mapping.py` | Modified | Bounded subset, filtered CSV copies, and focused seed tests |
| `docs/decisions/2026-12-09/DEC-20261209-01-store-and-mining-limits.md` | Added | Approved business decision |
| `docs/api/`, `docs/frontend_handoff/`, `docs/features/`, `docs/product/`, `scripts/seed/README.md` | Modified | Limit contracts, guidance and seed caveats |

## 4. API and compatibility impact

No route, request DTO, success response, role, migration, or scheduler behavior changes. New errors use HTTP 409 (`CATEGORY_ACTIVE_LIMIT_EXCEEDED`, `PRODUCT_STORE_LIMIT_EXCEEDED`) and HTTP 429 (`MINING_DAILY_LIMIT_EXCEEDED`) with the existing error envelope. Store-local limits remain independent across Stores; Mining quota follows the authenticated user across target Stores.

## 5. Verification executed in this session

| Command / method | Environment | Actual result | Evidence |
|---|---|---|---|
| `.\mvnw.cmd -o -B test "-Dtest=CatalogIntegrationTest,MiningIntegrationTest"` | H2 | FAIL; CatalogIntegrationTest 15/15 passed; MiningIntegrationTest 17 failures and 5 errors, with most mining submission cases blocked by unavailable SPMF runtime. Quota test exposed H2 locking/isolation behavior; implementation was adjusted and retested below. | Local Maven output |
| `.\mvnw.cmd -o -B test "-Dtest=MiningIntegrationTest#dailyMiningQuotaCountsEachCommittedRequestOnceForItsUserAndStoreDate"` | H2 | PASS, 1 test, 0 failures/errors/skips | Local Maven output |
| `.\mvnw.cmd -o -B test "-Dtest=MiningIntegrationTest#concurrentMiningSubmissionsCannotRacePastTheDailyQuota"` | H2 | PASS, 1 test, 0 failures/errors/skips | Local Maven output |
| `.\mvnw.cmd -o -B test "-Dtest=<84 registered backend suites>"` | H2/offline Maven | PASS, 620 tests, 0 failures/errors/skips; includes CatalogIntegrationTest 15/15 and OpenAPI/export dependencies through registered suites | Local Maven output |
| `.\mvnw.cmd -o -B test "-Dtest=TransactionExcelImportIntegrationTest#openApiDocumentsBothMultipartImportRoutes" "-Dpaspm.test.export-openapi=true"` | H2 | PASS, 1 test, 0 failures/errors/skips; runtime export completed, curated diff kept only relevant limit descriptions | Local Maven output |
| `python scripts\seed\tests\test_foodmart_mapping.py`, `py -3 scripts\seed\tests\test_foodmart_mapping.py`, `py -3.12 scripts\seed\tests\test_foodmart_mapping.py` | Windows | NOT RUN; no Python executable exists in the configured 3.12/3.14 locations, while `python.exe`/`python3.exe` are Microsoft Store aliases | Local shell output |
| `gh run view 48255404656` PR CI | GitHub Actions | Backend foundation, MySQL/Flyway, and SPMF security PASS. Full suite ran 1,140 tests and exposed 3 expected-202-vs-429 failures in queue saturation tests that submit more than 3 requests/day. Updated those stress-test fixtures to move their created requests outside the quota date; the quota's own boundary and concurrency tests remain unchanged. | [PR #77](https://github.com/PhanHoangDuy61/CP_FA26_PASPM_BE/pull/77), run 48255404656 |
| `.\\mvnw.cmd -o -B test "-Dtest=MiningIntegrationTest#boundedQueueLeavesExcessWorkForDurableRetry"` | Local H2 | NOT RUN to completion: application startup returned 503 `SPMF_JAR_NOT_FOUND` because no SPMF JAR is available locally. The source compiled. | Local Maven output |

Additional verification and final status are recorded after completion.

## 6. Previous evidence referenced

- Pre-implementation tests were run in the preceding work session and failed on the missing category, Product and Mining caps. These are RED evidence, not tests run in this record.
- The FoodMart 1,559-item synthetic acceptance fixture remains unchanged and is inserted directly for Mining scale tests; the public REST seed no longer creates 1,559 Products.

## 7. Limitations and next actions

- Python seed tests and live demo seeding remain NOT RUN locally. Full PR CI rerun after queue-test fixture updates is pending; merge is blocked until the required suite is green.
- No migration was needed or added.

## 8. Delivery

Committed as `eb8b3f6` on `whisa/feat/store-mining-limits`, pushed to origin, and opened as [PR #77](https://github.com/PhanHoangDuy61/CP_FA26_PASPM_BE/pull/77). A follow-up commit updates queue stress fixtures after CI exposed their conflict with the new daily quota. UNRELEASED until required CI passes and the PR is merged.
