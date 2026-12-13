package org.tavall.database.resilience.journal;

/** Lifecycle of one journal entry. */
public enum JournalEntryState {
    /** Durably accepted locally; not yet committed to its authority. */
    PENDING,
    /** Committed to its authority (or locally authoritative); retained for idempotency until compaction. */
    COMMITTED,
    /** Rejected by deterministic domain conflict resolution; kept as a dead letter, never silently dropped. */
    CONFLICTED
}
