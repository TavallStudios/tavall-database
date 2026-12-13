package org.tavall.database.resilience;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.TreeMap;
import org.tavall.database.resilience.authority.AuthoritativeState;
import org.tavall.database.resilience.journal.MutationRecord;
import org.tavall.database.resilience.reconcile.ConflictResolution;
import org.tavall.database.resilience.reconcile.IConflictResolver;

/**
 * Deterministic per-field merge: each field keeps the value written under the highest (fencing epoch, mutation
 * id). The merge is commutative and associative, so every node and every replay order converges.
 */
final class FieldMergeConflictResolver implements IConflictResolver {

    @Override
    public ConflictResolution resolve(MutationRecord offline, AuthoritativeState current) {
        Map<String, String[]> merged = new TreeMap<>(ProfileAuthority.parse(new String(current.payload(), StandardCharsets.UTF_8)));
        ProfileAuthority.parse(new String(offline.payload(), StandardCharsets.UTF_8)).forEach((field, candidate) ->
                merged.merge(field, candidate, FieldMergeConflictResolver::newer));
        String body = encode(merged);
        if (body.equals(new String(current.payload(), StandardCharsets.UTF_8))) {
            return ConflictResolution.superseded("authority already holds the newest value for every field");
        }
        return ConflictResolution.rebase(offline.rebase(current.revision(), offline.schemaVersion(),
                body.getBytes(StandardCharsets.UTF_8)), "per-field merge onto revision " + current.revision());
    }

    static String encode(Map<String, String[]> fields) {
        StringBuilder body = new StringBuilder();
        new TreeMap<>(fields).forEach((field, parts) -> body.append(field).append('=').append(String.join("|", parts)).append('\n'));
        return body.toString();
    }

    private static String[] newer(String[] left, String[] right) {
        int byEpoch = Long.compare(Long.parseLong(left[1]), Long.parseLong(right[1]));
        if (byEpoch != 0) {
            return byEpoch > 0 ? left : right;
        }
        return left[2].compareTo(right[2]) >= 0 ? left : right;
    }
}
