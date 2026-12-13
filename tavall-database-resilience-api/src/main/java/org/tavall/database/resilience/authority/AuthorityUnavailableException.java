package org.tavall.database.resilience.authority;

/** Thrown by an authority writer or reconciliation target when its provider cannot be reached. */
public final class AuthorityUnavailableException extends Exception {

    public AuthorityUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }

    public AuthorityUnavailableException(String message) {
        super(message);
    }
}
