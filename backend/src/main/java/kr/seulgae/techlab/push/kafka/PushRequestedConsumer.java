package kr.seulgae.techlab.push.kafka;

import kr.seulgae.techlab.push.dto.PushRequestedEventDTO;
import kr.seulgae.techlab.push.service.PushDispatchService;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * 웹 푸시 요청 소비자. 메시지를 검사하고 기기별 발송 서비스에 넘긴다.
 * Kafka는 최소 한 번 전달하므로 같은 메시지가 다시 올 수 있다: 발송 서비스가 기기별 결과로 이미 정해진 기기를 건너뛴다.
 * 처리가 예외 없이 끝나야 오프셋이 커밋된다.
 *
 * @author 길태형
 * @version 1.0, 알림함과 웹 푸시
 * @see None
 */
public class PushRequestedConsumer {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final PushDispatchService dispatch;

    public PushRequestedConsumer(PushDispatchService dispatch) { this.dispatch = dispatch; }

    /**
     * 푸시 요청 하나를 처리한다.
     *
     * @param record Kafka 메시지(키 = 회원 UUID, 값 = 이벤트 JSON)
     * @exception InvalidPushEventException 형식이 잘못됐을 때(재시도 없이 DLT)
     * @exception PushRetryException 일시 실패한 기기가 있을 때(재시도 후 DLT)
     */
    @KafkaListener(topics = PushKafkaConfig.TOPIC_REQUESTED, groupId = PushKafkaConfig.GROUP_ID, containerFactory = PushKafkaConfig.LISTENER_FACTORY)
    public void onMessage(ConsumerRecord<String, String> record) {
        PushRequestedEventDTO event;
        try {
            event = JSON.readValue(record.value(), PushRequestedEventDTO.class);
        } catch (JacksonException | IllegalArgumentException e) {
            throw new InvalidPushEventException("Push request is not valid JSON");
        }
        if (event == null || !event.valid()) throw new InvalidPushEventException("Unsupported push request format");
        if (record.key() != null && !record.key().equals(event.memberId().toString())) throw new InvalidPushEventException("Message key does not match member");
        PushDispatchService.Outcome outcome;
        try {
            outcome = dispatch.dispatch(event.notificationId(), event.memberId());
        } catch (IllegalArgumentException e) {
            throw new InvalidPushEventException("Event member does not own notification");
        }
        if (outcome == PushDispatchService.Outcome.RETRY) throw new PushRetryException(event.notificationId());
    }
}
