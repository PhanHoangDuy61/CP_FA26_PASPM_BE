# ROC-20261203-002 — Layout B Product Reuse

- Decision: [DEC-20261203-02](../../decisions/2026-12-03/DEC-20261203-02-layout-product-reuse.md).
- V38 replaces the layout-wide Product uniqueness index with uniqueness within each block. Existing placement IDs, stored revision JSON and historic replay evidence are preserved.
- F07 save and read keep an occurrence ID independent of Product ID. Capacity checks count placements. F07 utility and F08 replay continue to count distinct Products; new reports also record B's placement count.
- The React editor uses occurrence identity for move, reorder and remove. A Product can be added to a different block even if it is already present elsewhere on the board.
