package in.anytimework.atwbackend.partner.domain;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface PartnerStatusHistoryRepository extends JpaRepository<PartnerStatusHistory, UUID> {

    Page<PartnerStatusHistory> findByPartnerIdOrderByCreatedAtDesc(UUID partnerId, Pageable pageable);
}
