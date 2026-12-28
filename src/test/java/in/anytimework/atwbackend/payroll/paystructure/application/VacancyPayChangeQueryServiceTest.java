package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.identity.application.lookup.AdminActorLookupService;
import in.anytimework.atwbackend.payroll.paystructure.application.VacancyPayChangeQueryService.NoticeFacts;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureVersion;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureVersionRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayChange;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayChangeKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayChangeRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayChangeScope;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayChangeStatus;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.kernel.ActorRef;
import in.anytimework.atwbackend.shared.kernel.ActorType;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Pure unit tests for {@link VacancyPayChangeQueryService} (payroll redesign step 2e): what the change notices say
 * about a move and a lock break (title, lines, still live, the changed vacancies only), how a lock break's value lines
 * read, and the view of one change (who saved and who cancelled it, by name; the version number; the details read
 * back). The repositories and the admin names are mocks; Jackson is real, so the details make the same round trip as
 * on the database. The notices end to end (the facts reader, the emails) need the integration tests.
 */
class VacancyPayChangeQueryServiceTest {

    private static final LocalDate D = LocalDate.of(2027, 2, 1);
    private static final String REASON = "Query service unit test";

    private final VacancyPayChangeRepository changes = mock(VacancyPayChangeRepository.class);
    private final PayStructureVersionRepository versions = mock(PayStructureVersionRepository.class);
    private final AdminActorLookupService adminActors = mock(AdminActorLookupService.class);
    private final JsonMapper json = new JsonMapper();
    private final VacancyPayChangeQueryService service = new VacancyPayChangeQueryService(changes, versions,
            adminActors, json);

    private final UUID changeId = UUID.randomUUID();
    private final UUID versionId = UUID.randomUUID();
    private final UUID vacancyId = UUID.randomUUID();
    private final UUID adminId = UUID.randomUUID();

    // ========================================================================================== notice facts

    /**
     * A type move is titled by its type and target version, says how the company values carry over, and names the two
     * vacancies it moved, not the one it skipped.
     */
    @Test
    void aMove_isTitledByItsTargetVersion_andNamesOnlyTheVacanciesItMoved() {
        UUID moved1 = UUID.randomUUID();
        UUID moved2 = UUID.randomUUID();
        VacancyPayChangeDetails details = new VacancyPayChangeDetails(
                List.of(changed(moved1, "VAC-0001", List.of()), changed(moved2, "VAC-0002", List.of())),
                List.of(new VacancyPayChangeDetails.Skipped(UUID.randomUUID(), "VAC-0003", UUID.randomUUID(),
                        PayChangeSkipReason.ALREADY_ON_VERSION, "Already on Daily version 3.")));
        found(VacancyPayChange.saved(VacancyPayChangeKind.MOVE, VacancyPayChangeScope.TYPE, PayStructureType.DAILY,
                null, versionId, D, REASON, adminId, 2, 1, 2, json.writeValueAsString(details)));
        versionNo(3);

        NoticeFacts facts = service.noticeFacts(changeId).orElseThrow();

        assertThat(facts.title()).isEqualTo("Pay terms change: Daily Pay Structure version 3");
        assertThat(facts.effectiveFrom()).isEqualTo(D);
        assertThat(facts.live()).isTrue();
        assertThat(facts.lines()).containsExactly("Your vacancies move to the Daily Pay Structure version 3.",
                "Company values stay where version 3 still allows them; otherwise its defaults apply.");
        assertThat(facts.vacancyIds()).containsExactly(moved1, moved2);
    }

