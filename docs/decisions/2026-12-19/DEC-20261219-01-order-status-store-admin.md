# DEC-20261219-01 — Store Admin-only order status and enforced order transitions

Source: explicit Product Owner decisions in the PASPM backend session on 2026-12-19 (Nguyễn Minh Khôi, acting PO). Refines [DEC-20261208-01](../2026-12-08/DEC-20261208-01-layout-and-pickup.md) and [DEC-20261130-03](../2026-11-30/DEC-20261130-03-f12-checkout-sepay.md).

## Decision

1. `PATCH /api/store/orders/{orderId}/status` is `STORE_ADMIN` only. `MERCHANDISER` gets 403 and keeps read-only access to `GET /api/store/orders` and `GET /api/store/orders/{orderId}`. The recommendation policy (`PUT /api/recommendations/config`) stays `STORE_ADMIN`.
2. Transitions are enforced by payment state. Any other request (skipping a step, moving backward, repeating the current state, an unknown value) returns `409 ORDER_STATUS_CONFLICT` and changes nothing. The `expectedVersion` check (`409 ORDER_VERSION_CONFLICT`) and the `Idempotency-Key` replay behaviour are unchanged.

| Order | Allowed transitions (Store Admin) |
|---|---|
| Unpaid (`UNPAID`, pay at pickup) | `PENDING_PAYMENT → PREPARING → READY → COMPLETED`; `PENDING_PAYMENT`, `PREPARING` or `READY → CANCELLED` |
| Paid (`PAID`, historical online transfer) | `CONFIRMED → PREPARING → READY → COMPLETED` |
| Terminal | `COMPLETED`, `CANCELLED`, `EXPIRED`: no transition |

3. `READY → COMPLETED` on an unpaid order does atomically what pay-at-pickup completion did before: it consumes exactly the held batch allocation, sets payment `PAID` with `paid_amount = total_amount`, and creates exactly one F04 sale. `PENDING_PAYMENT → COMPLETED` is no longer allowed.
4. Online payment states and code (`CONFIRMED`, payment attempts, the SePay webhook, reconciliation) stay as they are; the PO will implement online payment next.

## Holds and cancellation (PO answers in the same session)

- **Hold lifetime.** A new order still holds stock for at most 15 minutes, capped at the Store-local batch expiry boundary. `PENDING_PAYMENT → PREPARING` requires an unexpired hold; an expired pending order is marked `EXPIRED` (as the customer read path already does) and the request returns 409. Once an unpaid order is `PREPARING` or `READY`, its hold no longer expires: it stays counted as held stock until the order is `COMPLETED` or `CANCELLED`. At completion the held batches must still be `ACTIVE` and unexpired, otherwise `409 INSUFFICIENT_SELLABLE_STOCK`, and the Store Admin can cancel the order.
- **Cancellation.**
  - Customer: unchanged. The owning `END_CUSTOMER` may cancel only an unexpired, unpaid `PENDING_PAYMENT` order.
  - Store Admin: may cancel an unpaid `PENDING_PAYMENT` (unexpired), `PREPARING` or `READY` order with `status=CANCELLED`.
  - Both release the `HELD` reservation (`RELEASED`) and expire pending payment attempts. Stock was never deducted, so nothing is returned to the batches. Paid orders cannot be cancelled through this endpoint (refunds stay a separate audit record).

## Consequences

- No schema migration; no request or response shape change. MERCHANDISER callers of the PATCH route now get 403 (breaking for that role only).
- Campaign revenue (F11) treats the Store Admin completion as the payment time of a pay-at-pickup order. Orders paid by transfer still need the SYSTEM settlement row.
- Hold allocation stays FIFO by `received_at`, then `batch_id` (DEC-20261208-01); this decision does not change it.
