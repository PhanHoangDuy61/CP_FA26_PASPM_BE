# ROC-20261130-005 — F07/F08 campaign created from one COMPLETED Analysis

| Trường | Giá trị |
|---|---|
| Record ID | ROC-20261130-005 |
| Date / timezone | 2026-11-30 / Asia/Ho_Chi_Minh |
| Agent | Claude Code (Sonnet 5.5) |
| Type | Implementation / Database / Documentation |
| Features | F07, F08 (F05/F06 read only; F09/F10/F12, promotions and storefront unchanged) |
| Branch / base HEAD | `Khoi/feat/f07-analysis-based-campaign` / `50ef3ef` (`origin/dev` after PR #61) |
| Execution status | COMPLETED (local) |
| Release status | UNRELEASED — pushed, PR [#62](https://github.com/PhanHoangDuy61/CP_FA26_PASPM_BE/pull/62) open to `dev` (not merged) |
| Daily summary | [README](README.md) |

## 1. Request and scope

Product Owner task of 2026-11-30 "Update F07/F08 – Analysis-based Campaign (Backend)". A campaign was created from a utility `snapshotId` and the Layout B option list contained every APPROVED recommendation of the Snapshot, so Layout B could mix recommendations of different Mining Runs of the same Snapshot. The owner decision is [DEC-20261130-04](../../decisions/2026-11-30/DEC-20261130-04-f07-f08-analysis-based-campaign.md). Mining, weighting, F06 generation, promotions, checkout and storefront were not changed.

## 2. Change details

### Added

- `GET /api/layouts/analyses` (Analysis picker) with `AnalysisOption` and `AnalysisSummary`.
- `campaign.source_mining_run_id` and its immutable-by-code semantics; error codes `MINING_RUN_REQUIRED`, `ANALYSIS_NOT_COMPLETED`, `ANALYSIS_SNAPSHOT_NOT_READY`, `ANALYSIS_SNAPSHOT_MISMATCH`, `RECOMMENDATION_NOT_FROM_ANALYSIS`, `ANALYSIS_OR_SNAPSHOT_REQUIRED`.
- Nine F07 and two F08 black-box cases (TC-F07-016..024, TC-F08-020..021) and requirement FR-08.0.

### Changed

- `POST /api/campaigns` requires `miningRunId`; the Snapshot is resolved from the run; `snapshotId` is optional and must match (**breaking for creation**).
- `GET /api/layouts/recommendations` accepts `miningRunId`; `snapshotId` alone is the legacy listing.
- Layout B sourced placements must have a `recommendation_source` row for the campaign's run: on create, on every `PUT /api/layouts/{id}/placements`, and in the Layout B validation that Mark Ready, publish, activate and rollback use. Legacy campaigns (NULL source) keep the snapshot-scoped rule.
- `CampaignView`, `CampaignSummary` and `CampaignReportView` add nullable `miningRunId`; `CampaignView` adds nullable `analysis`.

### Database

- Flyway V35 `V35__f07_f08_campaign_source_mining_run.sql`: nullable column, composite FK `(store_id, source_mining_run_id) → mining_run(store_id, run_id)` and index `ix_campaign_source_run`. No row is rewritten. V35 was the first free number after scanning `dev` and every fetched `origin/*` branch.

### Documentation

- F07/F08 API, handoff, API changelog and README, SRS (FR-07.2, FR-08.0), SDD (§5 V35, §6.4), GLOSSARY, BRD decision log, F07/F08 schema note, OpenAPI export, black-box pack and test plan.

## 3. Files changed

| Path | Added / Modified / Moved / Deleted | Nội dung / lý do |
|---|---|---|
| [V35 migration](../../../src/main/resources/db/migration/V35__f07_f08_campaign_source_mining_run.sql) | Added | Nullable source run, FK and index |
| `src/main/java/vn/edu/fpt/paspm/layout/LayoutContracts.java` | Modified | Request/response records, `AnalysisSummary`, `AnalysisOption` |
| `src/main/java/vn/edu/fpt/paspm/layout/LayoutCampaignRepository.java` | Modified | Insert/read `source_mining_run_id`, Analysis queries, sourced-id lookup |
| `src/main/java/vn/edu/fpt/paspm/layout/LayoutCampaignService.java` | Modified | Resolve/validate Analysis, sourced-recommendation rule, views |
| `src/main/java/vn/edu/fpt/paspm/layout/LayoutCampaignController.java` | Modified | `miningRunId` parameter, `GET /api/layouts/analyses` |
| `src/test/java/vn/edu/fpt/paspm/layout/LayoutCampaignIntegrationTest.java` | Modified | Default run and sourced recommendations; six new tests |
| `src/test/java/vn/edu/fpt/paspm/layout/CampaignSourceRunV35MigrationTest.java`, `CampaignSourceRunV35MySqlTest.java` | Added | V35 on existing campaigns (H2 and MySQL) |
| `.github/scripts/test-groups.py` | Modified | Registers both new test classes |
| [DEC-20261130-04](../../decisions/2026-11-30/DEC-20261130-04-f07-f08-analysis-based-campaign.md) | Added | Owner decision |
| `docs/api/F07_F08_LAYOUT_CAMPAIGN_API.md`, `docs/api/API_CHANGELOG.md`, `docs/api/README.md`, `docs/api/openapi.json` | Modified | Contract, counts 139/174 → 140/175 |
| `docs/frontend_handoff/F07_F08_HANDOFF.md` | Modified | Analysis picker, error codes, legacy label, migration notes |
| `docs/product/{SRS,ARCHITECTURE_SDD,GLOSSARY,BRD_VISION}.md`, `docs/architecture/F07_F08_LAYOUT_CAMPAIGN_SCHEMA.md` | Modified | Stated facts |
| `docs/testing/blackbox/{TEST_CASES.csv,TEST_CASES.md,TRACEABILITY.md,TEST_PLAN.md}` | Modified | 260 → 271 cases, DP-11, FR-08.0 |

## 4. API and compatibility impact

- **Breaking:** `POST /api/campaigns` without `miningRunId` returns 400 `MINING_RUN_REQUIRED`. The frontend must add the Analysis picker and deploy with the backend.
- Additive: new operation `GET /api/layouts/analyses`, `miningRunId` query parameter, nullable response fields, error codes. RBAC is unchanged (read: Merchandiser and Store Admin; create: Merchandiser). Store isolation: another Store's run is 404.
- Historical data: existing campaigns, layouts, revisions and reports are untouched; campaigns created before V35 report `miningRunId: null`. Frozen JSON is not rewritten.

## 5. Verification executed in this session

| Command / method | Environment | Actual result | Evidence |
|---|---|---|---|
| `sh ./mvnw -B test -Dtest=LayoutCampaignIntegrationTest` before the code change | Java 17.0.21 Temurin, H2 | FAIL as expected — 22 failures, 1 error (red) | Session output |
| `sh ./mvnw -B test -Dtest=LayoutCampaignIntegrationTest` after the change | Java 17.0.21, H2 | PASS — 25 tests, 0 failures, 0 errors, 0 skipped | `target/surefire-reports` |
| `sh ./mvnw -B test -Dtest="CampaignSourceRunV35MySqlTest,CampaignSourceRunV35MigrationTest" -Dpaspm.test.mysql=true` | H2 and a disposable MySQL 8.4.13 on 127.0.0.1:3320 (own container, removed) | PASS — 2 tests, 0 failures | Session output |
| `sh ./mvnw -B clean verify -Dtest="$(python3 .github/scripts/test-groups.py backend)"` (CI backend group) | Java 17.0.21, H2 | PASS — 532 tests, 0 failures, 0 errors, 0 skipped; BUILD SUCCESS | Session output |
| `TransactionExcelImportIntegrationTest#openApiDocumentsBothMultipartImportRoutes -Dpaspm.test.export-openapi=true` | H2 runtime export | PASS — 140 paths / 175 operations; only the real diff was inserted into `openapi.json` | Session output |
| `python3 gen.py` / `trace.py` (black-box tools) | Local | PASS — 271 cases, `missing: []` | `docs/testing/blackbox` |

NOT RUN: the full CI MySQL group and the integration job (need the CI restore provisioner, SPMF JAR and Java 25); GitHub CI; any live stack.

## 6. Previous evidence referenced

None is claimed as executed here. Baseline counts (139 / 174) come from the committed `openapi.json` on `dev`.

## 7. Limitations and next actions

- Frontend work (Analysis picker, legacy label, error handling) is not part of this change.
- Diagram pages to update (`.drawio` files not edited): `PASPM_ERD_V1_V34.drawio` pages **Logical ERD** and **Layout & Campaign** (add `campaign.source_mining_run_id`, FK to `mining_run`; the file name should become V1_V35), page **Conceptual ERD** (Campaign — Analysis relationship); `PASPM_Unified_UML2_Editable.drawio` pages **AD06 - Layout & Campaign Management** (create-campaign activity: choose Analysis), **R2-08.06 — Sequence AD06** and **R2-07.06 — Class Diagram Sequence AD06** (resolve Analysis, validate, sourced recommendations; `Campaign.miningRunId`, `AnalysisSummary`, `AnalysisOption`), and **Use Case** / the screen flow `docs/diagrams/08-screen-flow.mmd` (Analysis picker step).
- `TC-F07-024` and `TC-F08-021` need a database upgraded from before V35 (no UI creates a legacy campaign); otherwise record them NOT RUN.

## 8. Delivery

Pushed `Khoi/feat/f07-analysis-based-campaign`; PR [#62](https://github.com/PhanHoangDuy61/CP_FA26_PASPM_BE/pull/62) to `dev`, marked BREAKING — merge together with FE `Khoi/feat/f07-analysis-picker`. No merge or deployment performed.
