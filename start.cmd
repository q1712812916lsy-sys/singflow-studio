@echo off
cd /d "%~dp0"
if not exist "backend\target\singflow-server-0.2.0.jar" (
  echo Please run build.ps1 first.
  pause
  exit /b 1
)
echo Singflow Studio: http://127.0.0.1:8710
java -jar "backend\target\singflow-server-0.2.0.jar"
pause
