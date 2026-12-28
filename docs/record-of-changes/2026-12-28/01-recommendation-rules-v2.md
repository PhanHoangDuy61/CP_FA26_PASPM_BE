# ROC-20261228-001 — Recommendation rules V2, group identity and evidence

| Field | Value |
|---|---|
| Record ID | ROC-20261228-001 |
| Date / timezone | 2026-12-28 / Asia/Ho_Chi_Minh |
| Agent | Claude Code |
| Type | Implementation / Database / Documentation |
| Features | F06, F07/F08 (block validation), F10 (bundle origin) |
| Branch / base HEAD | `Khoi/feat/ext-p1-recommendation-rules` / dev `6d6efa7` |
| Execution status | COMPLETED |
| Release status | COMMITTED (local, not pushed) |
| Daily summary | [README](README.md) |

## 1. Request and scope

Items 1–13 of the extension approved by the Product Owner on 2026-12-28, recorded in [DEC-20261228-01](../../decisions/2026-12-28/DEC-20261228-01-recommendation-rules-v2.md). Mining, EFIM and the weight formula are not touched.

## 2. Change details

### Added

- `GET /api/recommendations/summary`: created, reused, skipped groups and checks with reasons, and review counts per type of one run.
- Lift, bond, lowest pair lift, label and sentences for each recommendation, also for older ones.
- Review list visibility (`ALL`, `DEFAULT`, `HIDDEN`), "Created under older rules" and the first unmet rule.

### Changed

- Rule version `F06_RULES_V2`: at least 2 baskets for BUNDLE and CROSS_SELL, lift > 1 for CROSS_SELL, FBT ratio 1% by default, first 20 groups for BANNER. 2 baskets, 1% and 20 are team defaults without a published basis.
- The identity of a group leaves out the policy and the rule version. Records with the old identity are recognised.
- FBT and CROSS_SELL blocks of a layout need two different products. The BUNDLE message now ends with how to fix it.
- A storefront bundle is `MINED` with at least one matching approved recommendation (was: exactly one).

### Fixed

- A policy change could bring back a rejected group, and make a second copy of an approved one that turned its bundle to `MANUAL`.
- Skip reasons were lost after a reload.

### Security

N/A. Store scope stays from the JWT; a foreign run answers 404.

### Database

V44 adds `recommendation_generation`, `recommendation_generation_type`, `recommendation_generation_skip` and `recommendation_analysis`. No existing table or row changes.

### Documentation

API, handoff, changelog, OpenAPI, RBAC, SRS, glossary, architecture, feature and seed documents. The ERD diagram is not updated (backlog).

## 3. Files changed

| Path | Change | Content |
|---|---|---|
| [recommendation package](../../../src/main/java/vn/edu/fpt/paspm/recommendation) | Added / Modified | Rules, identity, evidence, summary |
| [LayoutRules.java](../../../src/main/java/vn/edu/fpt/paspm/layout/LayoutRules.java) and the layout services | Modified | Two-product blocks |
| [StorefrontBundleService.java](../../../src/main/java/vn/edu/fpt/paspm/storefront/StorefrontBundleService.java) | Modified | MINED rule |
| [db/migration](../../../src/main/resources/db/migration) | Added | V44 |
| [F06 API](../../api/F06_RECOMMENDATION_API.md) and related documents | Modified | Contract and rules |

## 4. API and compatibility impact

Additive for clients. A client that sends the old policy request still works (`bannerTopN` keeps its value). A Store with a saved policy keeps its thresholds. Old recommendations open; a value that cannot be computed is `null` ("Not available"). An FBT or CROSS_SELL block with one product can no longer be made ready.

## 5. Verification executed in this session

| Command / method | Environment | Actual result | Evidence |
|---|---|---|---|
| `mvn verify`, all test classes in 4 shards, CI integration flags | MySQL 8.4 + H2 + SPMF, disposable | PASS: 1,342 tests, 0 failures, 0 errors, 12 skipped (the same 12 as on dev `6d6efa7`: 1,291 tests) | Local run, not committed |
| Runtime OpenAPI export (`-Dpaspm.test.export-openapi=true`) | H2 | PASS; only the F06 difference was inserted | [openapi.json](../../api/openapi.json) |
| Demo data 2026-10-01 to 2026-10-03, threshold 0.12%, 358 groups | Disposable MySQL, running app | V1.1: 45 BUNDLE, 41 CROSS_SELL, 5 FBT, 358 BANNER. V2: 30 / 41 / 16 / 20 | Local run, not committed |
| Hosted CI | — | NOT RUN | — |

## 6. Previous evidence referenced

None.

## 7. Limitations and next actions

- 11 of the 16 FBT candidates of the demo are one group of four products and its sub-groups.
- No demo CROSS_SELL group was skipped because of lift.
- Skip reasons of generations before V44 stay "Not available".
- The ERD diagram needs the four V44 tables.

## 8. Delivery

Local commits only. Push, PR and merge: NOT PERFORMED, waiting for the Product Owner.
