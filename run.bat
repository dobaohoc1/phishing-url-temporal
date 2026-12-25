@echo off
rem Chay pipeline Java. Vi du:
rem   run.bat test
rem   run.bat build-data
rem   run.bat eda
rem   run.bat train configs/baseline.properties
rem   run.bat train configs/variant.properties
rem   run.bat train configs/baseline.properties 7
rem   run.bat evaluate
rem   run.bat error-analysis runs/lexical_variant
rem   run.bat paper-compare
rem   run.bat charts
rem   run.bat inspect-weights
setlocal
if not defined JAVA_HOME if exist "D:\jdk-21\bin\java.exe" set "JAVA_HOME=D:\jdk-21"
set "PROJECT_JAVA=java.exe"
if defined JAVA_HOME set "PROJECT_JAVA=%JAVA_HOME%\bin\java.exe"
rem Tat CDS de tranh treo; xoa bien nay de khong in canh bao "Picked up JAVA_TOOL_OPTIONS".
set "JAVA_TOOL_OPTIONS="
pushd "%~dp0"
if /i "%~1"=="bench-train" goto benchtrain
if /i "%~1"=="bench-cpu" goto benchcpu
if /i "%~1"=="bench-host" goto benchhost
if /i "%~1"=="bench-test" goto benchtest
if /i "%~1"=="bench-archive" goto bencharchive
if /i "%~1"=="bench-stats" goto benchstats
if /i "%~1"=="bench-report" goto benchreport
if not exist "java\out\phishing\Main.class" call "java\build.bat"
"%PROJECT_JAVA%" -Xshare:off -cp "java\out" phishing.Main %*
set "RC=%ERRORLEVEL%"
popd
exit /b %RC%

:benchtrain
pushd cuoiki
if not defined PHISH_PYTHON if exist ".runtime\python313-16\python.exe" set "PHISH_PYTHON=.runtime\python313-16\python.exe"
if not defined PHISH_PYTHON set "PHISH_PYTHON=python"
"%PHISH_PYTHON%" -u scripts\benchmark_dl.py %2 %3 %4 %5 %6 %7 %8 %9
set "RC=%ERRORLEVEL%"
popd
popd
exit /b %RC%

:benchstats
"%PROJECT_JAVA%" -Xshare:off -Xmx2g cuoiki\scripts\PairedStudy.java %2 %3 %4 %5
set "RC=%ERRORLEVEL%"
popd
exit /b %RC%

:benchreport
node cuoiki\scripts\bench_report.mjs
set "RC=%ERRORLEVEL%"
popd
exit /b %RC%

:benchcpu
pushd cuoiki
if not defined PHISH_PYTHON if exist ".runtime\python313-16\python.exe" set "PHISH_PYTHON=.runtime\python313-16\python.exe"
if not defined PHISH_PYTHON set "PHISH_PYTHON=python"
"%PHISH_PYTHON%" -u scripts\bench_cpu.py %2
set "RC=%ERRORLEVEL%"
popd
popd
exit /b %RC%

:bencharchive
node cuoiki\scripts\bench_archive.mjs
if errorlevel 1 exit /b 1
"%PROJECT_JAVA%" -Xshare:off -Xmx2g cuoiki\scripts\PairedStudy.java archive
set "RC=%ERRORLEVEL%"
popd
exit /b %RC%
:benchhost
set "SCRIPT=bench_host.py"
goto benchlocal
:benchtest
set "SCRIPT=bench_test.py"
:benchlocal
pushd cuoiki
if not defined PHISH_PYTHON if exist ".runtime\python313-16\python.exe" set "PHISH_PYTHON=.runtime\python313-16\python.exe"
if not defined PHISH_PYTHON set "PHISH_PYTHON=python"
"%PHISH_PYTHON%" -u scripts\%SCRIPT%
set "RC=%ERRORLEVEL%"
popd
popd
exit /b %RC%
