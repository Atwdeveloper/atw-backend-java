package in.anytimework.atwbackend.payroll.cancellation.application;

import in.anytimework.atwbackend.payroll.application.lookup.CancellationCompensationService;
import in.anytimework.atwbackend.payroll.application.lookup.CancellationQuote;
import in.anytimework.atwbackend.payroll.application.lookup.CancellationQuoteRequest;
import in.anytimework.atwbackend.payroll.application.lookup.CancellationRecord;
import in.anytimework.atwbackend.payroll.application.lookup.CancellationRecordRequest;
import in.anytimework.atwbackend.payroll.cancellation.domain.CancellationCharge;
import in.anytimework.atwbackend.payroll.cancellation.domain.CancellationChargeRepository;
import in.anytimework.atwbackend.payroll.cancellation.domain.CancellationChargeShare;
import in.anytimework.atwbackend.payroll.cancellation.domain.CancellationChargeShareRepository;
import in.anytimework.atwbackend.payroll.engine.CancellationCompensation;
import in.anytimework.atwbackend.payroll.engine.PayCalculator;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.settings.application.PayrollSettingReader;
import in.anytimework.atwbackend.payroll.settings.domain.CancellationWindow;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * The money side of a cancel or shorten (payroll redesign step 2h, plan §4.7, §18 BB), for the vacancy module:
 * the window's % for the hours left before the first removed day's shift start, times each booked worker's one-day
 * wage ({@link CancellationCompensation}), on the settings in force today (the confirm's day). Each share is rounded
 * half-up to the paisa and the total is their sum, so the shares always add up to what the company is billed.
 *
 * <p>The hours left are counted in whole minutes: 12 hours and 30 seconds is "within 12 h". The preview and the confirm
 * run the same code on the same facts, so they agree unless a fact changed in between (the vacancy module compares
 * the two and refuses the confirm then).</p>
 */
@Service
@Transactional(readOnly = true)
class CancellationCompensationServiceImpl implements CancellationCompensationService {

    private static final BigDecimal SIXTY = BigDecimal.valueOf(60);
    /** "No end": a booking still running when the sweep asks (BB-6). */
    private static final Instant FAR_FUTURE = Instant.parse("9999-12-31T00:00:00Z");

    private final CancellationChargeRepository charges;
    private final CancellationChargeShareRepository shares;
    private final PayrollSettingReader settings;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    CancellationCompensationServiceImpl(CancellationChargeRepository charges, CancellationChargeShareRepository shares,
                                        PayrollSettingReader settings, ObjectMapper objectMapper, Clock clock) {
        this.charges = charges;
        this.shares = shares;
        this.settings = settings;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    @Override
    public CancellationQuote quote(CancellationQuoteRequest request) {
        return work(request).quote();
    }

    @Override
    public Optional<CancellationRecord> findByRequestId(UUID requestId) {
        return charges.findByRequestId(requestId).map(c -> toRecord(c, (int) shares.countByChargeId(c.getId())));
    }

    @Override
    @Transactional
    public CancellationRecord record(CancellationRecordRequest request) {
        CancellationQuoteRequest facts = request.facts();
        Worked worked = work(facts);
        CancellationQuote quote = worked.quote();
        CancellationCharge charge = charges.save(new CancellationCharge(new CancellationCharge.Draft(
                request.requestId(), facts.vacancyId(), facts.companyId(), request.vacancyCode(), facts.vacancyType(),
                request.action(), request.oldEndDate(), request.lastKeptDay(), facts.firstRemovedDay(),
                facts.shiftStartsAt(), quote.hoursBefore(), quote.windowPercent(), facts.payRate(),
                quote.oneDayWage(), facts.booked().size(), facts.workersOnLeave(), quote.total(),
                request.requestedBy(), request.adminId(), facts.now(), worked.settingsSnapshot())));
        List<CancellationChargeShare> rows = new ArrayList<>(quote.shares().size());
        for (CancellationQuote.Share share : quote.shares()) {
            rows.add(new CancellationChargeShare(charge.getId(), share.vacancyApplicationId(), share.workerId(),
                    share.amount()));
        }
        shares.saveAll(rows);
        return toRecord(charge, rows.size());
    }

    @Override
    public boolean cutShortBetween(UUID vacancyId, Instant from, Instant to) {
        return charges.existsByVacancyIdAndConfirmedAtBetween(vacancyId, from != null ? from : Instant.EPOCH,
                to != null ? to : FAR_FUTURE);
    }

    private Worked work(CancellationQuoteRequest r) {
        LocalDate today = LocalDate.now(clock);
        List<CancellationWindow> windows = settings.cancellationWindows(today)
                .orElseThrow(() -> missing(PayrollSettingKey.CANCELLATION_WINDOWS, today));
        BigDecimal pieceRateDayWage = r.vacancyType() == PayStructureType.PIECE_RATE
                ? settings.number(PayrollSettingKey.CANCELLATION_PIECE_RATE_DAY_WAGE, today)
                        .orElseThrow(() -> missing(PayrollSettingKey.CANCELLATION_PIECE_RATE_DAY_WAGE, today))
                : null;
        String snapshot = snapshot(windows, pieceRateDayWage, r.earliestCheckInHours());
        if (r.firstRemovedDay() == null) {
            // Only week-offs removed (or nothing): no working day lost, so nothing to pay.
            return new Worked(new CancellationQuote(null, BigDecimal.ZERO.setScale(4), BigDecimal.ZERO, List.of(),
                    BigDecimal.ZERO.setScale(2)), snapshot);
        }
        long minutes = Math.max(0, Duration.between(r.now(), r.shiftStartsAt()).toMinutes());
        BigDecimal hoursLeft = BigDecimal.valueOf(minutes).divide(SIXTY, 6, RoundingMode.HALF_UP);
        BigDecimal percent = CancellationCompensation.windowPercent(windows, hoursLeft);
        BigDecimal paidHours = BigDecimal.valueOf(r.paidMinutesPerShift()).divide(SIXTY, PayCalculator.MC);
        BigDecimal oneDayWage = CancellationCompensation.oneDayWage(r.vacancyType(), r.payRate(), paidHours,
                r.firstRemovedDay().lengthOfMonth(), pieceRateDayWage).setScale(6, RoundingMode.HALF_UP);
        BigDecimal each = CancellationCompensation.share(oneDayWage, percent).setScale(2, RoundingMode.HALF_UP);
        List<CancellationQuote.Share> result = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO.setScale(2);
        if (each.signum() > 0) {
            for (CancellationQuoteRequest.BookedWorker booked : r.booked()) {
                result.add(new CancellationQuote.Share(booked.vacancyApplicationId(), booked.workerId(), each));
                total = total.add(each);
            }
        }
        return new Worked(new CancellationQuote(BigDecimal.valueOf(minutes).divide(SIXTY, 2, RoundingMode.DOWN),
                percent.setScale(4, RoundingMode.HALF_UP), oneDayWage, result, total), snapshot);
    }

    /** The settings the charge was worked out with, as JSON (kept with the record). */
    private String snapshot(List<CancellationWindow> windows, BigDecimal pieceRateDayWage,
                            BigDecimal earliestCheckInHours) {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("cancellationWindows", windows);
        if (pieceRateDayWage != null) {
            values.put("pieceRateDayWage", pieceRateDayWage);
        }
        values.put("earliestCheckInHours", earliestCheckInHours);
        return objectMapper.writeValueAsString(values);
    }

    private static BusinessRuleException missing(PayrollSettingKey key, LocalDate date) {
        return new BusinessRuleException("Payroll Settings has no value for \"" + key.label() + "\" on " + date
                + ". Set it first (Payroll Settings → Cancellation).");
    }

    static CancellationRecord toRecord(CancellationCharge c, int workersCharged) {
        return new CancellationRecord(c.getId(), c.getRequestId(), c.getVacancyId(), c.getAction(), c.getOldEndDate(),
                c.getLastKeptDay(), c.getFirstRemovedDay(), c.getWindowPercent(), workersCharged, c.getTotalAmount(),
                c.getStatus().name(), c.getConfirmedAt());
    }

    /** A worked-out charge and the settings behind it. */
    private record Worked(CancellationQuote quote, String settingsSnapshot) {
    }
}
