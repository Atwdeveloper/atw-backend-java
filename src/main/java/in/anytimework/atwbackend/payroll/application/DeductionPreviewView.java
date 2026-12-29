package in.anytimework.atwbackend.payroll.application;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * What a deduction would do, before it is made ({@code DeductionService.preview}): the dates it would get and plain
 * sentences for the dialog.
 *
 * @param deductFrom             the start it would get (the default filled in when none was sent)
 * @param fromDayAlreadyCredited the assignment's pay for {@code deductFrom} is already credited, so that day can't be
 *                               charged: a one-time deduction comes out of the next worked day, a recurring one starts
 *                               with it
 * @param notes                  what will happen, in order, to show as they are
 */
public record DeductionPreviewView(
        UUID vacancyApplicationId,
        String vacancyCode,
        LocalDate deductFrom,
        LocalDate deductUntil,
        boolean needsApproval,
        boolean fromDayAlreadyCredited,
        List<String> notes
) {
    public DeductionPreviewView {
        notes = List.copyOf(notes);
    }
}
