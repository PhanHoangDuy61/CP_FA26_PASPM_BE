# Retail display contracts

SC-07. Poll progress using requestElapsedMs for total time including queue, frozen at terminal stage entry. stageElapsedMs aliases elapsedMs (time since stage entry). Missing stage timestamps can produce null. All durations are milliseconds.

SC-03 / SC-08. Below-cost approval warnings identify the product or bundle by name. Weighted Utility Score sums distinct product utilities in the shared snapshot and measures priority, not money.

SC-02. CartView exposes read-only originalSubtotal = subtotal + savings before discounts, null if either operand is unavailable. subtotal already includes discounts.

SC-02. QuoteView and OrderView expose read-only originalSubtotal = subtotal + savings before discounts. Keep using totalAmount for payment. Do not subtract savings again.

No database migration or historical changes. Verification scope: focused H2 and unit tests. MySQL and end-to-end: NOT RUN.

Focused results: 146 passed, promotion and order recheck 75 passed. Real EFIM NOT RUN.
