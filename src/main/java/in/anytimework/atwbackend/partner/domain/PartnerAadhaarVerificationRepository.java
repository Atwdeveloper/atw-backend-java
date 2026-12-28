package in.anytimework.atwbackend.partner.domain;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface PartnerAadhaarVerificationRepository extends JpaRepository<PartnerAadhaarVerification, UUID> {

    /** Row lock for the registration step - same reason as {@link PartnerMobileOtpRepository#findByIdForUpdate}. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select v from PartnerAadhaarVerification v where v.id = :id")
    Optional<PartnerAadhaarVerification> findByIdForUpdate(@Param("id") UUID id);
}
