package com.xiaozhaios.kb.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.xiaozhaios.kb.dto.KbDtos;
import com.xiaozhaios.kb.entity.KbDocLink;
import com.xiaozhaios.kb.entity.KbDocTag;
import com.xiaozhaios.kb.entity.KbDocument;
import com.xiaozhaios.kb.entity.KbTag;
import com.xiaozhaios.kb.mapper.KbDocLinkMapper;
import com.xiaozhaios.kb.mapper.KbDocTagMapper;
import com.xiaozhaios.kb.mapper.KbDocumentMapper;
import com.xiaozhaios.kb.mapper.KbTagMapper;
import com.xiaozhaios.kernel.util.IdGenerator;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 知识图谱服务：完全基于真实文档-标签-双向链接关系输出节点/边，<b>不生成任何随机数据</b>。
 *
 * <p>关系来源：
 * <ul>
 *   <li>文档-标签：{@code kb_doc_tag}（由标签接口维护）；</li>
 *   <li>文档-文档：{@code kb_doc_link}（由正文 {@code [[目标]]} 语法解析，双向落库）。</li>
 * </ul>
 */
@Service
public class KbGraphService {

    private static final int DEFAULT_NODE_LIMIT = 200;

    private final KbDocumentMapper documentMapper;
    private final KbTagMapper tagMapper;
    private final KbDocTagMapper docTagMapper;
    private final KbDocLinkMapper docLinkMapper;

    public KbGraphService(KbDocumentMapper documentMapper,
                          KbTagMapper tagMapper,
                          KbDocTagMapper docTagMapper,
                          KbDocLinkMapper docLinkMapper) {
        this.documentMapper = documentMapper;
        this.tagMapper = tagMapper;
        this.docTagMapper = docTagMapper;
        this.docLinkMapper = docLinkMapper;
    }

    // ---------------------------------------------------------------- 标签

    @Transactional
    public KbTag createTag(String ownerId, String name) {
        String normalized = name == null ? "" : name.trim();
        if (normalized.isEmpty()) {
            throw new com.xiaozhaios.kernel.exception.BizException(
                    com.xiaozhaios.kernel.exception.ErrorCode.VALIDATION_ERROR, "标签名称不能为空");
        }
        KbTag existing = tagMapper.selectOne(Wrappers.<KbTag>lambdaQuery()
                .eq(KbTag::getOwnerId, ownerId)
                .eq(KbTag::getName, normalized));
        if (existing != null) {
            return existing;
        }
        KbTag tag = new KbTag();
        tag.setTagId(IdGenerator.nextId("tag_"));
        tag.setOwnerId(ownerId);
        tag.setName(normalized);
        tag.setCreatedAt(utcNow());
        tagMapper.insert(tag);
        return tag;
    }

    /** 给文档打标签（幂等）。 */
    @Transactional
    public void addTagToDocument(String ownerId, String docId, String tagId) {
        KbTag tag = tagMapper.selectById(tagId);
        if (tag == null || !java.util.Objects.equals(ownerId, tag.getOwnerId())) {
            throw com.xiaozhaios.kernel.exception.BizException.notFoundOrUnauthorized();
        }
        KbDocTag existing = docTagMapper.selectOne(Wrappers.<KbDocTag>lambdaQuery()
                .eq(KbDocTag::getOwnerId, ownerId)
                .eq(KbDocTag::getDocId, docId)
                .eq(KbDocTag::getTagId, tagId));
        if (existing != null) {
            return;
        }
        KbDocTag row = new KbDocTag();
        row.setId(IdGenerator.nextId("dtg_"));
        row.setOwnerId(ownerId);
        row.setDocId(docId);
        row.setTagId(tagId);
        row.setCreatedAt(utcNow());
        docTagMapper.insert(row);
    }

    // ---------------------------------------------------------------- 链接维护

    /**
     * 依据文档最新正文重建其双向链接。删除该文档作为 source 的旧链接后重新解析。
     * 双向：A→B 同时落 B→A（若 B 存在）。
     */
    @Transactional
    public void rebuildLinks(String ownerId, String kbId, String docId, String markdown) {
        docLinkMapper.delete(Wrappers.<KbDocLink>lambdaQuery()
                .eq(KbDocLink::getOwnerId, ownerId)
                .eq(KbDocLink::getSourceDocId, docId));
        docLinkMapper.delete(Wrappers.<KbDocLink>lambdaQuery()
                .eq(KbDocLink::getOwnerId, ownerId)
                .eq(KbDocLink::getTargetDocId, docId)
                .eq(KbDocLink::getBidirectional, true));

        List<String> targets = WikiLinkParser.extract(markdown);
        if (targets.isEmpty()) {
            return;
        }
        for (String rawTarget : targets) {
            KbDocument target = resolveTarget(ownerId, kbId, rawTarget);
            if (target == null || target.getDocId().equals(docId)) {
                continue;
            }
            insertLink(ownerId, kbId, docId, target.getDocId(), target.getTitle());
            // 反向边（双向链接）
            insertLink(ownerId, kbId, target.getDocId(), docId, null);
        }
    }

