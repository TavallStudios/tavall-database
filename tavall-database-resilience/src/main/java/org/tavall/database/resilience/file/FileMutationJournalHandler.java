package org.tavall.database.resilience.file;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;
import org.tavall.database.resilience.journal.IMutationJournal;
import org.tavall.database.resilience.journal.JournalAppendResult;
import org.tavall.database.resilience.journal.JournalAppendState;
import org.tavall.database.resilience.journal.JournalEntry;
import org.tavall.database.resilience.journal.JournalEntryState;
import org.tavall.database.resilience.journal.JournalStatistics;
import org.tavall.database.resilience.journal.MutationRecord;
import org.tavall.database.resilience.journal.QuarantinedFile;
import org.tavall.filesystem.api.FilesystemAtomicOperations;

/**
 * Crash-safe file journal for one owner on one node, built only on Tavall Filesystem atomic primitives.
 *
 * <p>Layout under {@code <stateRoot>/<owner>/journal}: {@code pending/}, {@code committed/},
 * {@code conflicted/}, {@code quarantine/}, a {@code sequence} reservation file and {@code journal.lock}.
 * One file per entry, named by its zero-padded sequence. An append reserves its sequence (atomic replace of
 * the reservation file) and then writes the entry (fsynced temporary, atomic rename, directory fsync), both
 * under the cross-process exclusive lock, before acknowledging. A crash before the rename leaves only an
 * unacknowledged temporary, which open removes. A crash after it leaves a complete, verifiable entry.</p>
 */
public final class FileMutationJournalHandler implements IMutationJournal {

    private static final String ENTRY_SUFFIX = ".mut";
    private static final String REASON_SUFFIX = ".reason";

    private final FilesystemAtomicOperations filesystem;
    private final ResilienceRecordCodec codec;
    private final JournalCapacityPolicy capacity;
    private final String owner;
    private final Path pendingDirectory;
    private final Path committedDirectory;
    private final Path conflictedDirectory;
    private final Path quarantineDirectory;
    private final Path sequenceFile;
    private final Path lockFile;
    private final JournalMutationIndex index = new JournalMutationIndex();

    private long lastSequence;
    private long pendingEntries;
    private long pendingBytes;
    private long committedEntries;
    private long conflictedEntries;
    private long quarantinedFiles;
    private String lastRejection = "";

    /**
     * Opens (creating when absent) the journal and recovers it: interrupted temporaries are removed, every
     * entry is verified, and entries failing verification are quarantined with a reason.
     *
     * @param stateRoot existing owner state root (a physical location, not an identity)
     */
    public FileMutationJournalHandler(FilesystemAtomicOperations filesystem, ResilienceRecordCodec codec,
            JournalCapacityPolicy capacity, Path stateRoot, String owner) throws IOException {
        this.filesystem = Objects.requireNonNull(filesystem, "filesystem");
        this.codec = Objects.requireNonNull(codec, "codec");
        this.capacity = Objects.requireNonNull(capacity, "capacity");
        this.owner = ResiliencePaths.requireSegment(owner, "owner");
        Path journalRoot = filesystem.createContainedDirectories(stateRoot, owner + "/journal");
        this.pendingDirectory = filesystem.createContainedDirectories(journalRoot, "pending");
        this.committedDirectory = filesystem.createContainedDirectories(journalRoot, "committed");
        this.conflictedDirectory = filesystem.createContainedDirectories(journalRoot, "conflicted");
        this.quarantineDirectory = filesystem.createContainedDirectories(journalRoot, "quarantine");
        this.sequenceFile = journalRoot.resolve("sequence");
        this.lockFile = journalRoot.resolve("journal.lock");
        recover();
    }

    @Override
    public String owner() {
        return owner;
    }

    @Override
    public synchronized JournalAppendResult append(MutationRecord record) {
        Objects.requireNonNull(record, "record");
        if (!owner.equals(record.owner())) {
            throw new IllegalArgumentException("journal of " + owner + " cannot hold a mutation owned by " + record.owner());
        }
        Optional<JournalMutationIndex.IndexedEntry> existing = index.find(record.mutationId());
        if (existing.isPresent()) {
            return JournalAppendResult.duplicate(existing.get().sequence());
        }
        byte[] encoded = codec.encodeMutation(record);
        Optional<String> capacityRejection = capacityRejection(encoded.length);
        if (capacityRejection.isPresent()) {
            return reject(JournalAppendState.REJECTED_CAPACITY, capacityRejection.get());
        }
        try {
            long sequence = filesystem.withExclusiveLock(lockFile, capacity.lockWait(), () -> writeUnderLock(encoded));
            index.record(record.mutationId(), sequence, JournalEntryState.PENDING, encoded.length);
            pendingEntries++;
            pendingBytes += encoded.length;
            lastRejection = "";
            return JournalAppendResult.accepted(sequence);
        } catch (IOException | UncheckedIOException exception) {
            return reject(JournalAppendState.REJECTED_UNAVAILABLE,
                    "journal write was not made durable: " + rootMessage(exception));
        }
    }

