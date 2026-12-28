package in.anytimework.atwbackend.payroll.changenotice.application;

import in.anytimework.atwbackend.payroll.changenotice.domain.ChangeNoticeKind;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pure unit tests for {@link ChangeNoticeEmail} (payroll redesign step 2d): the subject, opening line and closing of
 * every notice kind, word for word, and the variables the {@code PAYROLL_CHANGE_NOTICE} template lays out (at most 20
 * vacancy codes, the rest counted; a withdrawal lists no vacancies and no reason, and doesn't say nothing changes for
 * the vacancies: a corrected change for the same date comes as a notice of its own).
 */
class ChangeNoticeEmailTest {

    private static final LocalDate APRIL_1 = LocalDate.of(2027, 4, 1);
    private static final String TITLE = "Statutory change: ESIC";
    private static final String AUTOMATIC = " This is an automatic message from Anytime Work.";

    @Test
    void datesAndMoney_readTheWayTheEmailsPrintThem() {
        assertThat(ChangeNoticeEmail.date(APRIL_1)).isEqualTo("1 Apr 2027");
        assertThat(ChangeNoticeEmail.date(LocalDate.of(2027, 12, 25))).isEqualTo("25 Dec 2027");
        assertThat(ChangeNoticeEmail.money(new BigDecimal("1234.5"))).isEqualTo("₹1,234.50");
        assertThat(ChangeNoticeEmail.money(new BigDecimal("350"))).isEqualTo("₹350.00");
    }

    @Test
    void subjects_nameTheChangeAndItsDate_perNoticeKind() {
        assertThat(ChangeNoticeEmail.subject(ChangeNoticeKind.CHANGE, TITLE, APRIL_1, false))
                .isEqualTo("Anytime Work: Statutory change: ESIC from 1 Apr 2027");
        assertThat(ChangeNoticeEmail.subject(ChangeNoticeKind.CHANGE, TITLE, APRIL_1, true))
                .isEqualTo("Anytime Work: Statutory change: ESIC from 1 Apr 2027 (late government notice)");
        assertThat(ChangeNoticeEmail.subject(ChangeNoticeKind.REMINDER, TITLE, APRIL_1, false))
                .isEqualTo("Reminder: Anytime Work: Statutory change: ESIC from 1 Apr 2027");
        assertThat(ChangeNoticeEmail.subject(ChangeNoticeKind.REMINDER, TITLE, APRIL_1, true))
                .as("a reminder is never late: a late notice is never reminded")
                .isEqualTo("Reminder: Anytime Work: Statutory change: ESIC from 1 Apr 2027");
        assertThat(ChangeNoticeEmail.subject(ChangeNoticeKind.WITHDRAWN, TITLE, APRIL_1, false))
                .isEqualTo("Withdrawn: Anytime Work: Statutory change: ESIC from 1 Apr 2027");
    }

    @Test
    void intros_sayWhatHappensFromTheDate() {
        assertThat(ChangeNoticeEmail.intro(ChangeNoticeKind.CHANGE, APRIL_1, false))
                .isEqualTo("From 1 Apr 2027, this change applies to your vacancies on Anytime Work:");
        assertThat(ChangeNoticeEmail.intro(ChangeNoticeKind.CHANGE, APRIL_1, true))
                .isEqualTo("A government notice that arrived late applies from 1 Apr 2027, a date that has already "
                        + "started. It applies to your vacancies on Anytime Work:");
        assertThat(ChangeNoticeEmail.intro(ChangeNoticeKind.REMINDER, APRIL_1, false))
                .isEqualTo("A reminder: from 1 Apr 2027, this change applies to your vacancies on Anytime Work:");
        assertThat(ChangeNoticeEmail.intro(ChangeNoticeKind.WITHDRAWN, APRIL_1, false))
                .isEqualTo("The change below, due from 1 Apr 2027, has been withdrawn. If a corrected change replaces "
                        + "it, you get a separate notice.");
    }

    @Test
    void closings_endWithTheAutomaticMessageSentence() {
        String followTheDate = "Pay and costs follow the date: days before 1 Apr 2027 keep the old values, and closed "
                + "months never change.";
        assertThat(ChangeNoticeEmail.closing(ChangeNoticeKind.CHANGE, APRIL_1, false))
                .isEqualTo(followTheDate + AUTOMATIC);
        assertThat(ChangeNoticeEmail.closing(ChangeNoticeKind.REMINDER, APRIL_1, false))
                .isEqualTo(followTheDate + AUTOMATIC);
        assertThat(ChangeNoticeEmail.closing(ChangeNoticeKind.CHANGE, APRIL_1, true))
                .isEqualTo("Pay already worked out for days from 1 Apr 2027 is settled by Anytime Work." + AUTOMATIC);
        assertThat(ChangeNoticeEmail.closing(ChangeNoticeKind.WITHDRAWN, APRIL_1, false))
                .isEqualTo("No action is needed." + AUTOMATIC);
    }

