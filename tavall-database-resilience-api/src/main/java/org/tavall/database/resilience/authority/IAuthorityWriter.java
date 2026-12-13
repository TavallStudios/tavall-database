package org.tavall.database.resilience.authority;

import org.tavall.database.resilience.journal.MutationRecord;

/**
 * Domain-owned online write of one mutation to its authority through the checked-in Tavall Database entity
 * contract. It must be idempotent by mutation id and must throw {@link AuthorityUnavailableException} (not
 * partially succeed) when the provider is unreachable.
 */
@FunctionalInterface
public interface IAuthorityWriter {

    AuthorityWriteOutcome write(MutationRecord record) throws AuthorityUnavailableException;
}
