package org.tavall.database.resilience.gate;

/** Outcome of submitting a classified mutation through the resilient write gate. */
public enum WriteDecisionState {
    /** Committed to the authority synchronously. */
    COMMITTED_ONLINE,
    /** Durably journaled locally (fsynced) for later reconciliation; the authority is unreachable or draining. */
    ACCEPTED_OFFLINE,
    /** Locally authoritative: the durable local write is the commit. */
    COMMITTED_LOCAL,
    /** The online write conflicted with authority; nothing was journaled. */
    CONFLICT,
    /** Fail closed: the operation requires its authority and the authority is unreachable. */
    REJECTED_AUTHORITY_REQUIRED,
    /** Fail closed: the local journal could not durably accept the mutation (capacity or I/O). */
    REJECTED_NOT_DURABLE;

    /** @return whether the caller may treat the mutation as accepted */
    public boolean accepted() {
        return this == COMMITTED_ONLINE || this == ACCEPTED_OFFLINE || this == COMMITTED_LOCAL;
    }
}
