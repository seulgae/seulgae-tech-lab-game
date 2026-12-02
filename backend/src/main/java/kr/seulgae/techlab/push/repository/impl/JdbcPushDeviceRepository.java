package kr.seulgae.techlab.push.repository.impl;

import java.util.List;
import java.util.UUID;
import kr.seulgae.techlab.push.entity.PushDevice;
import kr.seulgae.techlab.push.repository.PushDeviceRepository;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * PostgreSQL 웹 푸시 기기 저장소(tb_lab_push_device). 토큰 유일 제약으로 한 토큰은 한 회원에게만 속한다.
 *
 * @author 길태형
 * @version 1.0, 알림함과 웹 푸시
 * @see None
 */
@Repository
public class JdbcPushDeviceRepository implements PushDeviceRepository {
    private final JdbcClient jdbc;

    public JdbcPushDeviceRepository(JdbcClient jdbc) { this.jdbc = jdbc; }

    @Override public void register(UUID member, String token, String platform) {
        /* 같은 토큰이 다른 계정 것이었다면 지금 로그인한 계정으로 옮긴다: 이전 계정 알림이 이 기기로 가지 않는다 */
        jdbc.sql("""
            INSERT INTO lab.tb_lab_push_device (id, member_id, token, platform) VALUES (:id, :m, :token, :platform)
            ON CONFLICT (token) DO UPDATE SET member_id = EXCLUDED.member_id, platform = EXCLUDED.platform, enabled = true, last_seen_at = CURRENT_TIMESTAMP
            """).param("id", UUID.randomUUID()).param("m", member).param("token", token).param("platform", platform).update();
    }

    @Override public boolean unregister(UUID member, String token) {
        return jdbc.sql("UPDATE lab.tb_lab_push_device SET enabled = false WHERE token = :token AND member_id = :m AND enabled")
            .param("token", token).param("m", member).update() == 1;
    }

    @Override public List<PushDevice> active(UUID member) {
        return jdbc.sql("SELECT id, member_id, token, platform FROM lab.tb_lab_push_device WHERE member_id = :m AND enabled ORDER BY created_at, id")
            .param("m", member).query((rs, row) -> new PushDevice(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3), rs.getString(4))).list();
    }

    @Override public int activeCount(UUID member) {
        return jdbc.sql("SELECT count(*) FROM lab.tb_lab_push_device WHERE member_id = :m AND enabled").param("m", member).query(Integer.class).single();
    }

    @Override public void disable(UUID deviceId) {
        jdbc.sql("UPDATE lab.tb_lab_push_device SET enabled = false WHERE id = :id").param("id", deviceId).update();
    }
}
