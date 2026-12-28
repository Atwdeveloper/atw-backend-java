// S4-PARKED-NOTE: Partner documents (slice 4) - built on 2026-12-28 and parked the same day at the developer's
// S4-PARKED-NOTE: request. Every line of this file is commented out, so it is not compiled or tested.
// S4-PARKED-NOTE: To re-enable slice 4, follow docs/partner-module-guide.md section 7.
// S4-PARKED package in.anytimework.atwbackend.partner.domain;
// S4-PARKED
// S4-PARKED import in.anytimework.atwbackend.shared.persistence.BaseEntity;
// S4-PARKED import jakarta.persistence.Column;
// S4-PARKED import jakarta.persistence.Entity;
// S4-PARKED import jakarta.persistence.EnumType;
// S4-PARKED import jakarta.persistence.Enumerated;
// S4-PARKED import jakarta.persistence.Table;
// S4-PARKED import lombok.Getter;
// S4-PARKED
// S4-PARKED import java.time.Instant;
// S4-PARKED import java.util.UUID;
// S4-PARKED
// S4-PARKED /**
// S4-PARKED  * The current file of one type for one partner (V95). The bytes live in blob storage through the document
// S4-PARKED  * module; {@link #documentId} is that module's id. File name, type and size are read from the document module
// S4-PARKED  * when listing, not copied here.
// S4-PARKED  */
// S4-PARKED @Getter
// S4-PARKED @Entity
// S4-PARKED @Table(name = "partner_document")
// S4-PARKED public class PartnerDocument extends BaseEntity {
// S4-PARKED
// S4-PARKED     @Column(name = "partner_id", nullable = false, updatable = false)
// S4-PARKED     private UUID partnerId;
// S4-PARKED
// S4-PARKED     @Enumerated(EnumType.STRING)
// S4-PARKED     @Column(name = "document_type", nullable = false, length = 30, updatable = false)
// S4-PARKED     private PartnerDocumentType documentType;
// S4-PARKED
// S4-PARKED     @Column(name = "document_id", nullable = false)
// S4-PARKED     private UUID documentId;
// S4-PARKED
// S4-PARKED     @Column(name = "uploaded_by_admin_id")
// S4-PARKED     private UUID uploadedByAdminId;
// S4-PARKED
// S4-PARKED     @Column(name = "uploaded_at", nullable = false)
// S4-PARKED     private Instant uploadedAt;
// S4-PARKED
// S4-PARKED     protected PartnerDocument() {
// S4-PARKED         // required by JPA
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     public PartnerDocument(UUID partnerId, PartnerDocumentType documentType, UUID documentId, UUID uploadedByAdminId,
// S4-PARKED                            Instant uploadedAt) {
// S4-PARKED         this.partnerId = partnerId;
// S4-PARKED         this.documentType = documentType;
// S4-PARKED         this.documentId = documentId;
// S4-PARKED         this.uploadedByAdminId = uploadedByAdminId;
// S4-PARKED         this.uploadedAt = uploadedAt;
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     /**
// S4-PARKED      * Points this row at a newly uploaded file.
// S4-PARKED      *
// S4-PARKED      * @return the id of the file it pointed at before, which the caller deletes after the commit
// S4-PARKED      */
// S4-PARKED     public UUID replaceFile(UUID newDocumentId, UUID uploadedByAdminId, Instant uploadedAt) {
// S4-PARKED         UUID previous = this.documentId;
// S4-PARKED         this.documentId = newDocumentId;
// S4-PARKED         this.uploadedByAdminId = uploadedByAdminId;
// S4-PARKED         this.uploadedAt = uploadedAt;
// S4-PARKED         return previous;
// S4-PARKED     }
// S4-PARKED }
