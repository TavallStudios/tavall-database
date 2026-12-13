package org.tavall.database.resilience.journal;

import java.time.Instant;
import org.tavall.database.resilience.operation.DataOperationClass;
import org.tavall.database.resilience.operation.MutationKind;

/**
 * Assembles one {@link MutationRecord}. The operation classification has no default: every caller states it.
 * Schema version defaults to {@code 1}; base revision and fencing epoch default to {@code 0}.
 */
public final class MutationRecordBuilder {

    private String mutationId;
    private String owner;
    private String recordType;
    private String recordId;
    private DataOperationClass operationClass;
    private MutationKind kind = MutationKind.UPSERT;
    private long baseRevision;
    private int schemaVersion = 1;
    private long fencingEpoch;
    private String nodeId;
    private Instant acceptedAt;
    private byte[] payload = new byte[0];

    MutationRecordBuilder() {
    }

    public MutationRecordBuilder mutationId(String value) { this.mutationId = value; return this; }
    public MutationRecordBuilder owner(String value) { this.owner = value; return this; }
    public MutationRecordBuilder recordType(String value) { this.recordType = value; return this; }
    public MutationRecordBuilder recordId(String value) { this.recordId = value; return this; }
    public MutationRecordBuilder operationClass(DataOperationClass value) { this.operationClass = value; return this; }
    public MutationRecordBuilder kind(MutationKind value) { this.kind = value; return this; }
    public MutationRecordBuilder baseRevision(long value) { this.baseRevision = value; return this; }
    public MutationRecordBuilder schemaVersion(int value) { this.schemaVersion = value; return this; }
    public MutationRecordBuilder fencingEpoch(long value) { this.fencingEpoch = value; return this; }
    public MutationRecordBuilder nodeId(String value) { this.nodeId = value; return this; }
    public MutationRecordBuilder acceptedAt(Instant value) { this.acceptedAt = value; return this; }
    public MutationRecordBuilder payload(byte[] value) { this.payload = value; return this; }

    /** Validates and publishes the record; a missing classification is rejected. */
    public MutationRecord build() {
        if (operationClass == null) {
            throw new IllegalStateException("operationClass must be declared explicitly for every mutation");
        }
        return new MutationRecord(mutationId, owner, recordType, recordId, operationClass, kind, baseRevision,
                schemaVersion, fencingEpoch, nodeId, acceptedAt, payload);
    }
}
