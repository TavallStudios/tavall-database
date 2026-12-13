package org.tavall.database.resilience.handler;

import java.io.IOException;
import java.time.Clock;
import java.util.Objects;
import java.util.Optional;
import org.tavall.database.resilience.authority.AuthorityUnavailableException;
import org.tavall.database.resilience.authority.AuthorityWriteOutcome;
import org.tavall.database.resilience.authority.AuthorityWriteState;
import org.tavall.database.resilience.authority.IAuthorityProbe;
import org.tavall.database.resilience.authority.IAuthorityWriter;
import org.tavall.database.resilience.gate.IResilientWriteGate;
import org.tavall.database.resilience.gate.WriteDecision;
import org.tavall.database.resilience.gate.WriteDecisionState;
import org.tavall.database.resilience.journal.IMutationJournal;
import org.tavall.database.resilience.journal.JournalAppendResult;
import org.tavall.database.resilience.journal.MutationRecord;
import org.tavall.database.resilience.operation.DataOperationClass;
import org.tavall.database.resilience.operation.MutationKind;
import org.tavall.database.resilience.snapshot.ILocalSnapshotStore;
import org.tavall.database.resilience.snapshot.LocalRecordSnapshot;
import org.tavall.database.resilience.snapshot.SnapshotReadResult;
import org.tavall.database.resilience.snapshot.SnapshotReadState;

/**
 * Classification-driven write routing. Offline-acceptable mutations go online only when the authority is
 * reachable and the journal has no backlog (so replay order is preserved); otherwise they are journaled and
 * acknowledged only after the fsync. Authority-required mutations never touch the journal: they commit online
 * or fail closed.
 */
public final class ResilientWriteGateHandler implements IResilientWriteGate {

    private final IMutationJournal journal;
    private final ILocalSnapshotStore snapshots;
    private final IAuthorityProbe authorityProbe;
    private final Clock clock;

    public ResilientWriteGateHandler(IMutationJournal journal, ILocalSnapshotStore snapshots,
            IAuthorityProbe authorityProbe, Clock clock) {
        this.journal = Objects.requireNonNull(journal, "journal");
        this.snapshots = Objects.requireNonNull(snapshots, "snapshots");
        this.authorityProbe = Objects.requireNonNull(authorityProbe, "authorityProbe");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public WriteDecision submit(MutationRecord record, IAuthorityWriter authorityWriter) {
        Objects.requireNonNull(record, "record");
        Objects.requireNonNull(authorityWriter, "authorityWriter");
        return switch (record.operationClass()) {
            case GLOBALLY_AUTHORITY_REQUIRED -> submitAuthorityRequired(record, authorityWriter);
            case LOCALLY_AUTHORITATIVE -> commitLocally(record);
            case APPEND_ONLY, OPTIMISTICALLY_MERGEABLE -> submitOfflineAcceptable(record, authorityWriter);
        };
    }

    private WriteDecision submitAuthorityRequired(MutationRecord record, IAuthorityWriter authorityWriter) {
        boolean authorityReachable = authorityProbe.probe().reachable();
        if (!authorityReachable) {
            return failClosed(authorityProbe.providerName() + " is unreachable");
        }
        try {
            return onlineDecision(authorityWriter.write(record), record);
        } catch (AuthorityUnavailableException exception) {
            return failClosed(exception.getMessage());
        }
    }

    private WriteDecision submitOfflineAcceptable(MutationRecord record, IAuthorityWriter authorityWriter) {
        boolean backlogDraining = journal.hasPending();
        boolean authorityReachable = !backlogDraining && authorityProbe.probe().reachable();
        if (authorityReachable) {
            try {
                return onlineDecision(authorityWriter.write(record), record);
            } catch (AuthorityUnavailableException exception) {
                // Lost the authority mid-write: the writer is idempotent, so journaling now cannot double-apply.
                return acceptOffline(record);
            }
        }
        return acceptOffline(record);
    }

    private WriteDecision acceptOffline(MutationRecord record) {
        JournalAppendResult append = journal.append(record);
        if (!append.state().acknowledged()) {
            return new WriteDecision(WriteDecisionState.REJECTED_NOT_DURABLE, 0, append.reason());
        }
        Optional<String> overlayFailure = record.operationClass() == DataOperationClass.OPTIMISTICALLY_MERGEABLE
                ? writeSnapshot(record, record.baseRevision(), true) : Optional.empty();
        return new WriteDecision(WriteDecisionState.ACCEPTED_OFFLINE, append.sequence(),
                overlayFailure.map(reason -> "journaled; local snapshot overlay not updated: " + reason).orElse(""));
    }

    private WriteDecision commitLocally(MutationRecord record) {
        SnapshotReadResult current = snapshots.read(record.recordType(), record.recordId());
        if (current.state() == SnapshotReadState.QUARANTINED) {
            return new WriteDecision(WriteDecisionState.REJECTED_NOT_DURABLE, 0,
                    "local authority snapshot quarantined: " + current.reason());
        }
        long currentRevision = current.snapshot().map(LocalRecordSnapshot::revision).orElse(0L);
        if (record.kind() != MutationKind.APPEND && currentRevision != record.baseRevision()) {
            return new WriteDecision(WriteDecisionState.CONFLICT, currentRevision,
                    "local revision " + currentRevision + " does not match base " + record.baseRevision());
        }
        long revision = currentRevision + 1;
        Optional<String> failure = writeSnapshot(record, revision, false);
        return failure.map(reason -> new WriteDecision(WriteDecisionState.REJECTED_NOT_DURABLE, 0, reason))
                .orElseGet(() -> new WriteDecision(WriteDecisionState.COMMITTED_LOCAL, revision, ""));
    }

    private WriteDecision onlineDecision(AuthorityWriteOutcome outcome, MutationRecord record) {
        if (outcome.state() == AuthorityWriteState.CONFLICT) {
            return new WriteDecision(WriteDecisionState.CONFLICT, outcome.revision(), outcome.detail());
        }
        if (record.operationClass() == DataOperationClass.OPTIMISTICALLY_MERGEABLE) {
            // The local view follows the committed authority; a failure here only leaves the view stale.
            writeSnapshot(record, outcome.revision(), false);
        }
        return new WriteDecision(WriteDecisionState.COMMITTED_ONLINE, outcome.revision(), "");
    }

    private Optional<String> writeSnapshot(MutationRecord record, long revision, boolean dirty) {
        try {
            snapshots.write(new LocalRecordSnapshot(record.recordType(), record.recordId(), revision,
                    record.schemaVersion(), record.fencingEpoch(), dirty, record.kind() == MutationKind.DELETE,
                    clock.instant(), record.payload()));
            return Optional.empty();
        } catch (IOException | RuntimeException exception) {
            return Optional.of(exception.getClass().getSimpleName() + ": " + exception.getMessage());
        }
    }

    private static WriteDecision failClosed(String reason) {
        return new WriteDecision(WriteDecisionState.REJECTED_AUTHORITY_REQUIRED, 0,
                "authority-required operation failed closed: " + reason);
    }
}
