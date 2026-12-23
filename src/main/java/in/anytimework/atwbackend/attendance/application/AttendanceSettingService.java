package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.attendance.domain.AttendanceSetting;
import in.anytimework.atwbackend.attendance.domain.AttendanceSettingRepository;
import in.anytimework.atwbackend.company.application.lookup.CompanyLookupService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollSettingLookup;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import in.anytimework.atwbackend.attendance.domain.ApprovalMode;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

/**
 * One company's check-in grace window and per-condition approval-routing mode - read (with a
 * platform-default fallback) and Super-Admin-only update (authorization itself is the controller's job,
 * same "never checked in the service layer" convention as every other service in this codebase).
 *
 * <p>See {@link AttendanceSetting}'s own class Javadoc for why this table is a LIGHTER effective-dated
 * shape than {@code payroll.settings.domain.PayrollSetting} - no {@code ACTIVE}/{@code INACTIVE}
 * status, because the only mutation path here ({@link #update}) always schedules a change for TOMORROW,
 * never an arbitrary backdated correction.</p>
 */
@Service
public class AttendanceSettingService {

    /** Overtime waits for approval unless a company chose Auto (plan §18 AJ-11). */
    static final ApprovalMode DEFAULT_OVERTIME_MODE = ApprovalMode.MANUAL;

    private final AttendanceSettingRepository settings;
    private final CompanyLookupService companyLookup;
    private final PayrollSettingLookup payrollSettingLookup;
    private final Clock clock;

    public AttendanceSettingService(AttendanceSettingRepository settings, CompanyLookupService companyLookup,
                                    PayrollSettingLookup payrollSettingLookup, Clock clock) {
        this.settings = settings;
        this.companyLookup = companyLookup;
        this.payrollSettingLookup = payrollSettingLookup;
        this.clock = clock;
    }

    /** Convenience overload resolving "as of today" - see {@link #getEffective(UUID, LocalDate)}. */
    @Transactional(readOnly = true)
    public AttendanceSettingView getEffective(UUID companyId) {
        return getEffective(companyId, LocalDate.now(clock));
    }

    /**
     * The setting in force for this company as of {@code asOf} - its own customized row if one is
     * effective by then, else the platform-wide default ({@code PayrollSettingKey.GRACE_PERIOD_DEFAULT_MINUTES},
     * {@link ApprovalMode#MANUAL} for overtime - plan §18 AJ-11, your decision against the spec's "auto by default" -
     * and {@link ApprovalMode#AUTO} for late arrival, week-off work and normal days). Never throws for an unknown {@code companyId} on this read path - callers that
     * need to validate the company itself exists do so separately (see {@link #update}).
     */
    @Transactional(readOnly = true)
    public AttendanceSettingView getEffective(UUID companyId, LocalDate asOf) {
        Optional<AttendanceSetting> row = settings.findFirstByCompanyIdAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(companyId, asOf);
        if (row.isPresent()) {
            return toView(row.get(), true);
        }
        int defaultGrace = payrollSettingLookup.getNumber(PayrollSettingKey.GRACE_PERIOD_DEFAULT_MINUTES, asOf).intValue();
        return new AttendanceSettingView(companyId, defaultGrace, ApprovalMode.AUTO, DEFAULT_OVERTIME_MODE, ApprovalMode.AUTO,
                ApprovalMode.AUTO, null, false);
    }

    /**
     * Schedules a new grace/approval-mode configuration for this company - ALWAYS effective from tomorrow
     * (relative to the clock), never today and never an arbitrary admin-chosen date: the governing spec's
     * own "effective from the next day only" rule, applied uniformly even for a company's very first-ever
     * customization (no special case for "nothing existed before this") - the simplest rule that is
     * trivially correct and easy to reason about, at the acceptable cost of a company's first customization
     * also waiting until tomorrow to take effect.
     *
     * <p>If this company already has a row scheduled for that exact same tomorrow (e.g. the admin changed
     * their mind twice in the same day, before tomorrow arrived), this EDITS that row in place rather than
     * inserting a second one - both attempts would otherwise collide on
     * {@code uq_attendance_setting_company_effective} (same (company, effective_from) pair), and
     * "whichever was saved last wins" is the natural, expected behavior for a still-pending, not-yet-live
     * change.</p>
     *
     * <p>{@code normalDayApprovalMode} (plan §18 AJ-12) may be left out: the mode in force for this company tomorrow is
     * kept (Auto for a company that never chose one), so a caller that doesn't know the field yet changes nothing.</p>
     *
     * @throws ValidationException if {@code companyId} does not exist, or {@code graceMinutes} falls
     *         outside the admin-configured platform-wide allowed range
     */
    @Transactional
    public AttendanceSettingView update(UUID companyId, UpdateAttendanceSettingCommand command) {
        if (!companyLookup.exists(companyId)) {
            throw new ValidationException("Unknown company.");
        }
        LocalDate today = LocalDate.now(clock);
        BigDecimal min = payrollSettingLookup.getNumber(PayrollSettingKey.GRACE_PERIOD_MIN_MINUTES, today);
        BigDecimal max = payrollSettingLookup.getNumber(PayrollSettingKey.GRACE_PERIOD_MAX_MINUTES, today);
        BigDecimal requested = BigDecimal.valueOf(command.graceMinutes());
        if (requested.compareTo(min) < 0 || requested.compareTo(max) > 0) {
            throw new ValidationException("graceMinutes must be between " + min + " and " + max + " minutes (platform-configured range).");
        }

        LocalDate effectiveFrom = today.plusDays(1);
        ApprovalMode normalDayMode = command.normalDayApprovalMode() != null ? command.normalDayApprovalMode()
                : getEffective(companyId, effectiveFrom).normalDayApprovalMode();
        AttendanceSetting setting = settings.findByCompanyIdAndEffectiveFrom(companyId, effectiveFrom)
                .orElse(null);
        if (setting != null) {
            setting.applyScheduledChange(command.graceMinutes(), command.lateArrivalApprovalMode(),
                    command.overtimeApprovalMode(), command.weekOffWorkApprovalMode(), normalDayMode);
        } else {
            setting = new AttendanceSetting(companyId, command.graceMinutes(), command.lateArrivalApprovalMode(),
                    command.overtimeApprovalMode(), command.weekOffWorkApprovalMode(), normalDayMode, effectiveFrom);
        }
        setting = settings.save(setting);
        return toView(setting, true);
    }

    private static AttendanceSettingView toView(AttendanceSetting setting, boolean companyOverride) {
        return new AttendanceSettingView(setting.getCompanyId(), setting.getGraceMinutes(), setting.getLateArrivalApprovalMode(),
                setting.getOvertimeApprovalMode(), setting.getWeekOffWorkApprovalMode(), setting.getNormalDayApprovalMode(),
                setting.getEffectiveFrom(), companyOverride);
    }
}
