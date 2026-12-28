package in.anytimework.atwbackend.payroll.statutory.application;

import in.anytimework.atwbackend.payroll.changenotice.application.ChangeImpactView;

import java.util.List;

/**
 * The impact preview of a change, before saving (plan §4.2): what changes in words, the warnings, the money on a
 * sample monthly base, and who and what the change touches ({@code impact}, payroll redesign step 2d): the running
 * vacancies, workers and companies it reaches, its monthly money worked out from last month's credits, and for a late
 * notice the credits already made from its date.
 */
public record StatutoryPreviewView(List<String> changes, List<String> warnings, StatutorySampleView sample,
                                   ChangeImpactView impact) {
}
