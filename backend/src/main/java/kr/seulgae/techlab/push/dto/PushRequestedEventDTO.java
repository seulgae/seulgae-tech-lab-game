package kr.seulgae.techlab.push.dto;

import java.util.UUID;

/**
 * Kafka로 보내는 "웹 푸시 요청" 이벤트. 처리에 필요한 식별자만 담는다(토큰·제목·내용 없음, 소비자가 DB에서 다시 읽는다).
 *
 * @param eventVersion 형식 버전(현재 1)
 * @param eventId 이벤트 ID(Outbox 행 ID)
 * @param eventType "NOTIFICATION_PUSH_REQUESTED"
 * @param notificationId 알림 ID
 * @param memberId 받는 회원 ID(메시지 키와 같다)
 * @author 길태형
 * @version 1.0, 알림함과 웹 푸시
 * @see None
 */
public record PushRequestedEventDTO(int eventVersion, UUID eventId, String eventType, UUID notificationId, UUID memberId) {
    /** 이벤트 종류 */
    public static final String EVENT_TYPE = "NOTIFICATION_PUSH_REQUESTED";
    /** 현재 형식 버전 */
    public static final int VERSION = 1;

    /** @return 필수 값이 있고 버전·종류가 맞으면 true */
    public boolean valid() {
        return eventVersion == VERSION && EVENT_TYPE.equals(eventType) && eventId != null && notificationId != null && memberId != null;
    }
}
