# 슬개기술연구소 운영 가이드

운영기 초기 설정, V25 Baseline 등록, GitHub Actions 연결과 배포 복구는 [신규 운영 런북](production-rebuild.md)을 따른다. 아래 명령은 운영기의 `/opt/seulgae-lab/apps/seulgae-tech-lab/control`에서 실행한다.

## 운영 명령

| 작업 | 명령 |
|---|---|
| 승인된 릴리스 수동 배포 | `sudo ./deploy.sh <run-id> <full-sha>` |
| 릴리스·트랜잭션·컨테이너 상태 | `sudo ./status.sh` |
| 백엔드 로그 | `sudo ./logs.sh backend` |
| 프런트엔드 실시간 로그 | `sudo ./logs.sh frontend --follow` |
| 앱 시작·중지·재시작 | `sudo ./start.sh`, `sudo ./stop.sh`, `sudo ./restart.sh` |
| 직전 호환 앱 릴리스 복구 | `sudo ./rollback.sh` |
| 중단된 배포 재개 | `sudo ./deploy.sh --resume <run-id> <full-sha>` |

배포 상태는 앱 디렉터리의 `state/`에 기록한다. 롤백은 현재 DB 스키마와 호환되는 직전 앱 릴리스를 사용한다. 최초 배포 중 트랜잭션이 남은 경우 중단 기록과 DB 상태를 확인한 뒤 같은 릴리스를 재개한다.

운영 앱은 `127.0.0.1:18082`에 바인딩한다. 기동 후 같은 주소의 `/api/health` 및 `/api/lab/build`를 확인한다. 공개 HTTPS 주소를 추가할 때는 앱 디렉터리의 `.env`에 정확한 Origin을 설정하고, 배포 후 로비 WebSocket 연결을 확인한다.

## 관리자실 쿼리 콘솔

- 등급 3인 로그인 회원이 관리자실 슈퍼컴퓨터에서 실행한다. 등급 신청은 개발 연구실 관리자실 입구의 컴퓨터에서 받고, 관리자가 승인한다.
- 운영 앱 역할은 `stlab_app`이다. 콘솔에도 해당 역할의 DB 권한이 적용된다.
- 첫 관리자를 지정할 때는 운영 관리자가 대상 회원을 확인하고 `lab.tb_lab_member`의 `level`을 3으로 변경한다.
- 콘솔 실행 로그는 `sudo ./logs.sh backend`에서 확인한다. 데이터 변경 전에는 복구 가능한 백업을 준비한다.

## 알림 웹 푸시

- 기본 OFF다(`.env`의 `LAB_PUSH_ENABLED=false`, `LAB_PUSH_KAFKA_ENABLED=false`). 꺼져 있어도 헤더 벨과 알림함은 동작한다.
- 켜는 순서(Firebase 프로젝트, 공용 Kafka의 `stlab_push` 계정·토픽·ACL, `secrets/`의 세 파일, `.env`), 배포 순서, Outbox·DLT 장애 대응은 [알림·웹 푸시](push-notifications.md)를 따른다.
- 확인: `curl -fsS http://127.0.0.1:18082/api/push/config`. 실패한 발행은 `lab.tb_lab_outbox_event`의 `status`·`last_error`, 기기별 결과는 `lab.tb_lab_push_delivery`에서 본다.
