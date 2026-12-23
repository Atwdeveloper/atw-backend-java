package in.anytimework.atwbackend.payroll.paystructure.api.admin.dto;

import in.anytimework.atwbackend.payroll.paystructure.application.PayStructureTexts;
import in.anytimework.atwbackend.payroll.paystructure.application.PayStructureVersionView;
import in.anytimework.atwbackend.payroll.paystructure.domain.CalculationMethod;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayEvent;
import in.anytimework.atwbackend.payroll.paystructure.domain.PaySection;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureVersionState;
import in.anytimework.atwbackend.payroll.paystructure.domain.StartsAfter;
import in.anytimework.atwbackend.shared.kernel.ActorRef;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * One version in full (#4, design §8.3): the header, the three sections with every component and its texts, and the
 * statutory footer. Every draft write returns the draft in this shape.
 */
public record PayStructureVersionResponse(
        UUID structureId,
        PayStructureType vacancyType,
        @Schema(example = "Daily") String label,
        @Schema(example = "day") String rateUnit,
        UUID versionId,
        int versionNo,
        PayStructureVersionState state,
        @Schema(nullable = true) LocalDate effectiveFrom,
        @Schema(description = "The version in force today.") boolean inForce,
        @Schema(description = "An activated version that starts after today.") boolean upcoming,
        @Schema(nullable = true) Instant activatedAt,
        ActorRef activatedBy,
        @Schema(nullable = true) String note,
        @Schema(description = "The structure's draft lock token (design D16).") long revision,
        @Schema(description = "Drafts only: the full rule check. Activate refuses while `blocks` is not empty.")
        Checks checks,
        List<Section> sections,
        @Schema(description = "The values hidden from companies (lower limit = upper limit), if any.", nullable = true)
        String fixedValuesNote,
        @Schema(description = "The switch row: every statutory category, in tab order.")
        List<StatutorySwitch> statutoryCategories,
        @Schema(example = "Statutory in words, for Daily") String statutoryHeading,
        List<StatWords> statutoryText
) {
    public record Checks(List<RuleProblemResponse> blocks, List<RuleProblemResponse> warnings) {
    }

    public record Section(
            PaySection code,
            @Schema(example = "1) Pay Rate Breakup") String title,
            @Schema(description = "The 100% check; Pay Rate Breakup and Benefits only.")
            PctUseResponse pctUse,
            List<Component> components) {
    }

    public record Component(
            @Schema(description = "The identity id: stable across versions.") UUID componentId,
            ComponentKind kind,
            boolean builtIn,
            String name,
            String payslipName,
            boolean active,
            int displayOrder,
            @Schema(nullable = true) CalculationMethod calculationMethod,
            @Schema(nullable = true, example = "% of Pay Rate") String methodLabel,
            @Schema(nullable = true) BigDecimal value,
            @Schema(description = "The unit after the value, e.g. `(%)`, `(×)`, `(₹ per night shift)`.") String unitText,
            boolean insidePayRate,
            @Schema(nullable = true) BigDecimal companyMin,
            @Schema(nullable = true) BigDecimal companyMax,
            boolean countsAsWages,
            List<UUID> statutoryCategoryIds,
            @Schema(description = "\"Of which components?\" in calculation order; a missing one shows "
                    + "`(missing component)`.")
            List<BaseRef> baseComponents,
            boolean applyBonusCeiling,
            @Schema(nullable = true) PayEvent paidWhen,
            @Schema(description = "What an Extra Pay item is paid for.") Event event,
            @Schema(description = "Overtime Pay only.") StartsAfterHours startsAfterHours,
            @Schema(example = "50% of Pay Rate, never below minimum wage") String formulaText,
            @Schema(description = "\"Company can choose\".", example = "1× – 3× · default 2× · starts after 0–4 h "
                    + "(default 1)")
            String limitsText,
            @Schema(nullable = true) String ruleShort,
            @Schema(description = "The gap note of an allowance missing from a base that holds the balance.",
                    nullable = true)
            String rowNote,
            boolean canBeInactive,
            @Schema(description = "Drafts only: a plain component in no activated version and in no base.")
            boolean canDelete,
            @Schema(description = "Drafts only: NEW or CHANGED against the latest activated version.", nullable = true)
            PayStructureVersionView.DraftChange draftChange) {
    }

    public record BaseRef(UUID componentId, String name) {
    }

    public record Event(PayEvent code, String label, String unit) {
    }

    @Schema(name = "PayStructureVersionStartsAfterHours", description = "Overtime Pay's \"starts after\" "
            + "hours, in whole hours: the default the company starts from, and the lower and upper limits it may "
            + "choose between.")
    public record StartsAfterHours(int defaultHours, int minHours, int maxHours) {
        static StartsAfterHours from(StartsAfter s) {
            return s == null ? null : new StartsAfterHours(s.defaultHours(), s.minHours(), s.maxHours());
        }
    }

    public record StatutorySwitch(UUID statutoryCategoryId, String code, String name,
                                  @Schema(description = "Switched on for this type in this version.") boolean enabled,
                                  @Schema(description = "Active in the law today.") boolean activeInLaw) {
    }

    public record StatWords(UUID statutoryCategoryId, String text,
                            @Schema(description = "`all on: …`; empty when the category is inactive or switched off.",
                                    nullable = true)
                            String allOn) {
    }

    public static PayStructureVersionResponse from(PayStructureVersionView v) {
        return new PayStructureVersionResponse(v.structureId(), v.vacancyType(), v.label(), v.rateUnit(), v.versionId(),
                v.versionNo(), v.state(), v.effectiveFrom(), v.inForce(), v.upcoming(), v.activatedAt(),
                v.activatedBy(), v.note(), v.revision(),
                v.checks() == null ? null : new Checks(
                        v.checks().blocks().stream().map(RuleProblemResponse::from).toList(),
                        v.checks().warnings().stream().map(RuleProblemResponse::from).toList()),
                v.sections().stream().map(PayStructureVersionResponse::section).toList(), v.fixedValuesNote(),
                v.statutoryCategories().stream().map(s -> new StatutorySwitch(s.statutoryCategoryId(), s.code(),
                        s.name(), s.enabled(), s.activeInLaw())).toList(),
                v.statutoryHeading(), v.statutoryText().stream().map(PayStructureVersionResponse::words).toList());
    }

    private static Section section(PayStructureVersionView.Section s) {
        return new Section(s.code(), s.title(), PctUseResponse.from(s.pctUse()),
                s.components().stream().map(PayStructureVersionResponse::component).toList());
    }

    private static Component component(PayStructureVersionView.ComponentRow c) {
        return new Component(c.componentId(), c.kind(), c.builtIn(), c.name(), c.payslipName(), c.active(),
                c.displayOrder(), c.calculationMethod(), c.methodLabel(), c.value(), c.unitText(), c.insidePayRate(),
                c.companyMin(), c.companyMax(), c.countsAsWages(), c.statutoryCategoryIds(),
                c.baseComponents().stream().map(b -> new BaseRef(b.componentId(), b.name())).toList(),
                c.applyBonusCeiling(), c.paidWhen(),
                c.event() == null ? null : new Event(c.event().code(), c.event().label(), c.event().unit()),
                StartsAfterHours.from(c.startsAfterHours()), c.formulaText(), c.limitsText(), c.ruleShort(),
                c.rowNote(), c.canBeInactive(), c.canDelete(), c.draftChange());
    }

    private static StatWords words(PayStructureTexts.StatWords w) {
        return new StatWords(w.categoryId(), w.text(), w.allOn());
    }
}