    /**
     * A lock break is titled by its vacancy's code and lists each value it changes with its unit, plus the Overtime
     * "starts after" hours when they change. It names no version, so none is read.
     */
    @Test
    void aLockBreak_isTitledByItsVacancy_andListsEachValueItChanges() {
        VacancyPayChangeDetails details = new VacancyPayChangeDetails(List.of(changed(vacancyId, "VAC-0042", List.of(
                new PayValueChange(UUID.randomUUID(), "Night Shift Allowance", "(₹ per night shift)",
                        new BigDecimal("30.00"), new BigDecimal("45.50"), null, null, PayValueChangeReason.BROKEN),
                new PayValueChange(UUID.randomUUID(), "Overtime Pay", "(×)", new BigDecimal("1.50"),
                        new BigDecimal("2.00"), 8, 10, PayValueChangeReason.BROKEN)))), List.of());
        found(VacancyPayChange.saved(VacancyPayChangeKind.LOCK_BREAK, VacancyPayChangeScope.VACANCY,
                PayStructureType.DAILY, vacancyId, null, D, REASON, adminId, 1, 0, 1,
                json.writeValueAsString(details)));

        NoticeFacts facts = service.noticeFacts(changeId).orElseThrow();

        assertThat(facts.title()).isEqualTo("Pay terms change: VAC-0042");
        assertThat(facts.effectiveFrom()).isEqualTo(D);
        assertThat(facts.live()).isTrue();
        assertThat(facts.lines()).containsExactly("Night Shift Allowance: 30 → 45.5 (₹ per night shift)",
                "Overtime Pay: 1.5 → 2 (×)", "Overtime Pay starts after: 8 h → 10 h");
        assertThat(facts.vacancyIds()).containsExactly(vacancyId);
        verifyNoInteractions(versions);
    }

    /**
     * A value line leaves out what doesn't change: only the hours line when only the hours change (never "2 → 2"); no
     * unit when none is known; a unit without brackets gets them, one with brackets keeps them as they are.
     */
    @Test
    void aValueLine_showsOnlyWhatChanges() {
        assertThat(VacancyPayChangeQueryService.valueLines(value("Overtime Pay", "(×)", "2.00", "2", 9, 8)))
                .as("only the hours change").containsExactly("Overtime Pay starts after: 9 h → 8 h");
        assertThat(VacancyPayChangeQueryService.valueLines(value("Statutory Bonus", "", "8.33", "10.00", null, null)))
                .as("no unit known").containsExactly("Statutory Bonus: 8.33 → 10");
        assertThat(VacancyPayChangeQueryService.valueLines(value("Statutory Bonus", "%", "8.33", "10", null, null)))
                .as("a unit without brackets").containsExactly("Statutory Bonus: 8.33 → 10 (%)");
        assertThat(VacancyPayChangeQueryService.plain(new BigDecimal("1E+3"))).as("never in exponent form")
                .isEqualTo("1000");
        assertThat(VacancyPayChangeQueryService.plain(new BigDecimal("0.00"))).isEqualTo("0");
    }

    /** An unknown change has no notice facts (the notice is skipped) and no view (404). */
    @Test
    void anUnknownChange_hasNoNoticeFacts_andNoView() {
        when(changes.findById(changeId)).thenReturn(Optional.empty());

        assertThat(service.noticeFacts(changeId)).isEmpty();
        assertThatThrownBy(() -> service.view(changeId))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("No pay terms change " + changeId + ".");
    }

    // ================================================================================================== view

