package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.payroll.engine.PayResult;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureVersionState;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * One Try-it run (#16, design §8.4): which version ran on which date with which inputs, and the engine's result.
 * The engine result is kept as the engine returned it (exact 6-decimal amounts); the response record flattens it.
 *
 * @param asOf                  the date the law and the settings were read for
 * @param inputsUsed            the sample after the defaults; fields the type does not use are {@code null}
 * @param assumptions           the values Try it uses that the request can't change, ending with the service fee
 * @param serviceFeePercent     the fee used (for the label {@code Service fee {fee}% (billing, example slab)})
 * @param gstPercent            the GST used, from the settings on {@code asOf}
 * @param statutoryVersionsUsed the statutory versions whose rows were applied: categories active in the law on
 *                              {@code asOf} and switched on in this version, in tab order
 * @param result                the engine's answer (never an error: an engine error is answered with 422 instead)
 */
public record PayStructureTryView(
        UUID structureId,
        PayStructureType vacancyType,
        UUID versionId,
        int versionNo,
        PayStructureVersionState state,
        LocalDate asOf,
        InputsUsed inputsUsed,
        List<PayStructureSettingsReader.Assumption> assumptions,
        BigDecimal serviceFeePercent,
        BigDecimal gstPercent,
        List<StatutoryVersionUsed> statutoryVersionsUsed,
        PayResult result) {

    public PayStructureTryView {
        Objects.requireNonNull(inputsUsed, "inputsUsed");
        Objects.requireNonNull(result, "result");
        assumptions = List.copyOf(assumptions);
        statutoryVersionsUsed = List.copyOf(statutoryVersionsUsed);
    }

    /**
     * The sample as the engine received it, after the defaults.
     *
     * @param hours         {@code null} on Salary (it uses the settings' normal working-day hours)
     * @param units         Piece Rate only, else {@code null}
     * @param workedShifts  Salary only, else {@code null} (any other type is one day credit)
     * @param companyValues every company choice of the version with the value used: the request's, else the default
     */
    public record InputsUsed(
            BigDecimal payRate,
            BigDecimal hours,
            BigDecimal units,
            int daysInMonth,
            Integer workedShifts,
            BigDecimal minimumDailyWage,
            int workerAge,
            boolean esicEligible,
            boolean nightShift,
            BigDecimal employeePfAlreadyThisMonth,
            Map<UUID, BigDecimal> companyValues) {

        public InputsUsed {
            companyValues = companyValues == null ? Map.of()
                    : Collections.unmodifiableMap(new LinkedHashMap<>(companyValues));
        }
    }

    /** A statutory version whose rows Try it applied. */
    public record StatutoryVersionUsed(UUID statutoryCategoryId, String code, String name, UUID versionId,
                                       LocalDate effectiveFrom) {
    }
}
