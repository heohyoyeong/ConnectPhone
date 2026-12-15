@echo off
title ConnectPhone - Install Autostart
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0scripts\install-autostart.ps1"
pause
