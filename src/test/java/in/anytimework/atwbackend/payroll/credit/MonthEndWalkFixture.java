package in.anytimework.atwbackend.payroll.credit;

import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Assignment;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.CreditRow;
import in.anytimework.atwbackend.payroll.credit.application.MonthEndAdjustmentSnapshot;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.postgresql.util.PSQLException;
import org.postgresql.util.ServerErrorMessage;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.SqlParameterValue;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.sql.Types;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_END;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * What the month-end adjustment tests that run the payroll walk share (payroll redesign step 2b, plan §18 AU), on top of
 * {@link CreditTestFixture}:
 *
 * <ul>
 *   <li><b>Fixed Month days for a past month</b> ({@link #fixedMonthDays}). The Payroll Settings service only schedules
 *       future dates, and the test months (October and November 2026, as in {@link CreditTestFixture}) are past, so
 *       the {@code payroll_setting} rows are written with SQL: FIXED from the first test month, CALENDAR again from the
 *       month after the last, so no other month changes. The setting is global: {@link #deleteMonthDays} deletes the
 *       rows after each test (call it from {@code @AfterEach}, before {@link CreditTestFixture#cleanUp()}). Test
 *       classes run one after another in one JVM, so no other class sees them.</li>
 *   <li><b>A month's attendance</b> ({@link #attendance}): PRESENT on each working day, absences and missing days as
 *       given; Sundays (the week-off) have no row, a Salary paid day off.</li>
 *   <li><b>Reading</b> an assignment's adjustments, their numbers, snapshots and line totals, and its settled mark.</li>
 *   <li><b>A failure standing in for the database's</b> ({@link #whileRefusing}): a CHECK the test adds for a moment,
 *       as {@code LateNoticeArrearsIntegrationTest} does, refuses some of one assignment's credits.</li>
 * </ul>
 */
final class MonthEndWalkFixture {

    static final String MONTH_END_ADJUSTMENT = "MONTH_END_ADJUSTMENT";
    static final String SALARY_DAY = "SALARY_DAY";
    static final String UNEXCUSED = "ABSENT_UNEXCUSED";
    static final String EXCUSED = "ABSENT_EXCUSED";

    /** The reason saved on the Month days rows these tests write; also how a row left behind by a crash is found. */
    static final String MONTH_DAYS_REASON = "Month-end adjustment integration test (payroll redesign step 2b)";

    private final CreditTestFixture fx;
    private final JdbcTemplate jdbc;
    private final JsonMapper json;
    private final List<UUID> monthDaysRows = new ArrayList<>();

    MonthEndWalkFixture(CreditTestFixture fx, ApplicationContext context) {
        this.fx = fx;
        this.jdbc = context.getBean(JdbcTemplate.class);
        this.json = context.getBean(JsonMapper.class);
    }

    // ============================================================================================= Month days

    /**
     * Puts Fixed {@code days} Month days in force from the 1st of {@code first} to the end of {@code last}: two ACTIVE
     * {@code MONTH_DAYS} rows, FIXED (N in {@code value_number}) from the 1st of {@code first} and CALENDAR again from
     * the 1st of the month after {@code last}. Rows a crashed run left behind (found by {@link #MONTH_DAYS_REASON}) are
     * deleted first. Fails when another live MONTH_DAYS row takes effect in those months or on the day after them: it
     * would change what the test reads, or clash with the one-live-row-per-date index.
     */
    void fixedMonthDays(int days, YearMonth first, YearMonth last) {
        jdbc.update("DELETE FROM payroll_setting WHERE setting_key = 'MONTH_DAYS' AND reason = ?", MONTH_DAYS_REASON);
        LocalDate from = first.atDay(1);
        LocalDate calendarAgain = last.plusMonths(1).atDay(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM payroll_setting WHERE setting_key = 'MONTH_DAYS' "
                        + "AND status = 'ACTIVE' AND effective_from BETWEEN ? AND ?", Integer.class, from,
                calendarAgain))
                .as("another live MONTH_DAYS row takes effect between %s and %s: delete it before running this test",
                        from, calendarAgain)
                .isZero();
        monthDaysRows.add(insertMonthDays("FIXED", BigDecimal.valueOf(days), from));
        monthDaysRows.add(insertMonthDays("CALENDAR", null, calendarAgain));
    }

    /** The Month days mode in force on {@code date} (the live MONTH_DAYS row with the latest date on or before it). */
    String monthDaysModeOn(LocalDate date) {
        return jdbc.queryForList("SELECT value_text FROM payroll_setting WHERE setting_key = 'MONTH_DAYS' "
                        + "AND status = 'ACTIVE' AND effective_from <= ? ORDER BY effective_from DESC LIMIT 1",
                String.class, date).stream().findFirst().orElse(null);
    }

    /** Deletes the Month days rows {@link #fixedMonthDays} wrote. */
    void deleteMonthDays() {
        try {
            for (UUID id : monthDaysRows) {
                jdbc.update("DELETE FROM payroll_setting WHERE id = ?", id);
            }
        } finally {
            monthDaysRows.clear();
        }
    }

    private UUID insertMonthDays(String mode, BigDecimal days, LocalDate effectiveFrom) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO payroll_setting (id, setting_key, value_number, value_text, effective_from, status, "
                        + "reason, created_by) VALUES (?, 'MONTH_DAYS', ?, ?, ?, 'ACTIVE', ?, 'month-end-it')",
                id, new SqlParameterValue(Types.NUMERIC, days), mode, effectiveFrom, MONTH_DAYS_REASON);
        return id;
    }

    // ============================================================================================= attendance

    /**
     * Records {@code from} to {@code to}: every working day (Monday to Saturday) PRESENT 09:00-18:00, except an absence
     * row (its status) on each date of {@code absences} and no row at all on each date of {@code missing}. Sundays,
     * the week-off, get no row.
     */
    void attendance(Assignment a, LocalDate from, LocalDate to, Map<LocalDate, String> absences,
                    Set<LocalDate> missing) {
        for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) {
            if (d.getDayOfWeek() == DayOfWeek.SUNDAY || missing.contains(d)) {
                continue;
            }
            String absence = absences.get(d);
            if (absence == null) {
                fx.present(a, d, SHIFT_START, SHIFT_END, null);
            } else {
                fx.absent(a, d, absence);
            }
        }
    }

    /**
     * Turns a credited PRESENT day into an unpaid absence behind payroll's back, with no correction: the inconsistency
     * the month-end adjustment's safety check (R12) refuses to build on.
     */
    void markAbsentWithoutCorrection(Assignment a, LocalDate date) {
        assertThat(jdbc.update("UPDATE attendance SET status = 'ABSENT_UNEXCUSED', entry_method = 'SYSTEM_DERIVED', "
                + "check_in_at = NULL, check_out_at = NULL "
                + "WHERE vacancy_application_id = ? AND attendance_date = ?", a.applicationId(), date))
                .as("the PRESENT row of %s", date).isOne();
    }

    // ================================================================================================ reading

    /** The assignment's month-end adjustments, by date and then by their number within the month. */
    List<CreditRow> adjustments(Assignment a) {
        return jdbc.queryForList("SELECT id FROM payroll_credit WHERE vacancy_application_id = ? "
                        + "AND credit_type = 'MONTH_END_ADJUSTMENT' ORDER BY credit_date, adjustment_seq", UUID.class,
                a.applicationId()).stream().map(fx::credit).toList();
    }

    /**
     * The dates of the assignment's month-end adjustments in the order they were written. Two written at the same
     * instant would come latest date first, so a tie can never pass for "oldest first".
     */
    List<LocalDate> adjustmentDatesAsWritten(Assignment a) {
        return jdbc.queryForList("SELECT credit_date FROM payroll_credit WHERE vacancy_application_id = ? "
                        + "AND credit_type = 'MONTH_END_ADJUSTMENT' ORDER BY created_at, credit_date DESC",
                LocalDate.class, a.applicationId());
    }

    /** A credit's {@code adjustment_seq}; {@code null} for every credit that isn't a month-end adjustment. */
    Integer adjustmentSeq(UUID creditId) {
        return jdbc.queryForObject("SELECT adjustment_seq FROM payroll_credit WHERE id = ?", Integer.class, creditId);
    }

    /** A month-end adjustment's saved snapshot, read back with the application's JSON mapper. */
    MonthEndAdjustmentSnapshot snapshot(UUID creditId) {
        String saved = jdbc.queryForObject("SELECT settings_snapshot::text FROM payroll_credit WHERE id = ?",
                String.class, creditId);
        return MonthEndAdjustmentSnapshot.fromJson(json, saved);
    }

    /** The assignment's credits of one type, oldest day first. */
    List<CreditRow> creditsOfType(Assignment a, String type) {
        return fx.credits(a.applicationId()).stream().filter(c -> c.type().equals(type)).toList();
    }

    /** The earning lines inside the pay rate of the assignment's credits of one type. */
    BigDecimal insidePayRateOfType(Assignment a, String type) {
        return jdbc.queryForObject("SELECT COALESCE(SUM(e.amount), 0) FROM payroll_credit_earning e "
                + "JOIN payroll_credit c ON c.id = e.payroll_credit_id "
                + "WHERE c.vacancy_application_id = ? AND c.credit_type = ? AND e.inside_pay_rate", BigDecimal.class,
                a.applicationId(), type);
    }

    /**
     * What the assignment's Salary day credits of {@code month} paid to the wallet in their Pay Rate Breakup, forfeited
     * ones left out: what the month-end adjustment's floor (R6) is worked out from.
     */
    BigDecimal salaryPaidToWallet(Assignment a, YearMonth month) {
        return jdbc.queryForObject("SELECT COALESCE(SUM(e.amount), 0) FROM payroll_credit_earning e "
                        + "JOIN payroll_credit c ON c.id = e.payroll_credit_id "
                        + "WHERE c.vacancy_application_id = ? AND c.credit_type = 'SALARY_DAY' "
                        + "AND c.status <> 'FORFEITED' AND c.credit_date BETWEEN ? AND ? "
                        + "AND e.goes_to = 'WALLET' AND e.section = 'PAY_RATE_BREAKUP'", BigDecimal.class,
                a.applicationId(), month.atDay(1), month.atEndOfMonth());
    }

    /** The assignment's settled mark (plan §18 AP-5); {@code null} while it has none. */
    LocalDate settledThrough(Assignment a) {
        return jdbc.queryForList("SELECT settled_through FROM attendance_pay_progress WHERE vacancy_application_id = ?",
                LocalDate.class, a.applicationId()).stream().findFirst().orElse(null);
    }

    /** The one credit of {@code type} on {@code date}. */
    static CreditRow only(List<CreditRow> credits, LocalDate date, String type) {
        List<CreditRow> found = credits.stream().filter(c -> c.date().equals(date) && c.type().equals(type)).toList();
        assertThat(found).as("one %s credit on %s", type, date).hasSize(1);
        return found.get(0);
    }

    // =============================================================================================== failures

    /** What {@link #whileRefusing} ran into: the temporary CHECK's name and what the work threw ({@code null}: nothing). */
    record Refusal(String constraint, Throwable thrown) {
    }

    /**
     * Runs {@code work} while a CHECK added for a moment refuses every credit of {@code a} that doesn't meet
     * {@code allowed} (SQL on {@code payroll_credit}'s columns), standing in for a database failure, and returns what the
     * work threw. The CHECK is {@code NOT VALID} (the rows already there aren't checked) and is dropped afterwards,
     * whatever happens.
     */
    Refusal whileRefusing(Assignment a, String prefix, String allowed, ThrowingCallable work) {
        String constraint = prefix + "_" + a.applicationId().toString().replace("-", "");
        jdbc.execute("ALTER TABLE payroll_credit ADD CONSTRAINT " + constraint + " CHECK (vacancy_application_id <> '"
                + a.applicationId() + "' OR (" + allowed + ")) NOT VALID");
        try {
            return new Refusal(constraint, catchThrowable(work));
        } finally {
            jdbc.execute("ALTER TABLE payroll_credit DROP CONSTRAINT IF EXISTS " + constraint);
        }
    }

    /**
     * The PostgreSQL error behind {@code thrown}: its SQL state and constraint name, which (unlike the message text)
     * don't depend on the server's language.
     */
    static ServerErrorMessage serverError(Throwable thrown) {
        for (Throwable cause = thrown; cause != null; cause = cause.getCause()) {
            if (cause instanceof PSQLException psql && psql.getServerErrorMessage() != null) {
                return psql.getServerErrorMessage();
            }
        }
        throw new AssertionError("Expected a PostgreSQL error, got: " + thrown);
    }
}
