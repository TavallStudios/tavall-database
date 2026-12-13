package org.tavall.database.resilience.snapshot;

import java.time.Instant;
import java.util.Arrays;
import java.util.Objects;

/**
 * Durable local view of one record: the last authoritative state plus any offline overlay. A dirty snapshot is
 * never evicted by retention, because it holds state not yet committed to authority.
 *
 * @param recordType typed record family
 * @param recordId stable record identity
 * @param revision last authoritative revision this view is derived from
 * @param schemaVersion payload schema version
 * @param fencingEpoch epoch of the writer of this view
 * @param dirty {@code true} while offline mutations are not yet committed to authority
 * @param tombstone {@code true} when the record is deleted
 * @param updatedAt diagnostic update time only
 * @param payload owner-encoded payload
 */
public record LocalRecordSnapshot(String recordType, String recordId, long revision, int schemaVersion,
        long fencingEpoch, boolean dirty, boolean tombstone, Instant updatedAt, byte[] payload) {

    public LocalRecordSnapshot {
        Objects.requireNonNull(recordType, "recordType");
        Objects.requireNonNull(recordId, "recordId");
        Objects.requireNonNull(updatedAt, "updatedAt");
        payload = payload == null ? new byte[0] : payload.clone();
    }

    @Override
    public byte[] payload() {
        return payload.clone();
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof LocalRecordSnapshot that && recordType.equals(that.recordType)
                && recordId.equals(that.recordId) && revision == that.revision && schemaVersion == that.schemaVersion
                && fencingEpoch == that.fencingEpoch && dirty == that.dirty && tombstone == that.tombstone
                && updatedAt.equals(that.updatedAt) && Arrays.equals(payload, that.payload);
    }

    @Override
    public int hashCode() {
        return Objects.hash(recordType, recordId, revision, schemaVersion, fencingEpoch, dirty, tombstone, updatedAt)
                * 31 + Arrays.hashCode(payload);
    }
}
