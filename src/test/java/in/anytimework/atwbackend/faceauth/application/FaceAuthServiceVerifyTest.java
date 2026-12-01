package in.anytimework.atwbackend.faceauth.application;

import in.anytimework.atwbackend.document.application.DocumentService;
import in.anytimework.atwbackend.faceauth.application.dto.FaceVerificationResult;
import in.anytimework.atwbackend.faceauth.domain.WorkerFaceEnrollment;
import in.anytimework.atwbackend.faceauth.domain.WorkerFaceEnrollmentRepository;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Pure unit tests (no Spring context, no DB) for {@code FaceAuthServiceImpl.verify} - same reason
 * {@code FaceAuthServiceIdentifyTest} exists for {@code identify}:
 * {@link in.anytimework.atwbackend.faceauth.infrastructure.StubFaceAuthAdapter} returns a genuinely
 * random embedding on every call, so the threshold decision can only be verified deterministically
 * with a controlled, mocked {@link FaceAuthPort}. There is no Postgres-backed integration test for
 * {@code verify} yet (unlike {@code identify}, which {@code FaceAuthServiceIntegrationTest} also
 * covers) - the new {@link WorkerFaceEnrollmentRepository#findByWorkerIdAndExcludedFromMatchingAtIsNull}
 * query itself is therefore exercised only indirectly here, through a mocked repository, not against
 * a real database - a known gap worth closing alongside a future caller of {@code verify}.
 *
 * <p>Every embedding below is a 128-dim unit vector in the (index 0, index 1) plane, same convention
 * as {@code FaceAuthServiceIdentifyTest} - cosine similarity between the probe and the enrolled
 * template is exactly the dot product of their first two components, chosen to land on a specific,
 * known score.</p>
 */
class FaceAuthServiceVerifyTest {

    private final WorkerFaceEnrollmentRepository enrollments = mock(WorkerFaceEnrollmentRepository.class);
    private final FaceAuthPort faceAuthPort = mock(FaceAuthPort.class);
    private final FaceEnrollmentPhotoSupport photoSupport = mock(FaceEnrollmentPhotoSupport.class);
    private final DocumentService documentService = mock(DocumentService.class);
    private final FaceIdentifyProperties identifyProperties = new FaceIdentifyProperties(0.6, 0.05);
    private final FaceDuplicateProperties duplicateProperties = new FaceDuplicateProperties(0.5);
    private final WorkerDisplayLookup workerDisplayLookup = mock(WorkerDisplayLookup.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-01T06:00:00Z"), ZoneOffset.UTC);

    private final FaceAuthServiceImpl service = new FaceAuthServiceImpl(
            enrollments, faceAuthPort, photoSupport, documentService, identifyProperties, duplicateProperties,
            workerDisplayLookup, clock);

    private static final byte[] PROBE_BYTES = {1, 2, 3};
    private static final FaceQualitySnapshot ACCEPTABLE_QUALITY = new FaceQualitySnapshot(400, 0.9, 0.5, true, List.of());

    /** Same convention as FaceAuthServiceIdentifyTest.vectorWithCosine. */
    private static float[] vectorWithCosine(double cos0) {
        float[] v = new float[128];
        v[0] = (float) cos0;
        v[1] = (float) Math.sqrt(Math.max(0, 1 - cos0 * cos0));
        return v;
    }

    private static WorkerFaceEnrollment enrollmentWithEmbedding(UUID workerId, float[] embedding) {
        return new WorkerFaceEnrollment(workerId, embedding, ACCEPTABLE_QUALITY, 0.95, null,
                Instant.parse("2026-11-01T00:00:00Z"), Instant.parse("2026-11-01T00:00:00Z"), "127.0.0.1");
    }

    private void stubProbeEmbedding(float[] embedding) {
        when(faceAuthPort.embed(any(), anyString()))
                .thenReturn(new FaceEmbeddingResult(embedding, ACCEPTABLE_QUALITY, true, 0.97));
    }

    @Test
    void verify_whenScoreClearsThreshold_isMatched() {
        UUID workerId = UUID.randomUUID();
        when(enrollments.findByWorkerIdAndExcludedFromMatchingAtIsNull(workerId))
                .thenReturn(Optional.of(enrollmentWithEmbedding(workerId, vectorWithCosine(1.0))));
        stubProbeEmbedding(vectorWithCosine(1.0)); // identical to the enrolled template - score 1.0

        FaceVerificationResult result = service.verify(workerId, PROBE_BYTES, "image/jpeg");

        assertThat(result.matched()).isTrue();
        assertThat(result.score()).isCloseTo(1.0, within(1e-6));
    }

    @Test
    void verify_whenScoreIsBelowThreshold_isNotMatchedButNotAnError() {
        UUID workerId = UUID.randomUUID();
        // Enrolled template at cosine 0.3 vs the probe's (1,0,...) - score 0.3, below the 0.6 threshold.
        when(enrollments.findByWorkerIdAndExcludedFromMatchingAtIsNull(workerId))
                .thenReturn(Optional.of(enrollmentWithEmbedding(workerId, vectorWithCosine(0.3))));
        stubProbeEmbedding(vectorWithCosine(1.0));

        FaceVerificationResult result = service.verify(workerId, PROBE_BYTES, "image/jpeg");

        assertThat(result.matched()).isFalse();
        assertThat(result.score()).isCloseTo(0.3, within(1e-6));
    }

    @Test
    void verify_workerHasNoEligibleEnrollment_throwsBusinessRuleExceptionDistinctFromNotMatched() {
        // findByWorkerIdAndExcludedFromMatchingAtIsNull deliberately collapses two different real
        // situations into the same empty result: a worker with no enrollment row at all, and a worker
        // whose row exists but was excluded via excludeFromMatching (e.g. soft-deleted) - both must be
        // "nothing eligible to verify against" to the caller, exactly like this repository mock.
        UUID workerId = UUID.randomUUID();
        when(enrollments.findByWorkerIdAndExcludedFromMatchingAtIsNull(workerId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.verify(workerId, PROBE_BYTES, "image/jpeg"))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("no eligible face enrollment")
                .hasMessageContaining(workerId.toString());
    }

    @Test
    void verify_neverFetchesOrComparesAgainstAnyOtherWorkersEnrollment() {
        UUID workerId = UUID.randomUUID();
        when(enrollments.findByWorkerIdAndExcludedFromMatchingAtIsNull(workerId))
                .thenReturn(Optional.of(enrollmentWithEmbedding(workerId, vectorWithCosine(1.0))));
        stubProbeEmbedding(vectorWithCosine(1.0));

        service.verify(workerId, PROBE_BYTES, "image/jpeg");

        verifyNoInteractions(workerDisplayLookup);
        verify(enrollments, never()).findByExcludedFromMatchingAtIsNull();
    }

    @Test
    void verify_whenProbeQualityIsUnacceptable_throwsBusinessRuleException() {
        UUID workerId = UUID.randomUUID();
        when(enrollments.findByWorkerIdAndExcludedFromMatchingAtIsNull(workerId))
                .thenReturn(Optional.of(enrollmentWithEmbedding(workerId, vectorWithCosine(1.0))));
        FaceQualitySnapshot poor = new FaceQualitySnapshot(50, 0.1, 0.1, false, List.of("face too small"));
        when(faceAuthPort.embed(any(), anyString()))
                .thenReturn(new FaceEmbeddingResult(vectorWithCosine(1.0), poor, true, 0.9));

        assertThatThrownBy(() -> service.verify(workerId, PROBE_BYTES, "image/jpeg"))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("face too small");
    }

    @Test
    void verify_whenProbeLivenessFails_throwsBusinessRuleException() {
        UUID workerId = UUID.randomUUID();
        when(enrollments.findByWorkerIdAndExcludedFromMatchingAtIsNull(workerId))
                .thenReturn(Optional.of(enrollmentWithEmbedding(workerId, vectorWithCosine(1.0))));
        when(faceAuthPort.embed(any(), anyString()))
                .thenReturn(new FaceEmbeddingResult(vectorWithCosine(1.0), ACCEPTABLE_QUALITY, false, 0.2));

        assertThatThrownBy(() -> service.verify(workerId, PROBE_BYTES, "image/jpeg"))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("Liveness check failed");
    }
}
