package in.anytimework.atwbackend.wallet.application;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.Objects;

/**
 * The wallet settings in force on one date (wallet v1, build spec D15, D16), read once per quote or request with
 * {@link WalletSettingReader#rulesOn}. Money is rupees with 2 decimals.
 *
 * @param date          the date (India time) the values are in force on
 * @param minimumAmount Minimum withdrawal: the smallest amount one withdrawal can be
 * @param freePerMonth  Free withdrawals per month: how many withdrawals in a calendar month have no charge
 * @param extraCharge   Charge per extra withdrawal: taken out of each withdrawal after the free ones
 */
public record WithdrawalRules(LocalDate date, BigDecimal minimumAmount, int freePerMonth, BigDecimal extraCharge) {

    public WithdrawalRules {
        Objects.requireNonNull(date, "date");
        minimumAmount = Objects.requireNonNull(minimumAmount, "minimumAmount").setScale(2, RoundingMode.UNNECESSARY);
        extraCharge = Objects.requireNonNull(extraCharge, "extraCharge").setScale(2, RoundingMode.UNNECESSARY);
        if (freePerMonth < 0) {
            throw new IllegalArgumentException("freePerMonth must be 0 or more, not " + freePerMonth);
        }
    }
}
