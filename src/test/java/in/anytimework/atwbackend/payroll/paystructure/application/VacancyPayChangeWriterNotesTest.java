package in.anytimework.atwbackend.payroll.paystructure.application;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The notes a saved pay terms change returns (payroll redesign step 2e, {@code VacancyPayChangeWriter.notes}): who is
 * told and how. The companies get 2d's change notices (an email now, and a reminder a few days before the date unless
 * the date is already inside that window), nothing while the notices are switched off; the workers aren't messaged
 * yet. Pure Java: the integration tests run with the notices off, so this covers the texts with them on.
 */
class VacancyPayChangeWriterNotesTest {

    private static final LocalDate TODAY = LocalDate.of(2027, 3, 1);
    private static final String WORKERS = "Workers aren't messaged yet: 2 workers are recorded to tell.";

    @Test
    void aDateAfterTheReminderWindow_promisesTheEmailAndTheReminder() {
        assertThat(VacancyPayChangeWriter.notes(true, 3, TODAY.plusDays(4), TODAY, 2)).containsExactly(
                "Company owners are emailed about the change and reminded 3 days before 05-Mar-2027.", WORKERS);
    }

    @Test
    void aDateInsideTheReminderWindow_promisesNoReminder() {
        assertThat(VacancyPayChangeWriter.notes(true, 3, TODAY.plusDays(3), TODAY, 2)).containsExactly(
                "Company owners are emailed about the change. It starts within 3 days, so no reminder follows.",
                WORKERS);
        assertThat(VacancyPayChangeWriter.notes(true, 1, TODAY.plusDays(1), TODAY, 1)).containsExactly(
                "Company owners are emailed about the change. It starts within 1 day, so no reminder follows.",
                "Workers aren't messaged yet: 1 worker is recorded to tell.");
    }

    @Test
    void switchedOffNotices_promiseNoEmail() {
        assertThat(VacancyPayChangeWriter.notes(false, 3, TODAY.plusDays(30), TODAY, 2)).containsExactly(
                "Company owners aren't emailed: change notices are switched off.", WORKERS);
    }
}
