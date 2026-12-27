package in.anytimework.atwbackend.payroll.paystructure.application;

/**
 * How many vacancies a pay terms change skips for one reason (payroll redesign step 2e). Only the reasons with at least
 * one vacancy are listed, in the order of {@link PayChangeSkipReason}; the counts cover every vacancy, even when the
 * listed rows are cut.
 */
public record SkipCount(PayChangeSkipReason reason, int count) {
}
