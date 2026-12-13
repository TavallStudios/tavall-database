package org.tavall.database.resilience.handler;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import org.tavall.database.resilience.authority.AuthoritativeState;
import org.tavall.database.resilience.authority.AuthorityUnavailableException;
import org.tavall.database.resilience.authority.AuthorityWriteOutcome;
import org.tavall.database.resilience.authority.AuthorityWriteState;
import org.tavall.database.resilience.authority.IAuthorityWriter;
import org.tavall.database.resilience.journal.IMutationJournal;
import org.tavall.database.resilience.journal.JournalEntry;
import org.tavall.database.resilience.journal.MutationRecord;
import org.tavall.database.resilience.operation.MutationKind;
import org.tavall.database.resilience.reconcile.ConflictResolution;
import org.tavall.database.resilience.reconcile.IConflictResolver;
import org.tavall.database.resilience.reconcile.IJournalReconciler;
import org.tavall.database.resilience.reconcile.IReconciliationListener;
import org.tavall.database.resilience.reconcile.ISchemaUpcaster;
import org.tavall.database.resilience.reconcile.ReconciliationProgress;
import org.tavall.database.resilience.reconcile.ReconciliationReport;
import org.tavall.database.resilience.snapshot.ILocalSnapshotStore;
import org.tavall.database.resilience.snapshot.LocalRecordSnapshot;

/**
 * Sequence-ordered, resumable journal replay into the authority. Each entry is upcast to the authority's
 * current schema, written through the same idempotent domain writer used online, and moved to
 * {@code committed} only after the authority confirms it. An outage stops the pass and leaves the remaining
 * entries pending; a crash between the authority commit and the journal move replays as
 * {@link AuthorityWriteState#ALREADY_COMMITTED}.
 */
public final class JournalReconcilerHandler implements IJournalReconciler {

    private final IMutationJournal journal;
    private final IAuthorityWriter authority;
    private final IConflictResolver resolver;
    private final ISchemaUpcaster upcaster;
    private final IReconciliationListener listener;
    private final ILocalSnapshotStore snapshots;
    private final Clock clock;

    private final AtomicLong passes = new AtomicLong();
    private final AtomicLong committedTotal = new AtomicLong();
    private final AtomicLong conflictedTotal = new AtomicLong();
    private final AtomicLong interruptedPasses = new AtomicLong();
    private volatile Instant lastPassAt;
    private volatile boolean lastPassCompleted;

