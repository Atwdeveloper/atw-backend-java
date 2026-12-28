package in.anytimework.atwbackend.payroll.settings.application;

import in.anytimework.atwbackend.payroll.application.lookup.NightShiftWindow;
import in.anytimework.atwbackend.payroll.settings.domain.CancellationWindow;
import in.anytimework.atwbackend.payroll.settings.domain.MonthDays;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSetting;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingRepository;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingStatus;
import in.anytimework.atwbackend.payroll.settings.domain.SettingValue;
import in.anytimework.atwbackend.payroll.settings.domain.SettingValue.CancellationWindowsValue;
import in.anytimework.atwbackend.payroll.settings.domain.SettingValue.ChoiceValue;
import in.anytimework.atwbackend.payroll.settings.domain.SettingValue.MonthDaysValue;
import in.anytimework.atwbackend.payroll.settings.domain.SettingValue.NumberValue;
import in.anytimework.atwbackend.payroll.settings.domain.SettingValue.TimeWindowValue;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Reads Payroll Settings as of a date for payroll's own code (plan §4.4, design D3 of step 1b). It never throws for a
 * missing value: it returns {@code Optional}, so a caller inside a transaction can report "No value for … on …"
 * instead of ending in a rollback-only 500 (commit 0309b4b). Other modules use
 * {@code payroll.application.lookup.PayrollSettingLookup}, which throws.
 *
 * <p>No transaction of its own: it runs inside the caller's (one indexed query per call).</p>
 */
@Component
public class PayrollSettingReader {

    private final PayrollSettingRepository settings;
    private final PayrollSettingValues values;

    public PayrollSettingReader(PayrollSettingRepository settings, PayrollSettingValues values) {
        this.settings = settings;
        this.values = values;
    }

    /** The live row in force on {@code date}, if any. */
    public Optional<PayrollSetting> rowOn(PayrollSettingKey key, LocalDate date) {
        return settings.findFirstBySettingKeyAndStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
                Objects.requireNonNull(key, "key"), PayrollSettingStatus.ACTIVE, Objects.requireNonNull(date, "date"));
    }

    /** The nearest live row scheduled after {@code date}, if any. */
    public Optional<PayrollSetting> nextAfter(PayrollSettingKey key, LocalDate date) {
        return settings.findBySettingKeyAndStatusAndEffectiveFromGreaterThanOrderByEffectiveFromAsc(
                key, PayrollSettingStatus.ACTIVE, date).stream().findFirst();
    }

    /** The typed value in force on {@code date}, if any. */
    public Optional<SettingValue> valueOn(PayrollSettingKey key, LocalDate date) {
        return rowOn(key, date).flatMap(values::decode);
    }

    /**
     * One row by its id, whatever its status (payroll's change notices read the row they tell about, step 2d); empty
     * when no row has this id.
     */
    public Optional<PayrollSetting> row(UUID id) {
        return settings.findById(Objects.requireNonNull(id, "id"));
    }

    /** A row's typed value; empty when the row's columns don't fit its key's type (logged as a data bug). */
    public Optional<SettingValue> value(PayrollSetting row) {
        return values.decode(Objects.requireNonNull(row, "row"));
    }

    public Optional<BigDecimal> number(PayrollSettingKey key, LocalDate date) {
        return valueOn(key, date).filter(NumberValue.class::isInstance).map(v -> ((NumberValue) v).number());
    }

    /** A choice setting's token, e.g. {@code ON}. */
    public Optional<String> choice(PayrollSettingKey key, LocalDate date) {
        return valueOn(key, date).filter(ChoiceValue.class::isInstance).map(v -> ((ChoiceValue) v).token());
    }

    public Optional<MonthDays> monthDays(LocalDate date) {
        return valueOn(PayrollSettingKey.MONTH_DAYS, date).filter(MonthDaysValue.class::isInstance)
                .map(v -> ((MonthDaysValue) v).monthDays());
    }

    public Optional<NightShiftWindow> nightShiftWindow(LocalDate date) {
        return valueOn(PayrollSettingKey.NIGHT_SHIFT_WINDOW, date).filter(TimeWindowValue.class::isInstance)
                .map(v -> ((TimeWindowValue) v).window());
    }

    public Optional<List<CancellationWindow>> cancellationWindows(LocalDate date) {
        return valueOn(PayrollSettingKey.CANCELLATION_WINDOWS, date).filter(CancellationWindowsValue.class::isInstance)
                .map(v -> ((CancellationWindowsValue) v).windows());
    }
}
