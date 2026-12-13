package org.tavall.database.resilience.file;

/** A durable file failed magic, format, checksum or schema verification. It is quarantined, never applied. */
public final class CorruptRecordException extends Exception {

    public CorruptRecordException(String message) {
        super(message);
    }

    public CorruptRecordException(String message, Throwable cause) {
        super(message, cause);
    }
}
