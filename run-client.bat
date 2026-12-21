@echo off
setlocal
cd /d "%~dp0" || exit /b 1
title SafeChat - Client
echo ===== SafeChat Client =====
echo May chu tren may nay: 127.0.0.1 - TCP 5000
set "OPENAI_API_KEY="
if not exist "client\target\client-1.0.0-SNAPSHOT-shaded.jar" (
    echo Chua co Client JAR. Hay chay scripts\build-all.ps1 truoc.
    goto failed
)

powershell.exe -NoProfile -ExecutionPolicy Bypass -Command "$ErrorActionPreference='Stop'; & '.\scripts\run-client.ps1'; exit $LASTEXITCODE"
if errorlevel 1 goto failed
exit /b 0

:failed
echo Khong chay duoc Client. Kiem tra Java 17 va thong bao loi phia tren.
pause
exit /b 1
