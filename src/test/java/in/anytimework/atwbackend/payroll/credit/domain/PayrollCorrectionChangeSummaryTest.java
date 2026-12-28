package in.anytimework.atwbackend.payroll.credit.domain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The change summary a {@link PayrollCorrection} header keeps (plan §18 AS-61, step 2a-2): the text of what attendance
 * changed, optional, saved without its surrounding spaces, and never longer than the column
 * ({@code payroll_correction.change_summary}, VARCHAR(500)). {@code CorrectionMeta} already cuts a longer text, so a
 * longer one reaching the header is a caller's mistake and is refused. Pure Java: no Spring, no database.
 */
class PayrollCorrectionChangeSummaryTest {

    private static final UUID APPROVAL = UUID.randomUUID();
    private static final UUID ASSIGNMENT = UUID.randomUUID();
    private static final LocalDate DAY = LocalDate.of(2026, 10, 5);
    private static final UUID MAKER = UUID.randomUUID();
    private static final UUID CHECKER = UUID.randomUUID();
    private static final String REASON = "The check-out was entered late";
    private static final String FINGERPRINT = "0123456789abcdef".repeat(4);

    private static PayrollCorrection header(String changeSummary) {
        return PayrollCorrection.forAttendance(APPROVAL, ASSIGNMENT, DAY, REASON, MAKER, CHECKER, false, FINGERPRINT,
                changeSummary);
    }

    @Test
    void aChangeSummary_isSavedWithoutItsSurroundingSpaces() {
        assertThat(header("  Check-out 20:00 → 13:00; overtime 120 → 0 min \n").getChangeSummary())
                .isEqualTo("Check-out 20:00 → 13:00; overtime 120 → 0 min");
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   ", "\t\n"})
    void aMissingOrBlankChangeSummary_savesNone(String changeSummary) {
        assertThat(header(changeSummary).getChangeSummary()).isNull();
    }

    @Test
    void theHeaderWithoutAChangeSummary_savesNone() {
        assertThat(PayrollCorrection.forAttendance(APPROVAL, ASSIGNMENT, DAY, REASON, MAKER, CHECKER, false,
                FINGERPRINT).getChangeSummary()).isNull();
    }

    @Test
    void aChangeSummaryOf500Characters_isKept_evenWithSurroundingSpaces() {
        String longest = "x".repeat(500);

        assertThat(header(longest).getChangeSummary()).isEqualTo(longest);
        assertThat(header("  " + longest + "  ").getChangeSummary()).isEqualTo(longest);
    }

    @Test
    void aChangeSummaryLongerThan500Characters_isRefused() {
        assertThatThrownBy(() -> header("y".repeat(501)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("A correction's change summary can't be longer than 500 characters (it has 501)");
    }
}
