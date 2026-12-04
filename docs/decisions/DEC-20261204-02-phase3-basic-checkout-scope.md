# DEC-20261204-02 — Phase 3 basic checkout scope

Status: approved by the Product Owner on 2026-12-04.

SePay webhook authentication, payment E2E through the actual provider webhook, multi-Store SePay integration and live payment-provider integration are **DEFERRED_BY_PO** for Phase 3. Retain the existing SePay implementation, fail-closed behavior and the prior verification evidence. A deferred provider test is not a passed test.

Retain customer checkout and order history, Store order management, authoritative pricing, inventory reservation, internal payment settlement and fulfillment state machines, FEFO, idempotency and exactly-once F04 creation. P3-D01 through P3-D16 remain in force.

## Product Owner approval of the test runner

The Product Owner approved the Phase 3 basic checkout plan and its test-only settlement runner on 2026-12-04. The runner requires explicit invocation on a disposable local MySQL fixture with a designated demo Store and a synthetic receiving account. It reads the exact order and attempt from the fixture and submits one synthetic transfer through the existing settlement service under a stable identity. Replay uses the same identity.

The runner is excluded from the production JAR. It adds no HTTP route, user action, provider adapter, runtime configuration or payment-state SQL writes. It must refuse any mismatch in the isolated fixture. Phase 3 acceptance requires a real browser checkout and staff completion, independently verified MySQL reservation and FEFO consumption, event replay and exactly one eligible F04 sale at the recorded price. External SePay checks remain deferred.
