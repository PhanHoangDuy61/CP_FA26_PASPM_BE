# DEC-20261228-17 — Product priority and Store industry

Approved by the owner on 28 December 2026 for extension items 17 and 22. Local implementation on V45.

[DEC-20261116-02](../2026-11-16/DEC-20261116-02-p5-remove-legacy-product-fields.md) removed three legacy product fields. Those fields remain removed. In particular, stockPriorityScore remains rejected, the deleted PATCH stays deleted and the seasonal input still comes from seasons.

The new stockPriority is one Merchandiser-entered number in [0,1] for products that do not require expiry. The initial value is 0. The UI sends 0 when cleared. Show sellable units, units per day and estimated days to sell out. These figures help a person decide and never populate the input. The research experiments did not evaluate manual priority.

Use the active product's ACTIVE batches with positive remaining units and no expiry date or a date on or after the Store-local analysis day. No sellable stock gives effective STOCK U=0 while preserving the saved value. Replenishment restores it. Changing to required expiry preserves the saved value and selects EXPIRY. The existing rule against requiring expiry with undated batches remains.

W = 1 + λ × (α × U + β × M). Keep the exact FEFO ratio for EXPIRY, the highest active season weight M, the same λ bounds and the same two-decimal HALF_UP rounding. With λ=0, allow saving and explain that priorities currently leave W unchanged. Freeze the source and effective U in each new matrix row. The W2_EXPIRY_STOCK_SEASON_V1 hash covers both fields. Older payloads omit both. Keep existing stored JSON and hashes unchanged.

System Admin sets industry. New FOOD_BEVERAGE and COSMETICS products default to required expiry. FASHION, ELECTRONICS, HOUSEHOLD and OTHER default to optional expiry. The Store Admin can override the default per product. Industry only affects creation defaults, help and priority presentation order. Existing Stores start as FOOD_BEVERAGE. Omitted industry on update preserves the previous value.

After Phase 1, introduce a separate stock list and mode for Priority Layout A under a new policy version. Include the list in COMBINED when populated. Rank active sellable optional-expiry products with positive priority by descending saved value then ascending product ID. Keep the frequency baseline unchanged.

## Additions after the Phase 2 review (approved by the owner on 28 December 2026)

- **Stock held by an order.** It still counts as sellable for the priority; only checkout subtracts it. The 15-minute limit applies only while the order is `PENDING_PAYMENT`. After the Store accepts an unpaid order, the hold stays until the order is completed or cancelled.
- **Inactive product.** Effective U stays 0 and the saved value is kept. Staff see the real stock, not called sellable, with "Product is inactive: priority is not applied".
- **Industry values.** Only the documented names are accepted. A number returns 400.
- **Demo seed.** `team_demo_electronics.sql` refuses to run until the caller sets `@confirm_demo_seed = 'YES'`. The confirmation is good for one run, and the file never writes into a Store that already exists.
- **Stock list in Layout A, first part.** Policy `PRIORITY_SECTIONS_V2` returns the list as suggestions. Placing these Products in a layout section needs a new zone, zone limits and a migration, which the owner has not decided yet. **Decided later the same day:** see [DEC-20261228-18](DEC-20261228-18-stock-priority-section.md).
