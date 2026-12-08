package com.xiaozhaios.mcp;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * MCP 模块装配。
 *
 * <p>{@code @ConfigurationPropertiesScan("com.xiaozhaios")} 已在主类上声明，
 * 这里额外 {@link EnableConfigurationProperties} 绑定 {@code xiaozhai.mcp.*}
 * 是为了让<b>只加载部分上下文的测试</b>（不带主类的切片测试）也能拿到真实配置：
 * 否则测试里会静默拿到 {@code enabled=false}，"默认关闭"这条验收就变成了自证。</p>
 */
@Configuration
@EnableConfigurationProperties(McpProperties.class)
public class McpConfiguration {
}