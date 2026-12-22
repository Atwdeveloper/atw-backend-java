package in.anytimework.atwbackend.payroll.engine;

import in.anytimework.atwbackend.payroll.paystructure.PayStructureSeedSpecs;
import in.anytimework.atwbackend.payroll.paystructure.domain.CalculationMethod;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayEvent;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.paystructure.domain.StartsAfter;
import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityPeriod;
import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityRule;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Test fixture for the engine tests: the statutory law exactly as V68 seeds it, the Payroll Settings the mockup
 * starts from, a sample builder with the mockup Try-it form's defaults, and a small component builder for deriving test
 * structures from {@link PayStructureSeedSpecs}. Pure Java: no Spring, no database.
 *
 * <p>Statutory component ids are made up but stable (one per row name); the category ids are the seed fixture's
 * {@link PayStructureSeedSpecs#EPF}, {@link PayStructureSeedSpecs#ESIC} and {@link PayStructureSeedSpecs#GRATUITY},
 * so the seeded components' ticks point at them.</p>
 */
public final class EngineFixtures {

    static final UUID EMPLOYEE_PF = statutoryId("Employee PF");
    static final UUID EMPLOYER_EPF = statutoryId("Employer EPF");
    static final UUID EMPLOYER_EPS = statutoryId("Employer EPS");
    static final UUID EDLI = statutoryId("EDLI");
    static final UUID ADMIN_CHARGES = statutoryId("Admin Charges");
    static final UUID EMPLOYEE_ESIC = statutoryId("Employee ESIC");
    static final UUID EMPLOYER_ESIC = statutoryId("Employer ESIC");
    static final UUID GRATUITY_ROW = statutoryId("Gratuity");

    private EngineFixtures() {
    }

    // ---- structures -------------------------------------------------------------------------------------------

    static PayStructureSpec salary() {
        return PayStructureSeedSpecs.salary();
    }

    static PayStructureSpec daily() {
        return PayStructureSeedSpecs.daily();
    }

    static PayStructureSpec hourly() {
        return PayStructureSeedSpecs.hourly();
    }

    static PayStructureSpec piece() {
        return PayStructureSeedSpecs.pieceRate();
    }

    /** A seeded component's id ({@link ComponentKind#ALLOWANCE} = House Rent Allowance). */
    static UUID id(PayStructureSpec spec, ComponentKind kind) {
        return PayStructureSeedSpecs.id(spec.type(), kind);
    }

    /** A builder that starts from the seeded component of this kind in {@code spec}. */
    static Comp edit(PayStructureSpec spec, ComponentKind kind) {
        return Comp.of(spec.byId(id(spec, kind)).orElseThrow());
    }

    /** A builder for a new component: active, payslip name = name, no method, Not included, no ticks, no wages. */
    static Comp create(ComponentKind kind, String name) {
        return new Comp(PayStructureSeedSpecs.newId(name), kind, name);
    }

    /** F08's Site Allowance: an Other Extra Pay, ₹50 flat every worked shift, the company may pick ₹0-₹100. */
    static Comp siteAllowance(int displayOrder) {
        return create(ComponentKind.OTHER_EXTRA_PAY, "Site Allowance").order(displayOrder)
                .method(CalculationMethod.FLAT_AMOUNT).value("50").limits("0", "100").paidWhen(PayEvent.EVERY_SHIFT);
    }

    // ---- law and settings -------------------------------------------------------------------------------------

    /** V68's seeded law (version 1 of EPF, ESIC and Gratuity), switched on or off by the spec's switch row. */
    public static StatutoryLaw law(PayStructureSpec spec) {
        return new StatutoryLaw(List.of(
                epf(spec.switchedOn(PayStructureSeedSpecs.EPF)),
                esic(spec.switchedOn(PayStructureSeedSpecs.ESIC)),
                gratuity(spec.switchedOn(PayStructureSeedSpecs.GRATUITY))));
    }

    static StatutoryLaw.Category epf(boolean enabledHere) {
        return new StatutoryLaw.Category(PayStructureSeedSpecs.EPF, "EPF", "EPF", true, enabledHere, true,
                EligibilityRule.EVERYONE, EligibilityPeriod.MONTH, List.of(
                row(EMPLOYEE_PF, "Employee PF", PaidBy.WORKER, "12.0000", "15000.00", null, null),
                row(EMPLOYER_EPF, "Employer EPF", PaidBy.COMPANY, "3.6700", null, null, null),
                row(EMPLOYER_EPS, "Employer EPS", PaidBy.COMPANY, "8.3300", null, 58, EMPLOYER_EPF),
                row(EDLI, "EDLI", PaidBy.COMPANY, "0.5000", null, null, null),
                row(ADMIN_CHARGES, "Admin Charges", PaidBy.COMPANY, "0.5000", null, null, null)));
    }

    static StatutoryLaw.Category esic(boolean enabledHere) {
        return new StatutoryLaw.Category(PayStructureSeedSpecs.ESIC, "ESIC", "ESIC", true, enabledHere, true,
                EligibilityRule.WAGE_LIMIT, EligibilityPeriod.HALF_YEAR, List.of(
                row(EMPLOYEE_ESIC, "Employee ESIC", PaidBy.WORKER, "0.7500", null, null, null),
                row(EMPLOYER_ESIC, "Employer ESIC", PaidBy.COMPANY, "3.2500", null, null, null)));
    }

    static StatutoryLaw.Category gratuity(boolean enabledHere) {
        return new StatutoryLaw.Category(PayStructureSeedSpecs.GRATUITY, "GRATUITY", "Gratuity", true, enabledHere,
                true, EligibilityRule.EVERYONE, EligibilityPeriod.MONTH, List.of(
                row(GRATUITY_ROW, "Gratuity", PaidBy.COMPANY, "4.8100", null, null, null)));
    }

    static StatutoryLaw.Row row(UUID id, String name, PaidBy paidBy, String rate, String ceiling, Integer stopAtAge,
                                UUID moveTo) {
        return new StatutoryLaw.Row(id, name, paidBy, true, new BigDecimal(rate),
                ceiling == null ? null : new BigDecimal(ceiling), stopAtAge, moveTo);
    }

    /** {@code category} with each given row in place of its row with the same statutory component id. */
    static StatutoryLaw.Category withRows(StatutoryLaw.Category category, StatutoryLaw.Row... replacements) {
        Map<UUID, StatutoryLaw.Row> byId = new LinkedHashMap<>();
        for (StatutoryLaw.Row replacement : replacements) {
            byId.put(replacement.componentId(), replacement);
        }
        List<StatutoryLaw.Row> rows = category.rows().stream()
                .map(r -> byId.getOrDefault(r.componentId(), r)).toList();
        return new StatutoryLaw.Category(category.id(), category.code(), category.name(), category.activeInLaw(),
                category.enabledHere(), category.applyFiftyPercentRule(), category.eligibilityRule(),
                category.eligibilityPeriod(), rows);
    }

    /**
     * The mockup's settings (SETTINGS_SEED + FEE_PCT): 8 normal hours, ceiling ₹7,000, Piece top-up Off, Salary
     * Benefits into the fund, other types' Benefits with each credit, GST 18%, service fee 8%.
     */
    public static PaySettings settings() {
        return settings(false);
    }

    static PaySettings settings(boolean pieceRateTopUp) {
        return new PaySettings(new BigDecimal("8"), new BigDecimal("7000"), pieceRateTopUp, BenefitPayout.INTO_FUND,
                BenefitPayout.WITH_EACH_CREDIT, new BigDecimal("18"), new BigDecimal("8"));
    }

    // ---- running ----------------------------------------------------------------------------------------------

    /**
     * The sample defaults used for the goldens: 8 h, 0 units, 30 days, 1 shift, minimum wage 283, age 30, ESIC on,
     * day shift.
     */
    static SampleBuilder sample() {
        return new SampleBuilder();
    }

    static PayResult run(PayStructureSpec spec, SampleBuilder sample) {
        return run(spec, sample, Map.of());
    }

    static PayResult run(PayStructureSpec spec, SampleBuilder sample, Map<UUID, BigDecimal> companyValues) {
        return run(spec, sample, companyValues, settings(), List.of());
    }

    static PayResult run(PayStructureSpec spec, SampleBuilder sample, Map<UUID, BigDecimal> companyValues,
                         PaySettings settings, List<String> structureNotes) {
        return PayCalculator.calculate(input(spec, sample, companyValues, settings, structureNotes));
    }

    /** Runs on this law instead of {@link #law(PayStructureSpec)}: default settings, no company values, no notes. */
    static PayResult run(PayStructureSpec spec, SampleBuilder sample, StatutoryLaw law) {
        return PayCalculator.calculate(new PayInput(spec, sample.build(spec.type()), Map.of(), law, settings(), List.of()));
    }

    static PayInput input(PayStructureSpec spec, SampleBuilder sample, Map<UUID, BigDecimal> companyValues,
                          PaySettings settings, List<String> structureNotes) {
        return new PayInput(spec, sample.build(spec.type()), companyValues, law(spec), settings, structureNotes);
    }

    // ---- compact views of a result, for exact assertions --------------------------------------------------------

    /** The headline numbers in four lines (6 dp each, as {@code toPlainString}). */
    static List<String> summary(PayResult r) {
        PayResult.Totals t = r.totals();
        return List.of(
                "earning " + s(r.earning()) + " · floor " + s(r.minimumWageFloor()) + " · topUp " + s(r.minWageTopUp())
                        + " · lowDay " + r.lowDay(),
                "total " + s(t.total()) + " · wages " + s(t.wages()) + " · addBack " + s(t.addBack()),
                "worker " + s(t.workerStatutory()) + " · company " + s(t.companyStatutory()) + " · fund " + s(t.fund())
                        + " · wallet " + s(t.wallet()),
                "companyCost " + s(t.companyCost()) + " · fee " + s(t.fee()) + " · beforeGst " + s(t.beforeGst())
                        + " · gst " + s(t.gst()) + " · grand " + s(t.grandTotal()) + " · overtime "
                        + (r.overtimePerHour() == null ? "none" : s(r.overtimePerHour())));
    }

    /** One text per line: {@code [breakup|inside|on top|extra] name amount | formula}. */
    static List<String> lines(PayResult r) {
        return r.lines().stream().map(l -> tag(l) + " " + l.name() + " " + s(l.amount()) + " | " + l.formulaText())
                .toList();
    }

    /** One text per category: {@code CODE base x: Row amount (note), ...}. */
    static List<String> statutory(PayResult r) {
        Map<UUID, StringBuilder> byCategory = new LinkedHashMap<>();
        for (PayResult.StatutoryRow row : r.statutoryRows()) {
            StringBuilder text = byCategory.get(row.categoryId());
            if (text == null) {
                text = new StringBuilder(row.categoryCode() + " base " + s(row.base()) + ": ");
                byCategory.put(row.categoryId(), text);
            } else {
                text.append(", ");
            }
            text.append(row.name()).append(' ').append(s(row.amount()));
            if (row.note() != null) {
                text.append(" (").append(row.note()).append(')');
            }
        }
        return byCategory.values().stream().map(StringBuilder::toString).toList();
    }

    /** One text per event row: {@code name amount [in the sample|own credit] | how}. */
    static List<String> events(PayResult r) {
        return r.eventRows().stream().map(e -> e.name() + " " + (e.amount() == null ? "—" : s(e.amount()))
                + (e.inSample() ? " [in the sample]" : " [own credit]") + " | " + e.how()).toList();
    }

    /** One text per note: {@code WARN: text} or {@code NOTE: text}. */
    static List<String> notes(PayResult r) {
        return r.notes().stream().map(n -> n.kind() + ": " + n.text()).toList();
    }

    private static String tag(PayResult.Line l) {
        return switch (l.section()) {
            case PAY_RATE_BREAKUP -> "[breakup]";
            case BENEFITS -> l.insidePayRate() ? "[inside]" : "[on top]";
            case EXTRA_PAY -> "[extra]";
        };
    }

    private static String s(BigDecimal amount) {
        return amount.toPlainString();
    }

    private static UUID statutoryId(String name) {
        return UUID.nameUUIDFromBytes(("engine-test-statutory:" + name).getBytes(StandardCharsets.UTF_8));
    }

    // ---- builders -----------------------------------------------------------------------------------------------

    /**
     * Builds a {@link PayInput.Credit}; amounts are strings so 0.1 really is 0.1. Without {@link #kind} it is Try it's
     * credit: a Salary month for Salary ({@link #build(PayStructureType)}), else one worked day.
     */
    static final class SampleBuilder {
        private CreditKind kind;
        private BigDecimal rate = BigDecimal.ZERO;
        private BigDecimal hours = new BigDecimal("8");
        private BigDecimal units = BigDecimal.ZERO;
        private int dim = 30;
        private int shifts = 1;
        private BigDecimal minDay = new BigDecimal("283");
        private int age = 30;
        private final Set<UUID> notEligible = new LinkedHashSet<>();
        private boolean night;
        private final Map<UUID, BigDecimal> already = new LinkedHashMap<>();
        private BigDecimal otHours;
        private BigDecimal share = BigDecimal.ONE;

        SampleBuilder kind(CreditKind value) {
            kind = value;
            return this;
        }

        SampleBuilder rate(String value) {
            rate = new BigDecimal(value);
            return this;
        }

        SampleBuilder hours(String value) {
            hours = value == null ? null : new BigDecimal(value);
            return this;
        }

        SampleBuilder units(String value) {
            units = value == null ? null : new BigDecimal(value);
            return this;
        }

        SampleBuilder dim(int value) {
            dim = value;
            return this;
        }

        SampleBuilder shifts(int value) {
            shifts = value;
            return this;
        }

        SampleBuilder minDay(String value) {
            minDay = new BigDecimal(value);
            return this;
        }

        SampleBuilder age(int value) {
            age = value;
            return this;
        }

        /** Not eligible for ESIC this period ({@code false}), as Try it's box maps it for the seeded law. */
        SampleBuilder esic(boolean value) {
            if (value) {
                notEligible.remove(PayStructureSeedSpecs.ESIC);
            } else {
                notEligible.add(PayStructureSeedSpecs.ESIC);
            }
            return this;
        }

        SampleBuilder notEligible(UUID... categoryIds) {
            notEligible.addAll(List.of(categoryIds));
            return this;
        }

        SampleBuilder night(boolean value) {
            night = value;
            return this;
        }

        /** Employee PF already deducted this month (all companies). */
        SampleBuilder pfSoFar(String value) {
            return already(EMPLOYEE_PF, value);
        }

        /** What one statutory row already took this month (all companies). */
        SampleBuilder already(UUID rowId, String value) {
            already.put(rowId, new BigDecimal(value));
            return this;
        }

        SampleBuilder otHours(String value) {
            otHours = new BigDecimal(value);
            return this;
        }

        /** The share of the shift worked (plan §18 AJ-8), exact: e.g. {@code share(300, 540)} for 13:00-18:00 of 9-18. */
        SampleBuilder share(long minutesPresent, long shiftMinutes) {
            share = BigDecimal.valueOf(minutesPresent).divide(BigDecimal.valueOf(shiftMinutes), PayCalculator.MC);
            return this;
        }

        /** The credit, a worked day unless {@link #kind} says otherwise. */
        PayInput.Credit build() {
            return build(null);
        }

        /** The credit for a structure of {@code type}: without {@link #kind}, Try it's (Salary month or one day). */
        PayInput.Credit build(PayStructureType type) {
            CreditKind k = kind != null ? kind
                    : type == PayStructureType.SALARY ? CreditKind.SALARY_MONTH : CreditKind.DAY;
            return new PayInput.Credit(k, rate, hours, units, dim, shifts, minDay, age, notEligible, night, already,
                    otHours, share);
        }
    }

    /** Builds a {@link ComponentSpec}, starting from a seeded one ({@link #of}) or from scratch. */
    static final class Comp {
        private final UUID componentId;
        private final ComponentKind kind;
        private String name;
        private String payslipName;
        private boolean active = true;
        private int displayOrder = 99;
        private CalculationMethod method;
        private BigDecimal value;
        private boolean insidePayRate;
        private BigDecimal companyMin;
        private BigDecimal companyMax;
        private boolean countsAsWages;
        private Set<UUID> ticks = Set.of();
        private Set<UUID> base = Set.of();
        private boolean ceiling;
        private PayEvent paidWhen;
        private StartsAfter startsAfter;

        private Comp(UUID componentId, ComponentKind kind, String name) {
            this.componentId = componentId;
            this.kind = kind;
            this.name = name;
            this.payslipName = name;
        }

        static Comp of(ComponentSpec c) {
            Comp b = new Comp(c.componentId(), c.kind(), c.name());
            b.payslipName = c.payslipName();
            b.active = c.active();
            b.displayOrder = c.displayOrder();
            b.method = c.method();
            b.value = c.value();
            b.insidePayRate = c.insidePayRate();
            b.companyMin = c.companyMin();
            b.companyMax = c.companyMax();
            b.countsAsWages = c.countsAsWages();
            b.ticks = c.statutoryCategoryIds();
            b.base = c.baseComponentIds();
            b.ceiling = c.applyBonusCeiling();
            b.paidWhen = c.paidWhen();
            b.startsAfter = c.startsAfter();
            return b;
        }

        Comp name(String value) {
            name = value;
            return this;
        }

        Comp payslip(String value) {
            payslipName = value;
            return this;
        }

        Comp active(boolean value) {
            active = value;
            return this;
        }

        Comp order(int value) {
            displayOrder = value;
            return this;
        }

        Comp method(CalculationMethod value) {
            method = value;
            return this;
        }

        Comp value(String text) {
            value = text == null ? null : new BigDecimal(text);
            return this;
        }

        Comp inside(boolean value) {
            insidePayRate = value;
            return this;
        }

        Comp limits(String min, String max) {
            companyMin = min == null ? null : new BigDecimal(min);
            companyMax = max == null ? null : new BigDecimal(max);
            return this;
        }

        Comp wages(boolean value) {
            countsAsWages = value;
            return this;
        }

        Comp ticks(UUID... categoryIds) {
            ticks = new LinkedHashSet<>(List.of(categoryIds));
            return this;
        }

        Comp base(UUID... ids) {
            base = new LinkedHashSet<>(new ArrayList<>(List.of(ids)));
            return this;
        }

        Comp ceiling(boolean value) {
            ceiling = value;
            return this;
        }

        Comp paidWhen(PayEvent value) {
            paidWhen = value;
            return this;
        }

        Comp startsAfter(StartsAfter value) {
            startsAfter = value;
            return this;
        }

        ComponentSpec build() {
            return new ComponentSpec(componentId, kind, name, payslipName, active, displayOrder, method, value,
                    insidePayRate, companyMin, companyMax, countsAsWages, ticks, base, ceiling, paidWhen, startsAfter);
        }

        /** {@code spec} with this component replacing the one with the same id, or added. */
        PayStructureSpec into(PayStructureSpec spec) {
            return spec.withComponent(build());
        }
    }

    /** For tests that need the type of a structure without building one. */
    static PayStructureSpec of(PayStructureType type) {
        return PayStructureSeedSpecs.of(type);
    }
}