    @Override
    public synchronized List<JournalEntry> pending(int limit) {
        return readEntries(pendingDirectory, JournalEntryState.PENDING, limit);
    }

    @Override
    public synchronized boolean hasPending() {
        return pendingEntries > 0;
    }

    @Override
    public synchronized void markCommitted(long sequence) {
        transition(sequence, committedDirectory, JournalEntryState.COMMITTED, null);
    }

    @Override
    public synchronized void markConflicted(long sequence, String reason) {
        transition(sequence, conflictedDirectory, JournalEntryState.CONFLICTED, reason == null ? "" : reason);
    }

    @Override
    public synchronized List<JournalEntry> conflicted() {
        return readEntries(conflictedDirectory, JournalEntryState.CONFLICTED, Integer.MAX_VALUE);
    }

    @Override
    public synchronized List<QuarantinedFile> quarantined() {
        List<QuarantinedFile> files = new ArrayList<>();
        for (Path file : listEntries(quarantineDirectory, "")) {
            if (file.getFileName().toString().endsWith(REASON_SUFFIX)) {
                continue;
            }
            Path reasonFile = file.resolveSibling(file.getFileName() + REASON_SUFFIX);
            String reason = readText(reasonFile).orElse("reason unavailable");
            files.add(new QuarantinedFile(file.toString(), reason));
        }
        return List.copyOf(files);
    }

    @Override
    public synchronized int compactCommitted(int retain) {
        List<Path> committed = listEntries(committedDirectory, ENTRY_SUFFIX);
        int removable = Math.max(0, committed.size() - Math.max(0, retain));
        for (int position = 0; position < removable; position++) {
            Path file = committed.get(position);
            // Owner-defined retention of committed entries: replay stays idempotent through the authority.
            filesystem.deleteTree(file);
            index.forget(sequenceOf(file));
            committedEntries--;
        }
        return removable;
    }

    @Override
    public synchronized JournalStatistics statistics() {
        boolean acceptingWrites = capacityRejection(0).isEmpty() && lastRejection.isEmpty();
        return new JournalStatistics(pendingEntries, pendingBytes, committedEntries, conflictedEntries,
                quarantinedFiles, lastSequence, acceptingWrites, lastRejection);
    }

