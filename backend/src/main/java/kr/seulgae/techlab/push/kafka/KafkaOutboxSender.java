package kr.seulgae.techlab.push.kafka;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import kr.seulgae.techlab.push.service.OutboxSender;
import org.springframework.kafka.core.KafkaTemplate;

/**
 * Outbox 이벤트를 연구소 요청 토픽으로 보낸다. 브로커가 받았다고 응답할 때까지(최대 10초) 기다리고,
 * 응답이 없거나 실패하면 예외를 던져 Outbox 발행기가 나중에 다시 시도하게 한다.
 *
 * @author 길태형
 * @version 1.0, 알림함과 웹 푸시
 * @see None
 */
public class KafkaOutboxSender implements OutboxSender {
    private static final long TIMEOUT_SECONDS = 10;
    private final KafkaTemplate<String, String> template;
    private final String topic;

    public KafkaOutboxSender(KafkaTemplate<String, String> template, String topic) { this.template = template; this.topic = topic; }

    @Override public void send(String key, String payload) {
        try {
            template.send(topic, key, payload).get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Kafka publish interrupted", e);
        } catch (ExecutionException | TimeoutException | org.apache.kafka.common.KafkaException | org.springframework.kafka.KafkaException e) {
            /* 브로커에 닿지 못하면 send()가 바로 KafkaException을 던지기도 한다(메타데이터 대기 시간 초과): 같은 실패로 다룬다 */
            throw new IllegalStateException("Kafka publish failed", e);
        }
    }
}
