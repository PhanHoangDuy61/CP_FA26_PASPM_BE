# DEC-20261201-02 — F06 optional review reason

| Field | Value |
|---|---|
| Date | 2026-12-01 (Asia/Bangkok) |
| Source | Explicit Product Owner request in this session |
| Status | OWNER_DECISION; implementation on `Duy/feat/f06-optional-review-reason`, not merged |
| Related | F06 approve/reject API, V36, review history |

## Decision

1. Merchandisers may approve or reject a pending Recommendation with `expectedVersion` and no reason. An omitted or explicit `null` reason is accepted.
2. A supplied reason remains supported, must contain a non-whitespace character, and is limited to 1000 characters. It is trimmed before persistence.
3. Every successful review continues to persist the reviewer, review time, final status, incremented version, append-only history entry, and eligibility evidence. The reason field may be null in both the Recommendation's current review fields and the history row.
4. Existing review reasons and history rows are preserved by the migration. RBAC, optimistic locking, live approval eligibility, and the F07 consumption contract do not change.

## Consequences

- V36 changes only the F06 review reason constraints; no existing row is rewritten.
- API clients may omit the reason or send `null`; clients supplying a note continue to use the existing field.
- Review history remains complete even for a decision without a note.