    private long writeUnderLock(byte[] encoded) {
        try {
            long sequence = Math.max(lastSequence, readReservedSequence()) + 1;
            filesystem.replaceAtomically(sequenceFile, Long.toString(sequence).getBytes(StandardCharsets.US_ASCII));
            lastSequence = sequence;
            filesystem.replaceAtomically(pendingDirectory.resolve(fileName(sequence)), encoded);
            return sequence;
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private Optional<String> capacityRejection(long additionalBytes) {
        if (pendingEntries >= capacity.maxPendingEntries()) {
            return Optional.of("journal backlog reached " + capacity.maxPendingEntries() + " entries");
        }
        if (pendingBytes + additionalBytes > capacity.maxPendingBytes()) {
            return Optional.of("journal backlog would exceed " + capacity.maxPendingBytes() + " bytes");
        }
        try {
            long usable = Files.getFileStore(pendingDirectory).getUsableSpace();
            if (usable - additionalBytes < capacity.minFreeDiskBytes()) {
                return Optional.of("free disk " + usable + " bytes is below the " + capacity.minFreeDiskBytes()
                        + " byte floor");
            }
        } catch (IOException exception) {
            return Optional.of("journal file store unreadable: " + exception.getMessage());
        }
        return Optional.empty();
    }

    private JournalAppendResult reject(JournalAppendState state, String reason) {
        lastRejection = reason;
        return JournalAppendResult.rejected(state, reason);
    }

    private void transition(long sequence, Path targetDirectory, JournalEntryState state, String reason) {
        Path source = pendingDirectory.resolve(fileName(sequence));
        Path target = targetDirectory.resolve(fileName(sequence));
        if (!Files.exists(source)) {
            if (Files.exists(target)) {
                return;
            }
            throw new IllegalStateException("no pending journal entry at sequence " + sequence);
        }
        long bytes = index.findBySequence(sequence).map(JournalMutationIndex.IndexedEntry::encodedBytes)
                .orElseGet(() -> sizeOf(source));
        try {
            if (reason != null) {
                filesystem.replaceAtomically(target.resolveSibling(target.getFileName() + REASON_SUFFIX),
                        reason.getBytes(StandardCharsets.UTF_8));
            }
            filesystem.moveAtomically(source, target);
        } catch (IOException exception) {
            throw new UncheckedIOException("journal transition to " + state + " failed for sequence " + sequence, exception);
        }
        index.transition(sequence, state);
        pendingEntries--;
        pendingBytes -= bytes;
        if (state == JournalEntryState.COMMITTED) {
            committedEntries++;
        } else {
            conflictedEntries++;
        }
    }

    private List<JournalEntry> readEntries(Path directory, JournalEntryState state, int limit) {
        List<JournalEntry> entries = new ArrayList<>();
        for (Path file : listEntries(directory, ENTRY_SUFFIX)) {
            if (entries.size() >= limit) {
                break;
            }
            Optional<MutationRecord> record = readVerified(file, state);
            record.ifPresent(value -> entries.add(new JournalEntry(sequenceOf(file), state, value)));
        }
        return List.copyOf(entries);
    }

    private Optional<MutationRecord> readVerified(Path file, JournalEntryState state) {
        try {
            MutationRecord record = codec.decodeMutation(Files.readAllBytes(file));
            if (!owner.equals(record.owner())) {
                throw new CorruptRecordException("entry owner " + record.owner() + " does not match journal " + owner);
            }
            return Optional.of(record);
        } catch (NoSuchFileException raced) {
            return Optional.empty();
        } catch (IOException exception) {
            throw new UncheckedIOException("journal entry unreadable: " + file, exception);
        } catch (CorruptRecordException exception) {
            quarantine(file, state, exception.getMessage());
            return Optional.empty();
        }
    }

    private void quarantine(Path file, JournalEntryState state, String reason) {
        long bytes = sizeOf(file);
        long sequence = sequenceOf(file);
        Path target = quarantineDirectory.resolve(file.getFileName() + "." + state.name().toLowerCase());
        try {
            filesystem.replaceAtomically(target.resolveSibling(target.getFileName() + REASON_SUFFIX),
                    (state + " entry failed verification: " + reason).getBytes(StandardCharsets.UTF_8));
            filesystem.moveAtomically(file, target);
        } catch (IOException exception) {
            throw new UncheckedIOException("could not quarantine corrupt journal entry " + file, exception);
        }
        boolean indexed = index.findBySequence(sequence).isPresent();
        index.forget(sequence);
        quarantinedFiles++;
        if (indexed) {
            switch (state) {
                case PENDING -> { pendingEntries--; pendingBytes -= bytes; }
                case COMMITTED -> committedEntries--;
                case CONFLICTED -> conflictedEntries--;
            }
        }
    }

    private void recover() throws IOException {
        index.clear();
        for (Path directory : List.of(pendingDirectory, committedDirectory, conflictedDirectory)) {
            for (Path file : listEntries(directory, "")) {
                if (file.getFileName().toString().startsWith(".")) {
                    // An interrupted atomic write: never renamed into place, so never acknowledged.
                    filesystem.deleteTree(file);
                }
            }
        }
        recoverDirectory(pendingDirectory, JournalEntryState.PENDING);
        recoverDirectory(committedDirectory, JournalEntryState.COMMITTED);
        recoverDirectory(conflictedDirectory, JournalEntryState.CONFLICTED);
        quarantinedFiles = listEntries(quarantineDirectory, "").stream()
                .filter(file -> !file.getFileName().toString().endsWith(REASON_SUFFIX)).count();
        lastSequence = Math.max(lastSequence, readReservedSequence());
    }

    private void recoverDirectory(Path directory, JournalEntryState state) {
        for (Path file : listEntries(directory, ENTRY_SUFFIX)) {
            long sequence = sequenceOf(file);
            lastSequence = Math.max(lastSequence, sequence);
            Optional<MutationRecord> record = readVerified(file, state);
            if (record.isEmpty()) {
                continue;
            }
            long bytes = sizeOf(file);
            index.record(record.get().mutationId(), sequence, state, bytes);
            switch (state) {
                case PENDING -> { pendingEntries++; pendingBytes += bytes; }
                case COMMITTED -> committedEntries++;
                case CONFLICTED -> conflictedEntries++;
            }
        }
    }

    private long readReservedSequence() {
        Optional<String> text = readText(sequenceFile);
        if (text.isEmpty()) {
            return 0;
        }
        try {
            return Long.parseLong(text.get().trim());
        } catch (NumberFormatException exception) {
            // A torn reservation file only loses the reservation; entries on disk still bound the sequence.
            return 0;
        }
    }

    private static Optional<String> readText(Path file) {
        try {
            return Optional.of(Files.readString(file, StandardCharsets.UTF_8));
        } catch (NoSuchFileException absent) {
            return Optional.empty();
        } catch (IOException exception) {
            throw new UncheckedIOException("journal metadata unreadable: " + file, exception);
        }
    }

    private static List<Path> listEntries(Path directory, String suffix) {
        try (Stream<Path> files = Files.list(directory)) {
            return files.filter(file -> file.getFileName().toString().endsWith(suffix)).sorted().toList();
        } catch (IOException exception) {
            throw new UncheckedIOException("journal directory unreadable: " + directory, exception);
        }
    }

    private static long sizeOf(Path file) {
        try {
            return Files.size(file);
        } catch (IOException exception) {
            return 0;
        }
    }

    private static String fileName(long sequence) {
        return String.format("%020d", sequence) + ENTRY_SUFFIX;
    }

    private static long sequenceOf(Path file) {
        String name = file.getFileName().toString();
        int end = name.indexOf('.');
        return Long.parseLong(end < 0 ? name : name.substring(0, end));
    }

    private static String rootMessage(Throwable throwable) {
        Throwable cause = throwable;
        while (cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause.getClass().getSimpleName() + ": " + cause.getMessage();
    }
}
