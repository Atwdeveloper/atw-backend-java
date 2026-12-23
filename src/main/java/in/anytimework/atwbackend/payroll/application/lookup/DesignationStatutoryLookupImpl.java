package in.anytimework.atwbackend.payroll.application.lookup;

import in.anytimework.atwbackend.payroll.statutory.domain.DesignationStatutorySettingRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.UUID;

@Service
@Transactional(readOnly = true)
class DesignationStatutoryLookupImpl implements DesignationStatutoryLookup {

    private final DesignationStatutorySettingRepository switches;
    private final Clock clock;

    DesignationStatutoryLookupImpl(DesignationStatutorySettingRepository switches, Clock clock) {
        this.switches = switches;
        this.clock = clock;
    }

    @Override
    public DesignationStatutorySwitches switchesOn(UUID designationId, LocalDate date) {
        LocalDate on = date != null ? date : LocalDate.now(clock);
        return new DesignationStatutorySwitches(new HashSet<>(switches.findOffCategoryCodes(designationId, on)));
    }
}
