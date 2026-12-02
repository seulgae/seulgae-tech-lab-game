package kr.seulgae.techlab.push.dto;

/**
 * 기기 등록·해제 요청. 토큰은 요청 본문으로만 받는다(URL에 넣지 않는다).
 *
 * @param token FCM 등록 토큰
 * @param platform 기기 종류(android, ios, desktop, web)
 * @author 길태형
 * @version 1.0, 알림함과 웹 푸시
 * @see None
 */
public record PushDeviceRequestDTO(String token, String platform) {
    @Override public String toString() { return "PushDeviceRequestDTO[platform=" + platform + "]"; }
}
