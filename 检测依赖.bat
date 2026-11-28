@echo off
chcp 65001 >nul
cd /d "%~dp0"
title Check Dependencies - ShiGuang Importer

rem ============================================================
rem  Auto-pick the best interpreter on this machine.
rem  Prefer one that can "import fitz"; otherwise one with pip.
rem  If NO usable Python exists at all, Python is downloaded and
rem  installed automatically first.
rem ============================================================
set "PYEXE="
call :try_fitz python
if defined PYEXE goto :picked
call :try_fitz py
if defined PYEXE goto :picked
call :scan_pythons "%LOCALAPPDATA%\Programs\Python\Python*"
if defined PYEXE goto :picked
call :scan_pythons "%ProgramFiles%\Python*"
if defined PYEXE goto :picked
call :scan_pythons "%USERPROFILE%\.workbuddy\binaries\python\versions\*"
if defined PYEXE goto :picked

call :try_pip python
if not defined PYEXE call :try_pip py
if not defined PYEXE call :scan_pythons_pip "%LOCALAPPDATA%\Programs\Python\Python*"
if not defined PYEXE call :scan_pythons_pip "%ProgramFiles%\Python*"
if not defined PYEXE call :scan_pythons_pip "%USERPROFILE%\.workbuddy\binaries\python\versions\*"
if defined PYEXE goto :picked

echo   No usable Python was found on this machine.
echo   Downloading and installing Python automatically (about 25 MB)...
echo.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0install_python.ps1"
set "PYEXE="
call :scan_pythons "%LOCALAPPDATA%\Programs\Python\Python*"
if defined PYEXE goto :picked
call :scan_pythons_pip "%LOCALAPPDATA%\Programs\Python\Python*"
if defined PYEXE goto :picked
echo [ERROR] Python was installed but is not visible in this window.
echo         Close this window and double-click this bat again.
pause
exit /b 1

:picked
echo.
echo   Using interpreter:
echo     %PYEXE%
echo.
"%PYEXE%" dependency_tool.py --check
echo.
pause
exit /b 0

:try_fitz
%~1 -c "import fitz" >nul 2>&1
if %errorlevel%==0 ( set "PYEXE=%~1" & exit /b 0 )
exit /b 1

:try_pip
%~1 -c "import pip" >nul 2>&1
if %errorlevel%==0 ( set "PYEXE=%~1" & exit /b 0 )
exit /b 1

:scan_pythons
if not exist "%~1" exit /b 0
for /d %%D in ("%~1") do (
  if exist "%%D\python.exe" if not defined PYEXE call :try_fitz "%%D\python.exe"
)
exit /b 0

:scan_pythons_pip
if not exist "%~1" exit /b 0
for /d %%D in ("%~1") do (
  if exist "%%D\python.exe" if not defined PYEXE call :try_pip "%%D\python.exe"
)
exit /b 0
