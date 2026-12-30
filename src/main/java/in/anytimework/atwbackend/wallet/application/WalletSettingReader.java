package in.anytimework.atwbackend.wallet.application;

import in.anytimework.atwbackend.wallet.domain.WalletSetting;
import in.anytimework.atwbackend.wallet.domain.WalletSettingKey;
import in.anytimework.atwbackend.wallet.domain.WalletSettingRepository;
import in.anytimework.atwbackend.wallet.domain.WalletSettingStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Objects;

/**
 * Reads the wallet settings in force on a date for the withdrawal code (wallet v1, build spec D15, D16).
 *
 * <p>A setting with no value on that date is a server error, {@code WALLET_SETTING_NOT_CONFIGURED} (500): V99 seeds
 * every key from 01-Jan-2026 and a value in force can't be cancelled, so it only happens for a date before that or
 * when the data is broken. It is logged here, because {@code GlobalExceptionHandler} doesn't log application
 * exceptions.</p>
 *
 * <p>No transaction of its own: it runs inside the caller's (three indexed queries per call).</p>
 */
@Component
public class WalletSettingReader {

    private static final Logger log = LoggerFactory.getLogger(WalletSettingReader.class);

    private final WalletSettingRepository settings;

    public WalletSettingReader(WalletSettingRepository settings) {
        this.settings = settings;
    }

    /** The minimum, the free withdrawals per month and the charge in force on {@code date} (India time). */
    public WithdrawalRules rulesOn(LocalDate date) {
        Objects.requireNonNull(date, "date");
        BigDecimal minimumAmount = valueOn(WalletSettingKey.MIN_WITHDRAWAL_AMOUNT, date);
        BigDecimal freePerMonth = valueOn(WalletSettingKey.FREE_WITHDRAWALS_PER_MONTH, date);
        BigDecimal extraCharge = valueOn(WalletSettingKey.EXTRA_WITHDRAWAL_CHARGE, date);
        return new WithdrawalRules(date, minimumAmount, freePerMonth.intValueExact(), extraCharge);
    }

    /** The value of the live row in force on {@code date}; logs and throws when there is none. */
    private BigDecimal valueOn(WalletSettingKey key, LocalDate date) {
        return settings.findFirstBySettingKeyAndStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
                        key, WalletSettingStatus.ACTIVE, date)
                .map(WalletSetting::getSettingValue)
                .orElseThrow(() -> {
                    log.error("No value for the wallet setting {} ({}) on {}: no withdrawal can be quoted or requested "
                            + "for that date until a row is added", key, key.label(), date);
                    return WalletException.settingNotConfigured(key.label(), date);
                });
    }
}
