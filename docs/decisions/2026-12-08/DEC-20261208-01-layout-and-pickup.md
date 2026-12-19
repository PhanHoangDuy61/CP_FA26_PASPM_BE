# DEC-20261208-01 — Layout sections and payment at pickup

> **Superseded in part (2026-12-19):** the FIFO allocation order (`received_at`, then `batch_id`) is replaced by FEFO in [DEC-20261219-02](../2026-12-19/DEC-20261219-02-fefo-allocation.md). The other points still apply.

Confirmed in the session on 2026-12-08.

- Layout A exposes the same grouped projection as Layout B with empty BUNDLE and FBT sections.
- Store Admin confirms payment and pickup in a single action. Settlement consumes the held eligible batches reserved by received_at then batch_id and creates one F04 sale in the same transaction.
- The SePay webhook remains disabled and customer transfer attempts are unavailable. Historical transfer orders retain their fulfillment workflow.
