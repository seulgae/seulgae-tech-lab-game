package kr.seulgae.techlab.notification.controller;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import java.util.UUID;
import kr.seulgae.techlab.auth.service.AuthService;
import kr.seulgae.techlab.common.write.WriteRateLimiter;
import kr.seulgae.techlab.notification.dto.NotificationPageDTO;
import kr.seulgae.techlab.notification.dto.NotificationSettingDTO;
import kr.seulgae.techlab.notification.dto.NotificationViewDTO;
import kr.seulgae.techlab.notification.service.NotificationService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * 앱 안 알림함 API. 모두 로그인 회원 본인 범위로만 동작한다(다른 회원의 알림 ID를 넣어도 404).
 *
 * @author 길태형
 * @version 1.0, 알림함과 웹 푸시
 * @see None
 */
@RestController
@RequestMapping("/api/notifications")
public class NotificationController {
    private final NotificationService notifications;
    private final AuthService auth;
    private final WriteRateLimiter limiter;

    public NotificationController(NotificationService notifications, AuthService auth, WriteRateLimiter limiter) {
        this.notifications = notifications; this.auth = auth; this.limiter = limiter;
    }

    /**
     * 내 최근 알림과 안 읽은 수.
     *
     * @param request HTTP 요청(로그인 세션)
     * @return 알림함
     */
    @GetMapping
    public NotificationPageDTO page(HttpServletRequest request) { return notifications.page(member(request)); }

    /**
     * 안 읽은 알림 수(벨 표시용).
     *
     * @param request HTTP 요청
     * @return {"unreadCount": n}
     */
    @GetMapping("/unread-count")
    public Map<String, Integer> unread(HttpServletRequest request) { return Map.of("unreadCount", notifications.unreadCount(member(request))); }

    /**
     * 내 알림 하나 읽음.
     *
     * @param id 알림 ID
     * @param request HTTP 요청
     */
    @PostMapping("/{id}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void read(@PathVariable UUID id, HttpServletRequest request) { notifications.markRead(member(request), id); }

    /**
     * 내 알림 모두 읽음.
     *
     * @param request HTTP 요청
     * @return {"updated": n}
     */
    @PostMapping("/read-all")
    public Map<String, Integer> readAll(HttpServletRequest request) { return Map.of("updated", notifications.markAllRead(member(request))); }

    /**
     * 내 알림 설정.
     *
     * @param request HTTP 요청
     * @return 설정
     */
    @GetMapping("/settings")
    public NotificationSettingDTO settings(HttpServletRequest request) { return new NotificationSettingDTO(notifications.pushEnabled(member(request))); }

    /**
     * 내 알림 설정 바꾸기.
     *
     * @param body pushEnabled(true·false)
     * @param request HTTP 요청
     * @return 바뀐 설정
     */
    @PutMapping("/settings")
    public NotificationSettingDTO update(@RequestBody(required = false) NotificationSettingDTO body, HttpServletRequest request) {
        UUID member = member(request);
        if (body == null || body.pushEnabled() == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "pushEnabled must be true or false");
        limiter.check(request);
        notifications.setPushEnabled(member, body.pushEnabled());
        return new NotificationSettingDTO(body.pushEnabled());
    }

    /**
     * 테스트 알림을 나에게만 보낸다(알림함에 쌓이고, 푸시가 켜져 있으면 내 기기로만 간다).
     *
     * @param request HTTP 요청
     * @return 만든 알림
     */
    @PostMapping("/test")
    @ResponseStatus(HttpStatus.CREATED)
    public NotificationViewDTO test(HttpServletRequest request) {
        UUID member = member(request);
        limiter.check(request);
        return notifications.sendTest(member);
    }

    private UUID member(HttpServletRequest request) {
        return auth.current(request).orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Login required")).id();
    }
}
