package org.tavall.database.resilience.authority;

import java.util.Arrays;
import java.util.Objects;

/**
 * Current authoritative state of a record, returned with a conflict so domain resolution is deterministic.
 *
 * @param revision current authoritative revision
 * @param fencingEpoch epoch of the last authoritative writer
 * @param schemaVersion payload schema version
 * @param tombstone whether the record is deleted at authority
 * @param payload owner-encoded payload
 */
public record AuthoritativeState(long revision, long fencingEpoch, int schemaVersion, boolean tombstone,
        byte[] payload) {

    public AuthoritativeState {
        payload = payload == null ? new byte[0] : payload.clone();
    }

    @Override
    public byte[] payload() {
        return payload.clone();
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof AuthoritativeState that && revision == that.revision
                && fencingEpoch == that.fencingEpoch && schemaVersion == that.schemaVersion
                && tombstone == that.tombstone && Arrays.equals(payload, that.payload);
    }

    @Override
    public int hashCode() {
        return Objects.hash(revision, fencingEpoch, schemaVersion, tombstone) * 31 + Arrays.hashCode(payload);
    }
}
