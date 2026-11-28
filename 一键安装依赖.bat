@echo off
chcp 65001 >nul
cd /d "%~dp0"
title Install Dependencies - ShiGuang Importer
echo.
echo   Step 1: check which packages are missing.
echo   Step 2: install them with pip (Internet access required).
echo   Step 3: re-check and write a report.
echo.
echo   NOTE: Tesseract-OCR (system program + chi_sim language pack)
echo         cannot be installed by pip and will only be reported.
echo.

rem ============================================================
rem  Auto-pick the best interpreter on this machine.
rem  1) Prefer one that can already "import fitz" (PyMuPDF).
rem  2) Otherwise pick one that has pip, so we can install fitz.
rem  Why: the first "python" in PATH may be a moved/broken venv
rem  copy that prints "No pyvenv.cfg file" and has no pip at all.
rem ============================================================
set "PYEXE="
call :try_fitz python
if defined PYEXE goto :picked
call :try_fitz py
if defined PYEXE goto :picked
call :scan_pythons "%LOCALAPPDATA%\Programs\Python\Python*"
if defined PYEXE goto :picked
call :scan_pythons "%USERPROFILE%\.workbuddy\binaries\python\versions\*"
if defined PYEXE goto :picked

rem ---- none has fitz; find one with pip to install it ----
call :try_pip python
if defined PYEXE goto :picked
call :try_pip py
if defined PYEXE goto :picked
call :scan_pythons_pip "%LOCALAPPDATA%\Programs\Python\Python*"
if defined PYEXE goto :picked
call :scan_pythons_pip "%USERPROFILE%\.workbuddy\binaries\python\versions\*"
if defined PYEXE goto :picked

rem ---- none has pip either -> install Python automatically ----
echo   No usable Python was found on this machine.
echo   Downloading and installing Python automatically (about 25 MB)...
echo.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0install_python.ps1"
set "PYEXE="
call :scan_pythons_pip "%LOCALAPPDATA%\Programs\Python\Python*"
if defined PYEXE goto :picked
call :scan_pythons_pip "%ProgramFiles%\Python*"
if defined PYEXE goto :picked
call :scan_pythons "%LOCALAPPDATA%\Programs\Python\Python*"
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
"%PYEXE%" dependency_tool.py --install %*
echo.
rem ---- after install, verify fitz is importable now ----
"%PYEXE%" -c "import fitz" >nul 2>&1
if %errorlevel%==0 (
  echo   OK: PyMuPDF is ready in the interpreter above.
) else (
  echo   NOTE: PyMuPDF is still not importable in that interpreter.
  echo         See the report file for manual install commands.
)
echo   Done. You can now double-click the launcher bat to start the tool.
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
