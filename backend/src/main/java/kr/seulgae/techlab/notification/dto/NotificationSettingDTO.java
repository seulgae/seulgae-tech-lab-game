package kr.seulgae.techlab.notification.dto;

/**
 * 알림 설정.
 *
 * @param pushEnabled 웹 푸시를 받을지(false면 알림함에만 쌓인다)
 * @author 길태형
 * @version 1.0, 알림함과 웹 푸시
 * @see None
 */
public record NotificationSettingDTO(Boolean pushEnabled) {}
