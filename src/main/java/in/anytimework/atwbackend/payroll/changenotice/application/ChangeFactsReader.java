package in.anytimework.atwbackend.payroll.changenotice.application;

import in.anytimework.atwbackend.masterdata.application.lookup.MinimumWageRateDetails;
import in.anytimework.atwbackend.masterdata.application.lookup.MinimumWageRateLookupService;
import in.anytimework.atwbackend.payroll.changenotice.domain.ChangeSourceKind;
import in.anytimework.atwbackend.payroll.festival.application.FestivalNoticeReader;
import in.anytimework.atwbackend.payroll.paystructure.application.VacancyPayChangeQueryService;
import in.anytimework.atwbackend.payroll.settings.application.PayrollSettingReader;
import in.anytimework.atwbackend.payroll.settings.application.PayrollSettingValues;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import in.anytimework.atwbackend.payroll.settings.domain.SettingValue;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryVersionReader;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryVersionView;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryVersionStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Reads what a payroll change notice says about a saved change (payroll redesign step 2d): its title, date, whether it
 * is a late government notice and still live, its reason (statutory and minimum wage changes only), the change in plain
 * lines, and the running vacancies it affects ({@link ChangeImpactService}, worked out now). Read-only, in one
 * transaction.
 *
 * <ul>
 *   <li>{@link ChangeSourceKind#STATUTORY_VERSION}: the version and its category ({@link StatutoryVersionReader}); live
 *       while ACTIVE; the changes against the live version it replaced; the vacancies whose Pay Structure and
 *       designation have the category switched on.</li>
 *   <li>{@link ChangeSourceKind#PAYROLL_SETTING}: the {@code payroll_setting} row ({@link PayrollSettingReader}); live
 *       while ACTIVE; one line "{label}: {before} → {after}", the value before being the one in force the day before its
 *       date; the vacancies its scope reaches ({@link SettingImpactScope}). No reason: a Payroll Settings change's
 *       reason is internal (kept for the audit trail), so it isn't sent to companies.</li>
 *   <li>{@link ChangeSourceKind#MINIMUM_WAGE_RATE}: the rate row ({@link MinimumWageRateLookupService#details}); live
 *       while active; one line "Minimum wage: ₹{before} → ₹{after} a day"; the vacancies of that state and skill
 *       category.</li>
 *   <li>{@link ChangeSourceKind#VACANCY_PAY_CHANGE} (payroll redesign step 2e): the {@code vacancy_pay_change} row, a
 *       Super Admin's move to a newer Pay Structure version or lock break
 *       ({@link VacancyPayChangeQueryService#noticeFacts}); live while SAVED (until cancelled before its date); a move
 *       says which version the vacancies move to and how the company values carry over, a lock break lists each value
 *       it changes; the vacancies it changed that still run on its date. Never a late notice (its date is always
 *       tomorrow or later). No reason: like a Payroll Settings change's, it is internal (kept with the change for the
 *       audit trail), so it isn't sent to companies.</li>
 * </ul>
 */
@Component
class ChangeFactsReader {

    /** The only line of a statutory version that changes nothing against the version it replaced. */
    static final String NO_STATUTORY_CHANGE = "No rate or rule changes: the same rules are saved again from this date.";

    private final StatutoryVersionReader statutoryVersions;
    private final PayrollSettingReader settings;
    private final MinimumWageRateLookupService minimumWages;
    private final VacancyPayChangeQueryService payChanges;
    private final ChangeImpactService impact;
    private final FestivalNoticeReader festivalNotices;

    ChangeFactsReader(StatutoryVersionReader statutoryVersions, PayrollSettingReader settings,
                      MinimumWageRateLookupService minimumWages, VacancyPayChangeQueryService payChanges,
                      ChangeImpactService impact, FestivalNoticeReader festivalNotices) {
        this.statutoryVersions = statutoryVersions;
        this.settings = settings;
        this.minimumWages = minimumWages;
        this.payChanges = payChanges;
        this.impact = impact;
        this.festivalNotices = festivalNotices;
    }

    /**
     * What a notice says about a saved change.
     *
     * @param kind          what was changed
     * @param effectiveFrom the date the change starts
     * @param lateNotice    whether it was saved as a late government notice (its date had already started); never for
     *                      a pay terms change
     * @param live          whether the change still stands (not cancelled or switched off)
     * @param reason        why it was made, as the email shows it: the saved reason of a statutory version or a
     *                      minimum wage rate (usually the government notification); {@code null} when none was given,
     *                      and always for a Payroll Settings change or a pay terms change (their reason is internal and
     *                      isn't sent)
     * @param changes       the change in plain lines (at least one)
     * @param affected      the running vacancies it affects, worked out now
     * @param ownCompanyId  the company whose own change it is (a festival, step 2f): told even when none of its
     *                      vacancies is affected, and the only company told; {@code null} for every other kind
     * @param notifiesCompanies whether companies are told about it at all: false only for a Payroll Settings key
     *                      whose scope is {@link SettingImpactScope#NONE} (the save publishes no event for one; this
     *                      guards an event that arrives anyway)
     */
    record ChangeFacts(ChangeSourceKind kind, UUID sourceId, String title, LocalDate effectiveFrom, boolean lateNotice,
                       boolean live, String reason, List<String> changes, AffectedVacancies affected,
                       boolean notifiesCompanies, UUID ownCompanyId) {

        ChangeFacts(ChangeSourceKind kind, UUID sourceId, String title, LocalDate effectiveFrom, boolean lateNotice,
                    boolean live, String reason, List<String> changes, AffectedVacancies affected,
                    boolean notifiesCompanies) {
            this(kind, sourceId, title, effectiveFrom, lateNotice, live, reason, changes, affected, notifiesCompanies,
                    null);
        }

        ChangeFacts {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(sourceId, "sourceId");
            Objects.requireNonNull(title, "title");
            Objects.requireNonNull(effectiveFrom, "effectiveFrom");
            changes = List.copyOf(changes);
            Objects.requireNonNull(affected, "affected");
        }
    }

    /**
     * What a notice says about the change; empty when the changed row no longer exists (deleted). A cancelled pay terms
     * change keeps its row (status CANCELLED), so it is still read, as not live.
     *
     * @param kind     what was changed
     * @param sourceId the changed row: a statutory category version, a {@code payroll_setting} row, a
     *                 {@code minimum_wage_rate} row or a {@code vacancy_pay_change} row
     */
    @Transactional(readOnly = true)
    public Optional<ChangeFacts> read(ChangeSourceKind kind, UUID sourceId) {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(sourceId, "sourceId");
        return switch (kind) {
            case STATUTORY_VERSION -> statutory(sourceId);
            case PAYROLL_SETTING -> setting(sourceId);
            case MINIMUM_WAGE_RATE -> minimumWage(sourceId);
            case VACANCY_PAY_CHANGE -> vacancyPayChange(sourceId);
            case FESTIVAL -> festival(sourceId);
        };
    }

    private Optional<ChangeFacts> statutory(UUID versionId) {
        return statutoryVersions.versionChange(versionId).map(change -> {
            StatutoryVersionReader.LateNotice found = change.version();
            StatutoryVersionView version = found.version();
            List<String> changes = change.changes().isEmpty() ? List.of(NO_STATUTORY_CHANGE) : change.changes();
            return new ChangeFacts(ChangeSourceKind.STATUTORY_VERSION, versionId,
                    "Statutory change: " + found.categoryName(), version.effectiveFrom(), version.lateNotice(),
                    version.status() == StatutoryVersionStatus.ACTIVE, version.reason(), changes,
                    impact.statutoryCategory(found.categoryId(), version.effectiveFrom()), true);
        });
    }

    private Optional<ChangeFacts> setting(UUID settingId) {
        return settings.row(settingId).map(row -> {
            PayrollSettingKey key = row.getSettingKey();
            SettingValue after = settings.value(row).orElse(null);
            SettingValue before = settings.valueOn(key, row.getEffectiveFrom().minusDays(1)).orElse(null);
            String line = key.label() + ": " + PayrollSettingValues.display(key, before) + " → "
                    + PayrollSettingValues.display(key, after);
            // No reason: the row's reason is internal (kept for the audit trail) and isn't sent to companies.
            return new ChangeFacts(ChangeSourceKind.PAYROLL_SETTING, settingId, "Payroll setting change: " + key.label(),
                    row.getEffectiveFrom(), false, row.isLive(), null, List.of(line),
                    impact.setting(key, before, after, row.getEffectiveFrom()),
                    SettingImpactScope.of(key).notifiesCompanies());
        });
    }

    private Optional<ChangeFacts> minimumWage(UUID rateId) {
        return minimumWages.details(rateId).map(rate -> new ChangeFacts(ChangeSourceKind.MINIMUM_WAGE_RATE, rateId,
                "Minimum wage change: " + rate.stateName() + " · " + rate.skillCategoryName(), rate.effectiveFrom(),
                rate.lateNotice(), rate.active(), rate.reason(), List.of(minimumWageLine(rate)),
                impact.minimumWage(rate.stateId(), rate.skillCategoryId(), rate.effectiveFrom()), true));
    }

    /**
     * A Super Admin's pay terms change (step 2e). Never a late notice: its date is always tomorrow or later. The
     * vacancies come from the change's own details, so a cancelled change (its periods deleted) still names them.
     */
    private Optional<ChangeFacts> vacancyPayChange(UUID changeId) {
        // No reason: the change's reason is internal (kept with the change for the audit trail), like a Payroll
        // Settings change's, so it isn't sent to companies.
        return payChanges.noticeFacts(changeId).map(facts -> new ChangeFacts(ChangeSourceKind.VACANCY_PAY_CHANGE,
                changeId, facts.title(), facts.effectiveFrom(), false, facts.live(), null, facts.lines(),
                impact.vacancyPayChange(facts.vacancyIds(), facts.effectiveFrom()), true));
    }

    /**
     * A company festival's add, change or delete (step 2f): the words saved with the change, dated on the festival's
     * date (after a change). Never late, always live (the change happened), no reason; told to the festival's company
     * only, with the running vacancies the festival covers on that date.
     */
    private Optional<ChangeFacts> festival(UUID changeId) {
        return festivalNotices.facts(changeId).map(f -> new ChangeFacts(ChangeSourceKind.FESTIVAL, changeId, f.title(),
                f.date(), false, true, null, f.lines(), impact.festival(f.companyId(), f.date(), f.shape()::covers),
                true, f.companyId()));
    }

    /** "Minimum wage: ₹350.00 → ₹375.00 a day"; "none" before when no rate was in force. */
    static String minimumWageLine(MinimumWageRateDetails rate) {
        String before = rate.rateBefore() == null ? "none" : ChangeNoticeEmail.money(rate.rateBefore());
        return "Minimum wage: " + before + " → " + ChangeNoticeEmail.money(rate.minDailyRate()) + " a day";
    }
}
