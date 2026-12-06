# F12 — Checkout, Orders and SePay Transfer API

F12 adds quote-based checkout and payment to the F10 cart without changing F09 storefront or F10 cart behavior. F10 prices, discounts and availability remain estimates; only a server-created, five-minute checkout quote and the resulting order snapshot represent the purchase price.

Decision: [DEC-20261130-03](../decisions/2026-11-30/DEC-20261130-03-f12-checkout-sepay.md). Frontend integration: [F12 handoff](../frontend_handoff/F12_HANDOFF.md).

## Scope, identity and isolation

- Customer operations require a Bearer JWT with role `END_CUSTOMER`. Guest checkout is not supported. The Store is resolved from the ACTIVE `storeSlug` in the path; no request body may select a Store or customer.
- Staff operations use the authenticated Store and require the role shown below. Another Store's order or payment event returns 404 after role authorization.
- Each Store has its own SePay receiving account configuration. The MVP has no delivery/address flow: the Store confirms pickup/receipt through the order lifecycle.
- Money remains VND, scale 2, stored in the quote/order snapshot. Display follows the F10 whole-đồng HALF_UP rule. Unknown JSON fields are rejected.

## Customer endpoints

| Method and path | Role | Request | Success |
|---|---|---|---|
| `POST /api/storefront/{storeSlug}/checkout/quotes` | END_CUSTOMER | No body | 201 `CheckoutQuote` |
| `POST /api/storefront/{storeSlug}/checkout/orders` | END_CUSTOMER | `Idempotency-Key`; `{"quoteId":123}` | 201 `OrderView`; same key and payload replays the original order |
| `GET /api/storefront/{storeSlug}/checkout/orders` | END_CUSTOMER | `page` (0), `pageSize` (20, 1–100) | 200 `Page<OrderSummary>` |
| `GET /api/storefront/{storeSlug}/checkout/orders/{orderId}` | END_CUSTOMER | — | 200 `OrderView` |
| `GET /api/storefront/{storeSlug}/checkout/orders/{orderId}/payment` | END_CUSTOMER | — | 200 `PaymentView` |
| `POST /api/storefront/{storeSlug}/checkout/orders/{orderId}/payment-attempts` | END_CUSTOMER | `Idempotency-Key`; no body | 201 `PaymentView`; retries with the same key replay the same attempt |
| `POST /api/storefront/{storeSlug}/checkout/orders/{orderId}/cancel` | END_CUSTOMER | `Idempotency-Key`; no body | 200 `OrderView`; only an unpaid `PENDING_PAYMENT` order can be cancelled |

`CheckoutQuote` includes `quoteId`, `cartVersion`, `currency`, `quotedAt`, `expiresAt`, `items`, `subtotal`, `savings`, and `totalAmount`. Each item carries `productId`, display name, quantity, standard `unitPrice`, total `discountAmount`, and discounted `lineTotal`. Cost, batch IDs, stock quantities and internal promotion evidence are not exposed.

`CreateOrderRequest` accepts only `quoteId`. The backend verifies quote ownership, expiry and cart version; locks and re-reads current cart, prices, promotions and sellable batches; then compares the recalculated total with the accepted quote. A changed total returns `409 CHECKOUT_QUOTE_STALE` with no order. The client must request a new quote and obtain customer confirmation. Insufficient stock returns `409 INSUFFICIENT_SELLABLE_STOCK`.

The order copies the accepted product, standard price, discount, actual line total, cost snapshot and display labels. It does not derive a price from a client-supplied amount. Zero-total orders are rejected with `409 ZERO_TOTAL_NOT_PAYABLE`; F12 does not create unpaid-for orders.

`PaymentView` contains `paymentStatus`, the current attempt (if any), `bankCode`, `accountNumber`, `accountName`, `amount`, `transferReference`, `transferDescription`, `createdAt` and `expiresAt`. It exposes only the receiving account deliberately configured for the order's Store. The frontend renders transfer instructions/QR from these server values; it must not calculate an amount or infer success from a redirect.

## Store staff and account configuration

