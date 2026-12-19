package in.anytimework.atwbackend.payroll.statutory.application;

import java.util.List;

/**
 * The impact preview of a change, before saving (plan §4.2): what changes in words, the warnings, and the money on
 * a sample monthly base. Counts of affected vacancies, workers and companies join it once the pay engine and the
 * vacancy locks exist (steps 1d and 1e).
 */
public record StatutoryPreviewView(List<String> changes, List<String> warnings, StatutorySampleView sample) {
}
