package org.tavall.database.resilience.gate;

import org.tavall.database.resilience.authority.IAuthorityWriter;
import org.tavall.database.resilience.journal.MutationRecord;

/**
 * Routes one classified mutation by its {@link org.tavall.database.resilience.operation.DataOperationClass}:
 * online when authority is reachable and nothing is draining, durable local journal when it may be accepted
 * offline, and fail closed otherwise. It never acknowledges a mutation that is not durable somewhere.
 */
public interface IResilientWriteGate {

    WriteDecision submit(MutationRecord record, IAuthorityWriter authorityWriter);
}
