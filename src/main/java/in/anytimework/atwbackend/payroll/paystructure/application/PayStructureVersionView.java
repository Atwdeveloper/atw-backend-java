package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.payroll.paystructure.domain.CalculationMethod;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayEvent;
import in.anytimework.atwbackend.payroll.paystructure.domain.PaySection;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureVersionState;
import in.anytimework.atwbackend.payroll.paystructure.domain.StartsAfter;
import in.anytimework.atwbackend.shared.kernel.ActorRef;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * One full version, as the Pay Structure screen shows it (design §8.3): the header, the three sections with every
 * component and its texts, and the statutory footer. Every draft write returns the draft in this shape.
 *
 * @param inForce             the version in force today
 * @param upcoming            an ACTIVE version that starts after today
 * @param activatedBy         {@code null} for the draft; "System" for the seeds
 * @param revision            the structure's lock token (design D16)
 * @param checks              the draft's full rule check ({@code null} for an ACTIVE version, which is read-only)
 * @param fixedValuesNote     the note listing the values hidden from companies, or {@code null}
 * @param statutoryCategories the switch row: every statutory category, in tab order
 * @param statutoryHeading    {@code Statutory in words, for {type}}
 * @param statutoryText       one entry per category ("Statutory in words")
 */
public record PayStructureVersionView(
        UUID structureId,
        PayStructureType vacancyType,
        String label,
        String rateUnit,
        UUID versionId,
        int versionNo,
        PayStructureVersionState state,
        LocalDate effectiveFrom,
        boolean inForce,
        boolean upcoming,
        Instant activatedAt,
        ActorRef activatedBy,
        String note,
        long revision,
        Checks checks,
        List<Section> sections,
        String fixedValuesNote,
        List<StatutorySwitch> statutoryCategories,
        String statutoryHeading,
        List<PayStructureTexts.StatWords> statutoryText) {

    public PayStructureVersionView {
        sections = List.copyOf(sections);
        statutoryCategories = List.copyOf(statutoryCategories);
        statutoryText = List.copyOf(statutoryText);
    }

    /** What the rule checker says about a draft (design §6.1), split by severity, each list in the checker's order. */
    public record Checks(List<RuleProblem> blocks, List<RuleProblem> warnings) {

        public Checks {
            blocks = List.copyOf(blocks);
            warnings = List.copyOf(warnings);
        }

        /** Splits one checker result. */
        public static Checks of(List<RuleProblem> problems) {
            return new Checks(problems.stream().filter(RuleProblem::isBlock).toList(),
                    problems.stream().filter(p -> !p.isBlock()).toList());
        }
    }

    /**
     * One section.
     *
     * @param title  {@code 1) Pay Rate Breakup}, {@code 2) Benefits} or {@code 3) Extra Pay}
     * @param pctUse the 100% check (rules §3.4), on Pay Rate Breakup and Benefits only; {@code null} on Extra Pay
     */
    public record Section(PaySection code, String title, PctUse pctUse, List<ComponentRow> components) {

        public Section {
            components = List.copyOf(components);
        }
    }

    /**
     * One component of the version (design §8.3).
     *
     * @param unitText       the unit shown after the value, e.g. {@code (%)} or {@code (₹ per night shift)}; empty when
     *                       there is no method
     * @param baseComponents "Of which components?" in calculation order; a dangling id shows
     *                       {@code (missing component)}
     * @param event          what an Extra Pay item is paid for; {@code null} for the other sections
     * @param formulaText    the formula in words with the component's own value (rules §8.2)
     * @param limitsText     "Company can choose" (rules §8.3)
     * @param ruleShort      the built-in's one-line rule; {@code null} for a plain component
     * @param rowNote        the gap note of an allowance missing from a base that holds the balance, or {@code null}
     * @param canDelete      design D8 (drafts only; always {@code false} on an ACTIVE version)
     * @param draftChange    NEW / CHANGED against the latest ACTIVE version (drafts only), or {@code null}
     */
    public record ComponentRow(
            UUID componentId,
            ComponentKind kind,
            boolean builtIn,
            String name,
            String payslipName,
            boolean active,
            int displayOrder,
            CalculationMethod calculationMethod,
            String methodLabel,
            BigDecimal value,
            String unitText,
            boolean insidePayRate,
            BigDecimal companyMin,
            BigDecimal companyMax,
            boolean countsAsWages,
            List<UUID> statutoryCategoryIds,
            List<BaseRef> baseComponents,
            boolean applyBonusCeiling,
            PayEvent paidWhen,
            EventInfo event,
            StartsAfter startsAfterHours,
            String formulaText,
            String limitsText,
            String ruleShort,
            String rowNote,
            boolean canBeInactive,
            boolean canDelete,
            DraftChange draftChange) {

        public ComponentRow {
            statutoryCategoryIds = List.copyOf(statutoryCategoryIds);
            baseComponents = List.copyOf(baseComponents);
        }
    }

    /** One item of a base list. */
    public record BaseRef(UUID componentId, String name) {
    }

    /** An Extra Pay event: {@code NIGHT_SHIFT}, {@code Night shift}, {@code night shift}. */
    public record EventInfo(PayEvent code, String label, String unit) {

        public static EventInfo of(PayEvent event) {
            return event == null ? null : new EventInfo(event, event.label(), event.unit());
        }
    }

    /**
     * One statutory category of the switch row.
     *
     * @param enabled     switched on for this type in this version
     * @param activeInLaw active in the law today
     */
    public record StatutorySwitch(UUID statutoryCategoryId, String code, String name, boolean enabled,
                                  boolean activeInLaw) {
    }

    /** The draft's change marker against the latest ACTIVE version (the mockup's badges). */
    public enum DraftChange {
        /** The identity is not in the latest ACTIVE version. */
        NEW,
        /**
         * The identity is there, with different settings (the display order number aside), or it moved among the
         * components both versions have. Renumbering after an add or a delete is not a change.
         */
        CHANGED
    }
}
