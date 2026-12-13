package org.tavall.database.resilience.export;

/**
 * Result of an encrypted export.
 *
 * @param exportName name handed to the sink
 * @param entries pending and conflicted entries exported
 * @param archiveSha256 SHA-256 of the encrypted archive, for verification on restore
 */
public record RecoveryExportResult(String exportName, long entries, String archiveSha256) {
}
