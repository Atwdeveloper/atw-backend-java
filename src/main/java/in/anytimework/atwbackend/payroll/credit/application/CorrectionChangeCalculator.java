package in.anytimework.atwbackend.payroll.credit.application;

import in.anytimework.atwbackend.payroll.application.lookup.CorrectionPreview;
import in.anytimework.atwbackend.payroll.application.lookup.CorrectionPreview.CreditCorrection;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayQuote;
import in.anytimework.atwbackend.payroll.credit.application.CorrectionDeltas.Capped;
import in.anytimework.atwbackend.payroll.credit.application.CorrectionDeltas.Deltas;
import in.anytimework.atwbackend.payroll.credit.application.CorrectionDeltas.EarningDelta;
import in.anytimework.atwbackend.payroll.credit.application.CorrectionDeltas.StatutoryDelta;
import in.anytimework.atwbackend.payroll.credit.domain.CreditType;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCredit;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatus;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatutoryRepository;
import in.anytimework.atwbackend.payroll.credit.domain.ReleaseKind;
import in.anytimework.atwbackend.payroll.credit.domain.StatutoryLineKind;
import in.anytimework.atwbackend.payroll.engine.PayDestination;
import in.anytimework.atwbackend.payroll.engine.PayInput;
import in.anytimework.atwbackend.payroll.engine.PayResult;
import in.anytimework.atwbackend.payroll.engine.PayText;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Works out each change of a correction in the month it is paid in (steps 7 and 8 of
 * {@link PayrollCorrectionServiceImpl#compute}, steps 4 to 6 of that class's Javadoc): the month rule (Q1), the monthly
 * wage ceilings (Q12, AS-20), the statutory lines, the totals, the money state and the warnings. An attendance
 * correction and a late notice's arrears ({@link ArrearsDayPoster}) both go through it, so the two never differ on
 * these rules. It also holds the order a day's originals are processed in ({@link #PROCESSING_ORDER}) and the value
 * types a change is carried in ({@link Worked}, {@link Change}, {@link StatutoryLine}).
 *
 * <p>Split out of {@link PayrollCorrectionServiceImpl} as a pure move (plan {@code docs/payroll-redesign-plan.md} §18
 * BC-10). Not a bean: the service builds it over the beans it already has, so its constructor doesn't change. It keeps
 * no state between calls.</p>
 */
final class CorrectionChangeCalculator {

    /** A day's credit types in posting order: the day's own credit before its Extra Pay credits. */
    private static final List<CreditType> TYPE_ORDER = List.of(CreditType.DAY, CreditType.SALARY_DAY,
            CreditType.WEEK_OFF_WORK, CreditType.OVERTIME, CreditType.FESTIVAL_WORK);
    /**
     * The order a day's originals are corrected in: by payroll month first, so the months the changes are paid in come
     * out non-decreasing and their locks are taken ascending; then by type; then by id, so the order (and with it the
     * fingerprint) never depends on how the database returned the rows.
     */
    static final Comparator<PayrollCredit> PROCESSING_ORDER = Comparator
            .comparing(PayrollCredit::getPayrollYearMonth)
            .thenComparingInt((PayrollCredit c) -> TYPE_ORDER.indexOf(c.getCreditType()))
            .thenComparing(c -> c.getId().toString());
    private static final DateTimeFormatter MONTH_NAME = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH);

    private final PayrollMonths payrollMonths;
    private final RunningTotals runningTotals;
    private final PayrollCreditStatutoryRepository statutoryLines;
    private final CreditDeductions deductions;

    CorrectionChangeCalculator(PayrollMonths payrollMonths, RunningTotals runningTotals,
                               PayrollCreditStatutoryRepository statutoryLines, CreditDeductions deductions) {
        this.payrollMonths = payrollMonths;
        this.runningTotals = runningTotals;
        this.statutoryLines = statutoryLines;
        this.deductions = deductions;
    }

    /**
     * Steps 7 and 8 of {@link PayrollCorrectionServiceImpl#compute}, which the arrears share
     * ({@link ArrearsDayPoster#postArrearsDay}): the month each change is paid in, then month by month the ceilings'
     * headroom and each change. {@code worked} is in processing order.
     */
    List<Change> changes(UUID companyId, UUID workerId, UUID assignmentId, List<Worked> worked,
                         CorrectionRows rows, boolean exitReleased, boolean locking) {
        // 7. The month each change is paid in (Q1, AJ-22). The originals are in payroll-month order, so walking from
        //    the later of the original's month and the previous change's month gives the same months as walking from
        //    each original's own (every month before a found one is released), and the month locks come out ascending.
        List<YearMonth> months = new ArrayList<>();
        YearMonth previous = null;
        for (Worked w : worked) {
            YearMonth from = w.original().getPayrollYearMonth();
            if (previous != null && from.isBefore(previous)) {
                from = previous;
            }
            YearMonth month;
            if (from.equals(previous)) {
                month = previous;
            } else if (locking) {
                month = payrollMonths.lockUnreleasedMonth(companyId, from);
            } else {
                month = payrollMonths.findUnreleasedMonth(companyId, from);
            }
            months.add(month);
            previous = month;
        }

        // 8. Month by month (ascending, after every month lock): the ceilings' headroom, then each change.
        List<Change> changes = new ArrayList<>();
        int start = 0;
        while (start < worked.size()) {
            YearMonth month = months.get(start);
            int end = start;
            while (end < worked.size() && months.get(end).equals(month)) {
                end++;
            }
            List<Worked> inMonth = worked.subList(start, end);
            MonthUse use = monthUse(workerId, assignmentId, month, inMonth, rows, locking);
            for (Worked w : inMonth) {
                changes.add(change(w, month, use, rows, exitReleased));
            }
            start = end;
        }
        return changes;
    }

    /**
     * One month's ceiling headroom. The running totals are locked when a payable change is paid in the month (its
     * lines will change them), else only read. The assignment's HELD credits of the month count too, netted with their
     * sign, for a HELD and a payable change alike (plan §18 AP-2, AS-36, as for a new credit): their release adds them
     * as saved, so they must still fit under the ceiling.
     */
    private MonthUse monthUse(UUID workerId, UUID assignmentId, YearMonth month, List<Worked> inMonth,
                              CorrectionRows rows, boolean locking) {
        Set<UUID> capped = new LinkedHashSet<>();
        inMonth.forEach(w -> capped.addAll(rows.cappedRowIds(w.original())));
        if (capped.isEmpty()) {
            return new MonthUse(null, new HashMap<>(), new HashMap<>());
        }
        boolean anyPayable = inMonth.stream().anyMatch(w -> !w.held());
        RunningTotals.Month totals = locking && anyPayable
                ? runningTotals.lock(workerId, month, capped)
                : runningTotals.peek(workerId, month, capped);
        Map<UUID, BigDecimal> held = PayrollCreditService.heldInPayrollMonth(statutoryLines, assignmentId, month,
                List.copyOf(capped));
        return new MonthUse(totals, new HashMap<>(totals.already()), new HashMap<>(held));
    }

    /**
     * One original's change in its month: the ceiling cut per capped row (in processing order, so two changes of the
     * month see each other), the statutory lines, the totals, the money state, and the warnings. Arrears lines are
     * ARREARS lines with the working as their note (plan §18 AT-3), and get no deductions check (AT-12).
     */
    private Change change(Worked w, YearMonth month, MonthUse use, CorrectionRows rows, boolean exitReleased) {
        PayrollCredit original = w.original();
        boolean held = w.held();
        LocalDate date = original.getCreditDate();
        List<UUID> cappedRows = rows.cappedRowIds(original);

        List<StatutoryLine> statutory = new ArrayList<>();
        Map<UUID, BigDecimal> limitedChange = new LinkedHashMap<>();
        List<RunningTotals.Month.Line> totalsLines = new ArrayList<>();
        List<String> cutNotes = new ArrayList<>();
        for (StatutoryDelta delta : w.deltas().statutory()) {
            UUID componentId = delta.statutoryComponentId();
            BigDecimal amount;
            BigDecimal notDeducted = CorrectionDeltas.money(BigDecimal.ZERO);
            String note = null;
            if (cappedRows.contains(componentId)) {
                BigDecimal monthlyCap = rows.monthlyCap(original, componentId);
                Capped capped = CorrectionDeltas.cap(delta.effectiveDelta(), delta.limitedSoFar(),
                        use.used(componentId), monthlyCap);
                amount = capped.lineAmount();
                use.take(componentId, amount, held);
                if (capped.limitedChange().signum() != 0) {
                    limitedChange.put(componentId, capped.limitedChange());
                }
                if (capped.limitedChange().signum() > 0) {
                    notDeducted = capped.limitedChange();
                    note = PayText.inr(notDeducted) + " not deducted: the worker's "
                            + rows.rowName(original, componentId) + " for " + month.format(MONTH_NAME)
                            + " is at its ceiling (" + PayText.inr(monthlyCap) + " a month)";
                    cutNotes.add(note);
                }
                if (!held && (delta.baseDelta().signum() != 0 || amount.signum() != 0)) {
                    totalsLines.add(new RunningTotals.Month.Line(componentId, delta.baseDelta(), amount));
                }
            } else {
                amount = delta.effectiveDelta();
            }
            if (delta.baseDelta().signum() != 0 || amount.signum() != 0) {
                StatutoryLineKind kind = w.arrears() ? StatutoryLineKind.ARREARS : StatutoryLineKind.CORRECTION;
                String lineNote = w.arrears() ? withCutNote(w.arrearsNotes().get(componentId), note) : note;
                statutory.add(new StatutoryLine(kind, componentId, rateIdFor(original, componentId, rows),
                        delta.paidBy(), delta.baseDelta(), amount, notDeducted, lineNote));
            }
        }

        BigDecimal gross = BigDecimal.ZERO;
        BigDecimal fund = BigDecimal.ZERO;
        for (EarningDelta earning : w.deltas().earnings()) {
            gross = gross.add(earning.amount());
            if (earning.goesTo() == PayDestination.FUND) {
                fund = fund.add(earning.amount());
            }
        }
        BigDecimal worker = BigDecimal.ZERO;
        BigDecimal company = BigDecimal.ZERO;
        for (StatutoryLine line : statutory) {
            if (line.paidBy() == PaidBy.WORKER) {
                worker = worker.add(line.amount());
            } else {
                company = company.add(line.amount());
            }
        }
        BigDecimal topUp = w.deltas().minWageTopUp();
        // A correction takes and refunds no deductions (Q13), so its net is the same formula without them.
        BigDecimal net = gross.subtract(worker).subtract(fund);

        List<String> warnings = new ArrayList<>(cutNotes);
        // Arrears change no wages, so they leave the day's deductions as they were: no deductions check (AT-12).
        String wallWarning = w.arrears() ? null : wallWarning(original, w.target(), date);
        if (wallWarning != null) {
            warnings.add(wallWarning);
        }

        String status;
        String releaseKind;
        if (held) {
            status = PayrollCreditStatus.HELD.name();
            releaseKind = null;
        } else {
            // The start rule; never "with its month": a correction is only paid in a month that isn't released.
            Optional<ReleaseKind> kind = PayrollCredit.releaseKindFor(original.getVacancyType(), false, exitReleased);
            status = (kind.isPresent() ? PayrollCreditStatus.RELEASED : PayrollCreditStatus.PENDING).name();
            releaseKind = kind.map(Enum::name).orElse(null);
        }

        CreditCorrection view = new CreditCorrection(original.getId(), original.getCreditType().name(), month,
                status, releaseKind, CorrectionDeltas.money(gross), CorrectionDeltas.money(worker),
                CorrectionDeltas.money(company), CorrectionDeltas.money(fund), CorrectionDeltas.money(topUp),
                CorrectionDeltas.money(net),
                w.deltas().earnings().stream()
                        .map(e -> new CorrectionPreview.EarningChange(e.payComponentId(), e.extraPayPart(), e.amount()))
                        .toList(),
                statutory.stream()
                        .map(s -> new CorrectionPreview.StatutoryChange(s.componentId(), s.paidBy().name(),
                                CorrectionDeltas.money(s.base()), CorrectionDeltas.money(s.amount()),
                                CorrectionDeltas.money(s.notDeducted())))
                        .toList(),
                warnings);
        PayrollCredit.CorrectionAmounts amounts = new PayrollCredit.CorrectionAmounts(gross, worker, company, fund,
                topUp, w.target() != null && w.target().lowDay());
        return new Change(original, month, held, amounts, w.deltas().earnings(), statutory, limitedChange,
                totalsLines, held ? null : use.totals(), w.targetFacts(), rows.statutoryVersions(original), cutNotes,
                wallWarning, view);
    }

    /** An arrears line's note: the working, then the ceiling's note when one cut the line. */
    private static String withCutNote(String arrearsNote, String cutNote) {
        if (arrearsNote == null) {
            return cutNote;
        }
        return cutNote == null ? arrearsNote : arrearsNote + "; " + cutNote;
    }

    /**
     * The deductions check (Q13): a correction takes and refunds no deductions, so when the corrected day credit no
     * longer leaves room under the walls ({@code MAX_TOTAL_DEDUCTION_PERCENT}, {@code MIN_WAGE_WALL}, with exactly
     * the formula of {@link CreditDeductions#take}) for what its original took, staff are told to settle it by hand.
     * Only a day credit (DAY, SALARY_DAY) takes deductions.
     *
     * @param target what the corrected day pays for the original's type, or {@code null} when it pays nothing
     * @return the warning, or {@code null} when the deductions still fit
     */
    private String wallWarning(PayrollCredit original, PayResult target, LocalDate date) {
        CreditType type = original.getCreditType();
        BigDecimal applied = original.getTotalDeductionsApplied();
        if ((type != CreditType.DAY && type != CreditType.SALARY_DAY) || applied.signum() <= 0) {
            return null;
        }
        BigDecimal wages = BigDecimal.ZERO;
        BigDecimal floor = BigDecimal.ZERO;
        if (target != null) {
            PayrollCreditService.LineTotals totals = PayrollCreditService.LineTotals.of(target);
            wages = totals.gross().subtract(totals.fund());
            floor = target.minimumWageFloor() == null ? BigDecimal.ZERO : target.minimumWageFloor();
        }
        BigDecimal allowed = deductions.maxAllowedOn(date, wages, floor);
        if (applied.compareTo(allowed) <= 0) {
            return null;
        }
        return "The day's deductions of " + PayText.inr(applied) + " no longer fit the " + deductions.wallTextOn(date)
                + " after this correction (" + PayText.inr(allowed) + " allowed). Refunds aren't automatic yet: settle"
                + " the difference by hand.";
    }

    /**
     * The rate row a correction's statutory line names: the row's rate row in the law the day is priced under (plan §18
     * AT-7). With no late notice that is the original's own line's rate row (the loader checked the two agree); after a
     * notice's arrears it is the notice's, the rate the line's amount is worked out at.
     */
    private static UUID rateIdFor(PayrollCredit original, UUID componentId, CorrectionRows rows) {
        UUID rateId = rows.rateIdOf(original, componentId);
        if (rateId == null) {
            throw new IllegalStateException("No rate row for statutory component " + componentId + " in the law used");
        }
        return rateId;
    }

    // =================================================================================================================
    // Value types
    // =================================================================================================================

    /**
     * One original whose amounts change: what the corrected day should pay for it, and the change.
     *
     * @param targetInput  the engine input of what the day should pay; {@code null} when it pays nothing for the type,
     *                     and for arrears
     * @param target       its engine run; {@code null} likewise
     * @param targetFacts  the facts the target run used, for the correction's snapshot; {@code null} likewise
     * @param arrearsNotes for a late notice's arrears, each row's working (the line notes); {@code null} for an
     *                     attendance correction
     */
    record Worked(PayrollCredit original, PayInput targetInput, PayResult target, Deltas deltas,
                  CreditSnapshot.Facts targetFacts, Map<UUID, String> arrearsNotes) {

        boolean held() {
            return original.getStatus() == PayrollCreditStatus.HELD;
        }

        /** Whether these are a late notice's arrears (step 2a-3), not an attendance correction. */
        boolean arrears() {
            return arrearsNotes != null;
        }
    }

    /**
     * One change ready to post.
     *
     * @param totals      the month's running totals as locked (a payable change with capped rows only), else
     *                    {@code null}
     * @param totalsLines what the change adds to (or takes off) those totals
     * @param cutNotes    the notes of the ceiling cuts (each also a warning)
     * @param wallWarning the deductions warning, or {@code null}
     * @param view        the change as the preview shows it
     */
    record Change(PayrollCredit original, YearMonth month, boolean held,
                  PayrollCredit.CorrectionAmounts amounts, List<EarningDelta> earnings,
                  List<StatutoryLine> statutory, Map<UUID, BigDecimal> limitedChange,
                  List<RunningTotals.Month.Line> totalsLines, RunningTotals.Month totals,
                  CreditSnapshot.Facts targetFacts,
                  List<VacancyPayQuote.StatutoryVersionUsed> statutoryVersions, List<String> cutNotes,
                  String wallWarning, CreditCorrection view) {
    }

    /**
     * One correction statutory line.
     *
     * @param kind        CORRECTION for an attendance correction, ARREARS for a late notice's arrears (base 0)
     * @param amount      the change posted (after any ceiling cut)
     * @param notDeducted the part of an increase the ceiling cut this time (0 or more)
     * @param note        why part of it was not deducted, or {@code null}; an arrears line's working first
     */
    record StatutoryLine(StatutoryLineKind kind, UUID componentId, UUID rateId, PaidBy paidBy, BigDecimal base,
                         BigDecimal amount, BigDecimal notDeducted, String note) {
    }

    /**
     * One target month's use of each capped row while its changes are capped, kept in memory so two changes of the
     * month see each other: what payable credits took (the running total, never below zero, as
     * {@code PayrollRunningTotal.applyCorrection} keeps it) and what the assignment's HELD credits took (netted with
     * their sign).
     */
    private static final class MonthUse {

        private final RunningTotals.Month totals;
        private final Map<UUID, BigDecimal> payable;
        private final Map<UUID, BigDecimal> held;

        private MonthUse(RunningTotals.Month totals, Map<UUID, BigDecimal> payable, Map<UUID, BigDecimal> held) {
            this.totals = totals;
            this.payable = payable;
            this.held = held;
        }

        RunningTotals.Month totals() {
            return totals;
        }

        /**
         * What the row has taken in the month so far: the payable total plus the assignment's HELD lines, netted with
         * their sign, the same sum {@link PayrollCreditService#ingestDay} gives the engine for a new credit (plan §18
         * AP-2). A HELD correction paid in a later month than its original can make the HELD part negative, and it
         * still counts: the HELD credits of a payroll month are released into one month together and netted there, or
         * forfeited together, and a payable credit sits beside them only between the trial's pass and their release.
         * {@link CorrectionDeltas#cap} keeps the headroom at zero or more.
         */
        BigDecimal used(UUID componentId) {
            return payable.getOrDefault(componentId, BigDecimal.ZERO).max(BigDecimal.ZERO)
                    .add(held.getOrDefault(componentId, BigDecimal.ZERO));
        }

        /** Counts a change's line on the row: a HELD change with the held credits, a payable one in the total. */
        void take(UUID componentId, BigDecimal amount, boolean heldChange) {
            if (heldChange) {
                held.merge(componentId, amount, BigDecimal::add);
            } else {
                payable.put(componentId, payable.getOrDefault(componentId, BigDecimal.ZERO).add(amount)
                        .max(BigDecimal.ZERO));
            }
        }
    }
}
