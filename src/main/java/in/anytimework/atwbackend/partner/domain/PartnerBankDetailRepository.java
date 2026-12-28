package in.anytimework.atwbackend.partner.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PartnerBankDetailRepository extends JpaRepository<PartnerBankDetail, UUID> {

    Optional<PartnerBankDetail> findByPartnerId(UUID partnerId);

    /** Which of the given partners have a verified bank account - one query per export, never one per row. */
    @Query("select b.partnerId from PartnerBankDetail b where b.partnerId in :partnerIds and b.verifiedAt is not null")
    List<UUID> findVerifiedPartnerIds(@Param("partnerIds") Collection<UUID> partnerIds);
}
