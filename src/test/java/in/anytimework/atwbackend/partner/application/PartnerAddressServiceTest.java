package in.anytimework.atwbackend.partner.application;

import in.anytimework.atwbackend.masterdata.application.lookup.GeographyLookupService;
import in.anytimework.atwbackend.partner.domain.Partner;
import in.anytimework.atwbackend.partner.domain.PartnerAddress;
import in.anytimework.atwbackend.partner.domain.PartnerAddressRepository;
import in.anytimework.atwbackend.partner.domain.PartnerAddressType;
import in.anytimework.atwbackend.partner.domain.PartnerRepository;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Unit tests for {@link PartnerAddressService}: one slot per type, and the city must belong to the state. */
class PartnerAddressServiceTest {

    private static final UUID PARTNER_ID = UUID.randomUUID();
    private static final UUID STATE_ID = UUID.randomUUID();
    private static final UUID CITY_ID = UUID.randomUUID();

    private final PartnerRepository partners = mock(PartnerRepository.class);
    private final PartnerAddressRepository addresses = mock(PartnerAddressRepository.class);
    private final GeographyLookupService geography = mock(GeographyLookupService.class);

    private PartnerAddressService service() {
        return new PartnerAddressService(partners, addresses, geography);
    }

    @BeforeEach
    void setUp() {
        Partner partner = PartnerTestData.partner("PRT0000001", "Ravi", "9876543210", "ravi@example.com", null);
        ReflectionTestUtils.setField(partner, "id", PARTNER_ID);
        when(partners.findByIdForUpdate(PARTNER_ID)).thenReturn(Optional.of(partner));
        when(partners.existsById(PARTNER_ID)).thenReturn(true);
        when(geography.stateExists(STATE_ID)).thenReturn(true);
        when(geography.cityExists(CITY_ID)).thenReturn(true);
        when(geography.cityBelongsToState(CITY_ID, STATE_ID)).thenReturn(true);
        when(addresses.saveAndFlush(any(PartnerAddress.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    private static PartnerAddressInput input(String line1) {
        return new PartnerAddressInput(line1, null, STATE_ID, CITY_ID, "380015");
    }

    @Test
    void upsert_emptySlot_createsTheAddress() {
        when(addresses.findByPartnerIdAndAddressType(PARTNER_ID, PartnerAddressType.CURRENT)).thenReturn(Optional.empty());

        PartnerAddressView view = service().upsert(PARTNER_ID, PartnerAddressType.CURRENT, input(" New road "));

        assertThat(view.addressType()).isEqualTo(PartnerAddressType.CURRENT);
        assertThat(view.line1()).isEqualTo("New road");
        assertThat(view.cityId()).isEqualTo(CITY_ID);
    }

    @Test
    void upsert_filledSlot_replacesTheSameRow() {
        PartnerAddress existing = new PartnerAddress(PARTNER_ID, PartnerAddressType.PERMANENT, "Old road", null,
                STATE_ID, CITY_ID, "380001");
        when(addresses.findByPartnerIdAndAddressType(PARTNER_ID, PartnerAddressType.PERMANENT))
                .thenReturn(Optional.of(existing));

        service().upsert(PARTNER_ID, PartnerAddressType.PERMANENT, input("New road"));

        verify(addresses).saveAndFlush(existing);
        assertThat(existing.getAddress().getLine1()).isEqualTo("New road");
        assertThat(existing.getAddress().getPincode()).isEqualTo("380015");
    }

    @Test
    void cityOfAnotherState_isRejected_andNothingIsSaved() {
        when(geography.cityBelongsToState(CITY_ID, STATE_ID)).thenReturn(false);

        assertThatThrownBy(() -> service().upsert(PARTNER_ID, PartnerAddressType.CURRENT, input("Road")))
                .isInstanceOf(ValidationException.class).hasMessageContaining("does not belong");
        verify(addresses, never()).saveAndFlush(any());
    }

    @Test
    void unknownStateOrCity_isRejected() {
        when(geography.stateExists(STATE_ID)).thenReturn(false);
        assertThatThrownBy(() -> service().validate(input("Road")))
                .isInstanceOf(ValidationException.class).hasMessage("Unknown state.");

        when(geography.stateExists(STATE_ID)).thenReturn(true);
        when(geography.cityExists(CITY_ID)).thenReturn(false);
        assertThatThrownBy(() -> service().validate(input("Road")))
                .isInstanceOf(ValidationException.class).hasMessage("Unknown city.");
    }

    @Test
    void get_slotNotFilledYet_isNotFound() {
        when(addresses.findByPartnerIdAndAddressType(PARTNER_ID, PartnerAddressType.CURRENT)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service().get(PARTNER_ID, PartnerAddressType.CURRENT))
                .isInstanceOf(ResourceNotFoundException.class).hasMessageContaining("no CURRENT address");
    }
}
