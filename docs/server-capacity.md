# 서버실 랙 용량 조사 (2026-11-23)

서버실 랙 4개가 각각 다른 용량 정보를 보여 준다. 호스트 값은 백엔드가 **Apache MINA SSHD**(`sshd-core` 2.16.0)로 호스트에 SSH 접속해 30초마다 수집한다. JVM 값은 백엔드 자신의 MXBean에서 읽는다. DB에는 저장하지 않고, 마지막 값과 최근 30회(약 15분) 추이만 메모리에 둔다.

| 랙 | 분류 | 보여 주는 값 | 출처 |
|---|---|---|---|
| 1번 | CPU 실시간 사용량 | 사용률(100 − idle), user·system·iowait, 부하 평균 1·5·15분, 코어 수, 코어당 부하, JVM 프로세스 CPU, 80% 초과 경고, 15분 추이 | `vmstat 1 2`(두 번째 줄), `/proc/loadavg`, `nproc`, OperatingSystemMXBean |
| 2번 | 메모리 사용량 | 사용률((전체 − 가용) ÷ 전체), 전체·사용·가용·버퍼캐시, 스왑, JVM 힙 최대 ÷ 전체, 80% 경고, 15분 추이 | `free -b`, MemoryMXBean |
| 3번 | JVM 힙 | 힙 사용·확보·최대와 사용률, 힙 외 메모리, GC 횟수·누적 시간(가동 대비 %), 스레드(최고) | MemoryMXBean, GarbageCollectorMXBean, ThreadMXBean |
| 4번 | 가동시간 | 서버 가동시간·부팅 시각, JVM 가동시간·시작(배포) 시각, 수집 상태·마지막 수집 시각 | `/proc/uptime`, RuntimeMXBean |

- API: `GET /api/lab/capacity`(공개). 퍼센트·MiB·초 같은 집계값만 내보낸다. 호스트 이름·IP·계정·명령 출력·오류 원문은 넣지 않고, 실패는 짧은 분류 코드만 쓴다(`NOT_CONFIGURED`, `CONNECT`, `TIMEOUT`, `EXIT`, `PARSE`).
- SSH 설정이 없으면 JVM 값(1번의 JVM CPU, 3번, 4번의 JVM)만 보이고, 호스트 값 자리에는 "설정되지 않았어요"가 뜬다.

## 구현 메모 (블로그 "JSch → MINA SSHD" 글의 방식 그대로)

- `SshClient.setUpDefaultClient()`는 한 번 만들어 재사용한다. 수집마다 세션을 열고 닫는다.
- 연결·인증·채널 열기·명령 종료의 모든 비동기 단계에 `verify(10초)` / `waitFor(CLOSED, 10초)` 상한을 둔다. `TIMEOUT` 이벤트와 종료 코드도 검사한다.
- 셸이 아니라 `CHANNEL_EXEC` 채널을 쓴다. 표준출력과 표준에러를 나눠 받는다.
- try-with-resources로 채널 → 세션 순서로 닫는다. 닫는 중 예외는 원래 예외에 덧붙어(suppressed) 원인을 가리지 않는다.
- 블로그 글과 다른 점
  - 비밀번호 대신 **키 인증만** 쓴다.
  - 호스트 키를 **known_hosts로 검증**하고, 모르는 키는 거절한다.
  - 운영 키는 `command=`로 **프로브 하나만** 실행되게 묶는다(아래).

## 운영 서버에서 켜기

1. 운영기 앱 디렉터리 `/opt/seulgae-lab/apps/seulgae-tech-lab`의 `secrets/capacity/`에 수집 전용 SSH 개인키 `id_ed25519`와 `known_hosts`를 준비한다. 개인키는 백엔드 컨테이너 UID 10001이 읽을 수 있도록 소유권과 권한을 설정한다. `known_hosts`에는 확인한 운영기 호스트 공개키를 `host.docker.internal` 이름으로 기록한다.
2. 수집용 계정의 `authorized_keys`에 수집 전용 공개키를 등록한다. 키 옵션은 `restrict,command="/opt/seulgae-lab/apps/seulgae-tech-lab/control/deploy/capacity-probe.sh"`로 지정한다.
3. 운영기 앱 디렉터리의 `.env`에 `LAB_CAPACITY_ENABLED=true`와 `LAB_CAPACITY_SSH_USER=<수집용 계정>`을 설정한다. 배포가 `deploy/compose.capacity.yml`을 적용해 키 디렉터리를 읽기 전용으로 연결한다.
4. 배포 후 4번 랙의 호스트 수집 상태와 1·2번 랙의 수집 값을 확인한다. 실패하면 제어 디렉터리에서 `sudo ./logs.sh backend`를 실행해 `[capacity]` 로그를 확인한다. [신규 운영 런북](production-rebuild.md)

## 실패 코드별 흔한 원인

| 코드 | 흔한 원인 |
|---|---|
| `NOT_CONFIGURED` | 환경 변수 누락, 또는 키·known_hosts 파일을 컨테이너가 읽지 못함(마운트·권한) |
| `CONNECT` | 로그에 `Server key did not validate`면 known_hosts에 서버가 고른 키 종류가 없음(3단계를 모든 종류로 다시), 그 밖에 계정 이름이 다름, 키가 authorized_keys에 없음, known_hosts의 이름이 `host.docker.internal`이 아님(호스트 키 불일치로 거절) |
| `EXIT` | `capacity-probe.sh` 실행 권한 없음, authorized_keys의 command 경로가 틀림 |
| `TIMEOUT` | 컨테이너에서 호스트 22번 포트로 가는 길이 막힘(방화벽, `extra_hosts` 누락) |
| `PARSE` | 호스트에 `vmstat`·`free`가 없거나 출력 형식이 다름(`procps` 설치 확인) |

선택 설정: `LAB_CAPACITY_SSH_PORT`(기본 22), `LAB_CAPACITY_INTERVAL_MS`(기본 30000).
