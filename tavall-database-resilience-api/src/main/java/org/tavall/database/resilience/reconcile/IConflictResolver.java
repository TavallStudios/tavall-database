package org.tavall.database.resilience.reconcile;

import org.tavall.database.resilience.authority.AuthoritativeState;
import org.tavall.database.resilience.journal.MutationRecord;

/**
 * Domain-owned, deterministic conflict resolution. The same inputs must always produce the same decision on
 * every node, so it must not read wall clocks, random sources or node-local state. Decide by revisions, fencing
 * epochs, payload content and mutation ids.
 */
@FunctionalInterface
public interface IConflictResolver {

    ConflictResolution resolve(MutationRecord offline, AuthoritativeState current);

    /** Dead-letters every conflict; the safe default for domains without a merge rule. */
    static IConflictResolver rejectAll() {
        return (offline, current) -> ConflictResolution.reject(
                "no domain merge rule; authoritative revision " + current.revision() + " kept");
    }
}
