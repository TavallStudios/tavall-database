package org.tavall.database.resilience.snapshot;

/** Outcome of a local snapshot read. */
public enum SnapshotReadState {
    FOUND,
    ABSENT,
    /** The stored snapshot failed verification and was isolated; no data is returned (fail closed). */
    QUARANTINED
}
