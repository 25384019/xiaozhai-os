package com.xiaozhaios.kernel;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaozhaios.kernel.config.XiaoZhaiProperties;
import com.xiaozhaios.kernel.crypto.AesGcmCryptoService;
import com.xiaozhaios.kernel.exception.BizException;
import com.xiaozhaios.kernel.exception.ErrorCode;
import com.xiaozhaios.kernel.security.OutboundUrlValidator;
import com.xiaozhaios.provider.spi.AiModelClient;
import com.xiaozhaios.provider.spi.DeterministicMockProvider;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class KernelFoundationTest {

    @Test
    void aesGcmRoundTripAndMask() {
        XiaoZhaiProperties props = new XiaoZhaiProperties();
        AesGcmCryptoService crypto = new AesGcmCryptoService(props);

        String secret = "sk-live-test-1234567890abcdef";
        AesGcmCryptoService.EncryptedSecret encrypted = crypto.encrypt(secret);

        assertEquals(12, encrypted.iv().length);
        assertEquals(1, encrypted.keyVersion());
        assertEquals("sk-***cdef", encrypted.maskedDisplay());
        assertEquals(secret, crypto.decrypt(encrypted.cipherText(), encrypted.iv()));
    }

    @Test
    void outboundValidatorBlocksLoopbackAndPrivateIps() {
        XiaoZhaiProperties props = new XiaoZhaiProperties();
        OutboundUrlValidator validator = new OutboundUrlValidator(props);

        assertThrows(BizException.class, () -> validator.validateAndNormalize("http://127.0.0.1:8080/v1"));
        assertThrows(BizException.class, () -> validator.validateAndNormalize("http://localhost:11434/v1"));
        assertThrows(BizException.class, () -> validator.validateAndNormalize("http://192.168.1.10/v1"));
        assertThrows(BizException.class, () -> validator.validateAndNormalize("http://169.254.169.254/latest/meta-data"));
        assertThrows(BizException.class, () -> validator.validateAndNormalize("file:///etc/passwd"));

        props.getSecurity().getOutbound().setPrivateAllowlist(List.of("localhost"));
        assertDoesNotThrow(() -> validator.validateAndNormalize("http://localhost:11434/v1"));
    }

    @Test
    void deterministicMockProviderStreamsToolsAndFaults() {
        DeterministicMockProvider mock = new DeterministicMockProvider(new ObjectMapper());
        AiModelClient.ProviderEndpoint endpoint = new AiModelClient.ProviderEndpoint(
                "prv_mock", "Mock", "mock://deterministic", null, "mock-xiaozhai-v1", true
        );

        // Normal streaming
        List<AiModelClient.StreamChunk> chunks = new ArrayList<>();
        AiModelClient.ChatCompletionResult res = mock.streamChat(
                endpoint,
                new AiModelClient.ChatRequest("mock-xiaozhai-v1",
                        List.of(new AiModelClient.ChatMessageItem("user", "你好 XiaoZhaiOS")),
                        List.of(), true),
                chunks::add
        );
        assertFalse(chunks.isEmpty());
        assertTrue(res.fullText().contains("XiaoZhaiOS Mock"));

        // Tool call simulation
        AiModelClient.ChatCompletionResult toolRes = mock.streamChat(
                endpoint,
                new AiModelClient.ChatRequest("mock-xiaozhai-v1",
                        List.of(new AiModelClient.ChatMessageItem("user", "请帮我写一篇笔记 [TOOL:kb.create_note]")),
                        List.of(), true),
                null
        );
        assertEquals(1, toolRes.toolCalls().size());
        assertEquals("kb.create_note", toolRes.toolCalls().get(0).toolKey());

        // Fault injection
        BizException ex401 = assertThrows(BizException.class, () -> mock.streamChat(
                endpoint,
                new AiModelClient.ChatRequest("mock-xiaozhai-v1",
                        List.of(new AiModelClient.ChatMessageItem("user", "[FAULT:401]")),
                        List.of(), true),
                null
        ));
        assertEquals(ErrorCode.PROVIDER_AUTH_FAILED, ex401.getErrorCode());

        List<AiModelClient.StreamChunk> partialChunks = new ArrayList<>();
        BizException exDrop = assertThrows(BizException.class, () -> mock.streamChat(
                endpoint,
                new AiModelClient.ChatRequest("mock-xiaozhai-v1",
                        List.of(new AiModelClient.ChatMessageItem("user", "[FAULT:DROP]")),
                        List.of(), true),
                partialChunks::add
        ));
        assertEquals(ErrorCode.PROVIDER_STREAM_INTERRUPTED, exDrop.getErrorCode());
        assertFalse(partialChunks.isEmpty());
    }
}
