package com.xiaozhaios.core.controller;

import com.xiaozhaios.core.dto.CoreDtos;
import com.xiaozhaios.core.service.TimerService;
import com.xiaozhaios.kernel.security.CurrentUserContext;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 番茄钟 / 倒计时接口：以服务端 UTC endAtUtc 为校准基准。
 */
@RestController
@RequestMapping("/api/v1/tools/timers")
public class TimerController {

    private final TimerService timerService;

    public TimerController(TimerService timerService) {
        this.timerService = timerService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public CoreDtos.TimerCreateResponse create(@RequestBody CoreDtos.TimerCreateRequest request) {
        return timerService.create(CurrentUserContext.requireUserId(), request);
    }

    @GetMapping("/{timerId}")
    public CoreDtos.TimerView get(@PathVariable String timerId) {
        return timerService.get(CurrentUserContext.requireUserId(), timerId);
    }

    @PatchMapping("/{timerId}")
    public CoreDtos.TimerView patch(@PathVariable String timerId,
                                    @RequestBody CoreDtos.TimerActionRequest request) {
        return timerService.patch(CurrentUserContext.requireUserId(), timerId, request);
    }
}
