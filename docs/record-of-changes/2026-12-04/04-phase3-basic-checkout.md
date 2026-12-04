# ROC-20261204-004 — Phase 3 basic checkout and internal settlement verification

See [DEC-20261204-02](../../decisions/DEC-20261204-02-phase3-basic-checkout-scope.md) for the Product Owner's test-only approval and provider deferral.

- Cart now opens Checkout Review and asks for explicit confirmation. The review uses the five-minute quote, server quantities, standard unit prices, combined line discounts, total and expiry. A stale quote is refreshed and requires another confirmation.
- My Orders detail permits cancellation of an unexpired, unpaid order and reloads the persisted order. Store Orders provides a paged list and detail to the Store Admin and Merchandiser. Versioning and idempotency remain enforced. Only Store Admin can complete an order.
- Checkout revalidates frozen line prices and discounts even when changes offset each other and leave the total unchanged. A payment-attempt request for an expired order returns 409 and records order, hold and pending-attempt expiry. Both regressions had reproduced HTTP 201 on the previous implementation. No new HTTP operation, response schema or migration.
- `CheckoutDemoSettlementRunner` is test-only. It requires explicit opt-in, a loopback disposable MySQL fixture, a matching demo Store, TESTBANK and a persisted attempt. It derives a normalized input and sends it through the existing transactional checkout service. Production JAR inspection excluded the runner and guard tests.

Status: PHASE_3_READY_FOR_UAT within the approved basic checkout scope.

## Verification

- Backend code commit `5947aef8c532eb84e0d5d829f123e331735a7475`: Java 17 Backend group 594 passed and MySQL 8.4 group 185 passed, with no failures, errors or skips. The MySQL group covered the populated V38→V40 upgrade and the new checkout tests.
- Frontend commit `278c11c7a7143ff3d0c1435e1729a14cddbc0c1e`: TypeScript, build and 1,011 tests passed. The F07, customer placements and F12 Store Orders browser fixtures passed. The auth-session guest-home fixture stops at the same existing assertion on both baseline and branch.
- Real Chrome on an isolated MySQL 8.4 clone verified Product and Bundle quotes. Browser-created order 27 consumed two FEFO allocations after simulated settlement, replayed the event without a second deduction, completed through the authorized staff roles and produced one eligible F04 sale for 63,000 VND at 21,000 VND per unit. Cancellation of order 28 released its hold. After the separate order 26 reached 15 minutes, the final Backend rejected a payment attempt with 409, committed EXPIRED/UNPAID and released the batch for a subsequent quote without deducting stock. Ownership, stale versions, completion replay and historical prices were checked on the final served backend.
- Hosted CI was not run. SePay webhook authentication, provider E2E, multi-Store SePay and live provider integration remain **DEFERRED_BY_PO**. The unconfigured route returned 503. Phase 2 manual acceptance remains deferred.

Evidence, screenshots and the isolated fixture run instructions are stored outside Git in the local evidence directory `2026-12-04-phase3-basic-checkout`.
