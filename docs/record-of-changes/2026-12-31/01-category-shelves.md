# ROC-20261231-001 — Automatic customer shelves

DEC-20261231-01 adds five optional storefront reads for home, product detail and cart. They use existing public prices, current sellability, frozen snapshot totals and approved groups. No migration, campaign change, new interaction, checkout or cart write. See the F09 contract and handoff.

Verification covers ranking, archive routing, Store and customer isolation, placement precedence, evidence and public response fields in StorefrontIntegrationTest, CategoryShelvesMySqlTest, UtilitySnapshotRoutingTest, PersonalisationIntegrationTest and SuggestionRulesTest. See CATEGORY_SHELVES_REPORT.md for run status and browser evidence. Removing the optional frontend reads before reverting the endpoints restores the previous display.

## Review follow-up

Limit S1 to the top three, use typed headings, apply the majority test to returned categories for display and to each starting category for borrowing, and exclude visible related combo members from detail shelves. The five paths are unchanged. Serve the matching client with this response shape. The client retains late home rows, aligns View all, uses a transparent cart background and preserves Add focus. Regression tests cover direct group placement, industry exclusions and shared selector examples in both repositories.
