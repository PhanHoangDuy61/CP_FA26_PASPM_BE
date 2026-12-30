# F01 and F02 field validation

BB-014 / BB-004. DTO validation returns HTTP 400 with error "Invalid request fields", code VALIDATION_ERROR and fieldErrors [{field, message}]. Show messages beside matching inputs and retain a general fallback. Malformed JSON keeps the error-only response. Rejected values are omitted.

No database migration or historical changes. Verification scope: focused H2 and unit tests. MySQL and end-to-end: NOT RUN.

Focused results: 53 passed, login and product recheck 2 passed. KI-02: 5 fresh JVM loopback SMTP sends succeeded. Real provider NOT RUN. No retry added.