    private KbDocument resolveTarget(String ownerId, String kbId, String rawTarget) {
        if (WikiLinkParser.isExplicitDocRef(rawTarget)) {
            String id = WikiLinkParser.docRefId(rawTarget);
            KbDocument doc = documentMapper.selectById(id);
            if (doc != null && "ACTIVE".equals(doc.getStatus())
                    && ownerId.equals(doc.getOwnerId())) {
                return doc;
            }
            return null;
        }
        List<KbDocument> matches = documentMapper.selectList(Wrappers.<KbDocument>lambdaQuery()
                .eq(KbDocument::getOwnerId, ownerId)
                .eq(KbDocument::getKbId, kbId)
                .eq(KbDocument::getStatus, "ACTIVE")
                .eq(KbDocument::getTitle, rawTarget.trim())
                .last("LIMIT 1"));
        return matches.isEmpty() ? null : matches.get(0);
    }

    private void insertLink(String ownerId, String kbId, String sourceDocId, String targetDocId, String targetTitle) {
        KbDocLink existing = docLinkMapper.selectOne(Wrappers.<KbDocLink>lambdaQuery()
                .eq(KbDocLink::getOwnerId, ownerId)
                .eq(KbDocLink::getSourceDocId, sourceDocId)
                .eq(KbDocLink::getTargetDocId, targetDocId));
        if (existing != null) {
            return;
        }
        KbDocLink link = new KbDocLink();
        link.setLinkId(IdGenerator.nextId("lnk_"));
        link.setOwnerId(ownerId);
        link.setKbId(kbId);
        link.setSourceDocId(sourceDocId);
        link.setTargetDocId(targetDocId);
        link.setTargetTitle(targetTitle);
        link.setBidirectional(true);
        link.setCreatedAt(utcNow());
        docLinkMapper.insert(link);
    }

    // ---------------------------------------------------------------- 图谱输出

    /** 输出知识图谱：节点（文档/标签）+ 边（文档-标签/文档-文档）。 */
    public KbDtos.GraphView graph(String ownerId, String kbId, Integer limit) {
        int maxNodes = limit == null ? DEFAULT_NODE_LIMIT : Math.max(1, Math.min(limit, 1000));
        List<KbDocument> docs = documentMapper.selectList(Wrappers.<KbDocument>lambdaQuery()
                .eq(KbDocument::getOwnerId, ownerId)
                .eq(kbId != null && !kbId.isBlank(), KbDocument::getKbId, kbId)
                .eq(KbDocument::getStatus, "ACTIVE")
                .orderByDesc(KbDocument::getUpdatedAt)
                .last("LIMIT " + maxNodes));
        Map<String, KbDocument> docById = new LinkedHashMap<>();
        for (KbDocument doc : docs) {
            docById.put(doc.getDocId(), doc);
        }
        if (docById.isEmpty()) {
            return new KbDtos.GraphView(List.of(), List.of(), 0, 0);
        }

        List<KbDocTag> docTags = docTagMapper.selectList(Wrappers.<KbDocTag>lambdaQuery()
                .eq(KbDocTag::getOwnerId, ownerId)
                .in(KbDocTag::getDocId, docById.keySet()));
        List<String> tagIds = docTags.stream().map(KbDocTag::getTagId).distinct().toList();
        Map<String, KbTag> tagById = new HashMap<>();
        if (!tagIds.isEmpty()) {
            for (KbTag tag : tagMapper.selectBatchIds(tagIds)) {
                if (java.util.Objects.equals(ownerId, tag.getOwnerId())) {
                    tagById.put(tag.getTagId(), tag);
                }
            }
        }

        List<KbDocLink> links = docLinkMapper.selectList(Wrappers.<KbDocLink>lambdaQuery()
                .eq(KbDocLink::getOwnerId, ownerId)
                .in(KbDocLink::getSourceDocId, docById.keySet()));

        // 计算文档权重（入度）：被链接次数
        Map<String, Integer> inDegree = new HashMap<>();
        for (KbDocLink link : links) {
            inDegree.merge(link.getTargetDocId(), 1, Integer::sum);
        }

        List<KbDtos.GraphNode> nodes = new ArrayList<>();
        for (KbDocument doc : docById.values()) {
            nodes.add(new KbDtos.GraphNode(doc.getDocId(), "DOC", doc.getTitle(), doc.getDocId(),
                    inDegree.getOrDefault(doc.getDocId(), 0)));
        }
        for (KbTag tag : tagById.values()) {
            nodes.add(new KbDtos.GraphNode("tag:" + tag.getTagId(), "TAG", tag.getName(), null, 0));
        }

        List<KbDtos.GraphEdge> edges = new ArrayList<>();
        for (KbDocTag dt : docTags) {
            if (!tagById.containsKey(dt.getTagId()) || !docById.containsKey(dt.getDocId())) {
                continue;
            }
            edges.add(new KbDtos.GraphEdge("e_tag_" + dt.getId(), dt.getDocId(), "tag:" + dt.getTagId(),
                    "DOC_TAG", 1));
        }
        for (KbDocLink link : links) {
            if (!docById.containsKey(link.getTargetDocId())) {
                continue;
            }
            edges.add(new KbDtos.GraphEdge("e_link_" + link.getLinkId(), link.getSourceDocId(),
                    link.getTargetDocId(), "DOC_LINK", 1));
        }
        return new KbDtos.GraphView(nodes, edges, docById.size(), tagById.size());
    }

