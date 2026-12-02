package kr.seulgae.techlab.push.service;

import java.util.UUID;

/**
 * 웹 푸시 기기 등록·해제 기능 명세(구현: PushDeviceServiceImpl).
 *
 * @author 길태형
 * @version 1.0, 알림함과 웹 푸시
 * @see None
 */
public interface PushDeviceService {
    /** 토큰 최대 길이 */
    int TOKEN_MAX = 512;

    /**
     * 이 기기를 지금 로그인한 회원 것으로 등록한다(다른 계정이 쓰던 토큰이면 옮긴다).
     *
     * @param member 회원 ID
     * @param token FCM 등록 토큰
     * @param platform 기기 종류(없거나 모르면 web)
     * @exception org.springframework.web.server.ResponseStatusException 토큰 형식이 잘못되면 400
     */
    void register(UUID member, String token, String platform);

    /**
     * 내 기기를 해제한다(남의 기기·없는 토큰이면 아무것도 하지 않는다).
     *
     * @param member 회원 ID
     * @param token FCM 등록 토큰
     */
    void unregister(UUID member, String token);

    /**
     * 내 활성 기기 수.
     *
     * @param member 회원 ID
     * @return 수
     */
    int activeCount(UUID member);
}
