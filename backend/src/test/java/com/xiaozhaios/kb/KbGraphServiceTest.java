package com.xiaozhaios.kb;

import com.xiaozhaios.kb.entity.KbDocTag;
import com.xiaozhaios.kb.entity.KbDocument;
import com.xiaozhaios.kb.entity.KbTag;
import com.xiaozhaios.kb.mapper.KbDocLinkMapper;
import com.xiaozhaios.kb.mapper.KbDocTagMapper;
import com.xiaozhaios.kb.mapper.KbDocumentMapper;
import com.xiaozhaios.kb.mapper.KbTagMapper;
import com.xiaozhaios.kb.service.KbGraphService;
import com.xiaozhaios.kernel.exception.BizException;
import com.xiaozhaios.kernel.exception.ErrorCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class KbGraphServiceTest {

    private KbDocumentMapper documentMapper;
    private KbTagMapper tagMapper;
    private KbDocTagMapper docTagMapper;
    private KbDocLinkMapper docLinkMapper;
    private KbGraphService service;

    @BeforeEach
    void setUp() {
        documentMapper = mock(KbDocumentMapper.class);
        tagMapper = mock(KbTagMapper.class);
        docTagMapper = mock(KbDocTagMapper.class);
        docLinkMapper = mock(KbDocLinkMapper.class);
        service = new KbGraphService(documentMapper, tagMapper, docTagMapper, docLinkMapper);
    }

    @Test
    void addingAnotherOwnersTagIsRejectedWithoutCreatingRelationship() {
        KbTag foreignTag = tag("tag_foreign", "u2", "private");
        when(tagMapper.selectById("tag_foreign")).thenReturn(foreignTag);

        BizException error = assertThrows(BizException.class,
                () -> service.addTagToDocument("u1", "doc_1", "tag_foreign"));

        assertEquals(ErrorCode.RESOURCE_NOT_FOUND_OR_UNAUTHORIZED, error.getErrorCode());
        verify(docTagMapper, never()).insert(any(KbDocTag.class));
    }

    @Test
    void graphIncludesOnlyCurrentOwnersTags() {
        when(documentMapper.selectList(any())).thenReturn(List.of(document("doc_1", "u1")));
        when(docTagMapper.selectList(any())).thenReturn(List.of(
                relation("rel_1", "doc_1", "tag_own"),
                relation("rel_2", "doc_1", "tag_foreign")));
        when(tagMapper.selectBatchIds(any())).thenReturn(List.of(
                tag("tag_own", "u1", "own"),
                tag("tag_foreign", "u2", "private")));
        when(docLinkMapper.selectList(any())).thenReturn(List.of());

        var graph = service.graph("u1", null, 100);

        assertEquals(List.of("tag:tag_own"), graph.nodes().stream()
                .filter(node -> "TAG".equals(node.type())).map(node -> node.id()).toList());
        assertEquals(List.of("e_tag_rel_1"), graph.edges().stream()
                .filter(edge -> "DOC_TAG".equals(edge.type())).map(edge -> edge.id()).toList());
        assertEquals(1, graph.tagCount());
    }

    private static KbTag tag(String id, String ownerId, String name) {
        KbTag tag = new KbTag();
        tag.setTagId(id);
        tag.setOwnerId(ownerId);
        tag.setName(name);
        return tag;
    }

    private static KbDocument document(String id, String ownerId) {
        KbDocument doc = new KbDocument();
        doc.setDocId(id);
        doc.setOwnerId(ownerId);
        doc.setTitle("title");
        doc.setStatus("ACTIVE");
        return doc;
    }

    private static KbDocTag relation(String id, String docId, String tagId) {
        KbDocTag relation = new KbDocTag();
        relation.setId(id);
        relation.setDocId(docId);
        relation.setTagId(tagId);
        return relation;
    }
}
