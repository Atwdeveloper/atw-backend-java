package in.anytimework.atwbackend.partner;

// S4-PARKED import in.anytimework.atwbackend.document.FileStorageTestConfig;
import in.anytimework.atwbackend.partner.api.admin.AdminPartnerLinkController;
import in.anytimework.atwbackend.partner.api.admin.dto.EndPartnerLinkRequest;
import in.anytimework.atwbackend.partner.api.admin.dto.OnboardPartnerCompanyRequest;
import in.anytimework.atwbackend.partner.api.admin.dto.OnboardPartnerWorkerRequest;
import in.anytimework.atwbackend.partner.api.admin.dto.TransferPartnerLinkRequest;
import in.anytimework.atwbackend.identity.api.role.dto.AdminRoleResponse;
import in.anytimework.atwbackend.identity.api.role.dto.CreateAdminRoleRequest;
import in.anytimework.atwbackend.identity.api.staff.dto.AdminStaffResponse;
import in.anytimework.atwbackend.identity.api.staff.dto.CreateAdminStaffRequest;
import in.anytimework.atwbackend.identity.application.AdminRoleService;
import in.anytimework.atwbackend.identity.application.AdminStaffService;
import in.anytimework.atwbackend.identity.domain.AdminUser;
import in.anytimework.atwbackend.identity.domain.AdminUserRepository;
import in.anytimework.atwbackend.partner.api.admin.AdminPartnerCommissionRuleController;
import in.anytimework.atwbackend.partner.api.admin.AdminPartnerController;
// S4-PARKED import in.anytimework.atwbackend.partner.api.admin.AdminPartnerDocumentController;
import in.anytimework.atwbackend.partner.api.admin.AdminPartnerIntakeController;
import in.anytimework.atwbackend.partner.api.admin.AdminPartnerProfileController;
import in.anytimework.atwbackend.partner.api.admin.AdminPartnerRuleAssignmentController;
import in.anytimework.atwbackend.partner.api.admin.dto.ApplyRuleToPartnersRequest;
import in.anytimework.atwbackend.partner.api.admin.dto.AssignPartnerRuleRequest;
import in.anytimework.atwbackend.partner.api.admin.dto.BulkUpdatePartnerStatusRequest;
import in.anytimework.atwbackend.partner.api.admin.dto.CancelPartnerRuleAssignmentRequest;
import in.anytimework.atwbackend.partner.api.admin.dto.CreatePartnerRequest;
import in.anytimework.atwbackend.partner.api.admin.dto.PartnerAddressRequest;
import in.anytimework.atwbackend.partner.api.admin.dto.PartnerExportRequest;
import in.anytimework.atwbackend.partner.api.admin.dto.PartnerResponse;
import in.anytimework.atwbackend.partner.api.admin.dto.PartnerRuleAssignmentResponse;
import in.anytimework.atwbackend.partner.api.admin.dto.RegisterPartnerFromEkycRequest;
import in.anytimework.atwbackend.partner.api.admin.dto.SendPartnerAadhaarOtpRequest;
import in.anytimework.atwbackend.partner.api.admin.dto.SendPartnerMobileOtpRequest;
import in.anytimework.atwbackend.partner.api.admin.dto.UpdatePartnerBankDetailRequest;
import in.anytimework.atwbackend.partner.api.admin.dto.UpdatePartnerKycRequest;
import in.anytimework.atwbackend.partner.api.admin.dto.UpdatePartnerRequest;
import in.anytimework.atwbackend.partner.api.admin.dto.UpdatePartnerStatusRequest;
import in.anytimework.atwbackend.partner.api.admin.dto.VerifyPartnerAadhaarOtpRequest;
import in.anytimework.atwbackend.partner.api.admin.dto.VerifyPartnerBankDetailRequest;
import in.anytimework.atwbackend.partner.api.admin.dto.VerifyPartnerMobileOtpRequest;
import in.anytimework.atwbackend.partner.application.CreatePartnerCommissionRuleCommand;
import in.anytimework.atwbackend.partner.application.PartnerCommissionRuleService;
import in.anytimework.atwbackend.partner.application.PartnerCommissionRuleView;
import in.anytimework.atwbackend.partner.domain.PartnerAddressType;
import in.anytimework.atwbackend.partner.domain.PartnerBankVerificationMethod;
// S4-PARKED import in.anytimework.atwbackend.partner.domain.PartnerDocumentType;
import in.anytimework.atwbackend.partner.domain.PartnerGender;
import in.anytimework.atwbackend.partner.domain.PartnerStatus;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
// S4-PARKED import org.springframework.context.annotation.Import;
// S4-PARKED import org.springframework.http.HttpHeaders;
// S4-PARKED import org.springframework.http.ResponseEntity;
import org.springframework.data.domain.PageRequest;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Proves the Slice 2 and 2b endpoints' access rules on the real, Spring-proxied controller beans (same approach as
 * {@code AdminPartnerCommissionRuleAuthorizationIntegrationTest}). {@code @PreAuthorize} runs before the method
 * body, so a denied call never reaches the database and its ids can be placeholders. Creating the staff roles also
 * proves V92 seeded every new permission code (role creation only accepts known codes).
 */
