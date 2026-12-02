package kr.seulgae.techlab.notification.entity;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * 알림 한 건(tb_lab_notification). 앱 안 알림함의 원본이고, 웹 푸시도 이 값을 다시 읽어 보낸다.
 *
 * @param id 알림 ID
 * @param memberId 받는 회원 ID
 * @param type 종류(LEVEL_DECISION, TEST)
 * @param title 제목
 * @param body 내용
 * @param linkPath 눌렀을 때 열 같은 출처 경로
 * @param dedupKey 회원별 중복 방지 키
 * @param pushExpiresAt 이 시각이 지나면 푸시하지 않는다
 * @param readAt 읽은 시각(안 읽었으면 null)
 * @param createdAt 만든 시각
 * @author 길태형
 * @version 1.0, 알림함과 웹 푸시
 * @see None
 */
public record Notification(UUID id, UUID memberId, String type, String title, String body, String linkPath, String dedupKey,
                           OffsetDateTime pushExpiresAt, OffsetDateTime readAt, OffsetDateTime createdAt) {
    /** 등급 신청 결과 */
    public static final String LEVEL_DECISION = "LEVEL_DECISION";
    /** 테스트 알림(로그인 회원이 자기 기기로만) */
    public static final String TEST = "TEST";
}
