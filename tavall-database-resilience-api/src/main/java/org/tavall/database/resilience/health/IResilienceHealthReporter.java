package org.tavall.database.resilience.health;

/** Produces the current degraded-state view. Never throws for an unreachable provider. */
public interface IResilienceHealthReporter {

    ResilienceHealthSnapshot snapshot();
}
