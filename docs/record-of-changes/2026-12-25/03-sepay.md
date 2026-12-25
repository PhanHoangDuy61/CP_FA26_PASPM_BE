
# ROC-20261225-003 — F12 SePay

Duy/Feature/F12-SePay-Online-Payment from c5d3904. UNRELEASED. V42, signed provider adapter, payment method selection, FE contract. Maven compile passed. Local Maven 3.9.12, Java 17, H2 (Flyway V42):
- `mvn -o -B test -Dtest=CartIntegrationTest,OrderStatusTransitionIntegrationTest,CheckoutDemoSettlementGuardTest,FefoAllocationIntegrationTest` passed 125, failures/errors/skips 0.
- After adding signed MockMvc cases, `mvn -o -B test -Dtest=FefoAllocationIntegrationTest` passed 15 (7 reruns, 8 new), failures/errors/skips 0.
- 133 distinct cases. MySQL, CI and SePay provider E2E NOT RUN.

## F12 SePay · 2026-12-25

Default PAY_AT_PICKUP. Optional SEPAY_TRANSFER requires an enabled, allowlisted Store and a signed webhook. Only Store Admin progresses orders. An unpaid transfer cannot enter PREPARING. Verified payment consumes FEFO once and sets PAID / CONFIRMED. Store Admin completion creates one F04 sale. Pickup retains settlement at completion. Provider E2E NOT RUN.
