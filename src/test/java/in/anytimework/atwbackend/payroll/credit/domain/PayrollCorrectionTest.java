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
 * The rules a {@link PayrollCorrection} header keeps by itself (plan §18 AS), the same ones the table's CHECKs hold, so
 * a bad header fails with a clear message before it reaches the database: the decision, assignment, day and
 * fingerprint are required; the reason is trimmed, not blank and at most 500 characters; the fingerprint is a SHA-256
 * written as 64 lower-case hex digits; a self-approval names the same admin twice. Pure Java: no Spring, no database.
 */
class PayrollCorrectionTest {

    private static final UUID APPROVAL = UUID.randomUUID();
    private static final UUID ASSIGNMENT = UUID.randomUUID();
    private static final LocalDate DAY = LocalDate.of(2026, 11, 10);
    private static final UUID MAKER = UUID.randomUUID();
    private static final UUID CHECKER = UUID.randomUUID();
    private static final String FINGERPRINT = "0123456789abcdef".repeat(4);

    private static PayrollCorrection header(String reason, UUID requestedBy, UUID approvedBy, boolean selfApproved,
                                            String fingerprint) {
        return PayrollCorrection.forAttendance(APPROVAL, ASSIGNMENT, DAY, reason, requestedBy, approvedBy,
                selfApproved, fingerprint);
    }

    @Test
    void forAttendance_keepsWhatWasApproved_withTheReasonTrimmed() {
        PayrollCorrection header = header("  Check-out was entered an hour late  ", MAKER, CHECKER, false, FINGERPRINT);

        assertThat(header.getSource()).isEqualTo(CorrectionSource.ATTENDANCE);
        assertThat(header.getAttendanceApprovalId()).isEqualTo(APPROVAL);
        assertThat(header.getVacancyApplicationId()).isEqualTo(ASSIGNMENT);
        assertThat(header.getCreditDate()).isEqualTo(DAY);
        assertThat(header.getReason()).isEqualTo("Check-out was entered an hour late");
        assertThat(header.getRequestedByAdminId()).isEqualTo(MAKER);
        assertThat(header.getApprovedByAdminId()).isEqualTo(CHECKER);
        assertThat(header.isSelfApproved()).isFalse();
        assertThat(header.getFingerprint()).isEqualTo(FINGERPRINT);
        assertThat(header.getId()).isNull();
    }

    @Test
    void aSelfApproval_namesTheSameAdminAsMakerAndChecker() {
        PayrollCorrection header = header("Day was absent", MAKER, MAKER, true, FINGERPRINT);

        assertThat(header.isSelfApproved()).isTrue();
        assertThat(header.getRequestedByAdminId()).isEqualTo(MAKER);
        assertThat(header.getApprovedByAdminId()).isEqualTo(MAKER);
        assertThatThrownBy(() -> header("Day was absent", MAKER, CHECKER, true, FINGERPRINT))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("A self-approved correction is asked for and approved by the same admin, not by " + MAKER
                        + " and " + CHECKER);
        assertThatThrownBy(() -> header("Day was absent", MAKER, null, true, FINGERPRINT))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   ", "\t\n"})
    void aMissingOrBlankReason_isRefused(String reason) {
        assertThatThrownBy(() -> header(reason, MAKER, CHECKER, false, FINGERPRINT))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("A correction needs its reason");
    }

    @Test
    void theReason_isAtMost500Characters_afterTrimming() {
        String longest = "r".repeat(500);

        assertThat(header(longest, MAKER, CHECKER, false, FINGERPRINT).getReason()).hasSize(500);
        assertThat(header("  " + longest + "  ", MAKER, CHECKER, false, FINGERPRINT).getReason()).isEqualTo(longest);
        assertThatThrownBy(() -> header(longest + "r", MAKER, CHECKER, false, FINGERPRINT))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("A correction's reason can't be longer than 500 characters (it has 501)");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF",
            "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcde",
            "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef0",
            "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdeg",
            ""
    })
    void aFingerprintThatIsnt64LowerCaseHexDigits_isRefused(String fingerprint) {
        assertThatThrownBy(() -> header("Day was absent", MAKER, CHECKER, false, fingerprint))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("A correction's fingerprint is a SHA-256 written as 64 lower-case hex digits");
    }

    @Test
    void aMissingRequiredValue_isRefused_namingIt() {
        assertThatThrownBy(() -> PayrollCorrection.forAttendance(null, ASSIGNMENT, DAY, "r", MAKER, CHECKER, false,
                FINGERPRINT)).isInstanceOf(NullPointerException.class).hasMessage("attendanceApprovalId");
        assertThatThrownBy(() -> PayrollCorrection.forAttendance(APPROVAL, null, DAY, "r", MAKER, CHECKER, false,
                FINGERPRINT)).isInstanceOf(NullPointerException.class).hasMessage("vacancyApplicationId");
        assertThatThrownBy(() -> PayrollCorrection.forAttendance(APPROVAL, ASSIGNMENT, null, "r", MAKER, CHECKER,
                false, FINGERPRINT)).isInstanceOf(NullPointerException.class).hasMessage("creditDate");
        assertThatThrownBy(() -> PayrollCorrection.forAttendance(APPROVAL, ASSIGNMENT, DAY, "r", MAKER, CHECKER,
                false, null)).isInstanceOf(NullPointerException.class).hasMessage("fingerprint");
    }
}
