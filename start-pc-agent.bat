@echo off
title ConnectPhone PC Agent
powershell -NoProfile -Command "try { $null = Invoke-RestMethod -Uri 'http://127.0.0.1:18443/local/status' -TimeoutSec 2; exit 0 } catch { exit 1 }"
if %errorlevel% equ 0 (
  echo ConnectPhone PC Agent is already running in background. Opening QR dashboard...
  start http://127.0.0.1:18443
  exit /b 0
)
cd /d "%~dp0pc-agent\ConnectPhone.Agent"
echo Starting ConnectPhone PC Agent...
start "" cmd /c "timeout /t 3 /nobreak >nul && start http://127.0.0.1:18443"
dotnet run
pause