    public JournalReconcilerHandler(IMutationJournal journal, IAuthorityWriter authority, IConflictResolver resolver,
            ISchemaUpcaster upcaster, IReconciliationListener listener, ILocalSnapshotStore snapshots, Clock clock) {
        this.journal = Objects.requireNonNull(journal, "journal");
        this.authority = Objects.requireNonNull(authority, "authority");
        this.resolver = Objects.requireNonNull(resolver, "resolver");
        this.upcaster = Objects.requireNonNull(upcaster, "upcaster");
        this.listener = Objects.requireNonNull(listener, "listener");
        this.snapshots = Objects.requireNonNull(snapshots, "snapshots");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public synchronized ReconciliationReport reconcile(int maxEntries) {
        List<JournalEntry> entries = journal.pending(Math.max(1, maxEntries));
        PassCounters counters = new PassCounters();
        Map<String, CommittedView> committedViews = new LinkedHashMap<>();
        boolean stoppedByOutage = false;
        for (JournalEntry entry : entries) {
            counters.attempted++;
            Optional<CommittedView> view;
            try {
                view = replay(entry, counters);
            } catch (AuthorityUnavailableException outage) {
                stoppedByOutage = true;
                break;
            }
            view.ifPresent(committed -> committedViews.put(committed.key(), committed));
        }
        long remaining = journal.statistics().pendingEntries();
        boolean snapshotsRefreshed = refreshSnapshots(committedViews, remaining == 0);
        passes.incrementAndGet();
        committedTotal.addAndGet(counters.committed + counters.alreadyCommitted + counters.rebased + counters.superseded);
        conflictedTotal.addAndGet(counters.conflicted);
        if (stoppedByOutage) {
            interruptedPasses.incrementAndGet();
        }
        lastPassAt = clock.instant();
        lastPassCompleted = !stoppedByOutage && remaining == 0 && snapshotsRefreshed;
        return new ReconciliationReport(counters.attempted, counters.committed, counters.alreadyCommitted,
                counters.rebased, counters.superseded, counters.conflicted, stoppedByOutage, remaining);
    }

    @Override
    public ReconciliationProgress progress() {
        return new ReconciliationProgress(passes.get(), committedTotal.get(), conflictedTotal.get(),
                interruptedPasses.get(), Optional.ofNullable(lastPassAt), lastPassCompleted);
    }

    private Optional<CommittedView> replay(JournalEntry entry, PassCounters counters)
            throws AuthorityUnavailableException {
        MutationRecord record = upcastIfNeeded(entry.record());
        AuthorityWriteOutcome outcome = authority.write(record);
        switch (outcome.state()) {
            case COMMITTED -> counters.committed++;
            case ALREADY_COMMITTED -> counters.alreadyCommitted++;
            case CONFLICT -> {
                return resolveConflict(entry, record, outcome.current().orElseThrow(), counters);
            }
        }
        return commit(entry, record, outcome.revision());
    }

    private Optional<CommittedView> resolveConflict(JournalEntry entry, MutationRecord record,
            AuthoritativeState current, PassCounters counters) throws AuthorityUnavailableException {
        ConflictResolution resolution = resolver.resolve(record, current);
        switch (resolution.state()) {
            case SUPERSEDED -> {
                counters.superseded++;
                return commit(entry, record, current.revision());
            }
            case REJECT -> {
                counters.conflicted++;
                journal.markConflicted(entry.sequence(), resolution.reason());
                return Optional.empty();
            }
            case REBASE -> {
                MutationRecord rebased = resolution.rebased().orElseThrow();
                AuthorityWriteOutcome retried = authority.write(rebased);
                if (retried.state() == AuthorityWriteState.CONFLICT) {
                    counters.conflicted++;
                    journal.markConflicted(entry.sequence(), "conflict persisted after deterministic rebase onto "
                            + current.revision() + ": " + retried.detail());
                    return Optional.empty();
                }
                counters.rebased++;
                return commit(entry, rebased, retried.revision());
            }
        }
        throw new IllegalStateException("unhandled resolution " + resolution.state());
    }

    private Optional<CommittedView> commit(JournalEntry entry, MutationRecord record, long revision) {
        journal.markCommitted(entry.sequence());
        listener.onCommitted(record, revision);
        return Optional.of(new CommittedView(record, revision));
    }

    private MutationRecord upcastIfNeeded(MutationRecord record) {
        int target = upcaster.targetSchemaVersion(record.recordType());
        boolean outdated = target != Integer.MAX_VALUE && record.schemaVersion() < target;
        if (!outdated) {
            return record;
        }
        MutationRecord upcast = upcaster.upcast(record);
        if (upcast.schemaVersion() != target || !upcast.mutationId().equals(record.mutationId())) {
            throw new IllegalStateException("upcaster must keep the mutation id and reach schema " + target);
        }
        return upcast;
    }

    private boolean refreshSnapshots(Map<String, CommittedView> committedViews, boolean backlogDrained) {
        boolean refreshed = true;
        for (CommittedView view : committedViews.values()) {
            MutationRecord record = view.record();
            if (record.kind() == MutationKind.APPEND) {
                continue;
            }
            try {
                snapshots.write(new LocalRecordSnapshot(record.recordType(), record.recordId(), view.revision(),
                        record.schemaVersion(), record.fencingEpoch(), !backlogDrained,
                        record.kind() == MutationKind.DELETE, clock.instant(), record.payload()));
            } catch (IOException exception) {
                // The authority holds the committed state; a stale local view is refreshed by the next pass.
                refreshed = false;
            }
        }
        return refreshed;
    }

    private static final class PassCounters {
        long attempted;
        long committed;
        long alreadyCommitted;
        long rebased;
        long superseded;
        long conflicted;
    }

    private record CommittedView(MutationRecord record, long revision) {
        String key() {
            return record.recordType() + "/" + record.recordId();
        }
    }
}
