# DEC-20261226-01 · Personal notification inbox

Accepted by PO in the implementation conversation.

- Deliver Snapshot and Mining outcomes to the originating Merchandiser only. Route system engine failures separately to System Admin.
- Send unassigned reconciliation events to System Admin. For assigned cases, only the appropriate Store Admin receives the actionable event ID. System Admin receives a generic notice with no identifiers.
- Alert active Store Admins and Merchandisers once per batch and expiry date under F03 push-day rules. No daily repeat.
- Notification reads have no effect on payment, reservations, fulfillment, FEFO consumption or F04 sales. Read state belongs to the recipient in their role and Store scope.
- Durable inbox rows commit with business changes. Snapshot processing failures use a separate transaction after rollback. A fresh snapshot submission is a distinct operation because F03 does not supply a retry key.
