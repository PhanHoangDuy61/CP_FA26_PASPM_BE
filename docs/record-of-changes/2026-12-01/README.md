# ROC-20261201 — F07/F08 capacity, F06 review reason, F02 product names

2026-12-01 / Asia/Bangkok.

## Record 003 — F07/F08 layout capacity

[Record 003 — F07/F08 layout capacity](03-f07-layout-capacity-77.md) updates editable B zone defaults to a total of 23 blocks and 77 placements, and raises baseline A capacity to 77. Its F07/F08 integration tests pass 19/19 on local H2. See [DEC-20261201-01](../../decisions/2026-12-01/DEC-20261201-01-layout-capacity-77.md). PR #66 merged to `dev` (`9c7c975`); hosted integration and MySQL CI passed.

## Record 004 — F06 optional review reason

[Record 004](04-f06-optional-review-reason.md) permits approve/reject with no review note while preserving all audit fields and review history. It adds migration V36 and updates F06 API, frontend handoff, product/requirements docs, OpenAPI and related tests. PR #67 merged to `dev` (`12161f1`); synchronized CI passed. The local branch's earlier partial results are retained in its session record.

## Record 005 — F02 unique Product name

[Record 005](05-f02-unique-product-name.md) makes normalized Product names unique per Store among non-deleted rows, adds Flyway V37, keeps near-name confirmation behavior, and updates F02/product documentation. On `Duy/feat/unique-product-name`, the focused H2 persistence suite passes (17 tests). PR #68's first full CI run found two repeated-test name collisions; the fixtures were corrected and the hosted rerun is pending before merge.
