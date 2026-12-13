package org.tavall.database.resilience.reconcile;

import java.util.Objects;
import java.util.Optional;
import org.tavall.database.resilience.journal.MutationRecord;

/**
 * Decision for one conflict.
 *
 * @param state decision
 * @param rebased the rebased mutation for {@link ConflictResolutionState#REBASE}
 * @param reason operator-facing reason
 */
public record ConflictResolution(ConflictResolutionState state, Optional<MutationRecord> rebased, String reason) {

    public ConflictResolution {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(rebased, "rebased");
        reason = reason == null ? "" : reason;
        if (state == ConflictResolutionState.REBASE && rebased.isEmpty()) {
            throw new IllegalArgumentException("REBASE requires a rebased mutation");
        }
    }

    public static ConflictResolution rebase(MutationRecord rebased, String reason) {
        return new ConflictResolution(ConflictResolutionState.REBASE, Optional.of(rebased), reason);
    }

    public static ConflictResolution superseded(String reason) {
        return new ConflictResolution(ConflictResolutionState.SUPERSEDED, Optional.empty(), reason);
    }

    public static ConflictResolution reject(String reason) {
        return new ConflictResolution(ConflictResolutionState.REJECT, Optional.empty(), reason);
    }
}
