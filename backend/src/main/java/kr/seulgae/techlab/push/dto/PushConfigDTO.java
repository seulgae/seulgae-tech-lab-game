package kr.seulgae.techlab.push.dto;

import kr.seulgae.techlab.push.config.PushSettings;

/**
 * 화면이 기기 등록 버튼을 그릴 때 쓰는 푸시 상태(공개값만).
 *
 * @param kafkaEnabled 서버가 푸시 요청을 만드는지
 * @param fcmAvailable 서버가 FCM으로 보낼 수 있는지
 * @param web Firebase 웹 설정(다섯 값이 모두 있을 때만, 없으면 null)
 * @author 길태형
 * @version 1.0, 알림함과 웹 푸시
 * @see None
 */
public record PushConfigDTO(boolean kafkaEnabled, boolean fcmAvailable, PushSettings.Web web) {}
