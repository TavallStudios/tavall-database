# tavall-database-resilience-api

Provider-free contracts that let Tavall services keep working through a database outage of any length without losing an acknowledged write or bypassing an authority. Design: [Database Outage Resistance — Technical Design](../docs/technical-design/DATABASE_OUTAGE_RESISTANCE_TECHNICAL_DESIGN.md).

## Responsibility

### Owns
- `DataOperationClass`: the classification every data operation declares (`LOCALLY_AUTHORITATIVE`, `APPEND_ONLY`, `OPTIMISTICALLY_MERGEABLE`, `GLOBALLY_AUTHORITY_REQUIRED`).
- `MutationRecord` / `MutationRecordBuilder`: stable idempotency key, base revision, schema version, fencing epoch, tombstones (`MutationKind.DELETE`). The builder has no default classification.
- `IMutationJournal` and its results: durable acknowledgement, idempotent append, backlog statistics, quarantine.
- `ILocalSnapshotStore`, `LocalRecordSnapshot`: checksummed local views with dirty tagging.
- `IAuthorityProbe`, `IAuthorityWriter`, `AuthorityWriteOutcome`, `AuthoritativeState`, `DataProviderRole`.
- `IResilientWriteGate`, `WriteDecision`: classification-driven routing and fail-closed decisions.
- `IJournalReconciler`, `IConflictResolver`, `ISchemaUpcaster`, `IReconciliationListener`: resumable replay contracts.
- `IResilienceHealthReporter`, `ResilienceHealthSnapshot`, `ResilienceMode`, `DurabilityGuarantee`: degraded-state visibility.
- `IJournalRecoveryExporter`, `IRecoveryExportSink`: encrypted off-host export for permanent node loss.

### Does Not Own
- A persistence framework, entity API or second source of truth. Durable truth stays in Tavall Database providers (PostgreSQL).
- Domain conflict rules, schema upcasts, payload formats or key layouts. Domain owners implement those interfaces.
- Cache placement or expiry. Tavall Cache stays disposable; a journal or dirty snapshot is never a cache entry.
- Cloud runtime coordination. Cloud stays PostgreSQL-free.

## Repository Structure

tavall-database/
├── [`tavall-database-core-contracts`](../tavall-database-core-contracts/README.md)
├── **[`tavall-database-resilience-api`](README.md) ← This Module**
├── [`tavall-database-resilience`](../tavall-database-resilience/README.md)
└── [`tavall-database-test-suite`](../tavall-database-test-suite/README.md)

## Dependency Rules

- Depends on `tavall-database-core-contracts` only (`api`).
- `verifyProviderFreeApi` fails `check` if PostgreSQL, Redis, MongoDB, Hibernate or Tavall Filesystem reaches the compile classpath.

## Key Invariants

- `ResilienceHealthSnapshot.live()` is always `true`. A database outage degrades a service; it never fails liveness or triggers a restart.
- `GLOBALLY_AUTHORITY_REQUIRED` mutations are never journaled. They commit online or fail closed.
- Only `JournalAppendState.ACCEPTED` and `DUPLICATE` are acknowledgements.
- Ordering and conflict safety use base revisions and fencing epochs, never wall-clock time.

## Relationships

| Module / System | Relationship |
| --- | --- |
| [`tavall-database-core-contracts`](../tavall-database-core-contracts/README.md) | Upstream contract dependency (`api`). |
| [`tavall-database-resilience`](../tavall-database-resilience/README.md) | File-backed implementation. |
| [`tavall-database-test-suite`](../tavall-database-test-suite/README.md) | Real PostgreSQL outage proofs. |

## Documentation

| Type | Document | Purpose | Surface |
| --- | --- | --- | --- |
| Technical | [Database Outage Resistance — Technical Design](../docs/technical-design/DATABASE_OUTAGE_RESISTANCE_TECHNICAL_DESIGN.md) | Contracts, failure model, evidence. | GitHub |
| Progression | [Resilience Progression](../docs/progression/TAVALL_DATABASE_RESILIENCE_PROGRESSION.md) | Implementation and validation state. | GitHub |
| GENERAL | [Tavall Database, Cache & Registry Runtime — GENERAL](https://app.notion.com/p/3ef38458ddfd811ab679dbdf04e04b1f) | Offline durability direction (2026-11-26). | Notion |

## Development

- **Module Type:** `API`
- **Runtime:** Owning consumer runtime (not deployed by this module)
- **CI Definition:** Module-local `.tavallci/ci.yaml` is not present (repository-wide gap, as for the other modules).
