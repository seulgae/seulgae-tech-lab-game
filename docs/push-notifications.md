# 알림함과 웹 푸시 (Outbox → Kafka → FCM)

슬개 오디세이의 알림함·푸시 구조를 연구소에 맞춰 옮겼다. 첫 기능은 **회원 등급 신청 결과(승인·반려) 알림**이다.
기본값은 **푸시 OFF**다. 꺼져 있어도 헤더 벨과 앱 안 알림함은 그대로 동작하고, Outbox는 새로 만들지 않는다.

## 구조

```
관리자 승인·반려 ─┐ (한 트랜잭션)
                  ├─ tb_lab_level_request: PENDING → APPROVED/REJECTED (처음 확정될 때만 행이 바뀜)
                  ├─ tb_lab_notification: 신청자 알림 (중복 방지 키 LEVEL_DECISION:<신청 ID>)
                  └─ tb_lab_outbox_event: PENDING (lab.push.kafka.enabled=true일 때만)
OutboxPublishScheduler (5초) ─ 브로커 응답 성공 → PUBLISHED / 실패 → 재시도 시각 기록, 배치 중단
      │  topic stlab.notification.push.requested, key = 회원 UUID
      ▼
PushRequestedConsumer (group stlab-push)
      ├─ 형식·버전·키 오류 → 즉시 stlab.notification.push.dlt
      ├─ 지금의 수신 설정·활성 기기·푸시 유효기간을 다시 확인
      ├─ 기기마다 FCM 발송 → tb_lab_push_delivery에 바로 기록
      └─ 일시 실패 기기가 있으면 1·2·4초 간격 3회 재시도 → DLT
서비스 워커(/sw.js) ─ data 메시지를 알림 ID tag로 표시, 클릭하면 같은 출처 경로(/?open=level → 관리자 신청 창)
```

| 테이블 (V26) | 내용 | 제약 |
|---|---|---|
| `tb_lab_notification` | 알림함 원본(제목·내용·링크·읽음·푸시 유효기간) | `UNIQUE (member_id, dedup_key)`, 링크는 `/`로 시작하고 `//`·역슬래시 금지 |
| `tb_lab_notification_setting` | 회원별 웹 푸시 수신(행 없으면 받음) | 회원당 한 행 |
| `tb_lab_push_device` | FCM 등록 토큰과 소유 회원 | `UNIQUE (token)`: 다른 계정이 같은 브라우저로 등록하면 그 계정으로 옮겨짐 |
| `tb_lab_outbox_event` | Kafka로 보낼 이벤트(버전·이벤트 ID·알림 ID·회원 ID만) | `PENDING`·`PUBLISHED`·`FAILED` |
| `tb_lab_push_delivery` | 알림 × 기기 발송 결과 | 기본키 `(notification_id, device_id)`, `SENT`는 덮지 않음 |

| API (로그인 회원 본인 범위) | 설명 |
|---|---|
| `GET /api/notifications`, `GET /api/notifications/unread-count` | 최근 30개, 안 읽은 수 |
| `POST /api/notifications/{id}/read`, `POST /api/notifications/read-all` | 읽음(남의 알림 ID면 404) |
| `GET·PUT /api/notifications/settings` | `{"pushEnabled": true|false}` |
| `POST /api/notifications/test` | 나에게만 테스트 알림(내 기기로만 푸시) |
| `GET /api/push/config` (누구나) | `kafkaEnabled`, `fcmAvailable`, Firebase 웹 설정(공개값) |
| `POST /api/push/devices`, `POST /api/push/devices/unregister`, `GET /api/push/devices/count` | 기기 등록·해제. 토큰은 본문으로만 받고 응답·로그에 내보내지 않음 |

## 보장하는 것과 보장하지 않는 것

- **결과 확정과 알림·Outbox는 한 트랜잭션**이다. 롤백되면 셋 다 남지 않는다. 이미 처리된 신청을 다시 승인·반려하면 409이고 알림을 새로 만들지 않는다.
- Outbox는 **브로커가 받았다고 응답한 뒤에만** `PUBLISHED`가 된다. 상태 기록 전에 서버가 멈추면 같은 이벤트가 한 번 더 발행될 수 있다.
- Kafka는 최소 한 번 전달한다. 소비자는 기기별 결과로 `SENT`·`INVALID_TOKEN`·`PERMANENT_FAILURE` 기기를 건너뛰고 `RETRYABLE_FAILURE` 기기만 다시 보낸다.
- **정확히 한 번은 보장하지 않는다.** FCM이 받은 직후 DB 기록이 실패하면 같은 기기로 한 번 더 갈 수 있다. 서비스 워커가 알림 ID를 tag로 써서 같은 알림을 한 칸에만 보여 준다.
- 소비 시점에 수신 설정·활성 기기·유효기간(등급 결과 24시간, 테스트 10분)을 다시 본다. 늦게 처리된 알림은 푸시하지 않고 알림함에만 남는다.
- 같은 브라우저에서 계정을 바꾸면: 로그아웃 때 이 기기 등록을 해제하고 FCM 토큰을 지운다. 세션 만료 뒤 다른 계정이 로그인하면 남은 토큰을 새 계정으로 다시 등록해 옮긴다(DB 토큰 유일 제약). 소비자는 보낼 때 현재 소유 회원의 기기만 고른다.

