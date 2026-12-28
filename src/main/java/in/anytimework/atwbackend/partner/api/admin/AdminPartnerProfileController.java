package in.anytimework.atwbackend.partner.api.admin;

import in.anytimework.atwbackend.partner.api.admin.dto.PartnerAddressRequest;
import in.anytimework.atwbackend.partner.api.admin.dto.PartnerAddressResponse;
import in.anytimework.atwbackend.partner.api.admin.dto.PartnerBankDetailResponse;
import in.anytimework.atwbackend.partner.api.admin.dto.PartnerKycResponse;
import in.anytimework.atwbackend.partner.api.admin.dto.UpdatePartnerBankDetailRequest;
import in.anytimework.atwbackend.partner.api.admin.dto.UpdatePartnerKycRequest;
import in.anytimework.atwbackend.partner.api.admin.dto.VerifyPartnerBankDetailRequest;
import in.anytimework.atwbackend.partner.application.PartnerAddressInput;
import in.anytimework.atwbackend.partner.application.PartnerAddressService;
import in.anytimework.atwbackend.partner.application.PartnerBankDetailService;
import in.anytimework.atwbackend.partner.application.PartnerKycService;
import in.anytimework.atwbackend.partner.application.UpdatePartnerBankDetailCommand;
import in.anytimework.atwbackend.partner.application.UpdatePartnerKycCommand;
import in.anytimework.atwbackend.partner.domain.PartnerAddressType;
import in.anytimework.atwbackend.shared.api.ApiResponse;
import in.anytimework.atwbackend.shared.api.ApiVersions;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * A partner's addresses, KYC and payout bank account. Editing needs {@code partner.edit}; confirming KYC or a
 * bank account needs {@code partner.verify}, a separate permission so the person who types the numbers in does
 * not have to be the person who confirms them. A TERMINATED partner is read-only (422).
 */
@RestController
@RequestMapping(ApiVersions.V1 + "/admin/partners/{partnerId}")
@Tag(name = "Partner - Profile (addresses, KYC, bank)", description = "A partner's PERMANENT/CURRENT addresses, "
        + "Aadhaar/PAN, and payout bank account, with their verification.")
public class AdminPartnerProfileController {

    private final PartnerAddressService addressService;
    private final PartnerKycService kycService;
    private final PartnerBankDetailService bankDetailService;

    public AdminPartnerProfileController(PartnerAddressService addressService, PartnerKycService kycService,
                                         PartnerBankDetailService bankDetailService) {
        this.addressService = addressService;
        this.kycService = kycService;
        this.bankDetailService = bankDetailService;
    }

    @GetMapping("/addresses/{type}")
    @PreAuthorize("@authz.has('partner.view')")
    @Operation(summary = "Get one address", description = "Permission: `partner.view`. `type` is PERMANENT or "
            + "CURRENT. 404 if that address has not been added yet.")
    public ApiResponse<PartnerAddressResponse> getAddress(@PathVariable UUID partnerId,
                                                          @PathVariable PartnerAddressType type) {
        return ApiResponse.ok(PartnerResponses.toResponse(addressService.get(partnerId, type)));
    }

    @PutMapping("/addresses/{type}")
    @PreAuthorize("@authz.has('partner.edit')")
    @Operation(summary = "Set one address", description = """
            Permission: `partner.edit`.

            Creates the PERMANENT or CURRENT address, or replaces it. line1, state, city and a 6-digit pincode are \
            required; the city must belong to the state (400).""")
    public ApiResponse<PartnerAddressResponse> putAddress(@PathVariable UUID partnerId,
                                                          @PathVariable PartnerAddressType type,
                                                          @Valid @RequestBody PartnerAddressRequest request) {
        PartnerAddressInput input = new PartnerAddressInput(request.line1(), request.line2(), request.stateId(),
                request.cityId(), request.pincode());
        return ApiResponse.ok(PartnerResponses.toResponse(addressService.upsert(partnerId, type, input)));
    }

    @PutMapping("/kyc")
    @PreAuthorize("@authz.has('partner.edit')")
    @Operation(summary = "Correct the KYC numbers", description = """
            Permission: `partner.edit`.

            Replaces Aadhaar and PAN. If either really changes, the KYC becomes unverified again (an ACTIVE partner \
            stays ACTIVE). A new Aadhaar number also removes the "verified by e-KYC" mark. 409 if another partner \
            already has the number.""")
    public ApiResponse<PartnerKycResponse> updateKyc(@PathVariable UUID partnerId,
                                                     @Valid @RequestBody UpdatePartnerKycRequest request) {
        return ApiResponse.ok(PartnerResponses.toResponse(kycService.update(partnerId,
                new UpdatePartnerKycCommand(request.aadhaarNumber(), request.panNumber()))));
    }

    @PostMapping("/kyc/verify")
    @PreAuthorize("@authz.has('partner.verify')")
    @Operation(summary = "Mark the KYC verified", description = "Permission: `partner.verify`. Records that you "
            + "checked the numbers against the partner's documents. Needed before approval - also for a partner "
            + "registered through Aadhaar e-KYC, whose PAN still needs your check. Repeating it changes nothing.")
    public ApiResponse<PartnerKycResponse> verifyKyc(@PathVariable UUID partnerId) {
        return ApiResponse.ok(PartnerResponses.toResponse(kycService.verify(partnerId)));
    }

    @PutMapping("/bank-detail")
    @PreAuthorize("@authz.has('partner.edit')")
    @Operation(summary = "Set the payout bank account", description = """
            Permission: `partner.edit`.

            Creates or replaces it. Any real change clears the verification and starts a new 24-hour payout hold \
            (`payoutHoldUntil`). Sending exactly what is on file changes nothing.""")
    public ApiResponse<PartnerBankDetailResponse> putBankDetail(@PathVariable UUID partnerId,
                                                                @Valid @RequestBody UpdatePartnerBankDetailRequest request) {
        return ApiResponse.ok(PartnerResponses.toResponse(bankDetailService.upsert(partnerId,
                new UpdatePartnerBankDetailCommand(request.accountHolderName(), request.bankName(),
                        request.accountNumber(), request.ifscCode()))));
    }

    @PostMapping("/bank-detail/verify")
    @PreAuthorize("@authz.has('partner.verify')")
    @Operation(summary = "Verify the payout bank account", description = """
            Permission: `partner.verify`.

            `PENNY_DROP` runs a real check through the bank-verification provider: 422 if the bank cannot confirm \
            the account, 409 if the bank's name for it does not match the holder name. `PASSBOOK` records that you \
            checked the passbook / cancelled cheque yourself. 422 if no bank details exist yet.""")
    public ApiResponse<PartnerBankDetailResponse> verifyBankDetail(@PathVariable UUID partnerId,
                                                                   @Valid @RequestBody VerifyPartnerBankDetailRequest request) {
        return ApiResponse.ok(PartnerResponses.toResponse(bankDetailService.verify(partnerId, request.method())));
    }
}
