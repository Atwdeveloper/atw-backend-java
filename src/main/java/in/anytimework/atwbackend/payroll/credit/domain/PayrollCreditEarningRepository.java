package in.anytimework.atwbackend.payroll.credit.domain;

import in.anytimework.atwbackend.payroll.engine.PayDestination;
import in.anytimework.atwbackend.payroll.paystructure.domain.PaySection;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface PayrollCreditEarningRepository extends JpaRepository<PayrollCreditEarning, UUID> {

    /** The earning lines of a batch of credits (one query for a month's pay slip or a credit's detail). */
    List<PayrollCreditEarning> findByPayrollCreditIdIn(Collection<UUID> payrollCreditIds);

    /**
     * Each worker's earning lines over a company's credits of one payroll month (the 1st of the month) in these
     * statuses, summed by the database per (worker, component, section, destination): the salary sheet's earnings
     * breakdown (e.g. Basic, HRA, and a Bonus or EL paid into its fund), never one query per worker.
     */
    @Query("select c.workerId as workerId, e.payComponentId as payComponentId, e.section as section, "
            + "e.goesTo as goesTo, sum(e.amount) as amount "
            + "from PayrollCreditEarning e, PayrollCredit c where e.payrollCreditId = c.id "
            + "and c.companyId = :companyId and c.payrollMonth = :payrollMonth and c.status in :statuses "
            + "group by c.workerId, e.payComponentId, e.section, e.goesTo")
    List<WorkerComponentTotal> sumByWorkerAndComponent(@Param("companyId") UUID companyId,
                                                       @Param("payrollMonth") LocalDate payrollMonth,
                                                       @Param("statuses") Collection<PayrollCreditStatus> statuses);

    /** One worker's summed earning lines for one component and destination ({@link #sumByWorkerAndComponent}). */
    interface WorkerComponentTotal {

        UUID getWorkerId();

        /**
         * Empty only for a system line without a component: the month-end adjustment (step 2b), whose lines are
         * totalled together, per section and destination. A correction's arrears line always names its component (a
         * CHECK holds it), so its change is totalled with that component.
         */
        UUID getPayComponentId();

        PaySection getSection();

        PayDestination getGoesTo();

        BigDecimal getAmount();
    }
}
