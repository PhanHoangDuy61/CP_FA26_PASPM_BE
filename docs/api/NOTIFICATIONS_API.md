# Notification API v1

Authenticated personal inbox. See [the FE contract and event catalog](../frontend_handoff/NOTIFICATIONS_HANDOFF.md) and [OpenAPI](openapi.json).

| Method | Route | Result |
|---|---|---|
| GET | /api/notifications | Page with items, page, pageSize, totalElements. Zero-based page, pageSize 1–100 (default 20), unreadOnly defaults to false. |
| GET | /api/notifications/unread-count | unreadCount in current scope |
| PATCH | /api/notifications/{id}/read | Full item with isRead true. Idempotent. |
| PATCH | /api/notifications/read-all | updatedCount across all pages in current scope |

Both PATCH requests have empty bodies. Scope comes from the authenticated account. A missing or inaccessible ID returns 404 NOTIFICATION_NOT_FOUND. An inactive Store loses access to its staff inbox. No public send endpoint. The clock for expiry uses the F03 Store time zone. Polling is client-driven.

The inbox returns English titles and messages for both new and historical notifications. Product names retain their original spelling.

## Order expiry · DEC-20270102-02

ORDER_EXPIRED targets the order owner once per order on either payment method, with entity type ORDER and the order ID. The English title is “Order expired” and the message is “Order #{id} has expired. The items are no longer held.” The Vietnamese client renders its localized text from type and entity ID. The link goes to the order detail, with no placement notice.
