package kr.seulgae.techlab.push.fcm;

/**
 * 기기 한 대로 보낸 결과. SENT는 FCM이 메시지를 받았다는 뜻이며 기기에 표시됐다는 뜻은 아니다.
 *
 * @param outcome 결과 종류
 * @param errorCode 오류 코드(실패일 때)
 * @author 길태형
 * @version 1.0, 알림함과 웹 푸시
 * @see None
 */
public record PushSendResult(Outcome outcome, String errorCode) {
    /**
     * 결과 종류.
     *
     * @author 길태형
     * @version 1.0, 알림함과 웹 푸시
     * @see None
     */
    public enum Outcome {
        /** FCM이 받음 */
        SENT,
        /** 토큰이 무효(브라우저 데이터 삭제·권한 해제 등): 기기 비활성화, 재시도 안 함 */
        INVALID_TOKEN,
        /** 일시 장애(네트워크·FCM 장애·요청 제한): 재시도 */
        RETRYABLE,
        /** 영구 오류(잘못된 메시지·인증 설정): 재시도 안 함 */
        PERMANENT
    }

    /** @return 성공 결과 */
    public static PushSendResult sent() { return new PushSendResult(Outcome.SENT, null); }

    /**
     * 실패 결과.
     *
     * @param outcome 실패 종류
     * @param errorCode 오류 코드
     * @return 결과
     */
    public static PushSendResult failed(Outcome outcome, String errorCode) { return new PushSendResult(outcome, errorCode); }
}
