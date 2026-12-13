# Database Outage Resistance — Technical Design

> **Document Type:** `TECHNICAL`
> **Owning System:** Tavall Database
> **Modules:** [`tavall-database-resilience-api`](../../tavall-database-resilience-api/README.md) (`API`), [`tavall-database-resilience`](../../tavall-database-resilience/README.md) (`FEATURE`)
> **Direction:** [Offline Durability, Local Fallback & Hydration — 2026-11-26](https://app.notion.com/p/3ef38458ddfd811ab679dbdf04e04b1f) (Notion GENERAL)
> **Governing rules:** tavall-docs `REGISTRIES_CACHES_AND_REPOSITORIES.md` — *File-Backed Durable State (NFS)*, *Cross-Storage Mutation*, *Tavall Cache*
> **Last Reconciled:** 2026-12-13

## Goal

- Services keep working through a database outage of any length.
- No acknowledged mutation is lost: not to a crash, a restart, disk exhaustion or a corrupt file.
- No authority is bypassed: operations that need global authority fail closed.
- A database outage never fails liveness or restarts an otherwise working service.

## Reuse, not a parallel framework

| Concern | Owner reused |
| --- | --- |
| Durable truth | Tavall Database providers (PostgreSQL). The journal is an outage buffer, never a second authority. |
| File mechanics | Tavall Filesystem `FilesystemAtomicOperations`: `replaceAtomically`, `moveAtomically`, fsync, `withExclusiveLock`, `sha256`. |
| Coordination and projections | Redis via `tavall-database-redis-api`; stays non-authoritative. |
| Disposable state | Tavall Cache. A journal entry or dirty snapshot is never placed in a cache tier and never expires. |
| Writes to authority | The domain's existing entity contract, behind `IAuthorityWriter`. The same idempotent writer serves online writes and replay. |

Out of scope by decision:
- No PostgreSQL in Cloud runtime coordination or other deliberately DB-independent systems.
- MongoDB stays retired; nothing here depends on it.

## Operation classification

| Class | Offline | Returns to authority | Examples |
| --- | --- | --- | --- |
| `LOCALLY_AUTHORITATIVE` | Yes (local commit) | No | Executor run state, resume pointers |
| `APPEND_ONLY` | Yes (journal) | At least once, by idempotency key | Logs, analytics, telemetry, job records |
| `OPTIMISTICALLY_MERGEABLE` | Yes (journal + dirty snapshot) | Base revision check, domain merge | Profiles, preferences, non-financial state |
| `GLOBALLY_AUTHORITY_REQUIRED` | **No — fail closed** | Online only | Authorization, settlement, ownership, unique claims, leases |

- `MutationRecordBuilder.build()` rejects a missing class.
- Lint `data.operation-classification-fail-closed` flags offline-acceptable classes in financial, ownership, lease, unique-claim and authorization code.

## Write path

```text
submit(record)
  GLOBALLY_AUTHORITY_REQUIRED -> probe -> online write | REJECTED_AUTHORITY_REQUIRED
  LOCALLY_AUTHORITATIVE       -> local snapshot CAS on base revision -> COMMITTED_LOCAL
  APPEND_ONLY / MERGEABLE     -> backlog empty and probe AVAILABLE -> online write
                                 otherwise -> journal append (fsync) -> ACCEPTED_OFFLINE
                                 journal refuses -> REJECTED_NOT_DURABLE
```

- While a backlog exists, new offline-acceptable writes join the journal, so replay order matches acceptance order.
- A mutation is acknowledged only after the entry file and its directory are fsynced.

## Journal format and crash safety

- One file per entry: `<stateRoot>/<owner>/journal/pending/<20-digit sequence>.mut`.
- Record: magic `TDJ1`, format version, typed fields, payload, SHA-256 trailer.
- Append, under `journal.lock`: reserve sequence (atomic replace of `sequence`), then atomic write of the entry.
- Open: delete unrenamed temporaries (never acknowledged); verify every entry; quarantine failures with a `.reason` file.
- States: `pending/` → `committed/` (retained for idempotency until `compactCommitted`) or `conflicted/` (dead letter with reason).

## Reconciliation

- Sequence order; resumable; stops at the first `AuthorityUnavailableException`.
- Each entry: upcast to the authority's schema (`ISchemaUpcaster`), write, then move to `committed/`, then call `IReconciliationListener` (projection and cache invalidation after commit).
- Conflict: `IConflictResolver` decides `REBASE`, `SUPERSEDED` or `REJECT` from revisions, fencing epochs, payload and mutation ids only, so every node converges.
- Crash after the authority commit but before the move: the replay gets `ALREADY_COMMITTED`.
- Providers recover independently: each probe is reported separately; PostgreSQL authority, Redis projections, Qdrant retrieval and graph memory keep their own owners.

## Health

| Mode | Meaning | Liveness | Authority-required ready |
| --- | --- | --- | --- |
| `NORMAL` | Authority up, no backlog | live | yes |
| `RECONCILING` | Authority up, backlog draining | live | yes |
| `DEGRADED_OFFLINE` | Authority unreachable, journaling | live | no |
| `DEGRADED_NOT_DURABLE` | Authority unreachable and journal refusing | live | no |

- `diagnosticLines()` gives stable `key=value` output: backlog, backlog bytes, conflicts, quarantined, reconciliation progress, durability guarantee.
- Lint `runtime.db-outage-non-restarting-health` flags liveness checks that depend on a database.

## Durability guarantees

| Guarantee | Survives |
| --- | --- |
| `AUTHORITY_COMMITTED` | Everything PostgreSQL WAL and backups survive |
| `LOCAL_JOURNAL_FSYNC` | Process crash, restart, power loss; **not** permanent host loss |
| `LOCAL_JOURNAL_WITH_OFF_HOST_EXPORT` | Also permanent host loss, up to the last export |
| `NONE_FAIL_CLOSED` | Nothing new is acknowledged |

- Permanent node loss: `JournalRecoveryExportHandler` writes AES-256-GCM archives (owner bound as associated data) to an `IRecoveryExportSink`. Restore is idempotent; a tampered or wrongly keyed archive restores nothing.

## Evidence (2026-12-13, branch `working/db-outage-resistance-20261213`)

Real PostgreSQL 17 (`postgres:17-alpine`, Testcontainers); outage = `docker pause` on the container.

| Test | Proves |
| --- | --- |
| `realOutageJournalsOfflineFailsClosedStaysLiveAndReconcilesOnRestoration` | Real outage; offline acceptance; settlement fails closed; liveness stays true; interrupted pass; full restoration |
| `abruptProcessTerminationLosesNoAcknowledgedMutationAndReplayIsIdempotent` | SIGKILL of a writer JVM loses no ACK; JVM halt between commit and journal move replays as `ALREADY_COMMITTED`; exactly-once rows |
| `independentNodeRestartsAndConcurrentOfflineConflictsConvergeDeterministically` | 3 nodes, restarts mid-outage, stale epoch, concurrent edits; forward and reverse replay converge to the same state |
| `prolongedDisconnectionDrainsResumablyAcrossRepeatedOutages` | 300-entry backlog; drain interrupted by a second outage and a node restart; exactly 300 rows |
| `schemaChangeDeployedDuringOutageIsUpcastOnReplay` | Schema v1 mutation upcast to v2 after a deployment during the outage |

Unit coverage: journal recovery, quarantine, capacity floors, classification routing, snapshot quarantine, encrypted export tamper rejection (15 tests).

## Open items

- Consumer adoption: no service composes the gate yet. First candidates are Tavall Web health/status wiring and append-only telemetry.
- Health surfaces: `ResilienceHealthSnapshot` is not yet wired into a live health endpoint, CLI command or MCP tool.
- Real ENOSPC on a tiny filesystem is not exercised; the free-disk floor and I/O rejection paths are.
- Cache hydration after reconciliation goes through `IReconciliationListener`; no AbstractCache tier change was needed.
