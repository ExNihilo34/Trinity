@echo off
setlocal
cd /d "%~dp0"
if not exist "%~dp0Trinity-v2.80.0.jar" (
  echo Source checkout detected. Follow the build steps in README.md first.
  if "%~1"=="" pause
  exit /b 2
)
set "RUNTIME=%~dp0..\java-tools\jre1.8.0_321"
if not exist "%RUNTIME%\bin\java.exe" set "RUNTIME=%~dp0jre1.8.0_321"
if not exist "%RUNTIME%\bin\java.exe" set "RUNTIME=%ProgramFiles%\Java\jre1.8.0_321"
if not exist "%RUNTIME%\bin\java.exe" (
  echo Trinity requires 64-bit Java 8 Update 321. See README.md.
  if "%~1"=="" pause
  exit /b 2
)
if "%~1"=="" if exist "%RUNTIME%\bin\javaw.exe" (
  start "" "%RUNTIME%\bin\javaw.exe" -Xmx1024m -Dfile.encoding=UTF-8 -Dswing.aatext=true -Dawt.useSystemAAFontSettings=on -jar "%~dp0Trinity-v2.80.0.jar"
  exit /b
)
"%RUNTIME%\bin\java.exe" -Xmx1024m -Dfile.encoding=UTF-8 -Dswing.aatext=true -Dawt.useSystemAAFontSettings=on -jar "%~dp0Trinity-v2.80.0.jar" %*
if errorlevel 1 (
  echo Check README.md for help starting Trinity.
  if "%~1"=="" pause
  exit /b 1
)
endlocal
