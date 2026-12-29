package in.anytimework.atwbackend.wallet.application;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * What a withdrawal of {@code amount} would cost right now, shown before the admin confirms it
 * ({@code WithdrawalService.quote}). The request runs the same checks and freezes the same figures on the row, unless
 * something changes in between (another withdrawal, a cancel, a new month or a setting that starts today). Every
 * amount has 2 decimals.
 *
 * @param amount         what would leave Available, the charge included
 * @param chargeAmount   the charge inside {@code amount}; 0.00 while free withdrawals are left
 * @param bankAmount     what the bank would send: {@code amount − chargeAmount}
 * @param available      what can be withdrawn now
 * @param availableAfter {@code available − amount}
 * @param monthSequence  which withdrawal of this India month it would be, from 1
 * @param freePerMonth   the free withdrawals a month allows
 * @param freeLeft       the free withdrawals left this month before this one
 * @param chargeApplies  whether this withdrawal would pay a charge
 * @param minimumAmount  the smallest amount a withdrawal may be
 */
public record WithdrawalQuoteView(UUID workerId, BigDecimal amount, BigDecimal chargeAmount, BigDecimal bankAmount,
                                  BigDecimal available, BigDecimal availableAfter, int monthSequence, int freePerMonth,
                                  int freeLeft, boolean chargeApplies, BigDecimal minimumAmount) {
}
