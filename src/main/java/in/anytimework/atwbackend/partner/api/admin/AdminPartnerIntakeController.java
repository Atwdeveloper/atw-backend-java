package in.anytimework.atwbackend.partner.api.admin;

import in.anytimework.atwbackend.partner.api.admin.dto.PartnerAadhaarOtpChallengeResponse;
import in.anytimework.atwbackend.partner.api.admin.dto.PartnerAadhaarVerificationResponse;
import in.anytimework.atwbackend.partner.api.admin.dto.PartnerMobileOtpChallengeResponse;
import in.anytimework.atwbackend.partner.api.admin.dto.PartnerResponse;
import in.anytimework.atwbackend.partner.api.admin.dto.RegisterPartnerFromEkycRequest;
import in.anytimework.atwbackend.partner.api.admin.dto.SendPartnerAadhaarOtpRequest;
import in.anytimework.atwbackend.partner.api.admin.dto.SendPartnerMobileOtpRequest;
import in.anytimework.atwbackend.partner.api.admin.dto.VerifyPartnerAadhaarOtpRequest;
import in.anytimework.atwbackend.partner.api.admin.dto.VerifyPartnerMobileOtpRequest;
import in.anytimework.atwbackend.partner.application.PartnerAadhaarOtpChallengeView;
import in.anytimework.atwbackend.partner.application.PartnerAadhaarVerificationView;
import in.anytimework.atwbackend.partner.application.PartnerIntakeService;
import in.anytimework.atwbackend.partner.application.PartnerMobileOtpChallengeView;
import in.anytimework.atwbackend.partner.application.RegisterPartnerFromEkycCommand;
import in.anytimework.atwbackend.shared.api.ApiResponse;
import in.anytimework.atwbackend.shared.api.ApiVersions;
import in.anytimework.atwbackend.shared.security.HttpRequests;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The "add a partner through Aadhaar e-KYC" wizard - five calls in order. Gated by {@code partner.create}, the
 * same permission as the manual form ({@code POST /admin/partners}): both are simply ways to add a partner.
 * All the rules live in {@link PartnerIntakeService}; this class only translates HTTP to the service and back.
 */
@RestController
@RequestMapping(ApiVersions.V1 + "/admin/partners/intake")
@Tag(name = "Partner - Add via Aadhaar e-KYC", description = """
        The other way of adding a partner (besides the manual form): 1) send an SMS code to the partner's mobile, \
        2) verify it, 3) send an Aadhaar OTP (with the partner's consent), 4) verify it - UIDAI's details come back \
        to pre-fill the form, 5) register. The name and date of birth are locked to the Aadhaar data; the mobile \
        number is the verified one. Both proofs must be used within 60 minutes of being verified, and only once. \
        The partner then waits in PENDING_APPROVAL: an admin still checks the PAN (Verify KYC) before approval. \
        Locally the SMS is only written to the log and the Aadhaar stub accepts OTP 123456.""")
public class AdminPartnerIntakeController {

    private final PartnerIntakeService intakeService;

    public AdminPartnerIntakeController(PartnerIntakeService intakeService) {
        this.intakeService = intakeService;
    }

    @PostMapping("/mobile-otp")
    @PreAuthorize("@authz.has('partner.create')")
    @Operation(summary = "1. Send an SMS code to the partner's mobile", description = """
            Permission: `partner.create`.

            Sends a 6-digit code, valid for 10 minutes (never returned by the API; locally it is only written to the \
            application log). 409 if a partner who is not TERMINATED already has this number. 422 after 3 codes for \
            the same number or 10 from your IP within 10 minutes, or if the SMS provider failed.""")
    public ApiResponse<PartnerMobileOtpChallengeResponse> sendMobileOtp(
            @Valid @RequestBody SendPartnerMobileOtpRequest request, HttpServletRequest http) {
        PartnerMobileOtpChallengeView view = intakeService.sendMobileOtp(request.mobileNumber(),
                HttpRequests.clientIp(http));
        return ApiResponse.ok(new PartnerMobileOtpChallengeResponse(view.otpId(), view.expiresInSeconds()));
    }

