# F12 — Checkout, Orders and SePay Transfer API

F12 adds quote-based checkout and payment to the F10 cart and consumes the quoted cart when order creation succeeds. F10 prices, discounts and availability remain estimates; only a server-created, five-minute checkout quote and the resulting order snapshot represent the purchase price.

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
| `POST /api/storefront/{storeSlug}/checkout/orders` | END_CUSTOMER | `Idempotency-Key`; `quoteId + contact + optional paymentMethod` | 201 `OrderView`; same key and payload replays the original order |
| `GET /api/storefront/{storeSlug}/checkout/orders` | END_CUSTOMER | `page` (0), `pageSize` (20, 1–100) | 200 `OrderSummary[]` |
| `GET /api/storefront/{storeSlug}/checkout/orders/{orderId}` | END_CUSTOMER | — | 200 `OrderDetail` |
| `GET /api/storefront/{storeSlug}/checkout/orders/{orderId}/payment` | END_CUSTOMER | — | 200 `PaymentView` |
| `POST /api/storefront/{storeSlug}/checkout/orders/{orderId}/payment-attempts` | END_CUSTOMER | `Idempotency-Key`; no body | 200 `PaymentView` or 503 `SEPAY_DISABLED` |
| `POST /api/storefront/{storeSlug}/checkout/orders/{orderId}/cancel` | END_CUSTOMER | `Idempotency-Key`; no body | 200 `OrderView`; only an unexpired, unpaid `PENDING_PAYMENT` order can be cancelled |

Customer order history returns a bare array sorted newest first. It contains `orderId`, `createdAt`, `expiresAt`, `fulfillmentStatus`, `paymentStatus`, `totalAmount` and `version`. An empty page is `[]`. For recorded Product names, quantities, prices and discounts, read the scoped order detail. Unknown, foreign-customer and foreign-Store orders return 404.

`CheckoutQuote` includes `quoteId`, `cartVersion`, `currency`, `quotedAt`, `expiresAt`, `items`, `subtotal`, `savings`, and `totalAmount`. Each item carries `productId`, display name, quantity, standard `unitPrice`, total `discountAmount`, and discounted `lineTotal`. The line discount combines applicable Product and Bundle discounts. There are no separate discount breakdown fields. Cost, batch IDs, stock quantities and internal promotion evidence are not exposed.

### Pickup contact

`CreateOrderRequest` requires `quoteId` and `contact`. Omit `paymentMethod` for pay at pickup. Both payment methods require Store collection. No guest checkout, shipping fee or delivery address.

| Contact field | Rules |
|---|---|
| fullName | Required string, trimmed, 2–150 characters |
| phone | Required string. Ignore spaces, dots and dashes. Accept 0 or +84 followed by nine digits starting with 1–9. Store ten domestic digits starting with 0. |
| email | Required valid email, trimmed, up to 254 characters |
| note | Optional plain text up to 500 characters. Omitted, null and empty mean no note. |

Unknown properties are rejected. Invalid contact returns HTTP 400, for example `{"error":"Invalid pickup contact","fieldErrors":{"phone":"Enter a Vietnamese phone number starting with 0 or +84."}}`. Errors use field names and never echo submitted values. The immutable snapshot is inserted with the order. Reusing the same key with the same quote, method and normalized contact replays the order. A different valid contact returns 409 `IDEMPOTENCY_KEY_CONFLICT`.

Only GET detail returns `OrderDetail` (all `OrderView` fields plus `contact`, null before V48). Only the owner and the same Store's Store Admin receive the contact. A Merchandiser of that Store receives the same order with `contact: null`, whatever the order holds. The server decides from the authenticated role and does not read the contact columns for a Merchandiser. No contact in mutations, lists, payments, notifications, dashboards, exports or logs. See [DEC-20261230-01](../decisions/2026-12-30/DEC-20261230-01-pickup-contact.md), amended by [DEC-20261230-02](../decisions/2026-12-30/DEC-20261230-02-contact-store-admin-only.md).

### Validation of the quote

The backend verifies quote ownership, expiry and cart version; locks and re-reads current cart, prices, promotions and sellable batches; then compares each recalculated line and the total with the accepted quote. A change to the quoted price or discount returns `409 CHECKOUT_QUOTE_STALE` with no order. The client must request a new quote and obtain customer confirmation. Insufficient stock returns `409 INSUFFICIENT_SELLABLE_STOCK`. Batches are held FEFO: earliest `expiryDate` first, then oldest receipt, then lowest batch ID; batches without an expiry date go last; expired and `BLOCKED` batches are never held ([DEC-20261219-02](../decisions/2026-12-19/DEC-20261219-02-fefo-allocation.md)).

