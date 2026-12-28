# DEC-20261228-19 — Explanations are built when a recommendation is read

Requested by the owner on 28 December 2026 after the independent review of `dev_v2`. Local, not in `dev_v2` yet.

- The sentences of a recommendation are built at every read from the stored label, the stored metrics and the frozen matrix. Existing recommendations therefore show the corrected text. The original recommendation is never changed. The column `recommendation_analysis.summary` (V44) stays, is written as an empty list and is no longer read. No migration.
- A priority product is named with every reason that raised its frozen W above 1: expiry risk, stock priority, season (with the frozen season name). A reason that the snapshot does not record is shown as "Not available". It is never guessed. The Product name shown is the present one, because the matrix freezes only the Product id.
- Fewer than 5 baskets: "Only N baskets. Check before you approve." is shown and the lift does not lead. **5 is a team default without a published basis.** It is advice only: rules, labels and the number of recommendations do not change.
- When the weakest pair decides the label, that pair is named: "But A and B are not bought together more often than chance."
- "Less often than", "as often as" and "more often than expected by chance" are decided with exact basket counts, never with rounded numbers.
- Cards say "priority product". Lift, bond and the weakest pair stay inside "Analysis information".
- The Product list can add the stock priority and the days to sell out, both sortable. Editing stays one Product at a time.
