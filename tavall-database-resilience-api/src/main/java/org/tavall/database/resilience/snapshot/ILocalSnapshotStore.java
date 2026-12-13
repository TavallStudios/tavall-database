package org.tavall.database.resilience.snapshot;

import java.io.IOException;
import java.util.List;

/**
 * Durable, checksummed local snapshots for one owner. Writes are atomic (temp, fsync, rename, directory fsync).
 * A snapshot that fails verification is quarantined and never returned.
 */
public interface ILocalSnapshotStore {

    /** Atomically replaces the snapshot for its record. */
    void write(LocalRecordSnapshot snapshot) throws IOException;

    /** Reads and verifies one snapshot. */
    SnapshotReadResult read(String recordType, String recordId);

    /** @return verified snapshots still holding uncommitted offline state */
    List<LocalRecordSnapshot> dirty();

    /** @return number of snapshots isolated by verification */
    long quarantinedCount();
}
