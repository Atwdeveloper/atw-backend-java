package in.anytimework.atwbackend.partner.api.admin.dto;

import in.anytimework.atwbackend.partner.domain.PartnerGender;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The request records normalize input BEFORE Bean Validation runs (in their compact constructors). These tests
 * prove both halves with a real Hibernate Validator: friendly input is cleaned up and accepted, wrong formats are
 * rejected with a field-specific error.
 */
class PartnerRequestValidationTest {

    private static ValidatorFactory factory;
    private static Validator validator;

    @BeforeAll
    static void setUpValidator() {
        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    @AfterAll
    static void closeValidator() {
        factory.close();
    }

    private static final LocalDate ADULT = LocalDate.of(1990, 5, 15);

    private static CreatePartnerRequest create(String mobile, String email, String aadhaar, String pan) {
        return new CreatePartnerRequest("Ravi Patel", ADULT, PartnerGender.MALE, null, mobile, email, 5, aadhaar, pan,
                null, null);
    }

    private static Set<String> invalidFields(Object request) {
        Set<ConstraintViolation<Object>> violations = validator.validate(request);
        return violations.stream().map(v -> v.getPropertyPath().toString()).collect(Collectors.toSet());
    }

    @Test
    void create_friendlyInput_isNormalizedAndAccepted() {
        CreatePartnerRequest request = create(" 9876543210 ", "  Ravi.Patel@Example.COM ", "2345 6789 0123", " abcpe1234f ");

        assertThat(request.mobileNumber()).isEqualTo("9876543210");
        assertThat(request.email()).isEqualTo("ravi.patel@example.com");
        assertThat(request.aadhaarNumber()).isEqualTo("234567890123");
        assertThat(request.panNumber()).isEqualTo("ABCPE1234F");
        assertThat(invalidFields(request)).isEmpty();
    }

    @Test
    void create_wrongFormats_areRejectedPerField() {
        CreatePartnerRequest request = create("+919876543210", "not-an-email", "12345", "ABCCE1234F");

        assertThat(invalidFields(request)).containsExactlyInAnyOrder("mobileNumber", "email", "aadhaarNumber", "panNumber");
    }

    @Test
    void create_companyPan_isRejected_becausePartnersAreIndividuals() {
        // 4th letter C = company; only P (individual) is accepted.
        assertThat(invalidFields(create("9876543210", "a@example.com", "234567890123", "ABCCE1234F")))
                .containsExactly("panNumber");
    }

    @Test
    void create_mobileMustStartWith6To9() {
        assertThat(invalidFields(create("5876543210", "a@example.com", "234567890123", "ABCPE1234F")))
                .containsExactly("mobileNumber");
    }

    @Test
    void create_workExperienceOutside0To70_isRejected() {
        CreatePartnerRequest request = new CreatePartnerRequest("Ravi", ADULT, PartnerGender.MALE, null, "9876543210",
                "a@example.com", 71, "234567890123", "ABCPE1234F", null, null);

        assertThat(invalidFields(request)).containsExactly("workExperienceYears");
    }

    @Test
    void create_nestedAddress_isValidatedToo() {
        PartnerAddressRequest badAddress = new PartnerAddressRequest(" ", null, UUID.randomUUID(), null, "38001");
        CreatePartnerRequest request = new CreatePartnerRequest("Ravi", ADULT, PartnerGender.MALE, null, "9876543210",
                "a@example.com", null, "234567890123", "ABCPE1234F", badAddress, null);

        assertThat(invalidFields(request)).containsExactlyInAnyOrder(
                "permanentAddress.line1", "permanentAddress.cityId", "permanentAddress.pincode");
    }

    @Test
    void create_dateOfBirthAndGender_areRequired_andTheDateMustBeInThePast() {
        CreatePartnerRequest missing = new CreatePartnerRequest("Ravi", null, null, null, "9876543210", null, null,
                "234567890123", "ABCPE1234F", null, null);
        CreatePartnerRequest future = new CreatePartnerRequest("Ravi", LocalDate.now().plusDays(1), PartnerGender.MALE,
                null, "9876543210", null, null, "234567890123", "ABCPE1234F", null, null);

        assertThat(invalidFields(missing)).containsExactlyInAnyOrder("dateOfBirth", "gender");
        assertThat(invalidFields(future)).containsExactly("dateOfBirth");
    }

    /** Email is optional: left out or blank both mean "no email" (stored as NULL, never as ""). */
    @Test
    void create_emailIsOptional_andABlankEmailBecomesNull() {
        CreatePartnerRequest noEmail = create("9876543210", null, "234567890123", "ABCPE1234F");
        CreatePartnerRequest blankEmail = create("9876543210", "   ", "234567890123", "ABCPE1234F");

        assertThat(invalidFields(noEmail)).isEmpty();
        assertThat(blankEmail.email()).isNull();
        assertThat(invalidFields(blankEmail)).isEmpty();
    }

    @Test
    void create_fatherName_isTrimmed_blankBecomesNull_andIsLimitedTo150Characters() {
        CreatePartnerRequest trimmed = new CreatePartnerRequest("Ravi", ADULT, PartnerGender.MALE, "  Ramesh Patel ",
                "9876543210", null, null, "234567890123", "ABCPE1234F", null, null);
        CreatePartnerRequest blank = new CreatePartnerRequest("Ravi", ADULT, PartnerGender.MALE, "   ",
                "9876543210", null, null, "234567890123", "ABCPE1234F", null, null);
        CreatePartnerRequest tooLong = new CreatePartnerRequest("Ravi", ADULT, PartnerGender.MALE, "x".repeat(151),
                "9876543210", null, null, "234567890123", "ABCPE1234F", null, null);

        assertThat(trimmed.fatherName()).isEqualTo("Ramesh Patel");
        assertThat(blank.fatherName()).isNull();
        assertThat(invalidFields(tooLong)).containsExactly("fatherName");
    }

    @Test
    void update_dateOfBirthAndGender_areRequired_emailIsOptional() {
        UpdatePartnerRequest missing = new UpdatePartnerRequest("Ravi", null, null, null, "9876543210", " ", null);

        assertThat(invalidFields(missing)).containsExactlyInAnyOrder("dateOfBirth", "gender");
        assertThat(missing.email()).isNull();
    }

    // ---- Aadhaar e-KYC intake --------------------------------------------------------------------------

    @Test
    void intake_mobileOtp_needsAValidIndianMobile() {
        assertThat(invalidFields(new SendPartnerMobileOtpRequest(" 9876543210 "))).isEmpty();
        assertThat(new SendPartnerMobileOtpRequest(" 9876543210 ").mobileNumber()).isEqualTo("9876543210");
        assertThat(invalidFields(new SendPartnerMobileOtpRequest("+919876543210"))).containsExactly("mobileNumber");
    }

    @Test
    void intake_smsCode_mustBeExactly6Digits() {
        UUID otpId = UUID.randomUUID();

        assertThat(invalidFields(new VerifyPartnerMobileOtpRequest(otpId, " 482913 "))).isEmpty();
        assertThat(invalidFields(new VerifyPartnerMobileOtpRequest(otpId, "48291"))).containsExactly("code");
        assertThat(invalidFields(new VerifyPartnerMobileOtpRequest(otpId, "48291a"))).containsExactly("code");
        assertThat(invalidFields(new VerifyPartnerMobileOtpRequest(null, "482913"))).containsExactly("otpId");
    }

    @Test
    void intake_aadhaarOtp_needsConsent_andA12DigitAadhaar() {
        SendPartnerAadhaarOtpRequest ok = new SendPartnerAadhaarOtpRequest("2345 6789 0123", true);

        assertThat(ok.aadhaarNumber()).isEqualTo("234567890123");
        assertThat(invalidFields(ok)).isEmpty();
        assertThat(invalidFields(new SendPartnerAadhaarOtpRequest("234567890123", false))).containsExactly("consentGiven");
        assertThat(invalidFields(new SendPartnerAadhaarOtpRequest("12345", true))).containsExactly("aadhaarNumber");
    }

    @Test
    void intake_aadhaarOtpVerify_needsTheVerificationIdAndAnOtp() {
        assertThat(invalidFields(new VerifyPartnerAadhaarOtpRequest(UUID.randomUUID(), "123456"))).isEmpty();
        assertThat(invalidFields(new VerifyPartnerAadhaarOtpRequest(null, " "))).containsExactlyInAnyOrder(
                "verificationId", "otp");
    }

    @Test
    void intake_register_needsBothProofsGenderAndPan_andNormalizesLikeTheManualForm() {
        RegisterPartnerFromEkycRequest ok = new RegisterPartnerFromEkycRequest(UUID.randomUUID(), UUID.randomUUID(),
                PartnerGender.FEMALE, "  S/O Ramesh ", "  ", 4, " abcpe1234f ", null, null);
        RegisterPartnerFromEkycRequest missing = new RegisterPartnerFromEkycRequest(null, null, null, null, null, null,
                "ABCCE1234F", null, null);

        assertThat(ok.fatherName()).isEqualTo("S/O Ramesh");
        assertThat(ok.email()).isNull();
        assertThat(ok.panNumber()).isEqualTo("ABCPE1234F");
        assertThat(invalidFields(ok)).isEmpty();
        assertThat(invalidFields(missing)).containsExactlyInAnyOrder("mobileOtpId", "aadhaarVerificationId", "gender",
                "panNumber");
    }

    @Test
    void bankDetail_ifscIsUppercased_andAccountNumberMustBe9To18Digits() {
        UpdatePartnerBankDetailRequest ok = new UpdatePartnerBankDetailRequest("RAVI", "SBI", "3341 2345 678", "sbin0001234");
        UpdatePartnerBankDetailRequest bad = new UpdatePartnerBankDetailRequest("RAVI", "SBI", "12345678", "SBIN1001234");

        assertThat(ok.ifscCode()).isEqualTo("SBIN0001234");
        assertThat(ok.accountNumber()).isEqualTo("33412345678");
        assertThat(invalidFields(ok)).isEmpty();
        assertThat(invalidFields(bad)).containsExactlyInAnyOrder("accountNumber", "ifscCode");
    }

    @Test
    void bulkStatus_moreThan500Ids_isRejected() {
        Set<UUID> tooMany = java.util.stream.Stream.generate(UUID::randomUUID).limit(501).collect(Collectors.toSet());

        assertThat(invalidFields(new BulkUpdatePartnerStatusRequest(tooMany,
                in.anytimework.atwbackend.partner.domain.PartnerStatus.SUSPENDED, "x"))).containsExactly("ids");
    }

    @Test
    void export_moreThan500Ids_isRejected_butNoIdsMeansUseTheFilters() {
        Set<UUID> tooMany = java.util.stream.Stream.generate(UUID::randomUUID).limit(501).collect(Collectors.toSet());
        Set<UUID> max = java.util.stream.Stream.generate(UUID::randomUUID).limit(500).collect(Collectors.toSet());

        assertThat(invalidFields(new PartnerExportRequest(tooMany, null, null, null, null, null, null, null)))
                .containsExactly("ids");
        assertThat(invalidFields(new PartnerExportRequest(max, null, null, null, null, null, null, null))).isEmpty();
        assertThat(invalidFields(new PartnerExportRequest(null, null, null, null, null, null, null, null))).isEmpty();
    }

    @Test
    void links_onboardNeedsTheSubject_noteIsOptionalUpTo500() {
        assertThat(invalidFields(new OnboardPartnerCompanyRequest(UUID.randomUUID(), null))).isEmpty();
        assertThat(invalidFields(new OnboardPartnerCompanyRequest(null, "x".repeat(501))))
                .containsExactlyInAnyOrder("companyId", "note");
        assertThat(invalidFields(new OnboardPartnerWorkerRequest(UUID.randomUUID(), "Referred"))).isEmpty();
        assertThat(invalidFields(new OnboardPartnerWorkerRequest(null, null))).containsExactly("workerId");
    }

    @Test
    void links_transferAndEnd_needAReason() {
        assertThat(invalidFields(new TransferPartnerLinkRequest(UUID.randomUUID(), "Leaving"))).isEmpty();
        assertThat(invalidFields(new TransferPartnerLinkRequest(null, "  ")))
                .containsExactlyInAnyOrder("toPartnerId", "reason");
        assertThat(invalidFields(new EndPartnerLinkRequest("Left ATW"))).isEmpty();
        assertThat(invalidFields(new EndPartnerLinkRequest(null))).containsExactly("reason");
        assertThat(invalidFields(new EndPartnerLinkRequest("x".repeat(501)))).containsExactly("reason");
    }
}
