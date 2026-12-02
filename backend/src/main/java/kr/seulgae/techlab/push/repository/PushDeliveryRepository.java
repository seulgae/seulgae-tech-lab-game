package kr.seulgae.techlab.push.repository;

import java.util.Map;
import java.util.UUID;
import kr.seulgae.techlab.push.entity.DeliveryStatus;

/**
 * 기기별 발송 결과 저장소 명세(구현: JdbcPushDeliveryRepository).
 *
 * @author 길태형
 * @version 1.0, 알림함과 웹 푸시
 * @see None
 */
public interface PushDeliveryRepository {
    /**
     * 이 알림의 기기별 결과.
     *
     * @param notificationId 알림 ID
     * @return 기기 ID → 결과
     */
    Map<UUID, DeliveryStatus> statuses(UUID notificationId);

    /**
     * 기기 한 대의 결과를 기록한다(처음이면 넣고, 있으면 시도 횟수를 늘린다). 바로 커밋된다.
     *
     * @param notificationId 알림 ID
     * @param deviceId 기기 ID
     * @param status 결과
     * @param errorCode 오류 코드(성공이면 null)
     */
    void record(UUID notificationId, UUID deviceId, DeliveryStatus status, String errorCode);
}
