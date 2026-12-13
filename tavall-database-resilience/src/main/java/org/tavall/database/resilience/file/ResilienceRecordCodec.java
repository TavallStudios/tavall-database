package org.tavall.database.resilience.file;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.Arrays;
import org.tavall.database.resilience.journal.MutationRecord;
import org.tavall.database.resilience.operation.DataOperationClass;
import org.tavall.database.resilience.operation.MutationKind;
import org.tavall.database.resilience.snapshot.LocalRecordSnapshot;

/**
 * Compact, versioned binary encoding for journal entries and local snapshots. Every encoding ends with a
 * SHA-256 over all preceding bytes; decoding verifies magic, format version and checksum before any field is
 * trusted, so a torn, truncated or bit-flipped file is rejected (fail closed). No Java serialization.
 */
public final class ResilienceRecordCodec {

    static final int MUTATION_MAGIC = 0x54444A31; // "TDJ1"
    static final int SNAPSHOT_MAGIC = 0x54445331; // "TDS1"
    static final int FORMAT_VERSION = 1;
    private static final int DIGEST_BYTES = 32;
    private static final int MAX_PAYLOAD_BYTES = 64 * 1024 * 1024;

    /** Encodes a mutation. */
    public byte[] encodeMutation(MutationRecord record) {
        return sealed(output -> {
            output.writeInt(MUTATION_MAGIC);
            output.writeInt(FORMAT_VERSION);
            output.writeUTF(record.mutationId());
            output.writeUTF(record.owner());
            output.writeUTF(record.recordType());
            output.writeUTF(record.recordId());
            output.writeUTF(record.operationClass().name());
            output.writeUTF(record.kind().name());
            output.writeLong(record.baseRevision());
            output.writeInt(record.schemaVersion());
            output.writeLong(record.fencingEpoch());
            output.writeUTF(record.nodeId());
            output.writeLong(record.acceptedAt().getEpochSecond());
            output.writeInt(record.acceptedAt().getNano());
            writeBytes(output, record.payload());
        });
    }

    /** Decodes and verifies a mutation. */
    public MutationRecord decodeMutation(byte[] bytes) throws CorruptRecordException {
        DataInputStream input = verified(bytes, MUTATION_MAGIC);
        try {
            String mutationId = input.readUTF();
            String owner = input.readUTF();
            String recordType = input.readUTF();
            String recordId = input.readUTF();
            DataOperationClass operationClass = DataOperationClass.valueOf(input.readUTF());
            MutationKind kind = MutationKind.valueOf(input.readUTF());
            long baseRevision = input.readLong();
            int schemaVersion = input.readInt();
            long fencingEpoch = input.readLong();
            String nodeId = input.readUTF();
            Instant acceptedAt = Instant.ofEpochSecond(input.readLong(), input.readInt());
            byte[] payload = readBytes(input);
            requireFullyConsumed(input);
            return new MutationRecord(mutationId, owner, recordType, recordId, operationClass, kind, baseRevision,
                    schemaVersion, fencingEpoch, nodeId, acceptedAt, payload);
        } catch (IOException | IllegalArgumentException exception) {
            throw new CorruptRecordException("mutation fields failed verification: " + exception.getMessage(), exception);
        }
    }

    /** Encodes a snapshot. */
    public byte[] encodeSnapshot(LocalRecordSnapshot snapshot) {
        return sealed(output -> {
            output.writeInt(SNAPSHOT_MAGIC);
            output.writeInt(FORMAT_VERSION);
            output.writeUTF(snapshot.recordType());
            output.writeUTF(snapshot.recordId());
            output.writeLong(snapshot.revision());
            output.writeInt(snapshot.schemaVersion());
            output.writeLong(snapshot.fencingEpoch());
            output.writeBoolean(snapshot.dirty());
            output.writeBoolean(snapshot.tombstone());
            output.writeLong(snapshot.updatedAt().getEpochSecond());
            output.writeInt(snapshot.updatedAt().getNano());
            writeBytes(output, snapshot.payload());
        });
    }

    /** Decodes and verifies a snapshot. */
    public LocalRecordSnapshot decodeSnapshot(byte[] bytes) throws CorruptRecordException {
        DataInputStream input = verified(bytes, SNAPSHOT_MAGIC);
        try {
            String recordType = input.readUTF();
            String recordId = input.readUTF();
            long revision = input.readLong();
            int schemaVersion = input.readInt();
            long fencingEpoch = input.readLong();
            boolean dirty = input.readBoolean();
            boolean tombstone = input.readBoolean();
            Instant updatedAt = Instant.ofEpochSecond(input.readLong(), input.readInt());
            byte[] payload = readBytes(input);
            requireFullyConsumed(input);
            return new LocalRecordSnapshot(recordType, recordId, revision, schemaVersion, fencingEpoch, dirty,
                    tombstone, updatedAt, payload);
        } catch (IOException | IllegalArgumentException exception) {
            throw new CorruptRecordException("snapshot fields failed verification: " + exception.getMessage(), exception);
        }
    }

    private static DataInputStream verified(byte[] bytes, int expectedMagic) throws CorruptRecordException {
        if (bytes == null || bytes.length < 8 + DIGEST_BYTES) {
            throw new CorruptRecordException("record is truncated (" + (bytes == null ? 0 : bytes.length) + " bytes)");
        }
        int bodyLength = bytes.length - DIGEST_BYTES;
        byte[] expected = Arrays.copyOfRange(bytes, bodyLength, bytes.length);
        byte[] actual = digest().digest(Arrays.copyOf(bytes, bodyLength));
        if (!MessageDigest.isEqual(expected, actual)) {
            throw new CorruptRecordException("checksum mismatch");
        }
        DataInputStream input = new DataInputStream(new ByteArrayInputStream(bytes, 0, bodyLength));
        try {
            int magic = input.readInt();
            int version = input.readInt();
            if (magic != expectedMagic) {
                throw new CorruptRecordException("unexpected record magic " + Integer.toHexString(magic));
            }
            if (version != FORMAT_VERSION) {
                throw new CorruptRecordException("unsupported record format version " + version);
            }
            return input;
        } catch (IOException exception) {
            throw new CorruptRecordException("record header unreadable", exception);
        }
    }

    private static void requireFullyConsumed(DataInputStream input) throws IOException {
        if (input.available() != 0) {
            throw new IOException("trailing bytes after record body");
        }
    }

    private static void writeBytes(DataOutputStream output, byte[] bytes) throws IOException {
        output.writeInt(bytes.length);
        output.write(bytes);
    }

    private static byte[] readBytes(DataInputStream input) throws IOException {
        int length = input.readInt();
        if (length < 0 || length > MAX_PAYLOAD_BYTES) {
            throw new IOException("payload length out of range: " + length);
        }
        return input.readNBytes(length);
    }

    private static byte[] sealed(BodyWriter writer) {
        try {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            DataOutputStream output = new DataOutputStream(buffer);
            writer.write(output);
            output.flush();
            byte[] body = buffer.toByteArray();
            output.write(digest().digest(body));
            output.flush();
            return buffer.toByteArray();
        } catch (IOException exception) {
            throw new IllegalStateException("in-memory record encoding failed", exception);
        }
    }

    private static MessageDigest digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    @FunctionalInterface
    private interface BodyWriter {
        void write(DataOutputStream output) throws IOException;
    }
}
