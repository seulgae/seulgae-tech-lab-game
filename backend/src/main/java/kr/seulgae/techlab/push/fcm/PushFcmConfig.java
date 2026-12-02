package kr.seulgae.techlab.push.fcm;

import com.google.auth.oauth2.GoogleCredentials;
import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import kr.seulgae.techlab.push.fcm.PushSendResult.Outcome;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * FCM 발송기 설정. lab.push.fcm.credentials-file(서비스 계정 JSON, 운영은 Docker secret)이 읽을 수 있는 파일이면 FCM을 쓰고,
 * 비어 있거나 없으면 아무것도 보내지 않는 발송기를 쓴다(Firebase 설정 없이도 알림함은 정상 동작). 파일 내용은 로그에 남기지 않는다.
 *
 * @author 길태형
 * @version 1.0, 알림함과 웹 푸시
 * @see None
 */
@Configuration
public class PushFcmConfig {
    private static final Logger LOG = LoggerFactory.getLogger(PushFcmConfig.class);
    private static final String APP_NAME = "stlab-push";

    /**
     * 푸시 발송기(테스트가 가짜 발송기를 등록하면 그것을 쓴다).
     *
     * @param credentialsFile 서비스 계정 JSON 경로(비어 있으면 FCM 끔)
     * @return FCM 발송기 또는 보내지 않는 발송기
     */
    @Bean
    @ConditionalOnMissingBean(PushSender.class)
    public PushSender pushSender(@Value("${lab.push.fcm.credentials-file:}") String credentialsFile) {
        Path file = credentialsFile == null || credentialsFile.isBlank() ? null : Path.of(credentialsFile);
        if (file == null || !Files.isReadable(file) || size(file) == 0) {
            LOG.info("FCM credentials are not configured; web push sending is disabled");
            return new DisabledPushSender();
        }
        try (InputStream in = Files.newInputStream(file)) {
            FirebaseOptions options = FirebaseOptions.builder().setCredentials(GoogleCredentials.fromStream(in)).build();
            FirebaseApp app = FirebaseApp.getApps().stream().filter(a -> a.getName().equals(APP_NAME)).findFirst()
                .orElseGet(() -> FirebaseApp.initializeApp(options, APP_NAME));
            LOG.info("FCM web push sending is enabled");
            return new FcmPushSender(app);
        } catch (IOException e) {
            throw new UncheckedIOException("FCM credentials file could not be read", e);
        }
    }

    private static long size(Path file) {
        try { return Files.size(file); } catch (IOException e) { return 0; }
    }

    /**
     * Firebase 설정이 없을 때: 보내지 않는다.
     *
     * @author 길태형
     * @version 1.0, 알림함과 웹 푸시
     * @see None
     */
    static final class DisabledPushSender implements PushSender {
        @Override public boolean available() { return false; }

        @Override public PushSendResult send(String token, PushMessage message) { return PushSendResult.failed(Outcome.PERMANENT, "FCM_DISABLED"); }
    }
}