## 설정값

| 이름 | 위치 | 기본값 | 설명 |
|---|---|---|---|
| `LAB_PUSH_ENABLED` | 운영기 `.env` | `false` | `deploy/compose.push.yml`을 겹친다(아래 secrets 파일이 있어야 한다) |
| `LAB_PUSH_KAFKA_ENABLED` | `.env` → 앱 | `false` | Outbox 생성·발행기·소비자를 켠다 |
| `LAB_PUSH_KAFKA_BOOTSTRAP_SERVERS` | `.env` | `kafka:29092` | 공용 Kafka(lab-infra 네트워크, SASL_SSL + SCRAM-SHA-512) |
| `LAB_PUSH_KAFKA_USERNAME` | `.env` | `stlab_push` | 연구소 전용 Kafka 계정 |
| `LAB_PUSH_WEB_API_KEY`, `_PROJECT_ID`, `_MESSAGING_SENDER_ID`, `_APP_ID`, `_VAPID_KEY` | `.env` | 빈 값 | 이 환경 Firebase 웹 앱 설정(공개값). 다섯 개가 모두 있어야 기기 등록 버튼이 켜진다 |
| `secrets/kafka-stlab-push.password` | 비밀 파일 | — | Kafka 비밀번호 → `lab.push.kafka.password` |
| `secrets/kafka-ca.crt` | 비밀 파일 | — | 공용 Kafka CA(PEM) |
| `secrets/firebase-service-account.json` | 비밀 파일 | — | 이 환경 Firebase 서비스 계정 키(FCM 발송) |

비밀 파일은 기존 `stlab_app.password`와 같이 `root:10001`, `0440`으로 둔다. `LAB_PUSH_ENABLED=true`인데 파일이 없거나 권한이 다르면 배포 사전 검사가 멈춘다.

## 관리자 작업 (개발 → 확인 → 운영)

비밀값(서비스 계정 키, Kafka 비밀번호)은 채팅·Git·로그에 남기지 않는다. 서버의 `secrets/` 파일로만 둔다. **개발과 운영은 Firebase 프로젝트와 Kafka 비밀번호를 따로 쓴다.** 오디세이의 토픽·그룹·계정(`notification.push.*`, `odyssey-push`, `odyssey_push`)은 건드리지 않는다.

### 1. Firebase 프로젝트 (개발·운영 각각)

1. Firebase 콘솔에서 프로젝트를 만든다(예: `seulgae-tech-lab-dev`, `seulgae-tech-lab-prd`). 다른 Firebase 제품은 켜지 않는다.
2. 프로젝트 설정 → 일반 → 웹 앱 추가 → `apiKey`, `projectId`, `messagingSenderId`, `appId`를 적어 둔다(공개값).
3. 프로젝트 설정 → 클라우드 메시징 → 웹 푸시 인증서 → 키 쌍 생성 → 공개키(VAPID)를 적어 둔다.
4. 프로젝트 설정 → 서비스 계정 → 새 비공개 키 생성 → JSON을 바로 서버 `secrets/`로 옮기고 PC에서는 지운다.

### 2. Kafka 계정·토픽·최소 ACL (공용 Kafka 관리자)

먼저 공용 Kafka가 연구소 백엔드와 같은 네트워크에 있는지 확인한다: `docker network inspect lab-infra`에 `kafka` 컨테이너가 있어야 한다(연구소 백엔드는 이미 `lab-infra`에 붙어 있다). 브로커는 토픽 자동 생성이 꺼져 있고 ACL 기본 거부다.

