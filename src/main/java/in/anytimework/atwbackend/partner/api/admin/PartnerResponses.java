package in.anytimework.atwbackend.partner.api.admin;

import in.anytimework.atwbackend.partner.api.admin.dto.PartnerAddressRequest;
import in.anytimework.atwbackend.partner.api.admin.dto.PartnerAddressResponse;
import in.anytimework.atwbackend.partner.api.admin.dto.PartnerBankDetailResponse;
import in.anytimework.atwbackend.partner.api.admin.dto.PartnerCurrentRuleResponse;
// S4-PARKED import in.anytimework.atwbackend.partner.api.admin.dto.PartnerDocumentResponse;
// S4-PARKED import in.anytimework.atwbackend.partner.api.admin.dto.PartnerDocumentsResponse;
import in.anytimework.atwbackend.partner.api.admin.dto.PartnerKycResponse;
import in.anytimework.atwbackend.partner.api.admin.dto.PartnerLinkBulkResultResponse;
import in.anytimework.atwbackend.partner.api.admin.dto.PartnerLinkResponse;
import in.anytimework.atwbackend.partner.api.admin.dto.PartnerResponse;
import in.anytimework.atwbackend.partner.api.admin.dto.PartnerRuleAssignmentResponse;
import in.anytimework.atwbackend.partner.application.PartnerAddressInput;
import in.anytimework.atwbackend.partner.application.PartnerAddressView;
import in.anytimework.atwbackend.partner.application.PartnerBankDetailView;
import in.anytimework.atwbackend.partner.application.PartnerCurrentRuleView;
// S4-PARKED import in.anytimework.atwbackend.partner.application.PartnerDocumentsView;
import in.anytimework.atwbackend.partner.application.PartnerKycView;
import in.anytimework.atwbackend.partner.application.PartnerLinkBulkResult;
import in.anytimework.atwbackend.partner.application.PartnerLinkKind;
import in.anytimework.atwbackend.partner.application.PartnerLinkView;
import in.anytimework.atwbackend.partner.application.PartnerRuleAssignmentView;
import in.anytimework.atwbackend.partner.application.PartnerView;
import in.anytimework.atwbackend.shared.api.PageResponse;

import java.util.function.Function;

/**
 * Mapping shared by the partner admin controllers - views to responses (several controllers return the same
 * partner/KYC/bank/address shapes), plus the address request to its input - so each mapping is written exactly
 * once. Pure field copying - no logic, no masking (masking already happened in the application layer).
 */
final class PartnerResponses {

    private PartnerResponses() {
    }

    static PartnerResponse toResponse(PartnerView view) {
        return new PartnerResponse(view.id(), view.partnerCode(), view.fullName(), view.dateOfBirth(), view.gender(),
                view.fatherName(), view.mobileNumber(), view.mobileVerified(), view.mobileVerifiedAt(), view.email(),
                view.workExperienceYears(), view.status(), view.statusReason(), view.approvedAt(),
                view.kyc() == null ? null : toResponse(view.kyc()),
                view.bankDetail() == null ? null : toResponse(view.bankDetail()),
                view.addresses().stream().map(PartnerResponses::toResponse).toList(),
                view.currentRule() == null ? null : toResponse(view.currentRule()),
                view.currentCompanyLinks(), view.currentWorkerLinks(), view.createdAt(), view.updatedAt());
    }

    static PartnerKycResponse toResponse(PartnerKycView view) {
        return new PartnerKycResponse(view.aadhaarNumber(), view.panNumber(), view.verified(), view.verifiedAt(),
                view.verifiedBy(), view.aadhaarVerifiedByEkyc(), view.aadhaarEkycVerifiedAt(),
                view.aadhaarEkycReference());
    }

    /** An optional address: null stays null. */
    static PartnerAddressInput toInput(PartnerAddressRequest request) {
        return request == null ? null : new PartnerAddressInput(request.line1(), request.line2(), request.stateId(),
                request.cityId(), request.pincode());
    }

    static PartnerBankDetailResponse toResponse(PartnerBankDetailView view) {
        return new PartnerBankDetailResponse(view.accountHolderName(), view.bankName(), view.accountNumber(),
                view.ifscCode(), view.verified(), view.verificationMethod(), view.verificationRef(), view.verifiedAt(),
                view.verifiedBy(), view.payoutHoldUntil());
    }

    static PartnerAddressResponse toResponse(PartnerAddressView view) {
        return new PartnerAddressResponse(view.id(), view.addressType(), view.line1(), view.line2(), view.stateId(),
                view.cityId(), view.pincode());
    }

    static PartnerRuleAssignmentResponse toResponse(PartnerRuleAssignmentView view) {
        return new PartnerRuleAssignmentResponse(view.id(), view.commissionRuleId(), view.commissionRuleName(),
                view.effectiveFrom(), view.state(), view.reason(), view.assignedBy(), view.assignedAt(),
                view.cancelledAt(), view.cancelledBy(), view.cancelReason());
    }

    private static PartnerCurrentRuleResponse toResponse(PartnerCurrentRuleView view) {
        return new PartnerCurrentRuleResponse(view.assignmentId(), view.commissionRuleId(), view.commissionRuleName(),
                view.effectiveFrom());
    }

    static PartnerLinkResponse toResponse(PartnerLinkView view) {
        PartnerLinkView.SubjectRef subject = view.subject();
        boolean company = view.kind() == PartnerLinkKind.COMPANY;
        return new PartnerLinkResponse(view.id(),
                new PartnerLinkResponse.PartnerRef(view.partner().id(), view.partner().partnerCode(),
                        view.partner().fullName()),
                company ? new PartnerLinkResponse.CompanyRef(subject.id(), subject.code(), subject.name()) : null,
                company ? null : new PartnerLinkResponse.WorkerRef(subject.id(), subject.code(), subject.name()),
                view.origin(), view.previousLinkId(), view.effectiveFrom(), view.effectiveTo(), view.current(),
                view.note(), view.endType(), view.endReason(), view.linkedBy(), view.linkedAt(), view.endedBy(),
                view.endedAt());
    }

    static PartnerLinkBulkResultResponse toResponse(PartnerLinkBulkResult result) {
        return new PartnerLinkBulkResultResponse(result.partnerId(), result.toPartnerId(), result.companyLinks(),
                result.workerLinks(), result.succeeded(), result.failures());
    }

    // S4-PARKED-NOTE: partner documents (slice 4) are parked - see docs/partner-module-guide.md section 7.
    // S4-PARKED static PartnerDocumentsResponse toResponse(PartnerDocumentsView view) {
    // S4-PARKED     return new PartnerDocumentsResponse(view.partnerId(), view.documents().stream()
    // S4-PARKED             .map(d -> new PartnerDocumentResponse(d.documentType(), d.fileName(), d.contentType(), d.sizeBytes(),
    // S4-PARKED                     d.uploadedBy(), d.uploadedAt()))
    // S4-PARKED             .toList(), view.missingForKycVerification(), view.passbookUploaded());
    // S4-PARKED }

    /** {@code PageResponse} is a plain transport record with no {@code map(...)} - same helper as the S1 controller. */
    static <T, R> PageResponse<R> mapPage(PageResponse<T> page, Function<T, R> mapper) {
        return new PageResponse<>(page.content().stream().map(mapper).toList(), page.page(), page.size(),
                page.totalElements(), page.totalPages(), page.first(), page.last());
    }
}
