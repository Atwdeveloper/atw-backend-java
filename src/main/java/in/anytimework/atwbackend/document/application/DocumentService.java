package in.anytimework.atwbackend.document.application;

import in.anytimework.atwbackend.document.application.dto.DocumentContent;
import in.anytimework.atwbackend.document.application.dto.DocumentDto;
import in.anytimework.atwbackend.document.application.dto.UploadDocumentCommand;

import java.net.URI;
import java.time.Duration;
// S4-PARKED import java.util.Collection;
// S4-PARKED import java.util.List;
import java.util.UUID;

/**
 * Public API of the document module. Other modules (KYC, worker, company, ...) call this to store
 * and retrieve files; they keep only the returned document id and never touch storage directly.
 */
public interface DocumentService {

    DocumentDto upload(UploadDocumentCommand command);

    DocumentContent download(UUID documentId);

    // S4-PARKED-NOTE: partner documents (slice 4) are parked - see docs/partner-module-guide.md section 7.
    // S4-PARKED /**
    // S4-PARKED  * Metadata (name, type, size, ...) of several documents in one query - for screens that list files.
    // S4-PARKED  * Unknown ids are simply left out of the result; the order is not defined.
    // S4-PARKED  */
    // S4-PARKED List<DocumentDto> findMetadata(Collection<UUID> documentIds);

    URI generateDownloadUrl(UUID documentId, Duration validFor);

    void delete(UUID documentId);
}
