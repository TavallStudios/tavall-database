package org.tavall.database.resilience.authority;

/**
 * Bounded reachability check for one provider. A probe must time out quickly and never throw for an
 * unreachable provider; it reports {@link AuthorityState#UNREACHABLE} instead.
 */
public interface IAuthorityProbe {

    /** @return stable provider name used in health output */
    String providerName();

    /** @return the role this provider plays */
    DataProviderRole role();

    /** @return current reachability */
    AuthorityState probe();
}
