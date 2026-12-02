package kr.seulgae.techlab.push.repository.impl;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import kr.seulgae.techlab.push.entity.OutboxEvent;
import kr.seulgae.techlab.push.repository.OutboxRepository;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * PostgreSQL Outbox 저장소(tb_lab_outbox_event).
 *
 * @author 길태형
 * @version 1.0, 알림함과 웹 푸시
 * @see None
 */
@Repository
public class JdbcOutboxRepository implements OutboxRepository {
    private final JdbcClient jdbc;

    public JdbcOutboxRepository(JdbcClient jdbc) { this.jdbc = jdbc; }

    @Override public void insert(OutboxEvent e) {
        jdbc.sql("INSERT INTO lab.tb_lab_outbox_event (id, aggregate_id, event_type, message_key, payload) VALUES (:id, :aggregate, :type, :key, CAST(:payload AS jsonb))")
            .param("id", e.id()).param("aggregate", e.aggregateId()).param("type", e.eventType()).param("key", e.messageKey()).param("payload", e.payload()).update();
    }

    @Override public List<OutboxEvent> due(OffsetDateTime now, int limit) {
        return jdbc.sql("""
            SELECT id, aggregate_id, event_type, message_key, payload::text, status, retry_count, next_retry_at
            FROM lab.tb_lab_outbox_event WHERE status = 'PENDING' AND next_retry_at <= :now ORDER BY next_retry_at, created_at LIMIT :limit
            """).param("now", now).param("limit", limit)
            .query((rs, row) -> new OutboxEvent(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3), rs.getString(4),
                rs.getString(5), rs.getString(6), rs.getInt(7), rs.getObject(8, OffsetDateTime.class))).list();
    }

    @Override public void markPublished(UUID id, OffsetDateTime now) {
        jdbc.sql("UPDATE lab.tb_lab_outbox_event SET status = 'PUBLISHED', published_at = :now, last_error = NULL WHERE id = :id AND status = 'PENDING'")
            .param("id", id).param("now", now).update();
    }

    @Override public void markFailed(UUID id, String error, int retryCount, OffsetDateTime nextRetryAt, boolean failed) {
        jdbc.sql("UPDATE lab.tb_lab_outbox_event SET status = :status, retry_count = :count, next_retry_at = :next, last_error = :error WHERE id = :id AND status = 'PENDING'")
            .param("status", failed ? OutboxEvent.FAILED : OutboxEvent.PENDING).param("count", retryCount).param("next", nextRetryAt)
            .param("error", error == null ? null : error.substring(0, Math.min(200, error.length()))).param("id", id).update();
    }

    @Override public int deletePublishedBefore(OffsetDateTime cutoff) {
        return jdbc.sql("DELETE FROM lab.tb_lab_outbox_event WHERE status = 'PUBLISHED' AND published_at < :cutoff").param("cutoff", cutoff).update();
    }
}
