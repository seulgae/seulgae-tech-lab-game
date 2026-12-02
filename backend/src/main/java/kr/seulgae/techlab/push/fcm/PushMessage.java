package kr.seulgae.techlab.push.fcm;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * 기기로 보낼 푸시 내용.
 *
 * @param notificationId 알림 ID(서비스 워커가 같은 알림을 한 칸에만 표시하는 tag로 쓴다)
 * @param title 제목
 * @param body 내용
 * @param link 눌렀을 때 열 같은 출처 경로
 * @param sentAt 알림을 만든 시각
 * @author 길태형
 * @version 1.0, 알림함과 웹 푸시
 * @see None
 */
public record PushMessage(UUID notificationId, String title, String body, String link, OffsetDateTime sentAt) {}
