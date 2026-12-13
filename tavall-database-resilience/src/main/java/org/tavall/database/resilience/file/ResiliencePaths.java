package org.tavall.database.resilience.file;

import java.util.regex.Pattern;

/** Validation for the typed identity segments used to lay out owner state on disk. */
final class ResiliencePaths {

    private static final Pattern SEGMENT = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,127}");

    private ResiliencePaths() {
    }

    static String requireSegment(String value, String name) {
        if (value == null || !SEGMENT.matcher(value).matches()) {
            throw new IllegalArgumentException(name + " must match " + SEGMENT.pattern() + ": " + value);
        }
        return value;
    }
}
