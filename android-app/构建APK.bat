@echo off
setlocal
set "SDK=C:\Users\Lenovo\android-sdk"
set "JDKDIR=C:\Program Files\Microsoft\jdk-17.0.21.102-hotspot"
set "JAVA_HOME=%JDKDIR%"
set "PATH=%JDKDIR%\bin;%SDK%\cmdline-tools\latest\bin;%PATH%"
set "PROJ=%~dp0"
set "BT=%SDK%\build-tools\34.0.0"
set "AJAR=%SDK%\platforms\android-34\android.jar"
set "BUILD=%PROJ%build"

if not exist "%AJAR%" (
  echo [ERROR] Android SDK not found.
  if /i not "%~1"=="/nopause" pause
  exit /b 1
)

if exist "%BUILD%" rmdir /s /q "%BUILD%"
mkdir "%BUILD%\classes" "%BUILD%\dex" "%BUILD%\gen"

echo [1/6] aapt2 link...
call "%BT%\aapt2.exe" link --min-sdk-version 24 --target-sdk-version 34 -o "%BUILD%\base.apk" -I "%AJAR%" --manifest "%PROJ%src\main\AndroidManifest.xml" --java "%BUILD%\gen"
if errorlevel 1 goto fail

echo [2/6] javac...
dir /s /b "%PROJ%src\main\java\*.java" > "%BUILD%\sources.txt"
call "%JDKDIR%\bin\javac.exe" -source 8 -target 8 -encoding UTF-8 -Xlint:-options -cp "%AJAR%" -d "%BUILD%\classes" @"%BUILD%\sources.txt"
if errorlevel 1 goto fail

echo [3/6] d8...
dir /s /b "%BUILD%\classes\*.class" > "%BUILD%\classes.txt"
call "%BT%\d8.bat" --lib "%AJAR%" --output "%BUILD%\dex" "@%BUILD%\classes.txt"
if errorlevel 1 goto fail

echo [4/6] pack dex...
copy /y "%BUILD%\base.apk" "%BUILD%\unsigned.apk" >nul
call "%JDKDIR%\bin\jar.exe" uf "%BUILD%\unsigned.apk" -C "%BUILD%\dex" classes.dex
if errorlevel 1 goto fail

echo [5/6] zipalign and sign...
call "%BT%\zipalign.exe" -p -f 4 "%BUILD%\unsigned.apk" "%BUILD%\aligned.apk"
if errorlevel 1 goto fail
call "%JDKDIR%\bin\keytool.exe" -genkeypair -keyalg RSA -keysize 2048 -keystore "%BUILD%\debug.jks" -storepass 123456 -keypass 123456 -alias shiguang -dname "CN=GDou Student, OU=GDou, O=GDou, L=Zhanjiang, ST=Guangdong, C=CN" -validity 10000 >nul 2>&1
call "%BT%\apksigner.bat" sign --ks "%BUILD%\debug.jks" --ks-pass pass:123456 --key-pass pass:123456 --out "%PROJ%ShiguangSync.apk" "%BUILD%\aligned.apk"
if errorlevel 1 goto fail

echo [6/6] verify...
call "%BT%\apksigner.bat" verify --verbose "%PROJ%ShiguangSync.apk"
echo.
echo DONE: %PROJ%ShiguangSync.apk
if /i not "%~1"=="/nopause" pause
exit /b 0

:fail
echo [FAILED] Build stopped.
if /i not "%~1"=="/nopause" pause
exit /b 1
