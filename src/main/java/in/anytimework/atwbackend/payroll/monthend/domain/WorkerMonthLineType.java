package in.anytimework.atwbackend.payroll.monthend.domain;

/** What a frozen month's row is ({@link PayrollWorkerMonthLine}). */
public enum WorkerMonthLineType {
    /** An earnings row: a component and destination, or step 2b's month-end adjustment of one work month. */
    EARNING,
    /** A statutory row of one payer. */
    STATUTORY,
    /** One worker deduction's month total. */
    DEDUCTION
}
