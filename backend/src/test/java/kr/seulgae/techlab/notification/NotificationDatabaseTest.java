package kr.seulgae.techlab.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import kr.seulgae.techlab.auth.repository.impl.JdbcLevelRequestRepository;
import kr.seulgae.techlab.auth.service.impl.LevelServiceImpl;
import kr.seulgae.techlab.notification.repository.impl.JdbcNotificationRepository;
import kr.seulgae.techlab.notification.service.impl.NotificationServiceImpl;
import kr.seulgae.techlab.push.config.PushSettings;
import kr.seulgae.techlab.push.entity.DeliveryStatus;
import kr.seulgae.techlab.push.entity.OutboxEvent;
import kr.seulgae.techlab.push.repository.impl.JdbcOutboxRepository;
import kr.seulgae.techlab.push.repository.impl.JdbcPushDeliveryRepository;
import kr.seulgae.techlab.push.repository.impl.JdbcPushDeviceRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * CI 일회용 PostgreSQL(V26)에서 알림·Outbox를 확인한다.
 * 등급 결과 확정 성공·롤백·반복 요청, 회원별 중복 방지 키와 (알림, 기기) 유일 제약, 다른 회원 범위, Kafka OFF, 기기 계정 전환.
 * 개발·운영 인증정보를 읽지 않고 고정된 CI DB의 테스트 회원만 만들고 지운다.
 *
 * @author 길태형
 * @version 1.0, 알림함과 웹 푸시
 * @see None
 */
@EnabledIfEnvironmentVariable(named = "RECRUITMENT_TEST_DB", matches = "true")
class NotificationDatabaseTest {
    private final DriverManagerDataSource ds = new DriverManagerDataSource("jdbc:postgresql://127.0.0.1:5432/research_ci?currentSchema=lab", "test_app", "ci-app-only");
    private final JdbcClient jdbc = JdbcClient.create(ds);
    private final TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
    private final JdbcNotificationRepository notifications = new JdbcNotificationRepository(jdbc);
    private final JdbcOutboxRepository outbox = new JdbcOutboxRepository(jdbc);
    private final UUID applicant = member("알림신청자"), stranger = member("알림타인"), admin = member("알림관리자");

    private UUID member(String nickname) {
        UUID id = UUID.randomUUID();
        jdbc.sql("INSERT INTO lab.tb_lab_member (id, kakao_id, nickname) VALUES (:id, :k, :n)")
            .param("id", id).param("k", -Math.abs(id.getMostSignificantBits())).param("n", nickname).update();
        return id;
    }

    @AfterEach
    void cleanUp() {
        jdbc.sql("DELETE FROM lab.tb_lab_outbox_event WHERE message_key IN (:a, :b)").param("a", applicant.toString()).param("b", stranger.toString()).update();
        jdbc.sql("DELETE FROM lab.tb_lab_member WHERE id IN (:a, :b, :c)").param("a", applicant).param("b", stranger).param("c", admin).update();
    }

    private LevelServiceImpl levels(boolean kafka, OutboxFailure failure) {
        var outboxStore = failure == null ? outbox : new JdbcOutboxRepository(jdbc) {
            @Override public void insert(OutboxEvent event) { super.insert(event); throw new IllegalStateException("outbox write failed"); }
        };
        return new LevelServiceImpl(new JdbcLevelRequestRepository(jdbc), new NotificationServiceImpl(notifications, outboxStore, PushSettings.of(kafka)));
    }

    /** 롤백 시험용 표시 */
    private enum OutboxFailure { AFTER_INSERT }

    private int count(String sql) { return jdbc.sql(sql).param("m", applicant).query(Integer.class).single(); }

