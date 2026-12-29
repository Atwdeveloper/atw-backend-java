package in.anytimework.atwbackend.payroll.application.lookup;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The vacancy assignments worker deductions belong to (the deduction fix, plan §18 AX). Payroll declares this type and
 * the vacancy module implements it, because vacancy depends on payroll and payroll may not call vacancy (a module
 * cycle): the same pattern as {@link RunningVacancyLookup}.
 */
public interface DeductionAssignmentLookup {

    /** The assignments among {@code vacancyApplicationIds}, by id; unknown ids are left out. Any number of ids. */
    Map<UUID, DeductionAssignment> find(Collection<UUID> vacancyApplicationIds);

    /** Every assignment of one vacancy, ended ones included (to list a vacancy's deductions); none for an unknown id. */
    List<UUID> assignmentIdsOfVacancy(UUID vacancyId);

    /**
     * One assignment, as deductions need it.
     *
     * @param active            accepted and not ended: the vacancy module's one meaning of an active assignment
     * @param assignmentEndedAt when it ended; {@code null} while it hasn't
     */
    record DeductionAssignment(UUID vacancyApplicationId, UUID vacancyId, String vacancyCode, UUID companyId,
                               UUID workerId, LocalDate vacancyStartDate, LocalDate vacancyEndDate, boolean active,
                               Instant assignmentEndedAt) {
    }
}
