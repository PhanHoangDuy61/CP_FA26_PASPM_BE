# DEC-20261205-01 — Recommendation interaction scope and identity

Status: APPROVED. Owner addendum 2026-12-05.

- **P4-D01.** Record eligible Guest and authenticated End-Customer recommendation interactions. An existing add action clicked by a Guest counts before sign-in. Preserve authentication for the cart and checkout. Persist no Guest ID, customer ID, session identity, device data or IP address on the event. The existing temporary request limiter protects the write route independently of the event.
- **P4-D02.** New event IDs require the active Store's currently selected layout and exact revision, and a valid rendered block or placement. Never remap a stale or invalid context. Identical retries succeed after activation changes. A conflicting retry is rejected. Store and timestamp of an accepted event are immutable.
- Emit CLICK and ADD_TO_CART_CLICK for supported interactions within BANNER, BUNDLE, CROSS_SELL and FBT. A group-add counts once. Preserve BUNDLE_ADDED as a separate successful cart action and maintain all previous data. The counts measure interactions, without visitor deduplication, conversion rates, order attribution or revenue.

Phase 2A and Phase 2B are IMPLEMENTED — PO_UAT_DEFERRED. Phase 3 is READY_FOR_UAT — PO_UAT_DEFERRED within approved Basic Checkout. SePay provider gates remain DEFERRED_BY_PO. Phase 5 remains REMOVED_FROM_SCOPE. Phase 6 and 7 are NOT_STARTED.
