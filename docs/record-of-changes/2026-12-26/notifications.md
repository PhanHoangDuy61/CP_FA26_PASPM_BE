# Personal notification inbox

V43 adds notification_inbox, a unique delivery key and paged read indexes. Four authenticated endpoints expose 19 event types. Producers cover F03, F05, F08 and F12 plus expiry scanning. No backfill or changes to historical records. FE polls while visible. See DEC-20261226-01 and the [handoff](../../frontend_handoff/NOTIFICATIONS_HANDOFF.md).
