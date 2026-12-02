package kr.seulgae.techlab.push.service;

/**
 * Outbox 이벤트를 브로커로 보내는 쪽(구현: KafkaOutboxSender). Kafka가 꺼져 있으면 빈이 없다.
 *
 * @author 길태형
 * @version 1.0, 알림함과 웹 푸시
 * @see None
 */
public interface OutboxSender {
    /**
     * 보내고 브로커가 받았다고 응답할 때까지 기다린다.
     *
     * @param key 메시지 키(회원 UUID)
     * @param payload 이벤트 JSON
     * @exception RuntimeException 응답이 없거나 실패했을 때(Outbox가 나중에 다시 시도한다)
     */
    void send(String key, String payload);
}
