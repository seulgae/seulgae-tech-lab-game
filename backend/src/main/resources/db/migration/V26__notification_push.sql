/*
 * 앱 안 알림함과 웹 푸시(확장 단계): 알림, 알림 설정, 푸시 기기, Transactional Outbox, 기기별 발송 결과.
 * 알림을 만드는 트랜잭션에서 Outbox 행을 함께 쓰고, 발행기가 Kafka로 보낸 뒤 소비자가 FCM으로 기기에 보낸다.
 * 이 릴리스(25..26)의 앱은 이 테이블을 쓰지 않는다. 다음 사용 릴리스(26..26)가 쓴다.
 */

/* ---------- 알림(앱 안 알림함의 원본, 푸시도 이 행을 기준으로 보낸다) ---------- */
CREATE TABLE lab.tb_lab_notification (
    id uuid PRIMARY KEY,
    member_id uuid NOT NULL REFERENCES lab.tb_lab_member (id) ON DELETE CASCADE,
    type varchar(30) NOT NULL CHECK (type IN ('LEVEL_DECISION', 'TEST')),
    title varchar(100) NOT NULL CHECK (char_length(btrim(title)) BETWEEN 1 AND 100),
    body varchar(300) NOT NULL DEFAULT '',
    link_path varchar(200) NOT NULL DEFAULT '/' CHECK (link_path LIKE '/%' AND link_path NOT LIKE '//%' AND position('\' IN link_path) = 0),
    dedup_key varchar(120) NOT NULL,
    push_expires_at timestamptz NOT NULL,
    read_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ux_lab_notification_dedup UNIQUE (member_id, dedup_key)
);
CREATE INDEX ix_lab_notification_member_created ON lab.tb_lab_notification (member_id, created_at DESC);
COMMENT ON TABLE lab.tb_lab_notification IS '알림: 앱 안 알림함(벨)의 원본. 웹 푸시도 이 행을 다시 읽어 보낸다';
COMMENT ON COLUMN lab.tb_lab_notification.id IS '알림 ID(UUID)';
COMMENT ON COLUMN lab.tb_lab_notification.member_id IS '받는 회원 ID';
COMMENT ON COLUMN lab.tb_lab_notification.type IS '종류(LEVEL_DECISION 등급 신청 결과, TEST 테스트 알림)';
COMMENT ON COLUMN lab.tb_lab_notification.title IS '제목';
COMMENT ON COLUMN lab.tb_lab_notification.body IS '내용';
COMMENT ON COLUMN lab.tb_lab_notification.link_path IS '눌렀을 때 열 같은 출처 경로(/로 시작, //·역슬래시 금지)';
COMMENT ON COLUMN lab.tb_lab_notification.dedup_key IS '회원별 중복 방지 키(예: LEVEL_DECISION:<신청 ID>). 같은 키의 알림은 하나만 만든다';
COMMENT ON COLUMN lab.tb_lab_notification.push_expires_at IS '이 시각이 지나면 푸시하지 않는다(알림함에는 남는다)';
COMMENT ON COLUMN lab.tb_lab_notification.read_at IS '읽은 시각(안 읽었으면 NULL)';
COMMENT ON COLUMN lab.tb_lab_notification.created_at IS '만든 시각';

/* ---------- 회원별 알림 설정(행이 없으면 기본값: 푸시 켬) ---------- */
CREATE TABLE lab.tb_lab_notification_setting (
    member_id uuid PRIMARY KEY REFERENCES lab.tb_lab_member (id) ON DELETE CASCADE,
    push_enabled boolean NOT NULL DEFAULT true,
    updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP
);
COMMENT ON TABLE lab.tb_lab_notification_setting IS '회원별 알림 설정(행이 없으면 푸시 받음)';
COMMENT ON COLUMN lab.tb_lab_notification_setting.member_id IS '회원 ID';
COMMENT ON COLUMN lab.tb_lab_notification_setting.push_enabled IS '웹 푸시를 받을지(false면 알림함에만 쌓인다)';
COMMENT ON COLUMN lab.tb_lab_notification_setting.updated_at IS '마지막 변경 시각';

/* ---------- 푸시 기기(FCM 등록 토큰, 토큰 하나는 한 회원에게만 속한다) ---------- */
CREATE TABLE lab.tb_lab_push_device (
    id uuid PRIMARY KEY,
    member_id uuid NOT NULL REFERENCES lab.tb_lab_member (id) ON DELETE CASCADE,
    token varchar(512) NOT NULL,
    platform varchar(20) NOT NULL DEFAULT 'web' CHECK (platform IN ('android', 'ios', 'desktop', 'web')),
    enabled boolean NOT NULL DEFAULT true,
    last_seen_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ux_lab_push_device_token UNIQUE (token)
);
CREATE INDEX ix_lab_push_device_member ON lab.tb_lab_push_device (member_id) WHERE enabled;
COMMENT ON TABLE lab.tb_lab_push_device IS '웹 푸시 기기(FCM 등록 토큰). 다른 계정이 같은 브라우저로 등록하면 그 계정으로 옮겨진다';
COMMENT ON COLUMN lab.tb_lab_push_device.id IS '기기 ID(UUID)';
COMMENT ON COLUMN lab.tb_lab_push_device.member_id IS '이 기기로 알림을 받는 회원 ID';
COMMENT ON COLUMN lab.tb_lab_push_device.token IS 'FCM 등록 토큰(비밀에 가깝게 다룬다: URL·로그에 남기지 않음)';
COMMENT ON COLUMN lab.tb_lab_push_device.platform IS '기기 종류(android, ios, desktop, web)';
COMMENT ON COLUMN lab.tb_lab_push_device.enabled IS 'false: 사용자가 해제했거나 FCM이 무효 토큰이라고 알려 준 기기';
COMMENT ON COLUMN lab.tb_lab_push_device.last_seen_at IS '마지막 등록·갱신 시각';
COMMENT ON COLUMN lab.tb_lab_push_device.created_at IS '처음 등록한 시각';

/* ---------- Transactional Outbox(알림과 같은 트랜잭션에서 쓰고, 발행기가 브로커 응답 뒤 PUBLISHED로 바꾼다) ---------- */
CREATE TABLE lab.tb_lab_outbox_event (
    id uuid PRIMARY KEY,
    aggregate_id uuid NOT NULL,
    event_type varchar(50) NOT NULL,
    message_key varchar(64) NOT NULL,
    payload jsonb NOT NULL,
    status varchar(20) NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'PUBLISHED', 'FAILED')),
    retry_count integer NOT NULL DEFAULT 0 CHECK (retry_count >= 0),
    next_retry_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    last_error varchar(200),
    published_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX ix_lab_outbox_due ON lab.tb_lab_outbox_event (next_retry_at) WHERE status = 'PENDING';
COMMENT ON TABLE lab.tb_lab_outbox_event IS 'Transactional Outbox: Kafka로 보낼 이벤트. 브로커가 받았다고 응답한 뒤에만 PUBLISHED';
COMMENT ON COLUMN lab.tb_lab_outbox_event.id IS '이벤트 ID(UUID, Kafka 메시지의 eventId와 같다)';
COMMENT ON COLUMN lab.tb_lab_outbox_event.aggregate_id IS '알림 ID';
COMMENT ON COLUMN lab.tb_lab_outbox_event.event_type IS '이벤트 종류(NOTIFICATION_PUSH_REQUESTED)';
COMMENT ON COLUMN lab.tb_lab_outbox_event.message_key IS 'Kafka 메시지 키(회원 UUID, 같은 회원 이벤트 순서 유지)';
COMMENT ON COLUMN lab.tb_lab_outbox_event.payload IS '보낼 이벤트 JSON(버전·이벤트 ID·알림 ID·회원 ID만, 토큰·제목·내용 없음)';
COMMENT ON COLUMN lab.tb_lab_outbox_event.status IS 'PENDING 보낼 차례 대기, PUBLISHED 브로커가 받음, FAILED 자동 재시도 한도 초과(운영자가 PENDING으로 되돌려 재시도)';
COMMENT ON COLUMN lab.tb_lab_outbox_event.retry_count IS '발행 실패 횟수';
COMMENT ON COLUMN lab.tb_lab_outbox_event.next_retry_at IS '다음 발행 시도 시각';
COMMENT ON COLUMN lab.tb_lab_outbox_event.last_error IS '마지막 실패 종류(예외 클래스 이름만, 접속 정보 없음)';
COMMENT ON COLUMN lab.tb_lab_outbox_event.published_at IS '브로커가 받은 시각';
COMMENT ON COLUMN lab.tb_lab_outbox_event.created_at IS '만든 시각';

/* ---------- 기기별 발송 결과(같은 알림을 같은 기기에 다시 보내지 않기 위한 기록) ---------- */
CREATE TABLE lab.tb_lab_push_delivery (
    notification_id uuid NOT NULL REFERENCES lab.tb_lab_notification (id) ON DELETE CASCADE,
    device_id uuid NOT NULL REFERENCES lab.tb_lab_push_device (id) ON DELETE CASCADE,
    status varchar(20) NOT NULL CHECK (status IN ('SENT', 'INVALID_TOKEN', 'PERMANENT_FAILURE', 'RETRYABLE_FAILURE')),
    error_code varchar(60),
    attempts integer NOT NULL DEFAULT 1 CHECK (attempts >= 1),
    updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_lab_push_delivery PRIMARY KEY (notification_id, device_id)
);
COMMENT ON TABLE lab.tb_lab_push_delivery IS '알림 × 기기 발송 결과. SENT는 FCM이 받았다는 뜻(기기 표시와 다름). SENT·INVALID_TOKEN·PERMANENT_FAILURE 기기는 재시도에서 건너뛴다';
COMMENT ON COLUMN lab.tb_lab_push_delivery.notification_id IS '알림 ID';
COMMENT ON COLUMN lab.tb_lab_push_delivery.device_id IS '기기 ID';
COMMENT ON COLUMN lab.tb_lab_push_delivery.status IS 'SENT FCM 수락, INVALID_TOKEN 무효 토큰(기기 비활성), PERMANENT_FAILURE 영구 실패, RETRYABLE_FAILURE 일시 실패(재시도 대상)';
COMMENT ON COLUMN lab.tb_lab_push_delivery.error_code IS 'FCM 오류 코드(실패일 때)';
COMMENT ON COLUMN lab.tb_lab_push_delivery.attempts IS '이 기기로 보낸 횟수';
COMMENT ON COLUMN lab.tb_lab_push_delivery.updated_at IS '마지막 시도 시각';
