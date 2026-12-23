package in.anytimework.atwbackend.payroll.statutory.application;

import java.util.List;

/**
 * The impact preview of a change, before saving (plan §4.2): what changes in words, the warnings, and the money on
 * a sample monthly base. Counts of affected vacancies, workers and companies are not built yet: they come with
 * Phase 2's impact previews and notices to companies.
 */
public record StatutoryPreviewView(List<String> changes, List<String> warnings, StatutorySampleView sample) {
}
