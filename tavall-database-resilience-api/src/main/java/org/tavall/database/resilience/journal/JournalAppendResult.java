package org.tavall.database.resilience.journal;

import java.util.Objects;

/**
 * Result of {@link IMutationJournal#append(MutationRecord)}.
 *
 * @param state outcome
 * @param sequence durable sequence when acknowledged, otherwise {@code 0}
 * @param reason operator-facing reason for a rejection; empty when acknowledged
 */
public record JournalAppendResult(JournalAppendState state, long sequence, String reason) {

    public JournalAppendResult {
        Objects.requireNonNull(state, "state");
        reason = reason == null ? "" : reason;
    }

    public static JournalAppendResult accepted(long sequence) {
        return new JournalAppendResult(JournalAppendState.ACCEPTED, sequence, "");
    }

    public static JournalAppendResult duplicate(long sequence) {
        return new JournalAppendResult(JournalAppendState.DUPLICATE, sequence, "");
    }

    public static JournalAppendResult rejected(JournalAppendState state, String reason) {
        if (state.acknowledged()) {
            throw new IllegalArgumentException("rejection state required: " + state);
        }
        return new JournalAppendResult(state, 0, reason);
    }
}
