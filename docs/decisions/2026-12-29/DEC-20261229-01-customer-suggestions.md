# DEC-20261229-01 — Suggestions on customer home

**Status** — Amended by DEC-20261230-04.
Accepted on 29 December 2026 for Phase 3, including the U1–U20, Q1–Q5 and copied-tab decisions.

## Context

An approved group describes products that can be related even when a complete combo cannot be sold. A shopper should be able to see available products without a false claim about purchase history. The campaign owner controls the feature and the shopper can opt out. All numeric cutoffs below are team defaults.

## Decision

Keep EFIM, W, F06 labels, the four recommendation types, the approval process and the saved layout unchanged. The Merchandiser opts in on a versioned DRAFT. V47 defaults both switches to false. Enabling Buy again requires personalisation. Its initial default is true for FOOD_BEVERAGE and COSMETICS. A settings edit keeps decisions and simulations.

**U1 exception to DEC-20261228-01.** Only the F09 suggestion read bypasses the whole-group readyForConsumption flag. Match the active campaign's mining run through recommendation_source and require approval at publication or earlier and still current. Use BUNDLE, FBT and forward CROSS_SELL even outside the layout. Check public status and sellable stock of each offered product and level 2 reference now. A public starting product may be sold out. A missing member must never make another product unavailable here. A suggestion has no combo price.

Use at most ten distinct public starts in this Store. Process newest cart lines, then newest views, then latest eligible purchases. Exclude the entire cart and viewed list from For you, even beyond the cap. The authenticated subject alone supplies the cart and orders.

1. Rank direct candidates by start kind, count of starts in the group, evidence, frozen target W, recency of start, F06 rank and product ID. Deduplicate by best source. Keep three per start and eight overall. HYBRID or BEHAVIOR with at least five supporting baskets earns “Bought together with X”. Otherwise use “Picked by the store to go with X”.
2. If fewer than four were selected, use at most two related candidates. A start qualifies when none of its direct targets is displayed, including after another start's cap. Require evidence and name the actual same-category reference A in “Bought together with A, another {category} product”. Sort by kind, support, target W, start recency, F06 rank and product ID. Skip this level for ELECTRONICS and OTHER.
3. Fill to four with “Also in {category}” by frozen W, snapshot baskets and product ID. A previously cut candidate may return. Both fallback levels exclude absent categories and categories covering more than half the active catalogue. Without a run only level 3 applies. Missing weights and basket counts default to 1 and 0.

Use COMPLETED and PAID orders from the inclusive preceding 90 days by completed_at, excluding any refund. Purchased starts cannot suggest other prior purchases. Cart and viewed starts can. Level 3 excludes prior purchases even with Buy again disabled. Q6 keeps viewed purchases in Buy again. Exclude only products in the cart, unsellable products and those already shown in For you. Buy again ranks remaining eligible products by distinct order count, most recent purchase and ascending ID, up to eight. It never depends on EFIM.

## Privacy and limits

Guest views stay in the current tab's sessionStorage. A browser may copy the list on tab duplication. Only the tab performing direct sign-in transfers its own list once. Other tabs discard their copies on seeing the sign-in. Two people sharing one open tab may see the same guest list. Account views expire after seven days inclusive, with ten distinct products per Store. Sign-out clears views. A view before the setting is known can be missed. Opt-out clears history and stops suggestion calls. An unavailable session, staff role or request failure must leave shopping usable.

Never log or retain submitted views on the server. Signed keys bind a suggestion event to a Store, campaign, layout revision, section and product. Keep event counts separate from the four recommendation totals. Each event has a timestamp and no customer or cart ID. Someone with database access could still correlate timestamps with orders. Counts do not establish a sales effect.
