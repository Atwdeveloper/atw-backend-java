package in.anytimework.atwbackend.payroll.monthend.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/** The frozen months (step 2c). */
public interface PayrollWorkerMonthRepository extends JpaRepository<PayrollWorkerMonth, UUID> {

    /** Every worker's frozen month at one company (uses {@code idx_payroll_worker_month_company_month}). */
    List<PayrollWorkerMonth> findByCompanyIdAndPayrollMonth(UUID companyId, LocalDate payrollMonth);

    /** One worker's frozen months at these companies (uses {@code idx_payroll_worker_month_worker_month}). */
    List<PayrollWorkerMonth> findByWorkerIdAndPayrollMonthAndCompanyIdIn(UUID workerId, LocalDate payrollMonth,
                                                                         Collection<UUID> companyIds);

    /** Whether any month was frozen under this close row: the repeat guard of "Close fully". */
    boolean existsByPayrollMonthCloseId(UUID payrollMonthCloseId);

    /** The month close screen's rounding summary: how many workers, the total round off and the ROUNDING credits. */
    @Query("select count(m) as workers, coalesce(sum(m.roundOff), 0) as roundOff, "
            + "coalesce(sum(m.roundingAmount), 0) as roundingCredits, "
            + "coalesce(sum(case when m.roundingCreditId is not null then 1 else 0 end), 0) as creditsPosted "
            + "from PayrollWorkerMonth m where m.payrollMonthCloseId = :closeId")
    RoundingSummary summarize(@Param("closeId") UUID payrollMonthCloseId);

    /** {@link #summarize}'s answer. */
    interface RoundingSummary {

        Long getWorkers();

        BigDecimal getRoundOff();

        BigDecimal getRoundingCredits();

        Long getCreditsPosted();
    }
}
