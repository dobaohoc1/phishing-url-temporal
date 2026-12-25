@echo off
setlocal
powershell.exe -NoProfile -STA -ExecutionPolicy RemoteSigned -File "%~dp0desktop.ps1" %*
exit /b %ERRORLEVEL%
