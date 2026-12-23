package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.payroll.paystructure.domain.CalculationMethod;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayEvent;
import in.anytimework.atwbackend.payroll.paystructure.domain.PaySection;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.paystructure.domain.StartsAfter;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Everything the component dialog and the Try-it inputs need for one vacancy type (design D26), so the UI hardcodes
 * no rule: sections, kinds with both method lists (Included and Not included, so the inside toggle needs no round
 * trip), methods, events, the legal limits and field limits, the statutory categories, the Try-it fields, and the
 * structure's {@code revision} plus its draft's base candidates. What depends on the unsaved form (the 100% bar, the
 * twin hint) comes from validate instead.
 *
 * @param asOf         the date the legal limits and the law are read on (today, IST)
 * @param cancellation always {@code null}: the cancellation windows are the Payroll Setting CANCELLATION_WINDOWS
 * @param draft        the draft's base candidates, or {@code null} when there is no draft
 */
public record PayStructureFormRulesView(
        LocalDate asOf,
        PayStructureType vacancyType,
        String label,
        String rateUnit,
        List<SectionRule> sections,
        List<KindRule> kinds,
        List<MethodRule> methods,
        List<EventRule> events,
        List<PayStructureSettingsReader.LegalLimitDetail> legalLimits,
        FieldLimits fieldLimits,
        List<StatutoryCategoryRule> statutoryCategories,
        TryIt tryIt,
        Object cancellation,
        UUID structureId,
        long revision,
        DraftCandidates draft) {

    /**
     * One section (rules §1.3, §4.1).
     *
     * @param title           {@code 1) Pay Rate Breakup}
     * @param shortTitle      {@code Pay Rate Breakup}
     * @param addLabel        the "+ Add …" word: {@code allowance}, {@code benefit}, {@code extra pay}
     * @param plainKind       the kind "+ Add" creates
     * @param valueLabel      {@code Value} (Breakup) or {@code Default}
     * @param hasCompanyLimits false for the Breakup, which only admin can change
     * @param hasInsideChoice only Benefits choose Included / Not included
     * @param showsPctBar     Breakup and Benefits show the 100% bar
     */
    public record SectionRule(PaySection code, String title, String shortTitle, String addLabel, String description,
                              ComponentKind plainKind, String valueLabel, boolean hasCompanyLimits,
                              boolean hasInsideChoice, boolean showsPctBar, String namePlaceholder) {
    }

    /**
     * One component kind.
     *
     * @param availableForType        false only for Overtime Pay on Piece Rate
     * @param methodsNotIncluded      the methods when Not included (every section but Benefits ignores the choice)
     * @param methodsIncluded         the methods when Included (% only); the same list outside Benefits
     * @param fixedEvent              a built-in Extra Pay's event; {@code null} otherwise
     * @param cannotBeInactiveTitle   the status button's title while the row is active (Basic, balance, Bonus, Earned
     *                                Leave: it can't be switched off; an inactive row can still be made active), or
     *                                {@code null}
     * @param hasCompanyLimits        Benefits and Extra Pay, except Cancellation Compensation
     * @param hasCeilingTick          Statutory Bonus only
     * @param ceilingLabel            the ceiling tick's label (Statutory Bonus only), built from the dated setting
     * @param hasPaidWhen             Other Extra Pay picks its event
     * @param hasStartsAfter          Overtime Pay only
     * @param ticksLocked             Cancellation Compensation: never ticked, never wages
     * @param rule                    the long rule (rules §1.7), the Bonus ceiling filled in from the setting
     * @param ruleShort               the one-line rule of a built-in, or {@code null}
     * @param baseHint                the hint over "Of which components?", or {@code null} when the kind has no base
     */
    public record KindRule(ComponentKind kind, String label, PaySection section, boolean builtIn,
                           boolean availableForType, boolean hasMethod, List<CalculationMethod> methodsNotIncluded,
                           List<CalculationMethod> methodsIncluded, CalculationMethod defaultMethodNotIncluded,
                           CalculationMethod defaultMethodIncluded, PayEvent fixedEvent, boolean canBeInactive,
                           String cannotBeInactiveTitle, boolean hasCompanyLimits, boolean hasCeilingTick,
                           String ceilingLabel, boolean hasPaidWhen, boolean hasStartsAfter, boolean ticksLocked,
                           String rule, String ruleShort, String baseHint) {
    }

    /**
     * One calculation method.
     *
     * @param unit      {@code %}, {@code ₹}, {@code days} or {@code ×}
     * @param unitWords as the dialog words it: {@code days a month} for Days of Pay
     * @param valueMax  the input limit of a value and its company limits (design D11); the minimum is always 0
     */
    public record MethodRule(CalculationMethod code, String label, String unit, String unitWords, boolean needsBase,
                             boolean percent, BigDecimal valueMin, BigDecimal valueMax) {
    }

    /**
     * One Extra Pay event.
     *
     * @param pickable    an Other Extra Pay may pick it under "Paid when"
     * @param owningKind  the built-in that pays on it, or {@code null}
     * @param twinExample the example in the twin hint
     */
    public record EventRule(PayEvent code, String label, String unit, boolean pickable, ComponentKind owningKind,
                            String twinExample) {
    }

    /**
     * The input limits (design D11): sanity limits, not laws.
     *
     * @param valueMax            per method
     * @param startsAfterDefaults the dialog's reset values {@code {1, 0, 4}}
     */
    public record FieldLimits(int nameMaxLength, int payslipNameMaxLength, BigDecimal valueMin, int valueMaxDecimals,
                              Map<CalculationMethod, BigDecimal> valueMax, BigDecimal companyLimitMin,
                              int startsAfterMinHours, int startsAfterMaxHours, boolean startsAfterWholeHours,
                              StartsAfter startsAfterDefaults) {
    }

    /**
     * One statutory category: a tick column and a switch.
     *
     * @param activeInLawToday active in the law today
     * @param activeFrom       the date it is (or becomes) active: the in-force version's date when active today, else
     *                         the first scheduled version that makes it active; {@code null} when neither
     * @param canBeSwitchedOn  active today or scheduled to become active (design D9)
     */
    public record StatutoryCategoryRule(UUID statutoryCategoryId, String code, String name, int displayOrder,
                                        boolean activeInLawToday, LocalDate activeFrom, boolean canBeSwitchedOn) {
    }

    /** The Try-it inputs of the type (rules §10, design D13) and the values Try it assumes (design D3, D4). */
    public record TryIt(List<TryItField> fields, List<PayStructureSettingsReader.Assumption> assumptions) {
    }

    /**
     * One Try-it input.
     *
     * @param key            the request property, e.g. {@code payRate}
     * @param inputType      {@code NUMBER} or {@code CHECKBOX}
     * @param defaultValue   a number field's sample default
     * @param defaultChecked a checkbox's default
     */
    public record TryItField(String key, String label, String inputType, BigDecimal defaultValue,
                             Boolean defaultChecked) {
    }

    /**
     * The draft's "Of which components?" lists (rules §3.2, design D26).
     *
     * @param components    one entry per component of the draft that has a method
     * @param newComponents one entry per section, for a component not added yet
     */
    public record DraftCandidates(UUID versionId, int versionNo, List<BaseCandidateSet> components,
                                  List<BaseCandidateSet> newComponents) {
    }

    /**
     * The base candidates of one component, or of a new one in a section.
     *
     * @param componentId {@code null} for a new component
     * @param candidates  Pay Rate Breakup and Extra Pay; {@code null} for Benefits
     * @param included    Benefits only: the list while "Included" is picked (the balance is never offered)
     * @param notIncluded Benefits only: the list while "Not included" is picked
     */
    public record BaseCandidateSet(UUID componentId, PaySection section, List<BaseCandidate> candidates,
                                   List<BaseCandidate> included, List<BaseCandidate> notIncluded) {
    }
}
