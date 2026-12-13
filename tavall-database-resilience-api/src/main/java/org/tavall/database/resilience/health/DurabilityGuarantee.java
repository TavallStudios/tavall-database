package org.tavall.database.resilience.health;

/** What an acknowledged mutation currently survives. Reported verbatim in diagnostics. */
public enum DurabilityGuarantee {
    /** Committed at the durable authority (PostgreSQL WAL and its backups). */
    AUTHORITY_COMMITTED("committed at durable authority"),
    /** Fsynced to the local journal: survives process crash, restart and power loss; not permanent host loss. */
    LOCAL_JOURNAL_FSYNC("fsynced local journal; survives crash and restart, not permanent host loss"),
    /** Fsynced locally and exported encrypted off-host: also survives permanent host loss. */
    LOCAL_JOURNAL_WITH_OFF_HOST_EXPORT("fsynced local journal plus encrypted off-host export"),
    /** Nothing new can be acknowledged; offline writes fail closed. */
    NONE_FAIL_CLOSED("no new offline acknowledgements; writes fail closed");

    private final String description;

    DurabilityGuarantee(String description) {
        this.description = description;
    }

    public String description() {
        return description;
    }
}
