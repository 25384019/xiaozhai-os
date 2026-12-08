package com.xiaozhaios.file;

import com.xiaozhaios.file.entity.FileWorkspace;
import com.xiaozhaios.file.mapper.FileObjectMapper;
import com.xiaozhaios.file.mapper.FileVersionMapper;
import com.xiaozhaios.file.mapper.FileWorkspaceMapper;
import com.xiaozhaios.file.service.FileService;
import com.xiaozhaios.kernel.config.XiaoZhaiProperties;
import com.xiaozhaios.kernel.exception.BizException;
import com.xiaozhaios.kernel.exception.ErrorCode;
import com.xiaozhaios.kernel.port.in.AuditPort;
import com.xiaozhaios.kernel.security.CurrentUser;
import com.xiaozhaios.kernel.security.CurrentUserContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * 上传配额回归测试（SECURITY-REVIEW M-7 附带要求：摘要流式化不得放宽 50MB 配额）。
 */
@ExtendWith(MockitoExtension.class)
class FileUploadQuotaTest {

    @Mock
    private FileObjectMapper fileObjectMapper;
    @Mock
    private FileVersionMapper fileVersionMapper;
    @Mock
    private FileWorkspaceMapper workspaceMapper;
    @Mock
    private AuditPort auditPort;
    @Mock
    private MultipartFile file;

    @AfterEach
    void clearContext() {
        CurrentUserContext.clear();
    }

    @Test
    void rejectsFileLargerThanConfiguredMaxBeforeWriting() {
        CurrentUserContext.set(new CurrentUser("usr_1", "alice", "USER", "ses_1", "Asia/Shanghai"));
        FileWorkspace workspace = new FileWorkspace();
        workspace.setWorkspaceId("fws_1");
        workspace.setOwnerId("usr_1");
        when(workspaceMapper.selectList(any())).thenReturn(List.of(workspace));
        when(file.isEmpty()).thenReturn(false);
        // 50MB + 1 字节
        when(file.getSize()).thenReturn(52_428_801L);

        FileService service = new FileService(fileObjectMapper, fileVersionMapper, workspaceMapper,
                new XiaoZhaiProperties(), auditPort);

        BizException ex = assertThrows(BizException.class,
                () -> service.upload(file, null, null));
        assertEquals(ErrorCode.QUOTA_EXCEEDED, ex.getErrorCode());
    }
}
