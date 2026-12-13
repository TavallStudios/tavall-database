package org.tavall.database.resilience.journal;

/**
 * Point-in-time journal counters for health and diagnostics.
 *
 * @param pendingEntries offline-accepted mutations not yet committed (the backlog)
 * @param pendingBytes encoded size of the backlog
 * @param committedEntries committed entries retained for idempotency
 * @param conflictedEntries dead-lettered conflicts awaiting an operator or domain decision
 * @param quarantinedFiles files that failed checksum or schema verification and were isolated
 * @param lastSequence highest sequence ever reserved by this journal
 * @param acceptingWrites whether the journal can currently acknowledge a new mutation durably
 * @param lastRejection reason of the most recent rejected append since the last accepted one; empty otherwise
 */
public record JournalStatistics(long pendingEntries, long pendingBytes, long committedEntries,
        long conflictedEntries, long quarantinedFiles, long lastSequence, boolean acceptingWrites,
        String lastRejection) {

    public JournalStatistics {
        lastRejection = lastRejection == null ? "" : lastRejection;
    }
}
