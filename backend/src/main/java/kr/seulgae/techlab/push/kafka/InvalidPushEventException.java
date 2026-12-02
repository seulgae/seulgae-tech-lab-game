package kr.seulgae.techlab.push.kafka;

/**
 * 처리할 수 없는 푸시 요청 메시지(형식·버전·식별자 오류). 재시도하지 않고 바로 DLT로 보낸다.
 * 메시지에는 토큰·내용을 넣지 않는다.
 *
 * @author 길태형
 * @version 1.0, 알림함과 웹 푸시
 * @see None
 */
public class InvalidPushEventException extends RuntimeException {
    /** @param reason 이유(식별자만) */
    public InvalidPushEventException(String reason) { super(reason); }
}
