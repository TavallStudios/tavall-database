package org.tavall.database.resilience.health;

import org.tavall.database.resilience.authority.AuthorityState;
import org.tavall.database.resilience.authority.DataProviderRole;

/**
 * Reachability of one provider.
 *
 * @param providerName provider name
 * @param role provider role
 * @param state last probed state
 */
public record ProviderStatus(String providerName, DataProviderRole role, AuthorityState state) {
}
