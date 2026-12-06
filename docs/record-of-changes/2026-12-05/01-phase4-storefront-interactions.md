# ROC-20261205-001 — Phase 4 storefront recommendation click tracking

Status: UNRELEASED. Branch `Khoi/feat/phase4-click-tracking`.

- Phase 4 stacks on the verified local Phase 3 heads BE `2a09a8b` and FE `278c11c`. Local recovery refs `refs/checkpoints/paspm/phase2-integrated` and `refs/checkpoints/paspm/phase3-final` preserve the source trees. The fetched dev refs `546a1c7` (BE) and `7e9608c` (FE) diverge and were excluded from this local base.
- [P4-D01 and P4-D02](../../decisions/2026-12-05/DEC-20261205-01-phase4-storefront-interactions.md) cover Guest and End-Customer intent and the active revision requirement for new IDs. V41 extends V31's `storefront_event` using the existing composite scope FKs and a global unique UUID. The existing F11 query still counts `BUNDLE_ADDED` alone.
- [F09](../../api/F09_STOREFRONT_API.md) serves an optional signed block key in HomePlacement and one independent write route. The UI uses only explicitly supported handlers and preserves the exact clicked placement when Product Reuse occurs.
- Phase 2A/2B manual UAT and Phase 3 manual UAT were deferred by the owner. Phase 3 Basic Checkout retains local readiness and simulated settlement evidence. SePay provider tests remain deferred. Phase 5 is removed and Phase 6/7 remain outside current implementation.

Chrome on the isolated MySQL fixture persisted 4 CLICK and 5 ADD_TO_CART_CLICK rows for the primary campaign. Two independent successful Bundle actions generated two existing F10 success rows. A real cart version conflict still yielded one accepted intent. Injected tracking outages left navigation and cart operations working and stored no failed events. Evidence remains outside Git in the local `2026-12-05-phase4-click-tracking` directory.

## Final verification

- Backend Java 17: 598 passed. MySQL 8.4.13: 187 passed. Frontend: 1,015 passed. All three final automated groups had zero failures and skips. Initial portability assertions for Flyway history rank and MySQL CHECK SQLState were corrected and both full Backend groups passed on rerun.
- REST/MySQL: 12 lifecycle and scope checks, with eight concurrent deliveries inserting one row. All 134 legacy events matched the pre-V41 checksum. The separate Store checkout browser run verified quote, order history, staff readback and cancellation. Hosted CI was not run. The inherited auth-session fixture still stops at the initial homepage check.
- Fixture preparation briefly used the older Checkout origin. Read-only follow-up confirmed three refresh sessions and one pending OTP registration on that demo. Its business-object counts stayed unchanged. The helper now targets the Phase 4 origin, and the isolated Phase 4 demo is ready for UAT.
