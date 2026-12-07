package com.xiaozhaios.kernel.port.in;

import java.util.List;
import java.util.Optional;

/**
 * Inbound port exposed by `kb` module for cross-module callers (Chat QA, Agent Tools).
 * All methods enforce ownerId isolation and return 404 on unauthorized access.
 */
public interface KbPort {

    KbDocumentSnapshot createNote(String ownerId, String kbId, String folderId,
                                  String title, String contentMarkdown,
                                  String sourceType, String sourceTaskRunId);

    Optional<KbDocumentSnapshot> readDocument(String ownerId, String docId);

    KbSearchOutcome searchChunks(String ownerId, List<String> kbIds, String query, int limit);

    record KbDocumentSnapshot(
            String docId,
            String kbId,
            String folderId,
            String title,
            String currentRevisionId,
            long version,
            String status,
            String contentMarkdown
    ) {
    }

    record KbCitationSnippet(
            String docId,
            String revisionId,
            String headingPath,
            int charStart,
            int charEnd,
            String excerpt
    ) {
    }

    record KbSearchOutcome(
            String indexStatus,
            List<KbCitationSnippet> items
    ) {
    }
}
