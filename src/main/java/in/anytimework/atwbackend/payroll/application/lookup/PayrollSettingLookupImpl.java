package in.anytimework.atwbackend.payroll.application.lookup;

import in.anytimework.atwbackend.payroll.settings.application.PayrollSettingReader;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Optional;

@Service
@Transactional(readOnly = true)
class PayrollSettingLookupImpl implements PayrollSettingLookup {

    private final PayrollSettingReader reader;
    private final Clock clock;

    PayrollSettingLookupImpl(PayrollSettingReader reader, Clock clock) {
        this.reader = reader;
        this.clock = clock;
    }

    @Override
    public BigDecimal getNumber(PayrollSettingKey key, LocalDate asOf) {
        LocalDate date = dateOrToday(asOf);
        return orThrow(reader.number(key, date), key, date);
    }

    @Override
    public String getChoice(PayrollSettingKey key, LocalDate asOf) {
        LocalDate date = dateOrToday(asOf);
        return orThrow(reader.choice(key, date), key, date);
    }

    @Override
    public NightShiftWindow getNightShiftWindow(LocalDate asOf) {
        LocalDate date = dateOrToday(asOf);
        return orThrow(reader.nightShiftWindow(date), PayrollSettingKey.NIGHT_SHIFT_WINDOW, date);
    }

    /** {@code null} means today: {@code effective_from <= NULL} would match nothing, like "not set up". */
    private LocalDate dateOrToday(LocalDate asOf) {
        return asOf != null ? asOf : LocalDate.now(clock);
    }

    private static <T> T orThrow(Optional<T> value, PayrollSettingKey key, LocalDate date) {
        return value.orElseThrow(() -> new PayrollRateNotConfiguredException(
                "No value for the payroll setting " + key + " (" + key.label() + ") on " + date + "."));
    }
}
