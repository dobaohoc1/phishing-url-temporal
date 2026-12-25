@echo off
rem Build project Java (khong can Maven). Yeu cau JDK 21 tai D:\jdk-21.
setlocal enabledelayedexpansion
if not defined JAVA_HOME if exist "D:\jdk-21\bin\javac.exe" set "JAVA_HOME=D:\jdk-21"
set "PROJECT_JAVAC=javac.exe"
if defined JAVA_HOME set "PROJECT_JAVAC=%JAVA_HOME%\bin\javac.exe"
set "JAVA_TOOL_OPTIONS="
if not exist "%~dp0out" mkdir "%~dp0out"
set "SRC="
for %%f in ("%~dp0src\phishing\*.java") do set "SRC=!SRC! "%%f""
echo [build] compiling...
"%PROJECT_JAVAC%" -J-Xshare:off -encoding UTF-8 -d "%~dp0out" !SRC!
if errorlevel 1 (
  echo [build] FAILED
  exit /b 1
)
echo [build] OK -^> java\out
