# ROC-20261230-002 — Pickup contact for the Store Admin only

| Field | Value |
|---|---|
| Date and timezone | 2026-12-30, completed 2026-12-31, Asia/Ho_Chi_Minh |
| Agent | Claude |
| Type | Implementation, privacy, documentation |
| Feature | F12 |
| Branch and base | Khoi/fix/contact-store-admin-only from dev_v2, BE 6a858ac and FE 197b37e |
| Release | UNRELEASED |
| Daily summary | [30 December](README.md) |

## 1. Request and scope

Implement [DEC-20261230-02](../../decisions/2026-12-30/DEC-20261230-02-contact-store-admin-only.md). A Merchandiser opens an order without its pickup contact. No migration, no change to the response shape, lists, status rules or customer endpoints.

## 2. Change details

`GET /api/store/orders/{orderId}` takes the stored role of the authenticated account. It reads the contact columns only for a Store Admin and returns `contact: null` to a Merchandiser. The staff screen shows a Merchandiser one line instead of the contact fields.

## 3. Files changed

- `CatalogAccess`, `CheckoutContracts`, `CheckoutService`, `StoreCheckoutController` and `CartIntegrationTest`.
- F12 contract, handoff and feature page, RBAC matrix, OpenAPI, API changelog, SRS FR-12.9 and this record.
- FE staff order detail and its tests in commit 3b2f080.

## 4. API and compatibility impact

The response shape is the same. A Merchandiser client that read `contact` now receives null. No deployment order is required between the two repositories.

## 5. Verification executed in this session

- `./mvnw -B test -Dtest='CartIntegrationTest,Checkout*Test,OpenApi*Test'` on H2: 57 tests, 0 failures, 0 errors, 1 skipped (`CheckoutV40UpgradeMySqlTest`, which needs MySQL).
- The new test checks both roles, the SQL sent for a Merchandiser, a role change with the same token, another Store, System Admin, customer and an old order without contact.
- NOT RUN on this branch alone: the full MySQL and mining suite. It runs on the merged code.

## 6. Previous evidence referenced

None.

## 7. Limitations and next actions

A contact that a Merchandiser saw before this change is not recalled.

## 8. Delivery

Committed on the branch. The merge into dev_v2 is recorded by its merge commit.
