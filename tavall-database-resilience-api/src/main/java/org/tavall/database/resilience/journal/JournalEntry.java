package org.tavall.database.resilience.journal;

import java.util.Objects;

/**
 * One journaled mutation with its durable local sequence.
 *
 * @param sequence monotonic local sequence; replay order inside one journal
 * @param state current lifecycle state
 * @param record the classified mutation
 */
public record JournalEntry(long sequence, JournalEntryState state, MutationRecord record) {

    public JournalEntry {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(record, "record");
        if (sequence < 1) {
            throw new IllegalArgumentException("sequence must be >= 1");
        }
    }
}
