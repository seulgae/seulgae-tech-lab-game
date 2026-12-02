package kr.seulgae.techlab.push.repository;

import java.util.List;
import java.util.UUID;
import kr.seulgae.techlab.push.entity.PushDevice;

/**
 * 웹 푸시 기기 저장소 명세(구현: JdbcPushDeviceRepository).
 *
 * @author 길태형
 * @version 1.0, 알림함과 웹 푸시
 * @see None
 */
public interface PushDeviceRepository {
    /**
     * 기기를 이 회원 것으로 등록한다. 같은 토큰이 다른 회원 것이었으면 이 회원으로 옮긴다(같은 브라우저의 계정 전환).
     *
     * @param member 회원 ID
     * @param token FCM 등록 토큰
     * @param platform 기기 종류
     */
    void register(UUID member, String token, String platform);

    /**
     * 내 기기를 해제한다(남의 기기면 아무것도 하지 않는다).
     *
     * @param member 회원 ID
     * @param token FCM 등록 토큰
     * @return 해제했으면 true
     */
    boolean unregister(UUID member, String token);

    /**
     * 회원의 활성 기기(등록 순).
     *
     * @param member 회원 ID
     * @return 기기
     */
    List<PushDevice> active(UUID member);

    /**
     * 회원의 활성 기기 수.
     *
     * @param member 회원 ID
     * @return 수
     */
    int activeCount(UUID member);

    /**
     * 무효 토큰이 된 기기를 비활성화한다.
     *
     * @param deviceId 기기 ID
     */
    void disable(UUID deviceId);
}
