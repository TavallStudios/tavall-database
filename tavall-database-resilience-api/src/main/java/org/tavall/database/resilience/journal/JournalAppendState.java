package org.tavall.database.resilience.journal;

/** Outcome of a durable journal append. Only {@link #ACCEPTED} and {@link #DUPLICATE} are acknowledgements. */
public enum JournalAppendState {
    /** Written and fsynced (file and directory) before this result was returned. */
    ACCEPTED,
    /** The idempotency key is already journaled; the earlier durable entry stands. */
    DUPLICATE,
    /** Rejected before writing: configured backlog or free-disk floor reached. Fail closed; nothing acknowledged. */
    REJECTED_CAPACITY,
    /** Rejected because the local journal could not be written durably. Fail closed; nothing acknowledged. */
    REJECTED_UNAVAILABLE;

    /** @return whether the caller may report the mutation as durably accepted */
    public boolean acknowledged() {
        return this == ACCEPTED || this == DUPLICATE;
    }
}