@SpringBootTest
@ActiveProfiles("test")
// S4-PARKED @Import(FileStorageTestConfig.class)
class AdminPartnerAuthorizationIntegrationTest {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String[] ALL_PARTNER_PERMISSIONS = {"partner.view", "partner.create", "partner.edit",
            "partner.verify", "partner.manage_status", "partner.view_sensitive", "partner.export",
            "partner.manage_links"};

    @Autowired
    private AdminPartnerController partnerController;
    @Autowired
    private AdminPartnerProfileController profileController;
    @Autowired
    private AdminPartnerIntakeController intakeController;
    @Autowired
    private AdminPartnerRuleAssignmentController assignmentController;
    @Autowired
    private AdminPartnerLinkController linkController;
    // S4-PARKED @Autowired
    // S4-PARKED private AdminPartnerDocumentController documentController;
    @Autowired
    private AdminPartnerCommissionRuleController ruleController;
    @Autowired
    private PartnerCommissionRuleService ruleService;
    @Autowired
    private AdminUserRepository adminUsers;
    @Autowired
    private AdminRoleService roleService;
    @Autowired
    private AdminStaffService staffService;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private JwtAuthenticationConverter jwtAuthenticationConverter;

    @BeforeEach
    void makeOwnDefaultRule() {
        PartnerCommissionRuleView rule = ruleService.create(new CreatePartnerCommissionRuleCommand(
                "Authz partner default " + unique(), null, new BigDecimal("10.00"), new BigDecimal("10.00"), null));
        ruleService.makeDefault(rule.id());
    }

    // ---- helpers (same as the S1 authorization test) ---------------------------------------------------

    private static String unique() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private static String digits(int count) {
        StringBuilder value = new StringBuilder();
        for (int i = 0; i < count; i++) {
            value.append(RANDOM.nextInt(10));
        }
        return value.toString();
    }

    private static char letter() {
        return (char) ('A' + RANDOM.nextInt(26));
    }

