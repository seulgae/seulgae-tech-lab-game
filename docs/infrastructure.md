# 개발 환경 런북 (Windows · IntelliJ)

공용 개발 DB 설정은 저장소의 Windows 개발 스크립트를 기준으로 한다. 일회용 로컬 PostgreSQL로 실행하려면 [README의 빠른 시작 B](../README.md#빠른-시작-b--로컬-postgresql로-전체-실행)를 따른다. 운영기 설정은 [신규 운영 런북](production-rebuild.md)에 있다.

## 개발 DB 접속

| 항목 | 값 |
|---|---|
| JDBC URL | `jdbc:postgresql://192.168.250.10:5432/stlab?currentSchema=lab` |
| 앱 실행 및 IntelliJ Database 사용자 | `stlab_app` |
| Flyway 사용자 | `stlab_migrator` |
| 비밀번호 파일 디렉터리 | `%USERPROFILE%\.config\seulgae-tech-lab` |
| 앱 및 Flyway 비밀번호 파일 | `stlab_app.password`, `stlab_migrator.password` |

개발 DB에 직접 접속할 수 있는 네트워크에서 실행한다. 비밀번호 파일은 계정별로 발급받아 사용자 홈에 저장한다.

## 백엔드와 프런트엔드 실행

저장소 루트의 PowerShell에서 앱 환경을 불러온 뒤 백엔드를 실행한다.

```powershell
. .\deploy\dev-env.ps1
mvn.cmd -f backend/pom.xml spring-boot:run
```

IntelliJ에서 직접 실행할 때는 백엔드 Run Configuration의 환경 스크립트에 `deploy/dev-env-idea.bat`를 지정한다. Database 도구 창에서는 위 JDBC URL과 앱 실행 계정을 사용한다.

별도 터미널에서 프런트엔드를 실행한다. Vite는 기본적으로 `/api`와 `/ws`를 `http://127.0.0.1:8080`으로 전달한다.

```powershell
cd frontend
npm.cmd ci
npm.cmd run dev
```

## 개발 DB 마이그레이션

저장소 루트에서 아래 명령을 실행한다. 스크립트가 개발 대상과 역할을 확인하고 Flyway 세션에서 `SET ROLE stlab_owner`를 적용한다.

```powershell
.\deploy\migrate-dev.ps1 info
.\deploy\migrate-dev.ps1 migrate
.\deploy\migrate-dev.ps1 validate
```
