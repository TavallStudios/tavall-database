package org.tavall.database.resilience.reconcile;

import org.tavall.database.resilience.journal.MutationRecord;

/**
 * Domain-owned schema upcasting for mutations accepted under an older schema (for example across a deployment
 * that happened during an outage). Must be pure and deterministic.
 */
public interface ISchemaUpcaster {

    /** @return schema version the authority currently expects for {@code recordType} */
    int targetSchemaVersion(String recordType);

    /** Upcasts {@code record} to {@link #targetSchemaVersion(String)}; called only when the versions differ. */
    MutationRecord upcast(MutationRecord record);

    /** No-op upcaster for record families whose schema has never changed. */
    static ISchemaUpcaster identity() {
        return new ISchemaUpcaster() {
            @Override
            public int targetSchemaVersion(String recordType) {
                return Integer.MAX_VALUE;
            }

            @Override
            public MutationRecord upcast(MutationRecord record) {
                return record;
            }
        };
    }
}
