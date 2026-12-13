package org.tavall.database.resilience.reconcile;

/** Decision of a deterministic domain conflict resolver. */
public enum ConflictResolutionState {
    /** Re-apply the mutation rebased onto the current authoritative revision with a merged payload. */
    REBASE,
    /** The authoritative state already reflects the intent; commit the entry without writing. */
    SUPERSEDED,
    /** Dead-letter the mutation; it must not be applied. */
    REJECT
}
