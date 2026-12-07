package com.xiaozhaios.task.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 开启 Spring 定时调度（零 Quartz）。
 *
 * <p>只使用 Spring 自带的 {@code @Scheduled}：DB 租约本身负责多节点互斥，
 * 因此不需要引入任何外部调度中间件。</p>
 */
@Configuration
@EnableScheduling
public class TaskSchedulingConfig {
}
