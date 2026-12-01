# ROC-20261201 — F06 review reason

2026-12-01 / Asia/Bangkok.

## Record 004 — F06 optional review reason


## Record 003 — F07/F08 layout capacity

2026-12-01 / Asia/Ho_Chi_Minh.

[Record 003 — F07/F08 layout capacity](03-f07-layout-capacity-77.md) updates editable B zone defaults to a total of 23 blocks and 77 placements, and raises baseline A capacity to 77. Its F07/F08 integration tests pass 19/19 on local H2. See [DEC-20261201-01](../../decisions/2026-12-01/DEC-20261201-01-layout-capacity-77.md). PR #66 merged to `dev` (`9c7c975`); hosted integration and MySQL CI passed.

## Record 004 — F06 optional review reason

[Record 004](04-f06-optional-review-reason.md): permits approve/reject with no review note while preserving all audit fields and review history. Adds migration V36 and updates F06 API, frontend handoff, product/requirements docs, OpenAPI and related tests. H2 review hardening (15/15) and OpenAPI (1/1) passed on the original branch; CI on the synchronized branch is pending. Branch `Duy/feat/f06-optional-review-reason`; PR #67 open.
