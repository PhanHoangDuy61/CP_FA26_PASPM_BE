# F12 pagination

SC-09. Store and system reconciliation and customer and store order lists accept page >= 0 and pageSize 1..100 (defaults 0 and 20). An out-of-range integer or offset above 2147483647 returns HTTP 400 INVALID_PAGINATION. Reset the page when resizing.

No database migration or historical changes. Verification scope: focused H2 and unit tests. MySQL and end-to-end: NOT RUN.

Focused results: 84 passed, pagination recheck 1 passed.
