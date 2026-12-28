package in.anytimework.atwbackend.payroll.domain;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The two-step close a {@link PayrollMonthClose} keeps by itself: OPEN → EARNINGS_CLOSED (released) → FULLY_CLOSED,
 * each step recording when and by whom (empty = the system), and a step out of order refused without changing
 * anything. Pure Java: no Spring, no database.
 */
class PayrollMonthCloseTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID ADMIN = UUID.randomUUID();
    private static final YearMonth NOVEMBER = YearMonth.of(2026, 11);
    private static final Instant RELEASED_AT = Instant.parse("2026-12-01T20:00:00Z");
    private static final Instant CLOSED_AT = Instant.parse("2026-12-03T10:00:00Z");

    @Test
    void aNewMonthIsOpen_withNoStepTaken() {
        PayrollMonthClose close = new PayrollMonthClose(COMPANY, NOVEMBER);

        assertThat(close.getCompanyId()).isEqualTo(COMPANY);
        assertThat(close.getPeriodMonth()).isEqualTo(LocalDate.of(2026, 11, 1));
        assertThat(close.getYearMonth()).isEqualTo(NOVEMBER);
        assertThat(close.getState()).isEqualTo(PayrollMonthCloseState.OPEN);
        assertThat(close.getEarningsClosedAt()).isNull();
        assertThat(close.getEarningsClosedByAdminId()).isNull();
        assertThat(close.getFullyClosedAt()).isNull();
        assertThat(close.getFullyClosedByAdminId()).isNull();
    }

    @Test
    void closeEarnings_releasesTheMonth_andRecordsWhoDidIt() {
        PayrollMonthClose close = new PayrollMonthClose(COMPANY, NOVEMBER);

        close.closeEarnings(RELEASED_AT, ADMIN);

        assertThat(close.getState()).isEqualTo(PayrollMonthCloseState.EARNINGS_CLOSED);
        assertThat(close.getEarningsClosedAt()).isEqualTo(RELEASED_AT);
        assertThat(close.getEarningsClosedByAdminId()).isEqualTo(ADMIN);
        assertThat(close.getFullyClosedAt()).isNull();
        assertThat(close.getFullyClosedByAdminId()).isNull();
    }

    @Test
    void closeEarnings_byTheSystem_recordsNoAdmin() {
        PayrollMonthClose close = new PayrollMonthClose(COMPANY, NOVEMBER);

        close.closeEarnings(RELEASED_AT, null);

        assertThat(close.getState()).isEqualTo(PayrollMonthCloseState.EARNINGS_CLOSED);
        assertThat(close.getEarningsClosedAt()).isEqualTo(RELEASED_AT);
        assertThat(close.getEarningsClosedByAdminId()).isNull();
    }

    @Test
    void closeFully_afterTheRelease_recordsWhoDidIt_andKeepsTheRelease() {
        UUID releasedBy = UUID.randomUUID();
        PayrollMonthClose close = new PayrollMonthClose(COMPANY, NOVEMBER);
        close.closeEarnings(RELEASED_AT, releasedBy);

        close.closeFully(CLOSED_AT, ADMIN);

        assertThat(close.getState()).isEqualTo(PayrollMonthCloseState.FULLY_CLOSED);
        assertThat(close.getFullyClosedAt()).isEqualTo(CLOSED_AT);
        assertThat(close.getFullyClosedByAdminId()).isEqualTo(ADMIN);
        assertThat(close.getEarningsClosedAt()).isEqualTo(RELEASED_AT);
        assertThat(close.getEarningsClosedByAdminId()).isEqualTo(releasedBy);
    }

    @Test
    void releasingTwice_isRefused_andKeepsTheFirstRelease() {
        PayrollMonthClose close = new PayrollMonthClose(COMPANY, NOVEMBER);
        close.closeEarnings(RELEASED_AT, null);

        assertThatThrownBy(() -> close.closeEarnings(CLOSED_AT, ADMIN)).isInstanceOf(IllegalStateException.class)
                .hasMessage("Cannot close earnings - this month is not OPEN (current state: EARNINGS_CLOSED).");
        assertThat(close.getEarningsClosedAt()).isEqualTo(RELEASED_AT);
        assertThat(close.getEarningsClosedByAdminId()).isNull();
    }

    @Test
    void closingFullyBeforeTheRelease_orTwice_isRefused() {
        PayrollMonthClose open = new PayrollMonthClose(COMPANY, NOVEMBER);
        PayrollMonthClose closed = new PayrollMonthClose(COMPANY, NOVEMBER);
        closed.closeEarnings(RELEASED_AT, null);
        closed.closeFully(CLOSED_AT, ADMIN);

        assertThatThrownBy(() -> open.closeFully(CLOSED_AT, ADMIN)).isInstanceOf(IllegalStateException.class)
                .hasMessage("Cannot fully close - earnings are not yet closed for this month (current state: OPEN).");
        assertThatThrownBy(() -> closed.closeFully(CLOSED_AT, UUID.randomUUID()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Cannot fully close - earnings are not yet closed for this month "
                        + "(current state: FULLY_CLOSED).");
        assertThat(open.getState()).isEqualTo(PayrollMonthCloseState.OPEN);
        assertThat(open.getFullyClosedByAdminId()).isNull();
        assertThat(closed.getFullyClosedByAdminId()).isEqualTo(ADMIN);
    }
}
