package in.anytimework.atwbackend.payroll.cancellation.domain;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CancellationChargeRepository extends JpaRepository<CancellationCharge, UUID>,
        JpaSpecificationExecutor<CancellationCharge> {

    Optional<CancellationCharge> findByRequestId(UUID requestId);

    /** One charge, row-locked (the void). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from CancellationCharge c where c.id = :id")
    Optional<CancellationCharge> findByIdForUpdate(@Param("id") UUID id);

    /** Whether a confirm cut the vacancy short between the two instants (both included), voided ones too (BB-6). */
    boolean existsByVacancyIdAndConfirmedAtBetween(UUID vacancyId, Instant from, Instant to);

    /** What each company owes and hasn't paid yet: its charges awaiting payment and their total, by company. */
    @Query("select c.companyId as companyId, count(c) as charges, sum(c.totalAmount) as total "
            + "from CancellationCharge c "
            + "where c.status = in.anytimework.atwbackend.payroll.cancellation.domain.CancellationChargeStatus.AWAITING_PAYMENT "
            + "group by c.companyId")
    List<CompanyTotal> sumAwaitingPaymentByCompany();

    /** One company's row of {@link #sumAwaitingPaymentByCompany}. */
    interface CompanyTotal {

        UUID getCompanyId();

        Long getCharges();

        BigDecimal getTotal();
    }
}
