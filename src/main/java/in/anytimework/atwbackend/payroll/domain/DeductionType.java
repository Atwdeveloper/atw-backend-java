package in.anytimework.atwbackend.payroll.domain;

import org.springframework.modulith.NamedInterface;

/**
 * The company-side worker-deduction types the governing spec (Sec 5.6) defines. Uniform is explicitly NOT
 * a company deduction per that spec, so no such value exists here.
 *
 * <p>Explicitly annotated {@code @NamedInterface("api")} even though it lives in {@code payroll.domain}
 * (not the {@code payroll.application.lookup} named-interface package) - {@code
 * in.anytimework.atwbackend.payroll.application.lookup.DeductionAmount} (itself part of that named
 * interface) carries this type as a field, so any other module reading a {@code DeductionLookupService}
 * result necessarily references this type too. Joins the SAME {@code "api"} named interface as the lookup
 * package's own package-level annotation, without moving this enum out of {@code payroll.domain} or
 * exposing {@link WorkerDeduction}/{@code WorkerDeductionRepository} alongside it - identical precedent to
 * {@link PayrollRateType}'s own Javadoc. Without this, {@code ModularityTests} fails.</p>
 */
@NamedInterface("api")
public enum DeductionType {

    /** Canteen/food-at-work deduction - available even when the vacancy posting says "food provided" (canteen use is separate from the free-meal entitlement). */
    FOOD,

    /** Employer-provided accommodation/lodging deduction. */
    ACCOMMODATION,

    /** Employer-provided travel/transport deduction. */
    TRAVEL,

    /** Any other company-defined deduction - the only type requiring maker-checker approval (see {@link DeductionApprovalStatus}). */
    CUSTOM
}
