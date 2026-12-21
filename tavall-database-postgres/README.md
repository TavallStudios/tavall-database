# tavall-database-postgres

Provides the concrete PostgreSQL implementation of Tavall Database contracts.

## Responsibility

### Owns
- PostgreSQL configuration, builder, connection, query, and Tavall-owned transaction (`executeInTransaction`) integration code.
- Provider-specific persistence APIs and exceptions for PostgreSQL.

### Does Not Own
- The shared database contract definition or external service lifecycle.
- A standalone database runtime.

## Repository Structure

tavall-database/
├── [`tavall-database-core-contracts`](../tavall-database-core-contracts/README.md)
├── **[`tavall-database-postgres`](README.md) ← This Module**
├── [`tavall-database-mongo`](../tavall-database-mongo/README.md)
├── [`tavall-database-redis`](../tavall-database-redis/README.md)
├── [`tavall-database-qdrant`](../tavall-database-qdrant/README.md)
├── [`tavall-database-core`](../tavall-database-core/README.md)
└── [`tavall-database-test-suite`](../tavall-database-test-suite/README.md)

## Relationships

| Module / System | Relationship |
| --- | --- |
| [`tavall-database-core-contracts`](../tavall-database-core-contracts/README.md) | Implements and extends the shared database contracts. |
| [`tavall-database-core`](../tavall-database-core/README.md) | Included in the aggregate consumer module. |
| [`tavall-database-test-suite`](../tavall-database-test-suite/README.md) | Covered by cross-provider verification. |

## Documentation

| Type | Document | Purpose | Surface |
| --- | --- | --- | --- |
| GENERAL | [Repository README](../README.md) | Public overview and module map. | GitHub |
| Technical | [Contribution guide](../CONTRIBUTING.md) | Repository-specific development and validation. | GitHub |
| Technical Design | [PostgreSQL Advisory Transaction Lock](../docs/technical-design/POSTGRES_ADVISORY_TRANSACTION_LOCK_TECHNICAL_DESIGN.md) | Typed transaction-scoped lock capability for atomic entity operations. | GitHub |
| Progression | [Tavall Database Postgres Progression](../docs/progression/TAVALL_DATABASE_POSTGRES_PROGRESSION.md) | Module implementation, validation, and history. | GitHub |
| Progression | [Tavall Database System Progression](../docs/progression/TAVALL_DATABASE_SYSTEM_PROGRESSION.md) | Cross-module architecture and system acceptance. | GitHub |

## Deployment

> This module is not independently deployed.

Runtime owner: `None`. No Deployment record applies to this library or test-only boundary.

## Development

- **Module Type:** `PROVIDER`
- **Runtime:** `None`
- **Current PR Context:** CI transition [#17](https://github.com/TavallStudios/tavall-database/pull/17) targets staging; advisory transaction lock [#29](https://github.com/TavallStudios/tavall-database/pull/29) is synchronized with current main. Entity-access guide #27 and Redis API #30 are merged.
- Repository-specific development guide: [CONTRIBUTING.md](../CONTRIBUTING.md).

- **Progression:** [Module Progression](../docs/progression/TAVALL_DATABASE_POSTGRES_PROGRESSION.md) · [System Progression](../docs/progression/TAVALL_DATABASE_SYSTEM_PROGRESSION.md).
- **Module CI:** Missing in audited main: `.tavallci/ci.yaml`.

<details>
<summary>Documentation Update State</summary>

### Current Locations

| Surface | Sync State | Location | Last Updated | Evidence |
| --- | --- | --- | --- | --- |
| GitHub | `PRIMARY` | `TavallStudios/tavall-database/tavall-database-postgres/README.md` | 2026-09-27 5:59 PM PDT | [PR #26](https://github.com/TavallStudios/tavall-database/pull/26) |
| Notion | `NOT_APPLICABLE` | — | 2026-09-27 12:59 PM PDT | README routing surface; no 1:1 twin is assigned. |

### Update History

| Timestamp | Surface | Event | Location | Previous Location | Evidence | Notes |
| --- | --- | --- | --- | --- | --- | --- |
| 2026-09-27 12:59 PM PDT | GitHub | `CREATED` | `TavallStudios/tavall-database/tavall-database-postgres/README.md` | — | [PR #26](https://github.com/TavallStudios/tavall-database/pull/26) | Added a contextual module README with source-backed ownership and routing. |
| 2026-09-27 5:59 PM PDT | GitHub | `UPDATED` | `TavallStudios/tavall-database/tavall-database-postgres/README.md` | `TavallStudios/tavall-database/tavall-database-postgres/README.md` | [PR #26](https://github.com/TavallStudios/tavall-database/pull/26) | Added module and System Progression routes and recorded module CI state. |

</details>
