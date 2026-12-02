package kr.seulgae.techlab.push.kafka;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import kr.seulgae.techlab.push.service.OutboxSender;
import kr.seulgae.techlab.push.service.PushDispatchService;
import kr.seulgae.techlab.push.service.impl.OutboxPublisher;
import org.apache.kafka.clients.CommonClientConfigs;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.config.SaslConfigs;
import org.apache.kafka.common.config.SslConfigs;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.ContainerProperties;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.ExponentialBackOffWithMaxRetries;

/**
 * 웹 푸시 Kafka 설정. lab.push.kafka.enabled=true일 때만 만들어진다(기본 OFF).
 * <ul>
 *   <li>연구소 전용 토픽·그룹·계정만 쓴다: 요청 {@value #TOPIC_REQUESTED}, DLT {@value #TOPIC_DLT}, 그룹 {@value #GROUP_ID}.
 *       다른 서비스(오디세이 등)의 토픽·그룹·계정은 쓰지 않는다.</li>
 *   <li>공용 Kafka는 SASL_SSL + SCRAM-SHA-512. 비밀번호는 Docker secret(lab.push.kafka.password), CA는 PEM 파일로 받는다.</li>
 *   <li>발행: Outbox 발행기 → {@link KafkaOutboxSender}(키 = 회원 UUID, acks=all, 멱등 프로듀서).</li>
 *   <li>소비: {@link PushRequestedConsumer}. 일시 오류는 1·2·4초 간격으로 {@value #MAX_RETRIES}번 재시도 후 DLT,
 *       형식 오류({@link InvalidPushEventException})는 재시도 없이 바로 DLT.</li>
 * </ul>
 * 자동 설정(spring.kafka.*)과 섞이지 않도록 이 설정의 팩토리·템플릿·리스너 팩토리를 따로 만든다.
 *
 * @author 길태형
 * @version 1.0, 알림함과 웹 푸시
 * @see None
 */
@Configuration
@ConditionalOnProperty(name = "lab.push.kafka.enabled", havingValue = "true")
public class PushKafkaConfig {
    /** 푸시 요청 토픽 */
    public static final String TOPIC_REQUESTED = "stlab.notification.push.requested";
    /** 처리하지 못한 메시지를 모으는 토픽 */
    public static final String TOPIC_DLT = "stlab.notification.push.dlt";
    /** 소비자 그룹 */
    public static final String GROUP_ID = "stlab-push";
    /** 리스너 컨테이너 팩토리 빈 이름 */
    public static final String LISTENER_FACTORY = "stlabPushListenerFactory";
    /** 소비자 재시도 횟수(처음 시도 제외) */
    public static final int MAX_RETRIES = 3;

    private final Map<String, Object> client;

    public PushKafkaConfig(@Value("${lab.push.kafka.bootstrap-servers:kafka:29092}") String bootstrapServers,
                           @Value("${lab.push.kafka.security-protocol:SASL_SSL}") String securityProtocol,
                           @Value("${lab.push.kafka.username:}") String username,
                           @Value("${lab.push.kafka.password:}") String password,
                           @Value("${lab.push.kafka.ca-file:/run/secrets/stlab-kafka-ca.crt}") String caFile) {
        this.client = clientProperties(bootstrapServers, securityProtocol, username, password, caFile);
    }

    /**
     * 프로듀서·소비자 공통 접속 설정.
     *
     * @param bootstrapServers 브로커 주소
     * @param securityProtocol SASL_SSL(운영) 또는 PLAINTEXT(내장 테스트 브로커)
     * @param username SCRAM 계정
     * @param password SCRAM 비밀번호(로그에 남기지 않는다)
     * @param caFile 브로커 CA(PEM)
     * @return 설정
     */
    static Map<String, Object> clientProperties(String bootstrapServers, String securityProtocol, String username, String password, String caFile) {
        Map<String, Object> props = new HashMap<>();
        props.put(CommonClientConfigs.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        props.put(CommonClientConfigs.SECURITY_PROTOCOL_CONFIG, securityProtocol);
        if (securityProtocol.startsWith("SASL")) {
            props.put(SaslConfigs.SASL_MECHANISM, "SCRAM-SHA-512");
            props.put(SaslConfigs.SASL_JAAS_CONFIG, "org.apache.kafka.common.security.scram.ScramLoginModule required username=\""
                + jaas(username) + "\" password=\"" + jaas(password) + "\";");
        }
        if (securityProtocol.endsWith("SSL")) {
            props.put(SslConfigs.SSL_TRUSTSTORE_TYPE_CONFIG, "PEM");
            props.put(SslConfigs.SSL_TRUSTSTORE_LOCATION_CONFIG, caFile);
            props.put(SslConfigs.SSL_ENDPOINT_IDENTIFICATION_ALGORITHM_CONFIG, "https");
        }
        return props;
    }

    private static String jaas(String value) { return value == null ? "" : value.strip().replace("\\", "\\\\").replace("\"", "\\\""); }

    /**
     * 연구소 푸시 전용 Kafka 템플릿(멱등 프로듀서, acks=all, 브로커 장애 때 오래 막히지 않게 짧은 시간 제한).
     *
     * @return 템플릿
     */
    @Bean
    public KafkaTemplate<String, String> stlabPushKafkaTemplate() {
        Map<String, Object> props = new HashMap<>(client);
        props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        props.put(ProducerConfig.ACKS_CONFIG, "all");
        props.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true);
        props.put(ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG, 5000);
        props.put(ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG, 10000);
        props.put(ProducerConfig.MAX_BLOCK_MS_CONFIG, 5000);
        props.put(ProducerConfig.CLIENT_ID_CONFIG, "stlab-push-producer");
        return new KafkaTemplate<>(new DefaultKafkaProducerFactory<>(props));
    }

