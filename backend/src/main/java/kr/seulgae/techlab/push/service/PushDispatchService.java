package kr.seulgae.techlab.push.service;

import java.util.UUID;

/**
 * 알림 하나를 회원의 활성 기기들로 보내는 기능 명세(구현: PushDispatchServiceImpl). Kafka 소비자가 부른다.
 *
 * @author 길태형
 * @version 1.0, 알림함과 웹 푸시
 * @see None
 */
public interface PushDispatchService {
    /**
     * 처리 결과.
     *
     * @author 길태형
     * @version 1.0, 알림함과 웹 푸시
     * @see None
     */
    enum Outcome {
        /** 모든 기기 결과가 정해짐(성공·무효·영구 실패) */
        COMPLETED,
        /** 보낼 필요가 없음(알림 없음·유효기간 지남·수신 끔·FCM 꺼짐·기기 없음) */
        SKIPPED,
        /** 일시 실패한 기기가 있음: 소비자가 재시도한다(이미 결과가 정해진 기기는 다시 보내지 않는다) */
        RETRY
    }

    /**
     * 보낸다. 보낼 때마다 지금의 수신 설정·활성 기기·유효기간을 다시 확인한다.
     *
     * @param notificationId 알림 ID
     * @param memberId 이벤트에 적힌 회원 ID(알림의 회원과 다르면 잘못된 이벤트)
     * @return 처리 결과
     * @exception IllegalArgumentException 이벤트의 회원과 알림의 회원이 다를 때
     */
    Outcome dispatch(UUID notificationId, UUID memberId);
}
