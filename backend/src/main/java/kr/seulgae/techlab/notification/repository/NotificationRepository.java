package kr.seulgae.techlab.notification.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import kr.seulgae.techlab.notification.entity.Notification;

/**
 * 알림·알림 설정 저장소 명세(구현: JdbcNotificationRepository). 화면용 조회·변경은 모두 회원 ID로 범위를 제한한다.
 *
 * @author 길태형
 * @version 1.0, 알림함과 웹 푸시
 * @see None
 */
public interface NotificationRepository {
    /**
     * 알림을 넣는다. 같은 회원·같은 중복 방지 키가 이미 있으면 넣지 않는다.
     *
     * @param notification 넣을 알림
     * @return 넣었으면 그 알림, 이미 있으면 빈 값
     */
    Optional<Notification> insertIfAbsent(Notification notification);

    /**
     * 알림 하나(푸시 소비자용, 회원 범위 없음).
     *
     * @param id 알림 ID
     * @return 알림
     */
    Optional<Notification> find(UUID id);

    /**
     * 회원의 최근 알림(최신순).
     *
     * @param member 회원 ID
     * @param limit 최대 개수
     * @return 알림
     */
    List<Notification> recent(UUID member, int limit);

    /**
     * 안 읽은 알림 수.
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
     * @return 내 알림이면 true(이미 읽었어도 true), 없거나 남의 알림이면 false
     */
    boolean markRead(UUID member, UUID id);

    /**
     * 내 알림을 모두 읽음으로 바꾼다.
     *
     * @param member 회원 ID
     * @return 바꾼 수
     */
    int markAllRead(UUID member);

    /**
     * 웹 푸시를 받을지.
     *
     * @param member 회원 ID
     * @return 설정 행이 없으면 true
     */
    boolean pushEnabled(UUID member);

    /**
     * 웹 푸시 수신 설정을 바꾼다.
     *
     * @param member 회원 ID
     * @param enabled 받을지
     */
    void setPushEnabled(UUID member, boolean enabled);
}
