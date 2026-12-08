package com.xiaozhaios.kb.service;

import com.xiaozhaios.kb.config.KbVectorProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 索引后台任务：周期性重试失败向量索引，并做轻量一致性自愈。
 *
 * <p>设计要点：
 * <ul>
 *   <li>复用平台既有 {@code @Scheduled}（{@code TaskSchedulingConfig} 已开启调度），不引入 Quartz；</li>
 *   <li>默认关闭时立即返回，不产生任何 DB / 网络开销；</li>
 *   <li>异常自愈：{@code FAILED} 且未超重试上限的索引会被重新入队；</li>
 *   <li>本任务自身绝不抛出未捕获异常，避免影响共享调度线程池。</li>
 * </ul>
 */
@Component
public class KbIndexBackgroundTask {

    private static final Logger log = LoggerFactory.getLogger(KbIndexBackgroundTask.class);

    private final KbVectorProperties properties;
    private final KbVectorIndexService vectorIndexService;

    public KbIndexBackgroundTask(KbVectorProperties properties, KbVectorIndexService vectorIndexService) {
        this.properties = properties;
        this.vectorIndexService = vectorIndexService;
    }

    /**
     * 每 60s 重试一次失败索引（可通过 {@code xiaozhai.kb.vector.retry-interval-ms} 配置）。
     */
    @Scheduled(fixedDelayString = "${xiaozhai.kb.vector.retry-interval-ms:60000}",
            initialDelayString = "${xiaozhai.kb.vector.retry-initial-delay-ms:30000}")
    public void retryFailedIndexes() {
        if (!properties.isEnabled()) {
            return;
        }
        try {
            int retried = vectorIndexService.retryFailed(Math.max(1, properties.getMaxRetry()));
            if (retried > 0) {
                log.info("向量索引一致性任务：本轮重试 {} 条失败索引", retried);
            }
        } catch (RuntimeException ex) {
            log.warn("向量索引一致性任务异常: {}", ex.getMessage());
        }
    }
}
