package in.anytimework.atwbackend.payroll.changenotice.application;

import in.anytimework.atwbackend.masterdata.application.lookup.MinimumWageRateChangedEvent;
import in.anytimework.atwbackend.payroll.changenotice.domain.ChangeSourceKind;
import in.anytimework.atwbackend.shared.exception.ApplicationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;

import java.util.UUID;
import java.util.function.Supplier;

/**
 * Emails the affected companies right after a payroll change is saved or withdrawn (payroll redesign step 2d): hands
 * each {@link PayrollChangeSavedEvent} to {@link ChangeNoticeService#notifyChange}, each
 * {@link PayrollChangeWithdrawnEvent} to {@link ChangeNoticeService#notifyWithdrawn}, and each masterdata
 * {@link MinimumWageRateChangedEvent} to one or the other by its kind ({@code SAVED} → the change notice,
 * {@code WITHDRAWN} → the withdrawal).
 *
 * <p>Shaped like {@code payroll.credit.application.LateNoticeArrearsListener}: {@code @ApplicationModuleListener} runs
 * it asynchronously after the change's transaction commits, tracked by Spring Modulith's event publication registry
 * (the {@code event_publication} table), so a notice is never lost when the process stops before it runs, and a failed
 * email never undoes the change.</p>
 *
 * <p><b>No surrounding transaction</b> ({@link Propagation#NOT_SUPPORTED}): a notice runs one short transaction per
 * company, each of which must commit on its own (the company's recipient row with its queued email), which one
 * surrounding transaction would turn into a single long one. The registry's completion interceptor wraps the method
 * from outside, so the publication is still marked completed or failed.</p>
 *
 * <p><b>Failures are never swallowed.</b> A change whose row no longer exists is logged and completes (nothing can be
 * sent). Any other failure (a company that couldn't be told, the facts or contacts that couldn't be read) is logged at
 * WARN for a business failure, at ERROR for anything else, and rethrown: the registry then marks the publication FAILED
 * and the outbox job resends it; the re-run tells only the companies not told yet. Swallowing one would mark the
 * publication completed and lose the retry.</p>
 *
 * <p><b>Stored contract.</b> {@link #SAVED_ID}, {@link #WITHDRAWN_ID} and {@link #MINIMUM_WAGE_ID} are saved in
 * {@code event_publication.listener_id} and the events' class names in {@code event_type}: never rename any of them
 * without migrating the stored rows, or the publications still outstanding are orphaned.</p>
 *
 * <p><b>The switch.</b> Not started when {@code atw.payroll.change-notices.enabled=false} (the test profile; the
 * change-notice tests switch it on): the events then have no listener, so nothing is recorded or emailed, and a change
 * saved meanwhile is never told later.</p>
 */
@Component
@ConditionalOnProperty(name = "atw.payroll.change-notices.enabled", havingValue = "true", matchIfMissing = true)
class ChangeNoticeListener {

    /** The saved-change listener's id in {@code event_publication.listener_id}; a stored contract. */
    static final String SAVED_ID = "payroll.change-notice.saved";

    /** The withdrawn-change listener's id in {@code event_publication.listener_id}; a stored contract. */
    static final String WITHDRAWN_ID = "payroll.change-notice.withdrawn";

    /** The minimum-wage listener's id in {@code event_publication.listener_id}; a stored contract. */
    static final String MINIMUM_WAGE_ID = "payroll.change-notice.minimum-wage";

    private static final Logger log = LoggerFactory.getLogger(ChangeNoticeListener.class);

    private final ChangeNoticeService service;

    ChangeNoticeListener(ChangeNoticeService service) {
        this.service = service;
    }

    @ApplicationModuleListener(id = SAVED_ID, propagation = Propagation.NOT_SUPPORTED)
    void onSaved(PayrollChangeSavedEvent event) {
        run("change", event.sourceKind(), event.sourceId(),
                () -> service.notifyChange(event.sourceKind(), event.sourceId()));
    }

    @ApplicationModuleListener(id = WITHDRAWN_ID, propagation = Propagation.NOT_SUPPORTED)
    void onWithdrawn(PayrollChangeWithdrawnEvent event) {
        run("withdrawal", event.sourceKind(), event.sourceId(),
                () -> service.notifyWithdrawn(event.sourceKind(), event.sourceId()));
    }

    @ApplicationModuleListener(id = MINIMUM_WAGE_ID, propagation = Propagation.NOT_SUPPORTED)
    void onMinimumWageRateChanged(MinimumWageRateChangedEvent event) {
        UUID rateId = event.minimumWageRateId();
        switch (event.kind()) {
            case SAVED -> run("change", ChangeSourceKind.MINIMUM_WAGE_RATE, rateId,
                    () -> service.notifyChange(ChangeSourceKind.MINIMUM_WAGE_RATE, rateId));
            case WITHDRAWN -> run("withdrawal", ChangeSourceKind.MINIMUM_WAGE_RATE, rateId,
                    () -> service.notifyWithdrawn(ChangeSourceKind.MINIMUM_WAGE_RATE, rateId));
        }
    }

    private static void run(String notice, ChangeSourceKind sourceKind, UUID sourceId, Supplier<String> call) {
        try {
            String summary = call.get();
            log.info("Payroll change notice ({}) for {} {}: {}", notice, sourceKind, sourceId, summary);
        } catch (ApplicationException e) {
            log.warn("Couldn't send the payroll change notice ({}) for {} {}: {}", notice, sourceKind, sourceId,
                    e.getMessage());
            throw e;
        } catch (RuntimeException e) {
            log.error("Couldn't send the payroll change notice ({}) for {} {}; the publication stays incomplete",
                    notice, sourceKind, sourceId, e);
            throw e;
        }
    }
}
