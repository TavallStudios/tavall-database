package org.tavall.database.resilience.reconcile;

import org.tavall.database.resilience.journal.MutationRecord;

/**
 * Post-commit hook for one reconciled mutation: update or invalidate Redis, cache and registry projections and
 * publish typed events, after the authority commit (the Cross-Storage Mutation order).
 */
@FunctionalInterface
public interface IReconciliationListener {

    void onCommitted(MutationRecord record, long authoritativeRevision);

    static IReconciliationListener none() {
        return (record, revision) -> { };
    }
}
