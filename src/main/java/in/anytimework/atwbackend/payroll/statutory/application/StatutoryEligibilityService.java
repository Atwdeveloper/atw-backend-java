package in.anytimework.atwbackend.payroll.statutory.application;

import in.anytimework.atwbackend.payroll.engine.StatutoryEligibility;
import in.anytimework.atwbackend.payroll.engine.StatutoryLaw;
import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityRule;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryEligibilityDecision;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryEligibilityDecisionRepository;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * A worker's eligibility for statutory categories that have a wage limit (ESIC), decided once per period and kept for
 * it (spec p.9; plan §4.2, Example 7). The first credit in a period saves the decision; every later credit in the
 * period reads it back, so a period is decided exactly once even when credits run at the same time.
 *
 * <p><b>Interim rule (plan §17 item 3, open with the CA):</b> which wage decides eligibility for Daily and Hourly
 * workers isn't settled, so until it is every worker is eligible and the decision is saved without a basis amount
 * (provisional, see {@link StatutoryEligibilityDecision#isProvisional()}). That is what payroll did before step 1f
 * (everyone was charged while the designation's switch was On).</p>
 *
 * <p>Runs in the caller's transaction.</p>
 */
@Service
public class StatutoryEligibilityService {

    private final StatutoryEligibilityDecisionRepository decisions;

    public StatutoryEligibilityService(StatutoryEligibilityDecisionRepository decisions) {
        this.decisions = decisions;
    }

    /**
     * Decides (or reads) the worker's eligibility on {@code date} for each category of {@code law} that applies (active
     * in law and switched on for the version and the designation) and whose rule is a wage limit; categories open to
     * everyone need no decision.
     *
     * @param law the law the credit's engine run uses
     */
    public Result decide(UUID workerId, LocalDate date, StatutoryLaw law) {
        Objects.requireNonNull(workerId, "workerId");
        Objects.requireNonNull(date, "date");
        Objects.requireNonNull(law, "law");
        Set<UUID> notEligible = new LinkedHashSet<>();
        List<Decision> made = new ArrayList<>();
        for (StatutoryLaw.Category category : law.categories()) {
            if (!category.activeInLaw() || !category.enabledHere()
                    || category.eligibilityRule() != EligibilityRule.WAGE_LIMIT) {
                continue;
            }
            StatutoryEligibility.EligibilityWindow period =
                    StatutoryEligibility.periodOf(category.eligibilityPeriod(), date);
            // TODO(CA item 3): decide from the confirmed basis wage; until then everyone is eligible (provisional).
            decisions.insertIfMissing(workerId, category.id(), period.start(), period.end(), true, date);
            StatutoryEligibilityDecision decision = decisions
                    .findByWorkerIdAndStatutoryCategoryIdAndPeriodStart(workerId, category.id(), period.start())
                    .orElseThrow(() -> new IllegalStateException("Eligibility decision for worker " + workerId
                            + " and category " + category.id() + " is missing right after it was saved"));
            if (!decision.isEligible()) {
                notEligible.add(category.id());
            }
            made.add(new Decision(category.id(), category.code(), decision.getPeriodStart(), decision.getPeriodEnd(),
                    decision.isEligible(), decision.getDecidedOn(), decision.isProvisional()));
        }
        return new Result(notEligible, made);
    }

    /**
     * The decisions behind one credit.
     *
     * @param notEligibleCategoryIds what the engine is told ({@code PayInput.Credit#notEligibleCategoryIds})
     * @param decisions              the decisions read, for the credit's snapshot
     */
    public record Result(Set<UUID> notEligibleCategoryIds, List<Decision> decisions) {

        public Result {
            notEligibleCategoryIds = Set.copyOf(notEligibleCategoryIds);
            decisions = List.copyOf(decisions);
        }
    }

    /** One category's decision for the period. */
    public record Decision(UUID categoryId, String categoryCode, LocalDate periodStart, LocalDate periodEnd,
                           boolean eligible, LocalDate decidedOn, boolean provisional) {
    }
}
