package org.tavall.database.resilience.reconcile;

/**
 * Result of one reconciliation pass. A pass is resumable: entries it did not finish stay pending.
 *
 * @param attempted entries examined
 * @param committed entries committed to authority in this pass
 * @param alreadyCommitted entries authority had already applied (idempotent replay)
 * @param rebased entries committed after deterministic rebase
 * @param superseded entries authority already reflected
 * @param conflicted entries dead-lettered
 * @param stoppedByOutage {@code true} when the pass stopped because authority became unreachable
 * @param remaining pending entries after the pass
 */
public record ReconciliationReport(long attempted, long committed, long alreadyCommitted, long rebased,
        long superseded, long conflicted, boolean stoppedByOutage, long remaining) {
}
