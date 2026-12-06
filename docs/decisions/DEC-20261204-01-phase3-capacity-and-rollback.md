# DEC-20261204-01 — Phase 3 capacity and rollback validation

Status: approved by the Product Owner on 2026-12-04.

- Apply the latest capacity policy at the next Publish, Activate or Rollback. On a failed transition, keep the currently active storefront and the original historical records.
- On rollback, recheck the restored layout's promotion structure and offer windows. Use the previously frozen price, cost and approval without recalculating them from the current catalogue.

## Approved addendum — P3-D15 and P3-D16

P3-D15 applies the effective total and per-section caps to Phase 3 A and B on Publish, Activate and Rollback. HTTP 409 identifies overflow. An invalid draft remains editable and saveable. Mark Ready is blocked until the layout is valid. A policy change leaves existing revisions, reports, history and the ACTIVE storefront intact. Failed activation or rollback leaves the current campaign and discounts intact.

P3-D16 revalidates layout and offer structure, current selling safety, conflicts and the original offer period before restoring a campaign. The reference selling price, cost, payable price and below-cost approval remain frozen. An expired offer or an offer on an unselected alternative stays ineffective. No offer dates are extended. Storefront, cart and checkout use the same frozen effective amount. Existing no-stacking, Bundle completeness, FEFO and checkout quote revalidation remain in force.
