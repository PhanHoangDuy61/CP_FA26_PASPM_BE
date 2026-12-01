# ROC-20261201-003 — F07/F08 layout capacity increase

| Field | Value |
|---|---|
| Record ID | ROC-20261201-003 |
| Date / timezone | 2026-12-01 / Asia/Ho_Chi_Minh |
| Agent | Codex |
| Type | Implementation / Documentation |
| Features | F07, F08; storefront capacity compatibility |
| Branch / base HEAD | `Duy/feat/f07-layout-capacity-77` / `50ef3efd8ed65e5c5bee025b497fa9a4d5a3916d` (`origin/dev`) |
| Execution status | COMPLETED |
| Release status | BRANCH_PUSHED |
| Daily summary | [README of the day](README.md) |

## 1. Request and scope

The Product Owner asked to increase Layout B capacity and align the maximum size of the read-only baseline A with B. The accepted values are recorded in [DEC-20261201-01](../../decisions/2026-12-01/DEC-20261201-01-layout-capacity-77.md). Scope is configuration and synchronized F07/F08/product documentation; existing layouts and revisions are not rewritten.

## 2. Change details

### Changed

- Default B zone caps now total 23 blocks and 77 product placements: BANNER 5/5, BUNDLE 6/24, CROSS_SELL 3/12, FBT 3/12, PROMOTION 6/24.
- BASELINE A block and product caps are both 77; new A layouts use top-K with K=77 by default.
- All existing environment-variable overrides remain in place.

### Documentation

- Added owner decision DEC-20261201-01 and an F07 feature overview.
- Updated the API contract, frontend handoff, product SRS, glossary, architecture notes, BRD decision log, feature index, and this record.

## 3. Files changed

| Path | Added / Modified / Moved / Deleted | Content / reason |
|---|---|---|
| `src/main/resources/application.yml` | Modified | New default caps for B zones and baseline A |
| `src/test/java/vn/edu/fpt/paspm/layout/LayoutCampaignIntegrationTest.java` | Modified | Align policy, baseline and equal-size simulation assertions to capacity 77 |
| `docs/decisions/2026-12-01/DEC-20261201-01-layout-capacity-77.md` | Added | Owner-approved capacity amendment |
| `docs/features/F07/README.md` | Added | F07 scope and current capacity decision |
| `docs/features/README.md` | Modified | Link the F07 feature overview and status |
| `docs/api/F07_F08_LAYOUT_CAMPAIGN_API.md` | Modified | Capacity table, aggregate values and top-K limit |
| `docs/frontend_handoff/F07_F08_HANDOFF.md` | Modified | Frontend capacity values |
| `docs/product/SRS.md` | Modified | F07 requirements and cap values |
| `docs/product/GLOSSARY.md` | Modified | Zone and baseline capacity definitions |
| `docs/product/ARCHITECTURE_SDD.md` | Modified | F07 capacity description |
| `docs/product/BRD_VISION.md` | Modified | Decision log and current capacity rule |
| `docs/record-of-changes/2026-12-01/03-f07-layout-capacity-77.md` | Added | This record |
| `docs/record-of-changes/2026-12-01/README.md` | Added | Daily summary |
| `docs/record-of-changes/README.md` | Modified | Daily index |

## 4. API and compatibility impact

No route, request or response shape changed. `GET /api/layouts/policy` reports the configured values as before. B layouts that exceed the new caps remain subject to validation under the active configuration. Existing A layouts, revisions and reports remain unchanged; newly created A baselines can contain up to 77 products by default. Frontend clients should continue reading the policy endpoint rather than hard-coding caps.

## 5. Verification executed in this session

| Command / method | Environment | Actual result | Evidence |
|---|---|---|---|
| `git diff --check` | Local working tree | PASS after aligning F07 test expectations | Current branch diff |
| `.\mvnw.cmd -B -Dtest=LayoutCampaignIntegrationTest test` | Local H2 | PASS, 19 tests / 0 failures / 0 errors / 0 skipped | Maven Surefire report |

## 6. Previous evidence referenced

The initial capacity commit's tests were NOT RUN. This follow-up runs the F07/F08 integration class after CI identified hard-coded old caps, an old 35-product baseline score expectation, and an unbounded-layout fixture duplicate. No deployment evidence is claimed.

## 7. Limitations and next actions

- Capacity 77 assumes the storefront and its screens can handle layouts of this size; the existing F09 UI was not exercised in this session.
- The 77-product limit is a configured maximum. A baseline can contain fewer products when the snapshot has fewer candidates.
- CI rerun, MySQL and browser checks are pending/not run in this local verification.

## 8. Delivery

Commit `d9db654` and the test-alignment follow-up are pushed to `origin/Duy/feat/f07-layout-capacity-77`. PR #66 is open; no merge or deployment has been performed.
