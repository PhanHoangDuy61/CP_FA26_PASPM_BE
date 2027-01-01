# DEC-20270102-02 · Pickup orders and automatic expiry

Accepted by the Product Owner. Extends DEC-20261219-01 and DEC-20261225-03. Retains DEC-20261230-01 and DEC-20261230-02.

Both payment methods reserve items for 15 minutes, capped by the earliest allocated batch deadline. For pickup this is the deadline for Store acceptance. The customer can collect later. Preparing and Ready have no acceptance timer. Existing status transitions, payments, FEFO, refunds, stock consumption and sale creation remain unchanged.

Every 30 seconds a worker selects up to 100 overdue pending orders. Each candidate has a separate transaction and a locking read with the same status and deadline conditions. Payment and staff changes serialize on the order. A lock conflict can be retried on a later sweep. Lists project the effective status before filtering and pagination. Detail reads can close overdue orders immediately. Only the winning transition records the system history entry, releases the hold and sends ORDER_EXPIRED to the owner. The late-transfer review path also emits the event when it closes the order. V43 already has a recipient, scope, event and milestone uniqueness constraint and an open event type column.

V49 adds nullable reason and note fields to status history and an index for the sweep. Store Admin cancellation requires a reason, with a nonblank note for OTHER. Retrying the same key requires the same target, reason and note. Old cancellations and customer cancellations have neither field. The timeline presents creation from the original order timestamp and transitions in recorded sequence. Actors are roles only. The current pickup location is separate from the customer contact, which remains visible only to the owner and same-Store Admin.

The order page consumes a tab-local redirect marker once. It contains only the destination, never the pickup contact. Customer filters apply on the server. A second, batched read supplies product previews for the page. Names and quantities come from the purchased lines, pictures from the current product.
