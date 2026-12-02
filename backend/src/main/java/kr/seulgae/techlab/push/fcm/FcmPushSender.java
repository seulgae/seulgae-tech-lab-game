package kr.seulgae.techlab.push.fcm;

import com.google.firebase.FirebaseApp;
import com.google.firebase.messaging.FirebaseMessaging;
import com.google.firebase.messaging.FirebaseMessagingException;
import com.google.firebase.messaging.Message;
import com.google.firebase.messaging.WebpushConfig;
import java.util.Map;
import kr.seulgae.techlab.push.fcm.PushSendResult.Outcome;

/**
 * FCM 발송(Firebase Admin SDK). 기기 한 대씩 data 메시지로만 보낸다:
 * 표시는 서비스 워커(sw.js) 한 곳에서만 해서, 앱이 열려 있든 닫혀 있든 같은 알림이 두 번 뜨지 않는다.
 *
 * @author 길태형
 * @version 1.0, 알림함과 웹 푸시
 * @see None
 */
public class FcmPushSender implements PushSender {
    /** 기기가 꺼져 있을 때 FCM이 보관하는 시간(초) */
    private static final String TTL_SECONDS = "21600";
    private final FirebaseMessaging messaging;

    public FcmPushSender(FirebaseApp app) { this.messaging = FirebaseMessaging.getInstance(app); }

    @Override public boolean available() { return true; }

    @Override public PushSendResult send(String token, PushMessage m) {
        Message message = Message.builder()
            .setToken(token)
            .putAllData(Map.of("notificationId", m.notificationId().toString(), "title", m.title(), "body", m.body(),
                "link", m.link(), "sentAt", m.sentAt().toString()))
            .setWebpushConfig(WebpushConfig.builder().putHeader("TTL", TTL_SECONDS).putHeader("Urgency", "high").build())
            .build();
        try {
            messaging.send(message);
            return PushSendResult.sent();
        } catch (FirebaseMessagingException e) {
            var code = e.getMessagingErrorCode();
            return PushSendResult.failed(FcmErrorClassifier.classify(code), code == null ? String.valueOf(e.getErrorCode()) : code.name());
        } catch (RuntimeException e) {
            return PushSendResult.failed(Outcome.RETRYABLE, e.getClass().getSimpleName());
        }
    }
}
