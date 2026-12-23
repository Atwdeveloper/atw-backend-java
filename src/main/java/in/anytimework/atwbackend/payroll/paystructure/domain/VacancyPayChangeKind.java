package in.anytimework.atwbackend.payroll.paystructure.domain;

/**
 * Why a period of a vacancy's pay terms starts (plan §9.3): the first period comes from publishing; Super Admin's
 * "move to a newer version" and "break a lock" (Phase 2) add later periods. Stored as text in
 * {@code vacancy_pay_structure.change_kind}.
 */
public enum VacancyPayChangeKind {
    PUBLISH,
    MOVE,
    LOCK_BREAK
}
