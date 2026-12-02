package kr.seulgae.techlab.push.repository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import kr.seulgae.techlab.push.entity.OutboxEvent;

/**
 * Outbox 저장소 명세(구현: JdbcOutboxRepository).
 *
 * @author 길태형
 * @version 1.0, 알림함과 웹 푸시
 * @see None
 */
public interface OutboxRepository {
    /**
     * PENDING 이벤트를 넣는다(알림을 만드는 트랜잭션 안에서 부른다).
     *
     * @param event 이벤트
     */
    void insert(OutboxEvent event);

    /**
     * 보낼 차례인 PENDING 이벤트(오래된 것부터).
     *
     * @param now 기준 시각
     * @param limit 최대 개수
     * @return 이벤트
     */
    List<OutboxEvent> due(OffsetDateTime now, int limit);

    /**
     * 브로커가 받았다고 응답한 이벤트를 PUBLISHED로 바꾼다.
     *
     * @param id 이벤트 ID
     * @param now 발행 시각
     */
    void markPublished(UUID id, OffsetDateTime now);

    /**
     * 발행 실패를 기록한다. 한도에 닿으면 FAILED, 아니면 다음 시도 시각을 미룬다.
     *
     * @param id 이벤트 ID
     * @param error 실패 종류(예외 클래스 이름)
     * @param retryCount 실패 횟수(이번 포함)
     * @param nextRetryAt 다음 시도 시각
     * @param failed 한도에 닿았는지
     */
    void markFailed(UUID id, String error, int retryCount, OffsetDateTime nextRetryAt, boolean failed);

    /**
     * 보관 기간이 지난 PUBLISHED 이벤트를 지운다.
     *
     * @param cutoff 이 시각 전에 발행된 것
     * @return 지운 수
     */
    int deletePublishedBefore(OffsetDateTime cutoff);
}
