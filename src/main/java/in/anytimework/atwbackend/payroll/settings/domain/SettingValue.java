package in.anytimework.atwbackend.payroll.settings.domain;

import in.anytimework.atwbackend.payroll.application.lookup.NightShiftWindow;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;

/**
 * A Payroll Setting's value, typed by {@link SettingType}. {@code PayrollSettingValues} maps it to and from the
 * table's columns, the API's JSON and the screen's text.
 */
public sealed interface SettingValue {

    /** {@link SettingType#NUMBER}. */
    record NumberValue(BigDecimal number) implements SettingValue {
        public NumberValue {
            Objects.requireNonNull(number, "number");
        }
    }

    /** {@link SettingType#CHOICE}: one of the key's tokens, e.g. {@code BLOCK}. */
    record ChoiceValue(String token) implements SettingValue {
        public ChoiceValue {
            Objects.requireNonNull(token, "token");
        }
    }

    /** {@link SettingType#MONTH_DAYS}. */
    record MonthDaysValue(MonthDays monthDays) implements SettingValue {
        public MonthDaysValue {
            Objects.requireNonNull(monthDays, "monthDays");
        }
    }

    /** {@link SettingType#TIME_WINDOW}. */
    record TimeWindowValue(NightShiftWindow window) implements SettingValue {
        public TimeWindowValue {
            Objects.requireNonNull(window, "window");
        }
    }

    /** {@link SettingType#CANCELLATION_WINDOWS}: the first window has no hours. */
    record CancellationWindowsValue(List<CancellationWindow> windows) implements SettingValue {
        public CancellationWindowsValue {
            windows = List.copyOf(windows);
        }
    }
}
