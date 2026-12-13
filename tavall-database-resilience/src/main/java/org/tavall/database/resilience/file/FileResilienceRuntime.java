package org.tavall.database.resilience.file;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Objects;
import org.tavall.database.resilience.journal.IMutationJournal;
import org.tavall.database.resilience.snapshot.ILocalSnapshotStore;
import org.tavall.filesystem.api.FilesystemAtomicOperations;
import org.tavall.filesystem.system.atomic.AtomicFilesystemOperations;

/**
 * Runtime composition owner for one data owner's file-backed outage resistance on one node: the crash-safe
 * journal and the local snapshot store over Tavall Filesystem atomic primitives. Domain collaborators
 * (authority writer, conflict resolver, upcaster, probes) are composed by the consuming runtime.
 *
 * @param codec shared record codec
 * @param journal crash-safe mutation journal
 * @param snapshots durable local snapshots
 */
public record FileResilienceRuntime(ResilienceRecordCodec codec, IMutationJournal journal,
        ILocalSnapshotStore snapshots) {

    public FileResilienceRuntime {
        Objects.requireNonNull(codec, "codec");
        Objects.requireNonNull(journal, "journal");
        Objects.requireNonNull(snapshots, "snapshots");
    }

    /** Opens (and recovers) the journal and snapshot store under an existing state root. */
    public static FileResilienceRuntime open(Path stateRoot, String owner, JournalCapacityPolicy capacity)
            throws IOException {
        return open(new AtomicFilesystemOperations(), stateRoot, owner, capacity);
    }

    /** Opens with an explicit Tavall Filesystem implementation. */
    public static FileResilienceRuntime open(FilesystemAtomicOperations filesystem, Path stateRoot, String owner,
            JournalCapacityPolicy capacity) throws IOException {
        ResilienceRecordCodec codec = new ResilienceRecordCodec();
        return new FileResilienceRuntime(codec,
                new FileMutationJournalHandler(filesystem, codec, capacity, stateRoot, owner),
                new FileLocalSnapshotStoreHandler(filesystem, codec, stateRoot, owner));
    }
}
