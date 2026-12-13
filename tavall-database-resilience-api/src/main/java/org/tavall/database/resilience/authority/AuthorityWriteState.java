package org.tavall.database.resilience.authority;

/** Outcome of a direct write to an authority. */
public enum AuthorityWriteState {
    COMMITTED,
    /** The idempotency key was already committed. */
    ALREADY_COMMITTED,
    /** The base revision or fencing epoch no longer matches authority. */
    CONFLICT
}
