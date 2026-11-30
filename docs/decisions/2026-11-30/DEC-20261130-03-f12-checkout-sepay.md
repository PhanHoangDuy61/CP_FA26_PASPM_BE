# DEC-20261130-03 — F12 checkout, orders and SePay transfer

| Field | Value |
|---|---|
| Date | 2026-11-30 (Asia/Ho_Chi_Minh) |
| Source | Explicit PO approval in the task conversation |
| Status | OWNER_DECISION; implementation on `Duy/feat/f12-sepay-checkout` |
| Number | `-03`; checked `origin/dev` and every fetched remote branch for same-day DEC/ROC collisions |
| Related | F02, F04, F09, F10, F12; migration V34 |

## Decisions

1. F12 is a separate feature. F09 public browsing and F10 cart behavior do not change. F10 remains an estimate, never a quote, stock hold, order or payment record.
2. SePay receiving account configuration is per Store. The MVP may use one demo Store/account; accounts are not shared across Stores without explicit allocation/reconciliation.
3. Checkout requires an authenticated `END_CUSTOMER`; no guest checkout. The Store comes from the authenticated Store slug, never a request field.
4. A checkout quote is valid for five minutes. On order creation, the server revalidates the cart/version, standard price, Product/campaign/bundle discounts and sellable stock. A changed total returns a recoverable conflict; the backend must not create an order at a new amount without customer re-confirmation. A zero-total quote cannot create an order (`ZERO_TOTAL_NOT_PAYABLE`).
5. Successful order creation snapshots product, price, discount, cost and display facts and holds FEFO inventory for 15 minutes. A reservation is capped at the end of the Store-local expiry date (`Asia/Ho_Chi_Minh`) of its allocated batches. Official `remaining_quantity` is reduced only after exact payment confirmation. F02 batch updates that would invalidate an active reservation are refused; updates that preserve all held quantity and eligibility remain allowed.
6. Order fulfillment and payment state are separate. Fulfillment is `PENDING_PAYMENT → CONFIRMED → PREPARING → READY → COMPLETED`; unpaid orders may end `CANCELLED` or `EXPIRED`. Store Admin and Merchandiser update progress; only Store Admin sets `COMPLETED`. MVP completion means Store-confirmed pickup/receipt; no delivery address or shipping workflow is included.
7. Payment attempts, inventory reservations and webhook events have separate monotonic state machines. Idempotency keys protect order/attempt/cancel/progress/refund/reconciliation operations. Cart version and order expectedVersion guard concurrent changes.
8. Only a verified incoming transfer with exact Store account, attempt reference and amount, an active reservation and a unique provider transaction ID is automatically confirmed. Short/overpayment, multiple payment, outgoing transfer, wrong account/reference and late callbacks go to manual review; they never auto-set PAID or auto-refund.
9. Store Admin handles Store-attributed reconciliation cases and manual refunds. System Admin handles only unassigned provider events. Reconciliation is audit-only and cannot settle an order. Manual refund records include operator, amount, time, reason and reference; automated refund is outside MVP.
10. Create one F04 `COMPLETED` sale transaction per order only when Store Admin confirms `COMPLETED`. Store actual discounted price and preserve the current F04/F03 eligibility rule: only `COMPLETED` with every unit price at least unit cost is F03-eligible. Do not mutate historical F04 rows, F03 snapshots, F05 mining or historical reports.
11. F04 currently constrains one transaction item per Product, but F10's line discount totals may not divide evenly into a scale-2 unit price. V34 removes that uniqueness constraint for new F12 sales, permits price-tier rows for the same Product, preserves all old rows, and F03 aggregates F12 unit rows by Product using exact summed margin before building its utility matrix.
12. Use HMAC-SHA256 for SePay webhook authentication when supported/configured; otherwise use the strongest authentication supported by the verified account contract. Do not assume a payload, header or success response until verified with the account owner. The webhook endpoint fails closed before configuration. Provider transaction ID is unique. Webhook event persistence precedes success acknowledgement; callbacks do not call an external provider synchronously.
13. No live SePay transaction is authorized by this decision. Verify the actual account/bank type, webhook schema/auth header and VA API with the account owner. If no sandbox is provided, use the test-webhook facility first; perform a real transfer only with explicit account-owner permission.

## Consequences

- Add F12 APIs for quotes, customer orders/payment attempts/cancellation, Store order progress/account setup, webhook receipt, reconciliation and manual refunds.
- Add Flyway V34; keep V1–V33 immutable.
- Update F04's reader so duplicate F12 transaction-item price tiers aggregate into one F03 Product input without altering any stored history or eligibility rule.
- Configure all provider secrets through environment variables; never store them in migration, sample files, logs or source.
