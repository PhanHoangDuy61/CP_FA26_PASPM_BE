# DEC-20261203-03 — Equivalent recommendation groups in Layout B

Source: Product Owner's Phase 1 UAT correction request on 2026-12-03. Phase 1 remains pending final UAT.

Product Reuse from [DEC-20261203-02](DEC-20261203-02-layout-product-reuse.md) remains valid. The application compares complete groups within one Layout B revision.

- BUNDLE and FBT compare sorted distinct Product IDs within their respective types. For example, BUNDLE `A + B` and `A + C` are valid together. BUNDLE `A + B` and `B + A` conflict. BUNDLE `A + B` and FBT `A + B` can coexist. Groups with fewer than two Products are outside this comparison, and the separate BUNDLE minimum still applies.
- CROSS_SELL compares the anchor and sorted distinct targets. `A → B` and `B → A` can coexist. All placements must share a non-null F06 CROSS_SELL source anchor for the block to be anchored, matching F09. The anchor itself is excluded from the target set. An anchored block with an empty target set is incomplete. A manual or mixed-source block without anchor consensus compares its full Product set with other unanchored CROSS_SELL blocks.
- Position, recommendation IDs, placement IDs, mining runs and provenance beyond the anchor have no effect on equivalence. BANNER and PROMOTION use their existing rules.

A duplicate may be saved for later correction in a DRAFT. Save and preview report the conflict and identify both blocks. Automatic insertion of equivalent initial recommendations is rejected. Mark Ready and selected-layout transitions enforce the rule on the server. An eligible selected Layout A remains available.

A historical layout and its replay reports remain read-only. The current live campaign remains active if rollback would restore a historical duplicate Layout B and returns `409`. Already active historical campaigns continue serving their saved layout until an authorized lifecycle transition. The rule requires no migration.
