package in.anytimework.atwbackend;

import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModules;

/**
 * Verifies the modular structure at build time: no cyclic dependencies between modules and
 * no module reaching into another module's internals. Fails the build if a boundary is violated,
 * which is how the approved package-by-domain architecture stays enforced as the app grows.
 *
 * <p>{@code devseed} is excluded from this verification entirely (via {@link
 * ApplicationModules.Filters#withoutModules}), not merely marked {@code OPEN} - {@code OPEN} only
 * relaxes whether OTHERS may reach into a module's internals, not whether that module itself may reach
 * into others', which is {@code devseed}'s actual shape here. {@code devseed} is a {@code @Profile("seed")},
 * dev-only, never-shipped orchestrator that deliberately drives the full CRUD application services (and a
 * handful of repositories with no narrow {@code application.lookup} "api" named-interface yet) of every
 * other module to populate realistic data through real business rules - a genuinely different kind of
 * access than the narrow, read-only, cross-module {@code application.lookup} contracts real business
 * modules are required to use against each other, which this test still fully enforces for every real
 * module.</p>
 */
class ModularityTests {

    @Test
    void verifiesModularStructure() {
        ApplicationModules.of(AtwBackendApplication.class, ApplicationModules.Filters.withoutModules("devseed")).verify();
    }
}
