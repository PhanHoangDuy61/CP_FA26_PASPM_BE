# F12 — Checkout, Orders and SePay Transfer

**Phase 3 scope:** basic checkout and internal settlement. External SePay integration is deferred.

## Scope

- Collect a required [pickup contact](../../api/F12_CHECKOUT_PAYMENT_API.md#pickup-contact) at confirmation. Only the owner and the Store Admin of the same Store can read it in detail. A Merchandiser opens the order without it ([DEC-20261230-02](../../decisions/2026-12-30/DEC-20261230-02-contact-store-admin-only.md)).

F12 converts the estimated F10 cart into a server-priced quote, creates an order with a 15-minute stock hold, and processes SePay bank-transfer callbacks. It does not add guest checkout, shipping/delivery data or new F09/F10 cart semantics.

## Approved decisions

See [DEC-20261130-03](../../decisions/2026-11-30/DEC-20261130-03-f12-checkout-sepay.md). Key rules:

- Per-Store receiving account configuration; no cross-Store account sharing.
- Five-minute quote, authoritative repricing before order creation, and customer reconfirmation if line pricing or the total changes.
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

## Readiness

For Phase 3, SePay webhook authentication, actual provider-webhook E2E, multi-Store configuration and live provider integration are **DEFERRED_BY_PO**. Basic checkout, internal settlement and fulfillment remain in scope. The Product Owner approved the explicitly invoked test-only settlement runner. See the [checkout scope decision](../../decisions/DEC-20261204-02-phase3-basic-checkout-scope.md).

Account credentials, bank/account type, sandbox/live webhook schema, webhook authentication headers and VA API availability must be verified with the SePay account owner. HMAC-SHA256 is preferred when provider configuration supports it; otherwise use the configured API key. Live transfers are not part of local verification.

## Thanh toán tại điểm nhận hàng

Áp dụng DEC-20261208-01. Store Admin hoàn tất đơn chưa trả tiền bằng thao tác thu tiền tại điểm nhận hàng. Backend sử dụng lô đã giữ theo FEFO (DEC-20261219-02), cập nhật tồn kho và tạo giao dịch F04 trong cùng transaction. Các mục FEFO và chuyển khoản trong phần lịch sử mô tả quy trình cũ.

## Trạng thái đơn do Store Admin điều khiển

Áp dụng [DEC-20261219-01](../../decisions/2026-12-19/DEC-20261219-01-order-status-store-admin.md). Chỉ Store Admin được đổi trạng thái đơn; Merchandiser chỉ xem. Đơn chưa thanh toán đi `PENDING_PAYMENT → PREPARING → READY → COMPLETED`, và Store Admin được hủy ở ba trạng thái đầu. `COMPLETED` thu tiền, trừ đúng các lô đã giữ và tạo một giao dịch F04 trong cùng transaction. Đơn đã thanh toán online giữ luồng `CONFIRMED → PREPARING → READY → COMPLETED`. Chuyển trạng thái khác trả 409 `ORDER_STATUS_CONFLICT`. Bảng đầy đủ nằm trong [API contract](../../api/F12_CHECKOUT_PAYMENT_API.md#order-state-machine-store-admin).

## F12 SePay · 2026-12-25

Default PAY_AT_PICKUP. Optional SEPAY_TRANSFER requires an enabled, allowlisted Store and a signed webhook. Only Store Admin progresses orders. An unpaid transfer cannot enter PREPARING. Verified payment consumes FEFO once and sets PAID / CONFIRMED. Store Admin completion creates one F04 sale. Pickup retains settlement at completion. Provider E2E NOT RUN.
