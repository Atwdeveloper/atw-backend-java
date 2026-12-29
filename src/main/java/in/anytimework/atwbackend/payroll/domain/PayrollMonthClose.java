package in.anytimework.atwbackend.payroll.domain;

import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;

import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.UUID;

/**
 * One company's one calendar month's own position in the Sec 9.2 two-step close - see
 * {@link PayrollMonthCloseState}'s own Javadoc for the three states and what each means. {@code
 * periodMonth} stores the month's FIRST DAY ({@code java.time.YearMonth} has no direct JPA mapping in this
 * codebase, so a plain {@code DATE} pinned to day 1 - see {@code chk_payroll_month_close_period_is_month_start}
 * - is the simplest faithful representation; {@link #getYearMonth()} is the real accessor callers use).
 *
 * <p>Each step records when it happened and who did it (plan §18 AR-7): the admin's id, or empty for the system (the
 * nightly release on billing day; months closed before step 1i also show the system). A CHECK allows an actor only on
 * a step that happened.</p>
 */
@Getter
@Entity
@Table(name = "payroll_month_close")
public class PayrollMonthClose extends BaseEntity {

    @Column(name = "company_id", nullable = false)
    private UUID companyId;

    @Column(name = "period_month", nullable = false)
    private LocalDate periodMonth;

    @Enumerated(EnumType.STRING)
    @Column(name = "state", nullable = false, length = 20)
    private PayrollMonthCloseState state;

    /** When the month was released (its earnings closed); empty while OPEN. */
    @Column(name = "earnings_closed_at")
    private Instant earningsClosedAt;

    /** The admin who released the month; empty while OPEN and when the system released it. */
    @Column(name = "earnings_closed_by_admin_id")
    private UUID earningsClosedByAdminId;

    /** When the month was fully closed; empty until then. */
    @Column(name = "fully_closed_at")
    private Instant fullyClosedAt;

    /**
     * The admin who fully closed the month; empty until then, and when the system did it (no job ever fully closes a
     * month: only the dev seed closes without an admin).
     */
    @Column(name = "fully_closed_by_admin_id")
    private UUID fullyClosedByAdminId;

    /** Sec 9.4: post-filing banking reconciliation details, always a manual admin entry - never computed. See {@link #recordChallanDetails}. */
    @Column(name = "trrn")
    private String trrn;

    @Column(name = "challan_number")
    private String challanNumber;

    @Column(name = "challan_filed_at")
    private LocalDate challanFiledAt;

    /**
     * When "Close fully" froze the month's figures (step 2c, plan §18 AZ-12): each worker's rounded month and its
     * ROUNDING credit. Empty while the month isn't fully closed, and for a month fully closed before step 2c, whose
     * reports stay as they were (AZ-8, C8).
     */
    @Column(name = "figures_frozen_at")
    private Instant figuresFrozenAt;

    protected PayrollMonthClose() {
        // required by JPA
    }

    public PayrollMonthClose(UUID companyId, YearMonth yearMonth) {
        this.companyId = companyId;
        this.periodMonth = yearMonth.atDay(1);
        this.state = PayrollMonthCloseState.OPEN;
    }

    public YearMonth getYearMonth() {
        return YearMonth.from(periodMonth);
    }

    /**
     * OPEN → EARNINGS_CLOSED: the month is released ("Release last month"). Callers check the state first and treat an
     * already released month as "nothing changed"; this guard is a backstop.
     *
     * @param at        when the month was released
     * @param byAdminId the admin who released it, or {@code null} for the system (the nightly release on billing day)
     * @throws IllegalStateException if the month is not currently {@link PayrollMonthCloseState#OPEN}
     */
    public void closeEarnings(Instant at, UUID byAdminId) {
        if (state != PayrollMonthCloseState.OPEN) {
            throw new IllegalStateException("Cannot close earnings - this month is not OPEN (current state: " + state + ").");
        }
        this.state = PayrollMonthCloseState.EARNINGS_CLOSED;
        this.earningsClosedAt = at;
        this.earningsClosedByAdminId = byAdminId;
    }

    /**
     * EARNINGS_CLOSED → FULLY_CLOSED (terminal). Callers check the state first and answer a wrong state with a clear
     * error; this guard is a backstop.
     *
     * @param at        when the month was fully closed
     * @param byAdminId the admin who fully closed it, or {@code null} for the system
     * @throws IllegalStateException if the month is not currently {@link PayrollMonthCloseState#EARNINGS_CLOSED}
     */
    public void closeFully(Instant at, UUID byAdminId) {
        if (state != PayrollMonthCloseState.EARNINGS_CLOSED) {
            throw new IllegalStateException("Cannot fully close - earnings are not yet closed for this month (current state: " + state + ").");
        }
        this.state = PayrollMonthCloseState.FULLY_CLOSED;
        this.fullyClosedAt = at;
        this.fullyClosedByAdminId = byAdminId;
        this.figuresFrozenAt = at;
    }

    /** Whether "Close fully" froze this month's figures (step 2c): fully closed by this version, not before it. */
    public boolean isFiguresFrozen() {
        return figuresFrozenAt != null;
    }

    /** A dumb setter, always a full replace - {@code PayrollMonthCloseService} is the only caller; never validated against {@link #state} (a correction may need recording before or after close). */
    public void recordChallanDetails(String trrn, String challanNumber, LocalDate challanFiledAt) {
        this.trrn = trrn;
        this.challanNumber = challanNumber;
        this.challanFiledAt = challanFiledAt;
    }
}
