package kr.seulgae.techlab.push.kafka;

import java.time.OffsetDateTime;
import java.time.ZoneId;
import kr.seulgae.techlab.push.service.impl.OutboxPublisher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * 5초마다 보낼 차례인 Outbox 이벤트를 발행하고, 1시간마다 오래된 발행 완료 이벤트를 지운다.
 * Kafka가 켜졌을 때만 만들어진다. 서버가 다시 켜지면 쌓인 이벤트부터 보낸다.
 *
 * @author 길태형
 * @version 1.0, 알림함과 웹 푸시
 * @see None
 */
public class OutboxPublishScheduler {
    private static final Logger LOG = LoggerFactory.getLogger(OutboxPublishScheduler.class);
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private final OutboxPublisher publisher;

    public OutboxPublishScheduler(OutboxPublisher publisher) { this.publisher = publisher; }

    /** 보낼 차례인 이벤트를 보낸다. */
    @Scheduled(initialDelayString = "${lab.push.outbox.initial-delay:PT10S}", fixedDelayString = "${lab.push.outbox.interval:PT5S}")
    public void publish() {
        try { publisher.publishDue(OffsetDateTime.now(SEOUL)); }
        catch (RuntimeException e) { LOG.warn("Outbox publish cycle failed: {}", e.getClass().getSimpleName()); }
    }

    /** 보관 기간이 지난 발행 완료 이벤트를 지운다. */
    @Scheduled(initialDelayString = "PT1M", fixedDelayString = "PT1H")
    public void cleanUp() {
        try { publisher.cleanUp(OffsetDateTime.now(SEOUL)); }
        catch (RuntimeException e) { LOG.warn("Outbox clean-up failed: {}", e.getClass().getSimpleName()); }
    }
}
