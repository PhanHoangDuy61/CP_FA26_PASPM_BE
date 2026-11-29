# F10 — Bundle Cart

The current promotion branch includes the ordinary customer cart, bundle add, append-only storefront events, campaign promotion pricing and per-add bundle groups. This is branch documentation; it does not claim the feature is merged or production-ready.

- API contract: [F10 Bundle Cart API](../../api/F10_BUNDLE_CART_API.md)
- Frontend handoff: [F10 handoff](../../frontend_handoff/F10_HANDOFF.md)
- F09 storefront inputs: [F09 API](../../api/F09_STOREFRONT_API.md) · [F09 handoff](../../frontend_handoff/F09_HANDOFF.md)
- Promotion decision: [DEC-20261129-01](../../decisions/2026-11-29/DEC-20261129-01-campaign-promotions-and-bundle-discounts.md)
- Schema: Flyway [V31](../../../src/main/resources/db/migration/V31__f10_bundle_cart_and_events.sql), [V32](../../../src/main/resources/db/migration/V32__f07_f08_campaign_promotions.sql), [V33](../../../src/main/resources/db/migration/V33__f10_bundle_cart_promotion_groups.sql)
- Focused ERD: [layout and campaign/cart model](../../diagrams/mermaid/layout-campaign-erd.mmd)

## Invariants

- The cart is scoped by ACTIVE Store slug and authenticated END_CUSTOMER; writes keep If-Match, sellable-stock validation and the cap of 99.
- Each bundle-add call creates its own group and stores expected/added quantities per component. Partial groups do not become complete from a later ordinary Product add.
- Bundle discounts apply only to complete groups. Removing/reducing lines reconciles contributions newest-first and recalculates savings/subtotal. Product discounts only apply to independent units.
- Money stays scale 2 in storage and responses. VND display uses the established whole-đồng HALF_UP rule. Cart prices are estimates, not reservations or a checkout quote.
- No stock reservation, checkout, orders or payment are implemented.

## Verification

Current targeted local evidence is listed in the promotion branch record: `CartIntegrationTest` and `MigrationVersioningTest` use disposable H2 databases. MySQL 8.4 and hosted CI are NOT RUN unless the record explicitly says otherwise.
