package kr.seulgae.techlab.push.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import kr.seulgae.techlab.notification.entity.NewNotification;
import kr.seulgae.techlab.notification.entity.Notification;
import kr.seulgae.techlab.notification.service.impl.NotificationServiceImpl;
import kr.seulgae.techlab.push.config.PushSettings;
import kr.seulgae.techlab.push.entity.DeliveryStatus;
import kr.seulgae.techlab.push.entity.OutboxEvent;
import kr.seulgae.techlab.push.fcm.PushSendResult.Outcome;
import kr.seulgae.techlab.push.service.OutboxSender;
import kr.seulgae.techlab.push.service.impl.OutboxPublisher;
import kr.seulgae.techlab.push.service.impl.PushDispatchServiceImpl;
import kr.seulgae.techlab.push.support.InMemoryPushStores;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.kafka.annotation.EnableKafka;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.kafka.test.utils.KafkaTestUtils;

/**
 * Outbox 발행 → Kafka(JVM 안 내장 브로커, Docker 불필요) → 소비자 → 기기별 발송을 가짜 FCM으로 끝까지 확인한다.
 * 정상 발행·소비, 재전달 중복 방지, 일시 실패 재시도 후 DLT, 잘못된 이벤트 즉시 DLT, 무효 토큰, 계정 전환, 브로커 장애를 본다.
 * 저장소는 메모리 구현이다(실제 DB 동작은 CI의 NotificationDatabaseTest).
 *
 * @author 길태형
 * @version 1.0, 알림함과 웹 푸시
 * @see None
 */
@SpringBootTest(classes = PushKafkaFlowTest.App.class, properties = {
    "lab.push.kafka.enabled=true",
    "lab.push.kafka.bootstrap-servers=${spring.embedded.kafka.brokers}",
    "lab.push.kafka.security-protocol=PLAINTEXT",
    "lab.push.kafka.retry-initial-interval=PT0.1S"
})
@EmbeddedKafka(partitions = 1, topics = {PushKafkaConfig.TOPIC_REQUESTED, PushKafkaConfig.TOPIC_DLT})
class PushKafkaFlowTest {
    /**
     * 연구소 푸시 Kafka 설정과 메모리 저장소·가짜 FCM만 띄운다.
     *
     * @author 길태형
     * @version 1.0, 알림함과 웹 푸시
     * @see None
     */
    @Configuration
    @EnableKafka
    @Import({PushKafkaConfig.class, PushDispatchServiceImpl.class, OutboxPublisher.class, NotificationServiceImpl.class, PushSettings.class})
    static class App {
        @Bean InMemoryPushStores.Notifications notifications() { return new InMemoryPushStores.Notifications(); }
        @Bean InMemoryPushStores.Outbox outbox() { return new InMemoryPushStores.Outbox(); }
        @Bean InMemoryPushStores.Devices devices() { return new InMemoryPushStores.Devices(); }
        @Bean InMemoryPushStores.Deliveries deliveries() { return new InMemoryPushStores.Deliveries(); }
        @Bean InMemoryPushStores.FakeFcm fcm() { return new InMemoryPushStores.FakeFcm(); }
    }

    @Autowired NotificationServiceImpl inbox;
    @Autowired OutboxPublisher publisher;
    @Autowired OutboxSender sender;
    @Autowired InMemoryPushStores.Notifications notifications;
    @Autowired InMemoryPushStores.Outbox outbox;
    @Autowired InMemoryPushStores.Devices devices;
    @Autowired InMemoryPushStores.Deliveries deliveries;
    @Autowired InMemoryPushStores.FakeFcm fcm;
    @Autowired EmbeddedKafkaBroker broker;

    private static String token(String name) { return name + "-token-" + UUID.randomUUID().toString().replace("-", ""); }

    private Notification notifyAndPublish(UUID member) {
        var n = inbox.notify(new NewNotification(member, Notification.TEST, "테스트", "내용", "/", "K:" + UUID.randomUUID(), Duration.ofHours(1))).orElseThrow();
        publisher.publishDue(OffsetDateTime.now().plusSeconds(1));
        return n;
    }

