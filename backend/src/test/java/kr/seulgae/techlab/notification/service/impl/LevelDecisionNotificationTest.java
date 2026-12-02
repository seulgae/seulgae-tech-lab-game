package kr.seulgae.techlab.notification.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import kr.seulgae.techlab.auth.repository.impl.InMemoryLevelRequestRepository;
import kr.seulgae.techlab.auth.service.impl.LevelServiceImpl;
import kr.seulgae.techlab.notification.entity.Notification;
import kr.seulgae.techlab.push.config.PushSettings;
import kr.seulgae.techlab.push.entity.OutboxEvent;
import kr.seulgae.techlab.push.support.InMemoryPushStores;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/**
 * 등급 결과 알림: 처음 확정될 때만 알림을 만들고(신청 ID가 중복 방지 키), Kafka가 켜졌을 때만 Outbox를 만든다.
 * 알림함 조회·읽음은 본인 범위로만 동작한다. (트랜잭션 롤백은 CI DB 테스트 NotificationDatabaseTest에서 본다)
 *
 * @author 길태형
 * @version 1.0, 알림함과 웹 푸시
 * @see None
 */
class LevelDecisionNotificationTest {
    private final InMemoryLevelRequestRepository levels = new InMemoryLevelRequestRepository();
    private final InMemoryPushStores.Notifications notifications = new InMemoryPushStores.Notifications();
    private final InMemoryPushStores.Outbox outbox = new InMemoryPushStores.Outbox();
    private final UUID me = UUID.randomUUID(), other = UUID.randomUUID(), boss = UUID.randomUUID();

    private LevelServiceImpl service(boolean kafka) {
        return new LevelServiceImpl(levels, new NotificationServiceImpl(notifications, outbox, PushSettings.of(kafka)));
    }

    @Test
    void firstDecisionCreatesOneNotificationAndOutboxEventWithOnlyIdentifiers() throws Exception {
        var service = service(true);
        var request = service.apply(me, 3, "관리자실을 돕고 싶어요");
        service.decide(boss, request.id(), true);

        assertThat(notifications.rows.values()).singleElement().satisfies(n -> {
            assertThat(n.memberId()).isEqualTo(me);
            assertThat(n.type()).isEqualTo(Notification.LEVEL_DECISION);
            assertThat(n.title()).contains("승인");
            assertThat(n.linkPath()).isEqualTo("/?open=level");
            assertThat(n.dedupKey()).isEqualTo("LEVEL_DECISION:" + request.id());
        });
        var event = outbox.rows.values().iterator().next();
        assertThat(outbox.rows).hasSize(1);
        assertThat(event.messageKey()).isEqualTo(me.toString());
        assertThat(event.status()).isEqualTo(OutboxEvent.PENDING);
        var json = JsonMapper.builder().build().readTree(event.payload());
        assertThat(json.propertyNames()).containsExactlyInAnyOrder("eventVersion", "eventId", "eventType", "notificationId", "memberId");
        assertThat(json.get("eventId").asString()).isEqualTo(event.id().toString());
        assertThat(event.payload()).doesNotContain("승인").doesNotContain("관리자실");
    }

    @Test
    void repeatedDecisionIsRefusedAndCreatesNothingNew() {
        var service = service(true);
        var request = service.apply(me, 2, "게시판을 돕고 싶어요");
        service.decide(boss, request.id(), false);
        assertThatThrownBy(() -> service.decide(boss, request.id(), true)).hasMessageContaining("409");
        assertThatThrownBy(() -> service.decide(boss, request.id(), false)).hasMessageContaining("409");
        assertThat(notifications.rows).hasSize(1);
        assertThat(notifications.rows.values().iterator().next().title()).contains("반려");
        assertThat(outbox.rows).hasSize(1);
    }

    @Test
    void kafkaOffKeepsTheInboxWorkingWithoutOutbox() {
        var service = service(false);
        var request = service.apply(me, 3, "알림함만 확인");
        service.decide(boss, request.id(), true);
        assertThat(notifications.rows).hasSize(1);
        assertThat(outbox.rows).isEmpty();
    }

    @Test
    void inboxIsScopedToTheMember() {
        var inbox = new NotificationServiceImpl(notifications, outbox, PushSettings.of(false));
        var mine = inbox.sendTest(me);
        inbox.sendTest(other);
        assertThat(inbox.page(me).items()).extracting(v -> v.id()).containsExactly(mine.id());
        assertThat(inbox.page(me).unreadCount()).isEqualTo(1);
        assertThatThrownBy(() -> inbox.markRead(other, mine.id())).as("남의 알림은 읽음 처리할 수 없다").hasMessageContaining("404");
        assertThat(inbox.unreadCount(me)).isEqualTo(1);
        inbox.markRead(me, mine.id());
        assertThat(inbox.unreadCount(me)).isZero();
        assertThat(inbox.unreadCount(other)).isEqualTo(1);
        assertThat(inbox.markAllRead(other)).isEqualTo(1);
    }

    @Test
    void unsafeLinksBecomeTheHomePath() {
        assertThat(NotificationServiceImpl.safeLink("https://evil.example")).isEqualTo("/");
        assertThat(NotificationServiceImpl.safeLink("//evil.example")).isEqualTo("/");
        assertThat(NotificationServiceImpl.safeLink("/\\evil")).isEqualTo("/");
        assertThat(NotificationServiceImpl.safeLink("/?open=level")).isEqualTo("/?open=level");
    }
}
