package com.xiaozhaios.kernel.config;

import com.xiaozhaios.kernel.crypto.AesGcmCryptoService;
import com.xiaozhaios.kernel.crypto.MasterKeyRing;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * S-1：生产 profile 下弱主密钥必须在 Spring 上下文启动阶段 fail-fast。
 *
 * <p>用 {@link ApplicationContextRunner} 起一个只含密钥环 + 加密服务的最小上下文，
 * 不依赖数据库，验证「启动失败」是真实发生的，而不是只测了一个工具方法。</p>
 */
class ProductionMasterKeyFailFastTest {

    private static final String STRONG_KEY = "prod-master-key-0123456789-abcdefghij"; // 37 字节

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(CryptoTestConfig.class);

    @Test
    void prodProfileFailsToStartWhenUsingBuiltInDefaultKey() {
        runner.withInitializer(context -> context.getEnvironment().setActiveProfiles("prod"))
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasStackTraceContaining("生产环境禁止使用内置默认主密钥");
                });
    }

    @Test
    void prodProfileFailsToStartWithTooShortKey() {
        runner.withInitializer(context -> context.getEnvironment().setActiveProfiles("prod"))
                .withPropertyValues("xiaozhai.security.master-key=short")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).hasStackTraceContaining("长度不足");
                });
    }

    @Test
    void prodProfileStartsWithStrongExternalKey() {
        runner.withInitializer(context -> context.getEnvironment().setActiveProfiles("prod"))
                .withPropertyValues("xiaozhai.security.master-key=" + STRONG_KEY)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    MasterKeyRing ring = context.getBean(MasterKeyRing.class);
                    assertThat(ring.isConfigured()).isTrue();
                    assertThat(ring.isUsingDefaultKey()).isFalse();
                    assertThat(context).hasSingleBean(AesGcmCryptoService.class);
                });
    }

    @Test
    void nonProductionStartsWithDefaultKeyButReportsUnconfigured() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            MasterKeyRing ring = context.getBean(MasterKeyRing.class);
            assertThat(ring.isConfigured()).as("S-1：默认密钥时 config 必须报 masterKeyConfigured=false")
                    .isFalse();
            assertThat(ring.isUsingDefaultKey()).isTrue();
        });
    }

    @Test
    void prodProfileAcceptsVersionedKeyRingWithoutDefaultFallback() {
        runner.withInitializer(context -> context.getEnvironment().setActiveProfiles("prod"))
                .withPropertyValues(
                        "APP_MASTER_KEY_V1=prod-history-key-0123456789-abcdefghij",
                        "APP_MASTER_KEY_V2=" + STRONG_KEY,
                        "xiaozhai.security.key-version=2")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    MasterKeyRing ring = context.getBean(MasterKeyRing.class);
                    assertThat(ring.availableVersions()).containsExactly(1, 2);
                    assertThat(ring.currentVersion()).isEqualTo(2);
                });
    }

    @Test
    void prodProfileStartsWithWeakHistoricalVersionSoRotationCanProceed() {
        runner.withInitializer(context -> context.getEnvironment().setActiveProfiles("prod"))
                .withPropertyValues(
                        "APP_MASTER_KEY_V1=" + MasterKeyRing.DEV_DEFAULT_KEY,
                        "APP_MASTER_KEY_V2=" + STRONG_KEY,
                        "xiaozhai.security.key-version=2")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    MasterKeyRing ring = context.getBean(MasterKeyRing.class);
                    assertThat(ring.isConfigured()).isTrue();
                    assertThat(ring.isUsingDefaultKey()).isTrue();
                    assertThat(ring.keyFor(1)).isNotNull();
                });
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(XiaoZhaiProperties.class)
    @Import({MasterKeyRing.class, AesGcmCryptoService.class})
    static class CryptoTestConfig {
    }
}
