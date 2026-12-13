package org.tavall.database.resilience.operation;

/** Shape of one journaled mutation. */
public enum MutationKind {
    /** Create or replace the record at {@code baseRevision + 1}. */
    UPSERT,
    /** Delete the record; journaled and snapshotted as a tombstone so the delete survives replay. */
    DELETE,
    /** Append an immutable entry; no base revision applies. */
    APPEND
}
