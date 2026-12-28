package in.anytimework.atwbackend.partner.application;

import in.anytimework.atwbackend.partner.domain.PartnerGender;

import java.time.LocalDate;
import java.util.UUID;

/**
 * What a successful Aadhaar e-KYC returned, to pre-fill the "add partner" form.
 *
 * <ul>
 *   <li>{@code fullName} and {@code dateOfBirth} are LOCKED: the registration takes them from the server, so the
 *       form shows them read-only.</li>
 *   <li>Everything else is a suggestion the admin may change: {@code gender} is the provider's value mapped to
 *       MALE/FEMALE/OTHER (null when it could not be mapped - the admin picks), {@code genderAsProvided} is the
 *       raw value; {@code fatherName} is UIDAI's "care of" text exactly as returned (e.g. "S/O: Ramesh Patel");
 *       {@code stateId}/{@code cityId} are null when the names did not match masterdata exactly.</li>
 * </ul>
 * There is no photo: the developer decided (2026-12-24) not to keep one, so the UI shows the name instead.
 */
public record PartnerAadhaarVerificationView(
        UUID verificationId,
        String fullName,
        LocalDate dateOfBirth,
        PartnerGender gender,
        String genderAsProvided,
        String fatherName,
        String addressLine1,
        String addressLine2,
        String pincode,
        String stateName,
        UUID stateId,
        String districtName,
        UUID cityId
) {
}
