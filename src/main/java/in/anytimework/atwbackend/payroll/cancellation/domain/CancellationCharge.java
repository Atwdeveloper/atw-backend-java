package in.anytimework.atwbackend.payroll.cancellation.domain;

import in.anytimework.atwbackend.payroll.application.lookup.CancellationAction;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

/**
 * One confirmed cancel or shorten of a published vacancy and what the company owes for it (payroll redesign step 2h,
 * plan §4.7, §18 BB; table {@code cancellation_compensation}, V101). Named "charge" in code so it never clashes with
 * the engine's {@code CancellationCompensation} arithmetic. Every figure is fixed at confirm and never changes; the
 * only later change is a Super Admin's void ({@link #voidCharge}). The shares are {@link CancellationChargeShare} rows.
 */
@Getter
@Entity
@Table(name = "cancellation_compensation")
public class CancellationCharge extends BaseEntity {

    /** The longest "requested by" and void reason (VARCHAR(500)). */
    public static final int TEXT_MAX_LENGTH = 500;

    @Column(name = "request_id", nullable = false, updatable = false)
    private UUID requestId;

    @Column(name = "vacancy_id", nullable = false, updatable = false)
    private UUID vacancyId;

    @Column(name = "company_id", nullable = false, updatable = false)
    private UUID companyId;

    @Column(name = "vacancy_code", nullable = false, updatable = false, length = 30)
    private String vacancyCode;

    @Enumerated(EnumType.STRING)
    @Column(name = "vacancy_type", nullable = false, updatable = false, length = 20)
    private PayStructureType vacancyType;

    @Enumerated(EnumType.STRING)
    @Column(name = "action", nullable = false, updatable = false, length = 10)
    private CancellationAction action;

    @Column(name = "old_end_date", nullable = false, updatable = false)
    private LocalDate oldEndDate;

    @Column(name = "last_kept_day", updatable = false)
    private LocalDate lastKeptDay;

    @Column(name = "first_removed_day", updatable = false)
    private LocalDate firstRemovedDay;

    @Column(name = "shift_starts_at", updatable = false)
    private Instant shiftStartsAt;

    @Column(name = "hours_before", updatable = false, precision = 10, scale = 2)
    private BigDecimal hoursBefore;

    @Column(name = "window_percent", nullable = false, updatable = false, precision = 7, scale = 4)
    private BigDecimal windowPercent;

    @Column(name = "pay_rate", nullable = false, updatable = false, precision = 10, scale = 2)
    private BigDecimal payRate;

    @Column(name = "one_day_wage", nullable = false, updatable = false, precision = 14, scale = 6)
    private BigDecimal oneDayWage;

    @Column(name = "workers_booked", nullable = false, updatable = false)
    private int workersBooked;

    @Column(name = "workers_on_leave", nullable = false, updatable = false)
    private int workersOnLeave;

    @Column(name = "total_amount", nullable = false, updatable = false, precision = 14, scale = 2)
    private BigDecimal totalAmount;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private CancellationChargeStatus status;

    @Column(name = "requested_by", nullable = false, updatable = false, length = TEXT_MAX_LENGTH)
    private String requestedBy;

    @Column(name = "confirmed_by_admin_id", updatable = false)
    private UUID confirmedByAdminId;

    @Column(name = "confirmed_at", nullable = false, updatable = false)
    private Instant confirmedAt;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "settings_snapshot", nullable = false, updatable = false, columnDefinition = "jsonb")
    private String settingsSnapshot;

    @Column(name = "void_reason", length = TEXT_MAX_LENGTH)
    private String voidReason;

    @Column(name = "voided_by_admin_id")
    private UUID voidedByAdminId;

    @Column(name = "voided_at")
    private Instant voidedAt;

    protected CancellationCharge() {
    }

    /** The facts of one confirm; the status follows the total (something to pay waits for the company). */
    public record Draft(UUID requestId, UUID vacancyId, UUID companyId, String vacancyCode, PayStructureType vacancyType,
                        CancellationAction action, LocalDate oldEndDate, LocalDate lastKeptDay,
                        LocalDate firstRemovedDay, Instant shiftStartsAt, BigDecimal hoursBefore,
                        BigDecimal windowPercent, BigDecimal payRate, BigDecimal oneDayWage, int workersBooked,
                        int workersOnLeave, BigDecimal totalAmount, String requestedBy, UUID confirmedByAdminId,
                        Instant confirmedAt, String settingsSnapshot) {
    }

    public CancellationCharge(Draft d) {
        this.requestId = Objects.requireNonNull(d.requestId(), "requestId");
        this.vacancyId = Objects.requireNonNull(d.vacancyId(), "vacancyId");
        this.companyId = Objects.requireNonNull(d.companyId(), "companyId");
        this.vacancyCode = Objects.requireNonNull(d.vacancyCode(), "vacancyCode");
        this.vacancyType = Objects.requireNonNull(d.vacancyType(), "vacancyType");
        this.action = Objects.requireNonNull(d.action(), "action");
        this.oldEndDate = Objects.requireNonNull(d.oldEndDate(), "oldEndDate");
        this.lastKeptDay = d.lastKeptDay();
        this.firstRemovedDay = d.firstRemovedDay();
        this.shiftStartsAt = d.shiftStartsAt();
        this.hoursBefore = d.hoursBefore();
        this.windowPercent = Objects.requireNonNull(d.windowPercent(), "windowPercent");
        this.payRate = Objects.requireNonNull(d.payRate(), "payRate");
        this.oneDayWage = Objects.requireNonNull(d.oneDayWage(), "oneDayWage");
        this.workersBooked = d.workersBooked();
        this.workersOnLeave = d.workersOnLeave();
        this.totalAmount = Objects.requireNonNull(d.totalAmount(), "totalAmount");
        this.status = d.totalAmount().signum() > 0 ? CancellationChargeStatus.AWAITING_PAYMENT
                : CancellationChargeStatus.NO_CHARGE;
        this.requestedBy = Objects.requireNonNull(d.requestedBy(), "requestedBy");
        this.confirmedByAdminId = d.confirmedByAdminId();
        this.confirmedAt = Objects.requireNonNull(d.confirmedAt(), "confirmedAt");
        this.settingsSnapshot = Objects.requireNonNull(d.settingsSnapshot(), "settingsSnapshot");
    }

    /**
     * A Super Admin cancels the charge (ATW's own mistake), with a reason. Only a charge still awaiting payment: a
     * no-charge record has nothing to cancel. The vacancy change itself stays.
     *
     * @throws IllegalStateException when the charge isn't awaiting payment (the service checks it first)
     */
    public void voidCharge(String reason, UUID adminId, Instant at) {
        if (status != CancellationChargeStatus.AWAITING_PAYMENT) {
            throw new IllegalStateException("Only a charge awaiting payment can be voided: " + getId() + " is " + status);
        }
        this.status = CancellationChargeStatus.VOIDED;
        this.voidReason = Objects.requireNonNull(reason, "reason");
        this.voidedByAdminId = adminId;
        this.voidedAt = Objects.requireNonNull(at, "at");
    }
}
