package org.tavall.database.resilience.journal;

import java.time.Instant;
import java.util.Arrays;
import java.util.Objects;
import java.util.UUID;
import org.tavall.database.resilience.operation.DataOperationClass;
import org.tavall.database.resilience.operation.MutationKind;

/**
 * One classified, versioned mutation. The {@code mutationId} is the stable idempotency key used for replay.
 * Ordering and conflict safety use {@code baseRevision} and {@code fencingEpoch}, never {@code acceptedAt}
 * (wall clocks skew across nodes).
 *
 * @param mutationId stable idempotency key
 * @param owner owning module or domain; the only writer of this record family
 * @param recordType typed record family
 * @param recordId stable record identity inside the family
 * @param operationClass declared operation classification
 * @param kind mutation shape
 * @param baseRevision authoritative revision this mutation was derived from ({@code 0} for a new record)
 * @param schemaVersion payload schema version at acceptance; reconciliation upcasts older versions
 * @param fencingEpoch fencing epoch of the accepting node's lease; stale epochs lose to newer ones
 * @param nodeId accepting node identity
 * @param acceptedAt diagnostic acceptance time only
 * @param payload owner-encoded payload bytes
 */
public record MutationRecord(String mutationId, String owner, String recordType, String recordId,
        DataOperationClass operationClass, MutationKind kind, long baseRevision, int schemaVersion,
        long fencingEpoch, String nodeId, Instant acceptedAt, byte[] payload) {

    public MutationRecord {
        requireText(mutationId, "mutationId");
        requireText(owner, "owner");
        requireText(recordType, "recordType");
        requireText(recordId, "recordId");
        requireText(nodeId, "nodeId");
        Objects.requireNonNull(operationClass, "operationClass");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(acceptedAt, "acceptedAt");
        if (baseRevision < 0 || schemaVersion < 1 || fencingEpoch < 0) {
            throw new IllegalArgumentException("baseRevision and fencingEpoch must be >= 0 and schemaVersion >= 1");
        }
        payload = payload == null ? new byte[0] : payload.clone();
    }

    /** Starts a record with a fresh random idempotency key and the current acceptance time. */
    public static MutationRecordBuilder builder() {
        return new MutationRecordBuilder().mutationId(UUID.randomUUID().toString()).acceptedAt(Instant.now());
    }

    @Override
    public byte[] payload() {
        return payload.clone();
    }

    /** Returns a copy derived from an authoritative conflict state: new base revision, schema and payload. */
    public MutationRecord rebase(long newBaseRevision, int newSchemaVersion, byte[] newPayload) {
        return new MutationRecord(mutationId, owner, recordType, recordId, operationClass, kind, newBaseRevision,
                newSchemaVersion, fencingEpoch, nodeId, acceptedAt, newPayload);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof MutationRecord that && mutationId.equals(that.mutationId) && owner.equals(that.owner)
                && recordType.equals(that.recordType) && recordId.equals(that.recordId)
                && operationClass == that.operationClass && kind == that.kind && baseRevision == that.baseRevision
                && schemaVersion == that.schemaVersion && fencingEpoch == that.fencingEpoch
                && nodeId.equals(that.nodeId) && acceptedAt.equals(that.acceptedAt)
                && Arrays.equals(payload, that.payload);
    }

    @Override
    public int hashCode() {
        return Objects.hash(mutationId, owner, recordType, recordId, operationClass, kind, baseRevision,
                schemaVersion, fencingEpoch, nodeId, acceptedAt) * 31 + Arrays.hashCode(payload);
    }

    @Override
    public String toString() {
        return "MutationRecord[" + mutationId + " " + owner + "/" + recordType + "/" + recordId + " " + operationClass
                + " " + kind + " base=" + baseRevision + " schema=" + schemaVersion + " epoch=" + fencingEpoch
                + " node=" + nodeId + " bytes=" + payload.length + "]";
    }

    private static void requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " is required");
        }
    }
}
