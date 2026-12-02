package kr.seulgae.techlab.push.entity;

import java.util.UUID;

/**
 * 웹 푸시 기기(tb_lab_push_device). 토큰은 URL·로그에 남기지 않는다(toString에서도 가린다).
 *
 * @param id 기기 ID
 * @param memberId 이 기기로 받는 회원 ID
 * @param token FCM 등록 토큰
 * @param platform 기기 종류
 * @author 길태형
 * @version 1.0, 알림함과 웹 푸시
 * @see None
 */
public record PushDevice(UUID id, UUID memberId, String token, String platform) {
    @Override public String toString() { return "PushDevice[id=" + id + ", memberId=" + memberId + ", platform=" + platform + "]"; }
}
