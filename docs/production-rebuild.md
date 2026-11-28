# 슬개기술연구소 신규 운영 런북

운영기 `seulgae-lab`의 `/opt/seulgae-lab/apps/seulgae-tech-lab`에 앱을 운영한다. PostgreSQL 18.7은 기존에 만들어 둔 `postgresql` 컨테이너와 `lab-infra` 네트워크를 사용한다. 프런트엔드는 운영기 `127.0.0.1:18082`에 열리고, 백엔드와 DB는 컨테이너 네트워크에서 통신한다.

## 운영기 초기 설정

1. 운영기에서 관리자 권한으로 앱 디렉터리를 root 소유로 만들고, 공개 저장소의 승인된 `main` 버전을 그 아래 `control/`에 체크아웃한다. `control/`, `state/`, 그리고 실행 파일이 들어가는 `/usr/local/sbin`에 배포 계정의 쓰기 권한을 주지 않는다.
2. `control/deploy/production.env.example`을 앱 디렉터리의 `.env`로 복사한다. 비밀번호와 서명 키는 서버에서 `secrets/` 안에만 관리한다. GitHub나 채팅에 DB 암호를 전달하지 않는다.
3. 아래 Linux 파일 권한으로 저장한다. 일반적인 파일 기반 Compose secrets는 호스트 파일을 읽기 전용으로 연결하므로 컨테이너에서 실제 읽을 수 있는 UID/GID를 사용한다.

| 파일 | 소유자:그룹 | 권한 | 용도 |
|---|---|---|---|
| `secrets/` | `root:root` | `0700` | 비밀 파일 디렉터리 |
| `stlab_app.password` | `root:10001` | `0440` | Spring의 `DB_PASSWORD` |
| `stlab_migrator.password` | `root:root` | `0400` | 일회용 Flyway 컨테이너 |
| `kakao-client-secret` / `auth-session-secret` | `root:10001` | `0440` | 운영 인증 활성화 시 사용, 세션 서명 키는 32자 이상 |

승인된 main 코드의 `deploy/bootstrap-prod-host.sh`를 운영기에서 sudo로 실행해 위 초기 설치를 진행할 수 있다. 인자는 Actions의 공개키 파일 경로다. 비밀번호 입력은 서버 터미널에서 진행한다.

Flyway는 기존 백엔드 GHCR 패키지에 별도 태그와 digest로 발행한다. 운영기에서 익명 GHCR pull이 가능한지 이미지 세 종류 모두 확인한다. private 패키지를 선택하면 전용 읽기 권한으로 운영기 Docker만 로그인한다. Actions의 발행 작업에는 실행 시 GitHub가 부여하는 `GITHUB_TOKEN`을 사용한다.

## 새 tailnet과 GitHub 설정

- 새 운영기를 태그가 지정된 장치로 등록하고, `tag:stlab-ci`에서 운영기 TCP 22로만 접근하도록 구성한다. GitHub OIDC 신뢰 조건을 이 공개 저장소의 `production` 환경과 배포 workflow로 제한한다. GitHub의 `production` 환경은 `main`만 허용한다.
- `stlab-deploy`는 배포 전용 계정이다. Docker 그룹 가입이나 관리자 셸 없이 전용 SSH 키의 forced command로만 배포한다. `deploy/ssh-deploy-gateway.sh`를 root 소유 실행 파일 `/usr/local/sbin/stlab-ssh-deploy`로, `deploy/apply-release.sh`를 `/usr/local/sbin/stlab-apply-release`로 설치한다.
- `authorized_keys`의 배포 공개키 앞에는 `restrict,command="/usr/local/sbin/stlab-ssh-deploy"`를 설정한다. sudoers에서 이 계정은 `stlab-apply-release`만 비대화형으로 실행하게 하고 `visudo -c`로 검사한다. 앱과 제어 경로의 상위 디렉터리까지 일반 계정이 이름을 바꿀 수 없도록 소유권을 검증한다.
- GitHub의 `production` 환경 Secret에 `TS_OAUTH_CLIENT_ID`, `TS_AUDIENCE`, `DEPLOY_SSH_PRIVATE_KEY`, `DEPLOY_SSH_KNOWN_HOSTS`를 둔다. 새 운영기의 LAN SSH 경로에서 신뢰된 호스트 공개키를 확인하고, 새 tailnet FQDN과 함께 known_hosts에 넣는다.
- 저장소 변수 `DEPLOY_TARGET`은 `seulgae-lab`, `DEPLOY_HOST`는 `seulgae-lab.<tailnet>.ts.net`이다. 첫 운영 내부 검증이 끝날 때까지 `DEPLOY_ENABLED=false`를 유지한다.

## 최초 V25 등록과 배포

1. V25를 대상으로 하는 첫 `main` CI가 성공하고 GHCR 이미지와 `deploy-run-<run ID>` 릴리스가 생기면 SHA와 실행 ID를 확인한다.
2. **운영기에서** `control/`에 들어가 아래 명령을 순서대로 실행한다. 첫 명령은 대상·소유권·런타임 역할·V25 DDL과 주요 초기 데이터를 확인한 뒤 `lab_flyway`에 History를 기록한다. `lab`은 기존 스키마로 유지하며 Flyway는 `SET ROLE stlab_owner`로 실행한다.

   ```sh
   sudo python3 deploy/migrate-prod.py <run-id> <full-sha>
   sudo ./deploy.sh <run-id> <full-sha>
   sudo ./status.sh
   curl -fsS http://127.0.0.1:18082/api/health
   curl -fsS http://127.0.0.1:18082/api/lab/build
   ```

3. 프런트 HTML, 비회원 기능, 로비 WebSocket, PWA manifest를 확인한다. HTTPS 외부 프록시를 구성한 뒤 운영 Origin을 `.env`에 넣는다. 외부 프록시가 신뢰할 수 있는 방문자 주소를 새로 기록하는지 확인한다. Kakao 앱의 운영 callback을 등록하고 비밀 파일이 준비되면 `LAB_KAKAO_ENABLED=true`를 적용한다.
4. 새 연결을 확인한 뒤 `DEPLOY_ENABLED=true`를 적용한다. 기존 환경 키와 장치 등록은 전환이 끝난 뒤 각 관리자 화면에서 확인해 폐기한다.

## 후속 배포와 복구

운영 배포의 확인 대상은 성공한 `main` CI의 실행 ID와 커밋 SHA, 앱·마이그레이션 이미지 digest, DB 호환 범위다. `deploy/schema-compatibility.json`은 앱이 실제 검증한 DB 범위다. V26부터는 현재 운영 버전이 새 DB에서도 동작하는 확장 릴리스를 먼저 배포한다. CI PostgreSQL은 운영과 독립적이다.

실패 시 `status.sh`의 transaction을 확인한다. 배포 잠금은 운영기에서만 적용된다. 마이그레이션 단계에서 실패하면 기존 컨테이너를 교체하지 않는다. 변경된 스키마와 호환되는 직전 이미지를 복구할 때는 운영기에서 `sudo ./rollback.sh`를 실행한다. 첫 설치가 중단됐거나 마이그레이션이 부분 적용된 경우에는 현재 DB 버전과 작업 기록을 확인한 뒤 운영기에서 `sudo ./deploy.sh --resume <run-id> <full-sha>`로 같은 릴리스를 재개한다. 자동화는 재개 모드를 호출하지 않는다. 정기 운영 DB 백업과 복원 훈련은 별도 운영 정책으로 정한다.