The order copies the accepted product, standard price, discount, actual line total, cost snapshot and display labels. It does not derive a price from a client-supplied amount. Zero-total orders are rejected with `409 ZERO_TOTAL_NOT_PAYABLE`; F12 does not create unpaid-for orders.

When disabled, the payment-attempt endpoint returns `503 SEPAY_DISABLED` even for an expired order and leaves its state unchanged. Reading the order's payment status via `GET /api/storefront/{storeSlug}/checkout/orders/{orderId}/payment` processes an expired hold. Attempting to complete an expired pickup returns `409 ORDER_STATUS_CONFLICT`.

`PaymentView` returns the order ID and payment status. Transfer and payment attempt fields are null during pickup payment.

## Store staff and account configuration

| Method and path | Role | Request | Success |
|---|---|---|---|
| `GET /api/store/orders` | STORE_ADMIN, MERCHANDISER | `page`, `pageSize`, optional order `status` | 200 own-Store `OrderSummary[]` |
| `GET /api/store/orders/{orderId}` | STORE_ADMIN, MERCHANDISER | — | 200 own-Store `OrderDetail` |
| `PATCH /api/store/orders/{orderId}/status` | STORE_ADMIN (MERCHANDISER → 403) | `Idempotency-Key`; `{"expectedVersion":2,"status":"PREPARING"}` | 200 `OrderView` |
| `POST /api/store/orders/{orderId}/refunds` | STORE_ADMIN | `Idempotency-Key`; `{"amount":10000.00,"reason":"...","reference":"..."}` | 201 `RefundView` |
| `GET /api/store/payments/sepay/account` | STORE_ADMIN | — | 200 configured account or an unconfigured view |
| `PUT /api/store/payments/sepay/account` | STORE_ADMIN | `{"bankCode":"...","accountNumber":"...","accountName":"..."}` | 200 account view |
| `GET /api/store/payments/reconciliation` | STORE_ADMIN | `page`, `pageSize` | 200 events assigned to this Store |
| `POST /api/store/payments/reconciliation/{eventId}/resolve` | STORE_ADMIN | `Idempotency-Key`; `{"resolution":"ACKNOWLEDGED","reason":"...","reference":"..."}` | 200 resolved event |
| `GET /api/system/payments/reconciliation` | SYSTEM_ADMIN | `page`, `pageSize` | 200 events not attributable to a Store |
| `POST /api/system/payments/reconciliation/{eventId}/resolve` | SYSTEM_ADMIN | `Idempotency-Key`; `{"resolution":"ACKNOWLEDGED","reason":"...","reference":"..."}` | 200 resolved event |

Order status updates are `STORE_ADMIN` only ([DEC-20261219-01](../decisions/2026-12-19/DEC-20261219-01-order-status-store-admin.md)); `MERCHANDISER` gets 403 and keeps read-only list/detail access. They require the current `expectedVersion`; stale versions return `409 ORDER_VERSION_CONFLICT`. A repeated `Idempotency-Key` with the same `status` returns the current order without a second change; the same key with another `status` returns `409 IDEMPOTENCY_KEY_CONFLICT`. The successful update and its immutable status-history row commit together.

### Order state machine (Store Admin)

| Current status | Payment | `status` accepted | Effect |
|---|---|---|---|
| `PENDING_PAYMENT` | `UNPAID` | `PREPARING` | Requires an unexpired hold and no transfer attempt (else 409 `ORDER_STATUS_CONFLICT` / `PAYMENT_REVIEW_REQUIRED`). The hold then lasts until `COMPLETED` or `CANCELLED`. |
| `PENDING_PAYMENT` | `UNPAID` | `CANCELLED` | Unexpired order only; releases the hold. |
| `PREPARING` | `UNPAID` | `READY`, `CANCELLED` | `CANCELLED` releases the hold. |
| `READY` | `UNPAID` | `COMPLETED` | Atomically consumes the held batches, sets `PAID` / `paidAmount = totalAmount` and creates one F04 sale. Held batches that are no longer sellable → 409 `INSUFFICIENT_SELLABLE_STOCK`. |
| `READY` | `UNPAID` | `CANCELLED` | Releases the hold. |
| `CONFIRMED` | `PAID` | `PREPARING` | Historical online-transfer path, unchanged. |
| `PREPARING` | `PAID` | `READY` | |
| `READY` | `PAID` | `COMPLETED` | Creates one F04 sale (stock was consumed at payment). |
| `COMPLETED`, `CANCELLED`, `EXPIRED` | any | none | Terminal. |

