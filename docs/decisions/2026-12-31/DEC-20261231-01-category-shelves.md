# DEC-20261231-01 — Automatic category shelves and related products

Accepted by the Product Owner on 31 December 2026, including the cart and fallback amendment.

Customers need useful products even when there are no applicable placements. These optional read models introduce no stored data, configuration, placement, recommendation generation, staff action or tracking. Q6 and the relative order of existing sections in Q7 remain in force. The formula, mining, For you and Buy again are unchanged.

## Ranking and access

Use the ACTIVE campaign snapshot, otherwise the latest READY snapshot in this Store (creation time, then ID descending). Read the registered live or archived matrix. Sum frozen weighted utility by product, assigning zero to missing products. Group current public, sellable products by their current ACTIVE category. Sum all qualifying members before truncating. Sort totals descending, then names and IDs ascending. Without a snapshot, order categories by name and ID. Reuse DEC-20261130-02 push-day and season eligibility, then newest product ID, with name and ID as ties.

S1 requires at least two qualifying categories. Show up to six, each with four to eight products. S2 can start from a sold-out product. S3 reads only the authenticated customer's Store cart and cycles through distinct categories in newest-line order. S2 and S3 show one to eight products and use “More from this store” when a category accounts for strictly more than half the public catalogue. They omit already displayed suggestions, and respectively the current product or cart items.

## Placement precedence

| Current page | Product detail | Signed-in nonempty cart |
| --- | --- | --- |
| FBT, cross-sell or both actually visible | Existing placements, related combos, S2 | Existing suggestions, S3 |
| Neither visible, approved matches | S4, S2, related combos | S4, S3 |
| No matches, no campaign or operational only | S2, related combos if present | S3 |
| Home unavailable | Only S2 | Only S3 |

Empty rows disappear. Visitors and empty carts receive no cart rows. S1 follows Buy again and precedes the product list with or without a campaign.

S4 takes up to eight unique sellable targets. Use approved groups from the campaign run reviewed by publication, first unplaced direct matches and then groups borrowed from another sellable product of the same category. Respect anchor direction. Borrow only with BEHAVIOR or HYBRID evidence from at least five baskets, in eligible industries, and without a dominant category. Exclude the viewed item and the customer's current cart. Use the existing group ordering without purchase history, category filler or interaction keys. These reads never expose internal ranking inputs.

## Consequences

Optional requests add read work and can observe different inventory revisions. Keep the last cart rows while reloading and filter overlaps again in the browser. A failed shelf must not block other content. A failed home read cannot establish eligibility for S4. Reuse public card prices and offers. No schema change or cache is needed.
