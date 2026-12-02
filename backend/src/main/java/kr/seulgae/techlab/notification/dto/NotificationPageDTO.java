package kr.seulgae.techlab.notification.dto;

import java.util.List;

/**
 * 알림함 목록과 안 읽은 수.
 *
 * @param items 최근 알림(최신순)
 * @param unreadCount 안 읽은 알림 수
 * @author 길태형
 * @version 1.0, 알림함과 웹 푸시
 * @see None
 */
public record NotificationPageDTO(List<NotificationViewDTO> items, int unreadCount) {}
