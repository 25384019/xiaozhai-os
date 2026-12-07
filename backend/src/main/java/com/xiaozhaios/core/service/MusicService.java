package com.xiaozhaios.core.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.xiaozhaios.core.dto.CoreDtos;
import com.xiaozhaios.core.entity.MusicQueueState;
import com.xiaozhaios.core.entity.MusicTrack;
import com.xiaozhaios.core.mapper.MusicQueueStateMapper;
import com.xiaozhaios.core.mapper.MusicTrackMapper;
import com.xiaozhaios.core.web.PageResponse;
import com.xiaozhaios.core.web.Paging;
import com.xiaozhaios.kernel.exception.BizException;
import com.xiaozhaios.kernel.exception.ErrorCode;
import com.xiaozhaios.kernel.port.in.FilePort;
import com.xiaozhaios.kernel.util.IdGenerator;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * 音乐服务：曲库（从授权音频文件导入）+ 跨路由持久化播放队列 + 音频流。
 */
@Service
public class MusicService {

    private static final Set<String> PLAY_MODES = Set.of("SEQUENCE", "LOOP", "SINGLE");

    private final MusicTrackMapper trackMapper;
    private final MusicQueueStateMapper queueMapper;
    private final FilePort filePort;

    public MusicService(MusicTrackMapper trackMapper,
                        MusicQueueStateMapper queueMapper,
                        FilePort filePort) {
        this.trackMapper = trackMapper;
        this.queueMapper = queueMapper;
        this.filePort = filePort;
    }

