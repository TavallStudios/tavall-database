package org.tavall.database.resilience;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.tavall.database.resilience.file.FileResilienceRuntime;
import org.tavall.database.resilience.file.JournalCapacityPolicy;
import org.tavall.database.resilience.gate.WriteDecision;
import org.tavall.database.resilience.gate.WriteDecisionState;
import org.tavall.database.resilience.handler.JournalReconcilerHandler;
import org.tavall.database.resilience.handler.ResilienceHealthReporterHandler;
import org.tavall.database.resilience.handler.ResilientWriteGateHandler;
import org.tavall.database.resilience.health.ResilienceHealthSnapshot;
import org.tavall.database.resilience.health.ResilienceMode;
import org.tavall.database.resilience.journal.MutationRecord;
import org.tavall.database.resilience.operation.DataOperationClass;
import org.tavall.database.resilience.operation.MutationKind;
import org.tavall.database.resilience.reconcile.IReconciliationListener;
import org.tavall.database.resilience.reconcile.ISchemaUpcaster;
import org.tavall.database.resilience.reconcile.ReconciliationReport;

/**
 * Real-provider outage proof against PostgreSQL 17. The outage is a real one: the database container is
 * frozen with {@code docker pause}, so connections hang and time out exactly as on a partitioned host.
 */
@Testcontainers
class DatabaseOutageResistanceIntegrationTest {

    @Container
    private static final GenericContainer<?> POSTGRES = new GenericContainer<>("postgres:17-alpine")
            .withEnv("POSTGRES_PASSWORD", "outage-test")
            .withExposedPorts(5432)
            .waitingFor(Wait.forLogMessage(".*database system is ready to accept connections.*\\s", 2));

    @TempDir
    Path stateRoot;

    private boolean paused;

    @AfterEach
    void restoreProvider() {
        if (paused) {
            resume();
        }
    }

    @Test
    void realOutageJournalsOfflineFailsClosedStaysLiveAndReconcilesOnRestoration() throws Exception {
        ProfileAuthority authority = authority("outage");
        Node node = node(authority, "node-1", 1);
        assertEquals(WriteDecisionState.COMMITTED_ONLINE, node.submit(profile("p1", 0, 1, "m-seed", "name", "seed")).state());

        pause();
        WriteDecision mergeable = node.submit(profile("p1", 1, 1, "m-offline", "name", "offline"));
        WriteDecision appended = node.submit(event("login-1"));
        WriteDecision settlement = node.submit(authorityRequired("invoice-7"));

        assertEquals(WriteDecisionState.ACCEPTED_OFFLINE, mergeable.state());
        assertEquals(WriteDecisionState.ACCEPTED_OFFLINE, appended.state());
        assertEquals(WriteDecisionState.REJECTED_AUTHORITY_REQUIRED, settlement.state());
        ResilienceHealthSnapshot degraded = node.health().snapshot();
        assertEquals(ResilienceMode.DEGRADED_OFFLINE, degraded.mode());
        assertTrue(degraded.live(), "an unreachable database must not fail liveness or restart the service");
        assertFalse(degraded.authorityRequiredReady());
        assertEquals(2, degraded.journal().pendingEntries());
        assertTrue(degraded.diagnosticLines().contains("journal.backlog=2"));

        ReconciliationReport duringOutage = node.reconciler().reconcile(100);
        assertTrue(duringOutage.stoppedByOutage());
        assertEquals(2, duringOutage.remaining());

        resume();
        ReconciliationReport restored = node.reconciler().reconcile(100);

        assertEquals(2, restored.committed());
        assertEquals(0, restored.remaining());
        assertEquals(Map.of("name", "offline"), authority.profile("p1").orElseThrow().values());
        assertEquals(1, authority.count("event"));
        assertEquals(ResilienceMode.NORMAL, node.health().snapshot().mode());
        assertEquals(WriteDecisionState.COMMITTED_ONLINE, node.submit(authorityRequired("invoice-8")).state());
    }

    @Test
    void abruptProcessTerminationLosesNoAcknowledgedMutationAndReplayIsIdempotent() throws Exception {
        ProfileAuthority authority = authority("crash");
        Set<String> acknowledged = new LinkedHashSet<>();
        Process writer = child("append", stateRoot.toString());
        try (BufferedReader output = new BufferedReader(new InputStreamReader(writer.getInputStream(), StandardCharsets.UTF_8))) {
            for (String line = output.readLine(); line != null && acknowledged.size() < 200; line = output.readLine()) {
                if (line.startsWith("ACK ")) {
                    acknowledged.add(line.substring(4));
                }
            }
            // SIGKILL mid-append: no shutdown hooks, no flush, no close. Acknowledgements read so far are the proof set.
            writer.destroyForcibly();
            assertTrue(writer.waitFor(30, TimeUnit.SECONDS));
        }
        FileResilienceRuntime recovered = runtime(stateRoot);
        Set<String> journaled = new LinkedHashSet<>();
        recovered.journal().pending(Integer.MAX_VALUE).forEach(entry -> journaled.add(entry.record().mutationId()));
        assertTrue(journaled.containsAll(acknowledged), "every acknowledged mutation survived SIGKILL");
        assertEquals(0, recovered.journal().statistics().quarantinedFiles(), "no torn entry became visible");

        Process reconciler = child("reconcile", stateRoot.toString(), jdbcUrl(), "crash", "25");
        assertEquals(137, reconciler.waitFor(120, TimeUnit.SECONDS) ? reconciler.exitValue() : -1);
        assertEquals(25, authority.count("event"), "authority committed 25 entries before the halt");

        FileResilienceRuntime afterCrash = runtime(stateRoot);
        ReconciliationReport replay = reconciler(afterCrash, authority).reconcile(Integer.MAX_VALUE);

        assertEquals(1, replay.alreadyCommitted(), "the entry committed just before the halt replays idempotently");
        assertEquals(0, replay.remaining());
        assertEquals(journaled.size(), authority.count("event"), "every journaled mutation applied exactly once");
        assertEquals(journaled.size(), authority.count("applied_mutation"));
    }

