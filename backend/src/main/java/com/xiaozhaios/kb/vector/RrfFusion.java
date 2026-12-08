package com.xiaozhaios.kb.vector;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reciprocal Rank Fusion（RRF）融合器。
 *
 * <p>对多路有序结果（如关键词检索、向量检索）按名次融合：score(d) = Σ 1 / (k + rank_i(d))，
 * k 取经验值 60。RRF 无需对各路原始分数做归一化，天然适合异构检索通道合并。
 *
 * <p>融合时保留来源标记，便于响应中标注每条结果的命中通道。
 */
public final class RrfFusion {

    /** RRF 常数 k，抑制头部名次过强的影响。 */
    public static final int DEFAULT_K = 60;

    private RrfFusion() {
    }

    /**
     * 融合结果条目。
     *
     * @param key     去重键（如 docId|revisionId|chunkIndex）
     * @param score   融合得分
     * @param channels 命中的通道集合
     */
    public record Fused(String key, double score, List<String> channels) {
    }

    /**
     * 融合多路有序结果。
     *
     * @param channels 每个通道的有序 key 列表（名次从前到后）
     * @param k        RRF 常数
     * @return 按融合得分降序的结果
     */
    public static List<Fused> fuse(Map<String, List<String>> channels, int k) {
        if (k <= 0) {
            k = DEFAULT_K;
        }
        Map<String, Double> scores = new LinkedHashMap<>();
        Map<String, List<String>> channelMap = new LinkedHashMap<>();
        for (Map.Entry<String, List<String>> entry : channels.entrySet()) {
            String channelName = entry.getKey();
            List<String> ranked = entry.getValue();
            if (ranked == null) {
                continue;
            }
            int rank = 0;
            for (String key : ranked) {
                if (key == null) {
                    continue;
                }
                rank++;
                scores.merge(key, 1.0 / (k + rank), Double::sum);
                channelMap.computeIfAbsent(key, x -> new ArrayList<>()).add(channelName);
            }
        }
        List<Fused> fused = new ArrayList<>();
        for (Map.Entry<String, Double> e : scores.entrySet()) {
            fused.add(new Fused(e.getKey(), e.getValue(), channelMap.get(e.getKey())));
        }
        fused.sort(Comparator.comparingDouble(Fused::score).reversed());
        return fused;
    }

    /** 便捷重载：使用默认 k。 */
    public static List<Fused> fuse(Map<String, List<String>> channels) {
        return fuse(channels, DEFAULT_K);
    }
}