    private static LocalDateTime utcNow() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }

    // ---------------------------------------------------------------- 曲库

    public PageResponse<CoreDtos.TrackView> listTracks(String ownerId, String artist, String album,
                                                       String cursor, Integer limit) {
        List<MusicTrack> rows = trackMapper.selectList(Wrappers.<MusicTrack>lambdaQuery()
                .eq(MusicTrack::getOwnerId, ownerId)
                .eq(MusicTrack::getStatus, "ACTIVE")
                .eq(artist != null && !artist.isBlank(), MusicTrack::getArtist, artist)
                .eq(album != null && !album.isBlank(), MusicTrack::getAlbum, album)
                .orderByDesc(MusicTrack::getCreatedAt));
        List<CoreDtos.TrackView> views = rows.stream().map(this::toView).toList();
        return Paging.slice(views, cursor, limit);
    }

    @Transactional
    public CoreDtos.TrackView createTrack(String ownerId, CoreDtos.TrackCreateRequest request) {
        if (request == null || request.fileId() == null || request.fileId().isBlank()) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "fileId 必填");
        }
        FilePort.FileMetaSnapshot meta = filePort.getActiveFileMeta(ownerId, request.fileId())
                .orElseThrow(BizException::notFoundOrUnauthorized);
        String mime = meta.detectedMimeType() != null ? meta.detectedMimeType() : meta.mimeType();
        if (mime == null || !mime.toLowerCase(Locale.ROOT).startsWith("audio/")) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "仅支持音频文件加入曲库");
        }
        String title = request.title() == null || request.title().isBlank()
                ? meta.displayName() : request.title().trim();
        if (title != null && title.length() > 255) {
            title = title.substring(0, 255);
        }
        MusicTrack track = new MusicTrack();
        track.setTrackId(IdGenerator.nextId("trk_"));
        track.setOwnerId(ownerId);
        track.setFileId(request.fileId());
        track.setTitle(title);
        track.setArtist(blankToNull(request.artist()));
        track.setAlbum(blankToNull(request.album()));
        track.setMimeType(mime);
        track.setStatus("ACTIVE");
        trackMapper.insert(track);
        return toView(track);
    }

    @Transactional
    public CoreDtos.TrackView updateTrack(String ownerId, String trackId, CoreDtos.TrackUpdateRequest request) {
        MusicTrack track = requireTrack(ownerId, trackId);
        if (request == null) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "请求体不能为空");
        }
        MusicTrack patch = new MusicTrack();
        patch.setTrackId(track.getTrackId());
        boolean changed = false;
        if (request.title() != null && !request.title().isBlank()) {
            patch.setTitle(request.title().trim().length() > 255
                    ? request.title().trim().substring(0, 255) : request.title().trim());
            changed = true;
        }
        if (request.artist() != null) {
            patch.setArtist(blankToNull(request.artist()));
            changed = true;
        }
        if (request.album() != null) {
            patch.setAlbum(blankToNull(request.album()));
            changed = true;
        }
        if (request.coverFileId() != null) {
            patch.setCoverFileId(blankToNull(request.coverFileId()));
            changed = true;
        }
        if (changed) {
            patch.setUpdatedAt(utcNow());
            trackMapper.updateById(patch);
        }
        if (patch.getTitle() != null) {
            track.setTitle(patch.getTitle());
        }
        if (patch.getArtist() != null) {
            track.setArtist(patch.getArtist());
        }
        if (patch.getAlbum() != null) {
            track.setAlbum(patch.getAlbum());
        }
        if (patch.getCoverFileId() != null) {
            track.setCoverFileId(patch.getCoverFileId());
        }
        return toView(track);
    }

    public MusicTrack requireTrack(String ownerId, String trackId) {
        MusicTrack track = trackId == null ? null : trackMapper.selectById(trackId);
        if (track == null || !Objects.equals(ownerId, track.getOwnerId()) || !"ACTIVE".equals(track.getStatus())) {
            throw BizException.notFoundOrUnauthorized();
        }
        return track;
    }

    // ---------------------------------------------------------------- 队列

    public CoreDtos.QueueView getQueue(String ownerId, String deviceId) {
        String device = requireDeviceId(deviceId);
        MusicQueueState state = queueMapper.selectOne(Wrappers.<MusicQueueState>lambdaQuery()
                .eq(MusicQueueState::getOwnerId, ownerId)
                .eq(MusicQueueState::getDeviceId, device));
        if (state == null) {
            return new CoreDtos.QueueView(device, List.of(), 0, BigDecimal.ZERO,
                    "SEQUENCE", BigDecimal.ONE, 1L);
        }
        return toQueueView(state);
    }

    @Transactional
    public CoreDtos.QueueView putQueue(String ownerId, CoreDtos.QueuePutRequest request) {
        if (request == null) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "请求体不能为空");
        }
        String device = requireDeviceId(request.deviceId());
        if (request.expectedVersion() == null) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "expectedVersion 必填");
        }
        List<String> trackIds = request.trackIds() == null ? List.of() : new ArrayList<>(request.trackIds());
        validateQueueTracks(ownerId, trackIds);
        int currentIndex = request.currentIndex() == null ? 0 : Math.max(0, request.currentIndex());
        if (!trackIds.isEmpty() && currentIndex >= trackIds.size()) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "currentIndex 超出队列范围");
        }
        BigDecimal position = request.positionSec() == null ? BigDecimal.ZERO : request.positionSec();
        if (position.signum() < 0) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "positionSec 不能为负数");
        }
        BigDecimal volume = request.volume() == null ? BigDecimal.ONE : request.volume();
        if (volume.signum() < 0 || volume.compareTo(BigDecimal.ONE) > 0) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "volume 需在 0~1 之间");
        }
        String playMode = request.playMode() == null ? "SEQUENCE" : request.playMode().toUpperCase(Locale.ROOT);
        if (!PLAY_MODES.contains(playMode)) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "playMode 仅支持 SEQUENCE、LOOP 或 SINGLE");
        }

        MusicQueueState existing = queueMapper.selectOne(Wrappers.<MusicQueueState>lambdaQuery()
                .eq(MusicQueueState::getOwnerId, ownerId)
                .eq(MusicQueueState::getDeviceId, device));
        LocalDateTime now = utcNow();
        if (existing == null) {
            long expected = request.expectedVersion();
            if (expected != 0L && expected != 1L) {
                throw new BizException(ErrorCode.VERSION_CONFLICT);
            }
            MusicQueueState state = new MusicQueueState();
            state.setQueueId(IdGenerator.nextId("mqs_"));
            state.setOwnerId(ownerId);
            state.setDeviceId(device);
            state.setTrackIdsJson(trackIds);
            state.setCurrentIndex(currentIndex);
            state.setPositionSec(position);
            state.setPlayMode(playMode);
            state.setVolume(volume);
            state.setVersion(1L);
            // 缺陷修复（P0 集成验证 R3，中危）：并发首建会撞 uk(owner_id, device_id)。
            // 原来是「先查后插」，两个并发请求都查到 null → 都尝试 insert →
            // 第二个抛 DuplicateKeyException，未被捕获 → 冒到兜底 → 500。
            // 现在捕获唯一键冲突，转成 409 VERSION_CONFLICT（语义正确：别人先建了，
            // 你手上是过期版本，应当刷新重试），而不是 500。
            try {
                queueMapper.insert(state);
            } catch (org.springframework.dao.DuplicateKeyException dup) {
                throw new BizException(ErrorCode.VERSION_CONFLICT,
                        "播放队列已被并发创建设备状态，请刷新最新版本后重试");
            }
            return toQueueView(state);
        }

        long current = existing.getVersion() == null ? 1L : existing.getVersion();
        if (current != request.expectedVersion()) {
            throw new BizException(ErrorCode.VERSION_CONFLICT);
        }
        MusicQueueState patch = new MusicQueueState();
        patch.setQueueId(existing.getQueueId());
        patch.setTrackIdsJson(trackIds);
        patch.setCurrentIndex(currentIndex);
        patch.setPositionSec(position);
        patch.setPlayMode(playMode);
        patch.setVolume(volume);
        patch.setVersion(current + 1);
        patch.setUpdatedAt(now);
        int updated = queueMapper.update(patch, Wrappers.<MusicQueueState>lambdaUpdate()
                .eq(MusicQueueState::getQueueId, existing.getQueueId())
                .eq(MusicQueueState::getVersion, current));
        if (updated != 1) {
            throw new BizException(ErrorCode.VERSION_CONFLICT);
        }
        existing.setTrackIdsJson(trackIds);
        existing.setCurrentIndex(currentIndex);
        existing.setPositionSec(position);
        existing.setPlayMode(playMode);
        existing.setVolume(volume);
        existing.setVersion(current + 1);
        return toQueueView(existing);
    }

    private void validateQueueTracks(String ownerId, List<String> trackIds) {
        if (trackIds.isEmpty()) {
            return;
        }
        List<String> ids = trackIds.stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return;
        }
        List<MusicTrack> tracks = trackMapper.selectBatchIds(ids);
        long owned = tracks.stream()
                .filter(t -> ownerId.equals(t.getOwnerId()) && "ACTIVE".equals(t.getStatus()))
                .count();
        if (owned != ids.size()) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "队列包含无权访问的音轨");
        }
    }

    private String requireDeviceId(String deviceId) {
        if (deviceId == null || deviceId.isBlank()) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "deviceId 必填");
        }
        if (deviceId.length() > 128) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "deviceId 过长");
        }
        return deviceId.trim();
    }

    private CoreDtos.QueueView toQueueView(MusicQueueState state) {
        List<String> ids = state.getTrackIdsJson() == null ? List.of() : state.getTrackIdsJson();
        return new CoreDtos.QueueView(
                state.getDeviceId(),
                ids,
                state.getCurrentIndex() == null ? 0 : state.getCurrentIndex(),
                state.getPositionSec() == null ? BigDecimal.ZERO : state.getPositionSec(),
                state.getPlayMode() == null ? "SEQUENCE" : state.getPlayMode(),
                state.getVolume() == null ? BigDecimal.ONE : state.getVolume(),
                state.getVersion() == null ? 1L : state.getVersion()
        );
    }

    private CoreDtos.TrackView toView(MusicTrack track) {
        return new CoreDtos.TrackView(
                track.getTrackId(),
                track.getFileId(),
                track.getTitle(),
                track.getArtist(),
                track.getAlbum(),
                track.getCoverFileId(),
                track.getDurationSec(),
                track.getMimeType(),
                track.getStatus()
        );
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
