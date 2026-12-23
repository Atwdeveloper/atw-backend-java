-- Payroll redesign: a fix to V73's backfill, found by testing the upgrade on a copy of real data (24 Dec 2026).
--
-- V73 gave every vacancy published before the redesign its type's DEFAULT pay terms, starting on the day it was
-- published (or, for one with no publish time on file, on the day V73 ran). But a vacancy saved before the redesign
-- could start, and have attendance, before that day (its start date could be in the past). The pay engine credits a
-- day only under pay terms in force on it ("No locked pay terms for this vacancy on <date>: its pay terms start on the
-- day it was published."), so the first "retry now" after the upgrade would leave those days unpaid, and each such
-- assignment's walk would stop at the first of them.
--
-- Start each backfilled period on the vacancy's first day instead: the earliest of the day it was published, its
-- start date and its first attendance day. Only V73's rows change (change kind PUBLISH with the {"backfilled": true}
-- snapshot); a vacancy published by the new code locks its pay terms when it is published and is not touched.
-- The Pay Structure version stays the one V73 chose: when this runs as part of the upgrade, each vacancy type has
-- exactly one active version, the seeded one. (A day before 1 Jan 2026 still can't be credited: the seeded Payroll
-- Settings start then.)

UPDATE vacancy_pay_structure vps
SET effective_from = first_day.day,
    updated_at     = now()
FROM vacancy v
CROSS JOIN LATERAL (
    SELECT LEAST(v.start_date,
                 (SELECT min(a.attendance_date)
                  FROM attendance a
                  JOIN vacancy_application va ON va.id = a.vacancy_application_id
                  WHERE va.vacancy_id = v.id)) AS day
) first_day
WHERE vps.vacancy_id = v.id
  AND vps.change_kind = 'PUBLISH'
  AND vps.quote_snapshot = '{"backfilled": true}'::jsonb
  AND first_day.day < vps.effective_from;
