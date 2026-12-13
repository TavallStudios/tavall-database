package org.tavall.database.resilience.file;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import org.tavall.database.resilience.export.IJournalRecoveryExporter;
import org.tavall.database.resilience.export.IRecoveryExportSink;
import org.tavall.database.resilience.export.RecoveryExportResult;
import org.tavall.database.resilience.export.RecoveryRestoreResult;
import org.tavall.database.resilience.journal.IMutationJournal;
import org.tavall.database.resilience.journal.JournalAppendResult;
import org.tavall.database.resilience.journal.JournalAppendState;
import org.tavall.database.resilience.journal.JournalEntry;
import org.tavall.database.resilience.journal.MutationRecord;

/**
 * AES-256-GCM export of every uncommitted (pending and conflicted) journal entry, for permanent node loss. The
 * key is supplied by reference from the owner's secret store and never reaches the sink. The owner and format
 * are bound as associated data, so a tampered, truncated or cross-owner archive fails authentication and
 * restores nothing. Restored entries keep their mutation ids, so restore and later replay are idempotent.
 */
public final class JournalRecoveryExportHandler implements IJournalRecoveryExporter {

    private static final int ARCHIVE_MAGIC = 0x54445831; // "TDX1"
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;

    private final IMutationJournal journal;
    private final ResilienceRecordCodec codec;
    private final SecretKey key;
    private final String nodeId;
    private final SecureRandom random = new SecureRandom();
    private final AtomicLong lastExportedSequence = new AtomicLong();

    public JournalRecoveryExportHandler(IMutationJournal journal, ResilienceRecordCodec codec, SecretKey key,
            String nodeId) {
        this.journal = Objects.requireNonNull(journal, "journal");
        this.codec = Objects.requireNonNull(codec, "codec");
        this.key = Objects.requireNonNull(key, "key");
        this.nodeId = ResiliencePaths.requireSegment(nodeId, "nodeId");
        if (!"AES".equalsIgnoreCase(key.getAlgorithm()) || key.getEncoded() == null || key.getEncoded().length != 32) {
            throw new IllegalArgumentException("recovery export requires an AES-256 key");
        }
    }

    @Override
    public RecoveryExportResult export(IRecoveryExportSink sink) throws IOException {
        Objects.requireNonNull(sink, "sink");
        long coveredSequence = journal.statistics().lastSequence();
        List<JournalEntry> entries = new ArrayList<>(journal.pending(Integer.MAX_VALUE));
        entries.addAll(journal.conflicted());
        ByteArrayOutputStream plain = new ByteArrayOutputStream();
        DataOutputStream output = new DataOutputStream(plain);
        output.writeInt(entries.size());
        for (JournalEntry entry : entries) {
            byte[] encoded = codec.encodeMutation(entry.record());
            output.writeLong(entry.sequence());
            output.writeInt(encoded.length);
            output.write(encoded);
        }
        output.flush();
        byte[] iv = new byte[IV_BYTES];
        random.nextBytes(iv);
        byte[] ciphertext = crypt(Cipher.ENCRYPT_MODE, iv, plain.toByteArray());
        ByteArrayOutputStream archive = new ByteArrayOutputStream();
        DataOutputStream archiveOutput = new DataOutputStream(archive);
        archiveOutput.writeInt(ARCHIVE_MAGIC);
        archiveOutput.write(iv);
        archiveOutput.write(ciphertext);
        archiveOutput.flush();
        byte[] encrypted = archive.toByteArray();
        String name = journal.owner() + "-" + nodeId + "-" + String.format("%020d", coveredSequence) + ".tdx";
        sink.store(name, encrypted);
        lastExportedSequence.accumulateAndGet(coveredSequence, Math::max);
        return new RecoveryExportResult(name, entries.size(), sha256Hex(encrypted));
    }

    @Override
    public RecoveryRestoreResult restore(byte[] encryptedArchive, IMutationJournal target) throws IOException {
        Objects.requireNonNull(target, "target");
        if (encryptedArchive == null || encryptedArchive.length < 4 + IV_BYTES + TAG_BITS / 8) {
            throw new IOException("recovery archive is truncated");
        }
        DataInputStream header = new DataInputStream(new ByteArrayInputStream(encryptedArchive));
        if (header.readInt() != ARCHIVE_MAGIC) {
            throw new IOException("not a Tavall Database recovery archive");
        }
        byte[] iv = Arrays.copyOfRange(encryptedArchive, 4, 4 + IV_BYTES);
        byte[] plain = crypt(Cipher.DECRYPT_MODE, iv, Arrays.copyOfRange(encryptedArchive, 4 + IV_BYTES,
                encryptedArchive.length));
        List<MutationRecord> records = decodeAll(plain);
        long restored = 0;
        long duplicates = 0;
        long rejected = 0;
        for (MutationRecord record : records) {
            JournalAppendResult result = target.append(record);
            if (result.state() == JournalAppendState.ACCEPTED) {
                restored++;
            } else if (result.state() == JournalAppendState.DUPLICATE) {
                duplicates++;
            } else {
                rejected++;
            }
        }
        return new RecoveryRestoreResult(restored, duplicates, rejected);
    }

    @Override
    public long lastExportedSequence() {
        return lastExportedSequence.get();
    }

    private List<MutationRecord> decodeAll(byte[] plain) throws IOException {
        DataInputStream input = new DataInputStream(new ByteArrayInputStream(plain));
        int count = input.readInt();
        if (count < 0) {
            throw new IOException("recovery archive entry count is negative");
        }
        List<MutationRecord> records = new ArrayList<>(count);
        for (int position = 0; position < count; position++) {
            input.readLong();
            int length = input.readInt();
            if (length < 0 || length > input.available()) {
                throw new IOException("recovery archive entry length out of range");
            }
            try {
                records.add(codec.decodeMutation(input.readNBytes(length)));
            } catch (CorruptRecordException exception) {
                throw new IOException("recovery archive entry failed verification: " + exception.getMessage(), exception);
            }
        }
        return records;
    }

    private byte[] crypt(int mode, byte[] iv, byte[] input) throws IOException {
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, key, new GCMParameterSpec(TAG_BITS, iv));
            cipher.updateAAD(("tavall-database-resilience-export-v1|" + journal.owner()).getBytes(StandardCharsets.UTF_8));
            return cipher.doFinal(input);
        } catch (AEADBadTagException exception) {
            throw new IOException("recovery archive failed authentication (wrong key, owner, or tampered archive)", exception);
        } catch (GeneralSecurityException exception) {
            throw new IOException("recovery archive cipher unavailable", exception);
        }
    }

    private static String sha256Hex(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (java.security.NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }
}
