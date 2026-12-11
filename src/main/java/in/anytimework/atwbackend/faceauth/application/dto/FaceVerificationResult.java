package in.anytimework.atwbackend.faceauth.application.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Outcome of a 1:1 face-verification call against one claimed worker identity. Unlike
 * {@link FaceIdentificationResult}, there is no {@code ambiguous}/{@code topMatches} concept here - a
 * single claimed worker's enrolled embedding is the only candidate ever compared against, so there is
 * never a runner-up for a "too close to call" guard to apply to. {@code matched=false} is a normal
 * result (the probe photo simply didn't score high enough against this one worker's template) - never
 * an exception; see {@code FaceAuthService.verify}'s Javadoc for when an exception is thrown instead
 * (a photo that fails quality/liveness, or a worker with no eligible enrollment to compare against).
 */
@Schema(description = "Result of comparing a probe photo against one specific worker's own enrolled face "
        + "template (1:1 verification, as opposed to FaceIdentificationResult's 1:N search).")
public record FaceVerificationResult(
        @Schema(description = "Whether the probe photo's similarity score cleared the configured match "
                + "threshold against this one worker's enrolled template.") boolean matched,
        @Schema(description = "Cosine similarity between the probe photo and this worker's enrolled "
                + "template, from -1 (opposite) to 1 (identical) - the same scale/threshold as "
                + "FaceIdentificationResult.bestScore. Not itself pass/fail - see matched for the actual "
                + "decision.", example = "0.87") double score
) {
}
