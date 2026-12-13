package org.tavall.database.resilience.file;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.tavall.database.resilience.journal.IMutationJournal;
import org.tavall.database.resilience.journal.JournalAppendResult;
import org.tavall.database.resilience.journal.JournalAppendState;
import org.tavall.database.resilience.journal.JournalEntry;
import org.tavall.database.resilience.journal.MutationRecord;
import org.tavall.database.resilience.operation.DataOperationClass;

class FileMutationJournalHandlerTest {

    @TempDir
    Path stateRoot;

    @Test
    void acknowledgedEntriesSurviveReopenInSequenceOrder() throws IOException {
        IMutationJournal journal = open(JournalCapacityPolicy.defaults());
        List<MutationRecord> written = Stream.of("a", "b", "c").map(id -> record(id, "v-" + id)).toList();
        for (MutationRecord record : written) {
            assertEquals(JournalAppendState.ACCEPTED, journal.append(record).state());
        }

        IMutationJournal reopened = open(JournalCapacityPolicy.defaults());
        List<JournalEntry> pending = reopened.pending(10);
        assertEquals(written, pending.stream().map(JournalEntry::record).toList());
        assertEquals(List.of(1L, 2L, 3L), pending.stream().map(JournalEntry::sequence).toList());
        assertEquals(3, reopened.statistics().pendingEntries());
    }

    @Test
    void appendIsIdempotentByMutationIdAcrossReopen() throws IOException {
        MutationRecord record = record("a", "v1");
        IMutationJournal journal = open(JournalCapacityPolicy.defaults());
        JournalAppendResult first = journal.append(record);

        JournalAppendResult again = open(JournalCapacityPolicy.defaults()).append(record);

        assertEquals(JournalAppendState.DUPLICATE, again.state());
        assertEquals(first.sequence(), again.sequence());
    }

    @Test
    void corruptEntryIsQuarantinedWithReasonAndNeverReturned() throws IOException {
        IMutationJournal journal = open(JournalCapacityPolicy.defaults());
        journal.append(record("a", "keep"));
        journal.append(record("b", "corrupt-me"));
        Path victim = stateRoot.resolve("owner-a/journal/pending/00000000000000000002.mut");
        byte[] bytes = Files.readAllBytes(victim);
        bytes[bytes.length / 2] ^= 0x5A;
        Files.write(victim, bytes);

        IMutationJournal reopened = open(JournalCapacityPolicy.defaults());

        assertEquals(List.of("a"), reopened.pending(10).stream().map(e -> e.record().recordId()).toList());
        assertEquals(1, reopened.statistics().quarantinedFiles());
        assertTrue(reopened.quarantined().getFirst().reason().contains("checksum mismatch"));
        assertEquals(JournalAppendState.ACCEPTED, reopened.append(record("c", "next")).state());
        assertEquals(3, reopened.pending(10).getLast().sequence(), "quarantine never reuses a sequence");
    }

    @Test
    void interruptedTemporaryWriteIsDiscardedOnOpen() throws IOException {
        open(JournalCapacityPolicy.defaults()).append(record("a", "v"));
        Path pending = stateRoot.resolve("owner-a/journal/pending");
        Files.write(pending.resolve(".00000000000000000002.mut-torn"), new byte[] {1, 2, 3});

        IMutationJournal reopened = open(JournalCapacityPolicy.defaults());

        assertEquals(1, reopened.pending(10).size());
        try (Stream<Path> files = Files.list(pending)) {
            assertFalse(files.anyMatch(file -> file.getFileName().toString().startsWith(".")));
        }
    }

    @Test
    void capacityAndDiskFloorRejectWithoutAcknowledging() throws IOException {
        IMutationJournal journal = open(new JournalCapacityPolicy(1, 1 << 20, 0, Duration.ofSeconds(1)));
        assertEquals(JournalAppendState.ACCEPTED, journal.append(record("a", "v")).state());

        JournalAppendResult full = journal.append(record("b", "v"));
        assertEquals(JournalAppendState.REJECTED_CAPACITY, full.state());
        assertFalse(full.state().acknowledged());
        assertFalse(journal.statistics().acceptingWrites());

        IMutationJournal diskFloor = open(new JournalCapacityPolicy(10, 1 << 20, Long.MAX_VALUE / 2,
                Duration.ofSeconds(1)));
        JournalAppendResult exhausted = diskFloor.append(record("c", "v"));
        assertEquals(JournalAppendState.REJECTED_CAPACITY, exhausted.state());
        assertTrue(exhausted.reason().contains("free disk"));
        assertEquals(1, open(JournalCapacityPolicy.defaults()).pending(10).size(), "nothing rejected was written");
    }

    @Test
    void transitionsMoveEntriesAndCompactionKeepsNewestCommitted() throws IOException {
        IMutationJournal journal = open(JournalCapacityPolicy.defaults());
        for (String id : List.of("a", "b", "c", "d")) {
            journal.append(record(id, "v"));
        }
        journal.markCommitted(1);
        journal.markCommitted(2);
        journal.markCommitted(2);
        journal.markConflicted(3, "domain rejected");

        IMutationJournal reopened = open(JournalCapacityPolicy.defaults());
        assertEquals(1, reopened.statistics().pendingEntries());
        assertEquals(2, reopened.statistics().committedEntries());
        assertEquals("c", reopened.conflicted().getFirst().record().recordId());
        assertEquals(1, reopened.compactCommitted(1));
        assertEquals(1, reopened.statistics().committedEntries());
    }

    @Test
    void journalRejectsAnotherOwnersMutation() throws IOException {
        IMutationJournal journal = open(JournalCapacityPolicy.defaults());
        MutationRecord foreign = MutationRecord.builder().owner("other").recordType("profile").recordId("x")
                .nodeId("node-1").operationClass(DataOperationClass.APPEND_ONLY).build();

        assertThrows(IllegalArgumentException.class, () -> journal.append(foreign));
    }

    @Test
    void codecRejectsTruncationAndRoundTripsPayload() throws Exception {
        ResilienceRecordCodec codec = new ResilienceRecordCodec();
        MutationRecord record = record("a", "payload");
        byte[] encoded = codec.encodeMutation(record);

        assertArrayEquals(record.payload(), codec.decodeMutation(encoded).payload());
        assertThrows(CorruptRecordException.class,
                () -> codec.decodeMutation(java.util.Arrays.copyOf(encoded, encoded.length - 3)));
    }

    @Test
    void classificationIsRequiredToBuildAMutation() {
        assertThrows(IllegalStateException.class, () -> MutationRecord.builder().owner("owner-a")
                .recordType("profile").recordId("a").nodeId("node-1").build());
    }

    private IMutationJournal open(JournalCapacityPolicy policy) throws IOException {
        return FileResilienceRuntime.open(stateRoot, "owner-a", policy).journal();
    }

    static MutationRecord record(String id, String body) {
        return MutationRecord.builder().owner("owner-a").recordType("profile").recordId(id).nodeId("node-1")
                .operationClass(DataOperationClass.OPTIMISTICALLY_MERGEABLE)
                .payload(body.getBytes(StandardCharsets.UTF_8)).build();
    }
}