| Method and path | Role | Request | Success |
|---|---|---|---|
| `GET /api/store/orders` | STORE_ADMIN, MERCHANDISER | `page`, `pageSize`, optional order `status` | 200 own-Store `Page<OrderSummary>` |
| `GET /api/store/orders/{orderId}` | STORE_ADMIN, MERCHANDISER | — | 200 own-Store `OrderView` |
| `PATCH /api/store/orders/{orderId}/status` | STORE_ADMIN, MERCHANDISER | `Idempotency-Key`; `{"expectedVersion":2,"status":"PREPARING"}` | 200 `OrderView` |
| `POST /api/store/orders/{orderId}/refunds` | STORE_ADMIN | `Idempotency-Key`; `{"amount":10000.00,"reason":"...","reference":"..."}` | 201 `RefundView` |
| `GET /api/store/payments/sepay/account` | STORE_ADMIN | — | 200 configured account or an unconfigured view |
| `PUT /api/store/payments/sepay/account` | STORE_ADMIN | `{"bankCode":"...","accountNumber":"...","accountName":"..."}` | 200 account view |
| `GET /api/store/payments/reconciliation` | STORE_ADMIN | `page`, `pageSize` | 200 events assigned to this Store |
| `POST /api/store/payments/reconciliation/{eventId}/resolve` | STORE_ADMIN | `Idempotency-Key`; `{"resolution":"ACKNOWLEDGED","reason":"...","reference":"..."}` | 200 resolved event |
| `GET /api/system/payments/reconciliation` | SYSTEM_ADMIN | `page`, `pageSize` | 200 events not attributable to a Store |
| `POST /api/system/payments/reconciliation/{eventId}/resolve` | SYSTEM_ADMIN | `Idempotency-Key`; `{"resolution":"ACKNOWLEDGED","reason":"...","reference":"..."}` | 200 resolved event |

Order status updates require the current `expectedVersion`; stale versions return `409 ORDER_VERSION_CONFLICT`. Progress is monotonic: `CONFIRMED → PREPARING → READY → COMPLETED`. Only `STORE_ADMIN` may set `COMPLETED`. The successful update and its immutable status-history row commit together.

Manual refunds are audit records only; they do not call a refund provider or rewrite F04/F03/F05 history. A refund requires a paid order, a positive amount no greater than the unrefunded amount, a reason and a reference. `STORE_ADMIN` is the only role allowed to record one. The order's fulfillment state remains separate from its payment state.

Reconciliation is audit-only. Resolving a webhook event records the operator, time, reason, reference and resolution; it does not mark an order PAID, consume stock or trigger an automatic refund. Money mismatches and late payments require handling with the account owner outside the automatic settlement path.

## SePay webhook

`POST /api/webhooks/sepay` is a server-to-server JSON endpoint. It does not use a customer JWT. The verified Test Mode adapter accepts SePay's JSON payload and HMAC-SHA256 authentication only; other content types/authentication modes are not accepted.

SePay sends `X-SePay-Timestamp` (Unix seconds) and `X-SePay-Signature: sha256={hex}`. The signature is HMAC-SHA256 over `{timestamp}.{raw HTTP body}` using the Test Mode webhook secret. The timestamp must be within five minutes of server time. Compare signatures in constant time. Configure the secret only through the `SEPAY_WEBHOOK_SECRET` environment variable; an absent/blank secret fails closed with 503. Missing, stale or invalid authentication returns 401 and is never persisted.

The verified JSON fields are `id` (positive SePay transaction integer), `gateway`, `transactionDate` (`yyyy-MM-dd HH:mm:ss`), `accountNumber`, `transferType` (`in`/`out`), and positive integer `transferAmount` in VND. `content` and `code` are used to find the backend-generated F12 transfer reference; `referenceCode` is the bank reference and is not treated as an order reference. The adapter rejects malformed fields and unknown properties. For example, with synthetic values:

```json
{
  "id": 70001,
  "gateway": "MBBank",
  "transactionDate": "2026-12-04 21:33:41",
  "accountNumber": "12345001",
  "subAccount": "",
  "code": "PAY123",
  "content": "Transfer F12-123-ABCDEF12",
  "transferType": "in",
  "description": "Transfer F12-123-ABCDEF12",
  "transferAmount": 200000,
  "accumulated": 0,
  "referenceCode": "BANK-REF-001"
}
```

