package kr.seulgae.techlab.push.fcm;

/**
 * 기기 한 대로 푸시를 보내는 발송기(구현: FcmPushSender, 설정이 없으면 보내지 않는 발송기, 테스트는 가짜 발송기).
 *
 * @author 길태형
 * @version 1.0, 알림함과 웹 푸시
 * @see None
 */
public interface PushSender {
    /** @return 실제로 보낼 수 있는지(Firebase 인증 정보가 있는지) */
    boolean available();

    /**
     * 보낸다. 예외를 던지지 않고 결과 종류로 알려 준다.
     *
     * @param token FCM 등록 토큰(로그에 남기지 않는다)
     * @param message 내용
     * @return 결과
     */
    PushSendResult send(String token, PushMessage message);
}