    private static void await(String what, BooleanSupplier condition) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 20_000;
        while (System.currentTimeMillis() < deadline) {
            if (condition.getAsBoolean()) return;
            Thread.sleep(50);
        }
        throw new AssertionError("timed out waiting for " + what);
    }

    private ConsumerRecord<String, String> deadLetter(String marker) {
        Map<String, Object> props = KafkaTestUtils.consumerProps(broker, "dlt-check-" + UUID.randomUUID(), false);
        props.put("auto.offset.reset", "earliest");
        try (Consumer<String, String> consumer = new DefaultKafkaConsumerFactory<>(props, new StringDeserializer(), new StringDeserializer()).createConsumer()) {
            broker.consumeFromAnEmbeddedTopic(consumer, PushKafkaConfig.TOPIC_DLT);
            long deadline = System.currentTimeMillis() + 20_000;
            while (System.currentTimeMillis() < deadline) {
                for (var record : consumer.poll(Duration.ofMillis(300))) if (record.value().contains(marker)) return record;
            }
        }
        throw new AssertionError("DLT has no message containing " + marker);
    }

    @Test
    void publishesAfterBrokerAckAndDeliversOncePerDeviceEvenWhenRedelivered() throws Exception {
        UUID member = UUID.randomUUID();
        String phone = token("phone");
        devices.register(member, phone, "android");
        var n = notifyAndPublish(member);

        await("delivery", () -> deliveries.of(n.id(), devices.idOf(phone)) == DeliveryStatus.SENT);
        var event = outbox.rows.values().stream().filter(e -> e.aggregateId().equals(n.id())).findFirst().orElseThrow();
        assertThat(event.status()).isEqualTo(OutboxEvent.PUBLISHED);

        /* 같은 이벤트가 다시 와도(Kafka 재전달·Outbox 재발행) 이미 SENT인 기기로는 보내지 않는다 */
        sender.send(member.toString(), event.payload());
        Thread.sleep(1_500);
        assertThat(fcm.count(phone)).isEqualTo(1);
    }

    @Test
    void transientFailureRetriesThreeTimesThenGoesToTheDeadLetterTopic() throws Exception {
        UUID member = UUID.randomUUID();
        String flaky = token("flaky"), fine = token("fine");
        devices.register(member, flaky, "desktop");
        devices.register(member, fine, "android");
        fcm.outcomes.put(flaky, Outcome.RETRYABLE);
        var n = notifyAndPublish(member);

        var dead = deadLetter(n.id().toString());
        assertThat(dead.key()).isEqualTo(member.toString());
        assertThat(fcm.count(flaky)).as("처음 1번 + 재시도 3번").isEqualTo(1 + PushKafkaConfig.MAX_RETRIES);
        assertThat(fcm.count(fine)).as("성공한 기기는 다른 기기의 재시도에 휩쓸리지 않는다").isEqualTo(1);
        assertThat(deliveries.of(n.id(), devices.idOf(flaky))).isEqualTo(DeliveryStatus.RETRYABLE_FAILURE);
    }

    @Test
    void malformedEventGoesStraightToTheDeadLetterTopic() throws Exception {
        String marker = "BROKEN-" + UUID.randomUUID();
        int before = fcm.sent.size();
        sender.send(UUID.randomUUID().toString(), "{\"eventType\":\"" + marker + "\"}");
        assertThat(deadLetter(marker).value()).contains(marker);
        UUID member = UUID.randomUUID();
        String forged = "{\"eventVersion\":1,\"eventId\":\"" + UUID.randomUUID() + "\",\"eventType\":\"NOTIFICATION_PUSH_REQUESTED\",\"notificationId\":\""
            + UUID.randomUUID() + "\",\"memberId\":\"" + member + "\",\"x\":\"KEY-MISMATCH-" + marker + "\"}";
        sender.send(UUID.randomUUID().toString(), forged);
        assertThat(deadLetter("KEY-MISMATCH-" + marker).value()).as("키와 회원이 다르면 즉시 DLT").contains(marker);
        assertThat(fcm.sent.size()).isEqualTo(before);
    }

    @Test
    void invalidTokenDisablesTheDeviceAndAccountSwitchStopsOldDeliveries() throws Exception {
        UUID me = UUID.randomUUID(), friend = UUID.randomUUID();
        String gone = token("gone"), shared = token("shared");
        devices.register(me, gone, "desktop");
        fcm.outcomes.put(gone, Outcome.INVALID_TOKEN);
        var first = notifyAndPublish(me);
        await("invalid token", () -> deliveries.of(first.id(), devices.idOf(gone)) == DeliveryStatus.INVALID_TOKEN);
        assertThat(devices.active(me)).isEmpty();

        devices.register(me, shared, "android");
        var mine = inbox.notify(new NewNotification(me, Notification.TEST, "내 알림", "", "/", "K:" + UUID.randomUUID(), Duration.ofHours(1))).orElseThrow();
        devices.register(friend, shared, "android");
        publisher.publishDue(OffsetDateTime.now().plusSeconds(1));
        var friends = notifyAndPublish(friend);
        await("friend delivery", () -> deliveries.of(friends.id(), devices.idOf(shared)) == DeliveryStatus.SENT);
        assertThat(fcm.sent).doesNotContain(shared + "|" + mine.id());
    }

    @Test
    void brokerOutageKeepsTheEventPendingWithARetryTime() {
        var down = new PushKafkaConfig("127.0.0.1:1", "PLAINTEXT", "", "", "").stlabPushKafkaTemplate();
        var deadSender = new KafkaOutboxSender(down, PushKafkaConfig.TOPIC_REQUESTED);
        assertThatThrownBy(() -> deadSender.send("k", "{}")).isInstanceOf(IllegalStateException.class);

        var store = new InMemoryPushStores.Outbox();
        var event = new OutboxEvent(UUID.randomUUID(), UUID.randomUUID(), "NOTIFICATION_PUSH_REQUESTED", UUID.randomUUID().toString(), "{}",
            OutboxEvent.PENDING, 0, OffsetDateTime.now().minusSeconds(1));
        store.insert(event);
        var beans = new StaticListableBeanFactory();
        beans.addBean("sender", deadSender);
        var now = OffsetDateTime.now();
        assertThat(new OutboxPublisher(store, beans.getBeanProvider(OutboxSender.class)).publishDue(now)).isZero();
        assertThat(store.rows.get(event.id()).status()).isEqualTo(OutboxEvent.PENDING);
        assertThat(store.rows.get(event.id()).nextRetryAt()).isEqualTo(now.plusSeconds(30));
        down.destroy();
    }
}