    @Test
    void independentNodeRestartsAndConcurrentOfflineConflictsConvergeDeterministically() throws Exception {
        Map<String, String> forward = convergeWithOrder("order_forward", List.of(0, 1, 2));
        Map<String, String> reverse = convergeWithOrder("order_reverse", List.of(2, 1, 0));

        assertEquals(forward, reverse, "replay order must not change the reconciled state");
        assertEquals(Map.of("level", "9", "name", "node-2", "title", "node-1"), forward);
    }

    @Test
    void prolongedDisconnectionDrainsResumablyAcrossRepeatedOutages() throws Exception {
        ProfileAuthority authority = authority("prolonged");
        Node node = node(authority, "node-1", 1);
        pause();
        for (int index = 0; index < 300; index++) {
            assertEquals(WriteDecisionState.ACCEPTED_OFFLINE, node.submit(event("e-" + index)).state());
        }
        assertEquals(300, node.health().snapshot().journal().pendingEntries());

        resume();
        assertEquals(100, node.reconciler().reconcile(100).committed());
        pause();
        ReconciliationReport interrupted = node.reconciler().reconcile(1000);
        assertTrue(interrupted.stoppedByOutage());
        assertEquals(200, interrupted.remaining());
        Node restarted = node(authority, "node-1", 1);
        resume();
        ReconciliationReport drained = restarted.reconciler().reconcile(1000);

        assertEquals(200, drained.committed());
        assertEquals(300, authority.count("event"));
        assertEquals(300, authority.count("applied_mutation"));
        assertEquals(ResilienceMode.NORMAL, restarted.health().snapshot().mode());
    }

    @Test
    void schemaChangeDeployedDuringOutageIsUpcastOnReplay() throws Exception {
        ProfileAuthority authority = authority("upcast");
        Node node = node(authority, "node-1", 1);
        pause();
        node.submit(profile("p1", 0, 1, "m-v1", "name", "legacy"));
        authority.migrateSchemaVersion(2);
        resume();

        ISchemaUpcaster upcaster = new ISchemaUpcaster() {
            @Override
            public int targetSchemaVersion(String recordType) {
                return 2;
            }

            @Override
            public MutationRecord upcast(MutationRecord record) {
                Map<String, String[]> fields = new TreeMap<>(ProfileAuthority.parse(new String(record.payload(), StandardCharsets.UTF_8)));
                String[] name = fields.remove("name");
                fields.put("displayName", name);
                return record.rebase(record.baseRevision(), 2, FieldMergeConflictResolver.encode(fields).getBytes(StandardCharsets.UTF_8));
            }
        };
        ReconciliationReport report = new JournalReconcilerHandler(node.runtime().journal(), authority,
                new FieldMergeConflictResolver(), upcaster, IReconciliationListener.none(), node.runtime().snapshots(),
                Clock.systemUTC()).reconcile(10);

        assertEquals(1, report.committed());
        ProfileAuthority.StoredProfile stored = authority.profile("p1").orElseThrow();
        assertEquals(2, stored.schemaVersion());
        assertEquals(Map.of("displayName", "legacy"), stored.values());
    }

    private Map<String, String> convergeWithOrder(String schema, List<Integer> replayOrder) throws Exception {
        ProfileAuthority authority = authority(schema);
        Path roots = Files.createDirectory(stateRoot.resolve(schema));
        List<Node> nodes = new ArrayList<>();
        for (int index = 0; index < 3; index++) {
            nodes.add(node(authority, roots.resolve("node-" + index), "node-" + index, index == 2 ? 3 : index + 1));
        }
        nodes.getFirst().submit(profile("shared", 0, 1, "m-seed", "name", "seed"));
        pause();
        nodes.get(0).submit(profile("shared", 1, 1, "m-a", "name", "node-0", "title", "node-1"));
        Node restartedOne = node(authority, roots.resolve("node-1"), "node-1", 2);
        restartedOne.submit(profile("shared", 1, 2, "m-b", "name", "node-2"));
        nodes.get(2).submit(profile("shared", 1, 3, "m-c", "level", "9"));
        node(authority, roots.resolve("node-2"), "node-2", 3);
        Node restartedTwice = node(authority, roots.resolve("node-2"), "node-2", 3);
        List<Node> reopened = List.of(node(authority, roots.resolve("node-0"), "node-0", 1), restartedOne, restartedTwice);
        reopened.forEach(peer -> assertEquals(1, peer.runtime().journal().statistics().pendingEntries()));
        resume();
        for (int index : replayOrder) {
            ReconciliationReport report = reopened.get(index).reconciler().reconcile(10);
            assertEquals(0, report.remaining());
            assertEquals(0, report.conflicted());
        }
        return authority.profile("shared").orElseThrow().values();
    }

