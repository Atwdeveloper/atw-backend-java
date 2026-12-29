package in.anytimework.atwbackend.payroll.changenotice.application;

import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

import static in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey.AUTO_EXIT_ABSENCE_DAYS;
import static in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey.AUTO_REFILL_MIN_DAYS_REMAINING;
import static in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey.BILLING_DAY;
import static in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey.BONUS_BASE_CEILING;
import static in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey.BONUS_EL_PAYOUT_OTHER;
import static in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey.BONUS_EL_PAYOUT_SALARY;
import static in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey.CANCELLATION_PIECE_RATE_DAY_WAGE;
import static in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey.CANCELLATION_WINDOWS;
import static in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey.EARLIEST_CHECK_IN_HOURS;
import static in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey.FORGOTTEN_CHECKOUT_CUTOFF_HOURS;
import static in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey.GRACE_PERIOD_DEFAULT_MINUTES;
import static in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey.GRACE_PERIOD_MAX_MINUTES;
import static in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey.GRACE_PERIOD_MIN_MINUTES;
import static in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey.GROSS_PAY_CAP_ENFORCEMENT;
import static in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey.GST_PERCENT;
import static in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey.MAX_TOTAL_DEDUCTION_PERCENT;
import static in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey.MIN_WAGE_WALL;
import static in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey.MONTH_DAYS;
import static in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey.MONTH_END_NET_ROUNDING;
import static in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey.NIGHT_SHIFT_WINDOW;
import static in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey.NORMAL_WORKING_DAY_HOURS;
import static in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey.PIECE_RATE_MIN_WAGE_TOP_UP;
import static in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey.SALARY_MIN_WAGE_CHECK_DAYS;
import static in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey.STATUTORY_MIN_BONUS_PERCENT;
import static in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey.STATUTORY_MIN_EL_DAYS_SALARY;
import static in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey.STATUTORY_MIN_OVERTIME_MULTIPLIER;
import static in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey.TRIAL_MAX_DAYS_SALARY;
import static in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey.TRIAL_MAX_HOURS_OTHER;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pure unit tests for {@link SettingImpactScope} (payroll redesign step 2d): every Payroll Setting key reaches the
 * running vacancies the spec names, the eight keys used only for new Pay Structures, new vacancies or internal checks
 * reach none and email nobody, and the scope texts read as the preview shows them.
 */
class SettingImpactScopeTest {

    private static Map<SettingImpactScope, Set<PayrollSettingKey>> keysByScope() {
        Map<SettingImpactScope, Set<PayrollSettingKey>> byScope = new EnumMap<>(SettingImpactScope.class);
        for (PayrollSettingKey key : PayrollSettingKey.values()) {
            byScope.computeIfAbsent(SettingImpactScope.of(key), s -> EnumSet.noneOf(PayrollSettingKey.class)).add(key);
        }
        return byScope;
    }

    @Test
    void everyKey_hasExactlyTheScopeTheSpecNames() {
        Map<SettingImpactScope, Set<PayrollSettingKey>> byScope = keysByScope();

        assertThat(byScope.get(SettingImpactScope.ALL)).containsExactlyInAnyOrder(NORMAL_WORKING_DAY_HOURS,
                BONUS_BASE_CEILING, MAX_TOTAL_DEDUCTION_PERCENT, MIN_WAGE_WALL, CANCELLATION_WINDOWS,
                GRACE_PERIOD_DEFAULT_MINUTES, GRACE_PERIOD_MIN_MINUTES, GRACE_PERIOD_MAX_MINUTES,
                EARLIEST_CHECK_IN_HOURS, FORGOTTEN_CHECKOUT_CUTOFF_HOURS, AUTO_EXIT_ABSENCE_DAYS, GST_PERCENT,
                BILLING_DAY, MONTH_END_NET_ROUNDING);
        assertThat(byScope.get(SettingImpactScope.SALARY)).containsExactlyInAnyOrder(MONTH_DAYS,
                BONUS_EL_PAYOUT_SALARY);
        assertThat(byScope.get(SettingImpactScope.NON_SALARY)).containsExactly(BONUS_EL_PAYOUT_OTHER);
        assertThat(byScope.get(SettingImpactScope.PIECE_RATE)).containsExactlyInAnyOrder(PIECE_RATE_MIN_WAGE_TOP_UP,
                CANCELLATION_PIECE_RATE_DAY_WAGE);
        assertThat(byScope.get(SettingImpactScope.NIGHT_OVERLAP)).containsExactly(NIGHT_SHIFT_WINDOW);
        int mapped = byScope.values().stream().mapToInt(Set::size).sum();
        assertThat(mapped).as("every key counted once").isEqualTo(PayrollSettingKey.values().length);
    }

    @Test
    void exactlyTheEightKeysUsedOnlyForNewThingsOrChecks_reachNoRunningVacancy_andEmailNobody() {
        Set<PayrollSettingKey> none = keysByScope().get(SettingImpactScope.NONE);

        assertThat(none).containsExactlyInAnyOrder(STATUTORY_MIN_BONUS_PERCENT, STATUTORY_MIN_OVERTIME_MULTIPLIER,
                STATUTORY_MIN_EL_DAYS_SALARY, SALARY_MIN_WAGE_CHECK_DAYS, GROSS_PAY_CAP_ENFORCEMENT,
                AUTO_REFILL_MIN_DAYS_REMAINING, TRIAL_MAX_DAYS_SALARY, TRIAL_MAX_HOURS_OTHER);
        assertThat(none).allSatisfy(key -> assertThat(SettingImpactScope.of(key).notifiesCompanies()).isFalse());
    }

    @Test
    void everyOtherScope_emailsTheCompaniesItReaches() {
        assertThat(Arrays.stream(SettingImpactScope.values()).filter(SettingImpactScope::notifiesCompanies))
                .containsExactlyInAnyOrder(SettingImpactScope.ALL, SettingImpactScope.SALARY,
                        SettingImpactScope.NON_SALARY, SettingImpactScope.PIECE_RATE, SettingImpactScope.NIGHT_OVERLAP);
    }

    @Test
    void theScopeTexts_readAsThePreviewShowsThem() {
        assertThat(SettingImpactScope.scopeText(TRIAL_MAX_DAYS_SALARY)).isEqualTo("This setting is used only for new"
                + " Pay Structures, new vacancies or internal checks: no running vacancy changes, and no notice is"
                + " sent.");
        assertThat(SettingImpactScope.scopeText(MONTH_DAYS)).isEqualTo("Running Salary vacancies");
        assertThat(SettingImpactScope.scopeText(GST_PERCENT)).isEqualTo("Every running vacancy");
        assertThat(SettingImpactScope.scopeText(BONUS_BASE_CEILING)).isEqualTo("Every running vacancy (the bonus base"
                + " ceiling counts only where Statutory Bonus uses the government ceiling)");
        assertThat(PayrollSettingKey.values()).allSatisfy(key -> {
            assertThat(SettingImpactScope.scopeText(key)).as(key.name()).isNotBlank();
            assertThat(SettingImpactScope.of(key).caveat()).as(key.name()).isNotBlank();
        });
    }
}
