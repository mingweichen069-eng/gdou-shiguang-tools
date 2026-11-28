@echo off
chcp 65001 >nul
cd /d "%~dp0"
title Install Python - ShiGuang Importer

rem ============================================================
rem  One-click Python installer.
rem  - If a usable Python already exists: just report and exit.
rem  - Otherwise download the official installer and run it
rem    silently (per-user, no admin needed), then pip-install
rem    PyMuPDF.
rem ============================================================
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0install_python.ps1" %*
echo.
pause
exit /b 0
