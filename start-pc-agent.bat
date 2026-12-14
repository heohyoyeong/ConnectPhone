@echo off
title ConnectPhone PC Agent
cd /d "%~dp0pc-agent\ConnectPhone.Agent"
echo Starting ConnectPhone PC Agent...
start "" cmd /c "timeout /t 3 /nobreak >nul && start http://127.0.0.1:18443"
dotnet run
pause
