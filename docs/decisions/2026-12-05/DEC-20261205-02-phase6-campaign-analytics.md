# DEC-20261205-02 — Phase 6 Store revenue and refund scope

Status: approved by the Product Owner on 2026-12-05.

- Store Revenue During Campaign counts F12 orders with proven successful payment and completion. Recognition occurs when both historical conditions have been met, within a verified half-open ACTIVE period.
- Subtract all valid existing F12 refund amounts as of the analytics read, including those before completion or after the Campaign ended. A fully refunded, completed order counts as one completed paid order with zero net revenue. Daily values use the original recognition date in the Store timezone.
- F12 remains Basic Checkout. Preserve existing refund rows and service behavior. No new refund UI, workflow, API, provider integration, refund transaction or refund browser flow is required. Validate refund arithmetic at the Analytics read layer.
- Keep actual Store revenue separate from Weighted Utility, simulated comparison, successful cart actions and recommendation attribution. Phase 5 remains removed and Phase 7 is outside implementation. Preserve earlier activation evidence, checkout tests and UAT deferrals. Actual SePay provider work remains deferred.
