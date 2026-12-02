package kr.seulgae.techlab.push.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 웹 푸시 설정. 기본은 모두 꺼져 있다.
 * <ul>
 *   <li>lab.push.kafka.enabled(LAB_PUSH_KAFKA_ENABLED): true일 때만 Outbox 행을 만들고 Kafka 발행기·소비자를 켠다.
 *       false면 알림함(벨)은 그대로 동작하고 Outbox는 새로 만들지 않는다(나중에 켜도 지난 알림이 한꺼번에 가지 않는다).</li>
 *   <li>lab.push.web.*: 기기 등록에 쓰는 Firebase 웹 설정(공개값). 개발·운영이 서로 다른 Firebase 프로젝트를 쓴다.</li>
 * </ul>
 *
 * @author 길태형
 * @version 1.0, 알림함과 웹 푸시
 * @see None
 */
@Component
public class PushSettings {
    /**
     * 기기 등록용 Firebase 웹 설정(공개값).
     *
     * @param apiKey 웹 API 키
     * @param projectId 프로젝트 ID
     * @param messagingSenderId 발신자 ID
     * @param appId 웹 앱 ID
     * @param vapidKey 웹 푸시 인증서 공개키
     * @author 길태형
     * @version 1.0, 알림함과 웹 푸시
     * @see None
     */
    public record Web(String apiKey, String projectId, String messagingSenderId, String appId, String vapidKey) {
        /** @return 다섯 값이 모두 있으면 true */
        public boolean complete() {
            return !blank(apiKey) && !blank(projectId) && !blank(messagingSenderId) && !blank(appId) && !blank(vapidKey);
        }

        private static boolean blank(String value) { return value == null || value.isBlank(); }
    }

    private final boolean kafkaEnabled;
    private final Web web;

    public PushSettings(@Value("${lab.push.kafka.enabled:false}") boolean kafkaEnabled,
                        @Value("${lab.push.web.api-key:}") String apiKey,
                        @Value("${lab.push.web.project-id:}") String projectId,
                        @Value("${lab.push.web.messaging-sender-id:}") String messagingSenderId,
                        @Value("${lab.push.web.app-id:}") String appId,
                        @Value("${lab.push.web.vapid-key:}") String vapidKey) {
        this.kafkaEnabled = kafkaEnabled;
        this.web = new Web(apiKey, projectId, messagingSenderId, appId, vapidKey);
    }

    /**
     * 테스트용: Kafka만 켜고 끈다.
     *
     * @param kafkaEnabled Kafka 사용 여부
     * @return 설정
     */
    public static PushSettings of(boolean kafkaEnabled) { return new PushSettings(kafkaEnabled, "", "", "", "", ""); }

    /** @return Outbox를 만들고 Kafka로 보낼지 */
    public boolean kafkaEnabled() { return kafkaEnabled; }

    /** @return Firebase 웹 설정 */
    public Web web() { return web; }
}
