package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.payroll.engine.StatutoryLaw;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureSpec;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryCategoryView;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryRowView;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryService;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryVersionView;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Turns the statutory module's views (step 1a) into what the Pay Structure code needs: the engine's
 * {@link StatutoryLaw} for Try it (design §8.4 step 3), and the categories the "Statutory in words" card prints.
 *
 * <p>The law is read as of a date through {@link StatutoryService#listCategories}, the statutory module's public read
 * (same Modulith module, so no boundary issue). A category with no version in force on that date counts as inactive
 * in law; "enabled here" always comes from the version's own switch row.</p>
 */
@Component
public class StatutoryLawMapper {

    private final StatutoryService statutoryService;

    public StatutoryLawMapper(StatutoryService statutoryService) {
        this.statutoryService = statutoryService;
    }

    /** The law in force on {@code asOf}, with each category's switch taken from {@code spec}. */
    public StatutoryLaw lawFor(PayStructureSpec spec, LocalDate asOf) {
        return toLaw(spec, statutoryService.listCategories(Objects.requireNonNull(asOf, "asOf")));
    }

    /**
     * The engine law from categories already read. Every row is kept, inactive ones too (the engine skips them), so
     * the engine sees the version exactly as the statutory module stored it.
     */
    public static StatutoryLaw toLaw(PayStructureSpec spec, List<StatutoryCategoryView> categories) {
        Objects.requireNonNull(spec, "spec");
        List<StatutoryLaw.Category> mapped = new ArrayList<>(categories.size());
        for (StatutoryCategoryView c : categories) {
            boolean enabledHere = spec.switchedOn(c.id());
            StatutoryVersionView v = c.inForce();
            if (v == null) {
                mapped.add(StatutoryLaw.Category.notInForce(c.id(), c.code(), c.name(), enabledHere));
                continue;
            }
            List<StatutoryLaw.Row> rows = v.rows().stream()
                    .map(r -> new StatutoryLaw.Row(r.componentId(), r.name(), r.paidBy(), r.active(), r.ratePercent(),
                            r.wageCeiling(), r.stopAtAge(), r.moveToComponentId()))
                    .toList();
            mapped.add(new StatutoryLaw.Category(c.id(), c.code(), c.name(), v.categoryActive(), enabledHere,
                    v.applyFiftyPercentRule(), v.eligibilityRule(), v.eligibilityPeriod(), rows));
        }
        return new StatutoryLaw(mapped);
    }

    /**
     * The categories as the "Statutory in words" card needs them ({@link PayStructureTexts#statWords}), in the list's
     * order (the statutory tab order).
     */
    public static List<PayStructureTexts.StatCategory> toStatCategories(List<StatutoryCategoryView> categories) {
        List<PayStructureTexts.StatCategory> out = new ArrayList<>(categories.size());
        for (StatutoryCategoryView c : categories) {
            StatutoryVersionView v = c.inForce();
            boolean activeInLaw = v != null && v.categoryActive();
            List<PayStructureTexts.StatRow> rows = v == null ? List.of() : v.rows().stream()
                    .map(StatutoryLawMapper::toStatRow)
                    .toList();
            out.add(new PayStructureTexts.StatCategory(c.id(), c.name(), activeInLaw,
                    v != null && v.applyFiftyPercentRule(), rows));
        }
        return List.copyOf(out);
    }

    /** {@code Worker} / {@code Company}: how the words card prints who pays a row. */
    public static String paidByLabel(PaidBy paidBy) {
        return switch (paidBy) {
            case WORKER -> "Worker";
            case COMPANY -> "Company";
        };
    }

    private static PayStructureTexts.StatRow toStatRow(StatutoryRowView r) {
        return new PayStructureTexts.StatRow(r.name(), r.ratePercent(), paidByLabel(r.paidBy()), r.wageCeiling(),
                r.stopAtAge(), r.moveToName(), r.active());
    }
}