```bash
# kafka 컨테이너 안에서. admin.properties는 기존 관리자 접속 설정
B=kafka:29092; C=/path/to/admin.properties
/opt/kafka/bin/kafka-configs.sh --bootstrap-server $B --command-config $C --alter \
  --entity-type users --entity-name stlab_push --add-config 'SCRAM-SHA-512=[password=<직접 생성한 비밀번호>]'
/opt/kafka/bin/kafka-topics.sh --bootstrap-server $B --command-config $C --create \
  --topic stlab.notification.push.requested --partitions 1 --replication-factor 1 --config retention.ms=604800000
/opt/kafka/bin/kafka-topics.sh --bootstrap-server $B --command-config $C --create \
  --topic stlab.notification.push.dlt --partitions 1 --replication-factor 1 --config retention.ms=2592000000
# 발행(요청·DLT), 소비(요청), 소비자 그룹만 허용
/opt/kafka/bin/kafka-acls.sh --bootstrap-server $B --command-config $C --add --allow-principal User:stlab_push \
  --operation Write --operation Describe --topic stlab.notification.push.requested
/opt/kafka/bin/kafka-acls.sh --bootstrap-server $B --command-config $C --add --allow-principal User:stlab_push \
  --operation Read --operation Describe --topic stlab.notification.push.requested
/opt/kafka/bin/kafka-acls.sh --bootstrap-server $B --command-config $C --add --allow-principal User:stlab_push \
  --operation Write --operation Describe --topic stlab.notification.push.dlt
/opt/kafka/bin/kafka-acls.sh --bootstrap-server $B --command-config $C --add --allow-principal User:stlab_push \
  --operation Read --group stlab-push
```

### 3. 비밀 파일과 `.env`

```bash
cd /opt/seulgae-lab/apps/seulgae-tech-lab/secrets
sudo install -o root -g 10001 -m 0440 /dev/null kafka-stlab-push.password
printf '%s' '<Kafka 비밀번호>' | sudo tee kafka-stlab-push.password >/dev/null
sudo install -o root -g 10001 -m 0440 <공용 Kafka CA 경로> kafka-ca.crt
sudo install -o root -g 10001 -m 0440 <받은 JSON 경로> firebase-service-account.json
```

`.env`에 `LAB_PUSH_ENABLED=true`, `LAB_PUSH_KAFKA_ENABLED=true`와 Firebase 웹 설정 다섯 개를 넣고 다음 배포(또는 같은 릴리스 재배포)로 반영한다.
확인: `curl -fsS http://127.0.0.1:18082/api/push/config` → `{"kafkaEnabled":true,"fcmAvailable":true,"web":{...}}`.

### 4. 실제 HTTPS 단말 확인 (수동, 개발 먼저)

웹 푸시는 HTTPS(또는 `localhost`)에서만 동작한다. 자동 테스트로는 브라우저 권한·FCM 실제 전달·잠금 화면 표시를 확인할 수 없다.

1. 안드로이드 크롬으로 접속 → 로그인 → 헤더 🔔 → **이 기기에서 알림 받기** → 권한 허용 → "이 기기에서 알림을 받아요."
2. **테스트 알림 보내기** → 몇 초 안에 시스템 알림이 오는지.
3. 앱을 완전히 닫고 화면을 끈 뒤, 다른 기기에서 같은 계정으로 테스트 알림 → 잠금 화면 표시.
4. 관리자 계정으로 등급 신청을 승인·반려 → 신청자 기기에 알림 → 누르면 새 탭(또는 열린 탭)에서 관리자 신청 창이 열리는지.
5. 같은 브라우저에서 로그아웃 → 다른 계정 로그인 → 이전 계정으로 테스트 알림을 보내도 이 기기에 오지 않는지.
6. 권한을 거부한 브라우저·시크릿 창에서도 벨과 알림함이 동작하는지.

## 배포 순서 (Expand → Migrate → Use)

배포 도구는 **지금 운영 중인 릴리스가 새 스키마 버전을 지원할 때만** 마이그레이션을 진행한다(`ops.apply_release`). 운영 릴리스는 `25..25`이므로 순서는 다음과 같다.

| 순서 | PR | 내용 | `deploy/schema-compatibility.json` |
|---|---|---|---|
| 1 | 호환 선언 | 코드 변경 없음. 앱이 V26 DB에서도 동작함을 선언 | `25..26` (target 25) |
| 2 | 확장 | `V26__notification_push.sql`만 추가. 배포 때 Flyway가 V26 적용 | `25..26` (target 26) |
| 3 | 사용 | 알림·푸시 코드, 프런트, `compose.push.yml`, 문서. 푸시는 OFF | `26..26` |
| 4 | 활성화 | 코드 변경 없음. 개발 확인 뒤 운영 `.env`·secrets 설정 | — |

2와 3은 각 배포 후 상태(`sudo ./status.sh`)와 `/api/health`를 확인한 뒤 진행한다. 3 이후 롤백은 2의 릴리스로 돌아간다(V26과 호환).

## 장애 대응

