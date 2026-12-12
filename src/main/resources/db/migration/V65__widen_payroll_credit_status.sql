-- V65__widen_payroll_credit_status.sql
-- payroll_credit.status (V58) was sized VARCHAR(20), but PayrollCreditStatus.PENDING_WALLET_CREDIT
-- (the value PayrollMonthCloseService.closeFully writes for the final "fully closed" stage) is 21
-- characters - one over the limit, so closeFully has never been able to succeed for ANY company/month.
-- Widened, not narrowed: additive and non-destructive, no existing row's value changes or is at risk.
ALTER TABLE payroll_credit ALTER COLUMN status TYPE VARCHAR(30);
