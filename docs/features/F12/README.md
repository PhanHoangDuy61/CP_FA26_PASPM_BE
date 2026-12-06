# F12 — Checkout, Orders and SePay Transfer

**Status:** F12 checkout and the confirmed SePay Test Mode HMAC webhook adapter are implemented on the current feature branch; production SePay readiness is not established.

## Scope

F12 converts the estimated F10 cart into a server-priced quote, creates an order with a 15-minute stock hold, and processes SePay bank-transfer callbacks. It does not add guest checkout, shipping/delivery data or new F09/F10 cart semantics.

## Approved decisions

See [DEC-20261130-03](../../decisions/2026-11-30/DEC-20261130-03-f12-checkout-sepay.md). Key rules:

- Per-Store receiving account configuration; no cross-Store account sharing.
- Five-minute quote, authoritative repricing before order creation, and customer re-confirmation if total changes.
- FEFO batch holds for 15 minutes, capped at the Store-local expiry-day boundary; payment confirmation consumes held stock.
- Exact incoming transfer matches alone auto-settle. Mismatch/late callbacks require manual review.
- Order fulfillment/payment/attempt/reservation/webhook state machines are distinct and monotonic.
- F04 sales are created exactly once when Store Admin confirms the completed pickup/receipt, using the actual discounted amounts. Repeated transaction-item rows are permitted for a Product when cent allocation requires them; F03 aggregates F12 item rows by Product before matrix building.
- F10 cart totals remain temporary estimates; no cart fields or actions become a checkout guarantee.

## Contracts and implementation

- [API contract](../../api/F12_CHECKOUT_PAYMENT_API.md)
- [Frontend handoff](../../frontend_handoff/F12_HANDOFF.md)
- [State diagram](../../diagrams/mermaid/state-f12-order-payment.mmd)
- Flyway V34 adds quote, order, reservation, payment, reconciliation and refund tables; it also permits repeated same-Product F04 transaction item rows without rewriting existing history.

## Provider contract and readiness

The account owner confirmed the Test Mode JSON payload and HMAC-SHA256 mode. The adapter verifies the SePay signature/timestamp over the raw body, validates the transfer fields and routes exact matches through the existing F12 settlement service. The secret is supplied only through `SEPAY_WEBHOOK_SECRET`; the endpoint remains fail-closed when it is absent. Live credentials, live bank connectivity, real transfers and VA provisioning are not verified or claimed.
