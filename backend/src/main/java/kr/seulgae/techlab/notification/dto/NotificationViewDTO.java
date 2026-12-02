package kr.seulgae.techlab.notification.dto;

import java.time.OffsetDateTime;
import java.util.UUID;
import kr.seulgae.techlab.notification.entity.Notification;

/**
 * 알림함에 보이는 알림 한 건(회원 ID·중복 방지 키는 내보내지 않는다).
 *
 * @param id 알림 ID
 * @param type 종류
 * @param title 제목
 * @param body 내용
 * @param link 눌렀을 때 열 경로
 * @param read 읽었는지
 * @param createdAt 만든 시각
 * @author 길태형
 * @version 1.0, 알림함과 웹 푸시
 * @see None
 */
public record NotificationViewDTO(UUID id, String type, String title, String body, String link, boolean read, OffsetDateTime createdAt) {
    /**
     * 알림을 화면 값으로 바꾼다.
     *
     * @param n 알림
     * @return 화면 값
     */
    public static NotificationViewDTO of(Notification n) {
        return new NotificationViewDTO(n.id(), n.type(), n.title(), n.body(), n.linkPath(), n.readAt() != null, n.createdAt());
    }
}
