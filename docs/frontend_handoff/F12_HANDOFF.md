# F12 Checkout and SePay — Frontend Handoff

F12 consumes the authenticated F10 cart on successful order creation. The cart remains an estimate. A quote lasts five minutes; the order created from an accepted quote is the immutable price/discount snapshot. No guest checkout or delivery-address flow is supported in this MVP; the Store confirms pickup/receipt.

See the [F12 API contract](../api/F12_CHECKOUT_PAYMENT_API.md) and [DEC-20261130-03](../decisions/2026-11-30/DEC-20261130-03-f12-checkout-sepay.md).

## Screen checklist

### Checkout

- [ ] Require F01 login with role `END_CUSTOMER`; return to the same Store after login.
- [ ] Fetch the current F10 cart, then request `POST .../checkout/quotes`.
- [ ] Show the server's standard unit price, discount and final line total. Do not recompute product offers or bundle discounts.
- [ ] Show the quote expiry. A quote is valid for five minutes and does not reserve stock.
- [ ] On customer confirmation, create the order with `quoteId`, required `contact`, the chosen payment method and a stable `Idempotency-Key`.
- [ ] On `CHECKOUT_QUOTE_STALE` or insufficient stock, retain no success state; fetch a new cart/quote and ask the customer to confirm again.
- [ ] Never send Store ID, customer ID, amount, price, discount, order/payment status or inventory values in a request.

