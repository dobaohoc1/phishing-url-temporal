@echo off
setlocal
if not defined PHISH_PYTHON if exist "%~dp0..\.runtime\python313\python.exe" set "PHISH_PYTHON=%~dp0..\.runtime\python313\python.exe"
if not defined PHISH_PYTHON set "PHISH_PYTHON=python"
set "PYTHONPATH=%~dp0..\src"
set "OMP_NUM_THREADS=1"
set "OPENBLAS_NUM_THREADS=1"
set "MKL_NUM_THREADS=1"
"%PHISH_PYTHON%" -m phishing_dl.predict %*
exit /b %ERRORLEVEL%
