package in.anytimework.atwbackend.payroll.engine;

import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityPeriod;
import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityRule;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * The statutory law as the engine needs it, for one date and one Pay Structure version (design §7.1). The engine
 * module must not read step 1a's entities or repositories, so the Try service copies what it needs into this small
 * immutable record: the categories in display order, each with its in-force rows.
 *
 * <p>How the caller fills it (design §8.4 step 3): {@code activeInLaw} = the category's version in force on the
 * date says the category is active (a category with no version in force counts as inactive);
 * {@code enabledHere} = the Pay Structure version's switch row ({@code spec.switchedOn(categoryId)}). The engine
 * reads only these two flags, never the spec's switch map, so the caller decides both in one place.</p>
 *
 * @param categories every statutory category, in display order (the order the statutory rows and notes come out in)
 */
public record StatutoryLaw(List<Category> categories) {

    public StatutoryLaw {
        categories = categories == null ? List.of() : List.copyOf(categories);
    }

    /** A law with no categories: the result then has no statutory rows (handy for tests and samples). */
    public static StatutoryLaw none() {
        return new StatutoryLaw(List.of());
    }

    /**
     * One statutory category (EPF, ESIC, Gratuity ...) as in force on the date.
     *
     * @param id                    the category id ({@code statutory_category.id}); components tick it in
     *                              {@code ComponentSpec.statutoryCategoryIds}
     * @param code                  e.g. {@code EPF}
     * @param name                  e.g. {@code Gratuity}; used verbatim in the notes
     * @param activeInLaw           whether the version in force makes the category active; an inactive category is
     *                              skipped without a note (mockup L709)
     * @param enabledHere           the Pay Structure's switch for this category; off gives the note
     *                              {@code {name} is switched off for this vacancy type.}
     * @param applyFiftyPercentRule whether the 50% add-back is added to this category's base (spec §2.4)
     * @param eligibilityRule       {@code WAGE_LIMIT} makes the sample's "eligible" checkbox apply (design D13, R3);
     *                              required when {@code activeInLaw}
     * @param eligibilityPeriod     the period named in the not-eligible note; required when {@code activeInLaw}
     * @param rows                  the version's rows in display order; inactive rows are skipped by the engine
     */
    public record Category(
            UUID id,
            String code,
            String name,
            boolean activeInLaw,
            boolean enabledHere,
            boolean applyFiftyPercentRule,
            EligibilityRule eligibilityRule,
            EligibilityPeriod eligibilityPeriod,
            List<Row> rows) {

        public Category {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(name, "name");
            rows = rows == null ? List.of() : List.copyOf(rows);
            if (activeInLaw && (eligibilityRule == null || eligibilityPeriod == null)) {
                // Every in-force version has both (NOT NULL in V68); missing ones mean the caller mapped it wrongly.
                throw new IllegalArgumentException("Category " + name + " is active in law, so it needs its eligibility rule and period");
            }
        }

        /**
         * A category that has no version in force on the date: it counts as inactive in law (design §8.4), so the
         * engine skips it, and it needs no rows, rule or period.
         */
        public static Category notInForce(UUID id, String code, String name, boolean enabledHere) {
            return new Category(id, code, name, false, enabledHere, false, null, null, List.of());
        }
    }

    /**
     * One statutory row (Employee PF, Employer EPS ...) of the version in force.
     *
     * @param componentId       the statutory component id ({@code statutory_component.id}), the same in every version
     * @param name              e.g. {@code Employer EPS}; used verbatim in the statutory notes
     * @param paidBy            {@code WORKER} rows come off the wallet, {@code COMPANY} rows go on the company's bill
     * @param ratePercent       e.g. {@code 12.0000}
     * @param wageCeiling       the monthly wage ceiling (Employee PF: 15,000), or {@code null}: the row is capped at
     *                          {@code ceiling × rate ÷ 100} a month, less what a Worker row already deducted this month
     * @param stopAtAge         from this age the row's amount moves to {@code moveToComponentId} (EPS from 58), or
     *                          {@code null}
     * @param moveToComponentId the row that receives the amount from {@code stopAtAge} on, or {@code null}
     */
    public record Row(
            UUID componentId,
            String name,
            PaidBy paidBy,
            boolean active,
            BigDecimal ratePercent,
            BigDecimal wageCeiling,
            Integer stopAtAge,
            UUID moveToComponentId) {

        public Row {
            Objects.requireNonNull(componentId, "componentId");
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(paidBy, "paidBy");
            Objects.requireNonNull(ratePercent, "ratePercent");
        }
    }
}
