package org.tavall.database.resilience.journal;

import java.util.List;

/**
 * Crash-safe local mutation journal owned by one data owner on one node. A mutation is acknowledged only after
 * it is durable on local storage; a rejected append acknowledges nothing.
 */
public interface IMutationJournal {

    /** @return owner whose mutations this journal holds */
    String owner();

    /** Durably appends one mutation, idempotent by {@link MutationRecord#mutationId()}. */
    JournalAppendResult append(MutationRecord record);

    /** @return up to {@code limit} pending entries in sequence (replay) order */
    List<JournalEntry> pending(int limit);

    /** @return whether any pending entry exists */
    boolean hasPending();

    /** Records that the entry at {@code sequence} is committed to its authority. Idempotent. */
    void markCommitted(long sequence);

    /** Dead-letters the entry at {@code sequence} with a reason. */
    void markConflicted(long sequence, String reason);

    /** @return dead-lettered entries */
    List<JournalEntry> conflicted();

    /** @return files isolated by verification */
    List<QuarantinedFile> quarantined();

    /** Removes committed entries beyond the newest {@code retain}; replay stays idempotent through the target. */
    int compactCommitted(int retain);

    /** @return current counters */
    JournalStatistics statistics();
}
