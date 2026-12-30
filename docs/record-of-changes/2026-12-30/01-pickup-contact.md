# ROC-20261230-001 — Pickup contact

| Field | Value |
|---|---|
| Date and timezone | 2026-12-30, Asia/Ho_Chi_Minh |
| Agent | Codex |
| Type | Implementation, database, privacy, documentation |
| Feature | F12 |
| Branch and base | Khoi/feat/checkout-contact from origin/dev_v2, BE 7913408 and FE 6b1f1a3 |
| Release | UNRELEASED |
| Daily summary | [30 December](README.md) |

## 1. Request and scope

Implement [DEC-20261230-01](../../decisions/2026-12-30/DEC-20261230-01-pickup-contact.md). Require a pickup contact for signed-in buyers on either payment method. No delivery, guest checkout, payment changes or account edits.

## 2. Change details

V48 adds four nullable columns without backfill. Validate the request, normalize the Vietnamese phone to domestic digits, insert the snapshot in the order transaction and compare it on replay. Retrieve it only after checking customer ownership or Store access. Redact request and contact string representations. Keep the form in page memory across cart and quote changes and freeze pending retries. Both detail views display plain text.

## 3. Files changed

- V48__pickup_contact.sql and storefront/checkout/{PickupContact,CheckoutContracts,CheckoutService,CustomerCheckoutController,StoreCheckoutController}.
- Cart, storefront migration, checkout and layout integration tests plus OrderFixture. The V40 test supplies the new writer columns in its isolated fixture. No tracked seed or demo client posts an order.
- F12 contract, handoff, OpenAPI, API index and changelog, product references and F12 feature page.
- FE customer cart, checkout, API types, order detail, StoreOrdersView and tests in local commit 1d69486.

## 4. API and compatibility impact

POST checkout/orders requires contact. GET customer and staff detail add nullable contact. Deploy V48 first and coordinate both clients. Existing orders stay readable. Other response shapes and permissions remain unchanged.

## 5. Verification executed in this session


- Initial checkout and migration tests failed before implementation. Full BE clean verify on isolated H2 and MySQL, with FoodMart enabled, reported 1,457 tests, 1,448 passed, zero failures or errors and nine conditional skips. A separate run after OpenAPI annotation and validation-test refinements passed 75/75, including V47 data upgrades and both cart suites. Do not add those counts together.
- NOT RUN in the full suite due to absent optional inputs or flags: JPA clone (5), natural lease (2), legacy jar (1), stability matrix (1).
- FE passed 1,006 Node tests plus 42 and 122 Vitest tests, lint and production build. Build warned about large chunks. Customer multi-cart, UX and resume scripts passed with simulated HTTP responses. Checked 1280×680 and a reduced 390×390 viewport with phone focus. Physical keyboard/device testing and real payments NOT RUN.
- Staff orders verified legacy placeholders and both roles' contact fields, then failed the inline reservation and compact progress check at 320 px. Payment operations timed out looking for “No receiving account is configured.” Both failures reproduced on untouched FE 6b1f1a3.

## 6. Previous evidence referenced

No previous run was counted.

## 7. Limitations and next actions

Resolve the two existing staff browser failures separately. Browser tests use fixtures. Database and access checks use backend integration tests.

## 8. Delivery

Local commits only. No push, merge or deployment.
