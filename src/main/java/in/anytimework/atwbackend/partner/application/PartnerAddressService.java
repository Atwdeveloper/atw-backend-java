package in.anytimework.atwbackend.partner.application;

import in.anytimework.atwbackend.masterdata.application.lookup.GeographyLookupService;
import in.anytimework.atwbackend.partner.domain.PartnerAddress;
import in.anytimework.atwbackend.partner.domain.PartnerAddressRepository;
import in.anytimework.atwbackend.partner.domain.PartnerAddressType;
import in.anytimework.atwbackend.partner.domain.PartnerRepository;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/**
 * A partner's two addresses (PERMANENT, CURRENT), one fixed slot each - the same shape as worker's
 * {@code GET/PUT .../address/{type}}. Setting a slot that is empty creates it; setting a filled slot replaces it.
 *
 * <p>Every address must point at a real state and a real city <em>of that state</em>. The state/city
 * foreign keys in V92 only prove each id exists on its own; "the city belongs to the state" is checked here
 * through masterdata's public {@link GeographyLookupService} (never its repositories - module boundary).</p>
 */
@Service
public class PartnerAddressService {

    private final PartnerRepository partners;
    private final PartnerAddressRepository addresses;
    private final GeographyLookupService geography;

    PartnerAddressService(PartnerRepository partners, PartnerAddressRepository addresses,
                          GeographyLookupService geography) {
        this.partners = partners;
        this.addresses = addresses;
        this.geography = geography;
    }

    @Transactional(readOnly = true)
    public PartnerAddressView get(UUID partnerId, PartnerAddressType type) {
        PartnerChecks.requireExists(partners, partnerId);
        return addresses.findByPartnerIdAndAddressType(partnerId, type)
                .map(PartnerViewAssembler::toAddressView)
                .orElseThrow(() -> new ResourceNotFoundException("This partner has no " + type + " address yet."));
    }

    /** Creates or replaces one address slot. A TERMINATED partner is read-only (422). */
    @Transactional
    public PartnerAddressView upsert(UUID partnerId, PartnerAddressType type, PartnerAddressInput input) {
        PartnerChecks.lockEditable(partners, partnerId);
        validate(input);
        String line1 = input.line1().strip();
        String line2 = PartnerChecks.blankToNull(input.line2());
        PartnerAddress address = addresses.findByPartnerIdAndAddressType(partnerId, type)
                .map(existing -> {
                    existing.update(line1, line2, input.stateId(), input.cityId(), input.pincode());
                    return existing;
                })
                .orElseGet(() -> new PartnerAddress(partnerId, type, line1, line2, input.stateId(), input.cityId(),
                        input.pincode()));
        return PartnerViewAssembler.toAddressView(addresses.saveAndFlush(address));
    }

    /** Package-private: {@code PartnerService.create} validates the addresses given at registration the same way. */
    void validate(PartnerAddressInput input) {
        if (!geography.stateExists(input.stateId())) {
            throw new ValidationException("Unknown state.");
        }
        if (!geography.cityExists(input.cityId())) {
            throw new ValidationException("Unknown city.");
        }
        if (!geography.cityBelongsToState(input.cityId(), input.stateId())) {
            throw new ValidationException("The selected city does not belong to the selected state.");
        }
    }
}
