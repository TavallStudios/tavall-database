package org.tavall.database.resilience.authority;

/** Reachability of one provider as last probed. */
public enum AuthorityState {
    AVAILABLE,
    UNREACHABLE,
    /** Not yet probed. Treated as unreachable for fail-closed decisions. */
    UNKNOWN;

    public boolean reachable() {
        return this == AVAILABLE;
    }
}