    /**
     * A cancelled move is no longer live for the notices; its view names who saved it and who cancelled it, with when
     * and why, the target version's number, and the details as saved.
     */
    @Test
    void aCancelledChange_isNotLive_andItsViewNamesWhoSavedAndWhoCancelledIt() {
        UUID canceller = UUID.randomUUID();
        Instant cancelledAt = Instant.parse("2027-01-20T05:30:00Z");
        VacancyPayChangeDetails details = new VacancyPayChangeDetails(
                List.of(changed(vacancyId, "VAC-0007", List.of())), List.of());
        VacancyPayChange change = VacancyPayChange.saved(VacancyPayChangeKind.MOVE, VacancyPayChangeScope.VACANCY,
                PayStructureType.SALARY, vacancyId, versionId, D, REASON, adminId, 1, 0, 0,
                json.writeValueAsString(details));
        change.cancel(canceller, "Saved by mistake", cancelledAt);
        found(change);
        versionNo(4);
        when(adminActors.findNames(Set.of(adminId, canceller)))
                .thenReturn(Map.of(adminId, "Asha Verma", canceller, "Ravi Kumar"));

        assertThat(service.noticeFacts(changeId).orElseThrow().live()).isFalse();

        PayChangeView view = service.view(changeId);
        assertThat(view.kind()).isEqualTo(VacancyPayChangeKind.MOVE);
        assertThat(view.scope()).isEqualTo(VacancyPayChangeScope.VACANCY);
        assertThat(view.vacancyType()).isEqualTo(PayStructureType.SALARY);
        assertThat(view.vacancyId()).isEqualTo(vacancyId);
        assertThat(view.payStructureVersionId()).isEqualTo(versionId);
        assertThat(view.versionNo()).isEqualTo(4);
        assertThat(view.effectiveFrom()).isEqualTo(D);
        assertThat(view.reason()).isEqualTo(REASON);
        assertThat(view.changedBy()).isEqualTo(new ActorRef(adminId, "Asha Verma", ActorType.ADMIN));
        assertThat(view.vacanciesChanged()).isEqualTo(1);
        assertThat(view.vacanciesSkipped()).isZero();
        assertThat(view.workersToNotify()).isZero();
        assertThat(view.status()).isEqualTo(VacancyPayChangeStatus.CANCELLED);
        assertThat(view.cancelledAt()).isEqualTo(cancelledAt);
        assertThat(view.cancelledBy()).isEqualTo(new ActorRef(canceller, "Ravi Kumar", ActorType.ADMIN));
        assertThat(view.cancelReason()).isEqualTo("Saved by mistake");
        assertThat(view.details()).isEqualTo(details);
    }

    /**
     * A saved lock break has nobody who cancelled it (not "System"); with no admin recorded it was saved by System; it
     * names no version. Empty details still give a notice: titled by the vacancy's id, with one general line.
     */
    @Test
    void aSavedChange_hasNoCanceller_andEmptyDetailsStillGiveANotice() {
        found(VacancyPayChange.saved(VacancyPayChangeKind.LOCK_BREAK, VacancyPayChangeScope.VACANCY,
                PayStructureType.HOURLY, vacancyId, null, D, REASON, null, 1, 0, 0, "{}"));

        PayChangeView view = service.view(changeId);
        assertThat(view.status()).isEqualTo(VacancyPayChangeStatus.SAVED);
        assertThat(view.changedBy()).isEqualTo(ActorRef.SYSTEM);
        assertThat(view.cancelledBy()).isNull();
        assertThat(view.cancelledAt()).isNull();
        assertThat(view.cancelReason()).isNull();
        assertThat(view.versionNo()).as("a lock break names no version").isNull();
        assertThat(view.details().changed()).isEmpty();
        assertThat(view.details().skipped()).isEmpty();

        NoticeFacts facts = service.noticeFacts(changeId).orElseThrow();
        assertThat(facts.title()).isEqualTo("Pay terms change: " + vacancyId);
        assertThat(facts.lines()).containsExactly(VacancyPayChangeQueryService.NO_VALUE_LINES);
        assertThat(facts.vacancyIds()).isEmpty();
        verifyNoInteractions(versions);
    }

    // =============================================================================================== helpers

    private void found(VacancyPayChange change) {
        when(changes.findById(changeId)).thenReturn(Optional.of(change));
    }

    private void versionNo(int versionNo) {
        when(versions.findById(versionId))
                .thenReturn(Optional.of(PayStructureVersion.createDraft(UUID.randomUUID(), versionNo, null)));
    }

    /** A changed vacancy of the details, moved from version 2 to 3, with one worker. */
    private static VacancyPayChangeDetails.Changed changed(UUID vacancyId, String code,
                                                           List<PayValueChange> valueChanges) {
        return new VacancyPayChangeDetails.Changed(vacancyId, code, UUID.randomUUID(), UUID.randomUUID(), 2,
                UUID.randomUUID(), 3, 1, valueChanges, List.of());
    }

    /** One broken value: {@code before} → {@code after}, and the "starts after" hours. */
    private static PayValueChange value(String name, String unitLabel, String before, String after,
                                        Integer hoursBefore, Integer hoursAfter) {
        return new PayValueChange(UUID.randomUUID(), name, unitLabel, new BigDecimal(before), new BigDecimal(after),
                hoursBefore, hoursAfter, PayValueChangeReason.BROKEN);
    }
}
