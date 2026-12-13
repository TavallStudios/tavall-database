package org.tavall.database.resilience.operation;

/**
 * Classification every durable data operation declares before it may run while an authority provider is
 * unreachable. The class decides whether a mutation may be accepted offline and how it returns to authority.
 */
public enum DataOperationClass {

    /** The owning node is the authority (single-owner file state); a durable local write is the commit. */
    LOCALLY_AUTHORITATIVE(true, false),

    /** Logs, analytics, telemetry, job records: buffered offline and drained at least once by idempotency key. */
    APPEND_ONLY(true, true),

    /** Non-financial mutable state: buffered offline with base revision and tombstones; conflicts are domain-resolved. */
    OPTIMISTICALLY_MERGEABLE(true, true),

    /**
     * Authorization, financial settlement, ownership changes, unique claims and distributed leases. Never
     * accepted offline: the operation fails closed while its authority is unreachable.
     */
    GLOBALLY_AUTHORITY_REQUIRED(false, false);

    private final boolean offlineAcceptance;
    private final boolean reconcilesToAuthority;

    DataOperationClass(boolean offlineAcceptance, boolean reconcilesToAuthority) {
        this.offlineAcceptance = offlineAcceptance;
        this.reconcilesToAuthority = reconcilesToAuthority;
    }

    /** @return whether a mutation of this class may be durably accepted while its authority is unreachable */
    public boolean acceptsOffline() {
        return offlineAcceptance;
    }

    /** @return whether an offline-accepted mutation of this class must later be reconciled into the authority */
    public boolean reconcilesToAuthority() {
        return reconcilesToAuthority;
    }
}