| 상황 | 동작 | 확인·조치 |
|---|---|---|
| Kafka 중단·인증 실패 | 알림 저장·벨은 정상. Outbox가 `PENDING`으로 남고 30초 × 2^(n-1)(최대 1시간) 간격으로 재시도, **10번 실패하면 `FAILED`**(자동 재시도 중단) | 백엔드 로그의 `Outbox publish failed`, 아래 Outbox 조회. 복구 뒤 자동 발행. `FAILED`는 아래 SQL로 되돌림 |
| FCM 일시 장애 | 소비자가 1·2·4초 간격 3번 재시도 후 `stlab.notification.push.dlt` | DLT 확인 후 필요하면 원 토픽으로 다시 보냄(이미 보낸 기기는 건너뜀) |
| 잘못된 이벤트 | 재시도 없이 DLT | 이벤트 형식·발행 코드 확인 |
| 무효 토큰 | 기기 `enabled=false`, 결과 `INVALID_TOKEN` | 사용자가 다시 "이 기기에서 알림 받기" |
| 서버가 꺼져 있었음 | 켜지면 쌓인 Outbox부터 발행. 유효기간이 지난 알림은 푸시하지 않음 | 없음 |

관리자실 쿼리 콘솔 또는 운영 DB에서:

```sql
-- Outbox 상태 요약
SELECT status, count(*), min(next_retry_at), max(retry_count) FROM lab.tb_lab_outbox_event GROUP BY status;
-- 실패·대기 중인 이벤트(오래된 순)
SELECT id, aggregate_id, status, retry_count, next_retry_at, last_error, created_at
FROM lab.tb_lab_outbox_event WHERE status <> 'PUBLISHED' ORDER BY created_at LIMIT 50;
-- 알림별 기기 발송 결과
SELECT status, error_code, count(*) FROM lab.tb_lab_push_delivery GROUP BY status, error_code;
-- 원인을 고친 뒤 FAILED 이벤트를 다시 보내기(유효기간이 지난 알림은 소비자가 건너뜀)
UPDATE lab.tb_lab_outbox_event SET status = 'PENDING', retry_count = 0, next_retry_at = CURRENT_TIMESTAMP WHERE status = 'FAILED';
```

DLT 확인과 재투입(공용 Kafka 관리자 계정):

```bash
/opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server $B --consumer.config $C \
  --topic stlab.notification.push.dlt --from-beginning --property print.key=true --property print.headers=true --max-messages 20
# 다시 보낼 메시지(키 = 회원 UUID, 값 = 이벤트 JSON)를 원 토픽에 넣는다
/opt/kafka/bin/kafka-console-producer.sh --bootstrap-server $B --producer.config $C \
  --topic stlab.notification.push.requested --property parse.key=true --property key.separator='|'
```

발행 완료(`PUBLISHED`) Outbox는 7일 뒤 지운다. `FAILED`·`PENDING`은 지우지 않는다.

## 테스트로 확인한 범위

| 테스트 | 확인 내용 | 실행 |
|---|---|---|
| `LevelDecisionNotificationTest` | 첫 확정만 알림·Outbox, 반복 승인 409와 새 알림 없음, Kafka OFF면 Outbox 없음, 이벤트에 식별자만, 알림함 본인 범위 | 로컬·CI |
| `NotificationApiTest` | 비로그인 401, 남의 알림 읽음 404, 토큰 응답 미노출, 기기 해제는 본인만 | 로컬·CI |
| `PushDispatchServiceTest` | 성공·무효·영구·일시 실패 구분, 재시도는 일시 실패 기기만, 설정·기기·유효기간 재확인, 계정 전환 | 로컬·CI |
| `OutboxPublisherTest` | 브로커 응답 뒤에만 PUBLISHED, 장애 시 재시도 시각·배치 중단, 10회 FAILED, Kafka OFF | 로컬·CI |
| `PushKafkaFlowTest` | 내장 Kafka + 가짜 FCM: 정상 발행·소비, 재전달 중복 방지, 3회 재시도 후 DLT, 잘못된 이벤트 즉시 DLT, 무효 토큰, 계정 전환, 실제 프로듀서의 브로커 장애 | 로컬·CI |
| `NotificationDatabaseTest` | PostgreSQL V26: 결과 확정 커밋·롤백, 반복 요청, 유일 제약, 링크 제약, 본인 범위, 기기 계정 전환 | CI 일회용 DB |
| `tests/notification.test.mjs` | 링크 안전성, `?open=level` 새 탭 진입, 알림함 상태, 서비스 워커 표시(tag)·클릭 이동 | 로컬·CI |
| `deploy/test_compose.py` | push overlay가 비밀값을 파일로만 넣는지 | CI(Docker) |

실제 HTTPS 단말에서만 확인할 수 있는 것: 브라우저 권한 창, FCM 토큰 발급, 실제 FCM 전달·잠금 화면 표시, 앱이 닫힌 상태의 알림 클릭, SASL_SSL 공용 Kafka 접속과 ACL.
