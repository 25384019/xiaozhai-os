package com.xiaozhaios.kb;

import com.xiaozhaios.kb.vector.RrfFusion;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * RRF 融合排序单测：验证多路有序结果按 1/(k+rank) 融合，双通道一致项优先。
 */
class RrfFusionTest {

    @Test
    void itemInBothChannelsOutranksSingleChannelTop() {
        Map<String, List<String>> channels = new LinkedHashMap<>();
        channels.put("KEYWORD", List.of("a", "b", "c"));
        channels.put("VECTOR", List.of("d", "b", "a"));

        List<RrfFusion.Fused> fused = RrfFusion.fuse(channels, 60);

        // 标准 RRF 计算（k=60）：
        //   a = 1/61 + 1/63 ≈ 0.032266
        //   b = 1/62 + 1/62 ≈ 0.032258
        //   d = 1/61        ≈ 0.016393
        // a 与 b 都命中双通道，远高于只在单通道的 d；a 略高于 b（名次组合更优）。
        assertEquals("a", fused.get(0).key());
        assertEquals("b", fused.get(1).key());
        assertEquals("d", fused.get(2).key());
        assertTrue(fused.get(0).channels().containsAll(List.of("KEYWORD", "VECTOR")));
        assertTrue(fused.get(1).channels().containsAll(List.of("KEYWORD", "VECTOR")));
        // 双通道项得分显著高于单通道项
        assertTrue(fused.get(1).score() > fused.get(2).score());
    }

    @Test
    void twoChannelAgreementBeatsSingleChannelRankOne() {
        Map<String, List<String>> channels = new LinkedHashMap<>();
        channels.put("KEYWORD", List.of("single"));
        channels.put("VECTOR", List.of("both", "also"));

        List<RrfFusion.Fused> onlySingle = RrfFusion.fuse(Map.of("KEYWORD", List.of("single", "x")));
        // single 只在 KEYWORD 第 1
        Map<String, List<String>> two = new LinkedHashMap<>();
        two.put("KEYWORD", List.of("x", "both"));
        two.put("VECTOR", List.of("both"));
        List<RrfFusion.Fused> fusedTwo = RrfFusion.fuse(two);
        assertEquals("both", fusedTwo.get(0).key(), "跨双通道一致性项应排第一");
    }

    @Test
    void scoresFollowFormulaAndAreDescending() {
        Map<String, List<String>> channels = new LinkedHashMap<>();
        channels.put("KEYWORD", List.of("x", "y"));

        List<RrfFusion.Fused> fused = RrfFusion.fuse(channels, 60);

        assertEquals("x", fused.get(0).key());
        assertEquals(1.0 / (60 + 1), fused.get(0).score(), 1e-9);
        assertEquals(1.0 / (60 + 2), fused.get(1).score(), 1e-9);
        assertTrue(fused.get(0).score() > fused.get(1).score());
    }

    @Test
    void emptyChannelYieldsEmptyResult() {
        Map<String, List<String>> channels = new LinkedHashMap<>();
        channels.put("KEYWORD", List.of());
        channels.put("VECTOR", List.of());
        assertTrue(RrfFusion.fuse(channels).isEmpty());
    }

    @Test
    void nullChannelAndNullKeysAreIgnored() {
        Map<String, List<String>> channels = new LinkedHashMap<>();
        channels.put("KEYWORD", null);
        Map<String, List<String>> second = new LinkedHashMap<>();
        second.put("VECTOR", java.util.Arrays.asList(null, "z"));
        assertFalse(RrfFusion.fuse(second).isEmpty());
        assertEquals("z", RrfFusion.fuse(second).get(0).key());
        assertTrue(RrfFusion.fuse(channels).isEmpty());
    }
}
