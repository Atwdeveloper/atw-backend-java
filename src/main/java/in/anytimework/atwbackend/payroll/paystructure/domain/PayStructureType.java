package in.anytimework.atwbackend.payroll.paystructure.domain;

import org.springframework.modulith.NamedInterface;

/**
 * The vacancy type a Pay Structure is for (plan §4.1): one global Pay Structure per type in step 1b.
 *
 * <p>Why not reuse {@code vacancy.domain.VacancyType}? Payroll must never depend on the vacancy module (plan §8.1:
 * vacancy calls payroll, never the other way round), and Spring Modulith's {@code ModularityTests} fails on such a
 * cycle. The constant names are the same as {@code VacancyType}'s, so the two map one to one by {@code name()}, and
 * the stored text in {@code pay_structure.vacancy_type} matches {@code vacancy.vacancy_type}.</p>
 *
 * <p>{@code @NamedInterface("api")} (step 1e): vacancy passes the type to
 * {@code payroll.application.lookup.VacancyPayTermsService}, the way it passes {@code PayrollSettingKey}s.</p>
 */
@NamedInterface("api")
public enum PayStructureType {

    SALARY("Salary", "month"),
    DAILY("Daily", "day"),
    HOURLY("Hourly", "hour"),
    PIECE_RATE("Piece Rate", "piece");

    private final String label;
    private final String rateUnit;

    PayStructureType(String label, String rateUnit) {
        this.label = label;
        this.rateUnit = rateUnit;
    }

    /** The label shown on the screen and stored as the seeded structure name, e.g. {@code Piece Rate}. */
    public String label() {
        return label;
    }

    /**
     * The unit the pay rate is paid per ({@code month} / {@code day} / {@code hour} / {@code piece}, mockup
     * {@code RATE_UNIT}). A Not-included Other Benefit on "Flat Amount" is paid per this unit.
     */
    public String rateUnit() {
        return rateUnit;
    }
}
