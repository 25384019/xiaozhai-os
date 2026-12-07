package com.xiaozhaios.core;

import com.xiaozhaios.core.dto.CoreDtos;
import com.xiaozhaios.core.mapper.MusicQueueStateMapper;
import com.xiaozhaios.core.mapper.MusicTrackMapper;
import com.xiaozhaios.core.service.MusicService;
import com.xiaozhaios.kernel.exception.BizException;
import com.xiaozhaios.kernel.port.in.FilePort;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;

class MusicQueueModeTest {
    private final MusicService service = new MusicService(
            mock(MusicTrackMapper.class), mock(MusicQueueStateMapper.class), mock(FilePort.class));

    @ParameterizedTest
    @ValueSource(strings = {"SEQUENCE", "LOOP", "SINGLE"})
    void queueReturnsTheRequestedMode(String mode) {
        assertEquals(mode, service.putQueue("test-owner", request(mode)).playMode());
    }

    @Test
    void unknownModeIsRejected() {
        assertThrows(BizException.class, () -> service.putQueue("test-owner", request("SHUFFLE")));
    }

    private CoreDtos.QueuePutRequest request(String mode) {
        return new CoreDtos.QueuePutRequest("test-device", List.of(), 0,
                BigDecimal.ZERO, BigDecimal.ONE, mode, 1L);
    }
}
