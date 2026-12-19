# DEC-20261219-02 — FEFO inventory allocation for checkout

Source: explicit Product Owner decision in the PASPM backend session on 2026-12-19 (Nguyễn Minh Khôi, acting PO). **Supersedes the FIFO allocation rule of [DEC-20261208-01](../2026-12-08/DEC-20261208-01-layout-and-pickup.md)** ("reserved by received_at then batch_id"). The rest of DEC-20261208-01 still applies.

## Decision

1. Every place that holds or consumes batch stock uses FEFO order:
   1. `expiry_date` ascending;
   2. then `received_at` ascending;
   3. then `batch_id` ascending.
2. `inventory_batch.expiry_date` is nullable (Products that do not require an expiry). **Batches without an expiry date go after every dated batch**, then follow `received_at`, `batch_id`.
3. Only `ACTIVE` batches with `remaining_quantity > 0` and an expiry date of today or later (Store-local `Asia/Ho_Chi_Minh`) are allocated. Expired and `BLOCKED` batches are never allocated. (The batch status values are `ACTIVE` and `BLOCKED`; there is no `INACTIVE` batch status.)

## Where it applies

| Path | Effect |
|---|---|
| Checkout order creation (`CheckoutService.allocate`) | Chooses which batches the 15-minute hold reserves, in FEFO order |
| Pay-at-pickup completion (`READY → COMPLETED`) | Consumes exactly the held allocation; locks the held batches in FEFO order |
| Online-paid settlement (historical transfer path) | Same consumption as above |

No F04 import path deducts batch stock, so nothing else changes. Storefront and cart sellable quantities are sums over eligible batches and do not depend on order.

## Unchanged

- Hold lifetime: at most 15 minutes, shortened to the Store-local expiry-day boundary of the earliest-expiring held batch, and kept after `PREPARING` (DEC-20261219-01).
- Idempotency, version checks, exactly one F04 sale on `COMPLETED`, F02 protection of held stock.
- Orders created before this change keep the allocation they already hold; nothing is re-allocated.
- No schema migration; no request or response shape change.
