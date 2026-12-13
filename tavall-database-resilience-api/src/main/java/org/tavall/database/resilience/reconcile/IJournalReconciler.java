package org.tavall.database.resilience.reconcile;

/**
 * Drains a journal into its authority in sequence order: idempotent replay, schema upcasting, deterministic
 * conflict resolution, post-commit projection. Resumable: a crash or outage mid-pass loses no entry, and a
 * replayed entry is recognised by its mutation id.
 */
public interface IJournalReconciler {

    /** Runs one pass over at most {@code maxEntries} pending entries. */
    ReconciliationReport reconcile(int maxEntries);

    /** @return cumulative progress */
    ReconciliationProgress progress();
}
