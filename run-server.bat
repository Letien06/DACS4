@echo off
setlocal
cd /d "%~dp0" || exit /b 1
title SafeChat - Server
echo ===== SafeChat Server =====
echo Dang kiem tra MySQL va khoi dong Server Monitor...
if not exist "server\target\server-1.0.0-SNAPSHOT-shaded.jar" (
    echo Chua co Server JAR. Hay chay scripts\build-all.ps1 truoc.
    goto failed
)

powershell.exe -NoProfile -ExecutionPolicy Bypass -Command "$ErrorActionPreference='Stop'; & '.\scripts\run-server.ps1'; exit $LASTEXITCODE"
if errorlevel 1 goto failed
exit /b 0

:failed
echo Khong chay duoc Server. Kiem tra Java 17, MySQL va thong bao loi phia tren.
pause
exit /b 1
