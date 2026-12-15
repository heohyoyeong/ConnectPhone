@echo off
title ConnectPhone - Uninstall Autostart
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0scripts\uninstall-autostart.ps1"
pause
