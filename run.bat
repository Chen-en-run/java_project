@echo off
setlocal
cd /d "%~dp0"
chcp 65001 >nul
if not exist "out\com\oceanfish\App.class" (
    call build.bat
    if errorlevel 1 exit /b 1
)
java -cp out com.oceanfish.App
