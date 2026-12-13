package org.tavall.database.resilience.health;

/** Degraded-state classification reported to health, status, CLI and MCP diagnostics. */
public enum ResilienceMode {
    /** Authority reachable, no backlog. */
    NORMAL,
    /** Authority reachable and the journal backlog is draining. */
    RECONCILING,
    /** Authority unreachable; offline-acceptable mutations are journaled, authority-required ones fail closed. */
    DEGRADED_OFFLINE,
    /** The local journal cannot accept durable writes (capacity or I/O); every offline write fails closed. */
    DEGRADED_NOT_DURABLE
}
