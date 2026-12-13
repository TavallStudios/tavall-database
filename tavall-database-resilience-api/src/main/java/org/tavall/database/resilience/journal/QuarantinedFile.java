package org.tavall.database.resilience.journal;

/**
 * A durable file isolated because it failed verification. It is reported, never applied, never deleted silently.
 *
 * @param location quarantine location (a physical path, not an identity)
 * @param reason verification failure
 */
public record QuarantinedFile(String location, String reason) {
}
