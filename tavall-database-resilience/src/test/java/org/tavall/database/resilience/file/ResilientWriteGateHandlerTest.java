package org.tavall.database.resilience.file;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.tavall.database.resilience.authority.AuthorityState;
import org.tavall.database.resilience.authority.AuthorityUnavailableException;
import org.tavall.database.resilience.authority.AuthorityWriteOutcome;
import org.tavall.database.resilience.authority.DataProviderRole;
import org.tavall.database.resilience.authority.IAuthorityProbe;
import org.tavall.database.resilience.authority.IAuthorityWriter;
import org.tavall.database.resilience.gate.WriteDecision;
import org.tavall.database.resilience.gate.WriteDecisionState;
import org.tavall.database.resilience.handler.JournalReconcilerHandler;
import org.tavall.database.resilience.handler.ResilienceHealthReporterHandler;
import org.tavall.database.resilience.handler.ResilientWriteGateHandler;
import org.tavall.database.resilience.health.DurabilityGuarantee;
import org.tavall.database.resilience.health.ResilienceHealthSnapshot;
import org.tavall.database.resilience.health.ResilienceMode;
import org.tavall.database.resilience.journal.MutationRecord;
import org.tavall.database.resilience.operation.DataOperationClass;
import org.tavall.database.resilience.reconcile.IConflictResolver;
import org.tavall.database.resilience.reconcile.IReconciliationListener;
import org.tavall.database.resilience.reconcile.ISchemaUpcaster;
import org.tavall.database.resilience.snapshot.SnapshotReadState;

class ResilientWriteGateHandlerTest {

    @TempDir
    Path stateRoot;

    private final AtomicReference<AuthorityState> authorityState = new AtomicReference<>(AuthorityState.AVAILABLE);
    private final List<MutationRecord> committed = new ArrayList<>();
    private final IAuthorityProbe probe = new IAuthorityProbe() {
        @Override public String providerName() { return "postgres"; }
        @Override public DataProviderRole role() { return DataProviderRole.DURABLE_AUTHORITY; }
        @Override public AuthorityState probe() { return authorityState.get(); }
    };
    private final IAuthorityWriter writer = record -> {
        if (!authorityState.get().reachable()) {
            throw new AuthorityUnavailableException("postgres unreachable");
        }
        committed.add(record);
        return AuthorityWriteOutcome.committed(committed.size());
    };

    @Test
    void authorityRequiredOperationsFailClosedOfflineAndAreNeverJournaled() throws IOException {
        FileResilienceRuntime runtime = runtime(JournalCapacityPolicy.defaults());
        ResilientWriteGateHandler gate = gate(runtime);
        authorityState.set(AuthorityState.UNREACHABLE);

        WriteDecision decision = gate.submit(record("settlement-1", DataOperationClass.GLOBALLY_AUTHORITY_REQUIRED), writer);

        assertEquals(WriteDecisionState.REJECTED_AUTHORITY_REQUIRED, decision.state());
        assertFalse(decision.state().accepted());
        assertEquals(0, runtime.journal().statistics().pendingEntries());
    }

    @Test
    void mergeableOperationsJournalOfflineAndReconcileAfterRestoration() throws IOException {
        FileResilienceRuntime runtime = runtime(JournalCapacityPolicy.defaults());
        ResilientWriteGateHandler gate = gate(runtime);
        authorityState.set(AuthorityState.UNREACHABLE);

        WriteDecision offline = gate.submit(record("profile-1", DataOperationClass.OPTIMISTICALLY_MERGEABLE), writer);
        WriteDecision appended = gate.submit(record("event-1", DataOperationClass.APPEND_ONLY), writer);

        assertEquals(WriteDecisionState.ACCEPTED_OFFLINE, offline.state());
        assertEquals(WriteDecisionState.ACCEPTED_OFFLINE, appended.state());
        assertTrue(runtime.snapshots().read("profile", "profile-1").snapshot().orElseThrow().dirty());
        ResilienceHealthSnapshot degraded = health(runtime).snapshot();
        assertEquals(ResilienceMode.DEGRADED_OFFLINE, degraded.mode());
        assertTrue(degraded.live(), "database unavailability never fails liveness");
        assertFalse(degraded.authorityRequiredReady());
        assertEquals(2, degraded.journal().pendingEntries());
        assertEquals(DurabilityGuarantee.LOCAL_JOURNAL_FSYNC, degraded.guarantee());

        authorityState.set(AuthorityState.AVAILABLE);
        WriteDecision whileDraining = gate.submit(record("profile-2", DataOperationClass.OPTIMISTICALLY_MERGEABLE), writer);
        assertEquals(WriteDecisionState.ACCEPTED_OFFLINE, whileDraining.state(), "backlog keeps replay order");
        assertEquals(ResilienceMode.RECONCILING, health(runtime).snapshot().mode());

        reconciler(runtime).reconcile(100);

        assertEquals(List.of("profile-1", "event-1", "profile-2"), committed.stream().map(MutationRecord::recordId).toList());
        assertEquals(ResilienceMode.NORMAL, health(runtime).snapshot().mode());
        assertFalse(runtime.snapshots().read("profile", "profile-1").snapshot().orElseThrow().dirty());
        assertEquals(WriteDecisionState.COMMITTED_ONLINE,
                gate.submit(record("profile-3", DataOperationClass.OPTIMISTICALLY_MERGEABLE), writer).state());
    }

