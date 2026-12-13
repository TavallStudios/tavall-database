package org.tavall.database.resilience.authority;

/**
 * Role a provider plays. Each role recovers independently and keeps its own ownership:
 * PostgreSQL stays durable authority, Redis stays coordination/projection, Qdrant stays semantic retrieval,
 * and graph memory stays with its Graphiti/Graphify owner.
 */
public enum DataProviderRole {
    /** Durable authority (PostgreSQL through Tavall Database). */
    DURABLE_AUTHORITY,
    /** Coordination, leases and rebuildable projections (Redis). Never durable authority. */
    COORDINATION_PROJECTION,
    /** Semantic retrieval index (Qdrant). Rebuildable from authority. */
    SEMANTIC_RETRIEVAL,
    /** Temporal/structure graph memory owned by its memory-plane owner. */
    GRAPH_MEMORY
}
