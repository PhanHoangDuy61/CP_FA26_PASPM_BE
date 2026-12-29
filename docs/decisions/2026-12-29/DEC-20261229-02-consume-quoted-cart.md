# DEC-20261229-02 — Consume the quoted cart at order creation

Accepted on 29 December 2026 after the Phase 3 review.

A completed purchase could remain in the cart and suppress repeat purchases. The product owner chose order creation as the point at which items leave the cart for both pay at pickup and simulated or live bank transfer.

Checkout serializes confirmations and cart edits on the customer row. Check idempotency before reading the quote. A matching retry returns the original order without changing a newer cart. Check Store, customer, cart identity, version and pricing before reserving inventory. In the same transaction delete lines, bundle components and groups for the quoted Store cart and advance its version once. Keep its identity. This automatic operation emits no customer CART_CLEARED event. A failure rolls back both order and cart changes.

Cancellation and expiry never recreate a cart or overwrite subsequent edits. The shopper can add products again. Prices, reservation, payment and fulfillment rules stay unchanged. Existing tables and locks suffice.
