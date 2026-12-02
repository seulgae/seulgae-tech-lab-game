package kr.seulgae.techlab.push.service.impl;

import java.time.OffsetDateTime;
import kr.seulgae.techlab.push.entity.OutboxEvent;
import kr.seulgae.techlab.push.repository.OutboxRepository;
import kr.seulgae.techlab.push.service.OutboxSender;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * Polling Publisher: 보낼 차례인 Outbox 이벤트를 브로커로 보내고 상태를 바꾼다.
 * <ul>
 *   <li>브로커가 받았다고 응답한 뒤에만 PUBLISHED로 바꾼다.</li>
 *   <li>실패하면 재시도 시각을 30초 × 2^(n-1)(최대 1시간) 뒤로 미루고, 이번 배치는 멈춘다(브로커 장애면 남은 것도 실패할 것이므로).</li>
 *   <li>{@value OutboxEvent#MAX_RETRIES}번 실패하면 FAILED로 두고 자동으로 보내지 않는다(운영 문서의 복구 SQL로 되돌린다).</li>
 *   <li>보내는 쪽(Kafka)이 없으면 아무것도 하지 않는다.</li>
 * </ul>
 * DB 트랜잭션을 브로커 응답 대기 동안 잡지 않으려고 건마다 상태를 바로 기록한다.
 * 상태 기록 전에 서버가 멈추면 같은 이벤트가 한 번 더 발행될 수 있다(소비자가 기기별 결과로 거른다).
 *
 * @author 길태형
 * @version 1.0, 알림함과 웹 푸시
 * @see None
 */
@Component
public class OutboxPublisher {
    /** 한 번에 보낼 최대 이벤트 수 */
    public static final int BATCH = 50;
    /** 발행 완료 이벤트 보관 일수 */
    public static final int KEEP_DAYS = 7;
    private static final Logger LOG = LoggerFactory.getLogger(OutboxPublisher.class);
    private final OutboxRepository outbox;
    private final ObjectProvider<OutboxSender> sender;

    public OutboxPublisher(OutboxRepository outbox, ObjectProvider<OutboxSender> sender) { this.outbox = outbox; this.sender = sender; }

    /**
     * 보낼 차례인 이벤트를 보낸다.
     *
     * @param now 기준 시각
     * @return 보낸 수
     */
    public int publishDue(OffsetDateTime now) {
        OutboxSender out = sender.getIfAvailable();
        if (out == null) return 0;
        int published = 0;
        for (OutboxEvent event : outbox.due(now, BATCH)) {
            try {
                out.send(event.messageKey(), event.payload());
            } catch (RuntimeException e) {
                int failures = event.retryCount() + 1;
                boolean failed = failures >= OutboxEvent.MAX_RETRIES;
                /* 예외 메시지에는 접속 정보가 섞일 수 있어 종류만 남긴다 */
                outbox.markFailed(event.id(), e.getClass().getSimpleName(), failures, now.plus(OutboxEvent.backoff(failures)), failed);
                if (failed) LOG.warn("Outbox event {} failed {} times; left as FAILED for operator recovery", event.id(), failures);
                else LOG.warn("Outbox publish failed ({}); retrying event {} later and pausing this batch", e.getClass().getSimpleName(), event.id());
                break;
            }
            outbox.markPublished(event.id(), now);
            published++;
        }
        return published;
    }

    /**
     * 보관 기간이 지난 발행 완료 이벤트를 지운다(FAILED·PENDING은 지우지 않는다).
     *
     * @param now 기준 시각
     * @return 지운 수
     */
    public int cleanUp(OffsetDateTime now) { return outbox.deletePublishedBefore(now.minusDays(KEEP_DAYS)); }
}
