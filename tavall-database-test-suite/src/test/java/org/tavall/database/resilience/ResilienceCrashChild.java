package org.tavall.database.resilience;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.tavall.database.resilience.authority.AuthorityWriteOutcome;
import org.tavall.database.resilience.authority.IAuthorityWriter;
import org.tavall.database.resilience.file.FileResilienceRuntime;
import org.tavall.database.resilience.file.JournalCapacityPolicy;
import org.tavall.database.resilience.handler.JournalReconcilerHandler;
import org.tavall.database.resilience.journal.JournalAppendResult;
import org.tavall.database.resilience.journal.MutationRecord;
import org.tavall.database.resilience.operation.DataOperationClass;
import org.tavall.database.resilience.operation.MutationKind;
import org.tavall.database.resilience.reconcile.IConflictResolver;
import org.tavall.database.resilience.reconcile.IReconciliationListener;
import org.tavall.database.resilience.reconcile.ISchemaUpcaster;

/**
 * Separate JVM killed abruptly by the parent test. {@code append} acknowledges each durable append on stdout
 * and never stops on its own. {@code reconcile} halts the JVM right after the Nth authority commit, before the
 * journal records it, to prove replay idempotency across a crash.
 */
public final class ResilienceCrashChild {

    private ResilienceCrashChild() {
    }

    public static void main(String[] arguments) throws Exception {
        Path stateRoot = Path.of(arguments[1]);
        FileResilienceRuntime runtime = FileResilienceRuntime.open(stateRoot, "profiles", JournalCapacityPolicy.defaults());
        if (arguments[0].equals("append")) {
            for (long index = 0; ; index++) {
                MutationRecord record = MutationRecord.builder().mutationId(UUID.randomUUID().toString())
                        .owner("profiles").recordType("event").recordId("e-" + index).nodeId("crash-node")
                        .operationClass(DataOperationClass.APPEND_ONLY).kind(MutationKind.APPEND)
                        .payload(("event " + index).getBytes(StandardCharsets.UTF_8)).build();
                JournalAppendResult result = runtime.journal().append(record);
                if (result.state().acknowledged()) {
                    System.out.println("ACK " + record.mutationId());
                    System.out.flush();
                }
            }
        }
        ProfileAuthority authority = new ProfileAuthority(arguments[2], arguments[3]);
        int haltAfter = Integer.parseInt(arguments[4]);
        AtomicInteger commits = new AtomicInteger();
        IAuthorityWriter haltingWriter = record -> {
            AuthorityWriteOutcome outcome = authority.write(record);
            if (commits.incrementAndGet() == haltAfter) {
                System.out.println("HALT " + record.mutationId());
                System.out.flush();
                Runtime.getRuntime().halt(137);
            }
            return outcome;
        };
        new JournalReconcilerHandler(runtime.journal(), haltingWriter, IConflictResolver.rejectAll(),
                ISchemaUpcaster.identity(), IReconciliationListener.none(), runtime.snapshots(), Clock.systemUTC())
                .reconcile(Integer.MAX_VALUE);
    }
}
