package kr.seulgae.techlab.push.repository.impl;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import kr.seulgae.techlab.push.entity.DeliveryStatus;
import kr.seulgae.techlab.push.repository.PushDeliveryRepository;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * PostgreSQL 기기별 발송 결과 저장소(tb_lab_push_delivery). (알림, 기기) 기본키로 한 쌍에 한 행만 있다.
 * 이미 SENT인 행은 다른 결과로 덮지 않는다(늦게 도착한 재시도가 성공 기록을 지우지 않게).
 *
 * @author 길태형
 * @version 1.0, 알림함과 웹 푸시
 * @see None
 */
@Repository
public class JdbcPushDeliveryRepository implements PushDeliveryRepository {
    private final JdbcClient jdbc;

    public JdbcPushDeliveryRepository(JdbcClient jdbc) { this.jdbc = jdbc; }

    @Override public Map<UUID, DeliveryStatus> statuses(UUID notificationId) {
        Map<UUID, DeliveryStatus> result = new HashMap<>();
        jdbc.sql("SELECT device_id, status FROM lab.tb_lab_push_delivery WHERE notification_id = :n").param("n", notificationId)
            .query((rs, row) -> result.put(rs.getObject(1, UUID.class), DeliveryStatus.valueOf(rs.getString(2)))).list();
        return result;
    }

    @Override public void record(UUID notificationId, UUID deviceId, DeliveryStatus status, String errorCode) {
        jdbc.sql("""
            INSERT INTO lab.tb_lab_push_delivery (notification_id, device_id, status, error_code) VALUES (:n, :d, :status, :error)
            ON CONFLICT (notification_id, device_id) DO UPDATE SET status = EXCLUDED.status, error_code = EXCLUDED.error_code,
                attempts = lab.tb_lab_push_delivery.attempts + 1, updated_at = CURRENT_TIMESTAMP
            WHERE lab.tb_lab_push_delivery.status <> 'SENT'
            """).param("n", notificationId).param("d", deviceId).param("status", status.name())
            .param("error", errorCode == null ? null : errorCode.substring(0, Math.min(60, errorCode.length()))).update();
    }
}
