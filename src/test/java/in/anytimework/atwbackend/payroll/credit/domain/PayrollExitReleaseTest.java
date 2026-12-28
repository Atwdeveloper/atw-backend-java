package in.anytimework.atwbackend.payroll.credit.domain;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The rules an exit marker keeps by itself (plan §18 AJ-21, AR-10, AR-11): which days it releases, which exits it
 * already covers, and that it only ever widens. Pure Java: no Spring, no database.
 */
class PayrollExitReleaseTest {

    private static final UUID ASSIGNMENT = UUID.randomUUID();
    private static final LocalDate END_DATE = LocalDate.of(2026, 11, 20);

    // ---- making one -------------------------------------------------------------------------------------------

    @Test
    void of_withoutADate_isEnded_andReleasesEveryDay() {
        PayrollExitRelease marker = PayrollExitRelease.of(ASSIGNMENT, null);

        assertThat(marker.getVacancyApplicationId()).isEqualTo(ASSIGNMENT);
        assertThat(marker.getExitKind()).isEqualTo(ExitKind.ENDED);
        assertThat(marker.getReleasedThrough()).isNull();
    }

    @Test
    void of_withADate_releasesThroughTheVacancyEndDate() {
        PayrollExitRelease marker = PayrollExitRelease.of(ASSIGNMENT, END_DATE);

        assertThat(marker.getExitKind()).isEqualTo(ExitKind.VACANCY_END_DATE);
        assertThat(marker.getReleasedThrough()).isEqualTo(END_DATE);
    }

    @Test
    void of_needsTheAssignment() {
        assertThatThrownBy(() -> PayrollExitRelease.of(null, END_DATE)).isInstanceOf(NullPointerException.class)
                .hasMessage("vacancyApplicationId");
    }

    // ---- which days it releases -------------------------------------------------------------------------------

    @Test
    void coversDay_ofAnEndedMarker_isEveryDay() {
        PayrollExitRelease marker = PayrollExitRelease.of(ASSIGNMENT, null);

        assertThat(marker.coversDay(LocalDate.of(2020, 1, 1))).isTrue();
        assertThat(marker.coversDay(LocalDate.of(2099, 12, 31))).isTrue();
    }

    @Test
    void coversDay_ofAVacancyEndDateMarker_isEveryDayUpToTheEndDate() {
        PayrollExitRelease marker = PayrollExitRelease.of(ASSIGNMENT, END_DATE);

        assertThat(marker.coversDay(END_DATE.minusDays(30))).isTrue();
        assertThat(marker.coversDay(END_DATE)).isTrue();
        assertThat(marker.coversDay(END_DATE.plusDays(1))).isFalse();
    }

    @Test
    void coversDay_needsADay() {
        assertThatThrownBy(() -> PayrollExitRelease.of(ASSIGNMENT, END_DATE).coversDay(null))
                .isInstanceOf(NullPointerException.class).hasMessage("creditDate");
    }

    // ---- which exits it already covers ------------------------------------------------------------------------

    @Test
    void covers_ofAnEndedMarker_isEveryExit() {
        PayrollExitRelease marker = PayrollExitRelease.of(ASSIGNMENT, null);

        assertThat(marker.covers(null)).isTrue();
        assertThat(marker.covers(END_DATE)).isTrue();
        assertThat(marker.covers(END_DATE.plusYears(5))).isTrue();
    }

    @Test
    void covers_ofAVacancyEndDateMarker_isAnExitUpToItsDate_butNotAnEnding() {
        PayrollExitRelease marker = PayrollExitRelease.of(ASSIGNMENT, END_DATE);

        assertThat(marker.covers(END_DATE.minusDays(1))).isTrue();
        assertThat(marker.covers(END_DATE)).isTrue();
        assertThat(marker.covers(END_DATE.plusDays(1))).isFalse();
        // The assignment ending releases every day, which a dated marker doesn't yet.
        assertThat(marker.covers(null)).isFalse();
    }

    // ---- it only ever widens ----------------------------------------------------------------------------------

    @Test
    void widenTo_aLaterDate_movesTheDateOn() {
        // The vacancy was extended, and the new end date passed too.
        PayrollExitRelease marker = PayrollExitRelease.of(ASSIGNMENT, END_DATE);

        marker.widenTo(END_DATE.plusDays(10));

        assertThat(marker.getExitKind()).isEqualTo(ExitKind.VACANCY_END_DATE);
        assertThat(marker.getReleasedThrough()).isEqualTo(END_DATE.plusDays(10));
        assertThat(marker.coversDay(END_DATE.plusDays(10))).isTrue();
    }

    @Test
    void widenTo_anEarlierOrTheSameDate_changesNothing() {
        PayrollExitRelease marker = PayrollExitRelease.of(ASSIGNMENT, END_DATE);

        marker.widenTo(END_DATE.minusDays(5));
        marker.widenTo(END_DATE);

        assertThat(marker.getExitKind()).isEqualTo(ExitKind.VACANCY_END_DATE);
        assertThat(marker.getReleasedThrough()).isEqualTo(END_DATE);
    }

    @Test
    void widenTo_anEnding_makesADatedMarkerEnded() {
        PayrollExitRelease marker = PayrollExitRelease.of(ASSIGNMENT, END_DATE);

        marker.widenTo(null);

        assertThat(marker.getExitKind()).isEqualTo(ExitKind.ENDED);
        assertThat(marker.getReleasedThrough()).isNull();
        assertThat(marker.coversDay(END_DATE.plusYears(1))).isTrue();
    }

    @Test
    void anEndedMarker_staysEnded() {
        PayrollExitRelease marker = PayrollExitRelease.of(ASSIGNMENT, null);

        marker.widenTo(END_DATE);
        marker.widenTo(null);

        assertThat(marker.getExitKind()).isEqualTo(ExitKind.ENDED);
        assertThat(marker.getReleasedThrough()).isNull();
    }
}
