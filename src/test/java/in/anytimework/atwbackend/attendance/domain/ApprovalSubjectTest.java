package in.anytimework.atwbackend.attendance.domain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What each {@link ApprovalSubject} holds back (payroll redesign step 1h-3, plan §18 AO-1, AJ-10, AL-3, AJ-16): a
 * decision about the day itself ({@link ApprovalSubject#holdsDay()}) holds the whole day, while overtime and week-off
 * work ({@link ApprovalSubject#extraPayOnly()}) hold only their own extra pay and are the only requests still decided
 * on a credited day. Pure Java: no Spring, no database.
 */
class ApprovalSubjectTest {

    @ParameterizedTest
    @EnumSource(value = ApprovalSubject.class, names = {"OVERTIME", "WEEK_OFF_WORK"})
    void extraPayOnly_isTrueForOvertimeAndWeekOffWork(ApprovalSubject subject) {
        assertThat(subject.extraPayOnly()).isTrue();
    }

    @ParameterizedTest
    @EnumSource(value = ApprovalSubject.class, names = {"OVERTIME", "WEEK_OFF_WORK"}, mode = EnumSource.Mode.EXCLUDE)
    void extraPayOnly_isFalseForEveryOtherSubject(ApprovalSubject subject) {
        // A day-holding decision, and the Piece Rate units, which hold the day's pay: none of them is decided on a
        // credited day.
        assertThat(subject.extraPayOnly()).isFalse();
    }

    @Test
    void noSubject_bothHoldsTheDay_andHoldsOnlyItsExtraPay() {
        assertThat(Arrays.stream(ApprovalSubject.values()).filter(s -> s.holdsDay() && s.extraPayOnly())).isEmpty();
    }

    @Test
    void theDayHoldingSubjects_areTheFourAboutTheDayItself() {
        // Listed here too, so a subject added later must decide on purpose which of the two rules it follows.
        assertThat(Arrays.stream(ApprovalSubject.values()).filter(ApprovalSubject::holdsDay))
                .containsExactly(ApprovalSubject.MANUAL_ENTRY, ApprovalSubject.FORGOTTEN_CHECKOUT,
                        ApprovalSubject.LATE_ARRIVAL, ApprovalSubject.NORMAL_DAY);
    }
}