    private <T> T actingAs(UUID adminId, Supplier<T> action) {
        AdminUser admin = adminUsers.findById(adminId).orElseThrow();
        List<String> authorityCodes = admin.isSuperAdmin() ? List.of("SUPER_ADMIN") : adminUsers.findPermissionCodes(adminId);
        Jwt jwt = Jwt.withTokenValue("test")
                .header("alg", "none")
                .claim("sub", adminId.toString())
                .claim("super_admin", admin.isSuperAdmin())
                .claim("authorities", authorityCodes)
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300))
                .build();
        Authentication authentication = jwtAuthenticationConverter.convert(jwt);
        SecurityContextHolder.getContext().setAuthentication(authentication);
        try {
            return action.get();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private void actingAs(UUID adminId, Runnable action) {
        actingAs(adminId, () -> {
            action.run();
            return null;
        });
    }

    private UUID createSuperAdmin() {
        return adminUsers.save(new AdminUser("partner-authz-actor-" + unique(),
                "partner-authz-actor-" + unique() + "@example.com", passwordEncoder.encode("Whatever@123"),
                "Setup Actor", null, true, false)).getId();
    }

    private UUID createStaffWithPermissions(String... codes) {
        UUID setupActor = createSuperAdmin();
        AdminRoleResponse role = actingAs(setupActor, () -> roleService.create(
                new CreateAdminRoleRequest("Partner Authz Test " + unique(), null, List.of(codes)), "127.0.0.1", "JUnit"));
        AdminStaffResponse staff = actingAs(setupActor, () -> staffService.create(
                new CreateAdminStaffRequest(null, "partner-authz-staff-" + unique() + "@example.com", "Authz Actor", null,
                        List.of(role.id())), "127.0.0.1", "JUnit"));
        return staff.id();
    }

    private static CreatePartnerRequest aCreateRequest(String aadhaar) {
        String pan = "" + letter() + letter() + letter() + 'P' + letter() + digits(4) + letter();
        return new CreatePartnerRequest("Authz Partner " + unique(), LocalDate.of(1990, 5, 15), PartnerGender.MALE,
                null, "9" + digits(9), "partner-authz-" + unique() + "@example.com", 2, aadhaar, pan, null, null);
    }

    private PartnerResponse partnerCreatedBySuperAdmin(String aadhaar) {
        return actingAs(createSuperAdmin(), () -> partnerController.create(aCreateRequest(aadhaar)).data());
    }

    private static UpdatePartnerKycRequest aKycRequest() {
        return new UpdatePartnerKycRequest("2" + digits(11), "ABCPE" + digits(4) + "F");
    }

    private static UpdatePartnerBankDetailRequest aBankRequest() {
        return new UpdatePartnerBankDetailRequest("AUTHZ HOLDER", "Authz Bank", "123456789012", "SBIN0001234");
    }

    // ---- tests ---------------------------------------------------------------------------------------

    @Test
    void withoutAnyPermission_evenReadingIsRejected() {
        UUID nobody = createStaffWithPermissions();
        UUID placeholder = UUID.randomUUID();

        actingAs(nobody, () -> {
            assertThatThrownBy(() -> partnerController.list(null, null, null, null, null, null, null, PageRequest.of(0, 20)))
                    .isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> partnerController.get(placeholder)).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> partnerController.filterOptions()).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> assignmentController.list(placeholder)).isInstanceOf(AccessDeniedException.class);
            // S4-PARKED assertThatThrownBy(() -> documentController.list(placeholder)).isInstanceOf(AccessDeniedException.class);
        });
    }

    @Test
    void viewer_canReadEverything_butChangeNothing() {
        PartnerResponse partner = partnerCreatedBySuperAdmin("2" + digits(11));
        UUID viewer = createStaffWithPermissions("partner.view");
        UUID placeholder = UUID.randomUUID();

        actingAs(viewer, () -> {
            assertThat(partnerController.get(partner.id()).data().id()).isEqualTo(partner.id());
            assertThat(partnerController.list(null, partner.partnerCode(), null, null, null, null, null,
                    PageRequest.of(0, 20)).data().totalElements()).isEqualTo(1);
            assertThat(partnerController.statusHistory(partner.id(), PageRequest.of(0, 10)).data().content()).hasSize(1);
            assertThat(assignmentController.list(partner.id()).data()).hasSize(1);
            assertThat(partnerController.filterOptions().data()).isNotNull();
            // S4-PARKED assertThat(documentController.list(partner.id()).data().documents()).isEmpty();
            // Passing authorization, then failing on data, proves the permission check let the viewer in.
            assertThatThrownBy(() -> profileController.getAddress(partner.id(), PartnerAddressType.CURRENT))
                    .isInstanceOf(ResourceNotFoundException.class);

            assertThatThrownBy(() -> partnerController.create(aCreateRequest("2" + digits(11))))
                    .isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> partnerController.update(placeholder,
                    new UpdatePartnerRequest("X", LocalDate.of(1990, 5, 15),
                    PartnerGender.MALE, null, "9876543210", "x@example.com", null))).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> partnerController.updateStatus(placeholder,
                    new UpdatePartnerStatusRequest(PartnerStatus.SUSPENDED, "x"))).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> partnerController.bulkUpdateStatus(new BulkUpdatePartnerStatusRequest(
                    Set.of(placeholder), PartnerStatus.SUSPENDED, "x"))).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> partnerController.export(new PartnerExportRequest(null, null, null, null, null,
                    null, null, null))).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> profileController.putAddress(placeholder, PartnerAddressType.CURRENT,
                    new PartnerAddressRequest("x", null, placeholder, placeholder, "380015")))
                    .isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> profileController.updateKyc(placeholder, aKycRequest())).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> profileController.verifyKyc(placeholder)).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> profileController.putBankDetail(placeholder, aBankRequest()))
                    .isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> profileController.verifyBankDetail(placeholder,
                    new VerifyPartnerBankDetailRequest(PartnerBankVerificationMethod.PASSBOOK))).isInstanceOf(AccessDeniedException.class);
            // S4-PARKED assertThatThrownBy(() -> documentController.upload(placeholder, PartnerDocumentType.PAN_CARD,
            // S4-PARKED         PartnerTestFiles.jpegPart("pan.jpg"))).isInstanceOf(AccessDeniedException.class);
            // S4-PARKED assertThatThrownBy(() -> documentController.remove(placeholder, PartnerDocumentType.PAN_CARD))
            // S4-PARKED         .isInstanceOf(AccessDeniedException.class);
            // S4-PARKED assertThatThrownBy(() -> documentController.open(placeholder, PartnerDocumentType.PAN_CARD))
            // S4-PARKED         .isInstanceOf(AccessDeniedException.class);
        });
    }

    @Test
    void editingAndVerifying_areSeparatePermissions() {
        PartnerResponse partner = partnerCreatedBySuperAdmin("2" + digits(11));
        UUID editor = createStaffWithPermissions("partner.edit");
        UUID verifier = createStaffWithPermissions("partner.verify");

        actingAs(editor, () -> {
            assertThat(profileController.putBankDetail(partner.id(), aBankRequest()).data().verified()).isFalse();
            // S4-PARKED // Slice 4: the documents Verify KYC and PASSBOOK need - uploading them is an edit.
            // S4-PARKED for (PartnerDocumentType type : PartnerDocumentType.values()) {
            // S4-PARKED     documentController.upload(partner.id(), type, PartnerTestFiles.jpegPart(type + ".jpg"));
            // S4-PARKED }
            assertThatThrownBy(() -> profileController.verifyKyc(partner.id())).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> profileController.verifyBankDetail(partner.id(),
                    new VerifyPartnerBankDetailRequest(PartnerBankVerificationMethod.PASSBOOK))).isInstanceOf(AccessDeniedException.class);
        });
        actingAs(verifier, () -> {
            assertThat(profileController.verifyKyc(partner.id()).data().verified()).isTrue();
            assertThat(profileController.verifyBankDetail(partner.id(),
                    new VerifyPartnerBankDetailRequest(PartnerBankVerificationMethod.PASSBOOK)).data().verified()).isTrue();
            assertThatThrownBy(() -> profileController.putBankDetail(partner.id(), aBankRequest()))
                    .isInstanceOf(AccessDeniedException.class);
            // S4-PARKED assertThatThrownBy(() -> documentController.remove(partner.id(), PartnerDocumentType.PAN_CARD))
            // S4-PARKED         .isInstanceOf(AccessDeniedException.class);
        });
    }

    // S4-PARKED-NOTE: partner documents (slice 4) are parked - see docs/partner-module-guide.md section 7.
    // S4-PARKED /** The images show the full Aadhaar / PAN number, so opening one needs view_sensitive; the list does not. */
    // S4-PARKED @Test
    // S4-PARKED void documents_listNeedsView_butOpeningAFileNeedsViewSensitive() {
    // S4-PARKED     PartnerResponse partner = partnerCreatedBySuperAdmin("2" + digits(11));
    // S4-PARKED     UUID editor = createStaffWithPermissions("partner.edit");
    // S4-PARKED     UUID viewer = createStaffWithPermissions("partner.view");
    // S4-PARKED     UUID sensitiveViewer = createStaffWithPermissions("partner.view", "partner.view_sensitive");
    // S4-PARKED     actingAs(editor, () -> documentController.upload(partner.id(), PartnerDocumentType.PAN_CARD,
    // S4-PARKED             PartnerTestFiles.jpegPart("my pan.jpg")));
    // S4-PARKED
    // S4-PARKED     actingAs(viewer, () -> {
    // S4-PARKED         assertThat(documentController.list(partner.id()).data().documents()).singleElement()
    // S4-PARKED                 .satisfies(document -> assertThat(document.fileName()).isEqualTo("my pan.jpg"));
    // S4-PARKED         assertThatThrownBy(() -> documentController.open(partner.id(), PartnerDocumentType.PAN_CARD))
    // S4-PARKED                 .isInstanceOf(AccessDeniedException.class);
    // S4-PARKED     });
    // S4-PARKED     ResponseEntity<byte[]> file = actingAs(sensitiveViewer,
    // S4-PARKED             () -> documentController.open(partner.id(), PartnerDocumentType.PAN_CARD));
    // S4-PARKED
    // S4-PARKED     assertThat(file.getBody()).isEqualTo(PartnerTestFiles.JPEG);
    // S4-PARKED     assertThat(file.getHeaders().getContentType()).hasToString("image/jpeg");
    // S4-PARKED     assertThat(file.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION))
    // S4-PARKED             .isEqualTo("inline; filename=\"" + partner.partnerCode() + "-PAN_CARD.jpg\"");
    // S4-PARKED     assertThat(file.getHeaders().getCacheControl()).isEqualTo("no-store");
    // S4-PARKED     assertThat(file.getHeaders().getFirst("X-Content-Type-Options")).isEqualTo("nosniff");
    // S4-PARKED }

    @Test
    void unmaskedNumbers_needViewSensitive() {
        String aadhaar = "2" + digits(11);
        PartnerResponse partner = partnerCreatedBySuperAdmin(aadhaar);
        UUID viewer = createStaffWithPermissions("partner.view");
        UUID sensitiveViewer = createStaffWithPermissions("partner.view", "partner.view_sensitive");

        String masked = actingAs(viewer, () -> partnerController.get(partner.id()).data().kyc().aadhaarNumber());
        String unmasked = actingAs(sensitiveViewer, () -> partnerController.get(partner.id()).data().kyc().aadhaarNumber());

        assertThat(masked).isEqualTo("********" + aadhaar.substring(8));
        assertThat(unmasked).isEqualTo(aadhaar);
    }

    @Test
    void statusChangesAndExport_eachNeedTheirOwnPermission() {
        PartnerResponse partner = partnerCreatedBySuperAdmin("2" + digits(11));
        UUID statusManager = createStaffWithPermissions("partner.manage_status");
        UUID exporter = createStaffWithPermissions("partner.export");

        PartnerResponse rejected = actingAs(statusManager, () -> partnerController.updateStatus(partner.id(),
                new UpdatePartnerStatusRequest(PartnerStatus.REJECTED, "Authz test")).data());
        byte[] file = actingAs(exporter, () -> partnerController.export(new PartnerExportRequest(Set.of(partner.id()),
                null, null, null, null, null, null, null)).getBody());

        assertThat(rejected.status()).isEqualTo(PartnerStatus.REJECTED);
        assertThat(file).isNotEmpty();
        actingAs(exporter, () -> assertThatThrownBy(() -> partnerController.updateStatus(partner.id(),
                new UpdatePartnerStatusRequest(PartnerStatus.PENDING_APPROVAL, null))).isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void ruleChanges_areSuperAdminOnly_evenWithEveryPartnerPermission() {
        PartnerResponse partner = partnerCreatedBySuperAdmin("2" + digits(11));
        UUID allPermissions = createStaffWithPermissions(ALL_PARTNER_PERMISSIONS);
        UUID superAdmin = createSuperAdmin();
        PartnerCommissionRuleView gold = ruleService.create(new CreatePartnerCommissionRuleCommand("Authz gold " + unique(),
                null, new BigDecimal("12.00"), new BigDecimal("8.00"), null));
        LocalDate nextWeek = LocalDate.now().plusDays(7);
        UUID placeholder = UUID.randomUUID();

        actingAs(allPermissions, () -> {
            assertThatThrownBy(() -> assignmentController.assign(partner.id(),
                    new AssignPartnerRuleRequest(gold.id(), nextWeek, "x"))).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> assignmentController.cancel(partner.id(), placeholder,
                    new CancelPartnerRuleAssignmentRequest("x"))).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> ruleController.applyToPartners(gold.id(),
                    new ApplyRuleToPartnersRequest(nextWeek, "x"))).isInstanceOf(AccessDeniedException.class);
            // Previewing is a read, so partner.view is enough.
            assertThat(ruleController.previewImpact(gold.id(), nextWeek).data().ruleId()).isEqualTo(gold.id());
        });

        PartnerRuleAssignmentResponse scheduled = actingAs(superAdmin, () -> assignmentController.assign(partner.id(),
                new AssignPartnerRuleRequest(gold.id(), nextWeek, "Authz upgrade")).data());
        assertThat(scheduled.commissionRuleId()).isEqualTo(gold.id());
        assertThat(scheduled.assignedBy().id()).isEqualTo(superAdmin);
    }

    /** Both ways of adding a partner - the manual form and the Aadhaar e-KYC wizard - need partner.create. */
    @Test
    void addingThroughAadhaarEkyc_needsPartnerCreate_likeTheManualForm() {
        UUID viewerAndEditor = createStaffWithPermissions("partner.view", "partner.edit");
        UUID creator = createStaffWithPermissions("partner.create");
        UUID placeholder = UUID.randomUUID();
        MockHttpServletRequest http = new MockHttpServletRequest();
        // A random client IP: the IP is a rate-limit key, and the test database and Redis are shared between runs.
        http.setRemoteAddr("10." + RANDOM.nextInt(256) + "." + RANDOM.nextInt(256) + "." + RANDOM.nextInt(256));
        RegisterPartnerFromEkycRequest register = new RegisterPartnerFromEkycRequest(placeholder, placeholder,
                PartnerGender.MALE, null, null, null, "ABCPE1234F", null, null);

        actingAs(viewerAndEditor, () -> {
            assertThatThrownBy(() -> intakeController.sendMobileOtp(new SendPartnerMobileOtpRequest("9" + digits(9)),
                    http)).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> intakeController.verifyMobileOtp(new VerifyPartnerMobileOtpRequest(placeholder,
                    "123456"))).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> intakeController.sendAadhaarOtp(new SendPartnerAadhaarOtpRequest("2" + digits(11),
                    true), http)).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> intakeController.verifyAadhaarOtp(new VerifyPartnerAadhaarOtpRequest(placeholder,
                    "123456"))).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> intakeController.register(register)).isInstanceOf(AccessDeniedException.class);
        });

        actingAs(creator, () -> {
            assertThat(intakeController.sendMobileOtp(new SendPartnerMobileOtpRequest("9" + digits(9)), http)
                    .data().otpId()).isNotNull();
            assertThat(intakeController.sendAadhaarOtp(new SendPartnerAadhaarOtpRequest("2" + digits(11), true), http)
                    .data().verificationId()).isNotNull();
            // Passing authorization, then failing on data (unknown ids), proves the permission check let them in.
            assertThatThrownBy(() -> intakeController.verifyMobileOtp(new VerifyPartnerMobileOtpRequest(placeholder,
                    "123456"))).isInstanceOf(ValidationException.class);
            assertThatThrownBy(() -> intakeController.verifyAadhaarOtp(new VerifyPartnerAadhaarOtpRequest(placeholder,
                    "123456"))).isInstanceOf(ValidationException.class);
            assertThatThrownBy(() -> intakeController.register(register)).isInstanceOf(BusinessRuleException.class);
        });
    }

    // ---- Slice 3: company and worker links -------------------------------------------------------------

    @Test
    void links_viewerCanReadThem_butOnlyManageLinksCanChangeThem() {
        UUID viewer = createStaffWithPermissions("partner.view");
        UUID placeholder = UUID.randomUUID();
        PageRequest page = PageRequest.of(0, 20);
        actingAs(viewer, () -> {
            assertThatThrownBy(() -> linkController.listCompanyLinks(placeholder, null, page))
                    .isInstanceOf(ResourceNotFoundException.class);
            assertThatThrownBy(() -> linkController.listWorkerLinks(placeholder, true, page))
                    .isInstanceOf(ResourceNotFoundException.class);
            assertThat(linkController.companyHistory(placeholder).data()).isEmpty();
            assertThat(linkController.workerHistory(placeholder).data()).isEmpty();

            assertThatThrownBy(() -> linkController.onboardCompany(placeholder,
                    new OnboardPartnerCompanyRequest(placeholder, null))).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> linkController.onboardWorker(placeholder,
                    new OnboardPartnerWorkerRequest(placeholder, null))).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> linkController.transferCompanyLink(placeholder,
                    new TransferPartnerLinkRequest(placeholder, "x"))).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> linkController.transferWorkerLink(placeholder,
                    new TransferPartnerLinkRequest(placeholder, "x"))).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> linkController.endCompanyLink(placeholder, new EndPartnerLinkRequest("x")))
                    .isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> linkController.endWorkerLink(placeholder, new EndPartnerLinkRequest("x")))
                    .isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> linkController.transferAll(placeholder,
                    new TransferPartnerLinkRequest(placeholder, "x"))).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> linkController.endAll(placeholder, new EndPartnerLinkRequest("x")))
                    .isInstanceOf(AccessDeniedException.class);
        });
    }

    @Test
    void links_manageLinksAloneReachesTheService_butCannotRead() {
        UUID manager = createStaffWithPermissions("partner.manage_links");
        UUID placeholder = UUID.randomUUID();
        actingAs(manager, () -> {
            // Past @PreAuthorize: the service answers "not found" for the placeholder ids.
            assertThatThrownBy(() -> linkController.onboardCompany(placeholder,
                    new OnboardPartnerCompanyRequest(placeholder, null))).isInstanceOf(ResourceNotFoundException.class);
            assertThatThrownBy(() -> linkController.endWorkerLink(placeholder, new EndPartnerLinkRequest("x")))
                    .isInstanceOf(ResourceNotFoundException.class);
            assertThatThrownBy(() -> linkController.endAll(placeholder, new EndPartnerLinkRequest("x")))
                    .isInstanceOf(ResourceNotFoundException.class);

            assertThatThrownBy(() -> linkController.listCompanyLinks(placeholder, null, PageRequest.of(0, 20)))
                    .isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> linkController.companyHistory(placeholder))
                    .isInstanceOf(AccessDeniedException.class);
        });
    }
}
