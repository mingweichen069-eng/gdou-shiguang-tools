@echo off
chcp 65001 >nul
cd /d "%~dp0"
title ShiGuang Schedule Importer

rem ============================================================
rem  Auto-pick a Python that can really run this tool.
rem  Why: the first "python" in PATH may be a moved/broken venv
rem  copy (prints "No pyvenv.cfg file", no pip / no PyMuPDF).
rem  We use the first candidate that can "import fitz".
rem  If NO usable Python exists at all, Python is downloaded and
rem  installed automatically (no admin needed).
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

rem ---- maybe Python exists but PyMuPDF is missing: find pip ----
call :try_pip python
if not defined PYEXE call :try_pip py
if not defined PYEXE call :scan_pythons_pip "%LOCALAPPDATA%\Programs\Python\Python*"
if not defined PYEXE call :scan_pythons_pip "%ProgramFiles%\Python*"
if not defined PYEXE call :scan_pythons_pip "%USERPROFILE%\.workbuddy\binaries\python\versions\*"
if defined PYEXE goto :pip_install

rem ---- no usable Python at all -> one-click install ----
echo   No usable Python was found on this machine.
echo   Downloading and installing Python automatically (about 25 MB)...
echo.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0install_python.ps1"
set "PYEXE="
call :scan_pythons "%LOCALAPPDATA%\Programs\Python\Python*"
if defined PYEXE goto :picked
call :scan_pythons_pip "%LOCALAPPDATA%\Programs\Python\Python*"
if defined PYEXE goto :pip_install
echo [ERROR] Python was installed but is not visible in this window
echo         (PATH is refreshed only for new windows).
echo         Close this window and double-click this bat again.
pause
exit /b 1

:pip_install
echo.
echo   Python found, but PyMuPDF is missing. Installing it with pip...
"%PYEXE%" -m pip install --disable-pip-version-check PyMuPDF
set "PYEXE="
call :scan_pythons "%LOCALAPPDATA%\Programs\Python\Python*"
if not defined PYEXE call :scan_pythons "%ProgramFiles%\Python*"
if not defined PYEXE call :scan_pythons "%USERPROFILE%\.workbuddy\binaries\python\versions\*"
if not defined PYEXE call :try_fitz python
if not defined PYEXE call :try_fitz py
if defined PYEXE goto :picked
echo [ERROR] PyMuPDF could not be installed automatically.
echo         Double-click the "install dependencies" bat, then start again.
pause
exit /b 1

:picked
echo.
echo   ShiGuang Schedule Importer - PDF timetable to importable JSON
echo   Local offline server, listening on 127.0.0.1 only.
echo   Using interpreter:
echo     %PYEXE%
echo.
echo   Starting... your browser will open automatically.
echo   Keep this window open while using the tool.
echo   Close this window, or click "Exit" on the page, to stop the server.
echo.
"%PYEXE%" server.py
echo.
echo   Server stopped. Press any key to close this window.
pause >nul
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
