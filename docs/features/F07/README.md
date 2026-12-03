# F07 — Layout simulator

**Status:** Implemented API; capacity amendment is on an unreleased feature branch.

F07 creates a campaign with an immutable frequency-ranked Layout A and an editable, per-product Layout B. B can carry F06 recommendation provenance or use manually selected products. The layout is validated against the campaign snapshot, current product eligibility, zone capacity and product uniqueness.

## Current capacity decision

Under [DEC-20261201-01](../../decisions/2026-12-01/DEC-20261201-01-layout-capacity-77.md), defaults are:

| Zone | Maximum blocks | Maximum products |
|---|---:|---:|
| BANNER | 5 | 5 |
| BUNDLE | 6 | 24 |
| CROSS_SELL | 3 | 12 |
| FBT | 3 | 12 |
| PROMOTION | 6 | 24 |
| BASELINE | 77 | 77 |

The five editable B zones total 23 blocks and 77 product placements. A product can appear in multiple blocks and zones, once per block. Saved placements have stable IDs. Equivalent complete BUNDLE, FBT and CROSS_SELL groups make the revision invalid for Mark Ready and campaign selection. CROSS_SELL equivalence preserves the anchor and targets. Duplicate groups can be saved for correction in DRAFT. See [DEC-20261203-03](../../decisions/2026-12-03/DEC-20261203-03-layout-duplicate-recommendation-groups.md). Capacity counts placements; utility counts distinct products. New Layout A baselines use the existing top-K frequency rule with K equal to the BASELINE product capacity (77 by default). Existing layouts and revisions are not rewritten. All capacities remain environment-overridable.

## Contracts

- [F07/F08 API contract](../../api/F07_F08_LAYOUT_CAMPAIGN_API.md)
- [Frontend handoff](../../frontend_handoff/F07_F08_HANDOFF.md)
- [F07/F08 schema](../../architecture/F07_F08_LAYOUT_CAMPAIGN_SCHEMA.md)

## Campaign review

For a PUBLISHED campaign the Store Admin can review the selected layout and optional simulation before activation or rejection. Rejection returns the campaign to DRAFT with immutable feedback linked to the selected A or B revision. The Merchandiser can correct the campaign, select a layout with a new decision, and republish. Both Store staff roles can read past feedback. [DEC-20261203-04](../../decisions/2026-12-03/DEC-20261203-04-campaign-reject-feedback.md)
