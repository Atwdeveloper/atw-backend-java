package in.anytimework.atwbackend.payroll.changenotice.application;

import in.anytimework.atwbackend.payroll.application.lookup.RunningVacancyLookup.RunningVacancy;
import in.anytimework.atwbackend.payroll.changenotice.domain.ChangeNoticeKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pure unit tests for the plain parts of {@link ChangeNoticeService} (payroll redesign step 2d): the summary a notice
 * keeps ("will be tried again" only while it stays PENDING), and the affected vacancies' codes grouped by company. The
 * notices themselves are proven against the database by {@code ChangeNoticeServiceIntegrationTest}.
 */
class ChangeNoticeServiceTest {

    private static final LocalDate DATE = LocalDate.of(2027, 4, 1);

    @Test
    void theSummary_saysWhatWasQueued_andWhoWasLeftOut() {
        assertThat(ChangeNoticeService.summary(ChangeNoticeKind.CHANGE, 5, 4, 0, 1, 0, false))
                .isEqualTo("Queued 4 emails; 1 affected company has no active owner to email.");
        assertThat(ChangeNoticeService.summary(ChangeNoticeKind.REMINDER, 1, 1, 0, 0, 0, false))
                .isEqualTo("Queued 1 email.");
        assertThat(ChangeNoticeService.summary(ChangeNoticeKind.CHANGE, 4, 0, 1, 3, 0, false))
                .isEqualTo("Queued 0 emails; 1 company was already told; 3 affected companies have no active owner "
                        + "to email.");
        assertThat(ChangeNoticeService.summary(ChangeNoticeKind.CHANGE, 3, 1, 2, 0, 0, false))
                .isEqualTo("Queued 1 email; 2 companies were already told.");
        assertThat(ChangeNoticeService.summary(ChangeNoticeKind.CHANGE, 3, 1, 0, 0, 2, false))
                .isEqualTo("Queued 1 email; 2 failed and will be tried again.");
        assertThat(ChangeNoticeService.summary(ChangeNoticeKind.REMINDER, 3, 1, 0, 0, 0, true))
                .isEqualTo("Queued 1 email; the change was withdrawn meanwhile, so no other company was told.");
    }

    /**
     * A run that ends DONE never says a company "will be tried again": a company failed, then the change was withdrawn,
     * so the notice is done and nothing is retried. Only a run that leaves the notice PENDING says it.
     */
    @Test
    void theSummary_saysTriedAgainOnlyWhileTheNoticeStaysPending() {
        assertThat(ChangeNoticeService.summary(ChangeNoticeKind.CHANGE, 4, 1, 0, 0, 1, true))
                .isEqualTo("Queued 1 email; 1 failed; the change was withdrawn meanwhile, so no other company was "
                        + "told.");
        assertThat(ChangeNoticeService.summary(ChangeNoticeKind.REMINDER, 4, 1, 1, 1, 2, true))
                .isEqualTo("Queued 1 email; 1 company was already told; 1 affected company has no active owner to "
                        + "email; 2 failed; the change was withdrawn meanwhile, so no other company was told.")
                .doesNotContain("tried again");
        assertThat(ChangeNoticeService.summary(ChangeNoticeKind.REMINDER, 4, 1, 0, 0, 1, false))
                .isEqualTo("Queued 1 email; 1 failed and will be tried again.");
    }

    @Test
    void theSummary_ofANoticeWithNobodyToTell() {
        assertThat(ChangeNoticeService.summary(ChangeNoticeKind.CHANGE, 0, 0, 0, 0, 0, false))
                .isEqualTo(ChangeNoticeService.NO_COMPANY_AFFECTED);
        assertThat(ChangeNoticeService.summary(ChangeNoticeKind.REMINDER, 0, 0, 0, 0, 0, false))
                .isEqualTo(ChangeNoticeService.NO_COMPANY_AFFECTED);
        assertThat(ChangeNoticeService.summary(ChangeNoticeKind.WITHDRAWN, 0, 0, 0, 0, 0, false))
                .isEqualTo(ChangeNoticeService.NOBODY_TOLD);
    }

    @Test
    void theVacancyCodes_areGroupedByCompany_sorted() {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        AffectedVacancies affected = new AffectedVacancies(DATE, "Every running vacancy", List.of(
                vacancy("VAC-0003", first), vacancy("VAC-0007", second), vacancy("VAC-0001", first)));

        Map<UUID, List<String>> byCompany = ChangeNoticeService.vacancyCodesByCompany(affected);

        assertThat(byCompany).containsOnlyKeys(first, second);
        assertThat(byCompany.get(first)).containsExactly("VAC-0001", "VAC-0003");
        assertThat(byCompany.get(second)).containsExactly("VAC-0007");
        assertThat(ChangeNoticeService.vacancyCodesByCompany(new AffectedVacancies(DATE, "Nothing", List.of())))
                .isEmpty();
    }

    private static RunningVacancy vacancy(String code, UUID companyId) {
        return new RunningVacancy(UUID.randomUUID(), code, companyId, UUID.randomUUID(), UUID.randomUUID(),
                PayStructureType.DAILY, DATE.minusDays(10), DATE.plusDays(30), LocalTime.of(9, 0), LocalTime.of(18, 0),
                Set.of(UUID.randomUUID()));
    }
}
