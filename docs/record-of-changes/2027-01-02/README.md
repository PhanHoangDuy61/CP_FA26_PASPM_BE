# 2 January 2027

- [DEC-20270102-01](../../decisions/2027-01-02/DEC-20270102-01-cold-start.md) changes cold home ordering and category selection. Added a guarded beauty seed and Storefront and MySQL coverage.
- [DEC-20270102-02](../../decisions/2027-01-02/DEC-20270102-02-pickup-orders.md) adds automatic expiry and notifications, Store cancellation reasons, previews, filters and history. V49 is additive. Deploy the updated Store Admin cancellation form with the API. Covered by the order workflow tests on both databases.
- Review fixes for both decisions. One order that cannot be closed no longer stops the automatic expiry of other orders. An operational campaign without a snapshot keeps its shelf order. Store order filters use the existing indexes again. A blank cancellation note is stored as null. No contract or migration change. Covered on both databases.
