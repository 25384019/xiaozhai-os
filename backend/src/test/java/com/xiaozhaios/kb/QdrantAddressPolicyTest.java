package com.xiaozhaios.kb;

import com.xiaozhaios.kb.config.KbVectorProperties;
import com.xiaozhaios.kb.vector.QdrantAddressPolicy;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Qdrant 地址策略单测：只允许本机 / 内网，拒绝公网。
 */
class QdrantAddressPolicyTest {

    private QdrantAddressPolicy policy(String url) {
        KbVectorProperties props = new KbVectorProperties();
        props.setQdrantUrl(url);
        return new QdrantAddressPolicy(props);
    }

    @Test
    void loopbackAndPrivateAccepted() {
        assertTrue(QdrantAddressPolicy.isLocalOrPrivate("127.0.0.1"));
        assertTrue(QdrantAddressPolicy.isLocalOrPrivate("localhost"));
        assertTrue(QdrantAddressPolicy.isLocalOrPrivate("10.1.2.3"));
        assertTrue(QdrantAddressPolicy.isLocalOrPrivate("172.16.0.5"));
        assertTrue(QdrantAddressPolicy.isLocalOrPrivate("192.168.1.10"));
    }

    @Test
    void publicAddressRejected() {
        assertFalse(QdrantAddressPolicy.isLocalOrPrivate("8.8.8.8"));
        assertFalse(QdrantAddressPolicy.isLocalOrPrivate("1.1.1.1"));
    }

    @Test
    void validateAcceptsLoopbackRejectsPublic() {
        assertTrue(policy("http://127.0.0.1:6333").validate().getHost().contains("127.0.0.1"));
        assertThrows(IllegalArgumentException.class, () -> policy("http://8.8.8.8:6333").validate());
        assertThrows(IllegalArgumentException.class, () -> policy("ftp://127.0.0.1:6333").validate());
        // 通配地址 0.0.0.0 不是明确本机目标，必须拒绝
        assertThrows(IllegalArgumentException.class, () -> policy("http://0.0.0.0:6333").validate());
    }
}
