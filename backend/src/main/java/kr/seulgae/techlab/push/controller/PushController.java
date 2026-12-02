package kr.seulgae.techlab.push.controller;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import java.util.UUID;
import kr.seulgae.techlab.auth.service.AuthService;
import kr.seulgae.techlab.common.write.WriteRateLimiter;
import kr.seulgae.techlab.push.config.PushSettings;
import kr.seulgae.techlab.push.dto.PushConfigDTO;
import kr.seulgae.techlab.push.dto.PushDeviceRequestDTO;
import kr.seulgae.techlab.push.fcm.PushSender;
import kr.seulgae.techlab.push.service.PushDeviceService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * 웹 푸시 API. 설정 조회는 누구나, 기기 등록·해제는 로그인 회원 본인 기기만.
 * 토큰은 요청 본문으로만 받고 응답·로그에 내보내지 않는다.
 *
 * @author 길태형
 * @version 1.0, 알림함과 웹 푸시
 * @see None
 */
@RestController
@RequestMapping("/api/push")
public class PushController {
    private final PushDeviceService devices;
    private final PushSettings settings;
    private final PushSender sender;
    private final AuthService auth;
    private final WriteRateLimiter limiter;

    public PushController(PushDeviceService devices, PushSettings settings, PushSender sender, AuthService auth, WriteRateLimiter limiter) {
        this.devices = devices; this.settings = settings; this.sender = sender; this.auth = auth; this.limiter = limiter;
    }

    /**
     * 푸시 상태와 Firebase 웹 설정(공개값).
     *
     * @return 상태
     */
    @GetMapping("/config")
    public PushConfigDTO config() {
        return new PushConfigDTO(settings.kafkaEnabled(), sender.available(), settings.web().complete() ? settings.web() : null);
    }

    /**
     * 내 활성 기기 수.
     *
     * @param request HTTP 요청(로그인 세션)
     * @return {"activeDevices": n}
     */
    @GetMapping("/devices/count")
    public Map<String, Integer> count(HttpServletRequest request) { return Map.of("activeDevices", devices.activeCount(member(request))); }

    /**
     * 이 기기를 내 기기로 등록한다(다른 계정이 쓰던 브라우저면 내 계정으로 옮긴다).
     *
     * @param body 토큰·기기 종류
     * @param request HTTP 요청
     */
    @PostMapping("/devices")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void register(@RequestBody(required = false) PushDeviceRequestDTO body, HttpServletRequest request) {
        UUID member = member(request);
        limiter.check(request);
        devices.register(member, body == null ? null : body.token(), body == null ? null : body.platform());
    }

    /**
     * 내 기기를 해제한다(알림 끄기·로그아웃).
     *
     * @param body 토큰
     * @param request HTTP 요청
     */
    @PostMapping("/devices/unregister")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unregister(@RequestBody(required = false) PushDeviceRequestDTO body, HttpServletRequest request) {
        devices.unregister(member(request), body == null ? null : body.token());
    }

    private UUID member(HttpServletRequest request) {
        return auth.current(request).orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Login required")).id();
    }
}
