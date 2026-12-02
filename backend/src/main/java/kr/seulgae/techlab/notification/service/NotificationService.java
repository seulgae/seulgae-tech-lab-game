package kr.seulgae.techlab.notification.service;

import java.util.Optional;
import java.util.UUID;
import kr.seulgae.techlab.notification.dto.NotificationPageDTO;
import kr.seulgae.techlab.notification.dto.NotificationViewDTO;
import kr.seulgae.techlab.notification.entity.NewNotification;
import kr.seulgae.techlab.notification.entity.Notification;

/**
 * 알림 기능 명세(구현: NotificationServiceImpl).
 * 알림을 만들 때 Kafka가 켜져 있으면 같은 트랜잭션에서 Outbox 행도 만든다(호출하는 쪽의 트랜잭션에 참여).
 *
 * @author 길태형
 * @version 1.0, 알림함과 웹 푸시
 * @see None
 */
public interface NotificationService {
    /** 알림함 한 번에 보여 줄 최대 개수 */
    int PAGE_SIZE = 30;

    /**
     * 알림을 만든다(중복 방지 키가 같은 알림이 이미 있으면 만들지 않는다).
     * 호출하는 쪽 트랜잭션 안에서 부르면 알림·Outbox가 그 트랜잭션과 함께 커밋·롤백된다.
     *
     * @param request 만들 알림
     * @return 새로 만들었으면 그 알림, 이미 있었으면 빈 값
     */
    Optional<Notification> notify(NewNotification request);

    /**
     * 내 알림함.
     *
     * @param member 회원 ID
     * @return 최근 알림과 안 읽은 수
     */
    NotificationPageDTO page(UUID member);

    /**
     * 내 안 읽은 알림 수.
     *
     * @param member 회원 ID
     * @return 수
     */
    int unreadCount(UUID member);

    /**
     * 내 알림 하나를 읽음으로 바꾼다.
     *
     * @param member 회원 ID
     * @param id 알림 ID
     * @exception org.springframework.web.server.ResponseStatusException 없거나 남의 알림이면 404
     */
    void markRead(UUID member, UUID id);

    /**
     * 내 알림을 모두 읽음으로 바꾼다.
     *
     * @param member 회원 ID
     * @return 바꾼 수
     */
    int markAllRead(UUID member);

    /**
     * 웹 푸시 수신 설정.
     *
     * @param member 회원 ID
     * @return 받을지
     */
    boolean pushEnabled(UUID member);

    /**
     * 웹 푸시 수신 설정을 바꾼다.
     *
     * @param member 회원 ID
     * @param enabled 받을지
     */
    void setPushEnabled(UUID member, boolean enabled);

    /**
     * 워크플로 확인용 테스트 알림을 나에게만 만든다(내 기기로만 푸시된다).
     *
     * @param member 회원 ID
     * @return 만든 알림
     */
    NotificationViewDTO sendTest(UUID member);
}
