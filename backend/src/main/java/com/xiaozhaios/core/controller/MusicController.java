package com.xiaozhaios.core.controller;

import com.xiaozhaios.core.dto.CoreDtos;
import com.xiaozhaios.core.entity.MusicTrack;
import com.xiaozhaios.core.service.MusicService;
import com.xiaozhaios.core.web.PageResponse;
import com.xiaozhaios.file.service.RangeFileSender;
import com.xiaozhaios.kernel.exception.BizException;
import com.xiaozhaios.kernel.exception.ErrorCode;
import com.xiaozhaios.kernel.port.in.FilePort;
import com.xiaozhaios.kernel.security.CurrentUserContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 音乐接口：曲库 / 播放队列（乐观锁） / 支持 Range 的音频流。
 */
@RestController
@RequestMapping("/api/v1/music")
public class MusicController {

    private final MusicService musicService;
    private final FilePort filePort;

    public MusicController(MusicService musicService, FilePort filePort) {
        this.musicService = musicService;
        this.filePort = filePort;
    }

    @GetMapping("/tracks")
    public PageResponse<CoreDtos.TrackView> listTracks(
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) Integer limit,
            @RequestParam(required = false) String artist,
            @RequestParam(required = false) String album) {
        return musicService.listTracks(CurrentUserContext.requireUserId(), artist, album, cursor, limit);
    }

    @PostMapping("/tracks")
    @ResponseStatus(HttpStatus.CREATED)
    public CoreDtos.TrackView createTrack(@RequestBody CoreDtos.TrackCreateRequest request) {
        return musicService.createTrack(CurrentUserContext.requireUserId(), request);
    }

    @PatchMapping("/tracks/{trackId}")
    public CoreDtos.TrackView updateTrack(@PathVariable String trackId,
                                          @RequestBody CoreDtos.TrackUpdateRequest request) {
        return musicService.updateTrack(CurrentUserContext.requireUserId(), trackId, request);
    }

    @GetMapping("/queue")
    public CoreDtos.QueueView getQueue(@RequestParam String deviceId) {
        return musicService.getQueue(CurrentUserContext.requireUserId(), deviceId);
    }

    @PutMapping("/queue")
    public CoreDtos.QueueView putQueue(@RequestBody CoreDtos.QueuePutRequest request) {
        return musicService.putQueue(CurrentUserContext.requireUserId(), request);
    }

    @GetMapping("/tracks/{trackId}/stream")
    public void stream(@PathVariable String trackId,
                       HttpServletRequest request,
                       HttpServletResponse response) throws IOException {
        String ownerId = CurrentUserContext.requireUserId();
        MusicTrack track = musicService.requireTrack(ownerId, trackId);
        if (track.getFileId() == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "音轨关联文件缺失");
        }
        Path path = filePort.resolveAuthorizedFilePath(ownerId, track.getFileId());
        long length = Files.size(path);
        RangeFileSender.send(request, response, path, track.getMimeType(), length);
    }
}
