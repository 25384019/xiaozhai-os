package com.xiaozhaios.chat.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Chat 模块异步基础设施：模型流式生成线程池与 SSE 推送线程池。
 * 使用守护线程，避免应用关闭时被长连接任务阻塞。
 */
@Configuration
public class ChatExecutionConfig {

    @Bean(name = "chatStreamExecutor", destroyMethod = "shutdown")
    public ExecutorService chatStreamExecutor() {
        return Executors.newFixedThreadPool(4, namedDaemonFactory("chat-stream"));
    }

    @Bean(name = "chatSseExecutor", destroyMethod = "shutdown")
    public ExecutorService chatSseExecutor() {
        return Executors.newCachedThreadPool(namedDaemonFactory("chat-sse"));
    }

    private static ThreadFactory namedDaemonFactory(String prefix) {
        AtomicInteger counter = new AtomicInteger();
        return runnable -> {
            Thread thread = new Thread(runnable, prefix + "-" + counter.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
    }
}
