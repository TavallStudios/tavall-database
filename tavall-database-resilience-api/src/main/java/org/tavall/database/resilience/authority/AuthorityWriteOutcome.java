package org.tavall.database.resilience.authority;

import java.util.Objects;
import java.util.Optional;

/**
 * Result of a write to an authority, online or during replay.
 *
 * @param state outcome
 * @param revision authoritative revision after the write (current revision on conflict)
 * @param current authoritative state on {@link AuthorityWriteState#CONFLICT}, for deterministic resolution
 * @param detail operator-facing detail
 */
public record AuthorityWriteOutcome(AuthorityWriteState state, long revision, Optional<AuthoritativeState> current,
        String detail) {

    public AuthorityWriteOutcome {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(current, "current");
        detail = detail == null ? "" : detail;
        if (state == AuthorityWriteState.CONFLICT && current.isEmpty()) {
            throw new IllegalArgumentException("a conflict must carry the current authoritative state");
        }
    }

    public static AuthorityWriteOutcome committed(long revision) {
        return new AuthorityWriteOutcome(AuthorityWriteState.COMMITTED, revision, Optional.empty(), "");
    }

    public static AuthorityWriteOutcome alreadyCommitted(long revision) {
        return new AuthorityWriteOutcome(AuthorityWriteState.ALREADY_COMMITTED, revision, Optional.empty(), "");
    }

    public static AuthorityWriteOutcome conflict(AuthoritativeState current, String detail) {
        return new AuthorityWriteOutcome(AuthorityWriteState.CONFLICT, current.revision(), Optional.of(current), detail);
    }
}
