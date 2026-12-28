# DEC-20261228-01 — Recommendation groups, rules V2 and evidence

| Field | Value |
|---|---|
| Date | 2026-12-28 (Asia/Ho_Chi_Minh) |
| Source | Product Owner (Nguyễn Minh Khôi, Team Leader / acting Product Owner): approved extension specification of 2026-12-28, items 1–13, and its amendments of the same day |
| Status | OWNER_DECISION |
| Replaces | The "exactly one" rule in point 3 of [DEC-20261125-06](../2026-11-25/DEC-20261125-06-f10-f11-mvp-contract.md); the default thresholds and rule version `F06_RULES_V1_1` |

## Decision

### One group is one recommendation

1. A group is the same frozen data (snapshot, frozen input, threshold), type, product set and main product. The policy version and the rule version are **not** part of its identity. A run with identical frozen data and threshold reuses the recommendations of an earlier run.
2. A new policy or rule version never brings back a rejected group and never makes a second copy of an approved or pending one. After a policy or rule change the Merchandiser can generate again from the same run; only groups that were not recorded before are added.
3. Records made with the old identity are recognised. Their copies are kept. When copies of one group have different statuses, the latest review decision counts; copies without a review never override it.
   - **Known limit, accepted by the Product Owner on 2026-12-28:** when one copy is approved and another copy of the same group is rejected later, the approved copy stays usable and still counts for `MINED`. This concerns only data created before this decision, because a group no longer gets a second copy.
4. A storefront bundle is `MINED` when the complete block matches **at least one** `APPROVED` BUNDLE recommendation of the same Store and snapshot that is ready for use now. Otherwise it is `MANUAL`.

### Rules `F06_RULES_V2`

| Type | Condition (exact counts) | Default |
|---|---|---|
| BUNDLE | 2 to `maxBundleSize` products and support count ≥ `minSupportCount` | 4 / 2 baskets |
| FBT | At least 2 products, support count ≥ `minSupportCount` and support ratio ≥ `minSupportRatio` | 2 baskets / 0.01 (was 0.05) |
| CROSS_SELL | Support count ≥ `minSupportCount`, confidence ≥ `minConfidence` and lift > 1 | 2 baskets / 0.50 |
| BANNER | One of the first `bannerTopN` groups of the run by frozen weighted utility; ties follow the product key | 20 |

5. Without transaction evidence BUNDLE, FBT and CROSS_SELL are skipped with a reason.
6. FBT and CROSS_SELL blocks of a layout need at least two different products, like BUNDLE blocks. A shorter block can stay in a draft, but the layout cannot be made ready, simulated or activated. A running campaign keeps showing.
7. 2 baskets, 1% and 20 are adjustable team defaults. **They have no published basis.** Lift > 1 has a fixed meaning (bought together more often than by chance) and is not a setting.
8. A Store that saved its own policy keeps every saved threshold, for example FBT 5%. The new conditions (lift > 1, support count for BUNDLE and CROSS_SELL, top N BANNER) apply to every Store.
9. Existing recommendations are never changed, rejected or deleted by the new rules. They are labelled "Created under older rules". Pending ones that do not meet the present rules are left out of the default review list, with a count and a filter to show them. Approved ones stay usable.

### Evidence

10. Lift, bond, the lowest pair lift, the label and one or two plain sentences are computed from the frozen baskets and frozen weights of the recommendation's own snapshot, and stored in a separate table (V44). Older and reused recommendations get them too. "Not available" is shown only when the frozen source is missing or fails its integrity check.
11. Labels: co-purchase evidence = support count ≥ 2 and every pair has lift > 1; priority = at least one product with frozen W > 1. Both `HYBRID`, only co-purchase `BEHAVIOR`, only priority `BUSINESS`, neither `VALUE_ONLY`. Bond is shown and never filters.
12. Skip reasons and counts are stored with each generation: groups first, checks second. Generations before this decision show "Not available"; nothing is calculated afterwards.
13. Statistics per run: a group is *used* when it has at least one recommendation other than BANNER, and counts once. Created and reused recommendations are counted separately. Approval rate = approved / (approved + rejected).
