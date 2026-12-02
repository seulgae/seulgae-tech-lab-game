package kr.seulgae.techlab.push.entity;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Transactional Outbox 이벤트(tb_lab_outbox_event). 알림과 같은 트랜잭션에서 저장하고, 발행기가 브로커 응답 뒤 PUBLISHED로 바꾼다.
 *
 * @param id 이벤트 ID(Kafka 메시지의 eventId)
 * @param aggregateId 알림 ID
 * @param eventType 이벤트 종류
 * @param messageKey Kafka 메시지 키(회원 UUID)
 * @param payload 이벤트 JSON
 * @param status PENDING, PUBLISHED, FAILED
 * @param retryCount 발행 실패 횟수
 * @param nextRetryAt 다음 발행 시도 시각
 * @author 길태형
 * @version 1.0, 알림함과 웹 푸시
 * @see None
 */
public record OutboxEvent(UUID id, UUID aggregateId, String eventType, String messageKey, String payload,
                          String status, int retryCount, OffsetDateTime nextRetryAt) {
    public static final String PENDING = "PENDING", PUBLISHED = "PUBLISHED", FAILED = "FAILED";
    /** 자동 재시도 한도: 이만큼 실패하면 FAILED로 두고 운영자가 되돌릴 때까지 보내지 않는다 */
    public static final int MAX_RETRIES = 10;
    private static final Duration BASE_BACKOFF = Duration.ofSeconds(30), MAX_BACKOFF = Duration.ofHours(1);

    /**
     * n번째 실패 뒤 기다릴 시간: 30초 × 2^(n-1), 최대 1시간.
     *
     * @param failures 지금까지 실패 횟수(1 이상)
     * @return 기다릴 시간
     */
    public static Duration backoff(int failures) {
        Duration wait = BASE_BACKOFF.multipliedBy(1L << Math.min(Math.max(failures, 1) - 1, 20));
        return wait.compareTo(MAX_BACKOFF) > 0 ? MAX_BACKOFF : wait;
    }
}
