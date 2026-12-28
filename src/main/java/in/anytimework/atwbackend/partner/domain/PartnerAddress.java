package in.anytimework.atwbackend.partner.domain;

import in.anytimework.atwbackend.shared.kernel.Address;
import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;

import java.util.UUID;

/**
 * One of a partner's two addresses (PERMANENT or CURRENT, at most one of each). Same shape as
 * {@code WorkerAddress}, reusing the shared {@link Address} embeddable, with one difference: a partner address
 * is always complete (line1, state, city and pincode are NOT NULL in V82), so it is created with its values
 * instead of empty. Plain text, by the same decision as every other address table.
 */
@Getter
@Entity
@Table(name = "partner_address")
public class PartnerAddress extends BaseEntity {

    @Column(name = "partner_id", nullable = false)
    private UUID partnerId;

    @Enumerated(EnumType.STRING)
    @Column(name = "address_type", nullable = false, length = 20)
    private PartnerAddressType addressType;

    @Embedded
    private Address address;

    protected PartnerAddress() {
        // required by JPA
    }

    public PartnerAddress(UUID partnerId, PartnerAddressType addressType, String line1, String line2,
                          UUID stateId, UUID cityId, String pincode) {
        this.partnerId = partnerId;
        this.addressType = addressType;
        this.address = new Address(line1, line2, stateId, cityId, pincode);
    }

    public void update(String line1, String line2, UUID stateId, UUID cityId, String pincode) {
        this.address.update(line1, line2, stateId, cityId, pincode);
    }
}
