# ROC-20270101-001 — Two languages on the customer pages

Unreleased. See DEC-20270101-01.

- `POST /api/storefront/{storeSlug}/suggestions`: each suggestion also returns `reasonType`, and `reasonName`, `reasonCategory` and `reasonCount` when that reason uses them. `reason` is unchanged. An older client can ignore the new fields.
- `openapi.json` and the F01, F09, F10 and F12 handoffs are updated.
- No migration, endpoint, selection, order, limit, price or tracking change.
- Frontend only: the Store home shows at most 8 products per promotion section and 4 combos before “View all”, loads only the chosen Store, and has page numbers in the full list. The F09 handoff has the rules. No API, price, selection or tracking change.

Local evidence, on a disposable MySQL 8.4: SuggestionRulesTest 12, PersonalisationIntegrationTest 6, PersonalisationMySqlIntegrationTest 6, CategoryShelvesMySqlTest 28, StorefrontIntegrationTest 28, CatalogIntegrationTest 17, TransactionExcelImportIntegrationTest 26, RecommendationIntegrationTest 17; no failure. The full backend suite and CI: NOT RUN.