Every other combination — skipping a step (for example `PENDING_PAYMENT → COMPLETED`), moving backward, repeating the current status, cancelling a paid order or an unknown value — returns `409 ORDER_STATUS_CONFLICT` and changes nothing. A `PENDING_PAYMENT` order whose hold has expired is marked `EXPIRED` by the request, which returns 409 `ORDER_STATUS_CONFLICT`.

Manual refunds are audit records only; they do not call a refund provider or rewrite F04/F03/F05 history. A refund requires a paid order, a positive amount no greater than the unrefunded amount, a reason and a reference. `STORE_ADMIN` is the only role allowed to record one. The order's fulfillment state remains separate from its payment state.

Reconciliation is audit-only. Resolving a webhook event records the operator, time, reason, reference and resolution; it does not mark an order PAID, consume stock or trigger an automatic refund. Money mismatches and late payments require handling with the account owner outside the automatic settlement path.

## SePay webhook

`POST /api/webhooks/sepay` does not use a customer JWT. It is fail-closed until the actual SePay account's payload, authentication scheme and response contract have been verified and configured. The configured JSON and HMAC contract is specified below.

- This adapter requires HMAC-SHA256. Configure secrets through environment variables only and compare credentials in constant time.
- If provider authentication or a verified adapter contract is not configured, the endpoint fails closed with 503. Authentication failures are rejected and never persisted as successful events. Secrets and raw webhook bodies are never logged.

The adapter records a durable event before acknowledging it. Provider transaction IDs are unique. A repeated callback returns the original accepted result and cannot consume inventory twice. Processing is a bounded database transaction with no outbound provider call.

Configured transfer flow: automatic payment confirmation requires all of: incoming transfer; exact Store receiving account; exact attempt reference; exact amount; `PENDING_PAYMENT` order; active 15-minute reservation; and a previously unused provider transaction ID. An exact match changes the attempt to `PAID`, the order payment state to `PAID`, order status to `CONFIRMED`, and the reservation to `CONSUMED`, while deducting its held batch allocations once.

Wrong account, outgoing transfer, wrong/missing reference, short/overpayment, multiple transfers and callbacks received after the reservation expires become `MANUAL_REVIEW`. They do not set PAID and do not deduct inventory. A payment received after expiry remains a manual case even if its provider transaction timestamp is earlier.

Webhook success is acknowledged using the verified provider's required response, only after the event transaction commits. Provider account type, actual SePay webhook schema/auth headers, sandbox access, bank connectivity and VA API availability must be verified with the account owner before production readiness is claimed. Use the test-webhook facility before any live transfer when no sandbox exists. This contract does not claim that a real VA has been provisioned.

## State machines

