package in.anytimework.atwbackend.payroll.application.lookup;

import java.time.Instant;

/**
 * The nightly re-check of the MONTH_NET_NEGATIVE anomaly (plan §18 AS-62): one open per worker and payroll month while
 * the worker's payable net for that month (the exact sum of the net of their PENDING and RELEASED credits of that
 * month, at every company) is below zero, resolved by itself once it is back at zero or more. Every posting already
 * checks the months it changed, in its own transaction; it takes no lock for that, so two postings at the same moment
 * can leave the anomaly out of date. This step, attendance's nightly job, puts that right.
 */
public interface PayrollMonthNetCheckService {

    /** Nightly: re-checks every open MONTH_NET_NEGATIVE and every worker-month with a credit created or changed at or
     *  after {@code touchedSince}; raises and resolves as AS-62 says. Its own transaction. */
    MonthNetRecheck recheck(Instant touchedSince);

    /**
     * What one re-check did.
     *
     * @param checked  the worker-months looked at
     * @param raised   the MONTH_NET_NEGATIVE anomalies it raised (a month below zero with none open)
     * @param resolved the open ones it resolved (a month back at zero or more)
     */
    record MonthNetRecheck(int checked, int raised, int resolved) {}
}
