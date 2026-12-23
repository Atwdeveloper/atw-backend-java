package in.anytimework.atwbackend.payroll.paystructure.api.admin.dto;

import in.anytimework.atwbackend.payroll.paystructure.application.BaseCandidate;
import in.anytimework.atwbackend.payroll.paystructure.application.PayStructureFormRulesView;
import in.anytimework.atwbackend.payroll.paystructure.application.PayStructureSettingsReader;
import in.anytimework.atwbackend.payroll.paystructure.domain.CalculationMethod;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayEvent;
import in.anytimework.atwbackend.payroll.paystructure.domain.PaySection;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Everything the component dialog and the Try-it inputs need for one vacancy type (#2, design D26), so the UI
 * hardcodes no rule. What depends on the unsaved form (the 100% bar, the twin hint) comes from validate (part 2).
 */
public record PayStructureFormRulesResponse(
        @Schema(description = "The date the legal limits and the law are read on (today, IST).") LocalDate asOf,
        PayStructureType vacancyType,
        @Schema(example = "Daily") String label,
        @Schema(example = "day") String rateUnit,
        List<SectionRule> sections,
        List<KindRule> kinds,
        List<MethodRule> methods,
        List<EventRule> events,
        List<LegalLimit> legalLimits,
        FieldLimits fieldLimits,
        List<StatutoryCategory> statutoryCategories,
        TryIt tryIt,
        @Schema(description = "Always null, so the key never appears in the JSON. The cancellation windows are "
                + "the Payroll Setting `CANCELLATION_WINDOWS`: read them from GET /api/v1/admin/payroll/settings.",
                nullable = true)
        Object cancellation,
        UUID structureId,
        @Schema(description = "The draft lock token (design D16): send it with Start a draft and Copy.") long revision,
        @Schema(description = "The draft's base candidates, if a draft exists.") Draft draft
) {
    public record SectionRule(PaySection code, @Schema(example = "1) Pay Rate Breakup") String title,
                              @Schema(example = "Pay Rate Breakup") String shortTitle,
                              @Schema(description = "The word after `+ Add`.", example = "allowance") String addLabel,
                              String description, ComponentKind plainKind,
                              @Schema(example = "Value") String valueLabel, boolean hasCompanyLimits,
                              boolean hasInsideChoice, boolean showsPctBar,
                              @Schema(example = "e.g. Shift Allowance") String namePlaceholder) {
    }

    public record KindRule(ComponentKind kind, String label, PaySection section, boolean builtIn,
                           @Schema(description = "False only for Overtime Pay on Piece Rate.") boolean availableForType,
                           boolean hasMethod,
                           @Schema(description = "The methods while Not included (outside Benefits: the only list).")
                           List<CalculationMethod> methodsNotIncluded,
                           @Schema(description = "The methods while Included (% only).")
                           List<CalculationMethod> methodsIncluded,
                           @Schema(nullable = true) CalculationMethod defaultMethodNotIncluded,
                           @Schema(nullable = true) CalculationMethod defaultMethodIncluded,
                           @Schema(nullable = true) PayEvent fixedEvent,
                           boolean canBeInactive,
                           @Schema(nullable = true) String cannotBeInactiveTitle,
                           boolean hasCompanyLimits, boolean hasCeilingTick,
                           @Schema(nullable = true) String ceilingLabel,
                           boolean hasPaidWhen, boolean hasStartsAfter,
                           @Schema(description = "Cancellation Compensation: never ticked, never wages.")
                           boolean ticksLocked,
                           String rule,
                           @Schema(nullable = true) String ruleShort,
                           @Schema(nullable = true) String baseHint) {
    }

    public record MethodRule(CalculationMethod code, String label,
                             @Schema(example = "%") String unit,
                             @Schema(example = "days a month") String unitWords,
                             boolean needsBase, boolean percent, BigDecimal valueMin, BigDecimal valueMax) {
    }

    public record EventRule(PayEvent code, String label, String unit,
                            @Schema(description = "An Other Extra Pay may pick it under \"Paid when\".")
                            boolean pickable,
                            @Schema(nullable = true) ComponentKind owningKind,
                            String twinExample) {
    }

    public record LegalLimit(@Schema(example = "STATUTORY_MIN_BONUS_PERCENT") String key,
                             @Schema(example = "Bonus legal minimum") String label,
                             @Schema(example = "%") String unit,
                             @Schema(nullable = true) BigDecimal value,
                             @Schema(nullable = true) LocalDate effectiveFrom,
                             @Schema(description = "The next scheduled value, if any.", nullable = true)
                             BigDecimal nextValue,
                             @Schema(nullable = true) LocalDate nextEffectiveFrom) {
    }

    public record FieldLimits(int nameMaxLength, int payslipNameMaxLength, BigDecimal valueMin, int valueMaxDecimals,
                              Map<CalculationMethod, BigDecimal> valueMax, BigDecimal companyLimitMin,
                              int startsAfterMinHours, int startsAfterMaxHours, boolean startsAfterWholeHours,
                              PayStructureVersionResponse.StartsAfterHours startsAfterDefaults) {
    }

    public record StatutoryCategory(UUID statutoryCategoryId, String code, String name, int displayOrder,
                                    boolean activeInLawToday,
                                    @Schema(nullable = true) LocalDate activeFrom,
                                    @Schema(description = "Active today or scheduled to become active (design D9).")
                                    boolean canBeSwitchedOn) {
    }

    public record TryIt(List<TryItField> fields, List<Assumption> assumptions) {
    }

    public record TryItField(@Schema(example = "payRate") String key, String label,
                             @Schema(description = "NUMBER or CHECKBOX.") String inputType,
                             @Schema(nullable = true) BigDecimal defaultValue,
                             @Schema(nullable = true) Boolean defaultChecked) {
    }

    @Schema(name = "PayStructureFormRulesAssumption")
    public record Assumption(String label, String value, @Schema(nullable = true) String note) {
    }

    public record Draft(UUID versionId, int versionNo, List<CandidateSet> components, List<CandidateSet> newComponents) {
    }

    public record CandidateSet(@Schema(description = "Empty for a component not added yet.", nullable = true)
                               UUID componentId,
                               PaySection section,
                               @Schema(description = "Pay Rate Breakup and Extra Pay.", nullable = true)
                               List<BaseCandidateResponse> candidates,
                               @Schema(description = "Benefits: while Included.", nullable = true)
                               List<BaseCandidateResponse> included,
                               @Schema(description = "Benefits: while Not included.", nullable = true)
                               List<BaseCandidateResponse> notIncluded) {
    }

    public static PayStructureFormRulesResponse from(PayStructureFormRulesView v) {
        return new PayStructureFormRulesResponse(v.asOf(), v.vacancyType(), v.label(), v.rateUnit(),
                v.sections().stream().map(s -> new SectionRule(s.code(), s.title(), s.shortTitle(), s.addLabel(),
                        s.description(), s.plainKind(), s.valueLabel(), s.hasCompanyLimits(), s.hasInsideChoice(),
                        s.showsPctBar(), s.namePlaceholder())).toList(),
                v.kinds().stream().map(k -> new KindRule(k.kind(), k.label(), k.section(), k.builtIn(),
                        k.availableForType(), k.hasMethod(), k.methodsNotIncluded(), k.methodsIncluded(),
                        k.defaultMethodNotIncluded(), k.defaultMethodIncluded(), k.fixedEvent(), k.canBeInactive(),
                        k.cannotBeInactiveTitle(), k.hasCompanyLimits(), k.hasCeilingTick(), k.ceilingLabel(),
                        k.hasPaidWhen(), k.hasStartsAfter(), k.ticksLocked(), k.rule(), k.ruleShort(), k.baseHint()))
                        .toList(),
                v.methods().stream().map(m -> new MethodRule(m.code(), m.label(), m.unit(), m.unitWords(),
                        m.needsBase(), m.percent(), m.valueMin(), m.valueMax())).toList(),
                v.events().stream().map(e -> new EventRule(e.code(), e.label(), e.unit(), e.pickable(), e.owningKind(),
                        e.twinExample())).toList(),
                v.legalLimits().stream().map(PayStructureFormRulesResponse::limit).toList(),
                fieldLimits(v.fieldLimits()),
                v.statutoryCategories().stream().map(c -> new StatutoryCategory(c.statutoryCategoryId(), c.code(),
                        c.name(), c.displayOrder(), c.activeInLawToday(), c.activeFrom(), c.canBeSwitchedOn())).toList(),
                new TryIt(v.tryIt().fields().stream().map(f -> new TryItField(f.key(), f.label(), f.inputType(),
                        f.defaultValue(), f.defaultChecked())).toList(),
                        v.tryIt().assumptions().stream().map(a -> new Assumption(a.label(), a.value(), a.note()))
                                .toList()),
                v.cancellation(), v.structureId(), v.revision(), draft(v.draft()));
    }

    private static LegalLimit limit(PayStructureSettingsReader.LegalLimitDetail d) {
        return new LegalLimit(d.key(), d.label(), d.unit(), d.value(), d.effectiveFrom(), d.nextValue(),
                d.nextEffectiveFrom());
    }

    private static FieldLimits fieldLimits(PayStructureFormRulesView.FieldLimits f) {
        return new FieldLimits(f.nameMaxLength(), f.payslipNameMaxLength(), f.valueMin(), f.valueMaxDecimals(),
                f.valueMax(), f.companyLimitMin(), f.startsAfterMinHours(), f.startsAfterMaxHours(),
                f.startsAfterWholeHours(), PayStructureVersionResponse.StartsAfterHours.from(f.startsAfterDefaults()));
    }

    private static Draft draft(PayStructureFormRulesView.DraftCandidates d) {
        if (d == null) {
            return null;
        }
        return new Draft(d.versionId(), d.versionNo(),
                d.components().stream().map(PayStructureFormRulesResponse::candidateSet).toList(),
                d.newComponents().stream().map(PayStructureFormRulesResponse::candidateSet).toList());
    }

    private static CandidateSet candidateSet(PayStructureFormRulesView.BaseCandidateSet s) {
        return new CandidateSet(s.componentId(), s.section(), list(s.candidates()), list(s.included()),
                list(s.notIncluded()));
    }

    private static List<BaseCandidateResponse> list(List<BaseCandidate> candidates) {
        return candidates == null ? null : candidates.stream().map(BaseCandidateResponse::from).toList();
    }
}
