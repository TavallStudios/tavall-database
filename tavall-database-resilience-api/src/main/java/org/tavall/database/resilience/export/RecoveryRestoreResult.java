package org.tavall.database.resilience.export;

/**
 * Result of restoring an encrypted export into a journal on a replacement node.
 *
 * @param restored entries newly accepted into the target journal
 * @param duplicates entries the target already held (idempotent restore)
 * @param rejected entries the target journal refused (capacity or I/O); restore must be retried
 */
public record RecoveryRestoreResult(long restored, long duplicates, long rejected) {
}
