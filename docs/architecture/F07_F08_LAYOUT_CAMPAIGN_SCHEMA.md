# F07/F08 layout and campaign schema

V23 owns the layout/campaign base schema. V32 adds `campaign_promotion` and the PROMOTION placement zone; V33 adds per-add bundle groups and component contributions; V35 adds `campaign.source_mining_run_id`. V1–V31 remain unchanged. Deploy environments apply V32/V33 through the normal Flyway process before using the promotion/cart pricing behavior.

## Tables and invariants

- `campaign` is Store- and utility-snapshot-scoped. V35 adds the nullable, code-immutable `source_mining_run_id` (Store-safe FK `(store_id, source_mining_run_id) → mining_run(store_id, run_id)`, index `ix_campaign_source_run`): the Analysis the campaign was created from, whose Snapshot equals `utility_snapshot_id`. It is NULL for legacy campaigns and never back-filled (DEC-20261130-04). It stores A/B IDs, selected layout, decision/report link, lifecycle, optimistic version, actors and lifecycle timestamps.
- `storefront_layout` is unique per campaign role and bound to the same Store/snapshot as its campaign. A and B are distinct. A is immutable in service operations; B can be edited only while DRAFT.
- `layout_placement` is Store/layout/snapshot/product-scoped, references a same-Store/snapshot recommendation when present, and has unique product and zone-position constraints.
- `storefront_layout_revision` stores immutable placement JSON and SHA-256 per layout version. Simulation report-layout rows reference the exact revision version.
- `comparison_report` is immutable evidence with source namespace, date range, dataset hash, sample count, algorithm and assumptions, simulated marker, runner and timestamp. `comparison_report_transaction` persists evaluation transaction IDs.
- `campaign_history` records status transitions and the previously active campaign for rollback.
- `campaign_promotion` stores draft offer rules and activation-frozen reference price, reference cost, final price, period, below-cost reason/approver and version. PRODUCT offers target a PROMOTION placement; BUNDLE offers target a `BUNDLE + blockNo`.
- `shopping_cart_bundle_group` records one attempt to add a bundle, its exact campaign/layout/revision/block and optional offer. `shopping_cart_bundle_component` records required and actually added quantity per Product. A partial group stays incomplete; a later ordinary add does not repair it.
- Withdrawal clears the selected-layout decision in the same versioned update; the report itself remains immutable and available for audit.
- Composite foreign keys preserve Store/snapshot/campaign/layout/recommendation/product boundaries. Report-layout foreign keys bind each metric row to the exact layout revision that was evaluated.
- There is no unique index that can safely encode “at most one ACTIVE campaign per Store” while retaining campaign identity. Activate and rollback therefore lock the owning Store row and perform transitions in one database transaction.
- Current recommendation eligibility is not persisted as timeless truth. Eligibility is checked live for preview and again before READY, publish, activation, decision, and rollback; invalid saved blocks remain visible and block those actions.

## Simulation data provenance

The report dataset consists of F04 `COMPLETED`, `f03_eligible=TRUE` transactions in the inclusive Store-local date range. The range must begin strictly after the snapshot's `range_end`; the service also excludes transaction IDs in `utility_matrix_item` for that snapshot. Distinct transaction IDs are the split key, not basket contents. The hash is SHA-256 over source namespace/version, Store, snapshot, date/time range, split description, and ordered transaction/item IDs and price/cost/quantity values. The evaluation IDs are stored separately to support audit. Existing product/transaction evidence is not copied into a second mining dataset.

Baseline A ranks products by the count of distinct transactions in the snapshot that contain each product, descending, with `product_id` ascending as the deterministic tie-break. The frequency ranking is separate from the weighted utility score shown by F07.

## Configuration and operations

Shared capacity is configured in `paspm.layout.max-blocks-by-zone` and `paspm.layout.max-products-by-zone`; absent entries are intentionally unbounded. Both F07 and the F09 active-layout reader use `GET /api/layouts/policy` and the same rule component. No default capacities are invented by this migration.

The PROMOTION zone cap is environment-configurable (default 4 blocks / 16 products). F10 recalculates eligible discounts on reads/writes; group reductions and deletions revoke contributions newest-first. Cart values are estimates, not reservations or checkout prices.

Apply with the project's normal Flyway startup/upgrade procedure. There is no new worker or external dependency; preview, simulation, and lifecycle requests run synchronously. H2 migration verification is executed; MySQL 8.4 is NOT RUN in this change. See [F07/F08 API contract](../api/F07_F08_LAYOUT_CAMPAIGN_API.md), [F10 API contract](../api/F10_BUNDLE_CART_API.md), and the [focused schema diagram](../diagrams/mermaid/layout-campaign-erd.mmd).

## Phase 3 schema extensions (V39 and V40)

V39 seeds the shared `LAYOUT_CAPACITY_POLICY` row in `system_configuration`. Each new layout is evaluated independently with the current total and section capacities. The version controls concurrent policy updates.

V40 records the campaign source, priority mode, and Store-local reference date. It allows a nullable snapshot on a genuinely operational campaign, its Layout A and its placements, with additional same-Store and same-campaign foreign keys covering these nullable paths. Layout revisions store priority evidence separately from the original placement array. Historical campaign types are identified by a null source and retain their original layouts and replay semantics.

New analysis comparisons use `OFFLINE_REPLAY_V5`, a single historical cohort, and the actual saved membership on each side. The earlier equal-size comparison remains historical. The methods answer different questions because layout size and composition can vary together in V5. Track that caveat in the Phase 7 RQ3/H3 work.
