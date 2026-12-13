package org.tavall.database.resilience.gate;

import java.util.Objects;

/**
 * Decision for one submitted mutation.
 *
 * @param state outcome
 * @param revisionOrSequence authoritative revision for online/local commits, journal sequence for offline acceptance
 * @param reason operator-facing reason for a rejection or conflict
 */
public record WriteDecision(WriteDecisionState state, long revisionOrSequence, String reason) {

    public WriteDecision {
        Objects.requireNonNull(state, "state");
        reason = reason == null ? "" : reason;
    }
}
