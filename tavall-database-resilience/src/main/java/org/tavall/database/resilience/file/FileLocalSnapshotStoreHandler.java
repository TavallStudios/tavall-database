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
import java.util.stream.Stream;
import org.tavall.database.resilience.snapshot.ILocalSnapshotStore;
import org.tavall.database.resilience.snapshot.LocalRecordSnapshot;
import org.tavall.database.resilience.snapshot.SnapshotReadResult;
import org.tavall.filesystem.api.FilesystemAtomicOperations;

/**
 * Durable local snapshots under {@code <stateRoot>/<owner>/snapshots/<recordType>/<sha256(recordId)>.snap}.
 * Every snapshot is checksummed; one that fails verification is moved to {@code snapshots-quarantine/} with a
 * reason and is never returned to a reader.
 */
public final class FileLocalSnapshotStoreHandler implements ILocalSnapshotStore {

    private static final String SUFFIX = ".snap";

    private final FilesystemAtomicOperations filesystem;
    private final ResilienceRecordCodec codec;
    private final Path snapshotRoot;
    private final Path quarantineDirectory;

    public FileLocalSnapshotStoreHandler(FilesystemAtomicOperations filesystem, ResilienceRecordCodec codec,
            Path stateRoot, String owner) throws IOException {
        this.filesystem = Objects.requireNonNull(filesystem, "filesystem");
        this.codec = Objects.requireNonNull(codec, "codec");
        ResiliencePaths.requireSegment(owner, "owner");
        this.snapshotRoot = filesystem.createContainedDirectories(stateRoot, owner + "/snapshots");
        this.quarantineDirectory = filesystem.createContainedDirectories(stateRoot, owner + "/snapshots-quarantine");
    }

    @Override
    public synchronized void write(LocalRecordSnapshot snapshot) throws IOException {
        Path directory = filesystem.createContainedDirectories(snapshotRoot,
                ResiliencePaths.requireSegment(snapshot.recordType(), "recordType"));
        filesystem.replaceAtomically(directory.resolve(fileName(snapshot.recordId())), codec.encodeSnapshot(snapshot));
    }

    @Override
    public synchronized SnapshotReadResult read(String recordType, String recordId) {
        Path file = snapshotRoot.resolve(ResiliencePaths.requireSegment(recordType, "recordType"))
                .resolve(fileName(recordId));
        try {
            LocalRecordSnapshot snapshot = codec.decodeSnapshot(Files.readAllBytes(file));
            if (!snapshot.recordId().equals(recordId) || !snapshot.recordType().equals(recordType)) {
                throw new CorruptRecordException("snapshot identity does not match its location");
            }
            return SnapshotReadResult.found(snapshot);
        } catch (NoSuchFileException absent) {
            return SnapshotReadResult.absent();
        } catch (IOException exception) {
            throw new UncheckedIOException("snapshot unreadable: " + file, exception);
        } catch (CorruptRecordException exception) {
            quarantine(file, recordType, exception.getMessage());
            return SnapshotReadResult.quarantined(exception.getMessage());
        }
    }

    @Override
    public synchronized List<LocalRecordSnapshot> dirty() {
        List<LocalRecordSnapshot> dirty = new ArrayList<>();
        try (Stream<Path> typeDirectories = Files.list(snapshotRoot)) {
            for (Path typeDirectory : typeDirectories.sorted().toList()) {
                String recordType = typeDirectory.getFileName().toString();
                try (Stream<Path> files = Files.list(typeDirectory)) {
                    for (Path file : files.filter(path -> path.toString().endsWith(SUFFIX)).sorted().toList()) {
                        readFile(file, recordType).filter(LocalRecordSnapshot::dirty).ifPresent(dirty::add);
                    }
                }
            }
        } catch (IOException exception) {
            throw new UncheckedIOException("snapshot directory unreadable: " + snapshotRoot, exception);
        }
        return List.copyOf(dirty);
    }

    @Override
    public synchronized long quarantinedCount() {
        try (Stream<Path> files = Files.list(quarantineDirectory)) {
            return files.filter(path -> !path.toString().endsWith(".reason")).count();
        } catch (IOException exception) {
            throw new UncheckedIOException("snapshot quarantine unreadable", exception);
        }
    }

    private java.util.Optional<LocalRecordSnapshot> readFile(Path file, String recordType) throws IOException {
        try {
            return java.util.Optional.of(codec.decodeSnapshot(Files.readAllBytes(file)));
        } catch (CorruptRecordException exception) {
            quarantine(file, recordType, exception.getMessage());
            return java.util.Optional.empty();
        }
    }

    private void quarantine(Path file, String recordType, String reason) {
        Path target = quarantineDirectory.resolve(recordType + "-" + file.getFileName() + "-" + System.nanoTime());
        try {
            filesystem.replaceAtomically(target.resolveSibling(target.getFileName() + ".reason"),
                    ("snapshot failed verification: " + reason).getBytes(StandardCharsets.UTF_8));
            filesystem.moveAtomically(file, target);
        } catch (IOException exception) {
            throw new UncheckedIOException("could not quarantine corrupt snapshot " + file, exception);
        }
    }

    private String fileName(String recordId) {
        Objects.requireNonNull(recordId, "recordId");
        return filesystem.sha256(recordId.getBytes(StandardCharsets.UTF_8)) + SUFFIX;
    }
}
