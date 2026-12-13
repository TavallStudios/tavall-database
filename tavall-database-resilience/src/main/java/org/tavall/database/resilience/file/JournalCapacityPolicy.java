package org.tavall.database.resilience.file;

import java.time.Duration;
import java.util.Objects;

/**
 * Bounds that make disk exhaustion an explicit, fail-closed rejection instead of a torn write.
 *
 * @param maxPendingEntries backlog entry ceiling
 * @param maxPendingBytes backlog byte ceiling
 * @param minFreeDiskBytes free-space floor on the journal's file store
 * @param lockWait wait budget for the cross-process journal lock
 */
public record JournalCapacityPolicy(long maxPendingEntries, long maxPendingBytes, long minFreeDiskBytes,
        Duration lockWait) {

    public JournalCapacityPolicy {
        Objects.requireNonNull(lockWait, "lockWait");
        if (maxPendingEntries < 1 || maxPendingBytes < 1 || minFreeDiskBytes < 0 || lockWait.isNegative()
                || lockWait.isZero()) {
            throw new IllegalArgumentException("capacity bounds must be positive");
        }
    }

    /** 1M entries, 4 GiB backlog, 256 MiB free-disk floor, 5 s lock wait. */
    public static JournalCapacityPolicy defaults() {
        return new JournalCapacityPolicy(1_000_000, 4L * 1024 * 1024 * 1024, 256L * 1024 * 1024, Duration.ofSeconds(5));
    }
}