Show contact before payment. Prefill the account name and email once. Keep edits in page memory per customer and Store through dialog close, failures, cart updates and price refresh. Never update the profile. Apply [F12 validation](../api/F12_CHECKOUT_PAYMENT_API.md#pickup-contact) and show HTTP 400 `fieldErrors` next to the inputs. Focus the first error. Lock contact and method while the result is unknown and retry the exact body and key.

Read `contact` only from customer or Store Admin GET detail. Display Pickup at store, Recipient, Phone number, Email and Note as text. Use an em dash for missing values. A mutation response excludes contact, so retain the same order's existing detail or fetch it again.

For a Merchandiser, `contact` is always null ([DEC-20261230-02](../decisions/2026-12-30/DEC-20261230-02-contact-store-admin-only.md)). Replace the contact fields with one line: “Contact details are visible to the Store Admin only.” Do not show an em dash, because that means an old order without contact. After a change of account or role, show no earlier contact on screen or from a cached response.

### Payment instructions and order history

- [ ] Display the server-provided receiving bank/account, exact amount, transfer reference and expiry. Generate a QR only from those values.
- [ ] A payment redirect, screenshot or client response is not proof of payment. Poll/read the backend order/payment status.
- [ ] If the attempt needs manual review, show a neutral pending-review message and do not ask the customer to pay again without refreshing payment state.
- [ ] Show separate order fulfillment and payment states. A paid order progresses through `CONFIRMED`, `PREPARING`, `READY`, `COMPLETED`.
- [ ] Allow cancellation only for an unpaid `PENDING_PAYMENT` order. Do not offer cancel after payment or while a transfer is under review.
- [ ] Use the order list/detail APIs scoped to the logged-in user and current `storeSlug`.

The Phase 3 customer account menu opens **My Orders** at `/orders?store=<slug>`. An order detail adds `&order=<orderId>`. Selecting history from a multi-Store page prompts the customer to select a Store. The list uses the API's bare array and zero-based `page` with `pageSize=20`. A full page checks the next page before offering Next. Detail renders the order's recorded lines, separate fulfillment and payment statuses, and VND total.

On the Phase 3 branch, the customer starts Checkout from the Store cart. Review shows server-priced items, combined line discounts, total and expiry. A stale response requests a new quote and requires another explicit confirmation. Order detail offers cancellation for unexpired `PENDING_PAYMENT` / `UNPAID` orders. There is no manual payment action. The SePay provider gates are deferred and the unconfigured callback continues to return 503. See the [scope decision](../decisions/DEC-20261204-02-phase3-basic-checkout-scope.md).

### Store operations

The Phase 3 staff workspace links **Store Orders** at `/store/orders` for Store Admin and Merchandiser. An order detail uses `?order=<orderId>`. The list reads the own-Store array response with page size 20. Detail shows recorded prices and discounts. A stale version reloads details and leaves the next write to the operator.

**Breaking for MERCHANDISER ([DEC-20261219-01](../decisions/2026-12-19/DEC-20261219-01-order-status-store-admin.md)).** Merchandiser sees orders read-only: no status buttons. `PATCH .../status` returns 403 for that role. Store Admin sees only the next valid action for the current state:

| Fulfillment / payment | Store Admin actions |
|---|---|
| `PENDING_PAYMENT` / `UNPAID` | Start preparing (`PREPARING`), Cancel (`CANCELLED`) |
| `PREPARING` / `UNPAID` | Mark ready (`READY`), Cancel |
| `READY` / `UNPAID` | Collect payment and complete (`COMPLETED`), Cancel |
| `CONFIRMED` / `PAID` | Start preparing |
| `PREPARING` / `PAID` | Mark ready |
| `READY` / `PAID` | Complete |
| `COMPLETED`, `CANCELLED`, `EXPIRED` | none |

On `409 ORDER_STATUS_CONFLICT` (the order moved on, or its hold expired) or `409 ORDER_VERSION_CONFLICT`, reload the order and show its new state. On 403, hide the controls.

- [ ] Store Admin configures only that Store's receiving account. Never place webhook credentials in a browser request or frontend config.
- [ ] Only Store Admin may update order status, with the current `expectedVersion`; refresh after 409. Merchandiser is read-only.
- [ ] Only Store Admin can record a manual refund or resolve Store-assigned payment exceptions.
- [ ] System Admin handles only reconciliation events that cannot be attributed to a Store.
- [ ] Resolving an exception records an audit decision; it does not change payment to PAID or issue a refund.

## Request types

```ts
type CheckoutQuote = {
  quoteId: number;
  cartVersion: number;
  currency: 'VND';
  quotedAt: string;
  expiresAt: string;
  items: Array<{
    productId: number;
    name: string;
    quantity: number;
    unitPrice: number;
    discountAmount: number;
    lineTotal: number;
  }>;
  subtotal: number;
  savings: number;
  totalAmount: number;
};

type PickupContact = { fullName: string; phone: string; email: string; note?: string | null };
type CreateOrderRequest = { quoteId: number; contact: PickupContact; paymentMethod?: 'PAY_AT_PICKUP' | 'SEPAY_TRANSFER' };
type PaymentInstructions = {
  qrUrl: string | null;
  fulfillmentStatus: string;
  paymentMethod: 'PAY_AT_PICKUP' | 'SEPAY_TRANSFER';
  attemptStatus: string | null;
  paymentStatus: 'UNPAID' | 'PAID' | 'REVIEW_REQUIRED' | 'PARTIALLY_REFUNDED' | 'REFUNDED';
  bankCode: string | null;
  accountNumber: string | null;
  accountName: string | null;
  amount: number | null;
  transferReference: string | null;
  transferDescription: string | null;
  createdAt: string | null;
  expiresAt: string | null;
};
```

## Retry and error handling

- Use one `Idempotency-Key` per intentional order creation, attempt creation, cancellation, progress update, refund or reconciliation action. Reuse it for transport retries; do not generate a new key after a timeout.
- On `409 CHECKOUT_QUOTE_STALE`, request a new quote and obtain confirmation; never silently place an order at the new price.
- On `409 ORDER_VERSION_CONFLICT`, reload the order before a user-confirmed retry.
- `REVIEW_REQUIRED` means payment is not confirmed. Wait for staff resolution; do not show PAID.
- `404` must not reveal that an order belongs to another customer or Store. `503` means payment configuration is unavailable; do not collect a transfer.
- `ZERO_TOTAL_NOT_PAYABLE` means the backend will not create an order for a zero-VND cart; refresh the quote/cart and do not bypass the payment rule.
- Format VND as whole đồng using the existing HALF_UP rule, but keep the exact server decimal amount when rendering transfer instructions.

## Provider readiness limitation

The receiving account and actual provider authentication/webhook payload must be supplied and verified by the Store account owner. Until then, webhook processing remains fail-closed. Use SePay's test-webhook facility first if no sandbox is available. Do not make a real transfer without the account owner's explicit authorization. This handoff is not evidence that a SePay sandbox, VA API or live bank callback has been tested.

## Cập nhật thanh toán tại cửa hàng

Store Admin chuyển đơn chưa thanh toán qua `PREPARING` và `READY`, rồi gửi `COMPLETED` với version và idempotency key khi đã thu tiền và giao hàng. Khi đơn đã sang `PREPARING`, tồn giữ không còn hết hạn sau 15 phút. Backend chọn lô theo FEFO (DEC-20261219-02); frontend không gửi hay hiển thị batch. Đây là một thao tác gồm ghi nhận thanh toán, trừ tồn FIFO và tạo giao dịch F04. API tạo yêu cầu chuyển khoản trả 503 khi SePay bị tắt.

## F12 SePay · 2026-12-25

Default PAY_AT_PICKUP. Optional SEPAY_TRANSFER requires an enabled, allowlisted Store and a signed webhook. Only Store Admin progresses orders. An unpaid transfer cannot enter PREPARING. Verified payment consumes FEFO once and sets PAID / CONFIRMED. Store Admin completion creates one F04 sale. Pickup retains settlement at completion. Provider E2E NOT RUN.

## SePay checkout

END_CUSTOMER calls GET /api/storefront/{storeSlug}/checkout/payment-methods for a string array. POST /orders accepts {"quoteId":123,"paymentMethod":"SEPAY_TRANSFER","contact":{"fullName":"Example Buyer","phone":"+84 900-000.000","email":"buyer@example.test","note":"Collect after 4 pm"}} under the same checkout prefix. Omission defaults to PAY_AT_PICKUP. Changing method requires a new order. Retry writes with the original Idempotency-Key. Fractional VND transfer amounts return 409.

POST /orders/{orderId}/payment-attempts with Idempotency-Key and no body returns 200 PaymentView. Reuse the pending attempt until the original hold expires. GET /orders/{orderId}/payment restores instructions after refresh. Poll every 3–5 seconds while pending. Show qrUrl only when present. Stop on PAID, REVIEW_REQUIRED, CANCELLED or EXPIRED. On review, contact the Store before any further transfer. Never mark paid from a browser action. Orders and summaries expose paymentMethod. PaymentView also exposes fulfillmentStatus.

## Retail display contracts (2026-12-30)

SC-02. QuoteView and OrderView expose read-only originalSubtotal = subtotal + savings before discounts. Keep using totalAmount for payment. Do not subtract savings again.

## F12 pagination (2026-12-30)

SC-09. Store and system reconciliation and customer and store order lists accept page >= 0 and pageSize 1..100 (defaults 0 and 20). An out-of-range integer or offset above 2147483647 returns HTTP 400 INVALID_PAGINATION. Reset the page when resizing.

## Customer design A (DEC-20261231-02)

At 900 px and above, display contact and payment beside the item list. On narrow screens stack the form and items. Keep the total and confirmation controls reachable while scrolling. Preserve quote renewal, contact validation, uncertain retry, pickup and transfer behavior.

Wide screens show history next to the requested order or the first order on the selected page. Phones use list and detail screens. Each detail comes from the existing owner-only detail request. Only CONFIRMED, PREPARING, READY and COMPLETED show fulfillment progress. Keep payment, expiry, pickup, cancellation and refresh checks independent of the visual progress line.

On wide screens keep the heading “My orders” and preserve the current list and its scroll position when selecting a detail. The order link retains its shareable address and native modified-click behavior. Use browser history for ordinary selections and move focus to the new detail heading. Ignore superseded responses. Keep “All orders” on the phone detail screen.

Show the order status in the list as a coloured label that always contains its text, with a contrast of at least 4.5:1. Keep the existing wording, including “Awaiting pickup”. The list must keep the newest known status of an order after a cancellation, a payment or a refresh, also when another order is selected. A late answer with a lower order version must not replace a newer status. Do not show a number of products, because the list API does not return it.

## Customer language (DEC-20270101-01)

Translate payment methods, fulfillment, payment and attempt statuses by their codes. Amounts, transfer content, references, bank data and customer notes are never translated. A change of language keeps the quote, the typed contact, the idempotency key and a running payment check. `fieldErrors` are English: on a Vietnamese page use the client's own text for that field.

## Field errors and orders from a notification (DEC-20270101-02)

`POST …/checkout/orders` has two answers for single fields with HTTP 400. The pickup contact returns `{error, fieldErrors: {"email": "…"}}`. DTO validation returns `{error, code: "VALIDATION_ERROR", fieldErrors: [{field, message}]}`. Read both. Write a message beside its field, and the general message when no field of the form is named.

An order opened from a notification reads its payment before it offers anything. This mark belongs to that one history entry: an order chosen in the list is an ordinary one, and Back returns to the order of the notification. A notification of the order that is already open reads it again.

## Pickup workflow · DEC-20270102-02

Display pickup on quote and detail, with a phone link when present. Show the placement notice only on the confirmation redirect. Treat the 15-minute pickup limit as the Store acceptance deadline. Remove the timer on preparation. Show expired customers the closure reason and Store link. Link ORDER_EXPIRED to detail like ORDER_CANCELLED. Keep filter in list, page and order links. Show the role-only timeline and product previews. Translate reason codes for customers and display notes verbatim as text. Staff pages stay in English.

Require a cancellation reason in the Store Admin dialog, limit notes to 200 characters and require a note for OTHER. Refresh detail after status changes. Keep the same idempotency key only for unchanged requests. See the F12 contract for exact fields.