    private ProfileAuthority authority(String schema) throws Exception {
        ProfileAuthority authority = new ProfileAuthority(jdbcUrl(), schema);
        authority.createSchema();
        return authority;
    }

    private Node node(ProfileAuthority authority, String nodeId, long epoch) throws IOException {
        return node(authority, stateRoot, nodeId, epoch);
    }

    private Node node(ProfileAuthority authority, Path root, String nodeId, long epoch) throws IOException {
        Files.createDirectories(root);
        return new Node(runtime(root), authority, nodeId, epoch);
    }

    private static FileResilienceRuntime runtime(Path root) throws IOException {
        return FileResilienceRuntime.open(root, "profiles", JournalCapacityPolicy.defaults());
    }

    private static JournalReconcilerHandler reconciler(FileResilienceRuntime runtime, ProfileAuthority authority) {
        return new JournalReconcilerHandler(runtime.journal(), authority, new FieldMergeConflictResolver(),
                ISchemaUpcaster.identity(), IReconciliationListener.none(), runtime.snapshots(), Clock.systemUTC());
    }

    private static MutationTemplate profile(String id, long base, long epoch, String mutationId, String... fieldValues) {
        Map<String, String[]> fields = new TreeMap<>();
        for (int index = 0; index < fieldValues.length; index += 2) {
            fields.put(fieldValues[index], new String[] {fieldValues[index + 1], Long.toString(epoch), mutationId});
        }
        return new MutationTemplate(mutationId, "profile", id, DataOperationClass.OPTIMISTICALLY_MERGEABLE,
                MutationKind.UPSERT, base, epoch, FieldMergeConflictResolver.encode(fields));
    }

    private static MutationTemplate event(String id) {
        return new MutationTemplate(UUID.randomUUID().toString(), "event", id, DataOperationClass.APPEND_ONLY,
                MutationKind.APPEND, 0, 0, "event " + id);
    }

    private static MutationTemplate authorityRequired(String id) {
        return new MutationTemplate(UUID.randomUUID().toString(), "event", id,
                DataOperationClass.GLOBALLY_AUTHORITY_REQUIRED, MutationKind.APPEND, 0, 0, "settlement " + id);
    }

    private static String jdbcUrl() {
        return "jdbc:postgresql://" + POSTGRES.getHost() + ":" + POSTGRES.getMappedPort(5432)
                + "/postgres?connectTimeout=2&socketTimeout=3&loginTimeout=3";
    }

    private void pause() {
        POSTGRES.getDockerClient().pauseContainerCmd(POSTGRES.getContainerId()).exec();
        paused = true;
    }

    private void resume() {
        POSTGRES.getDockerClient().unpauseContainerCmd(POSTGRES.getContainerId()).exec();
        paused = false;
    }

    private static Process child(String... arguments) throws IOException {
        String java = ProcessHandle.current().info().command()
                .orElse(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        List<String> command = new ArrayList<>(List.of(java, "-cp", System.getProperty("java.class.path"),
                ResilienceCrashChild.class.getName()));
        command.addAll(List.of(arguments));
        return new ProcessBuilder(command).redirectErrorStream(true).start();
    }

    private record MutationTemplate(String mutationId, String recordType, String recordId,
            DataOperationClass operationClass, MutationKind kind, long base, long epoch, String body) {
    }

    private record Node(FileResilienceRuntime runtime, ProfileAuthority authority, String nodeId, long epoch) {

        WriteDecision submit(MutationTemplate template) {
            MutationRecord record = MutationRecord.builder().mutationId(template.mutationId()).owner("profiles")
                    .recordType(template.recordType()).recordId(template.recordId())
                    .operationClass(template.operationClass()).kind(template.kind()).baseRevision(template.base())
                    .fencingEpoch(template.epoch()).nodeId(nodeId).payload(template.body().getBytes(StandardCharsets.UTF_8))
                    .build();
            return new ResilientWriteGateHandler(runtime.journal(), runtime.snapshots(), authority, Clock.systemUTC())
                    .submit(record, authority);
        }

        JournalReconcilerHandler reconciler() {
            return DatabaseOutageResistanceIntegrationTest.reconciler(runtime, authority);
        }

        ResilienceHealthReporterHandler health() {
            return new ResilienceHealthReporterHandler(runtime.journal(), reconciler(), List.of(authority),
                    Optional.empty(), Clock.systemUTC());
        }
    }
}
