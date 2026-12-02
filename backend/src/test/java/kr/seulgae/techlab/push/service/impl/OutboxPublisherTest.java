package kr.seulgae.techlab.push.service.impl;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import kr.seulgae.techlab.push.entity.OutboxEvent;
import kr.seulgae.techlab.push.service.OutboxSender;
import kr.seulgae.techlab.push.support.InMemoryPushStores;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

/**
 * Outbox 발행기: 브로커 응답 성공 뒤에만 PUBLISHED, 장애면 재시도 시각을 기록하고 이번 배치를 멈춘다. 한도에 닿으면 FAILED. Kafka가 없으면 아무것도 안 한다.
 *
 * @author 길태형
 * @version 1.0, 알림함과 웹 푸시
 * @see None
 */
class OutboxPublisherTest {
    private final InMemoryPushStores.Outbox outbox = new InMemoryPushStores.Outbox();
    private final OffsetDateTime now = OffsetDateTime.parse("2026-12-02T10:00:00+09:00");

    private OutboxPublisher publisher(OutboxSender sender) {
        var beans = new StaticListableBeanFactory();
        if (sender != null) beans.addBean("sender", sender);
        return new OutboxPublisher(outbox, beans.getBeanProvider(OutboxSender.class));
    }

    private OutboxEvent pending(int retries) {
        var e = new OutboxEvent(UUID.randomUUID(), UUID.randomUUID(), "NOTIFICATION_PUSH_REQUESTED", UUID.randomUUID().toString(), "{}", OutboxEvent.PENDING, retries, now.minusSeconds(1));
        outbox.insert(e);
        return e;
    }

    @Test
    void publishesInOrderAndMarksOnlyAcknowledgedEvents() {
        var first = pending(0);
        var second = pending(0);
        List<String> keys = new ArrayList<>();
        assertThat(publisher((key, payload) -> keys.add(key)).publishDue(now)).isEqualTo(2);
        assertThat(keys).containsExactly(first.messageKey(), second.messageKey());
        assertThat(outbox.withStatus(OutboxEvent.PUBLISHED)).hasSize(2);
    }

    @Test
    void brokerOutageRecordsRetryTimeAndStopsTheBatch() {
        var first = pending(0);
        var second = pending(0);
        int[] calls = {0};
        int published = publisher((key, payload) -> { calls[0]++; throw new IllegalStateException("broker down at secret-host"); }).publishDue(now);
        assertThat(published).isZero();
        assertThat(calls[0]).as("첫 실패에서 배치를 멈춘다").isEqualTo(1);
        var failed = outbox.rows.get(first.id());
        assertThat(failed.status()).isEqualTo(OutboxEvent.PENDING);
        assertThat(failed.retryCount()).isEqualTo(1);
        assertThat(failed.nextRetryAt()).isEqualTo(now.plusSeconds(30));
        assertThat(outbox.errors.get(first.id())).isEqualTo("IllegalStateException").doesNotContain("secret-host");
        assertThat(outbox.rows.get(second.id()).retryCount()).isZero();
        assertThat(publisher((key, payload) -> {}).publishDue(now)).as("재시도 시각 전이라 두 번째만 보낸다").isEqualTo(1);
    }

    @Test
    void reachingTheRetryLimitLeavesTheEventFailed() {
        var last = pending(OutboxEvent.MAX_RETRIES - 1);
        publisher((key, payload) -> { throw new IllegalStateException(); }).publishDue(now);
        assertThat(outbox.rows.get(last.id()).status()).isEqualTo(OutboxEvent.FAILED);
        assertThat(OutboxEvent.backoff(1)).hasSeconds(30);
        assertThat(OutboxEvent.backoff(20)).hasHours(1);
    }

    @Test
    void withoutKafkaNothingIsPublished() {
        pending(0);
        assertThat(publisher(null).publishDue(now)).isZero();
        assertThat(outbox.withStatus(OutboxEvent.PENDING)).hasSize(1);
    }
}
