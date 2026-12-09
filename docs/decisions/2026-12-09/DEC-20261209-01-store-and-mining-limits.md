# DEC-20261209-01 — Store catalogue and daily Mining limits

Source: explicit Product Owner requirements in the PASPM backend task on 2026-12-09.

## Decision

1. A Store may have at most 30 ACTIVE categories. Only ACTIVE categories count. Creating an ACTIVE category or changing INACTIVE to ACTIVE checks the limit. Deactivation is allowed and releases a slot. Updates that do not increase the count are allowed.
2. A Store may have at most 500 Products where `deleted_at IS NULL`, regardless of ACTIVE/INACTIVE status. Soft-deleted Products do not count. The current F02 API has no restore operation.
3. Each authenticated user may create at most 3 persisted manual Mining requests per Store-local calendar date. The daily date comes from `paspm.store-time-zone` through the application's `UtilityTimeZone` (default `Asia/Ho_Chi_Minh`). A user's quota spans all Stores they may target.

## Counting and compatibility

- Every persisted manual request consumes one slot, including `PENDING`, `RUNNING`, `COMPLETED`, `FAILED`, and requests whose run times out. RequestKey replay with the same payload reuses the existing row and does not count again; a new requestKey is a new request. A rejected request that was not persisted consumes no slot.
- Scheduled requests continue through the scheduler-specific path and are owned by `SYSTEM_SCHEDULER`; they do not consume a person's quota. The existing scheduler activation gate remains HTTP 503.
- Catalog limits are scoped to the authenticated Store, whose identity is resolved by existing authorization. Client-supplied Store IDs do not change catalog scope. Mining uses the submitter identity, not the target Store, as the quota key.
- Excess category/Product creation or activation returns HTTP 409 with `CATEGORY_ACTIVE_LIMIT_EXCEEDED` or `PRODUCT_STORE_LIMIT_EXCEEDED`. A fourth new manual Mining request returns HTTP 429 with `MINING_DAILY_LIMIT_EXCEEDED`, all using the existing `{"code":"…","error":"…"}` envelope.
- Existing RBAC, request/success DTOs, optimistic locking, Mining configuration and EFIM execution, recommendation eligibility, F06–F07 consumption, and scheduler behavior do not change. No historical row is rewritten, no legacy Store is exempted, and no schema migration is required.

## Concurrency

Catalog mutations lock the owning Store row and check the count in the same transaction. Manual Mining admission locks the authenticated `app_user` row, then counts and inserts within one READ COMMITTED transaction; this serializes simultaneous submissions by the same user while keeping other users independent.
