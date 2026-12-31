# DEC-20261228-18 — Stock Priority section

**Status** — Withdrawn by DEC-20261230-03.
Approved by the owner on 28 December 2026. Local implementation on V46, for `dev_v2` only.

- The zone STOCK and the campaign mode STOCK_ONLY behave like the Expiry and Seasonal sections, in Layout A and in Layout B. A campaign with only STOCK products can be created, made ready and activated.
- The allowed products are the Stock Priority list of [DEC-20261228-17](DEC-20261228-17-stock-priority-and-industry.md): active, no required expiry, saved stock priority above 0, sellable stock. They are checked again at Mark ready and at activation. A product that has left the list for any reason stops the action.
- The default limit is 8 products in 1 group. A saved capacity policy keeps its values and gets this default. The policy is one row for the whole system, not one per Store. The total limit does not change.
- Staff see "Stock Priority". Customers see "Store picks" and never the words stock priority, overstock or the score.
- An out-of-stock or inactive product is not shown to customers.
- Old layouts, campaigns and their evidence stay unchanged.
- The public Store gains one field, `industry`. A Store outside food and beverage without its own banner gets a neutral default picture.