    @Test
    void fullJournalFailsClosedAndReportsNotDurable() throws IOException {
        FileResilienceRuntime runtime = runtime(new JournalCapacityPolicy(1, 1 << 20, 0, Duration.ofSeconds(1)));
        ResilientWriteGateHandler gate = gate(runtime);
        authorityState.set(AuthorityState.UNREACHABLE);
        gate.submit(record("a", DataOperationClass.APPEND_ONLY), writer);

        WriteDecision rejected = gate.submit(record("b", DataOperationClass.APPEND_ONLY), writer);

        assertEquals(WriteDecisionState.REJECTED_NOT_DURABLE, rejected.state());
        ResilienceHealthSnapshot snapshot = health(runtime).snapshot();
        assertEquals(ResilienceMode.DEGRADED_NOT_DURABLE, snapshot.mode());
        assertEquals(DurabilityGuarantee.NONE_FAIL_CLOSED, snapshot.guarantee());
        assertTrue(snapshot.live());
    }

    @Test
    void locallyAuthoritativeCommitsWithoutAnyAuthorityAndChecksBaseRevision() throws IOException {
        FileResilienceRuntime runtime = runtime(JournalCapacityPolicy.defaults());
        ResilientWriteGateHandler gate = gate(runtime);
        authorityState.set(AuthorityState.UNREACHABLE);

        assertEquals(WriteDecisionState.COMMITTED_LOCAL,
                gate.submit(record("run-1", DataOperationClass.LOCALLY_AUTHORITATIVE), writer).state());
        assertEquals(WriteDecisionState.CONFLICT,
                gate.submit(record("run-1", DataOperationClass.LOCALLY_AUTHORITATIVE), writer).state());
    }

    @Test
    void corruptSnapshotIsQuarantinedAndNeverRead() throws IOException {
        FileResilienceRuntime runtime = runtime(JournalCapacityPolicy.defaults());
        gate(runtime).submit(record("run-1", DataOperationClass.LOCALLY_AUTHORITATIVE), writer);
        Path snapshotFile;
        try (var files = Files.walk(stateRoot.resolve("owner-a/snapshots"))) {
            snapshotFile = files.filter(file -> file.toString().endsWith(".snap")).findFirst().orElseThrow();
        }
        Files.write(snapshotFile, "garbage".getBytes(StandardCharsets.UTF_8));

        assertEquals(SnapshotReadState.QUARANTINED, runtime.snapshots().read("profile", "run-1").state());
        assertEquals(1, runtime.snapshots().quarantinedCount());
        assertEquals(WriteDecisionState.COMMITTED_LOCAL,
                gate(runtime).submit(record("run-1", DataOperationClass.LOCALLY_AUTHORITATIVE), writer).state(),
                "after quarantine the local authority restarts from an explicit, reported empty state");
    }

    @Test
    void encryptedExportRestoresOnReplacementNodeAndRejectsTampering() throws IOException {
        FileResilienceRuntime lost = runtime(JournalCapacityPolicy.defaults());
        authorityState.set(AuthorityState.UNREACHABLE);
        gate(lost).submit(record("p1", DataOperationClass.OPTIMISTICALLY_MERGEABLE), writer);
        gate(lost).submit(record("p2", DataOperationClass.APPEND_ONLY), writer);
        byte[] keyBytes = new byte[32];
        new SecureRandom().nextBytes(keyBytes);
        SecretKeySpec key = new SecretKeySpec(keyBytes, "AES");
        JournalRecoveryExportHandler exporter = new JournalRecoveryExportHandler(lost.journal(), lost.codec(), key, "node-1");
        AtomicReference<byte[]> offHost = new AtomicReference<>();

        exporter.export((name, archive) -> offHost.set(archive));
        assertEquals(DurabilityGuarantee.LOCAL_JOURNAL_WITH_OFF_HOST_EXPORT, health(lost, exporter).snapshot().guarantee());

        Path replacementRoot = Files.createDirectory(stateRoot.resolve("replacement"));
        FileResilienceRuntime replacement = FileResilienceRuntime.open(replacementRoot, "owner-a", JournalCapacityPolicy.defaults());
        assertEquals(2, exporter.restore(offHost.get(), replacement.journal()).restored());
        assertEquals(2, exporter.restore(offHost.get(), replacement.journal()).duplicates());

        byte[] tampered = offHost.get().clone();
        tampered[tampered.length - 1] ^= 1;
        assertThrows(IOException.class, () -> exporter.restore(tampered, replacement.journal()));
        assertEquals(2, replacement.journal().statistics().pendingEntries());
    }

    private FileResilienceRuntime runtime(JournalCapacityPolicy policy) throws IOException {
        return FileResilienceRuntime.open(stateRoot, "owner-a", policy);
    }

    private ResilientWriteGateHandler gate(FileResilienceRuntime runtime) {
        return new ResilientWriteGateHandler(runtime.journal(), runtime.snapshots(), probe, Clock.systemUTC());
    }

    private JournalReconcilerHandler reconciler(FileResilienceRuntime runtime) {
        return new JournalReconcilerHandler(runtime.journal(), writer, IConflictResolver.rejectAll(),
                ISchemaUpcaster.identity(), IReconciliationListener.none(), runtime.snapshots(), Clock.systemUTC());
    }

    private ResilienceHealthReporterHandler health(FileResilienceRuntime runtime) {
        return new ResilienceHealthReporterHandler(runtime.journal(), reconciler(runtime), List.of(probe),
                Optional.empty(), Clock.systemUTC());
    }

    private ResilienceHealthReporterHandler health(FileResilienceRuntime runtime, JournalRecoveryExportHandler exporter) {
        return new ResilienceHealthReporterHandler(runtime.journal(), reconciler(runtime), List.of(probe),
                Optional.of(exporter), Clock.systemUTC());
    }

    private static MutationRecord record(String id, DataOperationClass operationClass) {
        return MutationRecord.builder().owner("owner-a").recordType("profile").recordId(id).nodeId("node-1")
                .operationClass(operationClass).payload(id.getBytes(StandardCharsets.UTF_8)).build();
    }
}
