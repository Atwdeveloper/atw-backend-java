// S4-PARKED-NOTE: Partner documents (slice 4) - built on 2026-12-28 and parked the same day at the developer's
// S4-PARKED-NOTE: request. Every line of this file is commented out, so it is not compiled or tested.
// S4-PARKED-NOTE: To re-enable slice 4, follow docs/partner-module-guide.md section 7.
// S4-PARKED package in.anytimework.atwbackend.partner.domain;
// S4-PARKED
// S4-PARKED import org.springframework.data.jpa.repository.JpaRepository;
// S4-PARKED
// S4-PARKED import java.util.List;
// S4-PARKED import java.util.Optional;
// S4-PARKED import java.util.UUID;
// S4-PARKED
// S4-PARKED public interface PartnerDocumentRepository extends JpaRepository<PartnerDocument, UUID> {
// S4-PARKED
// S4-PARKED     /** At most four rows (one per type), served by the (partner_id, document_type) unique index. */
// S4-PARKED     List<PartnerDocument> findByPartnerId(UUID partnerId);
// S4-PARKED
// S4-PARKED     Optional<PartnerDocument> findByPartnerIdAndDocumentType(UUID partnerId, PartnerDocumentType documentType);
// S4-PARKED
// S4-PARKED     boolean existsByPartnerIdAndDocumentType(UUID partnerId, PartnerDocumentType documentType);
// S4-PARKED }
