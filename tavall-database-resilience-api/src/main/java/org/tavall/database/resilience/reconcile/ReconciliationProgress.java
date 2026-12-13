package org.tavall.database.resilience.reconcile;

import java.time.Instant;
import java.util.Optional;

/**
 * Cumulative reconciliation progress since this process started.
 *
 * @param passes passes run
 * @param committedTotal entries committed (including idempotent, rebased and superseded)
 * @param conflictedTotal entries dead-lettered
 * @param interruptedPasses passes stopped by an outage
 * @param lastPassAt time of the last pass, when any
 * @param lastPassCompleted whether the last pass drained the backlog
 */
public record ReconciliationProgress(long passes, long committedTotal, long conflictedTotal, long interruptedPasses,
        Optional<Instant> lastPassAt, boolean lastPassCompleted) {
}
