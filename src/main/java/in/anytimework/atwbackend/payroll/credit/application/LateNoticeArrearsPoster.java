package in.anytimework.atwbackend.payroll.credit.application;

import in.anytimework.atwbackend.payroll.statutory.application.StatutoryRowView;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryVersionReader;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryVersionView;

import java.time.LocalDate;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Posts one day's arrears for a late government notice (payroll redesign step 2a-3; plan §18 AS-22, AT-1 to AT-6), in
 * a transaction of its own. Implemented by {@code PayrollCorrectionServiceImpl}, so the arrears go through exactly the
 * month rule, ceiling cut, money state and posting an attendance correction uses; {@link LateNoticeArrearsServiceImpl}
 * calls it once per day through the Spring proxy, so each day commits on its own and one failing day never undoes the
 * others (AT-15).
 */
interface LateNoticeArrearsPoster {

    /**
     * Posts the day's arrears, once: under the assignment's lock, a day the notice's arrears were already posted on is
     * answered {@link ArrearsDayResult#alreadyPosted()} and nothing is written.
     *
     * @throws RuntimeException when the day can't be worked out (nothing of it is written; the pass counts it failed)
     */
    ArrearsDayResult postArrearsDay(ArrearsDayRequest request);

    /**
     * One day to post a notice's arrears on.
     *
     * @param versionId             the late notice (its statutory category version id)
     * @param notice                the notice with its category and rows
     * @param targetRowsByComponent the notice's rows by statutory component: the rows the arrears are priced on
     * @param reason                the arrears header's reason (plan §18 AT-6), at most 500 characters (the change
     *                              summary is worked out per day, from the versions its credits were last priced
     *                              under)
     * @param assignmentId          the assignment (vacancy application) whose day it is
     * @param date                  the day worked
     * @param knownVersions         statutory versions already read for the pass, by id (the notice and the version it
     *                              replaced): a credit last priced under one of them needs no read of its own
     */
    record ArrearsDayRequest(UUID versionId, StatutoryVersionReader.LateNotice notice,
                             Map<UUID, StatutoryRowView> targetRowsByComponent, String reason,
                             UUID assignmentId, LocalDate date, Map<UUID, StatutoryVersionView> knownVersions) {

        public ArrearsDayRequest {
            Objects.requireNonNull(versionId, "versionId");
            Objects.requireNonNull(notice, "notice");
            targetRowsByComponent = Map.copyOf(targetRowsByComponent);
            Objects.requireNonNull(reason, "reason");
            Objects.requireNonNull(assignmentId, "assignmentId");
            Objects.requireNonNull(date, "date");
            knownVersions = Map.copyOf(knownVersions);
        }
    }

    /**
     * What posting one day did.
     *
     * @param alreadyPosted     the notice's arrears were already posted on the day (a re-run, or another run at the
     *                          same moment): nothing was written
     * @param correctionId      the arrears header posted now; {@code null} when nothing was posted
     * @param creditsPosted     the correction credits posted now
     * @param linesNotAutomatic the rows (or whole credits) that got no automatic arrears: each credit with any has an
     *                          {@code ARREARS_NOT_AUTOMATIC} anomaly for the notice (raised once; it may be resolved
     *                          already)
     */
    record ArrearsDayResult(boolean alreadyPosted, UUID correctionId, int creditsPosted, int linesNotAutomatic) {

        /** A day the notice's arrears were already posted on. */
        static final ArrearsDayResult ALREADY_POSTED = new ArrearsDayResult(true, null, 0, 0);
    }
}
