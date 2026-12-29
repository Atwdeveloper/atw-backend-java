package in.anytimework.atwbackend.payroll.credit.application;

import com.fasterxml.jackson.annotation.JsonInclude;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayQuote;
import in.anytimework.atwbackend.payroll.engine.PaySettings;
import in.anytimework.atwbackend.payroll.settings.domain.MonthDays;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryEligibilityService;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * What a credit's engine run used besides the versions it links to (spec §0.2: every amount can be explained later),
 * saved as JSON in {@code payroll_credit.settings_snapshot}. The Pay Structure version, the company's values (the lock
 * period), the minimum wage rate and each statutory rate row are linked by id instead.
 *
 * @param settings          the Payroll Settings the engine read (normal hours, bonus ceiling, payouts, GST, fee)
 * @param monthDays         the Month days setting on the date; credits always use calendar days (plan §18 AI-8)
 * @param facts             the facts of the credit
 * @param statutoryVersions the statutory category versions that applied
 * @param eligibility       the eligibility decisions behind the credit (provisional until CA item 3)
 * @param structureNotes    the rule checker's notes the engine was given
 * @param festival          a Festival Work credit's festival (step 2f); left out of the JSON for every other credit
 */
record CreditSnapshot(PaySettings settings, MonthDays monthDays, Facts facts,
                      List<VacancyPayQuote.StatutoryVersionUsed> statutoryVersions,
                      List<StatutoryEligibilityService.Decision> eligibility, List<String> structureNotes,
                      @JsonInclude(JsonInclude.Include.NON_NULL) Festival festival) {

    /** A credit of no festival (every credit but a Festival Work one; every credit before step 2f). */
    CreditSnapshot(PaySettings settings, MonthDays monthDays, Facts facts,
                   List<VacancyPayQuote.StatutoryVersionUsed> statutoryVersions,
                   List<StatutoryEligibilityService.Decision> eligibility, List<String> structureNotes) {
        this(settings, monthDays, facts, statutoryVersions, eligibility, structureNotes, null);
    }

    /**
     * A Festival Work credit's festival (step 2f, plan §18 AY-3), pinned so a correction re-runs it with the same
     * multiplier: the company value it set on the pay terms' Festival Pay component.
     */
    record Festival(UUID festivalId, String name, BigDecimal multiplier, UUID componentId) {
    }

    /**
     * The facts of one credit.
     *
     * @param hours             the hours of one whole shift the engine used (empty for Salary)
     * @param overtimeHours     an overtime credit's hours
     * @param workerAge         the age the statutory age rules used (0 when the date of birth is missing)
     * @param dateOfBirthMissing whether the age is a stand-in because no date of birth is on file
     * @param alreadyThisMonth  what each capped statutory row had already taken this month before this credit
     * @param inTrialWindow     the trial label
     * @param trialPaid         whether the vacancy pays its trial whatever the outcome
     * @param trialPassed       whether the trial had passed when the credit was made
     * @param minutesInShift    a worked day's minutes present inside the shift (empty for a paid day off)
     * @param share             the share of the shift the credit paid (plan §18 AJ-8; 1 for a whole day and overtime)
     */
    record Facts(BigDecimal payRate, BigDecimal hours, BigDecimal units, int daysInMonth, int workedShifts,
                 boolean nightShift, BigDecimal minimumDailyWage, int workerAge, boolean dateOfBirthMissing,
                 BigDecimal overtimeHours, Map<UUID, BigDecimal> alreadyThisMonth, boolean inTrialWindow,
                 boolean trialPaid, boolean trialPassed, Integer minutesInShift, BigDecimal share) {
    }
}