    @Test
    void decisionNotificationAndOutboxCommitTogetherOnce() {
        var service = levels(true, null);
        var request = tx.execute(status -> service.apply(applicant, 3, "CI 등급 알림 확인"));
        tx.executeWithoutResult(status -> service.decide(admin, request.id(), true));
        assertThat(count("SELECT count(*) FROM lab.tb_lab_notification WHERE member_id = :m AND dedup_key LIKE 'LEVEL_DECISION:%'")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM lab.tb_lab_outbox_event WHERE message_key = CAST(:m AS text) AND status = 'PENDING'")).isEqualTo(1);
        assertThat(jdbc.sql("SELECT payload ->> 'notificationId' FROM lab.tb_lab_outbox_event WHERE message_key = :k").param("k", applicant.toString()).query(String.class).single())
            .isEqualTo(notifications.recent(applicant, 1).get(0).id().toString());

        assertThatThrownBy(() -> tx.executeWithoutResult(status -> service.decide(admin, request.id(), true))).hasMessageContaining("409");
        assertThat(count("SELECT count(*) FROM lab.tb_lab_notification WHERE member_id = :m")).as("반복 승인 요청은 알림을 새로 만들지 않는다").isEqualTo(1);
        assertThat(count("SELECT count(*) FROM lab.tb_lab_outbox_event WHERE message_key = CAST(:m AS text)")).isEqualTo(1);
    }

    @Test
    void failureAfterNotificationRollsBackDecisionNotificationAndOutbox() {
        var request = tx.execute(status -> levels(true, null).apply(applicant, 2, "롤백 확인"));
        var failing = levels(true, OutboxFailure.AFTER_INSERT);
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> failing.decide(admin, request.id(), true))).hasMessageContaining("outbox write failed");
        assertThat(jdbc.sql("SELECT status FROM lab.tb_lab_level_request WHERE id = :id").param("id", request.id()).query(String.class).single()).isEqualTo("PENDING");
        assertThat(jdbc.sql("SELECT level FROM lab.tb_lab_member WHERE id = :m").param("m", applicant).query(Integer.class).single()).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM lab.tb_lab_notification WHERE member_id = :m")).isZero();
        assertThat(count("SELECT count(*) FROM lab.tb_lab_outbox_event WHERE message_key = CAST(:m AS text)")).isZero();
        tx.executeWithoutResult(status -> levels(true, null).decide(admin, request.id(), false));
        assertThat(count("SELECT count(*) FROM lab.tb_lab_notification WHERE member_id = :m")).as("롤백 뒤 정상 처리는 알림을 만든다").isEqualTo(1);
    }

    @Test
    void kafkaOffStoresTheNotificationWithoutOutbox() {
        var service = levels(false, null);
        var request = tx.execute(status -> service.apply(applicant, 3, "Kafka OFF"));
        tx.executeWithoutResult(status -> service.decide(admin, request.id(), false));
        assertThat(count("SELECT count(*) FROM lab.tb_lab_notification WHERE member_id = :m")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM lab.tb_lab_outbox_event WHERE message_key = CAST(:m AS text)")).isZero();
    }

    @Test
    void constraintsScopeAndDeviceTransfer() {
        var inbox = new NotificationServiceImpl(notifications, outbox, PushSettings.of(false));
        var mine = inbox.sendTest(applicant);
        assertThat(notifications.markRead(stranger, mine.id())).as("남의 알림은 읽음 처리되지 않는다").isFalse();
        assertThat(notifications.recent(stranger, 10)).isEmpty();
        assertThat(notifications.markRead(applicant, mine.id())).isTrue();
        assertThatThrownBy(() -> jdbc.sql("INSERT INTO lab.tb_lab_notification (id, member_id, type, title, dedup_key, push_expires_at) SELECT :id, member_id, type, title, dedup_key, push_expires_at FROM lab.tb_lab_notification WHERE id = :old")
            .param("id", UUID.randomUUID()).param("old", mine.id()).update()).as("회원별 중복 방지 키 유일 제약").hasMessageContaining("ux_lab_notification_dedup");
        assertThatThrownBy(() -> jdbc.sql("UPDATE lab.tb_lab_notification SET link_path = '//evil.example' WHERE id = :id").param("id", mine.id()).update())
            .as("외부로 나가는 링크 금지").isNotNull();

        var devices = new JdbcPushDeviceRepository(jdbc);
        var deliveries = new JdbcPushDeliveryRepository(jdbc);
        String token = "ci-token-" + UUID.randomUUID().toString().replace("-", "");
        devices.register(applicant, token, "android");
        UUID deviceId = devices.active(applicant).get(0).id();
        deliveries.record(mine.id(), deviceId, DeliveryStatus.SENT, null);
        deliveries.record(mine.id(), deviceId, DeliveryStatus.RETRYABLE_FAILURE, "LATE");
        assertThat(deliveries.statuses(mine.id())).containsEntry(deviceId, DeliveryStatus.SENT);
        assertThat(jdbc.sql("SELECT count(*) FROM lab.tb_lab_push_delivery WHERE notification_id = :n").param("n", mine.id()).query(Integer.class).single()).isEqualTo(1);

        devices.register(stranger, token, "android");
        assertThat(devices.active(applicant)).as("같은 브라우저 계정 전환: 이전 계정에서 빠진다").isEmpty();
        assertThat(devices.active(stranger)).extracting(d -> d.id()).containsExactly(deviceId);
        assertThat(devices.unregister(applicant, token)).isFalse();
        assertThat(devices.unregister(stranger, token)).isTrue();
    }
}
