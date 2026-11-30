# DEC-20261129-01 — Campaign promotions and complete bundle discounts

| Field | Value |
|---|---|
| Date | 2026-11-29 (Asia/Ho_Chi_Minh) |
| Source | Explicit Product Owner approval in the task conversation, reported by the requester |
| Status | OWNER_DECISION; implementation and documentation on `Duy/feat/promo-bundle-discounts`, not merged |
| Number | `-01`; before creating this record, the task checked `origin/dev` and all fetched remote branches for same-day DEC/ROC collisions |
| Related | F02, F03–F05, F07/F08, F09, F10; migrations V32/V33 |

## Decision

1. F02 `sellingPrice` is the standard price. A promotion is a separate campaign offer and never overwrites it.
2. F04 `transaction_item.unit_price` remains the price actually paid in that historical transaction. F03 eligibility and F05 Mining continue using the recorded transaction values; no promotion is applied retroactively.
3. Product offers support percentage or fixed-amount discounts. Bundle offers support percentage or a fixed bundle price. Percentage is bounded from 0 to 100; money is stored at scale 2 and a final price is never negative.
4. The reference price and cost are frozen when a campaign is activated. A below-cost offer requires Store Admin authority, explicit activation confirmation, and a persisted reason/approver for audit.
5. Merchandisers configure promotions and layout; Store Admins activate campaigns. Introduce a distinct, configurable-capacity `PROMOTION` zone. Product offers target a product placement there; bundle offers target a concrete `BUNDLE + blockNo`.
6. Offers do not stack. A publish/activation conflict for intersecting effective periods on a shared Product is rejected with a machine-actionable conflict, not resolved by silently choosing one.
7. An offer is effective only while its campaign is ACTIVE and `startsAt <= now < endsAt`. Instants are compared in UTC; Store-local calendar behavior remains `Asia/Ho_Chi_Minh`.
8. While a Product offer is effective in an ACTIVE campaign, its standard F02 selling price cannot be changed. End/update the campaign, create a revision and activate it again before changing that price.
9. Each bundle add creates a separate group with expected and actually added component quantities. Only complete groups receive a bundle discount. A component added later as a normal item does not repair an earlier partial group. A complete group represents one bundle set; surplus cart units do not receive its discount. Product offers may apply to independent units not attributed to bundle groups.
10. When a bundle contribution is reduced or removed, re-evaluate the groups and revoke discounts for any group that becomes incomplete. Recalculate cart prices on reads and changes. Cart values are temporary estimates; there is no reservation, checkout or payment.
11. F08 offline replay remains a historical simulation. It is not a revenue forecast or evidence that promotions caused increased sales. Any future scenario model must be explicitly labelled as an assumption.

## Consequences

- V32 adds the campaign offer table, including activation-frozen price and below-cost audit fields, and the PROMOTION zone.
- V33 records per-add bundle groups and component contributions; cart API responses add promotion estimate fields.
- F09 gains only public, effective offer display fields. F10 computes cart discounts server-side and preserves current stock, cap 99, If-Match, Store isolation and event semantics.
- F04 transaction imports, F03 snapshots, F05 mining and historical F08 reports remain unchanged.
