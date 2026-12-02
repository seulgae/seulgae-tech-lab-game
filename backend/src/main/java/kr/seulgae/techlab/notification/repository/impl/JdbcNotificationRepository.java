package kr.seulgae.techlab.notification.repository.impl;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import kr.seulgae.techlab.notification.entity.Notification;
import kr.seulgae.techlab.notification.repository.NotificationRepository;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * PostgreSQL 알림 저장소(tb_lab_notification, tb_lab_notification_setting).
 * 중복 방지는 (member_id, dedup_key) 유일 제약과 ON CONFLICT DO NOTHING으로 한다: 동시에 두 번 불러도 한 행만 생긴다.
 *
 * @author 길태형
 * @version 1.0, 알림함과 웹 푸시
 * @see None
 */
@Repository
public class JdbcNotificationRepository implements NotificationRepository {
    private static final String COLUMNS = "id, member_id, type, title, body, link_path, dedup_key, push_expires_at, read_at, created_at";
    private final JdbcClient jdbc;

    public JdbcNotificationRepository(JdbcClient jdbc) { this.jdbc = jdbc; }

    @Override public Optional<Notification> insertIfAbsent(Notification n) {
        return jdbc.sql("INSERT INTO lab.tb_lab_notification (id, member_id, type, title, body, link_path, dedup_key, push_expires_at) "
                + "VALUES (:id, :m, :type, :title, :body, :link, :dedup, :expires) ON CONFLICT (member_id, dedup_key) DO NOTHING RETURNING " + COLUMNS)
            .param("id", n.id()).param("m", n.memberId()).param("type", n.type()).param("title", n.title()).param("body", n.body())
            .param("link", n.linkPath()).param("dedup", n.dedupKey()).param("expires", n.pushExpiresAt())
            .query((rs, row) -> map(rs)).optional();
    }

    @Override public Optional<Notification> find(UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM lab.tb_lab_notification WHERE id = :id").param("id", id).query((rs, row) -> map(rs)).optional();
    }

    @Override public List<Notification> recent(UUID member, int limit) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM lab.tb_lab_notification WHERE member_id = :m ORDER BY created_at DESC, id DESC LIMIT :limit")
            .param("m", member).param("limit", limit).query((rs, row) -> map(rs)).list();
    }

    @Override public int unreadCount(UUID member) {
        return jdbc.sql("SELECT count(*) FROM lab.tb_lab_notification WHERE member_id = :m AND read_at IS NULL")
            .param("m", member).query(Integer.class).single();
    }

    @Override public boolean markRead(UUID member, UUID id) {
        return jdbc.sql("UPDATE lab.tb_lab_notification SET read_at = COALESCE(read_at, CURRENT_TIMESTAMP) WHERE id = :id AND member_id = :m")
            .param("id", id).param("m", member).update() == 1;
    }

    @Override public int markAllRead(UUID member) {
        return jdbc.sql("UPDATE lab.tb_lab_notification SET read_at = CURRENT_TIMESTAMP WHERE member_id = :m AND read_at IS NULL")
            .param("m", member).update();
    }

    @Override public boolean pushEnabled(UUID member) {
        return jdbc.sql("SELECT push_enabled FROM lab.tb_lab_notification_setting WHERE member_id = :m")
            .param("m", member).query(Boolean.class).optional().orElse(true);
    }

    @Override public void setPushEnabled(UUID member, boolean enabled) {
        jdbc.sql("""
            INSERT INTO lab.tb_lab_notification_setting (member_id, push_enabled) VALUES (:m, :enabled)
            ON CONFLICT (member_id) DO UPDATE SET push_enabled = EXCLUDED.push_enabled, updated_at = CURRENT_TIMESTAMP
            """).param("m", member).param("enabled", enabled).update();
    }

    private static Notification map(ResultSet rs) throws SQLException {
        return new Notification(rs.getObject("id", UUID.class), rs.getObject("member_id", UUID.class), rs.getString("type"), rs.getString("title"),
            rs.getString("body"), rs.getString("link_path"), rs.getString("dedup_key"), rs.getObject("push_expires_at", OffsetDateTime.class),
            rs.getObject("read_at", OffsetDateTime.class), rs.getObject("created_at", OffsetDateTime.class));
    }
}
