package in.anytimework.atwbackend.partner.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PartnerKycRepository extends JpaRepository<PartnerKyc, UUID> {

    Optional<PartnerKyc> findByPartnerId(UUID partnerId);

    boolean existsByAadhaarNumberHash(String aadhaarNumberHash);

    boolean existsByAadhaarNumberHashAndPartnerIdNot(String aadhaarNumberHash, UUID partnerId);

    boolean existsByPanNumberHash(String panNumberHash);

    boolean existsByPanNumberHashAndPartnerIdNot(String panNumberHash, UUID partnerId);

    /** Which of the given partners have verified KYC - one query per list page, never one per row. */
    @Query("select k.partnerId from PartnerKyc k where k.partnerId in :partnerIds and k.verifiedAt is not null")
    List<UUID> findVerifiedPartnerIds(@Param("partnerIds") Collection<UUID> partnerIds);
}