    /**
     * Outbox 이벤트를 요청 토픽으로 보내는 구현.
     *
     * @param stlabPushKafkaTemplate 템플릿
     * @return 발행기
     */
    @Bean
    public OutboxSender kafkaOutboxSender(KafkaTemplate<String, String> stlabPushKafkaTemplate) {
        return new KafkaOutboxSender(stlabPushKafkaTemplate, TOPIC_REQUESTED);
    }

    /**
     * 소비자 오류 처리: 제한된 재시도 + DLT. DLT 키는 원래 메시지 키(회원 UUID)를 그대로 쓴다.
     *
     * @param stlabPushKafkaTemplate DLT로 보낼 때 쓰는 템플릿
     * @param initialInterval 첫 재시도 간격(기본 1초, 테스트에서 줄인다)
     * @return 오류 처리기
     */
    @Bean
    public DefaultErrorHandler stlabPushErrorHandler(KafkaTemplate<String, String> stlabPushKafkaTemplate,
                                                     @Value("${lab.push.kafka.retry-initial-interval:PT1S}") Duration initialInterval) {
        var recoverer = new DeadLetterPublishingRecoverer(stlabPushKafkaTemplate, (record, ex) -> new TopicPartition(TOPIC_DLT, -1));
        var backOff = new ExponentialBackOffWithMaxRetries(MAX_RETRIES);
        backOff.setInitialInterval(initialInterval.toMillis());
        backOff.setMultiplier(2.0);
        backOff.setMaxInterval(initialInterval.toMillis() * 4);
        var handler = new DefaultErrorHandler(recoverer, backOff);
        handler.addNotRetryableExceptions(InvalidPushEventException.class);
        return handler;
    }

    /**
     * 연구소 푸시 전용 리스너 컨테이너 팩토리(메시지마다 오프셋 커밋).
     *
     * @param stlabPushErrorHandler 오류 처리기
     * @return 팩토리
     */
    @Bean(name = LISTENER_FACTORY)
    public ConcurrentKafkaListenerContainerFactory<String, String> stlabPushListenerFactory(DefaultErrorHandler stlabPushErrorHandler) {
        Map<String, Object> props = new HashMap<>(client);
        props.put(ConsumerConfig.GROUP_ID_CONFIG, GROUP_ID);
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        props.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false);
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        props.put(ConsumerConfig.MAX_POLL_RECORDS_CONFIG, 10);
        props.put(ConsumerConfig.CLIENT_ID_CONFIG, "stlab-push-consumer");
        var factory = new ConcurrentKafkaListenerContainerFactory<String, String>();
        factory.setConsumerFactory(new DefaultKafkaConsumerFactory<>(props));
        factory.setCommonErrorHandler(stlabPushErrorHandler);
        factory.getContainerProperties().setAckMode(ContainerProperties.AckMode.RECORD);
        return factory;
    }

    /**
     * 푸시 요청 소비자.
     *
     * @param dispatch 기기별 발송
     * @return 소비자
     */
    @Bean
    public PushRequestedConsumer pushRequestedConsumer(PushDispatchService dispatch) { return new PushRequestedConsumer(dispatch); }

    /**
     * Outbox 발행 주기 작업.
     *
     * @param publisher 발행기
     * @return 주기 작업
     */
    @Bean
    public OutboxPublishScheduler outboxPublishScheduler(OutboxPublisher publisher) { return new OutboxPublishScheduler(publisher); }
}
