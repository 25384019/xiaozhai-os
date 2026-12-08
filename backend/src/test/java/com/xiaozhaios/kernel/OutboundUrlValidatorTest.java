package com.xiaozhaios.kernel;

import com.xiaozhaios.kernel.config.XiaoZhaiProperties;
import com.xiaozhaios.kernel.exception.BizException;
import com.xiaozhaios.kernel.security.OutboundUrlValidator;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * M-2 / M-2 收尾回归测试。
 *
 * <p>验证：allowlist 命中不再跳过地址合法性校验；私网/回环/元数据/十进制 IP 一律拒绝；
 * <b>private: 只放开 loopback/site-local/ULA，元数据与 any-local 永拒</b>；白名单主机正常放行。</p>
 *
 * <p>全部断言使用<b>字面量 IP</b>，不依赖外网 DNS（{@code InetAddress.getAllByName} 对字面量
 * IP 直接解析，不发起 DNS 查询），因此在离线环境可稳定复现。</p>
 */
class OutboundUrlValidatorTest {

    @Test
    void blocksLoopbackAndPrivateAddresses() {
        XiaoZhaiProperties props = new XiaoZhaiProperties();
        OutboundUrlValidator validator = new OutboundUrlValidator(props);

        assertThrows(BizException.class, () -> validator.validateAndNormalize("http://127.0.0.1:8080/v1"));
        assertThrows(BizException.class, () -> validator.validateAndNormalize("http://localhost:11434/v1"));
        assertThrows(BizException.class, () -> validator.validateAndNormalize("http://192.168.1.10/v1"));
        assertThrows(BizException.class, () -> validator.validateAndNormalize("http://169.254.169.254/latest/meta-data"));
        assertThrows(BizException.class, () -> validator.validateAndNormalize("http://10.0.0.1/v1"));
    }

    @Test
    void decimalIpIsRejectedByAmbiguousNumericCheck() {
        XiaoZhaiProperties props = new XiaoZhaiProperties();
        OutboundUrlValidator validator = new OutboundUrlValidator(props);
        // 十进制整数形式的 127.0.0.1，必须在「歧义数字表示」这一层就被拒绝
        assertThrows(BizException.class, () -> validator.validateAndNormalize("http://2130706433/v1"));
    }

    /**
     * 关键回归（旧测试的误导点）：allowlist 命中**仍然**要做地址校验。
     *
     * <p>旧测试用 {@code 2130706433} 去验证这件事，但该值在「歧义数字表示」那层就被拦截，
     * 根本没走到地址校验，所以既没证明 allowlist 命中后仍校验、也没真正覆盖目标逻辑。
     * 这里改用「点分十进制私网地址」{@code 10.0.0.1}：它不是歧义数字、也不是 localhost
     * 域名，会真正进入 {@code getAllByName + isBlockedAddress} 分支——只有该分支生效才会被拒。</p>
     */
    @Test
    void allowlistHitStillRunsAddressCheck() {
        XiaoZhaiProperties props = new XiaoZhaiProperties();
        OutboundUrlValidator validator = new OutboundUrlValidator(props);

        props.getSecurity().getOutbound().setAllowlist(List.of("10.0.0.1"));
        BizException ex = assertThrows(BizException.class,
                () -> validator.validateAndNormalize("http://10.0.0.1/v1"),
                "allowlist 命中不应跳过地址校验：私网地址必须仍被拒绝");
        // 命中 allowlist 的私网地址被拒时，文案应提示用 private: 前缀
        assertTrue(ex.getMessage().contains("private:"), "allowlist 命中的私网地址应提示改用 private:，实际=" + ex.getMessage());
    }

    @Test
    void allowlistedPublicLiteralPasses() {
        XiaoZhaiProperties props = new XiaoZhaiProperties();
        OutboundUrlValidator validator = new OutboundUrlValidator(props);

        // 8.8.8.8 是字面量 IP，getAllByName 不发起 DNS 查询，离线可跑
        props.getSecurity().getOutbound().setAllowlist(List.of("8.8.8.8"));
        assertDoesNotThrow(() -> validator.validateAndNormalize("http://8.8.8.8/v1"));
    }

    @Test
    void privatePrefixAllowsLoopback() {
        XiaoZhaiProperties props = new XiaoZhaiProperties();
        OutboundUrlValidator validator = new OutboundUrlValidator(props);

        props.getSecurity().getOutbound().setPrivateAllowlist(List.of("localhost"));
        assertDoesNotThrow(() -> validator.validateAndNormalize("http://localhost:11434/v1"));
    }

    @Test
    void privatePrefixAllowsSiteLocalIp() {
        XiaoZhaiProperties props = new XiaoZhaiProperties();
        OutboundUrlValidator validator = new OutboundUrlValidator(props);

        props.getSecurity().getOutbound().setPrivateAllowlist(List.of("10.0.0.1"));
        assertDoesNotThrow(() -> validator.validateAndNormalize("http://10.0.0.1/v1"));
    }

    // ------------------------------------------------------------------
    // private: 收窄（第 3 项）：元数据 / any-local / CGNAT 即使 private: 也永拒
    // ------------------------------------------------------------------

    @Test
    void privatePrefixStillRejectsMetadata() {
        XiaoZhaiProperties props = new XiaoZhaiProperties();
        OutboundUrlValidator validator = new OutboundUrlValidator(props);

        // 云元数据地址即使显式 private: 也绝不放行
        props.getSecurity().getOutbound().setPrivateAllowlist(List.of("169.254.169.254"));
        BizException ex = assertThrows(BizException.class,
                () -> validator.validateAndNormalize("http://169.254.169.254/latest/meta-data"),
                "private:169.254.169.254 必须被拒绝");
        assertTrue(ex.getMessage().contains("元数据"), "拒绝文案应说明元数据永不放行，实际=" + ex.getMessage());
    }

    @Test
    void privatePrefixStillRejectsAnyLocal() {
        XiaoZhaiProperties props = new XiaoZhaiProperties();
        OutboundUrlValidator validator = new OutboundUrlValidator(props);

        props.getSecurity().getOutbound().setPrivateAllowlist(List.of("0.0.0.0"));
        assertThrows(BizException.class, () -> validator.validateAndNormalize("http://0.0.0.0/v1"));
    }

    @Test
    void privatePrefixStillRejectsCgnat() {
        XiaoZhaiProperties props = new XiaoZhaiProperties();
        OutboundUrlValidator validator = new OutboundUrlValidator(props);

        props.getSecurity().getOutbound().setPrivateAllowlist(List.of("100.64.0.1"));
        assertThrows(BizException.class, () -> validator.validateAndNormalize("http://100.64.0.1/v1"));
    }

    // ------------------------------------------------------------------
    // 启动期 WARN：allowlist 中「非 public 主机」应被识别（第 5 项）
    // ------------------------------------------------------------------

    @Test
    void nonPublicAllowlistEntriesAreDetectedForStartupWarning() {
        XiaoZhaiProperties props = new XiaoZhaiProperties();
        OutboundUrlValidator validator = new OutboundUrlValidator(props);

        props.getSecurity().getOutbound().setAllowlist(List.of("10.0.0.1", "8.8.8.8", "private:localhost"));
        List<String> suspects = validator.nonPublicAllowlistEntries();

        assertTrue(suspects.contains("10.0.0.1"), "私网条目应被识别为需要提示，实际=" + suspects);
        assertTrue(suspects.stream().noneMatch(s -> s.contains("8.8.8.8")), "公网条目不应告警");
        assertTrue(suspects.stream().noneMatch(s -> s.contains("private:")), "已声明 private: 的条目不应告警");
    }
}
