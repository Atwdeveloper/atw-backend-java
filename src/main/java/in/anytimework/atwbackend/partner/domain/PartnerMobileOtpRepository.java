package in.anytimework.atwbackend.partner.domain;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface PartnerMobileOtpRepository extends JpaRepository<PartnerMobileOtp, UUID> {

    /**
     * Row lock ({@code SELECT ... FOR UPDATE}) for the registration step: two registrations presenting the same
     * code run one after the other, and the second one sees it already consumed.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from PartnerMobileOtp o where o.id = :id")
    Optional<PartnerMobileOtp> findByIdForUpdate(@Param("id") UUID id);
}
