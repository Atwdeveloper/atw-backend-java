package in.anytimework.atwbackend.wallet.domain;

import in.anytimework.atwbackend.wallet.application.WalletBalance;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Keeps the wallet's native SQL status lists in step with {@link WithdrawalStatus} (plan §18 BC-9: the balance is
 * worked out in one place). A new status, or a status that changes whether it counts against the balance, fails here
 * until the SQL lists say the same.
 */
class WalletWithdrawalRepositoryTest {

    @Test
    void outgoingSqlList_isExactlyTheStatusesThatCountAgainstTheBalance() {
        assertThat(names(WalletWithdrawalRepository.OUTGOING_STATUSES_SQL))
                .isEqualTo(statuses(true, null));
    }

    @Test
    void onTheWaySqlList_isExactlyTheOpenStatuses() {
        assertThat(names(WalletWithdrawalRepository.ON_THE_WAY_STATUSES_SQL))
                .isEqualTo(statuses(null, true))
                .isEqualTo(WithdrawalStatus.openStatuses());
    }

    @Test
    void withdrawnSqlList_isTheOutgoingStatusesThatAreNoLongerOpen() {
        assertThat(names(WalletWithdrawalRepository.WITHDRAWN_STATUSES_SQL))
                .isEqualTo(statuses(true, false))
                .containsExactly(WithdrawalStatus.PAID);
    }

    @Test
    void available_isReleasedMinusOutgoing_andMayGoBelowZero() {
        assertThat(WalletBalance.available(new BigDecimal("1000.00"), new BigDecimal("250.50")))
                .isEqualByComparingTo("749.50");
        assertThat(WalletBalance.available(new BigDecimal("100.00"), new BigDecimal("300.00")))
                .isEqualByComparingTo("-200.00");
    }

    /** The statuses named in a native list such as {@code 'REQUESTED', 'PROCESSING'}. */
    private static Set<WithdrawalStatus> names(String sqlList) {
        return Arrays.stream(sqlList.split(","))
                .map(String::strip)
                .peek(quoted -> assertThat(quoted).startsWith("'").endsWith("'"))
                .map(quoted -> WithdrawalStatus.valueOf(quoted.substring(1, quoted.length() - 1)))
                .collect(Collectors.toSet());
    }

    /** The statuses with the given flags; {@code null} means either. */
    private static Set<WithdrawalStatus> statuses(Boolean countsAgainstBalance, Boolean open) {
        return Arrays.stream(WithdrawalStatus.values())
                .filter(s -> countsAgainstBalance == null || s.countsAgainstBalance() == countsAgainstBalance)
                .filter(s -> open == null || s.isOpen() == open)
                .collect(Collectors.toSet());
    }
}
