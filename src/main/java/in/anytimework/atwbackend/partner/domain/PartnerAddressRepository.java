package in.anytimework.atwbackend.partner.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PartnerAddressRepository extends JpaRepository<PartnerAddress, UUID> {

    Optional<PartnerAddress> findByPartnerIdAndAddressType(UUID partnerId, PartnerAddressType addressType);

    List<PartnerAddress> findByPartnerId(UUID partnerId);
}
