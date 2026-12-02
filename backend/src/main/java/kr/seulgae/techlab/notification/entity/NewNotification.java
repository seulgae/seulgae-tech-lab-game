package kr.seulgae.techlab.notification.entity;

import java.time.Duration;
import java.util.UUID;

/**
 * 만들 알림. 같은 회원·같은 중복 방지 키의 알림은 하나만 만들어진다.
 *
 * @param memberId 받는 회원 ID
 * @param type 종류
 * @param title 제목(1~100자)
 * @param body 내용(300자 이하)
 * @param linkPath 같은 출처 경로(/로 시작)
 * @param dedupKey 중복 방지 키
 * @param pushTtl 푸시 유효 시간(지나면 알림함에만 남는다)
 * @author 길태형
 * @version 1.0, 알림함과 웹 푸시
 * @see None
 */
public record NewNotification(UUID memberId, String type, String title, String body, String linkPath, String dedupKey, Duration pushTtl) {}
