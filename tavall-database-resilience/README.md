# tavall-database-resilience

File-backed outage resistance for one data owner on one node: a crash-safe mutation journal, durable local snapshots, the classification-driven write gate, resumable reconciliation, health reporting and encrypted recovery export. Built only on [Tavall Filesystem](https://github.com/TavallStudios/tavall-filesystem) atomic primitives. Design: [Database Outage Resistance — Technical Design](../docs/technical-design/DATABASE_OUTAGE_RESISTANCE_TECHNICAL_DESIGN.md).

## Responsibility

### Owns
- `FileMutationJournalHandler`: per-entry files under `<stateRoot>/<owner>/journal/{pending,committed,conflicted,quarantine}`. Each append reserves its sequence, then writes the entry (fsynced temporary, atomic rename, directory fsync) under the cross-process exclusive lock, before acknowledging.
- `FileLocalSnapshotStoreHandler`: checksummed snapshots; a corrupt one is quarantined with a reason and never returned.
- `ResilienceRecordCodec`: compact versioned binary encoding sealed with SHA-256. No Java serialization.
- `JournalCapacityPolicy`: backlog and free-disk floors that turn disk exhaustion into an explicit rejection.
- `ResilientWriteGateHandler`, `JournalReconcilerHandler`, `ResilienceHealthReporterHandler`.
- `JournalRecoveryExportHandler`: AES-256-GCM export of uncommitted entries, owner-bound, tamper-evident.
- `FileResilienceRuntime`: runtime composition of journal and snapshot store.

### Does Not Own
- Domain writers, probes, resolvers and upcasters. Consumers supply them.
- Scheduling of reconciliation passes. The consuming runtime decides when to call `reconcile`.
- Key material. The export key is a reference resolved by the consumer's secret store.

## Repository Structure

tavall-database/
├── [`tavall-database-resilience-api`](../tavall-database-resilience-api/README.md)
├── **[`tavall-database-resilience`](README.md) ← This Module**
└── [`tavall-database-test-suite`](../tavall-database-test-suite/README.md)

## Dependency Rules

- `api`: `tavall-database-resilience-api`, `org.tavall.filesystem:tavall-filesystem-api:0.1.2`.
- `implementation`: `org.tavall.filesystem:tavall-filesystem:0.1.2` (`AtomicFilesystemOperations`).
- No database client, Redis client or cache dependency.

## Failure Handling

| Failure | Behaviour |
| --- | --- |
| Process killed mid-append | Unrenamed temporaries are removed on open; renamed entries verify. Acknowledged entries survive. |
| Torn or bit-flipped entry or snapshot | Checksum fails; the file moves to quarantine with a reason; it is counted in health and never applied. |
| Disk full or backlog ceiling | Append returns `REJECTED_CAPACITY` or `REJECTED_UNAVAILABLE`; nothing is acknowledged; health reports `DEGRADED_NOT_DURABLE`. |
| Authority lost mid-reconcile | The pass stops; remaining entries stay pending; the next pass resumes in order. |
| Crash between authority commit and journal move | Replay returns `ALREADY_COMMITTED` from the idempotent writer. |
| Permanent node loss | Restore the latest encrypted export into a replacement node's journal and reconcile. |

## Usage

```java
FileResilienceRuntime runtime = FileResilienceRuntime.open(stateRoot, "profiles", JournalCapacityPolicy.defaults());
IResilientWriteGate gate = new ResilientWriteGateHandler(runtime.journal(), runtime.snapshots(), postgresProbe, clock);
WriteDecision decision = gate.submit(record, profileAuthorityWriter);
// The consuming runtime calls reconcile on its own schedule once the probe reports AVAILABLE.
new JournalReconcilerHandler(runtime.journal(), profileAuthorityWriter, resolver, upcaster, projections,
        runtime.snapshots(), clock).reconcile(500);
```

## Tests and Evidence

- Unit: `FileMutationJournalHandlerTest` (9) and `ResilientWriteGateHandlerTest` (6) in this module.
- Real provider: `DatabaseOutageResistanceIntegrationTest` (5) in `tavall-database-test-suite`, against `postgres:17-alpine` frozen with `docker pause`.

## Relationships

| Module / System | Relationship |
| --- | --- |
| [`tavall-database-resilience-api`](../tavall-database-resilience-api/README.md) | Contracts implemented here. |
| [Tavall Filesystem](https://github.com/TavallStudios/tavall-filesystem) | Atomic write, rename, lock and digest primitives. |
| [`tavall-database-test-suite`](../tavall-database-test-suite/README.md) | Real PostgreSQL outage proofs. |

## Documentation

| Type | Document | Purpose | Surface |
| --- | --- | --- | --- |
| Technical | [Database Outage Resistance — Technical Design](../docs/technical-design/DATABASE_OUTAGE_RESISTANCE_TECHNICAL_DESIGN.md) | Contracts, failure model, evidence. | GitHub |
| Progression | [Resilience Progression](../docs/progression/TAVALL_DATABASE_RESILIENCE_PROGRESSION.md) | Implementation and validation state. | GitHub |

## Development

- **Module Type:** `FEATURE`
- **Runtime:** Owning consumer runtime (not deployed by this module)
- **CI Definition:** Module-local `.tavallci/ci.yaml` is not present (repository-wide gap).
