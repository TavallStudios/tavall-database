package org.tavall.database.resilience.health;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.tavall.database.resilience.journal.JournalStatistics;
import org.tavall.database.resilience.reconcile.ReconciliationProgress;

/**
 * Degraded-state view for health endpoints, status pages, CLI and MCP diagnostics.
 *
 * <p><b>Liveness invariant:</b> {@link #live()} never depends on provider reachability. A service whose
 * database is unreachable is degraded, not dead, and must not be restarted for it. Only readiness for
 * authority-required operations ({@link #authorityRequiredReady()}) reflects the authority.</p>
 *
 * @param owner data owner
 * @param mode degraded-state classification
 * @param providers per-provider reachability
 * @param journal journal counters, including the backlog
 * @param reconciliation reconciliation progress
 * @param guarantee durability currently given to an acknowledged offline mutation
 * @param observedAt diagnostic observation time
 */
public record ResilienceHealthSnapshot(String owner, ResilienceMode mode, List<ProviderStatus> providers,
        JournalStatistics journal, ReconciliationProgress reconciliation, DurabilityGuarantee guarantee,
        Instant observedAt) {

    public ResilienceHealthSnapshot {
        Objects.requireNonNull(owner, "owner");
        Objects.requireNonNull(mode, "mode");
        providers = List.copyOf(providers);
        Objects.requireNonNull(journal, "journal");
        Objects.requireNonNull(reconciliation, "reconciliation");
        Objects.requireNonNull(guarantee, "guarantee");
        Objects.requireNonNull(observedAt, "observedAt");
    }

    /** @return always {@code true}: provider outages never fail liveness */
    public boolean live() {
        return true;
    }

    /** @return whether authority-required operations can currently run */
    public boolean authorityRequiredReady() {
        return mode == ResilienceMode.NORMAL || mode == ResilienceMode.RECONCILING;
    }

    /** @return {@code true} when running degraded (outage or not-durable journal) */
    public boolean degraded() {
        return mode == ResilienceMode.DEGRADED_OFFLINE || mode == ResilienceMode.DEGRADED_NOT_DURABLE;
    }

    /** @return stable {@code key=value} lines for CLI and MCP diagnostics */
    public List<String> diagnosticLines() {
        List<String> lines = new ArrayList<>();
        lines.add("owner=" + owner);
        lines.add("mode=" + mode);
        lines.add("live=" + live());
        lines.add("authorityRequiredReady=" + authorityRequiredReady());
        for (ProviderStatus provider : providers) {
            lines.add("provider." + provider.providerName() + "=" + provider.state() + " (" + provider.role() + ")");
        }
        lines.add("journal.backlog=" + journal.pendingEntries());
        lines.add("journal.backlogBytes=" + journal.pendingBytes());
        lines.add("journal.conflicts=" + journal.conflictedEntries());
        lines.add("journal.quarantined=" + journal.quarantinedFiles());
        lines.add("reconciliation.passes=" + reconciliation.passes());
        lines.add("reconciliation.committed=" + reconciliation.committedTotal());
        lines.add("reconciliation.interrupted=" + reconciliation.interruptedPasses());
        lines.add("reconciliation.lastPassCompleted=" + reconciliation.lastPassCompleted());
        lines.add("durability=" + guarantee + " (" + guarantee.description() + ")");
        return List.copyOf(lines);
    }
}
