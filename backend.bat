@echo off
setlocal
cd /d "%~dp0"
chcp 65001 >nul
call build.bat
if errorlevel 1 exit /b 1
java -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 -cp "out;data\mysql-jdbc\*" com.fishscience.server.BackendServerMain %*
exit /b %ERRORLEVEL%