    @Test
    void variables_carryEveryTextTheTemplatePrints() {
        Map<String, Object> variables = ChangeNoticeEmail.variables(ChangeNoticeKind.CHANGE, TITLE, APRIL_1, false,
                "Asha Rao", "Acme Facility Services", List.of("Rate of Employee ESIC: 0.75% → 1%."),
                " ESIC notification 4/2027 ", List.of("VAC-0002", "VAC-0001"));

        assertThat(variables).containsOnlyKeys("subject", "ownerName", "companyName", "intro", "changes", "reason",
                "vacancies", "moreVacancies", "closing");
        assertThat(variables.get("subject")).isEqualTo("Anytime Work: Statutory change: ESIC from 1 Apr 2027");
        assertThat(variables.get("ownerName")).isEqualTo("Asha Rao");
        assertThat(variables.get("companyName")).isEqualTo("Acme Facility Services");
        assertThat(variables.get("intro"))
                .isEqualTo("From 1 Apr 2027, this change applies to your vacancies on Anytime Work:");
        assertThat(variables.get("changes")).isEqualTo(List.of("Rate of Employee ESIC: 0.75% → 1%."));
        assertThat(variables.get("reason")).as("trimmed").isEqualTo("ESIC notification 4/2027");
        assertThat(variables.get("vacancies")).as("listed in the order given")
                .isEqualTo(List.of("VAC-0002", "VAC-0001"));
        assertThat(variables.get("moreVacancies")).isNull();
        assertThat((String) variables.get("closing")).endsWith(AUTOMATIC);
    }

    @Test
    void variables_listAtMostTwentyVacancies_andCountTheRest() {
        List<String> twentyFive = IntStream.rangeClosed(1, 25).mapToObj(i -> String.format("VAC-%04d", i)).toList();

        Map<String, Object> variables = ChangeNoticeEmail.variables(ChangeNoticeKind.REMINDER, TITLE, APRIL_1, false,
                "Asha Rao", "Acme", List.of("A change."), null, twentyFive);

        assertThat(variables.get("vacancies")).isEqualTo(twentyFive.subList(0, ChangeNoticeEmail.MAX_VACANCIES));
        assertThat(variables.get("moreVacancies")).isEqualTo("and 5 more");

        Map<String, Object> exactlyTwenty = ChangeNoticeEmail.variables(ChangeNoticeKind.CHANGE, TITLE, APRIL_1, false,
                "Asha Rao", "Acme", List.of("A change."), null, twentyFive.subList(0, 20));
        assertThat((List<?>) exactlyTwenty.get("vacancies")).hasSize(20);
        assertThat(exactlyTwenty.get("moreVacancies")).isNull();
    }

    @Test
    void variables_ofAWithdrawal_listNoVacanciesAndNoReason() {
        Map<String, Object> variables = ChangeNoticeEmail.variables(ChangeNoticeKind.WITHDRAWN, TITLE, APRIL_1, false,
                null, "Acme", List.of("A change."), "ESIC notification 4/2027", List.of("VAC-0001"));

        assertThat(variables.get("vacancies")).isEqualTo(List.of());
        assertThat(variables.get("moreVacancies")).isNull();
        assertThat(variables.get("reason")).isNull();
        assertThat(variables.get("ownerName")).as("no name: the template greets \"Hello,\"").isNull();
        assertThat(variables.get("subject"))
                .isEqualTo("Withdrawn: Anytime Work: Statutory change: ESIC from 1 Apr 2027");
        assertThat(variables.get("intro")).isEqualTo("The change below, due from 1 Apr 2027, has been withdrawn. If a "
                + "corrected change replaces it, you get a separate notice.");
        assertThat((String) variables.get("intro")).doesNotContain("Nothing changes");
        assertThat(variables.get("closing")).isEqualTo("No action is needed." + AUTOMATIC);
    }

    @Test
    void variables_turnABlankNameOrReasonIntoNone() {
        Map<String, Object> variables = ChangeNoticeEmail.variables(ChangeNoticeKind.CHANGE, TITLE, APRIL_1, true, "  ",
                "Acme", List.of("A change."), "   ", List.of());

        assertThat(variables.get("ownerName")).isNull();
        assertThat(variables.get("reason")).isNull();
        assertThat(variables.get("vacancies")).isEqualTo(List.of());
        assertThat(variables.get("subject"))
                .isEqualTo("Anytime Work: Statutory change: ESIC from 1 Apr 2027 (late government notice)");
    }
}