Only an exact backend-generated attempt reference in `code` or as a complete token in `content` can match an attempt. Arbitrary content, `description`, `referenceCode`, or payload-supplied Store/order IDs cannot select or alter an order. The adapter hashes but never stores/logs the raw body.

The adapter records a durable event before acknowledging it. Provider transaction IDs are unique. A repeated callback returns the original accepted result and cannot consume inventory twice. Processing is a bounded database transaction with no outbound provider call.

Automatic payment confirmation requires all of: incoming transfer; exact Store receiving account; exact attempt reference; exact amount; `PENDING_PAYMENT` order; active 15-minute reservation; and a previously unused provider transaction ID. An exact match changes the attempt to `PAID`, the order payment state to `PAID`, order status to `CONFIRMED`, and the reservation to `CONSUMED`, while deducting its FEFO batch allocations once.

Wrong account, outgoing transfer, wrong/missing reference, short/overpayment, multiple transfers and callbacks received after the reservation expires become `MANUAL_REVIEW`. They do not set PAID and do not deduct inventory. A payment received after expiry remains a manual case even if its provider transaction timestamp is earlier.

For a valid, safely recorded callback—including a reconciliation event—the endpoint responds HTTP 200 with `{"success":true}` only after the database transaction commits. This matches SePay's current non-OAuth webhook acknowledgement contract. Payload/authentication contract verification was performed for Test Mode; no real bank transfer, production credential, live connectivity or VA provisioning is claimed.

## State machines

```mermaid
stateDiagram-v2
  state "Order fulfillment" as O {
    [*] --> PENDING_PAYMENT
    PENDING_PAYMENT --> CONFIRMED: exact verified payment
    PENDING_PAYMENT --> CANCELLED: customer cancels while unpaid
    PENDING_PAYMENT --> EXPIRED: 15-minute hold expires
    CONFIRMED --> PREPARING: Store staff
    PREPARING --> READY: Store staff
    READY --> COMPLETED: STORE_ADMIN confirms pickup/receipt
  }
  state "Order payment" as P {
    [*] --> UNPAID
    UNPAID --> PAID: exact automatic match
    UNPAID --> REVIEW_REQUIRED: mismatch / late transfer
    PAID --> PARTIALLY_REFUNDED: manual refund record
    PAID --> REFUNDED: full manual refund record
    PARTIALLY_REFUNDED --> REFUNDED: remaining manual refund
  }
  state "Payment attempt" as A {
    [*] --> PENDING
    PENDING --> PAID: exact incoming match
    PENDING --> SUPERSEDED: new idempotent retry key
    PENDING --> EXPIRED: order/reservation expires
    PENDING --> MANUAL_REVIEW: transfer mismatch
  }
  state "Reservation" as R {
    [*] --> HELD
    HELD --> CONSUMED: payment confirmed
    HELD --> RELEASED: unpaid order cancelled
    HELD --> EXPIRED: 15 minutes or expiry-day boundary
  }
  state "Webhook event" as W {
    [*] --> RECEIVED
    RECEIVED --> PROCESSED: exact match / no order settlement for mismatch
    RECEIVED --> MANUAL_REVIEW: any exception
    MANUAL_REVIEW --> RESOLVED: audit-only operator decision
  }
```

Order fulfillment and payment state are separate fields. Terminal order, payment-attempt, reservation and webhook states cannot transition backward.

## Errors and privacy

| Status | Meaning |
|---|---|
| 400 | Invalid strict JSON, field, amount, version, page or idempotency key |
| 401 | Missing/invalid JWT or SePay HMAC authentication |
| 403 | Role denied |
| 404 | Unknown or foreign Store/order/event |
| 409 | `CHECKOUT_QUOTE_STALE`, `INSUFFICIENT_SELLABLE_STOCK`, `ZERO_TOTAL_NOT_PAYABLE`, `ORDER_VERSION_CONFLICT`, `ORDER_NOT_CANCELLABLE`, `PAYMENT_REVIEW_REQUIRED`, or idempotency conflict |
| 503 | Store payment account or `SEPAY_WEBHOOK_SECRET` is not configured |

Do not log account numbers, webhook contents, HMAC/API keys, customer details, QR data or payment references. Return only customer/order fields required by the caller's role.