    private static LocalDateTime utcNow() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }

    // ---------------------------------------------------------------- 查询辅助

    /** 列出 owner 的全部标签。 */
    public List<KbDtos.TagView> listTags(String ownerId) {
        List<KbTag> tags = tagMapper.selectList(Wrappers.<KbTag>lambdaQuery()
                .eq(KbTag::getOwnerId, ownerId)
                .orderByAsc(KbTag::getName));
        return tags.stream().map(t -> new KbDtos.TagView(t.getTagId(), t.getName())).toList();
    }

    /** 某文档的全部标签。 */
    public List<KbDtos.TagView> tagsOfDocument(String ownerId, String docId) {
        List<KbDocTag> rels = docTagMapper.selectList(Wrappers.<KbDocTag>lambdaQuery()
                .eq(KbDocTag::getOwnerId, ownerId)
                .eq(KbDocTag::getDocId, docId));
        if (rels.isEmpty()) {
            return List.of();
        }
        List<String> ids = rels.stream().map(KbDocTag::getTagId).distinct().toList();
        return tagMapper.selectBatchIds(ids).stream()
                .map(t -> new KbDtos.TagView(t.getTagId(), t.getName()))
                .toList();
    }

    /** 某文档的双向链接（出边 + 入边），均返回真实目标文档信息。 */
    public List<KbDtos.DocLinkView> linksOfDocument(String ownerId, String docId) {
        List<KbDocLink> outgoing = docLinkMapper.selectList(Wrappers.<KbDocLink>lambdaQuery()
                .eq(KbDocLink::getOwnerId, ownerId)
                .eq(KbDocLink::getSourceDocId, docId));
        List<KbDocLink> incoming = docLinkMapper.selectList(Wrappers.<KbDocLink>lambdaQuery()
                .eq(KbDocLink::getOwnerId, ownerId)
                .eq(KbDocLink::getTargetDocId, docId));
        Map<String, String> titleById = new HashMap<>();
        List<String> ids = new ArrayList<>();
        outgoing.forEach(l -> ids.add(l.getTargetDocId()));
        incoming.forEach(l -> ids.add(l.getSourceDocId()));
        if (!ids.isEmpty()) {
            for (KbDocument d : documentMapper.selectBatchIds(ids.stream().distinct().toList())) {
                titleById.put(d.getDocId(), d.getTitle());
            }
        }
        List<KbDtos.DocLinkView> views = new ArrayList<>();
        for (KbDocLink l : outgoing) {
            views.add(new KbDtos.DocLinkView(l.getSourceDocId(), l.getTargetDocId(),
                    titleById.get(l.getTargetDocId()), "OUT"));
        }
        for (KbDocLink l : incoming) {
            views.add(new KbDtos.DocLinkView(l.getSourceDocId(), l.getTargetDocId(),
                    titleById.get(l.getSourceDocId()), "IN"));
        }
        return views;
    }

    /** 供导入/更新后调用：重建链接（保持接口显式，便于测试注入）。 */
    @Transactional
    public void onDocumentSaved(String ownerId, String kbId, String docId, String markdown) {
        try {
            rebuildLinks(ownerId, kbId, docId, markdown);
        } catch (RuntimeException ex) {
            // 链接重建失败不影响主流程
        }
    }

    static String normalizeName(String name) {
        return name == null ? "" : name.trim().toLowerCase(Locale.ROOT);
    }
}