    @PostMapping("/mobile-otp/verify")
    @PreAuthorize("@authz.has('partner.create')")
    @Operation(summary = "2. Verify the SMS code", description = """
            Permission: `partner.create`.

            No payload on success. 400 for an unknown, expired or used code or a wrong code (one message for all). \
            422 after 5 wrong tries - send a new code. Verifying an already verified code again changes nothing, so \
            a retry after a network timeout is safe.""")
    public ApiResponse<Void> verifyMobileOtp(@Valid @RequestBody VerifyPartnerMobileOtpRequest request) {
        intakeService.verifyMobileOtp(request.otpId(), request.code());
        return ApiResponse.ok();
    }

    @PostMapping("/aadhaar-otp")
    @PreAuthorize("@authz.has('partner.create')")
    @Operation(summary = "3. Send an Aadhaar OTP", description = """
            Permission: `partner.create`.

            Starts a live Aadhaar e-KYC check: UIDAI sends an OTP to the mobile number linked to the Aadhaar. \
            Checked in order: `consentGiven` must be true (400); the Aadhaar must not belong to any partner ever \
            (409); at most 3 sends per Aadhaar and 10 per IP within 10 minutes (422); then the provider call (422 if \
            it refuses). Valid for 10 minutes.""")
    public ApiResponse<PartnerAadhaarOtpChallengeResponse> sendAadhaarOtp(
            @Valid @RequestBody SendPartnerAadhaarOtpRequest request, HttpServletRequest http) {
        PartnerAadhaarOtpChallengeView view = intakeService.sendAadhaarOtp(request.aadhaarNumber(),
                request.consentGiven(), HttpRequests.clientIp(http));
        return ApiResponse.ok(new PartnerAadhaarOtpChallengeResponse(view.verificationId(), view.expiresInSeconds()));
    }

    @PostMapping("/aadhaar-otp/verify")
    @PreAuthorize("@authz.has('partner.create')")
    @Operation(summary = "4. Verify the Aadhaar OTP and get the details", description = """
            Permission: `partner.create`.

            Returns UIDAI's verified details to pre-fill the form. `fullName` and `dateOfBirth` are locked (show \
            them read-only); gender, father's name and address may be changed. No photo is kept. 400 for an \
            unknown, expired or already verified check. 422 for a wrong OTP (the 3rd wrong OTP fails the check), a \
            partner under 18, or a name the system cannot store (missing or over 150 characters - register such a \
            partner manually). A failed check is final: send a new Aadhaar OTP.""")
    public ApiResponse<PartnerAadhaarVerificationResponse> verifyAadhaarOtp(
            @Valid @RequestBody VerifyPartnerAadhaarOtpRequest request) {
        PartnerAadhaarVerificationView view = intakeService.verifyAadhaarOtp(request.verificationId(), request.otp());
        return ApiResponse.ok(new PartnerAadhaarVerificationResponse(view.verificationId(), view.fullName(),
                view.dateOfBirth(), view.gender(), view.genderAsProvided(), view.fatherName(), view.addressLine1(),
                view.addressLine2(), view.pincode(), view.stateName(), view.stateId(), view.districtName(),
                view.cityId()));
    }

    @PostMapping("/register")
    @PreAuthorize("@authz.has('partner.create')")
    @Operation(summary = "5. Register the partner", description = """
            Permission: `partner.create`.

            Creates the partner in PENDING_APPROVAL from the verified SMS code (`mobileOtpId`) and the verified \
            Aadhaar check (`aadhaarVerificationId`) plus the fields below. Name, date of birth, mobile and Aadhaar \
            are taken from the proofs, never from the request. The partner's mobile is marked verified and the KYC \
            "Aadhaar verified by e-KYC"; the PAN still needs Verify KYC before approval. 422 if a proof is unknown, \
            not verified, already used, or verified more than 60 minutes ago (verify again), or if no default \
            commission rule exists. 409 if the mobile, email, Aadhaar or PAN is already taken. 400 if a city does \
            not belong to its state.""")
    public ApiResponse<PartnerResponse> register(@Valid @RequestBody RegisterPartnerFromEkycRequest request) {
        return ApiResponse.ok(PartnerResponses.toResponse(intakeService.register(new RegisterPartnerFromEkycCommand(
                request.mobileOtpId(), request.aadhaarVerificationId(), request.gender(), request.fatherName(),
                request.email(), request.workExperienceYears(), request.panNumber(),
                PartnerResponses.toInput(request.permanentAddress()), PartnerResponses.toInput(request.currentAddress())))));
    }
}
