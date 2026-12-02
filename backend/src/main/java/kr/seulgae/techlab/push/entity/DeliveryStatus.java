package kr.seulgae.techlab.push.entity;

/**
 * 기기 한 대로 보낸 결과(tb_lab_push_delivery.status).
 *
 * @author 길태형
 * @version 1.0, 알림함과 웹 푸시
 * @see None
 */
public enum DeliveryStatus {
    /** FCM이 받음(기기에 표시됐다는 뜻은 아님) */
    SENT,
    /** 무효 토큰: 기기를 비활성화하고 다시 보내지 않는다 */
    INVALID_TOKEN,
    /** 영구 실패(잘못된 메시지·인증 설정 등): 다시 보내지 않는다 */
    PERMANENT_FAILURE,
    /** 일시 실패(네트워크·FCM 장애·요청 제한): 재시도에서 이 기기만 다시 보낸다 */
    RETRYABLE_FAILURE;

    /** @return 재시도에서 건너뛸 결과인지(성공·무효·영구 실패) */
    public boolean settled() { return this != RETRYABLE_FAILURE; }
}
