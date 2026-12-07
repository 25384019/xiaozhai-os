package com.xiaozhaios.core.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * core 模块（工作台 / 番茄钟 / 音乐）请求与响应体。
 */
public final class CoreDtos {

    private CoreDtos() {
    }

    public record AppView(String appKey, String displayName, boolean enabled,
                          String routePath, String iconKey) {
    }

    public record AppToggleRequest(Boolean enabled) {
    }

    public record RecentView(String appKey, String targetRefId, Instant lastOpenedAt) {
    }

    public record RecentCreateRequest(String appKey, String targetRefId) {
    }

    public record NotificationView(String notificationId, String title, String summary,
                                   boolean isRead, Instant createdAt) {
    }

    public record TimerCreateRequest(String mode, Integer durationSec) {
    }

    public record TimerActionRequest(String action) {
    }

    public record TimerCreateResponse(String timerId, Instant endAtUtc, String status) {
    }

    public record TimerView(String timerId, String status, Instant endAtUtc, Integer remainingSec) {
    }

    public record TrackView(String trackId, String fileId, String title, String artist, String album,
                            String coverFileId, BigDecimal durationSec, String mimeType, String status) {
    }

    public record TrackCreateRequest(String fileId, String title, String artist, String album) {
    }

    public record TrackUpdateRequest(String title, String artist, String album, String coverFileId) {
    }

    public record QueueView(String deviceId, List<String> trackIds, Integer currentIndex,
                            BigDecimal positionSec, String playMode, BigDecimal volume, Long version) {
    }

    public record QueuePutRequest(String deviceId, List<String> trackIds, Integer currentIndex,
                                  BigDecimal positionSec, BigDecimal volume, String playMode,
                                  Long expectedVersion) {
    }
}
