# ROC-20261204-003 — Phase 3 designer recovery and lifecycle verification

Status: PHASE_3_PARTIAL.

Phase 3 campaign source routing previously selected an alternate priority editor. The Phase 2 components were present in the integrated baseline. Both Phase 3 layouts now use the same F07 Toolbox and Layout Canvas as the earlier designer, with Product Cards for expiry, seasonal and promotion candidates. Layout B adds its existing recommendation groups and manual library. This keeps the established selection, drag-and-drop, validation, Product Reuse, rejection feedback and responsive layout. Phase 3 promotion dialogs use saved targets for the active editor tab.

[P3-D15 and P3-D16](../../decisions/DEC-20261204-01-phase3-capacity-and-rollback.md) add executable recovery checks. A draft may save above the effective capacity and receives validation errors. The selected layout is validated at Publish, Activate and Rollback. A failed transition leaves the currently active campaign in place. The cart now derives payable amounts from the frozen effective offer, including when the catalogue price changes while a campaign is inactive.

- Backend Java 17 verification: 570 passed, no failures, errors or skips.
- MySQL 8.4 selected suites: 73 passed, no failures, errors or skips. Includes fresh V40, populated V38→V40, order list, multi-batch FEFO, priority capacity and frozen promotion lifecycle cases.
- Frontend: lint/typecheck, build and 998 tests passed. Live Chrome at 390, 768, 1280 and 1440 px verified operational Layout A, hybrid Layout B with four HUIM types, unequal-size replay, draft capacity recovery, role guards, rejection feedback and the existing compact public bundles.
- Live MySQL-backed routes returned 409 on all three blocked transitions. The restored price of 21,000 VND matched storefront, cart and quote while the standard selling price was 24,500 VND.
- F12 checkout list fix and upgrade evidence are in [ROC-20261204-002](02-f12-order-history-verification.md). Order History was verified through the authenticated frontend client and proxy. The FE baseline does not include an Order History screen.

A live invalid-target rollback test deactivated the previously promoted Product, observed HTTP 409 and verified the unchanged current storefront and frozen offer. Hosted CI and screen-level Order History are pending. Screenshots and execution logs are stored outside Git.
