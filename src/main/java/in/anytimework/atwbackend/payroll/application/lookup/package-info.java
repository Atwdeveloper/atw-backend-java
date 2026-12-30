/**
 * Public API of the payroll module (Spring Modulith named interface "api"). Other modules depend only on the types
 * here, never on the services behind the admin screens (for example
 * {@code payroll.settings.application.PayrollSettingService}), which stay internal:
 * <ul>
 *   <li><b>Credit ingestion</b> ({@link PayrollCreditIngestionService}, {@link PayrollIngestionRequest}): the
 *       attendance module's payroll sweep hands payroll one employed day at a time, releases or forfeits an
 *       assignment's held trial credits (plan §8.2 flow 3), and releases a departed Salary worker's Pending pay at
 *       their exit (step 1i, plan §18 AJ-21). Payroll never reads vacancy or attendance itself: they depend on
 *       payroll, not the reverse.</li>
 *   <li><b>Corrections</b> ({@link PayrollCorrectionService}, {@link CorrectionMeta}, {@link CorrectionPreview},
 *       {@link CorrectionResult}, {@link PostedCorrection}, {@link PostedCorrectionCredit}): an approved change to a
 *       credited day is previewed and then posted as new CORRECTION credits for the difference, never by changing a
 *       saved credit (step 2a, plan §18 AS). The corrected day travels as a {@link PayrollIngestionRequest}, which may
 *       be an absence. What was posted for an approval is read back with
 *       {@link PayrollCorrectionService#findPosted} (step 2a-2: the approvals queue and a retried approve, plan §18
 *       AS-58, with attendance's text of what changed, AS-61).</li>
 *   <li><b>Month-end adjustment</b> ({@link PayrollCreditIngestionService#postMonthEndAdjustment},
 *       {@link MonthEndAdjustmentTrigger}, {@link SalaryMonthFacts}, {@link SalaryMonthFactsSource},
 *       {@link MonthEndAdjustmentResult}): in Fixed Month days mode, attendance hands payroll a Salary month whose
 *       employed days have ended and a way to read its facts; payroll posts what the month's adjustment still owes as
 *       a MONTH_END_ADJUSTMENT credit (step 2b, plan §18 AU). Calendar mode posts nothing.</li>
 *   <li><b>Month net</b> ({@link PayrollMonthNetCheckService}): the nightly re-check of the MONTH_NET_NEGATIVE
 *       anomaly, one open per worker and payroll month while the month's payable net is below zero (step 2a-2, plan
 *       §18 AS-62). Attendance's nightly job runs it.</li>
 *   <li><b>Late-notice arrears</b> ({@link PayrollLateNoticeArrearsService}): the nightly catch-up of the arrears a
 *       late government notice owes the credits already made for its dates (step 2a-3, plan §18 AS-22, AT-5), the
 *       night's last step. Attendance's nightly job runs it.</li>
 *   <li><b>Salary release</b> ({@link PayrollSalaryReleaseService}, {@link SalaryReleaseRun}): the nightly job
 *       releases last month's Salary pay on billing day for every company whose month nobody released, and catches
 *       up older months still holding Pending pay (step 1i, plan §18 AJ-20, AR-8).</li>
 *   <li><b>Deductions</b> ({@link DeductionLookupService}, {@link DeductionAmount}): the worker deductions that apply
 *       to one day's credit, and the atomic claim that takes a one-time deduction only once.</li>
 *   <li><b>Settings</b> ({@link PayrollSettingLookup}, {@link NightShiftWindow},
 *       {@link PayrollRateNotConfiguredException}): the Payroll Settings in force on a date (plan §4.4), for
 *       attendance and vacancy.</li>
 *   <li><b>Vacancy pay terms and quote</b> ({@link VacancyPayTermsService}, {@link VacancyPayFacts},
 *       {@link VacancyPayValue}, {@link VacancyPayQuote}): checking a vacancy's pay values, the cost box quote, and
 *       locking the pay terms at publish (step 1e, plan §8.2 flow 4).</li>
 *   <li><b>Running vacancies</b> ({@link RunningVacancyLookup}): the published vacancies still running on or after a
 *       date (or only the vacancies asked about), with the workers assigned to them now, and the quote facts of
 *       each, for the change impact previews and the change notices (step 2d) and the Super Admin's pay terms
 *       changes (step 2e). A separated interface, like {@link PublishedOvertimeVacancyLookup}: payroll
 *       declares it and the vacancy module implements it, because payroll never reads vacancies itself.</li>
 *   <li><b>Designation statutory switches</b> ({@link DesignationStatutoryLookup},
 *       {@link DesignationStatutorySwitches}): the statutory categories a designation has switched off on a
 *       date.</li>
 *   <li><b>Worker earnings</b> ({@link WorkerEarningsLookup}): one worker's Released, Pending and Held totals, each
 *       rounded per payroll month as the pay slip rounds it, and their credits page by page, for the wallet, which
 *       never stores or rounds pay itself.</li>
 *   <li><b>Released pay guard</b> ({@link ReleasedPayGuard}): what lowering a worker's RELEASED pay does to the money
 *       they can still withdraw. An admin's correction that would take them below zero is refused, the preview warns,
 *       and an automatic posting that may have lowered it is reported. A separated interface: payroll declares it and
 *       the wallet module implements it (wallet slice 3).</li>
 * </ul>
 *
 * <p>This is its own sub-package, rather than the whole {@code application} package being the named interface, for
 * the same reason as {@code masterdata.application.lookup}/{@code company.application.lookup}: the services in
 * {@code application} must stay public (the admin controllers in a sibling package call them), yet other modules
 * must not use them.</p>
 *
 * <p>Two enums outside this package belong to the same "api" interface (type-level {@code @NamedInterface}), because
 * callers name them: {@code payroll.settings.domain.PayrollSettingKey} (the setting to read) and
 * {@code payroll.paystructure.domain.PayStructureType} (the vacancy's pay type).</p>
 */
@org.springframework.modulith.NamedInterface("api")
package in.anytimework.atwbackend.payroll.application.lookup;