```mermaid
stateDiagram-v2
  state "Order fulfillment" as O {
    [*] --> PENDING_PAYMENT
    PENDING_PAYMENT --> CONFIRMED: exact verified payment
    PENDING_PAYMENT --> CANCELLED: customer cancels while unpaid
    PENDING_PAYMENT --> EXPIRED: 15-minute hold expires
    PENDING_PAYMENT --> PREPARING: STORE_ADMIN (unpaid, hold kept)
    PENDING_PAYMENT --> CANCELLED: STORE_ADMIN (unpaid)
    CONFIRMED --> PREPARING: STORE_ADMIN (paid)
    PREPARING --> READY: STORE_ADMIN
    PREPARING --> CANCELLED: STORE_ADMIN (unpaid)
    READY --> COMPLETED: STORE_ADMIN (unpaid: collect payment + F04; paid: F04)
    READY --> CANCELLED: STORE_ADMIN (unpaid)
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
    PENDING --> PENDING: reuse existing attempt
    PENDING --> EXPIRED: order/reservation expires
    PENDING --> MANUAL_REVIEW: transfer mismatch
  }
  state "Reservation" as R {
    [*] --> HELD
    HELD --> CONSUMED: payment confirmed
    HELD --> CONSUMED: Store Admin completes an unpaid READY order
    HELD --> RELEASED: unpaid order cancelled
    HELD --> EXPIRED: 15 minutes or expiry-day boundary, only while PENDING_PAYMENT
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
| 401 / 403 | Missing/invalid JWT or role denied |
| 404 | Unknown or foreign Store/order/event |
| 409 | `CHECKOUT_QUOTE_STALE`, `INSUFFICIENT_SELLABLE_STOCK`, `ZERO_TOTAL_NOT_PAYABLE`, `ORDER_VERSION_CONFLICT`, `ORDER_STATUS_CONFLICT`, `ORDER_NOT_CANCELLABLE`, `PAYMENT_REVIEW_REQUIRED`, or idempotency conflict |
| 503 | New transfer attempts are disabled (`SEPAY_DISABLED`), or the webhook adapter is unavailable |

Do not log account numbers, webhook contents, HMAC/API keys, customer details, QR data or payment references. Return only customer/order fields required by the caller's role.

## Thanh toán tại điểm nhận hàng

Từ DEC-20261219-01, Store Admin chuyển đơn chưa thanh toán qua `PENDING_PAYMENT → PREPARING → READY`, rồi gửi `{"status":"COMPLETED","expectedVersion":<version hiện tại>}` cho đơn `READY/UNPAID`. Không còn được chuyển thẳng `PENDING_PAYMENT → COMPLETED` (409 `ORDER_STATUS_CONFLICT`). Backend trừ tồn từ các lô giữ theo FIFO, ghi `PAID/COMPLETED` và tạo giao dịch F04 trong cùng transaction. Hết hạn, thiếu tồn hoặc có lịch sử yêu cầu chuyển khoản cần đối soát thì trả 409. Gửi lại cùng key không ghi nhận lần hai. Đơn đã thanh toán theo luồng cũ tiếp tục theo các trạng thái giao hàng hiện có.

Khi tắt SePay, API tạo payment attempt trả 503 `SEPAY_DISABLED`. API đọc thanh toán trả trạng thái và để null các trường chuyển khoản. Webhook tiếp tục trả 503.

FEFO áp dụng khi giữ tồn cho đơn mới (DEC-20261219-02, thay FIFO của DEC-20261208-01): hạn dùng sớm nhất trước, rồi `received_at`, rồi `batch_id`; lô không có hạn dùng xếp sau mọi lô có hạn; lô hết hạn hoặc `BLOCKED` không bao giờ được giữ. Đơn còn hiệu lực từ trước thời điểm deploy tiếp tục dùng allocation đã giữ. Thời hạn giữ tồn tối đa 15 phút và có thể ngắn hơn nếu chạm hạn lô, nhưng chỉ áp dụng khi đơn còn `PENDING_PAYMENT`. Khi Store Admin chuyển đơn chưa thanh toán sang `PREPARING`, tồn giữ được giữ đến khi đơn `COMPLETED` hoặc `CANCELLED`.

## F12 SePay · 2026-12-25

Default PAY_AT_PICKUP. Optional SEPAY_TRANSFER requires an enabled, allowlisted Store and a signed webhook. Only Store Admin progresses orders. An unpaid transfer cannot enter PREPARING. Verified payment consumes FEFO once and sets PAID / CONFIRMED. Store Admin completion creates one F04 sale. Pickup retains settlement at completion. Provider E2E NOT RUN.

## SePay checkout

END_CUSTOMER calls GET /api/storefront/{storeSlug}/checkout/payment-methods for a string array. POST /orders accepts {"quoteId":123,"paymentMethod":"SEPAY_TRANSFER","contact":{"fullName":"Example Buyer","phone":"+84 900-000.000","email":"buyer@example.test","note":"Collect after 4 pm"}} under the same checkout prefix. Omission defaults to PAY_AT_PICKUP. Changing method requires a new order. Retry writes with the original Idempotency-Key. Fractional VND transfer amounts return 409.

POST /orders/{orderId}/payment-attempts with Idempotency-Key and no body returns 200 PaymentView. Reuse the pending attempt until the original hold expires. GET /orders/{orderId}/payment restores instructions after refresh. Poll every 3–5 seconds while pending. Show qrUrl only when present. Stop on PAID, REVIEW_REQUIRED, CANCELLED or EXPIRED. On review, contact the Store before any further transfer. Never mark paid from a browser action. Orders and summaries expose paymentMethod. PaymentView also exposes fulfillmentStatus.

### Deployment

Use a separate QA Store, database and webhook secret for TEST. Simulated transfers change inventory and can lead to F04 sales. Never scan a test QR with a banking app. Configure the Store account via PUT /api/store/payments/sepay/account. Set SEPAY_ENABLED=true, SEPAY_MODE=TEST, SEPAY_PAYMENT_PREFIX=PS and SEPAY_WEBHOOK_SECRET in the backend environment. SEPAY_ACCOUNTS is a comma-separated list of storeId:BANK_CODE:accountNumber:gateway entries, e.g. 42:MB:0000000000:MBBank. Use the exact gateway from the provider and uppercase QR bank code. Each receiving account belongs to one Store. Keep mappings stable until outstanding payments finish. Changing the bank account during an active attempt returns 409 PAYMENT_ACCOUNT_BUSY.

Configure SePay JSON incoming transfers to HTTPS POST /api/webhooks/sepay. Configure code prefix PS followed by 17 alphanumeric characters. Enable non-2xx retries. HMAC-SHA256 signs ASCII X-SePay-Timestamp, a dot and raw body bytes. X-SePay-Signature uses sha256=hex. Reject timestamps outside ±300 seconds or invalid signatures with 401. Disabled or incomplete configuration returns 503. Acknowledge committed events including manual review and duplicates with HTTP 200 and {"success":true}. Match id, gateway, accountNumber, code, transferType and transferAmount. Unmatched accounts go to system reconciliation. No automated refund.

QA checklist: simulate exact payment, retry same id, new id for paid order, wrong amount, wrong Store, stale signature, late payment, cancellation race, pickup regression and single F04 at completion. Verify https://docs.sepay.vn/tich-hop-webhooks.html and https://developer.sepay.vn/vi/sepay-webhooks/xac-thuc with the account owner before LIVE.


## Phase 3 · 29 December 2026

### Purchase history for F09

Suggestions use the authenticated customer's orders in the selected Store, COMPLETED and PAID with completed_at in the inclusive last 90 days. Exclude cancelled orders and all full or partial refunds, including manual refunds. Count distinct orders per product. Buy again is independent of EFIM and uses current public prices and sellable stock. No checkout, settlement or refund operation changes.

### Confirming an order

POST /api/storefront/{storeSlug}/checkout/orders consumes the quoted cart for PAY_AT_PICKUP and SEPAY_TRANSFER at order creation, before settlement. A successful transaction removes all lines and combo groups and advances the cart version once. An error rolls back the entire operation. A matching idempotent retry returns the original order even after new cart edits. Cancellation and expiry do not restore lines. See [DEC-20261229-02](../decisions/2026-12-29/DEC-20261229-02-consume-quoted-cart.md).

## Retail display contracts (2026-12-30)

SC-02. QuoteView and OrderView expose read-only originalSubtotal = subtotal + savings before discounts. Keep using totalAmount for payment. Do not subtract savings again.

## F12 pagination (2026-12-30)

SC-09. Store and system reconciliation and customer and store order lists accept page >= 0 and pageSize 1..100 (defaults 0 and 20). An out-of-range integer or offset above 2147483647 returns HTTP 400 INVALID_PAGINATION. Reset the page when resizing.

## Pickup workflow · DEC-20270102-02

- Both methods hold stock for **15 minutes** or until the earlier batch deadline. For pickup the Store must accept before that time. Preparing and Ready have no collection deadline. Overdue pending orders appear expired immediately in both lists and are closed by a scheduled worker or a detail read.
- Quotes and order details add pickup with name, address and phone from the Store profile. Hide blank values. Purchased and quoted lines include nullable imageUrl. Only the order owner or same-Store Admin receives the personal contact on detail.
- GET order detail adds history in transition order, starting with creation. Entries have status, time, actor (CUSTOMER, STORE, SYSTEM), nullable reason and note. No staff identifiers. Legacy cancellations have no reason.
- GET customer orders accepts filter ALL (default), IN_PROGRESS, COMPLETED or CANCELLED (includes EXPIRED), before page/pageSize. Summaries include firstProductName, firstImageUrl, productCount (distinct products), itemCount (units). The first product follows detail order by product ID.
- Store status PATCH returns OrderView. A Store Admin cancelling sends e.g. `{"expectedVersion":0,"status":"CANCELLED","reason":"OTHER","note":"The store is closed for repairs."}`. Reasons are OUT_OF_STOCK, CUSTOMER_REQUEST, NOT_COLLECTED and OTHER. Only OTHER requires a nonblank note. A blank note is saved as null. Maximum 200 characters. Invalid payloads return 400. Reusing an idempotency key with a different reason or note returns 409. The customer cancel endpoint is unchanged.
- The inbox receives one ORDER_EXPIRED per expired order for the owning customer. No new endpoint or status code.
