package in.anytimework.atwbackend.payroll.paystructure.application;

import java.util.List;

/**
 * The Activate dialog's checks for a date (design §8.1 #13): the exact list the approved screen shows, ✅ lines
 * included, in the mockup's order.
 *
 * @param canActivate no ⛔ line
 * @param revision    the structure's lock token now (read without a lock), for the Activate call
 */
public record PayStructureActivationCheckView(List<ActivationItem> items, boolean canActivate, int blockCount,
                                              int warnCount, long revision) {

    public PayStructureActivationCheckView {
        items = List.copyOf(items);
    }

    /** Counts the lines of one check. */
    public static PayStructureActivationCheckView of(List<ActivationItem> items, long revision) {
        int blocks = (int) items.stream().filter(ActivationItem::isBlock).count();
        int warns = (int) items.stream().filter(i -> i.status() == ActivationItem.Status.WARN).count();
        return new PayStructureActivationCheckView(items, blocks == 0, blocks, warns, revision);
    }
}
