# DEC-20261230-01 — Capture contact for Store pickup

Accepted by the Product Owner on 30 December 2026 for F12.

The signed-in buyer may send someone else to collect the order. A live account lookup could show a later name or email and cannot capture order-specific instructions. Collect full name, Vietnamese phone and email at confirmation, with an optional plain-text note. Prefill editable account name and email without changing the account. Checkout remains pickup only, with no shipping fee, delivery address or guest path.

V48 adds nullable columns to the order. Write the snapshot in the order transaction and include its canonical values in replay equality. Leave old orders null. Require contact on new confirmations. Coordinate client and API rollout because older clients omit contact.

Only the owning customer and existing Store Admin and Merchandiser readers of that Store can read the snapshot on GET detail. Keep it out of other responses, payment instructions, notifications, reports, exports and logs. Keep the draft in page memory and freeze a pending submission for safe retry. See the [F12 contract](../../api/F12_CHECKOUT_PAYMENT_API.md).
