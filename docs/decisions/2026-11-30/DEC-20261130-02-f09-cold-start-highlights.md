# DEC-20261130-02 — F09 cold-start highlights

Status: owner approved, implemented on feature branch.

When no active campaign exists, home returns rule-based product highlights independently of sales history. Every item is ACTIVE, not soft-deleted and sellable, with the existing public ProductCard.

- PUSH_PRIORITY: expiry-tracked products with an ACTIVE batch of positive remaining quantity, a non-null push day reached today and an expiry date on or after today. Deduplicate by Product, order by earliest qualifying expiry then productId. Limit 8.
- SEASONAL: product_season links to a season whose inclusive start/end dates contain today. Order by productId, limit 8.
- NEW_ARRIVALS: ordered by product id descending as the order in which products were added; there is no creation timestamp. Limit 8.

Store-local dates use the existing Asia/Ho_Chi_Minh default. Omit empty sections. Active campaign responses return an empty highlights array. Existing F03–F08 rules and campaign selection remain unchanged.
