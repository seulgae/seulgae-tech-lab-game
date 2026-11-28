@echo off

set "DB_URL=jdbc:postgresql://192.168.250.10:5432/stlab?currentSchema=lab"
set "DB_USERNAME=stlab_app"
set "DB_PASSWORD="

set /p "DB_PASSWORD="<"%USERPROFILE%\.config\seulgae-tech-lab\stlab_app.password"

if not defined DB_PASSWORD exit /b 1

set "SERVER_ADDRESS=127.0.0.1"
set "LAB_RESEARCH_WRITE_ENABLED=true"
