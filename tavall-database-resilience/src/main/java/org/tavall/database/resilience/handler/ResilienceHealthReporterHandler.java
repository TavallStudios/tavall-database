package org.tavall.database.resilience.handler;

import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.tavall.database.resilience.authority.AuthorityState;
import org.tavall.database.resilience.authority.DataProviderRole;
import org.tavall.database.resilience.authority.IAuthorityProbe;
import org.tavall.database.resilience.export.IJournalRecoveryExporter;
import org.tavall.database.resilience.health.DurabilityGuarantee;
import org.tavall.database.resilience.health.IResilienceHealthReporter;
import org.tavall.database.resilience.health.ProviderStatus;
import org.tavall.database.resilience.health.ResilienceHealthSnapshot;
import org.tavall.database.resilience.health.ResilienceMode;
import org.tavall.database.resilience.journal.IMutationJournal;
import org.tavall.database.resilience.journal.JournalStatistics;
import org.tavall.database.resilience.reconcile.IJournalReconciler;

/**
 * Builds the degraded-state view. Provider probes are bounded and never throw; an unreachable durable
 * authority makes the service {@link ResilienceMode#DEGRADED_OFFLINE}, never dead. Each provider is reported
 * on its own so independently recovering providers are visible individually.
 */
public final class ResilienceHealthReporterHandler implements IResilienceHealthReporter {

    private final IMutationJournal journal;
    private final IJournalReconciler reconciler;
    private final List<IAuthorityProbe> probes;
    private final Optional<IJournalRecoveryExporter> exporter;
    private final Clock clock;

    public ResilienceHealthReporterHandler(IMutationJournal journal, IJournalReconciler reconciler,
            List<IAuthorityProbe> probes, Optional<IJournalRecoveryExporter> exporter, Clock clock) {
        this.journal = Objects.requireNonNull(journal, "journal");
        this.reconciler = Objects.requireNonNull(reconciler, "reconciler");
        this.probes = List.copyOf(probes);
        this.exporter = Objects.requireNonNull(exporter, "exporter");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public ResilienceHealthSnapshot snapshot() {
        List<ProviderStatus> providers = probes.stream()
                .map(probe -> new ProviderStatus(probe.providerName(), probe.role(), safeProbe(probe)))
                .toList();
        JournalStatistics statistics = journal.statistics();
        ResilienceMode mode = mode(providers, statistics);
        return new ResilienceHealthSnapshot(journal.owner(), mode, providers, statistics, reconciler.progress(),
                guarantee(mode, statistics), clock.instant());
    }

    private static ResilienceMode mode(List<ProviderStatus> providers, JournalStatistics statistics) {
        boolean authorityUnreachable = providers.stream()
                .anyMatch(provider -> provider.role() == DataProviderRole.DURABLE_AUTHORITY
                        && !provider.state().reachable());
        if (!statistics.acceptingWrites() && authorityUnreachable) {
            return ResilienceMode.DEGRADED_NOT_DURABLE;
        }
        if (authorityUnreachable) {
            return ResilienceMode.DEGRADED_OFFLINE;
        }
        return statistics.pendingEntries() > 0 ? ResilienceMode.RECONCILING : ResilienceMode.NORMAL;
    }

    private DurabilityGuarantee guarantee(ResilienceMode mode, JournalStatistics statistics) {
        return switch (mode) {
            case NORMAL -> DurabilityGuarantee.AUTHORITY_COMMITTED;
            case DEGRADED_NOT_DURABLE -> DurabilityGuarantee.NONE_FAIL_CLOSED;
            case DEGRADED_OFFLINE, RECONCILING -> {
                boolean exportCoversBacklog = exporter
                        .map(value -> value.lastExportedSequence() >= statistics.lastSequence()).orElse(false);
                yield exportCoversBacklog ? DurabilityGuarantee.LOCAL_JOURNAL_WITH_OFF_HOST_EXPORT
                        : DurabilityGuarantee.LOCAL_JOURNAL_FSYNC;
            }
        };
    }

    private static AuthorityState safeProbe(IAuthorityProbe probe) {
        try {
            return probe.probe();
        } catch (RuntimeException exception) {
            // A probe that throws is itself evidence the provider cannot be reached; health never fails for it.
            return AuthorityState.UNREACHABLE;
        }
    }
}
