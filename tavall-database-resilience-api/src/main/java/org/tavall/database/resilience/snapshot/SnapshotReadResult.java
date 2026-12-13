package org.tavall.database.resilience.snapshot;

import java.util.Objects;
import java.util.Optional;

/**
 * Result of a local snapshot read.
 *
 * @param state outcome
 * @param snapshot the verified snapshot when {@link SnapshotReadState#FOUND}
 * @param reason verification failure when {@link SnapshotReadState#QUARANTINED}
 */
public record SnapshotReadResult(SnapshotReadState state, Optional<LocalRecordSnapshot> snapshot, String reason) {

    public SnapshotReadResult {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(snapshot, "snapshot");
        reason = reason == null ? "" : reason;
    }

    public static SnapshotReadResult found(LocalRecordSnapshot snapshot) {
        return new SnapshotReadResult(SnapshotReadState.FOUND, Optional.of(snapshot), "");
    }

    public static SnapshotReadResult absent() {
        return new SnapshotReadResult(SnapshotReadState.ABSENT, Optional.empty(), "");
    }

    public static SnapshotReadResult quarantined(String reason) {
        return new SnapshotReadResult(SnapshotReadState.QUARANTINED, Optional.empty(), reason);
    }
}
