package org.tavall.database.resilience.file;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Typed operation-state owner for the journal's idempotency index (mutation id to durable sequence and state).
 * Rebuilt from disk on open; cleared on close. Not thread-safe: the owning journal serialises access.
 */
final class JournalMutationIndex {

    private final Map<String, IndexedEntry> entries = new HashMap<>();
    private final Map<Long, String> idsBySequence = new HashMap<>();

    void record(String mutationId, long sequence, org.tavall.database.resilience.journal.JournalEntryState state,
            long encodedBytes) {
        entries.put(mutationId, new IndexedEntry(sequence, state, encodedBytes));
        idsBySequence.put(sequence, mutationId);
    }

    Optional<IndexedEntry> find(String mutationId) {
        return Optional.ofNullable(entries.get(mutationId));
    }

    Optional<IndexedEntry> findBySequence(long sequence) {
        String mutationId = idsBySequence.get(sequence);
        return mutationId == null ? Optional.empty() : Optional.ofNullable(entries.get(mutationId))
                .map(entry -> entry.withId(mutationId));
    }

    void transition(long sequence, org.tavall.database.resilience.journal.JournalEntryState state) {
        String mutationId = idsBySequence.get(sequence);
        if (mutationId != null) {
            IndexedEntry current = entries.get(mutationId);
            entries.put(mutationId, new IndexedEntry(current.sequence(), state, current.encodedBytes()));
        }
    }

    void forget(long sequence) {
        String mutationId = idsBySequence.remove(sequence);
        if (mutationId != null) {
            entries.remove(mutationId);
        }
    }

    void clear() {
        entries.clear();
        idsBySequence.clear();
    }

    record IndexedEntry(long sequence, org.tavall.database.resilience.journal.JournalEntryState state,
            long encodedBytes, String mutationId) {

        IndexedEntry(long sequence, org.tavall.database.resilience.journal.JournalEntryState state, long encodedBytes) {
            this(sequence, state, encodedBytes, "");
        }

        IndexedEntry withId(String id) {
            return new IndexedEntry(sequence, state, encodedBytes, id);
        }
    }
}
