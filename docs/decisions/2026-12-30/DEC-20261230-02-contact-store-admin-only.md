# DEC-20261230-02 — Pickup contact is for the Store Admin only

| Field | Value |
|---|---|
| Date | 2026-12-30 (Asia/Ho_Chi_Minh) |
| Source | Product Owner (Nguyễn Minh Khôi, Team Leader / acting Product Owner) |
| Status | OWNER_DECISION |
| Amends | The staff access rule in [DEC-20261230-01](DEC-20261230-01-pickup-contact.md). The rest of that decision stays valid. |

## Decision

1. The pickup contact of an order is visible only to the customer who owns the order and to the Store Admin of the same Store.
2. A Merchandiser of that Store can still open the order, but never receives the contact. `GET /api/store/orders/{orderId}` returns the same order with `contact: null`.
3. The server decides from the role of the authenticated account, never from a request value. It does not read the contact columns for a Merchandiser.
4. The staff screen shows a Merchandiser one line instead of the contact fields: “Contact details are visible to the Store Admin only.” An em dash stays reserved for old orders without contact.

## Unchanged

The response shape, the database schema, status rules, lists and customer endpoints. An order of another Store still returns 404, and a System Admin is still refused.
