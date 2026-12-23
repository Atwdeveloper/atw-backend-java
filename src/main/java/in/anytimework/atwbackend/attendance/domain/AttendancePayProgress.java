package in.anytimework.atwbackend.attendance.domain;

import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;

import java.time.LocalDate;
import java.util.UUID;

/**
 * How far one assignment's pay is settled (table {@code attendance_pay_progress}, V79; payroll redesign step 1h-3, plan
 * §18 AJ-10, AL-4): one row per {@code vacancy_application}, at most.
 *
 * <p><b>The mark.</b> Every employed day up to and including {@link #settledThrough} is credited in full or pays
 * nothing (an absence, a leave day, a non-Salary week-off, an ended assignment's missed day). The mark never passes a
 * row-less working day of an active assignment, and a manual entry on or before the mark moves it back. Days are
 * credited one at a time as they become final, in any order, so "the newest credit date" no longer says how far the days
 * are done; this mark replaces it as the point where the payroll walk and the attendance close-out resume. No row = no
 * mark: both start at the assignment's first employed day.</p>
 *
 * <p>Written ONLY through {@link AttendancePayProgressRepository}'s two statements: {@code advance}, which only moves
 * the mark forward (creating the row the first time), and {@code moveBack}, which only moves it backward. Neither ever
 * loads this entity, so the class is mapped for reading and for Hibernate's schema validation only; there is no
 * constructor to create one in Java. Derived progress, not financial history: the row goes with its application
 * ({@code ON DELETE CASCADE}).</p>
 */
@Getter
@Entity
@Table(name = "attendance_pay_progress")
public class AttendancePayProgress extends BaseEntity {

    /** The assignment ({@code vacancy_application}) whose days this mark covers; never changes. */
    @Column(name = "vacancy_application_id", nullable = false, updatable = false)
    private UUID vacancyApplicationId;

    /** The last date up to which every employed day is settled (see this class's Javadoc). */
    @Column(name = "settled_through", nullable = false)
    private LocalDate settledThrough;

    protected AttendancePayProgress() {
        // required by JPA
    }
}
