# DEC-20261201-01 — Layout capacity 77 for F07/F08

| Field | Value |
|---|---|
| Date | 2026-12-01 (Asia/Ho_Chi_Minh) |
| Source | Explicit Product Owner approval in this session |
| Status | OWNER_DECISION — implementation on branch `Duy/feat/f07-layout-capacity-77`; not merged |
| Related | [DEC-20261119-06](../2026-11-19/DEC-20261119-06-layout-caps-topk-baseline-equal-size.md), [F07/F08 API](../../api/F07_F08_LAYOUT_CAMPAIGN_API.md), [F07/F08 handoff](../../frontend_handoff/F07_F08_HANDOFF.md) |

## Decision

1. Replace the default F07 capacities with the following `maxBlocks` / `maxProducts` values:

   | Zone | max blocks | max products |
   |---|---:|---:|
   | BANNER | 5 | 5 |
   | BUNDLE | 6 | 24 |
   | CROSS_SELL | 3 | 12 |
   | FBT | 3 | 12 |
   | PROMOTION | 6 | 24 |
   | BASELINE | 77 | 77 |

   Every value remains environment-overridable through the existing `PASPM_LAYOUT_MAX_BLOCKS_<ZONE>` and `PASPM_LAYOUT_MAX_PRODUCTS_<ZONE>` settings.

2. The editable Layout B zones therefore allow at most 23 blocks and 77 product placements in aggregate. The existing one-product-per-layout rule still applies.
3. New Layout A baselines use the existing `F07_BASELINE_V2` top-K frequency rule with K = 77 by default. Increase both BASELINE block and product capacity so the generated baseline is valid up to that size.
4. `OFFLINE_REPLAY_V2` continues comparing B with the first N products in A, where N is the distinct product count in B. If the snapshot has fewer products than B, existing `nExceedsBaseline` behavior remains.
5. Existing campaigns, layouts, revisions, and reports remain unchanged. The new capacities affect newly created campaigns and validation of current B edits under the configured policy.

## Rationale

The previous B zone capacities allowed up to 15 blocks and 51 product placements, while baseline A was capped at 35. Raising the B caps by about 50% provides more room for merchandising. Setting baseline A to 77 aligns its maximum size with B, allowing the equal-size replay to use a matching top-N baseline when the snapshot contains enough products.

This amends only the capacity values in DEC-20261119-06. Baseline ordering, immutability, utility calculation, replay formulas, and historical records do not change.
