package in.anytimework.atwbackend.payroll.changenotice.application;

import in.anytimework.atwbackend.payroll.changenotice.domain.ChangeNoticeKind;
import in.anytimework.atwbackend.payroll.changenotice.domain.ChangeSourceKind;
import in.anytimework.atwbackend.payroll.engine.PayText;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * The texts of the payroll change notice email (payroll redesign step 2d; template {@value #TEMPLATE_CODE}, V88): the
 * subject, opening line and closing of each notice kind, and the variables the template lays out. Plain Java, no
 * database: the template only prints what this writes (escaped), so every word of the email is here.
 *
 * <p>Dates read like {@code 1 Apr 2027}, money like {@code ₹1,234.50}. Every closing ends with
 * {@value #AUTOMATIC}.</p>
 */
final class ChangeNoticeEmail {

    /** The {@code email_template} code (V88). */
    static final String TEMPLATE_CODE = "PAYROLL_CHANGE_NOTICE";

    /** At most this many vacancy codes are listed in one email; the rest are counted ("and 3 more"). */
    static final int MAX_VACANCIES = 20;

    /** The sentence every closing ends with. */
    static final String AUTOMATIC = "This is an automatic message from Anytime Work.";

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);

    private ChangeNoticeEmail() {
    }

    /** A date as the emails print it, e.g. {@code 1 Apr 2027}. */
    static String date(LocalDate date) {
        return DATE.format(date);
    }

    /** An amount as the emails print it, e.g. {@code ₹1,234.50}. */
    static String money(BigDecimal amount) {
        return PayText.inr(amount);
    }

    /**
     * The subject: {@code Anytime Work: {title} from {date}}, with {@code (late government notice)} after it for a late
     * notice, and {@code Reminder: } or {@code Withdrawn: } before it for those notices. A reminder is never late (a
     * late notice is never reminded).
     */
    static String subject(ChangeNoticeKind kind, String title, LocalDate effectiveFrom, boolean lateNotice) {
        String base = "Anytime Work: " + title + " from " + date(effectiveFrom)
                + (lateNotice && kind != ChangeNoticeKind.REMINDER ? " (late government notice)" : "");
        return switch (kind) {
            case CHANGE -> base;
            case REMINDER -> "Reminder: " + base;
            case WITHDRAWN -> "Withdrawn: " + base;
        };
    }

    /**
     * The opening line, before the list of changes. A withdrawal says nothing about the vacancies: the same change may
     * be saved again, corrected, for the same date, and that comes as a notice of its own.
     */
    static String intro(ChangeNoticeKind kind, LocalDate effectiveFrom, boolean lateNotice) {
        String date = date(effectiveFrom);
        return switch (kind) {
            case CHANGE -> lateNotice
                    ? "A government notice that arrived late applies from " + date + ", a date that has already "
                    + "started. It applies to your vacancies on Anytime Work:"
                    : "From " + date + ", this change applies to your vacancies on Anytime Work:";
            case REMINDER -> "A reminder: from " + date + ", this change applies to your vacancies on Anytime Work:";
            case WITHDRAWN -> "The change below, due from " + date + ", has been withdrawn. If a corrected change "
                    + "replaces it, you get a separate notice.";
        };
    }

    /** The last paragraph, ending with {@value #AUTOMATIC}. */
    static String closing(ChangeNoticeKind kind, LocalDate effectiveFrom, boolean lateNotice) {
        String date = date(effectiveFrom);
        String followTheDate = "Pay and costs follow the date: days before " + date + " keep the old values, and closed "
                + "months never change.";
        String closing = switch (kind) {
            case CHANGE -> lateNotice ? "Pay already worked out for days from " + date + " is settled by Anytime Work."
                    : followTheDate;
            case REMINDER -> followTheDate;
            case WITHDRAWN -> "No action is needed.";
        };
        return closing + " " + AUTOMATIC;
    }

    /**
     * The template's variables for one company's email. A withdrawal lists no vacancies and no reason: the change no
     * longer applies.
     *
     * @param ownerName    the owner's name for the greeting; {@code null} or blank greets "Hello,"
     * @param changes      the change in plain lines
     * @param reason       why the change was made (only a statutory or minimum wage change's reason is sent);
     *                     {@code null} or blank leaves the line out
     * @param vacancyCodes the company's vacancies the change applies to, in the order to list them; the first
     *                     {@value #MAX_VACANCIES} are listed, the rest counted
     * @return the variables by name (a mutable map: {@code ownerName}, {@code reason} and {@code moreVacancies} may be
     *         {@code null})
     */
    static Map<String, Object> variables(ChangeNoticeKind kind, String title, LocalDate effectiveFrom, boolean lateNotice,
                                         String ownerName, String companyName, List<String> changes, String reason,
                                         List<String> vacancyCodes) {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(effectiveFrom, "effectiveFrom");
        boolean withdrawn = kind == ChangeNoticeKind.WITHDRAWN;
        List<String> codes = withdrawn || vacancyCodes == null ? List.of() : List.copyOf(vacancyCodes);
        List<String> listed = codes.size() <= MAX_VACANCIES ? codes : List.copyOf(codes.subList(0, MAX_VACANCIES));
        int more = codes.size() - listed.size();

        Map<String, Object> variables = new LinkedHashMap<>();
        variables.put("subject", subject(kind, title, effectiveFrom, lateNotice));
        variables.put("ownerName", blankToNull(ownerName));
        variables.put("companyName", companyName);
        variables.put("intro", intro(kind, effectiveFrom, lateNotice));
        variables.put("changes", changes == null ? List.of() : List.copyOf(changes));
        variables.put("reason", withdrawn ? null : blankToNull(reason));
        variables.put("vacancies", listed);
        variables.put("moreVacancies", more > 0 ? "and " + more + " more" : null);
        variables.put("closing", closing(kind, effectiveFrom, lateNotice));
        return variables;
    }

    /**
     * {@link #variables(ChangeNoticeKind, String, LocalDate, boolean, String, String, List, String, List)} for a change
     * of {@code source}: a festival's notice (step 2f) is about one day of the company's own calendar, so it has its own
     * subject ({@code Anytime Work: {title} on {date}}), opening line ({@value #FESTIVAL_INTRO}) and closing
     * ({@value #FESTIVAL_CLOSING}); every other kind is as above.
     */
    static Map<String, Object> variables(ChangeSourceKind source, ChangeNoticeKind kind, String title,
                                         LocalDate effectiveFrom, boolean lateNotice, String ownerName,
                                         String companyName, List<String> changes, String reason,
                                         List<String> vacancyCodes) {
        Map<String, Object> variables = variables(kind, title, effectiveFrom, lateNotice, ownerName, companyName,
                changes, reason, vacancyCodes);
        if (source == ChangeSourceKind.FESTIVAL) {
            variables.put("subject", "Anytime Work: " + title + " on " + date(effectiveFrom));
            variables.put("intro", FESTIVAL_INTRO);
            variables.put("closing", FESTIVAL_CLOSING + " " + AUTOMATIC);
        }
        return variables;
    }

    /** A festival notice's opening line, before the change (step 2f). */
    static final String FESTIVAL_INTRO = "Anytime Work has updated your company's festival calendar:";

    /** A festival notice's closing, before {@value #AUTOMATIC} (step 2f). */
    static final String FESTIVAL_CLOSING = "A festival can be changed or deleted until the day before its date. Pay for"
            + " that day follows the calendar as it stands then.";

    private static String blankToNull(String text) {
        return text == null || text.isBlank() ? null : text.strip();
    }
}
