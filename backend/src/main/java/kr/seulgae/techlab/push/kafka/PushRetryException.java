package kr.seulgae.techlab.push.kafka;

import java.util.UUID;

/**
 * 일시 실패한 기기가 있어 다시 처리해야 하는 푸시 요청. 1·2·4초 간격으로 3번 재시도한 뒤 DLT로 보낸다.
 *
 * @author 길태형
 * @version 1.0, 알림함과 웹 푸시
 * @see None
 */
public class PushRetryException extends RuntimeException {
    /** @param notificationId 알림 ID */
    public PushRetryException(UUID notificationId) { super("Transient push failure for notification " + notificationId); }
}
