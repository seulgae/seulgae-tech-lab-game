package kr.seulgae.techlab.push.fcm;

import com.google.firebase.messaging.MessagingErrorCode;
import kr.seulgae.techlab.push.fcm.PushSendResult.Outcome;

/**
 * FCM 오류 코드를 "다시 보낼지" 기준으로 나눈다.
 * <ul>
 *   <li>UNREGISTERED, SENDER_ID_MISMATCH: 무효 토큰(기기 비활성화)</li>
 *   <li>UNAVAILABLE, INTERNAL, QUOTA_EXCEEDED, 코드 없음(네트워크 오류): 일시 실패(재시도)</li>
 *   <li>그 밖(INVALID_ARGUMENT, THIRD_PARTY_AUTH_ERROR 등): 영구 실패(재시도해도 같은 결과)</li>
 * </ul>
 *
 * @author 길태형
 * @version 1.0, 알림함과 웹 푸시
 * @see None
 */
public final class FcmErrorClassifier {
    private FcmErrorClassifier() {}

    /**
     * 오류 코드를 분류한다.
     *
     * @param code FCM 오류 코드(없으면 null)
     * @return 결과 종류
     */
    public static Outcome classify(MessagingErrorCode code) {
        if (code == null) return Outcome.RETRYABLE;
        return switch (code) {
            case UNREGISTERED, SENDER_ID_MISMATCH -> Outcome.INVALID_TOKEN;
            case UNAVAILABLE, INTERNAL, QUOTA_EXCEEDED -> Outcome.RETRYABLE;
            default -> Outcome.PERMANENT;
        };
    }
}
