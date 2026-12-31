# ROC-20261230-003 — Retire the stock shelf

30 December 2026, Asia/Ho_Chi_Minh. Codex on Khoi/feat/automatic-suggestions-no-stock-shelf from BE 6a858ac / FE 197b37e. Local, unreleased.

DEC-20261230-03 withdraws DEC-20261228-18 and the Layout A stock list in DEC-20261228-17. Keep the public industry, existing F03 stock priority, W, snapshots, F06 recommendation rules and explanations. BUNDLE, CROSS_SELL and FBT still require two distinct products. The Merchandiser creates a discount on a PROMOTION placement. The Store Admin activates the campaign. No automatic discount.

Current priority suggestions use PRIORITY_SECTIONS_V3. COMBINED means Expiry and Seasonal. There is no stock array. Reject new STOCK_ONLY campaigns and any submitted STOCK placement with 400. The seven-section capacity policy ignores the saved STOCK key and rejects it on update. V46 checks and old rows remain. Read historical modes and evidence as stored. A legacy STOCK_ONLY layout has no current priority list.

Show existing STOCK placements to staff as “Stock Priority (no longer used)”. Allow only removal when editing a DRAFT. Remove all of them before saving. Affected layouts cannot become ready, be simulated, published, activated or restored by rollback (409). An active campaign continues serving all other sections. Public home omits STOCK entirely.

Verification covers H2, MySQL and frontend regression tests. See AUTO_SUGGESTIONS_REPORT.md in the workspace for results and limitations. No schema change or backfill.
